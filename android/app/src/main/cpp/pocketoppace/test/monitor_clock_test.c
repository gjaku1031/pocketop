/* 모니터 시계 시험 (#13). 호스트에서: tools/ci/native-test.sh */
#include "../monitor_clock.h"
#include <math.h>
#include <stdio.h>
#include <stdlib.h>

static int g_failed, g_checks;
static const char *g_test = "";

#define CHECK(cond, ...) \
    do { \
        g_checks++; \
        if (!(cond)) { \
            g_failed++; \
            printf("실패 [%s] %s:%d: %s — ", g_test, __FILE__, __LINE__, #cond); \
            printf(__VA_ARGS__); \
            printf("\n"); \
        } \
    } while (0)

#define MS 1000000LL
#define NOMINAL 16666667LL          /* 60.000 Hz */
#define REAL 16680300.0             /* 59.951 Hz: QHD 60 의 실제 주기 */
#define T0 (5000LL * 1000 * MS)     /* 부팅 뒤 5000초쯤 */

/* 같은 씨앗이면 같은 수열 (시험이 매번 같은 결과) */
static uint32_t g_seed;
static double noise(double amp_ns) {
    g_seed = g_seed * 1664525u + 1013904223u;
    return ((double)(g_seed >> 8) / (double)(1u << 24) * 2.0 - 1.0) * amp_ns;
}

/* k 번째 vsync 의 참값 */
static double vsync(double origin, double period, int64_t k) { return origin + (double)k * period; }

static void 주기가_명목과_달라도_1초_안에_맞춘다(void) {
    g_test = __func__;
    struct monitor_clock c;
    monitor_clock_init(&c, NOMINAL);
    CHECK(!monitor_clock_locked(&c), "표본 없이 맞음");
    CHECK(monitor_clock_next(&c, T0, 0) == 0, "표본 없이 다음 시각이 나옴");
    for (int k = 0; k < 60; k++) {
        struct monitor_clock_sample s = monitor_clock_add(&c, llround(vsync(T0, REAL, k)));
        if (k == 0) CHECK(s.kind == MONITOR_CLOCK_FIRST, "kind %d", s.kind);
        else CHECK(s.kind == MONITOR_CLOCK_OK && s.steps == 1, "k %d kind %d steps %lld", k, s.kind, (long long)s.steps);
        if (k == MONITOR_CLOCK_LOCK_RUN - 2) CHECK(!monitor_clock_locked(&c), "너무 일찍 맞음");
    }
    CHECK(monitor_clock_locked(&c), "60 표본 뒤에도 안 맞음");
    CHECK(fabs(c.period_ns - REAL) < 500.0, "주기 오차 %.0f ns", c.period_ns - REAL);
    /* 다음 vsync 예측이 참값에서 0.05ms 안 */
    const int64_t now = llround(vsync(T0, REAL, 59)) + 3 * MS;
    const int64_t next = monitor_clock_next(&c, now, 0);
    CHECK(llabs(next - llround(vsync(T0, REAL, 60))) < 50000, "예측 오차 %lld ns", (long long)(next - llround(vsync(T0, REAL, 60))));
}

static void 잔떨림이_있어도_주기와_위상을_따라간다(void) {
    g_test = __func__;
    struct monitor_clock c;
    monitor_clock_init(&c, NOMINAL);
    g_seed = 7;
    double err_sq = 0;
    int n = 0;
    for (int k = 0; k < 1200; k++) {
        struct monitor_clock_sample s = monitor_clock_add(&c, llround(vsync(T0, REAL, k) + noise(100000.0)));
        CHECK(s.kind != MONITOR_CLOCK_MISS && s.kind != MONITOR_CLOCK_RESET, "k %d 에서 빗나감 (kind %d)", k, s.kind);
        if (k >= 600) {
            /* 지금 추정으로 본 다음 vsync 와 참값의 차이 */
            const double truth = vsync(T0, REAL, k + 1);
            const double e = (double)monitor_clock_next(&c, llround(vsync(T0, REAL, k)) + 4 * MS, 0) - truth;
            err_sq += e * e;
            n++;
        }
    }
    const double rms = sqrt(err_sq / n);
    /* 표본 잔떨림 ±0.1ms(rms 0.058ms) 를 걸러 예측은 0.02ms 안 */
    CHECK(rms < 20000.0, "예측 rms %.0f ns", rms);
    CHECK(fabs(c.period_ns - REAL) < 300.0, "주기 오차 %.0f ns", c.period_ns - REAL);
}

static void 끊긴_프레임은_몇_주기_뒤인지_센다(void) {
    g_test = __func__;
    struct monitor_clock c;
    monitor_clock_init(&c, NOMINAL);
    g_seed = 3;
    int64_t k = 0;
    int two = 0, three = 0;
    for (int i = 0; i < 400; i++) {
        const int step = i > 100 && i % 37 == 0 ? 2 : i > 100 && i % 101 == 0 ? 3 : 1;
        k += step;
        struct monitor_clock_sample s = monitor_clock_add(&c, llround(vsync(T0, REAL, k) + noise(50000.0)));
        if (i == 0) continue;
        CHECK(s.kind == MONITOR_CLOCK_OK && s.steps == step, "i %d: kind %d steps %lld (기대 %d)", i, s.kind, (long long)s.steps, step);
        if (s.steps == 2) two++;
        if (s.steps == 3) three++;
    }
    CHECK(two == 8 && three == 3, "2주기 %d, 3주기 %d", two, three);
    CHECK(monitor_clock_locked(&c), "끊김 뒤 안 맞음");
}

static void 같은_표시를_두_번_받으면_한_번만_센다(void) {
    g_test = __func__;
    struct monitor_clock c;
    monitor_clock_init(&c, NOMINAL);
    for (int k = 0; k < 20; k++) monitor_clock_add(&c, llround(vsync(T0, REAL, k)));
    const struct monitor_clock before = c;
    const int64_t t = llround(vsync(T0, REAL, 19));
    CHECK(monitor_clock_add(&c, t).kind == MONITOR_CLOCK_DUP, "같은 시각");
    CHECK(monitor_clock_add(&c, t + 20000).kind == MONITOR_CLOCK_DUP, "같은 vsync 의 조금 뒤");
    CHECK(monitor_clock_add(&c, t - 5 * MS).kind == MONITOR_CLOCK_DUP, "앞선 시각");
    CHECK(c.period_ns == before.period_ns && c.base_ns == before.base_ns && c.run == before.run, "추정이 바뀜");
    CHECK(monitor_clock_add(&c, llround(vsync(T0, REAL, 20))).kind == MONITOR_CLOCK_OK, "다음 vsync 를 못 받음");
}

static void 같은_vsync_안이라도_그_시각에서_떨어진_표본은_겹침이_아니다(void) {
    g_test = __func__;
    /* 11-29 폰 120Hz 실측 (F-24): fence 가 vsync 가 아닌 때에 신호되는데 "한 vsync 에 겹침" 으로 세졌다 */
    struct monitor_clock c;
    monitor_clock_init(&c, NOMINAL);
    for (int k = 0; k < 20; k++) monitor_clock_add(&c, llround(vsync(T0, REAL, k)));
    const struct monitor_clock before = c;
    const int64_t t = llround(vsync(T0, REAL, 19));
    const struct monitor_clock_sample s = monitor_clock_add(&c, t + 5 * MS);
    CHECK(s.kind == MONITOR_CLOCK_MISS && s.steps == 0, "vsync 5ms 뒤: kind %d steps %lld", s.kind, (long long)s.steps);
    CHECK(llabs(s.err_ns - 5 * MS) < 100000, "떨어진 거리 %lld ns", (long long)s.err_ns);
    CHECK(monitor_clock_add(&c, t + 5 * MS + 100000).kind == MONITOR_CLOCK_MISS, "그 조금 뒤");
    /* 앞 표본이 이 vsync 를 이미 맞췄다: 추정도, 이어서 빗나간 수도 그대로 */
    CHECK(c.period_ns == before.period_ns && c.base_ns == before.base_ns && c.run == before.run && c.misses == before.misses,
          "추정이 바뀜 (misses %d)", c.misses);
    for (int k = 20; k < 40; k++) {
        CHECK(monitor_clock_add(&c, llround(vsync(T0, REAL, k))).kind == MONITOR_CLOCK_OK, "k %d", k);
        CHECK(monitor_clock_add(&c, llround(vsync(T0, REAL, k)) + 6 * MS).kind == MONITOR_CLOCK_MISS, "k %d 의 6ms 뒤", k);
    }
    CHECK(monitor_clock_locked(&c), "격자 사이 표본이 섞였다고 시계를 놓침");
}

static void 오래_쉬면_주기는_두고_위상만_새로_맞춘다(void) {
    g_test = __func__;
    struct monitor_clock c;
    monitor_clock_init(&c, NOMINAL);
    for (int k = 0; k < 300; k++) monitor_clock_add(&c, llround(vsync(T0, REAL, k)));
    const double period = c.period_ns;
    /* 60초 쉬고, 격자가 3ms 어긋난 곳에서 다시 (그 사이 정수배는 믿을 수 없다) */
    const double origin = vsync(T0, REAL, 300 + 3600) + 3.0 * MS;
    struct monitor_clock_sample s = monitor_clock_add(&c, llround(origin));
    CHECK(s.kind == MONITOR_CLOCK_REPHASE, "kind %d", s.kind);
    CHECK(monitor_clock_locked(&c) && c.period_ns == period, "쉰 뒤 주기를 버림");
    const int64_t next = monitor_clock_next(&c, llround(origin) + MS, 0);
    CHECK(llabs(next - llround(origin + REAL)) < 20000, "쉰 뒤 예측 오차 %lld ns", (long long)(next - llround(origin + REAL)));
    CHECK(monitor_clock_add(&c, llround(origin + REAL)).kind == MONITOR_CLOCK_OK, "쉰 뒤 다음 표본");
}

static void 격자에_안_맞는_표본은_버리고_계속되면_처음부터_다시(void) {
    g_test = __func__;
    struct monitor_clock c;
    monitor_clock_init(&c, NOMINAL);
    for (int k = 0; k < 100; k++) monitor_clock_add(&c, llround(vsync(T0, REAL, k)));
    const struct monitor_clock before = c;
    /* 하나만 6ms 어긋남: 버리고 추정은 그대로 */
    struct monitor_clock_sample s = monitor_clock_add(&c, llround(vsync(T0, REAL, 100)) + 6 * MS);
    CHECK(s.kind == MONITOR_CLOCK_MISS && llabs(s.err_ns - 6 * MS) < 100000, "kind %d err %lld", s.kind, (long long)s.err_ns);
    CHECK(c.period_ns == before.period_ns && c.base_ns == before.base_ns && monitor_clock_locked(&c), "버린 표본이 추정을 바꿈");
    CHECK(monitor_clock_add(&c, llround(vsync(T0, REAL, 102))).kind == MONITOR_CLOCK_OK, "빗나간 뒤 맞는 표본");
    CHECK(c.misses == 0, "맞으면 빗나간 수를 지움");
    /* 다른 화면으로 바뀜: 격자가 7ms 옮겨 감 → 이어서 빗나가 다시 시작, 그 뒤 새 격자에 맞음 */
    const double origin = vsync(T0, REAL, 103) + 7.0 * MS;
    int reset_at = -1;
    for (int k = 0; k < 40; k++) {
        s = monitor_clock_add(&c, llround(vsync(origin, REAL, k)));
        if (s.kind == MONITOR_CLOCK_RESET && reset_at < 0) {
            reset_at = k;
            CHECK(!monitor_clock_locked(&c), "다시 시작했는데 맞음");
        }
    }
    CHECK(reset_at == MONITOR_CLOCK_MISS_LIMIT - 1, "다시 시작한 곳 %d", reset_at);
    CHECK(monitor_clock_locked(&c), "새 격자에 안 맞음");
    const int64_t next = monitor_clock_next(&c, llround(vsync(origin, REAL, 39)) + MS, 0);
    CHECK(llabs(next - llround(vsync(origin, REAL, 40))) < 50000, "새 격자 예측 오차");
}

static void 격자가_없는_표본으로는_맞지_않는다(void) {
    g_test = __func__;
    struct monitor_clock c;
    monitor_clock_init(&c, NOMINAL);
    g_seed = 11;
    double t = (double)T0;
    int locked = 0, reseeded = 0;
    for (int i = 0; i < 2000; i++) {
        t += 9.0 * MS + fabs(noise(15.0 * MS)); /* 9~24ms 제멋대로 */
        monitor_clock_add(&c, llround(t));
        locked += monitor_clock_locked(&c);
        reseeded += c.seed_ns != NOMINAL;
    }
    /* 우연히 8개가 이어 맞는 일은 거의 없어야 한다 (4개 중 1개꼴로만 격자 근처) */
    CHECK(locked < 100, "제멋대로인 표본 2000개 중 %d 번 맞음", locked);
    /* 화면 모드의 주기를 아는 시계는 짧은 간격이 이어져도 그 주기를 버리지 않는다 (씨앗 다시 잡기는 주기를 모르는 시계만) */
    CHECK(reseeded == 0, "명목 주기를 버린 표본 %d", reseeded);
}

static void 주기를_모르는_시계는_첫_간격으로_정한다(void) {
    g_test = __func__;
    struct monitor_clock c;
    monitor_clock_init(&c, 0);
    const double phone = 8333333.0 * 1.0003; /* 120Hz 에서 조금 느린 폰 */
    for (int k = 0; k < 200; k++) monitor_clock_add(&c, llround(vsync(T0, phone, k)));
    CHECK(monitor_clock_locked(&c), "안 맞음");
    CHECK(fabs(c.period_ns - phone) < 100.0, "주기 오차 %.0f ns", c.period_ns - phone);
    /* 120Hz → 60Hz 로 느려지면 처음에는 두 주기 간격으로 세다가, 그 간격만 이어지면 주기를 두 배로 올린다 (맞은 채로) */
    double origin = vsync(T0, phone, 200);
    struct monitor_clock_sample s = {0};
    int scaled = 0, unlocked = 0;
    for (int k = 0; k < 100; k++) {
        s = monitor_clock_add(&c, llround(vsync(origin, phone * 2, k)));
        if (k == 10) CHECK(s.kind == MONITOR_CLOCK_OK && s.steps == 2, "느려진 직후: steps %lld", (long long)s.steps);
        scaled += s.scaled;
        unlocked += !monitor_clock_locked(&c);
    }
    CHECK(s.kind == MONITOR_CLOCK_OK && s.steps == 1 && fabs(c.period_ns - phone * 2) < 200.0, "느려짐: steps %lld 주기 %.0f", (long long)s.steps, c.period_ns);
    CHECK(scaled == 2 && unlocked == 0, "느려짐: 올린 배수 합 %d, 못 맞춘 표본 %d", scaled, unlocked);
    /* 60Hz 로 잡힌 시계가 120Hz 표본을 받으면 짧은 간격 몇 번 만에 다시 잡는다 */
    monitor_clock_init(&c, 0);
    for (int k = 0; k < 100; k++) monitor_clock_add(&c, llround(vsync(T0, phone * 2, k)));
    CHECK(fabs(c.period_ns - phone * 2) < 200.0, "60Hz 주기 %.0f", c.period_ns);
    origin = vsync(T0, phone * 2, 100);
    for (int k = 0; k < 100; k++) s = monitor_clock_add(&c, llround(vsync(origin, phone, k)));
    CHECK(monitor_clock_locked(&c) && s.steps == 1 && fabs(c.period_ns - phone) < 100.0, "빨라짐: steps %lld 주기 %.0f", (long long)s.steps, c.period_ns);
}

/* 주기를 모르는 시계에 표본을 n 개 넣고(k 번째 vsync 부터 step 씩, 잔떨림 amp_ns) 종류별로 센다 */
struct kinds { int ok, dup, miss, reset, other; };
static struct kinds feed(struct monitor_clock *c, double period, int64_t *k, int step, int n, double amp_ns) {
    struct kinds r = {0};
    for (int i = 0; i < n; i++, *k += step) {
        const struct monitor_clock_sample s = monitor_clock_add(c, llround(vsync(T0, period, *k) + noise(amp_ns)));
        if (s.kind == MONITOR_CLOCK_OK && s.steps == step) r.ok++;
        else if (s.kind == MONITOR_CLOCK_DUP) r.dup++;
        else if (s.kind == MONITOR_CLOCK_MISS) r.miss++;
        else if (s.kind == MONITOR_CLOCK_RESET) r.reset++;
        else r.other++;
    }
    return r;
}

static void 첫_간격이_여러_주기였어도_실제_주기로_다시_잡는다(void) {
    g_test = __func__;
    const double phone = 8333333.0 * 1.0003;
    /* 폰 120Hz 에서 첫 프레임이 끊겨 첫 간격이 2·3·4주기 (3주기 = 25ms: 고치기 전에는 3배 주기에 영영 잠겼다) */
    for (int seed = 2; seed <= 4; seed++) {
        struct monitor_clock c;
        monitor_clock_init(&c, 0);
        g_seed = 13;
        monitor_clock_add(&c, llround(vsync(T0, phone, 0)));
        int64_t k = seed;
        const struct kinds head = feed(&c, phone, &k, 1, 40, 20000.0);
        CHECK(head.reset == 1, "%d배 씨앗: 다시 잡은 수 %d", seed, head.reset);
        CHECK(monitor_clock_locked(&c), "%d배 씨앗: 40 표본 뒤에도 안 맞음", seed);
        const struct kinds tail = feed(&c, phone, &k, 1, 300, 20000.0);
        CHECK(tail.ok == 300, "%d배 씨앗: 그 뒤 300 표본 중 OK %d, DUP %d, MISS %d, RESET %d", seed, tail.ok, tail.dup, tail.miss, tail.reset);
        CHECK(fabs(c.period_ns - phone) < 300.0, "%d배 씨앗: 주기 %.0f (기대 %.0f)", seed, c.period_ns, phone);
    }
    /* 3배 씨앗 뒤에 2주기 간격만 오면 2배 주기로 간다 (정수배는 구분하지 않는다). 1주기 간격이 이어지면 실제 주기로 */
    struct monitor_clock c;
    monitor_clock_init(&c, 0);
    monitor_clock_add(&c, llround(vsync(T0, phone, 0)));
    int64_t k = 3;
    feed(&c, phone, &k, 2, 40, 0.0);
    CHECK(monitor_clock_locked(&c) && fabs(c.period_ns - 2 * phone) < 300.0, "3배 씨앗·2주기 간격: 주기 %.0f", c.period_ns);
    feed(&c, phone, &k, 1, 40, 0.0);
    CHECK(monitor_clock_locked(&c) && fabs(c.period_ns - phone) < 300.0, "그 뒤 1주기 간격: 주기 %.0f", c.period_ns);
}

static void 주기를_모르는_시계도_잔떨림과_격자_밖_표본_하나에_씨앗을_바꾸지_않는다(void) {
    g_test = __func__;
    const double phone = 8333333.0 * 1.0003;
    struct monitor_clock c;
    monitor_clock_init(&c, 0);
    g_seed = 17;
    int64_t k = 0;
    feed(&c, phone, &k, 1, 20, 100000.0);
    /* 잔떨림 ±0.1ms: 간격이 주기의 0.976~1.024 배라 짧은 간격으로 세지 않는다 */
    const struct kinds jitter = feed(&c, phone, &k, 1, 2000, 100000.0);
    CHECK(jitter.ok == 2000, "잔떨림: OK %d, MISS %d, RESET %d", jitter.ok, jitter.miss, jitter.reset);
    /* 격자 밖 표본 하나 (detach 의 깨우기 박자): 앞 vsync 에서 d 뒤. 어느 d 에서도 씨앗은 그대로 */
    for (int d_us = 500; d_us < 8000; d_us += 100) {
        feed(&c, phone, &k, 1, 20, 0.0);
        const double period = c.period_ns;
        const struct monitor_clock_sample stray = monitor_clock_add(&c, llround(vsync(T0, phone, k - 1)) + d_us * 1000LL);
        CHECK(stray.kind != MONITOR_CLOCK_RESET, "d %d us: 격자 밖 표본에 다시 잡음", d_us);
        const struct kinds after = feed(&c, phone, &k, 1, 20, 0.0);
        CHECK(after.reset == 0 && after.miss == 0, "d %d us: 그 뒤 MISS %d, RESET %d", d_us, after.miss, after.reset);
        CHECK(monitor_clock_locked(&c) && fabs(c.period_ns - period) < 2000.0, "d %d us: 주기 %.0f → %.0f", d_us, period, c.period_ns);
    }
}

/* 11-28 실측의 모양: 모니터는 59.951Hz 로 도는데 앱은 모드 목록의 120Hz 를 넘겼다. 간격은 16.68ms, 가끔 33·50ms,
 * 0.5초 쉼(41번째마다), 2.5초 쉼(60번째: 위상만 새로 맞추는 REPHASE). 표본 n 개를 넣는다 (k 는 실제 vsync 번호, *at 은 몇 번째 표본인가) */
static struct kinds feed_real60(struct monitor_clock *c, int64_t *k, int *at, int n, int *scaled) {
    struct kinds r = {0};
    for (int end = *at + n; *at < end; ++*at) {
        const int i = *at;
        const int step = i == 60 ? 150 : i % 41 == 40 ? 30 : i % 29 == 28 ? 2 : i % 53 == 52 ? 3 : 1;
        *k += step;
        const struct monitor_clock_sample s = monitor_clock_add(c, llround(vsync(T0, REAL, *k) + noise(20000.0)));
        if (s.kind == MONITOR_CLOCK_OK) r.ok++;
        else if (s.kind == MONITOR_CLOCK_DUP) r.dup++;
        else if (s.kind == MONITOR_CLOCK_MISS) r.miss++;
        else if (s.kind == MONITOR_CLOCK_RESET) r.reset++;
        else r.other++;
        if (scaled) *scaled += s.scaled;
    }
    return r;
}

static void 모드가_말한_주사율의_절반으로_도는_모니터는_주기를_두_배로_올린다(void) {
    g_test = __func__;
    const int64_t hinted = 8333333LL; /* 120Hz 라고 들었다 */
    struct monitor_clock c;
    monitor_clock_init(&c, hinted);
    g_seed = 23;
    /* 처음 몇 표본: 한 vsync 에 프레임 둘(같은 시각), 반 주기 어긋난 표본 하나(홀수배 간격으로 세진다) */
    monitor_clock_add(&c, llround(vsync(T0, REAL, 0)));
    monitor_clock_add(&c, llround(vsync(T0, REAL, 0)));
    monitor_clock_add(&c, llround(vsync(T0, REAL, 1)));
    monitor_clock_add(&c, llround(vsync(T0, REAL, 1)) + hinted);
    monitor_clock_add(&c, llround(vsync(T0, REAL, 2)));
    int64_t k = 2;
    int scaled = 0, at = 0;
    const struct kinds head = feed_real60(&c, &k, &at, 20, &scaled);
    CHECK(scaled == 0 && fabs(c.period_ns - REAL / 2) < 2000.0 && head.ok == 20, "표본 20개: 아직 모드의 주기 근처여야 한다 (주기 %.0f, 올린 배수 %d)", c.period_ns, scaled);
    const struct kinds rest = feed_real60(&c, &k, &at, 92, &scaled);
    /* 실측에서 첫 10초가 표본 112 였다: 그 안에 올라가 있어야 한다. 올리는 동안에도 맞은 채 (다시 시작 없음) */
    CHECK(scaled == 2 && rest.reset == 0 && rest.miss == 0 && rest.ok == 91 && rest.other == 1, "올린 배수 %d, OK %d, RESET %d, MISS %d, REPHASE %d", scaled, rest.ok, rest.reset, rest.miss, rest.other);
    CHECK(monitor_clock_locked(&c) && fabs(c.period_ns - REAL) < 500.0, "주기 %.0f (기대 %.0f)", c.period_ns, REAL);
    CHECK(c.seed_ns == 2 * hinted, "씨앗 %lld", (long long)c.seed_ns);
    /* 그 뒤로는 16.68ms 가 1주기: 끊긴 프레임이 2x·3x 로 세진다 */
    int one = 0, two = 0, three = 0, more = 0;
    for (int i = 0; i < 300; i++) {
        const int step = i % 29 == 28 ? 2 : i % 53 == 52 ? 3 : 1;
        k += step;
        const struct monitor_clock_sample s = monitor_clock_add(&c, llround(vsync(T0, REAL, k) + noise(20000.0)));
        CHECK(s.kind == MONITOR_CLOCK_OK && s.steps == step && s.scaled == 0, "i %d: kind %d steps %lld (기대 %d)", i, s.kind, (long long)s.steps, step);
        if (s.steps == 1) one++; else if (s.steps == 2) two++; else if (s.steps == 3) three++; else more++;
    }
    CHECK(one == 285 && two == 10 && three == 5 && more == 0, "표시 간격 1x %d · 2x %d · 3x %d · 그 밖 %d", one, two, three, more);
    /* 박자는 실제 vsync 마다 한 번 (120Hz 로 깨지 않는다) */
    int64_t last = 0, now = llround(vsync(T0, REAL, k)) + MS;
    int wrong = 0;
    for (int i = 0; i < 100; i++) {
        const int64_t tick = monitor_clock_next_tick(&c, now, last, 0);
        double ph = fmod((double)tick - (double)T0, REAL);
        if (ph > REAL / 2) ph -= REAL;
        if (fabs(ph) > 100000.0 || (last && llabs(tick - last - llround(REAL)) > 200000)) wrong++;
        last = tick;
        now = tick + 300000;
    }
    CHECK(wrong == 0, "실제 vsync 격자를 벗어났거나 16.68ms 간격이 아닌 박자 %d", wrong);
}

static void 내용이_느린_것은_느린_모니터로_보지_않는다(void) {
    g_test = __func__;
    struct monitor_clock c;
    /* 60Hz 모니터에 30fps 로만 그림: 30Hz 로 올리지 않는다 (올리면 박자가 30Hz 가 돼 내용이 다시 빨라질 수 없다) */
    monitor_clock_init(&c, NOMINAL);
    int64_t k = 0;
    int scaled = 0;
    for (int i = 0; i < 400; i++, k += 2) scaled += monitor_clock_add(&c, llround(vsync(T0, REAL, k))).scaled;
    CHECK(scaled == 0 && c.seed_ns == NOMINAL && fabs(c.period_ns - REAL) < 500.0, "30fps: 올린 배수 %d, 주기 %.0f", scaled, c.period_ns);
    /* 120Hz 라고 들은 60Hz 모니터에 30fps 로만 그림 (간격이 모두 4배): 60Hz 까지만 올린다 */
    monitor_clock_init(&c, 8333333LL);
    struct monitor_clock_sample s = {0};
    for (int i = 0; i < 400; i++, k += 2) {
        s = monitor_clock_add(&c, llround(vsync(T0, REAL, k)));
        scaled += s.scaled;
    }
    CHECK(scaled == 2 && s.steps == 2 && fabs(c.period_ns - REAL) < 500.0, "4배 간격: 올린 배수 %d, steps %lld, 주기 %.0f", scaled, (long long)s.steps, c.period_ns);
    /* 2주기 간격이 31번 이어지다 1주기 간격이 오면(끊김이 몰린 것) 올리지 않는다. 32번이면 올린다 */
    const double fast = REAL / 2;
    for (int burst = 31; burst <= 32; burst++) {
        monitor_clock_init(&c, 8333333LL);
        k = 0;
        scaled = 0;
        for (int i = 0; i < 40; i++, k++) monitor_clock_add(&c, llround(vsync(T0, fast, k)));
        for (int i = 0; i < burst; i++, k += 2) scaled += monitor_clock_add(&c, llround(vsync(T0, fast, k + 1))).scaled;
        k--;
        for (int i = 0; i < 40; i++, k++) scaled += monitor_clock_add(&c, llround(vsync(T0, fast, k + 1))).scaled;
        CHECK(scaled == (burst == 32 ? 2 : 0), "2주기 간격 %d 번: 올린 배수 %d", burst, scaled);
        /* 올렸더라도 1주기 간격이 이어지면 모드의 주기로 돌아와 다시 맞는다 */
        CHECK(monitor_clock_locked(&c) && c.seed_ns == 8333333LL && fabs(c.period_ns - fast) < 500.0, "2주기 간격 %d 번 뒤: 씨앗 %lld, 주기 %.0f", burst, (long long)c.seed_ns, c.period_ns);
    }
}

static void 다음_박자는_지금보다_뒤이고_한_vsync_에_한_번이다(void) {
    g_test = __func__;
    struct monitor_clock c;
    monitor_clock_init(&c, NOMINAL);
    g_seed = 5;
    int64_t k = 0;
    for (; k < 100; k++) monitor_clock_add(&c, llround(vsync(T0, REAL, k) + noise(100000.0)));
    /* 박자 스레드를 흉내: 깨어나면 표본을 넣고(위상이 조금씩 보정됨) 다음 박자를 고른다 */
    for (int offset_us = -6000; offset_us <= 6000; offset_us += 3000) {
        const int64_t offset = offset_us * 1000LL;
        int64_t last = 0, now = llround(vsync(T0, REAL, k)) + MS;
        int short_gap = 0, long_gap = 0, off_grid = 0;
        for (int i = 0; i < 2000; i++, k++) {
            monitor_clock_add(&c, llround(vsync(T0, REAL, k) + noise(100000.0)));
            const int64_t tick = monitor_clock_next_tick(&c, now, last, offset);
            CHECK(tick > now, "박자 %lld 가 지금 %lld 보다 앞", (long long)tick, (long long)now);
            if (last) {
                const int64_t gap = tick - last;
                if (gap < 16 * MS) short_gap++;
                if (gap > 17400000) long_gap++;
            }
            /* 참 vsync + 오프셋에서 0.1ms 안 */
            double ph = fmod((double)(tick - offset) - (double)T0, REAL);
            if (ph > REAL / 2) ph -= REAL;
            if (fabs(ph) > 100000.0) off_grid++;
            last = tick;
            now = tick + 200000 + llround(fabs(noise(300000.0))); /* 0.2~0.5ms 늦게 깨어남 */
        }
        CHECK(short_gap == 0 && long_gap == 0, "오프셋 %d us: 짧은 간격 %d, 긴 간격 %d", offset_us, short_gap, long_gap);
        CHECK(off_grid == 0, "오프셋 %d us: 격자에서 벗어난 박자 %d", offset_us, off_grid);
    }
    /* 한 주기 넘게 늦게 깨어나면 지나간 박자는 건너뛴다 */
    const int64_t late = llround(vsync(T0, REAL, k + 5)) + 2 * MS;
    const int64_t tick = monitor_clock_next_tick(&c, late, llround(vsync(T0, REAL, k)), 0);
    CHECK(tick > late && tick - late < 16 * MS, "늦게 깨어난 뒤 박자 %lld", (long long)(tick - late));
    /* 격자가 뒤로 조금 밀려도 앞 박자와 같은 vsync 에 또 나가지 않는다 */
    const int64_t grid = monitor_clock_next(&c, late, 0);
    CHECK(monitor_clock_next_tick(&c, grid - 3 * MS, grid - 100000, 0) - grid > 16 * MS, "한 vsync 에 박자 두 번");
}

static void 위상과_맥놀이_주기를_낸다(void) {
    g_test = __func__;
    struct monitor_clock monitor, phone, fast, none;
    monitor_clock_init(&monitor, NOMINAL);
    monitor_clock_init(&phone, 0);
    monitor_clock_init(&fast, 0);
    monitor_clock_init(&none, 0);
    CHECK(monitor_clock_phase(&monitor, T0) == -1, "표본 없이 위상");
    for (int k = 0; k < 400; k++) {
        monitor_clock_add(&monitor, llround(vsync(T0, REAL, k)));
        monitor_clock_add(&phone, llround(vsync(T0 + 2 * MS, 16666667.0, k)));
        monitor_clock_add(&fast, llround(vsync(T0, 8333333.0, 2 * k)));
        monitor_clock_add(&fast, llround(vsync(T0, 8333333.0, 2 * k + 1)));
    }
    const int64_t ph = monitor_clock_phase(&monitor, llround(vsync(T0, REAL, 500)) + 5 * MS);
    CHECK(llabs(ph - 5 * MS) < 20000, "위상 %lld", (long long)ph);
    const int64_t before = monitor_clock_phase(&monitor, llround(vsync(T0, REAL, 500)) - 2 * MS);
    CHECK(llabs(before - (llround(REAL) - 2 * MS)) < 20000, "vsync 앞의 위상 %lld", (long long)before);
    /* 59.951 과 60.000: 한 주기(16.68ms) 어긋나는 데 16.68ms / 13.6us ≈ 1224 프레임 ≈ 20.4초 */
    const double beat = (double)monitor_clock_beat_ns(&monitor, &phone) / 1e9;
    CHECK(beat > 19.5 && beat < 21.5, "맥놀이 %.2f s", beat);
    /* 폰이 120Hz 여도 같은 식: 폰 박자 2번이 모니터 한 주기와 13.6us 다르다 → 폰 한 주기(8.33ms) 어긋나는 데 약 10.2초 */
    const double beat2 = (double)monitor_clock_beat_ns(&monitor, &fast) / 1e9;
    CHECK(beat2 > 9.7 && beat2 < 10.8, "120Hz 맥놀이 %.2f s", beat2);
    CHECK(monitor_clock_beat_ns(&monitor, &none) == 0 && monitor_clock_beat_ns(&monitor, &monitor) == 0, "모르는 시계·같은 시계");
    /* 어느 쪽이 빠르든 같은 값 (11-28 실측: 모니터를 8.34ms 로 잡은 채 폰 16.65ms 와 견줘 "맥놀이 0.0 s" 가 나왔다) */
    CHECK(monitor_clock_beat_ns(&fast, &monitor) == monitor_clock_beat_ns(&monitor, &fast), "빠른 쪽에서 본 맥놀이 %.2f s", (double)monitor_clock_beat_ns(&fast, &monitor) / 1e9);
    /* 실측 값: 모니터 16.6804ms, 폰 16.6459ms → 34.5us 씩 어긋나 16.65ms 가 되는 데 약 8초 */
    struct monitor_clock slow_phone;
    monitor_clock_init(&slow_phone, 0);
    for (int k = 0; k < 400; k++) monitor_clock_add(&slow_phone, llround(vsync(T0, 16645900.0, k)));
    const double beat3 = (double)monitor_clock_beat_ns(&monitor, &slow_phone) / 1e9;
    CHECK(beat3 > 7.7 && beat3 < 8.4, "실측 값의 맥놀이 %.2f s", beat3);
}

int main(void) {
    주기가_명목과_달라도_1초_안에_맞춘다();
    잔떨림이_있어도_주기와_위상을_따라간다();
    끊긴_프레임은_몇_주기_뒤인지_센다();
    같은_표시를_두_번_받으면_한_번만_센다();
    같은_vsync_안이라도_그_시각에서_떨어진_표본은_겹침이_아니다();
    오래_쉬면_주기는_두고_위상만_새로_맞춘다();
    격자에_안_맞는_표본은_버리고_계속되면_처음부터_다시();
    격자가_없는_표본으로는_맞지_않는다();
    주기를_모르는_시계는_첫_간격으로_정한다();
    첫_간격이_여러_주기였어도_실제_주기로_다시_잡는다();
    주기를_모르는_시계도_잔떨림과_격자_밖_표본_하나에_씨앗을_바꾸지_않는다();
    모드가_말한_주사율의_절반으로_도는_모니터는_주기를_두_배로_올린다();
    내용이_느린_것은_느린_모니터로_보지_않는다();
    다음_박자는_지금보다_뒤이고_한_vsync_에_한_번이다();
    위상과_맥놀이_주기를_낸다();
    printf("monitor_clock: 확인 %d, 실패 %d\n", g_checks, g_failed);
    return g_failed ? 1 : 0;
}
