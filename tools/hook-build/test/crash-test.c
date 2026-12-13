// crash-test.sh 의 프로그램: 인자대로 죽는다
#include <pthread.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/wait.h>
#include <unistd.h>

__attribute__((noinline)) static void fall(void) { *(volatile int *)(void *)16 = 1; }
static void *renderer(void *arg) {
    (void)arg;
    prctl(PR_SET_NAME, "renderer");
    fall();
    return NULL;
}

int main(int argc, char **argv) {
    const char *how = argc > 1 ? argv[1] : "";
    if (!strcmp(how, "null")) fall();
    if (!strcmp(how, "abort")) abort();
    if (!strcmp(how, "wait")) { puts("ready"); fflush(stdout); for (;;) pause(); }
    if (!strcmp(how, "thread")) { pthread_t t; pthread_create(&t, NULL, renderer, NULL); pthread_join(t, NULL); }
    // 터미널이 띄운 프로그램: 물려받은 것이 없어야 한다
    if (!strcmp(how, "child")) {
        pid_t p = fork();
        if (p == 0) { execl(argv[2], "other", "null", (char *)NULL); _exit(9); }
        int st = 0;
        waitpid(p, &st, 0);
        return WIFSIGNALED(st) && WTERMSIG(st) == SIGSEGV ? 0 : 1;
    }
    return 0;
}
