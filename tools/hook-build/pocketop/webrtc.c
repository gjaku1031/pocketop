// Pocketop: 상류의 게스트 훅에 없는 고침 (F-187). 안드로이드가 netlink 의 묶기(bind)와 장치 목록(RTM_GETLINK)을 막아도 Chrome 이 망 장치를 안다: WebRTC 가 연결된다.
// 목록: docs/UPSTREAM.md U-25 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고, patches/pocketop-webrtc.patch 가 sockets.c 의 bind·sendto·recvfrom·recvmsg 에서 부른다. 시험은 test/webrtc-test.sh.
//
// 왜: Chrome 은 getifaddrs 를 쓰지 않는다. AddressTrackerLinux 가 NETLINK_ROUTE 소켓을 묶고, RTM_GETADDR 와 RTM_GETLINK 를 차례로 보내 주소와 켜진 장치를 모은다.
//   안드로이드 13 부터 앱은 그 묶기와 RTM_GETLINK 가 EACCES 다 (F-174). Chrome 은 거기서 그만두어 장치 목록이 비고, WebRTC 는 통로의 후보를 하나도 내지 못한다.
//   켜진 장치로 알려 주지 않은 장치의 주소는 목록에서 빼므로 둘 다 풀어야 한다.
// 어떻게: 커널이 EACCES·EPERM 으로 거절했을 때만 끼어든다.
//   1. 묶기: 소식 묶음(nl_groups)을 setsockopt(NETLINK_ADD_MEMBERSHIP)로 하나씩 청한다. 앱에게 막힌 것은 bind 뿐이고, 주소는 RTM_GETADDR 로도 읽는 값이다.
//      장치의 소식(RTNLGRP_LINK)은 청하지 않는다: 진짜 MAC 이 실려 온다 (ADR-0071). 대신 3 이 채운다.
//   2. RTM_GETLINK: 주소가 있는 장치의 목록을 ifaddrs.c 가 아는 것(이름, 플래그, 지어낸 MAC)으로 만들어 답한다.
//   3. 새 주소의 소식(RTM_NEWADDR)에는 그 장치의 RTM_NEWLINK 를 뒤에 붙인다. 폰이 Wi-Fi 에서 데이터로 옮기면 처음에는 없던 장치에 주소가 생기는데,
//      켜졌다고 알려 주지 않으면 Chrome 은 그 주소를 뺀다.
// 답은 그 소켓의 받는 줄에 있어야 한다 (프로그램은 recv·poll·epoll 로 기다린다). 커널이 넣어 주게 한다: 커널은 모르는 청에 NLMSG_ERROR 로 답하면서
//   보낸 글을 그대로 돌려준다. 그래서 답을 그런 청(덤프가 아닌 RTM_GETADDR, 앱에도 열려 있다)에 싸서 보내고, 받을 때 껍데기를 벗긴다.
//   fd 의 표가 없으므로 잠글 것도 닫을 때 치울 것도 없고, dup·fork·닫힌 번호를 다시 쓰는 것이 저절로 맞는다.
//   껍데기는 프로세스마다 무작위인 값으로 알아본다: 다른 소켓으로 들어온 글이 그 꼴을 흉내 내지 못한다.
//
// 상류: DroidDeck 의 tools/linuxfs/preload/netif.c (WinNative 에서 옮긴 것, GPL-3.0) 가 Steam 세션에서 같은 일을 한다. 보낼 때 답을 만들어 그 소켓의 줄에 넣는
//   것은 그것을 따랐다. 소켓은 다르다: 상류는 netlink 전부를 유닉스 소켓 한 쌍으로 바꾸고 표와 잠금으로 지키며 소식은 주지 않는다. 우리는 진짜 netlink 를 그대로 두고 막힌 것만 채운다.
// 하지 않는 것 (모두 전처럼 막힌 그대로다):
//   - 주소와 장치 말고 다른 소식(이웃, 경로)까지 청하는 묶기. Firefox·GLib 이 그렇다: 반만 되는 감시로 망이 끊겼다고 여기느니 지금처럼 감시 없이 돌게 둔다.
//     아무 소식도 청하지 않는 묶기(ip 명령)와 번호(nl_pid)를 정한 묶기도.
//   - sendto 가 아닌 것(send, sendmsg)으로 보낸 RTM_GETLINK, 덤프가 아닌 RTM_GETLINK. 장치가 꺼졌다는 소식도 없다 (안드로이드는 망을 놓을 때 주소를 지우고, 그 소식은 온다).
//   - Wine (uevent.c 와 같다), libc 를 거치지 않고 직접 부르는 프로그램.

