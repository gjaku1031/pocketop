#define _GNU_SOURCE
#include "pace_record.h"
#include <errno.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

void droiddeck_log(const char *tag, const char *fmt, ...) __attribute__((format(printf, 2, 3)));

/* 1초에 드는 사건: 폰 120Hz 에서 폰 박자 120 + 모니터 박자 120 + 트랜잭션 120 + fence 낱개 240~480. 넉넉히 */
#define EVENTS_PER_S 800
#define NAME_MAX_LEN 48
#define PATH_MAX_LEN 512

struct event {
    int64_t t_ns, u_ns;
    uint32_t seq;
    int16_t aux;
    char kind;
    char name[NAME_MAX_LEN]; /* fence 의 "드라이버/객체". 객체 이름에 타임라인 번호가 들어 있어 사건마다 다르다 */
};

/* g_lock: 아래 전부. 사건을 넣는 구간은 배열 한 칸 쓰기라 짧다 */
static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_once_t g_cond_once = PTHREAD_ONCE_INIT;
static pthread_cond_t g_cond; /* CLOCK_MONOTONIC. 기록 스레드를 일찍 깨울 때 (pace_record_stop) */
static struct event *g_events;
static unsigned g_count, g_capacity, g_overflow;
static int g_busy;          /* 기다리는 중이거나 기록 중 (한 번에 하나) */
static unsigned g_run;      /* 몇 번째 기록인가: 기록 스레드가 자기 것이 이미 끝났는지 본다 */
static int g_seconds;
static int64_t g_start_ns;
static char g_path[PATH_MAX_LEN];
static atomic_int g_on;
static atomic_uint g_skipped; /* 기다리지 않는 쪽이 못 넣은 사건 */

static int64_t now_ns(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000000000LL + ts.tv_nsec;
}

static void cond_init(void) {
    pthread_condattr_t attr;
    pthread_condattr_init(&attr);
    pthread_condattr_setclock(&attr, CLOCK_MONOTONIC);
    pthread_cond_init(&g_cond, &attr);
    pthread_condattr_destroy(&attr);
}

int pace_record_on(void) { return atomic_load(&g_on); }

void pace_record_add(int kind, uint32_t seq, int64_t t_ns, int64_t u_ns, int aux, const char *name, int wait) {
    if (!atomic_load(&g_on)) return;
    if (wait) {
        pthread_mutex_lock(&g_lock);
    } else if (pthread_mutex_trylock(&g_lock) != 0) {
        atomic_fetch_add(&g_skipped, 1);
        return;
    }
    if (g_events) { /* 잠금을 기다리는 사이 기록이 끝났으면 NULL 이다 */
        if (g_count < g_capacity) {
            struct event *e = &g_events[g_count++];
            e->t_ns = t_ns;
            e->u_ns = u_ns;
            e->seq = seq;
            e->aux = (int16_t)aux;
            e->kind = (char)kind;
            snprintf(e->name, sizeof(e->name), "%s", name && name[0] ? name : "-");
        } else {
            g_overflow++;
        }
    }
    pthread_mutex_unlock(&g_lock);
}

/* 모은 사건을 파일로. 잠금 없이 부른다 (events 는 이미 떼어 낸 것) */
static int write_file(const char *path, const struct event *events, unsigned count, unsigned overflow, unsigned skipped,
                      int64_t start_ns, int64_t end_ns) {
    FILE *f = fopen(path, "w");
    if (!f) {
        droiddeck_log("pace", "원시 기록을 못 씀: %s (errno %d)", path, errno);
        return -1;
    }
    struct timespec real;
    struct tm tm;
    clock_gettime(CLOCK_REALTIME, &real);
    localtime_r(&real.tv_sec, &tm);
    char stamp[32];
    strftime(stamp, sizeof(stamp), "%Y-%m-%d %H:%M:%S", &tm);
    fprintf(f, "# pocketop pace raw v1 (끝난 때 %s)\n", stamp);
    fprintf(f, "# start_ns %lld end_ns %lld events %u overflow %u skipped %u\n", (long long)start_ns, (long long)end_ns, count,
            overflow, skipped);
    fputs("# 시각은 CLOCK_MONOTONIC ns. 열: kind seq t_ns u_ns aux name\n"
          "# T 폰 박자 (t 프레임 시각, u 잰 시각, aux 1 = 컴포지터에 넘김)\n"
          "# M 모니터 박자 (t 목표 시각, u 깨운 뒤 시각)\n"
          "# C 화면 레이어의 트랜잭션 끝 (t 콜백 시각, u SurfaceFlinger 가 집은 시각, aux 1 = release fence 있음 + 2 = present fence 있음, name sent:보낸 시각)\n"
          "# R release fence 낱개 (t 신호 시각, u 읽은 시각, aux 낱개 번호*16 + 낱개 수, name 드라이버/객체)\n"
          "# P present fence 낱개 (R 과 같음)\n"
          "# X 시각을 못 얻은 fence (aux 1 release 못 읽음, 2 release 넘쳐 버림, 3 present 못 읽음, 4 present 넘쳐 버림)\n"
          "# I 포인터 이동을 게스트에 보냄 (t 보낸 시각, aux 1 = 상대 이동)\n"
          "# G 게스트의 화면 창이 새 장을 commit 함 (t 받은 시각)\n"
          "# S 화면을 SurfaceFlinger 로 보냄 (t 그리기 시작, u 보낸 뒤, aux 0 내보낸 것 없음 · 1 내보냄 · 2 복사 경로)\n",
          f);
    for (unsigned i = 0; i < count; i++) {
        const struct event *e = &events[i];
        fprintf(f, "%c\t%u\t%lld\t%lld\t%d\t%s\n", e->kind, e->seq, (long long)e->t_ns, (long long)e->u_ns, e->aux, e->name);
    }
    const int bad = ferror(f);
    if (fclose(f) != 0 || bad) {
        droiddeck_log("pace", "원시 기록을 쓰다 실패: %s", path);
        return -1;
    }
    return (int)count;
}

