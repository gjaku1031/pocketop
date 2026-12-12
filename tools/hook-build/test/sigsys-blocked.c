// rawtrap-test.sh 가 정적으로 빌드하는 런처 (#308): SIGSYS 를 막은 채 다음 프로그램을 exec 하는 부모 흉내.
// 시그널 마스크는 exec 를 넘어 물려간다. 이 런처는 정적이라 훅이 실리지 않아, 훅의 sigprocmask 래퍼가 SIGSYS 를
// 빼 주지 않는다. 덫이 걸린 프로세스가 SIGSYS 를 풀지 않으면 첫 덫에서 커널이 "Bad system call" 로 죽인다.
// 쓰기: sigsys-blocked <프로그램> [인자…]   (프로그램은 호스트 경로: 훅 없이 그대로 exec 한다)
#include <signal.h>
#include <stdio.h>
#include <unistd.h>

int main(int argc, char **argv) {
    sigset_t sys, now;
    if (argc < 2) return 2;
    sigemptyset(&sys);
    sigaddset(&sys, SIGSYS);
    if (sigprocmask(SIG_BLOCK, &sys, NULL) || sigprocmask(SIG_BLOCK, NULL, &now) || !sigismember(&now, SIGSYS)) {
        perror("sigsys-blocked: SIGSYS 를 막지 못함");
        return 1;
    }
    execv(argv[1], argv + 1);
    perror("sigsys-blocked: exec");
    return 127;
}
