// Pocketop: 상류에 없는 Pocketop 의 고침 (F-165). 긴 유닉스 소켓 이름도 제 이름의 자리에 파일로 있게 한다.
// 목록: docs/UPSTREAM.md U-08 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고, patches/pocketop-165-long-sock.patch 가 부르는 줄을 단다.
//
// 왜: sockaddr_un 의 이름은 108바이트까지인데 rootfs 의 경로가 55자라, 게스트에서 53자가 넘는 이름은 커널에 그대로 줄 수 없다.
//   상류는 그런 이름을 <rootfs>/tmp/.ctx_sock_<해시> 로 바꿔 bind·connect 한다. 그러면 원래 이름에는 파일이 없다: stat·chmod·rename 은
//   ENOENT 이고, 프로그램이 강제로 죽으면 해시한 파일만 남아 다음 bind 가 EADDRINUSE 다. LibreOffice 는 stat 으로 남은 소켓을 찾아
//   지우고 여는데, 없다고 보고 지우지 않으니 말없이 열리지 않는다.
// 어떻게: 커널은 소켓을 이름이 아니라 파일(inode)로 찾는다. 그래서 해시한 이름에 묶은 뒤 그 파일을 제 이름으로 옮긴다(rename).
//   그 뒤의 stat·chmod·rename·link·readdir·unlink 는 짧은 이름일 때와 같은 파일을 보므로 손대지 않는다 (그 함수들에 드는 시간도 그대로다).
//   - 해시한 이름에는 제 이름을 가리키는 링크를 둔다: getsockname 은 이 이름을 답하고, 정적 Go 프로그램(gosys.c)은 이 이름으로 찾는다.
//   - connect 는 제 이름의 파일을 O_PATH 로 열어 /proc/self/fd/N 으로 붙는다. 없으면 해시한 이름으로 (Go 프로그램의 서버).
// 살아 있는 소켓을 지우지 않는다:
//   - 제 이름의 파일은 지우지 않는다. 있으면 죽은 것이어도 EADDRINUSE 다 (커널과 같다. 지울지는 프로그램이 정한다).
//   - 제 이름에는 덮지 않고 옮긴다 (RENAME_NOREPLACE).
//   - 해시한 이름에 소켓이 그대로 있으면 (옛 훅이 남긴 것이나 Go 프로그램의 것) 데이터그램 소켓으로 붙어 본다. 쥔 프로세스가 없을 때만
//     ECONNREFUSED 이고, 있으면 아직 listen 전이어도 EPROTOTYPE 이다. 서버에는 아무것도 가지 않는다.
//   - 이름마다 잠금 하나(.ctx_sock_lock 안의 1바이트): 묶는 중간의 파일을 다른 프로세스의 bind·unlink 가 치우지 못한다.
//     쥔 프로세스가 죽으면 커널이 푼다.
// 옮길 수 없는 자리(다른 파일 시스템, 쓸 수 없는 폴더)면 상류처럼 해시한 이름에 둔다.
// 상류가 같은 일을 하게 되면 이 파일과 패치를 지운다. 시험은 test/long-sock-test.sh.

#ifndef DDNATV_HOST_TEST

#ifndef RENAME_NOREPLACE
#define RENAME_NOREPLACE (1 << 0)
#endif
#ifndef F_OFD_SETLK
#define F_OFD_SETLK 37
#endif

#define DSOCK_SUN_MAX sizeof(((struct sockaddr_un *)0)->sun_path)
#define DSOCK_NAME "/tmp/.ctx_sock_"
#define DSOCK_NAME_LEN (sizeof(DSOCK_NAME) - 1)
#define DSOCK_LOCK_TRIES 1000 // 1ms 씩. 쥔 쪽이 하는 일은 파일 호출 몇 번이다

// 훅의 래퍼와 덫을 거치지 않는 호출. 경로는 모두 rootfs 를 붙인 진짜 경로다
static int dsock_unlink(const char *path) { return (int)call_orig_syscall(SYS_unlinkat, AT_FDCWD, (unsigned long)path, 0, 0, 0, 0); }
static void dsock_close(int fd) { call_orig_syscall(SYS_close, (unsigned long)fd, 0, 0, 0, 0, 0); }

// path 가 해시한 이름인가
static int dsock_is_hashed(const char *path, size_t len) {
    return g_ddnatv_root_len && len == g_ddnatv_root_len + DSOCK_NAME_LEN + 16 &&
        memcmp(path + g_ddnatv_root_len, DSOCK_NAME, DSOCK_NAME_LEN) == 0 && memcmp(path, g_ddnatv_root, g_ddnatv_root_len) == 0;
}

