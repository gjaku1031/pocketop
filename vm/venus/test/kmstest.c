/* SPDX-License-Identifier: MIT */
/*
 * 게스트의 화면 장치 시험. PT|<이름>|PASS·FAIL·INFO 줄을 낸다. 이름은 환경 변수 PT_STEP.
 *
 *   kmstest info              모니터·모드·형식과, KWin 이 보는 기능들
 *   kmstest flip <장> [버퍼]  무늬를 CPU 로 그려 원자 커밋으로 내고, flip 의 때를 본다
 *   kmstest gl <장> [버퍼] [박자] [앞 ms]
 *                             같은 무늬를 KWin 의 길로: GBM 버퍼에 GL 로 그리고 IN_FENCE 를 단다 (kmstest-gl 에만).
 *                             박자를 주면 간격의 중앙값이 그보다 길 때 실패한다. 앞 ms 를 주면 다 그린 뒤 다음 vblank 의
 *                             그만큼 앞까지 기다렸다 낸다
 *   kmstest reject            받으면 안 되는 것들을 거절하는지
 *   kmstest off               KWin 이 화면을 끄고 켜는 것(DPMS)과 같은 커밋이 바로 돌아오고, 켠 뒤에 그림이 나오는지
 *   kmstest second            둘째 화면을 꽂고, 크기를 바꾸고, 빼는 동안 두 화면이 제 박자로 나오는지. ASK 줄로 밖에 부탁한다
 *   kmstest resize [direct]   도는 동안 모니터를 크기와 주사율이 다른 것으로 바꾼다. 커넥터는 한 번도 빠지지 않고, 그림은 새 크기로 나온다.
 *                             kmstest-gl 이면 GL 로 그린다. direct 면 바로 그리는 길의 화면으로 바꿔 가며 본다
 *   kmstest clog              앱이 요청을 읽지 않을 때 요청 링이 가득 차고, 커널이 이음을 끊어 오류로 끝나는지
 *   kmstest hold <초>         flip 하나를 내고 멈춰 있다 (앱이 답하지 않을 때의 시험은 밖에서 앱을 멈춘다)
 *
 * 무늬: 픽셀(x, y) = (x + n, y + 3n, n). n 은 장마다 하나씩 는다. 앱 쪽의 host/fake-screen.c 가 견준다.
 */
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <time.h>
#include <unistd.h>
#include <drm_fourcc.h>
#include <xf86drm.h>
#include <xf86drmMode.h>

#ifdef WITH_GL
#include "gl-paint.h"
#endif

#define MAX_BUFFERS 8

static const char *step = "kms";
static int fd;

/* 화면 하나: 커넥터, CRTC, 플레인이 하나씩이다 */
struct head {
	uint32_t conn_id, crtc_id, plane_id, mode_blob;
	drmModeModeInfo mode;
	uint32_t ids[11]; /* 플레인의 속성 번호 */
};

static struct head heads[2], *at = &heads[0]; /* 아래의 함수들이 다루는 화면 */

struct buffer {
	uint32_t handle, fb, pitch;
	uint64_t size;
	uint8_t *map;
#ifdef WITH_GL
	struct gl_buffer gl;
#endif
};

static void die(const char *what)
{
	printf("PT|%s|FAIL|%s: %s\n", step, what, strerror(errno));
	exit(1);
}

static double now(void)
{
	struct timespec ts;

	clock_gettime(CLOCK_MONOTONIC, &ts);
	return ts.tv_sec + ts.tv_nsec / 1e9;
}

static uint32_t prop(uint32_t object, uint32_t type, const char *name, uint64_t *value)
{
	drmModeObjectProperties *props = drmModeObjectGetProperties(fd, object, type);
	uint32_t id = 0;

	for (uint32_t i = 0; props && i < props->count_props; i++) {
		drmModePropertyRes *p = drmModeGetProperty(fd, props->props[i]);

		if (p && !strcmp(p->name, name)) {
			id = p->prop_id;
			if (value)
				*value = props->prop_values[i];
		}
		drmModeFreeProperty(p);
	}
	drmModeFreeObjectProperties(props);
	return id;
}

/* 이어져 있으면 모드를 읽는다 */
static bool read_mode(struct head *h)
{
	drmModeConnector *conn = drmModeGetConnector(fd, h->conn_id);
	const bool on = conn && conn->connection == DRM_MODE_CONNECTED && conn->count_modes == 1;

	if (on) {
		h->mode = conn->modes[0];
		if (drmModeCreatePropertyBlob(fd, &h->mode, sizeof(h->mode), &h->mode_blob))
			die("모드");
	}
	drmModeFreeConnector(conn);
	return on;
}