#ifndef DDNATV_HOST_TEST

#include <linux/if_link.h>
#include <linux/netlink.h>
#include <linux/rtnetlink.h>
#include <sys/random.h>

#ifndef NETLINK_CAP_ACK
#define NETLINK_CAP_ACK 10
#endif
#define PWR_LOWER_UP 0x10000u // IFF_LOWER_UP. <linux/if.h> 는 <net/if.h> 와 같이 쓸 수 없다

// 장치의 소식을 청했는데 주지 못한 소켓의 표시. uevent.c 의 PUE_MARK 와 같은 자리(SO_RCVLOWAT)에 적는다
#define PWR_MARK 0x6c696e00

#define PWR_ADDR_GROUPS (RTMGRP_IPV4_IFADDR | RTMGRP_IPV6_IFADDR)
#define PWR_GROUPS (PWR_ADDR_GROUPS | RTMGRP_LINK | RTMGRP_NOTIFY)

// 커널에 보내는 껍데기: 덤프가 아닌 RTM_GETADDR 의 머리(ifa, 모두 0) 뒤에 무작위 값과 답
struct pwr_wrap {
    struct ifaddrmsg ifa;
    uint32_t nonce[2], len;
};
struct pwr_request {
    struct nlmsghdr nh;
    struct pwr_wrap wrap;
    char data[3072]; // 되돌아오는 껍데기까지 4096 을 넘지 않게: 그만한 버퍼로 읽는 프로그램이 있다
};
struct pwr_echo {
    struct nlmsghdr nh;
    struct nlmsgerr err;
    struct pwr_wrap wrap;
};
#define PWR_LINK_MAX (NLMSG_SPACE(sizeof(struct ifinfomsg)) + RTA_SPACE(IF_NAMESIZE) + RTA_SPACE(6))

static uint64_t g_pwr_nonce; // 0 이면 이 프로세스는 장치 목록을 지어낸 적이 없다: 받는 쪽은 아무것도 하지 않는다
static int g_pwr_watch;      // 장치의 소식을 주지 못한 소켓이 있은 적이 있나

static uint64_t pwr_nonce(void) {
    uint64_t now = __atomic_load_n(&g_pwr_nonce, __ATOMIC_ACQUIRE), made = 0;
    if (now) return now;
    if (getrandom(&made, sizeof(made), 0) != (ssize_t)sizeof(made) || !made) return 0;
    return __atomic_compare_exchange_n(&g_pwr_nonce, &now, made, 0, __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE) ? made : now;
}

static char *pwr_attr(char *at, unsigned short type, const void *data, size_t len) {
    struct rtattr rta = { .rta_len = (unsigned short)RTA_LENGTH(len), .rta_type = type };
    memset(at, 0, RTA_SPACE(len));
    memcpy(at, &rta, sizeof(rta));
    memcpy(at + RTA_LENGTH(0), data, len);
    return at + RTA_SPACE(len);
}

