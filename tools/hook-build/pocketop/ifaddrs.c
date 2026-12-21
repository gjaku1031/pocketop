// Pocketop: 상류에 없는 고침 (F-174). 안드로이드가 netlink 의 망 장치 목록을 막아도 getifaddrs·if_nameindex 가 장치를 돌려준다.
// 목록: docs/UPSTREAM.md U-14 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고, patches/pocketop-ifaddrs.patch 가 부르는 줄을 단다. 시험은 test/ifaddrs-test.sh.
//
// 왜: 앱(targetSdk 28)은 SELinux 의 untrusted_app_27 이다. 안드로이드 13 부터 그 도메인은 NETLINK_ROUTE 소켓을 bind 하지 못하고
//   RTM_GETLINK 도 보내지 못한다 (nlmsg_readpriv, b/141455849). glibc 의 getifaddrs·if_nameindex 는 bind 한 뒤 RTM_GETLINK 를 보내므로
//   EACCES 로 끝난다. Wine 의 nsiproxy 는 if_nameindex 로 장치 표를 만들어, GetAdaptersInfo 가 빈 목록을 주고 카카오톡은 망이 없다며 기다린다.
// 어떻게: 진짜 함수가 EACCES·EPERM 으로 실패할 때만 아래 길을 차례로 간다. bionic 의 getifaddrs 가 앱에게 하는 것과 같다.
//   1. bind 없이 RTM_GETADDR 만 보낸다 (nlmsg_read 는 앱도 된다). 이름은 SIOCGIFNAME, 플래그는 SIOCGIFFLAGS 로 (둘 다 앱에 열린 ioctl).
//   2. netlink 가 아예 안 되면 SIOCGIFCONF 로 IPv4 주소가 있는 장치만.
//   주소가 없는 장치와 AF_PACKET 항목(MAC, 통계)은 없다. 안드로이드가 앱에게 주지 않는 것이다.
// SIOCGIFHWADDR 도 앱에게 막혀(EACCES) Wine 은 lo 를 루프백으로 알아보지 못하고 망 장치처럼 내놓는다. 그래서 그것이 막히면 플래그로
//   장치의 종류를 답한다: 루프백이면 ARPHRD_LOOPBACK 에 0 주소, 브로드캐스트를 하는 장치(Wi-Fi·이더넷)면 ARPHRD_ETHER 에 지어낸 고정 MAC
//   (아래 "고정 MAC"). 나머지는 그대로 EACCES.
// 같은 까닭으로 막힌 /sys/class/net/<장치>/carrier·address 와 /proc/net/route 도 메모리 파일로 준다 (아래).
// 메모리는 glibc 와 같은 꼴로 잡는다: freeifaddrs 는 맨 앞 항목 하나를 free 하고, if_freenameindex 는 이름마다 free 한 뒤 배열을 free 한다.

#ifndef DDNATV_HOST_TEST

#include <ctype.h>
#include <ifaddrs.h>
#include <linux/netlink.h>
#include <linux/rtnetlink.h>
#include <net/if_arp.h>
#include <net/route.h>
#include <sys/ioctl.h>

struct pif_entry {
    unsigned int index, flags;
    int family;
    unsigned char prefix;
    char name[IF_NAMESIZE];
    unsigned char addr[16], other[16];
    int has_other; // other: IPv4 의 브로드캐스트 주소나 점대점의 맞은편
};

struct pif_list {
    struct pif_entry *v;
    size_t n, cap;
};

static int pif_denied(int err) { return err == EACCES || err == EPERM; }

static struct pif_entry *pif_add(struct pif_list *l) {
    if (l->n == l->cap) {
        size_t cap = l->cap ? l->cap * 2 : 16;
        struct pif_entry *v = realloc(l->v, cap * sizeof(*v));
        if (!v) return NULL;
        l->v = v;
        l->cap = cap;
    }
    struct pif_entry *e = &l->v[l->n++];
    memset(e, 0, sizeof(*e));
    return e;
}

static int pif_inet_socket(void) {
    int fd = socket(AF_INET, SOCK_DGRAM | SOCK_CLOEXEC, 0);
    return fd >= 0 ? fd : socket(AF_INET6, SOCK_DGRAM | SOCK_CLOEXEC, 0);
}

