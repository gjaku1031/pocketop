# shellcheck shell=bash
# 훅 시험(*-test.sh)들의 같은 머리와 꼬리. `set -euo pipefail` 다음에 읽는다: 인자(훅)와 기계를 보고, 임시 폴더를 만들고 끝나면 치운다.
#   make_root          임시 rootfs: 이 기계의 ld.so·libc 사본 + 훅. 다른 자리에 두려면 먼저 root 를 바꾼다 (long_root: 폰과 같은 55자)
#   in_guest <게스트 경로> <인자…>   앱이 게스트를 띄우는 방식(ld.so 로 직접, LD_PRELOAD 훅, DDNATV_ROOT·DDNATV_REAL_EXE)대로 돌린다
#   finish             fail 이 0 이 아니면 "실패"와 1, 아니면 "모두 통과"
# 견주는 함수(check·verdict)는 시험마다 보는 것이 달라 저마다 둔다. 틀렸으면 fail=1.
# shellcheck disable=SC2034  # 읽는 쪽이 쓰고 바꾼다
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }

t=$(mktemp -d)
cleanup() { :; }   # 임시 폴더를 지우기 전에 할 일이 있는 시험은 다시 정한다 (띄운 것 죽이기)
trap 'cleanup || true; chmod -R u+rwx "$t" 2>/dev/null || true; rm -rf "$t"' EXIT
root=$t/root
fail=0

long_root() {
  root=$t/; while [ ${#root} -lt 50 ]; do root+=p; done; root+=/root
  [ ${#root} = 55 ] || { echo "rootfs 경로가 55자가 아니다: ${#root}자 $root" >&2; exit 1; }
}
make_root() {
  lib=$root/usr/lib/aarch64-linux-gnu; preload=$root/usr/lib/libddnatv-hook.so
  mkdir -p "$lib" "$root/usr/bin" "$root/tmp"
  ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"
  cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
  cp "$hook" "$preload"
}

vars=()    # 더할 변수 (K=V. 아래의 것과 이름이 같으면 이것이 이긴다)
wrap=()    # 게스트의 환경에서 ld.so 앞에 붙일 명령 (커널 흉내. 훅이 실리지 않게 정적 프로그램으로)
outer=()   # 게스트의 환경 밖에서 앞에 붙일 명령
# preload 를 비우면 훅 없이 돈다
in_guest() {
  "${outer[@]}" env -i PATH=/usr/bin:/bin HOME=/root TMPDIR=/tmp DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root$1" \
    ${preload:+LD_PRELOAD="$preload"} GLIBC_TUNABLES=glibc.pthread.rseq=0 "${vars[@]}" \
    "${wrap[@]}" "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 "${1##*/}" "$root$1" "${@:2}"
}

finish() {
  local name; name=$(basename "$0" .sh)
  if [ "$fail" != 0 ]; then echo "$name: 실패" >&2; exit 1; fi
  echo "$name: 모두 통과"
}
