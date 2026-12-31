// 한 스레드가 훅의 함수를 부르는 중에 다른 스레드가 fork 해도 자식이 같은 함수를 부를 수 있는지 (훅 아래에서 돌린다).
// 우연에 기대지 않는다: 이 프로그램의 pthread_mutex_lock 이 훅의 것보다 먼저 잡히므로, 물음을 맡은 스레드가 훅 안에서 잠금을 쥔 바로 그때 세워 두고
// 다른 스레드가 fork 한다. 자식의 물음이 10초 안에 끝나지 않으면 멈춘 것이다. 훅이 물음 하나에 쥐는 잠금을 차례로 하나씩 본다.
// usage: hook-fork-test name <이름> [hosts 의 차례를 덮어쓸 글]   getaddrinfo (names-test.sh, docs/UPSTREAM.md U-22)
//        hook-fork-test fstat [먼저 열어 둘 장치]                 fstat (camera-test.sh, U-11)
//        hook-fork-test fstat-search                              fstat 이 하드 링크의 표를 찾는 순간 (signal-locks-test.sh, U-27)
//        hook-fork-test bindtextdomain <폴더>                     bindtextdomain (gettext-test.sh, U-05)
//        hook-fork-test link                                      흉내 낸 하드 링크를 만들고 지우기 (signal-locks-test.sh, U-27)
//        hook-fork-test proc-root                                 /proc/<번호>/root 를 열고 dup2, close (같은 시험)
//        hook-fork-test storm <횟수>                              세우지 않고 겹친다: 링크를 되풀이하는 스레드가 있는 채로 fork (같은 시험)
//   "ok <훅이 물음 하나에 쥔 잠금 수>" 를 찍고 0, 멈추면 까닭과 1
#define _GNU_SOURCE
#include <dirent.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <libintl.h>
#include <netdb.h>
#include <nss.h>
#include <pthread.h>
#include <signal.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

static _Thread_local int asking;                 // 물음을 맡은 스레드
static atomic_int locks, stop_at, held, forked;  // 이번 물음에서 훅이 쥔 잠금의 수, 세울 차례, 세웠다, fork 했다
static const char *how, *name;                  // 어느 함수, 그 인자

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

// 하드 링크의 표가 없으면 훅의 stat 은 이 시계의 초가 바뀔 때마다 잠금을 하나 더 쥐고 표를 다시 찾는다 (hl_table). 그 초가 시험 중에 바뀌면
// 잠금의 수가 달라지므로 시계를 세워 둔다. fstat-search 는 거꾸로 볼 때마다 초를 넘겨 늘 찾게 한다. 물음을 맡은 스레드와 자식만 그렇게 한다:
// fork 하는 스레드도 찾으면 세워 둔 잠금이 풀린 뒤에야 갈라져, 자식이 멎는 훅도 통과한다
static int search;
static _Thread_local int searching;
int clock_gettime(clockid_t clock, struct timespec *ts) {
    static int (*real)(clockid_t, struct timespec *);
    static atomic_long second = 1000; // 세워 둔 쪽은 늘 1000: 넘어간 초를 보여 주면 그쪽도 찾는다
    if (!real) real = dlsym(RTLD_NEXT, "clock_gettime");
    if (clock != CLOCK_MONOTONIC_COARSE) return real(clock, ts);
    *ts = (struct timespec){searching ? second += 2 : 1000, 0};
    return 0;
}

// 스레드와 자식마다 다른 이름으로
static int ask_link(void) {
    char copy[64];
    struct stat st;
    snprintf(copy, sizeof(copy), "/w/copy%d", (int)gettid());
    if (link("/w/f", copy) != 0) return -1;
    int wrong = stat(copy, &st) != 0 || st.st_nlink < 2;
    return unlink(copy) != 0 || wrong ? -1 : 0;
}

static char proc_root[40];
static int ask_proc_root(void) {
    int fd = open(proc_root, O_PATH | O_DIRECTORY);
    if (fd < 0) return -1;
    int other = dup2(fd, fd + 40);
    close(fd);
    return other < 0 ? -1 : close(other);
}

static int ask(void) {
    if (!strcmp(how, "link")) return ask_link();
    if (!strcmp(how, "proc-root")) return ask_proc_root();
    if (!strncmp(how, "fstat", 5)) {
        struct stat st;
        return fstat(STDOUT_FILENO, &st);
    }
    if (!strcmp(how, "bindtextdomain")) return bindtextdomain("pocketoptest", name) ? 0 : -1;
    struct addrinfo *list = NULL;
    int rc = getaddrinfo(name, NULL, NULL, &list);
    if (rc == 0) freeaddrinfo(list);
    return rc;
}

