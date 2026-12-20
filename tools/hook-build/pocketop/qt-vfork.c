// Pocketop: 상류에 없는 Pocketop 의 고침 (F-111). Qt 프로그램이 자식의 끝을 모르는 것을 막는다 (처음에는 옛 커널에서만, 12-20 부터 모든 커널).
// 목록: docs/UPSTREAM.md U-06 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고, patches/pocketop-122-qt-vfork.patch 가 넣는 줄을 단다.
//
// 왜: Qt 6 의 QProcess::startDetached 는 vfork 한 자식 안에서 다시 자식을 띄운다. waitid(P_PIDFD) 가 안 되면(커널 5.4 전, 그리고 아래) 그 안에서
//   SIGCHLD 처리기를 pthread_once 로 단다 (forkfd.c). vfork 한 자식은 메모리를 부모와 나눠 쓰고 처리기 표는 따로 가지므로, "달았다"는
//   표시는 부모에 남고 처리기는 자식에만 달린다. 그 뒤로 부모의 QProcess 는 자식의 끝을 모른다: waitForFinished 는 30초를 다 쓰고
//   finished 는 오지 않는다. KDE 프로그램은 KIO 워커를 startDetached 로 띄우므로 파일을 다루면 걸린다.
// 어떻게: Qt 는 프로세스에 __interceptor_vfork 가 있으면(ASan 이 실린 것으로 보고) vfork 대신 fork 를 쓴다 (qprocess_unix.cpp 의
//   globalUsingVfork). 그러면 표시도 자식에만 남는다. 훅이 그 이름을 낸다.
// 새 커널에서도 낸다: 상류 훅(DroidDeck#3594)이 syscall() 로 부른 waitid(P_PIDFD)·clone(CLONE_PIDFD) 를 커널과 상관없이 EINVAL 로 답한다.
//   Qt 의 detect_clone_pidfd_support 는 syscall() 로 묻으므로 Qt 는 어느 커널에서나 pidfd 없이 SIGCHLD 로 간다 (12-20 까지는 커널에 물어
//   P_PIDFD 를 알면 이름을 숨겼다). 상류가 이 답을 거두면 커널에 묻는 판단을 되살린다.
// Qt 가 처리기를 vfork 앞에서 달게 되면 이 파일과 패치를 지운다 (6.10.2 와 2026-12 의 dev 는 그대로다). 시험은 test/qt-vfork-test.sh.

#if !defined(DDNATV_HOST_TEST) && defined(__aarch64__)
// 부를 일은 없지만(Qt 는 주소만 본다) 부르면 vfork 자리에 맞는 일을 한다
__attribute__((visibility("default"))) pid_t __interceptor_vfork(void) { return fork(); }
#endif
