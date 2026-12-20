// Pocketop: 상류 DroidDeck 에 없는 파일 (F-37). build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고,
// patches/pocketop-rawsys.patch 가 부르는 줄을 단다. 시험은 test/rawsys-test.sh, 새 Claude Code 판을 볼 때는 count-svc.py.
//
// 어디서 왔나: Cortex (https://github.com/ssfuisu/cortex, Apache-2.0) 1.30.8 의 app/src/main/cpp/hook/bun_syscalls.c
// (commit 6e9d740a, 1.30.6 2ae595df·1.30.7 47190a58 에서 들어온 것)를 옮기고 고쳤다. DroidDeck 의 훅은 같은 Cortex 훅
// (libcortex-hook)에서 이름만 바꿔(cortex → ddnatv) 갈라져 나온 것이라, 이 파일이 부르는 함수들도 거의 같은 자리에 있다.
// 이 파일이 들어오며 Pocketop 이 쓰던 seccomp 덫(pocketop-308-bun-rawtrap)을 뺐다. 고치지 못한 라이브러리만 받는 좁은 덫은
// pocketop/rawtrap.c 에 따로 있다 (기본 꺼짐).
//
// 무엇을 하나: libc 를 거치지 않고 프로그램 자신의 코드에서 `svc #0` 으로 부르는 경로 시스템 콜은 LD_PRELOAD 훅이 못 본다.
// Bun 과 Bun 으로 묶은 실행 파일(Claude Code, opencode), rustix 를 쓰는 Rust 프로그램(cargo), Zig 프로그램이 그렇다.
// 그래서 "/home/ubuntu/.claude.json" 같은 게스트 경로가 rootfs 경로로 바뀌지 않아 없는 파일이 된다.
// 훅이 실린 동적 프로그램마다 (AArch64), 주 실행 파일과 나중에 dlopen 한 라이브러리의 코드에서 경로를 받는 시스템 콜의
// svc 를 찾아, 메모리에서 그 자리를 작은 스텁으로 가는 분기로 바꾼다. 스텁은 레지스터를 모두 지키고 훅의 래퍼
// (openat·fstatat … libc 를 거친 호출이 지나는 그 함수)를 부른 뒤 svc 다음으로 돌아온다.
//   - 그런 svc 가 든 쪽만 프로세스 제 메모리가 된다 (익명 사본을 mremap 으로 끼운다: 파일에서 온 쪽을 고치는 execmod 는
//     SELinux 가 앱에 허락하지 않는다, pidfd.c 와 같다). 나머지는 파일의 것 그대로다.
//   - 찾은 자리는 파일의 확장 속성(user.pocketop.rawsvc)에 크기·시각과 함께 적어, 같은 파일은 한 번만 훑는다.
//   - Go 실행 파일은 건드리지 않는다: gosys(go_programs.c)가 exec 할 때 따로 맡는다. dlopen 한 Go 라이브러리는 고치되, 고루틴
//     스택이 작아 큰 스택으로 옮겨 가서 처리한다 (아래 다른 곳 11).
//   - 끄기: 환경 변수 DDNATV_RAW_PATHS=0 이나 게스트의 파일 /etc/pocketop/rawsys-off 가 있으면 아무것도 바꾸지 않는다.
//     폰에서 문제가 났을 때 새 훅 없이 끄는 길이다 (docs/DEBUGGING.md). 새로 뜨는 프로세스부터 듣는다.
//   - 알림: Bun 실행 파일에서 F-37 이 소리 없이 돌아올 만한 것(번호를 못 읽은 svc, 고친 자리 0, 못 고친 묶음, 적어 둘 수 없을
//     만큼 많은 자리)을 보면 게스트의 /var/log/pocketop-rawsys.log 에 한 줄 남긴다. 같은 파일(크기·시각)에는 한 번만.
//   - DDNATV_RAW_LOG=<절대 경로> 면 고친 자리 수와 걸린 호출을 한 줄씩 그 파일에 덧붙인다 (진단용, 호출마다 파일을 연다).
//
// Cortex 와 다른 곳 (까닭):
//   1. 걸린 호출을 훅의 래퍼로 넘긴다. Cortex 는 경로만 바꿔 커널에 바로 부르고 몇 가지(주인, readlink, getcwd)를 손으로
//      맞춘다. 우리 훅의 래퍼는 경로 말고도 /proc 흉내·memfd 다시 열기·usrmerge 다시 찾기·주인 보이기를 하므로, 직접 부른
//      호출도 libc 를 거친 호출과 똑같이 다루려면 래퍼를 부르는 것이 맞다. 덫 방식(pocketop-308)도 그렇게 했다.
//   2. 스텁을 둘 자리를 고친 자리들 가까이에서 여럿 찾는다. Cortex 는 프로그램 전체(코드의 처음~끝) 앞뒤에서 한 곳만
//      찾아, 코드가 256MB 를 넘게 퍼진 지금의 Claude Code(2.1.353 은 367MB)에서는 자리를 못 찾고 하나도 고치지 않는다.
//   3. 시스템 콜 번호를 svc 앞 64 명령까지 본다 (Cortex 는 8). b·ret 로 블록이 끊기면 그 블록으로 오는 분기를 찾아 거기서
//      읽는다. Claude Code 2.1.345~2.1.353 의 lstat(newfstatat + AT_SYMLINK_NOFOLLOW) 한 자리가 tbnz 로 건너와 Cortex 의
//      규칙으로는 빠진다.
//   4. 스텁이 커널에 그대로 넘기는 길(경로 호출이 아닌 번호)은 svc 를 프로그램의 스택 그대로 부른다. 그래서 잘못 고른
//      자리가 clone·rt_sigreturn 이어도 깨지지 않는다. Cortex 는 스택에 두 값을 얹은 채 부른다.
//   5. Bun 실행 파일은 getcwd 를 커널에 그대로 넘긴다(긴 경로). Claude Code 는 작업 폴더 이름으로 지난 대화를
//      찾는다(~/.claude/projects/<경로>). 게스트 경로로 바꾸면 `claude --resume` 의 목록이 빈다 (getcwd.c). /proc/self/cwd 와
//      /proc/self/fd 의 답도 그래서 긴 경로 그대로다 (paths.c). Cortex 는 다 고친 Bun 에 게스트 경로를 준다.
//   6. openat2 는 -ENOSYS 로 답한다: 부르는 쪽(Bun, cap-std)이 openat 으로 다시 부른다. 덫 방식 때와 같다.
//      안드로이드 앱 필터가 어차피 막는 번호(424 이상)다.
//   7. Bun 실행 파일에서는 번호가 레지스터로 오는 svc(`mov x8, xN; … svc`: 인라인되지 않은 syscall(번호, …) 꼴, Bun 1.5 의
//      syscall_at 같은 것)도 고친다. 스텁이 실행할 때의 x8 로 훅에 넘길지 가르므로 번호를 몰라도 틀리게 돌지 않는다
//      (경로 호출이 아니면 원래 스택 그대로 svc). 덫 방식이 번호와 상관없이 받던 것을 잇는다. Bun 밖에서는 하지 않는다:
//      일부러 훅을 비켜 가려고 그렇게 짠 코드(openat2-test 의 raw)가 있고, 코드 세그먼트 안의 자료가 svc 와 같은 값일 때
//      거르는 힘이 movz 규칙보다 약하다.
//   8. dlopen 뒤에 새 라이브러리를 고치기 전에 dlopen(RTLD_NOLOAD) 로 붙잡는다: 다른 스레드가 그 사이 내려도 풀린 메모리를
//      읽지 않는다. Cortex 는 dl_iterate_phdr 로 본 것을 잡지 않고 고친다. 훑는 중 fork 한 자식은 잠금을 새로 만든다.
//   9. 읽기 권한(PF_R)이 없는 코드 세그먼트(실행 전용)는 훑지 않는다: 읽으면 그 자리에서 죽는다.
//  10. 다 읽지 못한 라이브러리는 고치지 않는다: dlopen 한 라이브러리에서 번호를 못 읽은 svc 가 고칠 자리보다 많으면
//      (직접 부르는 호출의 절반도 알아보지 못한 코드) 한 명령도 바꾸지 않는다. 그 라이브러리의 경로 호출은 0.5.5 때처럼
//      바뀌지 않고 커널에 간다. 이름을 보지 않는 규칙이다.
//      까닭: 제 코드를 지키는 모듈(보호된 영상을 푸는 브라우저의 모듈)은 번호를 감춰 부른다. 0.6.0 시험판에서 그런 모듈의
//      읽을 수 있던 openat 한 자리(못 읽은 svc 는 841곳)를 고쳤더니 라이선스를 받은 뒤 세션이 끝나지 않아 영상이 00:00 에서
//      돌았다 (폰에서 끄는 길로 견줌: 고치지 않을 때만 키가 쓸 수 있게 된다). 처음에는 그 파일 이름을 보고 뺐다.
//      거꾸로 읽은 자리가 더 많은 라이브러리는 전처럼 고친다: Rust 로 만든 네이티브 모듈에는 statx 네 자리에 못 읽은 svc
//      하나가 섞인 것이 있다 (하나라도 있으면 빼는 규칙이면 그 모듈의 경로가 다시 샌다).
//      Go 라이브러리(다른 곳 11)는 Go 노트로 알아보고 제 규칙을 따른다. 주 실행 파일은 전과 같다.
//  11. dlopen 한 Go 라이브러리(-buildmode=c-shared: Electron·Node 의 네이티브 모듈로 Go 를 넣은 것)도 고친다. Cortex 와
//      DroidDeck 은 Go 를 건너뛰고 gosys 는 exec 하는 Go 실행 파일만 고쳐, 그런 라이브러리의 os.MkdirAll·os.CreateTemp 는
//      게스트 경로 그대로 커널에 가 실패했다 (Go 런타임이 든 Electron 프로그램이 첫 동기화에서 멈춤).
//      Go 는 고루틴 스택(800바이트쯤 남음)에서 svc 를 부르므로, 이 라이브러리의 자리는 스레드마다 따로 잡은 큰 스택으로
//      옮겨 가서 C 처리기를 부르는 ddnatv_rawsys_go_slow 로 보낸다. 번호를 스택에서 읽는 Go 의 Syscall6
//      (internal/runtime/syscall, gosys 가 고치는 그 자리)도 고칠 자리로 친다. 주 실행 파일인 Go 는 전처럼 gosys 가 맡는다.

