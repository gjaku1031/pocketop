// SPDX-License-Identifier: GPL-2.0-only
/*
 * /dev/pswap0: 앱의 메모리에 담는 블록 장치. 스왑으로만 쓴다. 앱 쪽은 vm/swap/swap_host.c 다.
 *
 * 부탁은 창 끝의 자리(pocketop_swap_proto.h)로 가고, 쓰기는 칸에 베끼면 끝난 것이다(앱이 차례대로 담는다).
 * 읽기는 앱의 답을 돌면서 기다리고, 길어지면 짧게 잔다. 앱을 깨우는 것은 vsock 1바이트다.
 *
 * 커널이 버린 자리는 swap_slot_free_notify 로 쪽마다 온다. 잠근 채 불리므로 stale 에 표시만 하고, 조금 뒤 모아서
 * PS_DISCARD 로 보낸다. 표시를 지우는 것(쓰기, 또는 보내기)과 차례표를 잡는 것은 늘 claim_lock 한 번 안에서 한다:
 *   쓰기가 먼저면 표시가 없어져 버리기가 나가지 않고, 버리기가 먼저면 그 차례가 앞이라 새 내용을 지우지 못한다.
 * 커널은 자리를 비우고 알리기까지 si->lock 을 쥐므로, 표시가 그 자리의 다음 쓰기보다 늦게 오는 일은 없다.
 *
 * 그 1바이트가 메모리가 모자라 늦어도 앱은 100ms 안에 스스로 깨므로 멈추지 않는다.
 * 앱이 끊기면 읽기는 모두 오류가 된다: 기다리는 프로그램이 죽을 뿐 틀린 값을 받지 않는다.
 */
#define pr_fmt(fmt) "pocketop_swap: " fmt

#include <linux/bio.h>
#include <linux/bitmap.h>
#include <linux/blkdev.h>
#include <linux/delay.h>
#include <linux/kthread.h>
#include <linux/ktime.h>
#include <linux/module.h>
#include <linux/pocketop_window.h>
#include <linux/sched/mm.h>
#include <linux/vm_sockets.h>
#include <linux/vmalloc.h>
#include <linux/workqueue.h>
#include <net/sock.h>
#include "pocketop_swap_proto.h"

static unsigned int spin_us = 30;
module_param(spin_us, uint, 0644);
MODULE_PARM_DESC(spin_us, "읽기의 답을 돌면서 기다리는 시간");

static unsigned int free_delay_ms = 10;
module_param(free_delay_ms, uint, 0644);
MODULE_PARM_DESC(free_delay_ms, "버린 자리를 모았다가 보내기까지");

#define FREE_RUN 64u  /* 버리기 하나의 쪽 수: 뒤에 선 읽기를 오래 세우지 않는다 */
#define FREE_AHEAD 8u /* 앱이 아직 하지 않은 버리기는 이만큼까지만 */

static struct ps_area *area;
static struct gendisk *disk;
static struct socket *listener, *conn;
static struct task_struct *thread;
static struct workqueue_struct *kick_wq;
static DEFINE_SPINLOCK(claim_lock);
static u32 next_ticket;
static bool broken;
static unsigned long *stale; /* 커널이 버렸고 앱은 아직 모르는 자리 */
static u32 stale_pages;
static int free_armed;

static atomic64_t read_us_log2[16]; /* 0: 1us 까지, n: 2^n us 까지 */
static atomic64_t n_read, n_write, n_discard, n_kick, n_full, n_slept, read_ns;
static atomic64_t n_freed, n_free_ops, n_reused; /* 놓은 쪽, 그 부탁, 놓기 전에 다시 쓰인 쪽 */
static atomic64_t n_refused, n_held; /* 앱이 더 담지 않아 돌려보낸 쓰기, 기다린 쓰기 */

static void *slot_data(u32 t)
{
	return (void *)area + PS_DATA + (t % PS_SLOTS) * PS_PAGE;
}

static void kick_fn(struct work_struct *work)
{
	struct msghdr msg = { .msg_flags = MSG_DONTWAIT | MSG_NOSIGNAL };
	char byte = 1;
	struct kvec vec = { &byte, 1 };
	unsigned int flags = memalloc_noreclaim_save();

	kernel_sendmsg(conn, &msg, &vec, 1, 1);
	memalloc_noreclaim_restore(flags);
	atomic64_inc(&n_kick);
}
static DECLARE_WORK(kick_work, kick_fn);

/* 짧게 돌고, 길어지면 잔다. 끊겼으면 false */
static bool wait_seq(struct ps_slot *s, u32 want)
{
	ktime_t end = ktime_add_us(ktime_get(), READ_ONCE(spin_us));

	while (smp_load_acquire(&s->seq) != want) {
		if (READ_ONCE(broken))
			return false;
		if (ktime_before(ktime_get(), end)) {
			cpu_relax();
		} else {
			atomic64_inc(&n_slept);
			usleep_range(20, 60);
		}
	}
	return true;
}

