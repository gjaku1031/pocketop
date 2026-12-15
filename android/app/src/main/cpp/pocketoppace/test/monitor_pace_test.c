/* 모니터 박자 시험 (#13): pace 줄에 무엇이 나오는지, 박자 스레드가 넘겨받고 놓는지. 호스트에서: tools/ci/native-test.sh
 * 컴포지터(droiddeck_log, droiddeck_wayland_vsync)와 fence 시각(MONITOR_PACE_TEST)은 가짜를 댄다. 시간은 진짜라
 * 박자 스레드를 보는 확인은 "몇 초 안에 일어난다"로만 쓴다 (CI 가 느려도 빨개지지 않게) */
#define _GNU_SOURCE
#include "../monitor_pace.h"
#include "../pace_record.h"
#include <errno.h>
#include <fcntl.h>
#include <math.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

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
#define REAL 16680300.0 /* 59.951 Hz: QHD 60 의 실제 주기 */
#define PHONE60 16646600.0 /* 폰 60Hz 의 박자 (11-29 실측 16.6455~16.6482 ms) */
#define PHONE120 8323300.0 /* 폰 120Hz 의 박자 (11-29 실측 8.3223~8.3237 ms) */
#define LOG_MSG_MAX 512 /* compositor.c droiddeck_log 의 msg 크기: 넘으면 줄이 잘린다 */
#define LINES_MAX 64
#define FD_MAX 1024

static pthread_mutex_t g_fake_lock = PTHREAD_MUTEX_INITIALIZER;
static char g_lines[LINES_MAX][LOG_MSG_MAX];
static int g_line_n, g_longest;
static int64_t g_fence_time[FD_MAX];  /* 가짜 fence 의 신호 시각: 0 = 아직, -1 = 못 읽음 */
static int64_t g_fence_early[FD_MAX]; /* 합쳐진 fence 흉내: 먼저 신호된 낱개의 시각 (0 = 낱개 하나뿐) */
static int64_t g_ticks[4096];
static int g_tick_n;

void droiddeck_log(const char *tag, const char *fmt, ...) {
    (void)tag;
    char msg[LOG_MSG_MAX];
    va_list ap;
    va_start(ap, fmt);
    const int need = vsnprintf(msg, sizeof(msg), fmt, ap);
    va_end(ap);
    pthread_mutex_lock(&g_fake_lock);
    if (need > g_longest) g_longest = need;
    if (g_line_n < LINES_MAX) memcpy(g_lines[g_line_n++], msg, sizeof(msg));
    pthread_mutex_unlock(&g_fake_lock);
}

void droiddeck_wayland_vsync(int64_t frame_time_ns) {
    pthread_mutex_lock(&g_fake_lock);
    if (g_tick_n < (int)(sizeof(g_ticks) / sizeof(g_ticks[0]))) g_ticks[g_tick_n++] = frame_time_ns;
    pthread_mutex_unlock(&g_fake_lock);
}

int64_t monitor_pace_test_fence_ns(int fd, char why[64]) {
    pthread_mutex_lock(&g_fake_lock);
    const int64_t t = fd >= 0 && fd < FD_MAX ? g_fence_time[fd] : -1;
    pthread_mutex_unlock(&g_fake_lock);
    if (t < 0) snprintf(why, 64, "가짜 fence %d", fd);
    return t;
}

int64_t monitor_pace_test_fence_early_ns(int fd) {
    pthread_mutex_lock(&g_fake_lock);
    const int64_t t = fd >= 0 && fd < FD_MAX ? g_fence_early[fd] : 0;
    pthread_mutex_unlock(&g_fake_lock);
    return t;
}

static int64_t now_ns(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000000000LL + ts.tv_nsec;
}

static void nap_ms(int n) {
    const struct timespec ts = {n / 1000, (n % 1000) * MS};
    nanosleep(&ts, NULL);
}

/* 신호 시각이 t_ns 인 가짜 fence (0 = 아직, -1 = 못 읽음) */
static int fence(int64_t t_ns) {
    const int fd = open("/dev/null", O_RDONLY | O_CLOEXEC);
    if (fd < 0 || fd >= FD_MAX) {
        printf("가짜 fence 를 못 만듦 (fd %d)\n", fd);
        _exit(2);
    }
    pthread_mutex_lock(&g_fake_lock);
    g_fence_time[fd] = t_ns;
    g_fence_early[fd] = 0;
    pthread_mutex_unlock(&g_fake_lock);
    return fd;
}

/* 낱개 둘이 합쳐진 가짜 fence: early_ns 에 하나, t_ns 에 나머지가 신호됐다 */
static int merged_fence(int64_t early_ns, int64_t t_ns) {
    const int fd = fence(t_ns);
    pthread_mutex_lock(&g_fake_lock);
    g_fence_early[fd] = early_ns;
    pthread_mutex_unlock(&g_fake_lock);
    return fd;
}

static int closed(int fd) { return fcntl(fd, F_GETFD) == -1 && errno == EBADF; }

static int tick_count(void) {
    pthread_mutex_lock(&g_fake_lock);
    const int n = g_tick_n;
    pthread_mutex_unlock(&g_fake_lock);
    return n;
}

/* 박자가 want 개 넘게 나갈 때까지 (길어야 limit_ms). 돌려주는 값: 기다린 ms, 못 채우면 -1 */
static int wait_ticks(int want, int limit_ms) {
    const int64_t start = now_ns();
    while (tick_count() < want) {
        if (now_ns() - start > limit_ms * MS) return -1;
        nap_ms(2);
    }
    return (int)((now_ns() - start) / MS);
}

