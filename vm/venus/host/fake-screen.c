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

struct fake_screen {
	const char *name;
	bool second;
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
	uint32_t began; /* 새 화면의 첫 장이 온 수 */
	uint64_t good_frame; /* 무늬가 맞은 마지막 장과 그 무늬 번호 */
	uint8_t good_pattern;
	uint8_t *pixels;
};

struct fake_screen fake_main = { .name = "SCREEN", .mutex = PTHREAD_MUTEX_INITIALIZER };
struct fake_screen fake_second = { .name = "SECOND", .second = true, .mutex = PTHREAD_MUTEX_INITIALIZER };

/* ---- 렌더러의 첫째 화면과 둘째 화면 ---- */

static void released(struct fake_screen *scr, uint32_t buffer, int fd)
{
	(scr->second ? pocketop_venus_second_released : pocketop_venus_released)(scr->venus, buffer, fd);
}

static int read_buffer(struct fake_screen *scr, uint32_t buffer)
{
	return (scr->second ? pocketop_venus_read_second : pocketop_venus_read_buffer)(scr->venus, buffer, scr->pixels);
}


static uint64_t now_ns(void)
{
	struct timespec ts;

	clock_gettime(CLOCK_MONOTONIC, &ts);
	return ts.tv_sec * 1000000000ull + ts.tv_nsec;
}

/* 앞선 화면의 장을 모두 버린다. 그 버퍼는 이제 누구의 것도 아니다. mutex 를 쥐고 */
static void forget(struct fake_screen *scr)
{
	for (; scr->head != scr->tail; scr->head++)
		if (scr->queue[scr->head % QUEUE].fd >= 0)
			close(scr->queue[scr->head % QUEUE].fd);
	scr->now = (struct shown){ 0 };
	scr->last_frame = scr->good_frame = 0;
}

static void present(void *user, uint32_t buffer, int ready_fd, uint64_t frame, uint64_t flip_ns)
{
	struct fake_screen *scr = user;

	pthread_mutex_lock(&scr->mutex);
	if (frame == 1) {
		forget(scr);
		scr->began++;
	}
	if (frame != scr->last_frame + 1 || scr->tail - scr->head == QUEUE)
		atomic_fetch_add(&scr->out_of_order, 1);
	scr->last_frame = frame;
	scr->queue[scr->tail++ % QUEUE] = (struct shown){
		.buffer = buffer, .fd = ready_fd, .frame = frame, .flip_ns = flip_ns, .present_ns = now_ns(),
	};
	pthread_mutex_unlock(&scr->mutex);
}

bool fake_screen_parse(struct fake_screen *scr, const char *text, const char *png_dir)
{
	const bool check = !strncmp(text, "check:", 6);
	unsigned w, h, hz, buffers = 4, lag = 0;
	const bool direct = !strncmp(text += check ? 6 : 0, "direct:", 7);

	if (sscanf(text + (direct ? 7 : 0), "%ux%u@%u:%u:%u", &w, &h, &hz, &buffers, &lag) < 3)
		return false;
	for (uint32_t i = 0; i < QUEUE; i++)
		scr->leaving[i].fd = -1;
	scr->lag_ns = lag * 1000000ull;
	scr->config = (struct pocketop_venus_display){
		.width = w, .height = h, .refresh_mhz = hz * 1000, .buffer_count = buffers, .present = present,
		.direct = direct, .vblank_lead_us = scr->second || !getenv("PV_LEAD_US") ? 0 : atoi(getenv("PV_LEAD_US")), .user = scr,
	};
	scr->png_dir = png_dir;
	scr->check = check;
	scr->on = true;
	return true;
}

