/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * vunits - 드라이버가 해독기에 넣는 단위를 그대로 떠 둔 파일을 폰의 해독기에 넣어, 단위마다 그림이 나오는지와 그 그림이 맞는지 본다 (셸에서 돈다).
 *   vunits <해독기 이름 또는 -> <mime> <너비> <높이> <파일>…
 * 파일은 [길이 4바이트][바이트] 의 줄이다 (흉내 해독기의 LAVC_DUMP). <파일>.sum 이 있으면 "단위 합" 을 견주고, 없으면 찍는다: 서버의 dav1d 로 만든다.
 * 입력 자리가 차거나 그림이 1.5초 동안 안 나오면 멎은 것으로 보고 다음 파일로 간다.
 */
#include <dlfcn.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include <media/NdkMediaCodec.h>
#include <media/NdkMediaFormat.h>

#include "tva_protocol.h"
#include "tva_target.h"

enum { MOST = 4096, END = 4 }; /* END: AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM */

static double now(void)
{
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec + t.tv_nsec / 1e9;
}

static uint64_t sum(const uint8_t *d, const struct tva_layout *l, int w, int h)
{
    uint64_t s = 1469598103934665603ull;

    for (int y = 0; y < h; y++)
        for (int x = 0; x < w; x++)
            s = (s ^ d[l->y + (size_t)y * l->y_row + x]) * 1099511628211ull;
    for (int y = 0; y < h / 2; y++)
        for (int x = 0; x < w / 2; x++) {
            s = (s ^ d[l->u + (size_t)y * l->c_row + (size_t)x * l->c_step]) * 1099511628211ull;
            s = (s ^ d[l->v + (size_t)y * l->c_row + (size_t)x * l->c_step]) * 1099511628211ull;
        }
    return s;
}

static struct tva_layout layout_of(AMediaFormat *f, int w, int h)
{
    struct tva_layout l;
    void *image = NULL;
    size_t size = 0;
    int32_t stride = w, slice = h, color = 0;

    AMediaFormat_getInt32(f, "stride", &stride);
    AMediaFormat_getInt32(f, "slice-height", &slice);
    AMediaFormat_getInt32(f, "color-format", &color);
    if (!AMediaFormat_getBuffer(f, "image-data", &image, &size) || !tva_layout_of_image(&l, image, size))
        l = tva_layout_of_stride(stride, slice, color == 0x13 || color == 0x14);
    return l;
}

static void one(const char *decoder, const char *mime, int w, int h, const char *path)
{
    static uint64_t want[MOST];
    static bool has[MOST];
    char more[512];
    FILE *f = fopen(path, "rb"), *s;
    unsigned at;
    unsigned long long value;
    int wanted = 0;

    if (!f) {
        printf("FAIL %s 를 못 엶\n", path);
        return;
    }
    memset(has, 0, sizeof(has));
    snprintf(more, sizeof(more), "%s.sum", path);
    if ((s = fopen(more, "r"))) {
        while (fscanf(s, "%u %llx", &at, &value) == 2)
            if (at < MOST) {
                want[at] = value;
                has[at] = true;
                wanted++;
            }
        fclose(s);
    }
    AMediaCodec *c = strcmp(decoder, "-") ? AMediaCodec_createCodecByName(decoder) : AMediaCodec_createDecoderByType(mime);
    AMediaFormat *m = AMediaFormat_new();
    AMediaFormat_setString(m, "mime", mime);
    AMediaFormat_setInt32(m, "width", w);
    AMediaFormat_setInt32(m, "height", h);
    AMediaFormat_setInt32(m, "color-format", 0x7f420888);
    AMediaFormat_setInt32(m, "priority", 0);
    if (!c || AMediaCodec_configure(c, m, NULL, NULL, 0) != AMEDIA_OK || AMediaCodec_start(c) != AMEDIA_OK) {
        printf("FAIL 해독기를 못 엶\n");
        fclose(f);
        return;
    }
    char *name = NULL;
    AMediaCodec_getName(c, &name);

    int in = 0, out = 0, same = 0, differ = 0, unasked = 0;
    bool eof = false, full = false;
    double last = now();
    uint32_t n = 0;
    bool have = fread(&n, 4, 1, f) == 1;
    while (now() - last < 1.5) {
        if (have) {
            const ssize_t i = AMediaCodec_dequeueInputBuffer(c, 0);
            full = i < 0;
            if (i >= 0) {
                size_t cap;
                uint8_t *buf = AMediaCodec_getInputBuffer(c, (size_t)i, &cap);
                if (n > cap || fread(buf, 1, n, f) != n)
                    break;
                AMediaCodec_queueInputBuffer(c, (size_t)i, 0, n, (uint64_t)in * 1000, 0);
                in++;
                last = now();
                have = in < MOST && fread(&n, 4, 1, f) == 1;
            }
        } else if (!eof) {
            const ssize_t i = AMediaCodec_dequeueInputBuffer(c, 0);
            if (i >= 0) {
                AMediaCodec_queueInputBuffer(c, (size_t)i, 0, 0, 0, END);
                eof = true;
            }
        }
        AMediaCodecBufferInfo info;
        const ssize_t o = AMediaCodec_dequeueOutputBuffer(c, &info, 3000);
        if (o < 0)
            continue;
        last = now();
        if (info.size > 0) {
            size_t size;
            const uint8_t *d = AMediaCodec_getOutputBuffer(c, (size_t)o, &size);
            AMediaFormat *bf = AMediaCodec_getBufferFormat(c, (size_t)o);
            const struct tva_layout l = layout_of(bf, w, h);
            const uint64_t got = sum(d + info.offset, &l, w, h);
            const unsigned unit = (unsigned)(info.presentationTimeUs / 1000);
            AMediaFormat_delete(bf);
            out++;
            if (!wanted)
                printf("%u %llx\n", unit, (unsigned long long)got);
            else if (unit < MOST && has[unit])
                *(got == want[unit] ? &same : &differ) += 1;
            else
                unasked++;
        }
        AMediaCodec_releaseOutputBuffer(c, (size_t)o, false);
        if (info.flags & END)
            break;
    }
    if (wanted)
        printf("%-28s %-26s 단위 %d, 장 %d/%d: 같음 %d 다름 %d 뜻밖 %d%s %s\n", strrchr(path, '/') ? strrchr(path, '/') + 1 : path, name ? name : "?", in, out, wanted, same, differ,
               unasked, have ? full ? ", 입력 자리가 차서 멎음" : ", 가운데서 멎음" : "", same == wanted && !differ && !unasked && !have ? "PASS" : "FAIL");
    fflush(stdout);
    AMediaCodec_stop(c);
    AMediaCodec_delete(c);
    AMediaFormat_delete(m);
    fclose(f);
}

int main(int argc, char **argv)
{
    /* 코덱은 다 된 그림을 binder 로 알린다. 앱이 아닌 셸의 프로그램에는 그것을 받을 스레드가 없다 */
    void *lib = dlopen("libbinder_ndk.so", RTLD_NOW);
    void (*start)(void) = lib ? (void (*)(void))dlsym(lib, "ABinderProcess_startThreadPool") : NULL;

    if (argc < 6) {
        fprintf(stderr, "usage: vunits <decoder|-> <mime> <width> <height> <file>...\n");
        return 2;
    }
    if (start)
        start();
    for (int i = 5; i < argc; i++)
        one(argv[1], argv[2], atoi(argv[3]), atoi(argv[4]), argv[i]);
    return 0;
}
