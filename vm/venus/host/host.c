/* SPDX-License-Identifier: MIT */
/*
 * 앱 안의 Venus 렌더러: 요청 링을 읽어 컨텍스트마다의 일꾼에게 나눈다.
 *
 * 스레드
 *   배차 하나  링을 읽고 검사한다. 자원표와 컨텍스트표를 혼자 만진다.
 *   일꾼 여럿  컨텍스트마다 하나 (ctx.c). virglrenderer 의 큐·링 스레드가 그 아래 더 있다.
 *   화면마다   화면을 준 때만 (display.c). 모니터는 시작할 때 있고 도는 동안 바뀔 수 있다. 폰의 화면은 도는 동안 앱이 켜고 끈다
 *
 * 창은 믿지 않는다. 게스트가 쓴 값은 한 번 베껴 와서 검사하고, 앱이 쓰는 값은 되읽지 않는다.
 * 형식과 순서: vm/venus/PROTOCOL.md
 */
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>

#include "host.h"
#include "vkr_device_memory.h"
#include "vkr_renderer.h"
#include "vkr_ring.h"

#define DEFAULT_SPIN_US 200
#define HELLO_TIMEOUT_MS 5000
#define DEFAULT_OUTSIDE_MAX (1024ull << 20)

/* 산출물에서 통로의 판을 읽는 글 (vm/kit.sh). 모듈의 modinfo 와 같은 꼴이다 */
__attribute__((used)) static const char g_proto_version[] = "pocketop_venus_proto=" PV_VERSION_TEXT;

static atomic_flag g_running = ATOMIC_FLAG_INIT;
static struct pv_host *_Atomic g_log_host;

void pv_log(struct pv_host *host, const char *fmt, ...)
{
	char line[512];
	va_list ap;

	va_start(ap, fmt);
	vsnprintf(line, sizeof(line), fmt, ap);
	va_end(ap);
	line[strcspn(line, "\n")] = '\0';
	if (host && host->config.log)
		host->config.log(host->config.user, line);
	else
		fprintf(stderr, "pocketop-venus: %s\n", line);
}

uint64_t pv_now_ns(void)
{
	struct timespec ts;

	clock_gettime(CLOCK_MONOTONIC, &ts);
	return ts.tv_sec * 1000000000ull + ts.tv_nsec;
}

static void virgl_log(enum virgl_log_level_flags level, const char *message, void *user)
{
	(void)level;
	(void)user;
	pv_log(atomic_load(&g_log_host), "virgl: %s", message);
}

/* ---- 깨우기 ---- */

void pv_notify_guest(struct pv_host *host, bool force)
{
	const uint8_t byte = 1;

	__atomic_thread_fence(__ATOMIC_SEQ_CST);
	if (!force) {
		if (!__atomic_load_n(&host->ctrl->guest_waiting, __ATOMIC_RELAXED) ||
		    !__atomic_exchange_n(&host->ctrl->guest_waiting, 0, __ATOMIC_SEQ_CST))
			return;
	}
	/* 버퍼가 차 있으면 앞서 보낸 바이트가 깨운다 */
	send(host->fd, &byte, 1, MSG_DONTWAIT | MSG_NOSIGNAL);
	atomic_fetch_add(&host->wakes_sent, 1);
}

/* ---- 자원 ---- */

void pv_res_ref(struct pv_res *res)
{
	atomic_fetch_add(&res->refs, 1);
}

/* 마지막 참조가 풀리면 게스트에게 자리를 돌려준다. 첫째 화면의 mutex 를 쥐고 부르지 않는다 */
void pv_res_unref(struct pv_res *res)
{
	struct pv_host *host = res->host;
	uint32_t *ring = (uint32_t *)(host->win + PV_OFF_FREED);

	if (atomic_fetch_sub(&res->refs, 1) != 1)
		return;
	if (res->lent >= 0) {
		pthread_mutex_lock(&host->screens[PV_SCREEN_MAIN].mutex);
		if (host->screens[PV_SCREEN_MAIN].display)
			pv_display_take_back(host->screens[PV_SCREEN_MAIN].display, res);
		pthread_mutex_unlock(&host->screens[PV_SCREEN_MAIN].mutex);
		close(res->range.dmabuf_fd);
	}
	pthread_mutex_lock(&host->live_mutex);
	*res->link = res->next;
	if (res->next)
		res->next->link = res->link;
	pthread_mutex_unlock(&host->live_mutex);
	/* 게스트가 놓인 것을 보기 전에 뺀다: 보자마자 그만큼 다시 청한다 */
	if (res->range.outside) {
		munmap(res->range.ptr, res->range.size);
		if (res->fd >= 0) {
			/*
			 * 빌려 간 쪽이 아직 붙여 두고 있어도 메모리는 지금 돌려받는다: 아래에서 한도에서 빼므로 남으면 한도를 넘는다.
			 * 봉인은 없앴다는 표시다. 빌려 간 쪽은 쓴 뒤마다 이것을 보고 스스로 비우고 놓는다. 표시가 먼저라, 표시를 못 보고 쓴 것은 여기서 비운다
			 */
			fcntl(res->fd, F_ADD_SEALS, F_SEAL_SEAL);
			fallocate(res->fd, FALLOC_FL_PUNCH_HOLE | FALLOC_FL_KEEP_SIZE, 0, (off_t)res->range.size);
			close(res->fd);
		}
		atomic_fetch_sub(&host->outside_bytes, res->range.size);
	}
	pthread_mutex_lock(&host->freed_mutex);
	__atomic_store_n(&ring[host->freed_tail++ % PV_RES_MAX], res->id, __ATOMIC_RELAXED);
	__atomic_store_n(&host->ctrl->freed_tail, host->freed_tail, __ATOMIC_RELEASE);
	pthread_mutex_unlock(&host->freed_mutex);
	atomic_fetch_sub(&host->live_res, 1);
	atomic_fetch_sub(&host->resource_bytes, res->range.size);
	free(res);
}

static void range_ref(struct vkr_host_range *range)
{
	pv_res_ref((struct pv_res *)range);
}

static void range_unref(struct vkr_host_range *range)
{
	pv_res_unref((struct pv_res *)range);
}

/*
 * 그림의 자원을 만들 때는 어느 화면에 낼 것인지 모르고 크기만 안다. 둘째 화면의 것일 수 있으면 첫째의 버퍼를 앞세우지 않는다:
 * 둘째에 내려면 도로 복사해야 하고 첫째의 버퍼만 준다. 첫째의 그림이었다면 복사로 나간다.
 */
static bool may_be_second(struct pv_host *host, uint64_t size)
{
	struct pv_screen *second = &host->screens[PV_SCREEN_SECOND];

	pthread_mutex_lock(&second->mutex);
	const bool may = second->display && pv_display_may_own(second->display, size);
	pthread_mutex_unlock(&second->mutex);
	return may;
}

