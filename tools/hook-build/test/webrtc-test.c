// webrtc-test.sh 가 훅 아래에서 띄우는 프로그램 (pocketop/webrtc.c, F-187). 두 번 빌드한다:
//   webrtc-test <할 일>: 바라는 대로면 0, 아니면 까닭을 적고 1.
//     list     Chrome 의 AddressTrackerLinux 와 같은 차례(묶기, RTM_GETADDR, RTM_GETLINK, recv)로 모은 것을 적는다:
//              주소가 있는 장치마다 "link <이름> <플래그>", Chrome 이 WebRTC 에 줄 주소마다 "net <이름> <주소>/<길이>"
//     mac      장치마다 "mac <이름> <종류> <주소>"
//     refused  훅이 없을 때: 묶기와 RTM_GETLINK 가 EACCES     | wine     묶기와 RTM_GETLINK 가 훅 아래에서도 EACCES
//     asks     대신하지 않는 청은 EACCES 그대로               | readers  recv·recvfrom·recvmsg·MSG_PEEK·MSG_TRUNC·작은 버퍼로 읽어도 같은 글
//     quiet    다 읽은 뒤 조용하고, 다시 물어도 되고, fd 가 늘지 않는다
//     alike    다른 소켓으로 들어온 닮은 글은 그대로         | fork     여러 스레드가 묻는 중에 fork
//     notify   주소를 더하고 지우면 그 소식이 오고, 새 주소에는 장치가 붙는다 (망을 고칠 수 있는 곳에서: 막기 android-net)
//     many     장치가 많아 답이 여러 번에 나뉘어도 모두 온다 (위와 같다)
//   -DFILTER -static 으로 webrtc-filter <막기> <프로그램> [인자…]: 폰의 SELinux 흉내를 달고 띄운다. 막기:
//     android      netlink 의 bind, RTM_GETLINK·RTM_GETNEIGH 를 보내는 sendto, SIOCGIFHWADDR 가 EACCES
//     android-net  위와 같고, 새 망 이름공간(lo 만 켜져 있다)에서. 만들 수 없으면 끝 77
//     none         막지 않는다
//     seccomp 필터는 보내는 글을 보지 못하므로 netlink 로 보내는 sendto (주소 길이 12) 는 이 프로그램이 넘겨받아 글을 읽고 정한다 (SECCOMP_RET_USER_NOTIF).
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/netlink.h>
#include <linux/rtnetlink.h>
#include <linux/seccomp.h>
#include <net/if.h>
#include <poll.h>
#include <pthread.h>
#include <sched.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <sys/uio.h>
#include <sys/wait.h>
#include <unistd.h>

#ifdef FILTER

#define NR BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr))
#define ARG(n) BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, args[n]))
#define RET(v) BPF_STMT(BPF_RET | BPF_K, v)
#define CALL(nr, n, v, ret) NR, BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, nr, 0, 3), ARG(n), BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, v, 0, 1), RET(ret)

static int die(const char *what) {
    perror(what);
    exit(1);
}

static void write_file(const char *path, const char *text) {
    int fd = open(path, O_WRONLY);
    if (fd < 0 || write(fd, text, strlen(text)) < 0) exit(77);
    close(fd);
}

static void own_net(void) {
    char map[64];
    int user = geteuid() != 0;
    snprintf(map, sizeof(map), "0 %d 1", (int)geteuid());
    if (unshare(CLONE_NEWNET | (user ? CLONE_NEWUSER : 0)) != 0) exit(77);
    if (user) write_file("/proc/self/uid_map", map);
    struct ifreq ifr = { .ifr_name = "lo", .ifr_flags = IFF_UP };
    int s = socket(AF_INET, SOCK_DGRAM, 0);
    if (s < 0 || ioctl(s, SIOCSIFFLAGS, &ifr) != 0) exit(77);
    close(s);
}

