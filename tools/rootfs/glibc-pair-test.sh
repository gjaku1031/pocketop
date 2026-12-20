#!/bin/bash
# libc6 다시 패치(guest/rootfs/usr/local/sbin/pocketop-glibc-patch, ADR-0004)가 ld.so 와 libc 를 한 짝으로 다루는지. 가짜 ELF 로, 우분투·폰 없이 1초.
#  - 둘 다 깨끗하면 둘 다 바꿔 넣는다. 하나라도 규칙이 못 고친 자리가 있으면 둘 다 지금 것을 지키고 libc6 를 고정한다
#    (예전에는 파일마다 따로 정해 새 ld.so + 옛 libc 를 깔았다: 판이 다르면 모든 프로그램이 죽는다)
#  - 원본(*.distrib) 둘의 판 글자가 다르면 바꾸지 않는다
#  - 바꿔 넣다 끊긴 자리: 표시가 있으면 남은 것을 마저 바꾸고, 없으면 쓰다 만 것을 지운다
#  - 마저 바꾼 뒤의 짝의 판이 다르면 옮기지 않고 버린다
#  - 앞 판이 이미 섞어 깐 짝은 깨끗한 원본이 있으면 바로잡고, 없으면 알린다
#  - 앱(GlibcPatch.check)이 잠금을 쥐고 있으면 기다린다 (같은 fcntl 잠금: 여기서는 파이썬의 lockf 로 쥔다)
#  - 쓰다 실패해도 apt 를 실패로 만들지 않는다 (끝 코드 0, 진짜 경로 그대로, 임시 파일 없음). 로그인 경고는 남기고 고정은 걸지 않는다
#  - 규칙이 고쳐져 다시 성공하면 고정과 경고를 푼다
# 진짜 apt·훅으로 libc6 를 올리는 시험은 tools/rootfs/glibc-apt-test.sh (aarch64, x86_64 는 arm64 가상 머신. CI 는 느린 층).
# usage: tools/rootfs/glibc-pair-test.sh   하나라도 틀리면 1
# shellcheck disable=SC2016,SC2034,SC2317,SC2329  # check 의 조건은 eval 로 푼다, 그 안에서만 쓰는 변수·함수 (CI 의 0.9.0 은 SC2317, 새 판은 SC2329)
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)
P=$here/../../guest/rootfs/usr/local/sbin/pocketop-glibc-patch
t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
fail=0
ok() { printf 'ok   %s\n' "$1"; }
bad() { printf 'FAIL %s\n' "$1"; fail=1; }
check() { if eval "$2"; then ok "$1"; else bad "$1  ($2)"; fi; }

# mkelf <파일> <판> <ok|miss>: aarch64 ELF 꼴의 작은 파일. ok 는 규칙이 고치는 자리(mov x8,#99 … svc)만,
# miss 는 규칙이 못 알아보는 같은 뜻의 꼴(mov w8,#99 … svc)도 있다. 판 글자는 코드 밖에 glibc 처럼
mkelf() {
  python3 - "$@" <<'PY'
import struct, sys
out, ver, kind = sys.argv[1:4]
code = struct.pack("<IIII", 0xd2800c68, 0xd503201f, 0xd4000001, 0xd65f03c0)        # mov x8,#99; nop; svc; ret
code += struct.pack("<III", 0xd28024a8, 0xd4000001, 0xd65f03c0)                    # mov x8,#293; svc; ret
if kind == "miss":
    code += struct.pack("<IIII", 0x52800c68, 0xd503201f, 0xd4000001, 0xd65f03c0)   # mov w8,#99; nop; svc; ret
head = bytearray(64)
head[:4] = b"\x7fELF"; head[4] = 2; head[5] = 1
struct.pack_into("<H", head, 18, 183)
struct.pack_into("<Q", head, 32, 64)
struct.pack_into("<HH", head, 54, 56, 1)
phdr = struct.pack("<IIQQQQQQ", 1, 5, 120, 0, 0, len(code), len(code), 4)
tail = ("\0GNU C Library (Ubuntu GLIBC %s) stable release version 2.43.\0" % ver).encode()
open(out, "wb").write(bytes(head) + phdr + code + tail)
PY
}