#if !defined(DDNATV_HOST_TEST) && defined(__aarch64__)
#define DDNATV_HAVE_RAWSYS 1

#include <link.h>

// 경로를 받는(또는 경로나 파일 주인을 답하는) 시스템 콜 가운데 훅이 맡는 것. 번호는 AArch64(asm-generic)의 것이고,
// 이 목록은 Cortex 의 bun_path_args 와 같다. count-svc.py 가 이 줄들("case 번호: // 이름")을 읽는다.
static int rawsys_handles(long nr) {
    switch (nr) {
    case 5:   // setxattr
    case 6:   // lsetxattr
    case 8:   // getxattr
    case 9:   // lgetxattr
    case 11:  // listxattr
    case 12:  // llistxattr
    case 14:  // removexattr
    case 15:  // lremovexattr
    case 17:  // getcwd
    case 27:  // inotify_add_watch
    case 33:  // mknodat
    case 34:  // mkdirat
    case 35:  // unlinkat
    case 36:  // symlinkat
    case 37:  // linkat
    case 38:  // renameat
    case 43:  // statfs
    case 45:  // truncate
    case 48:  // faccessat
    case 49:  // chdir
    case 51:  // chroot
    case 53:  // fchmodat
    case 54:  // fchownat
    case 56:  // openat
    case 78:  // readlinkat
    case 79:  // newfstatat
    case 80:  // fstat
    case 88:  // utimensat
    case 264: // name_to_handle_at
    case 276: // renameat2
    case 291: // statx
    case 437: // openat2
    case 439: // faccessat2
    case 452: // fchmodat2
        return 1;
    default:
        return 0;
    }
}

struct rawsys_image;
static void ddnatv_rawtrap_cover(const struct rawsys_image *im, const char *what, uint32_t unknown); // pocketop/rawtrap.c

static int g_rawsys_log_on = 0;
static char g_rawsys_log[PATH_MAX];

__attribute__((noinline, format(printf, 1, 2))) static void rawsys_log(const char *fmt, ...) {
    if (!g_rawsys_log_on) return;
    char line[PATH_MAX + 160];
    int n = snprintf(line, sizeof(line), "%d ", (int)getpid());
    va_list ap;
    va_start(ap, fmt);
    n += vsnprintf(line + n, sizeof(line) - (size_t)n - 1, fmt, ap);
    va_end(ap);
    if (n > (int)sizeof(line) - 2) n = (int)sizeof(line) - 2;
    line[n++] = '\n';
    // 호출마다 연다: 열어 둔 fd 는 프로그램이 닫고 그 번호를 다른 파일에 다시 쓸 수 있다
    int fd = (int)libc_syscall(SYS_openat, AT_FDCWD, g_rawsys_log, O_WRONLY | O_APPEND | O_CREAT | O_CLOEXEC, 0600);
    if (fd < 0) return;
    if (libc_syscall(SYS_write, fd, line, (size_t)n) < 0) { /* 진단용이라 못 써도 넘어간다 */ }
    libc_syscall(SYS_close, fd);
}

// 커널에 그대로 (훅이 손대지 않는 호출: 경로가 NULL 이거나 래퍼가 없는 것). -errno 로 답한다
static long rawsys_svc(long nr, long a0, long a1, long a2, long a3, long a4, long a5) {
    register long x0 __asm__("x0") = a0;
    register long x1 __asm__("x1") = a1;
    register long x2 __asm__("x2") = a2;
    register long x3 __asm__("x3") = a3;
    register long x4 __asm__("x4") = a4;
    register long x5 __asm__("x5") = a5;
    register long x8 __asm__("x8") = nr;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x1), "r"(x2), "r"(x3), "r"(x4), "r"(x5), "r"(x8) : "memory");
    return x0;
}

#define RAWSYS_P(x) ((const char *)(uintptr_t)(x))

// 고친 svc 의 호출 (아래 ddnatv_rawsys_slow 에서). x0-x5 와 x8 이 그때 그대로 온다. svc 처럼 성공은 그 값, 실패는 -errno.
// 래퍼가 -1 과 errno 로 답하면 -errno 로 바꾼다. 프로그램의 errno 는 그대로 둔다 (svc 는 errno 를 건드리지 않는다).
// 시그널 처리기 안의 svc 에서 걸리면 이것도 처리기 안에서 돈다: libc 를 거친 호출과 같은 조건이다.
__attribute__((visibility("hidden"), used)) long ddnatv_rawsys_call(long a0, long a1, long a2, long a3, long a4, long a5, long nr) {
    int saved_errno = errno;
    long r;
    errno = 0;
    switch (nr) {
    case 5:   r = a0 ? setxattr(RAWSYS_P(a0), RAWSYS_P(a1), (const void *)a2, (size_t)a3, (int)a4) : -2; break;
    case 6:   r = a0 ? lsetxattr(RAWSYS_P(a0), RAWSYS_P(a1), (const void *)a2, (size_t)a3, (int)a4) : -2; break;
    case 8:   r = a0 ? getxattr(RAWSYS_P(a0), RAWSYS_P(a1), (void *)a2, (size_t)a3) : -2; break;
    case 9:   r = a0 ? lgetxattr(RAWSYS_P(a0), RAWSYS_P(a1), (void *)a2, (size_t)a3) : -2; break;
    case 11:  r = a0 ? listxattr(RAWSYS_P(a0), (char *)a1, (size_t)a2) : -2; break;
    case 12:  r = a0 ? llistxattr(RAWSYS_P(a0), (char *)a1, (size_t)a2) : -2; break;
    case 14:  r = a0 ? removexattr(RAWSYS_P(a0), RAWSYS_P(a1)) : -2; break;
    case 15:  r = a0 ? lremovexattr(RAWSYS_P(a0), RAWSYS_P(a1)) : -2; break;
    case 17: { // getcwd: 커널은 NUL 까지 센 길이를 답한다. glibc 는 버퍼가 NULL 이면 새로 잡으니 그때는 커널에
        char *p = a0 && a1 ? getcwd((char *)a0, (size_t)a1) : NULL;
        r = a0 && a1 ? (p ? (long)strlen(p) + 1 : -1) : -2;
        break;
    }
    case 27:  r = a1 ? inotify_add_watch((int)a0, RAWSYS_P(a1), (uint32_t)a2) : -2; break;
    case 33:  r = a1 ? mknodat((int)a0, RAWSYS_P(a1), (mode_t)a2, (dev_t)a3) : -2; break;
    case 34:  r = a1 ? mkdirat((int)a0, RAWSYS_P(a1), (mode_t)a2) : -2; break;
    case 35:  r = a1 ? unlinkat((int)a0, RAWSYS_P(a1), (int)a2) : -2; break;
    case 36:  r = a0 && a2 ? symlinkat(RAWSYS_P(a0), (int)a1, RAWSYS_P(a2)) : -2; break; // 링크의 내용(a0)은 래퍼가 정한다
    case 37:  r = a1 && a3 ? linkat((int)a0, RAWSYS_P(a1), (int)a2, RAWSYS_P(a3), (int)a4) : -2; break;
    case 38:  r = a1 && a3 ? renameat((int)a0, RAWSYS_P(a1), (int)a2, RAWSYS_P(a3)) : -2; break;
    case 43:  r = a0 ? statfs(RAWSYS_P(a0), (struct statfs *)a1) : -2; break;
    case 45:  r = a0 ? truncate(RAWSYS_P(a0), (off_t)a1) : -2; break;
    case 48:  r = a1 ? faccessat((int)a0, RAWSYS_P(a1), (int)a2, 0) : -2; break; // 커널의 faccessat 에는 flags 가 없다
    case 49:  r = a0 ? chdir(RAWSYS_P(a0)) : -2; break;
    case 51:  r = a0 ? chroot(RAWSYS_P(a0)) : -2; break;
    case 53:  r = a1 ? fchmodat((int)a0, RAWSYS_P(a1), (mode_t)a2, 0) : -2; break; // 이것도 flags 가 없다
    case 54:  r = a1 ? fchownat((int)a0, RAWSYS_P(a1), (uid_t)a2, (gid_t)a3, (int)a4) : -2; break;
    case 56:  r = a1 ? openat((int)a0, RAWSYS_P(a1), (int)a2, (mode_t)a3) : -2; break;
    case 78:  r = a1 ? readlinkat((int)a0, RAWSYS_P(a1), (char *)a2, (size_t)a3) : -2; break;
    case 79:  r = a1 ? fstatat((int)a0, RAWSYS_P(a1), (struct stat *)a2, (int)a3) : -2; break;
    case 80:  r = fstat((int)a0, (struct stat *)a1); break;
    case 88:  r = a1 ? utimensat((int)a0, RAWSYS_P(a1), (const struct timespec *)a2, (int)a3) : -2; break; // NULL 은 futimens
    case 264: { // name_to_handle_at: 래퍼가 없어 경로만 바꾼다 (Cortex 와 같다)
        char buf[PATH_MAX];
        const char *p = a1 && RAWSYS_P(a1)[0] == '/' ? rewrite_path_in_root(RAWSYS_P(a1), buf, sizeof(buf)) : RAWSYS_P(a1);
        r = rawsys_svc(nr, a0, (long)p, a2, a3, a4, a5);
        if (r < 0) { errno = (int)-r; r = -1; }
        break;
    }
    case 276: r = a1 && a3 ? renameat2((int)a0, RAWSYS_P(a1), (int)a2, RAWSYS_P(a3), (unsigned)a4) : -2; break;
    case 291: r = a1 ? statx((int)a0, RAWSYS_P(a1), (int)a2, (unsigned)a3, (struct statx *)a4) : -2; break; // NULL: Rust 의 물음, 커널이 EFAULT
    case 437: errno = ENOSYS; r = -1; break;
    case 439: r = a1 ? faccessat((int)a0, RAWSYS_P(a1), (int)a2, (int)a3) : -2; break;
    case 452: r = a1 ? fchmodat2((int)a0, RAWSYS_P(a1), (mode_t)a2, (int)a3) : -2; break;
    default:  r = -2; break;
    }
    if (r == -2) {
        r = rawsys_svc(nr, a0, a1, a2, a3, a4, a5); // -2 는 "커널에 그대로": 커널의 답(EFAULT 등)을 준다
    } else if (r == -1) {
        r = -(long)(errno ? errno : EIO);
    }
    if (g_rawsys_log_on) rawsys_log("call nr=%ld ret=%ld", nr, r);
    errno = saved_errno;
    return r;
}

