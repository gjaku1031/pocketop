#define _GNU_SOURCE
#include "monitor_pace.h"
#include "monitor_clock.h"
#include "pace_record.h"
#include <errno.h>
#include <linux/sync_file.h>
#include <math.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/resource.h>
#include <time.h>
#include <unistd.h>

void droiddeck_log(const char *tag, const char *fmt, ...) __attribute__((format(printf, 2, 3)));
void droiddeck_wayland_vsync(int64_t frame_time_ns);

/* 표본이 이만큼 끊기면(멈춘 화면) 추정을 더 믿지 않고 폰 박자로 돌아간다. 주기 추정 오차가 수 ppm 이라 10초면 0.1ms 안 */
#define STALE_NS 10000000000LL
/* 모니터 박자가 이만큼 안 나갔으면 돌고 있지 않은 것: 폰 박자를 그대로 넘긴다 */
#define DRIVING_NS 50000000LL
/* 시계를 못 맞춘 동안 박자 스레드는 새 표본이 깨워 주기를 기다린다. 깨우는 쪽이 없어도(마지막 프레임의 fence 는
 * 다음 프레임이 없으면 아무도 안 본다) 이만큼마다 한 번은 본다 */
#define IDLE_WAIT_NS 1000000000LL
/* 아직 신호 안 된 fence 를 들고 있는 수. 표시까지 1~2 프레임이라 넉넉하다 */
#define FENCE_MAX 8
#define FENCE_INFO_MAX 8
#define WHY_MAX 64
/* 합쳐진 fence 에서 낱개를 몇 개까지 따로 적나 (원시 기록) */
#define FENCE_PARTS 4
#define DRIVER_LEN 32 /* 커널 sync_fence_info 의 driver_name·obj_name 크기 */
#define DRIVERS_MAX 3
/* 격자 없이 셀 때: 이 안에 신호된 fence 는 한 시각으로 묶는다. 한 vsync 에 풀린 버퍼들은 같은 순간에 신호된다 */
#define SAME_INSTANT_NS 2000000LL
/* 새 프레임이 이보다 오래 없었으면 끊김이 아니라 화면이 쉰 것 (monitor 시계의 6주기와 같은 뜻, 60Hz 기준) */
#define PAUSE_NS 100000000LL
/* 격자 없이 본 사이의 칸: 8.33 ms(120Hz 한 주기 = 60Hz 반 주기)의 1·2·3·4배 근처로 나눈다. 60Hz 모니터의 vsync 에 신호되면
 * 17·33 ms 칸에만 들고, 폰 120Hz 박자에 신호되면 8·25 ms 칸에도 든다 (F-24) */
static const int64_t GAP_EDGE_NS[4] = {12500000LL, 20833333LL, 29166667LL, 37500000LL};
/* "모니터 기준 끊김"으로 믿는 조건 (F-24). 폰 60Hz 실측은 위상 오차 0.000~0.022 ms, 격자 밖 0, 다시 시작 0 이고
 * 폰 120Hz 실측(믿을 수 없음)은 0.4~0.6 ms, 18~148, 2~24 였다 */
#define TRUST_MIN_SAMPLES 30
#define TRUST_ERR_NS 100000.0
/* 모니터 주기가 폰 박자의 정수배에서 이만큼도 안 떨어져 있으면 두 격자를 가를 수 없다 (실측: 16.6804 와 16.6466, 34 us) */
#define TRUST_SAME_GRID_NS 5000.0
/* 못 믿는 이유는 앞에서부터 이만큼만 적고 나머지는 수로 (pace 줄이 droiddeck_log 의 한 줄 크기를 넘지 않게) */
#define TRUST_WHY_COUNT 3
#define TRUST_MAX 160

/* 표시 간격 분포: 표본 사이가 몇 주기였나 */
struct spans { unsigned one, two, more, pause; };

/* fence 하나에서 읽은 것. 합쳐진 fence(sync_file)는 낱개마다 신호 시각과 신호한 드라이버가 있다 */
struct fence_part {
    int64_t t_ns;
    char driver[DRIVER_LEN], object[DRIVER_LEN];
};
struct fence_stamp {
    int n;                   /* 낱개 수 (part 에는 앞에서부터 FENCE_PARTS 개까지) */
    int64_t first_ns;        /* 가장 먼저 신호된 낱개의 시각 */
    char driver[DRIVER_LEN]; /* 가장 늦게 신호된 낱개 = 이 fence 의 시각을 정한 것의 드라이버 */
    struct fence_part part[FENCE_PARTS];
};

/* 아직 신호 안 된 fence 줄과, 받은 fence 가 어떻게 됐는지 (g_fence_lock) */
struct fence_queue {
    const char *name;
    int kind; /* 원시 기록에 적을 종류 (enum pace_record_kind) */
    int fds[FENCE_MAX];
    uint32_t seqs[FENCE_MAX]; /* 몇 번째 트랜잭션의 fence 인가 (원시 기록에서 release·present 를 짝짓는다) */
    int64_t latches[FENCE_MAX]; /* 그 트랜잭션을 SurfaceFlinger 가 집은 시각 (0 = 모름) */
    int64_t sents[FENCE_MAX];   /* 우리가 보낸 시각 (0 = 모름) */
    int n;
    unsigned received, absent, unreadable, dropped;
};

/* 줄에서 꺼낸 신호된 fence 하나 */
struct taken {
    int64_t t_ns, latch_ns, sent_ns;
    struct fence_stamp stamp;
};

