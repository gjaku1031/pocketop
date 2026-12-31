#!/bin/bash
# 시그널 처리기에서 프로그램을 띄우거나 파일을 여는 프로그램이 훅 안의 malloc 과 자물쇠에 걸려 멎거나 죽지 않는지 시험 (pocketop/signal-room.c, docs/UPSTREAM.md U-29).
# 뒤는 인자·환경·오류 값이 훅 없이 띄운 것과 같은지 본다: 훅은 새 프로그램의 인자와 환경을 새로 만든다 (exec-show.c). 임시 rootfs 는 rootfs.sh 가 만든다.
# usage: tools/hook-build/test/exec-signal-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
set -euo pipefail
# shellcheck source=tools/hook-build/test/rootfs.sh
. "$(dirname "$0")/rootfs.sh"
make_root
mkdir -p "$root/etc" "$root/w/d" "$root/var/lib"; echo f > "$root/w/f"; echo "nameserver 127.0.0.1" > "$root/etc/resolv.conf"
cp -L /usr/bin/true "$root/usr/bin/"
gcc -O2 -Wall -rdynamic -o "$root/usr/bin/exec-signal-test" "$here/exec-signal-test.c" -lpthread
gcc -O2 -Wall -o "$root/usr/bin/exec-show" "$here/exec-show.c"
gcc -O2 -static -DNO_LINK -o "$t/android-filter" "$here/android-filter.c"
binds=
for i in $(seq 0 99); do
  n=$(printf %02d "$i"); mkdir -p "$t/bound/$n" "$root/w/b$n"; echo f > "$t/bound/$n/f"; ln -s f "$t/bound/$n/l"
  binds+="${binds:+|}$t/bound/$n:/w/b$n"
done

wrap=("$t/android-filter")   # 하드 링크를 막아야 훅이 흉내 낸다 (폰의 SELinux)
outer=(timeout -s KILL 60)
# safe <이름> <일>
safe() {
  # 파일로 받는다: 멎은 자식이 남아 파이프를 쥐고 있을 수 있다
  local got rc=0; in_guest /usr/bin/exec-signal-test "$2" >"$t/got" 2>&1 || rc=$?
  got=$(cat "$t/got")
  if [ "$rc" = 0 ] && [[ $got =~ ^ok\ [1-9] ]]; then echo "ok   처리기에서: $1"
  else echo "FAIL 처리기에서: $1"; printf '%s\n' "${got:-멎음 (끝 코드 $rc)}" | sed 's/^/     | /'; fail=1; fi
}
for f in execve execv execl execle; do safe "$f" "$f"; done
safe "자식을 만들어 프로그램 띄우기" report
safe "posix_spawn" spawn
safe "하드 링크의 표를 정리하는 link" compact
safe "DNS 로 돌린 소켓의 getpeername" dns-peer
safe "DNS 의 자물쇠를 쥔 순간의 fork" dns-fork
safe "exec 를 미리 해 보는 fork 도중에 프로그램 띄우기" rehearse
vars=(DDNATV_BINDS="$binds"); safe "묶은 폴더를 처음 지나는 stat" bound
vars=(); wrap=(); outer=()

# 훅 없이 띄운 것과 견준다. 경로는 상대 경로와 rootfs 의 진짜 경로: 훅이 없어도 닿는다. 훅이 더하는 변수는 보지 않는다
cd "$root/w"
cp ../usr/bin/exec-show show
printf '#!%s show\n' "$root/w/show" > script; printf '#!%s 딸린 인자\n' "$root/w/script" > nested
printf '#!/none\n' > no-interp; echo "보통 글" > text; chmod 755 script nested no-interp text; ln -s loop loop
program=$preload
shown() { # shown <함수> <꼴> <파일>
  { in_guest /usr/bin/exec-show "$@" 2>&1 || echo "실패 $?"; } | grep -E '^(인자|환경 (MINE|V[0-9]+|HUGE|HOME|이상한)|오류|끝|실패)' || true
}
# same <이름> <꼴> <파일…>: 함수마다, 파일마다
same() {
  local name=$1 shape=$2 how file bad=0 n=0 want got; shift 2
  for how in execve execv execvpe execl execle vfork spawn; do
    case $how-$shape in execl*-many) continue ;; esac
    for file in "$@"; do
      [ "$how$file" != execvpe./text ] || continue   # 셸에 넘긴다
      preload=; want=$(shown "$how" "$shape" "$file"); preload=$program; got=$(shown "$how" "$shape" "$file"); n=$((n + 1))
      if [ -z "$want" ] || [ "$want" != "$got" ]; then
        bad=1; echo "     | $how $shape $file"
        diff <(printf '%s\n' "$want") <(printf '%s\n' "$got") | cut -c1-200 | head -6 | sed 's/^/     | /' || true
      fi
    done
  done
  if [ "$bad" = 0 ]; then echo "ok   훅 없이와 같다: $name ($n)"; else echo "FAIL 훅 없이와 같다: $name"; fail=1; fi
}
same "인자와 환경" few ./show ./script ./nested
same "인자 5000개와 100 KB 하나" many ./show ./script
same "변수 3000개와 100 KB 하나" env ./show ./script
# 실행 권한이 없는 스크립트는 보지 않는다: 훅은 전부터 띄워 준다
same "오류 값" few ./none ./d ./no-interp ./text ./script/x ./loop
finish
