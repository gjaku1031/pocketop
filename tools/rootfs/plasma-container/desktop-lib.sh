# shellcheck shell=bash
# 컨테이너 안의 시험(desktop-ext.sh, ext-keys.sh 등)이 세션 안에서 읽는다: 화면 없는 KWin·plasmashell 을 켜고 끄기, 확장의 프로그램 돌리기, 창과 바탕 보기
# shellcheck disable=SC2034  # 읽는 쪽이 쓰고 바꾼다
printf '%s\n' "$DBUS_SESSION_BUS_ADDRESS" > "$XDG_RUNTIME_DIR/pocketop-session-bus"
export -p > "$XDG_RUNTIME_DIR/pocketop-session-env"
UP=1
eq() { if [[ $2 == "$3" ]]; then echo "ok   $1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$2" "$3"; fi; }
until_() { local end=$((SECONDS + $1)); shift; until "$@"; do (( SECONDS < end )) || return 1; sleep 0.3; done; }
EXT=/ext   # 확장의 묶음들이 있는 폴더
# 확장의 프로그램을 엔진과 같은 환경으로 (규격 4.2)
run() { # run <확장> <때> <명령…>
  local id=$1 action=$2; shift 2
  mkdir -p "$HOME/.config/pocketop/ext/$id" "$HOME/.local/state/pocketop/ext/$id"
  (cd "$EXT/$id" && env POCKETOP_EXT_ID="$id" POCKETOP_EXT_DIR="$EXT/$id" POCKETOP_EXT_CONFIG="$HOME/.config/pocketop/ext/$id" \
    POCKETOP_EXT_STATE="$HOME/.local/state/pocketop/ext/$id" POCKETOP_DESKTOP_UP=$UP POCKETOP_ACTION="$action" PATH="$EXT/$id/bin:$PATH" "$@")
}
mkdir -p /opt/pocketop/bin
# shellcheck disable=SC2016  # 만드는 명령이 푼다
# 내놓은 명령 (규격 4.1): 부른 확장은 BY 에 남는다 (ext_engine.py 의 offer_commands)
command_() { { echo '#!/bin/bash'; declare -f run; printf 'case " %s ${POCKETOP_EXT_BY:-} " in *" ${POCKETOP_EXT_ID:-%s} "*) ;; *) export POCKETOP_EXT_BY="${POCKETOP_EXT_BY:+$POCKETOP_EXT_BY }$POCKETOP_EXT_ID" ;; esac\n' "$1" "$1"; printf 'UP=1 EXT=/ext\nrun %s "" %s "$@"\n' "$1" "$1"; } > "/opt/pocketop/bin/$1"; chmod +x "/opt/pocketop/bin/$1"; }
gone() { ! pgrep -x "$1" > /dev/null; }
ready() { [ "$(qdbus6 org.kde.plasmashell /PlasmaShell org.kde.PlasmaShell.evaluateScript 'print(desktops().length > 0)' 2>/dev/null)" = true ]; }
up() {
  (unset WAYLAND_DISPLAY QT_QPA_PLATFORM; KWIN_WAYLAND_NO_PERMISSION_CHECKS=1 KWIN_COMPOSE=Q exec kwin_wayland --virtual --socket wayland-5 --no-lockscreen) >> /out/kwin.log 2>&1 &
  until_ 20 test -S "$XDG_RUNTIME_DIR/wayland-5"; sleep 2
  kbuildsycoca6 > /dev/null 2>&1
  plasmashell --no-respawn >> /out/plasmashell.log 2>&1 &
  until_ 30 ready; sleep "${SETTLE:-8}"; }
down() { pkill -x plasmashell; until_ 10 gone plasmashell; pkill -x kwin_wayland; until_ 10 gone kwin_wayland; rm -f /tmp/xdg/wayland-5 /tmp/xdg/wayland-5.lock; }
N=0
kjs() { # kjs <글>: KWin 안에서 돌리고 print 한 것을 낸다
  local f=/tmp/kjs.js id at; N=$((N + 1)); printf '%s\nprint("kjs-end");' "$1" > $f
  at=$(wc -l < /out/kwin.log)
  id=$(qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.loadScript $f "kjs$N.$RANDOM")
  qdbus6 org.kde.KWin "/Scripting/Script$id" org.kde.kwin.Script.run > /dev/null
  for _ in $(seq 20); do tail -n +$((at + 1)) /out/kwin.log | grep -q kjs-end && break; sleep 0.1; done
  qdbus6 org.kde.KWin "/Scripting/Script$id" org.kde.kwin.Script.stop > /dev/null
  tail -n +$((at + 1)) /out/kwin.log | sed -n 's/^js: OUT //p'
}
# 창마다 class:보임/내림, 앞인 창에는 *
wins() { kjs 'workspace.stackingOrder.filter(w => w.normalWindow).forEach(w => print("OUT", w.resourceClass + ":" + (w.minimized ? "down" : "up") + (w === workspace.activeWindow ? "*" : "")));' | sort | paste -sd' '; }
has_win() { wins | grep -qF "$1"; }
key() { # key <항목.desktop>: 등록된 키의 수
  gdbus call --session --dest org.kde.kglobalaccel --object-path /kglobalaccel --method org.kde.KGlobalAccel.shortcut "['$1', '_launch', '', '']" | tr -dc '0-9'; }
paste_key() { kreadconfig6 --file kglobalshortcutsrc --group plasmashell --key show-on-mouse-pos | cut -d, -f1; }
wall() { qdbus6 org.kde.plasmashell /PlasmaShell org.kde.PlasmaShell.evaluateScript 'var d = desktops()[0]; d.currentConfigGroup = ["Wallpaper", "org.kde.color", "General"]; print(d.wallpaperPlugin + (d.wallpaperPlugin === "org.kde.color" ? " " + d.readConfig("Color") : ""))'; }