/* 격자 없이 본 신호 시각 (시계가 틀려도 맞는 수). now_* 는 10초 줄을 넘어 이어진다 */
struct instants {
    unsigned count;    /* 이 10초에 새로 시작한 신호 시각 수 */
    unsigned batch[3]; /* 한 시각에 신호된 fence 가 1개 · 2개 · 3개 이상 (끝난 시각만 센다) */
    unsigned gaps[6];  /* 앞 시각과의 사이가 8 · 17 · 25 · 33 ms 쯤 · 더 긺 · 쉼 (GAP_EDGE_NS) */
    int64_t active_ns; /* 쉼(PAUSE_NS 이상)을 뺀 사이의 합: 이 동안 vsync 가 몇 번 있었는지 셀 때 쓴다 */
    int64_t now_ns;    /* 지금 시각 (0 = 아직 없음) */
    int now_fences;
};

struct driver_count {
    char name[DRIVER_LEN];
    unsigned n;
};

/* 시계 하나와 그 통계 (g_lock) */
struct source {
    struct monitor_clock clock;
    struct spans spans;
    unsigned samples, corrected, missed, restarted, overlapped, rescaled;
    double err_sq;
    int64_t err_max;
    /* vsync 마다 새 장이 몇 장 올라왔나: [0] = 없음 (앞 장이 한 vsync 더 보임), [1]·[2]·[3] = 1장 · 2장 · 3장 이상.
     * 2장 이상이면 마지막 것만 화면에 나온다. frames_now 는 지금 vsync 에 온 수 — 다음 vsync 의 표본이 와야 끝난다 */
    unsigned frames[4];
    int frames_now;
    struct instants inst;
    /* fence 의 시각을 정한 낱개를 신호한 드라이버별 수, 합쳐진 fence 수와 그 낱개 사이의 가장 큰 시각 차 */
    struct driver_count drivers[DRIVERS_MAX];
    unsigned drivers_other, merged;
    int64_t spread_max_ns;
};

/* 잠금 둘, 순서는 g_fence_lock → g_lock.
 * g_fence_lock: fence 줄과 그 ioctl·close. 화면 레이어의 완료 콜백, 박자 스레드, stats 타이머가 잡는다.
 * g_lock: 시계·통계·설정. 계산만 하는 짧은 구간이다. 폰 박자 콜백은 이것만, 그것도 trylock 으로 잡는다.
 * g_refresh_mhz 는 둘 다 쥐고 바꾸므로 어느 하나만 쥐고 읽어도 된다 */
static pthread_mutex_t g_fence_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_once_t g_cond_once = PTHREAD_ONCE_INIT;
static pthread_cond_t g_cond; /* cond_init 이 CLOCK_MONOTONIC 으로 만든다. monitor_pace_set 뒤에만 쓴다 */
static struct fence_queue g_monitor_fences = {.name = "release", .kind = PACE_RECORD_RELEASE},
                          g_present_fences = {.name = "present", .kind = PACE_RECORD_PRESENT};
static uint32_t g_seq; /* 받은 트랜잭션 번호 (g_fence_lock) */
static struct source g_monitor; /* release fence: 모니터에 표시된 시각 (박자의 기준) */
static struct source g_present; /* present fence: SurfaceFlinger 가 알려 주는 표시 시각 (비교용) */
static struct source g_phone;   /* Choreographer 박자 (비교용) */
static int g_mode, g_refresh_mhz, g_thread_started;
/* 기준 화면이 모니터로 걸려 있나 (ADR-0025, 앱의 MonitorPacesetter 가 알린다, #342). 그러면 폰 박자가 곧 모니터 vsync 다 */
static atomic_int g_pacesetter_monitor;
static int g_waiting; /* 박자 스레드가 새 표본을 기다리는 중 (g_lock) */
/* 한두 박자 늦은 채 굳은 화면 (Pocketop #99, F-80) 의 10초 수. g_lock */
static struct stuck {
    unsigned calm, stuffed; /* 집음→표시가 한 박자 · 두 박자 넘게 (밀림) */
    unsigned queued;        /* 보냄→집음이 한 박자를 넘음 (줄). 위 둘과 따로 센다 */
} g_stuck;
/* 보냄→집음이 한 박자보다 이만큼 넘게 길면 줄을 선 것이다 (집는 때의 흔들림). tools/debug/stuffing.py 의 QUEUE_NS 와 같은 값 */
#define QUEUED_NS 600000LL
static int64_t g_offset_ns;
static int64_t g_phone_tick_ns;
static atomic_int g_mode_now;
static atomic_int g_driving;
static _Atomic int64_t g_tick_ns;
static atomic_uint g_phone_ticks, g_phone_unsampled;
static struct {
    unsigned ticks, takeovers;
    int64_t late_ns, late_max_ns;
} g_stat;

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

#ifdef MONITOR_PACE_TEST
/* 호스트에는 sync fence 를 만들 길이 없어 시험(test/monitor_pace_test.c)이 이 함수들을 댄다.
 * early_ns 는 합쳐진 fence 흉내: 먼저 신호된 낱개의 시각 (0 = 낱개 하나뿐) */
