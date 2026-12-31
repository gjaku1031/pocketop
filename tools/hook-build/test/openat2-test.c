// openat2-test.sh 가 빌드해 훅 아래에서 돌린다 (pocketop/openat2.c, guest-tar).
// 이 프로세스의 openat2 를 ENOSYS 로 막되, 다섯째 인자에 표식을 단 호출만 커널에 보낸다. 그래서 같은 물음을 훅의 흉내와 진짜 커널에 나란히 묻는다.
// 쓰기: openat2-test same|odd|race|signal|mount
#define _GNU_SOURCE
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <pthread.h>
#include <signal.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/time.h>
#include <unistd.h>

#define MARK 0x6b656e21u
#define BENEATH 8u
#define NO_LINKS 4u
#define NO_MAGIC 2u
struct how { uint64_t flags, mode, resolve; };
// glibc 2.43 의 선언(struct open_how)과 겹치지 않게 다른 이름으로 같은 심볼을 부른다.
// 약한 참조: 실행 때 LD_PRELOAD 한 훅의 openat2 로 묶인다. glibc 에 openat2 가 없는 기계(2.42 아래, GitHub 의 arm64 기계는 우분투 24.04 의
// 2.39)에서도 링크된다. 훅이 내주지 않으면 main 이 처음에 틀림으로 끝낸다
extern int hook_openat2(int, const char *, struct how *, size_t) __asm__("openat2") __attribute__((weak));

static int fail;
#define CHECK(ok, ...) do { if (!(ok)) { printf("틀림: " __VA_ARGS__); printf("\n"); fail = 1; } } while (0)

// 훅을 거치지 않는 시스템 콜. noinline·noipa 라 번호가 레지스터로 들어와 svc 앞에 `mov x8, #번호` 가 없다: 훅의 rawsys.c 는
// Bun 이 아닌 프로그램에서는 그런 svc 를 고치지 않는다 (번호를 바로 앞에 적은 svc 만 고친다)
__attribute__((noinline, noipa)) static long raw(long nr, long a, long b, long c, long d, long e) {
    register long x8 __asm__("x8") = nr;
    register long x0 __asm__("x0") = a;
    register long x1 __asm__("x1") = b;
    register long x2 __asm__("x2") = c;
    register long x3 __asm__("x3") = d;
    register long x4 __asm__("x4") = e;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3), "r"(x4) : "memory");
    if (x0 >= 0) return x0;
    errno = (int)-x0;
    return -1;
}
static int kernel_openat2(int dirfd, const char *path, struct how *h) {
    return (int)raw(437, dirfd, (long)path, (long)h, sizeof(*h), MARK);
}
static void filter(void) {
    struct sock_filter f[] = {
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr)),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 437, 0, 2),
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, args[4])),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, MARK, 0, 1),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ERRNO | ENOSYS),
    };
    // 훅의 prctl 은 게스트가 seccomp 를 거는 것을 막는다
    struct sock_fprog p = { sizeof(f) / sizeof(f[0]), f };
    if (raw(SYS_prctl, PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) || raw(SYS_prctl, PR_SET_SECCOMP, SECCOMP_MODE_FILTER, (long)&p, 0, 0)) { perror("seccomp"); exit(1); }
}
static int open_fds(void) {
    int n = 0;
    DIR *d = opendir("/proc/self/fd");
    while (d && readdir(d)) n++;
    if (d) closedir(d);
    return n;
}
// fd 가 가리키는 진짜 경로 (훅을 거치지 않고)
static void where(int fd, char *out, size_t size) {
    char link[64];
    snprintf(link, sizeof(link), "/proc/self/fd/%d", fd);
    long n = raw(SYS_readlinkat, AT_FDCWD, (long)link, (long)out, (long)size - 1, 0);
    out[n < 0 ? 0 : n] = '\0';
}
static void put(const char *path, const char *text) {
    int fd = open(path, O_CREAT | O_WRONLY | O_TRUNC, 0644);
    if (fd < 0 || write(fd, text, strlen(text)) < 0) { perror(path); exit(1); }
    close(fd);
}
static void ln(const char *to, const char *at) { if (symlink(to, at)) { perror(at); exit(1); } }
static void go(const char *dir) { if (chdir(dir)) { perror(dir); exit(1); } }

