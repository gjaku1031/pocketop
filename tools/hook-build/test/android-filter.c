// rawsys-test.sh 들이 정적으로 빌드해 게스트를 그 아래에서 띄우는 프로그램: 안드로이드 앱 seccomp 필터 흉내.
// 폰의 게스트는 앱 필터를 이미 단 채로 돈다: 필터에 없는 새 시스템 콜(번호 424 이상: clone3·openat2·faccessat2 …)은
// SECCOMP_RET_TRAP(data 0)이고, 훅의 SIGSYS 처리기가 -ENOSYS 로 답한다. 훅이 직접 부른 호출을 받아 래퍼로 넘길 때
// (pocketop/rawsys.c) 그 래퍼가 다시 부른 호출이 이 덫에 걸려도 되는지 본다.
// seccomp(277)도 막는다 (예전 덫 방식이 prctl() 로 다는 길을 보던 것. 다른 시험이 이 필터에 기대어 그대로 둔다).
// clone3(435)는 둔다: 폰의 게스트 glibc 는 그 호출 자리가 패치돼 있지만(ADR-0004), 시험이 쓰는 이 기계의 glibc 는
// pthread_create 가 시그널을 모두 막은 채 clone3 를 불러, 덫에 걸리면 커널이 프로세스를 죽인다.
// 쓰기: android-filter <프로그램> [인자…]
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <stddef.h>
#include <stdio.h>
#include <sys/prctl.h>
#include <unistd.h>

#ifdef NO_LINK
#define SHIFT 1
#else
#define SHIFT 0
#endif

int main(int argc, char **argv) {
    struct sock_filter f[] = {
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch)),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, AUDIT_ARCH_AARCH64, 0, 4 + SHIFT),
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr)),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 435, 2, 0),
        BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, 424, 2 + SHIFT, 0),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 277, 1 + SHIFT, 0),
#ifdef NO_LINK // 폰의 SELinux 는 앱이 하드 링크를 만들지 못하게 한다(EACCES). 그만큼 TRAP 이 한 칸 밀린다 (SHIFT)
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 37, 2, 0),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ERRNO | 13),
#else
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP),
#endif
    };
    struct sock_fprog prog = { .len = sizeof(f) / sizeof(f[0]), .filter = f };
    if (argc < 2) return 2;
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) || prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &prog)) {
        perror("android-filter");
        return 1;
    }
    execv(argv[1], argv + 1);
    perror("android-filter: exec");
    return 127;
}
