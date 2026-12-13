// Deck: 상류에 없는 Deck 의 고침 (#59, F-51). 옛 커널에서 바탕 터미널(ghostty)이 셸의 끝을 제대로 알게 한다.
// build-hook.sh 가 상류 사본의 hook/deck/ 에 넣고, patches/deck-59-pidfd.patch 가 부르는 줄을 단다.
//
// 왜: ghostty(1.3.0, 안의 libxev)는 셸을 pidfd 로 지켜본다. libc 를 거치지 않고 `svc #0` 으로 바로
//   pidfd_open(pid, PIDFD_NONBLOCK)   PIDFD_NONBLOCK 은 5.10 부터
//   waitid(P_PIDFD, fd, …)            P_PIDFD 는 5.4 부터
// 를 부르고, 커널의 -EINVAL 을 성공으로 읽는다 (Zig 의 posix.errno 는 libc 를 쓰는 빌드에서 -1 만 실패로 본다). fd -22 를
// epoll 에 넣다 실패해, 셸은 살아 있는데 "실패로 끝났다"고 보고 빨간 띠 "Command failed" 를 띄운다 (노트20, 커널 4.19.113).
// 어떻게: 커널이 pidfd_open(…, PIDFD_NONBLOCK) 을 거절할 때만, ghostty 코드의 그 svc 자리를 `brk` 로 바꾸고 SIGTRAP 처리기가 답한다.
//   - pidfd_open: 파이프의 읽는 쪽을 준다. 스레드 하나가 그 셸이 끝나기를 (거두지 않고) 기다렸다가 파이프에 적어 읽을 수 있게 한다.
//     진짜 pidfd 를 플래그 없이 여는 길은 쓰지 않는다: 안드로이드 11 은 앱의 pidfd_open 을 막고, 더 옛 커널에는 없다.
//   - waitid(P_PIDFD): 그 fd 의 pid 로 waitid(P_PID) 를 부른다. 종료 코드가 그대로 가서, 셸이 정말 실패하면 띠가 맞게 나온다.
//   - rawtrap.c 처럼 seccomp 로 걸지 않는 까닭: ghostty 는 PIE 라 주소가 그때그때 다른데, 필터는 셸과 그 자손에게 물려간다.
//   - 고치는 쪽은 익명 쪽으로 바꿔 끼운다: 파일에서 온 쪽을 고쳐 실행하는 것(execmod)은 SELinux 가 앱에 허락하지 않는다.
// ghostty 가 이 호출들을 옛 커널에서도 되게 부르면 이 파일과 패치를 지운다. 시험은 test/pidfd-test.sh.

#if !defined(DDNATV_HOST_TEST) && defined(__aarch64__)
#include <link.h>

#define DPIDFD_NR_WAITID 95
#define DPIDFD_NR_OPEN 434
#define DPIDFD_P_PIDFD 3
#define DPIDFD_SVC 0xd4000001u
#define DPIDFD_BRK_OPEN 0xd43b2a20u   // brk #0xd951
#define DPIDFD_BRK_WAITID 0xd43b2a40u // brk #0xd952
// 탭·분할마다 하나. 넘치면 그 셸의 끝을 모를 뿐이다
#define DPIDFD_MAX 256
#define DPIDFD_SITES 8

struct dpidfd { int fd; pid_t pid; };
static struct dpidfd g_pidfd[DPIDFD_MAX];
static int g_pidfd_lock = 0;

// 처리기 안에서 쓰므로 pthread 잠금 대신 짧은 돌기 잠금. 쥔 동안 하는 일은 표 훑기뿐이다
static void dpidfd_lock(void) { while (__atomic_exchange_n(&g_pidfd_lock, 1, __ATOMIC_ACQUIRE)) sched_yield(); }
static void dpidfd_unlock(void) { __atomic_store_n(&g_pidfd_lock, 0, __ATOMIC_RELEASE); }

// 닫힌 fd 의 번호는 다시 쓰인다: 같은 번호가 있으면 덮는다
static int dpidfd_remember(int fd, pid_t pid) {
    int at = -1;
    dpidfd_lock();
    for (int i = 0; i < DPIDFD_MAX; i++) {
        if (g_pidfd[i].pid && g_pidfd[i].fd == fd) { at = i; break; }
        if (!g_pidfd[i].pid && at < 0) at = i;
    }
    if (at >= 0) g_pidfd[at] = (struct dpidfd){fd, pid};
    dpidfd_unlock();
    return at >= 0;
}

static pid_t dpidfd_pid(int fd, int forget) {
    pid_t pid = 0;
    dpidfd_lock();
    for (int i = 0; i < DPIDFD_MAX; i++)
        if (g_pidfd[i].pid && g_pidfd[i].fd == fd) {
            pid = g_pidfd[i].pid;
            if (forget) g_pidfd[i].pid = 0;
            break;
        }
    dpidfd_unlock();
    return pid;
}

struct dpidfd_watch { pid_t pid; int out; };