// 장치 하나의 RTM_NEWLINK 를 at 에 쓴다 (PWR_LINK_MAX 바이트까지). 돌려주는 것: 쓴 바이트. 그새 사라진 장치면 0
static size_t pwr_link(char *at, int sock, int index, struct nlmsghdr nh) {
    struct ifreq ifr;
    memset(&ifr, 0, sizeof(ifr));
    ifr.ifr_ifindex = index;
    int type;
    unsigned char mac[6];
    unsigned int flags;
    if (ioctl(sock, SIOCGIFNAME, &ifr) != 0) return 0;
    ifr.ifr_name[IF_NAMESIZE - 1] = '\0';
    if (pif_link(sock, ifr.ifr_name, &type, mac, &flags) != 0) return 0;
    // SIOCGIFFLAGS 는 아래 16비트만 준다. LOWER_UP 은 그 위에 있고, 커널에서 RUNNING 인 장치는 LOWER_UP 이다
    struct ifinfomsg ifi = { .ifi_index = index, .ifi_type = (unsigned short)(type >= 0 ? type : ARPHRD_NONE), .ifi_flags = flags | (flags & IFF_RUNNING ? PWR_LOWER_UP : 0) };
    char *end = at + NLMSG_HDRLEN;
    memcpy(end, &ifi, sizeof(ifi));
    end = pwr_attr(end + NLMSG_ALIGN(sizeof(ifi)), IFLA_IFNAME, ifr.ifr_name, strlen(ifr.ifr_name) + 1);
    if (type >= 0) end = pwr_attr(end, IFLA_ADDRESS, mac, sizeof(mac));
    nh.nlmsg_type = RTM_NEWLINK;
    nh.nlmsg_len = (uint32_t)(end - at);
    memcpy(at, &nh, sizeof(nh));
    return nh.nlmsg_len;
}

typedef ssize_t (*pwr_sendto_fn)(int, const void *, size_t, int, const struct sockaddr *, socklen_t);

// 모은 답을 껍데기에 싸서 보낸다. 커널이 곧바로 이 소켓의 받는 줄에 되돌려 넣는다
static int pwr_flush(int fd, struct pwr_request *req, size_t *used, int flags, pwr_sendto_fn orig_sendto) {
    struct sockaddr_nl kernel = { .nl_family = AF_NETLINK };
    req->wrap.len = (uint32_t)*used;
    req->nh.nlmsg_len = (uint32_t)(offsetof(struct pwr_request, data) + *used);
    *used = 0;
    return orig_sendto(fd, req, req->nh.nlmsg_len, flags, (struct sockaddr *)&kernel, sizeof(kernel)) == (ssize_t)req->nh.nlmsg_len ? 0 : -1;
}

// 0 이면 답이 소켓의 받는 줄에 있다
static int pwr_answer_links(int fd, uint32_t seq, int flags, pwr_sendto_fn orig_sendto) {
    uint64_t nonce = pwr_nonce();
    int capped = 0;
    socklen_t len = sizeof(capped);
    // 되돌려 줄 때 글을 빼 달라고 한 소켓에는 이 길로 답할 수 없다
    if (!nonce || (getsockopt(fd, SOL_NETLINK, NETLINK_CAP_ACK, &capped, &len) == 0 && capped)) return -1;
    struct if_nameindex *links = pif_nameindex();
    int sock = links ? pif_inet_socket() : -1, rc = -1;
    struct pwr_request req;
    memset(&req, 0, offsetof(struct pwr_request, data));
    req.nh.nlmsg_type = RTM_GETADDR;
    req.nh.nlmsg_flags = NLM_F_REQUEST;
    req.nh.nlmsg_seq = seq;
    memcpy(req.wrap.nonce, &nonce, sizeof(nonce));
    size_t used = 0;
    struct nlmsghdr nh = { .nlmsg_flags = NLM_F_MULTI, .nlmsg_seq = seq };
    if (sock < 0) goto out;
    for (struct if_nameindex *l = links; l->if_index; l++) {
        if (used + PWR_LINK_MAX > sizeof(req.data) && pwr_flush(fd, &req, &used, flags, orig_sendto) != 0) goto out;
        used += pwr_link(req.data + used, sock, (int)l->if_index, nh);
    }
    int done = 0;
    if (used + NLMSG_SPACE(sizeof(done)) > sizeof(req.data) && pwr_flush(fd, &req, &used, flags, orig_sendto) != 0) goto out;
    nh.nlmsg_type = NLMSG_DONE;
    nh.nlmsg_len = NLMSG_LENGTH(sizeof(done));
    memcpy(req.data + used, &nh, sizeof(nh));
    memcpy(req.data + used + NLMSG_HDRLEN, &done, sizeof(done));
    used += NLMSG_SPACE(sizeof(done));
    rc = pwr_flush(fd, &req, &used, flags, orig_sendto);
out:
    if (sock >= 0) close(sock);
    if (links) if_freenameindex(links);
    return rc;
}