// 자식의 물음. 카메라를 연 프로그램의 자식은 연 장치가 없는 것으로 시작해 fstat 이 그 잠금에 닿지 않는다. /dev 를 훑는 것은 닿는다
static int ask_child(void) {
    searching = search;
    if (!strcmp(how, "fstat") && name) {
        DIR *dev = opendir("/dev");
        if (!dev || closedir(dev) != 0) return -1;
    }
    return ask();
}

static void *asker(void *arg) {
    asking = 1;
    searching = search;
    *(int *)arg = ask();
    return NULL;
}

static atomic_int over;
static void *linking(void *arg) {
    while (!over)
        if (ask_link() != 0) *(int *)arg = 1;
    return NULL;
}

static int storm(int times) {
    pthread_t t;
    int bad = 0, wrong = 0, stuck = 0;
    if (ask_link() != 0) { perror("link"); return 2; }
    pthread_create(&t, NULL, linking, &bad);
    for (int i = 0; i < times && !stuck; i++) {
        int status = 0, done = 0;
        pid_t child = fork();
        if (child == 0) _exit(ask_link() == 0 ? 0 : 3);
        for (int k = 0; k < 10000 && !(done = waitpid(child, &status, WNOHANG) == child); k++) nap(1);
        if (!done) {
            kill(child, SIGKILL);
            waitpid(child, NULL, 0);
            stuck = i + 1;
        } else if (status != 0) wrong++;
    }
    over = 1;
    pthread_join(t, NULL);
    if (stuck) printf("%d번째 자식이 멈춤\n", stuck);
    else if (bad || wrong) printf("링크를 만들고 지우지 못함: 스레드 %d, 자식 %d\n", bad, wrong);
    else printf("ok %d\n", times);
    return stuck || bad || wrong;
}

int main(int argc, char **argv) {
    if (argc < 2) return 2;
    how = argv[1];
    name = argc > 2 ? argv[2] : NULL;
    if (!strcmp(how, "fstat")) {
        if (name && open(name, O_RDWR) < 0) { perror(name); return 2; }
    } else if (!strcmp(how, "fstat-search")) {
        search = 1;
    } else if (!strcmp(how, "storm")) {
        return storm(name ? atoi(name) : 300);
    } else if (!strcmp(how, "proc-root")) {
        snprintf(proc_root, sizeof(proc_root), "/proc/%d/root", (int)getpid());
        if (open(proc_root, O_PATH | O_DIRECTORY) < 0) { perror(proc_root); return 2; } // 하나는 열어 두어야 훅이 표를 본다
    } else if (!strcmp(how, "link")) {
    } else if (!name || (strcmp(how, "name") && strcmp(how, "bindtextdomain"))) return 2;
    if (argc > 3 && __nss_configure_lookup("hosts", argv[3]) != 0) { perror("__nss_configure_lookup"); return 2; }
    if (ask() != 0) { printf("%s %s 이 안 됨\n", how, name ? name : ""); return 2; }  // 처음 한 번만 하는 준비를 끝낸다
    // 프로세스의 첫 fork 에서는 훅이 exec 를 미리 해 본다 (prepare_exec_in_parent). 그때 파일을 여닫으며 세워 둔 잠금을 기다려, 자식은 늘 풀린
    // 잠금을 물려받는다: 자식이 멎는 훅도 통과한다. 그래서 첫 fork 는 여기서 해 둔다
    pid_t first = fork();
    if (first == 0) _exit(0);
    waitpid(first, NULL, 0);
    for (stop_at = 1;; stop_at++) {
        pthread_t t;
        int rc = -1, status = 0, done = 0;
        locks = held = forked = 0;
        pthread_create(&t, NULL, asker, &rc);
        while (!held && pthread_tryjoin_np(t, NULL) != 0) nap(1);
        if (!held) {  // 훅이 쥐는 잠금이 더 없다
            if (rc != 0) { printf("%s 이 실패: %d\n", how, rc); return 1; }
            printf("ok %d\n", stop_at - 1);
            return 0;
        }
        pid_t child = fork();
        if (child == 0) _exit(ask_child() == 0 ? 0 : 3);
        forked = 1;
        for (int i = 0; i < 1000 && !(done = waitpid(child, &status, WNOHANG) == child); i++) nap(10);
        pthread_join(t, NULL);
        if (!done) {
            kill(child, SIGKILL);
            waitpid(child, NULL, 0);
            printf("자식의 %s 이 멈춤 (훅이 %d번째로 쥔 잠금)\n", how, (int)stop_at);
            return 1;
        }
        if (status != 0) { printf("자식의 %s 이 실패: 끝 %#x\n", how, status); return 1; }
    }
}
