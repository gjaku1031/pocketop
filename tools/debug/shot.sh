#!/bin/bash
# 폰이나 모니터의 화면을 PNG 로 떠 온다.
# usage: tools/debug/shot.sh phone|monitor [파일]   (기본 ~/.cache/pocketop/shot/<화면>-<시각>.png)
set -euo pipefail
# shellcheck source=tools/dev/adb-env.sh
. "$(dirname "$0")/../dev/adb-env.sh"
case "${1:-} $#" in 'phone 1'|'phone 2'|'monitor 1'|'monitor 2') ;; *) sed -n '3s/^# //p' "$0" >&2; exit 2 ;; esac
pick_device
out=${2:-$HOME/.cache/pocketop/shot/$1-$(date +%y%m%d-%H%M%S).png}
# 번호는 기기마다 다르다. 폰은 HWC display 0, 모니터는 그 밖의 첫 화면
id=$(a shell dumpsys SurfaceFlinger --display-id | tr -d '\r' | awk -v w="$1" '/^Display [0-9]+ \(HWC display/ && (/HWC display 0\)/ == (w == "phone")) { print $2; exit }')
[ -n "$id" ] || die "$1 화면이 없음 (모니터가 꽂혀 있나)"
mkdir -p "$(dirname "$out")"
a exec-out screencap -p -d "$id" > "$out"
[ "$(head -c 4 "$out" | tail -c 3)" = PNG ] || { rm -f "$out"; die "화면을 뜨지 못함 (화면 $id)"; }
echo "$out"