// 이름과 플래그를 채운다. 이름을 모르면 (그새 사라진 장치) 0
static int pif_fill_link(int sock, struct pif_entry *e) {
    struct ifreq ifr;
    memset(&ifr, 0, sizeof(ifr));
    if (!e->name[0]) {
        ifr.ifr_ifindex = (int)e->index;
        if (ioctl(sock, SIOCGIFNAME, &ifr) != 0) return 0;
        memcpy(e->name, ifr.ifr_name, IF_NAMESIZE);
        e->name[IF_NAMESIZE - 1] = '\0';
    }
    memcpy(ifr.ifr_name, e->name, IF_NAMESIZE);
    if (ioctl(sock, SIOCGIFFLAGS, &ifr) == 0) e->flags = (unsigned short)ifr.ifr_flags;
    return 1;
}

// 길 1: bind 하지 않은 netlink 소켓으로 RTM_GETADDR 를 덤프한다. 실패면 -1
static int pif_from_netlink(struct pif_list *l, int sock) {
    int fd = socket(AF_NETLINK, SOCK_RAW | SOCK_CLOEXEC, NETLINK_ROUTE);
    if (fd < 0) return -1;
    struct {
        struct nlmsghdr nh;
        struct ifaddrmsg ifa;
    } req;
    memset(&req, 0, sizeof(req));
    req.nh.nlmsg_len = sizeof(req);
    req.nh.nlmsg_type = RTM_GETADDR;
    req.nh.nlmsg_flags = NLM_F_REQUEST | NLM_F_DUMP;
    req.nh.nlmsg_seq = (unsigned int)time(NULL);
    req.ifa.ifa_family = AF_UNSPEC;
    struct sockaddr_nl kernel = { .nl_family = AF_NETLINK };
    size_t size = 65536;
    char *buf = malloc(size);
    int rc = -1;
    if (!buf || sendto(fd, &req, sizeof(req), 0, (struct sockaddr *)&kernel, sizeof(kernel)) != (ssize_t)sizeof(req)) goto out;
    for (;;) {
        struct sockaddr_nl from;
        struct iovec iov = { buf, size };
        struct msghdr msg = { .msg_name = &from, .msg_namelen = sizeof(from), .msg_iov = &iov, .msg_iovlen = 1 };
        ssize_t got = recvmsg(fd, &msg, 0);
        if (got < 0 && errno == EINTR) continue;
        if (got <= 0 || (msg.msg_flags & MSG_TRUNC)) goto out;
        if (from.nl_pid != 0) continue; // 커널이 보낸 것만
        int len = (int)got;
        for (struct nlmsghdr *nh = (struct nlmsghdr *)buf; NLMSG_OK(nh, len); nh = NLMSG_NEXT(nh, len)) {
            if (nh->nlmsg_seq != req.nh.nlmsg_seq) continue;
            if (nh->nlmsg_type == NLMSG_DONE) {
                rc = 0;
                goto out;
            }
            if (nh->nlmsg_type == NLMSG_ERROR) goto out;
            if (nh->nlmsg_type != RTM_NEWADDR) continue;
            struct ifaddrmsg *ifa = NLMSG_DATA(nh);
            size_t alen = ifa->ifa_family == AF_INET ? 4 : ifa->ifa_family == AF_INET6 ? 16 : 0;
            if (alen == 0) continue;
            const unsigned char *address = NULL, *local = NULL, *broadcast = NULL;
            const char *label = NULL;
            int rlen = (int)IFA_PAYLOAD(nh);
            for (struct rtattr *rta = IFA_RTA(ifa); RTA_OK(rta, rlen); rta = RTA_NEXT(rta, rlen)) {
                size_t plen = RTA_PAYLOAD(rta);
                const void *p = RTA_DATA(rta);
                if (rta->rta_type == IFA_ADDRESS && plen >= alen) address = p;
                else if (rta->rta_type == IFA_LOCAL && plen >= alen) local = p;
                else if (rta->rta_type == IFA_BROADCAST && plen >= alen) broadcast = p;
                else if (rta->rta_type == IFA_LABEL && plen > 0 && memchr(p, '\0', plen)) label = p;
            }
            // glibc 와 같다: IFA_LOCAL 이 있으면 그것이 제 주소이고 IFA_ADDRESS 는 맞은편이다 (점대점이 아니면 같은 값). 브로드캐스트가 있으면 그것을 쓴다
            const unsigned char *own = local ? local : address;
            if (!own) continue;
            struct pif_entry *e = pif_add(l);
            if (!e) goto out;
            e->index = ifa->ifa_index;
            e->family = ifa->ifa_family;
            e->prefix = ifa->ifa_prefixlen;
            memcpy(e->addr, own, alen);
            const unsigned char *other = broadcast ? broadcast : local ? address : NULL;
            if (other) {
                memcpy(e->other, other, alen);
                e->has_other = 1;
            }
            // IPv4 의 꼬리표는 별칭(eth0:1)까지 담은 이름이다. glibc 도 이것을 쓴다
            if (label && e->family == AF_INET && strlen(label) < IF_NAMESIZE) strcpy(e->name, label);
            if (!pif_fill_link(sock, e)) l->n--;
        }
    }
out:
    if (rc != 0) l->n = 0;
    free(buf);
    close(fd);
    return rc;
}

