// 훅이 "프로그램이 직접 부른 경로 시스템 콜"을 받는지 보는 시험 프로그램 (pocketop/rawsys.c, F-37). 빌드·실행은 rawsys-test.sh.
//   -DBUN       Bun 실행 파일 흉내: PIE 가 아니고 소유자 "Bun" 인 ELF 노트가 있다 (Claude Code 와 같은 꼴)
//   (없으면)    다른 런타임 흉내: PIE 이고 노트가 없다 (rustix 를 쓰는 Rust, Zig 프로그램의 꼴)
//   -DLIB       dlopen 으로 올리는 라이브러리 (Node·Bun 의 네이티브 모듈 꼴): rawsys_lib_paths() 하나를 낸다
//   -DGOLIB     (-DLIB 과 함께) Go 라이브러리 꼴(-buildmode=c-shared): Go 의 노트가 있고, Go 의 Syscall6 처럼 번호와 인자를
//               스택에서 읽어 svc 를 부른다. 그것을 4 KiB 밖에 없는 스택(아래는 막은 쪽)에서 부른다: 고루틴 스택 흉내
//   -DFAR       (-DBUN 과 함께) 코드 하나를 .fartext 에 따로 둔다. 링크할 때 128 MiB 넘게 떨어뜨려 스텁 자리 묶음이 둘이 되게 한다
//   -DODD       (-DBUN 과 함께) 번호를 메모리에서 읽는 svc 하나를 둔다: 훅이 번호를 못 읽어 알림을 남겨야 한다
// 직접 부르는 자리는 거의 `mov w8, #번호` 바로 뒤의 `svc #0` 이다: Bun(rustix)·rustix 가 인라인 asm 으로 만드는 꼴.
// reg_syscall 은 번호를 레지스터로 받는 꼴(인라인되지 않은 syscall(번호, …), Bun 1.5 의 syscall_at)이다.
// 쓰기: rawsys-test paths | raw-off | getcwd <바라는 답> | lib <라이브러리> | lib-untouched <라이브러리> | exec <프로그램> [인자…] | bench
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <link.h>
#include <signal.h>
#include <sys/mman.h>
#include <sys/wait.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <time.h>
#include <unistd.h>

#define OPAQUE_STR2(x) #x
#define OPAQUE_STR1(x) OPAQUE_STR2(x)
#define OPAQUE_STR OPAQUE_STR1(OPAQUE)

#if defined(BUN) && !defined(LIB)
__asm__(".pushsection .note.bun,\"a\",%note\n"
        ".balign 4\n"
        ".long 4, 8, 1\n"
        ".asciz \"Bun\"\n"
        ".quad 0\n"
        ".popsection\n");
#endif

// 번호가 상수인 직접 호출: 컴파일러가 svc 바로 앞에 movz w8 을 둔다
#define RAW(nr, a, b, c, d, e) raw_call_##nr((long)(a), (long)(b), (long)(c), (long)(d), (long)(e))
#define DEFINE_RAW(nr)                                                                                       \
    static inline __attribute__((always_inline)) long raw_call_##nr(long a, long b, long c, long d, long e) { \
        register long x8 __asm__("x8") = nr, x0 __asm__("x0") = a, x1 __asm__("x1") = b;                       \
        register long x2 __asm__("x2") = c, x3 __asm__("x3") = d, x4 __asm__("x4") = e;                        \
        __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3), "r"(x4) : "memory", "cc");  \
        return x0;                                                                                           \
    }
DEFINE_RAW(17)  // getcwd
DEFINE_RAW(34)  // mkdirat
DEFINE_RAW(35)  // unlinkat
DEFINE_RAW(48)  // faccessat
DEFINE_RAW(56)  // openat
DEFINE_RAW(57)  // close
DEFINE_RAW(63)  // read
DEFINE_RAW(64)  // write
DEFINE_RAW(78)  // readlinkat
DEFINE_RAW(79)  // newfstatat
DEFINE_RAW(80)  // fstat
DEFINE_RAW(172) // getpid: 경로 호출이 아니다
DEFINE_RAW(276) // renameat2
DEFINE_RAW(291) // statx
DEFINE_RAW(437) // openat2
DEFINE_RAW(439) // faccessat2

