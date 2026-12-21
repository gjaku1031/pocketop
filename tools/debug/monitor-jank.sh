#!/bin/bash
# usage: monitor-jank.sh [초] [--mouse]  — 모니터 기준 끊김: 지금부터 [초](기본 30) 동안의 wayland.log pace 줄을 모아 합친다
#        monitor-jank.sh --last N        — 기다리지 않고 이미 쌓인 마지막 N 묶음(10초씩)
# 모니터에 움직이는 화면이 떠 있어야 한다: 데스크탑 브라우저의 testufo.com 같은 것.
# 기기를 정하는 법은 tools/dev/adb-env.sh. release 종류에서는 다 잰 뒤 앱에 로그를 복사해 달라고 명령을 보낸다: 모니터 화면이 한 번 깜빡인다.
# 재는 동안 마우스·키보드는 건드리지 않는다 (마우스가 움직이면 게스트가 호버에 화면을 다시 그려 다른 조건이 된다, F-23).
# --mouse: 마우스를 움직일 때의 끊김 (#187). `pocketop "debug mouse circle <안정초+초+2>"` 를 보내 Pocketop 이 진짜 마우스가 들어오는 입구로
#   원을 그리게 하고, 인텐트가 모니터 Surface 를 한 번 내렸다 올리는 동안(MOUSE_SETTLE, 기본 10초)을 버린 뒤부터 잰다.
# 수는 화면 레이어의 release fence 로 본 것이고, 그 10초에 fence 가 모니터 vsync 격자에 놓였을 때만 믿는다 —
# 아니면 `끊김 모름` 이라고 적는다. 읽는 법: docs/DEBUGGING.md.
# 종료 코드: 0 = 믿는 10초 줄로 잼, 3 = 못 잼 (믿는 줄 0 — 출력의 0 은 끊김 없음이 아니다, #157), 2 = 잘못 부름.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
# shellcheck source=tools/dev/adb-env.sh
. "$here/../dev/adb-env.sh"
pick_device
# --mouse 만 폰에 명령을 보낸다. 그 밖에는 로그를 읽기만 한다
for x in "$@"; do if [ "$x" = --mouse ]; then need_free; fi; done
log=gui/wayland.log
if [ "${1:-}" = --last ]; then
  app_files_ready
  app_cat "$log" | tr -d '\r' | python3 "$here/pace-jank.py" --last "${2:?--last N}"
  exit
fi
mouse=0
args=()
for x in "$@"; do
  if [ "$x" = --mouse ]; then mouse=1; else args+=("$x"); fi
done
secs=${args[0]:-30}
settle=${MOUSE_SETTLE:-10}
if ! [[ $secs =~ ^[0-9]+$ ]] || [ "$secs" -lt 10 ]; then
  echo "monitor-jank.sh: 초는 10 이상의 수 (pace 줄은 10초마다 나온다)" >&2; exit 2
fi
secs=$((10#$secs))   # 08 같은 값을 산술에서 8진수로 읽지 않게
if [ "$mouse" = 1 ]; then
  if ! [[ $settle =~ ^[0-9]+$ ]] || [ "$settle" -gt 60 ]; then echo "monitor-jank.sh: MOUSE_SETTLE 은 0~60" >&2; exit 2; fi
  # 원 그리기는 600초까지 (MouseCircle.MAX_SECONDS)
  settle=$((10#$settle))   # 08 같은 값을 8진수로 읽지 않게
  if [ $((settle + secs + 2)) -gt 600 ]; then echo "monitor-jank.sh: --mouse 는 MOUSE_SETTLE+초가 598 이하 (원 그리기는 600초까지)" >&2; exit 2; fi
  circle=$((settle + secs + 2))
  # 이 뒤의 logcat 만 본다 (폰 로그는 지우지 않는다)
  t0=$(a shell date +'%m-%d\ %H:%M:%S.000' | tr -d '\r')
  intent "debug mouse circle $circle"
  echo "monitor-jank.sh: 조건 = 마우스 움직임(자동): gui \"mouse circle $circle\" (반지름 300px, 초당 1바퀴). ${settle}초 버리고 잰다 — 진짜 마우스는 건드리지 않는다 (움직이면 원이 멈춘다)" >&2
  sleep "$settle"
fi
# release 종류는 로그를 볼 때마다 인텐트를 보내야 하고 그때마다 모니터 화면이 다시 붙는다. 그래서 앞 줄 수를 세지 않고 끝의 묶음만 본다
if has_run_as; then app_via=run-as; n=$(app_sh "wc -l $log" | awk '{print $1}'); else app_via=copy n=0; fi
if ! [[ $n =~ ^[0-9]+$ ]]; then echo "monitor-jank.sh: wayland.log 를 못 읽음 (모니터 앱이 데스크탑인지 확인)" >&2; exit 1; fi
echo "monitor-jank.sh: ${secs}초 기다림 ($([ "$app_via" = copy ] && echo "release 종류: 마지막 $((secs / 10)) 묶음" || echo "wayland.log $n 줄부터"))" >&2
sleep $((secs + 1))
if [ "$mouse" = 1 ]; then
  echo "조건: 마우스 움직임(자동, mouse circle ${circle}초)"
  # 원이 재는 구간을 다 덮었나: 끝 줄은 재기가 끝난 1초쯤 뒤에 나온다
  sleep 2
  lines=$(a shell "logcat -d -T '$t0' -s Pocketop" 2>/dev/null | tr -d '\r' | grep -E 'gui mouse → |mouse circle (끝|멈춤)' || true)
  while IFS= read -r l; do if [ -n "$l" ]; then echo "   $l"; fi; done <<<"$lines"
  grep -q 'mouse circle 끝' <<<"$lines" || echo "   경고: 'mouse circle 끝' 줄이 없다 — 중간에 멈췄거나(진짜 마우스·포커스 잃음·mouse stop) 이 명령이 없는 빌드"
fi
rc=0
if [ "$app_via" = copy ]; then
  app_files_ready
  app_cat "$log" | tr -d '\r' | python3 "$here/pace-jank.py" --last "$((secs / 10))" || rc=$?
else
  app_cat "$log" | tail -n "+$((n + 1))" | tr -d '\r' | python3 "$here/pace-jank.py" || rc=$?
fi
# 3 = 믿는 10초 줄이 없음: 0 을 성공으로 읽지 않게 (#157)
if [ "$rc" = 3 ]; then
  echo "monitor-jank.sh: 못 잼 (종료 3) — 모니터 앱이 데스크탑이고 움직이는 화면(testufo·영상)이 떠 있는지 본 뒤 다시" >&2
fi
exit "$rc"