const struct pocketop_venus_display *fake_screen_config(const struct fake_screen *scr)
{
	return scr->on ? &scr->config : NULL;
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

static void shoot(struct fake_screen *scr, const char *name)
{
	char path[512];

	if (!scr->png_dir || !scr->now.frame ||
	    read_buffer(scr, scr->now.buffer))
		return;
	if (name)
		snprintf(path, sizeof(path), "%s/%s%s.png", scr->png_dir, scr->second ? "second-" : "", name);
	else
		snprintf(path, sizeof(path), "%s/%s-%llu.png", scr->png_dir, scr->second ? "second" : "screen", (unsigned long long)scr->now.frame);
	write_png(path, scr->pixels, scr->config.width, scr->config.height);
}

/* ---- 그림 맞추기 ---- */

/* test/kmstest.c 의 무늬: 장마다 다른 번호 n 이 모든 픽셀에 들어 있다. 두 장이 섞이거나 옛 장이면 드러난다. */
static bool is_pattern(const struct fake_screen *scr, const uint8_t *p, uint8_t n)
{
	for (uint32_t y = 0; y < scr->config.height; y++)
		for (uint32_t x = 0; x < scr->config.width; x++, p += 4)
			if (p[0] != (uint8_t)(x + n) || p[1] != (uint8_t)(y + 3 * n) || p[2] != n)
				return false;
	return true;
}

/*
 * 무늬가 아닌 화면(컴포지터)에서 보이는 동안 바뀌었는지: 집은 때와 놓기 직전의 요약을 견준다.
 * 놓임이 늦는 화면에서만 뜻이 있다.
 */
static bool summarize(struct fake_screen *scr, uint32_t buffer, uint64_t *sum)
{
	const size_t n = (size_t)scr->config.width * scr->config.height / 2;

	if (read_buffer(scr, buffer))
		return false;
	*sum = 14695981039346656037ull;
	for (size_t i = 0; i < n; i++) {
		uint64_t v;

		memcpy(&v, scr->pixels + i * 8, 8);
		*sum = (*sum ^ v) * 1099511628211ull;
	}
	return true;
}

static void check_pattern(struct fake_screen *scr)
{
	const uint32_t w = scr->config.width, h = scr->config.height;
	const uint8_t *p = scr->pixels;
	uint64_t wrong = 0;

	if (read_buffer(scr, scr->now.buffer))
		return;
	const uint8_t n = p[2];
	scr->now.pattern = n;
	for (uint32_t y = 0; y < h; y++)
		for (uint32_t x = 0; x < w; x++, p += 4)
			wrong += p[0] != (uint8_t)(x + n) || p[1] != (uint8_t)(y + 3 * n) || p[2] != n;
	if (wrong && atomic_fetch_add(&scr->bad, 1) == 0)
		fprintf(stderr, "[screen] 장 %llu: 무늬가 틀린 픽셀 %llu개\n", (unsigned long long)scr->now.frame,
			(unsigned long long)wrong);
	if (wrong)
		return;
	atomic_fetch_add(&scr->good, 1);
	/* 옮기기 전에 게스트가 다시 그렸으면 픽셀은 다 맞지만 뒤의 장이다: 앞 장과 견준 번호가 장 번호만큼 늘지 않는다 */
	if (n && scr->good_frame && (uint8_t)(n - scr->good_pattern) != (uint8_t)(scr->now.frame - scr->good_frame))
		atomic_fetch_add(&scr->jumped, 1);
	scr->good_frame = scr->now.frame;
	scr->good_pattern = n;
}

/* ---- 박자 ---- */

static bool ready(int fd)
{
	struct pollfd pfd = { .fd = fd, .events = POLLIN };

	return fd < 0 || poll(&pfd, 1, 0) == 1;
}

static void give_back(struct fake_screen *scr, const struct shown *s)
{
	released(scr, s->buffer, -1);
}

/* 화면에서 물러난 버퍼. 울타리 대신 eventfd: 끝나면 읽을 것이 생기는 것이 같다 */
static void leave(struct fake_screen *scr, const struct shown *s, uint64_t at)
{
	for (uint32_t i = 0; scr->lag_ns && i < QUEUE; i++) {
		struct leaving *l = &scr->leaving[i];

		if (l->fd >= 0)
			continue;
		*l = (struct leaving){ *s, at + scr->lag_ns, eventfd(0, EFD_CLOEXEC) };
		released(scr, s->buffer, dup(l->fd));
		return;
	}
	give_back(scr, s);
}

/* 때가 된 것을 놓는다. 다음으로 놓을 때를 돌려준다. */
static uint64_t let_go(struct fake_screen *scr, uint64_t now)
{
	const uint64_t one = 1;
	uint64_t next = UINT64_MAX;

	for (uint32_t i = 0; i < QUEUE; i++) {
		struct leaving *l = &scr->leaving[i];

		if (l->fd < 0)
			continue;
		if (l->due > now) {
			next = l->due < next ? l->due : next;
			continue;
		}
		uint64_t sum;
		const bool torn = scr->check
			? !read_buffer(scr, l->shown.buffer) &&
				  !is_pattern(scr, scr->pixels, l->shown.pattern)
			: l->shown.summed && summarize(scr, l->shown.buffer, &sum) && sum != l->shown.sum;
		if (torn && atomic_fetch_add(&scr->torn, 1) == 0)
			fprintf(stderr, "[screen] 장 %llu: 보이는 동안 그림이 바뀜\n", (unsigned long long)l->shown.frame);
		if (write(l->fd, &one, sizeof(one)) < 0)
			perror("eventfd");
		close(l->fd);
		l->fd = -1;
	}
	return next;
}

/* 다 그려진 것 가운데 가장 새것을 집는다 */
static void tick(struct fake_screen *scr, uint64_t at)
{
	struct shown next = { 0 };

	pthread_mutex_lock(&scr->mutex);
	while (scr->head != scr->tail && ready(scr->queue[scr->head % QUEUE].fd)) {
		struct shown s = scr->queue[scr->head++ % QUEUE];

		if (s.fd >= 0)
			close(s.fd);
		if (next.frame) {
			atomic_fetch_add(&scr->replaced, 1);
			give_back(scr, &next);
		}
		next = s;
	}
	pthread_mutex_unlock(&scr->mutex);
	if (next.frame) {
		if (scr->now.frame)
			leave(scr, &scr->now, at);
		scr->now = next;
		atomic_fetch_add(&scr->latched, 1);
		(scr->second ? pocketop_venus_second_latched : pocketop_venus_latched)(scr->venus, next.frame, at);
		if (scr->check)
			check_pattern(scr);
		else if (scr->lag_ns)
			scr->now.summed = summarize(scr, scr->now.buffer, &scr->now.sum);
	}
	if (atomic_exchange(&scr->shoot, false))
		shoot(scr, NULL);
}

static void sleep_until(uint64_t at)
{
	const struct timespec ts = { .tv_sec = (time_t)(at / 1000000000), .tv_nsec = (long)(at % 1000000000) };

	while (clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &ts, NULL) == EINTR)
		;
}