// sockets.c 의 sendto 가 커널이 거절한 뒤 부른다 (errno 는 커널의 것). 돌려주는 것: 프로그램에 줄 답
static ssize_t pwr_sendto(int fd, const void *buf, size_t len, int flags, const struct sockaddr *to, socklen_t tolen, pwr_sendto_fn orig_sendto) {
    int err = errno;
    struct nlmsghdr nh;
    if (!pif_denied(err) || !to || tolen < sizeof(struct sockaddr_nl) || to->sa_family != AF_NETLINK || ((const struct sockaddr_nl *)to)->nl_pid) return -1;
    if (!buf || len < sizeof(nh)) return -1;
    memcpy(&nh, buf, sizeof(nh));
    int ok = nh.nlmsg_type == RTM_GETLINK && (nh.nlmsg_flags & NLM_F_DUMP) == NLM_F_DUMP && nh.nlmsg_len >= sizeof(nh) && NLMSG_ALIGN(nh.nlmsg_len) >= len // 청 하나만
        && !pue_is_wine() && pue_sockopt(fd, SO_PROTOCOL) == NETLINK_ROUTE && pwr_answer_links(fd, nh.nlmsg_seq, flags, orig_sendto) == 0;
    errno = err;
    return ok ? (ssize_t)len : -1;
}

// sockets.c 의 bind 가 커널의 답(ret 과 errno)을 들고 부른다. 돌려주는 것: 프로그램에 줄 답
static int pwr_bind(int fd, const struct sockaddr *addr, socklen_t len, int ret) {
    if (ret == 0 || !pif_denied(errno) || !addr || len < sizeof(struct sockaddr_nl) || addr->sa_family != AF_NETLINK) return ret;
    int err = errno;
    const struct sockaddr_nl *nl = (const struct sockaddr_nl *)addr;
    unsigned int groups = nl->nl_groups;
    struct sockaddr_nl kernel = { .nl_family = AF_NETLINK };
    // connect 는 번호(nl_pid)를 받으려고 부른다. 번호가 없는 소켓에는 커널이 소식을 주지 않는다
    if (nl->nl_pid || !(groups & PWR_ADDR_GROUPS) || (groups & ~PWR_GROUPS) || pue_is_wine() || pue_sockopt(fd, SO_PROTOCOL) != NETLINK_ROUTE ||
        connect(fd, (struct sockaddr *)&kernel, sizeof(kernel)) != 0) {
        errno = err;
        return ret;
    }
    // 소식을 못 받게 되어 있어도 지금 있는 장치는 알 수 있으므로 됐다고 한다
    static const int joined[] = { RTNLGRP_IPV4_IFADDR, RTNLGRP_IPV6_IFADDR };
    for (size_t i = 0; i < sizeof(joined) / sizeof(joined[0]); i++)
        if (groups & (1u << (joined[i] - 1))) setsockopt(fd, SOL_NETLINK, NETLINK_ADD_MEMBERSHIP, &joined[i], sizeof(joined[i]));
    if (groups & RTMGRP_LINK) {
        int mark = PWR_MARK;
        if (setsockopt(fd, SOL_SOCKET, SO_RCVLOWAT, &mark, sizeof(mark)) == 0) __atomic_store_n(&g_pwr_watch, 1, __ATOMIC_RELAXED);
    }
    errno = err;
    return 0;
}