// 길 2: SIOCGIFCONF. IPv4 주소가 있는 장치만 나온다
static int pif_from_ifconf(struct pif_list *l, int sock) {
    struct ifconf ifc;
    char *buf = NULL;
    for (size_t size = 4096; size <= (1u << 20); size *= 2) {
        char *grown = realloc(buf, size);
        if (!grown) break;
        buf = grown;
        ifc.ifc_len = (int)size;
        ifc.ifc_buf = buf;
        if (ioctl(sock, SIOCGIFCONF, &ifc) != 0) break;
        if ((size_t)ifc.ifc_len + sizeof(struct ifreq) > size) continue; // 다 담겼는지 모른다
        for (struct ifreq *r = (struct ifreq *)buf; (char *)(r + 1) <= buf + ifc.ifc_len; r++) {
            if (r->ifr_addr.sa_family != AF_INET) continue;
            struct pif_entry *e = pif_add(l);
            if (!e) {
                free(buf);
                return -1;
            }
            memcpy(e->name, r->ifr_name, IF_NAMESIZE);
            e->name[IF_NAMESIZE - 1] = '\0';
            e->family = AF_INET;
            memcpy(e->addr, &((struct sockaddr_in *)&r->ifr_addr)->sin_addr, 4);
            struct ifreq q;
            memset(&q, 0, sizeof(q));
            memcpy(q.ifr_name, e->name, IF_NAMESIZE);
            if (ioctl(sock, SIOCGIFINDEX, &q) != 0) {
                l->n--;
                continue;
            }
            e->index = (unsigned int)q.ifr_ifindex;
            pif_fill_link(sock, e);
            if (ioctl(sock, SIOCGIFNETMASK, &q) == 0) {
                uint32_t mask = ntohl(((struct sockaddr_in *)&q.ifr_netmask)->sin_addr.s_addr);
                while (mask & 0x80000000u) {
                    e->prefix++;
                    mask <<= 1;
                }
            }
            unsigned long other = e->flags & IFF_BROADCAST ? SIOCGIFBRDADDR : e->flags & IFF_POINTOPOINT ? SIOCGIFDSTADDR : 0;
            if (other && ioctl(sock, other, &q) == 0 && q.ifr_addr.sa_family == AF_INET) {
                memcpy(e->other, &((struct sockaddr_in *)&q.ifr_addr)->sin_addr, 4);
                e->has_other = 1;
            }
        }
        free(buf);
        return 0;
    }
    free(buf);
    return -1;
}

// 둘 다 안 되면 -1 이고 errno 는 그대로 (부른 쪽이 진짜 함수의 errno 를 돌려준다)
static int pif_collect(struct pif_list *l) {
    int saved = errno, sock = pif_inet_socket();
    if (sock < 0) {
        errno = saved;
        return -1;
    }
    int rc = pif_from_netlink(l, sock);
    if (rc != 0) rc = pif_from_ifconf(l, sock);
    close(sock);
    errno = saved;
    return rc;
}

static void pif_sockaddr(struct sockaddr_storage *ss, int family, const unsigned char *addr, unsigned int index) {
    memset(ss, 0, sizeof(*ss));
    if (family == AF_INET) {
        struct sockaddr_in *sin = (struct sockaddr_in *)ss;
        sin->sin_family = AF_INET;
        memcpy(&sin->sin_addr, addr, 4);
        return;
    }
    struct sockaddr_in6 *sin6 = (struct sockaddr_in6 *)ss;
    sin6->sin6_family = AF_INET6;
    memcpy(&sin6->sin6_addr, addr, 16);
    if (IN6_IS_ADDR_LINKLOCAL(&sin6->sin6_addr) || IN6_IS_ADDR_MC_LINKLOCAL(&sin6->sin6_addr)) sin6->sin6_scope_id = index;
}