static void tree(const char *top) {
    mkdir(top, 0755);
    go(top);
    mkdir("outside", 0755); put("outside/x", "밖");
    mkdir("t", 0755);
    go("t");
    mkdir("a", 0755); mkdir("a/b", 0755); mkdir("a/b/c", 0755); mkdir("shut", 0);
    put("a/x", "x"); put("a/b/c/y", "yy"); put("z", "zzz"); put("locked", "l"); raw(SYS_fchmodat, AT_FDCWD, (long)"locked", 0, 0, 0); raw(SYS_fchmodat, AT_FDCWD, (long)"shut", 0, 0, 0); // 훅의 chmod 는 닫아 두지 않는다
    ln("..", "a/up"); ln(".", "a/self"); ln("/tmp", "a/abs"); ln("a/b", "l1"); ln("l1/", "l2"); ln("a/x", "l3"); ln("loop", "loop");
    ln("../outside", "out"); ln("../outside/x", "outx"); ln("nowhere", "dang"); ln("a/new", "mk"); ln("../../a/x", "a/b/back");
    ln("a/b/../../a/up/a", "wind"); ln("l3/", "l4"); ln("../t/a", "round"); ln("/", "root");
    ln("z", "n0");
    for (int i = 1; i < 45; i++) { char a[8], b[8]; snprintf(a, 8, "n%d", i - 1); snprintf(b, 8, "n%d", i); ln(a, b); }
}

