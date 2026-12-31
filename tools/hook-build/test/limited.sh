#!/bin/bash
# 명령을 한도 안에서 돌린다. 넘으면 그 안에서 돌던 프로그램마다 어디서 서 있는지(기다리는 자리, 시스템 콜, 되면 gdb 의 스택)를 찍고 모두 죽인 뒤 124 로 끝난다.
# 훅의 시험은 멎는 것을 잡는 시험이 많아, 한도가 없으면 CI 가 job 의 한도까지 아무 말 없이 서 있는다 (12-31 에 24분).
# timeout(1) 은 까닭을 남기지 않아 쓰지 않는다. 명령은 새 세션에서 돈다: 안에서 뒤로 돌린 것까지 찾아 죽인다.
# usage: tools/hook-build/test/limited.sh <초> <명령> [인자…]   끝 코드는 명령의 것 (tools/guest-bin/test.sh 가 부른다)
#        tools/hook-build/test/limited.sh --selftest
set -uo pipefail

# 남의 프로세스의 스택은 root 만 볼 수 있는 기계가 많다 (CI 기계는 암호 없는 sudo 가 된다). 안 되면 있는 만큼만
root() { if [ "$(id -u)" != 0 ] && sudo -n true 2>/dev/null; then sudo -n "$@"; else "$@"; fi; }

# 그 세션의 프로세스 번호들 (/proc 만 읽는다: 시험용 가상 머신에는 ps 가 없을 수 있다)
members() {
  local d rest
  for d in /proc/[0-9]*; do
    rest=$(cat "$d/stat" 2>/dev/null) || continue
    rest=${rest##*) }   # 이름 뒤: 상태 부모 무리 세션 …
    # shellcheck disable=SC2086  # 낱말로 가른다
    set -- "$1" $rest
    if [ "${5:-}" = "$1" ]; then echo "${d#/proc/}"; fi
  done
}

where() { # where <세션>
  local p
  for p in $(members "$1"); do
    echo "  -- $p $(tr '\0' ' ' < "/proc/$p/cmdline" 2>/dev/null | cut -c1-200)"
    echo "     $(grep -E '^State' "/proc/$p/status" 2>/dev/null)  기다리는 자리: $(cat "/proc/$p/wchan" 2>/dev/null)  시스템 콜: $(root cat "/proc/$p/syscall" 2>/dev/null)"
    case $(cat "/proc/$p/comm" 2>/dev/null) in bash|sh|sleep|"") continue ;; esac
    if command -v gdb > /dev/null; then
      root gdb -p "$p" -batch -ex 'thread apply all bt 25' < /dev/null 2>/dev/null | grep -E '^(#|Thread)' | cut -c1-200 | sed 's/^/     /'
    fi
    # gdb 가 없거나 기호가 없어도 가를 수 있게: 모든 구간과, 스택에 남은 것 가운데 명령을 가리키는 값 (파일+자리. 돌아갈 곳의 후보다)
    root cat "/proc/$p/maps" 2>/dev/null | sed 's/^/     /'
    root python3 - "$p" <<'PY' 2>/dev/null
import re, struct, sys
pid = sys.argv[1]
maps = []
for line in open(f"/proc/{pid}/maps"):
    m = re.match(r"(\w+)-(\w+) (\S+) (\w+) \S+ \S+ *(.*)", line)
    maps.append((int(m[1], 16), int(m[2], 16), m[3], int(m[4], 16), m[5]))
sp, pc = (int(x, 16) for x in open(f"/proc/{pid}/syscall").read().split()[-2:])
def name(at):
    for a, b, mode, off, path in maps:
        if a <= at < b and "x" in mode: return f"{path.rsplit('/', 1)[-1]}+{at - a + off:#x}"
end = next(b for a, b, *_ in maps if a <= sp < b)
mem = open(f"/proc/{pid}/mem", "rb", 0); mem.seek(sp)
data = mem.read(min(end - sp, 65536))
print("     명령:", name(pc))
found = [name(v) for (v,) in struct.iter_unpack("<Q", data[:len(data) // 8 * 8])]
print("     스택:", " ".join([f for f in found if f][:40]))
PY
  done
}

limited() {
  local limit=$1 pid i; shift
  setsid "$@" & pid=$!
  for ((i = 0; i < limit * 5; i++)); do
    if ! kill -0 "$pid" 2>/dev/null; then wait "$pid"; return; fi
    sleep 0.2
  done
  echo "FAIL ${limit}초 안에 끝나지 않음: $*"
  where "$pid"
  # shellcheck disable=SC2046  # 번호마다 한 낱말
  kill -9 $(members "$pid") 2>/dev/null
  wait "$pid" 2>/dev/null
  return 124
}

if [ "${1:-}" = --selftest ]; then
  bad=0
  eq() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: $2 (바라는 것 $3)"; bad=1; fi; }
  limited 5 true; eq "끝 코드 0" $? 0
  limited 5 bash -c 'exit 7'; eq "끝 코드 7" $? 7
  out=$(limited 1 bash -c 'trap "" TERM; sleep 987 & cat /dev/zero > /dev/null'); eq "넘으면 124" $? 124
  eq "돌던 것을 찍는다" "$(grep -c -- '-- [0-9]* \(sleep 987\|cat /dev/zero\) $' <<< "$out")" 2
  sleep 0.2; eq "TERM 을 무시해도, 뒤로 돌린 것도 남지 않는다" "$(pgrep -cxf 'sleep 987')" 0
  exit "$bad"
fi
[ $# -ge 2 ] || { echo "usage: limited.sh <초> <명령> [인자…]" >&2; exit 2; }
limited "$@"