static void open_card(void)
{
	for (int i = 0; i < 8; i++) {
		char path[32];

		snprintf(path, sizeof(path), "/dev/dri/card%d", i);
		fd = open(path, O_RDWR | O_CLOEXEC);
		if (fd >= 0)
			break;
	}
	if (fd < 0)
		die("card 노드 열기");
	if (drmSetClientCap(fd, DRM_CLIENT_CAP_UNIVERSAL_PLANES, 1) || drmSetClientCap(fd, DRM_CLIENT_CAP_ATOMIC, 1))
		die("원자 커밋 켜기");

	drmModeRes *res = drmModeGetResources(fd);
	drmModePlaneRes *planes = drmModeGetPlaneResources(fd);
	if (!res || !planes || res->count_connectors != 2 || res->count_crtcs != 2 || planes->count_planes != 2)
		die("커넥터·CRTC·플레인이 둘씩");
	for (int i = 0; i < 2; i++) {
		drmModePlane *plane = drmModeGetPlane(fd, planes->planes[i]);

		heads[i].conn_id = res->connectors[i];
		heads[i].crtc_id = res->crtcs[i];
		heads[i].plane_id = planes->planes[i];
		if (!plane || plane->possible_crtcs != 1u << i)
			die("플레인은 제 CRTC 에만");
	}
	if (!read_mode(&heads[0])) {
		errno = ENODEV;
		die("모니터가 이어져 있고 모드가 하나");
	}
	if (read_mode(&heads[1])) {
		errno = EEXIST;
		die("둘째 화면은 켜기 전에는 빠져 있음");
	}
}

static struct buffer make_buffer(uint32_t w, uint32_t h, uint32_t format, bool must)
{
	struct buffer b = { 0 };
	uint32_t handles[4] = { 0 }, pitches[4] = { 0 }, offsets[4] = { 0 };
	uint64_t offset, modifiers[4] = { DRM_FORMAT_MOD_LINEAR };

	if (drmModeCreateDumbBuffer(fd, w, h, 32, 0, &b.handle, &b.pitch, &b.size) ||
	    drmModeMapDumbBuffer(fd, b.handle, &offset))
		die("버퍼 만들기");
	b.map = mmap(NULL, b.size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, (off_t)offset);
	if (b.map == MAP_FAILED)
		die("버퍼 매핑");
	handles[0] = b.handle;
	pitches[0] = b.pitch;
	if (drmModeAddFB2WithModifiers(fd, w, h, format, handles, pitches, offsets, modifiers, &b.fb,
				       DRM_MODE_FB_MODIFIERS) && must)
		die("그림으로 올리기");
	return b;
}

#ifdef WITH_GL
static struct buffer make_gl_buffer(void)
{
	struct buffer b = { .gl = gl_buffer_create(at->mode.hdisplay, at->mode.vdisplay, DRM_FORMAT_XBGR8888) };
	const uint32_t handles[4] = { b.gl.handle }, pitches[4] = { b.gl.stride }, offsets[4] = { b.gl.offset };
	const uint64_t modifiers[4] = { b.gl.modifier };

	if (drmModeAddFB2WithModifiers(fd, at->mode.hdisplay, at->mode.vdisplay, DRM_FORMAT_XBGR8888, handles, pitches, offsets,
				       modifiers, &b.fb, DRM_MODE_FB_MODIFIERS))
		die("GL 의 그림으로 올리기");
	return b;
}
#endif

/* 그리고, 다 그려지면 끝나는 울타리를 돌려준다. -1 이면 이미 다 그렸다 */
static int paint(const struct buffer *b, uint8_t n)
{
#ifdef WITH_GL
	if (!b->map)
		return gl_paint(&b->gl, at->mode.hdisplay, at->mode.vdisplay, n);
#endif
	for (uint32_t y = 0; y < at->mode.vdisplay; y++) {
		uint32_t *row = (uint32_t *)(b->map + (size_t)y * b->pitch);
		const uint32_t rest = (uint32_t)(uint8_t)(y + 3 * n) << 8 | (uint32_t)n << 16;

		for (uint32_t x = 0; x < at->mode.hdisplay; x++)
			row[x] = (uint8_t)(x + n) | rest;
	}
	return -1;
}