static int same(const char *top, int argc, char **argv) { // 더 줄 수 있는 것: <씨앗> <물음 수>
    static const char *names[] = { "a", "a", "a", "a", "a", "a", "b", "b", "b", "b", "b", "c", "c", "self", "self", "up", "up", "wind", "round", ".", ".", "x", "y", "z", "up", "self", "abs", "l1", "l1", "l2", "l3", "l4", "loop", "out", "outx",
        "dang", "mk", "back", "wind", "round", "root", "shut", "locked", "n5", "n38", "n39", "n40", "n41", "n44", "new", "none", ".", ".", "..", "..", "..", "..." };
    static const char *dirs[] = { ".", ".", ".", "a", "a/b", "a/b/c" };
    char one[512], two[512], at[2][512], path[512];
    int fds[2][6], root[2], opened = 0, refused = 0;
    snprintf(one, sizeof(one), "%s/one", top); snprintf(two, sizeof(two), "%s/two", top);
    umask(022);
    tree(one); tree(two);
    for (int t = 0; t < 2; t++) {
        char d[600];
        snprintf(d, sizeof(d), "%s/t", t ? two : one);
        root[t] = open(d, O_RDONLY | O_DIRECTORY);
        where(root[t], at[t], sizeof(at[t]));
        for (int i = 0; i < 6; i++) fds[t][i] = openat(root[t], dirs[i], O_PATH | O_DIRECTORY);
    }
    filter();
    struct how probe = { O_PATH, 0, BENEATH };
    int ok = kernel_openat2(root[0], ".", &probe);
    if (ok < 0) { printf("이 커널에 openat2 가 없어 견줄 수 없다: %s\n", strerror(errno)); return 1; }
    close(ok);
    int before = open_fds();
    srand(argc > 2 ? (unsigned)atoi(argv[2]) : 20261215);
    int asks = argc > 3 ? atoi(argv[3]) : 20000;
    for (int n = 0; n < asks && !fail; n++) {
        size_t len = 0;
        path[0] = '\0';
        for (int i = rand() % 6 + (rand() % 200 != 0); i > 0; i--)
            len += (size_t)snprintf(path + len, sizeof(path) - len, "%s%s", names[(size_t)rand() % (sizeof(names) / sizeof(*names))], i > 1 ? (rand() % 8 ? "/" : "//") : rand() % 5 ? "" : "/");
        if (rand() % 300 == 0) { memmove(path + 1, path, len + 1); path[0] = '/'; }
        static const uint64_t modes[] = { O_RDONLY, O_RDONLY, O_PATH, O_PATH, O_RDWR, O_WRONLY, O_CREAT | O_WRONLY, O_CREAT | O_RDWR | O_EXCL, O_CREAT | O_WRONLY | O_TRUNC, O_WRONLY | O_APPEND };
        struct how h = { modes[rand() % 10], 0, BENEATH };
        if (rand() % 2) h.flags |= O_NOFOLLOW;
        if (rand() % 2) h.flags |= O_CLOEXEC;
        if (!(h.flags & O_CREAT) && rand() % 2) h.flags |= O_DIRECTORY;
        if (!(h.flags & O_PATH) && rand() % 2) h.flags |= O_NONBLOCK;
        if (h.flags & O_CREAT) { static const int m[] = { 0600, 0666, 0777, 04755, 0, 0444 }; h.mode = (uint64_t)m[rand() % 6]; }
        if (rand() % 8 == 0) h.resolve |= NO_LINKS;
        if (rand() % 8 == 0) h.resolve |= NO_MAGIC;
        int d = rand() % 7, cwd = d == 6, fd[2], err[2];
        char got[2][512] = { "", "" };
        struct stat st[2];
        memset(st, 0, sizeof(st));
        for (int t = 0; t < 2; t++) { // 0 = 커널, 1 = 훅
            if (cwd && fchdir(root[t])) return 1;
            errno = 0;
            fd[t] = t ? hook_openat2(cwd ? AT_FDCWD : fds[t][d], path, &h, sizeof(h)) : kernel_openat2(cwd ? AT_FDCWD : fds[t][d], path, &h);
            // 커널은 안에서 처음부터 다시 찾을 때(RCU 걷기를 그만둘 때) 앞에서 센 링크를 또 센다. 그때만 나오는 ELOOP 은 다시 묻는다
            for (int again = 0; t == 0 && fd[0] < 0 && errno == ELOOP && again < 5; again++) fd[0] = kernel_openat2(cwd ? AT_FDCWD : fds[0][d], path, &h);
            // ".." 을 지나는 사이 이 기계의 누가 파일 이름을 바꾸거나 마운트하면 커널은 EAGAIN 으로 다시 물으라고 한다 (openat2(2))
            for (int again = 0; t == 0 && fd[0] < 0 && errno == EAGAIN && again < 10000; again++) fd[0] = kernel_openat2(cwd ? AT_FDCWD : fds[0][d], path, &h);
            err[t] = fd[t] < 0 ? errno : 0;
            if (fd[t] >= 0) { char full[512]; where(fd[t], full, sizeof(full)); snprintf(got[t], sizeof(got[t]), "%s", strncmp(full, at[t], strlen(at[t])) ? full : full + strlen(at[t])); fstat(fd[t], &st[t]); }
        }
        int same = err[0] == err[1] && !strcmp(got[0], got[1]) && st[0].st_mode == st[1].st_mode && st[0].st_size == st[1].st_size;
        if (same && fd[0] >= 0) same = !((fcntl(fd[0], F_GETFL) ^ fcntl(fd[1], F_GETFL)) & (int)(h.flags | ~(O_NOFOLLOW | O_DIRECTORY))) && // 훅이 안에서 더한 O_NOFOLLOW·O_DIRECTORY 는 표시만 남는다
            fcntl(fd[0], F_GETFD) == fcntl(fd[1], F_GETFD);
        CHECK(same, "%d '%s' flags %llo mode %llo resolve %llx: 커널 '%s' %s, 훅 '%s' %s (%o %lld %x / %o %lld %x)", d, path, (unsigned long long)h.flags, (unsigned long long)h.mode, (unsigned long long)h.resolve, got[0], strerror(err[0]), got[1], strerror(err[1]), st[0].st_mode, (long long)st[0].st_size, fd[0] < 0 ? 0 : fcntl(fd[0], F_GETFL), st[1].st_mode, (long long)st[1].st_size, fd[1] < 0 ? 0 : fcntl(fd[1], F_GETFL));
        fd[0] >= 0 ? opened++ : refused++;
        for (int t = 0; t < 2; t++) {
            if (fd[t] >= 0) close(fd[t]);
            unlinkat(root[t], "a/new", 0); unlinkat(root[t], "new", 0); unlinkat(root[t], "nowhere", 0); unlinkat(root[t], "a/b/new", 0); unlinkat(root[t], "a/b/c/new", 0);
            static const char *more[] = { "none", "a/none", "a/b/none", "a/b/c/none", "...", "a/...", "a/b/...", "a/b/c/..." };
            if (h.flags & O_CREAT) {
                for (size_t i = 0; i < 8; i++) unlinkat(root[t], more[i], 0);
                if (fd[t] >= 0 && got[t][0] == '/' && !strstr("/a/x /a/b/c/y /z /locked", got[t])) unlinkat(root[t], got[t] + 1, 0);
            }
        }
    }
    CHECK(open_fds() == before, "fd 가 샌다: %d → %d", before, open_fds());
    CHECK(opened > asks / 50 && refused > asks / 50, "고르게 묻지 못했다: 열림 %d, 거절 %d", opened, refused);
    if (argc > 3) printf("열림 %d, 거절 %d\n", opened, refused);
    return fail;
}

