// getcwd-test.sh 가 훅 아래에서 돌리는 프로그램. 현재 폴더를 묻는 길마다 바라는 답과 견준다.
//   getcwd-test <바라는 답> [메모리]
//   getcwd-test 커널         커널의 답의 첫머리 (훅 없이 돌린다)
//   CWD_FD=<fd> 를 주면 먼저 그 fd 의 폴더로 들어간다 (다른 이름 공간에서 연 폴더)
//   getcwd-test PWD          프로그램이 받은 PWD 를 적는다 (main 의 envp 와 getenv 가 같아야 한다)
// -DBUN 으로 빌드하면 Bun 실행 파일 흉내 (rawsys-test.c 의 노트와 같다)
#define _GNU_SOURCE
#include <errno.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/syscall.h>
#include <unistd.h>

#ifdef BUN
__asm__(".section .note.bun, \"a\", %note\n.balign 4\n.long 4, 4, 1\n.asciz \"Bun\"\n.long 0\n.previous\n");
#endif
char *getwd(char *buf);

static int bad = 0;
static void same(const char *what, const char *got, const char *want) {
    if (got && strcmp(got, want) == 0) return;
    printf("%s: 받은 답 '%s', 바라는 답 '%s'\n", what, got ? got : strerrorname_np(errno), want);
    bad = 1;
}

int main(int argc, char **argv, char **envp) {
    if (argc < 2) return 2;
    if (!strcmp(argv[1], "PWD")) {
        const char *pwd = getenv("PWD"), *given = NULL;
        for (int i = 0; envp[i]; i++) if (!strncmp(envp[i], "PWD=", 4)) given = envp[i] + 4;
        printf("%s%s\n", pwd ? pwd : "없음", (!pwd && !given) || (pwd && given && !strcmp(pwd, given)) ? "" : " (envp 와 다름)");
        return 0;
    }
    const char *want = argv[1];
    size_t need = strlen(want) + 1;
    char buf[PATH_MAX], *p;
    if (getenv("CWD_FD") && fchdir(atoi(getenv("CWD_FD"))) != 0) { perror("fchdir"); return 2; }
    if (!strcmp(argv[1], "커널")) {
        char raw[PATH_MAX] = "";
        syscall(SYS_getcwd, raw, sizeof(raw));
        printf("%.13s\n", raw);
        return 0;
    }
    if (argc > 2) { // 되풀이해도 메모리가 늘지 않는다
        for (int i = 0; i < 200000; i++) { free(getcwd(NULL, 0)); free(get_current_dir_name()); }
        FILE *f = fopen("/proc/self/statm", "r"); long pages = 0;
        if (!f || fscanf(f, "%*d %ld", &pages) != 1) return 2;
        if (pages * sysconf(_SC_PAGESIZE) > 16 << 20) { printf("메모리 %ld쪽\n", pages); return 1; }
        return 0;
    }
    same("getcwd(buf)", getcwd(buf, sizeof(buf)), want);
    same("getcwd(NULL, 0)", p = getcwd(NULL, 0), want); free(p);
    same("getcwd(NULL, 4096)", p = getcwd(NULL, 4096), want); free(p);
    memset(buf, 'x', sizeof(buf));
    same("꼭 맞는 크기", getcwd(buf, need), want);
    if (buf[need] != 'x') { printf("꼭 맞는 크기: 넘겨 씀\n"); bad = 1; }
    errno = 0; p = getcwd(buf, need - 1);
    if (p || errno != ERANGE) { printf("한 글자 모자란 크기: %s\n", p ? p : strerrorname_np(errno)); bad = 1; }
    errno = 0; p = getcwd(buf, 0);
    if (p || errno != EINVAL) { printf("크기 0: %s\n", p ? p : strerrorname_np(errno)); bad = 1; }
#ifdef BUN
    unsetenv("PWD"); // 훅이 채운 PWD 를 이 함수는 그대로 믿는다 (셸에서 켠 것과 같다)
#endif
    same("get_current_dir_name", p = get_current_dir_name(), want); free(p);
    same("getwd", getwd(buf), want);
#ifndef BUN
    same("realpath(.)", realpath(".", buf), want);
    ssize_t n = readlink("/proc/self/cwd", buf, sizeof(buf) - 1);
    if (n > 0) buf[n] = '\0';
    same("/proc/self/cwd", n > 0 ? buf : NULL, want);
#endif
    // 우분투 밖이고 바인드도 아닌 폴더(NO_CHDIR)는 훅이 그 이름을 게스트 경로로 읽어, 전부터 되돌아갈 수 없다
    if (!getenv("NO_CHDIR") && getcwd(buf, sizeof(buf)) && chdir(buf) != 0) { printf("그 답으로 chdir: %s\n", strerrorname_np(errno)); bad = 1; }
    if (!bad) puts("ok");
    return bad;
}