// 스텁에서 br 로 들어온다. x9 는 비어 있고(사이트 스텁이 지켰다) x30 은 사이트 스텁으로 돌아갈 자리다.
// x0 말고는 모든 레지스터를 지킨다: svc 둘레의 코드는 그것들에 기댄다 (벡터 레지스터와 플래그까지). Cortex 의 cortex_bun_slow 와
// 같고, 첫 명령에 BTI 착지(bti jc, BTI 가 없는 CPU 에서는 nop)를 더했다: 이 훅이 BTI 로 지어져 있으면 br 로 오는 곳에 있어야 한다.
__asm__(
    ".pushsection .text\n"
    ".p2align 4\n"
    ".type ddnatv_rawsys_slow, %function\n"
    "ddnatv_rawsys_slow:\n"
    "    hint #38\n"
    "    sub sp, sp, #704\n"
    "    stp x1, x2, [sp, #0]\n"
    "    stp x3, x4, [sp, #16]\n"
    "    stp x5, x6, [sp, #32]\n"
    "    stp x7, x8, [sp, #48]\n"
    "    stp x10, x11, [sp, #64]\n"
    "    stp x12, x13, [sp, #80]\n"
    "    stp x14, x15, [sp, #96]\n"
    "    stp x16, x17, [sp, #112]\n"
    "    stp x18, x29, [sp, #128]\n"
    "    mrs x9, nzcv\n"
    "    stp x30, x9, [sp, #144]\n"
    "    mrs x9, fpsr\n"
    "    mrs x10, fpcr\n"
    "    stp x9, x10, [sp, #160]\n"
    "    stp q0, q1, [sp, #192]\n"
    "    stp q2, q3, [sp, #224]\n"
    "    stp q4, q5, [sp, #256]\n"
    "    stp q6, q7, [sp, #288]\n"
    "    stp q8, q9, [sp, #320]\n"
    "    stp q10, q11, [sp, #352]\n"
    "    stp q12, q13, [sp, #384]\n"
    "    stp q14, q15, [sp, #416]\n"
    "    stp q16, q17, [sp, #448]\n"
    "    stp q18, q19, [sp, #480]\n"
    "    stp q20, q21, [sp, #512]\n"
    "    stp q22, q23, [sp, #544]\n"
    "    stp q24, q25, [sp, #576]\n"
    "    stp q26, q27, [sp, #608]\n"
    "    stp q28, q29, [sp, #640]\n"
    "    stp q30, q31, [sp, #672]\n"
    "    mov x6, x8\n"
    "    bl ddnatv_rawsys_call\n"
    "    ldp q0, q1, [sp, #192]\n"
    "    ldp q2, q3, [sp, #224]\n"
    "    ldp q4, q5, [sp, #256]\n"
    "    ldp q6, q7, [sp, #288]\n"
    "    ldp q8, q9, [sp, #320]\n"
    "    ldp q10, q11, [sp, #352]\n"
    "    ldp q12, q13, [sp, #384]\n"
    "    ldp q14, q15, [sp, #416]\n"
    "    ldp q16, q17, [sp, #448]\n"
    "    ldp q18, q19, [sp, #480]\n"
    "    ldp q20, q21, [sp, #512]\n"
    "    ldp q22, q23, [sp, #544]\n"
    "    ldp q24, q25, [sp, #576]\n"
    "    ldp q26, q27, [sp, #608]\n"
    "    ldp q28, q29, [sp, #640]\n"
    "    ldp q30, q31, [sp, #672]\n"
    "    ldp x9, x10, [sp, #160]\n"
    "    msr fpsr, x9\n"
    "    msr fpcr, x10\n"
    "    ldp x30, x9, [sp, #144]\n"
    "    msr nzcv, x9\n"
    "    ldp x1, x2, [sp, #0]\n"
    "    ldp x3, x4, [sp, #16]\n"
    "    ldp x5, x6, [sp, #32]\n"
    "    ldp x7, x8, [sp, #48]\n"
    "    ldp x10, x11, [sp, #64]\n"
    "    ldp x12, x13, [sp, #80]\n"
    "    ldp x14, x15, [sp, #96]\n"
    "    ldp x16, x17, [sp, #112]\n"
    "    ldp x18, x29, [sp, #128]\n"
    "    add sp, sp, #704\n"
    "    ret\n"
    ".size ddnatv_rawsys_slow, .-ddnatv_rawsys_slow\n"
    // 스텁 자리마다 맨 앞에 베껴 넣는 갈림 코드 (여기서는 돌지 않는다: 읽기 전용 자리의 본보기). 사이트 스텁이 bl 로 부른다.
    // x8 이 표(bitmap)에 있으면 ddnatv_rawsys_slow 로 (돌아올 곳은 bl 다음 = 사이트 스텁의 +8), 아니면 x30 을 8 늘려
    // 사이트 스텁의 +16 으로 돌아가 거기서 svc 를 부른다. x9·x10 말고는 건드리지 않고, 플래그도 바꾸지 않는다.
    ".popsection\n"
    ".pushsection .rodata\n"
    ".p2align 3\n"
    "ddnatv_rawsys_tpl:\n"
    "    lsr x9, x8, #9\n"
    "    cbnz x9, 1f\n"               // 512 이상: 표 밖
    "    str x10, [sp, #-16]!\n"
    "    lsr x9, x8, #6\n"
    "    adr x10, ddnatv_rawsys_tpl_bits\n"
    "    ldr x10, [x10, x9, lsl #3]\n"
    "    lsr x10, x10, x8\n"
    "    tbnz w10, #0, 2f\n"
    "    ldr x10, [sp], #16\n"
    "1:  add x30, x30, #8\n"
    "    ret\n"
    "2:  ldr x10, [sp], #16\n"
    "    ldr x9, ddnatv_rawsys_tpl_slow\n"
    "    br x9\n"
    "    .p2align 3\n"
    "ddnatv_rawsys_tpl_slow:\n"
    "    .quad 0\n"
    "ddnatv_rawsys_tpl_bits:\n"
    "    .quad 0, 0, 0, 0, 0, 0, 0, 0\n"
    "ddnatv_rawsys_tpl_end:\n"
    ".popsection\n");

// Go 라이브러리의 자리 (Cortex 와 다른 곳 11): 스레드마다 하나씩 큰 스택. 처음 쓸 때 mmap 으로 잡고(아래 쪽 하나는 막아 둔다)
// 스레드가 끝나도 놓지 않는다 (Go 의 스레드는 거의 끝나지 않는다). busy 는 그 스택 위에 있는 동안 1: 그 사이 시그널 처리기가
// 다시 들어오면 스택을 겹쳐 쓰지 않게 커널에 그대로 보낸다. save 는 mmap 을 부르는 동안 시스템 콜 인자를 둘 곳이다.
// initial-exec: 훅은 LD_PRELOAD 로 뜰 때 실려 정적 TLS 에 들어가므로 asm 에서 tpidr_el0 + 고정 거리로 읽는다.
#define RAWSYS_GO_STACK (256 * 1024)
struct rawsys_go_tls {
    uint64_t top, busy, save[8];
};
__thread struct rawsys_go_tls ddnatv_rawsys_go_tls __attribute__((tls_model("initial-exec"), visibility("hidden")));

