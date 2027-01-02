// SPDX-License-Identifier: GPL-2.0-only
/*
 * Pocketop GPU: 창(공유 메모리) 위의 렌더 노드. 화면은 display.c.
 *
 * 우분투의 Mesa Venus 를 고치지 않고 쓰려고, virtio-gpu 의 사용자 공간 약속
 * (include/uapi/drm/virtgpu_drm.h) 가운데 Venus 가 쓰는 일곱 ioctl 을 낸다.
 * 장치는 없다. 요청은 창의 링으로, 깨우기는 vsock 으로 앱의 렌더러에 간다.
 * 형식과 순서: vm/venus/PROTOCOL.md
 *
 * ioctl 의 뜻은 리눅스의 drivers/gpu/drm/virtio 를 따랐다.
 *
 * 잠금 순서: pv_file.lock → ring_lock → fence_lock. mm_lock 은 따로 잡는다.
 */
#define pr_fmt(fmt) "pocketop_gpu: " fmt

#include <linux/dma-fence-chain.h>
#include <linux/file.h>
#include <linux/kthread.h>
#include <linux/platform_device.h>
#include <linux/pocketop_window.h>
#include <linux/sync_file.h>
#include <linux/uaccess.h>
#include <linux/vm_sockets.h>
#include <net/sock.h>

#include <drm/drm_ioctl.h>
#include <drm/drm_managed.h>
#include <drm/drm_prime.h>
#include <drm/drm_syncobj.h>
#include <drm/virtgpu_drm.h>

#include "gpu.h"

/* 6.12 의 머리 파일에는 없는 새 물음. 옛 커널이 모르는 값이라 되돌려도 해가 없다. */
#ifndef VIRTGPU_PARAM_BLOB_ALIGNMENT
#define VIRTGPU_PARAM_BLOB_ALIGNMENT 9
#endif

#define PV_LINK_TIMEOUT (5 * HZ)
#define PV_RING_TIMEOUT (10 * HZ) /* 앱이 요청을 하나도 읽지 않는 동안 */
#define PV_FREE_TIMEOUT (2 * HZ)

/* ---- 앱에 보내기 ---- */

/* ring_lock 을 쥔 채로 부른다. 앱이 자고 있을 때만 1바이트를 보낸다. */
static void pv_kick(struct pv_dev *pv)
{
	struct msghdr msg = { .msg_flags = MSG_DONTWAIT | MSG_NOSIGNAL };
	u8 byte = 1;
	struct kvec vec = { .iov_base = &byte, .iov_len = 1 };

	virt_mb();
	if (!READ_ONCE(pv->ctrl->host_waiting) || !xchg(&pv->ctrl->host_waiting, 0))
		return;
	/* 버퍼가 차서 못 보내면 앞서 보낸 바이트가 깨운다 */
	kernel_sendmsg(pv->sock, &msg, &vec, 1, 1);
	atomic64_inc(&pv->stats.kicks_sent);
}

static void pv_ring_copy(struct pv_dev *pv, u32 pos, const void *src, u32 len)
{
	u8 *ring = pv->win + PV_OFF_REQ;
	u32 at = pos & (PV_REQ_SIZE - 1);
	u32 first = min(len, PV_REQ_SIZE - at);

	memcpy(ring + at, src, first);
	memcpy(ring, src + first, len - first);
}

/*
 * 멎은 앱과의 이음을 끊는다. ring_lock 을 쥔 채로 부른다. 요청 하나만 버리고 이어 갈 수는 없다: 놓으라는 말을 못 들은 앱은 그
 * 메모리에 계속 쓰는데 게스트는 다른 프로그램에 다시 나눠 주게 된다. 끊으면 앱이 새로 이을 때까지 아무것도 나눠 주지 않는다.
 * 나머지 정리는 이음 스레드가 한다(pv_link_down).
 */
static void pv_link_cut(struct pv_dev *pv)
{
	pr_err("앱이 %u초 동안 요청을 읽지 않아 이음을 끊는다\n", PV_RING_TIMEOUT / HZ);
	WRITE_ONCE(pv->up, false);
	kernel_sock_shutdown(pv->sock, SHUT_RDWR);
}

int pv_send(struct pv_dev *pv, u32 gen, struct pv_req *req, const void *body)
{
	const u32 total = ALIGN(sizeof(*req) + req->body_len, 8);
	unsigned long now, last = jiffies, waited = 0;
	u32 head, last_head = 0;
	int ret = 0;

	if (req->body_len > PV_REQ_MAX - sizeof(*req))
		return -E2BIG;
	req->size = total;

	mutex_lock(&pv->ring_lock);
	while (pv->up && pv->gen == gen) {
		head = virt_load_acquire(&pv->ctrl->req_head);
		if (PV_REQ_SIZE - (pv->tail - head) >= total)
			break;
		pv_kick(pv);
		/* 한 번에 0.1초까지만 센다: 폰이 잠들었다 깨면 앱도 함께 멎어 있었는데 시계만 건너뛴다 */
		now = jiffies;
		waited = head == last_head ? waited + min(now - last, HZ / 10UL) : 0;
		last = now;
		last_head = head;
		if (waited > PV_RING_TIMEOUT) {
			pv_link_cut(pv);
			break;
		}
		mutex_unlock(&pv->ring_lock);
		usleep_range(50, 100);
		mutex_lock(&pv->ring_lock);
	}
	if (!pv->up || pv->gen != gen) {
		ret = -ENODEV;
		goto out;
	}

	pv_ring_copy(pv, pv->tail, req, sizeof(*req));
	pv_ring_copy(pv, pv->tail + sizeof(*req), body, req->body_len);
	pv->tail += total;
	virt_store_release(&pv->ctrl->req_tail, pv->tail);
	atomic64_inc(&pv->stats.requests);
	pv_kick(pv);
out:
	mutex_unlock(&pv->ring_lock);
	return ret;
}

static int pv_send_simple(struct pv_dev *pv, u32 gen, enum pv_req_type type, u32 ctx, u32 res)
{
	struct pv_req req = { .type = type, .ctx_id = ctx, .res_id = res };

	return pv_send(pv, gen, &req, NULL);
}

/* ---- 앱에게서 받기 ---- */

/* 끝났으면 참. 앱이 포기한 컨텍스트면 dead 도 참이고, 그때는 오류로 끝내야 한다. */
static bool pv_fence_done(struct pv_fence *f, bool *dead)
{
	struct pv_ctx_slot *slot = &f->pv->slots[f->slot];

	*dead = false;
	if (virt_load_acquire(&slot->done[f->ring]) < f->base.seqno)
		return false;
	*dead = READ_ONCE(slot->state) == PV_CTX_DEAD;
	return true;
}

/* 끝난 울타리를 알린다. all 이면 앱이 죽은 것이라 모두 오류로 끝낸다. */
static void pv_scan_fences(struct pv_dev *pv, bool all)
{
	struct pv_fence *f, *tmp;
	unsigned long flags;

	spin_lock_irqsave(&pv->fence_lock, flags);
	list_for_each_entry_safe(f, tmp, &pv->fences, node) {
		bool dead = all;

		if (!all && !pv_fence_done(f, &dead))
			continue;
		list_del_init(&f->node);
		if (f->armed)
			atomic_dec(&pv->waiters);
		if (!test_bit(DMA_FENCE_FLAG_SIGNALED_BIT, &f->base.flags)) {
			if (dead)
				dma_fence_set_error(&f->base, -EIO);
			dma_fence_signal_locked(&f->base);
		}
		dma_fence_put(&f->base);
	}
	spin_unlock_irqrestore(&pv->fence_lock, flags);
}

/* 잡은 자리를 되돌린다. mm_lock 을 쥔 채로 부른다 */
static void pv_mem_give_back(struct pv_dev *pv, struct pv_mem *mem)
{
	if (mem->outside) {
		pv->stats.outside_used -= mem->size;
		return;
	}
	pv->stats.window_used -= mem->size;
	drm_mm_remove_node(&mem->node);
}