// Claude Code 2.1.345~2.1.353 의 lstat 자리 꼴: x8 을 정한 뒤 tbnz 로 갈라져, 한쪽 svc 의 앞 8 명령에는 movz w8 이 없다.
// flags 에 AT_SYMLINK_NOFOLLOW(0x100)가 있으면 그쪽(1:)으로 간다.
long bun_fstatat(const char *path, struct stat *st, long flags);
__asm__(".text\n"
        ".p2align 4\n"
        ".type bun_fstatat, %function\n"
        "bun_fstatat:\n"
        "    mov x9, x0\n"
        "    mov x10, x1\n"
        "    mov x4, x2\n"
        "    mov w8, #79\n"
        "    mov w0, #-100\n"
        "    mov x1, x9\n"
        "    mov x2, x10\n"
        "    tbnz w4, #8, 1f\n"
        "    mov x3, xzr\n"
        "    svc #0\n"
        "    ret\n"
        "    nop\n" "    nop\n" "    nop\n" "    nop\n" "    nop\n" "    nop\n" "    nop\n" "    nop\n"
        "1:  mov w3, #256\n"
        "    svc #0\n"
        "    ret\n"
        ".size bun_fstatat, .-bun_fstatat\n");

#ifndef LIB
// 번호를 레지스터로 받는 직접 호출: `mov x8, x0` 뒤의 svc. 훅은 Bun 실행 파일에서만 고친다
long reg_syscall(long nr, long a, long b, long c);
__asm__(".text\n"
        ".p2align 4\n"
        ".type reg_syscall, %function\n"
        "reg_syscall:\n"
        "    mov x8, x0\n"
        "    mov x0, x1\n"
        "    mov x1, x2\n"
        "    mov x2, x3\n"
        "    svc #0\n"
        "    ret\n"
        ".size reg_syscall, .-reg_syscall\n");
#endif

#if defined(BUN) && defined(FAR)
// 멀리 떨어진 코드의 openat (rawsys-test.sh 가 .fartext 를 다른 주소에 링크한다)
long far_openat(const char *path);
__asm__(".pushsection .fartext,\"ax\",%progbits\n"
        ".p2align 4\n"
        ".type far_openat, %function\n"
        "far_openat:\n"
        "    mov x1, x0\n"
        "    mov x0, #-100\n"
        "    mov x2, #0x80000\n" // O_CLOEXEC
        "    mov w8, #56\n"
        "    svc #0\n"
        "    ret\n"
        ".size far_openat, .-far_openat\n"
        ".popsection\n");
#endif

#if defined(LIB) && defined(OPAQUE)
// 번호를 감춘 svc 가 OPAQUE 곳 있는 라이브러리 (부르지는 않는다): 훅이 이 라이브러리를 얼마나 알아보는지를 가른다.
// 읽을 수 있는 자리(이 파일을 LIB 로 지으면 셋)보다 많으면 훅은 이 라이브러리를 고치지 않는다
__asm__(".text\n"
        ".p2align 4\n"
        ".type opaque_calls, %function\n"
        "opaque_calls:\n"
        ".rept " OPAQUE_STR "\n"
        "    ldr x8, [x0]\n"
        "    svc #0\n"
        ".endr\n"
        "    ret\n"
        ".size opaque_calls, .-opaque_calls\n");
