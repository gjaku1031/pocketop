/* SPDX-License-Identifier: MIT */
/*
 * 시험용: QEMU 게스트의 RAM 파일에서 창을 열고, 앱 대신 렌더러를 돌린다.
 *   venus-host <RAM 파일> <창의 파일 안 자리> <창의 크기> <게스트 CID> [화면 [PNG 폴더]]
 * 화면은 1280x800@60 꼴이다(자세히는 fake-screen.h). SIGHUP 이면 <PNG 폴더>/second 를 읽어 둘째 화면을 그 꼴로 다시 꽂거나, off 면 뺀다.
 * SIGQUIT 이면 <PNG 폴더>/main 을 읽어 모니터를 그 꼴로 갈아 끼운다. @75 처럼 주사율만 있으면 그것만 바꾼다.
 * 환경 변수 PV_SPIN_US, PV_RING_IDLE_US, PV_LEAD_US 는 pocketop_venus_config 의 같은 이름의 값이고,
 * PV_OUTSIDE_MB 는 outside_max, PV_OWN_FLOOR_MB 와 PV_OWN_HARD_MB 는 own_floor 와 own_hard, PV_HEAP_MB 는 heap_max 다. PV_SHARE 를 주면 그 이름의 추상 유닉스 소켓에서 pocketop_venus_share 를 대신 부른다
 * (앱의 :gpu 가 :video 에 하는 일): 자원 번호 4바이트를 받아 [상태 4바이트][0 4바이트][크기 8바이트] 와 파일 하나를 준다.
 * PV_VULKAN 은 vulkan_driver 다.
 * 5초마다, 그리고 끝날 때 통계 한 줄(화면이 있으면 SCREEN 줄도)을 낸다. SIGUSR1 이면 바로 낸다. SIGUSR2 이면
 * 지금 보이는 장을 <PNG 폴더>/screen-<장>.png 로 뜬다. SIGTERM 이면 멈추고 끝내며 마지막 장을 last.png 로 남긴다.
 */
#include <errno.h>
#include <fcntl.h>
#include <dirent.h>
#include <malloc.h>
#include <pthread.h>
#include <signal.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>
#include <linux/vm_sockets.h>

#include "fake-screen.h"
#include "pocketop_venus.h"

static void on_log(void *user, const char *line)
{
	(void)user;
	fprintf(stderr, "[venus] %s\n", line);
}

static void on_stopped(void *user, const char *reason)
{
	(void)user;
	fprintf(stderr, "[venus] stopped: %s\n", reason);
	kill(getpid(), SIGTERM);
}

static int entries(const char *dir)
{
	DIR *d = opendir(dir);
	int n = -2; /* . 과 .. */

	while (d && readdir(d))
		n++;
	if (d)
		closedir(d);
	return n;
}

/* 새는 것을 보려고: heap 은 지금 할당돼 있는 양(MALLOC_ARENA_MAX=1 로 돌릴 때 모두), maps 는 매핑 수 */
static void print_process(void)
{
	const struct mallinfo2 heap = mallinfo2();
	FILE *f = fopen("/proc/self/maps", "r");
	long maps = 0, total = 0, rss = 0;

	for (int c; f && (c = getc(f)) != EOF;)
		maps += c == '\n';
	if (f)
		fclose(f);
	f = fopen("/proc/self/statm", "r");
	if (f) {
		if (fscanf(f, "%ld %ld", &total, &rss) != 2)
			rss = 0;
		fclose(f);
	}
	printf(" heap_kb=%zu maps=%ld fds=%d threads=%d rss_kb=%ld\n", (heap.uordblks + heap.hblkhd) / 1024, maps,
	       entries("/proc/self/fd"), entries("/proc/self/task"), rss * (sysconf(_SC_PAGESIZE) / 1024));
}

static void print_stats(struct pocketop_venus *venus)
{
	static char text[8192];
	struct pocketop_venus_stats s;

	pocketop_venus_get_stats(venus, &s);
	printf("STATS requests=%llu submits=%llu copied_bytes=%llu fences=%llu sleeps=%llu "
	       "wakes_received=%llu wakes_sent=%llu dead=%llu contexts=%u stuck=%u resources=%u resource_bytes=%llu outside_bytes=%llu "
	       "direct_frames=%llu copied_frames=%llu",
	       (unsigned long long)s.requests, (unsigned long long)s.submits,
	       (unsigned long long)s.copied_bytes, (unsigned long long)s.fences,
	       (unsigned long long)s.sleeps, (unsigned long long)s.wakes_received,
	       (unsigned long long)s.wakes_sent, (unsigned long long)s.dead_contexts, s.contexts,
	       s.stuck_contexts, s.resources, (unsigned long long)s.resource_bytes,
	       (unsigned long long)s.outside_bytes, (unsigned long long)s.direct_frames, (unsigned long long)s.copied_frames);
	print_process();
	fake_screen_print(&fake_main);
	fake_screen_print(&fake_second);
	pocketop_venus_describe(venus, text, sizeof(text));
	printf("%s\n", text);
	fflush(stdout);
}

