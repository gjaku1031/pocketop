// qt-vfork-test.sh 의 게스트 프로그램 (pocketop#122): Qt 의 startDetached 다음 start 를 그대로 흉내 낸다.
//   vfork(또는 fork) 한 자식 안에서 SIGCHLD 처리기를 pthread_once 로 달고, 그 뒤 부모가 자식을 띄워 끝을 아는지 본다.
// usage: qt-vfork-test   "<vfork|fork> <알았다|모른다>" 를 낸다
#include <errno.h>
#include <limits.h>
#include <pthread.h>
#include <signal.h>
#include <stdio.h>
#include <sys/syscall.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

__attribute__((weak)) pid_t __interceptor_vfork(void);
static pthread_once_t once = PTHREAD_ONCE_INIT;
static volatile sig_atomic_t told;
static void on_child(int sig) { (void)sig; told = 1; }
static void install(void) {
    struct sigaction sa = {.sa_handler = on_child, .sa_flags = SA_NOCLDSTOP};
    sigaction(SIGCHLD, &sa, NULL);
}
static int has_pidfd(void) {
    syscall(SYS_waitid, 3 /* P_PIDFD */, INT_MAX, NULL, WEXITED | WNOHANG, NULL);
    return errno == EBADF;
}

int main(void) {
    int use_vfork = __interceptor_vfork == NULL, pidfd = has_pidfd();
    // startDetached
    pid_t mid = use_vfork ? vfork() : fork();
    if (mid == 0) {
        if (!pidfd) pthread_once(&once, install);
        _exit(0);
    }
    waitpid(mid, NULL, 0);
    told = 0;
    // start: pidfd 가 있으면 Qt 는 처리기 없이 안다
    if (!pidfd) pthread_once(&once, install);
    pid_t pid = fork();
    if (pid == 0) _exit(0);
    for (int i = 0; i < 200 && !told && !pidfd; i++) nanosleep(&(struct timespec){0, 10000000}, NULL);
    printf("%s %s\n", use_vfork ? "vfork" : "fork", told || pidfd ? "알았다" : "모른다");
    waitpid(pid, NULL, 0);
    // 내놓은 것을 정말 부르는 프로그램이 있어도 자식이 뜬다
    if (__interceptor_vfork) {
        int st = 0;
        pid_t p = __interceptor_vfork();
        if (p == 0) _exit(7);
        if (p < 0 || waitpid(p, &st, 0) != p || WEXITSTATUS(st) != 7) { puts("부르면 안 됨"); return 1; }
    }
    return 0;
}