static void *screen_thread(void *arg)
{
	struct fake_screen *scr = arg;
	const uint64_t period = 1000000000000ull / scr->config.refresh_mhz;
	uint64_t at = now_ns() + period, last_vsync = 0;

	while (!atomic_load(&scr->stopping)) {
		for (uint64_t due; (due = let_go(scr, now_ns())) < at;)
			sleep_until(due);
		sleep_until(at);
		if (at - last_vsync > 300000000) {
			(scr->second ? pocketop_venus_second_vsync : pocketop_venus_vsync)(scr->venus, at, period);
			last_vsync = at;
		}
		atomic_fetch_add(&scr->ticks, 1);
		tick(scr, at);
		at += period;
		if (now_ns() > at) { /* 이 기계가 늦었다. 박자의 위상은 지킨다 */
			const uint64_t skipped = (now_ns() - at) / period + 1;

			atomic_fetch_add(&scr->late, skipped);
			at += skipped * period;
		}
	}
	return NULL;
}

bool fake_screen_start(struct fake_screen *scr, struct pocketop_venus *venus)
{
	if (!scr->on)
		return true;
	pthread_mutex_lock(&scr->mutex);
	scr->venus = venus;
	pthread_mutex_unlock(&scr->mutex);
	scr->pixels = malloc((size_t)scr->config.width * scr->config.height * 4);
	if (scr->second && !pocketop_venus_set_second(venus, &scr->config)) {
		free(scr->pixels);
		scr->on = false;
		return false;
	}
	return !pthread_create(&scr->thread, NULL, screen_thread, scr);
}

