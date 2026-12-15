#!/bin/bash
# 훅이 긴 유닉스 소켓 이름을 짧은 이름과 똑같이 다루는지 시험 (pocketop/long-sock.c, patches/pocketop-165-long-sock.patch, pocketop#165).
# 임시 rootfs(이 기계의 ld.so·libc 사본 + 훅 + 시험 프로그램)를 앱이 게스트를 띄우는 방식대로 돌린다 (readlink-test.sh 와 같다).
# rootfs 의 경로는 폰의 것과 같은 길이(55자)로 만든다: 이름이 길어지는 자리가 폰과 같다.
# usage: tools/hook-build/test/long-sock-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }

held=(); mnt=; pid=   # pid 는 held 가 채운다 (printf -v)
t=$(mktemp -d)
cleanup() { local p; for p in "${held[@]}"; do kill -KILL "$p" 2>/dev/null || true; done; rm -rf "$t" ${mnt:+"$mnt"}; }
trap cleanup EXIT
pad=$t/; while [ ${#pad} -lt 50 ]; do pad+=p; done
root=$pad/root; lib=$root/usr/lib/aarch64-linux-gnu
[ ${#root} = 55 ] || { echo "rootfs 경로가 55자가 아니다: ${#root}자 $root" >&2; exit 1; }
mkdir -p "$lib" "$root/usr/bin" "$root/tmp"
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"
cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
cp "$hook" "$root/usr/lib/libddnatv-hook.so"
gcc -O2 -Wall -Wno-stringop-truncation -Wno-format-truncation -o "$root/usr/bin/long-sock-test" "$here/long-sock-test.c"
gcc -O2 -static -o "$t/android-filter" "$here/android-filter.c"

fail=0
before=() # 앞에 붙일 명령
guest() { # guest <인자…>   게스트에서 시험 프로그램을 돌린다
  env -i PATH=/usr/bin:/bin HOME=/root TMPDIR=/tmp DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root/usr/bin/long-sock-test" \
    ${mnt:+DDNATV_BINDS="$mnt:/other"} LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" GLIBC_TUNABLES=glibc.pthread.rseq=0 \
    "${before[@]}" "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 long-sock-test "$root/usr/bin/long-sock-test" "$@" 2>&1
}
check() { # check <이름> <바라는 글> <인자…>
  local out; out=$(guest "${@:3}") || out+=" (종료 $?)"
  if [ "$out" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: 받은 글 '$out', 바라는 글 '$2'"; fail=1; fi
}
race() { # race <이름> <인자…>
  local out; if out=$(guest "${@:2}"); then echo "ok   $1"; [ -z "$out" ] || printf '%s\n' "$out"; else echo "FAIL $1"; printf '%s\n' "$out" | sed 's/^/     | /'; fail=1; fi
}
# held <변수> <바라는 첫 줄> <인자…>   뒤에서 돌리고 첫 줄이 나올 때까지 기다린다. 변수에 pid
held() {
  local log; log=$(mktemp -p "$t")
  guest "${@:3}" > "$log" 2>/dev/null & disown   # 셸이 적는 "Killed" 는 버린다
  for _ in $(seq 100); do [ "$(wc -l < "$log")" -ge 2 ] && break; sleep 0.05; done
  [ "$(head -1 "$log")" = "$2" ] || { echo "FAIL ${*:3}: 첫 줄 '$(head -1 "$log")', 바라는 글 '$2'"; fail=1; }
  printf -v "$1" %s "$(sed -n 2p "$log")"
  held+=("${!1}")
}
clean() { rm -f "$root/tmp/"OSL_* "$root/tmp/".ctx_sock_[0-9a-f]*; }
die() { [ -n "$1" ] || return 0; kill -KILL "$1"; while kill -0 "$1" 2>/dev/null; do sleep 0.02; done; }

long=OSL_PIPE_1000_SingleOfficeIPC_0123456789abcdef0123456789abcdef   # LibreOffice 의 이름 (62자)
name=/tmp/$long

# 같은 차례를 짧은 이름과 긴 이름으로
same() {
  mkdir -p "$root/tmp/d"
  guest same /tmp/d s > "$t/short" || true; guest same /tmp/d "$long" > "$t/long" || true
  rmdir "$root/tmp/d" 2>/dev/null || { echo "FAIL $1: 남은 파일 $(ls -A "$root/tmp/d")"; fail=1; rm -rf "$root/tmp/d"; }
  if [ "$(wc -l < "$t/short")" -gt 50 ] && cmp -s "$t/short" "$t/long"; then echo "ok   $1 ($(wc -l < "$t/short")줄)"
  else echo "FAIL $1 (< 짧은 이름, > 긴 이름)"; diff "$t/short" "$t/long" | sed 's/^/     | /' || true; fail=1; fi
}
same "긴 이름도 짧은 이름과 같은 결과"
mkdir "$t/d"; "$root/usr/bin/long-sock-test" same "$t/d" s > "$t/bare" 2>&1 || true
if cmp -s "$t/bare" "$t/long"; then echo "ok   훅 없이 돌린 것과도 같은 결과"
else echo "FAIL 훅 없이 돌린 것과도 같은 결과 (< 훅 없음, > 훅)"; diff "$t/bare" "$t/long" | sed 's/^/     | /' || true; fail=1; fi
before=("$t/android-filter"); same "안드로이드 앱의 seccomp 필터 아래에서도"; before=()
left=$(find "$root/tmp" -mindepth 1 ! -name .ctx_sock_lock)
if [ -z "$left" ]; then echo "ok   끝나면 /tmp 에 남는 것이 없다"; else echo "FAIL /tmp 에 남은 것: $left"; fail=1; fi

# LibreOffice 의 차례
held pid opened office "$name" hold
check "떠 있으면 그것에 붙는다" running office "$name"
die "$pid"
check "강제로 죽은 뒤 다시 열린다" opened office "$name"
clean

# 옛 훅(v0.4.0 까지)과 Go 프로그램(gosys.c)은 해시한 이름에 바로 묶는다
held pid ok alias "$name" listen
check "해시한 이름에 사는 서버에 붙는다" ok connect "$name"
check "해시한 이름에 사는 서버를 밀어내지 않는다" EADDRINUSE bind "$name"
check "밀려나지 않았다" ok connect "$name"
die "$pid"
check "옛 훅이 남긴 죽은 소켓이 있어도 열린다" opened office "$name"
clean
held pid ok alias "$name" bound
check "묶고 아직 듣지 않는 서버도 밀어내지 않는다" EADDRINUSE bind "$name"
die "$pid"
check "옛 훅이 남긴 소켓을 원래 이름으로 지운다" ok unlink "$name"
check "지웠으니 없다" ENOENT unlink "$name"
held pid opened office "$name" hold
check "해시한 이름으로 찾는 프로그램도 붙는다" ok alias "$name" connect
die "$pid"; clean

race "여덟이 한꺼번에 묶으면 하나만 된다" race-bind "$name" 300
race "묶는 중에 지워도 어긋나지 않는다" race-unlink "$name" 2000
race "아무 때나 죽여도 다시 열린다" race-kill "$name" 400

# 다른 파일 시스템에는 옮길 수 없어 해시한 이름에 둔다. 그래도 강제로 죽은 뒤 열리고, 원래 이름으로 지운다
if mnt=$(mktemp -d -p /dev/shm 2>/dev/null) && [ "$(stat -c %d "$mnt")" != "$(stat -c %d "$root/tmp")" ]; then
  # 바인드한 폴더의 진짜 경로는 짧다: 이름이 길어지게 폴더를 하나 더 둔다
  sub=$(printf 'd%.0s' $(seq 30)); mkdir "$mnt/$sub"; far=/other/$sub/${long:0:60}
  held pid opened office "$far" hold
  check "다른 파일 시스템: 붙는다" ok connect "$far"
  check "다른 파일 시스템: 밀어내지 않는다" EADDRINUSE bind "$far"
  die "$pid"
  check "다른 파일 시스템: 강제로 죽은 뒤 열린다" opened office "$far"
  check "다른 파일 시스템: 원래 이름으로 지운다" ok unlink "$far"
else echo "건너뜀: 다른 파일 시스템 (/dev/shm 이 없거나 /tmp 와 같다)"; fi
if [ "$fail" != 0 ]; then echo "long-sock-test: 실패" >&2; exit 1; fi
echo "long-sock-test: 모두 통과"
