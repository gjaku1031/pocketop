// 시그널 처리기에서 불러도 되는 함수를 처음 부를 때 훅이 dlsym 을 부르지 않는지 (pocketop/real-names.c, docs/UPSTREAM.md U-27).
// 같은 파일로 지은 라이브러리의 dlsym 이 libc 의 것보다 먼저 잡히므로 훅이 찾는 이름을 모두 본다. 함수마다 새로 fork 한 자식에서 처음으로 부른다.
// 인자는 되도록 실패하는 것이다: 훅은 실패할 부름에서도 진짜 함수를 찾는다.
// 짓기: -DNAMES_LIB -shared -fPIC 로 libnames.so, 그것에 이어 프로그램. 쓰기: first-call-test. "ok <부른 함수의 수>" 를 찍고 0, 찾은 것이 있으면 이름과 1
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <stdio.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/time.h>
#include <sys/un.h>
#include <sys/utsname.h>
#include <sys/wait.h>
#include <unistd.h>
#include <utime.h>

#ifdef NAMES_LIB
// 훅 다음, libc 앞에 실리는 라이브러리: 훅의 dlsym 이 여기로 온다. 여기서 부르는 RTLD_NEXT 는 훅이 부를 때와 같이 libc 의 것이다
volatile int counting;
int *found; // fork 한 자식의 것까지 세게 나눠 쓰는 메모리에 둔다

void *dlsym(void *restrict handle, const char *restrict name) {
    static void *(*real)(void *, const char *);
    if (!real) real = (void *(*)(void *, const char *))dlvsym(RTLD_NEXT, "dlsym", "GLIBC_2.17");
    if (counting) {
        __atomic_add_fetch(found, 1, __ATOMIC_RELAXED);
        dprintf(1, " %s", name);
    }
    void *volatile at = real(handle, name); // volatile: 꼬리 부름이 되면 dlsym 이 부른 쪽을 훅으로 본다
    return at;
}
#else
extern volatile int counting;
extern int *found;

static struct stat st;
static struct sockaddr_un un = {.sun_family = AF_UNIX, .sun_path = "/none/s"};
static char buf[64];
static char *none[] = {"none", NULL};
static struct timeval tv[2];
static int first_fork(void), first_exit(int capital);
static void nothing(int sig) { (void)sig; }

