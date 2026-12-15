#!/bin/bash
# 안드로이드가 openat2 를 막아도 게스트의 tar 가 폴더 든 압축을 풀고, 폴더 밖에는 여전히 쓰지 못하는지 시험 (pocketop/openat2.c, patches/pocketop-openat2.patch, guest-tar).
# 앞은 openat2-test.c: 훅의 흉내를 진짜 커널의 openat2 와 2만 번 견주고, 바꿔치기·시그널·묶은 폴더를 본다.
# 뒤는 이 기계의 tar 를 안드로이드 필터(android-filter.c) 아래에서 돌린다. 하드 링크도 폰처럼 막는다 (NO_LINK).
# 임시 rootfs 는 readlink-test.sh 와 같다.
# usage: tools/hook-build/test/openat2-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }

t=$(mktemp -d); trap 'chmod -R u+rwx "$t"; rm -rf "$t"' EXIT
root=$t/root; lib=$root/usr/lib/aarch64-linux-gnu; bound=$t/bound
mkdir -p "$lib" "$root/usr/bin" "$root/tmp" "$root/etc" "$root/w/mnt" "$bound/in"
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"
cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
cp "$hook" "$root/usr/lib/libddnatv-hook.so"
gcc -O2 -o "$root/usr/bin/openat2-test" "$here/openat2-test.c" -pthread
gcc -O2 -static -DNO_LINK -o "$t/android-filter" "$here/android-filter.c"
printf bound > "$bound/in/f"; ln -s /etc "$bound/abs"; ln -s ../../../etc "$bound/rel"; echo x > "$root/etc/passwd"