/* 기록을 끝내고 쓴다. run 이 0 이 아니면 그 번째 기록일 때만 (기록 스레드가 남의 기록을 끝내지 않게) */
static int finish(unsigned run) {
    pthread_mutex_lock(&g_lock);
    if (!g_busy || (run && run != g_run)) {
        pthread_mutex_unlock(&g_lock);
        return -1;
    }
    const int was_on = atomic_exchange(&g_on, 0);
    struct event *events = g_events;
    const unsigned count = g_count, overflow = g_overflow;
    const int64_t start = g_start_ns;
    char path[PATH_MAX_LEN];
    memcpy(path, g_path, sizeof(path));
    g_events = NULL;
    g_count = g_capacity = g_overflow = 0;
    g_busy = 0;
    pthread_cond_broadcast(&g_cond);
    pthread_mutex_unlock(&g_lock);
    const unsigned skipped = atomic_exchange(&g_skipped, 0);
    int written = -1;
    if (was_on) {
        const int64_t end = now_ns();
        written = write_file(path, events, count, overflow, skipped, start, end);
        if (written >= 0)
            droiddeck_log("pace", "원시 기록 끝: %.1f 초, 사건 %u 개 (넘쳐 버림 %u, 못 넣음 %u) → %s", (double)(end - start) / 1e9,
                          count, overflow, skipped, path);
    } else {
        droiddeck_log("pace", "원시 기록을 시작 전에 그만둠");
    }
    free(events);
    return written;
}

/* g_lock 을 쥐고: until_ns 까지 또는 이 기록(run)이 끝날 때까지 기다린다. 돌려주는 값: 이 기록이 아직 살아 있는가 */
static int wait_until(unsigned run, int64_t until_ns) {
    const struct timespec at = {until_ns / 1000000000LL, until_ns % 1000000000LL};
    while (g_busy && g_run == run && now_ns() < until_ns) pthread_cond_timedwait(&g_cond, &g_lock, &at);
    return g_busy && g_run == run;
}

static void *record_main(void *arg) {
    const unsigned run = (unsigned)(uintptr_t)arg;
    pthread_setname_np(pthread_self(), "pace-raw"); /* 리눅스 스레드 이름은 15바이트까지, 넘으면 붙지 않는다 */
    pthread_mutex_lock(&g_lock);
    /* g_start_ns 는 시작 때 "기다림이 끝나는 시각"으로 적어 둔다 */
    if (wait_until(run, g_start_ns)) {
        g_start_ns = now_ns();
        atomic_store(&g_on, 1);
        const int seconds = g_seconds;
        /* 로그는 잠금 밖에서: 사건을 넣는 쪽이 로그 한 줄 쓰는 동안 기다리지 않게 */
        pthread_mutex_unlock(&g_lock);
        droiddeck_log("pace", "원시 기록 시작: %d 초 동안", seconds);
        pthread_mutex_lock(&g_lock);
        if (g_busy && g_run == run) wait_until(run, g_start_ns + (int64_t)seconds * 1000000000LL);
    }
    pthread_mutex_unlock(&g_lock);
    finish(run);
    return NULL;
}

int pace_record_start(int seconds, int wait_s, const char *path) {
    if (seconds < 1) seconds = 1;
    if (seconds > PACE_RECORD_MAX_S) seconds = PACE_RECORD_MAX_S;
    if (wait_s < 0) wait_s = 0;
    if (!path || !path[0] || strlen(path) >= PATH_MAX_LEN) {
        droiddeck_log("pace", "원시 기록: 파일 경로가 없거나 너무 길다");
        return -1;
    }
    pthread_once(&g_cond_once, cond_init);
    pthread_mutex_lock(&g_lock);
    if (g_busy) {
        pthread_mutex_unlock(&g_lock);
        droiddeck_log("pace", "원시 기록: 이미 기록 중이다 — 끝난 뒤 다시");
        return -1;
    }
    const unsigned capacity = (unsigned)seconds * EVENTS_PER_S;
    struct event *events = malloc((size_t)capacity * sizeof(*events));
    if (!events) {
        pthread_mutex_unlock(&g_lock);
        droiddeck_log("pace", "원시 기록: 메모리를 못 잡음 (사건 %u 개)", capacity);
        return -1;
    }
    g_events = events;
    g_capacity = capacity;
    g_count = g_overflow = 0;
    g_seconds = seconds;
    g_start_ns = now_ns() + (int64_t)wait_s * 1000000000LL;
    snprintf(g_path, sizeof(g_path), "%s", path);
    g_busy = 1;
    if (++g_run == 0) g_run = 1; /* 0 은 "아무 기록이나"로 쓴다 */
    const unsigned run = g_run;
    atomic_store(&g_skipped, 0);
    pthread_t th;
    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
    const int made = pthread_create(&th, &attr, record_main, (void *)(uintptr_t)run) == 0;
    pthread_attr_destroy(&attr);
    if (!made) {
        g_events = NULL;
        g_capacity = 0;
        g_busy = 0;
    }
    pthread_mutex_unlock(&g_lock);
    if (!made) {
        free(events);
        droiddeck_log("pace", "원시 기록: 스레드를 못 만듦");
        return -1;
    }
    droiddeck_log("pace", "원시 기록 예약: %d 초 뒤부터 %d 초 → %s", wait_s, seconds, path);
    return 0;
}

int pace_record_stop(void) { return finish(0); }
