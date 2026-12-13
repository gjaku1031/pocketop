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
loaded() { qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.isScriptLoaded pocketop-desktop-terminal; }
t_key() { key pocketop-terminal.desktop; }
t_install; (run $T "" $T run > /out/terminal.log 2>&1 &)
run $T "" $T setup
until_ 20 has_win deck.desktop-term
eq "창: 최대화, 아래, 테두리 없음, 작업 표시줄에서 뺌" "3 true true true" \
  "$(kjs 'workspace.stackingOrder.filter(w => w.resourceClass === "deck.desktop-term").forEach(w => print("OUT", w.maximizeMode, w.keepBelow, w.noBorder, w.skipTaskbar));')"
sleep 2; eq "Alt+T 등록, ⌘V 풀림, 단색 바탕" "$ALT_T none org.kde.color #282c34" "$(t_key) $(paste_key) $(wall)"
(ghostty --gtk-single-instance=false --class=a.other > /dev/null 2>&1 &); until_ 15 has_win a.other
sleep 3; a=$(date +%s%3N); run $T "" $T toggle; b=$(($(date +%s%3N) - a))
eq "부르면 다른 창이 내려간다" "a.other:down deck.desktop-term:up*" "$(wins)"
echo "(toggle 이 끝나기까지 ${b}ms)"
run $T "" $T toggle; eq "한 번 더: 되돌린다" "a.other:up* deck.desktop-term:up" "$(wins)"
set_() { run $T "" env POCKETOP_SETTING="$1" POCKETOP_VALUE="$2" $T apply; sleep 2; }
set_ key f12; a=$(t_key); set_ key none; a="$a/$(t_key)"; set_ key alt-t
eq "단축키 바꾸기: F12, 없음, Alt+T" "$F12//$ALT_T" "$a/$(t_key)"
pid=$(pgrep -f -- "--class=deck.desktop-term ")
set_ color black; eq "색: 바탕도 같이, 터미널은 그대로 떠 있다" "org.kde.color #000000 $pid" "$(wall) $(pgrep -f -- '--class=deck.desktop-term ')"
# 첫 명령: 설정값에 따옴표와 = 가 있어도 그대로 돈다
python3 -c 'import json; print(json.dumps({"command": "echo \"a = b\" > /tmp/first-ran; sleep 1", "font-size": 15}))' > ~/.config/pocketop/ext/$T/settings.json
pkill -f -- '--class=deck.desktop-term '; sleep 3
run $T "" $T toggle; until_ 15 test -s /tmp/first-ran
eq "꺼진 뒤 부르면 다시 뜨고, 처음 명령이 돈다" "a = b" "$(cat /tmp/first-ran 2>&1)"
# 앱이 터미널 안을 알아보는 근거 (guest/GuestCaller): ghostty 에는 터미널이 없고 확장의 id 가 있고, 그 아래의 셸만 터미널(pty) 안에 있다
pid=$(pgrep -f -- '--class=deck.desktop-term ' | head -1) a=$(pgrep -P "$pid" | head -1)
eq "ghostty 는 터미널 밖, 그 셸은 안" "? pts/ 1" "$(ps -o tty= -p "$pid" | tr -d ' ') $(ps -o tty= -p "$a" | tr -d '0-9 ') $(tr '\0' '\n' < "/proc/$pid/environ" | grep -cx "POCKETOP_EXT_ID=$T")"
eq "글꼴 크기" "font-size = 15" "$(grep font-size ~/.local/state/pocketop/ext/$T/ghostty.conf)"
sleep 10; t_remove; sleep 14
eq "켜진 채 지우기: 창·단축키·⌘V·바탕이 깔기 전으로" "a.other:up* /  / Meta+V / org.kde.image" "$(wins) / $(t_key) / $(paste_key) / $(wall)"
eq "남은 것 없음" "false 0 0" "$(loaded) $(grep -c DeckDesktopTerm ~/.config/kglobalshortcutsrc) $(find ~/.local/state/pocketop/ext/$T -type f | wc -l)"
t_install; run $T "" $T setup; sleep 14; eq "다시 깔기" "$ALT_T none org.kde.color #282c34" "$(t_key) $(paste_key) $(wall)"
run $T update ./install.sh; run $T update ./reload.sh; a=$(loaded); run $T "" $T toggle
pkill ghostty; down; up
eq "올린 뒤에도, 다시 로그인해도 KWin 스크립트가 떠 있다" "true true $ALT_T" "$a $(loaded) $(t_key)"
down; UP=0; t_remove; UP=1; up
eq "꺼진 채 지우고 다시 켜기" " Meta+V org.kde.image 0" "$(t_key) $(paste_key) $(wall) $(grep -c DeckDesktopTerm ~/.config/kglobalshortcutsrc)"
# 앱의 옛 손질이 있는 데스크탑
mkdir -p /usr/local/lib/deck; printf '#!/bin/sh\n' > /usr/local/lib/deck/deck-desktop-term; chmod +x /usr/local/lib/deck/deck-desktop-term
mkdir -p $APPS; printf '[Desktop Entry]\nType=Application\nName=x\nExec=x\n' > $APPS/deck-toggle-terminal.desktop
t_install; run $T "" $T setup
(run $T "" timeout 3 $T run > /dev/null 2>&1); sleep 1
eq "옛 손질이 있으면: 창도 KWin 스크립트도 키도 더하지 않는다" "/no/none" "$(wins | grep -o deck.desktop-term)/$([ -e ~/.local/share/kwin/scripts/pocketop-desktop-terminal ] && echo yes || echo no)/$(grep -q X-KDE $APPS/pocketop-terminal.desktop && echo key || echo none)"
t_remove; rm -f /root/.local/share/applications/deck-toggle-terminal.desktop /usr/local/lib/deck/deck-desktop-term

