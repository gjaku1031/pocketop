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
# shellcheck source=tools/rootfs/plasma-container/desktop-lib.sh
. /deck/desktop-lib.sh
ALT_T=134217812 F12=16777275
T=desktop-terminal
command_ $T
# ---------- 1. 터미널 (창의 앞뒤와 새 창은 term-window.sh) ----------
W=pocketop.ghostty
up
eq "깔기 전: 기본 그림, KDE 의 ⌘V" "org.kde.image Meta+V" "$(wall) $(paste_key)"
t_install() { run $T install ./install.sh && run $T install ./reload.sh; }
t_remove() { run $T uninstall ./uninstall.sh
  rm -rf /root/.local/share/kwin/scripts/pocketop-desktop-terminal; rm -f /root/.local/share/applications/pocketop-terminal.desktop
  run $T uninstall ./reload.sh; }
loaded() { qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.isScriptLoaded pocketop-desktop-terminal; }
t_key() { key pocketop-terminal.desktop; }
t_install; run $T "" $T setup
sleep 2; eq "Alt+T 등록, ⌘V 풀림. 바탕화면은 그대로, 창은 저절로 뜨지 않는다" "$ALT_T none org.kde.image /" "$(t_key) $(paste_key) $(wall) /$(wins)"
(ghostty --gtk-single-instance=false --class=a.other > /dev/null 2>&1 &); until_ 15 has_win a.other
run $T "" $T toggle; until_ 20 has_win $W; sleep 3
a=$(date +%s%3N); run $T "" $T toggle; b=$(($(date +%s%3N) - a)); sleep 1
eq "앞에 있으면 내린다" "a.other:up* $W:down" "$(wins)"
echo "(toggle 이 끝나기까지 ${b}ms)"
run $T "" $T toggle; sleep 1; eq "한 번 더: 앞으로" "a.other:up $W:up*" "$(wins)"
set_() { run $T "" env POCKETOP_SETTING="$1" POCKETOP_VALUE="$2" $T apply; sleep 2; }
set_ key f12; a=$(t_key); set_ key none; a="$a/$(t_key)"; set_ key alt-t
eq "단축키 바꾸기: F12, 없음, Alt+T" "$F12//$ALT_T" "$a/$(t_key)"
pid=$(pgrep -f -- "--class=$W ")
set_ color black; eq "색: 터미널은 그대로 떠 있고 바탕화면은 건드리지 않는다" "org.kde.image $pid" "$(wall) $(pgrep -f -- "--class=$W ")"
# 첫 명령: 설정값에 따옴표와 = 가 있어도 그대로 돈다
python3 -c 'import json; print(json.dumps({"command": "echo \"a = b\" > /tmp/first-ran; sleep 1", "font-size": 15}))' > ~/.config/pocketop/ext/$T/settings.json
pkill -f -- "--class=$W "; sleep 3
run $T "" $T toggle; until_ 15 test -s /tmp/first-ran
eq "꺼진 뒤 부르면 다시 뜨고, 처음 명령이 돈다" "a = b" "$(cat /tmp/first-ran 2>&1)"
# 앱이 터미널 안을 알아보는 근거 (guest/GuestCaller): ghostty 에는 터미널이 없고 확장의 id 가 있고, 그 아래의 셸만 터미널(pty) 안에 있다
pid=$(pgrep -f -- "--class=$W " | head -1) a=$(pgrep -P "$pid" | head -1)
eq "ghostty 는 터미널 밖, 그 셸은 안" "? pts/ 1" "$(ps -o tty= -p "$pid" | tr -d ' ') $(ps -o tty= -p "$a" | tr -d '0-9 ') $(tr '\0' '\n' < "/proc/$pid/environ" | grep -cx "POCKETOP_EXT_ID=$T")"
eq "글꼴 크기" "font-size = 15" "$(grep font-size ~/.local/state/pocketop/ext/$T/ghostty.conf)"
sleep 10; t_remove; sleep 14
eq "켜진 채 지우기: 단축키·⌘V 가 깔기 전으로. 열어 둔 창은 그대로" "a.other:up $W:up* /  / Meta+V / org.kde.image" "$(wins) / $(t_key) / $(paste_key) / $(wall)"
eq "남은 것 없음" "false 0 0" "$(loaded) $(grep -c DeckDesktopTerm ~/.config/kglobalshortcutsrc) $(find ~/.local/state/pocketop/ext/$T -type f | wc -l)"
t_install; run $T "" $T setup; sleep 14; eq "다시 깔기" "$ALT_T none org.kde.image" "$(t_key) $(paste_key) $(wall)"
run $T update ./install.sh; run $T update ./reload.sh; a=$(loaded); run $T "" $T toggle
pkill ghostty; down; up
eq "올린 뒤에도, 다시 로그인해도 KWin 스크립트가 떠 있다" "true true $ALT_T" "$a $(loaded) $(t_key)"
# shellcheck disable=SC2034  # run 이 읽는다
down; UP=0; t_remove; UP=1; up
eq "꺼진 채 지우고 다시 켜기" " Meta+V org.kde.image 0" "$(t_key) $(paste_key) $(wall) $(grep -c DeckDesktopTerm ~/.config/kglobalshortcutsrc)"
# 앱의 옛 손질이 있는 데스크탑
mkdir -p /usr/local/lib/deck; printf '#!/bin/sh\n' > /usr/local/lib/deck/deck-desktop-term; chmod +x /usr/local/lib/deck/deck-desktop-term
mkdir -p $APPS; printf '[Desktop Entry]\nType=Application\nName=x\nExec=x\n' > $APPS/deck-toggle-terminal.desktop
t_install; run $T "" $T setup
eq "옛 손질이 있으면: KWin 스크립트도 키도 더하지 않는다" "no/none" "$([ -e ~/.local/share/kwin/scripts/pocketop-desktop-terminal ] && echo yes || echo no)/$(grep -q X-KDE $APPS/pocketop-terminal.desktop && echo key || echo none)"
t_remove; rm -f /root/.local/share/applications/deck-toggle-terminal.desktop /usr/local/lib/deck/deck-desktop-term

