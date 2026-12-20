// Pocketop: 상류 DroidDeck 에 없는 파일 (F-37). build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고,
// patches/pocketop-rawtrap.patch 가 부르는 줄을 단다 (rawsys.c 바로 뒤: 그 함수들을 쓴다). 시험은 test/rawsys-test.sh.
//
// 무엇을 하나: rawsys.c 는 프로그램이 직접 부르는 경로 시스템 콜을 "아는 꼴"(svc 앞의 movz x8)만 골라 메모리에서 고쳐 쓴다.
// 번호를 못 읽은 svc 는 그대로 커널에 가고, 다 읽지 못한 라이브러리(rawsys.c 의 다른 곳 10)는 통째로 그대로다.
// 이 파일은 그런 라이브러리의 **코드를 한 글자도 바꾸지 않고**, 그 코드 범위에서 부른 경로 시스템 콜만 seccomp 덫으로 받는다:
//   - 필터: AArch64 이고, 번호가 훅이 맡는 경로 호출이고, 여섯째 인자가 표시가 아니고, 부른 자리가 그 라이브러리의 코드면
//     SECCOMP_RET_TRAP(번호 RAWTRAP_COOKIE), 아니면 통과. 번호가 목록에 없으면 첫 몇 명령에서 끝난다.
//   - 처리기: 훅의 SIGSYS 처리기(signals.c)가 그 번호를 보고 ddnatv_rawtrap_handle 로 넘긴다. 걸린 호출을 rawsys.c 의
//     ddnatv_rawsys_call(고쳐 쓴 자리가 가는 그 함수)로 처리해, 고쳐 쓴 호출·libc 를 거친 호출과 똑같이 다룬다.
// 기본은 꺼짐이다. 켜기: 환경 변수 DDNATV_RAW_TRAP=1, 또는 게스트의 파일 /etc/pocketop/rawtrap-on (새 훅 없이 폰에서 켜는 길).
// 가려 보기: DDNATV_RAW_TRAP=2 (또는 rawtrap-on 과 함께 /etc/pocketop/rawtrap-pass)면 덫은 걸되 걸린 호출의 경로를 바꾸지 않고
// 그대로 다시 부른다. 어떤 모듈이 덫을 켜면 멈출 때, 덫이 걸린 것 자체 탓인지 경로가 바뀐 탓인지 가른다. 환경 변수가 있으면 파일은 안 본다.
// 직접 시스템 콜 받기를 통째로 끄면(DDNATV_RAW_PATHS=0, /etc/pocketop/rawsys-off) 이것도 달지 않는다.
// 물려받은 필터의 덫을 받는 처리기는 켜고 끄는 것과 상관없이 늘 있다 (필터는 뗄 수 없어 자손에 남는다).
//
// 12-05~12-20 에 쓰던 Bun 덫(pocketop-308-bun-rawtrap)과 다른 곳:
//   1. 다시 부를 때 표시를 단다 (상류 clockshift.c 의 방식). 경로 호출은 인자가 다섯까지라 여섯째(x5)가 빈다. 표시가 있으면
//      어느 프로세스가 단 필터든 통과하므로, 주소가 그때그때 다른 라이브러리(PIE)에도 걸 수 있다. 옛 덫은 "libc 는 범위 밖"에
//      기대어 PIE 가 아닌 실행 파일만 걸었다.
//   2. 물려받은 옛 필터에 다른 코드가 걸려도 맞게 돈다: 내가 건 범위가 아닌 자리에서 걸린 호출(exec 뒤 그 주소에 놓인 libc 등)은
//      경로를 건드리지 않고 표시만 달아 그대로 다시 부른다. 느려질 뿐이다.
//   3. 처리기는 스레드마다 따로 잡은 큰 스택에서 훅의 래퍼를 부른다. 걸린 코드가 작은 스택(고루틴, 신호 스택)에 있어도 된다.
//   4. 겹치는 정적 프로그램을 띄우기를 막지 않는다 (옛 덫은 EACCES). 걸리는 범위는 mmap 영역의 라이브러리 하나라, 0x400000 에
//      놓이는 PIE 아닌 정적 프로그램과는 겹치지 않는다.
// 남는 위험: 필터와 no_new_privs 는 이 프로세스와 모든 자손에 남는다. 훅이 실리지 않는 자손(정적 프로그램) 가운데 정적 PIE 는
//   mmap 영역에 놓이므로, 코드가 물려받은 범위와 겹치면 처리기가 없어 SIGSYS 로 죽는다 (드물다: 범위는 라이브러리 하나,
//   놓이는 자리는 수십 GB 폭에서 무작위). 스레드가 SIGSYS 를 막은 채 걸려도 죽는다: libc 를 거쳐 막는 것은 훅이 빼 주지만
//   (signals.c) 직접 rt_sigprocmask 를 부르는 코드는 못 본다.