/* modeset 이면 모니터를 켠다. test 면 묻기만 한다. */
static int commit(uint32_t fb, uint32_t w, uint32_t h, bool modeset, uint32_t flags, int fence)
{
	drmModeAtomicReq *req = drmModeAtomicAlloc();
	const struct {
		const char *name;
		uint64_t value;
	} values[] = {
		{ "FB_ID", fb }, { "CRTC_ID", at->crtc_id }, { "SRC_X", 0 }, { "SRC_Y", 0 },
		{ "SRC_W", (uint64_t)w << 16 }, { "SRC_H", (uint64_t)h << 16 }, { "CRTC_X", 0 }, { "CRTC_Y", 0 },
		{ "CRTC_W", w }, { "CRTC_H", h }, { "IN_FENCE_FD", (uint64_t)(int64_t)fence },
	};
	int ret;

	for (uint32_t i = 0; i < 11; i++) {
		if (!at->ids[i])
			at->ids[i] = prop(at->plane_id, DRM_MODE_OBJECT_PLANE, values[i].name, NULL);
		drmModeAtomicAddProperty(req, at->plane_id, at->ids[i], values[i].value);
	}
	if (modeset) {
		drmModeAtomicAddProperty(req, at->conn_id, prop(at->conn_id, DRM_MODE_OBJECT_CONNECTOR, "CRTC_ID", NULL), at->crtc_id);
		drmModeAtomicAddProperty(req, at->crtc_id, prop(at->crtc_id, DRM_MODE_OBJECT_CRTC, "MODE_ID", NULL), at->mode_blob);
		drmModeAtomicAddProperty(req, at->crtc_id, prop(at->crtc_id, DRM_MODE_OBJECT_CRTC, "ACTIVE", NULL), 1);
		flags |= DRM_MODE_ATOMIC_ALLOW_MODESET;
	}
	ret = drmModeAtomicCommit(fd, req, flags, NULL);
	drmModeAtomicFree(req);
	return ret;
}

static void info(void)
{
	uint64_t hotspot, modifiers, clock;
	drmModePlane *plane = drmModeGetPlane(fd, at->plane_id);
	char formats[64] = "";

	for (uint32_t i = 0; plane && i < plane->count_formats && i < 8; i++)
		snprintf(formats + strlen(formats), sizeof(formats) - strlen(formats), " %.4s", (char *)&plane->formats[i]);
	hotspot = drmSetClientCap(fd, DRM_CLIENT_CAP_CURSOR_PLANE_HOTSPOT, 1) == 0;
	drmGetCap(fd, DRM_CAP_ADDFB2_MODIFIERS, &modifiers);
	drmGetCap(fd, DRM_CAP_TIMESTAMP_MONOTONIC, &clock);
	printf("PT|%s|%s|모드 %s, %.3fHz, 형식%s, 수정자 %d, 커서 기준점 %d, IN_FENCE_FD %d\n", step,
	       hotspot && modifiers && clock ? "PASS" : "FAIL", at->mode.name,
	       at->mode.clock * 1000.0 / at->mode.htotal / at->mode.vtotal, formats, (int)modifiers, (int)hotspot,
	       prop(at->plane_id, DRM_MODE_OBJECT_PLANE, "IN_FENCE_FD", NULL) != 0);
}

/* ---- flip ---- */

static unsigned got_seq;
static double got_time;
static bool flipped;

static void on_flip(int card, unsigned seq, unsigned sec, unsigned usec, unsigned crtc, void *data)
{
	(void)card;
	(void)crtc;
	(void)data;
	got_seq = seq;
	got_time = sec + usec / 1e6;
	flipped = true;
}

static void wait_flip(void)
{
	drmEventContext ctx = { .version = 3, .page_flip_handler2 = on_flip };
	struct pollfd pfd = { .fd = fd, .events = POLLIN };

	while (!flipped) {
		if (poll(&pfd, 1, 5000) != 1) {
			errno = ETIMEDOUT;
			die("flip 이 5초 안에 끝나지 않음");
		}
		drmHandleEvent(fd, &ctx);
	}
	flipped = false;
}

static int by_value(const void *a, const void *b)
{
	const double x = *(const double *)a, y = *(const double *)b;

	return x < y ? -1 : x > y;
}

/*
 * most_beats: 간격의 중앙값이 이보다 길면 실패. 0 이면 묻지 않는다.
 * late: 0 이 아니면 다 그린 뒤 다음 vblank 의 이만큼(초) 앞까지 기다렸다 낸다. KWin 이 그렇게 한다. 이때는 열에 아홉이
 * most_beats 안이어야 한다.
 */
