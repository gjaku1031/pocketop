#!/bin/bash
# 훅 → 앱의 이름 찾기 소켓 → 답의 길 시험 (새 훅의 DNS, DroidDeck#4013 + pocketop/names.c + patches/pocketop-names.patch).
# 앱의 소켓(GuestNames)은 names-test.c 의 흉내가 맡는다: 같은 glibc nscd 프로토콜 v2 를 훅 없이 받는다. 앱 쪽의 기한·묶기·다시 열기는
# JVM 시험 GuestNameServerTest·GuestNameLookupsTest 가 본다.
# 보는 것: 소켓이 없을 때 hosts(상류가 읽는다)·localhost(names.c)만 답하기, 답·없음·잠깐 실패·판이 다른 답, 끊는 상대, 느린 상대(훅의 기한 5초),
# 큰 물음(키 1024 바이트, 주소 32개), gethostbyname, 소켓이 사라졌다 다시 열리기, 이름을 찾는 중의 fork.
# 임시 rootfs 는 ifaddrs-test.sh 와 같다.
# usage: tools/hook-build/test/names-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }

t=$(mktemp -d); server=
cleanup() { [ -z "$server" ] || kill "$server" 2>/dev/null || true; rm -rf "$t"; }
trap cleanup EXIT
root=$t/root; lib=$root/usr/lib/aarch64-linux-gnu
mkdir -p "$lib" "$root/usr/bin" "$root/tmp" "$root/etc" "$root/run/nscd"
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"
cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
cp "$hook" "$root/usr/lib/libddnatv-hook.so"
printf '%s\n' '127.0.0.1 localhost' '::1 localhost ip6-localhost' '192.0.2.7 printer.example.com printer # 시험' > "$root/etc/hosts"
gcc -O2 -o "$root/usr/bin/names-test" "$here/names-test.c"
gcc -O2 -Wall -rdynamic -o "$root/usr/bin/names-fork-test" "$here/names-fork-test.c" -lpthread
sock=$root/run/nscd/socket; log=$t/asked