// 넘겨받은 sendto 하나의 답: 막을 것이면 -EACCES, 아니면 0 (커널이 그대로 한다)
static int verdict(const struct seccomp_notif *n) {
    struct sockaddr_nl to;
    struct nlmsghdr nh;
    struct iovec here[2] = { { &to, sizeof(to) }, { &nh, sizeof(nh) } };
    struct iovec there[2] = { { (void *)n->data.args[4], sizeof(to) }, { (void *)n->data.args[1], sizeof(nh) } };
    if (process_vm_readv((pid_t)n->pid, &here[0], 1, &there[0], 1, 0) != (ssize_t)sizeof(to)) die("webrtc-filter: 주소를 읽지 못함");
    if (to.nl_family != AF_NETLINK || n->data.args[2] < sizeof(nh)) return 0;
    if (process_vm_readv((pid_t)n->pid, &here[1], 1, &there[1], 1, 0) != (ssize_t)sizeof(nh)) die("webrtc-filter: 글을 읽지 못함");
    return nh.nlmsg_type == RTM_GETLINK || nh.nlmsg_type == RTM_GETNEIGH ? -EACCES : 0;
}

static void supervise(int listener) {
    struct pollfd p = { .fd = listener, .events = POLLIN };
    // 필터를 단 프로세스가 모두 끝나면 POLLHUP
    while (poll(&p, 1, -1) >= 0 || errno == EINTR) {
        if (!(p.revents & POLLIN)) {
            if (p.revents) return;
            continue;
        }
        struct seccomp_notif n;
        memset(&n, 0, sizeof(n));
        if (ioctl(listener, SECCOMP_IOCTL_NOTIF_RECV, &n) != 0) continue; // 그새 끝난 프로세스
        struct seccomp_notif_resp r = { .id = n.id, .error = verdict(&n) };
        if (!r.error) r.flags = SECCOMP_USER_NOTIF_FLAG_CONTINUE;
        ioctl(listener, SECCOMP_IOCTL_NOTIF_SEND, &r);
    }
}

int main(int argc, char **argv) {
    if (argc < 3) return 2;
    int block = strncmp(argv[1], "android", 7) == 0, pair[2];
    if (!strcmp(argv[1], "android-net")) own_net();
    if (!block) {
        execv(argv[2], argv + 2);
        die("webrtc-filter: exec");
    }
    if (socketpair(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0, pair) != 0) die("socketpair");
    prctl(PR_SET_CHILD_SUBREAPER, 1, 0, 0, 0); // 부모를 잃은 자손의 글도 읽을 수 있게 (ptrace_scope)
    pid_t pid = fork();
    if (pid < 0) die("fork");
    char ctrl[CMSG_SPACE(sizeof(int))] = {0}, byte = 0;
    struct iovec iov = { &byte, 1 };
    struct msghdr msg = { .msg_iov = &iov, .msg_iovlen = 1, .msg_control = ctrl, .msg_controllen = sizeof(ctrl) };
    if (pid == 0) {
        struct sock_filter f[] = {
            BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch)),
            BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, AUDIT_ARCH_AARCH64, 1, 0),
            RET(SECCOMP_RET_ALLOW),
            CALL(__NR_bind, 2, sizeof(struct sockaddr_nl), SECCOMP_RET_ERRNO | EACCES),
            CALL(__NR_ioctl, 1, SIOCGIFHWADDR, SECCOMP_RET_ERRNO | EACCES),
            CALL(__NR_sendto, 5, sizeof(struct sockaddr_nl), SECCOMP_RET_USER_NOTIF),
            RET(SECCOMP_RET_ALLOW),
        };
        struct sock_fprog prog = { .len = sizeof(f) / sizeof(f[0]), .filter = f };
        if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) != 0) die("no_new_privs");
        int listener = (int)syscall(__NR_seccomp, SECCOMP_SET_MODE_FILTER, SECCOMP_FILTER_FLAG_NEW_LISTENER, &prog);
        if (listener < 0) die("webrtc-filter: seccomp");
        struct cmsghdr *c = CMSG_FIRSTHDR(&msg);
        c->cmsg_level = SOL_SOCKET;
        c->cmsg_type = SCM_RIGHTS;
        c->cmsg_len = CMSG_LEN(sizeof(int));
        memcpy(CMSG_DATA(c), &listener, sizeof(int));
        if (sendmsg(pair[1], &msg, 0) != 1) die("webrtc-filter: 넘기기");
        close(listener);
        execv(argv[2], argv + 2);
        die("webrtc-filter: exec");
    }
    close(pair[1]);
    int listener, status = 0;
    if (recvmsg(pair[0], &msg, 0) != 1 || !CMSG_FIRSTHDR(&msg)) die("webrtc-filter: 넘겨받기");
    memcpy(&listener, CMSG_DATA(CMSG_FIRSTHDR(&msg)), sizeof(int));
    signal(SIGTERM, SIG_IGN); // timeout 이 묶음 전체에 보낼 때 자식보다 먼저 죽지 않는다
    supervise(listener);
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
    return WIFEXITED(status) ? WEXITSTATUS(status) : 128 + WTERMSIG(status);
}