static void flip(uint32_t frames, uint32_t count, bool gl, double most_beats, double late)
{
	const double period = (double)at->mode.htotal * at->mode.vtotal / (at->mode.clock * 1000.0);
	struct buffer buffers[MAX_BUFFERS];
	double *gaps = calloc(frames, sizeof(*gaps)), last = 0, t0;
	double *paints = calloc(frames, sizeof(*paints)), *draws = calloc(frames, sizeof(*draws));
	unsigned last_seq = 0, backwards = 0, wrong_seq = 0;

	for (uint32_t i = 0; i < count; i++)
#ifdef WITH_GL
		buffers[i] = gl ? make_gl_buffer() : make_buffer(at->mode.hdisplay, at->mode.vdisplay, DRM_FORMAT_XBGR8888, true);
#else
		buffers[i] = make_buffer(at->mode.hdisplay, at->mode.vdisplay, DRM_FORMAT_XBGR8888, true);
	(void)gl;
#endif
	t0 = now();
	for (uint32_t n = 0; n < frames; n++) {
		const struct buffer *b = &buffers[n % count];

		const double start = now();
		const int fence = paint(b, (uint8_t)n);
		struct pollfd drawn = { .fd = fence, .events = POLLIN };

		paints[n] = now() - start;
		if (fence >= 0)
			poll(&drawn, 1, 1000);
		draws[n] = now() - start;
		if (late && n) {
			const double left = last + period - late - now();

			if (left > 0)
				usleep((useconds_t)(left * 1e6));
		}
		if (commit(b->fb, at->mode.hdisplay, at->mode.vdisplay, n == 0, DRM_MODE_PAGE_FLIP_EVENT | DRM_MODE_ATOMIC_NONBLOCK,
			   fence))
			die("커밋");
		if (fence >= 0)
			close(fence);
		wait_flip();
		if (n) {
			const double gap = got_time - last, beats = gap / period;

			gaps[n - 1] = gap;
			if (gap <= 0 && !backwards++)
				printf("PT|%s|INFO|%u번째 장의 때가 앞 장보다 %.3fms 늦지 않음, 번호는 %u → %u\n", step, n, -gap * 1000,
				       last_seq, got_seq);
			/* 번호도 지난 박자만큼 늘어야 한다 */
			wrong_seq += got_seq - last_seq != (unsigned)(beats + 0.5);
		}
		last = got_time;
		last_seq = got_seq;
	}
	qsort(gaps, frames - 1, sizeof(*gaps), by_value);
	qsort(paints, frames, sizeof(*paints), by_value);
	qsort(draws, frames, sizeof(*draws), by_value);
	printf("PT|%s|INFO|그리라고 하기 %.2fms, 다 그려지기까지 %.2fms (중앙값)\n", step, paints[frames / 2] * 1000,
	       draws[frames / 2] * 1000);
	const double worst = gaps[late ? (frames - 1) * 9 / 10 : (frames - 1) / 2];
	const bool ok = !backwards && wrong_seq * 20 <= frames && (!most_beats || worst <= period * most_beats);
	printf("PT|%s|%s|%u장, 초당 %.1f장, 간격 중앙값 %.2fms (한 박자 %.2fms), 뒤로 간 것 %u, 번호가 안 맞는 것 %u\n", step,
	       ok ? "PASS" : "FAIL", frames, frames / (now() - t0), gaps[(frames - 1) / 2] * 1000, period * 1000, backwards,
	       wrong_seq);
	free(gaps);
	free(paints);
	free(draws);
	exit(!ok);
}

static void expect(bool refused, const char *what)
{
	if (!refused) {
		printf("PT|%s|FAIL|%s 를 받음\n", step, what);
		exit(1);
	}
}

static void reject(void)
{
	const uint32_t w = at->mode.hdisplay, h = at->mode.vdisplay, test = DRM_MODE_ATOMIC_TEST_ONLY;
	struct buffer good = make_buffer(w, h, DRM_FORMAT_XBGR8888, true);
	struct buffer small = make_buffer(w / 2, h / 2, DRM_FORMAT_XBGR8888, true);

	expect(make_buffer(w, h, DRM_FORMAT_XRGB8888, false).fb == 0, "XRGB8888 (안드로이드 버퍼와 바이트 순서가 다름)");
	expect(make_buffer(w, h, DRM_FORMAT_ARGB2101010, false).fb == 0, "10비트 형식");
	if (commit(good.fb, w, h, true, test, -1))
		die("맞는 커밋");
	expect(commit(small.fb, w / 2, h / 2, true, test, -1) != 0, "화면보다 작은 그림");
	expect(commit(small.fb, w, h, true, test, -1) != 0, "그림 밖까지 읽는 커밋");
	at->mode.hdisplay -= 8;
	drmModeCreatePropertyBlob(fd, &at->mode, sizeof(at->mode), &at->mode_blob);
	expect(commit(good.fb, w - 8, h, true, test, -1) != 0, "모니터와 다른 크기의 모드");
	printf("PT|%s|PASS|틀린 커밋을 모두 거절함\n", step);
}

