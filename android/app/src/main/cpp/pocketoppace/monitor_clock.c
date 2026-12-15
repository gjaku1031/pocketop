#include "monitor_clock.h"
#include <math.h>
#include <string.h>

/* 처음 32개는 빨리 따라가고(명목 주기와 실제가 달라도 0.5초 안에 맞음), 그 뒤는 천천히(표본의 잔떨림을 거름).
 * 둘 다 감쇠비 0.9~1.0 (kp / 2√ki) 이라 출렁이지 않는다 */
#define FAST_RUN 32
#define FAST_KP 0.25
#define FAST_KI 0.02
#define SLOW_KP 0.05
#define SLOW_KI 0.0006
/* 주기를 모르는 시계가 첫 간격으로 받아들이는 범위: 25Hz ~ 500Hz */
#define SEED_MIN_NS 2000000LL
#define SEED_MAX_NS 40000000LL
/* 씨앗을 짧게 다시 잡는 조건 (주기를 모르는 시계, 그리고 굵은 격자로 올렸던 시계): 표본 사이가 지금 주기의 이 비율보다
 * 짧은 일이 이만큼 이어짐.
 * 표본은 vsync 격자 위라 간격은 실제 주기의 정수배다. 씨앗이 실제의 2·3·4배였으면 1주기 간격은 지금 주기의 1/2 이하이고,
 * 잔떨림이 있는 제 주기 간격(1.0 근처)과는 0.75 로 갈린다.
 * 한 번이 아니라 세 번인 까닭: 격자 밖 표본 하나(GuiService.detach 가 System.nanoTime() 으로 깨우는 박자)는 짧은 간격을
 * 많아야 둘(d, 주기-d) 만든다. 그것으로 씨앗을 잡으면 d 가 주기의 1/2·1/3 근처일 때 그 분수 주기에 잠긴다 */
#define RESEED_RATIO 0.75
#define RESEED_RUN 3
/* 반대 방향: 받아들인 표본의 간격이 이만큼 이어서 모두 지금 주기의 짝수배(공약수 2 이상)면 실제 격자는 그만큼 굵다.
 * 화면 모드가 말한 주사율이 실제의 2배일 때다 — 삼성은 외부 모니터를 60Hz 에 묶어 두는데(F-01) 앱은 모드 목록의 120 을
 * 넘긴다. 그대로 두면 8.34ms 주기에 "2주기 간격"으로 맞아 박자가 120Hz 로 나간다 (11-28 실측).
 * 32 는 60fps 로 0.5초: 끊김이 몰려 2주기 간격이 몇 번 이어지는 것과 갈린다 */
#define COARSE_RUN 32
/* 화면 모드를 아는 시계는 이보다 느린 주기(47.6Hz 아래)로는 올리지 않는다: 60Hz 모니터에 30fps 로 그리는 내용을
 * 30Hz 모니터로 잘못 보지 않게. 박자를 내용 속도로 낮추면 프레임이 박자에만 올라가 다시 빨라질 길이 없다 */
#define COARSE_MAX_NS 21000000LL

void monitor_clock_init(struct monitor_clock *c, int64_t nominal_ns) {
    memset(c, 0, sizeof(*c));
    c->nominal_ns = nominal_ns > 0 ? nominal_ns : 0;
    c->seed_ns = c->nominal_ns;
    c->period_ns = (double)c->nominal_ns;
}

static struct monitor_clock_sample result(enum monitor_clock_kind kind, int64_t steps, int64_t err_ns) {
    return (struct monitor_clock_sample){.kind = kind, .steps = steps, .err_ns = err_ns};
}

/* t_ns 를 첫 표본으로 삼아 seed_ns 주기에서 다시 시작한다 (0 = 주기를 모름: 다음 간격으로 정한다) */
static void restart(struct monitor_clock *c, int64_t t_ns, int64_t seed_ns) {
    c->seed_ns = seed_ns;
    c->period_ns = (double)seed_ns;
    c->base_ns = t_ns;
    c->last_ns = t_ns;
    c->run = seed_ns > 0 ? 1 : 0;
    c->misses = 0;
    c->short_run = 0;
    c->step_gcd = 0;
    c->step_run = 0;
}

