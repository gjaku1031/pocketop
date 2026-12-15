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
ALT_T=134217812
T=desktop-terminal
command_ $T
# ---------- 1. 터미널 (창의 앞뒤와 새 창은 term-window.sh) ----------
W=pocketop.ghostty
# 게스트처럼 KWin 스크립트가 하나 더 떠 있다: 우리 것 뒤에 있으면 다시 띄울 때 번호가 겹친다
mkdir -p /usr/share/kwin/scripts; cp -r /guest/rootfs/usr/share/kwin/scripts/pocketop-menu /usr/share/kwin/scripts/
up
eq "깔기 전: 기본 그림, KDE 의 ⌘V" "org.kde.image Meta+V" "$(wall) $(paste_key)"
t_install() { run $T install ./install.sh && run $T install ./reload.sh; }
t_remove() { run $T uninstall ./uninstall.sh
  rm -rf /root/.local/share/kwin/scripts/pocketop-desktop-terminal; rm -f /root/.local/share/applications/pocketop-terminal.desktop
  run $T uninstall ./reload.sh; }
loaded() { qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.isScriptLoaded pocketop-desktop-terminal; }
t_key() { key pocketop-terminal.desktop; }
t_install; run $T "" $T setup
sleep 2; eq "단축키도 ⌘V 도 바탕화면도 그대로, 창은 저절로 뜨지 않는다" " Meta+V org.kde.image /" "$(t_key) $(paste_key) $(wall) /$(wins)"
(ghostty --gtk-single-instance=false --class=a.other > /dev/null 2>&1 &); until_ 15 has_win a.other
run $T "" $T toggle; until_ 20 has_win $W; sleep 3
a=$(date +%s%3N); run $T "" $T toggle; b=$(($(date +%s%3N) - a)); sleep 1
eq "앞에 있으면 내린다" "a.other:up* $W:down" "$(wins)"
echo "(toggle 이 끝나기까지 ${b}ms)"
run $T "" $T toggle; sleep 1; eq "한 번 더: 앞으로" "a.other:up $W:up*" "$(wins)"
set_() { run $T "" env POCKETOP_SETTING="$1" POCKETOP_VALUE="$2" $T apply; sleep 2; }
set_ cmd-copy-paste true; eq "⌘C·⌘V 를 켜면 KDE 의 ⌘V 가 풀린다" none "$(paste_key)"
pid=$(pgrep -f -- "--class=$W ")
set_ color black; eq "색: 터미널은 그대로 떠 있고 바탕화면은 건드리지 않는다" "org.kde.image $pid" "$(wall) $(pgrep -f -- "--class=$W ")"
# 첫 명령: 설정값에 따옴표와 = 가 있어도 그대로 돈다
python3 -c 'import json; print(json.dumps({"cmd-copy-paste": True, "command": "echo \"a = b\" > /tmp/first-ran; sleep 1", "font-size": 15}))' > ~/.config/pocketop/ext/$T/settings.json
pkill -f -- "--class=$W "; sleep 3
run $T "" $T toggle; until_ 15 test -s /tmp/first-ran
eq "꺼진 뒤 부르면 다시 뜨고, 처음 명령이 돈다" "a = b" "$(cat /tmp/first-ran 2>&1)"
# 앱이 터미널 안을 알아보는 근거 (guest/GuestCaller): ghostty 에는 터미널이 없고 확장의 id 가 있고, 그 아래의 셸만 터미널(pty) 안에 있다
pid=$(pgrep -f -- "--class=$W " | head -1) a=$(pgrep -P "$pid" | head -1)
eq "ghostty 는 터미널 밖, 그 셸은 안" "? pts/ 1" "$(ps -o tty= -p "$pid" | tr -d ' ') $(ps -o tty= -p "$a" | tr -d '0-9 ') $(tr '\0' '\n' < "/proc/$pid/environ" | grep -cx "POCKETOP_EXT_ID=$T")"
eq "글꼴 크기" "font-size = 15" "$(grep font-size ~/.local/state/pocketop/ext/$T/ghostty.conf)"
sleep 10; t_remove; sleep 14
eq "켜진 채 지우기: ⌘V 가 깔기 전으로. 열어 둔 창은 그대로" "a.other:up $W:up* /  / Meta+V / org.kde.image" "$(wins) / $(t_key) / $(paste_key) / $(wall)"
eq "남은 것 없음" "false 0 0" "$(loaded) $(grep -c DeckDesktopTerm ~/.config/kglobalshortcutsrc) $(find ~/.local/state/pocketop/ext/$T -type f | wc -l)"
t_install; run $T "" $T setup; sleep 14; eq "다시 깔기" " none org.kde.image" "$(t_key) $(paste_key) $(wall)"
run $T update ./install.sh; run $T update ./reload.sh; a=$(loaded); run $T "" $T toggle
pkill ghostty; down; up
eq "올린 뒤에도, 다시 로그인해도 KWin 스크립트가 떠 있다" "true true" "$a $(loaded)"
ids() { qdbus6 org.kde.KWin | grep -c /Scripting/Script; }
flip() { run $T "" $T toggle; sleep 1; wins; }
(ids; run $T "" $T toggle); until_ 20 has_win $W; sleep 2; a=$(wins); run $T update ./install.sh; run $T update ./reload.sh; sleep 1
eq "다시 로그인한 뒤 켜진 채 올려도 앞뒤로 간다" "$W:up* $W:down $W:up*" "$a $(flip) $(flip)"
t_remove; sleep 1; eq "켜진 채 지운 뒤에도 다른 KWin 스크립트를 띄울 수 있다 (런처, 검색창)" "$W:up*" "$(wins)"
t_install; sleep 1; eq "지웠다 다시 깔아도 앞뒤로 간다" "$W:down $W:up*" "$(flip) $(flip)"
pkill -f -- "--class=$W "; down
# 한 번도 쓰지 않은 데스크탑: ⌘V 의 줄이 없고, setup 이 plasmashell 의 등록보다 먼저 돌 수 있다
sed -i '/^show-on-mouse-pos=/d' ~/.config/kglobalshortcutsrc; rm -f ~/.local/state/pocketop/ext/$T/paste-key
SETTLE=0 up; run $T "" $T setup; echo "(setup 이 끝난 때의 ⌘V: $(run $T "" ./paste-key.sh off && echo 등록됨 || echo 아직))"; sleep 25
eq "켜 둔 사람의 ⌘V 는 첫 시작에서도 풀린다" "none yes" "$(paste_key) $([ -e ~/.local/state/pocketop/ext/$T/paste-key ] && echo yes)"
# shellcheck disable=SC2034  # run 이 읽는다
down; UP=0; t_remove; UP=1; up
eq "꺼진 채 지우고 다시 켜기" " Meta+V org.kde.image 0" "$(t_key) $(paste_key) $(wall) $(grep -c DeckDesktopTerm ~/.config/kglobalshortcutsrc)"
# 앱의 옛 손질이 있는 데스크탑
mkdir -p /usr/local/lib/deck; printf '#!/bin/sh\n' > /usr/local/lib/deck/deck-desktop-term; chmod +x /usr/local/lib/deck/deck-desktop-term
mkdir -p $APPS; printf '[Desktop Entry]\nType=Application\nName=x\nExec=x\n' > $APPS/deck-toggle-terminal.desktop
t_install; run $T "" $T setup
eq "옛 손질이 있으면: KWin 스크립트도 키도 더하지 않는다" "no/none" "$([ -e ~/.local/share/kwin/scripts/pocketop-desktop-terminal ] && echo yes || echo no)/$(grep -q X-KDE $APPS/pocketop-terminal.desktop && echo key || echo none)"
# 앱이 손질에서 토글을 뺀 뒤 (앱 #199): 다음 setup 이 KWin 스크립트를 깔고 띄워, 창이 앞뒤로 간다
rm -f $APPS/deck-toggle-terminal.desktop /usr/local/lib/deck/deck-desktop-term
run $T "" $T setup; a=$(loaded); run $T "" $T toggle; until_ 20 has_win $W; sleep 3
b=$(wins | tr ' ' '\n' | grep "^$W:"); run $T "" $T toggle; sleep 1
eq "옛 손질이 빠지면: setup 이 KWin 스크립트를 깔고 띄워 창이 앞뒤로 간다" "true / $W:up* / $W:down" "$a / $b / $(wins | tr ' ' '\n' | grep "^$W:")"
pkill -f -- "--class=$W "; sleep 1; t_remove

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
eq "깔자마자는 짝이 없다" 0 "$(grep -l '^X-' $APPS/pocketop-launcher-*.desktop | wc -l)"
l_set $'Alt+1=browser\nAlt+T=terminal\nAlt+F=files\nAlt+,=settings'
eq "키: Alt+1·T·F·," "$ALT_1 $ALT_T $ALT_F $ALT_COMMA" "$(l_key Alt+1) $(l_key Alt+T) $(l_key Alt+F) $(l_key Alt+,)"
press files; until_ 20 has_win dolphin; eq "없으면 연다" "org.kde.dolphin:up*" "$(wins)"
press files; eq "앞에 있으면 내린다" "org.kde.dolphin:down" "$(wins)"
press settings; until_ 20 has_win systemsettings; press org.kde.dolphin; eq "뒤에 있으면 앞으로 (id 로 짝지은 앱)" "kdesystemsettings:up org.kde.dolphin:up*" "$(wins)"
press settings; press settings; eq "실행 항목과 이름이 다른 창(시스템 설정)도 알아본다" "kdesystemsettings:down org.kde.dolphin:up*" "$(wins)"
press terminal; until_ 20 has_win konsole; eq "터미널 확장이 없으면 Konsole" 1 "$(wins | grep -c konsole:up)"
pkill -x dolphin; until_ 10 gone dolphin
for _ in 1 2 3; do (press files &); sleep 0.15; done; until_ 20 has_win dolphin; sleep 8
eq "창이 뜨기 전에 따다닥 눌러도 하나만 연다" 1 "$(wins | grep -o org.kde.dolphin: | wc -l)"
eq "없는 앱" 1 "$(run $L "" $L open no.such.app > /dev/null 2>&1; echo $?)"
old=$(l_file Alt+,); f=$(l_file Alt+F)
l_set $'Alt+F=org.kde.konsole\nAlt+,=settings\nAlt+Delete=files'
eq "키를 지우고 더한다. 남은 키는 제 파일에 그대로" "/$ALT_F/$ALT_COMMA/$ALT_DEL/same/open org.kde.konsole" \
  "$(l_key Alt+1)/$(l_key Alt+F)/$(l_key Alt+,)/$(l_key Alt+Delete)/$([ "$old$f" = "$(l_file Alt+,)$(l_file Alt+F)" ] && echo same)/$(grep -o 'open .*' "$f")"