L=usr/lib/aarch64-linux-gnu
LD=$L/ld-linux-aarch64.so.1 LC=$L/libc.so.6
# root <이름>: 시험 하나의 / (dpkg 상태에 libc6 판 하나)
root() {
  r=$t/$1; mkdir -p "$r/$L" "$r/var/lib/dpkg/info" "$r/var/lib/dpkg/updates" "$r/etc/apt/preferences.d"
  printf 'Package: libc6\nStatus: install ok installed\nArchitecture: arm64\nVersion: 2.43-2ubuntu2.%s\nDescription: x\n\n' "${2:-8}" > "$r/var/lib/dpkg/status"
}
# put <파일> <판> <ok|miss> [패치]: 파일을 만들고, 패치를 주면 --file 로 고친 꼴로
put() { mkelf "$1" "$2" "$3"; [ -z "${4:-}" ] || perl "$P" --file "$1" 2> /dev/null; }
run() { POCKETOP_LANG=ko perl "$P" --root "$r" 2>&1; }
same() { cmp -s "$1" "$2"; }

# 바라는 결과의 사본 (패치한 꼴)
mkdir -p "$t/want"
for v in 2.3 2.8; do put "$t/want/$v" "$v" ok 1; done

# 1. 둘 다 깨끗하면 둘 다 새 판으로
root pair; put "$r/$LD" 2.3 ok 1; put "$r/$LC" 2.3 ok 1; put "$r/$LD.distrib" 2.8 ok; put "$r/$LC.distrib" 2.8 ok
out=$(run)
check "둘 다 깨끗하면 둘 다 바꾼다" 'same "$r/$LD" "$t/want/2.8" && same "$r/$LC" "$t/want/2.8"'
check "바꾼 뒤 표시·임시 파일이 남지 않는다" '[ ! -e "$r/var/lib/pocketop/glibc-swap" ] && [ ! -e "$r/$LD.pocketop-pair" ] && [ ! -e "$r/$LC.pocketop-pair" ]'
check "원본(*.distrib)은 그대로" '! same "$r/$LD.distrib" "$t/want/2.8"'
check "다시 돌려도 아무것도 바꾸지 않는다" '[ -z "$(run)" ]'

# 2·3. 하나만 못 고치면 둘 다 지금 것
for miss in libc ld; do
  root "miss-$miss"; put "$r/$LD" 2.3 ok 1; put "$r/$LC" 2.3 ok 1
  if [ $miss = libc ]; then put "$r/$LD.distrib" 2.8 ok; put "$r/$LC.distrib" 2.8 miss; else put "$r/$LD.distrib" 2.8 miss; put "$r/$LC.distrib" 2.8 ok; fi
  out=$(run)
  check "$miss 만 못 고치면 둘 다 지금 것을 지킨다" 'same "$r/$LD" "$t/want/2.3" && same "$r/$LC" "$t/want/2.3"'
  check "$miss 만 못 고치면 알린다" '[[ $out == *"t patch "* && $out == *set_robust_list* ]]'
  check "$miss 만 못 고치면 libc6 를 고정하고 로그인 경고를 남긴다" 'grep -q "Pin: version 2.43-2ubuntu2.8" "$r/etc/apt/preferences.d/pocketop-libc6-hold" && [ -s "$r/var/lib/pocketop/glibc-patch-failed" ]'
done
# 4. 규칙이 고쳐져 원본이 깨끗하게 읽히면: 바꾸고 고정을 푼다 (2 의 rootfs 를 이어서)
r=$t/miss-libc; put "$r/$LC.distrib" 2.8 ok
out=$(run)
check "다시 성공하면 둘 다 바꾼다" 'same "$r/$LD" "$t/want/2.8" && same "$r/$LC" "$t/want/2.8"'
check "다시 성공하면 고정과 경고를 푼다" '[ ! -e "$r/etc/apt/preferences.d/pocketop-libc6-hold" ] && [ ! -e "$r/var/lib/pocketop/glibc-patch-failed" ] && [[ $out == *"no longer pinned"* ]]'