static const char *create_resource(struct pv_host *host, const struct pv_req *req)
{
	const uint64_t offset = req->arg0, size = req->arg1;
	const bool outside = req->flags & PV_REQ_F_OUTSIDE;
	const bool shared = req->flags & PV_REQ_F_SHARED;
	const uint64_t outside_max = host->config.outside_max;
	void *ptr = host->win + offset;
	int fd = -1;

	if (!req->res_id || req->res_id >= PV_RES_MAX || host->res[req->res_id])
		return "자원 번호가 틀림";
	if (outside && (offset || !size || (size & (host->align - 1)) || size > outside_max ||
			atomic_load(&host->outside_bytes) > outside_max - size))
		return "창 밖의 자원이 한도를 넘거나 크기가 틀림";
	if (shared && !outside)
		return "창 안의 자원을 나눠 달라고 함";
	if (!outside && (offset < PV_OFF_DATA || offset > host->config.window_size || !size ||
	    size > host->config.window_size - offset || ((offset | size) & (host->align - 1))))
		return "자원의 자리가 틀림";

	struct pv_res *res = calloc(1, sizeof(*res));
	if (!res)
		return "메모리가 모자람";
	if (outside) {
		/* 늘 새 쪽이라 다른 프로그램의 내용이 없다. 창과 같은 종류(나누는 쪽)로 둔다: 드라이버가 들일 수 있는 것이 확인된 것이다 */
		if (shared) {
			/* 크기를 못 바꾸게 잠근다: 받은 쪽이 줄이면 여기서 SIGBUS 로 죽는다 */
			fd = memfd_create("pocketop-video", MFD_CLOEXEC | MFD_ALLOW_SEALING);
			if (fd < 0 || ftruncate(fd, (off_t)size) ||
			    fcntl(fd, F_ADD_SEALS, F_SEAL_SHRINK | F_SEAL_GROW)) {
				if (fd >= 0)
					close(fd);
				free(res);
				return "나눌 메모리를 잡지 못함";
			}
		}
		ptr = mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_SHARED | MAP_NORESERVE | (shared ? 0 : MAP_ANONYMOUS), fd, 0);
		if (ptr == MAP_FAILED) {
			if (fd >= 0)
				close(fd);
			free(res);
			return "창 밖의 메모리를 잡지 못함";
		}
		atomic_fetch_add(&host->outside_bytes, size);
	}
	res->range = (struct vkr_host_range){
		.ptr = ptr, .size = size, .outside = outside, .dmabuf_fd = -1, .ref = range_ref, .unref = range_unref,
	};
	res->fd = fd;
	res->lent = -1;
	if ((req->flags & PV_REQ_F_SCANOUT) && !may_be_second(host, size)) {
		pthread_mutex_lock(&host->screens[PV_SCREEN_MAIN].mutex);
		if (host->screens[PV_SCREEN_MAIN].display)
			pv_display_lend(host->screens[PV_SCREEN_MAIN].display, res);
		pthread_mutex_unlock(&host->screens[PV_SCREEN_MAIN].mutex);
	}
	res->host = host;
	res->id = req->res_id;
	atomic_init(&res->refs, 1);
	host->res[req->res_id] = res;
	pthread_mutex_lock(&host->live_mutex);
	res->next = host->live;
	res->link = &host->live;
	if (res->next)
		res->next->link = &res->next;
	host->live = res;
	pthread_mutex_unlock(&host->live_mutex);
	atomic_fetch_add(&host->live_res, 1);
	atomic_fetch_add(&host->resource_bytes, size);
	return NULL;
}

int pocketop_venus_share(struct pocketop_venus *venus, uint32_t res_id, uint64_t *size)
{
	struct pv_host *host = (struct pv_host *)venus;
	int fd = -1;

	pthread_mutex_lock(&host->live_mutex);
	for (struct pv_res *res = host->live; res; res = res->next) {
		if (res->id != res_id)
			continue;
		if (res->fd >= 0) {
			fd = fcntl(res->fd, F_DUPFD_CLOEXEC, 0);
			*size = res->range.size;
		}
		break;
	}
	pthread_mutex_unlock(&host->live_mutex);
	return fd;
}

/* 처음 붙인 프로그램의 몫으로 센다: 만든 프로그램이 늘 먼저 붙인다 */
static void own_resource(struct pv_host *host, struct pv_res *res, const struct pv_ctx *ctx)
{
	if (res->owner)
		return;
	pthread_mutex_lock(&host->live_mutex);
	res->owner = ctx->id;
	memcpy(res->owner_name, ctx->name, sizeof(res->owner_name));
	pthread_mutex_unlock(&host->live_mutex);
}

/* ---- 요청 ---- */

static const char *create_context(struct pv_host *host, const struct pv_req *req, const uint8_t *body)
{
	struct pv_ctx *old;

	if (!req->ctx_id || req->ctx_id >= PV_CTX_MAX || req->arg0 != PV_CAPSET_VENUS)
		return "컨텍스트 번호가 틀림";
	if (host->failed[req->ctx_id])
		return "쓰고 있는 컨텍스트 번호";
	old = atomic_load(&host->ctx[req->ctx_id]);
	if (old) {
		if (!old->closing || !atomic_load(&old->finished))
			return "쓰고 있는 컨텍스트 번호";
		pv_ctx_join(old);
	}
	/* 프로그램 하나를 못 띄웠다고 다른 프로그램의 화면까지 끄지 않는다 */
	if (!pv_ctx_start(host, req->ctx_id, (const char *)body, req->body_len)) {
		host->failed[req->ctx_id] = true;
		pv_ctx_never_started(host, req->ctx_id);
	}
	return NULL;
}

/* 화면의 mutex 를 쥔 채로 부른다. 낼 곳이 없는 장도 가져갔다고 해야 게스트가 기다리지 않는다 */
static void skip_frames(struct pv_host *host, uint32_t index)
{
	struct pv_disp *shared = (struct pv_disp *)(host->win + (index == PV_SCREEN_MAIN ? PV_OFF_DISP : PV_OFF_DISP2));

	__atomic_store_n(&shared->taken, host->screens[index].seen, __ATOMIC_RELEASE);
	__atomic_store_n(&shared->latched, host->screens[index].seen, __ATOMIC_RELEASE);
	pv_notify_guest(host, false);
}

/* 앱은 아무 때나 화면을 바꾸거나 빼는데, 게스트가 그것을 알기까지 옛 크기의 장이 몇 장 더 온다. 그것은 잘못이 아니다 */
static const char *flip(struct pv_host *host, const struct pv_req *req, const uint8_t *body)
{
	struct pv_screen *screen;
	struct pv_res *old = NULL;
	const char *error = NULL;
	struct pv_flip info;
	struct pv_ctx *ctx = NULL;
	uint64_t submit_ns = 0, render_ns = 0;

	if (!host->has_screens || req->arg1 >= PV_SCREENS)
		return "화면이 없는데 그림을 냄";
	if (!req->res_id || req->res_id >= PV_RES_MAX || !host->res[req->res_id])
		return "없는 자원을 화면에 냄";
	if (req->body_len != sizeof(info))
		return "화면 요청의 크기가 틀림";
	memcpy(&info, body, sizeof(info));
	if (info.fence && info.fence_ctx && info.fence_ctx < PV_CTX_MAX)
		ctx = atomic_load(&host->ctx[info.fence_ctx]);
	if (ctx)
		pv_ctx_fence_times(ctx, info.fence, &submit_ns, &render_ns);
	screen = &host->screens[req->arg1];
	pthread_mutex_lock(&screen->mutex);
	screen->seen = req->arg0;
	if (screen->display && pv_display_fits(screen->display, &info))
		error = pv_display_flip(screen->display, host->res[req->res_id], &info, req->arg0, submit_ns, render_ns, &old);
	else
		skip_frames(host, (uint32_t)req->arg1);
	pthread_mutex_unlock(&screen->mutex);
	if (old)
		pv_res_unref(old);
	return error;
}

/* 틀리면 까닭을 돌려준다. 그러면 소켓을 끊는다: 우리 게스트 모듈은 이런 것을 보내지 않는다. */
static const char *handle_request(struct pv_host *host, const struct pv_req *req, const uint8_t *body)
{
	struct pv_ctx *ctx = NULL;
	struct pv_job *job;

	switch (req->type) {
	case PV_REQ_CTX_CREATE:
		return create_context(host, req, body);
	case PV_REQ_RES_CREATE:
		return create_resource(host, req);
	case PV_REQ_RES_DESTROY:
		if (!req->res_id || req->res_id >= PV_RES_MAX || !host->res[req->res_id])
			return "없는 자원을 없앰";
		for (uint32_t i = 0; i < PV_SCREENS; i++) {
			pthread_mutex_lock(&host->screens[i].mutex);
			if (host->screens[i].display)
				pv_display_forget(host->screens[i].display, host->res[req->res_id]);
			pthread_mutex_unlock(&host->screens[i].mutex);
		}
		pv_res_unref(host->res[req->res_id]);
		host->res[req->res_id] = NULL;
		return NULL;
	case PV_REQ_FLIP:
		return flip(host, req, body);
	}

	if (req->ctx_id && req->ctx_id < PV_CTX_MAX) {
		if (host->failed[req->ctx_id]) {
			if (req->type == PV_REQ_CTX_DESTROY) {
				host->failed[req->ctx_id] = false;
				pv_ctx_destroyed(host, req->ctx_id);
			}
			return NULL;
		}
		ctx = atomic_load(&host->ctx[req->ctx_id]);
	}
	if (!ctx || ctx->closing)
		return "없는 컨텍스트";

	switch (req->type) {
	case PV_REQ_CTX_DESTROY:
		pv_ctx_close(ctx);
		return NULL;
	case PV_REQ_RES_ATTACH:
		if (!req->res_id || req->res_id >= PV_RES_MAX || !host->res[req->res_id])
			return "없는 자원을 붙임";
		job = pv_job_new(PV_JOB_ATTACH, 0);
		if (!job)
			break;
		job->res = host->res[req->res_id];
		own_resource(host, job->res, ctx);
		pv_res_ref(job->res);
		break;
	case PV_REQ_RES_DETACH:
		job = pv_job_new(PV_JOB_DETACH, 0);
		if (!job)
			break;
		job->res_id = req->res_id;
		break;
	case PV_REQ_SUBMIT:
		if (req->arg1 >= PV_CTX_RINGS)
			return "타임라인 번호가 틀림";
		job = pv_job_new(PV_JOB_SUBMIT, req->body_len);
		if (!job)
			break;
		memcpy(job->cmd, body, req->body_len);
		job->has_fence = req->flags & PV_REQ_F_FENCE;
		job->fence = req->arg0;
		job->ring = (uint32_t)req->arg1;
		job->read_ns = pv_now_ns();
		atomic_fetch_add(&host->submits, 1);
		break;
	default:
		return "모르는 요청";
	}
	if (job)
		pv_ctx_push(ctx, job);
	else
		pv_ctx_kill(ctx, "메모리가 모자람");
	return NULL;
}