bool fake_screen_change(struct fake_screen *scr, const char *text)
{
	const struct pocketop_venus_display old = scr->config;
	uint32_t hz;
	bool ok;

	if (!scr->on || scr->second)
		return false;
	atomic_store(&scr->stopping, true);
	pthread_join(scr->thread, NULL);
	atomic_store(&scr->stopping, false);
	if (sscanf(text, "@%u", &hz) == 1) {
		scr->config.refresh_mhz = hz * 1000;
		pocketop_venus_set_refresh(scr->venus, scr->config.refresh_mhz);
		return !pthread_create(&scr->thread, NULL, screen_thread, scr);
	}
	let_go(scr, UINT64_MAX);
	ok = fake_screen_parse(scr, text, scr->png_dir);
	if (ok) {
		const uint32_t began = scr->began;

		ok = pocketop_venus_set_display(scr->venus, &scr->config);
		pthread_mutex_lock(&scr->mutex);
		/* 새 화면의 첫 장은 이 함수가 돌아오기 전에도 온다. 아직이면 남은 것은 앞선 화면의 것이다 */
		if (ok && scr->began == began)
			forget(scr);
		pthread_mutex_unlock(&scr->mutex);
	}
	if (!ok)
		scr->config = old;
	free(scr->pixels);
	scr->pixels = malloc((size_t)scr->config.width * scr->config.height * 4);
	return !pthread_create(&scr->thread, NULL, screen_thread, scr) && ok;
}

void fake_screen_shoot(struct fake_screen *scr)
{
	atomic_store(&scr->shoot, true);
}

static int by_value(const void *a, const void *b)
{
	const uint32_t x = *(const uint32_t *)a, y = *(const uint32_t *)b;

	return x < y ? -1 : x > y;
}

void fake_screen_print(struct fake_screen *scr)
{
	static struct pocketop_venus_display_frame frames[1024];
	static uint32_t copy[1024], lag[1024], wait[1024];
	uint32_t n;

	if (!scr->on && !atomic_load(&scr->ticks))
		return;
	n = (scr->second ? pocketop_venus_take_second_frames : pocketop_venus_take_display_frames)(scr->venus, frames, 1024);
	for (uint32_t i = 0; i < n; i++) {
		copy[i] = frames[i].copy_us;
		wait[i] = frames[i].wait_us;
		atomic_fetch_add(&scr->direct, !frames[i].copy_us);
		/* 바로 그린 장은 flip 보다 먼저 다 그려져 있다 */
		lag[i] = frames[i].ready_ns > frames[i].flip_ns ? (uint32_t)((frames[i].ready_ns - frames[i].flip_ns) / 1000) : 0;
	}
	qsort(copy, n, sizeof(*copy), by_value);
	qsort(lag, n, sizeof(*lag), by_value);
	qsort(wait, n, sizeof(*wait), by_value);
	printf("%s ticks=%llu late=%llu latched=%llu replaced=%llu out_of_order=%llu good=%llu bad=%llu torn=%llu "
	       "direct=%llu jumped=%llu "
	       "frames=%u copy_us_median=%u flip_to_ready_us_median=%u wait_us_median=%u wait_us_p99=%u\n",
	       scr->name, atomic_load(&scr->ticks), atomic_load(&scr->late), atomic_load(&scr->latched),
	       atomic_load(&scr->replaced), atomic_load(&scr->out_of_order), atomic_load(&scr->good),
	       atomic_load(&scr->bad), atomic_load(&scr->torn), atomic_load(&scr->direct), atomic_load(&scr->jumped), n, n ? copy[n / 2] : 0, n ? lag[n / 2] : 0,
	       n ? wait[n / 2] : 0, n ? wait[n * 99 / 100] : 0);
}

void fake_screen_stop(struct fake_screen *scr)
{
	if (!scr->on)
		return;
	atomic_store(&scr->stopping, true);
	pthread_join(scr->thread, NULL);
	let_go(scr, UINT64_MAX);
	shoot(scr, "last");
	if (scr->second) {
		pocketop_venus_set_second(scr->venus, NULL);
		/* 이 뒤로는 present 가 오지 않는다. 셈은 남긴다 */
		forget(scr);
		scr->on = scr->stopping = false;
	}
	free(scr->pixels);
	scr->pixels = NULL;
}
