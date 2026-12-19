// ifaddrs-test.sh 가 훅 아래에서 띄우는 프로그램 (pocketop/ifaddrs.c, F-174). 두 번 빌드한다:
//   ifaddrs-test <할 일>: dump (getifaddrs 의 IPv4·IPv6 항목과 if_nameindex 를 한 줄씩), hw (장치마다 SIOCGIFHWADDR 의 종류),
//     mac (장치마다 SIOCGIFHWADDR 의 종류와 주소), route (/proc/net/route 의 줄마다 장치·목적지·게이트웨이·플래그·메트릭·마스크),
//     sys (장치마다 /sys/class/net/<장치>/carrier 와 address: Wine 처럼 fopen "r" 로),
//     memory (되풀이해도 메모리가 늘지 않는지)
//   -DFILTER -static 으로 ifaddrs-filter <막기> <프로그램> [인자…]: seccomp 필터를 달고 프로그램을 띄운다. 훅의 prctl 은 필터를 달지 못하게 해서
//     훅이 올라오기 전에 단다. 막기: android (NETLINK_ROUTE 의 bind 와 SIOCGIFHWADDR 가 EACCES: 폰의 SELinux 흉내) |
//     nonetlink (android 에 더해 netlink 소켓도 EACCES) | noroute (android 에 더해 훅이 /proc/net/route 를 여는 꼴의 openat 이 EACCES:
//     훅만 O_RDONLY|O_CLOEXEC|O_NOCTTY 로 연다) | none. bind 의 주소 길이가 12(sockaddr_nl)인 것만 막으면 netlink 의 bind 만 막힌다.
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <ifaddrs.h>
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <net/if.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <unistd.h>

#define DENY BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ERRNO | EACCES)
#define NR BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr))
#define ARG(n) BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, args[n]))
// 시스템 콜 nr 의 인자 n 이 v 면 then 으로 끝낸다
#define CALL(nr, n, v, then) NR, BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, nr, 0, 3), ARG(n), BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, v, 0, 1), then

#ifdef FILTER
static void block(const char *how) {
    if (strcmp(how, "none") == 0) return;
    int netlink = strcmp(how, "nonetlink") == 0, route = strcmp(how, "noroute") == 0;
    struct sock_filter f[] = {
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch)),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, AUDIT_ARCH_AARCH64, 1, 0),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
        CALL(__NR_bind, 2, 12, DENY),
        CALL(__NR_ioctl, 1, SIOCGIFHWADDR, DENY),
        CALL(__NR_openat, 2, O_RDONLY | O_CLOEXEC | O_NOCTTY, BPF_STMT(BPF_RET | BPF_K, route ? SECCOMP_RET_ERRNO | EACCES : SECCOMP_RET_ALLOW)),
        CALL(__NR_socket, 0, AF_NETLINK, BPF_STMT(BPF_RET | BPF_K, netlink ? SECCOMP_RET_ERRNO | EACCES : SECCOMP_RET_ALLOW)),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
    };
    struct sock_fprog prog = { .len = sizeof(f) / sizeof(f[0]), .filter = f };
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) || prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &prog)) {
        perror("seccomp");
        exit(1);
    }
}

int main(int argc, char **argv) {
    if (argc < 3) return 2;
    block(argv[1]);
    execv(argv[2], argv + 2);
    perror("ifaddrs-filter: exec");
    return 127;
}

#else

static const char *text(const struct sockaddr *sa, char *buf) {
    if (!sa) return "-";
    if (sa->sa_family == AF_INET) return inet_ntop(AF_INET, &((const struct sockaddr_in *)sa)->sin_addr, buf, INET6_ADDRSTRLEN);
    if (sa->sa_family != AF_INET6) return "?";
    const struct sockaddr_in6 *s6 = (const struct sockaddr_in6 *)sa;
    inet_ntop(AF_INET6, &s6->sin6_addr, buf, INET6_ADDRSTRLEN);
    if (s6->sin6_scope_id) sprintf(buf + strlen(buf), "%%%u", s6->sin6_scope_id);
    return buf;
}