static int64_t gcd(int64_t a, int64_t b) {
    while (b) {
        const int64_t r = a % b;
        a = b;
        b = r;
    }
    return a;
}

/* 이어진 표본의 간격이 모두 지금 주기의 step_gcd 배수였다. 한도 안에서 가장 큰 약수만큼 주기를 올리고 그 배수를 돌려준다
 * (못 올리면 0). 위상(base)은 마지막 표본 = 굵은 격자 위라 그대로 둔다 */
static int coarsen(struct monitor_clock *c) {
    const int64_t limit = c->nominal_ns ? COARSE_MAX_NS : SEED_MAX_NS;
    for (int64_t d = c->step_gcd; d >= 2; d--) {
        if (c->step_gcd % d != 0 || c->seed_ns * d > limit) continue;
        c->seed_ns *= d;
        c->period_ns *= (double)d;
        return (int)d;
    }
    return 0;
}

struct monitor_clock_sample monitor_clock_add(struct monitor_clock *c, int64_t t_ns) {
    if (c->last_ns == 0) {
        restart(c, t_ns, c->nominal_ns);
        return result(MONITOR_CLOCK_FIRST, 0, 0);
    }
    if (t_ns <= c->last_ns) return result(MONITOR_CLOCK_DUP, 0, 0);
    const int64_t gap = t_ns - c->last_ns;
    if (c->period_ns <= 0) {
        /* 주기를 모르는 시계: 첫 간격을 주기(씨앗)로 삼는다. 그 간격이 여러 주기였으면 아래에서 다시 잡는다 */
        restart(c, t_ns, gap >= SEED_MIN_NS && gap <= SEED_MAX_NS ? gap : 0);
        return result(MONITOR_CLOCK_FIRST, 0, 0);
    }
    /* 화면 모드를 아는 시계는 그 주기보다 짧게는 가지 않는다: 굵은 격자로 올린 것(coarsen)만 되돌린다 */
    const int shrinkable = c->nominal_ns == 0 || c->seed_ns > c->nominal_ns;
    if (shrinkable && gap >= SEED_MIN_NS && (double)gap < c->period_ns * RESEED_RATIO) {
        /* 씨앗이 실제 주기의 여러 배였다 (첫 프레임이 끊겼거나 화면이 빨라짐): 이 간격으로 다시 잡는다.
         * 이것이 없으면 3배 씨앗은 OK·DUP·MISS 가 돌아가며 나와 MISS_LIMIT 에 닿지 않고 영영 3배 주기로 "맞는다" */
        if (++c->short_run >= RESEED_RUN) {
            restart(c, t_ns, c->nominal_ns ? c->nominal_ns : gap);
            return result(MONITOR_CLOCK_RESET, 0, 0);
        }
    } else {
        c->short_run = 0;
    }
    if (gap > MONITOR_CLOCK_GAP_NS) {
        c->base_ns = t_ns;
        c->last_ns = t_ns;
        c->misses = 0;
        return result(MONITOR_CLOCK_REPHASE, 0, 0);
    }
    const int64_t steps = llround((double)(t_ns - c->base_ns) / c->period_ns);
    if (steps < 1) {
        c->last_ns = t_ns;
        /* 앞 표본과 같은 vsync 다. 그 vsync 시각에 붙어 있을 때만 겹침(한 vsync 에 프레임 둘)이고, 격자 사이에 떨어졌으면
         * 빗나간 표본이다 — 둘을 섞으면 fence 가 vsync 가 아닌 때에 신호되는 것을 겹침으로 잘못 센다 (F-24).
         * 이 빗나감은 misses 에 넣지 않는다: 앞 표본이 이미 이 vsync 를 맞췄으니 시계를 의심할 일이 아니다 */
        const double off = (double)t_ns - (double)c->base_ns;
        if (fabs(off) > c->period_ns / 8) return result(MONITOR_CLOCK_MISS, 0, llround(off));
        return result(MONITOR_CLOCK_DUP, 0, 0);
    }
    const double predicted = (double)c->base_ns + (double)steps * c->period_ns;
    const double err = (double)t_ns - predicted;
    c->last_ns = t_ns;
    if (fabs(err) > c->period_ns / 8) {
        if (++c->misses >= MONITOR_CLOCK_MISS_LIMIT) {
            restart(c, t_ns, c->nominal_ns);
            c->run = 0;
            return result(MONITOR_CLOCK_RESET, 0, llround(err));
        }
        return result(MONITOR_CLOCK_MISS, steps, llround(err));
    }
    const int fast = c->run < FAST_RUN;
    const double kp = fast ? FAST_KP : SLOW_KP, ki = fast ? FAST_KI : SLOW_KI;
    double period = c->period_ns + ki * err / (double)steps;
    const double lo = (double)c->seed_ns * 0.98, hi = (double)c->seed_ns * 1.02;
    if (period < lo) period = lo;
    if (period > hi) period = hi;
    c->base_ns = llround(predicted + kp * err);
    c->period_ns = period;
    c->misses = 0;
    if (c->run < 1000000) c->run++;
    struct monitor_clock_sample r = result(MONITOR_CLOCK_OK, steps, llround(err));
    c->step_gcd = gcd(c->step_gcd, steps);
    if (c->step_gcd < 2) {
        /* 홀수배 간격이 하나라도 있으면 지금 주기가 맞다. 다음 표본부터 새로 센다 */
        c->step_gcd = 0;
        c->step_run = 0;
    } else if (++c->step_run >= COARSE_RUN) {
        r.scaled = coarsen(c);
        c->step_gcd = 0;
        c->step_run = 0;
    }
    return r;
}