static void ring_read(struct pv_host *host, uint32_t pos, void *dst, uint32_t len)
{
	const uint8_t *ring = host->win + PV_OFF_REQ;
	const uint32_t at = pos % PV_REQ_SIZE;
	const uint32_t first = len < PV_REQ_SIZE - at ? len : PV_REQ_SIZE - at;

	memcpy(dst, ring + at, first);
	memcpy((uint8_t *)dst + first, ring, len - first);
}

/* tail 까지 읽는다. tail 은 부르는 쪽이 한 번 읽어 온 값이다. */
static const char *drain_ring(struct pv_host *host, uint32_t tail, uint8_t *body)
{
	if (tail - host->req_head > PV_REQ_SIZE)
		return "요청 링의 위치가 틀림";

	while (host->req_head != tail) {
		const uint32_t avail = tail - host->req_head;
		struct pv_req req;

		if (avail < sizeof(req))
			return "잘린 요청";
		ring_read(host, host->req_head, &req, sizeof(req));
		if (req.size < sizeof(req) || req.size > PV_REQ_MAX || req.size % 8 ||
		    req.size > avail || req.body_len > req.size - sizeof(req))
			return "요청의 크기가 틀림";
		ring_read(host, host->req_head + sizeof(req), body, req.body_len);

		host->req_head += req.size;
		__atomic_store_n(&host->ctrl->req_head, host->req_head, __ATOMIC_RELEASE);
		atomic_fetch_add(&host->requests, 1);
		atomic_fetch_add(&host->copied_bytes, sizeof(req) + req.body_len);

		const char *error = handle_request(host, &req, body);
		if (error)
			return error;
	}
	return NULL;
}

/* ---- 배차 ---- */

static uint32_t load_tail(struct pv_host *host)
{
	return __atomic_load_n(&host->ctrl->req_tail, __ATOMIC_ACQUIRE);
}

/* 없애기가 오래 걸리는 컨텍스트를 깨우고, 그래도 안 끝나면 드러낸다 */
static void watch_closing(struct pv_host *host)
{
	const uint64_t now = pv_now_ns();
	uint32_t left = 0, stuck = 0;

	for (uint32_t i = 1; i < PV_CTX_MAX && left < host->closing; i++) {
		struct pv_ctx *ctx = atomic_load(&host->ctx[i]);

		if (!ctx || !ctx->closing || atomic_load(&ctx->finished))
			continue;
		left++;
		if (now - ctx->closing_ns >= PV_ABORT_AFTER_NS)
			pv_ctx_abandon(ctx);
		if (now - ctx->closing_ns < PV_STUCK_AFTER_NS)
			continue;
		stuck++;
		if (!ctx->reported)
			pv_log(host, "컨텍스트 %u (%s) 를 2초가 넘도록 없애지 못함: 걸어 둔 GPU 일이 끝나지 않는다", i, ctx->name);
		ctx->reported = true;
	}
	host->closing = left;
	atomic_store(&host->stuck_ctx, stuck);
}

/* 새 요청이 올 때까지 잔다. 끊겼으면 까닭을 돌려준다. */
static const char *sleep_until_kicked(struct pv_host *host)
{
	struct pollfd fds[2] = {
		{ .fd = host->fd, .events = POLLIN },
		{ .fd = host->stop_fd, .events = POLLIN },
	};
	uint8_t buf[64];

	if (host->closing)
		watch_closing(host);
	__atomic_store_n(&host->ctrl->host_waiting, 1, __ATOMIC_RELAXED);
	__atomic_thread_fence(__ATOMIC_SEQ_CST);
	if (load_tail(host) != host->req_head) {
		__atomic_store_n(&host->ctrl->host_waiting, 0, __ATOMIC_RELAXED);
		return NULL;
	}
	atomic_fetch_add(&host->sleeps, 1);
	if (poll(fds, 2, host->closing ? 500 : -1) < 0 && errno != EINTR)
		return strerror(errno);
	if (fds[0].revents) {
		const ssize_t n = recv(host->fd, buf, sizeof(buf), MSG_DONTWAIT);

		if (n == 0)
			return "게스트가 끊김";
		if (n < 0 && errno != EAGAIN && errno != EINTR)
			return strerror(errno);
		if (n > 0)
			atomic_fetch_add(&host->wakes_received, (uint64_t)n);
	}
	return NULL;
}

static void close_contexts(struct pv_host *host)
{
	for (uint32_t i = 1; i < PV_CTX_MAX; i++) {
		struct pv_ctx *ctx = atomic_load(&host->ctx[i]);

		if (ctx && !ctx->closing)
			pv_ctx_close(ctx);
	}
	for (watch_closing(host); host->closing; watch_closing(host))
		usleep(1000);
	for (uint32_t i = 1; i < PV_CTX_MAX; i++)
		if (atomic_load(&host->ctx[i]))
			pv_ctx_join(atomic_load(&host->ctx[i]));
	for (uint32_t i = 1; i < PV_RES_MAX; i++) {
		if (host->res[i])
			pv_res_unref(host->res[i]);
		host->res[i] = NULL;
	}
}

/*
 * 화면을 떼어 내고 없앤다. 화면의 스레드를 기다리므로 그 화면의 mutex 를 쥐지 않고 부른다. 앱(바꾸거나 뺄 때)과 배차 스레드(멈출 때)가 함께
 * 부를 수 있다: 이미 다른 쪽이 없애는 중이면 끝나기를 기다린다. 돌아온 뒤에는 present 가 없다는 것이 앱과의 약속이다.
 */
static void end_screen(struct pv_host *host, uint32_t index, bool closed)
{
	struct pv_screen *screen = &host->screens[index];
	struct pv_display *old;
	uint64_t direct = 0, copied = 0, more_direct, more_copied;

	pthread_mutex_lock(&screen->end);
	pthread_mutex_lock(&screen->mutex);
	old = screen->display;
	if (old) /* 없애는 동안에 물어도 셈이 줄지 않게 */
		pv_display_count(old, &direct, &copied);
	screen->direct += direct;
	screen->copied += copied;
	screen->display = NULL;
	screen->closed |= closed;
	pthread_mutex_unlock(&screen->mutex);
	if (old) {
		pv_display_stop(old); /* 버퍼를 기다리던 링 스레드도 풀린다 */
		pthread_mutex_lock(&screen->mutex);
		while (screen->writers)
			pthread_cond_wait(&screen->no_writers, &screen->mutex);
		pv_display_count(old, &more_direct, &more_copied);
		screen->direct += more_direct - direct;
		screen->copied += more_copied - copied;
		/* 떼어 낸 사이에 건너뛴 장의 번호를 옛 화면이 더 작은 것으로 되돌려 놓았을 수 있다 */
		skip_frames(host, index);
		pthread_mutex_unlock(&screen->mutex);
		pv_display_destroy(old);
	}
	pthread_mutex_unlock(&screen->end);
}

/*
 * virglrenderer 의 링 스레드가 부른다 (vkr_wait_scanouts): 첫째 화면의 버퍼에 그리는 제출을 걸려고 한다. 기다리는 동안 화면이
 * 바뀌면 end_screen 이 풀어 준다
 */
static void wait_writable(void *data, uint32_t scanouts)
{
	struct pv_screen *screen = &((struct pv_host *)data)->screens[PV_SCREEN_MAIN];
	struct pv_display *d;

	pthread_mutex_lock(&screen->mutex);
	d = screen->display;
	scanouts = d ? pv_display_scanouts(d, scanouts) : 0;
	if (scanouts)
		screen->writers++;
	pthread_mutex_unlock(&screen->mutex);
	if (!scanouts)
		return;
	pv_display_wait_writable(d, scanouts);
	pthread_mutex_lock(&screen->mutex);
	if (!--screen->writers)
		pthread_cond_broadcast(&screen->no_writers);
	pthread_mutex_unlock(&screen->mutex);
}

