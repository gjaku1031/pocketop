// SPDX-License-Identifier: MIT
/* 폰 램 스왑의 앱 쪽. 앱(JNI)과 리눅스 시험(swap-host)이 같은 것을 쓴다. */
#define _GNU_SOURCE
#include "swap_host.h"

#include <errno.h>
#include <stdbool.h>
#include <poll.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>

#include "pocketop_swap_proto.h"

static uint64_t now_ns(void)
{
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (uint64_t)t.tv_sec * 1000000000u + (uint64_t)t.tv_nsec;
}

/* 쓰는 것은 이 스레드 하나, 읽는 것은 남이다 */
static void count_up(uint64_t *at, uint64_t by) { __atomic_store_n(at, *at + by, __ATOMIC_RELAXED); }

static void relax(void)
{
#if defined(__aarch64__)
    __asm__ volatile("isb");
#elif defined(__x86_64__)
    __asm__ volatile("pause");
#endif
}

/*
 * 스왑의 자리(page)와 내용을 담는 칸(frame)을 따로 센다. 게스트는 버린 자리가 아니라 새 자리에 쓰므로, 자리마다 메모리를
 * 놓고 새로 받으면 쓰기마다 madvise 와 페이지 폴트가 든다. 버린 칸을 조금 쥐고 있다가 다음 쓰기에 주면 둘 다 없다.
 */
#define NONE UINT32_MAX
#define HELLO_MS 10000
#define FULL_LOW (2 * PS_SLOTS) /* 받을 수 있는 것이 이만큼(2MB) 아래면 그만 받는다: 이미 줄에 선 쓰기(PS_SLOTS)는 더 들어온다 */
#define FULL_HIGH (8 * PS_SLOTS) /* 이만큼(8MB) 되면 다시 받는다 */
#define KEEP 8192u /* 비었지만 놓지 않는 칸: 32MB. 게스트가 버린 것을 모아 보내는 사이(10ms)에 쓰는 것보다 넉넉해야 한다 */

#define CHUNK 256u /* 폰의 zram 으로 한 번에 보내는 칸: 1MB */
#ifndef MADV_PAGEOUT
#define MADV_PAGEOUT 21
#endif

struct store {
    char *mem;
    uint32_t *since; /* 1MB 덩어리마다: 지난번 보낸 뒤 처음 만진 때(ms). 0 이면 보낼 것이 없다 */
    uint32_t *frame; /* 자리 → 칸 */
    uint32_t *warm, warms; /* 비었고 메모리가 있는 칸 */
    uint32_t *cold, colds; /* 놓은 칸 */
    uint32_t fresh;        /* 아직 한 번도 안 쓴 첫 칸 */
};

static char *frame_at(const struct store *b, uint32_t f) { return b->mem + (size_t)f * PS_PAGE; }

/*
 * 담은 것을 폰의 zram 으로 보낸다. 게스트의 커널이 식었다고 고른 것이라 곧 다시 볼 일이 적고, 압축되면 폰의 부담이 줄어든다.
 *
 * 내용은 여기서 건드리지 않는다: MADV_PAGEOUT 은 쪽을 내보낼 뿐이고, 그 사이에 부탁을 하는 스레드가 읽거나 쓰거나 놓으면 폰의 커널이
 * 여느 스왑처럼 맞춘다. 그래서 잠그지 않는다. 틀릴 수 있는 것은 since 뿐이고, 그때는 한 덩어리가 다음에 만질 때까지 램에 남을 뿐이다.
 * 때는 마지막이 아니라 처음 만진 것으로 센다: 드문드문 읽히는 덩어리도 때가 되면 나간다.
 */
struct sender {
    struct store *store;
    struct ps_stats *stats;
    uint32_t chunks;
    int quit; /* eventfd */
};

static uint32_t now_ms(uint64_t ns) { return (uint32_t)(ns / 1000000u) | 1u; }

static void touched(struct store *b, uint32_t f, uint64_t ns)
{
    uint32_t *at = &b->since[f / CHUNK];
    if (!__atomic_load_n(at, __ATOMIC_RELAXED)) __atomic_store_n(at, now_ms(ns), __ATOMIC_RELEASE);
}

static void *send_out(void *arg)
{
    struct sender *s = arg;
    struct pollfd quit = { .fd = s->quit, .events = POLLIN };
    int nap_ms = 100;
    while (poll(&quit, 1, nap_ms) == 0) {
        const uint64_t after = __atomic_load_n(&s->stats->send_after_ms, __ATOMIC_RELAXED);
        bool left = false;
        for (uint32_t i = 0; after && i < s->chunks; i++) {
            uint32_t *at = &s->store->since[i];
            const uint32_t since = __atomic_load_n(at, __ATOMIC_ACQUIRE);
            if (!since) continue;
            if ((int32_t)(now_ms(now_ns()) - since) < (int32_t)after) { left = true; continue; }
            __atomic_store_n(at, 0, __ATOMIC_SEQ_CST); /* 먼저 지운다: 보내는 사이에 만진 것은 다음에 다시 보낸다 */
            if (madvise(frame_at(s->store, i * CHUNK), CHUNK * PS_PAGE, MADV_PAGEOUT) && errno == EINVAL) return NULL; /* 이 커널에는 없다 */
            count_up(&s->stats->sent, 1);
            if (poll(&quit, 1, 0)) return NULL;
        }
        nap_ms = left ? 50 : 500;
    }
    return NULL;
}