#else

#define WANT(ok, ...) do { if (!(ok)) { int e_ = errno; printf(__VA_ARGS__); printf(" (%d번째 줄, errno %d %s)\n", __LINE__, e_, strerror(e_)); exit(1); } } while (0)
#define LOWER_UP 0x10000u
#define CHROME_GROUPS (RTMGRP_IPV4_IFADDR | RTMGRP_IPV6_IFADDR | RTMGRP_NOTIFY | RTMGRP_LINK)
#define BUF 16384

static const struct sockaddr_nl k_kernel = { .nl_family = AF_NETLINK };

static int route_socket(void) {
    int fd = socket(AF_NETLINK, SOCK_RAW, NETLINK_ROUTE);
    WANT(fd >= 0, "NETLINK_ROUTE 소켓");
    return fd;
}

static int bind_groups(int fd, unsigned groups, unsigned pid) {
    struct sockaddr_nl nl = { .nl_family = AF_NETLINK, .nl_groups = groups, .nl_pid = pid };
    return bind(fd, (struct sockaddr *)&nl, sizeof(nl));
}

static ssize_t ask(int fd, int type, int flags, unsigned seq) {
    struct {
        struct nlmsghdr nh;
        struct rtgenmsg gen;
    } req = { .nh = { .nlmsg_len = NLMSG_LENGTH(sizeof(struct rtgenmsg)), .nlmsg_type = (unsigned short)type, .nlmsg_flags = (unsigned short)(NLM_F_REQUEST | flags), .nlmsg_seq = seq } };
    return sendto(fd, &req, req.nh.nlmsg_len, 0, (const struct sockaddr *)&k_kernel, sizeof(k_kernel));
}

struct link { int index; unsigned flags, type; char name[IF_NAMESIZE]; unsigned char mac[6]; int has_mac; };
struct addr { int index, family, prefix; unsigned char ip[16]; };
struct state { struct link links[1024]; struct addr addrs[1024]; int nl, na, done, error; };

// 글 하나(여러 토막일 수 있다)를 읽어 담는다
static void parse(struct state *s, const char *buf, ssize_t n) {
    int len = (int)n;
    for (struct nlmsghdr *nh = (struct nlmsghdr *)buf; NLMSG_OK(nh, len); nh = NLMSG_NEXT(nh, len)) {
        if (nh->nlmsg_type == NLMSG_DONE) s->done++;
        else if (nh->nlmsg_type == NLMSG_ERROR) s->error = -((struct nlmsgerr *)NLMSG_DATA(nh))->error;
        else if (nh->nlmsg_type == RTM_NEWLINK) {
            struct ifinfomsg *m = NLMSG_DATA(nh);
            struct link *l = &s->links[s->nl++];
            memset(l, 0, sizeof(*l));
            l->index = m->ifi_index, l->flags = m->ifi_flags, l->type = m->ifi_type;
            int left = (int)IFLA_PAYLOAD(nh);
            for (struct rtattr *a = IFLA_RTA(m); RTA_OK(a, left); a = RTA_NEXT(a, left)) {
                if (a->rta_type == IFLA_IFNAME) snprintf(l->name, sizeof(l->name), "%s", (char *)RTA_DATA(a));
                if (a->rta_type == IFLA_ADDRESS && RTA_PAYLOAD(a) == 6) memcpy(l->mac, RTA_DATA(a), 6), l->has_mac = 1;
            }
        } else if (nh->nlmsg_type == RTM_NEWADDR || nh->nlmsg_type == RTM_DELADDR) {
            struct ifaddrmsg *m = NLMSG_DATA(nh);
            struct addr *a = &s->addrs[s->na++];
            memset(a, 0, sizeof(*a));
            a->index = (int)m->ifa_index, a->family = m->ifa_family, a->prefix = m->ifa_prefixlen;
            int left = (int)IFA_PAYLOAD(nh), local = 0;
            for (struct rtattr *r = IFA_RTA(m); RTA_OK(r, left); r = RTA_NEXT(r, left))
                if ((r->rta_type == IFA_ADDRESS && !local) || r->rta_type == IFA_LOCAL) memcpy(a->ip, RTA_DATA(r), RTA_PAYLOAD(r)), local = r->rta_type == IFA_LOCAL;
        }
        WANT(s->nl < 1024 && s->na < 1024, "너무 많다");
    }
}