// 번호를 레지스터로 받는 직접 호출 (`mov x8, x0` 뒤의 svc): 라이브러리에서는 훅이 고치지 않는다. 덫을 켜면 받는다
long lib_reg_call(long nr, long a, long b, long c, long d);
__asm__(".text\n"
        ".p2align 4\n"
        ".type lib_reg_call, %function\n"
        "lib_reg_call:\n"
        "    mov x8, x0\n"
        "    mov x0, x1\n"
        "    mov x1, x2\n"
        "    mov x2, x3\n"
        "    mov x3, x4\n"
        "    mov x4, #0\n"
        "    mov x5, #0\n"
        "    svc #0\n"
        "    ret\n"
        ".size lib_reg_call, .-lib_reg_call\n");
// 덫으로만 받을 수 있는 호출들: 열기, 만들고 지우기, 안드로이드 앱 필터가 막는 번호(faccessat2: 래퍼가 다시 부르다 또 걸린다)
long rawsys_lib_trapped(void) {
    struct stat st;
    memset(&st, 0, sizeof(st));
    long fd = lib_reg_call(56, AT_FDCWD, (long)"/rawsys-only/marker", O_RDONLY | O_CLOEXEC, 0);
    if (fd < 0) return fd;
    lib_reg_call(57, fd, 0, 0, 0);
    long r = lib_reg_call(34, AT_FDCWD, (long)"/rawsys-only/trap-dir", 0755, 0);
    if (r != 0) return r - 1000;
    r = lib_reg_call(35, AT_FDCWD, (long)"/rawsys-only/trap-dir", AT_REMOVEDIR, 0);
    if (r != 0) return r - 2000;
    r = lib_reg_call(439, AT_FDCWD, (long)"/rawsys-only/marker", R_OK, 0);
    if (r != 0) return r - 3000;
    r = lib_reg_call(79, AT_FDCWD, (long)"/rawsys-only/marker", (long)&st, 0);
    return r == 0 ? (long)st.st_size : r;
}
#endif

#if defined(BUN) && defined(ODD)
// 번호를 메모리에서 읽는 svc: 훅이 어느 시스템 콜인지 알 수 없다 (부르지는 않는다. 있는 것만으로 알림이 나야 한다)
long odd_syscall(const long *nr);
__asm__(".text\n"
        ".p2align 4\n"
        ".type odd_syscall, %function\n"
        "odd_syscall:\n"
        "    ldr x8, [x0]\n"
        "    svc #0\n"
        "    ret\n"
        ".size odd_syscall, .-odd_syscall\n");
#endif

static int g_failed = 0;
static void check(const char *what, long got, long want) {
    if (got == want) return;
    printf("FAIL %s: %ld (바라는 값 %ld)\n", what, got, want);
    g_failed = 1;
}

#if defined(LIB) && defined(GOLIB)
#ifndef NONOTE // NONOTE: Go 노트 없이 같은 꼴 (훅이 Go 로 알아보지 못해 번호를 못 읽은 svc 로 센다: 덫이 받는다)
__asm__(".pushsection .note.go.buildid,\"a\",%note\n"
        ".balign 4\n"
        ".long 4, 8, 4\n"
        ".asciz \"Go\"\n"
        ".byte 0\n"
        ".ascii \"rawsys-t\"\n"
        ".popsection\n");
#endif
// long golike_call(long nr, long a0, long a1, long a2, void *stack_top): stack_top 으로 스택을 옮겨, Go 의
// internal/runtime/syscall.Syscall6 와 같은 일곱 명령(번호와 인자를 [sp+8]..[sp+56] 에서 읽기)과 svc 를 돈다
long golike_call(long nr, long a0, long a1, long a2, void *stack_top);
__asm__(".text\n"
        ".p2align 4\n"
        ".type golike_call, %function\n"
        "golike_call:\n"
        "    mov x9, sp\n"
        "    mov sp, x4\n"
        "    sub sp, sp, #80\n"
        "    stp x9, x30, [sp, #64]\n"
        "    str x0, [sp, #8]\n"
        "    str x1, [sp, #16]\n"
        "    str x2, [sp, #24]\n"
        "    str x3, [sp, #32]\n"
        "    str xzr, [sp, #40]\n"
        "    str xzr, [sp, #48]\n"
        "    str xzr, [sp, #56]\n"
        "    ldr x8, [sp, #8]\n"
        "    ldr x0, [sp, #16]\n"
        "    ldr x1, [sp, #24]\n"
        "    ldr x2, [sp, #32]\n"
        "    ldr x3, [sp, #40]\n"
        "    ldr x4, [sp, #48]\n"
        "    ldr x5, [sp, #56]\n"
        "    svc #0\n"
        "    ldp x9, x30, [sp, #64]\n"
        "    mov sp, x9\n"
        "    ret\n"
        ".size golike_call, .-golike_call\n");