#define CALLS(X) \
    X(access, access("/none", F_OK)) X(bind, bind(-1, (struct sockaddr *)&un, sizeof(un))) X(chdir, chdir("/none")) X(chmod, chmod("/none", 0)) \
    X(chown, chown("/none", 0, 0)) X(close, close(-1)) X(connect, connect(-1, (struct sockaddr *)&un, sizeof(un))) X(creat, creat("/none/f", 0600)) \
    X(dup, dup(-1)) X(dup2, dup2(-1, 9)) X(dup3, dup3(-1, 9, 0)) X(execve, execve("/none", none, none)) X(faccessat, faccessat(-1, "none", F_OK, 0)) \
    X(fchdir, fchdir(-1)) X(fchmod, fchmod(-1, 0)) X(fchmodat, fchmodat(-1, "none", 0, 0)) X(fchownat, fchownat(-1, "none", 0, 0, 0)) \
    X(fcntl, fcntl(-1, F_GETFD)) X(fstat, fstat(-1, &st)) X(fstatat, fstatat(-1, "none", &st, 0)) X(getgid, (int)getgid()) X(getuid, (int)getuid()) \
    X(getpeername, getpeername(-1, (struct sockaddr *)buf, &(socklen_t){sizeof(buf)})) X(getsockopt, getsockopt(-1, SOL_SOCKET, SO_ERROR, buf, &(socklen_t){4})) \
    X(kill, kill(getpid(), 0)) X(link, link("/none", "/none2")) X(linkat, linkat(-1, "none", -1, "none2", 0)) X(listen, listen(-1, 1)) X(lstat, lstat("/none", &st)) \
    X(mkdir, mkdir("/none/d", 0)) X(mkdirat, mkdirat(-1, "d", 0)) X(mkfifo, mkfifo("/none/f", 0)) X(mkfifoat, mkfifoat(-1, "f", 0)) \
    X(open, open("/none", O_RDONLY)) X(openat, openat(-1, "none", O_RDONLY)) X(poll, poll(NULL, 0, 0)) X(pthread_sigmask, pthread_sigmask(SIG_BLOCK, NULL, NULL)) \
    X(readlink, (int)readlink("/none", buf, 1)) X(readlinkat, (int)readlinkat(-1, "none", buf, 1)) X(recv, (int)recv(-1, buf, 1, 0)) \
    X(recvfrom, (int)recvfrom(-1, buf, 1, 0, NULL, NULL)) X(recvmsg, (int)recvmsg(-1, &(struct msghdr){0}, 0)) X(rename, rename("/none", "/none2")) \
    X(renameat, renameat(-1, "none", -1, "none2")) X(rmdir, rmdir("/none")) X(sendmsg, (int)sendmsg(-1, &(struct msghdr){0}, 0)) \
    X(sendto, (int)sendto(-1, buf, 1, 0, NULL, 0)) X(sigaction, sigaction(SIGUSR2, NULL, &(struct sigaction){0})) X(signal, signal(SIGUSR2, nothing) == SIG_ERR) \
    X(sigprocmask, sigprocmask(SIG_BLOCK, NULL, NULL)) X(socket, socket(-1, 0, 0)) X(stat, stat("/none", &st)) X(symlink, symlink("x", "/none/l")) \
    X(symlinkat, symlinkat("x", -1, "l")) X(truncate, truncate("/none", 0)) X(uname, uname(&(struct utsname){0})) X(unlink, unlink("/none")) \
    X(unlinkat, unlinkat(-1, "none", 0)) X(utime, utime("/none", NULL)) X(utimensat, utimensat(-1, "none", NULL, 0)) X(utimes, utimes("/none", tv)) \
    X(waitpid, (int)waitpid(-1, NULL, WNOHANG)) X(write, (int)write(-1, "", 1)) X(fork, first_fork()) X(_exit, first_exit(0)) X(_Exit, first_exit(1))

static int first_fork(void) {
    pid_t pid = fork();
    counting = 0;
    if (pid == 0) _exit(0);
    return waitpid(pid, NULL, 0) != pid;
}

static int first_exit(int capital) {
    counting = 0;
    pid_t pid = fork();
    counting = pid == 0;
    if (pid == 0 && capital) _Exit(0);
    if (pid == 0) _exit(0);
    return waitpid(pid, NULL, 0) != pid;
}

#define CALL(name, expression) \
    static int do_##name(void) { return expression; }
CALLS(CALL)
#define ROW(name, expression) {#name, do_##name},
static const struct { const char *name; int (*call)(void); } calls[] = {CALLS(ROW)};

int main(void) {
    int bad = 0, n = (int)(sizeof(calls) / sizeof(calls[0]));
    setvbuf(stdout, NULL, _IONBF, 0);
    found = mmap(NULL, sizeof(*found), PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANONYMOUS, -1, 0);
    if (found == MAP_FAILED) return 2;
    for (int i = 0; i < n; i++) {
        *found = 0;
        pid_t pid = fork();
        if (pid == 0) {
            counting = 1;
            (void)!calls[i].call();
            counting = 0;
            if (*found) printf(" ← %s 의 첫 부름\n", calls[i].name);
            _exit(*found ? 1 : 0);
        }
        int status = 0;
        if (waitpid(pid, &status, 0) != pid || status != 0) bad++;
    }
    if (bad) printf("틀림: 첫 부름에 dlsym 을 하는 함수 %d (모두 %d)\n", bad, n);
    else printf("ok %d\n", n);
    return bad != 0;
}
#endif