// Chrome 의 ReadMessages: 처음은 기다리고, 줄이 빌 때까지
static void read_all(struct state *s, int fd) {
    static __thread char buf[BUF] __attribute__((aligned(8)));
    for (int first = 1;; first = 0) {
        ssize_t n = recv(fd, buf, sizeof(buf), first ? 0 : MSG_DONTWAIT);
        if (n < 0 && errno == EAGAIN) return;
        WANT(n > 0, "recv");
        parse(s, buf, n);
    }
}

// Chrome 의 Init 과 DumpInitialAddressesAndWatch. 돌려주는 것: 소식을 듣는 소켓
static int track(struct state *s) {
    memset(s, 0, sizeof(*s));
    int fd = route_socket();
    WANT(bind_groups(fd, CHROME_GROUPS, 0) == 0, "bind");
    WANT(ask(fd, RTM_GETADDR, NLM_F_DUMP, 0) > 0, "RTM_GETADDR");
    read_all(s, fd);
    WANT(ask(fd, RTM_GETLINK, NLM_F_DUMP, 0) > 0, "RTM_GETLINK");
    read_all(s, fd);
    WANT(s->done == 2 && !s->error, "덤프의 끝이 둘이 아니다: 끝 %d, 오류 %d", s->done, s->error);
    return fd;
}

static struct link *link_of(struct state *s, int index) {
    for (int i = s->nl - 1; i >= 0; i--)
        if (s->links[i].index == index) return &s->links[i];
    return NULL;
}

static void list(struct state *s) {
    track(s);
    for (int i = 0; i < s->na; i++) {
        struct addr *a = &s->addrs[i];
        struct link *l = link_of(s, a->index);
        char text[INET6_ADDRSTRLEN];
        WANT(l, "장치 %d 가 목록에 없다", a->index);
        printf("link %s 0x%x\n", l->name, l->flags & (IFF_UP | IFF_LOOPBACK | IFF_POINTOPOINT | IFF_RUNNING | LOWER_UP));
        if (!(l->flags & IFF_LOOPBACK) && (l->flags & IFF_UP) && (l->flags & LOWER_UP) && (l->flags & IFF_RUNNING))
            printf("net %s %s/%d\n", l->name, inet_ntop(a->family, a->ip, text, sizeof(text)), a->prefix);
    }
}

static int count_fds(void) {
    int n = 0;
    DIR *d = opendir("/proc/self/fd");
    WANT(d, "/proc/self/fd");
    while (readdir(d)) n++;
    closedir(d);
    return n;
}

