#!/bin/bash
# 훅 아래에서 현재 폴더가 게스트 경로로 나오는지 시험 (pocketop/getcwd.c, patches/pocketop-168-getcwd.patch, pocketop#168).
# 임시 rootfs(이 기계의 ld.so·libc·bash 사본 + 훅 + 시험 프로그램)를 앱이 게스트를 띄우는 방식대로 돌린다 (readlink-test.sh 와 같다).
# usage: tools/hook-build/test/getcwd-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }

t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
root=$t/root; lib=$root/usr/lib/aarch64-linux-gnu; out=$t/outside
mkdir -p "$lib" "$root/usr/bin" "$root/tmp" "$root/home/ubuntu/sub" "$root-other/x" "$out/sub"
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"; ln -s . "$root/home/ubuntu/link"
cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
cp "$hook" "$root/usr/lib/libddnatv-hook.so"
gcc -O2 -Wno-deprecated-declarations -o "$root/usr/bin/getcwd-test" "$here/getcwd-test.c" 2>/dev/null
gcc -O2 -no-pie -DBUN -o "$root/usr/bin/bunlike" "$here/getcwd-test.c" 2>/dev/null
printf '#!/bin/bash\npwd\n' > "$root/home/ubuntu/s.sh"; chmod +x "$root/home/ubuntu/s.sh"
cp /usr/bin/bash "$root/usr/bin/"; cp -L /lib/aarch64-linux-gnu/libtinfo.so.6 "$lib/"

fail=0
env=() # 더할 변수
# guest <현재 폴더(진짜 경로)> <프로그램> <인자…>
guest() {
  (cd "$1" && env -i PATH=/usr/bin:/bin HOME=/home/ubuntu TMPDIR=/tmp DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root/usr/bin/$2" DDNATV_BINDS="$out:/mnt/out" \
    LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" GLIBC_TUNABLES=glibc.pthread.rseq=0 "${env[@]}" \
    "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 "$2" "$root/usr/bin/$2" "${@:3}" 2>&1)
}
check() { # check <이름> <바라는 글> <guest 인자…>
  local got rc=0; got=$(guest "${@:3}") || rc=$?
  if [ "$rc" = 0 ] && [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: 종료 $rc, 바라는 글 '$2'"; printf '%s\n' "$got" | sed 's/^/     | /'; fail=1; fi
}
check "우분투 안의 폴더" ok "$root/home/ubuntu/sub" getcwd-test /home/ubuntu/sub
check "맨 위" ok "$root" getcwd-test /
check "바인드한 폴더 (/sdcard 같은 것)" ok "$out/sub" getcwd-test /mnt/out/sub
check "폰의 폴더는 그대로" ok /proc getcwd-test /proc
env=(NO_CHDIR=1); check "앞부분만 같은 옆 폴더는 그대로" ok "$root-other/x" getcwd-test "$root-other/x"; env=()
env=(PWD=/somewhere); check "틀린 PWD 는 믿지 않는다" ok "$root/home/ubuntu" getcwd-test /home/ubuntu; env=()
check "되풀이해도 메모리가 늘지 않는다" "" "$root/home/ubuntu" getcwd-test /home/ubuntu 메모리
check "Bun 실행 파일에는 긴 경로 그대로 (Claude 의 지난 대화 폴더)" ok "$root/home/ubuntu" bunlike "$root/home/ubuntu"
check "Bun 실행 파일도 바인드한 폴더는 전처럼" ok "$out/sub" bunlike /mnt/out/sub
# Bun 실행 파일이 받는 PWD. 파이썬의 subprocess(cwd=) 처럼 띄우면 없거나 띄운 쪽의 것이다
bun_pwd() { env=(${3:+PWD="$3"}); check "Bun 의 PWD: $1" "$2" "${4:-$root/home/ubuntu/sub}" bunlike PWD; env=(); }
bun_pwd "없으면 지금 폴더" /home/ubuntu/sub
bun_pwd "다른 폴더면 지금 폴더" /home/ubuntu/sub /home/ubuntu
bun_pwd "없는 폴더면 지금 폴더" /home/ubuntu/sub /nowhere
bun_pwd "절대 경로가 아니면 지금 폴더" /home/ubuntu/sub .
bun_pwd "맞으면 그대로" /home/ubuntu/sub /home/ubuntu/sub
bun_pwd "링크로 들어간 이름도 맞으면 그대로" /home/ubuntu/link/sub /home/ubuntu/link/sub
bun_pwd "긴 경로면 앞부분만 뗀다" /home/ubuntu/link/sub "$root/home/ubuntu/link/sub"
bun_pwd "맨 위" / "" "$root"
bun_pwd "바인드한 폴더" /mnt/out/sub /home/ubuntu "$out/sub"
env=(PWD=/somewhere); check "Bun 이 아니면 PWD 를 건드리지 않는다" /somewhere "$root/home/ubuntu" getcwd-test PWD; env=()
# Konsole: PWD 를 넘기지 않고 셸을 띄운다
# shellcheck disable=SC2016  # 게스트의 bash 가 편다
check "PWD 없이 뜬 bash" "/home/ubuntu /home/ubuntu" "$root/home/ubuntu" bash -c 'echo "$PWD $(pwd -P)"'
# shellcheck disable=SC2016  # 게스트의 bash 가 편다
# shellcheck disable=SC2088  # 펴지 않은 ~ 가 바라는 글이다
check "프롬프트의 ~" "~/sub" "$root/home/ubuntu/sub" bash -c 'p="\w"; echo "${p@P}"'
check "env -u PWD bash -c pwd" /home/ubuntu/sub "$root/home/ubuntu" bash -c 'cd sub; unset PWD; bash -c pwd'
env=(PWD="/home/ubuntu/link")
# shellcheck disable=SC2016  # 게스트의 bash 가 편다
check "맞는 PWD 는 그대로 쓴다 (링크로 들어간 폴더)" "/home/ubuntu/link /home/ubuntu" "$root/home/ubuntu" bash -c 'echo "$(pwd) $(pwd -P)"'; env=()
check "상대 경로로 띄우기" /home/ubuntu/sub "$root/home/ubuntu" bash -c 'cd sub; ../s.sh'
if [ "$fail" != 0 ]; then echo "getcwd-test: 실패" >&2; exit 1; fi
echo "getcwd-test: 모두 통과"
