// 훅이 자물쇠를 쥔 순간 시그널이 와서 처리기가 같은 일을 해도 멎지 않는지 (pocketop/signal-locks.c, 훅 아래에서 돌린다).
// 우연에 기대지 않는다: 이 프로그램의 pthread_mutex_lock·strrchr·getenv 가 libc 의 것보다 먼저 잡히므로, 훅이 자물쇠를 쥔 바로 그때와 한 번 만드는
// 표를 만드는 도중(strrchr: 묶은 폴더의 표, getenv: 카메라의 자리)에 스스로 시그널을 보낸다. 훅이 일 하나에 지나는 자리를 차례로 하나씩 본다.
// 처음 여는 일에서는 훅이 malloc 을 부르지 않는 것도 본다: 처리기가 malloc 도중에 끼어들었으면 그 안의 자물쇠에 걸린다.
// 일은 저마다 새로 fork 한 자식에서 한다: 부모는 파일을 열지 않아 자식의 것이 늘 첫 호출이다. 10초 안에 끝나지 않으면 멎은 것이다.
// usage: signal-locks-test openat|open|link|unlink|busy-stat|proc-root|close <먼저 열어 둘 파일>
//   "ok <시그널을 보낸 자리의 수>" 를 찍고 0. 멎으면 "멎음: …" 과 1
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <signal.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

extern void *__libc_malloc(size_t);
extern void *__libc_realloc(void *, size_t);

static atomic_int armed, spots, stop_at, handled, failed, allocated;
static const char *how, *device;
static int base = -1, made; // 먼저 연 것, 만들어 둔 이름의 차례

static void nap(int ms) { nanosleep(&(struct timespec){ms / 1000, ms % 1000 * 1000000L}, NULL); }

static int from_hook(void *caller) {
    Dl_info at;
    return dladdr(caller, &at) && at.dli_fname && strstr(at.dli_fname, "ddnatv-hook");
}

// 훅이 부른 것이면 센다. 이번에 볼 자리면 시그널을 보낸다: 막혀 있지 않으면 처리기가 돌고 나서야 돌아온다
static void spot(void *caller) {
    if (!armed) return;
    armed = 0; // dladdr 과 처리기 안의 것은 세지 않는다
    if (from_hook(caller) && ++spots == stop_at) raise(SIGUSR1);
    else armed = 1;
}

int pthread_mutex_lock(pthread_mutex_t *m) {
    static int (*real)(pthread_mutex_t *);
    if (!real) real = (int (*)(pthread_mutex_t *))dlsym(RTLD_NEXT, "pthread_mutex_lock");
    int r = real(m);
    spot(__builtin_return_address(0));
    return r;
}

// libc 의 것을 찾지 않고 스스로 센다: dlsym 이 이것을 부른다
char *(strrchr)(const char *s, int c) { // 괄호: 새 glibc 에서는 같은 이름의 매크로가 있다
    spot(__builtin_return_address(0));
    const char *found = NULL;
    do {
        if (*s == (char)c) found = s;
    } while (*s++);
    return (char *)found;
}

static void allocating(void *caller) {
    if (!armed) return;
    armed = 0;
    if (from_hook(caller)) allocated++;
    armed = 1;
}

void *malloc(size_t n) {
    allocating(__builtin_return_address(0));
    return __libc_malloc(n);
}

void *realloc(void *p, size_t n) {
    allocating(__builtin_return_address(0));
    return __libc_realloc(p, n);
}

char *strdup(const char *s) {
    allocating(__builtin_return_address(0));
    size_t n = strlen(s) + 1;
    char *copy = __libc_malloc(n);
    return copy ? memcpy(copy, s, n) : NULL;
}

char *getenv(const char *name) {
    static char *(*real)(const char *);
    if (!real) real = (char *(*)(const char *))dlsym(RTLD_NEXT, "getenv");
    spot(__builtin_return_address(0));
    return real(name);
}

#define NEED(ok) do { if (!(ok)) { failed = errno ? errno : -1; return; } } while (0)

