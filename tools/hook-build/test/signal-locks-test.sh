#!/bin/bash
# 시그널 처리기에서 파일을 여닫거나 지우는 프로그램이 훅의 자물쇠에 스스로 걸려 멎지 않는지 시험 (pocketop/signal-locks.c, docs/UPSTREAM.md U-27).
# 훅이 자물쇠를 쥔 순간과 한 번 만드는 표를 만드는 도중에 시그널을 보낸다 (signal-locks-test.c: 때를 맞추는 우연에 기대지 않는다).
# 카메라를 연 프로그램의 자물쇠는 camera-test.sh 가 같은 프로그램으로 본다. 임시 rootfs 는 rootfs.sh 가 만든다.
# usage: tools/hook-build/test/signal-locks-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
set -euo pipefail
# shellcheck source=tools/hook-build/test/rootfs.sh
. "$(dirname "$0")/rootfs.sh"
make_root
mkdir -p "$root/w/mnt" "$root/var/lib" "$t/bound"; echo f > "$root/w/f"
vars=(DDNATV_BINDS="$t/bound:/w/mnt")   # 묶은 폴더가 있어야 openat 이 그 표를 지난다 (폰에는 늘 있다)
gcc -O2 -Wall -rdynamic -o "$root/usr/bin/signal-locks-test" "$here/signal-locks-test.c" -lpthread
gcc -O2 -static -DNO_LINK -o "$t/android-filter" "$here/android-filter.c"

# locks <이름> <일> <적어도 지나야 할 자리>: 시험이 헛돌지 않게 자리의 수도 본다
locks() {
  local got; got=$(in_guest /usr/bin/signal-locks-test "$2" 2>&1) || true
  if [[ $got =~ ^ok\ ([0-9]+)$ ]] && [ "${BASH_REMATCH[1]}" -ge "$3" ]; then
    echo "ok   $1 (자리 ${BASH_REMATCH[1]})"
  else echo "FAIL $1"; printf '%s\n' "$got" | sed 's/^/     | /'; fail=1; fi
}
locks "첫 openat (폴더 fd): 묶은 폴더의 표를 만드는 도중에도" openat 2
locks "첫 open" open 0
locks "/proc/<번호>/root 를 연 프로그램의 dup2·close" proc-root 1
wrap=("$t/android-filter")   # 하드 링크를 막아야 훅이 흉내 낸다 (폰의 SELinux)
locks "흉내 낸 하드 링크 만들기" link 1
locks "흉내 낸 하드 링크 지우기" unlink 1
# 처리기에서 불러도 되는 함수는 처음 불릴 때도 dlsym 을 지나지 않는다: 진짜 함수는 훅이 올라올 때 찾아 둔다 (pocketop/real-names.c)
gcc -O2 -Wall -shared -fPIC -DNAMES_LIB -o "$lib/libnames.so" "$here/first-call-test.c"
gcc -O2 -Wall -Wl,--no-as-needed -o "$root/usr/bin/first-call-test" "$here/first-call-test.c" "$lib/libnames.so"
got=$(in_guest /usr/bin/first-call-test 2>&1) || true
if [[ $got =~ ^ok\ [1-9] ]]; then echo "ok   첫 부름에 dlsym 을 하지 않는다 (함수 ${got#ok })"
else echo "FAIL 첫 부름에 dlsym 을 하지 않는다"; printf '%s\n' "$got" | sed 's/^/     | /'; fail=1; fi

finish