static void quiet(struct state *s) {
    int before = count_fds(), fd = track(s);
    struct pollfd p = { .fd = fd, .events = POLLIN };
    WANT(count_fds() == before + 1, "소켓 하나가 fd 를 하나보다 많이 쓴다");
    WANT(poll(&p, 1, 200) == 0, "조용하지 않다: poll 이 0x%x", p.revents);
    WANT(ask(fd, RTM_GETLINK, NLM_F_DUMP, 7) > 0 && poll(&p, 1, 1000) == 1 && (p.revents & POLLIN), "답이 와도 poll 이 깨지 않는다");
    int copy = dup(fd), links = s->nl;
    close(fd);
    s->nl = 0;
    read_all(s, copy); // 보낸 뒤 다른 번호로 옮겨 읽어도
    WANT(s->nl == links, "다시 물으니 장치가 %d 에서 %d", links, s->nl);
    close(copy);
    // 묶지 않은 소켓도 (Chrome 의 네트워크 프로세스)
    for (int i = 0; i < 2000; i++) {
        fd = route_socket();
        s->nl = 0;
        WANT(ask(fd, RTM_GETLINK, NLM_F_DUMP, 0) > 0, "%d번째 RTM_GETLINK", i);
        read_all(s, fd);
        WANT(s->nl == links, "%d번째: 장치 %d", i, s->nl);
        close(fd);
    }
    WANT(count_fds() == before, "되풀이하면 fd 가 는다");
}

static void readers(void) {
    static char want[BUF] __attribute__((aligned(8))), got[BUF] __attribute__((aligned(8)));
    struct sockaddr_nl from, me;
    socklen_t len = sizeof(me);
    int fd = route_socket();
#define LINKS() WANT(ask(fd, RTM_GETLINK, NLM_F_DUMP, 1234) > 0, "RTM_GETLINK"); memset(got, 0, sizeof(got)); memset(&from, 0xff, sizeof(from))
#define SAME(what) WANT(n == size && !memcmp(want, got, (size_t)size), what " 의 글이 다르다: %zd, 바라는 것 %zd", n, size)
    LINKS();
    ssize_t size = recv(fd, want, sizeof(want), 0), n;
    WANT(size > 0 && getsockname(fd, (struct sockaddr *)&me, &len) == 0 && me.nl_pid, "recv");
    int left = (int)size, last = 0;
    for (struct nlmsghdr *nh = (struct nlmsghdr *)want; NLMSG_OK(nh, left); nh = NLMSG_NEXT(nh, left)) {
        WANT(nh->nlmsg_seq == 1234 && nh->nlmsg_pid == me.nl_pid && (nh->nlmsg_flags & NLM_F_MULTI), "머리가 커널의 덤프와 다르다: 차례 %u, 번호 %u", nh->nlmsg_seq, nh->nlmsg_pid);
        last = nh->nlmsg_type;
    }
    WANT(last == NLMSG_DONE && left == 0, "끝이 NLMSG_DONE 이 아니다: %d, 남은 %d", last, left);

    LINKS(); len = sizeof(from);
    n = recvfrom(fd, got, sizeof(got), 0, (struct sockaddr *)&from, &len);
    SAME("recvfrom"); WANT(len == sizeof(from) && from.nl_family == AF_NETLINK && from.nl_pid == 0, "보낸 이가 커널이 아니다");

    LINKS();
    struct iovec iov = { NULL, 0 };
    struct msghdr msg = { .msg_name = &from, .msg_namelen = sizeof(from), .msg_iov = &iov, .msg_iovlen = 1 };
    n = recvmsg(fd, &msg, MSG_PEEK | MSG_TRUNC); // iproute2 는 이렇게 크기를 먼저 묻는다
    WANT(n >= size && n <= (ssize_t)sizeof(got), "MSG_PEEK 로 물은 크기 %zd 가 글 %zd 보다 작다", n, size);
    iov = (struct iovec){ got, (size_t)n };
    n = recvmsg(fd, &msg, MSG_PEEK);
    SAME("recvmsg MSG_PEEK");
    memset(got, 0, sizeof(got));
    n = recvmsg(fd, &msg, 0);
    SAME("recvmsg"); WANT(msg.msg_namelen == sizeof(from) && from.nl_pid == 0 && !(msg.msg_flags & MSG_TRUNC), "recvmsg 의 보낸 이");

    LINKS();
    n = recv(fd, got, 100, MSG_TRUNC); // 버퍼가 작으면 앞부분만, 길이는 온 글의 것
    WANT(n == size && !memcmp(want, got, 16), "MSG_TRUNC: %zd, 바라는 것 %zd", n, size);
    LINKS();
    WANT(recv(fd, got, 10, 0) == 10 && recv(fd, got, sizeof(got), MSG_DONTWAIT) == -1 && errno == EAGAIN, "아주 작은 버퍼");
}

