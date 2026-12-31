/* SPDX-License-Identifier: MIT */
/*
 * 시험용: 앱과 SurfaceFlinger 를 흉내 낸다. 진짜 화면처럼 박자마다 한 번만 장을 집고, 앞 장의 버퍼는 그때 돌려준다.
 * 진짜와 다른 것: 집은 때가 곧 박자이다. 놓임 울타리는 lag 가 0 이면 이미 끝나 있고, 아니면 집은 뒤 그만큼
 * 지나서 끝난다(진짜 화면은 다음 박자에야 옛 버퍼를 다 읽는다). 그때까지 그림이 그대로인지도 본다.
 */
#include <errno.h>
#include <poll.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/eventfd.h>
#include <time.h>
#include <unistd.h>
#include <zlib.h>

#include "fake-screen.h"

#define QUEUE 16

struct shown {
	uint32_t buffer;
	int fd;
	uint64_t frame, flip_ns, present_ns;
	uint8_t pattern; /* 집었을 때의 무늬 번호 */
	bool summed;
	uint64_t sum; /* 집었을 때의 그림의 요약 (무늬가 아닌 화면) */
};

/* 화면에서 물러났지만 아직 다 읽지 않은 버퍼 */
struct leaving {
	struct shown shown;
	uint64_t due;
	int fd; /* -1 이면 빈 칸 */
};

static struct {
	struct pocketop_venus_display config;
	struct pocketop_venus *venus;
	const char *png_dir;
	bool on, check;
	uint64_t lag_ns;
	struct leaving leaving[QUEUE];
	pthread_t thread;
	pthread_mutex_t mutex;
	struct shown queue[QUEUE];
	uint32_t head, tail;
	atomic_bool stopping, shoot;
	struct shown now; /* 보이는 장. frame 이 0 이면 아직 없다 */
	/* 셈 */
	atomic_ullong ticks, latched, replaced, out_of_order, good, bad, late, torn, direct, jumped;
	uint64_t last_frame;
	uint64_t good_frame; /* 무늬가 맞은 마지막 장과 그 무늬 번호 */
	uint8_t good_pattern;
	uint8_t *pixels;
} screen = { .mutex = PTHREAD_MUTEX_INITIALIZER };

static uint64_t now_ns(void)
{
	struct timespec ts;

	clock_gettime(CLOCK_MONOTONIC, &ts);
	return ts.tv_sec * 1000000000ull + ts.tv_nsec;
}

static void present(void *user, uint32_t buffer, int ready_fd, uint64_t frame, uint64_t flip_ns)
{
	(void)user;
	pthread_mutex_lock(&screen.mutex);
	if (frame != screen.last_frame + 1 || screen.tail - screen.head == QUEUE)
		atomic_fetch_add(&screen.out_of_order, 1);
	screen.last_frame = frame;
	screen.queue[screen.tail++ % QUEUE] = (struct shown){
		.buffer = buffer, .fd = ready_fd, .frame = frame, .flip_ns = flip_ns, .present_ns = now_ns(),
	};
	pthread_mutex_unlock(&screen.mutex);
}

bool fake_screen_parse(const char *text, const char *png_dir, bool check)
{
	unsigned w, h, hz, buffers = 4, lag = 0;
	const bool direct = !strncmp(text, "direct:", 7);

	if (sscanf(text + (direct ? 7 : 0), "%ux%u@%u:%u:%u", &w, &h, &hz, &buffers, &lag) < 3)
		return false;
	for (uint32_t i = 0; i < QUEUE; i++)
		screen.leaving[i].fd = -1;
	screen.lag_ns = lag * 1000000ull;
	screen.config = (struct pocketop_venus_display){
		.width = w, .height = h, .refresh_mhz = hz * 1000, .buffer_count = buffers, .present = present,
		.direct = direct,
	};
	screen.png_dir = png_dir;
	screen.check = check;
	screen.on = true;
	return true;
}

const struct pocketop_venus_display *fake_screen_config(void)
{
	return screen.on ? &screen.config : NULL;
}

/* ---- PNG ---- */