fail=0
filter=()
# guest <프로그램> <인자…>: 게스트의 /w 에서
guest() {
  (cd "$root/w" && env -i PATH=/usr/bin:/bin HOME=/root TMPDIR=/tmp DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root/usr/bin/$1" DDNATV_BINDS="$bound:/w/mnt" \
    LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" GLIBC_TUNABLES=glibc.pthread.rseq=0 \
    "${filter[@]}" "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 "$1" "$root/usr/bin/$1" "${@:2}" 2>&1)
}
verdict() { # verdict <이름> <됐나(0)> <까닭>
  if [ "$2" = 0 ]; then echo "ok   $1"; else echo "FAIL $1"; printf '%s\n' "$3" | head -20 | sed 's/^/     | /'; fail=1; fi
}
program() { local rc=0 got; got=$(guest openat2-test "$1") || rc=$?; verdict "$2" "$rc" "$got"; }
program same "진짜 커널의 openat2 와 같은 답"
program odd "다 지킬 수 없는 요청과 syscall() 은 전처럼 ENOSYS"
program race "걷는 사이 링크로 바꿔쳐도 밖으로 나가지 않는다 (스레드 넷)"
program signal "시그널 처리기 안에서도"
program mount "묶은 폴더와 /proc"

# tar 와 압축 프로그램을 rootfs 로
cp -L /usr/bin/tar /usr/bin/sh "$root/usr/bin/" # tar 는 압축 프로그램을 sh 로 띄운다
kinds=(gz); cp -L /usr/bin/gzip "$root/usr/bin/"
for k in xz zstd; do [ ! -x /usr/bin/$k ] || { cp -L /usr/bin/$k "$root/usr/bin/"; kinds+=("${k/zstd/zst}"); }; done
for p in "$root/usr/bin/"{tar,gzip,xz,zstd}; do
  [ ! -e "$p" ] || ldd "$p" | awk '$3 ~ /^\// { print $3 }' | while read -r so; do cp -L --update=none "$so" "$lib/"; done
done
nm -D /usr/bin/tar 2>/dev/null | grep -q ' openat2' || echo "알림: 이 기계의 tar 는 openat2 를 쓰지 않는 옛 판이다. 아래 시험은 이 흠을 지나지 않는다"
filter=("$t/android-filter")
w=$root/w

src=$w/src/top; mkdir -p "$src/a/b/c/d/e" "$src/empty" "$src/한글 폴더"
echo one > "$src/a/1"; echo deep > "$src/a/b/c/d/e/f"; echo 글 > "$src/한글 폴더/글.txt"; printf '#!/bin/sh\n' > "$src/a/run"; chmod 755 "$src/a/run"; chmod 600 "$src/a/1"
ln -s b/c "$src/a/rel"; ln -s ../a/1 "$src/empty/up"; ln -s /etc/passwd "$src/a/abs"; ln -s nowhere "$src/a/dang"; ln "$src/a/b/c/d/e/f" "$src/a/hard"
seq 1 200000 > "$src/a/b/big"
for i in $(seq 1 20); do mkdir -p "$src/many/$i/x/y"; for j in 1 2 3 4 5; do echo "$i $j" > "$src/many/$i/x/y/$j"; done; done
# 훅은 절대 링크를 rootfs 의 진짜 경로로 적는다: 앞부분을 떼고 본다
look() { (cd "$1" && find . \( -type f -printf '%P f %m %s\n' -o -printf '%P %y %m %l\n' \) | sed "s# $root/# /#" | sort; find . -type f -print0 | sort -z | xargs -0 sha256sum); }
want=$(look "$src")
# round <이름> <풀 폴더> <tar 의 풀기 인자…>: 풀고 처음 것과 견준다
round() {
  local rc=0 got; mkdir -p "$w/$2"; got=$(guest tar "${@:3}" -C "$2") || rc=$?
  [ "$rc" != 0 ] || got+=$(diff <(printf '%s\n' "$want") <(look "$w/$2/top") 2>&1) || rc=1
  verdict "$1" "$rc" "$got"
}
for k in "${kinds[@]}"; do
  got=$(guest tar -C src -caf "one.tar.$k" top) && rc=0 || rc=$?; verdict "만들기 .tar.$k" "$rc" "$got"
  round "풀기 .tar.$k: 여러 층, 링크, 하드 링크, 큰 파일, 파일 100개" "out-$k" -xpf "one.tar.$k"
done
round "덮어 풀기" out-gz -xpf one.tar.gz
round "덮어 풀기 --recursive-unlink" out-gz -xpf one.tar.gz --recursive-unlink
round "덮어 풀기 --overwrite" out-gz -xpf one.tar.gz --overwrite
mkdir -p "$w/strip/top"; got=$(guest tar -xpf one.tar.gz --strip-components=1 -C strip/top && diff <(printf '%s\n' "$want") <(look "$w/strip/top")) && rc=0 || rc=$?; verdict "--strip-components" "$rc" "$got"
got=$(guest tar -xf one.tar.gz -C /w/mnt top/many/7 top/a/b/big) && [ "$(cat "$bound/top/many/7/x/y/5")" = "7 5" ] && rc=0 || rc=1; verdict "묶은 폴더(/sdcard 같은 것)에 풀기" "$rc" "$got"
got=$(guest tar -df one.tar.gz -C src) && rc=0 || rc=$?; verdict "견주기 (tar -d)" "$rc" "$got"

# 밖으로 나가는 것. 만드는 것은 이 기계의 tar 로 한다 (-P 로 이름을 그대로 둔다)
evil=$t/evil; mkdir -p "$evil/1" "$evil/2/link/sub" "$w/safe"; cd "$evil"
echo 나쁨 > "$evil/2/link/pwned"; echo 나쁨 > "$evil/2/link/sub/pwned"; echo 나쁨 > "$evil/p"
tar -P -cf "$w/dotdot.tar" --transform='s#^p$#../pwned#' p
tar -P -cf "$w/middle.tar" --transform='s#^p$#in/../../pwned#' p
tar -P -cf "$w/abs.tar" --transform='s#^p$#/w/pwned#' p
ln -s ../victim "$evil/1/link"; tar -C "$evil/1" -cf "$w/link-up.tar" link
ln -sfn /w/victim "$evil/1/link"; tar -C "$evil/1" -cf "$w/link-abs.tar" link
ln -sfn real "$evil/1/link"; mkdir "$evil/1/real"; tar -C "$evil/1" -cf "$w/link-in.tar" real link
tar -C "$evil/2" -cf "$w/through.tar" link/pwned link/sub/pwned
cp "$w/link-up.tar" "$w/both.tar"; tar -C "$evil/2" -rf "$w/both.tar" link/pwned
cd - >/dev/null
# escape <이름> <압축…>: 차례로 풀고 나서 푼 폴더 밖에 생긴 것이 없어야 한다. tar 가 거절해도(0 아님) 앞부분을 떼고 안에 풀어도 된다
escape() {
  local name=$1 got="" out; shift
  mkdir -p "$w/victim" "$w/safe"
  for a in "$@"; do got+=$(guest tar -xf "$a" -C safe || true)$'\n'; done
  out=$(cd "$w" && find . -name pwned -not -path './safe/*'; find "$w/victim" -mindepth 1)
  case $got in *"not implemented"*) out+=" ENOSYS" ;; esac
  if [ -z "$out" ]; then verdict "막는다: $name" 0 ""; else verdict "막는다: $name" 1 "$out"$'\n'"$got"; fi
  rm -rf "$w/safe" "$w/victim"
}
escape "../ 로 나가는 이름" dotdot.tar
escape "가운데의 ../" middle.tar
escape "절대 경로" abs.tar
escape "앞서 푼 ../ 링크를 거쳐 쓰기 (CVE-2025-45582)" link-up.tar through.tar
escape "앞서 푼 절대 경로 링크를 거쳐 쓰기" link-abs.tar through.tar
escape "한 압축 안의 링크와 파일" both.tar
mkdir -p "$w/safe"; got=$(guest tar -xf link-in.tar -C safe; guest tar -xf through.tar -C safe) && [ -f "$w/safe/real/pwned" ] && [ -f "$w/safe/real/sub/pwned" ] && rc=0 || rc=1
verdict "안을 가리키는 링크를 거치는 것은 된다" "$rc" "$got"
if [ "$fail" != 0 ]; then echo "openat2-test: 실패" >&2; exit 1; fi
echo "openat2-test: 모두 통과"