# ---------- 2. 런처 ----------
L=launcher ALT_1=134217777 ALT_F=134217798 ALT_COMMA=134217772 META_SPACE=268435488
command_ $L
l_install() { run $L install ./install.sh && run $L install ./reload.sh; sleep 3; }
l_remove() { run $L uninstall ./uninstall.sh; run $L uninstall ./reload.sh; sleep 3; }
l_set() { run $L "" env POCKETOP_SETTING="$1" POCKETOP_VALUE="$2" $L keys; sleep 3; }
l_key() { key "pocketop-launcher-$1.desktop"; }
press() { run $L "" $L press "$1"; }
mv /opt/pocketop/bin/$T /tmp/   # 바탕 터미널 없이
l_install
eq "키: ⌘Space, Alt+1·T·F·,. 빈 칸은 없음" "$META_SPACE $ALT_1  $ALT_T $ALT_F $ALT_COMMA" "$(l_key search) $(l_key key-1) $(l_key key-2) $(l_key key-t) $(l_key key-f) $(l_key key-comma)"
press key-f; until_ 20 has_win dolphin; eq "없으면 연다" "org.kde.dolphin:up*" "$(wins)"
press key-f; eq "앞에 있으면 내린다" "org.kde.dolphin:down" "$(wins)"
press key-comma; until_ 20 has_win systemsettings; press key-f; eq "뒤에 있으면 앞으로" "kdesystemsettings:up org.kde.dolphin:up*" "$(wins)"
press key-comma; press key-comma; eq "실행 항목과 이름이 다른 창(시스템 설정)도 알아본다" "kdesystemsettings:down org.kde.dolphin:up*" "$(wins)"
press key-t; until_ 20 has_win konsole; eq "바탕 터미널이 없으면 Konsole" 1 "$(wins | grep -c konsole:up)"
a=$(LANG=ko_KR.UTF-8 python3 /ext/launcher/find-app.py "시스템 설정" | head -1)
eq "한국어 이름, 일부만, 없는 앱" "systemsettings.desktop org.kde.konsole.desktop 1" "${a##*/} $(basename "$(python3 /ext/launcher/find-app.py konso | head -1)") $(python3 /ext/launcher/find-app.py 'no such app' > /dev/null; echo $?)"
run $L "" $L search; until_ 10 pgrep -x krunner > /dev/null; sleep 2
eq "⌘Space: KRunner 의 창" 1 "$(kjs 'workspace.stackingOrder.filter(w => w.resourceClass === "krunner").forEach(w => print("OUT", w.resourceClass));' | wc -l)"
l_set key-f ""; a=$(l_key key-f); l_set key-f files; a="$a/$(l_key key-f)"; l_set search false
eq "비우면 풀리고, 적으면 돌아온다. ⌘Space 끄기" "/$ALT_F/" "$a/$(l_key search)"
l_remove; eq "지우면 풀린다" " / 0" "$(l_key key-1) $(l_key key-t)/ $(find $APPS -name 'pocketop-launcher-*' | wc -l)"
# 바탕 터미널과 함께: 먼저 깐 것이 Alt+T 를 쥐고, 어느 쪽이든 바탕 터미널을 연다
mv /tmp/$T /opt/pocketop/bin/
t_install; run $T "" $T setup; l_install; sleep 2
eq "바탕 터미널이 먼저면 런처는 Alt+T 를 놓지 않는다" "$ALT_T/" "$(t_key)/$(l_key key-t)"
t_remove; run $L "" $L keys; sleep 3; a=$(l_key key-t); t_install; run $T "" $T setup; sleep 3
eq "바탕 터미널이 없어지면 런처가 쥐고, 다시 깔아도 그대로" "$ALT_T/$ALT_T/" "$a/$(l_key key-t)/$(t_key)"
pkill -x konsole; pkill -x dolphin; pkill -x systemsettings; sleep 1
(run $T "" $T run > /dev/null 2>&1 &); until_ 20 has_win deck.desktop-term; (ghostty --gtk-single-instance=false --class=a.other > /dev/null 2>&1 &); until_ 15 has_win a.other
press key-t; eq "런처의 Alt+T 가 바탕 터미널을 보인다" "a.other:down deck.desktop-term:up*" "$(wins)"
t_remove; l_remove
: > $APPS/deck-toggle-browser.desktop; l_install
eq "옛 손질의 Alt+1·T·F·, 는 그대로 두고 ⌘Space 만" "$META_SPACE    " "$(l_key search) $(l_key key-1) $(l_key key-t) $(l_key key-f) $(l_key key-comma)"
l_remove; rm -f /root/.local/share/applications/deck-toggle-browser.desktop

echo "끝까지 돌았음"
pkill -x plasmashell; pkill -x kwin_wayland
