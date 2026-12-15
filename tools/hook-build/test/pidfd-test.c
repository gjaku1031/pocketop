// pidfd-test.sh 가 ghostty 라는 이름으로 빌드해 돌린다: ghostty(libxev)처럼 pidfd_open·waitid 를 `svc #0` 으로 바로 부른다.
// usage: ghostty answered|refused   answered = 훅(pocketop/pidfd.c)이나 커널이 답한다, refused = 커널의 거절이 그대로 온다
#include <errno.h>
#include <poll.h>
#include <signal.h>
#include <stdio.h>
#include <string.h>
#include <sys/epoll.h>
#include <sys/wait.h>
#include <unistd.h>

// 명령 차례는 ghostty 1.3.0 의 기계어와 같다 (번호와 인자를 movz 로 넣고 바로 svc)
__attribute__((noinline)) static long raw_pidfd_open(long pid) {
    register long x0 __asm__("x0") = pid;
    __asm__ volatile("mov w8, #434\n mov w1, #0x800\n svc #0" : "+r"(x0) : : "x1", "x8", "memory", "cc");
    return x0;
}
__attribute__((noinline)) static long raw_waitid(long fd, siginfo_t *info) {
    register long x0 __asm__("x0");
    register long x1 __asm__("x1") = fd;
    register void *x2 __asm__("x2") = info;
    register long x4 __asm__("x4") = 0;
    __asm__ volatile("mov w8, #95\n mov w0, #3\n mov w3, #4\n svc #0" : "=r"(x0) : "r"(x1), "r"(x2), "r"(x4) : "x3", "x8", "memory", "cc");
    return x0;
}

static int fail;
static void check(const char *what, int ok) { if (!ok) { printf("FAIL %s (errno %d)\n", what, errno); fail = 1; } }

// 파이프를 닫으면 code 로 끝나는 자식
static pid_t child(int code, int *hold) {
    int p[2];
    if (pipe(p)) return -1;
    pid_t pid = fork();
    if (!pid) { char c; close(p[1]); if (read(p[0], &c, 1) < 0) { } _exit(code); }
    close(p[0]);
    *hold = p[1];
    return pid;
}

int main(int argc, char **argv) {
    int hold[3];
    pid_t a = child(7, &hold[0]);
    long fd = raw_pidfd_open(a);
    if (argc > 1 && !strcmp(argv[1], "refused")) {
        check("커널의 거절이 그대로", fd == -EINVAL || fd == -ENOSYS);
        close(hold[0]);
        waitpid(a, NULL, 0);
        puts(fail ? "실패" : "ok");
        return fail;
    }
    check("pidfd_open", fd >= 0);
    int ep = epoll_create1(EPOLL_CLOEXEC);
    struct epoll_event ev = {.events = EPOLLIN, .data.fd = (int)fd}, got;
    check("epoll 에 넣기", epoll_ctl(ep, EPOLL_CTL_ADD, (int)fd, &ev) == 0);
    check("살아 있는 동안 깨지 않음", epoll_wait(ep, &got, 1, 200) == 0);
    siginfo_t info;
    memset(&info, 0x55, sizeof(info));
    check("살아 있으면 waitid 는 EAGAIN", raw_waitid(fd, &info) == -EAGAIN);

    // 동시에 여럿: 탭마다 하나. 나중 것이 먼저 끝나도 제 것만 깬다
    pid_t b = child(0, &hold[1]);
    long fb = raw_pidfd_open(b);
    check("둘째 pidfd_open", fb >= 0 && fb != fd);
    close(hold[1]);
    struct pollfd pb = {.fd = (int)fb, .events = POLLIN};
    check("둘째가 끝나면 깸", poll(&pb, 1, 5000) == 1);
    check("첫째는 그대로", epoll_wait(ep, &got, 1, 0) == 0);
    check("둘째의 종료 코드 0", raw_waitid(fb, &info) == 0 && info.si_pid == b && info.si_code == CLD_EXITED && info.si_status == 0);

    close(hold[0]);
    check("끝나면 깸", epoll_wait(ep, &got, 1, 5000) == 1);
    memset(&info, 0x55, sizeof(info));
    check("종료 코드 7", raw_waitid(fd, &info) == 0 && info.si_pid == a && info.si_code == CLD_EXITED && info.si_status == 7);
    check("거뒀다 (좀비 없음)", waitpid(a, NULL, WNOHANG) == -1 && errno == ECHILD);
    close((int)fd);
    close((int)fb);

    // 탭 닫기: fd 를 먼저 닫고 셸을 죽여 libc 로 거둔다. 기다리던 스레드가 SIGPIPE 로 프로그램을 죽이지 않아야 한다
    pid_t c = child(0, &hold[2]);
    long fc = raw_pidfd_open(c);
    check("셋째 pidfd_open", fc >= 0);
    close((int)fc);
    kill(c, SIGKILL);
    check("직접 거두기", waitpid(c, NULL, 0) == c);
    usleep(200 * 1000);
    puts(fail ? "실패" : "ok");
    return fail;
}
