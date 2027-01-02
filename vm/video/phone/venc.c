/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * venc - 폰의 영상 칩이 회의의 영상을 만들 수 있는지 잰다 (셸에서 돈다, 앱도 가상 머신도 필요 없다). 설정은 데몬(termux-va)의 인코더와 같다.
 *   venc list                                        형식마다 안드로이드가 여는 인코더
 *   venc <형식> <가로>x<세로> <fps> <kbps> <초> [프로필] [파일]
 *        형식: avc hevc vp9 av1 vp8. fps 0 은 되는 대로 빨리 (이때도 그림 하나의 답을 받고 다음을 준다). 파일: 만든 것 (VP9·AV1 은 머리 없는 이어 붙임)
 *        앞 반은 <kbps>, 뒤 반은 그 셋째 몫. 뒤 반의 가운데에서 키프레임을 한 번 부탁한다
 *   venc gen <가로>x<세로> <장> <파일>                 넣은 그림 그대로 (NV12). 서버에서 PSNR 을 낼 때
 * 어디서든 2초(처음 여는 것은 5초) 넘게 멎으면 그 자리를 적고 3 으로, 전체가 <초>+8 을 넘으면 4 로 끝난다.
 * 볼 것: 그림마다 답이 하나씩 바로 오는가 (없는 장), 한 장의 지연, 두 비트레이트를 지키는가, 부탁한 바로 그 장이 키프레임인가, SPS
 */
#include <dlfcn.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#include <media/NdkMediaCodec.h>

static int64_t now_us(clockid_t c)
{
    struct timespec t;
    clock_gettime(c, &t);
    return t.tv_sec * 1000000ll + t.tv_nsec / 1000;
}

/* 코덱의 안쪽이 멎으면 함수에 준 한도도 듣지 않는다: 따로 지켜보다가 어디였는지 적고 끝낸다 */
static struct { const char *what, *name; int picture; int64_t until, all; } at;

static void step(const char *what, int picture, int64_t us)
{
    at.picture = picture;
    __atomic_store_n(&at.what, what, __ATOMIC_RELAXED);
    __atomic_store_n(&at.until, us ? now_us(CLOCK_MONOTONIC) + us : INT64_MAX, __ATOMIC_RELEASE);
}

static void *watch(void *unused)
{
    (void)unused;
    for (;; usleep(50000)) {
        const int64_t now = now_us(CLOCK_MONOTONIC);
        const bool stuck = now > __atomic_load_n(&at.until, __ATOMIC_ACQUIRE);
        if (!stuck && now <= at.all) continue;
        printf("VENC|%s|FAIL|%s: %d 번째 그림, %s\n", at.name, stuck ? "멎음" : "전체 한도를 넘김", at.picture, __atomic_load_n(&at.what, __ATOMIC_RELAXED));
        fflush(stdout);
        _exit(stuck ? 3 : 4);
    }
}

/* 코덱은 다 된 것을 binder 로 알린다. 앱이 아닌 셸의 프로그램에는 그것을 받을 스레드가 없어 스스로 띄운다 (vtest.c 와 같다) */
static void binder_threads(void)
{
#ifdef __ANDROID__
    void *lib = dlopen("libbinder_ndk.so", RTLD_NOW);
    void (*start)(void) = lib ? (void (*)(void))dlsym(lib, "ABinderProcess_startThreadPool") : NULL;
    if (start) start();
    printf("VENC|binder|%s|받는 스레드\n", start ? "PASS" : "FAIL");
#endif
}

static double phone_cpu(void)
{
    unsigned long long v[7] = { 0 };
    FILE *f = fopen("/proc/stat", "r");
    if (f) {
        if (fscanf(f, "cpu %llu %llu %llu %llu %llu %llu %llu", &v[0], &v[1], &v[2], &v[3], &v[4], &v[5], &v[6]) != 7) v[0] = 0;
        fclose(f);
    }
    return (double)(v[0] + v[1] + v[2] + v[5] + v[6]) / sysconf(_SC_CLK_TCK);
}