static void chunk(FILE *f, const char *type, const uint8_t *data, uint32_t len)
{
	const uint8_t size[4] = { len >> 24, len >> 16, len >> 8, len };
	uint32_t crc = (uint32_t)crc32(crc32(0, (const Bytef *)type, 4), data, len);
	const uint8_t end[4] = { crc >> 24, crc >> 16, crc >> 8, crc };

	fwrite(size, 1, 4, f);
	fwrite(type, 1, 4, f);
	fwrite(data, 1, len, f);
	fwrite(end, 1, 4, f);
}

static void write_png(const char *path, const uint8_t *rgba, uint32_t w, uint32_t h)
{
	const size_t row = 1 + (size_t)w * 3;
	uint8_t *raw = malloc(row * h);
	uLongf size = compressBound(row * h);
	uint8_t *packed = malloc(size);
	const uint8_t head[13] = { w >> 24, w >> 16, w >> 8, w, h >> 24, h >> 16, h >> 8, h, 8, 2, 0, 0, 0 };
	FILE *f = fopen(path, "wb");

	if (raw && packed && f) {
		for (uint32_t y = 0; y < h; y++) {
			raw[y * row] = 0;
			for (uint32_t x = 0; x < w; x++)
				memcpy(raw + y * row + 1 + x * 3, rgba + ((size_t)y * w + x) * 4, 3);
		}
		compress2(packed, &size, raw, row * h, 1);
		fwrite("\x89PNG\r\n\x1a\n", 1, 8, f);
		chunk(f, "IHDR", head, sizeof(head));
		chunk(f, "IDAT", packed, (uint32_t)size);
		chunk(f, "IEND", NULL, 0);
		fprintf(stderr, "[screen] %s\n", path);
	}
	if (f)
		fclose(f);
	free(raw);
	free(packed);
}

static void shoot(const char *name)
{
	char path[512];

	if (!screen.png_dir || !screen.now.frame ||
	    pocketop_venus_read_buffer(screen.venus, screen.now.buffer, screen.pixels))
		return;
	if (name)
		snprintf(path, sizeof(path), "%s/%s.png", screen.png_dir, name);
	else
		snprintf(path, sizeof(path), "%s/screen-%llu.png", screen.png_dir, (unsigned long long)screen.now.frame);
	write_png(path, screen.pixels, screen.config.width, screen.config.height);
}

/* ---- 그림 맞추기 ---- */

/* test/kmstest.c 의 무늬: 장마다 다른 번호 n 이 모든 픽셀에 들어 있다. 두 장이 섞이거나 옛 장이면 드러난다. */
static bool is_pattern(const uint8_t *p, uint8_t n)
{
	for (uint32_t y = 0; y < screen.config.height; y++)
		for (uint32_t x = 0; x < screen.config.width; x++, p += 4)
			if (p[0] != (uint8_t)(x + n) || p[1] != (uint8_t)(y + 3 * n) || p[2] != n)
				return false;
	return true;
}

/*
 * 무늬가 아닌 화면(컴포지터)에서 보이는 동안 바뀌었는지: 집은 때와 놓기 직전의 요약을 견준다.
 * 놓임이 늦는 화면에서만 뜻이 있다.
 */
static bool summarize(uint32_t buffer, uint64_t *sum)
{
	const size_t n = (size_t)screen.config.width * screen.config.height / 2;

	if (pocketop_venus_read_buffer(screen.venus, buffer, screen.pixels))
		return false;
	*sum = 14695981039346656037ull;
	for (size_t i = 0; i < n; i++) {
		uint64_t v;

		memcpy(&v, screen.pixels + i * 8, 8);
		*sum = (*sum ^ v) * 1099511628211ull;
	}
	return true;
}