// 진짜 경로 full 이 sun_path 에 들어가지 않으면 해시한 이름을 주고 1
static int dsock_hashed(const char *full, char *out) {
    if (!full || full[0] != '/' || strlen(full) < DSOCK_SUN_MAX) return 0;
    rewrite_unix_socket_path(full, out, DSOCK_SUN_MAX, NULL);
    return dsock_is_hashed(out, strlen(out));
}

struct dsock_lock { int fd; sigset_t mask; };

static int dsock_lock_set(int fd, const char *hashed, int type) {
    struct flock fl;
    memset(&fl, 0, sizeof(fl));
    fl.l_type = (short)type;
    fl.l_whence = SEEK_SET;
    fl.l_start = (off_t)(strtoull(hashed + g_ddnatv_root_len + DSOCK_NAME_LEN, NULL, 16) >> 2);
    fl.l_len = 1;
    return (int)call_orig_syscall(SYS_fcntl, (unsigned long)fd, F_OFD_SETLK, (unsigned long)&fl, 0, 0, 0);
}

// 1 잠금, 0 잠글 파일을 열 수 없음, -1 다른 프로세스가 놓지 않음.
// 쥔 동안 시그널을 막는다: 처리기가 같은 이름을 지우면 (끝낼 때 흔하다) 제 잠금을 기다리게 된다
static int dsock_lock(struct dsock_lock *l, const char *hashed) {
    char path[PATH_MAX];
    size_t n = ddnatv_append(path, sizeof(path), 0, g_ddnatv_root, g_ddnatv_root_len);
    ddnatv_append(path, sizeof(path), n, DSOCK_NAME "lock", DSOCK_NAME_LEN + 4);
    sigset_t block;
    sigfillset(&block);
    static const int keep[] = { SIGSYS, SIGTRAP, SIGSEGV, SIGBUS, SIGILL, SIGFPE, SIGABRT };
    for (size_t i = 0; i < sizeof(keep) / sizeof(keep[0]); i++) sigdelset(&block, keep[i]);
    pthread_sigmask(SIG_SETMASK, &block, &l->mask);
    int got = 0;
    l->fd = (int)call_orig_syscall(SYS_openat, AT_FDCWD, (unsigned long)path, O_RDWR | O_CREAT | O_CLOEXEC | O_NOFOLLOW, 0600, 0, 0);
    for (int i = 0; l->fd >= 0 && i < DSOCK_LOCK_TRIES; i++) {
        if (dsock_lock_set(l->fd, hashed, F_WRLCK) == 0) return 1;
        if (errno != EAGAIN && errno != EACCES) break; // 잠금이 없는 파일 시스템
        got = -1;
        struct timespec ms = { 0, 1000000 };
        call_orig_syscall(SYS_nanosleep, (unsigned long)&ms, 0, 0, 0, 0, 0);
    }
    if (l->fd >= 0) dsock_close(l->fd);
    pthread_sigmask(SIG_SETMASK, &l->mask, NULL);
    return got;
}

// 그 사이 fork 한 자식이 fd 를 물려받았어도 풀리게, 닫기 전에 푼다
static void dsock_unlock(struct dsock_lock *l, const char *hashed) {
    int saved = errno;
    dsock_lock_set(l->fd, hashed, F_UNLCK);
    dsock_close(l->fd);
    pthread_sigmask(SIG_SETMASK, &l->mask, NULL);
    errno = saved;
}

// 그 소켓 파일을 쥔 프로세스가 없다 (커널의 unix_find_other). 모르면 있다고 본다
static int dsock_is_dead(const char *hashed) {
    int fd = (int)call_orig_syscall(SYS_socket, AF_UNIX, SOCK_DGRAM | SOCK_CLOEXEC, 0, 0, 0, 0);
    if (fd < 0) return 0;
    struct sockaddr_un to;
    memset(&to, 0, sizeof(to));
    to.sun_family = AF_UNIX;
    ddnatv_copy_cstr(to.sun_path, sizeof(to.sun_path), hashed);
    int dead = call_orig_syscall(SYS_connect, (unsigned long)fd, (unsigned long)&to, sizeof(to), 0, 0, 0) != 0 && errno == ECONNREFUSED;
    dsock_close(fd);
    return dead;
}

// 제 이름에 묶을 수 있으면 0, 아니면 커널이 줄 errno. 묶은 소켓은 다시 묶지 못하므로 먼저 본다
static int dsock_refusal(const char *full) {
    struct stat st;
    if (real_fstatat(AT_FDCWD, full, &st, AT_SYMLINK_NOFOLLOW) == 0) return EADDRINUSE;
    if (errno == ENOTDIR) return ENOTDIR;
    char parent[PATH_MAX];
    ddnatv_copy_cstr(parent, sizeof(parent), full);
    *strrchr(parent, '/') = '\0';
    return parent[0] && real_fstatat(AT_FDCWD, parent, &st, 0) != 0 && errno == ENOENT ? ENOENT : 0;
}