/* 이 스레드가 배차 스레드다 */
static _Thread_local bool t_dispatch;

/* 모자랄 때 자리가 나기를 기다리는 시간과, 거절한 뒤 기다려 보지 않고 거절하는 동안 */
#define OWN_WAIT_NS 1500000000ull
#define OWN_SHORT_NS 5000000000ull /* 몰아 잡는 것은 3~5초 이어졌다(S26). 그동안 잡을 때마다 기다리면 프로그램이 멎어 보인다 */

/* 바로 잡은 것이 1초에 이만큼 늘면 무엇이 느는지 나눠 적는다. 이어서 늘면 이만큼 더 늘 때마다, 아니면 이만큼 쉬고 나서 다시 */
#define OWN_BURST (512ull << 20)
#define OWN_TELL_NS 10000000000ull

/* 폰의 메모리 (바이트) */
struct phone_memory {
	uint64_t left; /* MemAvailable */
	uint64_t pool, gpu; /* 그래픽 드라이버가 다시 쓰려고 쥔 것과 GPU 가 쓰는 것. 삼성만 적고, 없으면 0 */
};

static uint64_t meminfo(const char *text, const char *name)
{
	const char *at = strstr(text, name);

	return at ? strtoull(at + strlen(name), NULL, 10) << 10 : 0;
}

/* 읽지 못하면 거짓 */
static bool read_phone_memory(struct phone_memory *out)
{
	char text[8192];
	const int fd = open("/proc/meminfo", O_RDONLY | O_CLOEXEC);
	size_t len = 0;
	ssize_t got;

	if (fd < 0)
		return false;
	while (len < sizeof(text) - 1 && (got = read(fd, text + len, sizeof(text) - 1 - len)) > 0)
		len += (size_t)got;
	close(fd);
	text[len] = '\0';
	out->left = meminfo(text, "\nMemAvailable:");
	out->pool = meminfo(text, "\nGpuFreePagePool:");
	out->gpu = meminfo(text, "\nGpuTotal:");
	return out->left;
}

/* 프로그램들이 쓰는 것과, 그래픽 드라이버가 쥔 것 가운데 폰의 몫을 뺀 것의 합 */
static uint64_t own_held(const struct pv_host *host, uint64_t used, uint64_t pool)
{
	return used + (pool > host->own_keep ? pool - host->own_keep : 0);
}

/*
 * own_mutex 를 쥐고 부른다. 줘도 되는지.
 *
 * 드라이버는 놓은 것을 쥐었다가(pool) 다시 준다. 거기서 나오는 것은 폰의 메모리를 더 쓰지 않는다(S26 의 기록: GPU 가 1994MB 느는 동안 pool 이
 * 2123MB 줄고 남은 것은 164MB 줄었다). 그래서 선 아래에서는 프로그램들이 쓰는 것에 pool 을 더한 것이 얼마나 느는지로 센다. 놓았다 다시 잡거나
 * 넉넉한 pool 에서 잡으면 그대로다. 선 아래로 들어올 때 있던 pool 의 마지막 config.own_keep 은 더하지 않아, 그것을 쓰는 만큼은 는 것이 된다
 */
static bool own_fits(struct pv_host *host, uint64_t bytes)
{
	const uint64_t want = host->own_pending + bytes, used = atomic_load(&host->own_bytes);
	struct phone_memory phone;
	uint64_t fresh, now, then, before, after;

	if (!read_phone_memory(&phone))
		return true;
	fresh = want > phone.pool ? want - phone.pool : 0;
	now = phone.pool > host->own_pending ? phone.pool - host->own_pending : 0;
	then = phone.pool > want ? phone.pool - want : 0;
	if (phone.left >= host->config.own_floor + fresh) {
		host->own_keep = then < host->config.own_keep ? then : host->config.own_keep;
		host->own_mark = own_held(host, used + bytes, then);
		return true;
	}
	/* 둘 다 가장 적었던 때의 값이다: 놓은 것도 쥔 것도 그 사이 폰의 다른 것이 썼을 수 있다 */
	if (now < host->own_keep)
		host->own_keep = now;
	before = own_held(host, used, now);
	after = own_held(host, used + bytes, then);
	if (before < host->own_mark)
		host->own_mark = before;
	return (!fresh || phone.left >= host->config.own_hard + fresh) && (after <= before || after <= host->own_mark + host->config.own_extra);
}

/* own_mutex 를 쥐고 부른다 */
static void own_grant(struct pv_host *host, uint64_t bytes)
{
	const uint64_t now = atomic_fetch_add(&host->own_bytes, bytes) + bytes;

	host->own_pending += bytes;
	if (now > atomic_load(&host->own_peak))
		atomic_store(&host->own_peak, now);
}

static bool own_ask(struct pv_host *host, uint64_t bytes)
{
	const uint64_t from = pv_now_ns();
	bool fits, waited = false;

	pthread_mutex_lock(&host->own_mutex);
	/* 배차 스레드를 세우면 다른 프로그램도 선다. Mesa 는 메모리를 링에서만 잡는다 */
	while (!(fits = own_fits(host, bytes)) && !t_dispatch && !atomic_load(&host->stopping)) {
		const uint64_t now = pv_now_ns();

		if (now - from >= OWN_WAIT_NS || now < host->own_short_until)
			break;
		waited = true;
		pthread_mutex_unlock(&host->own_mutex);
		usleep(20 * 1000);
		pthread_mutex_lock(&host->own_mutex);
	}
	if (fits)
		own_grant(host, bytes);
	else if (waited)
		host->own_short_until = pv_now_ns() + OWN_SHORT_NS;
	pthread_mutex_unlock(&host->own_mutex);
	if (waited)
		atomic_fetch_add(&host->own_waited_ns, pv_now_ns() - from);
	return fits;
}

struct share {
	uint32_t owner, count;
	char name[PV_NAME_MAX + 1];
	uint64_t inside, outside;
};

struct span {
	uint64_t at, size;
};

#define SHARES 64

/* own_mutex 를 쥐고 부른다. 그 이름의 자리. 없으면 만든다 */
static uint8_t own_slot(struct pv_host *host, const char *name)
{
	uint8_t i;

	for (i = 0; i < PV_OWN_MAX - 1 && host->own[i].name[0]; i++)
		if (!strcmp(host->own[i].name, name))
			return i;
	snprintf(host->own[i].name, sizeof(host->own[i].name), "%s", i < PV_OWN_MAX - 1 ? name : "그 밖");
	return i;
}

/* own_mutex 를 쥐고 부른다 */
static void own_count(struct pv_host *host, const struct vkr_own_memory_info *info, bool made)
{
	struct pv_own *own = &host->own[info->owner];
	const uint64_t mb = info->bytes >> 20, sign = made ? 1 : -1ull;

	own->bytes += sign * info->bytes;
	own->by_size[info->bytes <= 1 << 20 ? 0 : mb <= 8 ? 1 : mb <= 64 ? 2 : 3] += sign * info->bytes;
	if (info->mappable)
		own->mappable += sign * info->bytes;
	if (made) {
		own->made++;
		if (own->bytes > own->peak)
			own->peak = own->bytes;
		return;
	}
	own->freed++;
	own->pixels -= info->pixels;
	if (info->pixels)
		own->images -= info->bytes;
}

/* own_mutex 를 쥐고 부른다. bytes 를 막 잡았다. 지금 나눠 적을 만큼 빨리 느는지 */
static bool own_bursts(struct pv_host *host, uint64_t bytes)
{
	const uint64_t now = pv_now_ns(), all = atomic_load(&host->own_bytes);

	if (now - host->own_base_ns > 1000000000 || all < host->own_base) {
		host->own_base = all > bytes ? all - bytes : 0;
		host->own_base_ns = now;
	}
	if (all - host->own_base < OWN_BURST)
		return false;
	host->own_base = all;
	host->own_base_ns = now;
	if (all < host->own_told + OWN_BURST && now - host->own_told_ns < OWN_TELL_NS)
		return false;
	host->own_told = all;
	host->own_told_ns = now;
	return true;
}

static uint32_t gather(struct pv_host *host, struct share *shares, struct span *spans, uint32_t *span_count);

static int by_own(const void *a, const void *b)
{
	const struct pv_own *x = a, *y = b;

	return x->bytes > y->bytes ? -1 : x->bytes < y->bytes;
}

#define MB(bytes) ((bytes) / 1048576.0)