/* CRTC 를 끄거나 켜고, 커밋이 돌아올 때까지 걸린 초를 돌려준다 */
static double power(bool on, uint32_t flags)
{
	drmModeAtomicReq *req = drmModeAtomicAlloc();
	const double start = now();

	drmModeAtomicAddProperty(req, at->crtc_id, prop(at->crtc_id, DRM_MODE_OBJECT_CRTC, "ACTIVE", NULL), on);
	if (drmModeAtomicCommit(fd, req, flags | DRM_MODE_ATOMIC_ALLOW_MODESET, NULL))
		die(on ? "화면 켜기" : "화면 끄기");
	drmModeAtomicFree(req);
	return now() - start;
}

/* 드라이버가 끝을 알리지 않으면 DRM 은 10초씩 기다린다. KWin 은 그동안 멎는다. */
static void off(void)
{
	struct buffer b = make_buffer(at->mode.hdisplay, at->mode.vdisplay, DRM_FORMAT_XBGR8888, true);
	double worst = 0;

	for (int i = 0; i < 4; i++) {
		double t;

		paint(&b, (uint8_t)i);
		if (commit(b.fb, at->mode.hdisplay, at->mode.vdisplay, i == 0, DRM_MODE_PAGE_FLIP_EVENT, -1))
			die("커밋");
		wait_flip();
		/* 두 번은 flip 의 알림도 달라고 한다: 꺼지는 커밋에도 와야 한다 */
		t = power(false, i % 2 ? DRM_MODE_PAGE_FLIP_EVENT : 0);
		if (i % 2)
			wait_flip();
		usleep(200 * 1000);
		const double on = power(true, 0);

		printf("PT|%s|INFO|%d번째: 끄기 %.2f초, 켜기 %.2f초\n", step, i + 1, t, on);
		worst = t > worst ? t : worst;
		worst = on > worst ? on : worst;
	}
	printf("PT|%s|%s|화면을 네 번 끄고 켬, 가장 오래 걸린 커밋 %.2f초\n", step, worst < 2 ? "PASS" : "FAIL", worst);
	exit(worst >= 2);
}

/* ---- 둘째 화면 ---- */

#ifdef WITH_GL
static bool draw_gl; /* begin 이 GL 의 버퍼를 만든다 */
#endif

struct run {
	struct head *head;
	struct buffer buffers[3];
	uint32_t n;
	bool waiting;
	double last, asked, longest; /* 앞 장의 때, 커밋한 때, 커밋에서 끝까지 가장 길었던 것 */
	double gaps[1024];
	uint32_t count;
};

static struct run runs[2];
static uint8_t next_n[2]; /* 무늬의 번호. 켤 때마다 이어 간다 */

static void on_either(int card, unsigned seq, unsigned sec, unsigned usec, unsigned crtc, void *data)
{
	const double when = sec + usec / 1e6, done = now();

	(void)card;
	(void)seq;
	(void)data;
	for (struct run *r = runs; r < runs + 2; r++) {
		if (!r->waiting || r->head->crtc_id != crtc)
			continue;
		r->waiting = false;
		if (r->last && r->count < 1024)
			r->gaps[r->count++] = when - r->last;
		r->last = when;
		if (done - r->asked > r->longest)
			r->longest = done - r->asked;
	}
}

static void begin(struct run *r, struct head *h)
{
	at = h;
	*r = (struct run){ .head = h };
	for (int i = 0; i < 3; i++)
#ifdef WITH_GL
		r->buffers[i] = draw_gl ? make_gl_buffer() : make_buffer(h->mode.hdisplay, h->mode.vdisplay, DRM_FORMAT_XBGR8888, true);
#else
		r->buffers[i] = make_buffer(h->mode.hdisplay, h->mode.vdisplay, DRM_FORMAT_XBGR8888, true);
#endif
}

static void send_next(struct run *r)
{
	const struct buffer *b = &r->buffers[r->n % 3];

	at = r->head;
	const int fence = paint(b, next_n[r->head - heads]++);

	r->asked = now();
	if (commit(b->fb, at->mode.hdisplay, at->mode.vdisplay, r->n == 0, DRM_MODE_PAGE_FLIP_EVENT | DRM_MODE_ATOMIC_NONBLOCK, fence))
		die(r->head == heads ? "모니터의 커밋" : "둘째 화면의 커밋");
	if (fence >= 0)
		close(fence);
	r->n++;
	r->waiting = true;
}

