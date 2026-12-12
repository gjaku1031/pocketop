#!/bin/bash
# 폰 하나를 여럿이 쓸 때의 잠금. 기기마다 따로다. 혼자 쓰면 몰라도 된다: 잠금이 없으면 도구는 그냥 돈다.
# usage: tools/dev/phone-lock.sh take <이름> <무엇을 하는지…>   잡기. 남이 쥐었으면 1
#        tools/dev/phone-lock.sh release <이름>                 풀기 (내 것만)
#        tools/dev/phone-lock.sh who                            쥔 쪽. 없으면 1
# 잡은 뒤에는 도구마다 POCKETOP_LOCK_OWNER=<이름> 을 준다. 다른 이름이거나 없으면 폰에 보내는 도구가 종료 5 로 멈춘다.
# 기기를 정하는 법은 tools/dev/adb-env.sh.
set -euo pipefail
# shellcheck source=tools/dev/adb-env.sh
. "$(dirname "$0")/adb-env.sh"
usage() { sed -n '3,5s/^# //p' "$0" >&2; exit 2; }
cmd=${1:-}; me=${2:-}
case $cmd in
  take) [ $# -ge 3 ] || usage ;;
  release) [ $# -eq 2 ] || usage ;;
  who) [ $# -eq 1 ] || usage ;;
  *) usage ;;
esac
[[ $me != *[[:space:]]* ]] || die "이름에 빈칸은 안 됨: '$me'"
pick_device; lock_path
owner=; [ ! -e "$lock" ] || read -r owner _ < "$lock" || true
case $cmd in
  take)
    shift 2; mkdir -p "$(dirname "$lock")"
    if (set -C; echo "$me $*" > "$lock") 2>/dev/null; then echo "잡음: $me $*"; exit 0; fi
    [ "$owner" = "$me" ] || die "이미 잠김: $(cat "$lock")"
    echo "이미 내 잠금: $(cat "$lock")" ;;
  release)
    [ -e "$lock" ] || { echo "잠금 없음"; exit 0; }
    [ "$owner" = "$me" ] || die "내 잠금이 아님: $(cat "$lock")"
    rm "$lock"; echo "풀음" ;;
  who) if [ -e "$lock" ]; then cat "$lock"; else echo "없음"; exit 1; fi ;;
esac