static void *dpidfd_watch(void *arg) {
    struct dpidfd_watch w = *(struct dpidfd_watch *)arg;
    free(arg);
    siginfo_t info;
    // WNOWAIT: 거두는 것은 ghostty 의 몫이다. ghostty 가 먼저 거뒀으면 ECHILD 로 깬다 (그것도 끝난 것이다)
    while (waitid(P_PID, (id_t)w.pid, &info, WEXITED | WNOWAIT) != 0 && errno == EINTR) { }
    if (write(w.out, "", 1) < 0) { /* ghostty 가 먼저 닫음 */ }
    close(w.out);
    return NULL;
}

// 커널처럼 실패는 -errno
static long dpidfd_open(pid_t pid) {
    int p[2];
    if (pipe2(p, O_CLOEXEC | O_NONBLOCK) != 0) return -(long)errno;
    struct dpidfd_watch *w = malloc(sizeof(*w));
    int err = w ? 0 : ENOMEM;
    if (!err && !dpidfd_remember(p[0], pid)) err = EMFILE;
    if (!err) {
        *w = (struct dpidfd_watch){pid, p[1]};
        // 이 스레드가 ghostty 의 시그널을 받지 않게 모두 막고 띄운다 (SIGPIPE 도)
        sigset_t all, old;
        sigfillset(&all);
        pthread_sigmask(SIG_SETMASK, &all, &old);
        pthread_attr_t attr;
        pthread_attr_init(&attr);
        pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
        pthread_t thread;
        err = pthread_create(&thread, &attr, dpidfd_watch, w);
        pthread_attr_destroy(&attr);
        pthread_sigmask(SIG_SETMASK, &old, NULL);
        if (err) dpidfd_pid(p[0], 1);
    }
    if (err) {
        free(w);
        close(p[0]);
        close(p[1]);
        return -(long)err;
    }
    return p[0];
}

static long dpidfd_wait(int fd, siginfo_t *info, int options, void *usage) {
    pid_t pid = dpidfd_pid(fd, 0);
    if (!pid) return -EBADF;
    siginfo_t own;
    if (!info) info = &own;
    info->si_pid = 0;
    long ret = libc_syscall(DPIDFD_NR_WAITID, (long)P_PID, (long)pid, info, (long)(options | WNOHANG), usage);
    if (ret < 0) {
        int err = errno;
        if (err == ECHILD) dpidfd_pid(fd, 1);
        return -(long)err;
    }
    // 논블로킹 pidfd 는 아직 안 끝났으면 EAGAIN 이다
    if (info->si_pid == 0) return options & WNOHANG ? 0 : -EAGAIN;
    if (!(options & WNOWAIT)) dpidfd_pid(fd, 1);
    return 0;
}

static struct sigaction g_pidfd_old_trap;

static void dpidfd_trap(int sig, siginfo_t *info, void *ctx) {
    ucontext_t *uctx = (ucontext_t *)ctx;
    uint32_t insn = 0;
    if (info->si_code == TRAP_BRKPT) memcpy(&insn, (const void *)(uintptr_t)uctx->uc_mcontext.pc, sizeof(insn));
    if (insn != DPIDFD_BRK_OPEN && insn != DPIDFD_BRK_WAITID) {
        // 우리 것이 아닌 덫: 앞의 처리기(보통 기본 동작 = 끝내기)로 돌려놓고 다시 낸다
        sigaction(sig, &g_pidfd_old_trap, NULL);
        raise(sig);
        return;
    }
    int saved_errno = errno;
    unsigned long long *r = uctx->uc_mcontext.regs;
    long ret = insn == DPIDFD_BRK_OPEN
        ? dpidfd_open((pid_t)r[0])
        : dpidfd_wait((int)r[1], (siginfo_t *)(uintptr_t)r[2], (int)r[3], (void *)(uintptr_t)r[4]);
    r[0] = (unsigned long long)ret;
    uctx->uc_mcontext.pc += 4;
    errno = saved_errno;
}

// `movz w|x<reg>, #imm` 이면 imm, 아니면 -1
static long dpidfd_movz(uint32_t insn, unsigned reg) {
    return (insn & 0x7fe0001fu) == (0x52800000u | reg) ? (long)((insn >> 5) & 0xffff) : -1;
}

// at 의 svc 가 바꿀 호출이면 넣을 brk, 아니면 0. 앞 16 명령 안에서 x8(번호)과 x0 을 정하는 자리를 찾고, 분기를 만나면 멈춘다
static uint32_t dpidfd_brk_for(const uint32_t *text, size_t at) {
    long nr = -1, idtype = -1;
    for (size_t back = 1; back <= 16 && back <= at; back++) {
        uint32_t insn = text[at - back];
        if ((insn & 0x1c000000u) == 0x14000000u) break; // 분기·svc·ret
        if (nr < 0) nr = dpidfd_movz(insn, 8);
        if (idtype < 0) idtype = dpidfd_movz(insn, 0);
    }
    if (nr == DPIDFD_NR_OPEN) return DPIDFD_BRK_OPEN;
    return nr == DPIDFD_NR_WAITID && idtype == DPIDFD_P_PIDFD ? DPIDFD_BRK_WAITID : 0;
}