static void asks(void) {
#define REFUSED(call, what) WANT((call) == -1 && errno == EACCES, what " 이 EACCES 가 아니다")
    REFUSED(bind_groups(route_socket(), 0, 0), "아무 소식도 청하지 않는 묶기");
    REFUSED(bind_groups(route_socket(), RTMGRP_LINK, 0), "장치의 소식만 청하는 묶기");
    REFUSED(bind_groups(route_socket(), RTMGRP_IPV4_IFADDR | RTMGRP_NEIGH, 0), "이웃까지 청하는 묶기 (Firefox)");
    REFUSED(bind_groups(route_socket(), RTMGRP_IPV4_IFADDR | RTMGRP_IPV4_ROUTE, 0), "경로까지 청하는 묶기");
    REFUSED(bind_groups(route_socket(), CHROME_GROUPS, 4242), "번호를 정한 묶기");
    REFUSED(ask(route_socket(), RTM_GETLINK, 0, 0), "덤프가 아닌 RTM_GETLINK");
    REFUSED(ask(route_socket(), RTM_GETNEIGH, NLM_F_DUMP, 0), "RTM_GETNEIGH");
    int fd = route_socket(), on = 1;
    WANT(setsockopt(fd, SOL_NETLINK, NETLINK_CAP_ACK, &on, sizeof(on)) == 0, "NETLINK_CAP_ACK");
    REFUSED(ask(fd, RTM_GETLINK, NLM_F_DUMP, 0), "NETLINK_CAP_ACK 를 켠 소켓의 RTM_GETLINK");
    fd = socket(AF_NETLINK, SOCK_RAW, NETLINK_SOCK_DIAG);
    if (fd >= 0) REFUSED(ask(fd, RTM_GETLINK, NLM_F_DUMP, 0), "다른 netlink 의 같은 번호");
    WANT(getsockname(fd, (struct sockaddr *)&(struct sockaddr_nl){0}, &(socklen_t){sizeof(struct sockaddr_nl)}) == 0, "getsockname");
}

// 장치를 물어본 적 있고 소식도 듣는 프로세스가 다른 소켓으로 받은, netlink 를 닮은 글
static void alike(struct state *s) {
    int pair[2];
    char got[512];
    struct {
        struct nlmsghdr nh;
        struct nlmsgerr err;
        char rest[128];
    } error = { .nh = { sizeof(error), NLMSG_ERROR, 0, 0, 1 }, .err = { -95, { 100, RTM_GETADDR, NLM_F_REQUEST, 0, 0 } } };
    struct {
        struct nlmsghdr nh;
        struct ifaddrmsg ifa;
    } fresh = { .nh = { sizeof(fresh), RTM_NEWADDR, 0, 0, 0 }, .ifa = { .ifa_family = AF_INET, .ifa_index = 1 } };
    track(s);
    WANT(socketpair(AF_UNIX, SOCK_DGRAM, 0, pair) == 0, "socketpair");
    send(pair[1], &error, sizeof(error), 0);
    WANT(recv(pair[0], got, sizeof(got), 0) == (ssize_t)sizeof(error) && !memcmp(got, &error, sizeof(error)), "닮은 오류 글이 바뀌었다");
    send(pair[1], &fresh, sizeof(fresh), 0);
    WANT(recv(pair[0], got, sizeof(got), 0) == (ssize_t)sizeof(fresh) && !memcmp(got, &fresh, sizeof(fresh)), "닮은 주소 글이 바뀌었다");
    // 진짜 netlink 의 진짜 오류도 그대로
    int fd = route_socket();
    WANT(ask(fd, RTM_GETADDR, 0, 5) > 0 && recv(fd, got, sizeof(got), 0) >= 36 && ((struct nlmsghdr *)got)->nlmsg_type == NLMSG_ERROR && ((struct nlmsghdr *)got)->nlmsg_seq == 5, "커널의 오류가 바뀌었다");
}