/* 쌓인 로그 줄 가운데 needle 이 든 줄을 line 에 (없으면 빈 글자). 돌려주는 값: 쌓인 줄 수 */
static int peek_line(const char *needle, char line[LOG_MSG_MAX]) {
    pthread_mutex_lock(&g_fake_lock);
    const int n = g_line_n;
    line[0] = 0;
    for (int i = 0; i < n; i++)
        if (needle && strstr(g_lines[i], needle)) memcpy(line, g_lines[i], LOG_MSG_MAX);
    pthread_mutex_unlock(&g_fake_lock);
    return n;
}

/* peek_line 을 하고 쌓인 줄을 비운다 */
static int take_lines(const char *needle, char line[LOG_MSG_MAX]) {
    const int n = peek_line(needle, line);
    pthread_mutex_lock(&g_fake_lock);
    g_line_n = 0;
    pthread_mutex_unlock(&g_fake_lock);
    return n;
}

/* 쌓인 줄을 비우고 10초 통계를 찍게 한 뒤 needle 이 든 줄을 본다. 같은 10초의 다른 줄은 이어서 peek_line 으로 */
static int log_lines(const char *needle, char line[LOG_MSG_MAX]) {
    take_lines(NULL, line);
    monitor_pace_log();
    return peek_line(needle, line);
}

static void 설정_전에는_재지_않고_fence_만_닫는다(void) {
    g_test = __func__;
    char line[LOG_MSG_MAX];
    const int a = fence(now_ns()), b = fence(0);
    monitor_pace_fences(a, b, 0, 0);
    CHECK(closed(a) && closed(b), "넘겨받은 fence 를 안 닫음");
    CHECK(!monitor_pace_driving() && !monitor_pace_tick_only(), "설정 전에 모니터 박자가 돈다");
    CHECK(log_lines(NULL, line) == 0, "설정 전에 pace 줄이 나옴");
}

static void 폰_박자만_있어도_줄을_내고_이어지면_쉰다(void) {
    g_test = __func__;
    char line[LOG_MSG_MAX];
    monitor_pace_set(MONITOR_PACE_OFF, 0, 60000);
    const int64_t t0 = now_ns();
    for (int k = 0; k < 100; k++) monitor_pace_phone_tick(t0 + k * 8333333LL, 1);
    CHECK(!monitor_pace_driving(), "꺼져 있는데 모니터 박자가 돈다");
    CHECK(log_lines("모드 off", line) == 6, "pace 줄 수");
    CHECK(strstr(line, "모니터 박자 0 번") && strstr(line, "폰 박자 100 번") && strstr(line, "fence 가 없다"), "%s", line);
    for (int k = 100; k < 200; k++) monitor_pace_phone_tick(t0 + k * 8333333LL, 1);
    CHECK(log_lines(NULL, line) == 0, "fence 없는 10초가 이어지는데 또 나옴");
    /* fence 가 하나라도 오면(-1 이어도) 다시 낸다: 왜 표본이 없는지가 그 수에 있다 */
    monitor_pace_fences(-1, -1, 0, 0);
    CHECK(log_lines("release fence 받음", line) == 6, "fence 가 온 뒤 pace 줄 수");
    CHECK(strstr(line, "release fence 받음 1 (없음 1, 시각 못 읽음 0, 넘쳐 버림 0)") && strstr(line, "표본 0"), "%s", line);
    /* fence 없는 10초가 다시 시작되면 한 번은 낸다 */
    for (int k = 200; k < 300; k++) monitor_pace_phone_tick(t0 + k * 8333333LL, 1);
    CHECK(log_lines("폰 박자 8.3333 ms (맞음)", line) == 6 && strstr(line, "간격 1x 100"), "폰 박자 줄: %s", line);
    /* 폰 박자도 없으면(Surface 가 없어 컴포지터가 쉼) 아무것도 안 낸다 */
    CHECK(log_lines(NULL, line) == 0, "아무 일도 없는데 pace 줄이 나옴");
}

static void 받은_fence_가_어떻게_됐는지_센다(void) {
    g_test = __func__;
    char line[LOG_MSG_MAX];
    take_lines(NULL, line);
    monitor_pace_fences(-1, -1, 0, 0);
    monitor_pace_fences(-1, -1, 0, 0);
    const int bad = fence(-1);
    monitor_pace_fences(bad, -1, 0, 0);
    CHECK(closed(bad), "못 읽은 fence 를 안 닫음");
    /* 끝내 신호되지 않는 fence 10개: 8개까지 들고 오래된 2개는 버린다 */
    int pending[10];
    for (int i = 0; i < 10; i++) pending[i] = fence(0); /* 먼저 다 만든다: 닫힌 fd 번호가 다음 fence 에 다시 쓰이지 않게 */
    for (int i = 0; i < 10; i++) monitor_pace_fences(pending[i], -1, 0, 0);
    CHECK(closed(pending[0]) && closed(pending[1]) && !closed(pending[2]) && !closed(pending[9]), "넘친 fence 처리");
    take_lines("fence 의 시각을 못 읽음", line);
    CHECK(strstr(line, "release") && strstr(line, "가짜 fence"), "못 읽은 이유 줄: %s", line);
    log_lines("release fence 받음", line);
    CHECK(strstr(line, "release fence 받음 13 (없음 2, 시각 못 읽음 1, 넘쳐 버림 2)") && strstr(line, "표본 0"), "%s", line);
    log_lines(NULL, line);
    monitor_pace_fences(-1, -1, 0, 0);
    log_lines("present fence", line);
    CHECK(strstr(line, "받음 1 (없음 1, 시각 못 읽음 0, 넘쳐 버림 0)"), "수는 10초마다 0 에서: %s", line);
    /* 모니터 모드가 바뀌면 들고 있던 fence 는 닫는다 */
    monitor_pace_set(MONITOR_PACE_OFF, 0, 59940);
    CHECK(closed(pending[2]) && closed(pending[9]), "모드가 바뀌었는데 fence 를 들고 있음");
}

