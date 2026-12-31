// Pocketop: 상류에 없는 Pocketop 의 고침. 시그널 처리기에서 파일을 여닫는 프로그램이 훅의 자물쇠에 스스로 걸려 멎지 않게 한다.
// 목록: docs/UPSTREAM.md U-27 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고, patches/pocketop-signal-locks.patch 가 부르는 줄을 단다. 시험은 test/signal-locks-test.sh.
//
// 까닭: open·openat·close·unlink·dup2 는 시그널 처리기에서 불러도 되는 함수다 (POSIX 의 async-signal-safe). 커널의 것은 그런데 훅의 것은
// 가는 길에 자물쇠를 쥔다. 쥔 순간 같은 스레드에 시그널이 와서 처리기가 같은 자물쇠에 닿으면, 풀어 줄 것이 자기라서 영영 기다린다.
//
// 1. 처음 쓸 때 한 번 만드는 표 (pthread_once): 만드는 동안 그 스레드의 시그널을 막는다 (psl_once). 처리기에서 처음 만들 수도 있으므로
//    malloc 을 쓰지 않는다: 처리기가 malloc 도중에 끼어들었으면 그 자물쇠도 자기 것이다. 프로그램이 돌기 전에 만들어 두지 않는 까닭은
//    시간이다: 이 표를 쓰지 않는 프로그램까지 exec 하나에 0.25ms 쯤 더 든다 (12-31, 서버에서 묶은 폴더 10개로 잼).
// 2. 그때그때 쥐는 자물쇠: 쥔 동안 그 스레드의 시그널을 막는다. 상류가 hook/kept.c 의 kept_change_begin() 에서 하는 것과 같다.
//    처리기는 놓은 뒤에 돈다. 막지 않는 것은 그 자리의 명령이 일으키는 시그널이다: 막아 두고 나면 커널이 프로그램을 죽인다
//    (SIGSYS 는 안드로이드의 필터에 걸린 시스템 콜을 훅이 대신 답하는 데 쓴다).

static long call_orig_syscall(long number, unsigned long a1, unsigned long a2, unsigned long a3, unsigned long a4, unsigned long a5, unsigned long a6);

#define PSL_BIT(sig) (1ull << ((sig) - 1))
#define PSL_BLOCK (~(PSL_BIT(SIGSYS) | PSL_BIT(SIGTRAP) | PSL_BIT(SIGSEGV) | PSL_BIT(SIGBUS) | PSL_BIT(SIGILL) | PSL_BIT(SIGFPE)))

// 자물쇠를 쥔 채 다른 자물쇠를 쥘 수 있다: 맨 바깥 것이 막고 푼다
static __thread int t_psl_depth;
static __thread uint64_t t_psl_mask;

static void psl_block(void) {
    if (t_psl_depth > 0) {
        t_psl_depth++;
        return;
    }
    uint64_t block = PSL_BLOCK, mask = 0;
    call_orig_syscall(SYS_rt_sigprocmask, SIG_BLOCK, (unsigned long)&block, (unsigned long)&mask, sizeof(mask), 0, 0);
    t_psl_mask = mask;
    t_psl_depth = 1;
}

static void psl_unblock(void) {
    if (--t_psl_depth > 0) return;
    uint64_t mask = t_psl_mask; // 풀자마자 처리기가 돌아 t_psl_mask 를 다시 쓸 수 있다
    call_orig_syscall(SYS_rt_sigprocmask, SIG_SETMASK, (unsigned long)&mask, 0, sizeof(mask), 0, 0);
}

