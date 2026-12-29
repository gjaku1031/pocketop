# 0004. libc6 업데이트는 dpkg-divert 와 apt 훅으로 다시 패치하고, 실패하면 고정한다

- 상태: 채택 (2026-11-27)

## 배경
`apt upgrade` 가 libc6 를 덮으면 seccomp·termios 패치가 사라진다. 그러면 설치 스크립트가 "Bad system call" 로 죽고 dpkg 가 반쯤 설치된 채 남는다.

## 결정
- `libc.so.6`·`ld-linux-aarch64.so.1` 을 `dpkg-divert --no-rename --divert X.distrib` 로 돌린다.
- `/etc/apt/apt.conf.d/60pocketop-glibc` 의 `DPkg::Post-Invoke` 가 `pocketop-glibc-patch`(perl-base 만으로 돈다)를 불러 `.distrib` 를 패치하고 진짜 경로에 둔다. 앱도 켤 때 `GlibcPatch.ensure` 로 확인한다.
- 패치 뒤 남은 위험 지점(막힌 시스템 콜을 직접 부르는 곳)을 검사한다. 남아 있으면 진짜 경로는 그대로 두고, libc6 계열을 지금 판에 고정하고, 로그인할 때 경고한다. 다시 성공하면 고정을 푼다.
- ld.so 와 libc 는 한 짝으로 다룬다 (2026-12-20). 판이 다른 둘을 함께 두면 모든 프로그램이 죽는다 (ld.so 2.43 + libc 2.42 에서 Bus error, 반대는 stack smashing). 그때는 게스트 안의 스크립트도 돌지 못한다.
  - 둘 다 깨끗하고 판 글자("… stable release version …")가 같을 때만 둘 다 바꿔 넣는다. 하나라도 안 되면 둘 다 지금 것을 둔다. 예전에는 파일마다 따로 정해 새 ld.so 와 옛 libc 를 깔 수 있었다.
  - 바꿔 넣기는 둘 다 `*.pocketop-pair` 에 써서 디스크에 내린 뒤 표시 `/var/lib/pocketop/glibc-swap` 을 두고 차례로 이름을 바꾼다. 그 사이에 끊기면 다음에 표시를 보고 남은 것을 마저 바꾼다.
    게스트가 뜨지 않는 상태에서도 고칠 수 있게 앱(`GlibcPatch.check`)이 게스트 밖에서 같은 일을 한다. 판이 섞인 짝이 이미 깔려 있으면 깨끗한 원본(`*.distrib`) 짝으로 바로잡는다.
  - 마저 바꾼 뒤의 짝도 판이 같을 때만 옮기고, 아니면 버린 뒤 원본 짝으로 다시 맞춘다.
  - 앱과 게스트는 `/var/lib/pocketop/glibc-swap.lock` 의 fcntl 잠금을 함께 잡는다. 게스트는 기다리고, 앱(`:wayland` 프로세스도)은 잠깐(1초) 기다린 뒤 이번에는 건너뛴다. 메인 스레드에서 불렸으면 기다림과 확인을 뒷 스레드에 넘긴다(화면이 멈추지 않게).
  - 게스트 패처는 무엇이 실패해도 apt 를 실패로 만들지 않는다(알리고 끝 코드 0, 로그인 경고는 남기되 고정은 걸지 않는다). 진짜 경로는 짝이 맞는 채로 남거나, 표시가 남아 다음에 마저 한다. 고정을 풀 때는 고정 파일을 표시보다 먼저 지운다.

## 결과
apt 를 평소처럼 쓴다. 새 glibc 가 패치 규칙을 벗어나면 업그레이드가 멈추고 경고가 뜬다. 그때는 사람이 규칙을 고친다.

## 상류 방식과 견준 것 (2026-12-20)
상류 DroidDeck 은 [#4030](https://gitlab.com/droiddeck/DroidDeck/-/merge_requests/4030)·#4034 에서 다른 길을 만들었다. 훅이 exec 마다 ld.so·libc 의 식별값(dev·ino·크기·mtime)을 `/etc/droiddeck/loader-patched` 와 견주고, 바뀌었으면 그 자리에서 다시 패치한다.
우리는 이것을 꺼 둔다(`tools/hook-build/patches/pocketop-glibc-repatch-off.patch`). 우분투 26.04 base 에서 libc6 를 apt 로 올리며 잰 것이다 (상류의 앱 필터 흉내 아래):
- 보통 때는 차이가 없다. 두 패처가 만든 ld.so·libc 는 2.43-2ubuntu2.3·2.8 모두 바이트까지 같고, 두 길 다 올리기가 끝난다.
- 규칙이 새 glibc 의 한 자리를 못 알아볼 때 갈린다. 상류에는 남은 자리 확인이 없다. 같은 뜻의 다른 명령어 하나로 그 경우를 흉내 냈다.
  - ld.so 를 놓치면 설치 스크립트가 죽고 dpkg 가 되돌려, libc6 가 반쯤 깔린 채 apt 가 계속 실패한다.
  - libc 의 스레드 시작 자리를 놓치면 apt 는 성공으로 끝나는데, 그 뒤 스레드를 만드는 모든 프로그램이 SIGSYS 로 죽는다. 경고는 없다.
  - 우리 길은 두 경우 모두 지금 짝을 지키고 libc6 를 고정한다.
- 상류가 나은 자리는 하나다. 같은 dpkg 실행 안에서 새 glibc 의 심볼이 필요한 설치 스크립트도 새 패치본으로 돈다. 우리 길은 그 동안 옛 libc 로 돌므로, 판이 크게 오를 때(릴리스 업그레이드)만 문제가 된다.

다시 볼 조건: 상류가 남은 자리 확인이나 실패 알림을 더할 때, 상류가 그 코드를 바꿔 끄는 패치가 얹히지 않을 때, 우리 게스트를 릴리스 업그레이드로 올리는 길을 만들 때.

## 시험
- `tools/rootfs/glibc-pair-test.sh`: 가짜 ELF 로 짝 규칙·끊긴 바꿔 넣기·섞인 짝 (아무 기계, 1초)
- `tools/rootfs/glibc-apt-test.sh <훅>`: 진짜 apt 로 libc6 를 올리고, 규칙이 못 고치는 가짜 판과 판이 다른 짝을 본다 (aarch64 30초쯤, x86_64 는 arm64 가상 머신에서 몇 분. CI 는 느린 층의 guest-bin job)
- `GlibcPatchTest`: 앱이 게스트 밖에서 하는 마무리와 바로잡기
