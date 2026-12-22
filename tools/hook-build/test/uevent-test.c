// uevent-test.sh 가 훅 아래에서 띄우는 프로그램 (pocketop/uevent.c, F-186). 두 번 빌드한다:
//   uevent-test <할 일>: 바라는 대로면 0, 아니면 까닭을 적고 1.
//     refused  소켓이 EACCES 로 끝난다 (훅이 없을 때, Wine)      | errno <번호>  소켓이 그 errno 로 끝난다
//     monitor  systemd 의 sd-device 와 같은 차례로 감시를 열고, 조용한지와 fd 하나만 쓰는지 본다
//     real     진짜 uevent 소켓이 열리고 묶인다 (막지 않은 기계)  | realbind      진짜 소켓인데 bind 만 막혔다
//     libudev  진짜 libudev 로 감시를 연다 (Chrome·SDL·KDE 의 길)
//     route    감시를 연 프로세스에서도 NETLINK_ROUTE 의 bind 는 커널의 답 그대로: 인자 ok(묶인다) | denied(EACCES)
//     reuse    감시를 닫은 번호를 다시 쓴 소켓, dup 한 감시      | fork          여러 스레드가 여닫는 중에 fork
//     plain    감시를 연 적 없는 프로세스의 bind 는 getsockopt 를 부르지 않는다 (필터 nosockopt 가 부르면 죽인다)
//   -DFILTER -static 으로 uevent-filter <막기> <프로그램> [인자…]: seccomp 필터를 달고 띄운다 (폰의 SELinux 흉내). 훅의 prctl 은 필터를 달지 못하게 해서
//     훅이 올라오기 전에 단다. 막기: android (uevent 소켓과 netlink 의 bind 가 EACCES) | eperm (소켓이 EPERM) | noproto (소켓이 EPROTONOSUPPORT) |
//     nonetlink (모든 netlink 소켓이 EACCES) | bind (netlink 의 bind 만 EACCES) | sock (uevent 소켓만 EACCES) | nosockopt | none.
//     bind 의 주소 길이가 12(sockaddr_nl)인 것만 막으면 netlink 의 bind 만 막힌다.
#define _GNU_SOURCE
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/netlink.h>
#include <linux/seccomp.h>
#include <poll.h>
#include <pthread.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/epoll.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <sys/wait.h>
#include <unistd.h>

#ifdef FILTER

#define NR BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr))
#define ARG(n) BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, args[n]))
#define RET(v) BPF_STMT(BPF_RET | BPF_K, v)
#define ERR(e) ((e) ? SECCOMP_RET_ERRNO | (e) : SECCOMP_RET_ALLOW)
// 시스템 콜 nr 의 인자 n 이 v 면 ret 으로 끝낸다
#define CALL(nr, n, v, ret) NR, BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, nr, 0, 3), ARG(n), BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, v, 0, 1), RET(ret)

int main(int argc, char **argv) {
    if (argc < 3) return 2;
    const char *how = argv[1];
#define IS(name) (strcmp(how, name) == 0)
    int sock = IS("android") || IS("sock") || IS("nonetlink") ? EACCES : IS("eperm") ? EPERM : IS("noproto") ? EPROTONOSUPPORT : 0;
    struct sock_filter f[] = {
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch)),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, AUDIT_ARCH_AARCH64, 1, 0),
        RET(SECCOMP_RET_ALLOW),
        // socket(AF_NETLINK, …, NETLINK_KOBJECT_UEVENT). 이 시험에는 AF_NETLINK 말고 protocol 15 를 쓰는 소켓이 없다
        CALL(__NR_socket, 2, NETLINK_KOBJECT_UEVENT, ERR(sock)),
        CALL(__NR_socket, 0, AF_NETLINK, ERR(IS("nonetlink") ? EACCES : 0)),
        CALL(__NR_bind, 2, sizeof(struct sockaddr_nl), ERR(IS("android") || IS("bind") ? EACCES : 0)),
        NR, BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, __NR_getsockopt, 0, 1), RET(IS("nosockopt") ? SECCOMP_RET_KILL_PROCESS : SECCOMP_RET_ALLOW),
        RET(SECCOMP_RET_ALLOW),
    };
    struct sock_fprog prog = { .len = sizeof(f) / sizeof(f[0]), .filter = f };
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) || prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &prog)) {
        perror("uevent-filter: seccomp");
        return 1;
    }
    execv(argv[2], argv + 2);
    perror("uevent-filter: exec");
    return 127;
}

