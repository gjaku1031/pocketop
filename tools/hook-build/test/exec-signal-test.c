// 시그널 처리기에서 프로그램을 띄우거나 파일을 여는 프로그램이 훅 안의 malloc 과 자물쇠에 걸리지 않는지 (pocketop/signal-room.c, docs/UPSTREAM.md U-29).
// 본 흐름은 malloc·free 를 쉬지 않고, 2ms 마다 온 시그널의 처리기가 일을 한다. 놀고 있는 스레드가 하나 있어야 malloc 이 자물쇠를 쥔다.
// 겹치는 우연에만 기대지 않는다: 처리기에서 훅이 malloc·free 를 한 번이라도 부르면 틀림이다. DNS 의 자물쇠는 훅이 쥔 바로 그때 시그널을 보낸다.
// rehearse 는 여덟째 fork 에서 훅이 exec 를 미리 해 보는(rehearse_exec) 도중에 보낸다: 그때 처리기가 띄우는 것까지 연습으로 여기면 안 된다.
// usage: exec-signal-test execve|execv|execl|execle|report|spawn|bound|compact|dns-peer|dns-fork|rehearse
//   "ok <처리기가 돈 수>" 를 찍고 0. 멎는지는 부르는 쪽이 한도를 두고 본다
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <signal.h>
#include <spawn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/time.h>
#include <sys/wait.h>
#include <unistd.h>

#define BOUND 100 // exec-signal-test.sh 가 묶어 두는 폴더의 수 (/w/b0 …): 훅은 묶은 폴더마다 처음 한 번만 마운트 표를 읽는다

extern char **environ;
extern void *__libc_malloc(size_t), *__libc_calloc(size_t, size_t);
extern void __libc_free(void *);

static const char *how;
static volatile sig_atomic_t hits, failed, in_handler, armed;
static int *allocated; // fork·vfork 한 자식의 것까지 센다
static volatile unsigned *table;
static int sock;

static int from_hook(void *caller) {
    Dl_info at;
    return dladdr(caller, &at) && at.dli_fname && strstr(at.dli_fname, "ddnatv-hook");
}

static void count(void *caller) {
    if (in_handler && from_hook(caller)) __atomic_add_fetch(allocated, 1, __ATOMIC_RELAXED);
}

void *malloc(size_t n) {
    count(__builtin_return_address(0));
    return __libc_malloc(n);
}

void *calloc(size_t n, size_t size) {
    count(__builtin_return_address(0));
    return __libc_calloc(n, size);
}

void free(void *p) {
    count(__builtin_return_address(0));
    __libc_free(p);
}

int pthread_mutex_lock(pthread_mutex_t *m) {
    static int (*real)(pthread_mutex_t *);
    if (!real) real = (int (*)(pthread_mutex_t *))dlsym(RTLD_NEXT, "pthread_mutex_lock");
    int r = real(m);
    if (armed && from_hook(__builtin_return_address(0))) {
        armed = 0;
        raise(SIGUSR1);
    }
    return r;
}

// 훅은 연습하는 스레드를 적을 때 한 번, 그 뒤로는 연습 중인지 볼 때 부른다: 두 번째가 연습의 한가운데다
static volatile sig_atomic_t selfs;
pthread_t pthread_self(void) {
    static pthread_t (*real)(void);
    if (!real) real = (pthread_t(*)(void))dlsym(RTLD_NEXT, "pthread_self");
    if (selfs > 0 && from_hook(__builtin_return_address(0)) && --selfs == 0) raise(SIGUSR1);
    return real();
}

static int ended_well(pid_t pid) {
    int status = 0;
    return pid > 0 && waitpid(pid, &status, 0) == pid && status == 0;
}

// 띄우는 것은 없는 파일이다: 훅은 인자와 환경을 다 만든 뒤에 돌아온다. report 와 spawn 만 진짜로 띄운다
static int work(void) {
    char *const args[] = {"none", "인자", NULL};
    if (!strcmp(how, "execve")) return execve("/none", args, environ) == -1 && errno == ENOENT;
    if (!strcmp(how, "execv")) return execv("/none", args) == -1 && errno == ENOENT;
    if (!strcmp(how, "execl")) return execl("/none", "none", "인자", (char *)NULL) == -1 && errno == ENOENT;
    if (!strcmp(how, "execle")) return execle("/none", "none", "인자", (char *)NULL, environ) == -1 && errno == ENOENT;
    if (!strcmp(how, "report") || !strcmp(how, "rehearse")) { // 죽는 프로그램이 보고 프로그램을 띄우는 꼴. fork 는 glibc 의 것도 malloc 의 자물쇠를 기다린다
        pid_t pid = _Fork();
        if (pid == 0) {
            execve("/usr/bin/true", args, environ);
            _exit(1);
        }
        return ended_well(pid);
    }
    if (!strcmp(how, "spawn")) {
        pid_t pid;
        return posix_spawn(&pid, "/usr/bin/true", NULL, NULL, args, environ) == 0 && ended_well(pid);
    }
    if (!strcmp(how, "bound")) {
        struct stat st;
        char path[32] = "/w/b00/l";
        path[4] = (char)('0' + hits / 10);
        path[5] = (char)('0' + hits % 10);
        return stat(path, &st) == 0;
    }
    if (!strcmp(how, "compact")) { // 표의 머리에 지운 칸이 많다고 적으면 다음 link 가 표를 정리한다 (hl_compact_locked)
        table[4] = 7168;
        return link("/w/f", "/w/h") == 0 && unlink("/w/h") == 0 && table[4] < 100;
    }
    if (!strcmp(how, "dns-peer")) {
        struct sockaddr_in peer;
        socklen_t n = sizeof(peer);
        return getpeername(sock, (struct sockaddr *)&peer, &n) == 0;
    }
    pid_t pid = fork();
    if (pid == 0) _exit(0);
    return ended_well(pid);
}

