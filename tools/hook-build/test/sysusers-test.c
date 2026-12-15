// pocketop/sysusers.c 의 시험 프로그램 (sysusers-test.sh). 이름이 sysusers 면 대신 띄워진 쪽이고, 아니면 systemd-sysusers 를 띄운다
#include <spawn.h>
#include <stdio.h>
#include <string.h>
#include <sys/wait.h>
#include <unistd.h>

extern char **environ;

int main(int argc, char **argv) {
    const char *base = strrchr(argv[0], '/');
    if (strcmp(base ? base + 1 : argv[0], "systemd-sysusers") == 0) {   // argv[0] 은 부른 쪽이 준 그대로다
        printf("ran %d %s\n", argc, argc > 1 ? argv[1] : "");
        return 7;
    }
    char *args[] = {"systemd-sysusers", "dbus.conf", NULL};
    pid_t pid;
    int st = 0;
    if (strcmp(argv[1], "spawn") == 0) {
        if (posix_spawn(&pid, "/usr/bin/systemd-sysusers", NULL, NULL, args, environ) != 0) return 99;
    } else if ((pid = fork()) == 0) {
        execve("/usr/bin/systemd-sysusers", args, environ);
        _exit(98);
    }
    waitpid(pid, &st, 0);
    return WIFEXITED(st) ? WEXITSTATUS(st) : 97;
}