int64_t monitor_pace_test_fence_ns(int fd, char why[WHY_MAX]);
int64_t monitor_pace_test_fence_early_ns(int fd);
static int64_t fence_read(int fd, struct fence_stamp *stamp, char why[WHY_MAX]) {
    memset(stamp, 0, sizeof(*stamp));
    const int64_t t = monitor_pace_test_fence_ns(fd, why);
    if (t <= 0) return t;
    const int64_t early = monitor_pace_test_fence_early_ns(fd);
    if (early > 0) {
        stamp->part[stamp->n].t_ns = early;
        snprintf(stamp->part[stamp->n].driver, DRIVER_LEN, "fake-early");
        snprintf(stamp->part[stamp->n++].object, DRIVER_LEN, "fd%d", fd);
    }
    stamp->part[stamp->n].t_ns = t;
    snprintf(stamp->part[stamp->n].driver, DRIVER_LEN, "fake");
    snprintf(stamp->part[stamp->n++].object, DRIVER_LEN, "fd%d", fd);
    stamp->first_ns = early > 0 && early < t ? early : t;
    snprintf(stamp->driver, DRIVER_LEN, "fake");
    return t;
}
#else
/* fence 가 신호된 시각 (CLOCK_MONOTONIC ns). 0 = 아직, -1 = 알 수 없음 (why 에 이유). 신호됐으면 stamp 에 낱개를 적는다 */
static int64_t fence_read(int fd, struct fence_stamp *stamp, char why[WHY_MAX]) {
    struct sync_file_info info;
    memset(stamp, 0, sizeof(*stamp));
    memset(&info, 0, sizeof(info));
    if (ioctl(fd, SYNC_IOC_FILE_INFO, &info) != 0) {
        snprintf(why, WHY_MAX, "SYNC_IOC_FILE_INFO errno %d", errno);
        return -1;
    }
    if (info.status == 0) return 0;
    if (info.status < 0 || info.num_fences == 0 || info.num_fences > FENCE_INFO_MAX) {
        snprintf(why, WHY_MAX, "status %d, fence %u 개", info.status, info.num_fences);
        return -1;
    }
    struct sync_fence_info fences[FENCE_INFO_MAX];
    memset(fences, 0, sizeof(fences));
    const uint32_t n = info.num_fences;
    memset(&info, 0, sizeof(info));
    info.num_fences = n;
    info.sync_fence_info = (uint64_t)(uintptr_t)fences;
    if (ioctl(fd, SYNC_IOC_FILE_INFO, &info) != 0) {
        snprintf(why, WHY_MAX, "SYNC_IOC_FILE_INFO(fence %u 개) errno %d", n, errno);
        return -1;
    }
    /* 합쳐진 fence 는 마지막 것이 신호된 때가 전체가 신호된 때다. 낱개의 시각과 신호한 곳은 따로 남긴다:
     * 낱개 가운데 하나만 모니터의 것일 수 있다 (F-24) */
    const uint32_t got = info.num_fences < n ? info.num_fences : n;
    uint64_t last = 0, first = UINT64_MAX;
    for (uint32_t i = 0; i < got; i++) {
        const uint64_t t = fences[i].timestamp_ns;
        if (t < first) first = t;
        if (t > last) {
            last = t;
            memcpy(stamp->driver, fences[i].driver_name, DRIVER_LEN);
        }
        if (i < FENCE_PARTS) {
            stamp->part[i].t_ns = t < (uint64_t)INT64_MAX ? (int64_t)t : 0;
            memcpy(stamp->part[i].driver, fences[i].driver_name, DRIVER_LEN);
            memcpy(stamp->part[i].object, fences[i].obj_name, DRIVER_LEN);
            stamp->part[i].driver[DRIVER_LEN - 1] = stamp->part[i].object[DRIVER_LEN - 1] = 0;
        }
    }
    stamp->driver[DRIVER_LEN - 1] = 0;
    stamp->n = (int)got;
    if (last > 0 && last < (uint64_t)INT64_MAX) {
        stamp->first_ns = (int64_t)first;
        return (int64_t)last;
    }
    snprintf(why, WHY_MAX, "timestamp_ns %llu", (unsigned long long)last);
    return -1;
}
#endif

static void source_reset(struct source *s, int64_t nominal_ns) {
    memset(s, 0, sizeof(*s));
    monitor_clock_init(&s->clock, nominal_ns);
}

/* 지금 vsync 에 온 장 수를 분포에 넣고 새 vsync 를 시작한다 */
static void frames_next(struct source *s) {
    if (s->frames_now > 0) s->frames[s->frames_now >= 3 ? 3 : s->frames_now]++;
    s->frames_now = 1;
}

static void source_sample(struct source *s, int64_t t_ns) {
    const struct monitor_clock_sample r = monitor_clock_add(&s->clock, t_ns);
    switch (r.kind) {
    case MONITOR_CLOCK_OK:
        s->samples++;
        s->corrected++;
        s->err_sq += (double)r.err_ns * (double)r.err_ns;
        if (llabs(r.err_ns) > s->err_max) s->err_max = llabs(r.err_ns);
        /* 6주기(0.1초)까지는 끊김, 그보다 길면 화면이 쉰 것 */
        if (r.steps == 1) s->spans.one++;
        else if (r.steps == 2) s->spans.two++;
        else if (r.steps <= 6) s->spans.more++;
        else s->spans.pause++;
        frames_next(s);
        /* 건너뛴 vsync 에는 새 장이 없었다 (앞 장이 그만큼 더 보였다) */
        if (r.steps >= 2 && r.steps <= 6) s->frames[0] += (unsigned)(r.steps - 1);
        if (r.scaled) s->rescaled++;
        break;
    case MONITOR_CLOCK_MISS: s->samples++; s->missed++; break;
    case MONITOR_CLOCK_RESET: s->samples++; s->restarted++; frames_next(s); break;
    case MONITOR_CLOCK_REPHASE: s->samples++; s->spans.pause++; frames_next(s); break;
    case MONITOR_CLOCK_FIRST: s->samples++; frames_next(s); break;
    case MONITOR_CLOCK_DUP: /* 한 vsync 에 프레임 둘: 앞의 것은 화면에 못 나옴 */
        s->overlapped++;
        if (s->frames_now > 0) s->frames_now++;
        break;
    }
}

/* 격자 없이: 신호 시각 t_ns 를 앞의 것과 묶거나 새 시각으로 센다 */
static void instant_add(struct instants *in, int64_t t_ns) {
    if (in->now_ns && llabs(t_ns - in->now_ns) < SAME_INSTANT_NS) {
        in->now_fences++;
        return;
    }
    if (in->now_ns) {
        in->batch[in->now_fences >= 3 ? 2 : in->now_fences - 1]++;
        const int64_t gap = t_ns - in->now_ns;
        int cell = 0; /* 거꾸로 온 것(음수)도 첫 칸 */
        while (cell < 4 && gap >= GAP_EDGE_NS[cell]) cell++;
        if (gap >= PAUSE_NS) cell = 5;
        in->gaps[cell]++;
        if (gap > 0 && gap < PAUSE_NS) in->active_ns += gap;
    }
    in->now_ns = t_ns;
    in->now_fences = 1;
    in->count++;
}

