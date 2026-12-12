#!/bin/bash
# 데스크탑이 한 벌만 떠 있는지 센다. 둘이면 같은 설정 파일에 함께 써 상단바가 두 번씩 저장된다 (이슈 47). 폰에는 아무것도 보내지 않는다.
# usage: tools/debug/desktop-count.sh
# 종료: 0 하나씩, 1 둘 이상이거나 앞 데스크탑이 남긴 것이 있음, 3 데스크탑이 안 떠 있거나 덜 뜸.
set -euo pipefail
# shellcheck source=tools/dev/adb-env.sh
. "$(dirname "$0")/../dev/adb-env.sh"
[ $# -eq 0 ] || { sed -n '3s/^# //p' "$0" >&2; exit 2; }
pick_device
ps=$(a shell ps -A -o PID,PPID,ARGS | tr -d '\r')
[ -n "$ps" ] || die "폰이 답하지 않음 ($serial)"
# 프로그램 이름은 첫 낱말로 본다. 찾는 이름이 인자에 든 다른 프로세스(감싸는 셸 등)는 세지 않는다
awk '
  BEGIN { n = split("startplasma-wayland kwin_wayland plasmashell pulseaudio", want, " ") }
  { name = $3; sub(/.*\//, "", name); pids[name] = pids[name] " " $1; count[name]++
    # 띄운 쪽이 죽어 부모가 1 이 된 세션: 다음 데스크탑과 겹친다
    if (name == "startplasma-wayland" && $2 == 1) orphan = orphan " " $1 }
  END {
    for (i = 1; i <= n; i++) {
      w = want[i]; printf "%-20s %d %s\n", w, count[w], pids[w]
      if (count[w] > 1) many = 1
      if (!count[w]) none = 1
    }
    if (orphan) print "앞 데스크탑이 남긴 것:" orphan
    if (many || orphan) { print "두 벌"; exit 1 }
    if (none) { print "데스크탑이 없거나 덜 떴음"; exit 3 }
    print "한 벌"
  }' <<< "$ps"
