/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 데몬이 빌린 메모리를 쥐는 법(tva_target.c): 게스트가 없앤 자원에 또 쓰게 하거나 되읽는 도중에 없애도 메모리가
 * 렌더러의 한도 밖에 남지 않는지. 되읽기는 진짜 소켓 길로 한다 (termux-va.c 의 READ_MAGIC).
 * 렌더러 노릇은 여기서 한다: 없앨 때 봉인을 달고 비운다 (vm/venus/host/host.c 의 pv_res_unref. 그쪽은 bad-guest 의 lent 가 본다)
 */
#include <arpa/inet.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <unistd.h>

#include "tva_protocol.h"
#include "tva_target.h"

void tva_session_start(int cli, int id);
int tva_library_init(int verbosity);

enum { W = 1280, H = 720, SIZE = (W * H * 3 / 2 + 4095) & ~4095, N = TVA_MAPS + 8 };
/* 되읽을 자원. 소켓의 버퍼(4MB 까지 청한다)에 다 들지 않아야 데몬이 도중에 멈춰 있다 */
enum { LOOK = N + 1, LOOK_SIZE = 32 << 20 };
static int files[LOOK + 1], asked;

static int share(void *user, uint32_t res_id, uint64_t *size)
{
    struct stat st;
    (void)user;
    asked++;
    *size = fstat(files[res_id], &st) ? 0 : (uint64_t)st.st_size;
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

static int make(size_t size)
{
    const int fd = memfd_create("maps", MFD_CLOEXEC | MFD_ALLOW_SEALING);
    check(fd >= 0 && !ftruncate(fd, (off_t)size) && !fcntl(fd, F_ADD_SEALS, F_SEAL_SHRINK | F_SEAL_GROW), "memfd");
    return fd;
}

static void destroy(int fd, size_t size)
{
    check(!fcntl(fd, F_ADD_SEALS, F_SEAL_SEAL) && !fallocate(fd, FALLOC_FL_PUNCH_HOLE | FALLOC_FL_KEEP_SIZE, 0, (off_t)size), "없애지 못함");
    check(!held(fd), "없앴는데 메모리가 남음");
}

/* 되읽어 달라고 하고 답의 머리를 본다 */
static void ask(int s, uint32_t size, uint32_t offset, uint32_t len, bool given)
{
    const uint32_t words[5] = { htonl(READ_MAGIC), htonl(LOOK), htonl(size), htonl(offset), htonl(len) };
    uint32_t head[2];
    check(send(s, words, sizeof(words), 0) == sizeof(words) && recv(s, head, sizeof(head), MSG_WAITALL) == sizeof(head), "되읽기에 답이 없음");
    check(ntohl(head[0]) == !given && ntohl(head[1]) == (given ? len : 0), "되읽기의 답이 틀림");
}

static uint8_t at(size_t i) { return (uint8_t)(1 + i * 2654435761u % 255); }

static void look(void)
{
    static uint8_t in[LOOK_SIZE], out[LOOK_SIZE];
    const size_t half = LOOK_SIZE / 2, from = 4099, some = 3 * 65536 + 7;
    int s[2];

    files[LOOK] = make(LOOK_SIZE);
    for (size_t i = 0; i < LOOK_SIZE; i++)
        in[i] = at(i);
    check(pwrite(files[LOOK], in, LOOK_SIZE, 0) == LOOK_SIZE, "채우지 못함");
    check(!socketpair(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0, s) && !fcntl(s[1], F_SETFL, O_NONBLOCK), "소켓");
    tva_session_start(s[1], 1);
    ask(s[0], SIZE, 0, 16, false);                        /* 게스트가 말한 크기가 틀리면 주지 않는다 */
    ask(s[0], LOOK_SIZE, LOOK_SIZE - 8, 16, false);
    ask(s[0], LOOK_SIZE, from, some, true);
    check(recv(s[0], out, some, MSG_WAITALL) == (ssize_t)some && !memcmp(out, in + from, some), "되읽은 것이 다름");
    ask(s[0], LOOK_SIZE, 0, LOOK_SIZE, true);
    check(recv(s[0], out, 4096, MSG_WAITALL) == 4096 && !memcmp(out, in, 4096), "되읽은 것이 다름");
    destroy(files[LOOK], LOOK_SIZE);
    check(recv(s[0], out, half, MSG_WAITALL) == (ssize_t)half, "되읽기가 끊김");
    check(!held(files[LOOK]), "되읽는 도중에 없앤 자원의 메모리가 다시 잡힘");
    check(recv(s[0], out, LOOK_SIZE - 4096 - half, MSG_WAITALL) == (ssize_t)(LOOK_SIZE - 4096 - half), "되읽기가 끊김");
    check(!held(files[LOOK]), "되읽은 뒤 없앤 자원의 메모리가 남음");
    close(s[0]);
}

int main(void)
{
    static uint8_t pixels[W * H * 3 / 2];
    struct tva_maps maps = { 0 };
    const struct tva_picture pic = { .data = pixels, .size = sizeof(pixels), .at = tva_layout_of_stride(W, H, false), .right = W - 1, .bottom = H - 1 };
    struct tva_target t[N + 1];
    long all = 0;

    alarm(60);
    memset(pixels, 7, sizeof(pixels));
    tva_library_init(0);
    tva_share_set(share, NULL);
    for (uint32_t i = 1; i <= N; i++) {
        files[i] = make(SIZE);
        t[i] = (struct tva_target){ .res_id = i, .serial = i, .size = SIZE, .width = W, .height = H, .y_stride = W, .uv_offset = W * H, .uv_stride = W };
        check(tva_target_write(&maps, &t[i], &pic) && tva_target_write(&maps, &t[i], &pic), "쓰지 못함");
        check(asked == (int)i, "살아 있는 자원을 쓸 때마다 다시 빌림");
        check(held(files[i]) == SIZE, "쓴 것이 자원에 없음");
    }
    for (uint32_t i = 1; i <= N; i++)
        destroy(files[i], SIZE);
    /* 나쁜 게스트: 없앤 자원들에 또 그리라고 한다. 여기서 쥔 files[] 는 같은 자원을 붙여 둔 다른 세션과 같다 */
    for (uint32_t i = 1; i <= N; i++) {
        tva_target_write(&maps, &t[i], &pic);
        check(!held(files[i]), "없앤 자원에 쓴 메모리가 남음");
    }
    for (int i = 0; i < TVA_MAPS; i++)
        all += maps.map[i].ptr ? (long)maps.map[i].size : 0;
    check(!all, "없앤 자원을 계속 붙여 둠");
    tva_maps_close(&maps);
    look();
    printf("PT|maps|PASS|없앤 자원 %d개에 또 써도, 되읽는 도중에 없애도 쥔 것이 없음\n", N);
    return 0;
}
