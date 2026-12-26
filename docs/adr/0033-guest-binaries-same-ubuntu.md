# 0033. 게스트 바이너리는 게스트와 같은 우분투 판의 gcc 로 빌드한다

- 상태: 채택 (2026-12-12)

훅(`libddnatv-hook.so`)과 `libpocketopgpu.so` 는 우분투 26.04 의 gcc 로 빌드한다 (`tools/guest-bin/build.sh`). 같은 판이면 arm64 에서 빌드하든 x64 에서 교차 컴파일하든 **바이트까지 같다**. 다른 판의 gcc 를 쓰면 달라진다.

- 우분투는 옛 패키지를 지운다. 환경을 다시 만들면 gcc 판이 오를 수 있다. 빌드 끝 줄의 gcc 판이 바뀌었으면 실기로 확인한 뒤 쓴다.
- 훅의 동작 시험은 진짜 arm64 커널에서 한다 (`qemu-system-aarch64` 도 된다). 시험이 안드로이드의 앱 필터를 seccomp 로 흉내 내는데(`tools/hook-build/test/android-filter.c`) qemu-user 는 seccomp 를 지원하지 않는다.
