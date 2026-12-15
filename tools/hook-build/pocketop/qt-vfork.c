// Pocketop: 상류에 없는 Pocketop 의 고침 (pocketop#122, F-111). 옛 커널에서 Qt 프로그램이 자식의 끝을 모르는 것을 막는다.
// build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고, patches/pocketop-122-qt-vfork.patch 가 넣는 줄을 단다.
//
// 왜: Qt 6 의 QProcess::startDetached 는 vfork 한 자식 안에서 다시 자식을 띄운다. 커널이 waitid(P_PIDFD) 를 모르면(5.4 전) 그 안에서
//   SIGCHLD 처리기를 pthread_once 로 단다 (forkfd.c). vfork 한 자식은 메모리를 부모와 나눠 쓰고 처리기 표는 따로 가지므로, "달았다"는
//   표시는 부모에 남고 처리기는 자식에만 달린다. 그 뒤로 부모의 QProcess 는 자식의 끝을 모른다: waitForFinished 는 30초를 다 쓰고
//   finished 는 오지 않는다. KDE 프로그램은 KIO 워커를 startDetached 로 띄우므로 파일을 다루면 걸린다.
// 어떻게: Qt 는 프로세스에 __interceptor_vfork 가 있으면(ASan 이 실린 것으로 보고) vfork 대신 fork 를 쓴다 (qprocess_unix.cpp 의
//   globalUsingVfork). 그러면 표시도 자식에만 남는다. 그 이름을 ifunc 으로 내고, 커널이 P_PIDFD 를 알면 주소를 NULL 로 답해 없는 것처럼 보인다.
// 새 커널에서도 늘 내지 않는 까닭: Qt 가 pidfd 로 잘 되는 길을 버리고 SIGCHLD 로 돌아간다.
// Qt 가 처리기를 vfork 앞에서 달게 되면 이 파일과 패치를 지운다 (6.10.2 와 2026-12 의 dev 는 그대로다). 시험은 test/qt-vfork-test.sh.

#if !defined(DDNATV_HOST_TEST) && defined(__aarch64__)
// 부를 일은 없지만(Qt 는 주소만 본다) 부르면 vfork 자리에 맞는 일을 한다
static pid_t dqt_vfork(void) { return fork(); }

// ifunc 을 고르는 함수는 훅의 재배치가 끝나기 전에 불릴 수 있다: libc 도 전역 변수도 쓰지 않는다
__attribute__((no_stack_protector)) static pid_t (*dqt_pick(void))(void) {
    register long nr __asm__("x8") = 95; // waitid
    register long x0 __asm__("x0") = 3;  // P_PIDFD
    register long x1 __asm__("x1") = INT_MAX;
    register long x2 __asm__("x2") = 0;
    register long x3 __asm__("x3") = WEXITED | WNOHANG;
    register long x4 __asm__("x4") = 0;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(nr), "r"(x1), "r"(x2), "r"(x3), "r"(x4) : "memory", "cc");
    return x0 == -EBADF ? NULL : dqt_vfork; // Qt 의 detect_clone_pidfd_support 와 같은 물음, 같은 판단
}

__attribute__((ifunc("dqt_pick"), visibility("default"))) pid_t __interceptor_vfork(void);
#endif