/* claim_lock 을 쥐고: page 부터 이어진 표시를 지우며 센다 */
static u32 take_stale(u32 page)
{
	u32 n = 0;

	while (n < FREE_RUN && page + n < stale_pages && test_and_clear_bit(page + n, stale))
		n++;
	return n;
}

/*
 * 칸을 하나 잡아 부탁을 넣는다. bv 가 있으면 베낀다.
 * PS_DISCARD 의 count 가 0 이면 page 부터 표시된 만큼 버린다. 그새 다시 쓰여 표시가 없으면 -ENOENT
 */
static int submit(u32 op, u32 page, u32 count, struct bio_vec *bv, u32 *ticket)
{
	struct ps_slot *s;
	u32 t;

	for (;;) {
		if (READ_ONCE(broken))
			return -EIO;
		spin_lock(&claim_lock); /* 칸을 채울 때까지 선점되지 않게 쥔다: 앱은 차례를 건너뛰지 못한다 */
		t = next_ticket;
		s = &area->slot[t % PS_SLOTS];
		if (smp_load_acquire(&s->seq) == t)
			break;
		spin_unlock(&claim_lock);
		/* 앞바퀴가 아직이다. 그새 남이 이 차례를 가져갔을 수 있으니 처음부터 다시 본다 */
		atomic64_inc(&n_full);
		usleep_range(5, 20);
	}
	if (op == PS_WRITE && test_bit(page, stale) && test_and_clear_bit(page, stale))
		atomic64_inc(&n_reused);
	if (op == PS_DISCARD && !count) {
		count = take_stale(page);
		if (!count) {
			spin_unlock(&claim_lock);
			return -ENOENT;
		}
		atomic64_add(count, &n_freed);
	}
	next_ticket = t + 1;
	s->op = op;
	s->page = page;
	s->count = count;
	if (bv)
		memcpy_from_bvec(slot_data(t), bv);
	smp_store_release(&s->seq, t + 1);
	spin_unlock(&claim_lock);

	smp_mb(); /* 앱의 "waiting 을 세우고 다시 본다" 와 짝 */
	if (READ_ONCE(area->host_waiting) && xchg(&area->host_waiting, 0))
		queue_work(kick_wq, &kick_work);
	*ticket = t;
	return 0;
}

static void free_fn(struct work_struct *work)
{
	u32 ahead[FREE_AHEAD], n = 0, page = 0, t;
	int ret;

	WRITE_ONCE(free_armed, 0);
	smp_mb(); /* 알림의 "표시하고 free_armed 를 본다" 와 짝: 놓친 표시는 다음 번을 건다 */
	while ((page = find_next_bit(stale, stale_pages, page)) < stale_pages) {
		ret = submit(PS_DISCARD, page, 0, NULL, &t);
		if (ret == -ENOENT)
			continue;
		if (ret)
			return;
		atomic64_inc(&n_free_ops);
		if (n >= FREE_AHEAD) {
			u32 old = ahead[n % FREE_AHEAD];

			while (READ_ONCE(area->slot[old % PS_SLOTS].seq) == old + 1 && !READ_ONCE(broken))
				usleep_range(20, 60);
		}
		ahead[n++ % FREE_AHEAD] = t;
	}
}
static DECLARE_DELAYED_WORK(free_work, free_fn);

/* si->lock 을 쥐고 인터럽트도 막힌 채 불린다 */
static void ps_slot_free_notify(struct block_device *bdev, unsigned long page)
{
	if (page >= stale_pages || test_and_set_bit(page, stale)) /* 값을 돌려주는 비트 연산은 앞뒤를 지킨다 */
		return;
	if (!READ_ONCE(free_armed) && !xchg(&free_armed, 1))
		queue_delayed_work(system_unbound_wq, &free_work, msecs_to_jiffies(READ_ONCE(free_delay_ms)));
}

/*
 * 앱이 더 담지 않으면 풀릴 때까지 기다린다. 얼마나 기다릴지는 앱이 정한다(PS_HOLD 를 PS_REFUSE 로 바꾼다). 앱이 끊겨도 끝난다.
 * 바로 돌려보내면 커널은 다른 쪽을 또 보내고, 돌려보낸 쪽마다 자리를 쥐어 몇 초 만에 스왑의 자리가 바닥난다.
 * 읽기의 부탁은 그동안에도 된다. 다만 읽을 쪽을 새로 얻지 못할 만큼 램이 바닥이면 읽는 프로그램도 여기서 함께 선다.
 */