/* mm_lock 을 쥔 채로 부른다 */
static void pv_mem_release(struct pv_dev *pv, struct pv_mem *mem)
{
	if (mem->dying)
		pv->dying--;
	xa_erase(&pv->res, mem->res_id);
	pv_mem_give_back(pv, mem);
	kfree(mem);
}

/* 앱이 다 놓은 자리를 되돌린다. mm_lock 을 쥔 채로 부른다. */
static void pv_reap_freed(struct pv_dev *pv)
{
	const u32 *ring = pv->win + PV_OFF_FREED;
	u32 tail;

	if (!READ_ONCE(pv->up))
		return;
	tail = virt_load_acquire(&pv->ctrl->freed_tail);
	while (pv->freed_head != tail) {
		u32 id = READ_ONCE(ring[pv->freed_head++ & (PV_RES_MAX - 1)]);
		struct pv_mem *mem = xa_load(&pv->res, id);

		if (mem && mem->dying && mem->gen == pv->gen)
			pv_mem_release(pv, mem);
	}
}

static void pv_scan(struct pv_dev *pv)
{
	pv_scan_fences(pv, false);
	mutex_lock(&pv->mm_lock);
	pv_reap_freed(pv);
	mutex_unlock(&pv->mm_lock);
	pv_flip_check(pv);
	wake_up_all(&pv->wq);
}

/* 앱이 알려 주기를 바란다고 적는다. 적은 뒤에 한 번 더 확인하는 것은 부른 쪽의 몫. */
void pv_arm(struct pv_dev *pv)
{
	WRITE_ONCE(pv->ctrl->guest_waiting, 1);
	virt_mb();
}

static int pv_recv(struct socket *sock, void *buf, size_t len)
{
	struct msghdr msg = {};
	struct kvec vec = { .iov_base = buf, .iov_len = len };
	int ret = kernel_recvmsg(sock, &msg, &vec, 1, len, MSG_WAITALL);

	if (ret < 0)
		return ret;
	return ret == len ? 0 : -EPIPE;
}

static int pv_link_up(struct pv_dev *pv, struct socket *sock)
{
	struct pv_hello hello;
	struct pv_hello_reply reply = { .magic = PV_MAGIC, .version = PV_VERSION };
	struct msghdr msg = { .msg_flags = MSG_NOSIGNAL };
	struct kvec vec = { .iov_base = &reply, .iov_len = sizeof(reply) };
	int ret;

	sock->sk->sk_rcvtimeo = PV_LINK_TIMEOUT;
	ret = pv_recv(sock, &hello, sizeof(hello));
	if (ret)
		return ret;
	if (hello.magic != PV_MAGIC || hello.version != PV_VERSION)
		return -EPROTO;
	if (hello.window_size != pv->win_size || hello.align < PAGE_SIZE ||
	    !is_power_of_2(hello.align) || !hello.capset_size ||
	    hello.capset_size > PV_CAPSET_MAX) {
		pr_err("앱의 창 %llu 바이트, 정렬 %u: 우리 창 %zu 와 맞지 않음\n",
		       hello.window_size, hello.align, pv->win_size);
		reply.error = EINVAL;
		kernel_sendmsg(sock, &msg, &vec, 1, sizeof(reply));
		return -EINVAL;
	}

	mutex_lock(&pv->ring_lock);
	mutex_lock(&pv->mm_lock);
	ret = pv_recv(sock, pv->capset, hello.capset_size);
	if (!ret) {
		memset(pv->win, 0, PV_OFF_DATA);
		pv->tail = 0;
		pv->freed_head = 0;
		pv->align = hello.align;
		pv->capset_size = hello.capset_size;
		pv->direct = hello.flags & PV_HELLO_F_DIRECT;
		pv->share = hello.flags & PV_HELLO_F_SHARE;
		pv->outside_max = hello.outside_max;
		bitmap_zero(pv->slot_used, PV_CTX_MAX);
		__set_bit(0, pv->slot_used);
		memset(pv->slot_destroys, 0, sizeof(pv->slot_destroys));
		ret = kernel_sendmsg(sock, &msg, &vec, 1, sizeof(reply));
		ret = ret == sizeof(reply) ? 0 : -EPIPE;
	}
	if (!ret) {
		sock->sk->sk_rcvtimeo = MAX_SCHEDULE_TIMEOUT;
		pv->sock = sock;
		pv->gen++;
		WRITE_ONCE(pv->up, true);
	}
	mutex_unlock(&pv->mm_lock);
	mutex_unlock(&pv->ring_lock);
	wake_up_all(&pv->wq);
	if (!ret)
		pv_display_set(pv, hello.width, hello.height, hello.refresh_mhz);
	return ret;
}

static void pv_link_down(struct pv_dev *pv)
{
	struct pv_mem *mem;
	unsigned long id;

	mutex_lock(&pv->ring_lock);
	WRITE_ONCE(pv->up, false);
	pv->sock = NULL;
	mutex_unlock(&pv->ring_lock);

	pv_scan_fences(pv, true);
	mutex_lock(&pv->mm_lock);
	xa_for_each(&pv->res, id, mem)
		if (mem->dying)
			pv_mem_release(pv, mem);
	mutex_unlock(&pv->mm_lock);
	wake_up_all(&pv->wq);
}

static void pv_link_ready(struct sock *sk)
{
	struct pv_dev *pv = sk->sk_user_data;

	WRITE_ONCE(pv->link_kicked, true);
	wake_up(&pv->link_wq);
}

static void pv_link_changed(struct sock *sk)
{
	struct pv_dev *pv = sk->sk_user_data;

	WRITE_ONCE(pv->link_changed, true);
	pv_link_ready(sk);
}

/* 앱이 보낸 바이트를 비운다. 끊겼으면 거짓 */
static bool pv_link_drain(struct socket *sock)
{
	u8 buf[64];
	int ret;

	do {
		struct msghdr msg = {};
		struct kvec vec = { .iov_base = buf, .iov_len = sizeof(buf) };

		ret = kernel_recvmsg(sock, &msg, &vec, 1, sizeof(buf), MSG_DONTWAIT);
	} while (ret > 0);
	return ret == -EAGAIN;
}

/*
 * 깨우는 바이트는 바로 읽지 않고 온 것만 안다. 소켓에서 자면 앱이 우리 바이트를 받았다는 답에도 깨고, 읽을 때마다 우리도 그 답을 보낸다:
 * 할 일 하나에 인터럽트와 깨움이 두세 번 든다. 모였을 때만 비운다.
 */
static void pv_link_run(struct pv_dev *pv, struct socket *sock)
{
	struct sock *sk = sock->sk;
	void (*ready)(struct sock *) = sk->sk_data_ready;
	void (*changed)(struct sock *) = sk->sk_state_change;
	u32 kept = 0;

	/* 바꾸기 전에 끊긴 것도 아래에서 안다 */
	WRITE_ONCE(pv->link_changed, true);
	WRITE_ONCE(pv->link_kicked, true);
	lock_sock(sk);
	sk->sk_user_data = pv;
	sk->sk_data_ready = pv_link_ready;
	sk->sk_state_change = pv_link_changed;
	release_sock(sk);

	pv_mode_check(pv, true);
	while (!kthread_should_stop()) {
		pv_mode_check(pv, false);
		pv_scan(pv);
		if (atomic_read(&pv->waiters) > 0) {
			pv_arm(pv);
			pv_scan(pv);
		}
		wait_event_interruptible(pv->link_wq, xchg(&pv->link_kicked, false) || kthread_should_stop());
		if (xchg(&pv->link_changed, false) || ++kept >= PV_KICKS_KEPT) {
			kept = 0;
			if (!pv_link_drain(sock))
				break;
		}
		atomic64_inc(&pv->stats.wakes);
	}

	lock_sock(sk);
	sk->sk_data_ready = ready;
	sk->sk_state_change = changed;
	sk->sk_user_data = NULL;
	release_sock(sk);
}