static void 모니터_시계가_맞으면_켰을_때_박자를_넘겨받고_끄면_놓는다(void) {
    g_test = __func__;
    char line[LOG_MSG_MAX];
    monitor_pace_set(MONITOR_PACE_OFF, 0, 60000);
    /* 2.5초 전부터 0.5초 전까지 모니터에 표시된 120 프레임. present fence 는 폰(120Hz) 격자 위 */
    const int64_t base = now_ns() - 2500 * MS;
    for (int k = 0; k < 120; k++) {
        const int release = fence(base + llround(k * REAL)), present = fence(base + 3 * MS + k * 16666666LL);
        monitor_pace_fences(release, present, 0, 0);
        if (k == 119) CHECK(closed(release) && closed(present), "신호된 fence 를 안 닫음");
    }
    log_lines("release fence 받음", line);
    CHECK(strstr(line, "59.95") && strstr(line, "맞음") && strstr(line, "release fence 받음 120 (없음 0, 시각 못 읽음 0, 넘쳐 버림 0)") &&
          strstr(line, "표본 120") && strstr(line, "1x 119 · 2x 0"), "%s", line);
    peek_line("폰 박자는 모니터 표시보다", line);
    CHECK(strstr(line, "맥놀이 모름") && strstr(line, "표시보다 모름 뒤"), "모드가 바뀌어 폰 박자를 처음부터 재는데 옛 값이 남음: %s", line);
    nap_ms(60);
    CHECK(tick_count() == 0 && !monitor_pace_driving(), "꺼져 있는데 모니터 박자가 나감 (%d)", tick_count());

    monitor_pace_set(MONITOR_PACE_ON, 0, 60000);
    CHECK(wait_ticks(6, 3000) >= 0, "켠 뒤 3초 안에 모니터 박자가 6번 안 나감 (%d)", tick_count());
    CHECK(monitor_pace_driving() && monitor_pace_tick_only(), "박자가 나가는데 돌고 있지 않다고 함");
    int off_grid = 0;
    pthread_mutex_lock(&g_fake_lock);
    for (int i = 0; i < g_tick_n; i++) {
        double ph = fmod((double)(g_ticks[i] - base), REAL);
        if (ph > REAL / 2) ph -= REAL;
        if (fabs(ph) > 200000.0) off_grid++;
        if (i > 0 && g_ticks[i] - g_ticks[i - 1] < 16 * MS) off_grid++;
    }
    pthread_mutex_unlock(&g_fake_lock);
    CHECK(off_grid == 0, "모니터 vsync 격자에서 0.2ms 넘게 벗어났거나 한 vsync 에 두 번 나간 박자 %d", off_grid);
    monitor_pace_phone_tick(now_ns(), 0);
    log_lines("모드 on", line);
    CHECK(strstr(line, "넘겨받음 1 번") && strstr(line, "폰 박자 0 번") && !strstr(line, "모니터 박자 0 번"), "%s", line);
    monitor_pace_set(MONITOR_PACE_COMMIT, 0, 60000);
    CHECK(monitor_pace_driving() && !monitor_pace_tick_only(), "commit 은 박자에만 올리지 않는다");

    monitor_pace_set(MONITOR_PACE_OFF, 0, 60000);
    CHECK(!monitor_pace_driving(), "껐는데 돌고 있다고 함");
    nap_ms(60);
    const int after = tick_count();
    nap_ms(100);
    CHECK(tick_count() == after, "끈 뒤에도 모니터 박자가 나감 (%d → %d)", after, tick_count());
}

static void 모드가_120Hz_라도_모니터가_60Hz_로_돌면_박자는_60Hz_다(void) {
    g_test = __func__;
    char line[LOG_MSG_MAX];
    /* 11-28 실측: 앱은 모드 목록의 120Hz 를 넘기는데 모니터는 59.951Hz 로 돈다 (F-01) */
    monitor_pace_set(MONITOR_PACE_OFF, 0, 120000);
    const int64_t base = now_ns() - 2500 * MS;
    for (int k = 0; k < 120; k++) monitor_pace_fences(fence(base + llround(k * REAL)), -1, 0, 0);
    log_lines("release fence 받음", line);
    CHECK(strstr(line, "모니터 표시 16.68") && strstr(line, "맞음, 모드 120 Hz 의 1/2 — 실제는 앞의 값, F-01)"), "%s", line);
    /* 올리기 전 33개는 2x 로, 그 뒤는 1x 로 세진다 */
    CHECK(strstr(line, "표본 120") && strstr(line, "1x 87 · 2x 32 · 3x+ 0"), "%s", line);
    /* 그 2x 는 끊김이 아니다: 주기를 올린 10초는 끊김으로 세지 않는다 */
    peek_line("모니터 기준 끊김", line);
    CHECK(strstr(line, "끊김 모름") && strstr(line, "못 믿음 — 이 10초에 주기를 올림"), "%s", line);
    const int before = tick_count();
    monitor_pace_set(MONITOR_PACE_ON, 0, 120000);
    CHECK(wait_ticks(before + 6, 3000) >= 0, "켠 뒤 3초 안에 모니터 박자가 6번 안 나감 (%d)", tick_count() - before);
    int wrong = 0;
    pthread_mutex_lock(&g_fake_lock);
    for (int i = before; i < g_tick_n; i++) {
        double ph = fmod((double)(g_ticks[i] - base), REAL);
        if (ph > REAL / 2) ph -= REAL;
        if (fabs(ph) > 200000.0) wrong++;
        if (i > before && g_ticks[i] - g_ticks[i - 1] < 16 * MS) wrong++;
    }
    pthread_mutex_unlock(&g_fake_lock);
    CHECK(wrong == 0, "실제 vsync 격자를 벗어났거나 120Hz 로 나간 박자 %d", wrong);
    monitor_pace_set(MONITOR_PACE_OFF, 0, 120000);
}