static int prefix(const struct sockaddr *sa) {
    if (!sa) return -1;
    const unsigned char *b = sa->sa_family == AF_INET ? (const unsigned char *)&((const struct sockaddr_in *)sa)->sin_addr
                                                      : (const unsigned char *)&((const struct sockaddr_in6 *)sa)->sin6_addr;
    int n = 0, len = sa->sa_family == AF_INET ? 4 : 16;
    for (int i = 0; i < len; i++)
        for (int bit = 7; bit >= 0; bit--) n += b[i] >> bit & 1;
    return n;
}

#define FLAGS (IFF_UP | IFF_RUNNING | IFF_LOOPBACK | IFF_BROADCAST | IFF_POINTOPOINT | IFF_MULTICAST | IFF_NOARP)

static int dump(void) {
    struct ifaddrs *all;
    if (getifaddrs(&all) != 0) {
        printf("getifaddrs: %s\n", strerror(errno));
        return 1;
    }
    for (struct ifaddrs *a = all; a; a = a->ifa_next) {
        if (!a->ifa_addr || (a->ifa_addr->sa_family != AF_INET && a->ifa_addr->sa_family != AF_INET6)) continue;
        char b1[INET6_ADDRSTRLEN + 16], b2[INET6_ADDRSTRLEN + 16];
        int other = a->ifa_flags & (IFF_BROADCAST | IFF_POINTOPOINT) ? 1 : 0;
        printf("addr %s %s/%d %s flags=%#x\n", a->ifa_name, text(a->ifa_addr, b1), prefix(a->ifa_netmask),
               other ? text(a->ifa_broadaddr, b2) : "-", a->ifa_flags & FLAGS);
    }
    freeifaddrs(all);
    struct if_nameindex *ni = if_nameindex();
    if (!ni) {
        printf("if_nameindex: %s\n", strerror(errno));
        return 1;
    }
    for (struct if_nameindex *p = ni; p->if_index; p++) printf("index %u %s %u\n", p->if_index, p->if_name, if_nametoindex(p->if_name));
    if_freenameindex(ni);
    return 0;
}

static int hw(void) {
    struct if_nameindex *ni = if_nameindex();
    int fd = socket(AF_INET, SOCK_DGRAM, 0);
    if (!ni || fd < 0) return 1;
    for (struct if_nameindex *p = ni; p->if_index; p++) {
        struct ifreq ifr;
        memset(&ifr, 0, sizeof(ifr));
        snprintf(ifr.ifr_name, sizeof(ifr.ifr_name), "%s", p->if_name);
        int flags = ioctl(fd, SIOCGIFFLAGS, &ifr) == 0 ? ifr.ifr_flags : 0;
        if (ioctl(fd, SIOCGIFHWADDR, &ifr) == 0) {
            int zero = 1;
            for (int i = 0; i < 6; i++) zero &= ifr.ifr_hwaddr.sa_data[i] == 0;
            printf("hw %s %d %s flags=%#x\n", p->if_name, ifr.ifr_hwaddr.sa_family, zero ? "zero" : "set", flags & FLAGS);
        } else {
            printf("hw %s %s flags=%#x\n", p->if_name, strerror(errno), flags & FLAGS);
        }
    }
    if_freenameindex(ni);
    close(fd);
    return 0;
}

