# 0003. 우분투는 Termux·proot 없이 앱 안에서 직접 실행한다

- 상태: 채택 (2026-11-27). rootfs 의 바탕은 [0024](0024-official-base-patched-on-phone.md)

## 배경
다른 앱을 따로 깔지 않고, 반응이 빨라야 한다. proot 는 ptrace 로 시스템 콜마다 멈춰 느리다.

## 결정
DroidDeck 의 방식을 쓴다. 게스트 glibc 의 `ld.so` 를 직접 실행하고(`--library-path`, `--argv0`), `LD_PRELOAD` 로 넣은 `libddnatv-hook.so` 가 경로·exec·막힌 시스템 콜을 처리한다. 루트는 앱 데이터의 `files/linuxfs` 다.

## 결과
- `targetSdk 28` 을 올릴 수 없다. 29 부터는 앱 데이터의 파일을 실행하지 못한다. 그래서 Play 스토어에도 올릴 수 없다.
- seccomp·SELinux 를 지나려면 `ld.so`·`libc` 를 패치해야 한다 ([0004](0004-glibc-patch-on-apt.md)).
- 앱은 VPN 을 요구하지 않는다. tailnet 에 붙고 싶으면 공식 Tailscale 앱을 쓴다.