static void pif_mask(struct sockaddr_storage *ss, int family, unsigned char prefix) {
    unsigned char bytes[16] = {0};
    unsigned int max = family == AF_INET ? 32 : 128;
    if (prefix > max) prefix = (unsigned char)max;
    for (unsigned int i = 0; i < prefix; i++) bytes[i / 8] |= (unsigned char)(0x80 >> (i % 8));
    pif_sockaddr(ss, family, bytes, 0);
}

struct pif_out {
    struct ifaddrs ifa;
    struct sockaddr_storage addr, mask, other;
    char name[IF_NAMESIZE];
};

static int pif_getifaddrs(struct ifaddrs **ifap) {
    struct pif_list l = {0};
    if (pif_collect(&l) != 0) {
        free(l.v);
        return -1;
    }
    if (l.n == 0) { // 켜진 장치가 없다. glibc 도 빈 목록으로 답한다
        free(l.v);
        *ifap = NULL;
        return 0;
    }
    struct pif_out *out = calloc(l.n, sizeof(*out)); // 한 덩어리: freeifaddrs 가 맨 앞을 free 한다
    if (!out) {
        free(l.v);
        errno = ENOMEM;
        return -1;
    }
    for (size_t i = 0; i < l.n; i++) {
        struct pif_entry *e = &l.v[i];
        struct pif_out *o = &out[i];
        memcpy(o->name, e->name, IF_NAMESIZE);
        pif_sockaddr(&o->addr, e->family, e->addr, e->index);
        pif_mask(&o->mask, e->family, e->prefix);
        o->ifa.ifa_next = i + 1 < l.n ? &out[i + 1].ifa : NULL;
        o->ifa.ifa_name = o->name;
        o->ifa.ifa_flags = e->flags;
        o->ifa.ifa_addr = (struct sockaddr *)&o->addr;
        o->ifa.ifa_netmask = (struct sockaddr *)&o->mask;
        if (e->has_other) {
            pif_sockaddr(&o->other, e->family, e->other, e->index);
            o->ifa.ifa_broadaddr = (struct sockaddr *)&o->other;
        }
    }
    free(l.v);
    *ifap = &out[0].ifa;
    return 0;
}

static struct if_nameindex *pif_nameindex(void) {
    struct pif_list l = {0};
    if (pif_collect(&l) != 0) {
        free(l.v);
        return NULL;
    }
    struct if_nameindex *out = calloc(l.n + 1, sizeof(*out));
    size_t n = 0;
    int sock = out ? pif_inet_socket() : -1;
    for (size_t i = 0; sock >= 0 && i < l.n; i++) {
        int seen = 0;
        for (size_t j = 0; j < n && !seen; j++) seen = out[j].if_index == l.v[i].index;
        if (seen) continue;
        // 별칭(eth0:1)이 아닌 장치 이름으로
        struct ifreq ifr;
        memset(&ifr, 0, sizeof(ifr));
        ifr.ifr_ifindex = (int)l.v[i].index;
        const char *name = ioctl(sock, SIOCGIFNAME, &ifr) == 0 ? ifr.ifr_name : l.v[i].name;
        if (!(out[n].if_name = strndup(name, IF_NAMESIZE - 1))) {
            if_freenameindex(out);
            out = NULL;
            break;
        }
        out[n++].if_index = l.v[i].index;
    }
    if (sock >= 0) close(sock);
    free(l.v);
    if (!out) errno = ENOMEM;
    return out;
}

int getifaddrs(struct ifaddrs **ifap) {
    static int (*real)(struct ifaddrs **);
    if (!real) real = (int (*)(struct ifaddrs **))dlsym(RTLD_NEXT, "getifaddrs");
    int rc = real ? real(ifap) : -1;
    if (rc == 0 || !pif_denied(errno)) return rc;
    int err = errno;
    if (pif_getifaddrs(ifap) == 0) return 0;
    errno = err;
    return -1;
}

