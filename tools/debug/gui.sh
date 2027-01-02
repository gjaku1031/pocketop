#!/bin/bash
# 앱에 pocketop 명령 하나를 adb 디버그 입구로 보내고 답 줄을 기다린다. 개발자 옵션이 켜져 있어야 받는다 (debug 종류도).
# 명령은 docs/COMMANDS.md, 진단 낱말(debug …)은 docs/DEBUGGING.md.
# usage: tools/debug/gui.sh "<명령>" [--until <정규식>] [--wait <초>]
#   예: tools/debug/gui.sh 'debug monitor'
#       tools/debug/gui.sh 'ubuntu replace stop' --until '…끝나는 줄…' --wait 1800
# 명령은 따옴표를 더 씌우지 않고 준다: adb 를 건너는 따옴표는 여기서 씌운다.
# --until: 답 뒤에도 앱 로그에 그 줄이 나올 때까지 기다린다. 앱이 죽으면 바로 멈춘다. --wait 기본 20초.
# 종료: 0 답을 받음(--until 이면 그 줄까지), 1 앱이 못 한다고 답함, 3 앱이 죽음, 4 시간 안에 안 나옴, 5 남이 폰을 쓰는 중.
# 답이 "보냄" 인 명령은 데스크탑의 프로세스(:gpu)에 넘겼다는 뜻이다. 한 일은 PocketopGui 줄에 나온다 (--until 로 기다릴 수 있다).
set -euo pipefail
# shellcheck source=tools/dev/adb-env.sh
. "$(dirname "$0")/../dev/adb-env.sh"
usage() { sed -n '4,6s/^# //p' "$0" >&2; exit 2; }
[ $# -ge 1 ] || usage
key=pocketop val=$1 until='' limit=20; shift
while [ $# -gt 0 ]; do
  [ $# -ge 2 ] || usage
  case $1 in --until) until=$2 ;; --wait) limit=$2 ;; *) usage ;; esac
  shift 2
done
[[ $limit =~ ^[1-9][0-9]*$ ]] || usage
[[ $val =~ [^[:space:]] && $val != *$'\n'* ]] || usage
# 잘못 씌운 따옴표는 값에 들어가 조용히 다른 명령이 된다
case $val in [\"\']*|*[\"\']) die "값 앞뒤의 따옴표는 뺀다: $val" ;; esac
rc=0; grep -qE -- "$until" <<< '' 2>/dev/null || rc=$?
[ "$rc" -le 1 ] || die "정규식이 아님: $until"
pick_device; need_free

now=$(a shell "date +'%m-%d %H:%M:%S.%N'" | tr -d '\r'); now=${now:0:18}
[ "${#now}" = 18 ] || die "폰 시각을 읽지 못함 ($serial)"
pid() { a shell "pidof $PKG || echo none" 2>/dev/null | tr -d '\r' | awk 'NF { print $1; exit }' || true; }
# 폰의 로그는 지우지 않고 보낸 뒤의 것만 읽는다
logs() { a shell "logcat -d -T '$now' -v time" 2>/dev/null | tr -d '\r' | grep -E '^[0-9-]+ [0-9:.]+ [A-Z]/Pocketop[A-Za-z]* *\(' || true; }
was=$(pid)
intent "$val"
end=$((SECONDS + limit)); reply=
while :; do
  lines=$(logs)
  if [ -z "$reply" ]; then
    got=$(grep -E "/Pocketop *\([ 0-9]*\): $key [^ ]* → " <<< "$lines" || true)
    if grep -E ' → (모르는 (명령|값|키):|쓰는 법:|실패:|Pocketop 화면 없음|폰 화면 없음)' <<< "$got"; then exit 1; fi
    if [ -n "$got" ]; then
      reply=$got; echo "$reply"
      [ -n "$until" ] || exit 0
    fi
  fi
  if [ -n "$until" ] && hit=$(grep -E -- "$until" <<< "$lines"); then echo "$hit"; exit 0; fi
  p=$(pid)   # 빈 값은 adb 가 잠깐 끊긴 것이다
  if [ "$was" = none ] || [ -z "$was" ]; then was=$p
  elif [ -n "$p" ] && [ "$p" != "$was" ]; then
    tail -15 <<< "$lines"
    echo "gui.sh: 앱이 죽음 (pid $was → $p). 까닭은 tools/debug/logs.sh" >&2; exit 3
  fi
  if [ "$SECONDS" -ge "$end" ]; then
    tail -15 <<< "$lines"
    echo "gui.sh: ${limit}초 안에 $([ -n "$reply" ] && echo "'$until' 줄" || echo "답")이 없음" >&2; exit 4
  fi
  sleep "${GUI_POLL:-1}"
done