/* 같은 씨앗이면 같은 수열. 종 모양에 가까운 잔떨림 (고른 수 넷의 합), 표준편차 sigma_ns */
static uint32_t g_seed;
static double jitter(double sigma_ns) {
    double sum = 0;
    for (int i = 0; i < 4; i++) {
        g_seed = g_seed * 1664525u + 1013904223u;
        sum += (double)(g_seed >> 8) / (double)(1u << 24) - 0.5;
    }
    return sum * sigma_ns * 1.7320508; /* 넷의 합의 표준편차는 1/√3 */
}

static void 폰_60Hz_모양이면_모니터_기준_끊김을_세고_믿는다(void) {
    g_test = __func__;
    char line[LOG_MSG_MAX];
    /* 11-29 실측(폰 60Hz, off): release fence 는 모니터 격자(16.6804)에 0.001 ms 로 붙고, 10초에 2x 가 1~4 번 */
    monitor_pace_set(MONITOR_PACE_OFF, 0, 60500); /* 모드를 바꿔 처음부터 */
    monitor_pace_set(MONITOR_PACE_OFF, 0, 60000);
    log_lines(NULL, line);
    const int64_t base = now_ns() - 9000 * MS;
    int k = 0;
    for (int i = 0; i < 400; i++) {
        monitor_pace_phone_tick(base + llround(i * PHONE60), 1);
        /* 100번째·200번째는 한 vsync, 300번째는 두 vsync 를 건너뛴다 (같은 장이 2·2·3 vsync 보임) */
        k += i == 100 || i == 200 ? 2 : i == 300 ? 3 : 1;
        monitor_pace_fences(fence(base + llround(k * REAL)), -1, 0, 0);
    }
    log_lines("모니터 기준 끊김", line);
    CHECK(strstr(line, "모니터 기준 끊김 4 |"), "%s", line);
    /* 마지막 vsync 는 다음 표본이 와야 끝난다: 400 장 가운데 399 */
    CHECK(strstr(line, "0장 4 · 1장 399 · 2장 0 · 3장+ 0 (보통 1장)") && strstr(line, "근거 release fence: 믿을 수 있음"), "%s", line);
    peek_line("격자 없이 센", line);
    CHECK(strstr(line, "신호 시각 400 개") && strstr(line, "한 시각에 1개 399 · 2개 0 · 3개+ 0"), "%s", line);
    CHECK(strstr(line, "8 ms 쯤 0 · 17 ms 쯤 396 · 25 ms 쯤 0 · 33 ms 쯤 2 · 더 긺 1 · 쉼 0") && strstr(line, "신호한 곳 fake 400"), "%s", line);
    /* 쉼 빼고 본 시간 = vsync 403 번 (399 + 건너뛴 4) */
    CHECK(strstr(line, "(쉼 빼고 6.722 s)"), "%s", line);

    /* 한 vsync 에 둘이 풀리면 앞의 것은 화면에 못 나왔다: 건너뛴 장 */
    for (int i = 400; i < 500; i++) {
        monitor_pace_phone_tick(base + llround(i * PHONE60), 1);
        k++;
        monitor_pace_fences(fence(base + llround(k * REAL)), -1, 0, 0);
        if (i == 450) monitor_pace_fences(fence(base + llround(k * REAL)), -1, 0, 0);
    }
    log_lines("모니터 기준 끊김", line);
    CHECK(strstr(line, "모니터 기준 끊김 1 |") && strstr(line, "0장 0 · 1장 99 · 2장 1") &&
          strstr(line, "믿을 수 있음"), "%s", line);
    peek_line("격자 없이 센", line);
    CHECK(strstr(line, "신호 시각 100 개") && strstr(line, "한 시각에 1개 99 · 2개 1"), "%s", line);
}

