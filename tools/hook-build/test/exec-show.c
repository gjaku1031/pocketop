// 프로그램을 띄우는 함수마다 인자·환경·오류 값이 그대로 가는지 (pocketop/signal-room.c, exec-signal-test.sh 가 훅 아래와 훅 없이 돌려 견준다).
// usage: exec-show show …            받은 인자와 환경을 한 줄씩 찍는다. 긴 것은 길이와 합으로
//        exec-show <함수> <꼴> <파일>   그 함수로 파일을 띄운다. 꼴: few | many(인자 5000개와 100 KB 하나) | env(변수 3000개와 100 KB 하나) | none(argv 가 빔)
//                                    실패하면 "오류 <errno 의 이름>" 을 찍는다
#define _GNU_SOURCE
#include <errno.h>
#include <spawn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/wait.h>
#include <unistd.h>

extern char **environ;

static void line(const char *name, const char *text) {
    size_t n = strlen(text);
    unsigned long sum = 5381;
    for (size_t i = 0; i < n; i++) sum = sum * 33 + (unsigned char)text[i];
    if (n < 300) printf("%s %s\n", name, text);
    else printf("%s %.20s… 길이 %zu 합 %lx\n", name, text, n, sum);
}

static char *big(char *text, size_t n, const char *head) {
    size_t used = strlen(head);
    memcpy(text, head, used);
    for (size_t i = used; i < n - 1; i++) text[i] = (char)('a' + i % 26);
    text[n - 1] = '\0';
    return text;
}

int main(int argc, char **argv) {
    if (argc == 0 || (argc > 1 && !strcmp(argv[1], "show"))) {
        for (int i = 0; i < argc; i++) line("인자", argv[i]);
        for (char **e = environ; *e; e++) line("환경", *e);
        return 7;
    }
    if (argc < 4) return 2;
    static char huge[100001], names[5000][24], *args[5010], *vars[3100];
    const char *how = argv[1], *shape = argv[2], *file = argv[3];
    int n = 0, m = 0;
    if (strcmp(shape, "none")) {
        args[n++] = "이름";
        args[n++] = "show";
        args[n++] = "빈 칸과 \"따옴표\"";
        args[n++] = "";
    }
    if (!strcmp(shape, "many")) {
        for (int i = 0; i < 5000; i++) {
            snprintf(names[i], sizeof(names[i]), "인자%d", i);
            args[n++] = names[i];
        }
        args[n++] = big(huge, sizeof(huge), "");
    }
    for (char **e = environ; *e && m < 50; e++) vars[m++] = *e;
    vars[m++] = "MINE=1";
    vars[m++] = "이상한 줄";
    if (!strcmp(shape, "env")) {
        for (int i = 0; i < 3000; i++) {
            snprintf(names[i], sizeof(names[i]), "V%d=%d", i, i * 7);
            vars[m++] = names[i];
        }
        vars[m++] = big(huge, sizeof(huge), "HUGE=");
    }
    setvbuf(stdout, NULL, _IONBF, 0);
    pid_t pid = 0;
    int err = 0;
    if (!strcmp(how, "execv") || !strcmp(how, "execvp") || !strcmp(how, "execl") || !strcmp(how, "execlp")) environ = vars;
    if (!strcmp(how, "execve")) execve(file, args, vars);
    else if (!strcmp(how, "execv")) execv(file, args);
    else if (!strcmp(how, "execvp")) execvp(file, args);
    else if (!strcmp(how, "execvpe")) execvpe(file, args, vars);
    else if (!strcmp(how, "execl")) execl(file, args[0], args[1], args[2], args[3], (char *)NULL);
    else if (!strcmp(how, "execlp")) execlp(file, args[0], args[1], args[2], args[3], (char *)NULL);
    else if (!strcmp(how, "execle")) execle(file, args[0], args[1], args[2], args[3], (char *)NULL, vars);
    else if (!strcmp(how, "vfork")) {
        pid = vfork();
        if (pid == 0) {
            execve(file, args, vars);
            _exit(errno);
        }
    } else {
        err = !strcmp(how, "spawnp") ? posix_spawnp(&pid, file, NULL, NULL, args, vars) : posix_spawn(&pid, file, NULL, NULL, args, vars);
        if (err) pid = 0;
        errno = err;
    }
    err = errno;
    if (pid > 0) {
        int status = 0;
        waitpid(pid, &status, 0);
        printf("끝 %d\n", WIFEXITED(status) ? WEXITSTATUS(status) : -WTERMSIG(status));
        return 0;
    }
    printf("오류 %s\n", strerrorname_np(err));
    return 0;
}
