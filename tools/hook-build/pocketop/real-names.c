// Pocketop: 상류에 없는 Pocketop 의 고침. 시그널 처리기에서 불러도 되는 함수의 진짜 것(libc 의 것)을 훅이 올라올 때 한꺼번에 찾아 둔다.
// 목록: docs/UPSTREAM.md U-27 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고, patches/pocketop-signal-locks.patch 가 다른 조각보다 먼저 넣는다.
// 시험은 test/signal-locks-test.sh (first-call-test.c).
//
// 까닭: 훅의 함수는 처음 불릴 때 dlsym 으로 진짜 것을 찾는다. dlsym 은 시그널 처리기에서 부르면 안 되는 함수다: ld.so 의 자물쇠를 쥐고,
// 못 찾으면 오류 글을 malloc 으로 만들어 두었다가 다음 dlsym 이 놓는다. 그 도중에 처리기가 끼어들어 또 dlsym 을 부르면 자물쇠를 영영
// 기다리거나 같은 글을 두 번 놓아 죽는다 (free(): double free). 못 찾은 이름은 부를 때마다 다시 찾으므로 훨씬 잦고, _exit 은 찾아도 매번 찾았다.
// openat2 가 없는 glibc 2.39 에서 처리기가 openat2 를 부르는 시험이 150번에 5번 멎고 7번 죽었다 (12-31).
//
// 이 뒤의 dlsym 은 모두 여기를 지난다. 표에 있으면 표로 답하고(없는 이름은 없다고), 나머지는 전처럼 그때 찾는다.

static int g_psl_real_ready;

// 처리기에서 불러도 되는 함수(POSIX)와, 훅이 그것에 답하려고 더 부르는 것. strcmp 의 차례대로 둔다
static const char *const g_psl_names[] = {
    "_Exit", "__fxstat", "__fxstat64", "__fxstatat", "__fxstatat64", "__lxstat", "__lxstat64", "__xstat", "__xstat64", "_exit", "accept4",
    "bind", "chdir", "chmod", "close", "close_range", "connect", "dup2", "dup3", "execve", "fchdir", "fchmod", "fchmodat", "fchmodat2",
    "fork", "fstat", "fstatat", "fstatat64", "getcwd", "getdents64", "getgid", "getpeername", "getsockopt", "getuid", "ioctl", "linkat",
    "listen", "lstat", "mkdir", "mkdirat", "mkfifo", "mkfifoat", "open", "openat", "openat2", "poll", "prctl", "pthread_once",
    "pthread_sigmask", "readlink", "readlinkat", "realpath", "recv", "recvfrom", "recvmsg", "rename", "renameat", "renameat2", "rmdir",
    "rt_sigaction", "rt_sigprocmask", "sendmsg", "sendto", "sigaction", "signal", "sigprocmask", "socket", "stat", "statx", "symlink",
    "symlinkat", "syscall", "truncate", "uname", "unlink", "unlinkat", "utime", "utimensat", "utimes", "wait4", "waitid", "write",
};
#define PSL_NAMES ((int)(sizeof(g_psl_names) / sizeof(g_psl_names[0])))
static void *g_psl_real[sizeof(g_psl_names) / sizeof(g_psl_names[0])];

// 이 파일이 맨 먼저 들어가므로 같은 순번(101)의 다른 생성자보다도 먼저 돈다
__attribute__((constructor(101))) static void psl_find_real(void) {
    for (int i = 0; i < PSL_NAMES; i++) g_psl_real[i] = dlsym(RTLD_NEXT, g_psl_names[i]);
    while (dlerror()) { } // 못 찾은 것의 글을 여기서 놓는다(두 번째 부름이 놓는다): 프로그램이 보거나, 놓는 도중에 시그널이 오지 않게
    __atomic_store_n(&g_psl_real_ready, 1, __ATOMIC_RELEASE);
}

static void *psl_dlsym(void *handle, const char *name) {
    if (handle == RTLD_NEXT && __atomic_load_n(&g_psl_real_ready, __ATOMIC_ACQUIRE)) {
        int low = 0, high = PSL_NAMES;
        while (low < high) {
            int mid = (low + high) / 2, order = strcmp(name, g_psl_names[mid]);
            if (order == 0) return g_psl_real[mid];
            if (order < 0) high = mid;
            else low = mid + 1;
        }
    }
    return dlsym(handle, name);
}
#define dlsym psl_dlsym