// Go 라이브러리의 스텁 자리에서 br 로 들어온다 (ddnatv_rawsys_slow 와 같은 약속: x9 는 비어 있고 x30 은 사이트 스텁의 +8).
// 고루틴 스택에는 16바이트만 더 쓴다 (사이트 스텁의 16 과 합쳐 32). 큰 스택으로 옮겨 ddnatv_rawsys_slow 를 부르고 돌아온다.
// 스택을 못 잡았거나 이미 그 위면(겹쳐 들어옴) 사이트 스텁의 +16(svc 그대로)으로 돌아간다. 플래그는 건드리지 않는다
// (tbnz·cbz·cbnz 만 쓴다).
__asm__(
    ".pushsection .text\n"
    ".p2align 4\n"
    ".type ddnatv_rawsys_go_slow, %function\n"
    "ddnatv_rawsys_go_slow:\n"
    "    hint #38\n"
    "    str x10, [sp, #-16]!\n"
    "    adrp x9, :gottprel:ddnatv_rawsys_go_tls\n"
    "    ldr x9, [x9, #:gottprel_lo12:ddnatv_rawsys_go_tls]\n"
    "    mrs x10, tpidr_el0\n"
    "    add x9, x10, x9\n"                 // x9 = &ddnatv_rawsys_go_tls
    "    ldr x10, [x9, #8]\n"
    "    cbnz x10, 8f\n"                    // 이미 큰 스택 위: 그대로
    "    ldr x10, [x9]\n"
    "    cbnz x10, 2f\n"
    // 처음: mmap(NULL, 크기, RW, PRIVATE|ANONYMOUS|NORESERVE) 와 맨 아래 쪽 mprotect(PROT_NONE). 인자 레지스터는 save 에
    "    stp x0, x1, [x9, #16]\n"
    "    stp x2, x3, [x9, #32]\n"
    "    stp x4, x5, [x9, #48]\n"
    "    str x8, [x9, #64]\n"
    "    mov x0, #0\n"
    "    mov x1, #0x40000\n"                 // RAWSYS_GO_STACK
    "    mov x2, #3\n"
    "    mov x3, #0x4022\n"
    "    mov x4, #-1\n"
    "    mov x5, #0\n"
    "    mov x8, #222\n"                     // mmap
    "    svc #0\n"
    "    tbnz x0, #63, 1f\n"                 // -errno
    "    mov x10, x0\n"
    "    mov x1, #4096\n"
    "    mov x2, #0\n"
    "    mov x8, #226\n"                     // mprotect: 넘치면 조용히 남의 메모리를 쓰지 않고 죽게
    "    svc #0\n"
    "    add x10, x10, #0x40000\n"
    "    str x10, [x9]\n"
    "1:  ldp x0, x1, [x9, #16]\n"
    "    ldp x2, x3, [x9, #32]\n"
    "    ldp x4, x5, [x9, #48]\n"
    "    ldr x8, [x9, #64]\n"
    "    ldr x10, [x9]\n"
    "    cbz x10, 8f\n"                      // 못 잡았다: 그대로
    "2:  mov x10, #1\n"
    "    str x10, [x9, #8]\n"                // busy
    "    ldr x10, [x9]\n"
    "    mov x9, sp\n"                       // 고루틴 스택
    "    mov sp, x10\n"
    "    stp x9, x30, [sp, #-16]!\n"
    "    ldr x10, [x9]\n"                    // 들어올 때의 x10
    "    bl ddnatv_rawsys_slow\n"            // x0 말고 모두 지킨다 (x9 는 빼고: 아래에서 다시 읽는다)
    "    ldp x9, x30, [sp], #16\n"
    "    mov sp, x9\n"
    "    adrp x9, :gottprel:ddnatv_rawsys_go_tls\n"
    "    ldr x9, [x9, #:gottprel_lo12:ddnatv_rawsys_go_tls]\n"
    "    mrs x10, tpidr_el0\n"
    "    add x9, x10, x9\n"
    "    str xzr, [x9, #8]\n"
    "    ldr x10, [sp], #16\n"
    "    ret\n"
    "8:  ldr x10, [sp], #16\n"
    "    add x30, x30, #8\n"                 // 사이트 스텁의 +16: 원래 스택에서 svc
    "    ret\n"
    ".size ddnatv_rawsys_go_slow, .-ddnatv_rawsys_go_slow\n"
    ".popsection\n");
extern char ddnatv_rawsys_go_slow[] __attribute__((visibility("hidden")));
_Static_assert(RAWSYS_GO_STACK == 0x40000, "asm 의 #0x40000 과 같게");

extern char ddnatv_rawsys_slow[] __attribute__((visibility("hidden")));
extern const char ddnatv_rawsys_tpl[] __attribute__((visibility("hidden")));
extern const char ddnatv_rawsys_tpl_slow[] __attribute__((visibility("hidden")));
extern const char ddnatv_rawsys_tpl_bits[] __attribute__((visibility("hidden")));
extern const char ddnatv_rawsys_tpl_end[] __attribute__((visibility("hidden")));

#define RAWSYS_SVC 0xd4000001u
#define RAWSYS_MAX_SITES 20000                   // Cortex 의 값: 넘으면 하나도 고치지 않는다
#define RAWSYS_B_RANGE ((uintptr_t)128 << 20)    // b·bl 이 닿는 거리
#define RAWSYS_CLUSTER ((uintptr_t)64 << 20)     // 스텁 자리 하나가 맡는 고친 자리들의 폭
#define RAWSYS_SITE_STUB 28                      // 사이트 스텁 하나의 바이트 (명령 일곱)

static int rawsys_writes_x8(uint32_t w) { return (w & 0x1fu) == 8; } // 첫 레지스터 칸이 x8 (Cortex 의 어림)
static int rawsys_is_movz_x8(uint32_t w) { return (w & 0x7fe0001fu) == 0x52800008u; }
static int rawsys_is_mov_x8_reg(uint32_t w) { return (w & 0x7fe0ffffu) == 0x2a0003e8u; } // mov x8, xN / mov w8, wN (orr, xzr)
#define RAWSYS_NR_UNKNOWN (-1L)
#define RAWSYS_NR_REG (-2L) // 레지스터에서 옮겨 온 번호: 실행 때에만 안다
static int rawsys_is_barrier(uint32_t w) { // 다음 명령으로 흘러가지 않는 것: b, br, ret
    return (w & 0xfc000000u) == 0x14000000u || (w & 0xfffffc1fu) == 0xd61f0000u || (w & 0xfffffc1fu) == 0xd65f0000u;
}

// a 의 svc 앞으로 거슬러 올라가며 x8 을 처음 쓰는 명령을 찾는다 (64 명령까지). 그것이 `movz w8/x8, #번호` 면 그 번호,
// `mov x8, xN` 이면 RAWSYS_NR_REG, 다른 명령이면 RAWSYS_NR_UNKNOWN. b·br·ret 를 먼저 만나면 그 위는 다른 블록이라
// RAWSYS_NR_UNKNOWN 이고, *block 에 블록의 처음을 준다.
// Cortex 의 bun_site_nr 는 8 명령만 보고 분기에서 멈추지 않는다. 컴파일러는 movz 와 svc 사이에 다른 명령을 여럿 끼워 넣기도
// 한다 (gcc 는 statx 구조체를 비우는 명령 서른다섯 개를 넣었다). 번호는 스텁을 달 자리를 고르는 데만 쓰고, 어느 번호를 훅에 넘길지는
// 스텁이 실행할 때의 x8 로 정한다. 그래서 여기서 번호를 잘못 읽어도 그 자리가 틀리게 돌지는 않는다.
static long rawsys_nr_walk(uintptr_t a, uintptr_t start, uintptr_t *block) {
    *block = 0;
    for (int k = 1; k <= 64; k++) {
        uintptr_t p = a - 4 * (uintptr_t)k;
        if (p < start) return RAWSYS_NR_UNKNOWN;
        uint32_t w = *(const uint32_t *)p;
        if (rawsys_is_barrier(w)) {
            *block = p + 4;
            return RAWSYS_NR_UNKNOWN;
        }
        if (rawsys_writes_x8(w)) {
            if (rawsys_is_movz_x8(w)) return (long)((w >> 5) & 0xffffu);
            return rawsys_is_mov_x8_reg(w) ? RAWSYS_NR_REG : RAWSYS_NR_UNKNOWN;
        }
    }
    return RAWSYS_NR_UNKNOWN;
}

// q 의 명령이 b·b.cond·cbz·cbnz·tbz·tbnz 면 그 목적지, 아니면 0
static uintptr_t rawsys_branch_target(uintptr_t q, uint32_t w) {
    if ((w & 0xfc000000u) == 0x14000000u) return q + (uintptr_t)(((int64_t)(int32_t)(w << 6)) >> 4);              // b: imm26
    if ((w & 0xff000010u) == 0x54000000u || (w & 0x7e000000u) == 0x34000000u)                                    // b.cond, cbz/cbnz: imm19
        return q + (uintptr_t)(((int64_t)(int32_t)((w >> 5) << 13)) >> 11);
    if ((w & 0x7e000000u) == 0x36000000u) return q + (uintptr_t)(((int64_t)(int32_t)((w >> 5) << 18)) >> 16);    // tbz/tbnz: imm14
    return 0;
}

// 블록 [block, a] 가 b·br·ret 바로 다음에서 시작해 흘러 들어오는 길이 없을 때 (Cortex 와 다른 곳 3): 그 안으로 오는 분기를
// 앞뒤 64 KiB 에서 모두 찾아 분기마다 rawsys_nr_walk 로 번호를 읽는다. 모두 같은 번호(또는 모두 RAWSYS_NR_REG)면 그것,
// 아니면 RAWSYS_NR_UNKNOWN.
// 같은 세그먼트 [start, end) 안만 읽는다 (세그먼트 사이는 비어 있을 수 있다).
static long rawsys_nr_from_branches(uintptr_t a, uintptr_t block, uintptr_t start, uintptr_t end) {
    uintptr_t lo = block - start > 65536 ? block - 65536 : start;
    uintptr_t hi = end - a > 65536 ? a + 65536 : end;
    long nr = RAWSYS_NR_UNKNOWN;
    int any = 0;
    for (uintptr_t q = lo; q + 4 <= hi; q += 4) {
        uintptr_t t = rawsys_branch_target(q, *(const uint32_t *)q), other;
        if (t < block || t > a) continue;
        long n = rawsys_nr_walk(q, start, &other);
        if (n == RAWSYS_NR_UNKNOWN || (any && n != nr)) return RAWSYS_NR_UNKNOWN;
        nr = n;
        any = 1;
    }
    return nr;
}

// a 가 고칠 자리면 1, svc 가 아니거나 경로 호출이 아닌 번호의 svc 면 0, 번호를 못 읽은 svc 면 -1 (알림에 센다).
// reg 면 번호가 레지스터로 오는 svc 도 고친다 (Cortex 와 다른 곳 7, Bun 실행 파일만)
static int rawsys_site_kind(uintptr_t a, uintptr_t start, uintptr_t end, int reg) {
    if (*(const uint32_t *)a != RAWSYS_SVC) return 0;
    uintptr_t block;
    long nr = rawsys_nr_walk(a, start, &block);
    if (nr == RAWSYS_NR_UNKNOWN && block) nr = rawsys_nr_from_branches(a, block, start, end);
    if (nr == RAWSYS_NR_REG) return reg ? 1 : -1;
    if (nr == RAWSYS_NR_UNKNOWN) return -1;
    return rawsys_handles(nr);
}