static int32_t env_number(const char *name)
{
	const char *value = getenv(name);

	return value ? atoi(value) : 0;
}

static int connect_guest(unsigned cid)
{
	const struct sockaddr_vm addr = {
		.svm_family = AF_VSOCK, .svm_cid = cid, .svm_port = POCKETOP_VENUS_VSOCK_PORT,
	};

	/* 게스트가 아직 부팅 중일 수 있다 */
	for (int i = 0; i < 1200; i++) {
		int fd = socket(AF_VSOCK, SOCK_STREAM | SOCK_CLOEXEC, 0);

		if (fd < 0)
			return -1;
		if (!connect(fd, (const struct sockaddr *)&addr, sizeof(addr)))
			return fd;
		close(fd);
		usleep(100 * 1000);
	}
	return -1;
}

struct share_reply {
	int32_t status;
	uint32_t pad;
	uint64_t size;
};

static struct pocketop_venus *share_venus;

static void *share_serve(void *arg)
{
	const int s = (int)(intptr_t)arg;
	uint32_t res_id;

	while (recv(s, &res_id, sizeof(res_id), MSG_WAITALL) == sizeof(res_id)) {
		struct share_reply reply = { 0 };
		const int fd = pocketop_venus_share(share_venus, res_id, &reply.size);
		struct iovec iov = { &reply, sizeof(reply) };
		char control[CMSG_SPACE(sizeof(int))] = { 0 };
		struct msghdr msg = { .msg_iov = &iov, .msg_iovlen = 1 };

		reply.status = fd < 0 ? -1 : 0;
		if (fd >= 0) {
			msg.msg_control = control;
			msg.msg_controllen = sizeof(control);
			struct cmsghdr *c = CMSG_FIRSTHDR(&msg);

			c->cmsg_level = SOL_SOCKET;
			c->cmsg_type = SCM_RIGHTS;
			c->cmsg_len = CMSG_LEN(sizeof(int));
			memcpy(CMSG_DATA(c), &fd, sizeof(fd));
		}
		const ssize_t sent = sendmsg(s, &msg, MSG_NOSIGNAL);

		if (fd >= 0)
			close(fd);
		if (sent != sizeof(reply))
			break;
	}
	close(s);
	return NULL;
}

static void *share_accept(void *arg)
{
	pthread_t t;

	for (int s; (s = accept((int)(intptr_t)arg, NULL, NULL)) >= 0;)
		if (pthread_create(&t, NULL, share_serve, (void *)(intptr_t)s))
			close(s);
		else
			pthread_detach(t);
	return NULL;
}

static bool share_start(struct pocketop_venus *venus, const char *name)
{
	struct sockaddr_un addr = { .sun_family = AF_UNIX };
	const size_t len = strlen(name);
	const int s = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
	pthread_t t;

	if (len > sizeof(addr.sun_path) - 2)
		return false;
	memcpy(addr.sun_path + 1, name, len);
	share_venus = venus;
	return !bind(s, (struct sockaddr *)&addr, offsetof(struct sockaddr_un, sun_path) + 1 + len) && !listen(s, 8) &&
	       !pthread_create(&t, NULL, share_accept, (void *)(intptr_t)s);
}

static bool read_line(const char *dir, const char *name, char *text, size_t size)
{
	char path[512];
	FILE *f;

	snprintf(path, sizeof(path), "%s/%s", dir, name);
	f = fopen(path, "r");
	text[0] = 0;
	if (!f || !fgets(text, (int)size, f))
		perror(path);
	if (f)
		fclose(f);
	text[strcspn(text, "\n")] = 0;
	return text[0];
}

/* 모니터를 <dir>/main 에 적힌 대로 */
static void change_main(struct pocketop_venus *venus, const char *dir)
{
	char text[128];

	if (!read_line(dir, "main", text, sizeof(text)))
		return;
	fprintf(stderr, "[venus-host] 모니터 %s%s\n", text, fake_screen_change(&fake_main, text) ? "" : " 로 바꾸지 못함");
	print_stats(venus);
}

