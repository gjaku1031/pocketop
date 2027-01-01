// SPDX-License-Identifier: MIT
/*
 * host_test <초> <보내기까지 ms>: 앱 쪽(swap_host.c)만 이 기계의 빠르기로 몰아붙인다. 게스트의 모듈 노릇은 스레드 넷이 한다.
 * 담은 것이 스왑(폰에서는 zram)으로 나가는 사이에 덮어쓰고, 읽고, 버리고, 버려진 칸을 되쓰며 값을 본다. 한 번은 가득이 되었다 풀린다.
 * host_test flutter <한 번에 나는 MB>…: 폰의 남은 메모리가 선 언저리에서 출렁일 때. 한도를 0.2초마다 조금씩 올리며 쉬지 않고 쓰고, 세워 둔 시간을 잰다.
 * 앞의 것은 이 기계에 스왑이 있어야 뜻이 있다: 끝에 내보낸 양(out_mb)을 적는다.
 */
#define _GNU_SOURCE
#include <pthread.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>

#include "pocketop_swap_proto.h"
#include "swap_host.h"

#define THREADS 4u
#define EACH (64u * 256u) /* 스레드마다 64MB */
#define PAGES (THREADS * EACH)
#define WORDS (PS_PAGE / 8)
#define FULL_WAIT_MS 500

static struct ps_area *area;
static struct ps_stats stats;
static int guest, host, secs;
static uint32_t next_ticket;
static pthread_mutex_t claim = PTHREAD_MUTEX_INITIALIZER;
static unsigned long writes, reads, bad, refused, held;

static uint64_t word(uint32_t page, uint32_t gen, uint32_t i)
{
    uint64_t x = ((uint64_t)page << 42) ^ ((uint64_t)gen << 10) ^ i;
    if (!gen) return 0;
    x = (x ^ (x >> 30)) * 0xbf58476d1ce4e5b9u;
    x = (x ^ (x >> 27)) * 0x94d049bb133111ebu;
    return (x ^ (x >> 31)) | 1u;
}

static uint32_t submit(uint32_t op, uint32_t page, uint32_t count, const void *data)
{
    pthread_mutex_lock(&claim);
    const uint32_t t = next_ticket++;
    struct ps_slot *s = &area->slot[t % PS_SLOTS];
    while (__atomic_load_n(&s->seq, __ATOMIC_ACQUIRE) != t) usleep(5);
    s->op = op; s->page = page; s->count = count;
    if (data) memcpy((char *)area + PS_DATA + (t % PS_SLOTS) * PS_PAGE, data, PS_PAGE);
    __atomic_store_n(&s->seq, t + 1, __ATOMIC_RELEASE);
    pthread_mutex_unlock(&claim);
    __atomic_thread_fence(__ATOMIC_SEQ_CST);
    if (__atomic_exchange_n(&area->host_waiting, 0, __ATOMIC_SEQ_CST)) {
        const ssize_t n = send(guest, "", 1, MSG_DONTWAIT | MSG_NOSIGNAL);
        (void)n; /* 안 가도 앱이 100ms 안에 깬다 */
    }
    return t;
}

static bool may_write(void)
{
    uint32_t full = __atomic_load_n(&area->host_full, __ATOMIC_ACQUIRE);
    if (full == PS_HOLD) __atomic_add_fetch(&held, 1, __ATOMIC_RELAXED);
    for (; full == PS_HOLD; full = __atomic_load_n(&area->host_full, __ATOMIC_ACQUIRE)) usleep(1000);
    return !full;
}

static void *run(void *arg)
{
    const uint32_t id = (uint32_t)(uintptr_t)arg, first = id * EACH;
    uint32_t *gen = calloc(EACH, 4), next = 1;
    uint64_t page[WORDS], seed = id + 1;
    const time_t end = time(NULL) + secs;
    bool last = false;

    if (!gen) exit(2);
    for (uint32_t k = 0; !last || k < EACH; k++) {
        if (!last && time(NULL) >= end) { last = true; k = 0; } /* 끝에 모두 한 번 읽는다 */
        seed = seed * 6364136223846793005u + 1442695040888963407u;
        const uint32_t p = last ? k : (uint32_t)(seed >> 33) % EACH, what = last ? 7 : (uint32_t)(seed >> 60);
        if (what < 6) {
            if (!may_write()) { __atomic_add_fetch(&refused, 1, __ATOMIC_RELAXED); usleep(100); continue; }
            gen[p] = next++;
            for (uint32_t i = 0; i < WORDS; i++) page[i] = word(first + p, gen[p], i);
            submit(PS_WRITE, first + p, 1, page);
            __atomic_add_fetch(&writes, 1, __ATOMIC_RELAXED);
        } else if (what == 6) {
            const uint32_t len = 1 + (uint32_t)(seed >> 20) % 8, n = p + len > EACH ? EACH - p : len; /* 더 버리면 담긴 것이 얼마 없어 내보낼 것도 없다 */
            submit(PS_DISCARD, first + p, n, NULL);
            memset(gen + p, 0, n * 4);
        } else {
            const uint32_t t = submit(PS_READ, first + p, 1, NULL);
            struct ps_slot *s = &area->slot[t % PS_SLOTS];
            while (__atomic_load_n(&s->seq, __ATOMIC_ACQUIRE) != t + 2) usleep(1);
            memcpy(page, (char *)area + PS_DATA + (t % PS_SLOTS) * PS_PAGE, PS_PAGE);
            __atomic_store_n(&s->seq, t + PS_SLOTS, __ATOMIC_RELEASE);
            for (uint32_t i = 0; i < WORDS; i++) if (page[i] != word(first + p, gen[p], i)) { __atomic_add_fetch(&bad, 1, __ATOMIC_RELAXED); break; }
            __atomic_add_fetch(&reads, 1, __ATOMIC_RELAXED);
        }
    }
    free(gen);
    return NULL;
}