static void 폰_120Hz_실측_모양이면_끊김_수를_내지_않는다(void) {
    g_test = __func__;
    char line[LOG_MSG_MAX];
    /* 11-29 실측(폰 120Hz, off, F-24): 10초에 fence 1200 개가 둘씩 한 시각에, 그 시각은 모니터 vsync 가 아니라 폰 박자 격자에
     * 0.6 ms 쯤 흔들리며 놓였다. 그때 pace 줄은 `표시 간격 1x 421 · 2x 119 · 3x+ 12, 한 vsync 에 겹침 599` 를 끊김처럼 냈다.
     * 모양: 버퍼는 모니터 vsync 마다 풀리는데 신호 시각은 그 뒤 첫 폰 박자 + 5.3 ms */
    monitor_pace_set(MONITOR_PACE_OFF, 0, 120500);
    monitor_pace_set(MONITOR_PACE_OFF, 0, 120000);
    log_lines(NULL, line);
    const int64_t base = now_ns() - 12000 * MS;
    g_seed = 3;
    int64_t last_vsync = -1;
    double shake = 0;
    for (int n = 0; n < 1200; n++) {
        monitor_pace_phone_tick(base + llround(n * PHONE120), 1);
        const int64_t vsync = (int64_t)floor(n * PHONE120 / REAL) + 1; /* 이 버퍼가 풀리는 모니터 vsync */
        if (vsync != last_vsync) shake = jitter(0.6 * MS);
        last_vsync = vsync;
        const double signal = ceil((double)vsync * REAL / PHONE120) * PHONE120 + 5.3 * MS + shake;
        monitor_pace_fences(fence(base + llround(signal)), -1, 0, 0);
    }
    log_lines("모니터 기준 끊김", line);
    CHECK(strstr(line, "모니터 기준 끊김 모름") && strstr(line, "근거 release fence: 못 믿음 — "), "%s", line);
    CHECK(strstr(line, "위상 오차 0.") || strstr(line, "시계 다시 시작"), "못 믿는 이유: %s", line);
    /* 이유가 넷 넘게 겹친다: 셋만 적고 나머지는 수로 (줄이 droiddeck_log 의 크기를 넘지 않게) */
    int commas = 0;
    for (const char *c = strstr(line, "못 믿음"); c && (c = strstr(c, ", ")); c += 2) commas++;
    CHECK(commas == 2 && strstr(line, " 외 "), "이유 셋 + 나머지 수: %s", line);
    /* 시계 없이 센 수에는 실제 모양이 남는다: 신호 시각은 600 쯤, 거의 다 둘씩 */
    peek_line("격자 없이 센", line);
    unsigned count = 0, one = 0, two = 0, more = 0;
    const char *at = strstr(line, "신호 시각 ");
    CHECK(at && sscanf(at, "신호 시각 %u 개", &count) == 1 && count >= 595 && count <= 605, "%s", line);
    at = strstr(line, "한 시각에 1개 ");
    CHECK(at && sscanf(at, "한 시각에 1개 %u · 2개 %u · 3개+ %u", &one, &two, &more) == 3 && two >= 590 && one + more <= 6, "%s", line);
    /* 모니터 vsync 에 신호되면 없어야 할 반 주기 어긋난 사이(8·25 ms 쯤)가 있다: 폰 박자 격자에 놓였다는 표시 */
    unsigned g8 = 0, g17 = 0, g25 = 0;
    at = strstr(line, "앞 시각과 사이 8 ms 쯤 ");
    CHECK(at && sscanf(at, "앞 시각과 사이 8 ms 쯤 %u · 17 ms 쯤 %u · 25 ms 쯤 %u", &g8, &g17, &g25) == 3 && g17 >= 580 && g8 + g25 >= 2, "%s", line);
}

static void 폰_박자와_같은_격자에_놓인_fence_는_깨끗해도_못_믿는다(void) {
    g_test = __func__;
    char line[LOG_MSG_MAX];
    /* fence 가 기준 화면(폰)의 박자에 신호되면 잔떨림이 없어도 모니터의 표시 시각이 아니다 */
    monitor_pace_set(MONITOR_PACE_OFF, 0, 60500);
    monitor_pace_set(MONITOR_PACE_OFF, 0, 60000);
    log_lines(NULL, line);
    const int64_t base = now_ns() - 9000 * MS;
    for (int i = 0; i < 400; i++) {
        monitor_pace_phone_tick(base + llround(i * PHONE60), 1);
        /* present fence 도 기준 화면(폰)의 박자에 신호된다 (F-24): 주기만으로는 기준 화면이 모니터인 경우와 가를 수 없다 */
        monitor_pace_fences(fence(base + 4 * MS + llround(i * PHONE60)), fence(base + 2 * MS + llround(i * PHONE60)), 0, 0);
    }
    log_lines("모니터 기준 끊김", line);
    CHECK(strstr(line, "끊김 모름") && strstr(line, "못 믿음 — 폰 박자와 같은 격자 (주기 차 0."), "%s", line);
}

static void 기준_화면이_모니터면_같은_격자여도_믿는다(void) {
    g_test = __func__;
    char line[LOG_MSG_MAX];
    /* 기준 화면이 모니터(ADR-0025): 폰 박자·release fence·present fence 가 모두 모니터 vsync(REAL) 격자다 (#342, 12-05 실기:
     * 이 조건에서 468번 내내 "폰 박자와 같은 격자" 로 끊김 모름) */
    monitor_pace_pacesetter(1);
    monitor_pace_set(MONITOR_PACE_OFF, 0, 60500);
    monitor_pace_set(MONITOR_PACE_OFF, 0, 60000);
    log_lines(NULL, line);
    const int64_t base = now_ns() - 9000 * MS;
    for (int i = 0; i < 400; i++) {
        const int64_t v = base + llround(i * REAL);
        monitor_pace_phone_tick(v - 12 * MS, 1);
        if (i == 200) continue; /* 한 vsync 는 새 장 없이 지나간다: 끊김 하나 */
        monitor_pace_fences(fence(v + REAL), fence(v), 0, 0);
    }
    log_lines("모니터 기준 끊김", line);
    monitor_pace_pacesetter(0);
    CHECK(strstr(line, "모니터 기준 끊김 1 ") && !strstr(line, "못 믿음"), "%s", line);
}

/* 모니터 격자(REAL) 위에 한 vsync 한 장씩 400 장 + 폰 60Hz 박자. shape(i, 그 vsync 시각)가 그 장의 release fence 를 넘긴다 */
static void feed_60hz(void (*shape)(int i, int64_t vsync_ns)) {
    char line[LOG_MSG_MAX];
    monitor_pace_set(MONITOR_PACE_OFF, 0, 60500);
    monitor_pace_set(MONITOR_PACE_OFF, 0, 60000);
    log_lines(NULL, line);
    const int64_t base = now_ns() - 9000 * MS;
    for (int i = 0; i < 400; i++) {
        monitor_pace_phone_tick(base + llround(i * PHONE60), 1);
        shape(i, base + llround(i * REAL));
    }
}