static int pv_link_thread(void *arg)
{
	struct pv_dev *pv = arg;

	while (!kthread_should_stop()) {
		struct sockaddr_vm peer;
		struct socket *sock;
		int ret = kernel_accept(pv->listen, &sock, 0);

		if (ret < 0) {
			/* 받기 한도(1초)가 지난 것이면 다시 듣는다 */
			if (ret != -EAGAIN)
				msleep(200);
			continue;
		}
		if (kernel_getpeername(sock, (struct sockaddr *)&peer) < 0 ||
		    peer.svm_cid != VMADDR_CID_HOST) {
			sock_release(sock);
			continue;
		}
		ret = pv_link_up(pv, sock);
		if (ret) {
			pr_err("앱과 잇지 못함: %d\n", ret);
		} else {
			pr_info("앱의 렌더러와 이어짐 (%u번째)\n", pv->gen);
			pv_link_run(pv, sock);
			pv_link_down(pv);
			pr_info("앱의 렌더러가 끊김\n");
		}
		sock_release(sock);
	}
	return 0;
}

static int pv_link_start(struct pv_dev *pv)
{
	struct sockaddr_vm addr = {
		.svm_family = AF_VSOCK,
		.svm_cid = VMADDR_CID_ANY,
		.svm_port = PV_VSOCK_PORT,
	};
	int ret = sock_create_kern(&init_net, AF_VSOCK, SOCK_STREAM, 0, &pv->listen);

	if (ret)
		return ret;
	pv->listen->sk->sk_rcvtimeo = HZ;
	ret = kernel_bind(pv->listen, (struct sockaddr *)&addr, sizeof(addr));
	if (!ret)
		ret = kernel_listen(pv->listen, 1);
	if (!ret) {
		pv->thread = kthread_run(pv_link_thread, pv, "pocketop-gpu");
		ret = PTR_ERR_OR_ZERO(pv->thread);
	}
	if (ret)
		sock_release(pv->listen);
	return ret;
}

static void pv_link_stop(struct pv_dev *pv)
{
	mutex_lock(&pv->ring_lock);
	if (pv->sock)
		kernel_sock_shutdown(pv->sock, SHUT_RDWR);
	mutex_unlock(&pv->ring_lock);
	kthread_stop(pv->thread);
	sock_release(pv->listen);
}

/* 앱이 부팅보다 늦게 붙을 수 있어, 처음 쓰는 프로그램을 잠깐 기다리게 한다 */
static int pv_wait_link(struct pv_dev *pv)
{
	long ret = wait_event_interruptible_timeout(pv->wq, READ_ONCE(pv->up), PV_LINK_TIMEOUT);

	return ret < 0 ? ret : ret ? 0 : -ENODEV;
}

/* ---- 울타리 ---- */

static const char *pv_fence_driver_name(struct dma_fence *f)
{
	return "pocketop-gpu";
}

static const char *pv_fence_timeline_name(struct dma_fence *f)
{
	return "venus";
}

/*
 * 여기서 참이면 DRM 이 오류 없이 끝낸다. 포기한 컨텍스트의 것은 pv_scan_fences 에 맡긴다
 * (앱이 컨텍스트를 포기할 때는 guest_waiting 과 상관없이 깨운다).
 */
static bool pv_fence_signaled(struct dma_fence *base)
{
	bool dead;

	return pv_fence_done(container_of(base, struct pv_fence, base), &dead) && !dead;
}

/* fence_lock 을 쥔 채로 불린다. 거짓을 돌려주면 이미 끝난 것이다. */
static bool pv_fence_enable_signaling(struct dma_fence *base)
{
	struct pv_fence *f = container_of(base, struct pv_fence, base);

	if (!f->armed && !list_empty(&f->node)) {
		f->armed = true;
		atomic_inc(&f->pv->waiters);
	}
	pv_arm(f->pv);
	return !pv_fence_signaled(base);
}

static const struct dma_fence_ops pv_fence_ops = {
	.get_driver_name = pv_fence_driver_name,
	.get_timeline_name = pv_fence_timeline_name,
	.enable_signaling = pv_fence_enable_signaling,
	.signaled = pv_fence_signaled,
};

/* 이 장치의 울타리면 돌려준다 */
struct pv_fence *pv_to_fence(struct pv_dev *pv, struct dma_fence *f)
{
	struct pv_fence *pf = container_of(f, struct pv_fence, base);

	return f->ops == &pv_fence_ops && pf->pv == pv ? pf : NULL;
}

/* pf->lock 을 쥔 채로 부른다: 같은 타임라인의 번호가 보낸 순서와 같아야 한다 */
static struct pv_fence *pv_fence_create(struct pv_dev *pv, struct pv_file *pf, u32 ring)
{
	struct pv_fence *f = kzalloc(sizeof(*f), GFP_KERNEL);

	if (!f)
		return NULL;
	f->pv = pv;
	f->slot = pf->slot;
	f->ring = ring;
	INIT_LIST_HEAD(&f->node);
	dma_fence_init(&f->base, &pv_fence_ops, &pv->fence_lock, pf->fence_ctx + ring,
		       atomic64_inc_return(&pv->fence_id));
	atomic64_inc(&pv->stats.fences);
	return f;
}

/* ---- 창 안의 메모리 ---- */

/*
 * 창의 끝은 컴포지터만 쓴다. 다른 프로그램이 창을 채워도 데스크탑은 그릴 수 있어야 한다: KWin 은 메모리를 한 번 못 받으면
 * 장치를 잃고, Mesa 는 그 장치를 치우다 멎는다. 나중에 온 프로그램이 대신 실패한다.
 */
static uint keep_mb = 64;
module_param(keep_mb, uint, 0644);
MODULE_PARM_DESC(keep_mb, "window space only the compositor may use, at most a sixth of the window (default 64)");

/* 창 밖도 같다. 4K 그림 넉 장쯤 (기본 한도 1GB 의 8분의 1) */
static u64 pv_outside_kept(struct pv_dev *pv)
{
	return pv->outside_max / 8;
}

static u64 pv_window_kept(struct pv_dev *pv)
{
	return min_t(u64, (u64)keep_mb << 20, rounddown(pv->win_size / 6, SZ_2M));
}

/* 지금 창 밖에 잡아도 되는 총량. 앱이 폰의 남은 메모리를 따라 바꾼다 */
static u64 pv_outside_room(struct pv_dev *pv, bool painter)
{
	const u64 now = min(READ_ONCE(pv->ctrl->outside_max), pv->outside_max);
	const u64 kept = painter ? 0 : pv_outside_kept(pv);

	return now > kept ? now - kept : 0;
}

/* 자리를 하나 잡는다. 없으면 -ENOSPC. mm_lock 을 쥔 채로 부른다 */
static int pv_mem_take(struct pv_dev *pv, struct pv_mem *mem)
{
	const bool painter = READ_ONCE(pv->painter) == mem->owner;
	struct pv_stats *s = &pv->stats;
	int ret;

	if (mem->outside) {
		const u64 room = pv_outside_room(pv, painter);

		if (mem->size <= room && s->outside_used <= room - mem->size) {
			s->outside_used += mem->size;
			s->outside_peak = max(s->outside_peak, s->outside_used);
			return 0;
		}
		s->outside_fails++;
		/* 창에는 나눌 수 있는 자리가 없다. 기다려도 생기지 않는 자리라 -ENOSPC 가 아니다 */
		if (mem->shared)
			return -ENOMEM;
		/* 폰의 메모리가 모자란다. 창에 남은 자리라도 준다 */
		mem->outside = false;
	}
	ret = drm_mm_insert_node_in_range(&pv->mm, &mem->node, mem->size, pv->align, 0, PV_OFF_DATA,
					  pv->win_size - pv_window_kept(pv), DRM_MM_INSERT_BEST);
	if (ret == -ENOSPC && painter)
		ret = drm_mm_insert_node_generic(&pv->mm, &mem->node, mem->size, pv->align, 0, DRM_MM_INSERT_BEST);
	if (ret)
		return ret;
	s->window_used += mem->size;
	s->window_peak = max(s->window_peak, s->window_used);
	s->window_reach = max(s->window_reach, mem->node.start + mem->size - PV_OFF_DATA);
	return 0;
}