static void wait_either(void)
{
	drmEventContext ctx = { .version = 3, .page_flip_handler2 = on_either };
	struct pollfd pfd = { .fd = fd, .events = POLLIN };

	if (poll(&pfd, 1, 5000) != 1) {
		errno = ETIMEDOUT;
		die("flip 이 5초 안에 끝나지 않음");
	}
	drmHandleEvent(fd, &ctx);
}

/* 화면들을 seconds 초 동안 저마다의 박자로 낸다. 끝날 때 기다리는 flip 은 없다 */
static void play(uint32_t count, double seconds)
{
	const double until = now() + seconds;

	for (uint32_t i = 0; i < count; i++) {
		runs[i].count = 0;
		runs[i].last = runs[i].longest = 0;
	}
	while (now() < until) {
		for (uint32_t i = 0; i < count; i++)
			if (!runs[i].waiting)
				send_next(&runs[i]);
		wait_either();
	}
	while (runs[0].waiting || (count > 1 && runs[1].waiting))
		wait_either();
}

static double median(struct run *r)
{
	qsort(r->gaps, r->count, sizeof(*r->gaps), by_value);
	return r->count ? r->gaps[r->count / 2] * 1000 : 0;
}

static double beat(const struct head *h)
{
	return (double)h->mode.htotal * h->mode.vtotal / h->mode.clock;
}

/* 부탁하고, 커넥터가 그렇게 될 때까지 모니터를 계속 내며 기다린다. 걸린 초. w 가 0 이면 빠지기를 */
static double plug(const char *ask, uint32_t w, uint32_t h, uint32_t count)
{
	const double start = now();

	printf("PT|%s|ASK|second %s\n", step, ask);
	while (now() - start < 20) {
		const bool on = read_mode(&heads[1]);

		if (w ? on && heads[1].mode.hdisplay == w && heads[1].mode.vdisplay == h : !on)
			return now() - start;
		play(count, 0.05);
	}
	errno = ETIMEDOUT;
	die(ask);
	return 0;
}

/* CRTC 를 끄고 커넥터를 뗀다. 컴포지터가 빠진 모니터에 하는 일 */
static void release_head(struct head *h)
{
	drmModeAtomicReq *req = drmModeAtomicAlloc();

	drmModeAtomicAddProperty(req, h->conn_id, prop(h->conn_id, DRM_MODE_OBJECT_CONNECTOR, "CRTC_ID", NULL), 0);
	drmModeAtomicAddProperty(req, h->crtc_id, prop(h->crtc_id, DRM_MODE_OBJECT_CRTC, "MODE_ID", NULL), 0);
	drmModeAtomicAddProperty(req, h->crtc_id, prop(h->crtc_id, DRM_MODE_OBJECT_CRTC, "ACTIVE", NULL), 0);
	drmModeAtomicAddProperty(req, h->plane_id, prop(h->plane_id, DRM_MODE_OBJECT_PLANE, "FB_ID", NULL), 0);
	drmModeAtomicAddProperty(req, h->plane_id, prop(h->plane_id, DRM_MODE_OBJECT_PLANE, "CRTC_ID", NULL), 0);
	if (drmModeAtomicCommit(fd, req, DRM_MODE_ATOMIC_ALLOW_MODESET, NULL))
		die("빠진 화면 끄기");
	drmModeAtomicFree(req);
}

