# shellcheck shell=bash
# 컨테이너 안의 시험(menu-hangul.sh, browser.sh)이 세션 안에서 읽는다: 화면 없는 KWin·plasmashell 을 켜고 끄기, 창 보기
# shellcheck disable=SC2034  # 읽는 쪽이 쓰고 바꾼다
printf '%s\n' "$DBUS_SESSION_BUS_ADDRESS" > "$XDG_RUNTIME_DIR/pocketop-session-bus"
export -p > "$XDG_RUNTIME_DIR/pocketop-session-env"
eq() { if [[ $2 == "$3" ]]; then echo "ok   $1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$2" "$3"; fi; }
until_() { local end=$((SECONDS + $1)); shift; until "$@"; do (( SECONDS < end )) || return 1; sleep 0.3; done; }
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