#else

#define WANT(ok, ...) do { if (!(ok)) { int e_ = errno; printf(__VA_ARGS__); printf(" (%d번째 줄, errno %d %s)\n", __LINE__, e_, strerror(e_)); exit(1); } } while (0)
#define UEVENT_TYPE (SOCK_RAW | SOCK_CLOEXEC | SOCK_NONBLOCK)

static int uevent_socket(void) { return socket(AF_NETLINK, UEVENT_TYPE, NETLINK_KOBJECT_UEVENT); }

static int bind_groups(int fd, unsigned groups) {
    struct sockaddr_nl nl = { .nl_family = AF_NETLINK, .nl_groups = groups };
    return bind(fd, (struct sockaddr *)&nl, sizeof(nl));
}

static struct sockaddr_nl name_of(int fd) {
    struct sockaddr_nl nl;
    socklen_t len = sizeof(nl);
    memset(&nl, 0xff, sizeof(nl));
    WANT(getsockname(fd, (struct sockaddr *)&nl, &len) == 0 && len == sizeof(nl) && nl.nl_family == AF_NETLINK, "getsockname 이 netlink 의 주소가 아니다");
    return nl;
}

static int count_fds(void) {
    int n = 0;
    DIR *d = opendir("/proc/self/fd");
    WANT(d, "/proc/self/fd");
    while (readdir(d)) n++;
    closedir(d);
    return n;
}

// 아무 소식도, 끊김(HUP)도 없어야 한다: 하나라도 있으면 이벤트 루프가 쉬지 않고 돈다
static void quiet(int fd) {
    struct pollfd p = { .fd = fd, .events = POLLIN | POLLRDHUP };
    WANT(poll(&p, 1, 200) == 0, "조용하지 않다: poll 이 0x%x", p.revents);
    int ep = epoll_create1(EPOLL_CLOEXEC);
    struct epoll_event ev = { .events = EPOLLIN | EPOLLET }, got;
    WANT(ep >= 0 && epoll_ctl(ep, EPOLL_CTL_ADD, fd, &ev) == 0, "epoll 에 달지 못한다");
    WANT(epoll_wait(ep, &got, 1, 200) == 0, "조용하지 않다: epoll");
    close(ep);
    char buf[64];
    struct iovec iov = { buf, sizeof(buf) };
    struct msghdr msg = { .msg_iov = &iov, .msg_iovlen = 1 };
    WANT(recvmsg(fd, &msg, 0) == -1 && errno == EAGAIN, "recvmsg 가 EAGAIN 이 아니다");
}

// systemd 259 의 device_monitor_new_full, sd_device_monitor_filter_update, sd_device_monitor_stop 이 부르는 것
static void open_monitor(int fd, unsigned groups) {
    int on = 1, size = 1 << 20;
    WANT(setsockopt(fd, SOL_SOCKET, SO_PASSCRED, &on, sizeof(on)) == 0, "SO_PASSCRED");
    WANT(bind_groups(fd, groups) == 0, "bind");
    name_of(fd);
    WANT(setsockopt(fd, SOL_SOCKET, SO_RCVBUF, &size, sizeof(size)) == 0, "SO_RCVBUF");
    struct sock_filter all = BPF_STMT(BPF_RET | BPF_K, 0xffffffff);
    struct sock_fprog prog = { 1, &all };
    WANT(setsockopt(fd, SOL_SOCKET, SO_ATTACH_FILTER, &prog, sizeof(prog)) == 0, "SO_ATTACH_FILTER");
    WANT(setsockopt(fd, SOL_SOCKET, SO_DETACH_FILTER, &on, sizeof(on)) == 0, "SO_DETACH_FILTER");
}

