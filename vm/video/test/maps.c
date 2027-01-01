/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 데몬이 빌린 메모리를 쥐는 법(tva_target.c): 게스트가 없앤 자원에 또 쓰게 해도 메모리가 렌더러의 한도 밖에 남지 않는지.
 * 렌더러 노릇은 여기서 한다: 없앨 때 봉인을 달고 비운다 (vm/venus/host/host.c 의 pv_res_unref. 그쪽은 bad-guest 의 lent 가 본다)
 */
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#include "tva_target.h"

enum { W = 1280, H = 720, SIZE = (W * H * 3 / 2 + 4095) & ~4095, N = TVA_MAPS + 8 };
static int files[N + 1], asked;

static int share(void *user, uint32_t res_id, uint64_t *size)
{
    (void)user;
    asked++;
    *size = SIZE;
    return fcntl(files[res_id], F_DUPFD_CLOEXEC, 0);
}

static long held(int fd)
{
    struct stat st;
    return fstat(fd, &st) ? -1 : (long)st.st_blocks * 512;
}

static void check(bool ok, const char *what)
{
    if (ok)
        return;
    printf("PT|maps|FAIL|%s\n", what);
    exit(1);
}

int main(void)
{
    static uint8_t pixels[W * H * 3 / 2];
    struct tva_maps maps = { 0 };
    const struct tva_picture pic = { .data = pixels, .size = sizeof(pixels), .at = tva_layout_of_stride(W, H, false), .right = W - 1, .bottom = H - 1 };
    struct tva_target t[N + 1];
    long all = 0;

    memset(pixels, 7, sizeof(pixels));
    tva_share_set(share, NULL);
    for (uint32_t i = 1; i <= N; i++) {
        files[i] = memfd_create("maps", MFD_CLOEXEC | MFD_ALLOW_SEALING);
        check(files[i] >= 0 && !ftruncate(files[i], SIZE) && !fcntl(files[i], F_ADD_SEALS, F_SEAL_SHRINK | F_SEAL_GROW), "memfd");
        t[i] = (struct tva_target){ .res_id = i, .serial = i, .size = SIZE, .width = W, .height = H, .y_stride = W, .uv_offset = W * H, .uv_stride = W };
        check(tva_target_write(&maps, &t[i], &pic) && tva_target_write(&maps, &t[i], &pic), "쓰지 못함");
        check(asked == (int)i, "살아 있는 자원을 쓸 때마다 다시 빌림");
        check(held(files[i]) == SIZE, "쓴 것이 자원에 없음");
    }
    for (uint32_t i = 1; i <= N; i++) {
        check(!fcntl(files[i], F_ADD_SEALS, F_SEAL_SEAL) && !fallocate(files[i], FALLOC_FL_PUNCH_HOLE | FALLOC_FL_KEEP_SIZE, 0, SIZE), "없애지 못함");
        check(!held(files[i]), "없앴는데 메모리가 남음");
    }
    /* 나쁜 게스트: 없앤 자원들에 또 그리라고 한다. 여기서 쥔 files[] 는 같은 자원을 붙여 둔 다른 세션과 같다 */
    for (uint32_t i = 1; i <= N; i++) {
        tva_target_write(&maps, &t[i], &pic);
        check(!held(files[i]), "없앤 자원에 쓴 메모리가 남음");
    }
    for (int i = 0; i < TVA_MAPS; i++)
        all += maps.map[i].ptr ? (long)maps.map[i].size : 0;
    check(!all, "없앤 자원을 계속 붙여 둠");
    tva_maps_close(&maps);
    printf("PT|maps|PASS|없앤 자원 %d개에 또 써도 쥔 것이 없음\n", N);
    return 0;
}