static struct pv_mem *pv_mem_alloc(struct pv_dev *pv, u64 size, bool outside, bool shared)
{
	struct pv_mem *mem = kzalloc(sizeof(*mem), GFP_KERNEL);
	unsigned long deadline = jiffies + PV_FREE_TIMEOUT;
	int ret;

	if (!mem)
		return ERR_PTR(-ENOMEM);
	mem->size = size;
	mem->outside = outside;
	mem->shared = shared;
	mem->owner = current->tgid;
	get_task_comm(mem->comm, current->group_leader);

	mutex_lock(&pv->mm_lock);
	mem->gen = pv->gen;
	for (;;) {
		pv_reap_freed(pv);
		ret = pv_mem_take(pv, mem);
		/* 앱이 아직 놓지 않은 자리가 있을 때만 기다린다 */
		if (ret != -ENOSPC || !pv->dying || time_after(jiffies, deadline))
			break;
		mutex_unlock(&pv->mm_lock);
		atomic64_inc(&pv->stats.waits);
		msleep(5);
		mutex_lock(&pv->mm_lock);
	}
	if (!ret) {
		ret = xa_alloc_cyclic(&pv->res, &mem->res_id, mem,
				      XA_LIMIT(1, PV_RES_MAX - 1), &pv->res_next, GFP_KERNEL);
		if (ret >= 0)
			ret = 0;
		else
			pv_mem_give_back(pv, mem);
	}
	if (ret)
		pv->stats.alloc_fails++;
	mutex_unlock(&pv->mm_lock);
	if (ret) {
		pr_warn_ratelimited("%s(%d) 에게 줄 GPU 메모리가 없음: %llu 바이트\n", mem->comm, mem->owner, size);
		kfree(mem);
		return ERR_PTR(ret);
	}

	/* 다른 프로그램이 쓰던 내용이 보이지 않게. 창 밖의 것은 앱이 늘 새 메모리로 준다 */
	if (!mem->outside)
		memset(pv->win + mem->node.start, 0, size);
	atomic64_inc(&pv->stats.allocs);
	atomic64_add(size, &pv->stats.alloc_bytes);
	return mem;
}

static void pv_mem_free(struct pv_dev *pv, struct pv_mem *mem)
{
	const u32 id = mem->res_id;
	const u32 gen = mem->gen;
	struct pv_mem *left;

	mutex_lock(&pv->mm_lock);
	mem->dying = true;
	pv->dying++;
	mutex_unlock(&pv->mm_lock);

	/* 보냈으면 앱이 비움 링으로 돌려준다. 앱이 없으면 쥔 쪽도 없으니 바로 되돌린다. */
	if (!pv_send_simple(pv, gen, PV_REQ_RES_DESTROY, 0, id))
		return;
	mutex_lock(&pv->mm_lock);
	/* 이음 스레드가 먼저 되돌렸으면 mem 은 없는 것이고, 같은 번호와 주소가 새 이음의 것일 수 있다 */
	left = xa_load(&pv->res, id);
	if (left == mem && left->gen == gen)
		pv_mem_release(pv, mem);
	mutex_unlock(&pv->mm_lock);
}

static void pv_obj_free(struct drm_gem_object *obj)
{
	struct pv_bo *bo = to_bo(obj);

	if (bo->mem)
		pv_mem_free(to_pv(obj->dev), bo->mem);
	drm_gem_object_release(obj);
	kfree(bo);
}

static int pv_obj_attach(struct drm_gem_object *obj, struct drm_file *file, bool attach)
{
	struct pv_file *pf = file->driver_priv;
	struct pv_mem *mem = to_bo(obj)->mem;

	/* GBM 처럼 컨텍스트 없이 여는 쪽은 자원을 실행에 쓰지 않는다 */
	if (!pf->slot || pf->closed)
		return 0;
	if (mem->gen != pf->gen)
		return -ENODEV;
	return pv_send_simple(to_pv(obj->dev), pf->gen,
			      attach ? PV_REQ_RES_ATTACH : PV_REQ_RES_DETACH, pf->slot, mem->res_id);
}

static int pv_obj_open(struct drm_gem_object *obj, struct drm_file *file)
{
	return pv_obj_attach(obj, file, true);
}

static void pv_obj_close(struct drm_gem_object *obj, struct drm_file *file)
{
	pv_obj_attach(obj, file, false);
}

static int pv_obj_mmap(struct drm_gem_object *obj, struct vm_area_struct *vma)
{
	const unsigned long pgoff = vma->vm_pgoff - drm_vma_node_start(&obj->vma_node);
	const unsigned long pages = vma_pages(vma);
	const phys_addr_t phys = to_pv(obj->dev)->win_phys + to_bo(obj)->mem->node.start;

	if (!(vma->vm_flags & VM_SHARED) || to_bo(obj)->mem->outside)
		return -EINVAL;
	if (pages > obj->size >> PAGE_SHIFT || pgoff > (obj->size >> PAGE_SHIFT) - pages)
		return -EINVAL;

	/* vm_page_prot 는 손대지 않는다 = 보통 메모리, 쓰기 되돌림. 앱의 매핑과 같다. */
	vm_flags_set(vma, VM_DONTEXPAND | VM_DONTDUMP);
	return remap_pfn_range(vma, vma->vm_start, PHYS_PFN(phys) + pgoff,
			       vma->vm_end - vma->vm_start, vma->vm_page_prot);
}

static struct sg_table *pv_obj_sg_table(struct drm_gem_object *obj)
{
	const phys_addr_t phys = to_pv(obj->dev)->win_phys + to_bo(obj)->mem->node.start;
	struct sg_table *sgt;

	if (to_bo(obj)->mem->outside)
		return ERR_PTR(-EINVAL);
	sgt = kmalloc(sizeof(*sgt), GFP_KERNEL);
	if (!sgt)
		return ERR_PTR(-ENOMEM);
	if (sg_alloc_table(sgt, 1, GFP_KERNEL)) {
		kfree(sgt);
		return ERR_PTR(-ENOMEM);
	}
	sg_set_page(sgt->sgl, phys_to_page(phys), obj->size, 0);
	return sgt;
}

static const struct vm_operations_struct pv_vm_ops = {
	.open = drm_gem_vm_open,
	.close = drm_gem_vm_close,
};

static const struct drm_gem_object_funcs pv_obj_funcs = {
	.free = pv_obj_free,
	.open = pv_obj_open,
	.close = pv_obj_close,
	.mmap = pv_obj_mmap,
	.get_sg_table = pv_obj_sg_table,
	.vm_ops = &pv_vm_ops,
};

/* 창에 자리를 잡고 앱에 알린다. 자리는 늘 게스트가 나눈다. outside 면 자리 없이 앱에게 잡아 달라고 한다. shared 면 늘 outside 다. */
struct pv_bo *pv_bo_create(struct pv_dev *pv, size_t size, bool scanout, bool outside, bool shared)
{
	struct pv_req req = {
		.type = PV_REQ_RES_CREATE, .arg1 = size,
		.flags = scanout ? PV_REQ_F_SCANOUT : 0,
	};
	struct pv_bo *bo = kzalloc(sizeof(*bo), GFP_KERNEL);
	int ret;

	if (!bo)
		return ERR_PTR(-ENOMEM);
	bo->base.funcs = &pv_obj_funcs;
	drm_gem_private_object_init(&pv->drm, &bo->base, size);
	bo->mem = pv_mem_alloc(pv, size, outside, shared);
	if (IS_ERR(bo->mem)) {
		ret = PTR_ERR(bo->mem);
		bo->mem = NULL;
		goto err;
	}
	req.res_id = bo->mem->res_id;
	if (bo->mem->outside)
		req.flags |= PV_REQ_F_OUTSIDE | (shared ? PV_REQ_F_SHARED : 0);
	else
		req.arg0 = bo->mem->node.start;
	ret = pv_send(pv, bo->mem->gen, &req, NULL);
	if (!ret)
		return bo;
err:
	drm_gem_object_put(&bo->base);
	return ERR_PTR(ret);
}

/* ---- 컨텍스트 ---- */