// 시그널 처리기에서 불러도 되는 함수만 (POSIX async-signal-safe)
static void work(void) {
    char name[32] = "n0";
    name[1] = (char)('0' + made++);
    if (!strcmp(how, "openat")) {
        int fd = openat(base, "f", O_RDONLY);
        NEED(fd >= 0 && close(fd) == 0);
    } else if (!strcmp(how, "open")) {
        int fd = open("/w/f", O_RDONLY);
        NEED(fd >= 0 && close(fd) == 0);
    } else if (!strcmp(how, "link")) {
        NEED(link("f", name) == 0);
    } else if (!strcmp(how, "unlink")) {
        NEED(unlink(name) == 0);
    } else if (!strcmp(how, "busy-stat")) {
        struct stat st;
        NEED(stat("f", &st) == 0 && st.st_nlink >= 2);
    } else {
        int fd = dup(base);
        NEED(fd >= 0 && dup2(base, 90 + made) >= 0 && close(90 + made) == 0 && close(fd) == 0);
    }
}

static void handler(int sig) {
    (void)sig;
    int saved = errno;
    work();
    handled = 1;
    errno = saved;
}

// 자식의 끝: 훅이 지난 자리의 수 + 100, 아니면 까닭 (1 = 일이 실패, 2 = 처리기가 돌지 않음)
static void child(int n) {
    if (device && (base = open(device, O_RDWR)) < 0) { // 훅은 fork 한 자식에서 카메라를 잊는다: 자식이 연다
        perror(device);
        _exit(1);
    }
    if (!strcmp(how, "busy-stat")) { // 표의 seq 를 홀수로: 읽는 쪽이 자물쇠를 쥐는 길로 간다 (U-28)
        int fd = open("/var/lib/ddnatv/hardlinks", O_RDWR);
        unsigned *table = mmap(NULL, 4096, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
        struct stat st;
        if (fd < 0 || table == MAP_FAILED || stat("f", &st) != 0) _exit(1);
        close(fd);
        table[2] |= 1;
    }
    signal(SIGUSR1, handler);
    stop_at = n;
    armed = 1;
    work();
    armed = 0;
    if (failed) {
        printf("실패: 자리 %d 에서 %s\n", n, strerror(failed));
        fflush(stdout);
        _exit(1);
    }
    if (allocated && !strncmp(how, "open", 4)) {
        printf("틀림: 처음 여는 동안 훅이 malloc 을 %d번 불렀다\n", allocated);
        _exit(1);
    }
    if (spots >= n && !handled) _exit(2);
    _exit(100 + (spots > 100 ? 100 : spots));
}

static void names(int on) {
    for (int i = 0; i < 4; i++) {
        char name[8] = "n0";
        name[1] = (char)('0' + i);
        unlink(name);
        if (on && link("f", name) != 0) perror("link");
    }
}

int main(int argc, char **argv) {
    if (argc < 2) return 2;
    how = argv[1];
    setvbuf(stdout, NULL, _IONBF, 0);
    if (chdir("/w") != 0) return 2;
    // 부모는 볼 함수를 부르지 않는다. openat 의 폴더는 open 으로 연다: 묶은 폴더의 표를 지나지 않는다
    if (!strcmp(how, "openat")) base = open("/w", O_RDONLY | O_DIRECTORY);
    if (!strcmp(how, "proc-root")) {
        char root[32];
        snprintf(root, sizeof(root), "/proc/%d/root", (int)getpid()); // 훅은 번호로 적은 것만 기억한다
        base = open(root, O_RDONLY | O_DIRECTORY);
    }
    if (!strcmp(how, "close")) device = argc > 2 ? argv[2] : "/w/f";
    if ((!strcmp(how, "openat") || !strcmp(how, "proc-root")) && base < 0) {
        perror("먼저 열기");
        return 2;
    }
    int seen = 0;
    for (int n = 1; n < 60; n++) {
        if (!strcmp(how, "link") || !strcmp(how, "unlink") || !strcmp(how, "busy-stat")) names(strcmp(how, "link") != 0);
        pid_t pid = fork();
        if (pid == 0) child(n);
        int st = 0, left = 1000;
        while (waitpid(pid, &st, WNOHANG) == 0 && --left > 0) nap(10);
        if (left == 0) {
            printf("멎음: %s 의 %d번째 자리에서 처리기가 같은 일을 하면 끝나지 않는다\n", how, n);
            kill(pid, SIGKILL);
            waitpid(pid, &st, 0);
            return 1;
        }
        int code = WIFEXITED(st) ? WEXITSTATUS(st) : -1;
        if (code < 100) {
            printf("틀림: %s 의 %d번째 자리, %s %d\n", how, n, code == 2 ? "처리기가 돌지 않음" : "끝", WIFSIGNALED(st) ? -WTERMSIG(st) : code);
            return 1;
        }
        seen = code - 100;
        if (seen < n) break; // 이 일에는 더 볼 자리가 없다
    }
    printf("ok %d\n", seen);
    return 0;
}