/* 둘째 화면을 <dir>/second 에 적힌 대로 */
static void change_second(struct pocketop_venus *venus, const char *dir)
{
	char text[128];

	read_line(dir, "second", text, sizeof(text));
	fake_screen_stop(&fake_second);
	if (!strcmp(text, "off") || (fake_screen_parse(&fake_second, text, dir) && fake_screen_start(&fake_second, venus)))
		fprintf(stderr, "[venus-host] 둘째 화면 %s\n", text);
	else
		fprintf(stderr, "[venus-host] 둘째 화면을 켜지 못함: %s\n", text);
}

int main(int argc, char **argv)
{
	struct pocketop_venus_config config = { .log = on_log, .stopped = on_stopped };
	struct pocketop_venus *venus;
	sigset_t set;
	int ram, sig;

	if (argc < 5 || (argc > 5 && !fake_screen_parse(&fake_main, argv[5], argc > 6 ? argv[6] : NULL))) {
		fprintf(stderr, "usage: %s <ram-file> <window-offset> <window-size> <guest-cid> [[check:][direct:]WxH@Hz[:buffers[:lag-ms]] [png-dir]]\n",
			argv[0]);
		return 2;
	}
	config.display = fake_screen_config(&fake_main);
	config.spin_us = env_number("PV_SPIN_US");
	config.ring_idle_us = env_number("PV_RING_IDLE_US");
	config.vulkan_driver = getenv("PV_VULKAN");
	config.outside_max = (uint64_t)env_number("PV_OUTSIDE_MB") << 20;
	config.own_floor = (uint64_t)env_number("PV_OWN_FLOOR_MB") << 20;
	config.own_hard = (uint64_t)env_number("PV_OWN_HARD_MB") << 20;
	config.heap_max = (uint64_t)env_number("PV_HEAP_MB") << 20;
	/* 멈췄을 때 시험 스크립트가 gdb 로 들여다본다 */
	prctl(PR_SET_PTRACER, PR_SET_PTRACER_ANY, 0, 0, 0);
	sigemptyset(&set);
	sigaddset(&set, SIGTERM);
	sigaddset(&set, SIGINT);
	sigaddset(&set, SIGUSR1);
	sigaddset(&set, SIGUSR2);
	sigaddset(&set, SIGHUP);
	sigaddset(&set, SIGQUIT);
	pthread_sigmask(SIG_BLOCK, &set, NULL);

	config.window_size = strtoull(argv[3], NULL, 0);
	ram = open(argv[1], O_RDWR | O_CLOEXEC);
	config.window = mmap(NULL, config.window_size, PROT_READ | PROT_WRITE, MAP_SHARED, ram,
			     (off_t)strtoull(argv[2], NULL, 0));
	if (ram < 0 || config.window == MAP_FAILED) {
		perror(argv[1]);
		return 1;
	}
	config.fd = connect_guest((unsigned)strtoul(argv[4], NULL, 0));
	if (config.fd < 0) {
		perror("vsock");
		return 1;
	}
	venus = pocketop_venus_start(&config);
	close(config.fd);
	if (!venus)
		return 1;
	fake_screen_start(&fake_main, venus);
	if (getenv("PV_SHARE") && !share_start(venus, getenv("PV_SHARE"))) {
		perror("PV_SHARE");
		return 1;
	}
	printf("READY\n");
	fflush(stdout);

	do {
		const struct timespec period = { .tv_sec = 5 };

		sig = sigtimedwait(&set, NULL, &period);
		if (sig == SIGUSR2) {
			fake_screen_shoot(&fake_main);
			fake_screen_shoot(&fake_second);
		} else if (sig == SIGHUP) {
			if (argc > 6)
				change_second(venus, argv[6]);
		} else if (sig == SIGQUIT) {
			if (argc > 6)
				change_main(venus, argv[6]);
		} else {
			print_stats(venus);
		}
	} while (sig < 0 || sig == SIGUSR1 || sig == SIGUSR2 || sig == SIGHUP || sig == SIGQUIT);
	fake_screen_stop(&fake_second);
	fake_screen_stop(&fake_main);
	/* 앱은 여기서 프로세스를 끝낸다. 시험에서는 실패다. */
	if (!pocketop_venus_stop(venus))
		_exit(3);
	return 0;
}