struct if_nameindex *if_nameindex(void) {
    static struct if_nameindex *(*real)(void);
    if (!real) real = (struct if_nameindex * (*)(void)) dlsym(RTLD_NEXT, "if_nameindex");
    struct if_nameindex *r = real ? real() : NULL;
    if (r || !pif_denied(errno)) return r;
    int err = errno;
    r = pif_nameindex();
    if (!r) errno = err;
    return r;
}

// ================= 고정 MAC (F-174) =================
// 안드로이드는 앱에게 장치의 MAC 을 주지 않는다 (SIOCGIFHWADDR·/sys/class/net/*/address 가 막힘). 0 으로 답하면 Wine 의 GetAdaptersInfo 의
//   MAC 이 0 이 되고, MAC 으로 기기를 알아보는 윈도우 프로그램(사용권·기기 등록)이 걸릴 수 있다.
// 진짜 MAC 은 쓰지 않는다: 앱이 읽을 수 없고, 읽을 수 있어도 남에게 기기를 알리는 값이다. 대신 설치마다 고정된 지어낸 주소를 준다:
//   게스트의 /etc/machine-id (데스크탑이 처음 뜰 때 무작위로 만든다, pocketop-desktop.sh) 와 장치 이름의 해시.
//   첫 바이트의 아래 두 비트는 '로컬 관리 · 유니캐스트' (02) 라 어느 제조사의 주소와도 겹치지 않는다.
//   우분투를 다시 깔면 machine-id 가 바뀌어 주소도 바뀐다. machine-id 가 아직 없으면 0 주소 (전과 같다).
#define PIF_MACHINE_ID "/etc/machine-id"

static uint64_t pif_mix(uint64_t h, const char *s, size_t n) { // FNV-1a
    for (size_t i = 0; i < n; i++) h = (h ^ (unsigned char)s[i]) * 0x100000001b3ull;
    return h;
}

// 0 이면 mac 에 주소. machine-id 를 읽지 못하면 -1
static int pif_fake_mac(const char *ifname, unsigned char mac[6]) {
    char host[PATH_MAX], id[64];
    const char *path = rewrite_path_in_root(PIF_MACHINE_ID, host, sizeof(host));
    long fd = path ? raw_open_read(path) : -1;
    if (fd < 0) return -1;
    long n = raw_read_fd(fd, id, sizeof(id));
    raw_close_fd(fd);
    if (n < 32) return -1;
    for (int i = 0; i < 32; i++)
        if (!isxdigit((unsigned char)id[i])) return -1;
    uint64_t h = pif_mix(0xcbf29ce484222325ull, "pocketop-mac", 13);
    h = pif_mix(h, id, 32);
    h = pif_mix(h, ifname, strnlen(ifname, IF_NAMESIZE));
    h ^= h >> 33; h *= 0xff51afd7ed558ccdull; h ^= h >> 33; h *= 0xc4ceb9fe1a85ec53ull; h ^= h >> 33; // 고르게 (murmur3 의 끝)
    for (int i = 0; i < 6; i++) mac[i] = (unsigned char)(h >> (8 * i));
    mac[0] = (unsigned char)((mac[0] & 0xfc) | 0x02);
    return 0;
}

// 막힌 SIOCGIFHWADDR 대신 쓸 종류와 주소, 그리고 플래그. 플래그를 못 읽으면 -1.
// 종류를 모르는 장치(점대점 등)는 *type 이 -1 이다 (SIOCGIFHWADDR 는 막힌 그대로)
static int pif_link(int fd, const char *ifname, int *type, unsigned char mac[6], unsigned int *flags) {
    struct ifreq q;
    memset(&q, 0, sizeof(q));
    memcpy(q.ifr_name, ifname, strnlen(ifname, IF_NAMESIZE - 1));
    int (*real)(int, unsigned long, ...) = (int (*)(int, unsigned long, ...))dlsym(RTLD_NEXT, "ioctl");
    if (!real || real(fd, SIOCGIFFLAGS, &q) != 0) return -1;
    if (flags) *flags = (unsigned short)q.ifr_flags;
    memset(mac, 0, 6);
    *type = -1;
    if (q.ifr_flags & IFF_LOOPBACK) *type = ARPHRD_LOOPBACK;
    else if ((q.ifr_flags & IFF_BROADCAST) && !(q.ifr_flags & IFF_POINTOPOINT)) {
        *type = ARPHRD_ETHER;
        pif_fake_mac(q.ifr_name, mac);
    }
    return 0;
}