fail=0
prog=names-test
guest() { # 훅 아래에서 $prog <인자…>
  env -i PATH=/usr/bin:/bin HOME=/root TMPDIR=/tmp DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root/usr/bin/$prog" \
    LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" GLIBC_TUNABLES=glibc.pthread.rseq=0 \
    "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 $prog "$root/usr/bin/$prog" "$@" 2>&1
}
start() { # 앱의 소켓 흉내를 띄운다 (훅 없이)
  rm -f "$sock"; : >> "$log"
  "$root/usr/bin/names-test" serve "$sock" "$log" > "$t/ready" & server=$!
  for _ in $(seq 100); do grep -q ready "$t/ready" 2>/dev/null && return; sleep 0.05; done
  echo "FAIL 흉내 소켓이 뜨지 않음" >&2; exit 1
}
stop() { kill "$server"; wait "$server" 2>/dev/null || true; server=; }
verdict() { # verdict <이름> <됐나(0)> <얻은 것>
  if [ "$2" = 0 ]; then echo "ok   $1"; else echo "FAIL $1"; printf '%s\n' "$3" | head -10 | sed 's/^/     | /'; fail=1; fi
}
# expect <이름> <바라는 것(끝의 밀리초 빼고)> <names-test 인자…>
expect() {
  local name=$1 want=$2 got; shift 2
  got=$(guest "$@")
  if [ "${got% *}" = "$want" ]; then verdict "$name" 0 ""; else verdict "$name" 1 "바람: $want"$'\n'"얻음: $got"; fi
}
ms() { local got=$1; got=${got##* }; echo "${got%ms}"; }   # 끝의 걸린 밀리초

echo "-- 소켓이 없을 때 (앱이 아직 열지 않음·지워짐)"
expect "localhost 는 hosts 로" "ok 127.0.0.1 ::1" gai localhost
expect "localhost. 도" "ok 127.0.0.1 ::1" gai localhost.
expect "hosts 에 적은 이름" "ok 192.0.2.7" gai printer.example.com
expect "hosts 의 별명, 대소문자 무시" "ok 192.0.2.7" gai PRINTER
expect "*.localhost 는 hosts 에 없어도 (RFC 6761)" "ok 127.0.0.1 ::1" gai app.localhost
got=$(guest gai hit.example.com)
[ "${got% *}" = "err EAI_AGAIN" ] && [ "$(ms "$got")" -lt 2000 ] && rc=0 || rc=1
verdict "나머지는 곧바로 잠깐 실패 (EAI_AGAIN)" "$rc" "$got"
mv "$root/etc/hosts" "$t/hosts"
expect "hosts 가 없어도 localhost" "ok 127.0.0.1 ::1" gai localhost
mv "$t/hosts" "$root/etc/hosts"

echo "-- 다른 스레드가 이름을 찾는 중에 fork (names-fork-test.c, UPSTREAM.md U-22)"
prog=names-fork-test
got=$(guest localhost) && rc=0 || rc=1; verdict "자식도 이름을 찾는다" "$rc" "$got"
got=$(guest localhost files) && rc=0 || rc=1; verdict "프로그램이 hosts 의 차례를 덮어썼을 때도 (getent -s files)" "$rc" "$got"
prog=names-test

echo "-- 소켓이 답할 때"
start
expect "답: IPv4 와 IPv6" "ok 192.0.2.10 2001:db8::10" gai hit.example.com
expect "IPv4 만 물으면 IPv4 만" "ok 192.0.2.10" gai hit.example.com 4
expect "gethostbyname 도 같은 길" "ok 192.0.2.10" ghbn hit.example.com
expect "없음은 EAI_NONAME" "err EAI_NONAME" gai miss.example.com
expect "잠깐 실패는 EAI_AGAIN" "err EAI_AGAIN" gai retry.example.com
expect "판이 다른 답은 믿지 않는다" "err EAI_AGAIN" gai bad.example.com
want=$(for i in $(seq 31); do echo "198.51.100.$i"; done; echo 2001:db8::20)
expect "주소 32개 (훅의 한도)" "ok $(LC_ALL=C sort <<< "$want" | tr '\n' ' ' | sed 's/ $//')" gai many.example.com
grep -qx 'type=14 len=16 nul=1' "$log" && rc=0 || rc=1
verdict "물음의 꼴: GETAI(14), 이름 + NUL" "$rc" "$(cat "$log")"

before=$(wc -l < "$log")
expect "hosts 에 적은 이름은 소켓이 있어도 hosts 로 (DroidDeck#4466)" "ok 192.0.2.7" gai printer
[ "$(wc -l < "$log")" = "$before" ] && rc=0 || rc=1
verdict "그 이름은 소켓에 묻지 않는다" "$rc" "$(tail -3 "$log")"

long=$(printf 'a%.0s' $(seq 1023))
before=$(wc -l < "$log")
expect "큰 물음: 이름 1023 자 (키 1024 바이트)" "ok 192.0.2.11" gai "$long"
grep -qx 'type=14 len=1024 nul=1' "$log" && rc=0 || rc=1
verdict "큰 물음이 잘리지 않고 닿는다" "$rc" "$(tail -3 "$log")"
expect "그보다 긴 이름은 묻지 않고 없음" "err EAI_NONAME" gai "${long}a"
[ "$(wc -l < "$log")" = "$((before + 1))" ] && rc=0 || rc=1
verdict "너무 긴 이름은 소켓에 닿지 않는다" "$rc" "$(tail -3 "$log")"

got=$(guest gai cut.example.com)
[ "${got% *}" = "err EAI_AGAIN" ] && [ "$(ms "$got")" -lt 2000 ] && rc=0 || rc=1
verdict "답 없이 끊는 상대: 기다리지 않고 EAI_AGAIN" "$rc" "$got"
got=$(guest gai slow.example.com)
took=$(ms "$got")
[ "${got% *}" = "err EAI_AGAIN" ] && [ "$took" -ge 4500 ] && [ "$took" -lt 8000 ] && rc=0 || rc=1
verdict "답하지 않는 상대: 훅의 기한(5초)에 EAI_AGAIN" "$rc" "$got"
expect "느린 상대 뒤에도 바로 답" "ok 192.0.2.10 2001:db8::10" gai hit.example.com

echo "-- 소켓이 사라졌다 다시 열릴 때"
stop
expect "앱이 끝나 소켓 파일만 남음 (ECONNREFUSED): localhost 는 그대로" "ok 127.0.0.1 ::1" gai localhost
expect "그때 나머지는 EAI_AGAIN" "err EAI_AGAIN" gai hit.example.com
rm -f "$sock"
expect "소켓 파일이 지워짐: localhost 는 그대로" "ok 127.0.0.1 ::1" gai localhost
start
expect "같은 자리에 다시 열리면 다음 물음부터 답 (훅은 기억하지 않는다)" "ok 192.0.2.10 2001:db8::10" gai hit.example.com
expect "다시 열린 뒤 없음도 그대로" "err EAI_NONAME" gai miss.example.com
stop

if [ "$fail" != 0 ]; then echo "names-test: 실패" >&2; exit 1; fi
echo "names-test: 모두 통과"
