// Pocketop: 상류의 게스트 훅에 없는 고침 (F-186). 안드로이드가 uevent netlink 소켓을 막아도 udev 감시를 여는 프로그램이 조용한 감시를 얻는다.
// 목록: docs/UPSTREAM.md U-24 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고, patches/pocketop-uevent.patch 가 sockets.c 의 socket·bind 에서 부른다. 시험은 test/uevent-test.sh.
//
// 왜: 장치가 꽂히고 빠지는 소식은 커널이 NETLINK_KOBJECT_UEVENT 소켓으로 준다. 안드로이드의 SELinux 는 앱이 그 소켓을 만들지 못하게 한다 (EACCES).
//   그러면 libudev 의 udev_monitor_new_from_netlink 가 NULL 이고, Chrome 은 HID 장치의 첫 열거가 끝났다고 끝내 알리지 않아
//   보안 키 찾기를 기다리는 Passkey 창이 영영 뜨지 않는다.
// 어떻게: 막혔을 때만(EACCES·EPERM) 묶지 않은 NETLINK_ROUTE 소켓을 대신 준다. 앱에도 열려 있는 netlink 다 (F-174).
//   묶지 않으면 아무 소식도 오지 않는다. 우분투에는 udevd 가 없으니 진짜 소켓이 열려도 libudev 의 "udev" 감시에는 소식이 없는 것과 같다.
//   묶는 것(bind)만 됐다고 답한다. 정말 묶으면 망의 소식이 온다. getsockname·setsockopt·recvmsg·poll 은 커널이 netlink 소켓으로 바르게 답한다.
// 대신한 소켓인지는 소켓에 적어 둔 표시(SO_RCVLOWAT 의 값. netlink 는 이 값을 읽기에도 poll 에도 쓰지 않는다)로 안다. fd 의 표가 없으므로
//   잠글 것도 닫을 때 치울 것도 없고, dup·fork·닫힌 번호를 다시 쓰는 것이 저절로 맞는다.
// 소켓은 열리는데 bind 만 막는 기기에서도 됐다고 답한다: 묶이지 않은 진짜 소켓도 조용하다.
//
// 상류: DroidDeck 의 tools/linuxfs/preload/udevmon.c (WinNative 에서 옮긴 것, GPL-3.0) 가 Steam 세션에서 같은 일을 한다. 막혔을 때만 조용한 소켓을
//   주는 것과 Wine 을 빼는 것은 그것을 따랐다. 소켓은 다르다: 상류는 유닉스 소켓 한 쌍이라 getsockname·setsockopt·recvmsg 까지 거치고
//   fd 와 반대쪽 끝의 표를 잠그며 지킨다. 지어낸 게임패드의 소식을 그 소켓에 넣어 줘야 하기 때문인데, 우리는 넣을 소식이 없다.
// 하지 않는 것: 소켓에 SOL_NETLINK 의 NETLINK_ADD_MEMBERSHIP 으로 소식을 청하면 망의 소식이 온다 (libudev·libusb 는 bind 로 청한다).
//   syscall() 이나 직접 부르는 시스템 콜로 여는 소켓은 전처럼 막힌다.

#ifndef DDNATV_HOST_TEST

#include <linux/netlink.h>

#define PUE_MARK 0x75657600

// 이 프로세스가 uevent 소켓을 얻은 적이 있나. 없으면 bind 는 전과 똑같다: Chrome 의 망 프로세스는 NETLINK_ROUTE 를 묶는데,
// 그 seccomp 필터는 모르는 getsockopt 에 프로세스를 죽인다. 한 번 1 이 되면 그대로다
static int g_pue_seen;

static int pue_denied(int err) { return err == EACCES || err == EPERM; }

// Wine 은 전처럼 막힌 채로 둔다 (상류도 그렇다). 감시가 열리면 winebus 의 SDL 쪽이 살아나 게임패드가 없는데도 돈다
static int pue_is_wine(void) {
    const char *exe = g_real_exe[0] ? g_real_exe : program_invocation_name;
    const char *slash = strrchr(exe, '/');
    return strncmp(slash ? slash + 1 : exe, "wine", 4) == 0;
}

static int pue_sockopt(int fd, int name) {
    int saved = errno, value = -1;
    socklen_t len = sizeof(value);
    if (getsockopt(fd, SOL_SOCKET, name, &value, &len) != 0) value = -1;
    errno = saved;
    return value;
}

// sockets.c 의 socket 이 NETLINK_KOBJECT_UEVENT 를 연 뒤 부른다. fd: 커널의 답. 돌려주는 것: 프로그램에 줄 답 (실패면 커널의 errno 그대로)
static int pue_socket(int fd, int type, int (*orig_socket)(int, int, int)) {
    if (fd < 0) {
        int err = errno, mark = PUE_MARK;
        if (!pue_denied(err) || pue_is_wine()) return -1;
        fd = orig_socket(AF_NETLINK, type, NETLINK_ROUTE);
        if (fd >= 0 && setsockopt(fd, SOL_SOCKET, SO_RCVLOWAT, &mark, sizeof(mark)) != 0) {
            syscall(SYS_close, fd);
            fd = -1;
        }
        errno = err;
        if (fd < 0) return -1;
    }
    __atomic_store_n(&g_pue_seen, 1, __ATOMIC_RELAXED);
    return fd;
}

// sockets.c 의 bind 가 orig_bind 대신 부른다
static int pue_bind(int fd, const struct sockaddr *addr, socklen_t len, int (*orig_bind)(int, const struct sockaddr *, socklen_t)) {
    int ours = __atomic_load_n(&g_pue_seen, __ATOMIC_RELAXED) && addr && len >= sizeof(struct sockaddr_nl) && addr->sa_family == AF_NETLINK;
    if (ours && pue_sockopt(fd, SO_RCVLOWAT) == PUE_MARK) return 0;
    int ret = orig_bind(fd, addr, len);
    if (ours && ret != 0 && pue_denied(errno) && pue_sockopt(fd, SO_PROTOCOL) == NETLINK_KOBJECT_UEVENT && !pue_is_wine()) return 0;
    return ret;
}

#endif /* !DDNATV_HOST_TEST */
