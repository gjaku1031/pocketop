/* SPDX-License-Identifier: MIT */
#ifndef POCKETOP_SWAP_HOST_H
#define POCKETOP_SWAP_HOST_H
#include <stddef.h>
#include <stdint.h>

/* 폰 램 스왑의 앱 쪽. 도는 동안 남이 __atomic_load_n(relaxed) 로 읽는다 */
struct ps_stats {
    uint64_t reads, writes, discards, sleeps, touched_pages; /* touched_pages 에는 폰의 zram 으로 보낸 것도 든다 */
    uint64_t joined; /* 1 이면 게스트가 인사에 답했다: 그 뒤로는 스왑에 든 것을 잃으면 안 된다 */
    uint64_t full;   /* 0 이 아니면 더 담지 않는다고 게스트에 말해 두었다 (PS_HOLD, PS_REFUSE) */
    uint64_t sent;   /* 폰의 zram 으로 보내 달라고 한 1MB 덩어리의 수 */
    /* 남이 도는 중에 적는다: 메모리를 이만큼(4KB 쪽)까지만 쓴다. 이미 담은 것은 버리지 않는다. 0 이면 하나도 더 받지 않는다. 부르기 전에 적어 둔다 */
    uint64_t limit_pages;
    /* 남이 도는 중에 적는다: 담은 지 이만큼(ms) 지난 것을 폰의 zram 으로 보낸다. 0 이면 보내지 않는다 */
    uint64_t send_after_ms;
};

struct ps_opts {
    int spin_us;      /* 마지막 부탁 뒤 돌면서 지켜보는 시간 */
    int full_wait_ms; /* 더 담지 못할 때 게스트의 쓰기를 모두 합쳐 이만큼까지 세워 두고, 그 뒤로는 돌려보낸다. 이만큼 내리 풀려 있으면 다시 센다 */
    int delay_ns;     /* 시험에서 부탁마다 더 늦추는 시간 */
};

/*
 * 게스트를 맡아 끊길 때까지 돈다. 스레드 하나를 통째로 쓰고, 폰의 zram 으로 보내는 스레드를 하나 더 만든다.
 * fd: 게스트의 vsock PS_PORT 에 이은 것. area: 창 끝의 자리(PS_AREA_MIN 이상). pages: 스왑의 크기(4KB 쪽).
 * 메모리는 게스트가 실제로 쓴 만큼만 잡힌다. 돌려주는 값: NULL 이면 게스트가 끊음, 아니면 까닭.
 */
const char *ps_host_run(int fd, void *area, uint32_t pages, const struct ps_opts *opts, struct ps_stats *stats);
#endif