// camera.c 의 ioctl 이 부른다: SIOCGIFHWADDR 가 막혔을 때(EACCES) 종류와 지어낸 주소로 답한다. 답하지 못하면 -1 과 EACCES
static int pif_hwaddr(int fd, void *arg) {
    struct ifreq *ifr = arg;
    char name[IF_NAMESIZE];
    memcpy(name, ifr->ifr_name, IF_NAMESIZE);
    name[IF_NAMESIZE - 1] = '\0';
    int type;
    unsigned char mac[6];
    if (pif_link(fd, name, &type, mac, NULL) != 0 || type < 0) {
        errno = EACCES;
        return -1;
    }
    memset(&ifr->ifr_hwaddr, 0, sizeof(ifr->ifr_hwaddr));
    ifr->ifr_hwaddr.sa_family = (sa_family_t)type;
    memcpy(ifr->ifr_hwaddr.sa_data, mac, 6);
    return 0;
}

// ================= 경로 표 /proc/net/route (F-174) =================
// 앱은 /proc/net/* 도 못 읽는다 (F-08). Wine 의 nsiproxy 는 이 파일로 경로 표를 만들고 GetAdaptersInfo 의 기본 게이트웨이를 거기서 채운다.
//   비면 카카오톡은 망이 없다며 10초마다 GetAdaptersInfo 를 다시 부르며 로그인을 미룬다.
// 어떻게: 진짜 파일이 EACCES·EPERM 일 때만 bind 없는 RTM_GETROUTE 덤프(nlmsg_read, 앱도 된다)로 커널과 같은 꼴의 글을 메모리 파일로 준다.
//   안드로이드는 경로를 장치마다 다른 표에 둔다 (정책 라우팅): local(255) 을 뺀 모든 표의 유니캐스트 IPv4 경로를 담는다. 커널의 파일은 main 표만이다.
// 진짜 파일은 O_NOCTTY 를 더해 연다: 시험(test/ifaddrs-test.sh)이 seccomp 로 이 열기만 막아 폰을 흉내 낸다.
#include <sys/mman.h>
#define PIF_ROUTE_PATH "/proc/net/route"
#define PIF_ROUTE_FLAGS (O_RDONLY | O_CLOEXEC | O_NOCTTY)

struct pif_text {
    char *v;
    size_t n, cap;
};

// 커널처럼 줄마다 127자에 맞춰 공백을 채운다
static int pif_line(struct pif_text *t, const char *fmt, ...) {
    if (t->cap - t->n < 129) {
        size_t cap = t->cap ? t->cap * 2 : 4096;
        char *v = realloc(t->v, cap);
        if (!v) return -1;
        t->v = v;
        t->cap = cap;
    }
    va_list ap;
    va_start(ap, fmt);
    int n = vsnprintf(t->v + t->n, 128, fmt, ap);
    va_end(ap);
    if (n < 0) return -1;
    if (n > 127) n = 127;
    memset(t->v + t->n + n, ' ', (size_t)(127 - n));
    t->v[t->n + 127] = '\n';
    t->n += 128;
    return 0;
}