/* 신호한 드라이버와 합쳐진 fence 를 센다 */
static void source_fence(struct source *s, const struct fence_stamp *stamp, int64_t t_ns) {
    if (stamp->n > 1) {
        s->merged++;
        if (t_ns - stamp->first_ns > s->spread_max_ns) s->spread_max_ns = t_ns - stamp->first_ns;
    }
    for (int i = 0; i < DRIVERS_MAX; i++) {
        if (!s->drivers[i].n) snprintf(s->drivers[i].name, DRIVER_LEN, "%s", stamp->driver[0] ? stamp->driver : "?");
        if (!strcmp(s->drivers[i].name, stamp->driver[0] ? stamp->driver : "?")) {
            s->drivers[i].n++;
            return;
        }
    }
    s->drivers_other++;
}

/* g_fence_lock 을 쥐고 부른다 */
static void queue_reset(struct fence_queue *q) {
    for (int i = 0; i < q->n; i++) close(q->fds[i]);
    q->n = 0;
    q->received = q->absent = q->unreadable = q->dropped = 0;
}

/* 원시 기록의 X 사건: release 는 1(못 읽음)·2(넘쳐 버림), present 는 3·4 */
static void record_lost(const struct fence_queue *q, uint32_t seq, int dropped) {
    pace_record_add(PACE_RECORD_LOST, seq, 0, 0, (q->kind == PACE_RECORD_PRESENT ? 3 : 1) + (dropped ? 1 : 0), NULL, 1);
}

/* g_fence_lock 을 쥐고 부른다 */
static void queue_push(struct fence_queue *q, int fd, uint32_t seq, int64_t latch_ns, int64_t sent_ns) {
    q->received++;
    if (fd < 0) {
        q->absent++;
        return;
    }
    if (q->n == FENCE_MAX) {
        /* 가장 오래된 것이 끝내 신호되지 않았다 (레이어가 사라짐 등) */
        record_lost(q, q->seqs[0], 1);
        close(q->fds[0]);
        memmove(&q->fds[0], &q->fds[1], sizeof(q->fds[0]) * (FENCE_MAX - 1));
        memmove(&q->seqs[0], &q->seqs[1], sizeof(q->seqs[0]) * (FENCE_MAX - 1));
        memmove(&q->latches[0], &q->latches[1], sizeof(q->latches[0]) * (FENCE_MAX - 1));
        memmove(&q->sents[0], &q->sents[1], sizeof(q->sents[0]) * (FENCE_MAX - 1));
        q->n--;
        q->dropped++;
    }
    q->fds[q->n] = fd;
    q->latches[q->n] = latch_ns;
    q->sents[q->n] = sent_ns;
    q->seqs[q->n++] = seq;
}

/* 신호된 fence 를 out 에 꺼내고 닫는다. 돌려주는 값은 꺼낸 수. g_fence_lock 을 쥐고, g_lock 없이 부른다 (ioctl) */
static int queue_take(struct fence_queue *q, struct taken out[FENCE_MAX]) {
    int keep = 0, taken = 0;
    for (int i = 0; i < q->n; i++) {
        char why[WHY_MAX] = "";
        struct fence_stamp *stamp = &out[taken].stamp;
        const int64_t t = fence_read(q->fds[i], stamp, why);
        if (t == 0) {
            q->fds[keep] = q->fds[i];
            q->latches[keep] = q->latches[i];
            q->sents[keep] = q->sents[i];
            q->seqs[keep++] = q->seqs[i];
            continue;
        }
        if (t > 0) {
            out[taken].latch_ns = q->latches[i];
            out[taken].sent_ns = q->sents[i];
            out[taken++].t_ns = t;
            if (pace_record_on()) {
                const int64_t read_ns = now_ns();
                for (int k = 0; k < stamp->n && k < FENCE_PARTS; k++) {
                    char name[DRIVER_LEN * 2 + 2];
                    snprintf(name, sizeof(name), "%s/%s", stamp->part[k].driver, stamp->part[k].object);
                    pace_record_add(q->kind, q->seqs[i], stamp->part[k].t_ns, read_ns, k * 16 + stamp->n, name, 1);
                }
            }
        } else {
            /* 이유는 10초에 한 번만 적고 나머지는 pace 줄의 수로 */
            if (q->unreadable++ == 0) droiddeck_log("pace", "%s fence 의 시각을 못 읽음: %s", q->name, why);
            record_lost(q, q->seqs[i], 0);
        }
        close(q->fds[i]);
    }
    q->n = keep;
    return taken;
}

/* 표시된 장 하나가 밀렸는지, 줄을 섰는지 센다 (Pocketop #99, F-80). g_lock 을 쥐고 부른다.
 * 한 박자의 길이는 폰 박자의 것을 쓴다: 기준 화면이 모니터면 그것이 모니터 vsync 이고(#342), 화면 레이어의 장이 드문드문해도 박자마다 온다.
 * 기준 화면이 폰이면 집는 때도 표시 시각도 폰 것이라(F-24) 이 수도 폰 화면의 것이다 */
static void stuck_sample(const struct taken *t) {
    const int64_t period = monitor_clock_locked(&g_phone.clock) ? (int64_t)g_phone.clock.period_ns : 0;
    const int64_t took = t->t_ns - t->latch_ns;
    /* 짝이 아닌 시각(집은 때를 모름, 화면이 꺼졌다 켜짐)은 보지 않는다 */
    if (period <= 0 || t->latch_ns <= 0 || took <= 0 || took > 6 * period) return;
    if (took * 2 > period * 3) g_stuck.stuffed++;
    else g_stuck.calm++;
    g_stuck.queued += t->sent_ns > 0 && t->latch_ns - t->sent_ns > period + QUEUED_NS;
}