// 받은 글(커널의 답 n 바이트, 버퍼 cap 바이트)을 프로그램이 볼 꼴로 고친다. 돌려주는 것: 고친 길이. 고칠 것이 없으면 n.
// 모든 recv 가 지나는 자리다: 장치 목록을 지어낸 적 없는 프로세스는 두 값만 보고, 있는 프로세스도 글의 머리가 맞을 때만 더 본다
static ssize_t pwr_received(int fd, void *buf, size_t cap, ssize_t n, int flags) {
    uint64_t nonce = __atomic_load_n(&g_pwr_nonce, __ATOMIC_RELAXED);
    int watch = __atomic_load_n(&g_pwr_watch, __ATOMIC_RELAXED);
    if ((!nonce && !watch) || n < (ssize_t)sizeof(struct nlmsghdr) || !buf) return n;
    size_t have = (size_t)n < cap ? (size_t)n : cap; // MSG_TRUNC 로 부르면 n 이 버퍼보다 클 수 있다
    struct nlmsghdr nh;
    if (have < sizeof(nh)) return n;
    memcpy(&nh, buf, sizeof(nh));

    struct pwr_echo echo;
    if (nonce && nh.nlmsg_type == NLMSG_ERROR && have >= sizeof(echo)) {
        memcpy(&echo, buf, sizeof(echo));
        if (echo.err.msg.nlmsg_type != RTM_GETADDR || memcmp(echo.wrap.nonce, &nonce, sizeof(nonce)) != 0) return n;
        size_t kept = have - sizeof(echo) < echo.wrap.len ? have - sizeof(echo) : echo.wrap.len;
        memmove(buf, (char *)buf + sizeof(echo), kept);
        // 커널의 답처럼 받는 소켓의 번호를 적는다. 보낼 때는 모르고, 껍데기에 커널이 적어 왔다
        for (size_t at = 0; at + sizeof(nh) <= kept; at += NLMSG_ALIGN(nh.nlmsg_len)) {
            memcpy(&nh, (char *)buf + at, sizeof(nh));
            nh.nlmsg_pid = echo.nh.nlmsg_pid;
            memcpy((char *)buf + at, &nh, sizeof(nh));
        }
        return (size_t)n > have ? (ssize_t)echo.wrap.len : (ssize_t)kept;
    }

    // 새 주소의 소식 (덤프의 답에는 NLM_F_MULTI 가 있다). 버퍼에 자리가 없으면 그대로 준다
    size_t end = NLMSG_ALIGN(have);
    if (watch && nh.nlmsg_type == RTM_NEWADDR && !(nh.nlmsg_flags & NLM_F_MULTI) && nh.nlmsg_len == (size_t)n && !(flags & MSG_PEEK) &&
        have >= NLMSG_LENGTH(sizeof(struct ifaddrmsg)) && end + PWR_LINK_MAX <= cap && pue_sockopt(fd, SO_RCVLOWAT) == PWR_MARK) {
        int saved = errno, sock = pif_inet_socket();
        struct ifaddrmsg ifa;
        memcpy(&ifa, (char *)buf + NLMSG_HDRLEN, sizeof(ifa));
        size_t more = sock >= 0 ? pwr_link((char *)buf + end, sock, (int)ifa.ifa_index, (struct nlmsghdr){0}) : 0;
        if (sock >= 0) close(sock);
        errno = saved;
        if (more) return (ssize_t)(end + more);
    }
    return n;
}

// Chrome 은 recv 로 읽는다. recvfrom·recvmsg 는 상류의 것(sockets.c)이 위의 것을 부른다
ssize_t recv(int fd, void *buf, size_t len, int flags) {
    static ssize_t (*real)(int, void *, size_t, int);
    if (!real) real = (ssize_t (*)(int, void *, size_t, int))dlsym(RTLD_NEXT, "recv");
    if (!real) {
        errno = ENOSYS;
        return -1;
    }
    return pwr_received(fd, buf, len, real(fd, buf, len, flags), flags);
}

// _FORTIFY_SOURCE 로 지은 프로그램이 부르는 것
extern void __chk_fail(void) __attribute__((__noreturn__));
ssize_t __recv_chk(int fd, void *buf, size_t len, size_t buflen, int flags) {
    if (len > buflen) __chk_fail();
    return recv(fd, buf, len, flags);
}

#endif /* !DDNATV_HOST_TEST */