static void check_pattern(void)
{
	const uint32_t w = screen.config.width, h = screen.config.height;
	const uint8_t *p = screen.pixels;
	uint64_t wrong = 0;

	if (pocketop_venus_read_buffer(screen.venus, screen.now.buffer, screen.pixels))
		return;
	const uint8_t n = p[2];
	screen.now.pattern = n;
	for (uint32_t y = 0; y < h; y++)
		for (uint32_t x = 0; x < w; x++, p += 4)
			wrong += p[0] != (uint8_t)(x + n) || p[1] != (uint8_t)(y + 3 * n) || p[2] != n;
	if (wrong && atomic_fetch_add(&screen.bad, 1) == 0)
		fprintf(stderr, "[screen] 장 %llu: 무늬가 틀린 픽셀 %llu개\n", (unsigned long long)screen.now.frame,
			(unsigned long long)wrong);
	if (wrong)
		return;
	atomic_fetch_add(&screen.good, 1);
	/* 옮기기 전에 게스트가 다시 그렸으면 픽셀은 다 맞지만 뒤의 장이다: 앞 장과 견준 번호가 장 번호만큼 늘지 않는다 */
	if (n && screen.good_frame && (uint8_t)(n - screen.good_pattern) != (uint8_t)(screen.now.frame - screen.good_frame))
		atomic_fetch_add(&screen.jumped, 1);
	screen.good_frame = screen.now.frame;
	screen.good_pattern = n;
}

/* ---- 박자 ---- */

static bool ready(int fd)
{
	struct pollfd pfd = { .fd = fd, .events = POLLIN };

	return fd < 0 || poll(&pfd, 1, 0) == 1;
}

static void give_back(const struct shown *s)
{
	pocketop_venus_released(screen.venus, s->buffer, -1);
}

/* 화면에서 물러난 버퍼. 울타리 대신 eventfd: 끝나면 읽을 것이 생기는 것이 같다 */
static void leave(const struct shown *s, uint64_t at)
{
	for (uint32_t i = 0; screen.lag_ns && i < QUEUE; i++) {
		struct leaving *l = &screen.leaving[i];

		if (l->fd >= 0)
			continue;
		*l = (struct leaving){ *s, at + screen.lag_ns, eventfd(0, EFD_CLOEXEC) };
		pocketop_venus_released(screen.venus, s->buffer, dup(l->fd));
		return;
	}
	give_back(s);
}

/* 때가 된 것을 놓는다. 다음으로 놓을 때를 돌려준다. */
static uint64_t let_go(uint64_t now)
{
	const uint64_t one = 1;
	uint64_t next = UINT64_MAX;

	for (uint32_t i = 0; i < QUEUE; i++) {
		struct leaving *l = &screen.leaving[i];

		if (l->fd < 0)
			continue;
		if (l->due > now) {
			next = l->due < next ? l->due : next;
			continue;
		}
		uint64_t sum;
		const bool torn = screen.check
			? !pocketop_venus_read_buffer(screen.venus, l->shown.buffer, screen.pixels) &&
				  !is_pattern(screen.pixels, l->shown.pattern)
			: l->shown.summed && summarize(l->shown.buffer, &sum) && sum != l->shown.sum;
		if (torn && atomic_fetch_add(&screen.torn, 1) == 0)
			fprintf(stderr, "[screen] 장 %llu: 보이는 동안 그림이 바뀜\n", (unsigned long long)l->shown.frame);
		if (write(l->fd, &one, sizeof(one)) < 0)
			perror("eventfd");
		close(l->fd);
		l->fd = -1;
	}
	return next;
}

/* 다 그려진 것 가운데 가장 새것을 집는다 */
static void tick(uint64_t at)
{
	struct shown next = { 0 };

	pthread_mutex_lock(&screen.mutex);
	while (screen.head != screen.tail && ready(screen.queue[screen.head % QUEUE].fd)) {
		struct shown s = screen.queue[screen.head++ % QUEUE];

		if (s.fd >= 0)
			close(s.fd);
		if (next.frame) {
			atomic_fetch_add(&screen.replaced, 1);
			give_back(&next);
		}
		next = s;
	}
	pthread_mutex_unlock(&screen.mutex);
	if (next.frame) {
		if (screen.now.frame)
			leave(&screen.now, at);
		screen.now = next;
		atomic_fetch_add(&screen.latched, 1);
		pocketop_venus_latched(screen.venus, next.frame, at);
		if (screen.check)
			check_pattern();
		else if (screen.lag_ns)
			screen.now.summed = summarize(screen.now.buffer, &screen.now.sum);
	}
	if (atomic_exchange(&screen.shoot, false))
		shoot(NULL);
}