/*
 * 무엇이 GPU 메모리를 쓰는지 나눠 적는다. 바로 잡은 것과 창 밖을 더한 것이 폰의 GpuTotal 보다 한참 적으면 나머지는 드라이버가 따로 잡거나 늦게 놓는 것이다.
 * 창은 가상 머신의 메모리라 더하지 않는다. 정렬과 압축 정보로 커진 몫은 바로 잡은 것에 들어 있어, 그림의 화소 수와 견줘야 보인다.
 * 무엇이 솟는지 폰의 기록으로 가르고 나면(docs/avf/DESIGN.md "S26 에서 꺼진 일") own_tell, own_bursts, own_count, pv_own 과 VKR_OWN_MEMORY_IMAGE 를 함께 뺀다
 */
static void own_tell(struct pv_host *host, const char *why)
{
	struct share *shares = calloc(SHARES, sizeof(*shares));
	struct pv_own own[PV_OWN_MAX];
	struct phone_memory phone = { 0 };
	const uint64_t all = atomic_load(&host->own_bytes), outside = atomic_load(&host->outside_bytes);
	uint64_t inside = 0, screen = 0;
	uint32_t no_spans = PV_RES_MAX;

	pthread_mutex_lock(&host->own_mutex);
	memcpy(own, host->own, sizeof(own));
	pthread_mutex_unlock(&host->own_mutex);
	for (uint32_t i = 0, n = shares ? gather(host, shares, NULL, &no_spans) : 0; i < n; i++) {
		inside += shares[i].inside;
		if (!shares[i].owner)
			screen += shares[i].inside + shares[i].outside;
	}
	free(shares);
	read_phone_memory(&phone);
	pv_log(host, "GPU 메모리 (%s): 바로 잡은 것 %.0fMB, 창 밖 %.0fMB, 창 %.0fMB, 뒤의 둘 가운데 화면의 버퍼 %.0fMB, 폰에 남은 것 %.0fMB",
	       why, MB(all), MB(outside), MB(inside), MB(screen), MB(phone.left));
	if (phone.gpu)
		pv_log(host, "GPU 메모리   폰의 GpuTotal %.0fMB (바로 잡은 것과 창 밖을 뺀 나머지 %.0fMB), 드라이버가 놓고 쥔 것 %.0fMB",
		       MB(phone.gpu), MB(phone.gpu) - MB(all + outside), MB(phone.pool));
	qsort(own, PV_OWN_MAX, sizeof(*own), by_own);
	for (uint32_t i = 0; i < 4 && own[i].bytes; i++)
		pv_log(host, "GPU 메모리   %s: %.0fMB (가장 많을 때 %.0fMB), 잡음 %llu 놓음 %llu, 크기 1MB 이하 %.0f, 8MB 이하 %.0f, 64MB 이하 %.0f, 그 위 %.0fMB, CPU 로 보는 종류 %.0fMB, 그림 %.0fMB (화소마다 4바이트면 %.0fMB)",
		       own[i].name, MB(own[i].bytes), MB(own[i].peak), (unsigned long long)own[i].made, (unsigned long long)own[i].freed,
		       MB(own[i].by_size[0]), MB(own[i].by_size[1]), MB(own[i].by_size[2]), MB(own[i].by_size[3]), MB(own[i].mappable),
		       MB(own[i].images), MB(own[i].pixels * 4));
}

/*
 * virglrenderer 의 링 스레드가 부른다 (vkr_own_memory): 프로그램이 자원을 거치지 않고 잡는 GPU 메모리다. 게스트의 커널은 이것을 모르므로
 * outside_max 로 막지 못하고, 초마다 수백 MB 로 늘기도 해 앱이 1초마다 알려 주는 것으로는 늦다. 그래서 잡을 때마다 폰에 남은 메모리를 읽는다.
 * 모자라면 잠깐 기다리고(앱이 쉬는 앱을 정리하고, 드라이버가 쥔 것이 돌아온다) 그래도 모자라면 거절한다: 그 프로그램만 메모리가 모자란다.
 * 컴포지터는 거절하지 않는다: 한 번 못 받으면 화면을 잃는다. 어느 프로그램인지는 이름으로만 안다. 모니터를 쥐었는지는 게스트의 커널만 알고, 이름을 속여도
 * 얻는 것은 자기 우분투의 메모리뿐이며 앱의 끄는 선은 그대로다
 */
static bool own_memory(void *data, const char *name, enum vkr_own_memory_event event, struct vkr_own_memory_info *own)
{
	struct pv_host *host = data;
	const uint64_t bytes = own->bytes;
	uint64_t now;
	bool tell;

	switch (event) {
	case VKR_OWN_MEMORY_ASK:
		if (!host->config.own_floor || (name && !strcmp(name, "kwin_wayland"))) {
			pthread_mutex_lock(&host->own_mutex);
			own_grant(host, bytes);
			pthread_mutex_unlock(&host->own_mutex);
		} else if (!own_ask(host, bytes)) {
			const uint64_t n = atomic_fetch_add(&host->own_refused, 1) + 1;

			if (!(n & (n - 1))) /* 1, 2, 4, 8번째만 적는다 */
				pv_log(host, "폰의 메모리가 모자라 %s 에 GPU 메모리 %.1fMB 를 주지 않음 (%llu번째, 프로그램들이 쓰는 것 %.1fMB)",
				       name ? name : "?", bytes / 1048576.0, (unsigned long long)n, atomic_load(&host->own_bytes) / 1048576.0);
			now = pv_now_ns();
			pthread_mutex_lock(&host->own_mutex);
			tell = now - host->own_told_ns >= OWN_TELL_NS;
			if (tell)
				host->own_told_ns = now;
			pthread_mutex_unlock(&host->own_mutex);
			if (tell)
				own_tell(host, "거절");
			return false;
		}
		return true;
	case VKR_OWN_MEMORY_MADE:
		pthread_mutex_lock(&host->own_mutex);
		host->own_pending -= bytes;
		own->owner = own_slot(host, name && *name ? name : "?");
		own_count(host, own, true);
		tell = own_bursts(host, bytes);
		pthread_mutex_unlock(&host->own_mutex);
		if (tell)
			own_tell(host, "빨리 늚");
		return true;
	case VKR_OWN_MEMORY_IMAGE:
		pthread_mutex_lock(&host->own_mutex);
		if (!own->pixels)
			host->own[own->owner].images += bytes;
		host->own[own->owner].pixels += own->new_pixels;
		pthread_mutex_unlock(&host->own_mutex);
		return true;
	case VKR_OWN_MEMORY_FAILED:
		pthread_mutex_lock(&host->own_mutex);
		host->own_pending -= bytes;
		atomic_fetch_sub(&host->own_bytes, bytes);
		pthread_mutex_unlock(&host->own_mutex);
		return true;
	case VKR_OWN_MEMORY_FREED:
		pthread_mutex_lock(&host->own_mutex);
		own_count(host, own, false);
		atomic_fetch_sub(&host->own_bytes, bytes);
		pthread_mutex_unlock(&host->own_mutex);
		return true;
	}
	return true;
}

static void *dispatch_thread(void *arg)
{
	struct pv_host *host = arg;
	uint8_t *body = malloc(PV_REQ_MAX);
	const char *reason = body ? NULL : "메모리가 모자람";
	uint64_t last = pv_now_ns();

	t_dispatch = true;
	pthread_setname_np(pthread_self(), "pv-dispatch");
	while (!reason && !atomic_load(&host->stopping)) {
		const uint32_t tail = load_tail(host);

		if (tail != host->req_head) {
			reason = drain_ring(host, tail, body);
			last = pv_now_ns();
		} else if (pv_now_ns() - last < host->spin_ns) {
#if defined(__aarch64__)
			__asm__ volatile("yield");
#endif
		} else {
			reason = sleep_until_kicked(host);
			last = pv_now_ns();
		}
	}

	/* 앱이 멈추는 중이면 소켓도 앱이 끊은 것이다 */
	if (atomic_load(&host->stopping))
		reason = NULL;
	if (reason)
		pv_log(host, "렌더러를 멈춤: %s", reason);
	shutdown(host->fd, SHUT_RDWR);
	/* 아래의 정리가 막혀도 앱은 알고 다시 띄워야 한다 */
	if (reason && host->config.stopped)
		host->config.stopped(host->config.user, reason);
	for (uint32_t i = 0; i < PV_SCREENS; i++)
		end_screen(host, i, true);
	close_contexts(host);
	if (atomic_load(&host->live_res))
		pv_log(host, "자원 %u개를 놓지 못함", atomic_load(&host->live_res));
	free(body);
	pthread_mutex_lock(&host->ended_mutex);
	host->ended = true;
	pthread_cond_signal(&host->ended_cond);
	pthread_mutex_unlock(&host->ended_mutex);
	return NULL;
}

