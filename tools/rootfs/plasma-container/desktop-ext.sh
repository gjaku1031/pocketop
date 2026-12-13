#!/bin/bash
# 컨테이너 안 (tools/rootfs/desktop-ext-test.sh 가 부른다): 화면 없는 KWin 위에 /ext 의 확장을 깔고, 쓰고, 지운다. 줄마다 ok 나 FAIL
set -u
export HOME=/root XDG_RUNTIME_DIR=/tmp/xdg LANG=C.UTF-8 XDG_CURRENT_DESKTOP=KDE XDG_MENU_PREFIX=plasma-
export WAYLAND_DISPLAY=wayland-5 QT_QPA_PLATFORM=wayland GDK_BACKEND=wayland
APPS=/root/.local/share/applications
if [ "${1:-}" != in ]; then
  mkdir -p ~/.config "$XDG_RUNTIME_DIR"; chmod 700 "$XDG_RUNTIME_DIR"
  # 화면 변수는 세션 밖에서: D-Bus 가 띄우는 kactivitymanagerd 도 받아야 plasmashell 이 바탕화면을 만든다
  dbus-run-session -- bash "$0" in
  chmod -R a+rwX /out
  exit
fi
printf '%s\n' "$DBUS_SESSION_BUS_ADDRESS" > "$XDG_RUNTIME_DIR/deck-session-bus"
export -p > "$XDG_RUNTIME_DIR/deck-session-env"
UP=1
eq() { if [[ $2 == "$3" ]]; then echo "ok   $1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$2" "$3"; fi; }
until_() { local end=$((SECONDS + $1)); shift; until "$@"; do (( SECONDS < end )) || return 1; sleep 0.3; done; }
# 확장의 프로그램을 엔진과 같은 환경으로 (규격 4.2)
run() { # run <확장> <때> <명령…>
  local id=$1 action=$2; shift 2
  mkdir -p "$HOME/.config/pocketop/ext/$id" "$HOME/.local/state/pocketop/ext/$id"
  (cd "/ext/$id" && env POCKETOP_EXT_ID="$id" POCKETOP_EXT_DIR="/ext/$id" POCKETOP_EXT_CONFIG="$HOME/.config/pocketop/ext/$id" \
    POCKETOP_EXT_STATE="$HOME/.local/state/pocketop/ext/$id" POCKETOP_DESKTOP_UP=$UP POCKETOP_ACTION="$action" PATH="/ext/$id/bin:$PATH" "$@")
}
mkdir -p /opt/pocketop/bin
command_() { { echo '#!/bin/bash'; declare -f run; printf 'UP=1\nrun %s "" %s "$@"\n' "$1" "$1"; } > "/opt/pocketop/bin/$1"; chmod +x "/opt/pocketop/bin/$1"; }
gone() { ! pgrep -x "$1" > /dev/null; }
ready() { [ "$(qdbus6 org.kde.plasmashell /PlasmaShell org.kde.PlasmaShell.evaluateScript 'print(desktops().length > 0)' 2>/dev/null)" = true ]; }
up() {
  (unset WAYLAND_DISPLAY QT_QPA_PLATFORM; KWIN_COMPOSE=Q exec kwin_wayland --virtual --socket wayland-5 --no-lockscreen) >> /out/kwin.log 2>&1 &
  until_ 20 test -S "$XDG_RUNTIME_DIR/wayland-5"; sleep 2
  kbuildsycoca6 > /dev/null 2>&1
  plasmashell --no-respawn >> /out/plasmashell.log 2>&1 &
  until_ 30 ready; sleep 8; }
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
ALT_T=134217812 F12=16777275
T=desktop-terminal
command_ $T

# ---------- 1. 바탕 터미널 ----------
up
eq "깔기 전: 기본 그림, KDE 의 ⌘V" "org.kde.image Meta+V" "$(wall) $(paste_key)"
t_install() { run $T install ./install.sh && run $T install ./reload.sh; }
t_remove() { run $T uninstall ./uninstall.sh
  rm -rf /root/.local/share/kwin/scripts/pocketop-desktop-terminal; rm -f /root/.local/share/applications/pocketop-terminal.desktop
  run $T uninstall ./reload.sh; }
t_key() { key pocketop-terminal.desktop; }
t_install; (run $T "" $T run > /out/terminal.log 2>&1 &)
run $T "" $T setup
until_ 20 has_win deck.desktop-term
eq "창: 최대화, 아래, 테두리 없음, 작업 표시줄에서 뺌" "3 true true true" \
  "$(kjs 'workspace.stackingOrder.filter(w => w.resourceClass === "deck.desktop-term").forEach(w => print("OUT", w.maximizeMode, w.keepBelow, w.noBorder, w.skipTaskbar));')"
