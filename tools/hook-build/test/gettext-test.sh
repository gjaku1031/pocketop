#!/bin/bash
# 훅 아래에서 gettext 가 게스트의 번역을 찾는지 시험 (deck/gettext.c, patches/deck-121-gettext.patch, pocketop#121).
# 임시 rootfs(이 기계의 ld.so·libc 사본 + 훅 + 시험 프로그램 + 지어낸 번역)를 앱이 게스트를 띄우는 방식대로 돌린다 (readlink-test.sh 와 같다).
# 번역은 rootfs 에만 있다: 이 기계의 /usr/share/locale 을 보면 원문이 나온다. 로캘 ko_KR 은 C.utf8 의 이름만 바꾼 것이다
# usage: tools/hook-build/test/gettext-test.sh <libddnatv-hook.so>   (aarch64 우분투, gcc)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }

t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
root=$t/root; lib=$root/usr/lib/aarch64-linux-gnu
mkdir -p "$lib" "$root/usr/bin" "$root/usr/lib/locale" "$root/tmp"
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"
cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
cp "$hook" "$root/usr/lib/libddnatv-hook.so"
cp -r /usr/lib/locale/C.utf8 "$root/usr/lib/locale/ko_KR.utf8"
gcc -O2 -o "$root/usr/bin/gettext-test" "$here/gettext-test.c"
mo() { # mo <게스트 폴더> <domain> <원문> <번역>
  mkdir -p "$root$1/ko/LC_MESSAGES"
  "$root/usr/bin/gettext-test" mo "$root$1/ko/LC_MESSAGES/$2.mo" "$3" "$4"
}

fail=0
# check <이름> <LANG> <어떻게> <폴더> <바라는 글>
check() {
  local out rc=0
  out=$(cd "$root/usr/share" && env -i PATH=/usr/bin:/bin HOME=/root TMPDIR=/tmp LANG="$2" LANGUAGE=ko:en \
    DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root/usr/bin/gettext-test" \
    LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" GLIBC_TUNABLES=glibc.pthread.rseq=0 \
    "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 gettext-test "$root/usr/bin/gettext-test" "${@:3}" 2>&1) || rc=$?
  if [ "$rc" = 0 ]; then echo "ok   $1"; else echo "FAIL $1: 종료 $rc"; printf '%s\n' "$out" | sed 's/^/     | /'; fail=1; fi
}
main=/usr/share/locale pack=/usr/share/locale-langpack K=ko_KR.UTF-8
mo $main decktest hello "안녕"
check "bindtextdomain 한 domain (KDE, 대부분의 프로그램)" $K bind $main "안녕"
check "dgettext (라이브러리)" $K dgettext $main "안녕"
check "폴더를 정하지 않고 textdomain 만" $K unbound - "안녕"
check "상대 경로" $K bind locale "안녕"
check "번역을 쓰지 않는 로캘이면 원문" C bind $main hello
mo $pack decktest hello "언어팩"
check "둘 다 있으면 준 폴더의 것" $K bind $main "안녕"
rm "$root$main/ko/LC_MESSAGES/decktest.mo"
check "언어팩에만 있으면 그것 (GTK, coreutils)" $K bind $main "언어팩"
check "언어팩에만 있고 textdomain 만" $K unbound - "언어팩"
mo /opt/app/locale decktest hello "딴 폴더"
check "딴 폴더" $K bind /opt/app/locale "딴 폴더"
mo $pack libc "No such file or directory" "그런 파일이 없음"
check "glibc 자신의 글 (strerror)" $K strerror - "그런 파일이 없음"
if [ "$fail" != 0 ]; then echo "gettext-test: 실패" >&2; exit 1; fi
echo "gettext-test: 모두 통과"