/* 회의에 가까운 그림: 손에 든 카메라처럼 조금씩 흔들리는 배경, 그 앞에서 움직이는 머리, 위쪽의 글 같은 무늬.
 * 결은 크기가 다른 무늬를 겹친 것(자연의 사진처럼 거친 것이 세다)이라 인코더가 버릴 것을 골라야 한다. 잡음만이면 어느 인코더나 같은 값이 나온다.
 * 장 번호만으로 정해진다: 서버에서 gen 으로 같은 것을 만들어 견준다 */
static unsigned mix(unsigned x) { x ^= x >> 15; x *= 2246822519u; x ^= x >> 13; x *= 3266489917u; return x ^ x >> 16; }

static int *texture(int w, int h, unsigned seed)        /* 값 x 256, 0~255 */
{
    int *t = calloc((size_t)w * h, sizeof(int));
    for (int cell = 128, force = 128; cell >= 2; cell /= 2, force = force * 5 / 8)
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                const unsigned cx = x / cell, cy = y / cell;
                const int fx = x % cell * 256 / cell, fy = y % cell * 256 / cell;
#define CORNER(a, b) (int)(mix(seed + (cx + (a)) * 7919u + (cy + (b)) * 104729u + (unsigned)cell) & 255)
                const int top = CORNER(0, 0) * (256 - fx) + CORNER(1, 0) * fx, low = CORNER(0, 1) * (256 - fx) + CORNER(1, 1) * fx;
                t[(size_t)y * w + x] += (int)(((int64_t)top * (256 - fy) + (int64_t)low * fy) / 256 * force / 384);
            }
    return t;
}

/* 1/256 점까지의 자리에서 */
static int at_point(const int *t, int w, int x, int y)
{
    const int *p = t + (size_t)(y >> 8) * w + (x >> 8), fx = x & 255, fy = y & 255;
    return (int)((((int64_t)p[0] * (256 - fx) + (int64_t)p[1] * fx) * (256 - fy) + ((int64_t)p[w] * (256 - fx) + (int64_t)p[w + 1] * fx) * fy) >> 24);
}

static int swing(int n, int period, int far)             /* 0 → far → 0, 값 x 256 */
{
    const int at = n % period * 512 / period, up = at < 256 ? at : 512 - at;
    return up * up / 256 * (768 - 2 * up) / 256 * far;
}

static void draw(uint8_t *y, int stride, uint8_t *uv, int w, int h, int n)
{
    static int *back, *head, tw, th;
    if (!back) { tw = w + 80; th = h + 80; back = texture(tw, th, 1); head = texture(tw, th, 99); }
    const int px = swing(n, 40, 24) + 97 * n % 256, py = swing(n + 7, 60, 16), hx = swing(n, 60, w / 8), hy = swing(n, 20, h / 48);
    const int cx = w / 2 + hx / 256, cy = h * 5 / 8 + hy / 256, r = h / 4;
    for (int j = 0; j < h; j++) {
        uint8_t *p = y + (size_t)j * stride;
        for (int i = 0; i < w; i++) {
            const int dx = i - cx, dy = j - cy, in = dx * dx + dy * dy < r * r;
            int v = in ? 90 + at_point(head, tw, (i + w / 8) * 256 - hx, j * 256 + 32 * 256 - hy) / 2 : 20 + at_point(back, tw, i * 256 + px, j * 256 + py) * 3 / 4;
            if (j < h / 6 && mix((i + n / 15 * 8) / 8 * 31u + j / 12 * 977u) % 4 == 0 && j % 12 < 8) v = 225;
            v += (int)(mix((unsigned)(i * 7919 + j * 104729 + n * 1299709)) % 3) - 1;      /* 카메라의 잡음 조금 */
            p[i] = (uint8_t)(v < 16 ? 16 : v > 235 ? 235 : v);
        }
    }
    for (int j = 0; j < h / 2; j++) {
        uint8_t *p = uv + (size_t)j * stride;
        for (int i = 0; i < w / 2; i++) {
            const int dx = 2 * i - cx, dy = 2 * j - cy, in = dx * dx + dy * dy < r * r, c = at_point(back, tw, i * 512 + px, j * 512 + py) / 6;
            p[2 * i] = (uint8_t)(in ? 110 : 108 + c);
            p[2 * i + 1] = (uint8_t)(in ? 150 : 146 - c);
        }
    }
}