/* ---- 시작과 끝 ---- */

/* 안 되면 errno. 게스트가 늦는 것만 ETIMEDOUT 이다 */
static bool wait_fd(int fd, short events)
{
	struct pollfd pfd = { .fd = fd, .events = events };
	int ret;

	do
		ret = poll(&pfd, 1, HELLO_TIMEOUT_MS);
	while (ret < 0 && errno == EINTR);
	if (!ret)
		errno = ETIMEDOUT;
	return ret > 0;
}

static bool transfer(int fd, void *buf, size_t len, bool out)
{
	uint8_t *at = buf;

	while (len) {
		ssize_t n;

		if (!wait_fd(fd, out ? POLLOUT : POLLIN))
			return false;
		n = out ? send(fd, at, len, MSG_DONTWAIT | MSG_NOSIGNAL) : recv(fd, at, len, MSG_DONTWAIT);
		if (n == 0)
			errno = ECONNREFUSED;
		if (n == 0 || (n < 0 && errno != EAGAIN && errno != EINTR))
			return false;
		if (n > 0) {
			at += n;
			len -= (size_t)n;
		}
	}
	return true;
}

/* 0 이거나 errno */
static int say_hello(struct pv_host *host)
{
	uint8_t capset[PV_CAPSET_MAX];
	const size_t capset_size = vkr_get_capset(NULL, 0);
	struct pv_hello hello = {
		.magic = PV_MAGIC,
		.version = PV_VERSION,
		.window_size = host->config.window_size,
		.align = host->align,
		.capset_size = (uint32_t)capset_size,
		.outside_max = host->config.outside_max,
		.flags = PV_HELLO_F_SHARE,
	};
	const struct pocketop_venus_display *display = host->config.display;
	struct pv_hello_reply reply;

	if (capset_size > sizeof(capset))
		return ENOTSUP;
	if (display) {
		hello.width = display->width;
		hello.height = display->height;
		hello.refresh_mhz = display->refresh_mhz;
		hello.flags |= pv_display_direct(host->screens[PV_SCREEN_MAIN].display) ? PV_HELLO_F_DIRECT : 0;
	}
	/* 메모리는 늘 게스트가 창에서 나누고 앱은 그 자리를 들인다 */
	vkr_get_capset(capset, VIRGL_RENDERER_USE_GUEST_VRAM);
	if (!transfer(host->fd, &hello, sizeof(hello), true) ||
	    !transfer(host->fd, capset, capset_size, true) ||
	    !transfer(host->fd, &reply, sizeof(reply), false)) {
		const int error = errno;

		pv_log(host, "게스트가 인사에 답하지 않음: %s", error == ECONNREFUSED ? "이음을 끊음" : strerror(error));
		return error;
	}
	if (reply.magic != PV_MAGIC || reply.version != PV_VERSION || reply.error) {
		pv_log(host, "게스트가 거절함: 판 %u, 오류 %u", reply.version, reply.error);
		return ECONNREFUSED;
	}
	return 0;
}

static void free_host(struct pv_host *host)
{
	atomic_store(&g_log_host, NULL);
	if (host->fd >= 0)
		close(host->fd);
	if (host->stop_fd >= 0)
		close(host->stop_fd);
	for (uint32_t i = 0; i < PV_SCREENS; i++) {
		pthread_mutex_destroy(&host->screens[i].end);
		pthread_mutex_destroy(&host->screens[i].mutex);
		pthread_cond_destroy(&host->screens[i].no_writers);
	}
	pthread_mutex_destroy(&host->freed_mutex);
	pthread_mutex_destroy(&host->live_mutex);
	pthread_mutex_destroy(&host->own_mutex);
	pthread_mutex_destroy(&host->frame_mutex);
	pthread_mutex_destroy(&host->ended_mutex);
	pthread_cond_destroy(&host->ended_cond);
	free(host);
}

static bool init_renderer(void)
{
	static const struct vkr_renderer_callbacks callbacks = { .debug_logger = virgl_log };
	static bool done;

	/* 프로세스에 한 번. g_running 을 쥔 채로만 온다. */
	if (!done)
		done = vkr_renderer_init(VKR_RENDERER_THREAD_SYNC | VKR_RENDERER_ASYNC_FENCE_CB, &callbacks);
	return done;
}

struct pocketop_venus *pocketop_venus_start(const struct pocketop_venus_config *config)
{
	pthread_condattr_t monotonic;
	struct pv_host *host;
	struct pv_screen *first;
	int error = ENOTSUP;

	if (atomic_flag_test_and_set(&g_running)) {
		pv_log(NULL, "이미 도는 렌더러가 있음");
		errno = EBUSY;
		return NULL;
	}
	host = calloc(1, sizeof(*host));
	if (!host)
		goto err_running;
	first = &host->screens[PV_SCREEN_MAIN];
	host->config = *config;
	if (!host->config.outside_max)
		host->config.outside_max = DEFAULT_OUTSIDE_MAX;
	host->spin_ns = config->spin_us < 0 ? 0 : (config->spin_us ? config->spin_us : DEFAULT_SPIN_US) * 1000ull;
	host->win = config->window;
	host->ctrl = (struct pv_ctrl *)(host->win + PV_OFF_CTRL);
	host->slots = (struct pv_ctx_slot *)(host->win + PV_OFF_CTX);
	for (uint32_t i = 0; i < PV_SCREENS; i++) {
		pthread_mutex_init(&host->screens[i].end, NULL);
		pthread_mutex_init(&host->screens[i].mutex, NULL);
		pthread_cond_init(&host->screens[i].no_writers, NULL);
	}
	pthread_mutex_init(&host->freed_mutex, NULL);
	pthread_mutex_init(&host->live_mutex, NULL);
	pthread_mutex_init(&host->own_mutex, NULL);
	host->own_mark = UINT64_MAX;
	host->own_keep = host->config.own_keep;
	pthread_mutex_init(&host->frame_mutex, NULL);
	pthread_mutex_init(&host->ended_mutex, NULL);
	pthread_condattr_init(&monotonic);
	pthread_condattr_setclock(&monotonic, CLOCK_MONOTONIC);
	pthread_cond_init(&host->ended_cond, &monotonic);
	pthread_condattr_destroy(&monotonic);
	host->stop_fd = eventfd(0, EFD_CLOEXEC);
	host->fd = fcntl(config->fd, F_DUPFD_CLOEXEC, 0);
	atomic_store(&g_log_host, host);

	if (host->fd < 0 || host->stop_fd < 0) {
		pv_log(host, "fd 를 복제하지 못함: %s", strerror(errno));
		goto err_host;
	}
	host->align = pv_probe_alignment(host);
	if (!host->align || !init_renderer())
		goto err_host;
	vkr_ring_min_idle_timeout = config->ring_idle_us > 0 ? config->ring_idle_us * 1000ull : 0;
	if ((uintptr_t)host->win % host->align || config->window_size <= PV_OFF_DATA ||
	    config->window_size % host->align) {
		pv_log(host, "창 %p, %zu 바이트가 정렬 %u 에 맞지 않음", config->window,
		       config->window_size, host->align);
		goto err_host;
	}
	host->has_screens = config->display;
	if (config->display && !(first->display = pv_display_create(host, config->display, PV_OFF_DISP)))
		goto err_host;
	vkr_wait_scanouts = wait_writable;
	vkr_wait_scanouts_data = host;
	vkr_own_memory = own_memory;
	vkr_own_memory_data = host;
	error = say_hello(host);
	if (error)
		goto err_host;
	pocketop_venus_set_spare((struct pocketop_venus *)host, host->config.outside_max);
	error = EAGAIN;
	if (first->display && !pv_display_start(first->display))
		goto err_host;
	host->config.display = NULL; /* 앱의 것은 이 함수가 돌아간 뒤 없어질 수 있다 */
	host->config.vulkan_driver = NULL;
	if (pthread_create(&host->thread, NULL, dispatch_thread, host))
		goto err_host;
	pv_log(host, "게스트와 이어짐: 창 %zu MB", config->window_size >> 20);
	return (struct pocketop_venus *)host;

err_host:
	if (first->display)
		pv_display_destroy(first->display);
	free_host(host);
err_running:
	atomic_flag_clear(&g_running);
	errno = error;
	return NULL;
}