#if defined(DDNATV_HAVE_RAWSYS)
#define DDNATV_HAVE_RAWTRAP 1

#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/seccomp.h>

#define RAWTRAP_COOKIE 0x50c7                  // 이 필터의 덫: 안드로이드 앱 필터는 0, clockshift 는 0x44c5, 샌드박스는 작은 번호
#define RAWTRAP_MARK 0x000050c7a17eb10cULL     // 다시 부를 때 여섯째 인자에 다는 표시 (모든 프로세스에서 같다)
#define RAWTRAP_ON_FILE "/etc/pocketop/rawtrap-on"
#define RAWTRAP_PASS_FILE "/etc/pocketop/rawtrap-pass"
#define RAWTRAP_MAX 16                         // 한 프로세스가 다는 필터 수 (라이브러리마다 하나). 넘으면 더 달지 않는다
#define RAWTRAP_STACK (256 * 1024)

struct rawtrap_range {
    uintptr_t lo, hi;
};
static struct rawtrap_range g_rawtrap[RAWTRAP_MAX * RAWSYS_MAX_RANGES]; // 이 프로세스(와 fork 한 부모)가 건 범위
static int g_rawtrap_n = 0, g_rawtrap_filters = 0;
static int g_rawtrap_on = -1; // -1: 아직 안 봄, 0: 끔, 1: 켬, 2: 걸기만 하고 경로는 바꾸지 않음

struct rawtrap_tls {
    uintptr_t top; // 큰 스택의 꼭대기 (처음 걸릴 때 잡는다)
    int depth;     // 래퍼를 도는 중
};
static __thread struct rawtrap_tls t_rawtrap __attribute__((tls_model("initial-exec")));

// long ddnatv_rawtrap_on_stack(const long *args, void *top): 스택을 top 으로 옮겨 ddnatv_rawsys_call(args[0..5], args[6]) 를 부른다
long ddnatv_rawtrap_on_stack(const long *args, void *top) __attribute__((visibility("hidden")));
__asm__(
    ".pushsection .text\n"
    ".p2align 4\n"
    ".type ddnatv_rawtrap_on_stack, %function\n"
    "ddnatv_rawtrap_on_stack:\n"
    "    hint #34\n" // bti c
    "    stp x29, x30, [sp, #-16]!\n"
    "    mov x29, sp\n"
    "    mov sp, x1\n"
    "    mov x9, x0\n"
    "    ldp x0, x1, [x9, #0]\n"
    "    ldp x2, x3, [x9, #16]\n"
    "    ldp x4, x5, [x9, #32]\n"
    "    ldr x6, [x9, #48]\n"
    "    bl ddnatv_rawsys_call\n"
    "    mov sp, x29\n"
    "    ldp x29, x30, [sp], #16\n"
    "    ret\n"
    ".size ddnatv_rawtrap_on_stack, .-ddnatv_rawtrap_on_stack\n"
    ".popsection\n");