static void sleep_until(uint64_t at)
{
	const struct timespec ts = { .tv_sec = (time_t)(at / 1000000000), .tv_nsec = (long)(at % 1000000000) };

	while (clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &ts, NULL) == EINTR)
		;
}

static void *screen_thread(void *arg)
{
	const uint64_t period = 1000000000000ull / screen.config.refresh_mhz;
	uint64_t at = now_ns() + period, last_vsync = 0;

	(void)arg;
	while (!atomic_load(&screen.stopping)) {
		for (uint64_t due; (due = let_go(now_ns())) < at;)
			sleep_until(due);
		sleep_until(at);
		if (at - last_vsync > 300000000) {
			pocketop_venus_vsync(screen.venus, at, period);
			last_vsync = at;
		}
		atomic_fetch_add(&screen.ticks, 1);
		tick(at);
		at += period;
		if (now_ns() > at) { /* 이 기계가 늦었다. 박자의 위상은 지킨다 */
			const uint64_t skipped = (now_ns() - at) / period + 1;

			atomic_fetch_add(&screen.late, skipped);
			at += skipped * period;
		}
	}
	return NULL;
}

void fake_screen_start(struct pocketop_venus *venus)
{
	if (!screen.on)
		return;
	pthread_mutex_lock(&screen.mutex);
	screen.venus = venus;
	pthread_mutex_unlock(&screen.mutex);
	screen.pixels = malloc((size_t)screen.config.width * screen.config.height * 4);
	pthread_create(&screen.thread, NULL, screen_thread, NULL);
}

void fake_screen_shoot(void)
{
	atomic_store(&screen.shoot, true);
}

static int by_value(const void *a, const void *b)
{
	const uint32_t x = *(const uint32_t *)a, y = *(const uint32_t *)b;

	return x < y ? -1 : x > y;
}

void fake_screen_print(void)
{
	static struct pocketop_venus_display_frame frames[1024];
	static uint32_t copy[1024], lag[1024], wait[1024];
	uint32_t n;

	if (!screen.on)
		return;
	n = pocketop_venus_take_display_frames(screen.venus, frames, 1024);
	for (uint32_t i = 0; i < n; i++) {
		copy[i] = frames[i].copy_us;
		wait[i] = frames[i].wait_us;
		atomic_fetch_add(&screen.direct, !frames[i].copy_us);
		/* 바로 그린 장은 flip 보다 먼저 다 그려져 있다 */
		lag[i] = frames[i].ready_ns > frames[i].flip_ns ? (uint32_t)((frames[i].ready_ns - frames[i].flip_ns) / 1000) : 0;
	}
	qsort(copy, n, sizeof(*copy), by_value);
	qsort(lag, n, sizeof(*lag), by_value);
	qsort(wait, n, sizeof(*wait), by_value);
	printf("SCREEN ticks=%llu late=%llu latched=%llu replaced=%llu out_of_order=%llu good=%llu bad=%llu torn=%llu "
	       "direct=%llu jumped=%llu "
	       "frames=%u copy_us_median=%u flip_to_ready_us_median=%u wait_us_median=%u wait_us_p99=%u\n",
	       atomic_load(&screen.ticks), atomic_load(&screen.late), atomic_load(&screen.latched),
	       atomic_load(&screen.replaced), atomic_load(&screen.out_of_order), atomic_load(&screen.good),
	       atomic_load(&screen.bad), atomic_load(&screen.torn), atomic_load(&screen.direct), atomic_load(&screen.jumped), n, n ? copy[n / 2] : 0, n ? lag[n / 2] : 0,
	       n ? wait[n / 2] : 0, n ? wait[n * 99 / 100] : 0);
}

void fake_screen_stop(void)
{
	if (!screen.on)
		return;
	atomic_store(&screen.stopping, true);
	pthread_join(screen.thread, NULL);
	let_go(UINT64_MAX);
	shoot("last");
	free(screen.pixels);
	screen.pixels = NULL;
}