l_set ""; a=$(l_key Alt+F)$(l_key Alt+Delete)$(grep -l '^X-KDE' $APPS/pocketop-launcher-*); l_set $'Alt+1=browser\nAlt+T=terminal\nAlt+F=files\nAlt+,=settings'
eq "모두 비우면 풀리고, 적으면 돌아온다" "/$ALT_1 $ALT_F" "$a/$(l_key Alt+1) $(l_key Alt+F)"
f=$(l_file Alt+T); f=${f##*/}
l_remove; eq "지우면 풀린다" "/ 0" "$(key "$f")/ $(find $APPS -name 'pocketop-launcher-*' | wc -l)"
# 터미널 확장과 함께: 런처의 키가 그 터미널을 연다
mv /tmp/$T /opt/pocketop/bin/
t_install; run $T "" $T setup; l_install; l_set Alt+T=terminal
eq "런처가 Alt+T 를 쥐고 터미널 확장은 쥐지 않는다" "$ALT_T/" "$(l_key Alt+T)/$(t_key)"
pkill -x konsole; pkill -x dolphin; pkill -x systemsettings; sleep 1
pkill -f -- "--class=$W "; sleep 2
press terminal; until_ 20 has_win $W; sleep 1; eq "런처의 Alt+T 가 그 터미널을 연다" 1 "$(wins | grep -c "$W:up\*")"
t_remove; l_remove
: > $APPS/deck-toggle-browser.desktop; l_install; l_set $'Alt+1=browser\nAlt+T=terminal\nAlt+F=files\nAlt+,=settings\nAlt+Delete=files'
eq "옛 손질의 Alt+1·T·F·, 는 그대로 두고 더한 키만" "    $ALT_DEL" "$(l_key Alt+1) $(l_key Alt+T) $(l_key Alt+F) $(l_key Alt+,) $(l_key Alt+Delete)"
l_remove; rm -f /root/.local/share/applications/deck-toggle-browser.desktop

echo "끝까지 돌았음"
pkill -x plasmashell; pkill -x kwin_wayland