// 고루틴 스택 흉내: 쓸 수 있는 쪽 하나와 그 아래 막은 쪽 하나. 훅이 이 스택에서 C 처리기를 돌리면 막은 쪽에 닿아 죽는다
long rawsys_lib_paths(void) {
    char *m = mmap(NULL, 8192, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (m == MAP_FAILED) return -1000;
    mprotect(m, 4096, PROT_NONE);
    void *top = m + 8192;
    long r = golike_call(34, AT_FDCWD, (long)"/rawsys-only/go-dir", 0755, top); // os.MkdirAll
    if (r != 0) return r;
    long fd = golike_call(56, AT_FDCWD, (long)"/rawsys-only/go-dir/tmp", O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, top); // os.CreateTemp
    if (fd < 0) return fd;
    RAW(57, fd, 0, 0, 0, 0);
    struct stat st;
    r = golike_call(79, AT_FDCWD, (long)"/rawsys-only/marker", (long)&st, top);
    if (r != 0) return r;
    golike_call(35, AT_FDCWD, (long)"/rawsys-only/go-dir/tmp", 0, top);
    r = golike_call(35, AT_FDCWD, (long)"/rawsys-only/go-dir", AT_REMOVEDIR, top); // os.RemoveAll
    munmap(m, 8192);
    return r == 0 ? (long)st.st_size : r;
}
#elif defined(LIB)
// 라이브러리 안의 직접 호출: dlopen 한 뒤에도 경로가 바뀌는지
long rawsys_lib_paths(void) {
    struct stat st;
    memset(&st, 0, sizeof(st));
    long r = RAW(79, AT_FDCWD, "/rawsys-only/marker", &st, 0, 0);
    return r == 0 ? (long)st.st_size : r;
}
#else

// 게스트 경로(rootfs 에만 있는 파일)가 직접 부른 호출에서도 rootfs 로 바뀌는지
static void *paths(void *who) {
    char buf[64] = {0};
    errno = 1234;
    long fd = RAW(56, AT_FDCWD, "/rawsys-only/marker", O_RDONLY | O_CLOEXEC, 0, 0);
    if (fd < 0) { check("openat 게스트 경로", fd, 0); return who; }
    check("read", RAW(63, fd, buf, sizeof(buf) - 1, 0, 0), 8);
    check("내용", strcmp(buf, "in-root\n"), 0);
    struct stat st;
    memset(&st, 0, sizeof(st));
    check("fstat", RAW(80, fd, &st, 0, 0, 0), 0);
    check("fstat 크기", st.st_size, 8);
    struct stat via_libc;
    check("libc stat", stat("/rawsys-only/marker", &via_libc), 0);
    check("fstat 주인은 libc 를 거친 stat 과 같다 (훅이 보이는 주인)", st.st_uid, via_libc.st_uid);
    RAW(57, fd, 0, 0, 0, 0);

    memset(&st, 0, sizeof(st));
    check("newfstatat", RAW(79, AT_FDCWD, "/rawsys-only/marker", &st, 0, 0), 0);
    check("st_size", st.st_size, 8);
    check("faccessat", RAW(48, AT_FDCWD, "/rawsys-only/marker", R_OK, 0, 0), 0);
    check("faccessat2", RAW(439, AT_FDCWD, "/rawsys-only/marker", F_OK, 0, 0), 0);
    check("없는 파일 openat", RAW(56, AT_FDCWD, "/rawsys-only/none", O_RDONLY, 0, 0), -ENOENT);
    check("없는 파일 newfstatat", RAW(79, AT_FDCWD, "/rawsys-only/none", &st, 0, 0), -ENOENT);
    check("없는 파일 faccessat", RAW(48, AT_FDCWD, "/rawsys-only/none", F_OK, 0, 0), -ENOENT);
    check("경로 NULL", RAW(56, AT_FDCWD, 0, O_RDONLY, 0, 0), -EFAULT);
    struct { unsigned long long flags, mode, resolve; } how = { O_RDONLY, 0, 0 };
    check("openat2 는 ENOSYS (부르는 쪽이 openat 으로)", RAW(437, AT_FDCWD, "/rawsys-only/marker", &how, sizeof(how), 0), -ENOSYS);
    check("경로 호출이 아닌 것은 그대로", RAW(172, 0, 0, 0, 0, 0), getpid());
    // 번호가 레지스터로 오는 svc: Bun 실행 파일에서만 고친다 (다른 프로그램에서는 일부러 훅을 비켜 가는 코드일 수 있다)
    long rfd = reg_syscall(56, AT_FDCWD, (long)"/rawsys-only/marker", O_RDONLY | O_CLOEXEC);
#ifdef BUN
    check("번호가 레지스터로 오는 openat (Bun 이라 고침)", rfd >= 0, 1);
#else
    check("번호가 레지스터로 오는 openat (Bun 이 아니라 그대로)", rfd, -ENOENT);
#endif
    if (rfd >= 0) RAW(57, rfd, 0, 0, 0, 0);
    check("번호가 레지스터로 오는 getpid 는 그대로", reg_syscall(172, 0, 0, 0), getpid());
#if defined(BUN) && defined(FAR)
    long ffd = far_openat("/rawsys-only/marker");
    check("멀리 떨어진 코드의 openat (스텁 자리 둘째 묶음)", ffd >= 0, 1);
    if (ffd >= 0) RAW(57, ffd, 0, 0, 0, 0);
#endif

    // lstat: 분기를 건너온 자리 (위의 bun_fstatat)
    memset(&st, 0, sizeof(st));
    check("lstat (분기 뒤 자리)", bun_fstatat("/rawsys-only/link", &st, 0x100), 0);
    check("lstat 은 링크 자체", S_ISLNK(st.st_mode), 1);
    memset(&st, 0, sizeof(st));
    check("stat (분기 앞 자리)", bun_fstatat("/rawsys-only/link", &st, 0), 0);
    check("stat 은 링크를 따라감", st.st_size, 8);

    // statx: rustix 와 Rolldown 이 쓰는 것. NULL 경로는 Rust 의 "statx 가 있나" 물음 (EFAULT)
    struct statx sx;
    memset(&sx, 0, sizeof(sx));
    check("statx", RAW(291, AT_FDCWD, "/rawsys-only/marker", 0, STATX_SIZE, &sx), 0);
    check("statx 크기", (long)sx.stx_size, 8);
    check("statx NULL", RAW(291, AT_FDCWD, 0, 0, STATX_ALL, 0), -EFAULT);

    // 만들기·바꾸기·지우기와 dirfd 기준 상대 경로
    char name[64], dir_name[64], moved[64];
    snprintf(name, sizeof(name), "/rawsys-only/made-%s", (const char *)who);
    snprintf(dir_name, sizeof(dir_name), "/rawsys-only/dir-%s", (const char *)who);
    snprintf(moved, sizeof(moved), "/rawsys-only/dir-%s/moved", (const char *)who);
    fd = RAW(56, AT_FDCWD, name, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0640, 0);
    if (fd < 0) check("openat O_CREAT", fd, 0);
    else {
        check("write", RAW(64, fd, "made\n", 5, 0, 0), 5);
        RAW(57, fd, 0, 0, 0, 0);
    }
    long dir = RAW(56, AT_FDCWD, "/rawsys-only", O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0);
    if (dir < 0) check("openat 폴더", dir, 0);
    else {
        check("dirfd 상대 newfstatat", RAW(79, dir, name + 13, &st, 0, 0), 0);
        check("만든 파일 mode", st.st_mode & 0777, 0640);
        RAW(57, dir, 0, 0, 0, 0);
    }
    check("mkdirat", RAW(34, AT_FDCWD, dir_name, 0755, 0, 0), 0);
    check("renameat2", RAW(276, AT_FDCWD, name, AT_FDCWD, moved, 0), 0);
    check("옮긴 파일", RAW(48, AT_FDCWD, moved, F_OK, 0, 0), 0);
    check("unlinkat 파일", RAW(35, AT_FDCWD, moved, 0, 0, 0), 0);
    check("unlinkat 폴더", RAW(35, AT_FDCWD, dir_name, AT_REMOVEDIR, 0, 0), 0);
    char link[PATH_MAX];
    long n = RAW(78, AT_FDCWD, "/rawsys-only/link", link, sizeof(link) - 1, 0);
    check("readlinkat", n, 6);
    if (n > 0) { link[n] = '\0'; check("readlinkat 내용", strcmp(link, "marker"), 0); }
    check("errno 그대로", errno, 1234);
    return who;
}

// 직접 부른 getcwd: Bun 실행 파일은 커널의 긴 경로, 다른 프로그램은 게스트 경로
static void raw_getcwd(const char *want) {
    char buf[PATH_MAX];
    long n = RAW(17, buf, sizeof(buf), 0, 0, 0);
    if (n <= 0) { check("getcwd", n, 1); return; }
    check("getcwd 길이는 NUL 까지", n, (long)strlen(buf) + 1);
    if (strcmp(buf, want) != 0) {
        printf("FAIL getcwd: '%s' (바라는 값 '%s')\n", buf, want);
        g_failed = 1;
    }
}

static void own_altstack(void);

// lib-threads: 같은 라이브러리 함수를 여러 번 (Go 라이브러리 꼴은 같은 이름을 만들고 지우므로 잠금으로 한 번에 하나씩)
static pthread_mutex_t g_lib_lock = PTHREAD_MUTEX_INITIALIZER;
static void *lib_thread(void *f) {
    long r = 0;
    own_altstack();
    for (int i = 0; i < 50 && r == 0; i++) {
        pthread_mutex_lock(&g_lib_lock);
        long got = ((long (*)(void))f)();
        pthread_mutex_unlock(&g_lib_lock);
        if (got != 8) r = got;
    }
    return (void *)(r == 0 ? 8L : r);
}

// 신호 스택: 작은 스택에서 도는 코드(고루틴)를 가진 프로그램은 스레드마다 이것을 둔다 (Go 런타임이 그렇게 한다)
static void own_altstack(void) {
    stack_t ss = { .ss_sp = mmap(NULL, 65536, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0), .ss_size = 65536 };
    if (ss.ss_sp != MAP_FAILED) sigaltstack(&ss, NULL);
}

// 올라온 라이브러리의 코드가 파일의 것과 같은가: 같으면 1, 다르면 0, 못 봤으면 -1
struct same_arg { ElfW(Addr) base; const char *path; int same; };
static int same_cb(struct dl_phdr_info *info, size_t size, void *data) {
    (void)size;
    struct same_arg *a = data;
    if (info->dlpi_addr != a->base) return 0;
    int fd = open(a->path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return 1;
    a->same = 1;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) *ph = &info->dlpi_phdr[i];
        if (ph->p_type != PT_LOAD || !(ph->p_flags & PF_X)) continue;
        char *buf = malloc(ph->p_filesz);
        if (!buf || pread(fd, buf, ph->p_filesz, (off_t)ph->p_offset) != (ssize_t)ph->p_filesz ||
            memcmp(buf, (const void *)(info->dlpi_addr + ph->p_vaddr), ph->p_filesz) != 0)
            a->same = 0;
        free(buf);
    }
    close(fd);
    return 1;
}
static int lib_code_same(void *h) {
    struct link_map *lm = NULL;
    if (dlinfo(h, RTLD_DI_LINKMAP, &lm) != 0 || !lm) return -1;
    struct same_arg a = { lm->l_addr, lm->l_name, -1 };
    dl_iterate_phdr(same_cb, &a);
    return a.same;
}