# ---------- 2. 런처 ----------
L=launcher ALT_1=134217777 ALT_F=134217798 ALT_COMMA=134217772 ALT_DEL=150994951
command_ $L
l_install() { run $L install ./install.sh && run $L install ./reload.sh; sleep 3; }
l_remove() { run $L uninstall ./uninstall.sh; run $L uninstall ./reload.sh; sleep 3; }
l_set() { run $L "" env POCKETOP_SETTING=keys POCKETOP_VALUE="$1" $L keys; sleep 3; }
l_file() { grep -lFx "X-Pocketop-Key=$1" $APPS/pocketop-launcher-key-*.desktop; }
l_key() { local f; f=$(l_file "$1"); [ -n "$f" ] && key "${f##*/}"; }
press() { run $L "" $L open "$1"; }
mv /opt/pocketop/bin/$T /tmp/   # 터미널 확장 없이
l_install
eq "키: Alt+1·T·F·," "$ALT_1 $ALT_T $ALT_F $ALT_COMMA" "$(l_key Alt+1) $(l_key Alt+T) $(l_key Alt+F) $(l_key Alt+,)"
press files; until_ 20 has_win dolphin; eq "없으면 연다" "org.kde.dolphin:up*" "$(wins)"
press files; eq "앞에 있으면 내린다" "org.kde.dolphin:down" "$(wins)"
press settings; until_ 20 has_win systemsettings; press org.kde.dolphin; eq "뒤에 있으면 앞으로 (id 로 짝지은 앱)" "kdesystemsettings:up org.kde.dolphin:up*" "$(wins)"
press settings; press settings; eq "실행 항목과 이름이 다른 창(시스템 설정)도 알아본다" "kdesystemsettings:down org.kde.dolphin:up*" "$(wins)"
press terminal; until_ 20 has_win konsole; eq "터미널 확장이 없으면 Konsole" 1 "$(wins | grep -c konsole:up)"
eq "없는 앱" 1 "$(run $L "" $L open no.such.app > /dev/null 2>&1; echo $?)"
old=$(l_file Alt+,); f=$(l_file Alt+F)
l_set $'Alt+F=org.kde.konsole\nAlt+,=settings\nAlt+Delete=files'
eq "키를 지우고 더한다. 남은 키는 제 파일에 그대로" "/$ALT_F/$ALT_COMMA/$ALT_DEL/same/open org.kde.konsole" \
  "$(l_key Alt+1)/$(l_key Alt+F)/$(l_key Alt+,)/$(l_key Alt+Delete)/$([ "$old$f" = "$(l_file Alt+,)$(l_file Alt+F)" ] && echo same)/$(grep -o 'open .*' "$f")"
l_set ""; a=$(l_key Alt+F)$(l_key Alt+Delete)$(grep -l '^X-KDE' $APPS/pocketop-launcher-*); l_set $'Alt+1=browser\nAlt+T=terminal\nAlt+F=files\nAlt+,=settings'
eq "모두 비우면 풀리고, 적으면 돌아온다" "/$ALT_1 $ALT_F" "$a/$(l_key Alt+1) $(l_key Alt+F)"
f=$(l_file Alt+T); f=${f##*/}
l_remove; eq "지우면 풀린다" "/ 0" "$(key "$f")/ $(find $APPS -name 'pocketop-launcher-*' | wc -l)"
# 터미널 확장과 함께: 먼저 깐 것이 Alt+T 를 쥐고, 어느 쪽이든 그 터미널을 연다
mv /tmp/$T /opt/pocketop/bin/
t_install; run $T "" $T setup; l_install; sleep 2
eq "터미널 확장이 먼저면 런처는 Alt+T 를 놓지 않는다" "$ALT_T/" "$(t_key)/$(l_key Alt+T)"
t_remove; run $L "" $L keys; sleep 3; a=$(l_key Alt+T); t_install; run $T "" $T setup; sleep 3
eq "터미널 확장이 없어지면 런처가 쥐고, 다시 깔아도 그대로" "$ALT_T/$ALT_T/" "$a/$(l_key Alt+T)/$(t_key)"
pkill -x konsole; pkill -x dolphin; pkill -x systemsettings; sleep 1
pkill -f -- "--class=$W "; sleep 2
press terminal; until_ 20 has_win $W; sleep 1; eq "런처의 Alt+T 가 그 터미널을 연다" 1 "$(wins | grep -c "$W:up\*")"
t_remove; l_remove
: > $APPS/deck-toggle-browser.desktop; l_install; l_set $'Alt+1=browser\nAlt+T=terminal\nAlt+F=files\nAlt+,=settings\nAlt+Delete=files'
eq "옛 손질의 Alt+1·T·F·, 는 그대로 두고 더한 키만" "    $ALT_DEL" "$(l_key Alt+1) $(l_key Alt+T) $(l_key Alt+F) $(l_key Alt+,) $(l_key Alt+Delete)"
l_remove; rm -f /root/.local/share/applications/deck-toggle-browser.desktop

echo "끝까지 돌았음"
pkill -x plasmashell; pkill -x kwin_wayland