/* 배차 스레드가 모두 놓을 때까지 기다린다. 한도 안에 끝났으면 참 */
static bool wait_ended(struct pv_host *host)
{
	const uint64_t until = pv_now_ns() + PV_STOP_LIMIT_NS;
	const struct timespec at = { .tv_sec = (time_t)(until / 1000000000), .tv_nsec = (long)(until % 1000000000) };
	int ret = 0;

	pthread_mutex_lock(&host->ended_mutex);
	while (!host->ended && ret != ETIMEDOUT)
		ret = pthread_cond_timedwait(&host->ended_cond, &host->ended_mutex, &at);
	const bool ended = host->ended;
	pthread_mutex_unlock(&host->ended_mutex);
	return ended;
}

bool pocketop_venus_stop(struct pocketop_venus *venus)
{
	struct pv_host *host = (struct pv_host *)venus;
	const uint64_t one = 1;

	if (!host)
		return true;
	atomic_store(&host->stopping, true);
	if (write(host->stop_fd, &one, sizeof(one)) < 0)
		pv_log(host, "멈춤 알림 실패: %s", strerror(errno));
	/* 배차 스레드가 이미 막혀 있어도 게스트는 끊긴 것을 바로 안다 */
	shutdown(host->fd, SHUT_RDWR);
	if (!wait_ended(host)) {
		/* 스레드들이 아직 창과 host 를 쓴다. 그대로 두고, g_running 도 남겨 다시 시작하지 못하게 한다. */
		pv_log(host, "3초 안에 멈추지 못함: 없애지 못한 컨텍스트 %u개, 이 프로세스를 끝내야 한다",
		       atomic_load(&host->live_ctx));
		return false;
	}
	pthread_join(host->thread, NULL);
	free_host(host);
	atomic_flag_clear(&g_running);
	return true;
}

void pocketop_venus_get_stats(struct pocketop_venus *venus, struct pocketop_venus_stats *stats)
{
	struct pv_host *host = (struct pv_host *)venus;

	*stats = (struct pocketop_venus_stats){
		.requests = atomic_load(&host->requests),
		.submits = atomic_load(&host->submits),
		.copied_bytes = atomic_load(&host->copied_bytes),
		.fences = atomic_load(&host->fences),
		.sleeps = atomic_load(&host->sleeps),
		.wakes_received = atomic_load(&host->wakes_received),
		.wakes_sent = atomic_load(&host->wakes_sent),
		.dead_contexts = atomic_load(&host->dead_contexts),
		.contexts = atomic_load(&host->live_ctx),
		.stuck_contexts = atomic_load(&host->stuck_ctx),
		.resources = atomic_load(&host->live_res),
		.resource_bytes = atomic_load(&host->resource_bytes),
		.outside_bytes = atomic_load(&host->outside_bytes),
		.outside_max = host->config.outside_max,
		.own_driver = host->own_driver,
	};
	struct pv_screen *screen = &host->screens[PV_SCREEN_MAIN];

	pthread_mutex_lock(&screen->mutex);
	if (screen->display)
		pv_display_count(screen->display, &stats->direct_frames, &stats->copied_frames);
	stats->direct_frames += screen->direct;
	stats->copied_frames += screen->copied;
	pthread_mutex_unlock(&screen->mutex);
}

void pocketop_venus_set_spare(struct pocketop_venus *venus, uint64_t bytes)
{
	struct pv_host *host = (struct pv_host *)venus;
	const uint64_t most = host->config.outside_max, used = atomic_load(&host->outside_bytes);

	__atomic_store_n(&host->ctrl->outside_max, used < most && bytes < most - used ? used + bytes : most, __ATOMIC_RELAXED);
}

static int by_place(const void *a, const void *b)
{
	const struct span *x = a, *y = b;

	return x->at < y->at ? -1 : x->at > y->at;
}

static int by_bytes(const void *a, const void *b)
{
	const struct share *x = a, *y = b;
	const uint64_t p = x->inside + x->outside, q = y->inside + y->outside;

	return p > q ? -1 : p < q;
}

/* 자원의 줄을 훑어 몫마다 더하고, 창 안의 자리를 spans 에 적는다. 돌려주는 값은 몫의 수 */
static uint32_t gather(struct pv_host *host, struct share *shares, struct span *spans, uint32_t *span_count)
{
	uint32_t n = 0, i;

	pthread_mutex_lock(&host->live_mutex);
	for (const struct pv_res *r = host->live; r; r = r->next) {
		for (i = 0; i < n && (shares[i].owner != r->owner || strcmp(shares[i].name, r->owner_name)); i++)
			;
		if (i == SHARES)
			i--; /* 넘친 것은 마지막 줄에 모은다 */
		if (i == n) {
			shares[n].owner = r->owner;
			memcpy(shares[n++].name, r->owner_name, sizeof(shares->name));
		}
		shares[i].count++;
		if (r->range.outside) {
			shares[i].outside += r->range.size;
			continue;
		}
		shares[i].inside += r->range.size;
		if (*span_count < PV_RES_MAX)
			spans[(*span_count)++] = (struct span){ (uint8_t *)r->range.ptr - host->win, r->range.size };
	}
	pthread_mutex_unlock(&host->live_mutex);
	return n;
}

void pocketop_venus_describe(struct pocketop_venus *venus, char *out, size_t size)
{
	struct pv_host *host = (struct pv_host *)venus;
	struct share *shares = calloc(SHARES, sizeof(*shares));
	struct span *spans = malloc(PV_RES_MAX * sizeof(*spans));
	uint64_t used = 0, hole = 0, end = PV_OFF_DATA;
	uint32_t count = 0, n;
	size_t len = 0;

	if (size)
		out[0] = '\0';
	if (!shares || !spans || !size)
		goto out;
	n = gather(host, shares, spans, &count);
	qsort(spans, count, sizeof(*spans), by_place);
	for (uint32_t i = 0; i <= count; i++) {
		const uint64_t at = i < count ? spans[i].at : host->config.window_size;

		if (at > end && at - end > hole)
			hole = at - end;
		if (i < count) {
			used += spans[i].size;
			if (at + spans[i].size > end)
				end = at + spans[i].size;
		}
	}
	qsort(shares, n, sizeof(*shares), by_bytes);
	len = (size_t)snprintf(out, size, "%s, 창 %.1f/%zuMB (가장 큰 빈 자리 %.1fMB), 창 밖 %.1f/%zuMB, 프로그램이 바로 잡은 것 %.1fMB (가장 많을 때 %.1fMB, 기다린 시간 %llums, 거절 %llu번)", host->device, used / 1048576.0,
			       (host->config.window_size - PV_OFF_DATA) >> 20, hole / 1048576.0,
			       atomic_load(&host->outside_bytes) / 1048576.0, (size_t)(host->config.outside_max >> 20),
			       atomic_load(&host->own_bytes) / 1048576.0, atomic_load(&host->own_peak) / 1048576.0,
			       (unsigned long long)atomic_load(&host->own_waited_ns) / 1000000, (unsigned long long)atomic_load(&host->own_refused));
	for (uint32_t i = 0; i < n && len < size; i++)
		len += (size_t)snprintf(out + len, size - len, "\n  %s#%u 창 %.1fMB, 밖 %.1fMB, 자원 %u",
					shares[i].owner ? shares[i].name : "화면", shares[i].owner,
					shares[i].inside / 1048576.0, shares[i].outside / 1048576.0, shares[i].count);
out:
	free(spans);
	free(shares);
}

uint32_t pocketop_venus_take_frames(struct pocketop_venus *venus, struct pocketop_venus_frame *out,
				    uint32_t max)
{
	struct pv_host *host = (struct pv_host *)venus;
	uint32_t n = 0;

	pthread_mutex_lock(&host->frame_mutex);
	while (n < max && host->frame_head != host->frame_tail)
		out[n++] = host->frames[host->frame_head++ % PV_FRAMES];
	pthread_mutex_unlock(&host->frame_mutex);
	return n;
}

/* ---- 화면 ---- */

/* 게스트에게 그 화면의 크기를 알린다. 폭이 0 이면 뺀다 */
static void tell_mode(struct pv_host *host, uint32_t index, uint32_t width, uint32_t height, uint32_t refresh_mhz, uint32_t flags)
{
	struct pv_mode *mode = (struct pv_mode *)(host->win + (index == PV_SCREEN_MAIN ? PV_OFF_MODE : PV_OFF_MODE2));
	const uint32_t seq = mode->seq | 1u;

	__atomic_store_n(&mode->seq, seq, __ATOMIC_RELAXED);
	__atomic_thread_fence(__ATOMIC_SEQ_CST);
	__atomic_store_n(&mode->width, width, __ATOMIC_RELAXED);
	__atomic_store_n(&mode->height, height, __ATOMIC_RELAXED);
	__atomic_store_n(&mode->refresh_mhz, refresh_mhz, __ATOMIC_RELAXED);
	__atomic_store_n(&mode->flags, flags, __ATOMIC_RELAXED);
	__atomic_store_n(&mode->seq, seq + 1, __ATOMIC_RELEASE);
	pv_notify_guest(host, true);
}