static void handler(int sig) {
    (void)sig;
    if (hits >= BOUND) return; // 타이머를 끄기 전에 하나 더 올 수 있다. bound 의 폴더는 BOUND 개뿐이다
    int saved = errno;
    in_handler = 1;
    if (!work()) failed = errno ? errno : -1;
    in_handler = 0;
    hits++;
    errno = saved;
}

static void *idle(void *arg) {
    sigset_t all;
    sigfillset(&all);
    pthread_sigmask(SIG_BLOCK, &all, NULL);
    for (;;) pause();
    return arg;
}

static int done(int want) {
    int bad = hits < want || failed || *allocated;
    if (bad) printf("틀림: %s: 처리기 %d번, 오류 %s, 처리기에서 훅이 부른 malloc·free %d번\n", how, (int)hits, failed > 0 ? strerror(failed) : failed ? "있음" : "없음", *allocated);
    else printf("ok %d\n", (int)hits);
    fflush(stdout);
    _exit(bad);
}

static int none_blocked(void) {
    sigset_t now;
    sigemptyset(&now);
    return pthread_sigmask(SIG_BLOCK, NULL, &now) == 0 && sigisemptyset(&now);
}

// 미룬 시그널은 fork 가 돌아오기 전에 한 번 와야 하고, 부모에도 자식에도 막힌 시그널이 남지 않아야 한다
static int rehearse(void) {
    for (int i = 1; i <= 8; i++) {
        if (i == 8) selfs = 2;
        pid_t pid = fork();
        if (pid == 0) _exit(none_blocked() && hits == (i == 8) ? 0 : 3);
        if (!ended_well(pid) || !none_blocked()) {
            printf("틀림: %d번째 fork: 자식이 잘못 끝났거나 막힌 시그널이 남음 (처리기 %d번)\n", i, (int)hits);
            return 1;
        }
    }
    if (selfs != 0 || hits != 1) {
        printf("틀림: 연습 중에 보내지 못했거나(남은 수 %d) 처리기가 한 번이 아님(%d)\n", (int)selfs, (int)hits);
        return 1;
    }
    return done(1);
}

int main(int argc, char **argv) {
    if (argc < 2) return 2;
    how = argv[1];
    allocated = mmap(NULL, 4096, PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANONYMOUS, -1, 0);
    pthread_t t;
    if (allocated == MAP_FAILED || pthread_create(&t, NULL, idle, NULL) != 0) return 2;
    signal(SIGALRM, handler);
    signal(SIGUSR1, handler);
    if (!strcmp(how, "rehearse")) return rehearse();
    if (!strncmp(how, "dns", 3)) {
        struct sockaddr_in dns = {.sin_family = AF_INET, .sin_port = htons(53)};
        inet_pton(AF_INET, "127.0.0.53", &dns.sin_addr);
        sock = socket(AF_INET, SOCK_DGRAM, 0);
        if (connect(sock, (struct sockaddr *)&dns, sizeof(dns)) != 0) {
            perror("connect");
            return 2;
        }
        armed = 1;
        connect(sock, (struct sockaddr *)&dns, sizeof(dns));
        return done(1);
    }
    if (!strcmp(how, "compact")) {
        if (link("/w/f", "/w/h") != 0 || unlink("/w/h") != 0) return 2;
        int fd = open("/var/lib/ddnatv/hardlinks", O_RDWR);
        table = mmap(NULL, 4096, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
        if (table == MAP_FAILED) return 2;
        close(fd);
    }
    struct itimerval every = {{0, 2000}, {0, 2000}};
    setitimer(ITIMER_REAL, &every, NULL);
    void *held[64] = {0};
    for (unsigned r = 1; hits < BOUND && !failed;) {
        r = r * 1103515245 + 12345;
        unsigned i = r >> 16 & 63;
        free(held[i]);
        held[i] = malloc(16 + (r >> 8 & 0xffff));
    }
    memset(&every, 0, sizeof(every));
    setitimer(ITIMER_REAL, &every, NULL);
    return done(BOUND);
}
