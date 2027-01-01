/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * vtest - 폰의 영상 칩이 푼 그림을 나르는 길마다 한 장에 얼마가 드는지 잰다 (셸에서 돈다, 앱도 가상 머신도 필요 없다).
 *   vtest <영상 파일> <길> [fps] [초] [그림 파일]   그림 파일은 쓴 것의 30번째 장 (NV12, 빈틈 없이): 서버에서 CPU 해독과 견준다
 *   vtest cpu <초>      폰 전체가 쓴 CPU 와, 많이 쓴 프로세스 (앱과 가상 머신도 든다)
 * 길: none    그림을 읽지 않고 돌려준다 (칩과 안드로이드만의 몫)
 *     copy    바이트 버퍼에서 memfd 로 한 번 쓴다 (고른 길)
 *     color   copy 에 더해 BT.709 를 BT.601 로 바꾸며 쓴다. 크롬이 들여온 그림을 늘 601 로 읽어, 보통의 HD 영상은 모두 이 길이다
 *     gpu     AImageReader(GPU 만)로 받고 읽지 않는다 (복사를 GPU 에 맡길 때의 바닥값: 여기에 GPU 의 복사가 더 든다)
 * fps 0 은 되는 대로 빨리. CPU 는 이 프로그램, 폰 전체(/proc/stat), 해독 서비스들을 따로 낸다.
 */
#include <dlfcn.h>
#include <errno.h>
#include <dirent.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <time.h>
#include <unistd.h>

#include <android/hardware_buffer.h>
#include <media/NdkImageReader.h>
#include <media/NdkMediaCodec.h>
#include <media/NdkMediaExtractor.h>

#include "tva_protocol.h"
#include "tva_target.h"

static int64_t now_us(clockid_t c)
{
    struct timespec t;
    clock_gettime(c, &t);
    return t.tv_sec * 1000000ll + t.tv_nsec / 1000;
}

/* ---- 자원 흉내: 번호마다 memfd 하나 ---- */
static int pool[32];
static uint64_t pool_size;

static int lend(void *user, uint32_t id, uint64_t *size)
{
    (void)user;
    *size = pool_size;
    return id && id <= 32 ? fcntl(pool[id - 1], F_DUPFD_CLOEXEC, 0) : -1;
}

/* ---- CPU ---- */
enum { PROCS = 2048 };
struct cpu { double all; double idle; struct { int pid; char name[48]; double t; } p[PROCS]; int n; };

/* 폰 전체와, 이름에 media·codec 이 든 프로세스. 셸은 남의 프로세스를 못 볼 수도 있다 */
static void cpu_now(struct cpu *c, bool every)
{
    const double hz = sysconf(_SC_CLK_TCK);
    unsigned long long v[8] = { 0 };
    FILE *f = fopen("/proc/stat", "r");
    memset(c, 0, sizeof(*c));
    if (f) {
        if (fscanf(f, "cpu %llu %llu %llu %llu %llu %llu %llu %llu", &v[0], &v[1], &v[2], &v[3], &v[4], &v[5], &v[6], &v[7]) == 8) {
            c->all = (v[0] + v[1] + v[2] + v[5] + v[6]) / hz;
            c->idle = (v[3] + v[4]) / hz;
        }
        fclose(f);
    }
    DIR *d = opendir("/proc");
    for (struct dirent *e; d && (e = readdir(d)) && c->n < PROCS;) {
        char path[64], text[512];
        const int pid = atoi(e->d_name);
        if (pid <= 0)
            continue;
        snprintf(path, sizeof(path), "/proc/%d/stat", pid);
        if (!(f = fopen(path, "r")))
            continue;
        const size_t got = fread(text, 1, sizeof(text) - 1, f);
        fclose(f);
        text[got] = 0;
        char *open = strchr(text, '('), *close = strrchr(text, ')');
        unsigned long long ut, st;
        if (!open || !close || sscanf(close + 2, "%*c %*d %*d %*d %*d %*d %*u %*u %*u %*u %*u %llu %llu", &ut, &st) != 2)
            continue;
        *close = 0;
        if (!every && !strstr(open, "media") && !strstr(open, "codec") && !strstr(open, "c2") && !strstr(open, "Codec"))
            continue;
        c->p[c->n].pid = pid;
        snprintf(c->p[c->n].name, sizeof(c->p[c->n].name), "%s", open + 1);
        /* 앱은 comm 이 잘려 있다: 명령 줄의 첫 낱말이 온전한 이름이다 */
        snprintf(path, sizeof(path), "/proc/%d/cmdline", pid);
        if (every && (f = fopen(path, "r"))) {
            char full[256] = { 0 };
            if (fread(full, 1, sizeof(full) - 1, f) > 0 && full[0]) {
                const size_t n = strlen(full);
                snprintf(c->p[c->n].name, sizeof(c->p[c->n].name), "%s", n < sizeof(c->p[c->n].name) ? full : full + n - sizeof(c->p[c->n].name) + 1);
            }
            fclose(f);
        }
        c->p[c->n++].t = (ut + st) / hz;
    }
    if (d)
        closedir(d);
}