static int one_at(const char *path, uint64_t flags, uint64_t mode, uint64_t resolve, size_t size) {
    struct how h[2] = { { flags, mode, resolve }, { 0, 0, 0 } };
    errno = 0;
    int fd = hook_openat2(AT_FDCWD, path, h, size);
    if (fd >= 0) { close(fd); return 0; }
    return errno;
}
// 뜻을 다 지킬 수 없는 요청은 전처럼 ENOSYS 다
static int odd(const char *top) {
    go(top);
    mkdir("d", 0755); put("d/f", "f");
    filter();
    size_t s = sizeof(struct how);
    CHECK(one_at("d/f", O_RDONLY, 0, BENEATH, s) == 0, "보통 요청이 안 된다: %s", strerror(errno));
    CHECK(one_at("d/f", O_RDONLY, 0, 0, s) == 0, "resolve 가 없는 요청이 안 된다: %s", strerror(errno));
    static const struct { const char *what; uint64_t flags, mode, resolve; size_t size; } no[] = {
        { "RESOLVE_IN_ROOT", 0, 0, 0x10, 24 }, { "BENEATH|IN_ROOT", 0, 0, 0x18, 24 }, { "NO_XDEV", 0, 0, BENEATH | 1, 24 }, { "CACHED", 0, 0, BENEATH | 0x20, 24 },
        { "NO_SYMLINKS 만", 0, 0, NO_LINKS, 24 }, { "모르는 resolve", 0, 0, BENEATH | 0x1000, 24 }, { "모르는 플래그", 1ull << 40, 0, BENEATH, 24 },
        { "O_TMPFILE", O_TMPFILE | O_RDWR, 0600, BENEATH, 24 }, { "O_PATH|O_RDWR", O_PATH | O_RDWR, 0, BENEATH, 24 }, { "O_CREAT|O_DIRECTORY", O_CREAT | O_DIRECTORY, 0600, BENEATH, 24 },
        { "mode 만", 0, 0600, BENEATH, 24 }, { "모르는 mode", O_CREAT | O_WRONLY, 010600, BENEATH, 24 }, { "큰 구조체", 0, 0, BENEATH, 32 },
    };
    for (size_t i = 0; i < sizeof(no) / sizeof(*no); i++) {
        int e = one_at("d/f", no[i].flags, no[i].mode, no[i].resolve, no[i].size);
        CHECK(e == ENOSYS, "%s: ENOSYS 가 아니다 (%s)", no[i].what, e ? strerror(e) : "열림");
    }
    struct how h = { 0, 0, BENEATH };
    errno = 0;
    CHECK(syscall(437, AT_FDCWD, "d/f", &h, sizeof(h)) == -1 && errno == ENOSYS, "syscall() 로 부른 쪽은 제 길로 가야 한다: %s", strerror(errno));
    errno = 77;
    int fd = hook_openat2(AT_FDCWD, "d/f", &h, sizeof(h));
    CHECK(fd >= 0, "errno 시험의 열기");
    close(fd);
    char deep[4200];
    memset(deep, 'q', sizeof(deep)); deep[sizeof(deep) - 1] = 0;
    CHECK(one_at(deep, 0, 0, BENEATH, s) == ENAMETOOLONG, "너무 긴 길");
    deep[300] = 0;
    CHECK(one_at(deep, 0, 0, BENEATH, s) == ENAMETOOLONG, "너무 긴 이름");
    return fail;
}