static bool may_write(void)
{
	u32 full = READ_ONCE(area->host_full);

	if (full == PS_HOLD)
		atomic64_inc(&n_held);
	while (full == PS_HOLD && !READ_ONCE(broken)) {
		usleep_range(1000, 2000);
		full = READ_ONCE(area->host_full);
	}
	return !full || READ_ONCE(broken);
}

static int do_page(struct bio_vec *bv, u32 page, bool write)
{
	struct ps_slot *s;
	ktime_t start;
	u64 ns;
	u32 t;
	int ret;

	if (write) {
		/* 커널은 쓰지 못한 쪽을 램에 두고 나중에 다시 쓴다. 자리의 표시(stale)는 그대로라 옛 내용은 따로 버려진다 */
		if (!may_write()) {
			atomic64_inc(&n_refused);
			return -ENOSPC;
		}
		atomic64_inc(&n_write);
		return submit(PS_WRITE, page, 1, bv, &t);
	}
	start = ktime_get();
	ret = submit(PS_READ, page, 1, NULL, &t);
	if (ret)
		return ret;
	s = &area->slot[t % PS_SLOTS];
	if (!wait_seq(s, t + 2))
		return -EIO;
	memcpy_to_bvec(bv, slot_data(t));
	smp_store_release(&s->seq, t + PS_SLOTS);
	atomic64_inc(&n_read);
	ns = ktime_to_ns(ktime_sub(ktime_get(), start));
	atomic64_add(ns, &read_ns);
	atomic64_inc(&read_us_log2[min_t(int, fls64(ns >> 10), 15)]);
	return 0;
}

static void ps_submit_bio(struct bio *bio)
{
	u32 page = bio->bi_iter.bi_sector >> (PAGE_SHIFT - SECTOR_SHIFT), t;
	struct bio_vec bv;
	struct bvec_iter it;

	switch (bio_op(bio)) {
	case REQ_OP_DISCARD:
		atomic64_inc(&n_discard);
		if (submit(PS_DISCARD, page, bio->bi_iter.bi_size >> PAGE_SHIFT, NULL, &t))
			break;
		bio_endio(bio);
		return;
	case REQ_OP_READ:
	case REQ_OP_WRITE:
		bio_for_each_segment(bv, bio, it) {
			if (bv.bv_len != PAGE_SIZE || do_page(&bv, page++, op_is_write(bio_op(bio))))
				goto fail;
		}
		bio_endio(bio);
		return;
	default:
		break;
	}
fail:
	bio_io_error(bio);
}

static const struct block_device_operations ps_fops = {
	.owner = THIS_MODULE,
	.submit_bio = ps_submit_bio,
	.swap_slot_free_notify = ps_slot_free_notify,
};

static ssize_t stat_show(struct device *dev, struct device_attribute *attr, char *buf)
{
	u64 r = atomic64_read(&n_read);
	int i, len;

	len = sysfs_emit(buf, "reads=%llu writes=%lld discards=%lld freed=%lld free_ops=%lld reused=%lld refused=%lld held=%lld read_avg_ns=%llu kicks=%lld full=%lld slept=%lld read_us_log2=",
			  r, atomic64_read(&n_write), atomic64_read(&n_discard),
			  atomic64_read(&n_freed), atomic64_read(&n_free_ops), atomic64_read(&n_reused), atomic64_read(&n_refused), atomic64_read(&n_held),
			  r ? div64_u64(atomic64_read(&read_ns), r) : 0, atomic64_read(&n_kick),
			  atomic64_read(&n_full), atomic64_read(&n_slept));
	for (i = 0; i < 16; i++)
		len += sysfs_emit_at(buf, len, "%lld%c", atomic64_read(&read_us_log2[i]), i < 15 ? ',' : '\n');
	return len;
}
static DEVICE_ATTR_RO(stat);
static struct attribute *ps_attrs[] = { &dev_attr_stat.attr, NULL };
static const struct attribute_group ps_group = { .name = "pocketop", .attrs = ps_attrs };
static const struct attribute_group *ps_groups[] = { &ps_group, NULL };