/* 신호된 fence 를 표본으로 넣는다. g_fence_lock 을 쥐고 부른다. g_lock 은 표본을 넣는 동안만 잡는다 */
static void drain(void) {
    struct taken monitor[FENCE_MAX], present[FENCE_MAX];
    const int m = queue_take(&g_monitor_fences, monitor), p = queue_take(&g_present_fences, present);
    if (!m && !p) return;
    pthread_mutex_lock(&g_lock);
    for (int i = 0; i < m; i++) {
        source_sample(&g_monitor, monitor[i].t_ns);
        instant_add(&g_monitor.inst, monitor[i].t_ns);
        source_fence(&g_monitor, &monitor[i].stamp, monitor[i].t_ns);
    }
    for (int i = 0; i < p; i++) {
        source_sample(&g_present, present[i].t_ns);
        stuck_sample(&present[i]);
    }
    if (g_waiting) pthread_cond_signal(&g_cond);
    pthread_mutex_unlock(&g_lock);
}

static void *pace_main(void *arg) {
    (void)arg;
    pthread_setname_np(pthread_self(), "pocketop-pace");
    /* 화면 박자 스레드: 폰 박자 스레드(THREAD_PRIORITY_DISPLAY = -4)와 같은 우선순위 */
    if (setpriority(PRIO_PROCESS, (id_t)gettid(), -4) != 0)
        droiddeck_log("pace", "박자 스레드의 우선순위를 못 올림 (errno %d): 박자가 늦게 깰 수 있다 (pace 줄의 `늦게 깸`)", errno);
    int64_t last_tick = 0;
    for (;;) {
        pthread_mutex_lock(&g_lock);
        while (g_mode == MONITOR_PACE_OFF) {
            atomic_store(&g_driving, 0);
            pthread_cond_wait(&g_cond, &g_lock);
        }
        pthread_mutex_unlock(&g_lock);
        pthread_mutex_lock(&g_fence_lock);
        drain();
        pthread_mutex_unlock(&g_fence_lock);
        pthread_mutex_lock(&g_lock);
        if (g_mode == MONITOR_PACE_OFF) {
            pthread_mutex_unlock(&g_lock);
            continue;
        }
        const int64_t now = now_ns();
        if (!monitor_clock_locked(&g_monitor.clock) || now - g_monitor.clock.last_ns >= STALE_NS) {
            /* 아직 못 맞췄거나 화면이 쉰다: 폰 박자가 돈다. 새 표본이 들어오거나(drain) 설정이 바뀌면 깨어 다시 본다 */
            atomic_store(&g_driving, 0);
            const int64_t until = now + IDLE_WAIT_NS;
            const struct timespec at = {until / 1000000000LL, until % 1000000000LL};
            g_waiting = 1;
            pthread_cond_timedwait(&g_cond, &g_lock, &at);
            g_waiting = 0;
            pthread_mutex_unlock(&g_lock);
            continue;
        }
        const int64_t next = monitor_clock_next_tick(&g_monitor.clock, now, last_tick, g_offset_ns);
        if (!atomic_load(&g_driving)) g_stat.takeovers++;
        pthread_mutex_unlock(&g_lock);
        const struct timespec at = {next / 1000000000LL, next % 1000000000LL};
        while (clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &at, NULL) == EINTR) { }
        if (atomic_load(&g_mode_now) == MONITOR_PACE_OFF) continue;
        atomic_store(&g_tick_ns, next);
        atomic_store(&g_driving, 1);
        droiddeck_wayland_vsync(next);
        last_tick = next;
        const int64_t woke = now_ns(), late = woke - next;
        pace_record_add(PACE_RECORD_MONITOR_TICK, 0, next, woke, 0, NULL, 1);
        pthread_mutex_lock(&g_lock);
        g_stat.ticks++;
        g_stat.late_ns += late;
        if (late > g_stat.late_max_ns) g_stat.late_max_ns = late;
        pthread_mutex_unlock(&g_lock);
    }
    return NULL;
}

static const char *mode_name(int mode) {
    return mode == MONITOR_PACE_ON ? "on" : mode == MONITOR_PACE_COMMIT ? "commit" : "off";
}

void monitor_pace_pacesetter(int on) { atomic_store(&g_pacesetter_monitor, on ? 1 : 0); }

void monitor_pace_set(int mode, int offset_us, int refresh_mhz) {
    if (mode != MONITOR_PACE_ON && mode != MONITOR_PACE_COMMIT) mode = MONITOR_PACE_OFF;
    if (refresh_mhz <= 0) refresh_mhz = 60000;
    pthread_once(&g_cond_once, cond_init);
    pthread_mutex_lock(&g_fence_lock);
    pthread_mutex_lock(&g_lock);
    const int changed = mode != g_mode || (int64_t)offset_us * 1000 != g_offset_ns || refresh_mhz != g_refresh_mhz;
    if (refresh_mhz != g_refresh_mhz) {
        /* 처음이거나 모니터 모드가 바뀜: 처음부터 다시 잰다. 폰·present 쪽은 주기를 모르는 시계 (60 일지 120 일지 모른다).
         * refresh_mhz 는 앱이 원하는 모드라 실제의 2배일 수 있다 (F-01): 시계가 표본 간격을 보고 스스로 올린다 */
        queue_reset(&g_monitor_fences);
        queue_reset(&g_present_fences);
        source_reset(&g_monitor, 1000000000000LL / refresh_mhz);
        source_reset(&g_present, 0);
        source_reset(&g_phone, 0);
        memset(&g_stuck, 0, sizeof(g_stuck));
        g_phone_tick_ns = 0;
        g_refresh_mhz = refresh_mhz;
    }
    g_mode = mode;
    g_offset_ns = (int64_t)offset_us * 1000;
    atomic_store(&g_mode_now, mode);
    if (mode == MONITOR_PACE_OFF) atomic_store(&g_driving, 0);
    if (mode != MONITOR_PACE_OFF && !g_thread_started) {
        pthread_t th;
        pthread_attr_t attr;
        pthread_attr_init(&attr);
        pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
        g_thread_started = pthread_create(&th, &attr, pace_main, NULL) == 0;
        pthread_attr_destroy(&attr);
        if (!g_thread_started) droiddeck_log("pace", "박자 스레드를 못 만듦: 폰 박자로 돈다");
    }
    pthread_cond_broadcast(&g_cond);
    pthread_mutex_unlock(&g_lock);
    pthread_mutex_unlock(&g_fence_lock);
    if (changed)
        droiddeck_log("pace", "모니터 박자 %s (오프셋 %+.2f ms, 모니터 %.3f Hz)", mode_name(mode), offset_us / 1000.0,
                      refresh_mhz / 1000.0);
}