/* 자리마다 칸이 하나뿐이고 칸의 수가 자리의 수와 같아서 모자랄 수 없다 */
static uint32_t frame_get(struct store *b, uint64_t *resident)
{
    if (b->warms) return b->warm[--b->warms];
    count_up(resident, 1);
    return b->colds ? b->cold[--b->colds] : b->fresh++;
}

static void discard(struct store *b, uint32_t page, uint32_t count, uint64_t *resident)
{
    uint32_t first = NONE, n = 0; /* 놓을 칸이 이어지면 한 번에 */
    for (uint32_t i = page; i < page + count; i++) {
        const uint32_t f = b->frame[i];
        if (f == NONE) continue;
        b->frame[i] = NONE;
        if (b->warms < KEEP) { b->warm[b->warms++] = f; continue; }
        b->cold[b->colds++] = f;
        if (n && f == first + n) { n++; continue; }
        if (n) madvise(frame_at(b, first), (size_t)n * PS_PAGE, MADV_DONTNEED);
        first = f; n = 1;
    }
    if (n) madvise(frame_at(b, first), (size_t)n * PS_PAGE, MADV_DONTNEED);
    count_up(resident, (uint64_t)b->fresh - b->colds - __atomic_load_n(resident, __ATOMIC_RELAXED));
}

/* 게스트의 쓰기를 세워 둔 시간. 잠깐 풀렸다 다시 차면 이어서 센다: 0 부터 세면 남은 메모리가 선 언저리에서 출렁일 때 끝없이 세워 두게 된다 */
struct hold {
    uint64_t turned; /* 마지막으로 차거나 풀린 때 */
    uint64_t spent;  /* 앞서 세워 둔 시간의 합 */
};

/*
 * 메모리를 limit_pages 넘게 새로 쓰지 않도록 게스트에 말한다. 처음에는 기다리게 하고, 기다린 시간이 모두 wait_ms 가 되면 돌려보내게 한다.
 * wait_ms 동안 내리 풀려 있어야 다시 0 부터 센다. 그래서 어느 때를 잘라 봐도 세워 둔 시간은 반을 넘지 않는다(wait_ms 의 두 배를 볼 때).
 */
static void tell_full(struct ps_area *area, const struct store *b, struct ps_stats *stats, int wait_ms, struct hold *h)
{
    const uint64_t limit = __atomic_load_n(&stats->limit_pages, __ATOMIC_RELAXED), wait = (uint64_t)wait_ms * 1000000u;
    const uint64_t room = b->warms + (limit > stats->touched_pages ? limit - stats->touched_pages : 0);
    const uint32_t was = (uint32_t)stats->full, closed = !limit || room < (was ? FULL_HIGH : FULL_LOW);
    if (!closed && !was) return;
    const uint64_t now = now_ns();
    if (!was) {
        if (now - h->turned >= wait) h->spent = 0;
        h->turned = now;
    } else if (!closed) {
        if (was == PS_HOLD) h->spent += now - h->turned;
        h->turned = now;
    }
    const uint32_t full = !closed ? 0 : was == PS_REFUSE || h->spent + now - h->turned >= wait ? PS_REFUSE : PS_HOLD;
    if (full == was) return;
    if (full == PS_REFUSE) h->spent = wait;
    __atomic_store_n(&stats->full, full, __ATOMIC_RELAXED);
    __atomic_store_n(&area->host_full, full, __ATOMIC_RELEASE);
}