static volatile int g_stop;
static void *churn(void *unused) {
    struct state *s = malloc(sizeof(*s));
    (void)unused;
    while (!g_stop) close(track(s));
    free(s);
    return NULL;
}

static void forks(struct state *s) {
    pthread_t t[4];
    for (int i = 0; i < 4; i++) WANT(pthread_create(&t[i], NULL, churn, NULL) == 0, "스레드");
    for (int i = 0; i < 300; i++) {
        pid_t pid = fork();
        WANT(pid >= 0, "fork");
        if (pid == 0) {
            alarm(20); // 멈추면 죽는다
            close(track(s));
            _exit(0);
        }
        int status = 0;
        WANT(waitpid(pid, &status, 0) == pid && status == 0, "%d번째 자식의 끝이 0x%x", i, status);
    }
    g_stop = 1;
    for (int i = 0; i < 4; i++) pthread_join(t[i], NULL);
}

// lo 의 주소를 더하거나 지운다. 소식을 듣는 소켓이 아닌 것으로
static void change(int type, const char *ip) {
    struct {
        struct nlmsghdr nh;
        struct ifaddrmsg ifa;
        struct rtattr rta;
        struct in_addr in;
    } req = { .nh = { sizeof(req), (unsigned short)type, NLM_F_REQUEST | NLM_F_ACK | (type == RTM_NEWADDR ? NLM_F_CREATE : 0), 99, 0 },
        .ifa = { .ifa_family = AF_INET, .ifa_prefixlen = 32, .ifa_index = 1 }, .rta = { RTA_LENGTH(4), IFA_LOCAL } };
    char got[512];
    int fd = route_socket();
    inet_pton(AF_INET, ip, &req.in);
    WANT(sendto(fd, &req, sizeof(req), 0, (const struct sockaddr *)&k_kernel, sizeof(k_kernel)) > 0 && recv(fd, got, sizeof(got), 0) >= 36, "주소 바꾸기");
    errno = -((struct nlmsgerr *)NLMSG_DATA(got))->error;
    WANT(errno == 0, "주소 바꾸기 %s", ip);
    close(fd);
}

static void notify(struct state *s) {
    int fd = track(s);
    struct pollfd p = { .fd = fd, .events = POLLIN };
    struct in_addr want;
    inet_pton(AF_INET, "192.0.2.7", &want);
    for (int type = RTM_NEWADDR;; type = RTM_DELADDR) {
        s->na = s->nl = 0;
        change(type, "192.0.2.7");
        WANT(poll(&p, 1, 2000) == 1, "주소가 바뀐 소식이 없다 (%d)", type);
        read_all(s, fd);
        WANT(s->na == 1 && !memcmp(s->addrs[0].ip, &want, 4), "소식의 주소가 다르다 (%d개)", s->na);
        if (type == RTM_DELADDR) break;
        WANT(s->nl == 1 && s->links[0].index == 1 && !strcmp(s->links[0].name, "lo") && (s->links[0].flags & LOWER_UP), "새 주소에 장치가 붙지 않았다 (%d개)", s->nl);
    }
    WANT(s->nl == 0, "지운 주소에 장치가 붙었다");
    // 장치를 청하지 않은 소켓에는 붙이지 않고, 붙일 자리가 없으면 소식만
    int plain = route_socket();
    WANT(bind_groups(plain, RTMGRP_IPV4_IFADDR, 0) == 0, "bind");
    change(RTM_NEWADDR, "192.0.2.7");
    char small[120];
    ssize_t n = recv(fd, small, sizeof(small), 0);
    WANT(n > 0 && ((struct nlmsghdr *)small)->nlmsg_type == RTM_NEWADDR && ((struct nlmsghdr *)small)->nlmsg_len == (size_t)n, "자리가 없을 때의 소식: %zd", n);
    s->na = s->nl = 0;
    read_all(s, plain);
    WANT(s->na == 1 && s->nl == 0, "장치를 청하지 않았는데 붙었다");
}