static volatile int stop;
static char top_path[512];
static void *swap(void *arg) { // 폴더와 밖을 가리키는 링크를 쉬지 않고 맞바꾸고, 안쪽 폴더를 밖으로 옮겼다 되돌린다
    (void)arg;
    while (!stop) {
        renameat2(AT_FDCWD, "in/d", AT_FDCWD, "evil", RENAME_EXCHANGE);
        renameat2(AT_FDCWD, "in/d", AT_FDCWD, "evil", RENAME_EXCHANGE);
        rename("in/p/q", "moved");
        rename("moved", "in/p/q");
    }
    return NULL;
}
static void *opener(void *arg) {
    long *count = arg;
    int in = open("in", O_PATH | O_DIRECTORY);
    static const char *paths[] = { "d/f", "d/new", "p/q/../../secret", "p/q/../../../secret", "p/q/f" };
    for (int i = 0; i < 10000; i++) {
        const char *p = paths[i % 5];
        struct how h = { i % 5 == 1 ? O_CREAT | O_WRONLY : O_RDONLY, i % 5 == 1 ? 0600 : 0, BENEATH };
        int fd = hook_openat2(in, p, &h, sizeof(h));
        if (fd < 0) {
            if (errno == ENOSYS) { count[2]++; break; }
            continue;
        }
        char text[8] = "";
        if (i % 5 != 1 && read(fd, text, 7) > 0 && text[0] == 'S') count[1]++;
        count[0]++;
        close(fd);
    }
    close(in);
    return NULL;
}
static int race(const char *top) {
    snprintf(top_path, sizeof(top_path), "%s", top);
    go(top);
    mkdir("out", 0755); put("out/f", "S"); put("secret", "S");
    mkdir("in", 0755); mkdir("in/d", 0755); put("in/d/f", "ok"); mkdir("in/p", 0755); mkdir("in/p/q", 0755); put("in/p/q/f", "ok");
    ln("../out", "evil");
    filter();
    int before = open_fds();
    pthread_t s, t[4];
    long count[4][3] = { { 0 } };
    pthread_create(&s, NULL, swap, NULL);
    for (int i = 0; i < 4; i++) pthread_create(&t[i], NULL, opener, count[i]);
    long opened = 0;
    for (int i = 0; i < 4; i++) {
        pthread_join(t[i], NULL);
        opened += count[i][0];
        CHECK(count[i][1] == 0, "바꿔치는 사이 밖의 파일을 %ld 번 열었다", count[i][1]);
        CHECK(count[i][2] == 0, "ENOSYS");
    }
    stop = 1;
    pthread_join(s, NULL);
    CHECK(access("out/new", F_OK) != 0, "밖에 파일을 만들었다");
    CHECK(opened > 500, "거의 열지 못했다: %ld", opened);
    CHECK(open_fds() == before, "fd 가 샌다");
    return fail;
}