static volatile int g_own_sigsys = 0;
static void own_sigsys(int sig) { (void)sig; g_own_sigsys++; }

static long now_ns(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1000000000L + t.tv_nsec;
}

int main(int argc, char **argv) {
    const char *mode = argc > 1 ? argv[1] : "";
    own_altstack();
    if (!strcmp(mode, "paths")) {
        paths((void *)"main");
        pthread_t t;
        pthread_create(&t, NULL, paths, (void *)"thread");
        pthread_join(t, NULL);
        check("libc access", access("/rawsys-only/marker", R_OK), 0); // libc 를 거친 호출은 전처럼
    } else if (!strcmp(mode, "raw-off")) {
        // DDNATV_RAW_PATHS=0: 직접 부른 호출은 게스트 경로 그대로 커널에 간다 (호스트에 없는 파일)
        check("고치지 않은 openat", RAW(56, AT_FDCWD, "/rawsys-only/marker", O_RDONLY, 0, 0), -ENOENT);
        check("libc access", access("/rawsys-only/marker", R_OK), 0);
    } else if (!strcmp(mode, "getcwd") && argc > 2) {
        raw_getcwd(argv[2]);
    } else if (!strcmp(mode, "lib") && argc > 2) {
        void *h = dlopen(argv[2], RTLD_NOW);
        long (*f)(void) = h ? (long (*)(void))dlsym(h, "rawsys_lib_paths") : NULL;
        if (!f) { printf("FAIL dlopen %s: %s\n", argv[2], dlerror()); return 1; }
        check("dlopen 한 라이브러리의 newfstatat", f(), 8);
    } else if (!strcmp(mode, "lib-threads") && argc > 2) {
        // 같은 라이브러리를 스레드 여덟에서 함께 (Go 라이브러리 꼴은 스레드마다 큰 스택을 따로 잡는다)
        void *h = dlopen(argv[2], RTLD_NOW);
        void *f = h ? dlsym(h, "rawsys_lib_paths") : NULL;
        if (!f) { printf("FAIL dlopen %s: %s\n", argv[2], dlerror()); return 1; }
        pthread_t t[8];
        for (int i = 0; i < 8; i++) pthread_create(&t[i], NULL, lib_thread, f);
        for (int i = 0; i < 8; i++) {
            void *r;
            pthread_join(t[i], &r);
            check("스레드의 라이브러리 호출", (long)r, 8);
        }
    } else if (!strcmp(mode, "lib-untouched") && argc > 2) {
        // 고치지 않는 라이브러리(다 읽지 못한 것, 또는 꺼 둠): 직접 부른 호출은 게스트 경로 그대로 커널에 간다 (호스트에 없는 파일)
        void *h = dlopen(argv[2], RTLD_NOW);
        long (*f)(void) = h ? (long (*)(void))dlsym(h, "rawsys_lib_paths") : NULL;
        if (!f) { printf("FAIL dlopen %s: %s\n", argv[2], dlerror()); return 1; }
        check("고치지 않은 라이브러리의 newfstatat", f(), -ENOENT);
    } else if ((!strcmp(mode, "lib-same") || !strcmp(mode, "lib-changed")) && argc > 2) {
        // 직접 부른 호출이 rootfs 로 가고, 올라온 코드가 파일과 같은지(lib-same: 덫) 다른지(lib-changed: 고쳐 쓰기)
        void *h = dlopen(argv[2], RTLD_NOW);
        long (*f)(void) = h ? (long (*)(void))dlsym(h, "rawsys_lib_paths") : NULL;
        if (!f) { printf("FAIL dlopen %s: %s\n", argv[2], dlerror()); return 1; }
        check("라이브러리의 newfstatat", f(), 8);
        check("올라온 코드가 파일과 같은가", lib_code_same(h), !strcmp(mode, "lib-same"));
    } else if (!strcmp(mode, "lib-trapped") && argc > 2) {
        // 번호를 레지스터로 넘기는 호출들. 프로그램이 제 SIGSYS 처리기를 달아 두어도 훅이 먼저 받고, 그 처리기는 불리지 않는다
        struct sigaction sa;
        memset(&sa, 0, sizeof(sa));
        sa.sa_handler = own_sigsys;
        sigaction(SIGSYS, &sa, NULL);
        void *h = dlopen(argv[2], RTLD_NOW);
        long (*f)(void) = h ? (long (*)(void))dlsym(h, "rawsys_lib_trapped") : NULL;
        if (!f) { printf("FAIL dlopen %s: %s\n", argv[2], dlerror()); return 1; }
        check("레지스터 번호의 직접 호출들", f(), 8);
        check("프로그램의 SIGSYS 처리기가 불린 수", g_own_sigsys, 0);
        check("올라온 코드가 파일과 같은가", lib_code_same(h), 1);
    } else if (!strcmp(mode, "lib-fork-exec") && argc > 3) {
        // 덫을 단 뒤: fork 한 자식에서도 받고, exec 한 프로그램(argv[3]…)은 필터를 물려받은 채 돈다
        void *h = dlopen(argv[2], RTLD_NOW);
        long (*f)(void) = h ? (long (*)(void))dlsym(h, "rawsys_lib_paths") : NULL;
        if (!f) { printf("FAIL dlopen %s: %s\n", argv[2], dlerror()); return 1; }
        check("라이브러리의 newfstatat", f(), 8);
        fflush(stdout);
        pid_t pid = fork();
        if (pid == 0) _exit(f() == 8 ? 0 : 1);
        int st = -1;
        waitpid(pid, &st, 0);
        check("fork 한 자식의 같은 호출", st, 0);
        if (g_failed) { puts("FAILED"); return 1; }
        execv(argv[3], argv + 3);
        printf("exec 실패 errno=%d\n", errno);
        return 126;
    } else if (!strcmp(mode, "exec") && argc > 2) {
        execv(argv[2], argv + 2);
        printf("exec 실패 errno=%d\n", errno);
        return 126;
    } else if (!strcmp(mode, "bench")) {
        // 한 번의 값 (ns): 자주 부르는 fstat(경로 없음)과 newfstatat(경로)과 getpid(고치지 않는 자리)
        struct stat st;
        int fd = (int)RAW(56, AT_FDCWD, "/rawsys-only/marker", O_RDONLY | O_CLOEXEC, 0, 0);
        const int N = 200000;
        long t0 = now_ns();
        for (int i = 0; i < N; i++) RAW(80, fd, &st, 0, 0, 0);
        long t1 = now_ns();
        for (int i = 0; i < N; i++) RAW(79, AT_FDCWD, "/rawsys-only/marker", &st, 0, 0);
        long t2 = now_ns();
        for (int i = 0; i < N; i++) RAW(172, 0, 0, 0, 0, 0);
        long t3 = now_ns();
        printf("bench ns/호출: fstat %ld, newfstatat %ld, getpid %ld\n", (t1 - t0) / N, (t2 - t1) / N, (t3 - t2) / N);
        RAW(57, fd, 0, 0, 0, 0);
        return 0;
    } else {
        fprintf(stderr, "쓰기: %s paths | raw-off | getcwd <답> | lib <라이브러리> | lib-untouched <라이브러리> | exec <프로그램> [인자…] | bench\n", argv[0]);
        return 2;
    }
    puts(g_failed ? "FAILED" : "ok");
    return g_failed;
}
#endif
