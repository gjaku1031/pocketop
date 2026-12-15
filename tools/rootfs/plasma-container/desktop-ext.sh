#!/bin/bash
# 컨테이너 안 (tools/rootfs/desktop-ext-test.sh 가 부른다): 화면 없는 KWin 위에 /ext 의 스타터를 깔고 앱 단축키를 쓰고 지운다. 줄마다 ok 나 FAIL
# (배치·막대·독은 starter.sh)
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
. /pocketop/desktop-lib.sh
ALT_T=134217812
# ---------- 스타터의 앱 단축키 ----------
L=starter ALT_1=134217777 ALT_F=134217798 ALT_COMMA=134217772 ALT_DEL=150994951
command_ $L
# 게스트처럼 KWin 스크립트가 하나 더 떠 있다: 우리 것 뒤에 있으면 다시 띄울 때 번호가 겹친다
mkdir -p /usr/share/kwin/scripts; cp -r /guest/rootfs/usr/share/kwin/scripts/pocketop-menu /usr/share/kwin/scripts/
up
l_install() { run $L install ./install.sh && run $L install ./reload.sh; sleep 3; }
l_remove() { run $L uninstall ./uninstall.sh; run $L uninstall ./reload.sh; sleep 3; }
l_set() { run $L "" env POCKETOP_SETTING=keys POCKETOP_VALUE="$1" $L keys; sleep 3; }
l_file() { grep -lFx "X-Pocketop-Key=$1" $APPS/pocketop-launcher-key-*.desktop; }
l_key() { local f; f=$(l_file "$1"); [ -n "$f" ] && key "${f##*/}"; }
press() { run $L "" $L open "$1"; }
l_install
eq "깔자마자는 짝이 없다" 0 "$(grep -l '^X-' $APPS/pocketop-launcher-*.desktop | wc -l)"
l_set $'Alt+1=browser\nAlt+T=terminal\nAlt+F=files\nAlt+,=settings'
eq "키: Alt+1·T·F·," "$ALT_1 $ALT_T $ALT_F $ALT_COMMA" "$(l_key Alt+1) $(l_key Alt+T) $(l_key Alt+F) $(l_key Alt+,)"
press files; until_ 20 has_win dolphin; eq "없으면 연다" "org.kde.dolphin:up*" "$(wins)"
press files; eq "앞에 있으면 내린다" "org.kde.dolphin:down" "$(wins)"
press settings; until_ 20 has_win systemsettings; press org.kde.dolphin; eq "뒤에 있으면 앞으로 (id 로 짝지은 앱)" "kdesystemsettings:up org.kde.dolphin:up*" "$(wins)"
press settings; press settings; eq "실행 항목과 이름이 다른 창(시스템 설정)도 알아본다" "kdesystemsettings:down org.kde.dolphin:up*" "$(wins)"
press terminal; until_ 20 has_win konsole; eq "기본 터미널을 고르지 않았으면 Konsole" 1 "$(wins | grep -c konsole:up)"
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
# KDE 에서 고른 기본 터미널: 확장이 터미널을 몰라도 그것을 연다 (#216)
kwriteconfig6 --file kdeglobals --group General --key TerminalService org.kde.kate.desktop
l_install; l_set Alt+T=terminal
pkill -x konsole; pkill -x dolphin; pkill -x systemsettings; sleep 1
press terminal; until_ 20 has_win kate; eq "Alt+T 가 시스템 설정에서 고른 터미널을 연다" 1 "$(wins | grep -c 'org.kde.kate:up\*')"
pkill -x kate; kwriteconfig6 --file kdeglobals --group General --key TerminalService --delete
l_remove
: > $APPS/pocketop-toggle-browser.desktop; l_install; l_set $'Alt+1=browser\nAlt+T=terminal\nAlt+F=files\nAlt+,=settings\nAlt+Delete=files'
eq "옛 손질의 Alt+1·T·F·, 는 그대로 두고 더한 키만" "    $ALT_DEL" "$(l_key Alt+1) $(l_key Alt+T) $(l_key Alt+F) $(l_key Alt+,) $(l_key Alt+Delete)"
l_remove; rm -f /root/.local/share/applications/pocketop-toggle-browser.desktop

echo "끝까지 돌았음"
pkill -x plasmashell; pkill -x kwin_wayland