static void shape_jitter(int i, int64_t vsync_ns) {
    (void)i;
    monitor_pace_fences(fence(vsync_ns + llround(jitter(0.3 * MS))), -1, 0, 0);
}

static void shape_jump(int i, int64_t vsync_ns) {
    /* 200번째부터 격자가 반 주기 옮겨 간다 (신호 시각이 다른 박자로 넘어감) */
    monitor_pace_fences(fence(vsync_ns + (i >= 200 ? llround(REAL / 2) : 0)), -1, 0, 0);
}

static void shape_stray(int i, int64_t vsync_ns) {
    monitor_pace_fences(fence(vsync_ns), -1, 0, 0);
    /* 열 장에 하나는 vsync 6 ms 뒤에 하나 더 신호된다 */
    if (i % 10 == 5) monitor_pace_fences(fence(vsync_ns + 6 * MS), -1, 0, 0);
}

static void shape_every_other(int i, int64_t vsync_ns) {
    if (i % 2 == 0) monitor_pace_fences(fence(vsync_ns), -1, 0, 0);
}

static void 못_믿는_이유는_하나씩으로도_걸린다(void) {
    g_test = __func__;
    char line[LOG_MSG_MAX];
    g_seed = 11;
    feed_60hz(shape_jitter);
    log_lines("모니터 기준 끊김", line);
    CHECK(strstr(line, "끊김 모름") && strstr(line, "못 믿음 — 위상 오차 0.") && !strstr(line, ", "), "잔떨림 0.3 ms: %s", line);
    feed_60hz(shape_jump);
    log_lines("모니터 기준 끊김", line);
    CHECK(strstr(line, "끊김 모름") && strstr(line, "못 믿음 — 시계 다시 시작 1 번") && !strstr(line, ", "), "격자가 옮겨 감: %s", line);
    feed_60hz(shape_stray);
    log_lines("모니터 기준 끊김", line);
    CHECK(strstr(line, "끊김 모름") && strstr(line, "못 믿음 — 격자 밖 표본 40") && !strstr(line, ", "), "vsync 사이에 신호된 fence: %s", line);
    /* 60Hz 모니터에 30fps: 주기를 올리지 않으니(내용이 느린 것) 간격이 모두 2x 다. 주기를 반으로 잘못 잡은 것과 가를 수 없다 */
    feed_60hz(shape_every_other);
    log_lines("모니터 기준 끊김", line);
    CHECK(strstr(line, "끊김 모름") && strstr(line, "못 믿음 — 1x 간격이 없음") && !strstr(line, ", "), "모든 간격이 2주기: %s", line);
}

static void 폰이_120Hz_여도_fence_가_모니터_격자면_보통_2장으로_센다(void) {
    g_test = __func__;
    char line[LOG_MSG_MAX];
    /* 60Hz 모니터에 120fps: vsync 마다 2장이 풀리는 것이 보통이고(하나는 화면에 못 나옴), 3장이 풀린 vsync 가 고르지 않은 곳 */
    monitor_pace_set(MONITOR_PACE_OFF, 0, 60500);
    monitor_pace_set(MONITOR_PACE_OFF, 0, 60000);
    log_lines(NULL, line);
    const int64_t base = now_ns() - 12000 * MS;
    int three = 0, in_vsync = 0;
    int64_t last_vsync = -1;
    for (int n = 0; n < 1200; n++) {
        monitor_pace_phone_tick(base + llround(n * PHONE120), 1);
        const int64_t vsync = (int64_t)floor(n * PHONE120 / REAL) + 1;
        if (vsync != last_vsync) {
            if (in_vsync == 3) three++;
            in_vsync = 0;
        }
        in_vsync++;
        last_vsync = vsync;
        monitor_pace_fences(fence(base + llround((double)vsync * REAL)), -1, 0, 0);
    }
    CHECK(three >= 2 && three <= 3, "시험 자료: 3장이 풀린 vsync %d", three);
    log_lines("모니터 기준 끊김", line);
    char want[96];
    snprintf(want, sizeof(want), "모니터 기준 끊김 %d | vsync 마다 새 장 0장 0 · 1장 0 · 2장 ", three);
    CHECK(strstr(line, want) && strstr(line, "(보통 2장)") && strstr(line, "믿을 수 있음"), "%s", line);
}

static void 합쳐진_fence_는_낱개_수와_시각_차를_적는다(void) {
    g_test = __func__;
    char line[LOG_MSG_MAX];
    monitor_pace_set(MONITOR_PACE_OFF, 0, 60500);
    monitor_pace_set(MONITOR_PACE_OFF, 0, 60000);
    log_lines(NULL, line);
    const int64_t base = now_ns() - 3000 * MS;
    for (int i = 0; i < 60; i++) {
        const int64_t t = base + llround(i * REAL);
        monitor_pace_fences(i % 2 ? merged_fence(t - 5 * MS, t) : fence(t), -1, 0, 0);
    }
    log_lines("격자 없이 센", line);
    CHECK(strstr(line, "신호한 곳 fake 60, 합쳐진 fence 30 (낱개 사이 최대 5.00 ms)"), "%s", line);
}

/* path 의 내용을 text 에 (길어야 size-1). 돌려주는 값: 줄 수, 못 열면 -1 */
static int read_file(const char *path, char *text, size_t size) {
    FILE *f = fopen(path, "r");
    if (!f) return -1;
    const size_t n = fread(text, 1, size - 1, f);
    fclose(f);
    text[n] = 0;
    int lines = 0;
    for (size_t i = 0; i < n; i++) lines += text[i] == '\n';
    return lines;
}