static void monitor(void) {
    int before = count_fds(), fd = uevent_socket();
    WANT(fd >= 0, "감시의 소켓이 없다");
    WANT((fcntl(fd, F_GETFD) & FD_CLOEXEC) && (fcntl(fd, F_GETFL) & O_NONBLOCK), "SOCK_CLOEXEC·SOCK_NONBLOCK 을 잃었다");
    int plain = socket(AF_NETLINK, SOCK_RAW, NETLINK_KOBJECT_UEVENT);
    WANT(plain >= 0 && !(fcntl(plain, F_GETFD) & FD_CLOEXEC) && !(fcntl(plain, F_GETFL) & O_NONBLOCK), "청하지 않은 SOCK_CLOEXEC·SOCK_NONBLOCK");
    WANT(count_fds() == before + 2, "감시 하나가 fd 를 하나보다 많이 쓴다");
    close(plain);
    open_monitor(fd, 2);
    WANT(name_of(fd).nl_groups == 0, "정말 묶였다: 망의 소식이 온다");
    unsigned groups[8] = {0};
    socklen_t len = sizeof(groups);
    WANT(getsockopt(fd, SOL_NETLINK, NETLINK_LIST_MEMBERSHIPS, groups, &len) == 0 && groups[0] == 0, "NETLINK_LIST_MEMBERSHIPS");
    quiet(fd);
    WANT(close(fd) == 0 && count_fds() == before, "닫은 뒤 fd 가 남았다");
    for (int i = 0; i < 5000; i++) {
        fd = uevent_socket();
        WANT(fd >= 0 && bind_groups(fd, 1) == 0, "%d번째 감시", i);
        close(fd);
    }
    WANT(count_fds() == before, "여닫기를 되풀이하면 fd 가 는다");
}

static void real(void) {
    int fd = uevent_socket(), protocol = -1;
    socklen_t len = sizeof(protocol);
    WANT(fd >= 0, "이 기계는 uevent 소켓을 주지 않는다");
    WANT(getsockopt(fd, SOL_SOCKET, SO_PROTOCOL, &protocol, &len) == 0 && protocol == NETLINK_KOBJECT_UEVENT, "진짜 소켓이 아니다: protocol %d", protocol);
    open_monitor(fd, 2);
    WANT(name_of(fd).nl_groups == 2, "진짜 소켓이 묶이지 않았다");
}

static void realbind(void) {
    int fd = uevent_socket();
    WANT(fd >= 0, "이 기계는 uevent 소켓을 주지 않는다");
    open_monitor(fd, 1);
    WANT(name_of(fd).nl_groups == 0, "흉내가 틀렸다: bind 가 막히지 않았다");
    quiet(fd);
}

static void libudev(void) {
    void *lib = dlopen("libudev.so.1", RTLD_NOW);
    WANT(lib, "%s", dlerror());
#define SYM(ret, name, ...) ret (*name)(__VA_ARGS__) = (ret (*)(__VA_ARGS__))dlsym(lib, #name); WANT(name, #name)
    SYM(void *, udev_new, void);
    SYM(void *, udev_monitor_new_from_netlink, void *, const char *);
    SYM(int, udev_monitor_filter_add_match_subsystem_devtype, void *, const char *, const char *);
    SYM(int, udev_monitor_enable_receiving, void *);
    SYM(int, udev_monitor_get_fd, void *);
    SYM(void *, udev_monitor_receive_device, void *);
    SYM(void *, udev_monitor_unref, void *);
    int before = count_fds();
    void *udev = udev_new();
    WANT(udev, "udev_new");
    for (int i = 0; i < 2; i++) {
        void *m = udev_monitor_new_from_netlink(udev, i ? "kernel" : "udev");
        WANT(m, "udev_monitor_new_from_netlink 이 NULL");
        WANT(udev_monitor_filter_add_match_subsystem_devtype(m, "hidraw", NULL) >= 0, "필터");
        WANT(udev_monitor_enable_receiving(m) >= 0, "udev_monitor_enable_receiving");
        int fd = udev_monitor_get_fd(m);
        WANT(fd >= 0, "udev_monitor_get_fd");
        quiet(fd);
        WANT(!udev_monitor_receive_device(m), "없는 장치의 소식이 왔다");
        udev_monitor_unref(m);
    }
    WANT(count_fds() <= before + 1, "감시를 놓은 뒤 fd 가 남았다");
}