static int ps_add(u32 pages)
{
	struct queue_limits lim = {
		.logical_block_size = PAGE_SIZE,
		.physical_block_size = PAGE_SIZE,
		.io_min = PAGE_SIZE,
		.io_opt = PAGE_SIZE,
		.max_hw_discard_sectors = UINT_MAX >> SECTOR_SHIFT,
		.discard_granularity = PAGE_SIZE,
		.dma_alignment = PAGE_SIZE - 1, /* 조각은 늘 한 쪽이다 */
		.features = BLK_FEAT_SYNCHRONOUS,
	};
	struct gendisk *d;
	int ret;

	stale = vzalloc(BITS_TO_LONGS(pages) * sizeof(long));
	if (!stale)
		return -ENOMEM;
	stale_pages = pages;
	d = blk_alloc_disk(&lim, NUMA_NO_NODE);
	if (IS_ERR(d))
		return PTR_ERR(d);
	d->flags |= GENHD_FL_NO_PART;
	d->fops = &ps_fops;
	strscpy(d->disk_name, "pswap0", DISK_NAME_LEN);
	set_capacity(d, (sector_t)pages << (PAGE_SHIFT - SECTOR_SHIFT));
	disk = d;
	ret = device_add_disk(NULL, d, ps_groups);
	if (ret) {
		disk = NULL;
		put_disk(d);
	}
	return ret;
}

static int ps_serve(struct socket *sock)
{
	struct ps_hello hello;
	struct kvec vec = { &hello, sizeof(hello) };
	struct msghdr msg = {};
	struct sockaddr_vm peer;
	char buf[16];
	u32 i;

	if (kernel_getpeername(sock, (struct sockaddr *)&peer) < 0 || peer.svm_cid != VMADDR_CID_HOST)
		return -EPERM;
	sock->sk->sk_rcvtimeo = 5 * HZ;
	if (kernel_recvmsg(sock, &msg, &vec, 1, sizeof(hello), MSG_WAITALL) != sizeof(hello) ||
	    hello.magic != PS_MAGIC || !hello.pages)
		return -EPROTO;
	memset(area, 0, sizeof(*area));
	for (i = 0; i < PS_SLOTS; i++)
		area->slot[i].seq = i;
	next_ticket = 0;
	conn = sock;
	sock->sk->sk_allocation = GFP_NOIO;
	vec = (struct kvec){ &hello, sizeof(hello) };
	msg = (struct msghdr){ .msg_flags = MSG_NOSIGNAL };
	if (kernel_sendmsg(sock, &msg, &vec, 1, sizeof(hello)) != sizeof(hello) || ps_add(hello.pages))
		return -EIO;
	pr_info("앱의 메모리 %u MB 를 /dev/pswap0 으로\n", hello.pages >> (20 - PAGE_SHIFT));
	sock->sk->sk_rcvtimeo = MAX_SCHEDULE_TIMEOUT;
	do {
		vec = (struct kvec){ buf, sizeof(buf) };
		msg = (struct msghdr){};
	} while (kernel_recvmsg(sock, &msg, &vec, 1, sizeof(buf), 0) > 0);
	WRITE_ONCE(broken, true);
	pr_err("앱이 끊겼다. 스왑의 내용은 사라졌다\n");
	return 1;
}

static int ps_thread(void *unused)
{
	struct socket *sock;
	int ret = 0;

	while (!kthread_should_stop() && ret <= 0) {
		if (kernel_accept(listener, &sock, 0) < 0)
			break;
		ret = ps_serve(sock);
		if (ret < 0) {
			pr_err("이음을 받지 않음: %d\n", ret);
			conn = NULL;
			sock_release(sock);
			if (ret == -EIO)
				break;
		}
	}
	while (!kthread_should_stop())
		schedule_timeout_interruptible(HZ);
	return 0;
}

static int __init ps_init(void)
{
	struct sockaddr_vm addr = {
		.svm_family = AF_VSOCK, .svm_port = PS_PORT, .svm_cid = VMADDR_CID_ANY,
	};
	phys_addr_t start;
	size_t size;
	int ret;

	BUILD_BUG_ON(sizeof(struct ps_area) > PS_DATA);
	if (pocketop_window_swap_get(&start, &size) || size < PS_AREA_MIN) {
		pr_info("창에 스왑 자리가 없다. 쓰지 않는다\n");
		return 0;
	}
	area = phys_to_virt(start);
	kick_wq = alloc_workqueue("pocketop_swap", WQ_MEM_RECLAIM | WQ_HIGHPRI | WQ_UNBOUND, 1);
	if (!kick_wq)
		return -ENOMEM;
	ret = sock_create_kern(&init_net, AF_VSOCK, SOCK_STREAM, 0, &listener);
	if (!ret)
		ret = kernel_bind(listener, (struct sockaddr *)&addr, sizeof(addr));
	if (!ret)
		ret = kernel_listen(listener, 1);
	if (!ret) {
		thread = kthread_run(ps_thread, NULL, "pocketop_swap");
		ret = PTR_ERR_OR_ZERO(thread);
	}
	if (ret && listener)
		sock_release(listener);
	return ret;
}
module_init(ps_init);
/* 내리는 길은 없다: 스왑의 뒤편이라 VM 이 꺼질 때까지 쓴다 */

MODULE_DESCRIPTION("Pocketop: swap to memory held by the app");
MODULE_LICENSE("GPL");