static int mac(void) {
    struct if_nameindex *ni = if_nameindex();
    int fd = socket(AF_INET, SOCK_DGRAM, 0);
    if (!ni || fd < 0) return 1;
    for (struct if_nameindex *p = ni; p->if_index; p++) {
        struct ifreq ifr;
        memset(&ifr, 0, sizeof(ifr));
        snprintf(ifr.ifr_name, sizeof(ifr.ifr_name), "%s", p->if_name);
        if (ioctl(fd, SIOCGIFHWADDR, &ifr) != 0) continue;
        const unsigned char *m = (const unsigned char *)ifr.ifr_hwaddr.sa_data;
        printf("mac %s %d %02x:%02x:%02x:%02x:%02x:%02x\n", p->if_name, ifr.ifr_hwaddr.sa_family, m[0], m[1], m[2], m[3], m[4], m[5]);
    }
    if_freenameindex(ni);
    close(fd);
    return 0;
}

static void sys_line(const char *name, const char *what) {
    char path[128], line[64] = "";
    snprintf(path, sizeof(path), "/sys/class/net/%s/%s", name, what);
    FILE *f = fopen(path, "r");
    if (!f) {
        printf("sys %s %s %s\n", name, what, strerror(errno));
        return;
    }
    if (!fgets(line, sizeof(line), f)) snprintf(line, sizeof(line), "%s", strerror(errno));
    line[strcspn(line, "\n")] = 0;
    printf("sys %s %s %s\n", name, what, line);
    fclose(f);
}

static int sys(void) {
    struct if_nameindex *ni = if_nameindex();
    if (!ni) return 1;
    for (struct if_nameindex *p = ni; p->if_index; p++) {
        sys_line(p->if_name, "carrier");
        sys_line(p->if_name, "address");
    }
    if_freenameindex(ni);
    return 0;
}

static int route(void) {
    // noroute 가 막는 꼴로 연다: 훅 없이 막혔음을 보이려고. 훅의 fopen·open 은 같은 open_proc_status 를 지난다
    int fd = open("/proc/net/route", O_RDONLY | O_CLOEXEC | O_NOCTTY);
    FILE *f = fd >= 0 ? fdopen(fd, "r") : NULL;
    if (!f) {
        printf("route: %s\n", strerror(errno));
        return 1;
    }
    char line[512], name[64];
    unsigned int dst, gw, flags, refs, use, mask;
    int metric;
    if (!fgets(line, sizeof(line), f) || strncmp(line, "Iface\t", 6) != 0) printf("route: 머리 줄이 다르다\n");
    while (fgets(line, sizeof(line), f)) {
        if (sscanf(line, "%63s %x %x %x %u %u %d %x", name, &dst, &gw, &flags, &refs, &use, &metric, &mask) != 8) printf("route: 읽지 못한 줄 %s", line);
        else printf("route %s %08X %08X %04X %d %08X\n", name, dst, gw, flags, metric, mask);
    }
    fclose(f);
    return 0;
}

static long rss(void) {
    long pages = 0, resident = 0;
    FILE *f = fopen("/proc/self/statm", "r");
    if (f) {
        if (fscanf(f, "%ld %ld", &pages, &resident) != 2) resident = 0;
        fclose(f);
    }
    return resident * sysconf(_SC_PAGESIZE);
}

static int memory(void) {
    long before = 0;
    for (int i = 0; i < 3000; i++) {
        if (i == 100) before = rss();
        struct ifaddrs *all;
        if (getifaddrs(&all) != 0) return 1;
        freeifaddrs(all);
        struct if_nameindex *ni = if_nameindex();
        if (!ni) return 1;
        if_freenameindex(ni);
    }
    long grew = rss() - before;
    if (grew > 512 * 1024) {
        printf("메모리가 %ld KB 늘었다\n", grew / 1024);
        return 1;
    }
    return 0;
}

int main(int argc, char **argv) {
    if (argc != 2) return 2;
    if (strcmp(argv[1], "dump") == 0) return dump();
    if (strcmp(argv[1], "hw") == 0) return hw();
    if (strcmp(argv[1], "memory") == 0) return memory();
    if (strcmp(argv[1], "route") == 0) return route();
    if (strcmp(argv[1], "mac") == 0) return mac();
    if (strcmp(argv[1], "sys") == 0) return sys();
    return 2;
}
#endif