static int rawtrap_enabled(void) {
    if (g_rawtrap_on >= 0) return g_rawtrap_on;
    const char *e = getenv("DDNATV_RAW_TRAP");
    int on = e && e[0] >= '1' && e[0] <= '2' && !e[1] ? e[0] - '0' : 0;
    if (!e && g_ddnatv_root_len > 0 && libc_syscall) {
        char flag[PATH_MAX];
        if (snprintf(flag, sizeof(flag), "%s" RAWTRAP_ON_FILE, g_ddnatv_root) < (int)sizeof(flag))
            on = libc_syscall(SYS_faccessat, AT_FDCWD, flag, F_OK, 0) == 0;
        if (on && snprintf(flag, sizeof(flag), "%s" RAWTRAP_PASS_FILE, g_ddnatv_root) < (int)sizeof(flag) &&
            libc_syscall(SYS_faccessat, AT_FDCWD, flag, F_OK, 0) == 0)
            on = 2;
    }
    g_rawtrap_on = on;
    return on;
}

// 필터 하나: 번호가 표(g_rawsys_bits)에 있고, 여섯째 인자가 표시가 아니고, lo <= IP < hi+4 인 범위가 있으면 TRAP.
// 커널이 주는 IP 는 svc 다음 명령이라 끝을 4 늘린다. 뛰는 거리는 8비트라 범위는 RAWSYS_MAX_RANGES(8)까지다.
static int rawtrap_install(const struct rawtrap_range *r, int nr) {
    struct sock_filter f[3 + 64 + 1 + 5 + 10 * RAWSYS_MAX_RANGES + 2];
    int nrs[64], nn = 0;
    for (int k = 0; k < 512 && nn < 64; k++)
        if (g_rawsys_bits[k >> 6] >> (k & 63) & 1) nrs[nn++] = k;
    if (nr < 1 || nr > RAWSYS_MAX_RANGES || nn == 0) return -EINVAL;
    const int mark = 3 + nn + 1, ranges = mark + 5, allow = ranges + 10 * nr, trap = allow + 1;
    int n = 0;
#define RT_STMT(code, k) f[n] = (struct sock_filter)BPF_STMT(code, k), n++
#define RT_JUMP(code, k, to_true, to_false) f[n] = (struct sock_filter)BPF_JUMP(code, k, (to_true) - n - 1, (to_false) - n - 1), n++
    RT_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch));
    RT_JUMP(BPF_JMP | BPF_JEQ | BPF_K, AUDIT_ARCH_AARCH64, n + 1, mark - 1);
    RT_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr));
    for (int i = 0; i < nn; i++) RT_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)nrs[i], mark, n + 1);
    RT_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW); // mark - 1
    // 표시가 있으면 통과 (처리기가 다시 부른 것)
    RT_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, args) + 8 * 5);
    RT_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)RAWTRAP_MARK, n + 1, ranges);
    RT_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, args) + 8 * 5 + 4);
    RT_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)(RAWTRAP_MARK >> 32), n + 1, ranges);
    RT_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
    for (int i = 0; i < nr; i++) {
        uint64_t lo = r[i].lo, hi = r[i].hi + 4;
        const int b = ranges + 10 * i, next = b + 10;
        // lo <= IP: 위 32비트가 크거나, 같으면서 아래 32비트가 크거나 같다
        RT_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, instruction_pointer) + 4);
        RT_JUMP(BPF_JMP | BPF_JGT | BPF_K, (uint32_t)(lo >> 32), b + 5, n + 1);
        RT_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)(lo >> 32), n + 1, next);
        RT_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, instruction_pointer));
        RT_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)lo, n + 1, next);
        // IP < hi: 위 32비트가 작거나, 같으면서 아래 32비트가 작다
        RT_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, instruction_pointer) + 4);
        RT_JUMP(BPF_JMP | BPF_JGT | BPF_K, (uint32_t)(hi >> 32), next, n + 1);
        RT_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)(hi >> 32), n + 1, trap);
        RT_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, instruction_pointer));
        RT_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)hi, next, trap);
    }
    RT_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
    RT_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP | RAWTRAP_COOKIE);