static void 원시_기록은_박자와_fence_낱개를_파일로_쓴다(void) {
    g_test = __func__;
    char line[LOG_MSG_MAX], path[64] = "/tmp/pace-raw-test-XXXXXX";
    static char text[16384];
    const int tmp = mkstemp(path);
    CHECK(tmp >= 0, "임시 파일");
    if (tmp >= 0) close(tmp);
    monitor_pace_set(MONITOR_PACE_OFF, 0, 60500);
    monitor_pace_set(MONITOR_PACE_OFF, 0, 60000);
    CHECK(!pace_record_on() && pace_record_stop() == -1, "시작 전인데 기록 중");
    CHECK(pace_record_start(60, 0, path) == 0, "기록을 시작하지 못함");
    CHECK(pace_record_start(60, 0, path) == -1, "기록 중인데 또 시작함");
    for (int i = 0; i < 1000 && !pace_record_on(); i++) nap_ms(2);
    CHECK(pace_record_on(), "2초 안에 기록이 시작되지 않음");

    const int64_t base = now_ns() - 1000 * MS;
    monitor_pace_phone_tick(base, 1);
    monitor_pace_fences(fence(base + 2 * MS), fence(base + 1 * MS), base - 3 * MS, 0);  /* 트랜잭션 a */
    monitor_pace_fences(merged_fence(base + 10 * MS, base + 18 * MS), -1, 0, 0);        /* b: 합쳐진 release, present 없음 */
    monitor_pace_fences(fence(-1), -1, 0, 0);                                           /* c: 못 읽는 release */
    monitor_pace_phone_tick(base + 8 * MS, 0);
    const int count = pace_record_stop();
    /* 폰 박자 2 + 트랜잭션 3 + release 낱개 3 (a 하나, b 둘) + present 1 + 못 읽은 것 1 */
    CHECK(count == 10, "쓴 사건 %d", count);
    CHECK(!pace_record_on(), "끝냈는데 기록 중");
    const int lines = read_file(path, text, sizeof(text));
    CHECK(lines == count + 12, "줄 수 %d (머리말 12 + 사건 %d)", lines, count);
    CHECK(strstr(text, "\n# I 포인터 이동") && strstr(text, "\n# G 게스트의") && strstr(text, "\n# S 화면을"), "내용 길의 열 설명이 없음: %.900s", text);
    CHECK(strstr(text, "# pocketop pace raw v1") && strstr(text, " events 10 overflow 0 skipped 0\n"), "머리말: %.200s", text);
    char want[160];
    snprintf(want, sizeof(want), "T\t0\t%lld\t", (long long)base);
    CHECK(strstr(text, want) != NULL, "폰 박자 줄 없음: %s", want);
    snprintf(want, sizeof(want), "\t%lld\t3\t-\n", (long long)(base - 3 * MS));
    CHECK(strstr(text, want) != NULL, "트랜잭션 끝 줄(집은 시각, fence 둘 다 있음) 없음: %s", want);
    /* 트랜잭션 번호는 이 시험 앞의 것에 이어지니 줄의 나머지로 찾는다 */
    snprintf(want, sizeof(want), "\t%lld\t", (long long)(base + 2 * MS));
    const char *r = strstr(text, want);
    CHECK(r && strstr(r, "\t1\tfake/fd"), "release fence 줄: %.80s", r ? r : "(없음)");
    snprintf(want, sizeof(want), "\t%lld\t", (long long)(base + 10 * MS));
    r = strstr(text, want);
    CHECK(r && strstr(r, "\t2\tfake-early/fd") && strstr(r, "\t18\tfake/fd"), "합쳐진 fence 의 낱개 두 줄: %.160s", r ? r : "(없음)");
    CHECK(strstr(text, "\nP\t") && strstr(text, "\nX\t") && strstr(text, "\t0\t0\t1\t-\n"), "present·못 읽은 fence 줄");
    take_lines("원시 기록 끝", line);
    CHECK(strstr(line, "사건 10 개") && strstr(line, path), "끝 줄: %s", line);
    /* 끝난 뒤에는 넣어도 버린다, 다시 시작할 수 있다 */
    monitor_pace_phone_tick(base + 16 * MS, 1);
    CHECK(pace_record_start(1, 30, path) == 0, "다시 예약 (30초 뒤 시작)");
    nap_ms(50);
    CHECK(!pace_record_on(), "기다리는 동안인데 기록 중");
    CHECK(pace_record_stop() == -1, "시작 전에 그만두면 파일을 쓰지 않는다");
    CHECK(read_file(path, text, sizeof(text)) == lines, "그만둔 기록이 파일을 바꿈");
    unlink(path);
}

static void 못_맞춘_동안에는_새_표본이_박자_스레드를_깨운다(void) {
    g_test = __func__;
    /* 모니터 모드가 바뀌어 시계가 처음부터: 박자 스레드는 표본을 기다린다 */
    monitor_pace_set(MONITOR_PACE_ON, 0, 50000);
    nap_ms(50);
    const int before = tick_count();
    CHECK(!monitor_pace_driving(), "시계를 못 맞췄는데 돌고 있다고 함");
    const int64_t base = now_ns() - 400 * MS;
    for (int k = 0; k < 16; k++) monitor_pace_fences(fence(base + k * 20 * MS), -1, 0, 0);
    /* 깨우지 않으면 1초 뒤에야 본다 (IDLE_WAIT_NS) */
    const int waited = wait_ticks(before + 1, 3000);
    CHECK(waited >= 0 && waited < 500, "표본이 들어온 뒤 첫 박자까지 %d ms", waited);
    monitor_pace_set(MONITOR_PACE_OFF, 0, 50000);
}