/* ---- AImageReader ---- */
static AImageReader *reader;
static int images;
static struct tva_maps maps;
static int64_t write_us, write_cpu_us;
static int written, failed;
static int width, height;

static uint32_t target_flags;

static struct tva_target target_of(int n)
{
    const uint32_t stride = ((uint32_t)width + 255) & ~255u, uv = (stride * (uint32_t)height + 4095) & ~4095u;
    return (struct tva_target){ .res_id = (uint32_t)(n % 16 + 1), .serial = 1, .size = (uint32_t)pool_size, .width = (uint32_t)width,
                                .height = (uint32_t)height, .y_stride = stride, .uv_offset = uv, .uv_stride = stride, .flags = target_flags };
}

static void put(const struct tva_picture *p)
{
    const struct tva_target t = target_of(written + failed);
    const int64_t w = now_us(CLOCK_MONOTONIC), c = now_us(CLOCK_THREAD_CPUTIME_ID);
    const bool ok = tva_target_write(&maps, &t, p);
    write_us += now_us(CLOCK_MONOTONIC) - w;
    write_cpu_us += now_us(CLOCK_THREAD_CPUTIME_ID) - c;
    written += ok;
    failed += !ok;
}

/* 마지막에 쓴 장을 파일로 */
static void dump(const char *path)
{
    const struct tva_target t = target_of(written + failed - 1);
    const uint8_t *from = mmap(NULL, pool_size, PROT_READ, MAP_SHARED, pool[t.res_id - 1], 0);
    FILE *f = fopen(path, "wb");

    for (int y = 0; f && from != MAP_FAILED && y < height; y++)
        fwrite(from + t.y_offset + (size_t)y * t.y_stride, 1, (size_t)width, f);
    for (int y = 0; f && from != MAP_FAILED && y < (height + 1) / 2; y++)
        fwrite(from + t.uv_offset + (size_t)y * t.uv_stride, 1, (size_t)((width + 1) / 2 * 2), f);
    printf("PICTURE %d번째 장 %s\n", written, f && !fclose(f) ? path : "쓰지 못함");
}

/* 버퍼마다의 형식에서 면의 자리를 읽는다. 데몬(termux-va.c 의 learn_layout)과 같은 차례 */
static struct tva_layout layout_of(AMediaFormat *f)
{
    struct tva_layout l;
    void *image = NULL;
    size_t size = 0;
    int32_t stride = width, slice = height, color = 0;

    AMediaFormat_getInt32(f, "stride", &stride);
    AMediaFormat_getInt32(f, "slice-height", &slice);
    AMediaFormat_getInt32(f, "color-format", &color);
    const bool told = AMediaFormat_getBuffer(f, "image-data", &image, &size) && tva_layout_of_image(&l, image, size);
    if (!told)
        l = tva_layout_of_stride(stride, slice, color == 0x13 || color == 0x14);
    printf("LAYOUT y %u u %u v %u, 줄 간격 %d 와 %d, 색 간격 %d (%s), stride %d slice-height %d color-format 0x%x\n", l.y, l.u, l.v, l.y_row, l.c_row, l.c_step,
           told ? "image-data" : "stride 와 slice-height", stride, slice, (unsigned)color);
    return l;
}