# 5. 원본 둘의 판이 다르면 바꾸지 않는다
root diff; put "$r/$LD" 2.3 ok 1; put "$r/$LC" 2.3 ok 1; put "$r/$LD.distrib" 2.8 ok; put "$r/$LC.distrib" 2.9 ok
out=$(run)
check "원본의 판이 서로 다르면 둘 다 지금 것" 'same "$r/$LD" "$t/want/2.3" && same "$r/$LC" "$t/want/2.3" && [[ $out == *"versions differ"* ]]'

# 6. 바꿔 넣다 끊긴 자리: ld.so 는 이미 바뀌고 libc 는 임시 이름에 있다
root cut; put "$r/$LD.distrib" 2.8 ok; put "$r/$LC.distrib" 2.8 ok
cp "$t/want/2.8" "$r/$LD"; put "$r/$LC" 2.3 ok 1; cp "$t/want/2.8" "$r/$LC.pocketop-pair"
mkdir -p "$r/var/lib/pocketop"; printf '/%s\n/%s\n' "$LD" "$LC" > "$r/var/lib/pocketop/glibc-swap"
out=$(run)
check "표시가 있으면 끊긴 바꿔 넣기를 마저 한다" 'same "$r/$LD" "$t/want/2.8" && same "$r/$LC" "$t/want/2.8" && [[ $out == *"finished an interrupted swap"* ]]'
check "마무리 뒤 표시를 지운다" '[ ! -e "$r/var/lib/pocketop/glibc-swap" ] && [ ! -e "$r/$LC.pocketop-pair" ]'
# 표시를 두기 전에 끊겼으면(임시 파일만): 쓰다 만 것이라 지운다. 원본이 없어 바꿀 것도 없다
root cut-early; put "$r/$LD" 2.3 ok 1; put "$r/$LC" 2.3 ok 1; head -c 100 "$t/want/2.8" > "$r/$LC.pocketop-pair"
out=$(run)
check "표시가 없는 임시 파일은 지우고 지금 것을 둔다" '[ ! -e "$r/$LC.pocketop-pair" ] && same "$r/$LC" "$t/want/2.3"'

# 표시를 둔 뒤 하나도 옮기기 전에 끊겼으면 둘 다 옮긴다
root cut-both; put "$r/$LD" 2.3 ok 1; put "$r/$LC" 2.3 ok 1
cp "$t/want/2.8" "$r/$LD.pocketop-pair"; cp "$t/want/2.8" "$r/$LC.pocketop-pair"
mkdir -p "$r/var/lib/pocketop"; : > "$r/var/lib/pocketop/glibc-swap"
out=$(run)
check "표시와 임시 파일 둘이면 둘 다 옮긴다" 'same "$r/$LD" "$t/want/2.8" && same "$r/$LC" "$t/want/2.8" && [ ! -e "$r/var/lib/pocketop/glibc-swap" ]'
# 옮긴 뒤의 짝의 판이 다르면(앱과 겹쳐 하나만 남은 꼴) 옮기지 않고 버린다. 원본이 없어 지금 짝을 둔다
root cut-mismatch; put "$r/$LD" 2.3 ok 1; put "$r/$LC" 2.3 ok 1; cp "$t/want/2.8" "$r/$LC.pocketop-pair"
mkdir -p "$r/var/lib/pocketop"; : > "$r/var/lib/pocketop/glibc-swap"
out=$(run)
check "마저 바꾼 짝의 판이 다르면 버리고 지금 짝을 둔다" 'same "$r/$LD" "$t/want/2.3" && same "$r/$LC" "$t/want/2.3" && [ ! -e "$r/$LC.pocketop-pair" ] && [ ! -e "$r/var/lib/pocketop/glibc-swap" ] && [[ $out == *"pair didn"* ]]'