// 0 이면 t 에 파일의 글. 실패면 -1
static int pif_route_text(struct pif_text *t) {
    int fd = socket(AF_NETLINK, SOCK_RAW | SOCK_CLOEXEC, NETLINK_ROUTE);
    if (fd < 0) return -1;
    int sock = pif_inet_socket();
    struct {
        struct nlmsghdr nh;
        struct rtmsg rt;
    } req;
    memset(&req, 0, sizeof(req));
    req.nh.nlmsg_len = sizeof(req);
    req.nh.nlmsg_type = RTM_GETROUTE;
    req.nh.nlmsg_flags = NLM_F_REQUEST | NLM_F_DUMP;
    req.nh.nlmsg_seq = (unsigned int)time(NULL);
    req.rt.rtm_family = AF_INET;
    struct sockaddr_nl kernel = { .nl_family = AF_NETLINK };
    size_t size = 65536;
    char *buf = malloc(size);
    int rc = -1;
    if (sock < 0 || !buf || pif_line(t, "Iface\tDestination\tGateway \tFlags\tRefCnt\tUse\tMetric\tMask\t\tMTU\tWindow\tIRTT") != 0) goto out;
    if (sendto(fd, &req, sizeof(req), 0, (struct sockaddr *)&kernel, sizeof(kernel)) != (ssize_t)sizeof(req)) goto out;
    for (;;) {
        struct sockaddr_nl from;
        struct iovec iov = { buf, size };
        struct msghdr msg = { .msg_name = &from, .msg_namelen = sizeof(from), .msg_iov = &iov, .msg_iovlen = 1 };
        ssize_t got = recvmsg(fd, &msg, 0);
        if (got < 0 && errno == EINTR) continue;
        if (got <= 0 || (msg.msg_flags & MSG_TRUNC)) goto out;
        if (from.nl_pid != 0) continue;
        int len = (int)got;
        for (struct nlmsghdr *nh = (struct nlmsghdr *)buf; NLMSG_OK(nh, len); nh = NLMSG_NEXT(nh, len)) {
            if (nh->nlmsg_seq != req.nh.nlmsg_seq) continue;
            if (nh->nlmsg_type == NLMSG_DONE) {
                rc = 0;
                goto out;
            }
            if (nh->nlmsg_type == NLMSG_ERROR) goto out;
            if (nh->nlmsg_type != RTM_NEWROUTE) continue;
            struct rtmsg *rt = NLMSG_DATA(nh);
            if (rt->rtm_family != AF_INET || rt->rtm_type != RTN_UNICAST || rt->rtm_dst_len > 32) continue;
            uint32_t dst = 0, gw = 0, table = rt->rtm_table, metric = 0;
            int oif = 0, has_gw = 0;
            int rlen = (int)RTM_PAYLOAD(nh);
            for (struct rtattr *rta = RTM_RTA(rt); RTA_OK(rta, rlen); rta = RTA_NEXT(rta, rlen)) {
                size_t plen = RTA_PAYLOAD(rta);
                if (plen < 4) continue;
                if (rta->rta_type == RTA_DST) memcpy(&dst, RTA_DATA(rta), 4);
                else if (rta->rta_type == RTA_GATEWAY) { memcpy(&gw, RTA_DATA(rta), 4); has_gw = 1; }
                else if (rta->rta_type == RTA_OIF) memcpy(&oif, RTA_DATA(rta), 4);
                else if (rta->rta_type == RTA_PRIORITY) memcpy(&metric, RTA_DATA(rta), 4);
                else if (rta->rta_type == RTA_TABLE) memcpy(&table, RTA_DATA(rta), 4);
            }
            // 커널의 파일은 main 표만 쓴다. Android 는 기본 경로를 망마다 따로 둔 표에 두므로
            // 다른 표에서는 게이트웨이가 있는 기본 경로만 더한다 (Wine 이 바라는 것은 게이트웨이)
            if (oif <= 0) continue;
            if (table != RT_TABLE_MAIN && !(table != RT_TABLE_LOCAL && rt->rtm_dst_len == 0 && has_gw)) continue;
            struct ifreq ifr;
            memset(&ifr, 0, sizeof(ifr));
            ifr.ifr_ifindex = oif;
            if (ioctl(sock, SIOCGIFNAME, &ifr) != 0) continue;
            ifr.ifr_name[IF_NAMESIZE - 1] = '\0';
            uint32_t mask = rt->rtm_dst_len ? htonl(~0u << (32 - rt->rtm_dst_len)) : 0;
            unsigned int flags = RTF_UP | (has_gw ? RTF_GATEWAY : 0) | (rt->rtm_dst_len == 32 ? RTF_HOST : 0);
            // 주소는 커널처럼 망 차례의 4바이트를 그대로 16진수로 (리틀 엔디언에서는 뒤집혀 보인다)
            if (pif_line(t, "%s\t%08X\t%08X\t%04X\t%d\t%u\t%d\t%08X\t%d\t%u\t%u", ifr.ifr_name, dst, gw, flags, 0, 0u, (int)metric, mask, 0, 0u, 0u) != 0) goto out;
        }
    }
out:
    free(buf);
    if (sock >= 0) close(sock);
    close(fd);
    return rc;
}

// ================= /sys/class/net/<장치>/carrier·address (F-174) =================
// Wine 의 nsiproxy 는 carrier 로 MediaConnectState 를 정한다 (1 이면 연결됨). 앱에게 막혀 늘 '모름' 이었다:
//   장치가 RUNNING 이면 1, 아니면 0 을 준다. address 는 위의 SIOCGIFHWADDR 과 같은 주소 (리눅스 프로그램이 읽는 자리).
#define PIF_SYS_NET "/sys/class/net/"