static void on_image(void *cookie, AImageReader *r)
{
    (void)cookie;
    AImage *image = NULL;
    if (AImageReader_acquireNextImage(r, &image) != AMEDIA_OK || !image)
        return;
    images++;
    if (images == 1) {
        AHardwareBuffer *b = NULL;
        AHardwareBuffer_Desc d = { 0 };
        if (AImage_getHardwareBuffer(image, &b) == AMEDIA_OK)
            AHardwareBuffer_describe(b, &d);
        printf("IMAGE ahb %ux%u format 0x%x usage 0x%llx stride %u\n", d.width, d.height, d.format, (unsigned long long)d.usage, d.stride);
    }
    AImage_delete(image);
}

static int phone_cpu(double secs)
{
    static struct cpu a, b;
    const int64_t start = now_us(CLOCK_MONOTONIC);

    cpu_now(&a, true);
    usleep((useconds_t)(secs * 1e6));
    cpu_now(&b, true);
    const double wall = (now_us(CLOCK_MONOTONIC) - start) / 1e6;
    printf("PHONE %.1f초 동안 폰 전체 %.2f코어\n", wall, (b.all - a.all) / wall);
    for (int i = 0; i < b.n; i++)
        for (int j = 0; j < a.n; j++)
            if (a.p[j].pid == b.p[i].pid) {
                b.p[i].t -= a.p[j].t;
                break;
            }
    for (int k = 0; k < 14; k++) {
        int top = -1;
        for (int i = 0; i < b.n; i++)
            if (top < 0 || b.p[i].t > b.p[top].t)
                top = i;
        if (top < 0 || b.p[top].t / wall < 0.01)
            break;
        printf("  %.2f코어 %s\n", b.p[top].t / wall, b.p[top].name);
        b.p[top].t = -1;
    }
    return 0;
}

/* 코덱은 다 된 그림을 binder 로 알린다. 앱이 아닌 셸의 프로그램에는 그것을 받을 스레드가 없어 스스로 띄운다 */
static void binder_threads(void)
{
    void *lib = dlopen("libbinder_ndk.so", RTLD_NOW);
    void (*start)(void) = lib ? (void (*)(void))dlsym(lib, "ABinderProcess_startThreadPool") : NULL;

    if (start)
        start();
    else
        printf("WARN binder 스레드를 못 띄움\n");
}

static int usage(void)
{
    fprintf(stderr, "usage: vtest <file> none|copy|color|gpu [fps] [seconds] [picture]\n");
    return 2;
}