#undef RT_STMT
#undef RT_JUMP
    struct sock_fprog prog = { .len = (unsigned short)n, .filter = f };
    // 훅의 prctl()·seccomp() 래퍼는 게스트 프로그램의 요청을 흉내만 내거나 거절한다 (privileged.c): glibc 의 syscall() 로 커널에 건다
    if (libc_syscall(SYS_prctl, (unsigned long)PR_SET_NO_NEW_PRIVS, 1UL, 0UL, 0UL, 0UL) != 0) return -errno;
    // TSYNC: dlopen 은 스레드가 여럿일 때 온다. 모든 스레드에 건다. 못 하면 이 스레드(와 뒤에 생길 스레드)에만
    if (libc_syscall(SYS_seccomp, (unsigned long)SECCOMP_SET_MODE_FILTER, (unsigned long)SECCOMP_FILTER_FLAG_TSYNC, &prog) == 0) return 0;
    if (libc_syscall(SYS_prctl, (unsigned long)PR_SET_SECCOMP, (unsigned long)SECCOMP_MODE_FILTER, &prog, 0UL, 0UL) != 0) return -errno;
    return 1; // 이 스레드에만
}

// rawsys.c 가 dlopen 한 라이브러리를 본 뒤 부른다 (g_rawsys_lock 을 쥔 채): 번호를 못 읽은 svc 가 있는 라이브러리의 코드 범위를 건다
static void ddnatv_rawtrap_cover(const struct rawsys_image *im, const char *what, uint32_t unknown) {
    if (unknown == 0 || !rawtrap_enabled() || !libc_syscall || im->nranges < 1 || im->nranges > RAWSYS_MAX_RANGES) return;
    if (g_rawtrap_filters >= RAWTRAP_MAX) {
        rawsys_log("trap %s: 필터를 %d 개보다 많이 달지 않음", what, RAWTRAP_MAX);
        return;
    }
    struct rawtrap_range r[RAWSYS_MAX_RANGES];
    for (int i = 0; i < im->nranges; i++) {
        r[i].lo = im->rlo[i];
        r[i].hi = im->rhi[i];
    }
    int saved_errno = errno;
    // 처리기가 프로그램이 정한 신호 스택(작은 스택에서 도는 코드가 둔다)에 놓이게, 그리고 이 스레드가 SIGSYS 를 받게
    int (*real_sig)(int, const struct sigaction *, struct sigaction *) = get_real_sigaction();
    struct sigaction sa;
    if (real_sig && real_sig(SIGSYS, NULL, &sa) == 0 && !(sa.sa_flags & SA_ONSTACK)) {
        sa.sa_flags |= SA_ONSTACK;
        real_sig(SIGSYS, &sa, NULL);
    }
    uint64_t sigsys = 1ULL << (SIGSYS - 1);
    call_orig_syscall(SYS_rt_sigprocmask, SIG_UNBLOCK, (unsigned long)&sigsys, 0, sizeof(sigsys), 0, 0);
    // 범위를 먼저 적는다: TSYNC 로 필터가 걸리는 순간 다른 스레드가 그 코드를 돌고 있을 수 있다
    for (int i = 0; i < im->nranges; i++) g_rawtrap[g_rawtrap_n + i] = r[i];
    __atomic_store_n(&g_rawtrap_n, g_rawtrap_n + im->nranges, __ATOMIC_RELEASE);
    int rc = rawtrap_install(r, im->nranges);
    if (rc < 0) __atomic_store_n(&g_rawtrap_n, g_rawtrap_n - im->nranges, __ATOMIC_RELEASE);
    else g_rawtrap_filters++;
    rawsys_log("trap %s ranges=%d unknown=%u rc=%d", what, im->nranges, (unsigned)unknown, rc);
    errno = saved_errno;
}