struct dpidfd_text { uintptr_t lo, hi; };

static int dpidfd_text_cb(struct dl_phdr_info *info, size_t size, void *data) {
    (void)size;
    struct dpidfd_text *t = data;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) *ph = &info->dlpi_phdr[i];
        if (ph->p_type != PT_LOAD || !(ph->p_flags & PF_X)) continue;
        t->lo = info->dlpi_addr + ph->p_vaddr;
        t->hi = t->lo + ph->p_filesz;
        break;
    }
    return 1; // 첫 항목 = 주 실행 파일만
}

// 그 쪽의 사본(익명)을 만들어 고친 뒤 제자리에 바꿔 끼운다. 아직 스레드가 하나다 (생성자)
static int dpidfd_patch_page(uintptr_t page, size_t size, const uintptr_t *sites, const uint32_t *brks, int n) {
    char *copy = mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (copy == MAP_FAILED) return -1;
    memcpy(copy, (const void *)page, size);
    for (int i = 0; i < n; i++)
        if ((sites[i] & ~(uintptr_t)(size - 1)) == page) memcpy(copy + (sites[i] - page), &brks[i], 4);
    __builtin___clear_cache(copy, copy + size);
    if (mprotect(copy, size, PROT_READ | PROT_EXEC) != 0 ||
        mremap(copy, size, size, MREMAP_MAYMOVE | MREMAP_FIXED, (void *)page) == MAP_FAILED) {
        munmap(copy, size);
        return -1;
    }
    __builtin___clear_cache((char *)page, (char *)page + size);
    return 0;
}

// sites(주소 차례)의 명령을 insns 로 바꾼다. 쪽마다 한 번 (deck/ghostty-pool.c 도 쓴다)
static int dpidfd_patch(const uintptr_t *sites, const uint32_t *insns, int n) {
    size_t size = (size_t)sysconf(_SC_PAGESIZE);
    int ret = 0;
    for (int i = 0; i < n; i++) {
        uintptr_t page = sites[i] & ~(uintptr_t)(size - 1);
        if (i && (sites[i - 1] & ~(uintptr_t)(size - 1)) == page) continue; // 앞 자리와 같은 쪽은 이미 했다
        if (dpidfd_patch_page(page, size, sites, insns, n) != 0) ret = -1;
    }
    return ret;
}

static int dpidfd_kernel_knows(void) {
    long fd = libc_syscall(DPIDFD_NR_OPEN, (long)getpid(), (long)O_NONBLOCK); // PIDFD_NONBLOCK == O_NONBLOCK
    if (fd < 0) return 0;
    close((int)fd);
    return 1;
}

// init_ddnatv_hook_early(103) 뒤, 주 프로그램보다 먼저
__attribute__((constructor(105))) static void dpidfd_init(void) {
    int saved_errno = errno;
    // 프로그램마다 코드를 훑지 않는다: 이 호출을 쓰는 것으로 확인된 것은 ghostty 뿐이다
    const char *name = strrchr(g_real_exe, '/');
    if (!name || strcmp(name + 1, "ghostty") != 0 || !libc_syscall || dpidfd_kernel_knows()) goto out;
    struct dpidfd_text t = {0};
    dl_iterate_phdr(dpidfd_text_cb, &t);
    uintptr_t sites[DPIDFD_SITES];
    uint32_t brks[DPIDFD_SITES];
    int n = 0, opens = 0, waits = 0;
    const uint32_t *text = (const uint32_t *)t.lo;
    for (size_t i = 0; i < (t.hi - t.lo) / 4 && n < DPIDFD_SITES; i++) {
        uint32_t brk = text[i] == DPIDFD_SVC ? dpidfd_brk_for(text, i) : 0;
        if (!brk) continue;
        sites[n] = (uintptr_t)&text[i];
        brks[n++] = brk;
        if (brk == DPIDFD_BRK_OPEN) opens++; else waits++;
    }
    // 둘은 짝이다: 하나만 바꾸면 셸의 끝을 엉뚱하게 읽는다
    if (!opens || !waits) {
        fprintf(stderr, "ddnatv: ghostty 에서 pidfd 호출 자리를 찾지 못함 (pidfd_open %d, waitid %d): 'Command failed' 띠가 잘못 보일 수 있다 (#59)\n", opens, waits);
        goto out;
    }
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_sigaction = dpidfd_trap;
    sa.sa_flags = SA_SIGINFO | SA_RESTART;
    sigemptyset(&sa.sa_mask);
    if (sigaction(SIGTRAP, &sa, &g_pidfd_old_trap) != 0) goto out;
    if (dpidfd_patch(sites, brks, n) != 0)
        fprintf(stderr, "ddnatv: ghostty 의 pidfd 호출을 바꾸지 못함: %s (#59)\n", strerror(errno));
out:
    errno = saved_errno;
}
#endif
