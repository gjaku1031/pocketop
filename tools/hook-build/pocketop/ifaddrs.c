// Pocketop: 상류에 없는 고침 (F-174). 안드로이드가 netlink 의 망 장치 목록을 막아도 getifaddrs·if_nameindex 가 장치를 돌려준다.
// build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고, patches/pocketop-ifaddrs.patch 가 부르는 줄을 단다. 시험은 test/ifaddrs-test.sh.
//
// 왜: 앱(targetSdk 28)은 SELinux 의 untrusted_app_27 이다. 안드로이드 13 부터 그 도메인은 NETLINK_ROUTE 소켓을 bind 하지 못하고
//   RTM_GETLINK 도 보내지 못한다 (nlmsg_readpriv, b/141455849). glibc 의 getifaddrs·if_nameindex 는 bind 한 뒤 RTM_GETLINK 를 보내므로
//   EACCES 로 끝난다. Wine 의 nsiproxy 는 if_nameindex 로 장치 표를 만들어, GetAdaptersInfo 가 빈 목록을 주고 카카오톡은 망이 없다며 기다린다.
// 어떻게: 진짜 함수가 EACCES·EPERM 으로 실패할 때만 아래 길을 차례로 간다. bionic 의 getifaddrs 가 앱에게 하는 것과 같다.
//   1. bind 없이 RTM_GETADDR 만 보낸다 (nlmsg_read 는 앱도 된다). 이름은 SIOCGIFNAME, 플래그는 SIOCGIFFLAGS 로 (둘 다 앱에 열린 ioctl).
//   2. netlink 가 아예 안 되면 SIOCGIFCONF 로 IPv4 주소가 있는 장치만.
//   주소가 없는 장치와 AF_PACKET 항목(MAC, 통계)은 없다. 안드로이드가 앱에게 주지 않는 것이다.
// SIOCGIFHWADDR 도 앱에게 막혀(EACCES) Wine 은 lo 를 루프백으로 알아보지 못하고 망 장치처럼 내놓는다. 그래서 그것이 막히면 장치의 종류만
//   플래그로 답한다: 루프백이면 ARPHRD_LOOPBACK, 브로드캐스트를 하는 장치(Wi-Fi·이더넷)면 ARPHRD_ETHER 에 0 으로 찬 주소. 나머지는 그대로 EACCES.
// 메모리는 glibc 와 같은 꼴로 잡는다: freeifaddrs 는 맨 앞 항목 하나를 free 하고, if_freenameindex 는 이름마다 free 한 뒤 배열을 free 한다.

#ifndef DDNATV_HOST_TEST

#include <ifaddrs.h>
#include <linux/netlink.h>
#include <linux/rtnetlink.h>
#include <net/if_arp.h>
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

// camera.c 의 ioctl 이 부른다: SIOCGIFHWADDR 가 막혔을 때(EACCES) 장치의 종류만 답한다. 답하지 못하면 -1 과 EACCES
static int pif_hwaddr(int fd, void *arg) {
    struct ifreq *ifr = arg, q;
    memset(&q, 0, sizeof(q));
    memcpy(q.ifr_name, ifr->ifr_name, IF_NAMESIZE);
    q.ifr_name[IF_NAMESIZE - 1] = '\0';
    int (*real)(int, unsigned long, ...) = (int (*)(int, unsigned long, ...))dlsym(RTLD_NEXT, "ioctl");
    int type = -1;
    if (real && real(fd, SIOCGIFFLAGS, &q) == 0) {
        if (q.ifr_flags & IFF_LOOPBACK) type = ARPHRD_LOOPBACK;
        else if ((q.ifr_flags & IFF_BROADCAST) && !(q.ifr_flags & IFF_POINTOPOINT)) type = ARPHRD_ETHER;
    }
    if (type < 0) {
        errno = EACCES;
        return -1;
    }
    memset(&ifr->ifr_hwaddr, 0, sizeof(ifr->ifr_hwaddr));
    ifr->ifr_hwaddr.sa_family = (sa_family_t)type;
    return 0;
}

#endif /* !DDNATV_HOST_TEST */