static const char *mime_of(const char *f)
{
    return !strcmp(f, "avc") ? "video/avc" : !strcmp(f, "hevc") ? "video/hevc" : !strcmp(f, "vp9") ? "video/x-vnd.on2.vp9" : !strcmp(f, "vp8") ? "video/x-vnd.on2.vp8" : "video/av01";
}

static int by_value(const void *a, const void *b) { return (*(const int *)a > *(const int *)b) - (*(const int *)a < *(const int *)b); }

static void set(AMediaCodec *c, const char *key, int value)
{
    AMediaFormat *f = AMediaFormat_new();
    AMediaFormat_setInt32(f, key, value);
    const int st = AMediaCodec_setParameters(c, f);
    if (st) printf("VENC|param|FAIL|%s=%d 을 받지 않음: %d\n", key, value, st);
    AMediaFormat_delete(f);
}

/* 흉내에는 AMediaFormat_toString 이 없다 */
static const char *describe(AMediaFormat *f)
{
#ifdef __ANDROID__
    return AMediaFormat_toString(f);
#else
    (void)f;
    return "흉내";
#endif
}

static int list(void)
{
    static const char *const all[] = { "avc", "hevc", "vp9", "av1", "vp8" };
    for (int i = 0; i < 5; i++) {
        AMediaCodec *c = AMediaCodec_createEncoderByType(mime_of(all[i]));
        char *name = NULL;
        if (c) AMediaCodec_getName(c, &name);
        printf("VENC|list|INFO|%s %s\n", all[i], name ? name : "없음");
        if (name) AMediaCodec_releaseName(c, name);
        if (c) { AMediaCodec_stop(c); AMediaCodec_delete(c); }
    }
    return 0;
}