/* 돌고 있는 화면을 만들어 앞선 것과 바꾼다. 안 되면 거짓이고 앞선 것은 그대로다 */
static bool swap_screen(struct pv_host *host, uint32_t index, const struct pocketop_venus_display *display)
{
	struct pv_screen *screen = &host->screens[index];
	struct pv_display *d = pv_display_create(host, display, index == PV_SCREEN_MAIN ? PV_OFF_DISP : PV_OFF_DISP2);
	uint32_t flags = 0;
	bool ok = d && pv_display_start(d);

	if (ok) {
		flags = pv_display_direct(d) ? PV_MODE_F_DIRECT : 0;
		end_screen(host, index, false);
		pthread_mutex_lock(&screen->mutex);
		ok = !screen->closed;
		if (ok)
			screen->display = d;
		pthread_mutex_unlock(&screen->mutex);
	}
	if (ok)
		tell_mode(host, index, display->width, display->height, display->refresh_mhz, flags);
	else if (d)
		pv_display_destroy(d);
	return ok;
}

bool pocketop_venus_set_display(struct pocketop_venus *venus, const struct pocketop_venus_display *display)
{
	struct pv_host *host = (struct pv_host *)venus;

	return host->has_screens && swap_screen(host, PV_SCREEN_MAIN, display);
}

void pocketop_venus_set_refresh(struct pocketop_venus *venus, uint32_t refresh_mhz)
{
	struct pv_host *host = (struct pv_host *)venus;
	struct pv_screen *screen = &host->screens[PV_SCREEN_MAIN];
	uint32_t width = 0, height = 0;
	bool direct = false;

	pthread_mutex_lock(&screen->mutex);
	if (screen->display) {
		pv_display_size(screen->display, &width, &height);
		direct = pv_display_direct(screen->display);
	}
	pthread_mutex_unlock(&screen->mutex);
	if (width)
		tell_mode(host, PV_SCREEN_MAIN, width, height, refresh_mhz, direct ? PV_MODE_F_DIRECT : 0);
}

void pocketop_venus_set_lead(struct pocketop_venus *venus, int32_t lead_us)
{
	struct pv_host *host = (struct pv_host *)venus;
	struct pv_screen *screen = &host->screens[PV_SCREEN_MAIN];

	pthread_mutex_lock(&screen->mutex);
	if (screen->display)
		pv_display_lead(screen->display, lead_us);
	pthread_mutex_unlock(&screen->mutex);
}

bool pocketop_venus_set_second(struct pocketop_venus *venus, const struct pocketop_venus_display *display)
{
	struct pv_host *host = (struct pv_host *)venus;
	struct pocketop_venus_display copied;

	if (!host->has_screens)
		return !display;
	if (display) {
		copied = *display;
		copied.direct = 0;
		if (swap_screen(host, PV_SCREEN_SECOND, &copied))
			return true;
	}
	tell_mode(host, PV_SCREEN_SECOND, 0, 0, 0, 0);
	end_screen(host, PV_SCREEN_SECOND, false);
	return !display;
}

static void screen_released(struct pocketop_venus *venus, uint32_t index, uint32_t buffer, int release_fd)
{
	struct pv_screen *screen = &((struct pv_host *)venus)->screens[index];

	pthread_mutex_lock(&screen->mutex);
	if (screen->display)
		pv_display_released(screen->display, buffer, release_fd);
	else if (release_fd >= 0)
		close(release_fd);
	pthread_mutex_unlock(&screen->mutex);
}

static void screen_latched(struct pocketop_venus *venus, uint32_t index, uint64_t frame, uint64_t time_ns)
{
	struct pv_screen *screen = &((struct pv_host *)venus)->screens[index];

	pthread_mutex_lock(&screen->mutex);
	if (screen->display)
		pv_display_latched(screen->display, frame, time_ns);
	pthread_mutex_unlock(&screen->mutex);
}

static void screen_vsync(struct pocketop_venus *venus, uint32_t index, uint64_t time_ns, uint64_t period_ns)
{
	struct pv_screen *screen = &((struct pv_host *)venus)->screens[index];

	pthread_mutex_lock(&screen->mutex);
	if (screen->display)
		pv_display_vsync(screen->display, time_ns, period_ns);
	pthread_mutex_unlock(&screen->mutex);
}

static uint32_t screen_take_frames(struct pocketop_venus *venus, uint32_t index, struct pocketop_venus_display_frame *out,
				   uint32_t max)
{
	struct pv_screen *screen = &((struct pv_host *)venus)->screens[index];
	uint32_t n = 0;

	pthread_mutex_lock(&screen->mutex);
	if (screen->display)
		n = pv_display_take_frames(screen->display, out, max);
	pthread_mutex_unlock(&screen->mutex);
	return n;
}

static int screen_read(struct pocketop_venus *venus, uint32_t index, uint32_t buffer, void *rgba)
{
	struct pv_screen *screen = &((struct pv_host *)venus)->screens[index];
	int ret;

	pthread_mutex_lock(&screen->mutex);
	ret = screen->display && pv_display_read(screen->display, buffer, rgba) ? 0 : -1;
	pthread_mutex_unlock(&screen->mutex);
	return ret;
}

void pocketop_venus_released(struct pocketop_venus *venus, uint32_t buffer, int release_fd)
{
	screen_released(venus, PV_SCREEN_MAIN, buffer, release_fd);
}

void pocketop_venus_latched(struct pocketop_venus *venus, uint64_t frame, uint64_t time_ns)
{
	screen_latched(venus, PV_SCREEN_MAIN, frame, time_ns);
}

void pocketop_venus_vsync(struct pocketop_venus *venus, uint64_t time_ns, uint64_t period_ns)
{
	screen_vsync(venus, PV_SCREEN_MAIN, time_ns, period_ns);
}

uint32_t pocketop_venus_take_display_frames(struct pocketop_venus *venus, struct pocketop_venus_display_frame *out,
					    uint32_t max)
{
	return screen_take_frames(venus, PV_SCREEN_MAIN, out, max);
}

int pocketop_venus_read_buffer(struct pocketop_venus *venus, uint32_t buffer, void *rgba)
{
	return screen_read(venus, PV_SCREEN_MAIN, buffer, rgba);
}

void pocketop_venus_second_released(struct pocketop_venus *venus, uint32_t buffer, int release_fd)
{
	screen_released(venus, PV_SCREEN_SECOND, buffer, release_fd);
}

void pocketop_venus_second_latched(struct pocketop_venus *venus, uint64_t frame, uint64_t time_ns)
{
	screen_latched(venus, PV_SCREEN_SECOND, frame, time_ns);
}

void pocketop_venus_second_vsync(struct pocketop_venus *venus, uint64_t time_ns, uint64_t period_ns)
{
	screen_vsync(venus, PV_SCREEN_SECOND, time_ns, period_ns);
}

uint32_t pocketop_venus_take_second_frames(struct pocketop_venus *venus, struct pocketop_venus_display_frame *out,
					   uint32_t max)
{
	return screen_take_frames(venus, PV_SCREEN_SECOND, out, max);
}

int pocketop_venus_read_second(struct pocketop_venus *venus, uint32_t buffer, void *rgba)
{
	return screen_read(venus, PV_SCREEN_SECOND, buffer, rgba);
}

/* 우리 스레드와 virglrenderer 의 스레드는 이름으로 안다: 뒤의 것은 우리가 만들지 않는다 */
uint32_t pocketop_venus_get_threads(struct pocketop_venus *venus, int32_t *tids, uint32_t max)
{
	DIR *dir = opendir("/proc/self/task");
	struct dirent *entry;
	uint32_t n = 0;

	(void)venus;
	while (dir && n < max && (entry = readdir(dir))) {
		char path[64], name[32] = "";
		FILE *f;

		if (entry->d_name[0] == '.')
			continue;
		snprintf(path, sizeof(path), "/proc/self/task/%.16s/comm", entry->d_name);
		f = fopen(path, "re");
		if (!f)
			continue;
		if (fgets(name, sizeof(name), f) && (!strncmp(name, "pv-", 3) || !strncmp(name, "vkr-ring-", 9) ||
						   !strncmp(name, "vkr-queue", 9)))
			tids[n++] = atoi(entry->d_name);
		fclose(f);
	}
	if (dir)
		closedir(dir);
	return n;
}