// dummy 장치를 만들고 주소를 준다. 커널에 dummy 가 없으면 0
static int add_links(int count) {
    for (int i = 0; i < count; i++) {
        struct {
            struct nlmsghdr nh;
            struct ifinfomsg ifi;
            struct rtattr info;
            struct rtattr kind;
            char name[8];
        } req = { .nh = { sizeof(req), RTM_NEWLINK, NLM_F_REQUEST | NLM_F_ACK | NLM_F_CREATE | NLM_F_EXCL, 1, 0 }, .ifi = { .ifi_flags = IFF_UP, .ifi_change = IFF_UP },
            .info = { RTA_LENGTH(RTA_SPACE(6)), IFLA_LINKINFO }, .kind = { RTA_LENGTH(6), IFLA_INFO_KIND }, .name = "dummy" };
        char got[512];
        int fd = route_socket();
        WANT(sendto(fd, &req, sizeof(req), 0, (const struct sockaddr *)&k_kernel, sizeof(k_kernel)) > 0 && recv(fd, got, sizeof(got), 0) >= 36, "장치 만들기");
        close(fd);
        int error = -((struct nlmsgerr *)NLMSG_DATA(got))->error;
        if (error == EOPNOTSUPP && i == 0) return 0;
        errno = error;
        WANT(error == 0, "%d번째 장치 만들기", i);
        struct ifreq ifr = {0};
        snprintf(ifr.ifr_name, sizeof(ifr.ifr_name), "dummy%d", i);
        struct sockaddr_in *sin = (struct sockaddr_in *)&ifr.ifr_addr;
        sin->sin_family = AF_INET;
        sin->sin_addr.s_addr = htonl(0xc6120001u + (unsigned)i * 256); // 198.18.i.1
        fd = socket(AF_INET, SOCK_DGRAM, 0);
        WANT(ioctl(fd, SIOCSIFADDR, &ifr) == 0, "%s 의 주소", ifr.ifr_name);
        close(fd);
    }
    return 1;
}

static void many(struct state *s) {
    if (!add_links(200)) exit(77);
    close(track(s));
    WANT(s->nl == 201, "장치 201개 가운데 %d개", s->nl);
    for (int i = 0; i < s->na; i++) WANT(link_of(s, s->addrs[i].index), "장치 %d 가 없다", s->addrs[i].index);
}

int main(int argc, char **argv) {
    const char *what = argc > 1 ? argv[1] : "";
    static struct state s;
    setvbuf(stdout, NULL, _IONBF, 0);
    if (!strcmp(what, "list")) list(&s);
    else if (!strcmp(what, "mac")) {
        close(track(&s));
        for (int i = 0; i < s.nl; i++) {
            unsigned char *m = s.links[i].mac;
            if (s.links[i].has_mac) printf("mac %s %u %02x:%02x:%02x:%02x:%02x:%02x\n", s.links[i].name, s.links[i].type, m[0], m[1], m[2], m[3], m[4], m[5]);
        }
    } else if (!strcmp(what, "refused") || !strcmp(what, "wine")) {
        REFUSED(bind_groups(route_socket(), CHROME_GROUPS, 0), "묶기");
        REFUSED(ask(route_socket(), RTM_GETLINK, NLM_F_DUMP, 0), "RTM_GETLINK");
        WANT(ask(route_socket(), RTM_GETADDR, NLM_F_DUMP, 0) > 0, "RTM_GETADDR 까지 막혔다");
    } else if (!strcmp(what, "asks")) asks();
    else if (!strcmp(what, "readers")) readers();
    else if (!strcmp(what, "quiet")) quiet(&s);
    else if (!strcmp(what, "alike")) alike(&s);
    else if (!strcmp(what, "fork")) forks(&s);
    else if (!strcmp(what, "notify")) notify(&s);
    else if (!strcmp(what, "many")) many(&s);
    else return 2;
    return 0;
}

#endif