/* #99, F-80: 집은 때와 표시된 때로 밀린 장을, 보낸 때와 집은 때로 줄에 선 장을 센다 */
static void 밀린_장과_줄에_선_장을_따로_센다(void) {
    g_test = __func__;
    char line[LOG_MSG_MAX];
    const int64_t period = (int64_t)PHONE120;
    /* 장마다 표시까지 몇 박자, 보냄→집음 (짝수 장, 홀수 장) */
    static const struct { int beats; int64_t even, odd; const char *what; } rounds[] = {
        {1, 4 * MS, 4 * MS, "안 밀림, 줄 없음"},
        {2, 4 * MS, 4 * MS, "밀림만"},
        {1, 4 * MS, 4 * MS + (int64_t)PHONE120, "줄만, 절반"},
        {2, 4 * MS, 4 * MS + (int64_t)PHONE120, "둘 다"},
        {1, 0, 0, "보낸 때를 모름"},
    };
    for (int r = 0; r < (int)(sizeof(rounds) / sizeof(rounds[0])); r++) {
        monitor_pace_set(MONITOR_PACE_COMMIT, 0, 120000 + r); /* 주사율이 바뀌면 처음부터 잰다 */
        const int64_t base = now_ns() - 110 * period;
        /* 폰에서처럼 표시 소식은 뒤의 두 장을 보낸 다음에야 온다: 기다리는 fence 가 앞으로 당겨져도 제 시각을 지녀야 한다 */
        int waiting[2] = {-1, -1};
        int64_t shown[2] = {0, 0};
        for (int i = 0; i < 100; i++) {
            const int64_t latch = base + i * period + 480000, wait = i % 2 ? rounds[r].odd : rounds[r].even;
            monitor_pace_phone_tick(base + i * period, 1);
            if (waiting[0] >= 0) {
                pthread_mutex_lock(&g_fake_lock);
                g_fence_time[waiting[0]] = shown[0];
                pthread_mutex_unlock(&g_fake_lock);
            }
            waiting[0] = waiting[1];
            shown[0] = shown[1];
            waiting[1] = fence(0);
            shown[1] = latch + rounds[r].beats * period - 480000;
            monitor_pace_fences(-1, waiting[1], latch, wait ? latch - wait : 0);
        }
        const int lines = log_lines("집음→표시 한 박자", line);
        unsigned one = 0, two = 0, queued = 0;
        const char *at = strstr(line, "한 박자 ");
        CHECK(lines == 7 && at && sscanf(at, "한 박자 %u장 · 두 박자 넘게 %u장 (밀림) · 줄에 선 장 %u", &one, &two, &queued) == 3, "%s: %d줄, %s",
              rounds[r].what, lines, line);
        /* 폰 박자의 시계가 맞은 뒤의 장만 센다 */
        const unsigned seen = one + two, want_queued = rounds[r].odd > period ? seen / 2 : 0;
        CHECK(seen >= 50 && seen <= 100 && (rounds[r].beats == 1 ? two : one) == 0, "%s: %s", rounds[r].what, line);
        CHECK(queued >= want_queued && queued <= want_queued + (want_queued ? 1 : 0), "%s: 줄에 선 장 %u, 바란 것 %u", rounds[r].what, queued, want_queued);
    }
    /* 집은 때를 모르면 잰 것이 없다: 줄이 없다 */
    const int64_t base = now_ns() - 20 * period;
    for (int i = 0; i < 10; i++) monitor_pace_fences(-1, fence(base + i * period), 0, base);
    CHECK(log_lines(NULL, line) == 6, "잰 것이 없는데 줄이 나옴");
}

int main(void) {
    설정_전에는_재지_않고_fence_만_닫는다();
    폰_박자만_있어도_줄을_내고_이어지면_쉰다();
    받은_fence_가_어떻게_됐는지_센다();
    모니터_시계가_맞으면_켰을_때_박자를_넘겨받고_끄면_놓는다();
    모드가_120Hz_라도_모니터가_60Hz_로_돌면_박자는_60Hz_다();
    폰_60Hz_모양이면_모니터_기준_끊김을_세고_믿는다();
    폰_120Hz_실측_모양이면_끊김_수를_내지_않는다();
    폰_박자와_같은_격자에_놓인_fence_는_깨끗해도_못_믿는다();
    기준_화면이_모니터면_같은_격자여도_믿는다();
    못_믿는_이유는_하나씩으로도_걸린다();
    폰이_120Hz_여도_fence_가_모니터_격자면_보통_2장으로_센다();
    합쳐진_fence_는_낱개_수와_시각_차를_적는다();
    원시_기록은_박자와_fence_낱개를_파일로_쓴다();
    못_맞춘_동안에는_새_표본이_박자_스레드를_깨운다();
    밀린_장과_줄에_선_장을_따로_센다();
    g_test = "줄 길이";
    /* 수가 커져도(%u 스무 개쯤이 몇 자리씩 늘어도) droiddeck_log 에서 잘리지 않을 여유 */
    CHECK(g_longest > 0 && g_longest < LOG_MSG_MAX - 130, "가장 긴 줄 %d 바이트", g_longest);
    printf("monitor_pace: 확인 %d, 실패 %d (가장 긴 줄 %d 바이트)\n", g_checks, g_failed, g_longest);
    return g_failed ? 1 : 0;
}