static int dsock_bind_locked(int sockfd, const struct sockaddr_un *hashed, const char *full,
                             int (*orig_bind)(int, const struct sockaddr *, socklen_t)) {
    int refusal = dsock_refusal(full);
    struct stat st;
    if (!refusal && real_fstatat(AT_FDCWD, hashed->sun_path, &st, AT_SYMLINK_NOFOLLOW) == 0) {
        // 링크: 제 이름이 이미 없으니 (폴더째 지움, 이름 바꿈) 쓰이지 않는 것이다
        if (S_ISLNK(st.st_mode) || (S_ISSOCK(st.st_mode) && dsock_is_dead(hashed->sun_path))) dsock_unlink(hashed->sun_path);
        else refusal = EADDRINUSE;
    }
    if (refusal) {
        errno = refusal;
        return -1;
    }
    if (orig_bind(sockfd, (const struct sockaddr *)hashed, sizeof(*hashed)) != 0) return -1;
    if (call_orig_syscall(SYS_renameat2, AT_FDCWD, (unsigned long)hashed->sun_path, AT_FDCWD, (unsigned long)full, RENAME_NOREPLACE, 0) == 0) {
        call_orig_syscall(SYS_symlinkat, (unsigned long)full, AT_FDCWD, (unsigned long)hashed->sun_path, 0, 0, 0);
    } else if (errno == EEXIST) { // 훅을 거치지 않은 쪽이 그 사이에 만들었다
        dsock_unlink(hashed->sun_path);
        errno = EADDRINUSE;
        return -1;
    }
    return 0;
}

// bind(): 이름이 길면 답을 ret 에 주고 1. hashed 는 rewrite_unix_socket_path 가 바꾼 주소, guest 는 프로그램이 준 이름
static int dsock_bind(int sockfd, const char *guest, const struct sockaddr_un *hashed,
                      int (*orig_bind)(int, const struct sockaddr *, socklen_t), int *ret) {
    if (!orig_bind || guest[0] != '/' || !dsock_is_hashed(hashed->sun_path, strnlen(hashed->sun_path, DSOCK_SUN_MAX))) return 0;
    char buf[PATH_MAX];
    const char *full = rewrite_path(guest, buf, sizeof(buf));
    if (strlen(full) < DSOCK_SUN_MAX) return 0; // 프로그램이 해시한 이름을 그대로 줬다
    struct dsock_lock lock;
    int got = dsock_lock(&lock, hashed->sun_path);
    if (!got) return 0;
    if (got < 0) {
        errno = EADDRINUSE;
        *ret = -1;
        return 1;
    }
    int saved = errno;
    *ret = dsock_bind_locked(sockfd, hashed, full, orig_bind);
    if (*ret == 0) errno = saved;
    dsock_unlock(&lock, hashed->sun_path);
    return 1;
}

// 이름이 길고 제 이름에 파일이 있으면, 그 파일을 열어 to 를 /proc/self/fd/N 으로 채우고 연 fd 를 준다. 아니면 -1 (그때는 hashed 를 쓴다).
// guest 는 링크를 따라간 이름, hashed 는 rewrite_unix_socket_path 가 바꾼 이름
static int dsock_open(const char *guest, const char *hashed, struct sockaddr_un *to) {
    if (guest[0] != '/' || !dsock_is_hashed(hashed, strnlen(hashed, DSOCK_SUN_MAX))) return -1;
    char buf[PATH_MAX];
    const char *full = rewrite_path(guest, buf, sizeof(buf));
    if (strlen(full) < DSOCK_SUN_MAX) return -1;
    int saved = errno;
    int fd = (int)call_orig_syscall(SYS_openat, AT_FDCWD, (unsigned long)full, O_PATH | O_CLOEXEC, 0, 0, 0);
    errno = saved;
    if (fd < 0) return -1;
    memset(to, 0, sizeof(*to));
    to->sun_family = AF_UNIX;
    snprintf(to->sun_path, sizeof(to->sun_path), "/proc/self/fd/%d", fd);
    return fd;
}

static void dsock_done(int fd) {
    if (fd < 0) return;
    int saved = errno;
    dsock_close(fd);
    errno = saved;
}

// connect(): 이름이 길고 제 이름에 파일이 있으면 답을 ret 에 주고 1
static int dsock_connect(int sockfd, const char *guest, const struct sockaddr_un *hashed,
                         int (*orig_connect)(int, const struct sockaddr *, socklen_t), int *ret) {
    struct sockaddr_un to;
    int fd = orig_connect ? dsock_open(guest, hashed->sun_path, &to) : -1;
    if (fd < 0) return 0;
    *ret = orig_connect(sockfd, (struct sockaddr *)&to, sizeof(to));
    dsock_done(fd);
    return 1;
}

