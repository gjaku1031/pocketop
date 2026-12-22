// 여러 스레드가 이름을 찾는 중에 fork 해도 자식이 이름을 찾는지 (names-test.sh 가 훅 아래에서 돌린다, docs/UPSTREAM.md U-22).
// 우연에 기대지 않는다: 이 프로그램의 pthread_mutex_lock 이 훅의 것보다 먼저 잡히므로, 물음을 맡은 스레드가 훅 안에서 잠금을 쥔 바로 그때 세워 두고
// 다른 스레드가 fork 한다. 자식의 getaddrinfo 가 10초 안에 답하지 않으면 멈춘 것이다. 훅이 물음 하나에 쥐는 잠금을 차례로 하나씩 본다.
// usage: names-fork-test <이름> [hosts 의 차례를 덮어쓸 글]   ("ok" 를 찍고 0, 멈추면 까닭과 1)
#define _GNU_SOURCE
#include <dlfcn.h>
#include <netdb.h>
#include <nss.h>
#include <pthread.h>
#include <signal.h>
#include <stdatomic.h>
#include <stdio.h>
#include <string.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

static _Thread_local int asking;                 // 물음을 맡은 스레드
static atomic_int locks, stop_at, held, forked;  // 이번 물음에서 훅이 쥔 잠금의 수, 세울 차례, 세웠다, fork 했다
static const char *name;

static void nap(int ms) { nanosleep(&(struct timespec){ms / 1000, ms % 1000 * 1000000L}, NULL); }

int pthread_mutex_lock(pthread_mutex_t *m) {
    static int (*real)(pthread_mutex_t *);
    if (!real) real = dlsym(RTLD_NEXT, "pthread_mutex_lock");
    int r = real(m);
    Dl_info at;
    if (asking && dladdr(__builtin_return_address(0), &at) && at.dli_fname && strstr(at.dli_fname, "ddnatv-hook") && ++locks == stop_at) {
        held = 1;
        for (int i = 0; i < 100 && !forked; i++) nap(10);  // fork 가 이 잠금을 기다리는 고침이면 1초 뒤 풀어 준다
    }
    return r;
}

static int ask(void) {
    struct addrinfo *list = NULL;
    int rc = getaddrinfo(name, NULL, NULL, &list);
    if (rc == 0) freeaddrinfo(list);
    return rc;
}

static void *asker(void *arg) {
    asking = 1;
    *(int *)arg = ask();
    return NULL;
}

int main(int argc, char **argv) {
    if (argc < 2) return 2;
    name = argv[1];
    if (argc > 2 && __nss_configure_lookup("hosts", argv[2]) != 0) { perror("__nss_configure_lookup"); return 2; }
    if (ask() != 0) { printf("%s 를 찾지 못함\n", name); return 2; }  // 처음 한 번만 하는 준비를 끝낸다
    for (stop_at = 1;; stop_at++) {
        pthread_t t;
        int rc = -1, status = 0, done = 0;
        locks = held = forked = 0;
        pthread_create(&t, NULL, asker, &rc);
        while (!held && pthread_tryjoin_np(t, NULL) != 0) nap(1);
        if (!held) {  // 훅이 쥐는 잠금이 더 없다
            if (rc != 0) { printf("물음이 실패: %s\n", gai_strerror(rc)); return 1; }
            printf("ok\n");
            return 0;
        }
        pid_t child = fork();
        if (child == 0) _exit(ask() == 0 ? 0 : 3);
        forked = 1;
        for (int i = 0; i < 1000 && !(done = waitpid(child, &status, WNOHANG) == child); i++) nap(10);
        pthread_join(t, NULL);
        if (!done) {
            kill(child, SIGKILL);
            waitpid(child, NULL, 0);
            printf("자식의 getaddrinfo 가 멈춤 (훅이 %d번째로 쥔 잠금)\n", (int)stop_at);
            return 1;
        }
        if (status != 0) { printf("자식이 이름을 찾지 못함: 끝 %#x\n", status); return 1; }
    }
}