/* 앱이 없애기를 끝낸 칸만 다시 쓴다. mm_lock 을 쥔 채로 부른다. */
static u32 pv_slot_take(struct pv_dev *pv)
{
	u32 i;

	for (i = 1; i < PV_CTX_MAX; i++) {
		struct pv_ctx_slot *slot = &pv->slots[i];

		if (test_bit(i, pv->slot_used) ||
		    virt_load_acquire(&slot->destroyed) != pv->slot_destroys[i])
			continue;
		/* 앞 주인의 울타리를 끝내고 나서 번호판을 지운다 */
		pv_scan_fences(pv, false);
		slot->state = PV_CTX_OK;
		memset(slot->done, 0, sizeof(slot->done));
		__set_bit(i, pv->slot_used);
		return i;
	}
	return 0;
}

static int pv_ctx_create(struct pv_dev *pv, struct pv_file *pf, const char *name)
{
	struct pv_req req = { .type = PV_REQ_CTX_CREATE, .arg0 = PV_CAPSET_VENUS };
	u32 gen, slot;
	int ret = pv_wait_link(pv);

	if (ret)
		return ret;
	mutex_lock(&pv->mm_lock);
	gen = pv->gen;
	slot = pv_slot_take(pv);
	mutex_unlock(&pv->mm_lock);
	if (!slot)
		return -EBUSY;

	req.ctx_id = slot;
	req.body_len = strnlen(name, PV_NAME_MAX);
	ret = pv_send(pv, gen, &req, name);
	if (ret)
		return ret; /* 앱이 끊긴 것이라 칸은 다시 이을 때 비워진다 */
	pf->gen = gen;
	WRITE_ONCE(pf->slot, slot);
	return 0;
}

static void pv_ctx_destroy(struct pv_dev *pv, struct pv_file *pf)
{
	mutex_lock(&pf->lock);
	if (pf->slot && !pf->closed) {
		mutex_lock(&pv->mm_lock);
		if (pf->gen == pv->gen) {
			pv->slot_destroys[pf->slot]++;
			__clear_bit(pf->slot, pv->slot_used);
		}
		mutex_unlock(&pv->mm_lock);
		pv_send_simple(pv, pf->gen, PV_REQ_CTX_DESTROY, pf->slot, 0);
		pf->closed = true;
	}
	mutex_unlock(&pf->lock);
}

/* ---- ioctl ---- */

static int pv_getparam_ioctl(struct drm_device *drm, void *data, struct drm_file *file)
{
	struct pv_dev *pv = to_pv(drm);
	struct drm_virtgpu_getparam *param = data;
	int value;

	switch (param->param) {
	case VIRTGPU_PARAM_3D_FEATURES:
		value = pv_wait_link(pv) == 0;
		break;
	case VIRTGPU_PARAM_CAPSET_QUERY_FIX:
	case VIRTGPU_PARAM_RESOURCE_BLOB:
	case VIRTGPU_PARAM_HOST_VISIBLE:
	case VIRTGPU_PARAM_CONTEXT_INIT:
	case VIRTGPU_PARAM_EXPLICIT_DEBUG_NAME:
		value = 1;
		break;
	case VIRTGPU_PARAM_CROSS_DEVICE:
		value = 0;
		break;
	case VIRTGPU_PARAM_SUPPORTED_CAPSET_IDs:
		value = 1 << PV_CAPSET_VENUS;
		break;
	case VIRTGPU_PARAM_BLOB_ALIGNMENT:
		value = pv->align;
		break;
	default:
		return -EINVAL;
	}
	return copy_to_user(u64_to_user_ptr(param->value), &value, sizeof(value)) ? -EFAULT : 0;
}

static int pv_get_caps_ioctl(struct drm_device *drm, void *data, struct drm_file *file)
{
	struct pv_dev *pv = to_pv(drm);
	struct drm_virtgpu_get_caps *args = data;
	int ret;

	if (!args->size || args->cap_set_id != PV_CAPSET_VENUS || args->cap_set_ver)
		return -EINVAL;
	ret = pv_wait_link(pv);
	if (ret)
		return ret;
	return copy_to_user(u64_to_user_ptr(args->addr), pv->capset,
			    min(args->size, pv->capset_size)) ? -EFAULT : 0;
}

static int pv_context_init_ioctl(struct drm_device *drm, void *data, struct drm_file *file)
{
	struct pv_dev *pv = to_pv(drm);
	struct pv_file *pf = file->driver_priv;
	struct drm_virtgpu_context_init *args = data;
	struct drm_virtgpu_context_set_param *params;
	char name[PV_NAME_MAX] = "";
	u64 capset = 0, rings = 0;
	int ret = 0;
	u32 i;

	if (args->num_params > 4)
		return -EINVAL;
	params = memdup_array_user(u64_to_user_ptr(args->ctx_set_params), args->num_params,
				   sizeof(*params));
	if (IS_ERR(params))
		return PTR_ERR(params);

	strscpy(name, current->comm);
	mutex_lock(&pf->lock);
	if (pf->slot) {
		ret = -EEXIST;
		goto out;
	}
	for (i = 0; i < args->num_params && !ret; i++) {
		const u64 value = params[i].value;

		switch (params[i].param) {
		case VIRTGPU_CONTEXT_PARAM_CAPSET_ID:
			if (capset || value != PV_CAPSET_VENUS)
				ret = -EINVAL;
			capset = value;
			break;
		case VIRTGPU_CONTEXT_PARAM_NUM_RINGS:
			if (rings || !value || value > PV_CTX_RINGS)
				ret = -EINVAL;
			rings = value;
			break;
		case VIRTGPU_CONTEXT_PARAM_POLL_RINGS_MASK:
			/* Venus 는 DRM 이벤트를 쓰지 않는다(0 을 준다) */
			if (value)
				ret = -EINVAL;
			break;
		case VIRTGPU_CONTEXT_PARAM_DEBUG_NAME:
			ret = strncpy_from_user(name, u64_to_user_ptr(value), sizeof(name) - 1);
			ret = min(ret, 0);
			break;
		default:
			ret = -EINVAL;
		}
	}
	if (!ret && !capset)
		ret = -EINVAL;
	if (!ret)
		ret = pv_ctx_create(pv, pf, name);
	if (!ret && rings) {
		pf->fence_ctx = dma_fence_context_alloc(rings);
		pf->num_rings = rings;
	}
out:
	mutex_unlock(&pf->lock);
	kfree(params);
	return ret;
}

/* pf->lock 을 쥔 채로 부른다. 앱이 못 하겠다고 한 컨텍스트에는 더 보내지 않는다. */
static int pv_ctx_check(struct pv_dev *pv, struct pv_file *pf)
{
	if (!pf->slot || pf->closed)
		return -EINVAL;
	if (READ_ONCE(pv->slots[pf->slot].state) == PV_CTX_DEAD)
		return -EIO;
	return 0;
}

static int pv_submit(struct pv_dev *pv, struct pv_file *pf, u64 user_cmd, u32 size, u32 ring,
		     struct pv_fence *fence)
{
	struct pv_req req = { .type = PV_REQ_SUBMIT, .ctx_id = pf->slot, .body_len = size, .arg1 = ring };
	void *cmd = NULL;
	int ret;

	if (size > PV_REQ_MAX - sizeof(req))
		return -E2BIG;
	if (size) {
		cmd = vmemdup_user(u64_to_user_ptr(user_cmd), size);
		if (IS_ERR(cmd))
			return PTR_ERR(cmd);
	}
	if (fence) {
		req.flags = PV_REQ_F_FENCE;
		req.arg0 = fence->base.seqno;
		/* 보내기 전에 목록에 넣는다: 보내자마자 앱이 죽어도 끝내 줄 사람이 있다 */
		spin_lock_irq(&pv->fence_lock);
		dma_fence_get(&fence->base);
		list_add_tail(&fence->node, &pv->fences);
		spin_unlock_irq(&pv->fence_lock);
	}
	ret = pv_send(pv, pf->gen, &req, cmd);
	if (ret && fence) {
		spin_lock_irq(&pv->fence_lock);
		if (!list_empty(&fence->node)) {
			list_del_init(&fence->node);
			if (fence->armed)
				atomic_dec(&pv->waiters);
			dma_fence_set_error(&fence->base, ret);
			dma_fence_signal_locked(&fence->base);
			dma_fence_put(&fence->base);
		}
		spin_unlock_irq(&pv->fence_lock);
	}
	kvfree(cmd);
	if (!ret) {
		atomic64_inc(&pv->stats.submits);
		atomic64_add(size, &pv->stats.submit_bytes);
		pv_scan_fences(pv, false);
	}
	return ret;
}