int monitor_pace_driving(void) {
    /* 꺼져 있으면 g_driving 이 0 이라 원자 값 하나만 읽고 끝난다: 폰 박자가 컴포지터에 닿는 시각이 스위치 전과 같다 */
    return atomic_load(&g_driving) && now_ns() - atomic_load(&g_tick_ns) < DRIVING_NS;
}

void monitor_pace_phone_tick(int64_t frame_time_ns, int forwarded) {
    if (forwarded) atomic_fetch_add(&g_phone_ticks, 1);
    if (pace_record_on()) pace_record_add(PACE_RECORD_PHONE_TICK, 0, frame_time_ns, now_ns(), forwarded, NULL, 0);
    /* 폰 박자 스레드는 기다리지 않는다: 다음 박자를 제때 받아야 한다. 놓친 표본은 시계가 2주기 간격으로 센다 */
    if (pthread_mutex_trylock(&g_lock) != 0) {
        atomic_fetch_add(&g_phone_unsampled, 1);
        return;
    }
    if (g_refresh_mhz) {
        source_sample(&g_phone, frame_time_ns);
        g_phone_tick_ns = frame_time_ns;
    }
    pthread_mutex_unlock(&g_lock);
}

void monitor_pace_fences(int release_fd, int present_fd, int64_t latch_ns, int64_t sent_ns) {
    pthread_mutex_lock(&g_fence_lock);
    if (!g_refresh_mhz) {
        /* 설정 전(컴포지터가 막 뜸): 잴 기준이 없다 */
        if (release_fd >= 0) close(release_fd);
        if (present_fd >= 0) close(present_fd);
    } else {
        const uint32_t seq = ++g_seq;
        if (pace_record_on()) {
            char sent[32];
            snprintf(sent, sizeof(sent), "sent:%lld", (long long)sent_ns);
            pace_record_add(PACE_RECORD_COMPLETE, seq, now_ns(), latch_ns, (release_fd >= 0 ? 1 : 0) + (present_fd >= 0 ? 2 : 0),
                            sent_ns ? sent : NULL, 1);
        }
        queue_push(&g_monitor_fences, release_fd, seq, latch_ns, sent_ns);
        queue_push(&g_present_fences, present_fd, seq, latch_ns, sent_ns);
        drain();
    }
    pthread_mutex_unlock(&g_fence_lock);
}

int monitor_pace_tick_only(void) {
    return atomic_load(&g_mode_now) == MONITOR_PACE_ON && monitor_pace_driving();
}

static double ms(double ns) { return ns / 1e6; }

/* 10초 수를 0 으로. 시계와, 아직 끝나지 않은 vsync·신호 시각(frames_now, inst.now_*)은 둔다 */
static void source_stats_clear(struct source *s) {
    memset(&s->spans, 0, sizeof(s->spans));
    s->samples = s->corrected = s->missed = s->restarted = s->overlapped = s->rescaled = 0;
    s->err_sq = 0;
    s->err_max = 0;
    memset(s->frames, 0, sizeof(s->frames));
    s->inst.count = 0;
    memset(s->inst.batch, 0, sizeof(s->inst.batch));
    memset(s->inst.gaps, 0, sizeof(s->inst.gaps));
    s->inst.active_ns = 0;
    memset(s->drivers, 0, sizeof(s->drivers));
    s->drivers_other = s->merged = 0;
    s->spread_max_ns = 0;
}

static void text_add(char *text, size_t size, const char *fmt, ...) __attribute__((format(printf, 3, 4)));
static void text_add(char *text, size_t size, const char *fmt, ...) {
    const size_t used = strlen(text);
    if (used + 1 >= size) return;
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(text + used, size - used, fmt, ap);
    va_end(ap);
}

/* 이 10초의 모니터 쪽 수(표시 간격, vsync 마다 새 장)를 모니터에서 일어난 끊김으로 믿어도 되는가 (F-24).
 * release fence 가 모니터 vsync 에 신호된다는 전제가 이 10초에 지켜졌는지를 표본 스스로에게 묻는다.
 * 돌려주는 값: 1 = 믿을 수 있음, 0 = 못 믿음, -1 = 표본이 모자라 못 잼. 0·-1 이면 why 에 이유 */