static int rawtrap_mine(uintptr_t at) {
    int n = __atomic_load_n(&g_rawtrap_n, __ATOMIC_ACQUIRE);
    for (int i = 0; i < n; i++)
        if (at >= g_rawtrap[i].lo && at < g_rawtrap[i].hi) return 1;
    return 0;
}

// SIGSYS 처리기(signals.c)가 부른다. 이 덫이 아니면 0, 처리했으면 1 (답은 x0 에, PC 는 커널이 이미 svc 다음으로).
// 덫은 걸린 코드의 svc 자리에서 동기로 난다: 끼어든 곳이 libc·훅 안이 아니므로 훅의 래퍼를 불러도 된다 (고쳐 쓴 자리와 같은 조건).
static int ddnatv_rawtrap_handle(siginfo_t *info, ucontext_t *uc) {
    if (info->si_errno != RAWTRAP_COOKIE || info->si_arch != AUDIT_ARCH_AARCH64) return 0;
    long nr = info->si_syscall;
    if (nr < 0 || nr >= 512 || !rawsys_handles(nr)) return 0; // 프로그램 자신의 필터가 같은 번호를 쓴 것
    int saved_errno = errno;
    unsigned long long *x = uc->uc_mcontext.regs;
    // 래퍼가 다시 부르는 호출이 안드로이드 앱 필터의 덫(faccessat2 등)에 걸릴 수 있다. SIGSYS 가 막힌 채로 걸리면 커널이
    // 처리기를 떼고 죽인다. 이 처리기 안에서만 푼다 (돌아갈 때 커널이 걸린 때의 마스크로 되돌린다).
    uint64_t sigsys = 1ULL << (SIGSYS - 1);
    call_orig_syscall(SYS_rt_sigprocmask, SIG_UNBLOCK, (unsigned long)&sigsys, 0, sizeof(sigsys), 0, 0);
    long ret;
    struct rawtrap_tls *t = &t_rawtrap;
    if (t->depth || g_rawtrap_on == 2 || !rawtrap_mine((uintptr_t)uc->uc_mcontext.pc - 4)) {
        // 내가 건 범위가 아니다 (물려받은 옛 필터에 다른 코드가 걸림), 또는 래퍼를 도는 중 다시 걸렸다 (끼어든 시그널의 처리기):
        // 경로는 건드리지 않고 표시만 달아 그대로 부른다
        ret = rawsys_svc(nr, (long)x[0], (long)x[1], (long)x[2], (long)x[3], (long)x[4], (long)RAWTRAP_MARK);
        if (g_rawtrap_on == 2 && g_rawsys_log_on && !t->depth) {
            t->depth = 1;
            rawsys_log("trap pass nr=%ld ret=%ld", nr, ret);
            t->depth = 0;
        }
    } else {
        if (!t->top) {
            long m = rawsys_svc(222 /* mmap */, 0, RAWTRAP_STACK, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_NORESERVE, -1, 0);
            if (m > 0 || m < -4095) {
                rawsys_svc(226 /* mprotect */, m, 4096, PROT_NONE, 0, 0, 0); // 넘치면 남의 메모리를 쓰지 않고 죽게
                t->top = (uintptr_t)m + RAWTRAP_STACK;
            }
        }
        long args[7] = { (long)x[0], (long)x[1], (long)x[2], (long)x[3], (long)x[4], (long)x[5], nr };
        t->depth = 1;
        ret = t->top ? ddnatv_rawtrap_on_stack(args, (void *)t->top)
                     : ddnatv_rawsys_call(args[0], args[1], args[2], args[3], args[4], args[5], nr);
        t->depth = 0;
        if (g_rawsys_log_on) rawsys_log("trap nr=%ld ret=%ld", nr, ret);
    }
    x[0] = (unsigned long long)ret;
    errno = saved_errno;
    return 1;
}

#endif /* DDNATV_HAVE_RAWSYS */