// sendto()·sendmsg() 의 받는 쪽이 유닉스 소켓의 경로면 connect 와 같이 바꿔 to 에 넣고 1.
// 상류는 이 둘의 이름을 바꾸지 않아 짧은 이름도 ENOENT 였다. 보낸 뒤 dsock_done(*fd).
// recvfrom 이 알려 준 보낸 쪽의 이름은 rootfs 가 붙은 진짜 경로이고, rewrite_path 가 그대로 두므로 답장도 된다
static int dsock_dest(const void *addr, socklen_t addrlen, struct sockaddr_un *to, int *fd) {
    const struct sockaddr_un *sun = addr;
    const size_t head = offsetof(struct sockaddr_un, sun_path);
    if (!addr || addrlen <= head || sun->sun_family != AF_UNIX || sun->sun_path[0] == '\0') return 0;
    char guest[DSOCK_SUN_MAX + 1], followed[PATH_MAX];
    size_t max = addrlen - head < DSOCK_SUN_MAX ? addrlen - head : DSOCK_SUN_MAX;
    memcpy(guest, sun->sun_path, max);
    guest[max] = '\0';
    const char *path = guest[0] == '/' ? follow_guest_link(guest, followed, sizeof(followed)) : guest;
    char name[DSOCK_SUN_MAX] = "";
    int dir = -1; // rootfs 의 경로가 해시한 이름도 넘칠 만큼 길면 상류가 name 을 이 fd 를 거치는 이름으로 준다 (폰에서는 55자라 없다)
    rewrite_unix_socket_path(path, name, sizeof(name), &dir);
    *fd = dir < 0 ? dsock_open(path, name, to) : -1;
    if (*fd < 0) {
        *fd = dir;
        memset(to, 0, sizeof(*to));
        to->sun_family = AF_UNIX;
        memcpy(to->sun_path, name, sizeof(name));
    }
    return 1;
}

// unlink()·unlinkat() 이 full 을 지운 뒤(답 ret): 해시한 이름에 남은 것도 치우고, 프로그램에 줄 답을 준다.
// 거의 모든 긴 이름은 소켓이 아니다: 그때 드는 것은 전과 같이 시스템 콜 하나다
static int dsock_unlinked(const char *full, int ret) {
    char hashed[DSOCK_SUN_MAX];
    struct stat st;
    if ((ret != 0 && errno != ENOENT) || !dsock_hashed(full, hashed)) return ret;
    int saved = errno;
    struct dsock_lock lock;
    if (real_fstatat(AT_FDCWD, hashed, &st, AT_SYMLINK_NOFOLLOW) == 0 && dsock_lock(&lock, hashed) > 0) {
        // 그 사이 다른 프로세스가 같은 이름에 묶었으면 그 프로세스의 것이다
        struct stat own;
        if (real_fstatat(AT_FDCWD, full, &own, AT_SYMLINK_NOFOLLOW) != 0 && errno == ENOENT &&
            real_fstatat(AT_FDCWD, hashed, &st, AT_SYMLINK_NOFOLLOW) == 0 &&
            dsock_unlink(hashed) == 0 && S_ISSOCK(st.st_mode)) ret = 0; // 파일이 해시한 이름에만 있었다
        dsock_unlock(&lock, hashed);
    }
    errno = saved;
    return ret;
}

// 프로그램이 getsockname 으로 받은 이름(해시한 이름)을 지울 때: 그 링크가 가리키는 소켓을 먼저 지운다
static void dsock_unlink_named(const char *target) {
    if (!target || !dsock_is_hashed(target, strlen(target))) return;
    int saved = errno;
    char full[PATH_MAX], again[DSOCK_SUN_MAX];
    struct dsock_lock lock;
    struct stat st;
    if (dsock_lock(&lock, target) > 0) {
        long n = call_orig_syscall(SYS_readlinkat, AT_FDCWD, (unsigned long)target, (unsigned long)full, sizeof(full) - 1, 0, 0);
        if (n > 0) {
            full[n] = '\0';
            if (dsock_hashed(full, again) && strcmp(again, target) == 0 &&
                real_fstatat(AT_FDCWD, full, &st, AT_SYMLINK_NOFOLLOW) == 0 && S_ISSOCK(st.st_mode)) dsock_unlink(full);
        }
        dsock_unlock(&lock, target);
    }
    errno = saved;
}

#endif /* !DDNATV_HOST_TEST */