struct pv_out_sync {
	struct drm_syncobj *obj;
	struct dma_fence_chain *chain;
	u64 point;
};

static void pv_out_syncs_free(struct pv_out_sync *syncs, u32 n)
{
	while (n--) {
		dma_fence_chain_free(syncs[n].chain);
		if (syncs[n].obj)
			drm_syncobj_put(syncs[n].obj);
	}
	kvfree(syncs);
}

static struct pv_out_sync *pv_out_syncs_get(struct drm_file *file,
					    struct drm_virtgpu_execbuffer *eb)
{
	const size_t stride = eb->syncobj_stride;
	struct pv_out_sync *syncs;
	u32 i;

	if (!eb->num_out_syncobjs)
		return NULL;
	syncs = kvcalloc(eb->num_out_syncobjs, sizeof(*syncs), GFP_KERNEL);
	if (!syncs)
		return ERR_PTR(-ENOMEM);
	for (i = 0; i < eb->num_out_syncobjs; i++) {
		struct drm_virtgpu_execbuffer_syncobj desc = {};
		int ret = -EINVAL;

		if (copy_from_user(&desc, u64_to_user_ptr(eb->out_syncobjs + i * stride),
				   min(stride, sizeof(desc)))) {
			ret = -EFAULT;
			goto fail;
		}
		if (desc.flags)
			goto fail;
		syncs[i].point = desc.point;
		syncs[i].obj = drm_syncobj_find(file, desc.handle);
		if (!syncs[i].obj)
			goto fail;
		if (desc.point) {
			ret = -ENOMEM;
			syncs[i].chain = dma_fence_chain_alloc();
			if (!syncs[i].chain)
				goto fail;
		}
		continue;
fail:
		pv_out_syncs_free(syncs, eb->num_out_syncobjs);
		return ERR_PTR(ret);
	}
	return syncs;
}

static int pv_execbuffer_ioctl(struct drm_device *drm, void *data, struct drm_file *file)
{
	struct pv_dev *pv = to_pv(drm);
	struct pv_file *pf = file->driver_priv;
	struct drm_virtgpu_execbuffer *eb = data;
	const bool fd_out = eb->flags & VIRTGPU_EXECBUF_FENCE_FD_OUT;
	struct pv_out_sync *syncs;
	struct sync_file *sync_file = NULL;
	struct pv_fence *fence = NULL;
	int fd = -1, ret;
	u32 i;

	/* Venus 가 쓰지 않는 것(들어오는 울타리, 버퍼 목록)은 받지 않는다 */
	if (eb->flags & ~(VIRTGPU_EXECBUF_FENCE_FD_OUT | VIRTGPU_EXECBUF_RING_IDX) ||
	    eb->num_in_syncobjs || eb->num_bo_handles)
		return -EINVAL;
	if (!(eb->flags & VIRTGPU_EXECBUF_RING_IDX) || eb->ring_idx >= pf->num_rings)
		return -EINVAL;

	syncs = pv_out_syncs_get(file, eb);
	if (IS_ERR(syncs))
		return PTR_ERR(syncs);

	mutex_lock(&pf->lock);
	ret = pv_ctx_check(pv, pf);
	if (ret)
		goto out;
	if (fd_out || eb->num_out_syncobjs) {
		fence = pv_fence_create(pv, pf, eb->ring_idx);
		if (!fence) {
			ret = -ENOMEM;
			goto out;
		}
	}
	if (fd_out) {
		ret = fd = get_unused_fd_flags(O_CLOEXEC);
		if (fd < 0)
			goto out;
		sync_file = sync_file_create(&fence->base);
		if (!sync_file) {
			ret = -ENOMEM;
			goto out;
		}
	}
	ret = pv_submit(pv, pf, eb->command, eb->size, eb->ring_idx, fence);
	if (ret)
		goto out;

	if (fence) {
		WRITE_ONCE(pf->last_ring, eb->ring_idx);
		WRITE_ONCE(pf->last_fence, fence->base.seqno);
	}
	if (fd_out) {
		fd_install(fd, sync_file->file);
		eb->fence_fd = fd;
		sync_file = NULL;
		fd = -1;
	}
	for (i = 0; i < eb->num_out_syncobjs; i++) {
		if (syncs[i].chain)
			drm_syncobj_add_point(syncs[i].obj, syncs[i].chain, &fence->base,
					      syncs[i].point);
		else
			drm_syncobj_replace_fence(syncs[i].obj, &fence->base);
		syncs[i].chain = NULL;
	}
out:
	mutex_unlock(&pf->lock);
	if (sync_file)
		fput(sync_file->file);
	if (fd >= 0)
		put_unused_fd(fd);
	if (fence)
		dma_fence_put(&fence->base);
	if (syncs)
		pv_out_syncs_free(syncs, eb->num_out_syncobjs);
	return ret;
}

static int pv_create_blob_ioctl(struct drm_device *drm, void *data, struct drm_file *file)
{
	struct pv_dev *pv = to_pv(drm);
	struct pv_file *pf = file->driver_priv;
	struct drm_virtgpu_resource_create_blob *args = data;
	/* "다른 장치와 나눠 쓴다": 앱의 영상 해독이 그림을 쓸 자원. 여는 쪽은 그리지 않으므로 컨텍스트가 없어도 된다 */
	const bool shared = args->blob_flags & VIRTGPU_BLOB_FLAG_USE_CROSS_DEVICE;
	struct pv_bo *bo;
	bool outside;
	int ret = 0;

	if (args->blob_mem != VIRTGPU_BLOB_MEM_HOST3D ||
	    args->blob_flags & ~(VIRTGPU_BLOB_FLAG_USE_MAPPABLE | VIRTGPU_BLOB_FLAG_USE_SHAREABLE |
				 VIRTGPU_BLOB_FLAG_USE_CROSS_DEVICE))
		return -EINVAL;
	if (shared && (args->blob_flags & VIRTGPU_BLOB_FLAG_USE_MAPPABLE || args->cmd_size || !pv->outside_max || !pv->share))
		return -EINVAL;
	if (!args->size || args->size > max_t(u64, pv->win_size, pv->outside_max) || !IS_ALIGNED(args->size, pv->align) ||
	    args->cmd_size % 4)
		return -EINVAL;

	mutex_lock(&pf->lock);
	if (!shared)
		ret = pv_ctx_check(pv, pf);
	/* 딸려 온 명령은 만들기보다 먼저 실행된다 */
	if (!ret && args->cmd_size)
		ret = pv_submit(pv, pf, args->cmd, args->cmd_size, 0, NULL);
	mutex_unlock(&pf->lock);
	if (ret)
		return ret;

	/*
	 * blob_id 가 가리키는 앱 쪽 메모리는 아직 없다: 기능 묶음의 use_guest_vram 을 본 Mesa 가
	 * 이 자원을 들여(import) 만든다.
	 */
	/* 볼 수 있어야 한다는 말이 없으면 창의 자리를 쓰지 않는다 */
	outside = pv->outside_max && !(args->blob_flags & VIRTGPU_BLOB_FLAG_USE_MAPPABLE);
	bo = pv_bo_create(pv, args->size, !shared && pv_is_scanout(pv, args->blob_flags), outside, shared);
	if (IS_ERR(bo))
		return PTR_ERR(bo);
	bo->blob_mem = args->blob_mem;
	ret = drm_gem_handle_create(file, &bo->base, &args->bo_handle);
	args->res_handle = bo->mem->res_id;
	drm_gem_object_put(&bo->base);
	return ret;
}