sleep 2; eq "Alt+T 등록, ⌘V 풀림, 단색 바탕" "$ALT_T none org.kde.color 40,44,52" "$(t_key) $(paste_key) $(wall)"
(ghostty --gtk-single-instance=false --class=a.other > /dev/null 2>&1 &); until_ 15 has_win a.other
sleep 3; a=$(date +%s%3N); run $T "" $T toggle; b=$(($(date +%s%3N) - a))
eq "부르면 다른 창이 내려간다" "a.other:down deck.desktop-term:up*" "$(wins)"
echo "(toggle 이 끝나기까지 ${b}ms)"
run $T "" $T toggle; eq "한 번 더: 되돌린다" "a.other:up* deck.desktop-term:up" "$(wins)"
set_() { run $T "" env POCKETOP_SETTING="$1" POCKETOP_VALUE="$2" $T apply; sleep 2; }
set_ key f12; a=$(t_key); set_ key none; a="$a/$(t_key)"; set_ key alt-t
eq "단축키 바꾸기: F12, 없음, Alt+T" "$F12//$ALT_T" "$a/$(t_key)"
pid=$(pgrep -f -- "--class=deck.desktop-term ")
set_ color black; eq "색: 바탕도 같이, 터미널은 그대로 떠 있다" "org.kde.color 0,0,0 $pid" "$(wall) $(pgrep -f -- '--class=deck.desktop-term ')"
# 첫 명령: 설정값에 따옴표와 = 가 있어도 그대로 돈다
python3 -c 'import json; print(json.dumps({"command": "echo \"a = b\" > /tmp/first-ran; sleep 1", "font-size": 15}))' > ~/.config/pocketop/ext/$T/settings.json
pkill -f -- '--class=deck.desktop-term '; sleep 3
run $T "" $T toggle; until_ 15 test -s /tmp/first-ran
eq "꺼진 뒤 부르면 다시 뜨고, 처음 명령이 돈다" "a = b" "$(cat /tmp/first-ran 2>&1)"
eq "글꼴 크기" "font-size = 15" "$(grep font-size ~/.local/state/pocketop/ext/$T/ghostty.conf)"
sleep 10; t_remove; sleep 14
eq "켜진 채 지우기: 창·단축키·⌘V·바탕이 깔기 전으로" "a.other:up* /  / Meta+V / org.kde.image" "$(wins) / $(t_key) / $(paste_key) / $(wall)"
eq "남은 것 없음" "false 0 0" "$(qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.isScriptLoaded pocketop-desktop-terminal) $(grep -c DeckDesktopTerm ~/.config/kglobalshortcutsrc) $(find ~/.local/state/pocketop/ext/$T -type f | wc -l)"
t_install; run $T "" $T setup; sleep 14; eq "다시 깔기" "$ALT_T none org.kde.color 40,44,52" "$(t_key) $(paste_key) $(wall)"
pkill ghostty; down; UP=0; t_remove; UP=1; up
eq "꺼진 채 지우고 다시 켜기" " Meta+V org.kde.image 0" "$(t_key) $(paste_key) $(wall) $(grep -c DeckDesktopTerm ~/.config/kglobalshortcutsrc)"
# 앱의 옛 손질이 있는 데스크탑
mkdir -p /usr/local/lib/deck; printf '#!/bin/sh\n' > /usr/local/lib/deck/deck-desktop-term; chmod +x /usr/local/lib/deck/deck-desktop-term
mkdir -p $APPS; printf '[Desktop Entry]\nType=Application\nName=x\nExec=x\n' > $APPS/deck-toggle-terminal.desktop
t_install; run $T "" $T setup
(run $T "" timeout 3 $T run > /dev/null 2>&1); sleep 1
eq "옛 손질이 있으면: 창도 KWin 스크립트도 키도 더하지 않는다" "/no/none" "$(wins | grep -o deck.desktop-term)/$([ -e ~/.local/share/kwin/scripts/pocketop-desktop-terminal ] && echo yes || echo no)/$(grep -q X-KDE $APPS/pocketop-terminal.desktop && echo key || echo none)"
t_remove; rm -f /root/.local/share/applications/deck-toggle-terminal.desktop /usr/local/lib/deck/deck-desktop-term

echo "끝까지 돌았음"
pkill -x plasmashell; pkill -x kwin_wayland
