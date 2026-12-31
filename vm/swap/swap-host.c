// SPDX-License-Identifier: MIT
/* 시험용: swap-host <창 파일> <자리의 오프셋> <CID> <MB> [spin_us] [delay_ns] [zram 으로 보내기까지 ms]
 * SIGUSR1 = 지금 담은 것에서 더 담지 않는다, SIGHUP = 하나도 더 받지 않는다(3초는 기다리게 한다), SIGUSR2 = 다시 다 받는다 */
#include <fcntl.h>
#include <pthread.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <linux/vm_sockets.h>
#include <time.h>
#include <unistd.h>
#include "pocketop_swap_proto.h"
#include "swap_host.h"

static struct ps_stats stats;
static uint64_t pages;
static void limit(int sig)
{
    __atomic_store_n(&stats.limit_pages, sig == SIGUSR1 ? __atomic_load_n(&stats.touched_pages, __ATOMIC_RELAXED) : sig == SIGHUP ? 0 : pages, __ATOMIC_RELAXED);
}
/* 폰의 zram(여기서는 이 기계의 스왑)에 나가 있는 것 */
static long out_kb(void)
{
    char line[256];
    long kb = -1;
    FILE *f = fopen("/proc/self/status", "r");
    while (f && kb < 0 && fgets(line, sizeof line, f)) sscanf(line, "VmSwap: %ld", &kb);
    if (f) fclose(f);
    return kb;
}
static void *report(void *unused)
{
    (void)unused;
    for (;; sleep(1)) {
        printf("t=%lld reads=%llu writes=%llu discards=%llu sleeps=%llu full=%llu held_kb=%llu sent=%llu out_kb=%ld\n", (long long)time(NULL), (unsigned long long)stats.reads, (unsigned long long)stats.writes,
               (unsigned long long)stats.discards, (unsigned long long)stats.sleeps, (unsigned long long)stats.full, (unsigned long long)stats.touched_pages * 4, (unsigned long long)stats.sent, out_kb());
        fflush(stdout);
    }
    return NULL;
}
int main(int argc, char **argv)
{
    if (argc < 5) return 2;
    int f = open(argv[1], O_RDWR);
    void *area = mmap(NULL, PS_AREA_MIN, PROT_READ | PROT_WRITE, MAP_SHARED, f, strtoll(argv[2], NULL, 0));
    if (f < 0 || area == MAP_FAILED) { perror(argv[1]); return 1; }
    struct sockaddr_vm a = { .svm_family = AF_VSOCK, .svm_port = PS_PORT, .svm_cid = (unsigned)atoi(argv[3]) };
    pages = (uint64_t)atoi(argv[4]) * 256u;
    stats.limit_pages = pages;
    signal(SIGUSR1, limit); signal(SIGHUP, limit); signal(SIGUSR2, limit);
    const struct ps_opts opts = { .spin_us = argc > 5 ? atoi(argv[5]) : 200, .full_wait_ms = 3000, .delay_ns = argc > 6 ? atoi(argv[6]) : 0 };
    stats.send_after_ms = argc > 7 ? (uint64_t)atoi(argv[7]) : 0;
    pthread_t t; pthread_create(&t, NULL, report, NULL);
    /* 앱(vm/VmEngine.java)처럼: 붙기 전에 끊긴 것이면 다시 건다 */
    const char *why = "걸지 못함";
    for (const time_t end = time(NULL) + 180; !stats.joined && time(NULL) < end; usleep(200000)) {
        const int fd = socket(AF_VSOCK, SOCK_STREAM, 0);
        if (connect(fd, (void *)&a, sizeof a)) { close(fd); continue; }
        why = ps_host_run(fd, area, (uint32_t)pages, &opts, &stats);
        close(fd);
        if (!stats.joined) printf("t=%lld 붙지 못해 다시 건다: %s\n", (long long)time(NULL), why ? why : "게스트가 끊음");
    }
    printf("끝: %s\n", why ? why : "게스트가 끊음");
    return why != NULL;
}