// 자물쇠를 쥔 채 만든 스레드는 막힌 마스크를 물려받는다. 그 스레드가 맨 먼저 부른다: glibc 가 안에서 쓰는 두 시그널만 푼다.
// 33(SIGSETXID)이 막혀 있으면 다른 스레드의 setuid·setgid·setgroups 가 이 스레드의 답을 영영 기다린다. glibc 의 pthread_create 는
// 32(SIGCANCEL)만 늘 풀어 주고, 33 은 그 프로세스의 첫 스레드를 만들 때 한 번만 푼다 (2.43 에서 잼). 나머지는 막아 둔다: 프로그램의 시그널은
// 프로그램의 스레드가 받는다
static void psl_thread_start(void) {
    uint64_t glibc = PSL_BIT(32) | PSL_BIT(33);
    call_orig_syscall(SYS_rt_sigprocmask, SIG_UNBLOCK, (unsigned long)&glibc, 0, sizeof(glibc), 0, 0);
}

static void psl_lock(pthread_mutex_t *m) {
    psl_block();
    pthread_mutex_lock(m);
}

// pthread_mutex_trylock 과 같은 답. 0 이 아니면 쥐지 않았고 시그널도 막혀 있지 않다
static int psl_trylock(pthread_mutex_t *m) {
    psl_block();
    int r = pthread_mutex_trylock(m);
    if (r != 0) psl_unblock();
    return r;
}

static void psl_unlock(pthread_mutex_t *m) {
    pthread_mutex_unlock(m);
    psl_unblock();
}

// pthread_once 와 같되 만드는 동안 시그널을 막는다. ready 는 다 만들었다는 표시: 그 뒤로는 시스템 콜이 없다
static void psl_once(pthread_once_t *once, int *ready, void (*make)(void)) {
    if (__atomic_load_n(ready, __ATOMIC_ACQUIRE)) return;
    int saved = errno;
    psl_block();
    pthread_once(once, make);
    __atomic_store_n(ready, 1, __ATOMIC_RELEASE);
    psl_unblock();
    errno = saved;
}

// malloc 대신 커널에서 바로 받은 자리 (0 으로 차 있다). 돌려주지 않을 것에만 쓴다. 없으면 NULL
static void *psl_pages(size_t size) {
    long p = call_orig_syscall(SYS_mmap, 0, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, (unsigned long)-1, 0);
    return p == -1 ? NULL : (void *)p;
}

// fork: 다른 스레드가 자물쇠를 쥔 순간 fork 하면 자식에는 풀어 줄 스레드가 없다. 흉내 낸 하드 링크를 만들고 지우는 스레드가 있는 프로그램이
// fork 하고 자식도 링크를 만들면 20번에 5번 멎었다 (12-31, 서버에서 잼). 자식에서 새것으로 만든다. fork 하는 쪽이 쥐고 기다리지 않는 까닭은
// 훅의 다른 fork 처리(kept.c, handoff.c)와 쥐는 차례가 엇갈릴 수 있어서다. 부모의 스레드가 표를 반쯤 쓴 때였어도 된다:
// - 하드 링크의 표는 파일이고, 쓰는 쪽은 파일의 잠금(fcntl, 프로세스마다 따로)도 쥔다. 자식은 거기서 부모가 다 쓰기를 기다린다.
//   (파일을 만들지 못해 메모리에만 둔 표는 전부터 프로세스 사이의 잠금이 없다. 여기서 달라지는 것은 없다)
// - /proc/<번호>/root 를 연 fd 의 표는 자식의 사본이다. 반쯤 쓰인 칸은 그때 열거나 닫던 fd 의 것이고, 읽을 때 dev·ino 를 fstat 과 견준다.
static pthread_mutex_t g_hardlinks_lock, g_proc_root_mutex; // hook/hardlinks.c, hook/setup.c

static void psl_forked(void) {
    pthread_mutex_init(&g_hardlinks_lock, NULL);
    pthread_mutex_init(&g_proc_root_mutex, NULL);
}

// 먼저 등록한 것이 자식에서 먼저 돈다: 훅의 다른 fork 처리가 이 자물쇠를 쥐기 전에
__attribute__((constructor(101))) static void psl_register_fork(void) { pthread_atfork(NULL, NULL, psl_forked); }
