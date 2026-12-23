#!/bin/bash
# Pocketop 폰 출력: 폰 화면을 데스크탑의 둘째 출력(KWin 의 WL-1)으로 쓴다. 원본: 저장소 guest/assets/linux/pocketop-phone-output.sh (앱이 켤 때마다 덮어씀)
# usage: pocketop-phone-output on | off | boot | layout
#   on      WL-1 을 켠다. 처음 켤 때만 모니터(WL-0) 아래 가운데에 놓는다: 그 뒤의 자리는 쓰는 사람이 KDE 의
#           시스템 설정 › 디스플레이 구성에서 끌어 정한 그대로다 (KWin 이 기억한다). 배치를 지켜보는 일도 시작한다
#   off     WL-1 을 끄고 지켜보기를 멈춘다
#   boot    KWin 이 뜨기를 기다려 WL-1 을 꺼 둔다 (pocketop-kwin 이 KWin 을 띄우며 뒤에서 부른다). KWin 은 처음 보는 출력과
#           지난번에 켠 채 끝난 출력을 켠 채로 시작한다: 그대로 두면 데스크탑의 창이 보이지 않는 폰 쪽에 열릴 수 있다
#   layout  지금 배치 한 줄: "모니터x 모니터y 모니터너비 모니터높이 폰x 폰y 폰너비 폰높이 켜짐(1|0)". 좌표는 KWin 전체 좌표
# 배치는 $XDG_RUNTIME_DIR/phone-output.layout 에도 적는다 (바뀔 때만): 앱이 읽어 마우스를 두 화면 사이로 넘긴다.
# 데스크탑(KWin)은 `--output-count 2` 로 떠 있어야 한다 (pocketop-desktop.sh, POCKETOP_PHONE_OUTPUT).
set -u
export WAYLAND_DISPLAY=wayland-1 QT_QPA_PLATFORM=wayland
MAIN=WL-0 PHONE=WL-1
RUN=${XDG_RUNTIME_DIR:-/run/pocketop}
FILE=$RUN/phone-output.layout PID=$RUN/phone-output.pid
PLACED=${XDG_CONFIG_HOME:-$HOME/.config}/pocketop/phone-output-placed

# 데스크탑이 없으면 부르지 않는다 (kscreen-doctor 는 붙을 곳이 없으면 abort 한다)
doctor() { [ -S "$RUN/$WAYLAND_DISPLAY" ] && timeout 10 kscreen-doctor "$@"; }

# kscreen-doctor -j 의 출력 둘을 한 줄로. 크기는 논리 크기(모드 ÷ 배율, 옆으로 돌렸으면 가로세로 바꿈)
layout() {
  doctor -j 2>/dev/null | python3 -c '
import json, sys
main, phone = sys.argv[1], sys.argv[2]
try: outs = {o.get("name"): o for o in json.load(sys.stdin).get("outputs", [])}
except Exception: sys.exit(1)
def rect(o):
    w, h = o["size"]["width"], o["size"]["height"]
    s = o.get("scale") or 1
    return o["pos"]["x"], o["pos"]["y"], round(w / s), round(h / s)
if main not in outs or phone not in outs: sys.exit(1)
m, p = rect(outs[main]), rect(outs[phone])
print(*m, *p, 1 if outs[phone].get("enabled") else 0)
' "$MAIN" "$PHONE"
}

# 바뀌었을 때만 고쳐 쓴다 (읽는 쪽이 반쯤 쓴 줄을 보지 않게 이름 바꾸기로)
publish() {
  local now; now=$(layout) || return 1
  [ "$now" = "$(cat "$FILE" 2>/dev/null)" ] && return 0
  printf '%s\n' "$now" > "$FILE.tmp" && mv "$FILE.tmp" "$FILE"
}

stop_watch() {
  local p; p=$(cat "$PID" 2>/dev/null) || return 0
  rm -f "$PID"
  # 우리가 띄운 지켜보기인지 이름으로 확인한 뒤에만 끝낸다 (번호가 다른 프로세스에 다시 쓰였을 수 있다)
  [ -n "$p" ] && grep -qs pocketop-phone-output "/proc/$p/cmdline" && kill "$p" 2>/dev/null
  return 0
}

# 켜기·끄기·boot 는 한 번에 하나: boot 가 끄는 일이 뒤이어 온 켜기를 덮지 않게, 잇달아 누른 켜기와 끄기가 온 차례대로 되게
case "${1:-}" in on|off|boot) exec 9> "$RUN/phone-output.lock"; flock -w 40 9 ;; esac

case "${1:-}" in
  on)
    doctor "output.$PHONE.enable" >/dev/null 2>&1 || { echo "pocketop-phone-output: could not turn on $PHONE (is the desktop running with two outputs?)" >&2; exit 1; }
    if [ ! -e "$PLACED" ]; then
      # 처음: 모니터 아래 가운데
      if read -r mx my mw mh _ _ pw _ _ < <(layout); then
        doctor "output.$PHONE.position.$((mx + (mw - pw) / 2)),$((my + mh))" >/dev/null 2>&1
        mkdir -p "$(dirname "$PLACED")" && : > "$PLACED"
      fi
    fi
    publish || { echo "pocketop-phone-output: no $PHONE output (the desktop did not start with two outputs)" >&2; exit 1; }
    stop_watch
    # 지켜보기: 쓰는 사람이 KDE 설정에서 자리를 바꾸면 1초 안에 앱이 안다. 데스크탑(KWin)이 사라지면 끝난다
    ( exec -a pocketop-phone-output-watch bash -c 'while sleep 1; do "$0" watch-once || exit 0; done' "$0" ) >/dev/null 2>&1 9>&- &
    echo $! > "$PID"
    ;;
  watch-once) publish ;;
  off)
    stop_watch
    doctor "output.$PHONE.disable" >/dev/null 2>&1
    publish
    ;;
  boot)
    stop_watch
    rm -f "$FILE"   # 앞 데스크탑의 배치
    for _ in $(seq 150); do
      doctor "output.$PHONE.disable" >/dev/null 2>&1 && publish && exit 0
      sleep 0.2
    done
    echo "pocketop-phone-output: could not turn off $PHONE at start" >&2
    exit 1
    ;;
  layout) layout ;;
  *) echo "usage: pocketop-phone-output on|off|boot|layout" >&2; exit 2 ;;
esac