static int pv_resource_info_ioctl(struct drm_device *drm, void *data, struct drm_file *file)
{
	struct drm_virtgpu_resource_info *args = data;
	struct drm_gem_object *obj = drm_gem_object_lookup(file, args->bo_handle);

	if (!obj)
		return -ENOENT;
	args->size = obj->size;
	args->res_handle = to_bo(obj)->mem->res_id;
	args->blob_mem = to_bo(obj)->blob_mem;
	drm_gem_object_put(obj);
	return 0;
}

static int pv_map_ioctl(struct drm_device *drm, void *data, struct drm_file *file)
{
	struct drm_virtgpu_map *args = data;
	struct drm_gem_object *obj = drm_gem_object_lookup(file, args->handle);
	bool outside;

	if (!obj)
		return -ENOENT;
	outside = to_bo(obj)->mem->outside;
	drm_gem_object_put(obj);
	if (outside)
		return -EINVAL;
	return drm_gem_dumb_map_offset(file, drm, args->handle, &args->offset);
}

static const struct drm_ioctl_desc pv_ioctls[] = {
	DRM_IOCTL_DEF_DRV(VIRTGPU_MAP, pv_map_ioctl, DRM_RENDER_ALLOW),
	DRM_IOCTL_DEF_DRV(VIRTGPU_EXECBUFFER, pv_execbuffer_ioctl, DRM_RENDER_ALLOW),
	DRM_IOCTL_DEF_DRV(VIRTGPU_GETPARAM, pv_getparam_ioctl, DRM_RENDER_ALLOW),
	DRM_IOCTL_DEF_DRV(VIRTGPU_RESOURCE_INFO, pv_resource_info_ioctl, DRM_RENDER_ALLOW),
	DRM_IOCTL_DEF_DRV(VIRTGPU_GET_CAPS, pv_get_caps_ioctl, DRM_RENDER_ALLOW),
	DRM_IOCTL_DEF_DRV(VIRTGPU_RESOURCE_CREATE_BLOB, pv_create_blob_ioctl, DRM_RENDER_ALLOW),
	DRM_IOCTL_DEF_DRV(VIRTGPU_CONTEXT_INIT, pv_context_init_ioctl, DRM_RENDER_ALLOW),
};

/* ---- 장치 ---- */

static int pv_open(struct drm_device *drm, struct drm_file *file)
{
	struct pv_file *pf = kzalloc(sizeof(*pf), GFP_KERNEL);

	if (!pf)
		return -ENOMEM;
	mutex_init(&pf->lock);
	file->driver_priv = pf;
	return 0;
}

static void pv_postclose(struct drm_device *drm, struct drm_file *file)
{
	kfree(file->driver_priv);
}

/* 컨텍스트를 자원보다 먼저 없앤다. 거꾸로면 앱이 쓰는 링의 자원이 먼저 빠져 오류로 보인다. */
static int pv_release(struct inode *inode, struct file *filp)
{
	struct drm_file *file = filp->private_data;

	pv_ctx_destroy(to_pv(file->minor->dev), file->driver_priv);
	return drm_release(inode, filp);
}

/* 앱의 렌더러가 죽었거나 이 컨텍스트를 포기했다. 다시 이어져도 옛 컨텍스트는 돌아오지 않는다. */
static bool pv_file_lost(struct pv_dev *pv, struct pv_file *pf)
{
	const u32 slot = READ_ONCE(pf->slot);

	return slot && (!READ_ONCE(pv->up) || READ_ONCE(pv->gen) != pf->gen ||
			READ_ONCE(pv->slots[slot].state) == PV_CTX_DEAD);
}

/*
 * 자기 전에 잠깐 마지막 울타리를 지켜본다: 끝남은 창에 바로 보이므로, 그 안에 끝나면 앱이 깨우고 vCPU 가 깨어나는
 * 시간(폰에서 0.1~수 ms)이 없다. 대신 그동안 CPU 하나를 쓴다.
 */
static uint wait_spin_us;
module_param(wait_spin_us, uint, 0644);
MODULE_PARM_DESC(wait_spin_us, "watch the newest fence this long before sleeping in a syncobj wait (default 0)");

static void pv_spin_wait(struct pv_dev *pv, struct pv_file *pf)
{
	const u32 slot = READ_ONCE(pf->slot);
	const u64 fence = READ_ONCE(pf->last_fence);
	const u64 until = ktime_get_ns() + min(wait_spin_us, 20000u) * 1000ull;

	if (!slot || !fence || !READ_ONCE(pv->up))
		return;
	while (virt_load_acquire(&pv->slots[slot].done[READ_ONCE(pf->last_ring)]) < fence &&
	       ktime_get_ns() < until && !need_resched() && !signal_pending(current))
		cpu_relax();
}

/*
 * DRM 은 오류로 끝난 울타리도 "끝남" 으로만 알린다. 그대로 두면 Mesa 의 vkWaitForFences 가 성공을
 * 돌려주고 프로그램은 그려지지 않은 그림을 쓴다. 잃은 컨텍스트의 기다리기와 묻기를 실패로 바꾸면
 * Mesa 가 VK_ERROR_DEVICE_LOST 를 낸다.
 */
static long pv_ioctl(struct file *filp, unsigned int cmd, unsigned long arg)
{
	struct drm_file *file = filp->private_data;
	const unsigned int nr = DRM_IOCTL_NR(cmd);
	long ret;

	if (wait_spin_us && (nr == DRM_IOCTL_NR(DRM_IOCTL_SYNCOBJ_WAIT) ||
			     nr == DRM_IOCTL_NR(DRM_IOCTL_SYNCOBJ_TIMELINE_WAIT)))
		pv_spin_wait(to_pv(file->minor->dev), file->driver_priv);
	ret = drm_ioctl(filp, cmd, arg);
	if (ret)
		return ret;
	switch (DRM_IOCTL_NR(cmd)) {
	case DRM_IOCTL_NR(DRM_IOCTL_SYNCOBJ_WAIT):
	case DRM_IOCTL_NR(DRM_IOCTL_SYNCOBJ_TIMELINE_WAIT):
	case DRM_IOCTL_NR(DRM_IOCTL_SYNCOBJ_QUERY):
		return pv_file_lost(to_pv(file->minor->dev), file->driver_priv) ? -EIO : 0;
	}
	return 0;
}

static const struct file_operations pv_fops = {
	.owner = THIS_MODULE,
	.open = drm_open,
	.release = pv_release,
	.unlocked_ioctl = pv_ioctl,
	.poll = drm_poll,
	.read = drm_read,
	.llseek = noop_llseek,
	.mmap = drm_gem_mmap,
	.fop_flags = FOP_UNSIGNED_OFFSET,
};

static const struct drm_driver pv_driver = {
	.driver_features = DRIVER_GEM | DRIVER_RENDER | DRIVER_SYNCOBJ | DRIVER_SYNCOBJ_TIMELINE |
			   DRIVER_MODESET | DRIVER_ATOMIC | DRIVER_CURSOR_HOTSPOT,
	.open = pv_open,
	.postclose = pv_postclose,
	.fops = &pv_fops,
	.ioctls = pv_ioctls,
	.num_ioctls = ARRAY_SIZE(pv_ioctls),
	.dumb_create = pv_dumb_create,
	/* Mesa 가 이 이름과 큰 판 0 으로 Venus 를 고른다 */
	.name = "virtio_gpu",
	.desc = "Pocketop shared window GPU",
	.date = "20261230",
	.major = 0,
	.minor = 1,
};