static int monitor_trusted(const struct source *m, const struct source *phone, char why[TRUST_MAX]) {
    why[0] = 0;
    if (m->corrected < TRUST_MIN_SAMPLES) {
        snprintf(why, TRUST_MAX, "표본 %u", m->corrected);
        return -1;
    }
    int reasons = 0;
#define WHY(...) \
    do { \
        if (reasons < TRUST_WHY_COUNT) { \
            if (reasons) text_add(why, TRUST_MAX, ", "); \
            text_add(why, TRUST_MAX, __VA_ARGS__); \
        } \
        reasons++; \
    } while (0)
    if (!monitor_clock_locked(&m->clock)) WHY("시계 못 맞춤");
    if (m->restarted) WHY("시계 다시 시작 %u 번", m->restarted);
    /* 주기를 올리기 전 표본은 반 주기로 세어 간격이 모두 2x 로 잡혔다 */
    if (m->rescaled) WHY("이 10초에 주기를 올림");
    if (m->missed > 2 && m->missed > m->samples / 50) WHY("격자 밖 표본 %u", m->missed);
    const double rms = sqrt(m->err_sq / m->corrected);
    if (rms > TRUST_ERR_NS) WHY("위상 오차 %.3f ms", rms / 1e6);
    /* 주기를 실제의 반으로 잡고 있으면 간격이 모두 짝수배다 (올리기 전, 또는 올리지 못함) */
    if (!m->spans.one && m->spans.two + m->spans.more >= TRUST_MIN_SAMPLES) WHY("1x 간격이 없음");
    /* 기준 화면이 모니터면(#342) 폰 박자가 곧 모니터 vsync 라 같은 격자가 맞다. 표본으로는 가를 수 없다: present fence 도
     * 기준 화면의 박자에 신호되어(F-24) 기준 화면이 폰이어도 폰 박자와 같은 주기로 나온다. 그래서 앱이 알린 상태로 본다 */
    if (!atomic_load(&g_pacesetter_monitor) && monitor_clock_locked(&phone->clock) && m->clock.period_ns > 0) {
        /* fence 가 기준 화면(폰)의 박자에 신호되면 주기가 폰 박자의 정수배(또는 그 반대)로 나온다 */
        const double a = m->clock.period_ns, b = phone->clock.period_ns;
        const double slow = a >= b ? a : b, fast = a >= b ? b : a;
        const double k = floor(slow / fast + 0.5);
        const double apart = fabs(slow - k * fast) / k;
        if (apart < TRUST_SAME_GRID_NS) WHY("폰 박자와 같은 격자 (주기 차 %.1f us)", apart / 1e3);
    }
#undef WHY
    if (reasons > TRUST_WHY_COUNT) text_add(why, TRUST_MAX, " 외 %d", reasons - TRUST_WHY_COUNT);
    return reasons ? 0 : 1;
}