static void second(void)
{
	static const struct {
		const char *ask;
		uint32_t w, h;
	} sizes[] = { { "check:320x240@60:4:10", 320, 240 }, { "check:240x320@30:4", 240, 320 }, { "check:200x120@45:4", 200, 120 } };
	double alone, slowest = 0;
	bool ok = true;

	begin(&runs[0], &heads[0]);
	play(1, 3);
	alone = median(&runs[0]);
	printf("PT|%s|INFO|모니터만: %u장, 간격 중앙값 %.2fms (한 박자 %.2fms)\n", step, runs[0].count, alone, beat(&heads[0]));
	for (uint32_t i = 0; i < 3; i++) {
		/* 첫 번째는 새로 꽂고, 그 뒤는 꽂힌 채로 크기를 바꾼다. 그동안 옛 크기로 계속 낸다 */
		const double took = plug(sizes[i].ask, sizes[i].w, sizes[i].h, i ? 2 : 1);

		if (i)
			release_head(&heads[1]);
		begin(&runs[1], &heads[1]);
		play(2, 4);
		const double first = median(&runs[0]), other = median(&runs[1]);
		const bool good = first < alone * 1.25 && other < beat(&heads[1]) * 1.5 + 1 && runs[1].longest < 0.095;

		printf("PT|%s|%s|%s 가 %.2f초 만에 꽂힘. 모니터 %u장 %.2fms, 둘째 %u장 %.2fms (한 박자 %.2fms), 둘째의 가장 늦은 flip %.0fms\n", step,
		       good ? "PASS" : "FAIL", sizes[i].ask, took, runs[0].count, first, runs[1].count, other, beat(&heads[1]),
		       runs[1].longest * 1000);
		ok = ok && good;
	}
	/* 빠진 뒤에도 컴포지터가 알기까지는 낸다. 그 flip 도 앱을 기다리다 끝나면 안 된다 */
	slowest = plug("off", 0, 0, 2);
	play(2, 1);
	ok = ok && runs[1].longest < 0.095;
	printf("PT|%s|%s|%.2f초 만에 빠짐. 빠진 뒤의 가장 늦은 flip %.0fms\n", step, runs[1].longest < 0.095 ? "PASS" : "FAIL", slowest,
	       runs[1].longest * 1000);
	release_head(&heads[1]);
	play(1, 2);
	printf("PT|%s|%s|다시 모니터만: 간격 중앙값 %.2fms\n", step, median(&runs[0]) < alone * 1.25 ? "PASS" : "FAIL", median(&runs[0]));
	exit(!ok);
}

/* ---- 모니터 바꾸기 ---- */

static void free_buffers(struct run *r)
{
	for (int i = 0; i < 3; i++) {
		struct buffer *b = &r->buffers[i];

		drmModeRmFB(fd, b->fb);
#ifdef WITH_GL
		if (!b->map) {
			gl_buffer_destroy(&b->gl);
			continue;
		}
#endif
		munmap(b->map, b->size);
		drmModeDestroyDumbBuffer(fd, b->handle);
	}
}

/* 모니터의 모드가 이렇게 될 때까지 옛 그림을 계속 내며 기다린다. 걸린 초 */
static double wait_mode(uint32_t w, uint32_t h, double hz)
{
	const double start = now();

	while (now() - start < 20) {
		struct head seen = heads[0];

		if (!read_mode(&seen)) {
			errno = ENODEV;
			die("바꾸는 동안 모니터가 빠짐");
		}
		const double at_hz = 1000 / beat(&seen);

		if (seen.mode.hdisplay == w && seen.mode.vdisplay == h && at_hz > hz - 0.5 && at_hz < hz + 0.5) {
			heads[0] = seen;
			return now() - start;
		}
		play(1, 0.05);
	}
	errno = ETIMEDOUT;
	die("모드가 바뀌지 않음");
	return 0;
}

/* 부탁한 것을 마지막 것만 보고 따른다. keep 이면 크기가 같아 옛 버퍼를 그대로 쓴다(KWin 이 그렇게 한다). 됐으면 참 */
static bool change(const char *const *asks, uint32_t w, uint32_t h, double hz, bool keep, double seconds)
{
	struct run old;
	double took;
	bool ok;

	for (; *asks; asks++)
		printf("PT|%s|ASK|main %s\n", step, *asks);
	took = wait_mode(w, h, hz);
	old = runs[0];
	if (keep)
		runs[0].n = 0; /* 새 모드를 거는 커밋 */
	else
		begin(&runs[0], &heads[0]);
	play(1, seconds);
	/* 옛 버퍼는 새 그림이 나온 뒤에 놓는다 */
	if (!keep)
		free_buffers(&old);
	const double mid = median(&runs[0]);

	ok = runs[0].count > 3 && runs[0].longest < 0.095;
	if (seconds >= 2 || !ok)
		printf("PT|%s|%s|%ux%u@%.0f 이 %.2f초 만에 됨%s: %u장, 간격 중앙값 %.2fms (한 박자 %.2fms), 가장 늦은 flip %.0fms\n", step, ok ? "PASS" : "FAIL",
		       w, h, hz, took, keep ? " (옛 버퍼 그대로)" : "", runs[0].count, mid, beat(&heads[0]), runs[0].longest * 1000);
	return ok;
}

#define ASKS(...) (const char *const[]){ __VA_ARGS__, NULL }