static void *serve(void *why)
{
    const struct ps_opts opts = { .spin_us = 200, .full_wait_ms = FULL_WAIT_MS };
    *(const char **)why = ps_host_run(host, area, PAGES, &opts, &stats);
    return NULL;
}

static long out_kb(void)
{
    char line[256];
    long kb = -1;
    FILE *f = fopen("/proc/self/status", "r");
    while (f && kb < 0 && fgets(line, sizeof line, f)) sscanf(line, "VmSwap: %ld", &kb);
    if (f) fclose(f);
    return kb;
}

static bool begin(pthread_t *h, const char **why)
{
    struct ps_hello hello;
    int fds[2];

    area = mmap(NULL, PS_AREA_MIN, PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANONYMOUS, -1, 0);
    if (area == MAP_FAILED || socketpair(AF_UNIX, SOCK_STREAM, 0, fds)) { perror("준비"); return false; }
    host = fds[0]; guest = fds[1];
    for (uint32_t i = 0; i < PS_SLOTS; i++) area->slot[i].seq = i;
    pthread_create(h, NULL, serve, why);
    return recv(guest, &hello, sizeof hello, MSG_WAITALL) == sizeof hello && send(guest, &hello, sizeof hello, 0) == sizeof hello;
}

static bool stop;
static void *pour(void *unused)
{
    static char page[PS_PAGE];
    (void)unused;
    for (uint32_t p = 0; p < PAGES && !__atomic_load_n(&stop, __ATOMIC_RELAXED);) {
        if (!may_write()) { __atomic_add_fetch(&refused, 1, __ATOMIC_RELAXED); usleep(100); continue; }
        submit(PS_WRITE, p++, 1, page);
        __atomic_add_fetch(&writes, 1, __ATOMIC_RELAXED);
    }
    return NULL;
}

#define TICKS 6000 /* 1ms 씩 */
#define WINDOW (2 * FULL_WAIT_MS)
static int flutter(int steps, char **step)
{
    pthread_t h, t;
    const char *why = NULL;
    static bool shut[TICKS];
    int now = 0, most = 0, total = 0;
    struct timespec tick;

    stats.limit_pages = 16 * 256;
    if (!begin(&h, &why)) return 2;
    pthread_create(&t, NULL, pour, NULL);
    clock_gettime(CLOCK_MONOTONIC, &tick);
    for (int i = 0; i < TICKS; i++) {
        if (i % 200 == 199) /* 앱이 1초마다 하는 것처럼: 담은 것 + 그때 난 여유 */
            __atomic_store_n(&stats.limit_pages, __atomic_load_n(&stats.touched_pages, __ATOMIC_RELAXED) + (uint64_t)atoi(step[i / 200 % steps]) * 256, __ATOMIC_RELAXED);
        shut[i] = __atomic_load_n(&area->host_full, __ATOMIC_ACQUIRE) == PS_HOLD;
        total += shut[i];
        now += shut[i] - (i >= WINDOW && shut[i - WINDOW]);
        if (now > most) most = now;
        tick.tv_nsec += 1000000;
        if (tick.tv_nsec >= 1000000000) { tick.tv_nsec -= 1000000000; tick.tv_sec++; }
        clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &tick, NULL);
    }
    __atomic_store_n(&stop, true, __ATOMIC_RELAXED);
    pthread_join(t, NULL);
    close(guest);
    pthread_join(h, NULL);
    printf("writes=%lu refused=%lu held_ms=%d most_held_ms=%d of_ms=%d why=%s\n", writes, refused, total, most, WINDOW, why ? why : "-");
    return why || !refused || !total || most > FULL_WAIT_MS * 12 / 10;
}

int main(int argc, char **argv)
{
    pthread_t t[THREADS], h;
    const char *why = NULL;
    long out = 0;
    uint64_t most = 0;

    if (argc > 2 && !strcmp(argv[1], "flutter")) return flutter(argc - 2, argv + 2);
    if (argc != 3) return 2;
    secs = atoi(argv[1]);
    stats.send_after_ms = (uint64_t)atoi(argv[2]);
    stats.limit_pages = PAGES;
    if (!begin(&h, &why)) return 2;
    for (uintptr_t i = 0; i < THREADS; i++) pthread_create(&t[i], NULL, run, (void *)i);
    for (int i = 0; i < secs * 10; i++) {
        usleep(100000);
        const long now = out_kb();
        if (now > out) out = now;
        if (stats.touched_pages > most) most = stats.touched_pages;
        /* 가운데에서 1.5초 동안 가득: 0.5초는 기다리고 그 뒤로는 돌려보낸다 */
        if (i == secs * 5) __atomic_store_n(&stats.limit_pages, 0, __ATOMIC_RELAXED);
        if (i == secs * 5 + 15) __atomic_store_n(&stats.limit_pages, PAGES, __ATOMIC_RELAXED);
    }
    for (uint32_t i = 0; i < THREADS; i++) pthread_join(t[i], NULL);
    close(guest);
    pthread_join(h, NULL);
    printf("writes=%lu reads=%lu bad=%lu held=%lu refused=%lu sent=%lu held_mb=%lu out_mb=%ld why=%s\n", writes, reads, bad, held, refused, (unsigned long)stats.sent, (unsigned long)most / 256, out / 1024, why ? why : "-");
    return bad || why || !held || !refused;
}
