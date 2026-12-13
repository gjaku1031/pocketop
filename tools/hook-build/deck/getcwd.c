// Deck: 상류에 없는 Pocketop 의 고침 (pocketop#168, F-168). 현재 폴더를 폰의 긴 경로가 아니라 게스트 경로로 답한다.
// build-hook.sh 가 상류 사본의 hook/deck/ 에 넣고, patches/deck-168-getcwd.patch 가 부르는 줄을 단다.
//
// 왜: 커널의 답은 폰의 진짜 경로(…/files/linuxfs/home/ubuntu)다. 상류는 realpath 와 /proc/self/cwd 의 답에서는 앞부분을 떼면서
//   getcwd 에서는 바인드한 폴더만 바꾼다. 그래서 PWD 를 물려받지 못한 셸(Konsole)의 프롬프트가 `~` 대신 긴 경로다.
// Bun 실행 파일(Claude Code)에는 지금까지의 긴 경로를 준다:
//   - 이 폴더 이름으로 지난 대화를 찾는다 (~/.claude/projects/<경로>). 답이 바뀌면 `claude --resume` 의 목록이 빈다. 진짜 Claude Code 로 확인했다.
//   - 파일의 진짜 경로를 /proc/self/fd 로 알아내는데 훅이 그 답을 일부러 긴 경로로 둔다 (paths.c 의 is_proc_fd_link). 둘이 같아야 한다.
// 훅을 지나지 않는 svc 로 부른 getcwd 는 그대로 긴 경로다. 정적 Go 프로그램은 gosys.c 가 따로 바꾼다.
// 상류가 같은 일을 하게 되면 이 파일과 패치를 지운다. 시험은 test/getcwd-test.sh.

#ifndef DDNATV_HOST_TEST

static int g_main_is_bun = 0; // rawtrap.c 가 시작할 때 채운다

// path 는 PATH_MAX 크기의 버퍼
static void dcwd_to_guest(char *path) {
    size_t len = guest_path_of_mount_source(path, strlen(path), PATH_MAX, NULL);
    size_t root = g_ddnatv_root_len;
    if (g_main_is_bun || !root || len < root || memcmp(path, g_ddnatv_root, root) != 0) return;
    if (path[root] == '/') memmove(path, path + root, len - root + 1);
    else if (path[root] == '\0') strcpy(path, "/");
}

// getcwd() 의 본체. 크기는 게스트 경로로 따진다: 커널에 줄 버퍼를 따로 두어, 게스트 경로만 들어가는 크기여도 된다
static char *dcwd_get(char *buf, size_t size, char *(*orig_getcwd)(char *, size_t)) {
    char path[PATH_MAX];
    if (!orig_getcwd) return NULL;
    // 폴더가 지워졌거나 PATH_MAX 보다 깊으면 glibc 가 답하게 둔다
    if ((buf && size == 0) || !orig_getcwd(path, sizeof(path))) return orig_getcwd(buf, size);
    init_ddnatv_hook();
    dcwd_to_guest(path);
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