int monitor_clock_locked(const struct monitor_clock *c) {
    return c->period_ns > 0 && c->run >= MONITOR_CLOCK_LOCK_RUN;
}

int64_t monitor_clock_next(const struct monitor_clock *c, int64_t after_ns, int64_t offset_ns) {
    if (c->period_ns <= 0 || c->last_ns == 0) return 0;
    const double origin = (double)c->base_ns + (double)offset_ns;
    const double k = floor(((double)after_ns - origin) / c->period_ns) + 1.0;
    int64_t t = llround(origin + k * c->period_ns);
    if (t <= after_ns) t = llround(origin + (k + 1.0) * c->period_ns); /* 반올림으로 after 와 같아진 경우 */
    return t;
}

int64_t monitor_clock_next_tick(const struct monitor_clock *c, int64_t now_ns, int64_t last_tick_ns, int64_t offset_ns) {
    if (c->period_ns <= 0) return 0;
    int64_t after = now_ns;
    if (last_tick_ns > 0) {
        const int64_t guard = last_tick_ns + llround(c->period_ns / 2);
        if (guard > after) after = guard;
    }
    return monitor_clock_next(c, after, offset_ns);
}

int64_t monitor_clock_phase(const struct monitor_clock *c, int64_t t_ns) {
    if (c->period_ns <= 0 || c->last_ns == 0) return -1;
    double p = fmod((double)(t_ns - c->base_ns), c->period_ns);
    if (p < 0) p += c->period_ns;
    int64_t r = llround(p);
    if (r >= llround(c->period_ns)) r = 0;
    return r;
}

int64_t monitor_clock_beat_ns(const struct monitor_clock *c, const struct monitor_clock *other) {
    if (c->period_ns <= 0 || other->period_ns <= 0) return 0;
    const struct monitor_clock *slow = c->period_ns >= other->period_ns ? c : other;
    const struct monitor_clock *fast = slow == c ? other : c;
    /* 빠른 쪽 박자 k 번이 느린 쪽 한 주기와 얼마나 다른가: 그 차이가 쌓여 빠른 쪽 한 주기가 되면 한 바퀴.
     * 느린 쪽을 기준으로 삼지 않으면 k 가 0.5 에서 1 로 올림돼 주기 차이 전체를 어긋남으로 본다 (맥놀이 0.0 s 로 나왔다) */
    const double k = floor(slow->period_ns / fast->period_ns + 0.5);
    const double slip = fabs(k * fast->period_ns - slow->period_ns);
    if (slip < 1e-3) return 0;
    const double beat = fast->period_ns / slip * slow->period_ns;
    return beat > 9e18 ? 0 : llround(beat);
}