static void resize(bool direct)
{
	bool ok;

	begin(&runs[0], &heads[0]);
	play(1, 2);
	if (direct) {
		/* 바로 → 바로(크기가 다름) → 복사(크기가 같아 옛 화면의 버퍼에 계속 그림) → 바로(같은 버퍼) → 바로(새 버퍼) */
		ok = change(ASKS("check:direct:640x480@50:6:10"), 640, 480, 50, false, 2);
		ok &= change(ASKS("check:640x480@90:4"), 640, 480, 90, true, 3);
		ok &= change(ASKS("check:direct:640x480@60:6:10"), 640, 480, 60, true, 3);
		ok &= change(ASKS("check:direct:800x600@60:6:10"), 800, 600, 60, false, 2);
	} else {
		ok = change(ASKS("check:640x480@75:4"), 640, 480, 75, false, 2);
		ok &= change(ASKS("@50"), 640, 480, 50, true, 2);
		/* 잇달아 바꾸면 마지막 것이 남는다 */
		ok &= change(ASKS("check:1024x768@60:4", "check:640x400@60:4", "check:960x540@60:4"), 960, 540, 60, false, 2);
	}
	/* 되풀이해 바꿔도 앱과 커널에 남는 것이 없어야 한다 */
	for (int i = 1; i <= 24 && ok; i++) {
		static const char *const specs[2][2] = { { "check:800x600@60:4:10", "check:640x480@60:4:10" },
							 { "check:direct:800x600@60:6:10", "check:direct:640x480@60:6:10" } };
		const uint32_t w = i % 2 ? 640 : 800, h = i % 2 ? 480 : 600;

		ok = change(ASKS(specs[direct][i % 2]), w, h, 60, false, 0.4);
		if (i % 4 == 0) {
			printf("PT|%s|ASK|mark resize-%d\n", step, i);
			play(1, 1.2);
		}
	}
	printf("PT|%s|%s|모니터를 되풀이해 바꿈\n", step, ok ? "PASS" : "FAIL");
	exit(!ok);
}

/* 메모리를 만들고 놓기를 되풀이한다. 앱이 읽지 않으면 링이 차고, 그 뒤의 요청은 버려지는 대신 오류여야 한다 */
static void clog_ring(void)
{
	double worst = 0;

	for (int i = 0; i < 20000; i++) {
		const double start = now();
		uint32_t handle, pitch;
		uint64_t size;
		const int ret = drmModeCreateDumbBuffer(fd, 64, 64, 32, 0, &handle, &pitch, &size) ? errno : 0;

		if (!ret)
			drmModeDestroyDumbBuffer(fd, handle);
		worst = now() - start > worst ? now() - start : worst;
		if (ret) {
			const bool ok = ret == ENODEV && worst > 5 && worst < 15;

			printf("PT|%s|%s|버퍼 %d개를 만들고 놓은 뒤 %.1f초를 기다리고 끝남: %s\n", step, ok ? "PASS" : "FAIL", i,
			       worst, strerror(ret));
			exit(!ok);
		}
	}
	printf("PT|%s|FAIL|요청 링이 차지 않음\n", step);
	exit(1);
}

int main(int argc, char **argv)
{
	const char *what = argc > 1 ? argv[1] : "info";

	setvbuf(stdout, NULL, _IOLBF, 0);
	if (getenv("PT_STEP"))
		step = getenv("PT_STEP");
	open_card();
	if (!strcmp(what, "info"))
		info();
	else if (!strcmp(what, "flip"))
		flip(argc > 2 ? (uint32_t)atoi(argv[2]) : 60, argc > 3 ? (uint32_t)atoi(argv[3]) : 3, false, 0, 0);
#ifdef WITH_GL
	else if (!strcmp(what, "gl")) {
		gl_open(fd);
		flip(argc > 2 ? (uint32_t)atoi(argv[2]) : 60, argc > 3 ? (uint32_t)atoi(argv[3]) : 3, true,
		     argc > 4 ? atof(argv[4]) : 0, argc > 5 ? atof(argv[5]) / 1000 : 0);
	}
#endif
	else if (!strcmp(what, "reject"))
		reject();
	else if (!strcmp(what, "off"))
		off();
	else if (!strcmp(what, "second"))
		second();
	else if (!strcmp(what, "resize")) {
#ifdef WITH_GL
		gl_open(fd);
		draw_gl = true;
#endif
		resize(argc > 2 && !strcmp(argv[2], "direct"));
	}
	else if (!strcmp(what, "clog"))
		clog_ring();
	else if (!strcmp(what, "hold")) {
		struct buffer b = make_buffer(at->mode.hdisplay, at->mode.vdisplay, DRM_FORMAT_XBGR8888, true);

		paint(&b, 7);
		if (commit(b.fb, at->mode.hdisplay, at->mode.vdisplay, true, DRM_MODE_PAGE_FLIP_EVENT, -1))
			die("커밋");
		wait_flip();
		sleep(argc > 2 ? (unsigned)atoi(argv[2]) : 5);
	} else {
		return 2;
	}
	return 0;
}