# 앱이 잠금을 쥔 동안에는 기다렸다가 한다
root locked; put "$r/$LD" 2.3 ok 1; put "$r/$LC" 2.3 ok 1; put "$r/$LD.distrib" 2.8 ok; put "$r/$LC.distrib" 2.8 ok
mkdir -p "$r/var/lib/pocketop"
python3 -c 'import fcntl, sys, time; f = open(sys.argv[1], "w"); fcntl.lockf(f, fcntl.LOCK_EX); open(sys.argv[2], "w").close(); time.sleep(1.5)' \
  "$r/var/lib/pocketop/glibc-swap.lock" "$t/held" &
holder=$!
for _ in $(seq 50); do [ -e "$t/held" ] && break; sleep 0.1; done
start=$(date +%s%N); out=$(run); took=$(( ($(date +%s%N) - start) / 1000000 ))
wait "$holder"
check "앱이 잠금을 쥐면 기다린다 (${took} ms)" '[ "$took" -ge 1000 ] && same "$r/$LD" "$t/want/2.8" && same "$r/$LC" "$t/want/2.8"'

# 임시 파일을 쓰지 못하면: 알리고 끝 코드 0, 진짜 경로 그대로 (root 는 권한을 무시해 건너뛴다)
if [ "$(id -u)" != 0 ]; then
  root nowrite; put "$r/$LD" 2.3 ok 1; put "$r/$LC" 2.3 ok 1; put "$r/$LD.distrib" 2.8 ok; put "$r/$LC.distrib" 2.8 ok
  mkdir -p "$r/var/lib/pocketop"; chmod 555 "$r/$L"
  out=$(run); code=$?
  chmod 755 "$r/$L"
  check "쓰다 실패하면 apt 를 실패로 만들지 않고 지금 짝을 둔다" '[ "$code" = 0 ] && [[ $out == *"t finish patching"* ]] && same "$r/$LD" "$t/want/2.3" && same "$r/$LC" "$t/want/2.3" && [ ! -e "$r/var/lib/pocketop/glibc-swap" ]'
  check "마치지 못하면 로그인 경고를 남기고 고정은 걸지 않는다" '[ -s "$r/var/lib/pocketop/glibc-patch-failed" ] && [ ! -e "$r/etc/apt/preferences.d/pocketop-libc6-hold" ]'
  out=$(run)
  check "다음에 마치면 그 경고를 지운다 (고정을 풀었다고는 하지 않는다)" '[ ! -e "$r/var/lib/pocketop/glibc-patch-failed" ] && same "$r/$LD" "$t/want/2.8" && [[ $out != *"no longer pinned"* ]]'
fi

# 7. 앞 판이 섞어 깐 짝 (새 ld.so + 옛 libc): 원본이 깨끗하면 바로잡는다
root mixed; put "$r/$LD.distrib" 2.8 ok; put "$r/$LC.distrib" 2.8 ok; cp "$t/want/2.8" "$r/$LD"; put "$r/$LC" 2.3 ok 1
out=$(run)
check "섞인 짝을 원본으로 바로잡는다" 'same "$r/$LD" "$t/want/2.8" && same "$r/$LC" "$t/want/2.8"'
# 원본도 못 고치면 둘 다 그대로 두고, 지금 짝이 섞였다고 알린다
root mixed-miss; put "$r/$LD.distrib" 2.8 ok; put "$r/$LC.distrib" 2.8 miss; cp "$t/want/2.8" "$r/$LD"; put "$r/$LC" 2.3 ok 1
out=$(run)
check "섞인 짝을 바로잡지 못하면 그대로 두고 알린다" 'same "$r/$LD" "$t/want/2.8" && same "$r/$LC" "$t/want/2.3" && [[ $out == *"in use are from different versions"* ]]'
[ "$fail" = 0 ] || printf '마지막 출력:\n%s\n' "$out"
exit $fail