const char *ps_host_run(int fd, void *map, uint32_t pages, const struct ps_opts *opts, struct ps_stats *stats)
{
    struct ps_area *area = map;
    /* 쪽이 더 크면 MADV_DONTNEED 가 버린 칸의 옆까지 지운다. 인사 전이라 게스트는 스왑 없이 돈다 */
    if (sysconf(_SC_PAGESIZE) != PS_PAGE) return "폰의 메모리 쪽이 4KB 가 아님";
    const size_t bytes = (size_t)pages * PS_PAGE;
    const char *why = NULL;
    /* 내용은 앱의 다른 것과 섞이지 않는 사적인 메모리다. 폰의 zram 이 식은 쪽을 가져갈 수 있다 */
    struct store b = {
        .mem = mmap(NULL, bytes, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_NORESERVE, -1, 0),
        .frame = malloc((size_t)pages * 4), .warm = malloc(KEEP * 4), .cold = malloc((size_t)pages * 4),
        .since = calloc((size_t)pages / CHUNK + 1, 4),
    };
    struct sender sender = { &b, stats, pages / CHUNK, eventfd(0, EFD_CLOEXEC) }; /* 끝의 1MB 가 안 되는 것은 보내지 않는다 */
    pthread_t thread;
    bool sending = false;
    if (b.frame) memset(b.frame, 0xff, (size_t)pages * 4);
    if (b.mem == MAP_FAILED || !b.frame || !b.warm || !b.cold || !b.since || sender.quit < 0) { why = "메모리를 잡지 못함"; goto out; }

    struct ps_hello hello = { PS_MAGIC, pages }, reply = { 0, 0 };
    struct pollfd answer = { .fd = fd, .events = POLLIN };
    if (send(fd, &hello, sizeof hello, MSG_NOSIGNAL) != sizeof hello || poll(&answer, 1, HELLO_MS) != 1 ||
        recv(fd, &reply, sizeof reply, MSG_WAITALL) != sizeof reply || memcmp(&hello, &reply, sizeof hello)) {
        why = "게스트가 인사에 답하지 않음";
        goto out;
    }
    __atomic_store_n(&stats->joined, 1, __ATOMIC_RELAXED);
    sending = !pthread_create(&thread, NULL, send_out, &sender); /* 못 만들면 보내지 않을 뿐이다 */
    uint64_t last = now_ns();
    struct hold hold = { 0, 0 };
    int nap_ms = 1;
    for (uint32_t t = 0;;) {
        struct ps_slot *s = &area->slot[t % PS_SLOTS];
        tell_full(area, &b, stats, opts->full_wait_ms, &hold);
        if (__atomic_load_n(&s->seq, __ATOMIC_ACQUIRE) != t + 1) {
            if (now_ns() - last < (uint64_t)opts->spin_us * 1000) { relax(); continue; }
            __atomic_store_n(&area->host_waiting, 1, __ATOMIC_SEQ_CST);
            __atomic_thread_fence(__ATOMIC_SEQ_CST);
            if (__atomic_load_n(&s->seq, __ATOMIC_ACQUIRE) != t + 1) {
                /* 깨우는 바이트가 안 와도 100ms 안에는 스스로 본다 */
                struct pollfd p = { .fd = fd, .events = POLLIN };
                char buf[64];
                count_up(&stats->sleeps, 1);
                if (poll(&p, 1, nap_ms) > 0) {
                    const ssize_t n = recv(fd, buf, sizeof buf, MSG_DONTWAIT);
                    if (n == 0 || (n < 0 && errno != EINTR && errno != EAGAIN)) goto out;
                    last = now_ns();
                } else if (nap_ms < 100) nap_ms *= 2;
            }
            __atomic_store_n(&area->host_waiting, 0, __ATOMIC_SEQ_CST);
            continue;
        }
        /* 창은 믿지 않는다: 한 번만 읽고 검사한다 */
        const uint32_t op = __atomic_load_n(&s->op, __ATOMIC_RELAXED), page = __atomic_load_n(&s->page, __ATOMIC_RELAXED);
        const uint32_t count = op == PS_DISCARD ? __atomic_load_n(&s->count, __ATOMIC_RELAXED) : 1;
        char *data = (char *)map + PS_DATA + (size_t)(t % PS_SLOTS) * PS_PAGE;
        if (count > pages || page > pages - count) { why = "스왑 밖의 자리"; goto out; }
        if (opts->delay_ns) for (uint64_t end = now_ns() + (uint64_t)opts->delay_ns; now_ns() < end;) relax();
        uint32_t done = t + PS_SLOTS;
        switch (op) {
        case PS_WRITE:
            if (b.frame[page] == NONE) b.frame[page] = frame_get(&b, &stats->touched_pages);
            memcpy(frame_at(&b, b.frame[page]), data, PS_PAGE);
            count_up(&stats->writes, 1);
            break;
        case PS_READ:
            if (b.frame[page] == NONE) memset(data, 0, PS_PAGE);
            else memcpy(data, frame_at(&b, b.frame[page]), PS_PAGE);
            count_up(&stats->reads, 1);
            done = t + 2;
            break;
        case PS_DISCARD:
            discard(&b, page, count, &stats->touched_pages);
            count_up(&stats->discards, 1);
            break;
        default: why = "모르는 부탁"; goto out;
        }
        __atomic_store_n(&s->seq, done, __ATOMIC_RELEASE);
        t++;
        last = now_ns();
        if (op != PS_DISCARD && b.frame[page] != NONE) touched(&b, b.frame[page], last);
        nap_ms = 1;
    }
out:
    if (sending) {
        const uint64_t one = 1;
        while (write(sender.quit, &one, sizeof one) < 0 && errno == EINTR) { }
        pthread_join(thread, NULL);
    }
    if (sender.quit >= 0) close(sender.quit);
    if (b.mem != MAP_FAILED) munmap(b.mem, bytes);
    free(b.frame); free(b.warm); free(b.cold); free(b.since);
    return why;
}