// 보통 netlink 소켓의 bind 는 커널의 답 그대로: 됐으면 정말 묶여 번호(nl_pid)가 생긴다
static void route_bind(int fd, int denied) {
    int rc = bind_groups(fd, 0);
    if (denied) WANT(rc == -1 && errno == EACCES, "막힌 NETLINK_ROUTE 의 bind 가 됐다고 한다");
    else WANT(rc == 0 && name_of(fd).nl_pid != 0, "NETLINK_ROUTE 가 묶이지 않았다");
}

static void route(int denied) {
    int fd = uevent_socket();
    WANT(fd >= 0 && bind_groups(fd, 2) == 0, "감시");
    int r = socket(AF_NETLINK, SOCK_RAW | SOCK_CLOEXEC, NETLINK_ROUTE);
    WANT(r >= 0, "NETLINK_ROUTE 소켓");
    route_bind(r, denied);
    struct sockaddr_nl nl = { .nl_family = AF_NETLINK };
    WANT(bind(fd, (struct sockaddr *)&nl, 4) == -1, "짧은 주소로도 묶인다");
}

static void reuse(void) {
    int fd = uevent_socket(), was = fd;
    WANT(fd >= 0, "감시");
    close(fd);
    fd = socket(AF_NETLINK, SOCK_RAW | SOCK_CLOEXEC, NETLINK_ROUTE);
    WANT(fd == was, "닫은 번호를 다시 쓰지 않았다");
    route_bind(fd, 0);
    close(fd);
    // 훅이 모르게 닫힌 번호도 (close_range 시스템 콜)
    WANT(uevent_socket() == was && syscall(SYS_close, was) == 0 && socket(AF_NETLINK, SOCK_RAW, NETLINK_ROUTE) == was, "번호 다시 쓰기");
    route_bind(was, 0);
    close(was);
    fd = uevent_socket();
    int copy = fcntl(fd, F_DUPFD_CLOEXEC, 100);
    WANT(copy >= 100, "F_DUPFD_CLOEXEC");
    close(fd);
    WANT(bind_groups(copy, 2) == 0 && name_of(copy).nl_groups == 0, "dup 한 감시가 묶이지 않는다");
    quiet(copy);
}

static volatile int g_stop;
static void *churn(void *unused) {
    (void)unused;
    while (!g_stop) {
        int fd = uevent_socket();
        WANT(fd >= 0 && bind_groups(fd, 2) == 0, "스레드의 감시");
        close(fd);
    }
    return NULL;
}

static void forks(void) {
    pthread_t t[4];
    for (int i = 0; i < 4; i++) WANT(pthread_create(&t[i], NULL, churn, NULL) == 0, "스레드");
    for (int i = 0; i < 1000; i++) {
        pid_t pid = fork();
        WANT(pid >= 0, "fork");
        if (pid == 0) {
            alarm(10); // 멈추면 죽는다
            int fd = uevent_socket();
            _exit(fd >= 0 && bind_groups(fd, 2) == 0 && close(fd) == 0 ? 0 : 1);
        }
        int status = 0;
        WANT(waitpid(pid, &status, 0) == pid && status == 0, "%d번째 자식의 끝이 0x%x", i, status);
    }
    g_stop = 1;
    for (int i = 0; i < 4; i++) pthread_join(t[i], NULL);
}

int main(int argc, char **argv) {
    const char *what = argc > 1 ? argv[1] : "", *arg = argc > 2 ? argv[2] : "";
    setvbuf(stdout, NULL, _IONBF, 0);
    if (!strcmp(what, "refused")) WANT(uevent_socket() == -1 && errno == EACCES, "EACCES 가 아니다");
    else if (!strcmp(what, "errno")) WANT(uevent_socket() == -1 && errno == atoi(arg), "errno 가 %s 이 아니다", arg);
    else if (!strcmp(what, "monitor")) monitor();
    else if (!strcmp(what, "real")) real();
    else if (!strcmp(what, "realbind")) realbind();
    else if (!strcmp(what, "libudev")) libudev();
    else if (!strcmp(what, "route")) route(!strcmp(arg, "denied"));
    else if (!strcmp(what, "reuse")) reuse();
    else if (!strcmp(what, "fork")) forks();
    else if (!strcmp(what, "plain")) route_bind(socket(AF_NETLINK, SOCK_RAW | SOCK_CLOEXEC, NETLINK_ROUTE), 0);
    else return 2;
    return 0;
}

#endif