// files.c 의 open_proc_status 가 맨 앞에서 부른다. 이 파일들이 아니거나 진짜 파일을 읽을 수 있으면 -2 (평소 길로).
// 메모리 파일, 또는 -1 과 진짜 errno.
// 훅은 syscall() 도 받아 SYS_openat 을 openat 훅으로 돌리므로, 진짜 파일을 여는 동안 다시 들어오면 평소 길로 보낸다
static __thread int g_pif_route_busy;

// 진짜 파일이 막혔으면 그 errno, 열 수 있으면 0. 진짜 파일은 O_NOCTTY 를 더해 연다 (시험의 seccomp 가 이 열기만 막는다)
static int pif_real_denied(const char *path) {
    g_pif_route_busy = 1;
    int fd = (int)syscall(SYS_openat, AT_FDCWD, path, PIF_ROUTE_FLAGS);
    int err = errno;
    g_pif_route_busy = 0;
    if (fd >= 0) {
        syscall(SYS_close, fd);
        return 0;
    }
    return pif_denied(err) ? err : 0;
}

// 글을 메모리 파일로. 실패면 -1
static int pif_memfd(const char *name, const char *text, size_t len, int flags) {
    int mfd = (int)syscall(SYS_memfd_create, name, (flags & O_CLOEXEC) ? MFD_CLOEXEC : 0);
    for (size_t done = 0; mfd >= 0 && done < len; ) {
        ssize_t n = (ssize_t)syscall(SYS_write, mfd, text + done, len - done);
        if (n <= 0) {
            syscall(SYS_close, mfd);
            return -1;
        }
        done += (size_t)n;
    }
    if (mfd >= 0) syscall(SYS_lseek, mfd, 0, SEEK_SET);
    return mfd;
}

static int pif_open_sys(const char *path, int flags) {
    const char *name = path + sizeof(PIF_SYS_NET) - 1, *slash = strchr(name, '/');
    if (!slash || slash == name || slash - name >= IF_NAMESIZE || strchr(name, '.') == name) return -2;
    int carrier = strcmp(slash + 1, "carrier") == 0;
    if (!carrier && strcmp(slash + 1, "address") != 0) return -2;
    int err = pif_real_denied(path);
    if (!err) return -2;
    char ifname[IF_NAMESIZE] = {0}, text[32];
    memcpy(ifname, name, (size_t)(slash - name));
    int sock = pif_inet_socket(), type = -1;
    unsigned char mac[6];
    unsigned int iff = 0;
    int read = sock >= 0 && pif_link(sock, ifname, &type, mac, &iff) == 0;
    if (sock >= 0) close(sock);
    // 종류를 모르는 장치(점대점 등)도 carrier 는 답한다. address 는 막힌 그대로
    if (!read) {
        errno = err;
        return -1;
    }
    if (carrier) {
        snprintf(text, sizeof(text), "%d\n", (iff & IFF_RUNNING) ? 1 : 0);
    } else if (type >= 0) {
        snprintf(text, sizeof(text), "%02x:%02x:%02x:%02x:%02x:%02x\n", mac[0], mac[1], mac[2], mac[3], mac[4], mac[5]);
    } else {
        errno = err;
        return -1;
    }
    int mfd = pif_memfd(carrier ? "carrier" : "address", text, strlen(text), flags);
    if (mfd < 0) errno = err;
    return mfd;
}

static int pif_open_net(const char *path, int flags) {
    if (g_pif_route_busy || !path || (flags & O_ACCMODE) != O_RDONLY) return -2;
    if (strncmp(path, PIF_SYS_NET, sizeof(PIF_SYS_NET) - 1) == 0) return pif_open_sys(path, flags);
    if (strcmp(path, PIF_ROUTE_PATH) != 0) return -2;
    int err = pif_real_denied(PIF_ROUTE_PATH);
    if (!err) return -2;
    struct pif_text t = {0};
    int mfd = pif_route_text(&t) == 0 ? pif_memfd("route", t.v, t.n, flags) : -1;
    free(t.v);
    if (mfd < 0) errno = err;
    return mfd;
}

#endif /* !DDNATV_HOST_TEST */
