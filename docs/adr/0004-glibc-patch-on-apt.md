# 0004. libc6 업데이트는 dpkg-divert 와 apt 훅으로 다시 패치하고, 실패하면 고정한다

- 상태: 채택 (2026-11-27)

## 배경
`apt upgrade` 가 libc6 를 덮으면 seccomp·termios 패치가 사라진다. 그러면 설치 스크립트가 "Bad system call" 로 죽고 dpkg 가 반쯤 설치된 채 남는다.

## 결정
- `libc.so.6`·`ld-linux-aarch64.so.1` 을 `dpkg-divert --no-rename --divert X.distrib` 로 돌린다.
- `/etc/apt/apt.conf.d/60pocketop-glibc` 의 `DPkg::Post-Invoke` 가 `pocketop-glibc-patch`(perl-base 만으로 돈다)를 불러 `.distrib` 를 패치하고 진짜 경로에 둔다. 앱도 켤 때 `GlibcPatch.ensure` 로 확인한다.
- 패치 뒤 남은 위험 지점(막힌 시스템 콜을 직접 부르는 곳)을 검사한다. 남아 있으면 진짜 경로는 그대로 두고, libc6 계열을 지금 판에 고정하고, 로그인할 때 경고한다. 다시 성공하면 고정을 푼다.

## 결과
apt 를 평소처럼 쓴다. 새 glibc 가 패치 규칙을 벗어나면 업그레이드가 멈추고 경고가 뜬다. 그때는 사람이 규칙을 고친다.