int main(int argc, char **argv)
{
    int w, h;

    setvbuf(stdout, NULL, _IOLBF, 0);
    if (argc == 2 && !strcmp(argv[1], "list")) { binder_threads(); return list(); }
    if (argc == 5 && !strcmp(argv[1], "gen") && sscanf(argv[2], "%dx%d", &w, &h) == 2) {
        uint8_t *p = malloc((size_t)w * h * 3 / 2);
        FILE *f = fopen(argv[4], "wb");
        for (int n = 0; f && n < atoi(argv[3]); n++) { draw(p, w, p + (size_t)w * h, w, h, n); fwrite(p, 1, (size_t)w * h * 3 / 2, f); }
        return !f || fclose(f);
    }
    if (argc < 6 || sscanf(argv[2], "%dx%d", &w, &h) != 2) { fprintf(stderr, "venc list | venc avc 1280x720 30 1500 6 [프로필] [파일]\n"); return 2; }
    const int fps = atoi(argv[3]), kbps = atoi(argv[4]), secs = atoi(argv[5]), profile = argc > 6 ? (int)strtol(argv[6], NULL, 0) : 0;
    const int rate = fps ? fps : 30, total = rate * secs, half = total / 2, ask = half + half / 2;
    FILE *out = argc > 7 ? fopen(argv[7], "wb") : NULL;

    pthread_t t;
    at.name = argv[1];
    at.all = now_us(CLOCK_MONOTONIC) + (secs + 8) * 1000000ll;
    step("여는 중", 0, 5000000);
    pthread_create(&t, NULL, watch, NULL);
    binder_threads();
    AMediaCodec *c = AMediaCodec_createEncoderByType(mime_of(argv[1]));
    if (!c) { printf("VENC|%s|FAIL|인코더가 없음\n", argv[1]); return 1; }
    char *name = NULL;
    AMediaCodec_getName(c, &name);
    AMediaFormat *f = AMediaFormat_new();
    AMediaFormat_setString(f, "mime", mime_of(argv[1]));
    AMediaFormat_setInt32(f, "width", w);
    AMediaFormat_setInt32(f, "height", h);
    AMediaFormat_setInt32(f, "bitrate", kbps * 1000);
    AMediaFormat_setInt32(f, "frame-rate", rate);
    AMediaFormat_setInt32(f, "i-frame-interval", 3600);
    AMediaFormat_setInt32(f, "color-format", 21);
    AMediaFormat_setInt32(f, "bitrate-mode", 2);
    AMediaFormat_setInt32(f, "max-bframes", 0);
    AMediaFormat_setInt32(f, "low-latency", 1);
    AMediaFormat_setInt32(f, "allow-frame-drop", 0);
    AMediaFormat_setInt32(f, "latency", 1);
    AMediaFormat_setInt32(f, "priority", 0);
    if (profile) AMediaFormat_setInt32(f, "profile", profile);
    const int64_t open0 = now_us(CLOCK_MONOTONIC);
    int st = AMediaCodec_configure(c, f, NULL, NULL, 1);
    if (!st) st = AMediaCodec_start(c);
    if (st) { printf("VENC|%s|FAIL|%s 열지 못함: %d\n", argv[1], name, st); AMediaCodec_stop(c); AMediaCodec_delete(c); return 1; }
    const int64_t opened = now_us(CLOCK_MONOTONIC) - open0;
    step("그림 그리기", 0, 0);

    /* 그림은 미리 그려 둔다: 그리는 CPU 가 섞이지 않게 */
    enum { DRAWN = 60 };
    const size_t frame = (size_t)w * h * 3 / 2;
    uint8_t *ready = malloc(frame * DRAWN);
    for (int n = 0; n < DRAWN; n++) draw(ready + n * frame, w, ready + n * frame + (size_t)w * h, w, h, n);

    int *took = calloc(total, sizeof(int)), lost = 0, keys = 0, asked = -1, stride = 0, slice = 0, color = 0, done = 0;
    size_t bytes[2] = { 0 }, cap = 0;
    char head[200] = "", where[200] = "";
    const double cpu0 = phone_cpu();
    const int64_t self0 = now_us(CLOCK_PROCESS_CPUTIME_ID), t0 = now_us(CLOCK_MONOTONIC);
    for (int n = 0; n < total; n++) {
        if (fps) {
            const int64_t due = t0 + n * 1000000ll / fps, left = due - now_us(CLOCK_MONOTONIC);
            if (left > 0) usleep((useconds_t)left);
        }
        const int64_t s = now_us(CLOCK_MONOTONIC);
        step("입력 버퍼를 기다림", n, 2000000);
        const ssize_t bi = AMediaCodec_dequeueInputBuffer(c, 1500000);
        if (bi < 0) { printf("VENC|%s|FAIL|%d 번째 그림을 받을 자리가 없음\n", argv[1], n); break; }
        uint8_t *ib = AMediaCodec_getInputBuffer(c, bi, &cap);
        if (!n) {
            AMediaFormat *in = AMediaCodec_getInputFormat(c);
            AMediaFormat_getInt32(in, "stride", &stride);
            AMediaFormat_getInt32(in, "slice-height", &slice);
            AMediaFormat_getInt32(in, "color-format", &color);
            printf("VENC|%s-input|INFO|%s\n", argv[1], describe(in));
            AMediaFormat_delete(in);
            if (stride < w) stride = w;
            if (slice < h) slice = h;
        }
        const size_t uv = (size_t)stride * slice, size = uv + (size_t)stride * (h / 2 - 1) + w;
        if (!ib || size > cap) { printf("VENC|%s|FAIL|입력 버퍼가 작다: %zu, 드는 것 %zu\n", argv[1], cap, size); break; }
        const uint8_t *from = ready + n % DRAWN * frame;
        for (int j = 0; j < h; j++) memcpy(ib + (size_t)j * stride, from + (size_t)j * w, w);
        for (int j = 0; j < h / 2; j++) memcpy(ib + uv + (size_t)j * stride, from + (size_t)(h + j) * w, w);
        step("비트레이트·키프레임 부탁", n, 2000000);
        if (n == half) set(c, "video-bitrate", kbps * 1000 / 3);
        if (n == ask) set(c, "request-sync", 0);
        AMediaCodec_queueInputBuffer(c, bi, 0, size, n * 1000000ll / rate, 0);
        step("만든 것을 기다림", n, 2000000);
        bool broken = false;
        for (bool got = false; !got;) {
            AMediaCodecBufferInfo info;
            const ssize_t oi = AMediaCodec_dequeueOutputBuffer(c, &info, 500000);
            if (oi == AMEDIACODEC_INFO_TRY_AGAIN_LATER) { lost++; break; }
            if (oi == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED || oi == AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED) continue;
            if (oi < 0) { printf("VENC|%s|FAIL|%d 번째 그림에서 코덱의 오류 %zd\n", argv[1], n, oi); broken = true; break; }
            size_t osz;
            const uint8_t *ob = AMediaCodec_getOutputBuffer(c, oi, &osz) + info.offset;
            if (out) fwrite(ob, 1, info.size, out);
            if (!*head || info.flags & 2)
                for (int i = 0, at = 0; i < info.size && i < 48; i++) at += snprintf(head + at, sizeof(head) - at, "%02x", ob[i]);
            if (!(info.flags & 2) && info.size) {
                got = true;
                bytes[n >= half] += info.size;
                if (info.flags & 1) { keys++; snprintf(where + strlen(where), sizeof(where) - strlen(where), " %d", n); if (n == ask) asked = 1; }
            }
            AMediaCodec_releaseOutputBuffer(c, oi, false);
        }
        if (broken) break;
        took[done++] = (int)(now_us(CLOCK_MONOTONIC) - s);
        step("다음 그림을 기다림", n, 0);
        if (lost > 5) { printf("VENC|%s|FAIL|답이 오지 않는 그림이 잇달음 (%d 번째)\n", argv[1], n); break; }
    }
    step("닫는 중", done, 2000000);
    const double wall = (now_us(CLOCK_MONOTONIC) - t0) / 1e6, self = (now_us(CLOCK_PROCESS_CPUTIME_ID) - self0) / 1e6, cpu = phone_cpu() - cpu0;
    const int first = done ? took[0] : 0;
    if (done > 1) qsort(took + 1, done - 1, sizeof(int), by_value);
#define AT(q) (done > 1 ? took[1 + (int)((done - 2) * (q))] / 1000.0 : 0)
    printf("VENC|%s-%dx%d@%d|%s|%s 연 데 %.0fms, 첫 장 %.0fms, 한 장 가운데 %.1f p95 %.1f p99 %.1f 가장 늦은 %.1f ms, 답 없는 그림 %d, %.1f fps\n", argv[1], w, h, fps,
           done == total && !lost && asked == 1 ? "PASS" : "FAIL", name, opened / 1e3, first / 1e3, AT(0.5), AT(0.95), AT(0.99), AT(1), lost, done / wall);
    printf("VENC|%s-rate|INFO|바란 %d 에 %.0f kbps, 바란 %d 에 %.0f kbps, 키프레임 %d 장:%s (부탁한 장 %d)\n", argv[1], kbps, bytes[0] * 8.0 / half * rate / 1000, kbps / 3,
           done > half ? bytes[1] * 8.0 / (done - half) * rate / 1000 : 0, keys, where, ask);
    printf("VENC|%s-cpu|INFO|이 프로그램 %.2f 코어, 폰 전체 %.2f 코어\n", argv[1], self / wall, cpu / wall);
    printf("VENC|%s-head|INFO|%s\n", argv[1], head);
    if (out) fclose(out);
    AMediaCodec_stop(c);
    AMediaCodec_delete(c);
    return 0;
}
