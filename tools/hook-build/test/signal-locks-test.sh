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
gcc -O2 -Wall -rdynamic -o "$root/usr/bin/hook-fork-test" "$here/hook-fork-test.c" -lpthread
# forks <이름> <일> <적어도 나와야 할 수> [인자]: 다른 스레드가 훅의 자물쇠를 쥔 바로 그때 fork 한 자식도 같은 일을 할 수 있다
forks() {
  local got; got=$(in_guest /usr/bin/hook-fork-test "$2" "${@:4}" 2>&1) || true
  if [[ $got =~ ^ok\ ([0-9]+)$ ]] && [ "${BASH_REMATCH[1]}" -ge "$3" ]; then echo "ok   fork: $1 (${BASH_REMATCH[1]})"
  else echo "FAIL fork: $1"; printf '%s\n' "$got" | sed 's/^/     | /'; fail=1; fi
}
# 표가 아직 없을 때 해야 한다: 아래의 link 가 표를 만든다
forks "하드 링크의 표를 찾는 fstat 중에" fstat-search 1
forks "/proc/<번호>/root 를 여닫는 중에" proc-root 1
wrap=("$t/android-filter")   # 하드 링크를 막아야 훅이 흉내 낸다 (폰의 SELinux)
locks "흉내 낸 하드 링크 만들기" link 1
locks "흉내 낸 하드 링크 지우기" unlink 1
locks "바쁜 표에서 링크의 수 보기" busy-stat 1
forks "흉내 낸 하드 링크를 만들고 지우는 중에" link 1
forks "흉내 낸 하드 링크를 되풀이하는 스레드가 있는 채로" storm 300 300
# 부모와 자식이 함께 쓴 표가 스스로 맞는지. 표의 꼴은 상류 hook/hardlinks.c 의 ddnatv_hl_table_t: 머리 64바이트(magic, version, seq, used,
# deleted)와 칸 64바이트(dev, ino, mtime 둘, group_dev, group_ino, state, nlink). state 1 이 쓰는 칸이다
if got=$(od -An -v -t u8 -w64 "$root/var/lib/ddnatv/hardlinks" | awk '
    NR == 1 { seq = $2 % 4294967296; used = int($2 / 4294967296); next }
    { state = $7 % 4294967296; if (state == 1) { n++; key = $5 " " $6; have[key]++; says[key] = says[key] " " int($7 / 4294967296) } }
    END {
        if (seq % 2) { print "쓰다 만 채다: seq " seq; bad = 1 }
        if (n + 0 != used) { print "쓰는 칸 " n + 0 ", 머리에 적힌 수 " used; bad = 1 }
        for (key in have) { m = split(says[key], each, " "); for (i = 1; i <= m; i++) if (each[i] != have[key]) { print "링크의 수 " each[i] ", 진짜 " have[key]; bad = 1 } }
        if (!bad) print "바꾼 횟수 " seq / 2 ", 쓰는 칸 " used
        exit bad
    }'); then echo "ok   fork: 하드 링크의 표가 온전하다 ($got)"
else echo "FAIL fork: 하드 링크의 표"; printf '%s\n' "$got" | sed 's/^/     | /'; fail=1; fi
# 처리기에서 불러도 되는 함수는 처음 불릴 때도 dlsym 을 지나지 않는다: 진짜 함수는 훅이 올라올 때 찾아 둔다 (pocketop/real-names.c)
gcc -O2 -Wall -shared -fPIC -DNAMES_LIB -o "$lib/libnames.so" "$here/first-call-test.c"
gcc -O2 -Wall -Wl,--no-as-needed -o "$root/usr/bin/first-call-test" "$here/first-call-test.c" "$lib/libnames.so"
got=$(in_guest /usr/bin/first-call-test 2>&1) || true
if [[ $got =~ ^ok\ [1-9] ]]; then echo "ok   첫 부름에 dlsym 을 하지 않는다 (함수 ${got#ok })"
else echo "FAIL 첫 부름에 dlsym 을 하지 않는다"; printf '%s\n' "$got" | sed 's/^/     | /'; fail=1; fi

finish