static volatile sig_atomic_t hits, bad;
static void on_alarm(int sig) {
    (void)sig;
    int saved = errno;
    struct how h = { O_RDONLY | O_CLOEXEC, 0, BENEATH };
    int fd = hook_openat2(AT_FDCWD, "d/l/../f", &h, sizeof(h));
    if (fd < 0) bad++; else { hits++; close(fd); }
    errno = saved;
}
static int in_signal(const char *top) {
    go(top);
    mkdir("d", 0755); mkdir("d/e", 0755); put("d/f", "f"); ln("e", "d/l");
    filter();
    // 훅은 경로 버퍼를 스택에 둔다: 이 서버에서 재니 openat 이 34 KB, openat2 의 흉내가 65 KB 를 썼다
    stack_t st = { .ss_sp = malloc(262144), .ss_size = 262144 };
    sigaltstack(&st, NULL);
    struct sigaction sa = { .sa_handler = on_alarm, .sa_flags = SA_ONSTACK | SA_RESTART };
    sigaction(SIGALRM, &sa, NULL);
    // libc 에 openat2 가 없으면(2.43 전) 훅이 부를 때마다 dlsym 으로 다시 찾던 것: 못 찾은 dlsym 은 dlerror 에 글을 남긴다.
    // 처리기 안의 dlsym 은 ld.so 의 자물쇠나 malloc 에 걸린다
    struct how first = { O_RDONLY, 0, BENEATH };
    for (int i = 0; i < 2; i++) {
        dlerror();
        int fd = hook_openat2(AT_FDCWD, "d/f", &first, sizeof(first));
        if (fd >= 0) close(fd);
    }
    const char *looked = dlerror();
    CHECK(!looked, "두 번째에도 dlsym 으로 찾는다: %s", looked);
    // 흉내 낸 CPU 에서는 한 번 여는 데 1ms 가까이 걸린다: 더 촘촘하면 처리기만 돌고 나아가지 못한다
    struct itimerval it = { { 0, 5000 }, { 0, 5000 } };
    setitimer(ITIMER_REAL, &it, NULL);
    for (int i = 0; hits + bad < 100; i++) {
        struct how h = { O_RDONLY, 0, BENEATH };
        int fd = hook_openat2(AT_FDCWD, i % 2 ? "d/l/../f" : "d/l/../../../x", &h, sizeof(h));
        if (i % 2 ? fd < 0 : (fd >= 0 || errno != EXDEV)) { CHECK(0, "%d: %s", i, strerror(errno)); break; }
        if (fd >= 0) close(fd);
    }
    memset(&it, 0, sizeof(it));
    setitimer(ITIMER_REAL, &it, NULL);
    CHECK(bad == 0, "시그널 안에서: 열림 %d, 실패 %d", (int)hits, (int)bad);
    return fail;
}

// 묶은 폴더(/w/mnt = rootfs 밖)와 /proc. top 은 묶은 자리의 부모다
static int mount(const char *top) {
    char text[16] = "";
    go(top);
    ln("/etc", "abs"); ln("mnt/in", "through"); ln("../etc", "rel");
    int dir = open(".", O_PATH | O_DIRECTORY), proc = open("/proc", O_PATH | O_DIRECTORY), fd;
    filter();
    struct how h = { O_RDONLY, 0, BENEATH };
#define AT(d, p, want) do { fd = hook_openat2(d, p, &h, sizeof(h)); int e = fd < 0 ? errno : 0; CHECK(e == (want), "%s: %s", p, strerror(e)); \
        if (fd >= 0) { memset(text, 0, sizeof(text)); CHECK(read(fd, text, 15) >= 0 || errno == EISDIR, "%s 읽기", p); close(fd); } } while (0)
    AT(dir, "mnt/in/f", 0); CHECK(!strcmp(text, "bound"), "묶은 폴더의 파일이 아니다: '%s'", text);
    AT(dir, "through/f", 0); CHECK(!strcmp(text, "bound"), "링크로 간 묶은 폴더의 파일이 아니다: '%s'", text);
    AT(dir, "mnt/in/../in/f", 0); CHECK(!strcmp(text, "bound"), "..로 간 묶은 폴더의 파일이 아니다: '%s'", text);
    AT(dir, "mnt/../../etc/passwd", EXDEV);
    AT(dir, "mnt/abs/passwd", EXDEV);
    AT(dir, "mnt/rel/passwd", EXDEV);
    AT(dir, "abs/passwd", EXDEV);
    AT(dir, "rel/passwd", EXDEV);
    AT(proc, "self/status", 0);
    AT(proc, "self/root/etc/passwd", EXDEV);
    AT(proc, "self/cwd/x", EXDEV);
    AT(proc, "self/exe", EXDEV);
    return fail;
}

int main(int argc, char **argv) {
    char top[256];
    if (argc < 2) return 2;
    if (!hook_openat2) { printf("틀림: openat2 가 없다 (훅이 실리지 않았거나 내주지 않는다)\n"); return 1; }
    snprintf(top, sizeof(top), "/tmp/%s", argv[1]);
    if (mkdir(top, 0755)) { perror(top); return 1; }
    int rc = !strcmp(argv[1], "same") ? same(top, argc, argv) : !strcmp(argv[1], "odd") ? odd(top) : !strcmp(argv[1], "race") ? race(top)
        : !strcmp(argv[1], "signal") ? in_signal(top) : !strcmp(argv[1], "mount") ? mount("/w") : 2;
    if (rc == 0) puts("ok");
    return rc;
}
