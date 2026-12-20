// Pocketop: 상류에 없는 Pocketop 의 고침. systemd-sysusers 를 부르면 게스트의 /usr/local/lib/pocketop/sysusers 를 대신 띄운다.
// 목록: docs/UPSTREAM.md U-10 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고, patches/pocketop-167-sysusers.patch 가 부르는 줄을 단다.
//
// 왜: 상류는 systemd-sysusers 의 실행을 가로채 아무것도 하지 않고 0 으로 끝낸다 (안드로이드의 앱에서 말썽이라서). 그런데 dbus 같은 패키지는
//   설치하며 이것으로 만든 계정을 바로 쓴다. 데스크탑 팩이 계정을 들고 오는 우분투에서는 드러나지 않고, 터미널만 쓰는 우분투에서는
//   ghostty(→ dbus)를 까는 확장이 실패하고 dpkg 가 반쯤 깔린 채 남는다.
// 대신 띄울 것이나 파이썬이 없으면 (우분투를 처음 만드는 동안) 상류처럼 아무것도 하지 않는다.
// 시험은 test/sysusers-test.sh.

#define DSYSUSERS "/usr/local/lib/pocketop/sysusers"

// 띄우려는 게스트 경로 → 대신 띄울 게스트 경로. 상관없는 프로그램이면 그대로
static const char *dsysusers_path(const char *path) {
    const char *base = path ? strrchr(path, '/') : NULL;
    if (strcmp(base ? base + 1 : path ? path : "", "systemd-sysusers") != 0) return path;
    char buf[PATH_MAX];
    const char *at = rewrite_path(DSYSUSERS, buf, sizeof(buf));
    if (syscall(SYS_faccessat, AT_FDCWD, at, X_OK) != 0) return path;
    at = rewrite_path("/usr/bin/python3", buf, sizeof(buf));
    return syscall(SYS_faccessat, AT_FDCWD, at, X_OK) == 0 ? DSYSUSERS : path;
}