static ssize_t stats_show(struct device *dev, struct device_attribute *attr, char *buf)
{
	struct pv_dev *pv = dev_get_drvdata(dev);
	struct pv_stats *s = &pv->stats;
	struct pv_beats *b = &pv->pipes[PV_SCREEN_MAIN].beats, *b2 = &pv->pipes[PV_SCREEN_SECOND].beats;
	unsigned long id, total = 0, ctxs;
	u64 bytes, alloc_fails, peak, reach, out, out_peak, out_fails, hole = 0, start, end;
	struct drm_mm_node *node;
	struct pv_mem *mem;

	pv_scan(pv);
	mutex_lock(&pv->mm_lock);
	xa_for_each(&pv->res, id, mem)
		total++;
	drm_mm_for_each_hole(node, &pv->mm, start, end)
		hole = max(hole, end - start);
	bytes = s->window_used;
	out = s->outside_used;
	out_peak = s->outside_peak;
	out_fails = s->outside_fails;
	ctxs = bitmap_weight(pv->slot_used, PV_CTX_MAX);
	alloc_fails = s->alloc_fails;
	peak = s->window_peak;
	reach = s->window_reach;
	mutex_unlock(&pv->mm_lock);
	return sysfs_emit(buf,
		"link=%d gen=%u contexts=%lu resources=%lu dying=%u window_bytes=%llu window_size=%zu\n"
		"requests=%lld kicks_sent=%lld wakes=%lld submits=%lld submit_bytes=%lld fences=%lld\n"
		"window_hole=%llu window_kept=%llu outside_bytes=%llu outside_peak=%llu outside_max=%llu outside_fails=%llu\n"
		"allocs=%lld alloc_bytes=%lld alloc_waits=%lld alloc_fails=%llu window_peak=%llu window_reach=%llu\n"
		"flips=%lld late_vblanks=%lld flip_timeouts=%lld missed_idle=%lld missed_fence=%lld missed_app=%lld\n"
		"second_flips=%lld second_late_vblanks=%lld second_flip_timeouts=%lld second_missed_idle=%lld second_missed_fence=%lld second_missed_app=%lld\n",
		pv->up, pv->gen, ctxs ? ctxs - 1 : 0, total - pv->dying, pv->dying, bytes, pv->win_size - PV_OFF_DATA,
		atomic64_read(&s->requests), atomic64_read(&s->kicks_sent), atomic64_read(&s->wakes),
		atomic64_read(&s->submits), atomic64_read(&s->submit_bytes), atomic64_read(&s->fences),
		hole, pv_window_kept(pv), out, out_peak, pv_outside_room(pv, true), out_fails,
		atomic64_read(&s->allocs), atomic64_read(&s->alloc_bytes), atomic64_read(&s->waits),
		alloc_fails, peak, reach,
		atomic64_read(&b->flips), atomic64_read(&b->late_vblanks), atomic64_read(&b->flip_timeouts),
		atomic64_read(&b->missed_idle), atomic64_read(&b->missed_fence), atomic64_read(&b->missed_app),
		atomic64_read(&b2->flips), atomic64_read(&b2->late_vblanks), atomic64_read(&b2->flip_timeouts),
		atomic64_read(&b2->missed_idle), atomic64_read(&b2->missed_fence), atomic64_read(&b2->missed_app));
}
static DEVICE_ATTR_RO(stats);

/* 프로그램마다 쥔 것: <pid> <이름> 창 <KB> <개수> 밖 <KB> <개수>. 만든 프로그램의 몫으로 센다 */
struct pv_share {
	pid_t owner;
	char comm[TASK_COMM_LEN];
	u64 bytes[2];
	u32 count[2];
};

#define PV_SHARES 48

static ssize_t programs_show(struct device *dev, struct device_attribute *attr, char *buf)
{
	struct pv_dev *pv = dev_get_drvdata(dev);
	struct pv_share *shares = kcalloc(PV_SHARES, sizeof(*shares), GFP_KERNEL);
	struct pv_mem *mem;
	unsigned long id;
	u32 n = 0, i;
	int len = 0;

	if (!shares)
		return -ENOMEM;
	pv_scan(pv);
	mutex_lock(&pv->mm_lock);
	xa_for_each(&pv->res, id, mem) {
		for (i = 0; i < n && shares[i].owner != mem->owner; i++)
			;
		if (i == PV_SHARES)
			i--; /* 넘친 것은 마지막 줄에 모은다 */
		if (i == n) {
			shares[n].owner = mem->owner;
			strscpy(shares[n++].comm, mem->comm);
		}
		shares[i].bytes[mem->outside] += mem->size;
		shares[i].count[mem->outside]++;
	}
	mutex_unlock(&pv->mm_lock);
	for (i = 0; i < n; i++)
		len += sysfs_emit_at(buf, len, "%d %s window_kb=%llu n=%u outside_kb=%llu n=%u\n", shares[i].owner,
				     shares[i].comm, shares[i].bytes[0] >> 10, shares[i].count[0],
				     shares[i].bytes[1] >> 10, shares[i].count[1]);
	kfree(shares);
	return len;
}
static DEVICE_ATTR_RO(programs);

static struct attribute *pv_attrs[] = { &dev_attr_stats.attr, &dev_attr_programs.attr, NULL };
ATTRIBUTE_GROUPS(pv);

static int pv_probe(struct platform_device *pdev)
{
	struct pv_dev *pv = devm_drm_dev_alloc(&pdev->dev, &pv_driver, struct pv_dev, drm);
	int ret;

	BUILD_BUG_ON(sizeof(struct pv_req) != 40 || sizeof(struct pv_ctx_slot) != 1024 ||
		     sizeof(struct pv_disp) != 128 || sizeof(struct pv_flip) != 40);
	if (IS_ERR(pv))
		return PTR_ERR(pv);
	ret = pocketop_window_get(&pv->win_phys, &pv->win_size);
	if (ret) {
		pr_err("창이 없음. 커널 인자 pocketop_window 를 본다\n");
		return ret;
	}
	if (pv->win_size <= PV_OFF_DATA)
		return -EINVAL;

	pv->win = phys_to_virt(pv->win_phys);
	pv->ctrl = pv->win + PV_OFF_CTRL;
	pv->slots = pv->win + PV_OFF_CTX;
	pv->pipes[PV_SCREEN_MAIN].disp = pv->win + PV_OFF_DISP;
	pv->pipes[PV_SCREEN_SECOND].disp = pv->win + PV_OFF_DISP2;
	pv->pipes[PV_SCREEN_MAIN].mode = pv->win + PV_OFF_MODE;
	pv->pipes[PV_SCREEN_SECOND].mode = pv->win + PV_OFF_MODE2;
	pv->align = PAGE_SIZE;
	mutex_init(&pv->ring_lock);
	mutex_init(&pv->mm_lock);
	spin_lock_init(&pv->fence_lock);
	INIT_LIST_HEAD(&pv->fences);
	init_waitqueue_head(&pv->wq);
	init_waitqueue_head(&pv->link_wq);
	xa_init_flags(&pv->res, XA_FLAGS_ALLOC1);
	drm_mm_init(&pv->mm, PV_OFF_DATA, pv->win_size - PV_OFF_DATA);
	platform_set_drvdata(pdev, pv);

	ret = pv_display_init(pv);
	if (!ret)
		ret = pv_link_start(pv);
	if (ret)
		goto err_mm;
	ret = drm_dev_register(&pv->drm, 0);
	if (ret)
		goto err_link;
	pr_info("창 %pa, %zu MB. vsock %u 에서 앱을 기다림\n", &pv->win_phys, pv->win_size >> 20,
		PV_VSOCK_PORT);
	return 0;

err_link:
	pv_link_stop(pv);
err_mm:
	drm_mm_takedown(&pv->mm);
	return ret;
}

static struct platform_driver pv_platform_driver = {
	/* 떼는 길은 만들지 않는다: 쓰는 프로그램이 매핑을 쥔 채 남는다. 모듈은 VM 이 꺼질 때까지 산다. */
	.driver = { .name = "pocketop-gpu", .dev_groups = pv_groups, .suppress_bind_attrs = true },
};

static int __init pv_init(void)
{
	return PTR_ERR_OR_ZERO(platform_create_bundle(&pv_platform_driver, pv_probe, NULL, 0, NULL, 0));
}
module_init(pv_init);

MODULE_DESCRIPTION("Pocketop shared window GPU");
MODULE_LICENSE("GPL");
MODULE_INFO(pocketop_venus_proto, PV_VERSION_TEXT);
MODULE_IMPORT_NS(DMA_BUF);