void monitor_pace_log(void) {
    static int idle_logged; /* stats 타이머 스레드만 부른다 */
    pthread_mutex_lock(&g_fence_lock);
    drain();
    const struct fence_queue release = g_monitor_fences, shown = g_present_fences;
    g_monitor_fences.received = g_monitor_fences.absent = g_monitor_fences.unreadable = g_monitor_fences.dropped = 0;
    g_present_fences.received = g_present_fences.absent = g_present_fences.unreadable = g_present_fences.dropped = 0;
    pthread_mutex_lock(&g_lock);
    const struct source monitor = g_monitor, present = g_present, phone = g_phone;
    const int mode = g_mode;
    const int64_t offset = g_offset_ns;
    const int64_t beat = monitor_clock_beat_ns(&g_monitor.clock, &g_phone.clock);
    const int64_t phase = g_phone_tick_ns ? monitor_clock_phase(&g_monitor.clock, g_phone_tick_ns) : -1;
    const unsigned ticks = g_stat.ticks, takeovers = g_stat.takeovers;
    const int64_t late = g_stat.late_ns, late_max = g_stat.late_max_ns;
    const struct stuck stuck = g_stuck;
    memset(&g_stuck, 0, sizeof(g_stuck));
    memset(&g_stat, 0, sizeof(g_stat));
    source_stats_clear(&g_monitor);
    source_stats_clear(&g_present);
    source_stats_clear(&g_phone);
    pthread_mutex_unlock(&g_lock);
    pthread_mutex_unlock(&g_fence_lock);
    const unsigned phone_ticks = atomic_exchange(&g_phone_ticks, 0), unsampled = atomic_exchange(&g_phone_unsampled, 0);

    /* 화면 레이어 쪽에 아무 일도 없던 10초(fence 0, 모니터 박자 0)는 폰 박자만 있다. 그 줄은 "fence 가 안 온다"를 알리는
     * 첫 번만 쓰고, 같은 상태가 이어지는 동안은 조용히 한다 (멈춘 화면에서 10초마다 여섯 줄씩 쌓이지 않게) */
    const int layer_active = release.received || shown.received || monitor.samples || present.samples || ticks;
    if (!layer_active && !phone.samples && !phone_ticks && !unsampled) return;
    if (!layer_active && idle_logged) return;
    idle_logged = !layer_active;

    droiddeck_log("pace", "최근 10초: 모드 %s(오프셋 %+.2f ms) | 모니터 박자 %u 번 (%.2f/%.2f ms 늦게 깸, 넘겨받음 %u 번), 폰 박자 %u 번%s",
                  mode_name(mode), ms((double)offset), ticks, ticks ? ms((double)late) / ticks : 0.0, ms((double)late_max),
                  takeovers, phone_ticks, layer_active ? "" : " | 화면 레이어의 fence 가 없다: 이 상태가 이어지는 동안 pace 줄을 쉰다");
    /* 화면 모드가 말한 주사율(앱이 넘긴 값)이 실제의 몇 배였나: 시계가 주기를 올렸으면 적는다 (F-01).
       까닭까지 적는다: 꼬리표만 보고 모니터가 120Hz 로 돈다고 읽은 적이 있다 (12-05) */
    char hint_text[160] = "";
    if (monitor.clock.nominal_ns > 0 && monitor.clock.seed_ns > monitor.clock.nominal_ns)
        snprintf(hint_text, sizeof(hint_text), ", 모드 %.0f Hz 의 1/%lld — 실제는 앞의 값, F-01", 1e9 / (double)monitor.clock.nominal_ns,
                 (long long)(monitor.clock.seed_ns / monitor.clock.nominal_ns));
    droiddeck_log("pace", "최근 10초: 모니터 표시 %.4f ms (%.3f Hz, %s%s) | release fence 받음 %u (없음 %u, 시각 못 읽음 %u, 넘쳐 버림 %u) | "
                  "표본 %u, 위상 오차 %.3f/%.3f ms, 보정 %u 번, 빗나감 %u, 다시 시작 %u | "
                  "표시 간격 1x %u · 2x %u · 3x+ %u · 쉼 %u, 한 vsync 에 겹침 %u",
                  ms(monitor.clock.period_ns), monitor.clock.period_ns > 0 ? 1e9 / monitor.clock.period_ns : 0.0,
                  monitor_clock_locked(&monitor.clock) ? "맞음" : "못 맞춤", hint_text,
                  release.received, release.absent, release.unreadable, release.dropped, monitor.samples,
                  monitor.corrected ? ms(sqrt(monitor.err_sq / monitor.corrected)) : 0.0, ms((double)monitor.err_max),
                  monitor.corrected, monitor.missed, monitor.restarted,
                  monitor.spans.one, monitor.spans.two, monitor.spans.more, monitor.spans.pause, monitor.overlapped);
    droiddeck_log("pace", "최근 10초: present fence %.4f ms (%s) | 받음 %u (없음 %u, 시각 못 읽음 %u, 넘쳐 버림 %u) | "
                  "간격 1x %u · 2x %u · 3x+ %u · 쉼 %u, 겹침 %u, 빗나감 %u, 다시 시작 %u",
                  ms(present.clock.period_ns), monitor_clock_locked(&present.clock) ? "맞음" : "못 맞춤",
                  shown.received, shown.absent, shown.unreadable, shown.dropped,
                  present.spans.one, present.spans.two, present.spans.more, present.spans.pause, present.overlapped,
                  present.missed, present.restarted);
    /* 잰 것이 없는 10초(복사 경로, 화면이 쉼)에는 줄이 없다 */
    if (stuck.calm || stuck.stuffed)
        droiddeck_log("pace", "최근 10초: 집음→표시 한 박자 %u장 · 두 박자 넘게 %u장 (밀림) · 줄에 선 장 %u", stuck.calm, stuck.stuffed, stuck.queued);
    char beat_text[48] = "모름", phase_text[48] = "모름";
    if (beat > 0) snprintf(beat_text, sizeof(beat_text), "%.1f s", (double)beat / 1e9);
    if (phase >= 0) snprintf(phase_text, sizeof(phase_text), "%.2f ms", ms((double)phase));
    droiddeck_log("pace", "최근 10초: 폰 박자 %.4f ms (%s), 간격 1x %u · 2x %u · 3x+ %u, 빗나감 %u, 다시 시작 %u, 못 잰 박자 %u | "
                  "모니터와 폰의 맥놀이 %s, 폰 박자는 모니터 표시보다 %s 뒤",
                  ms(phone.clock.period_ns), monitor_clock_locked(&phone.clock) ? "맞음" : "못 맞춤",
                  phone.spans.one, phone.spans.two, phone.spans.more + phone.spans.pause, phone.missed, phone.restarted,
                  unsampled, beat_text, phase_text);

    /* 모니터 기준 끊김 (F-24): 새 장이 "보통 장 수"만큼 올라오지 않은 모니터 vsync 의 수.
     * 0장 = 앞 장이 한 vsync 더 보임, 보통보다 많음 = 그만큼 건너뜀. 근거가 이 10초에 믿을 만했는지를 같이 적는다 */
    char why[TRUST_MAX];
    const int trusted = monitor_trusted(&monitor, &phone, why);
    const unsigned *f = monitor.frames;
    int usual = 1;
    if (f[2] > f[usual]) usual = 2;
    if (f[3] > f[usual]) usual = 3;
    char jank_text[16] = "모름";
    if (trusted > 0) snprintf(jank_text, sizeof(jank_text), "%u", f[0] + f[1] + f[2] + f[3] - f[usual]);
    droiddeck_log("pace", "최근 10초: 모니터 기준 끊김 %s | vsync 마다 새 장 0장 %u · 1장 %u · 2장 %u · 3장+ %u (보통 %d장) | "
                  "근거 release fence: %s%s",
                  jank_text, f[0], f[1], f[2], f[3], usual,
                  trusted > 0 ? "믿을 수 있음" : trusted == 0 ? "못 믿음 — " : "못 잼 — ", why);
    /* 시계 없이 센 수: 위 줄을 못 믿을 때 fence 가 실제로 어떻게 신호됐는지 본다 */
    char from[TRUST_MAX] = "";
    for (int i = 0; i < DRIVERS_MAX && monitor.drivers[i].n; i++)
        text_add(from, sizeof(from), "%s%.16s %u", i ? " · " : "", monitor.drivers[i].name, monitor.drivers[i].n);
    if (monitor.drivers_other) text_add(from, sizeof(from), " · 그 밖 %u", monitor.drivers_other);
    if (!from[0]) text_add(from, sizeof(from), "없음");
    if (monitor.merged)
        text_add(from, sizeof(from), ", 합쳐진 fence %u (낱개 사이 최대 %.2f ms)", monitor.merged, ms((double)monitor.spread_max_ns));
    const struct instants *in = &monitor.inst;
    droiddeck_log("pace", "최근 10초: 격자 없이 센 release fence: 신호 시각 %u 개 (쉼 빼고 %.3f s), 한 시각에 1개 %u · 2개 %u · 3개+ %u | "
                  "앞 시각과 사이 8 ms 쯤 %u · 17 ms 쯤 %u · 25 ms 쯤 %u · 33 ms 쯤 %u · 더 긺 %u · 쉼 %u | 신호한 곳 %s",
                  in->count, (double)in->active_ns / 1e9, in->batch[0], in->batch[1], in->batch[2],
                  in->gaps[0], in->gaps[1], in->gaps[2], in->gaps[3], in->gaps[4], in->gaps[5], from);
}