// Go 의 internal/runtime/syscall.Syscall6: 번호와 인자를 스택에서 읽는 일곱 명령 바로 뒤의 svc (gosys 의 k_go_syscall6 와 같은 꼴:
// ldr x8, [sp, #8]; ldr x0, [sp, #16] … ldr x5, [sp, #56]). Go 의 시스템 콜은 거의 다 이 한 자리를 지난다
static int rawsys_is_go_syscall6(uintptr_t a, uintptr_t start) {
    static const uint32_t k[7] = { 0xf94007e8u, 0xf9400be0u, 0xf9400fe1u, 0xf94013e2u, 0xf94017e3u, 0xf9401be4u, 0xf9401fe5u };
    if (a - start < sizeof(k) || *(const uint32_t *)a != RAWSYS_SVC) return 0;
    return memcmp((const void *)(a - sizeof(k)), k, sizeof(k)) == 0;
}

static uint32_t rawsys_b(uintptr_t from, uintptr_t to, uint32_t op) {
    return op | (uint32_t)(((intptr_t)(to - from) >> 2) & 0x3ffffff);
}

static int rawsys_near(uintptr_t from, uintptr_t to) {
    return (to >= from ? to - from : from - to) < RAWSYS_B_RANGE - 4096;
}

#define RAWSYS_MAX_RANGES 8
struct rawsys_image {
    uintptr_t lo, hi;    // 코드: 첫 바이트부터 끝까지
    int found;
    int go;              // Go 의 빌드 ID 노트가 있다
    // 코드 세그먼트 하나하나: 둘 사이가 늘 올라와 있지는 않다 (PHP 는 둘 사이에 접근할 수 없는 틈이 있어 lo~hi 를 훑다 죽었다)
    int nranges;
    uintptr_t rlo[RAWSYS_MAX_RANGES], rhi[RAWSYS_MAX_RANGES];
};

static void rawsys_image_from(struct dl_phdr_info *info, struct rawsys_image *im) {
    im->lo = UINTPTR_MAX;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) *ph = &info->dlpi_phdr[i];
        // 실행 전용(PF_R 없음) 세그먼트는 읽으면 죽는다 (EPAN 이 있는 Armv9 코어와 커널): 훑지 않는다
        if (ph->p_type != PT_LOAD || !(ph->p_flags & PF_X) || !(ph->p_flags & PF_R) || (ph->p_flags & PF_W)) continue;
        uintptr_t s = info->dlpi_addr + ph->p_vaddr;
        if (s < im->lo) im->lo = s;
        if (s + ph->p_filesz > im->hi) im->hi = s + ph->p_filesz;
        if (im->nranges < RAWSYS_MAX_RANGES) {
            im->rlo[im->nranges] = (s + 3) & ~(uintptr_t)3;
            im->rhi[im->nranges] = s + ph->p_filesz;
            im->nranges++;
        } else {
            im->nranges = RAWSYS_MAX_RANGES + 1; // 너무 많아 모른다: 건드리지 않는다
        }
    }
    // Go 의 노트 (cgo 처럼 시스템의 링커가 만들었으면 GNU 노트 뒤에 있다). 올라온 세그먼트에 든 것만 읽는다
    for (int i = 0; i < info->dlpi_phnum && !im->go; i++) {
        const ElfW(Phdr) *ph = &info->dlpi_phdr[i];
        if (ph->p_type != PT_NOTE || ph->p_filesz < 16) continue;
        int loaded = 0;
        for (int j = 0; j < info->dlpi_phnum; j++) {
            const ElfW(Phdr) *l = &info->dlpi_phdr[j];
            if (l->p_type == PT_LOAD && ph->p_vaddr >= l->p_vaddr && ph->p_vaddr + ph->p_filesz <= l->p_vaddr + l->p_filesz) loaded = 1;
        }
        if (!loaded) continue;
        const unsigned char *n = (const unsigned char *)(info->dlpi_addr + ph->p_vaddr);
        for (size_t at = 0; at + 16 <= ph->p_filesz && at < 4096;) {
            uint32_t namesz, descsz;
            memcpy(&namesz, n + at, 4);
            memcpy(&descsz, n + at + 4, 4);
            if ((namesz == 3 || namesz == 4) && memcmp(n + at + 12, "Go\0", 3) == 0) {
                im->go = 1;
                break;
            }
            if (namesz > 256 || descsz > 4096) break;
            at += 12 + ((namesz + 3) & ~3u) + ((descsz + 3) & ~3u);
        }
    }
    im->found = im->lo < im->hi && im->nranges <= RAWSYS_MAX_RANGES;
}

// 표: 이 프로세스에서 스텁이 훅으로 넘기는 번호. Bun 실행 파일의 getcwd 는 커널에 그대로 (Cortex 와 다른 곳 5)
static uint64_t g_rawsys_bits[8];

static void rawsys_fill_bits(void) {
    for (long nr = 0; nr < 512; nr++)
        if (rawsys_handles(nr) && !(nr == 17 && g_main_is_bun)) g_rawsys_bits[nr >> 6] |= (uint64_t)1 << (nr & 63);
}

// [first, last] 의 고친 자리 모두에서 b 가 닿는 곳에 size 바이트를 잡는다. 그 아래와 위로 1 MiB 씩 물러나며 빈 곳을 찾는다
// (MAP_FIXED_NOREPLACE 는 이미 쓰는 곳이면 실패한다). 코드 세그먼트 사이의 틈에 들어가기도 한다.
static uintptr_t rawsys_stub_area(uintptr_t first, uintptr_t last, size_t size, size_t pagesz) {
    const uintptr_t step = (uintptr_t)1 << 20;
    uintptr_t below = (first & ~(uintptr_t)(pagesz - 1)), above = (last + pagesz) & ~(uintptr_t)(pagesz - 1);
    for (uintptr_t k = 0; k < RAWSYS_B_RANGE / step; k++) {
        uintptr_t cand[2] = { below > k * step + size ? below - k * step - size : 0, above + k * step };
        for (int c = 0; c < 2; c++) {
            uintptr_t a = cand[c];
            if (a < 0x10000 || !rawsys_near(first, a) || !rawsys_near(last, a) || !rawsys_near(first, a + size) || !rawsys_near(last, a + size))
                continue;
            void *m = mmap((void *)a, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED_NOREPLACE, -1, 0);
            if (m == MAP_FAILED) continue;
            if ((uintptr_t)m == a) return a;
            munmap(m, size); // MAP_FIXED_NOREPLACE 를 모르는 커널이 다른 곳에 놓았다
        }
    }
    return 0;
}

