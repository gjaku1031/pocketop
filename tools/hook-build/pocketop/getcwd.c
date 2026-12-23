// Pocketop: 상류에 없는 Pocketop 의 고침 (F-168). 현재 폴더를 폰의 긴 경로가 아니라 게스트 경로로 답한다.
// 목록: docs/UPSTREAM.md U-04 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고, patches/pocketop-168-getcwd.patch 가 부르는 줄을 단다.
//
// 왜: 커널의 답은 폰의 진짜 경로(…/files/linuxfs/home/ubuntu)다. 상류는 realpath 와 /proc/self/cwd 의 답에서는 앞부분을 떼면서
//   getcwd 에서는 바인드한 폴더만 바꾼다. 그래서 PWD 를 물려받지 못한 셸(Konsole)의 프롬프트가 `~` 대신 긴 경로다.
// Bun 실행 파일(Claude Code)에는 지금까지의 긴 경로를 준다:
//   - 이 폴더 이름으로 지난 대화를 찾는다 (~/.claude/projects/<경로>). 답이 바뀌면 `claude --resume` 의 목록이 빈다. 진짜 Claude Code 로 확인했다.
//   - 파일의 진짜 경로를 /proc/self/fd 로 알아내는데 훅이 그 답을 일부러 긴 경로로 둔다 (paths.c 의 is_proc_fd_link). 둘이 같아야 한다.
//   대신 뜰 때 PWD 를 지금 폴더의 게스트 경로로 맞춘다 (dcwd_fix_pwd). Claude Code 는 PWD 도 제 작업 폴더로 친다: 셸에서 켜면 맞게 와 있지만,
//   폴더만 바꿔 띄우면 (파이썬의 subprocess.run(…, cwd=…)) 없거나 띄운 쪽의 폴더다. 그러면 Claude 가 띄운 셸의 pwd 가 준 게스트 경로를
//   작업 폴더 밖으로 보고 읽기와 쓰기를 거절한다.
// 프로그램이 svc 로 직접 부른 getcwd 는 rawsys.c 가 이 getcwd 로 넘긴다. Bun 실행 파일의 것은 넘기지 않아 커널의 긴 경로 그대로다.
// 정적 Go 프로그램은 gosys.c 가 따로 바꾼다.
// 상류가 같은 일을 하게 되면 이 파일과 패치를 지운다. 시험은 test/getcwd-test.sh.

#ifndef DDNATV_HOST_TEST

static int g_main_is_bun = 0; // rawsys.c 가 시작할 때 채운다

// 앞부분이 rootfs 면 떼고 1
static int dcwd_strip_root(char *path) {
    size_t len = strlen(path), root = g_ddnatv_root_len;
    if (!root || len < root || memcmp(path, g_ddnatv_root, root) != 0) return 0;
    if (path[root] == '/') memmove(path, path + root, len - root + 1);
    else if (path[root] == '\0') strcpy(path, "/");
    else return 0; // 이름의 앞부분만 같은 옆 폴더
    return 1;
}

// path 는 PATH_MAX 크기의 버퍼
static void dcwd_to_guest(char *path) {
    guest_path_of_mount_source(path, strlen(path), PATH_MAX, NULL);
    if (!g_main_is_bun) dcwd_strip_root(path);
}

// Bun 실행 파일이 뜰 때 rawsys.c 가 부른다 (main 보다 먼저). 지금 폴더를 가리키는 PWD 는 링크로 들어간 이름이어도 그대로 둔다.
// 긴 경로로 온 PWD 는 앞부분만 뗀다
static void dcwd_fix_pwd(void) {
    char path[PATH_MAX];
    struct stat dot, named;
    init_ddnatv_hook();
    if (!g_ddnatv_root_len || stat(".", &dot) != 0) return;
    const char *pwd = getenv("PWD");
    if (pwd && pwd[0] == '/' && strlen(pwd) < sizeof(path) && stat(pwd, &named) == 0 && dot.st_dev == named.st_dev && dot.st_ino == named.st_ino) {
        strcpy(path, pwd);
        if (!dcwd_strip_root(path)) return;
    } else {
        if (!getcwd(path, sizeof(path)) || path[0] != '/') return; // 바인드한 폴더는 여기서 이미 게스트의 이름이다
        dcwd_strip_root(path);
    }
    setenv("PWD", path, 1);
}

// 상류 fileops.c 의 것 (#4756): 안드로이드는 앱 프로세스마다 마운트 이름 공간이 따로라, 다른 게스트 프로세스가 연 폴더를 넘겨받아
// 들어가면 커널이 "(unreachable)…" 로 답한다. 그때 바인드까지 바꾼 이름과 그 길이를, 아니면 0 을 준다
static size_t cwd_of_other_namespace(char *out, size_t outsz);

// getcwd() 의 본체. 크기는 게스트 경로로 따진다: 커널에 줄 버퍼를 따로 두어, 게스트 경로만 들어가는 크기여도 된다
static char *dcwd_get(char *buf, size_t size, char *(*orig_getcwd)(char *, size_t)) {
    char path[PATH_MAX];
    if (!orig_getcwd) return NULL;
    if (buf && size == 0) return orig_getcwd(buf, size);
    init_ddnatv_hook();
    int saved = errno;
    if (cwd_of_other_namespace(path, sizeof(path))) {
        if (!g_main_is_bun) dcwd_strip_root(path);
    } else {
        // 폴더가 지워졌거나 PATH_MAX 보다 깊으면 glibc 가 답하게 둔다
        if (!orig_getcwd(path, sizeof(path))) return orig_getcwd(buf, size);
        dcwd_to_guest(path);
    }
    errno = saved;
    size_t need = strlen(path) + 1;
    if (size && size < need) {
        errno = ERANGE;
        return NULL;
    }
    if (!buf) buf = malloc(size ? size : need);
    return buf ? memcpy(buf, path, need) : NULL;
}

// glibc 의 이 둘은 안쪽의 getcwd 를 불러 훅을 지나지 않는다
char *getwd(char *buf) {
    char path[PATH_MAX];
    if (!buf) {
        errno = EINVAL;
        return NULL;
    }
    if (!getcwd(path, sizeof(path))) return NULL;
    return strcpy(buf, path);
}

char *__getwd_chk(char *buf, size_t buflen) {
    extern void __chk_fail(void) __attribute__((__noreturn__));
    char path[PATH_MAX];
    if (!getcwd(path, sizeof(path))) return NULL;
    if (strlen(path) >= buflen) __chk_fail();
    return strcpy(buf, path);
}

char *get_current_dir_name(void) {
    struct stat dot, named;
    const char *pwd = getenv("PWD");
    if (pwd && pwd[0] && stat(".", &dot) == 0 && stat(pwd, &named) == 0 && dot.st_dev == named.st_dev && dot.st_ino == named.st_ino)
        return strdup(pwd);
    return getcwd(NULL, 0);
}

#endif /* !DDNATV_HOST_TEST */