int main(int argc, char **argv)
{
    if (argc < 3)
        return usage();
    if (!strcmp(argv[1], "cpu"))
        return phone_cpu(atof(argv[2]));
    binder_threads();
    const char *way = argv[2];
    const double fps = argc > 3 ? atof(argv[3]) : 60;
    const double secs = argc > 4 ? atof(argv[4]) : 10;
    const bool to_reader = !strcmp(way, "gpu"), copy = !strcmp(way, "copy") || !strcmp(way, "color");
    if (!to_reader && !copy && strcmp(way, "none"))
        return usage();
    setvbuf(stdout, NULL, _IOLBF, 0);
    target_flags = strcmp(way, "color") ? 0 : TVA_TARGET_709_601;

    const int fd = open(argv[1], O_RDONLY);
    struct stat st;
    if (fd < 0 || fstat(fd, &st)) {
        perror(argv[1]);
        return 1;
    }
    AMediaExtractor *ex = AMediaExtractor_new();
    if (AMediaExtractor_setDataSourceFd(ex, fd, 0, st.st_size) != AMEDIA_OK) {
        printf("FAIL 영상을 열지 못함\n");
        return 1;
    }
    AMediaFormat *fmt = NULL;
    const char *mime = NULL;
    for (size_t i = 0; i < AMediaExtractor_getTrackCount(ex); i++) {
        fmt = AMediaExtractor_getTrackFormat(ex, i);
        if (AMediaFormat_getString(fmt, "mime", &mime) && !strncmp(mime, "video/", 6)) {
            AMediaExtractor_selectTrack(ex, i);
            break;
        }
        fmt = NULL;
    }
    if (!fmt) {
        printf("FAIL 영상 트랙이 없음\n");
        return 1;
    }
    AMediaFormat_getInt32(fmt, "width", &width);
    AMediaFormat_getInt32(fmt, "height", &height);
    const struct tva_target shape = target_of(0);
    pool_size = (uint64_t)shape.uv_offset + (uint64_t)shape.uv_stride * (uint32_t)((height + 1) / 2);
    pool_size = (pool_size + 4095) & ~4095ull;
    for (int i = 0; i < 16; i++) {
        pool[i] = (int)syscall(__NR_memfd_create, "vtest", 1u);
        if (ftruncate(pool[i], (off_t)pool_size))
            return 1;
    }
    tva_share_set(lend, NULL);

    ANativeWindow *window = NULL;
    if (to_reader) {
        const uint64_t use = !strcmp(way, "image") ? AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN : AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE;
        const int32_t format = !strcmp(way, "image") ? AIMAGE_FORMAT_YUV_420_888 : AIMAGE_FORMAT_PRIVATE;
        if (AImageReader_newWithUsage(width, height, format, use, 4, &reader) != AMEDIA_OK || AImageReader_getWindow(reader, &window) != AMEDIA_OK) {
            printf("FAIL AImageReader\n");
            return 1;
        }
        AImageReader_ImageListener l = { .onImageAvailable = on_image };
        AImageReader_setImageListener(reader, &l);
    } else {
        AMediaFormat_setInt32(fmt, "color-format", 0x7f420888); /* YUV420Flexible */
    }
    AMediaFormat_setInt32(fmt, "priority", 0);
    AMediaFormat_setFloat(fmt, "operating-rate", fps > 0 ? (float)fps : 240.f);
    AMediaCodec *codec = AMediaCodec_createDecoderByType(mime);
    if (!codec || AMediaCodec_configure(codec, fmt, window, NULL, 0) != AMEDIA_OK || AMediaCodec_start(codec) != AMEDIA_OK) {
        printf("FAIL 코덱을 열지 못함: %s\n", mime);
        return 1;
    }
    char *name = NULL;
    AMediaCodec_getName(codec, &name);
    printf("VTEST %s %dx%d %s 길 %s, %s\n", mime, width, height, name ? name : "?", way, fps > 0 ? argv[3] ? argv[3] : "60" : "되는 대로");

    static struct cpu a, b;
    int in = 0, out = 0, formats = 0;
    bool eof = false;
    int32_t l = 0, t = 0, r = width - 1, bo = height - 1;
    struct tva_layout at = { 0 };
    bool learnt = false;
    int64_t latency = 0, sent[256] = { 0 };
    cpu_now(&a, false);
    const int64_t start = now_us(CLOCK_MONOTONIC), own = now_us(CLOCK_PROCESS_CPUTIME_ID);
    while (now_us(CLOCK_MONOTONIC) - start < (int64_t)(secs * 1e6)) {
        const int64_t due = fps > 0 ? start + (int64_t)(in * 1e6 / fps) : 0;
        if (!eof && now_us(CLOCK_MONOTONIC) >= due) {
            const ssize_t i = AMediaCodec_dequeueInputBuffer(codec, 0);
            if (i >= 0) {
                size_t cap;
                uint8_t *buf = AMediaCodec_getInputBuffer(codec, (size_t)i, &cap);
                ssize_t n = AMediaExtractor_readSampleData(ex, buf, cap);
                if (n < 0) { /* 처음으로 */
                    AMediaExtractor_seekTo(ex, 0, AMEDIAEXTRACTOR_SEEK_CLOSEST_SYNC);
                    n = AMediaExtractor_readSampleData(ex, buf, cap);
                }
                if (n < 0) {
                    eof = true;
                    AMediaCodec_queueInputBuffer(codec, (size_t)i, 0, 0, 0, AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
                } else {
                    sent[in % 256] = now_us(CLOCK_MONOTONIC);
                    AMediaCodec_queueInputBuffer(codec, (size_t)i, 0, (size_t)n, (uint64_t)in * 1000, 0);
                    in++;
                    AMediaExtractor_advance(ex);
                }
            }
        }
        AMediaCodecBufferInfo info;
        /* 다음 것을 넣을 때까지 잔다: 헛되이 깨면 그만큼 CPU 를 쓴 것으로 나온다 */
        const int64_t rest = fps > 0 ? start + (int64_t)(in * 1e6 / fps) - now_us(CLOCK_MONOTONIC) : 0;
        const ssize_t o = AMediaCodec_dequeueOutputBuffer(codec, &info, rest > 2000 ? rest : 2000);
        if (o == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED) {
            AMediaFormat *f = AMediaCodec_getOutputFormat(codec);
            learnt = false;
            AMediaFormat_getRect(f, "crop", &l, &t, &r, &bo);
            printf("FORMAT %d번째 %s\n", ++formats, AMediaFormat_toString(f));
            AMediaFormat_delete(f);
        } else if (o >= 0) {
            size_t size = 0;
            latency += now_us(CLOCK_MONOTONIC) - sent[info.presentationTimeUs / 1000 % 256];
            if (copy) {
                const uint8_t *data = AMediaCodec_getOutputBuffer(codec, (size_t)o, &size);
                if (!learnt) { /* 먼저 알린 형식은 실제 버퍼의 것과 다를 수 있다 */
                    AMediaFormat *f = AMediaCodec_getBufferFormat(codec, (size_t)o);
                    at = layout_of(f);
                    AMediaFormat_delete(f);
                    learnt = true;
                }
                const struct tva_picture p = { .data = data + info.offset, .size = size - (size_t)info.offset, .at = at, .left = l, .top = t, .right = r, .bottom = bo };
                put(&p);
                if (written == 30 && argc > 5)
                    dump(argv[5]);
            }
            AMediaCodec_releaseOutputBuffer(codec, (size_t)o, to_reader);
            out++;
        } else if (o != AMEDIACODEC_INFO_TRY_AGAIN_LATER && o != AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED) {
            printf("FAIL 출력 %zd\n", o);
            break;
        }
    }
    const double wall = (now_us(CLOCK_MONOTONIC) - start) / 1e6, mine = (now_us(CLOCK_PROCESS_CPUTIME_ID) - own) / 1e6;
    cpu_now(&b, false);
    printf("RESULT %s %dx%d %s: 넣음 %d 나옴 %d (%.1ffps) 평균 지연 %.1fms, 장당 CPU: 나 %.2fms, 폰 전체 %.2fms (폰 전체 %.2f코어)\n", mime, width, height, way, in, out,
           out / wall, out ? latency / 1e3 / out : 0, out ? mine * 1e3 / out : 0, out ? (b.all - a.all) * 1e3 / out : 0, (b.all - a.all) / wall);
    if (written + failed)
        printf("WRITE 쓴 장 %d, 못 쓴 장 %d, 한 장 %.2fms (이 실의 CPU %.2fms)\n", written, failed, write_us / 1e3 / (written + failed), write_cpu_us / 1e3 / (written + failed));
    for (int i = 0; i < b.n; i++)
        for (int j = 0; j < a.n; j++)
            if (a.p[j].pid == b.p[i].pid && b.p[i].t - a.p[j].t > 0.02)
                printf("PROC %s 장당 %.2fms\n", b.p[i].name, out ? (b.p[i].t - a.p[j].t) * 1e3 / out : 0);
    AMediaCodec_stop(codec);
    AMediaCodec_delete(codec);
    if (reader)
        AImageReader_delete(reader);
    return 0;
}