// page 의 쪽을 제 사본으로 바꿔 끼운다. 사본에서는 그 쪽에 든 자리들의 명령을 바꿨다. 쪽은 어느 때나 옛것이나 새것 통째다
static int rawsys_patch_page(uintptr_t page, size_t pagesz, const uintptr_t *sites, const uint32_t *words, size_t n) {
    void *copy = mmap(NULL, pagesz, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (copy == MAP_FAILED) return 0;
    memcpy(copy, (const void *)page, pagesz);
    for (size_t i = 0; i < n; i++) *(uint32_t *)((uintptr_t)copy + (sites[i] - page)) = words[i];
    __builtin___clear_cache((char *)copy, (char *)copy + pagesz);
    if (mprotect(copy, pagesz, PROT_READ | PROT_EXEC) != 0 ||
        mremap(copy, pagesz, pagesz, MREMAP_MAYMOVE | MREMAP_FIXED, (void *)page) == MAP_FAILED) {
        munmap(copy, pagesz);
        return 0;
    }
    __builtin___clear_cache((char *)page, (char *)page + pagesz);
    return 1;
}

// 고친 자리 [sites, sites + n) 에 스텁 자리 하나를 잡아 채우고 쪽들을 바꿔 끼운다. 모두 됐으면 1.
//   스텁 자리 = 갈림 코드(ddnatv_rawsys_tpl 사본: 끝에 ddnatv_rawsys_slow 주소와 표) + 자리마다 사이트 스텁:
//     +0  stp x9, x30, [sp, #-16]!   +4  bl 갈림    +8  ldp x9, x30, [sp], #16   +12 b 자리+4      (훅이 처리한 길)
//     +16 ldp x9, x30, [sp], #16     +20 svc #0     +24 b 자리+4                                    (커널에 그대로)
static int rawsys_patch_cluster(const uintptr_t *sites, uint32_t *words, size_t n, size_t pagesz, const char *slow) {
    size_t head = (size_t)(ddnatv_rawsys_tpl_end - ddnatv_rawsys_tpl);
    size_t size = (head + n * RAWSYS_SITE_STUB + pagesz - 1) & ~(pagesz - 1);
    uintptr_t area = rawsys_stub_area(sites[0], sites[n - 1], size, pagesz);
    if (!area) {
        rawsys_log("스텁 자리 없음 %#lx-%#lx", (unsigned long)sites[0], (unsigned long)sites[n - 1]);
        return 0;
    }
    memcpy((void *)area, ddnatv_rawsys_tpl, head);
    *(uint64_t *)(area + (size_t)(ddnatv_rawsys_tpl_slow - ddnatv_rawsys_tpl)) = (uint64_t)(uintptr_t)slow;
    memcpy((void *)(area + (size_t)(ddnatv_rawsys_tpl_bits - ddnatv_rawsys_tpl)), g_rawsys_bits, sizeof(g_rawsys_bits));
    uintptr_t s = area + head;
    for (size_t i = 0; i < n; i++, s += RAWSYS_SITE_STUB) {
        uint32_t *st = (uint32_t *)s;
        st[0] = 0xa9bf7be9u; // stp x9, x30, [sp, #-16]!
        st[1] = rawsys_b(s + 4, area, 0x94000000u);
        st[2] = 0xa8c17be9u; // ldp x9, x30, [sp], #16
        st[3] = rawsys_b(s + 12, sites[i] + 4, 0x14000000u);
        st[4] = 0xa8c17be9u; // ldp x9, x30, [sp], #16
        st[5] = RAWSYS_SVC;
        st[6] = rawsys_b(s + 24, sites[i] + 4, 0x14000000u);
        words[i] = rawsys_b(sites[i], s, 0x14000000u);
    }
    __builtin___clear_cache((char *)area, (char *)area + size);
    if (mprotect((void *)area, size, PROT_READ | PROT_EXEC) != 0) {
        munmap((void *)area, size);
        return 0;
    }
    int all = 1;
    for (size_t i = 0; i < n;) {
        uintptr_t page = sites[i] & ~(uintptr_t)(pagesz - 1);
        size_t j = i;
        while (j < n && (sites[j] & ~(uintptr_t)(pagesz - 1)) == page) j++;
        if (!rawsys_patch_page(page, pagesz, sites + i, words + i, j - i)) all = 0;
        i = j;
    }
    return all;
}

// 자리를 적어 두는 확장 속성. magic 은 맡는 번호(rawsys_handles)나 자리 찾는 법, 이 구조가 바뀌면 바꾼다.
// RAWSYS_CACHE_MAX 는 Cortex 의 값이다: 확장 속성 하나의 값은 f2fs·ext4 에서 한 블록(4 KiB)을 넘지 못한다.
#define RAWSYS_XATTR "user.pocketop.rawsvc"
#define RAWSYS_MAGIC "PRS2"
#define RAWSYS_CACHE_MAX 640
#define RAWSYS_CACHE_SCAN 0xffffffffu // 너무 많아 적지 못함: 뜰 때마다 훑는다
struct rawsys_cache {
    char magic[4];     // RAWSYS_MAGIC
    uint32_t count;    // 자리 수, 또는 RAWSYS_CACHE_SCAN
    uint32_t unknown;  // 번호를 못 읽은 svc 수 (알림용)
    uint32_t pad;
    int64_t size, mtime_sec, mtime_nsec;
    uint32_t off[RAWSYS_CACHE_MAX]; // 자리마다 코드 시작에서 떨어진 거리
};
#define RAWSYS_CACHE_HEAD (sizeof(struct rawsys_cache) - RAWSYS_CACHE_MAX * sizeof(uint32_t))

// 코드가 든 매핑의 파일 (/proc/self/maps). 이름이 ld.so·libc 면 -2 (그것들의 호출은 이미 훅이 본다)
static int rawsys_open_program(uintptr_t addr) {
    int mfd = (int)libc_syscall(SYS_openat, AT_FDCWD, "/proc/self/maps", O_RDONLY | O_CLOEXEC);
    if (mfd < 0) return -1;
    char buf[8192 + PATH_MAX];
    size_t have = 0;
    int fd = -1, done = 0;
    while (!done) {
        ssize_t k = libc_syscall(SYS_read, mfd, buf + have, sizeof(buf) - 1 - have);
        if (k <= 0) done = 1; else have += (size_t)k;
        buf[have] = '\0';
        char *line = buf, *nl;
        while ((nl = strchr(line, '\n')) != NULL || (done && *line)) {
            if (nl) *nl = '\0';
            unsigned long lo = 0, hi = 0;
            char *path = strchr(line, '/');
            if (sscanf(line, "%lx-%lx", &lo, &hi) == 2 && addr >= lo && addr < hi) {
                if (path) {
                    const char *base = strrchr(path, '/') + 1;
                    if (strncmp(base, "ld-linux", 8) == 0 || strncmp(base, "libc.so", 7) == 0) fd = -2;
                    else fd = (int)libc_syscall(SYS_openat, AT_FDCWD, path, O_RDONLY | O_CLOEXEC);
                }
                done = 1;
                break;
            }
            if (!nl) { line += strlen(line); break; }
            line = nl + 1;
        }
        if (done) break;
        size_t rest = have - (size_t)(line - buf);
        memmove(buf, line, rest);
        have = rest;
        if (have >= sizeof(buf) - 1) have = 0; // 버퍼보다 긴 줄
    }
    libc_syscall(SYS_close, mfd);
    return fd;
}

// [a, a+4) 를 품은 코드 세그먼트의 처음, 없으면 0. 끝은 *end 에
static uintptr_t rawsys_range_of(const struct rawsys_image *im, uintptr_t a, uintptr_t *end) {
    for (int r = 0; r < im->nranges; r++)
        if (a >= im->rlo[r] && a + 4 <= im->rhi[r]) {
            *end = im->rhi[r];
            return im->rlo[r];
        }
    return 0;
}

// 알림 (늘 켜짐, Bun 실행 파일만): F-37 이 소리 없이 돌아올 만한 것을 게스트의 /var/log/pocketop-rawsys.log 에 한 줄.
// 같은 파일(이름·크기·시각)의 줄이 이미 있으면 적지 않는다: 프로세스마다 쏟아지지 않는다. 파일이 64 KiB 를 넘으면 더 적지 않는다.
#define RAWSYS_NOTICE "/var/log/pocketop-rawsys.log"
#define RAWSYS_NOTICE_MAX 65536

static void rawsys_notice(const char *what, const struct stat *st, size_t nsites, uint32_t unknown, int all, int scan) {
    char path[PATH_MAX];
    if (g_ddnatv_root_len == 0 || snprintf(path, sizeof(path), "%s" RAWSYS_NOTICE, g_ddnatv_root) >= (int)sizeof(path)) return;
    char key[160];
    snprintf(key, sizeof(key), " %s size=%lld mtime=%lld ", what, st ? (long long)st->st_size : -1LL, st ? (long long)st->st_mtim.tv_sec : -1LL);
    char *old = mmap(NULL, RAWSYS_NOTICE_MAX + 1, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (old == MAP_FAILED) return;
    int fd = (int)libc_syscall(SYS_openat, AT_FDCWD, path, O_RDWR | O_APPEND | O_CREAT | O_CLOEXEC, 0644);
    if (fd >= 0) {
        size_t have = 0;
        ssize_t k;
        while (have < RAWSYS_NOTICE_MAX && (k = libc_syscall(SYS_read, fd, old + have, RAWSYS_NOTICE_MAX - have)) > 0) have += (size_t)k;
        old[have] = '\0';
        if (have < RAWSYS_NOTICE_MAX && !strstr(old, key)) {
            char line[512];
            time_t now = time(NULL);
            struct tm tm;
            char when[32] = "?";
            if (gmtime_r(&now, &tm)) strftime(when, sizeof(when), "%Y-%m-%dT%H:%M:%SZ", &tm);
            int n = snprintf(line, sizeof(line),
                             "%s%s고친 자리 %zu, 번호를 못 읽은 svc %u, %s%s: 이 판의 직접 시스템 콜을 훅이 다 받지 못할 수 있다 (F-37). "
                             "tools/hook-build/count-svc.py 로 본다\n",
                             when, key, nsites, (unsigned)unknown, all ? "다 고침" : "못 고친 자리 있음",
                             scan ? ", 자리가 많아 적어 두지 못해 뜰 때마다 훑음" : "");
            if (n > 0 && libc_syscall(SYS_write, fd, line, (size_t)(n < (int)sizeof(line) ? n : (int)sizeof(line) - 1)) < 0) { /* 알림이라 못 써도 넘어간다 */ }
        }
        libc_syscall(SYS_close, fd);
    }
    munmap(old, RAWSYS_NOTICE_MAX + 1);
}

#define RAWSYS_MAIN_BUN 1 // 주 실행 파일이 Bun 으로 만든 것: 번호가 레지스터로 오는 svc 도 고치고 알림을 남긴다
#define RAWSYS_LIB 4      // dlopen 한 라이브러리 (Go 아님): 다 읽지 못했으면 고치지 않는다 (다른 곳 10)
#define RAWSYS_GO_LIB 2   // dlopen 한 Go 라이브러리: Syscall6 자리도 고치고, 큰 스택으로 옮겨 가는 ddnatv_rawsys_go_slow 로 (다른 곳 11)

// rawsys_patch_image 가 마지막으로 본 것의 번호를 못 읽은 svc 수 (g_rawsys_lock 안에서만 쓴다). 덫(pocketop/rawtrap.c)이 읽는다
static uint32_t g_rawsys_last_unknown = 0;
#define DDNATV_HAVE_RAWSYS_UNKNOWN 1

// 올라온 것 하나(주 실행 파일이나 dlopen 한 라이브러리)의 자리를 고친다: 모두 고쳤으면 2, 없으면 1, 못 고친 것이 있으면 0,
// 다 읽지 못한 라이브러리라 손대지 않았으면 3
static int rawsys_patch_image(const struct rawsys_image *imp, const char *what, int flags) {
    struct rawsys_image im = *imp;
    size_t pagesz = (size_t)sysconf(_SC_PAGESIZE);
    if (pagesz < 4096 || (pagesz & (pagesz - 1))) return 0;
    uintptr_t start = (im.lo + 3) & ~(uintptr_t)3;
    int bun = (flags & RAWSYS_MAIN_BUN) != 0, go = (flags & RAWSYS_GO_LIB) != 0, lib = (flags & RAWSYS_LIB) != 0;
    g_rawsys_last_unknown = 0;

    // 파일에 적어 둔 것: 훑었을 때의 그 파일 그대로일 때만 믿는다
    struct rawsys_cache *cache = mmap(NULL, sizeof(struct rawsys_cache), PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (cache == MAP_FAILED) return 0;
    int fd = rawsys_open_program(start);
    if (fd == -2) {
        munmap(cache, sizeof(*cache));
        return 1;
    }
    struct stat st;
    int have_st = fd >= 0 && libc_syscall(SYS_fstat, fd, &st) == 0;
    int cached = 0;
    if (have_st) {
        ssize_t n = libc_syscall(SYS_fgetxattr, fd, RAWSYS_XATTR, cache, sizeof(*cache));
        cached = n >= (ssize_t)RAWSYS_CACHE_HEAD && memcmp(cache->magic, RAWSYS_MAGIC, 4) == 0 && cache->size == (int64_t)st.st_size &&
                 cache->mtime_sec == (int64_t)st.st_mtim.tv_sec && cache->mtime_nsec == (int64_t)st.st_mtim.tv_nsec &&
                 (cache->count == RAWSYS_CACHE_SCAN || (cache->count <= RAWSYS_CACHE_MAX && n == (ssize_t)(RAWSYS_CACHE_HEAD + cache->count * 4)));
    }
    if (cached && cache->count == 0) {
        g_rawsys_last_unknown = cache->unknown;
        if (bun) rawsys_notice(what, &st, 0, cache->unknown, 1, 0); // Bun 인데 고칠 자리가 없다
        if (fd >= 0) libc_syscall(SYS_close, fd);
        munmap(cache, sizeof(*cache));
        return 1;
    }

    size_t nsites = 0, scratch = RAWSYS_MAX_SITES * (sizeof(uintptr_t) + sizeof(uint32_t));
    uintptr_t *sites = mmap(NULL, scratch, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (sites == MAP_FAILED) {
        if (fd >= 0) libc_syscall(SYS_close, fd);
        munmap(cache, sizeof(*cache));
        return 0;
    }
    uint32_t *words = (uint32_t *)(sites + RAWSYS_MAX_SITES);
    int full = 0; // RAWSYS_MAX_SITES 보다 많다: 하나도 고치지 않는다
    uint32_t unknown = cached ? cache->unknown : 0;
    if (cached && cache->count != RAWSYS_CACHE_SCAN) {
        // 적어 둔 자리는 svc 인지만 다시 본다 (번호를 분기에서 읽은 자리도 있어 번호 규칙은 다시 쓰지 않는다)
        for (uint32_t i = 0; i < cache->count; i++) {
            uintptr_t a = start + cache->off[i], end = 0;
            if ((a & 3) || !rawsys_range_of(&im, a, &end) || *(const uint32_t *)a != RAWSYS_SVC) {
                cached = 0; // 훑은 것과 다르다: 다시 훑는다
                nsites = 0;
                break;
            }
            sites[nsites++] = a;
        }
    }
    if (!cached || cache->count == RAWSYS_CACHE_SCAN) {
        nsites = 0;
        unknown = 0;
        for (int r = 0; r < im.nranges && !full; r++) {
            for (uintptr_t a = im.rlo[r]; a + 4 <= im.rhi[r]; a += 4) {
                int kind = go && rawsys_is_go_syscall6(a, im.rlo[r]) ? 1 : rawsys_site_kind(a, im.rlo[r], im.rhi[r], bun);
                if (kind < 0 && unknown < UINT32_MAX) unknown++;
                if (kind <= 0) continue;
                if (nsites == RAWSYS_MAX_SITES) { nsites = 0; full = 1; break; }
                sites[nsites++] = a;
            }
        }
    }
    int scan = full || nsites > RAWSYS_CACHE_MAX;
    g_rawsys_last_unknown = unknown;
    if (!cached && have_st) {
        memcpy(cache->magic, RAWSYS_MAGIC, 4);
        cache->unknown = unknown;
        cache->pad = 0;
        cache->size = (int64_t)st.st_size;
        cache->mtime_sec = (int64_t)st.st_mtim.tv_sec;
        cache->mtime_nsec = (int64_t)st.st_mtim.tv_nsec;
        cache->count = !scan ? (uint32_t)nsites : RAWSYS_CACHE_SCAN;
        for (size_t i = 0; i < nsites && i < RAWSYS_CACHE_MAX; i++) cache->off[i] = (uint32_t)(sites[i] - start);
        size_t len = RAWSYS_CACHE_HEAD + (cache->count == RAWSYS_CACHE_SCAN ? 0 : cache->count * 4);
        libc_syscall(SYS_fsetxattr, fd, RAWSYS_XATTR, cache, len, 0); // 남의 파일이거나 확장 속성이 없는 곳: 다음에 또 훑는다
    }
    if (fd >= 0) libc_syscall(SYS_close, fd);
    munmap(cache, sizeof(*cache));

    if (lib && nsites > 0 && unknown > nsites) {
        // 못 읽은 svc 가 더 많다: 이 코드를 알아보지 못한 것이니 한 명령도 바꾸지 않는다 (다른 곳 10). 적어 둔 자리로 떠도 같다
        munmap(sites, scratch);
        rawsys_log("leave %s sites=%zu unknown=%u", what, nsites, (unsigned)unknown);
        return 3;
    }
    if (nsites == 0) {
        munmap(sites, scratch);
        if (full) rawsys_log("%s: 자리가 %d 곳보다 많아 고치지 않음", what, RAWSYS_MAX_SITES);
        rawsys_log("patch %s sites=0 unknown=%u", what, (unsigned)unknown);
        if (bun) rawsys_notice(what, have_st ? &st : NULL, 0, unknown, !full, full);
        return !full; // 없다 (너무 많으면 하나도 고치지 않았다)
    }
    // 자리는 주소 차례다. 64 MiB 폭마다 스텁 자리를 따로 잡는다 (Cortex 와 다른 곳 2)
    int all = 1, areas = 0;
    for (size_t i = 0; i < nsites;) {
        size_t j = i + 1;
        while (j < nsites && sites[j] - sites[i] < RAWSYS_CLUSTER) j++;
        if (!rawsys_patch_cluster(sites + i, words + i, j - i, pagesz, go ? ddnatv_rawsys_go_slow : ddnatv_rawsys_slow)) all = 0;
        areas++;
        i = j;
    }
    rawsys_log("patch %s sites=%zu areas=%d cached=%d ok=%d unknown=%u", what, nsites, areas, cached, all, (unsigned)unknown);
    if (bun && (unknown > 0 || !all || scan)) rawsys_notice(what, have_st ? &st : NULL, nsites, unknown, all, scan);
    munmap(sites, scratch);
    return all ? 2 : 0;
}

// 이미 본 것 (프로그램 헤더의 주소: 올라온 것마다 하나). RAWSYS_MAX_SEEN 은 Cortex 의 값이다 (넘으면 더 고치지 않는다)
#define RAWSYS_OFF_FILE "/etc/pocketop/rawsys-off"
#define RAWSYS_MAX_SEEN 1024
static const void *g_rawsys_seen[RAWSYS_MAX_SEEN];
static int g_rawsys_nseen = 0;
static int g_rawsys_enabled = 0;
static pthread_mutex_t g_rawsys_lock = PTHREAD_MUTEX_INITIALIZER;

static int rawsys_seen(const void *key) {
    for (int i = 0; i < g_rawsys_nseen; i++)
        if (g_rawsys_seen[i] == key) return 1;
    return 0;
}

static int rawsys_mark_cb(struct dl_phdr_info *info, size_t size, void *data) {
    (void)size;
    (void)data;
    if (g_rawsys_nseen < RAWSYS_MAX_SEEN && !rawsys_seen(info->dlpi_phdr)) g_rawsys_seen[g_rawsys_nseen++] = info->dlpi_phdr;
    return 0;
}

// dlopen 이 새로 올린 라이브러리 가운데 스스로 시스템 콜을 부를 만한 것: libc·ld.so·훅(그것들의 호출은 훅이 이미 본다)과
// vDSO 는 뺀다. RAWSYS_MAX_NEW 는 Cortex 의 값이다 (한 번의 dlopen 이 이보다 많이 올리면 나머지는 다음 dlopen 때 본다)
#define RAWSYS_MAX_NEW 16
struct rawsys_new {
    int n;
    const void *phdr[RAWSYS_MAX_NEW];      // 이미 본 것의 열쇠
    uintptr_t dyn[RAWSYS_MAX_NEW];         // PT_DYNAMIC 의 주소: 붙잡은 뒤 같은 것인지 link_map 의 l_ld 와 견준다
    struct rawsys_image im[RAWSYS_MAX_NEW];
    char path[RAWSYS_MAX_NEW][PATH_MAX];   // dlopen(RTLD_NOLOAD) 로 붙잡을 이름 (ld.so 가 아는 이름 그대로)
};

// dl_iterate_phdr 의 콜백: ld.so 의 잠금 안이라 여기서는 적기만 하고 고치지 않는다 (고치는 것은 붙잡은 뒤)
static int rawsys_new_cb(struct dl_phdr_info *info, size_t size, void *data) {
    (void)size;
    struct rawsys_new *nw = (struct rawsys_new *)data;
    if (nw->n >= RAWSYS_MAX_NEW || rawsys_seen(info->dlpi_phdr)) return 0;
    const char *name = info->dlpi_name;
    if (!name || name[0] != '/' || strlen(name) >= PATH_MAX) return 0;
    const char *base = strrchr(name, '/') + 1;
    if (strncmp(base, "libc.so", 7) == 0 || strncmp(base, "ld-linux", 8) == 0 || strncmp(base, "libddnatv-", 10) == 0 ||
        strncmp(base, "libpthread.so", 13) == 0 || strncmp(base, "libdl.so", 8) == 0 || strncmp(base, "libm.so", 7) == 0 ||
        strncmp(base, "librt.so", 8) == 0)
        return 0;
    uintptr_t dyn = 0;
    for (int i = 0; i < info->dlpi_phnum; i++)
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) dyn = info->dlpi_addr + info->dlpi_phdr[i].p_vaddr;
    if (!dyn) return 0;
    int k = nw->n;
    memset(&nw->im[k], 0, sizeof(nw->im[k]));
    nw->phdr[k] = info->dlpi_phdr;
    nw->dyn[k] = dyn;
    ddnatv_copy_cstr(nw->path[k], sizeof(nw->path[k]), name);
    rawsys_image_from(info, &nw->im[k]);
    nw->n++;
    return 0;
}

// dlopen() 뒤: 그것이 올린 라이브러리의 시스템 콜도 프로그램의 것처럼 경로를 바꾼다. Node·Bun 의 네이티브 모듈(.node)이
// 그런 라이브러리다: Rolldown(Vite 8)은 설정 파일을 제 statx 로 찾는다 (Cortex 1.30.8).
// 다른 스레드가 그 사이 라이브러리를 내릴 수 있다 (glibc 가 우리 dlopen 을 거치지 않고 올리고 내리는 gconv·NSS 모듈 등).
// 그래서 하나씩 libc 의 dlopen(RTLD_NOLOAD) 로 붙잡아, 같은 것(PT_DYNAMIC 주소가 같음)일 때만 고치고 놓는다 (Cortex 와 다른 곳 8).
// 붙잡는 dlopen 은 g_rawsys_lock 밖에서 부른다: 라이브러리의 생성자 안에서 다시 dlopen 하는 스레드와 잠금 차례가 엇갈리지 않게.
static void ddnatv_rawsys_after_dlopen(void) {
    if (!__atomic_load_n(&g_rawsys_enabled, __ATOMIC_RELAXED)) return;
    static void *(*real_dlopen)(const char *, int) = NULL;
    if (!real_dlopen) real_dlopen = (void *(*)(const char *, int))dlsym(RTLD_NEXT, "dlopen");
    if (!real_dlopen) return;
    struct rawsys_new *nw = mmap(NULL, sizeof(struct rawsys_new), PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (nw == MAP_FAILED) return;
    nw->n = 0;
    int saved_errno = errno;
    pthread_mutex_lock(&g_rawsys_lock);
    dl_iterate_phdr(rawsys_new_cb, nw);
    pthread_mutex_unlock(&g_rawsys_lock);
    for (int i = 0; i < nw->n; i++) {
        void *h = real_dlopen(nw->path[i], RTLD_LAZY | RTLD_NOLOAD);
        if (!h) continue; // 벌써 내려갔다
        struct link_map *lm = NULL;
        if (dlinfo(h, RTLD_DI_LINKMAP, &lm) == 0 && lm && (uintptr_t)lm->l_ld == nw->dyn[i]) {
            pthread_mutex_lock(&g_rawsys_lock);
            if (!rawsys_seen(nw->phdr[i]) && g_rawsys_nseen < RAWSYS_MAX_SEEN) {
                g_rawsys_seen[g_rawsys_nseen++] = nw->phdr[i];
                const char *base = strrchr(nw->path[i], '/') + 1;
                if (nw->im[i].found) {
                    rawsys_patch_image(&nw->im[i], base, nw->im[i].go ? RAWSYS_GO_LIB : RAWSYS_LIB);
                    // 번호를 못 읽은 svc 가 남은 라이브러리는 그 코드 범위를 덫으로 받는다 (켜 두었을 때만, pocketop/rawtrap.c)
                    if (!nw->im[i].go) ddnatv_rawtrap_cover(&nw->im[i], base, g_rawsys_last_unknown);
                }
            }
            pthread_mutex_unlock(&g_rawsys_lock);
        }
        dlclose(h);
    }
    errno = saved_errno;
    munmap(nw, sizeof(struct rawsys_new));
}

// 고치는 중(g_rawsys_lock 을 쥔 채) 다른 스레드가 fork 하면, 자식에서는 그 잠금을 풀 스레드가 없다. exec 전에 dlopen 하는
// 자식(NSS·iconv)이 멈추지 않게 자식에서 새로 만든다. 고치던 것은 쪽마다 통째로 바뀌므로 자식이 보는 코드는 늘 온전하다.
static void rawsys_atfork_child(void) { pthread_mutex_init(&g_rawsys_lock, NULL); }

// 주 실행 파일이 Bun 으로 만든 것인가: 소유자 "Bun" 인 ELF 노트(Bun 으로 묶은 실행 파일, 덫 방식 때 쓰던 표시)나
// "BUN_" 으로 시작하는 심볼 판 정의(bun 자신도, Cortex 의 cortex_is_bun_program).
static int rawsys_note_is_bun(const unsigned char *note, size_t size, size_t align) {
    align = align == 8 ? 8 : 4;
    for (size_t at = 0; at + 12 <= size;) {
        uint32_t namesz, descsz;
        memcpy(&namesz, note + at, 4);
        memcpy(&descsz, note + at + 4, 4);
        if (namesz == 4 && at + 16 <= size && memcmp(note + at + 12, "Bun", 4) == 0) return 1;
        size_t desc = (at + 12 + namesz + align - 1) & ~(align - 1);
        size_t next = (desc + descsz + align - 1) & ~(align - 1);
        if (next <= at) break;
        at = next;
    }
    return 0;
}

struct rawsys_main {
    struct rawsys_image im;
    int is_bun;
};

static int rawsys_main_cb(struct dl_phdr_info *info, size_t size, void *data) {
    (void)size;
    struct rawsys_main *m = data;
    rawsys_image_from(info, &m->im);
    const ElfW(Dyn) *dyn = NULL;
    for (int i = 0; i < info->dlpi_phnum && !m->is_bun; i++) {
        const ElfW(Phdr) *ph = &info->dlpi_phdr[i];
        if (ph->p_type == PT_DYNAMIC) dyn = (const ElfW(Dyn) *)(info->dlpi_addr + ph->p_vaddr);
        if (ph->p_type != PT_NOTE || ph->p_memsz < 16) continue;
        for (int k = 0; k < info->dlpi_phnum; k++) { // 메모리에 올라온 노트만 읽는다 (PT_LOAD 안에 든 것)
            const ElfW(Phdr) *ld = &info->dlpi_phdr[k];
            if (ld->p_type == PT_LOAD && ph->p_vaddr >= ld->p_vaddr && ph->p_vaddr + ph->p_memsz <= ld->p_vaddr + ld->p_filesz) {
                if (rawsys_note_is_bun((const unsigned char *)(info->dlpi_addr + ph->p_vaddr), ph->p_memsz, ph->p_align)) m->is_bun = 1;
                break;
            }
        }
    }
    if (!m->is_bun && dyn) {
        uintptr_t strtab = 0, verdef = 0;
        size_t verdefnum = 0;
        for (const ElfW(Dyn) *d = dyn; d->d_tag != DT_NULL; d++) {
            if (d->d_tag == DT_STRTAB) strtab = d->d_un.d_ptr;
            else if (d->d_tag == DT_VERDEF) verdef = d->d_un.d_ptr;
            else if (d->d_tag == DT_VERDEFNUM) verdefnum = d->d_un.d_val;
        }
        if (strtab && verdef && verdefnum > 0 && verdefnum <= 64) {
            // ld.so 가 동적 섹션의 이 값들을 제자리에서 옮겨 적지만, 모든 아키텍처에서 그러지는 않는다
            if (strtab < info->dlpi_addr) strtab += info->dlpi_addr;
            if (verdef < info->dlpi_addr) verdef += info->dlpi_addr;
            const char *vd = (const char *)verdef;
            for (size_t i = 0; i < verdefnum; i++) {
                const ElfW(Verdef) *v = (const ElfW(Verdef) *)vd;
                if (v->vd_version != 1) break;
                if (v->vd_cnt > 0) {
                    const ElfW(Verdaux) *a = (const ElfW(Verdaux) *)(vd + v->vd_aux);
                    if (strncmp((const char *)strtab + a->vda_name, "BUN_", 4) == 0) {
                        m->is_bun = 1;
                        break;
                    }
                }
                if (v->vd_next == 0) break;
                vd += v->vd_next;
            }
        }
    }
    return 1; // 첫 항목이 프로그램이다
}

// init_ddnatv_hook_early(103) 뒤, 주 프로그램의 생성자·main 보다 먼저
__attribute__((constructor(104))) static void ddnatv_rawsys_init(void) {
    int saved_errno = errno;
    ddnatv_resolve_libc();
    init_ddnatv_hook();
    const char *log = getenv("DDNATV_RAW_LOG");
    if (log && log[0] == '/' && strlen(log) < sizeof(g_rawsys_log)) {
        ddnatv_copy_cstr(g_rawsys_log, sizeof(g_rawsys_log), log);
        g_rawsys_log_on = 1;
    }
    struct rawsys_main m;
    memset(&m, 0, sizeof(m));
    dl_iterate_phdr(rawsys_main_cb, &m);
    g_main_is_bun = m.is_bun; // getcwd 와 /proc/self/cwd 의 답을 가른다 (pocketop/getcwd.c)
    if (m.is_bun) dcwd_fix_pwd();
    // 끄기: 환경 변수, 또는 게스트의 /etc/pocketop/rawsys-off (새 훅 없이 폰에서 끄는 길, docs/DEBUGGING.md)
    const char *off = getenv("DDNATV_RAW_PATHS");
    int off_env = off && strcmp(off, "0") == 0, off_file = 0;
    if (!off_env && g_ddnatv_root_len > 0 && libc_syscall) {
        char flag[PATH_MAX];
        if (snprintf(flag, sizeof(flag), "%s" RAWSYS_OFF_FILE, g_ddnatv_root) < (int)sizeof(flag))
            off_file = libc_syscall(SYS_faccessat, AT_FDCWD, flag, F_OK, 0) == 0;
    }
    if (off_env || off_file || g_ddnatv_root_len == 0 || !libc_syscall) {
        if (off_env) rawsys_log("off DDNATV_RAW_PATHS=%s", off);
        if (off_file) rawsys_log("off " RAWSYS_OFF_FILE);
        errno = saved_errno;
        return;
    }
    rawsys_fill_bits();
    pthread_atfork(NULL, NULL, rawsys_atfork_child);
    // 지금 올라와 있는 것(프로그램의 라이브러리)은 그대로 두고, 프로그램 자신만 본다 (Cortex 와 같다)
    pthread_mutex_lock(&g_rawsys_lock);
    dl_iterate_phdr(rawsys_mark_cb, NULL);
    pthread_mutex_unlock(&g_rawsys_lock);
    __atomic_store_n(&g_rawsys_enabled, 1, __ATOMIC_RELAXED);
    if (m.im.found && !m.im.go) {
        const char *me = program_invocation_short_name;
        rawsys_patch_image(&m.im, me && me[0] ? me : "main", m.is_bun ? RAWSYS_MAIN_BUN : 0);
    }
    errno = saved_errno;
}

#endif /* !DDNATV_HOST_TEST && __aarch64__ */
