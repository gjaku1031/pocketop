#!/bin/bash
# 컨테이너 안 (tools/rootfs/desktop-ext-test.sh menu-hangul 이 부른다): 앱 메뉴를 열고 바로 친 첫 글자부터 한글로 들어가나 (F-171). 줄마다 ok 나 FAIL
# 진짜 메뉴·KWin 스크립트·입력기(pocketop-ime)를 본다. 앱(DesktopText)이 할 일은 여기서 대신하고, 그 판단은 단위 시험 DesktopTextTest 가 본다.
# 있던 글을 지우지 않나: 글이 s 뿐인 줄에서 파일 메뉴를 열고 s 로 저장한다. 첫 고침은 그 s 를 한글로 바꿨다
set -u
export HOME=/root XDG_RUNTIME_DIR=/tmp/xdg LANG=C.UTF-8 XDG_CURRENT_DESKTOP=KDE XDG_MENU_PREFIX=plasma-
export WAYLAND_DISPLAY=wayland-5 QT_QPA_PLATFORM=wayland
if [ "${1:-}" != in ]; then
  mkdir -p ~/.config "$XDG_RUNTIME_DIR" /usr/local/share/applications; chmod 700 "$XDG_RUNTIME_DIR"
  dbus-run-session -- bash "$0" in
  chmod -R a+rwX /out
  exit
fi
# shellcheck source=tools/rootfs/plasma-container/desktop-lib.sh
. /pocketop/desktop-lib.sh
printf '[Desktop Entry]\nType=Application\nName=pocketop-ime\nExec=python3 /guest/assets/linux/pocketop-ime\nX-KDE-Wayland-VirtualKeyboard=true\n' > /usr/local/share/applications/pocketop-ime.desktop
kwriteconfig6 --file kwinrc --group Wayland --key InputMethod /usr/local/share/applications/pocketop-ime.desktop
mkdir -p /usr/share/kwin/scripts; cp -r /guest/rootfs/usr/share/kwin/scripts/pocketop-menu /usr/share/kwin/scripts/
CTRL=29 ALT=56 ESC=1 F=33 S=31 F1=59 DOWN=108 END=107 LOG=/out/plasmashell.log
press() { python3 /pocketop/press.py "$@"; }
ime() { python3 -c 'import socket, sys; s = socket.socket(socket.AF_UNIX); s.connect("/tmp/xdg/pocketop-ime.sock"); s.sendall("".join(x + "\n" for x in sys.argv[1:]).encode()); s.settimeout(1); s.recv(9)' "$@"; }
mark() { [ -e "$XDG_RUNTIME_DIR/pocketop-ime.$1" ] && echo 있음 || echo 없음; }
marked() { [ "$(mark "$1")" = "$2" ]; }
# text: 검색칸의 글 (plasmashell 이 입력기에 알린 마지막 글)
text() { grep -ao 'set_surrounding_text("[^"]*"' $LOG | tail -1 | cut -d'"' -f2; }
has() { [ "$(text)" = "$1" ]; }
# menu <쉴 초>: 메뉴를 열고 그만큼 쉰 뒤 앱이 하듯 '가나' 를 넣는다
menu() {
  press $ALT $F1; until_ 5 marked menu 있음 || { echo "메뉴 표시 없음"; return; }
  sleep "$1"; ime F C > /dev/null & press $CTRL $F; wait $!; ime Pㄱ P가 C가 Pㄴ P나 C나
  until_ 3 has 가나; text
  press $ESC; sleep 0.7; press $ESC; until_ 5 marked menu 없음 || echo "메뉴 표시가 남음"; sleep 0.5
}
export WAYLAND_DEBUG=client; up; unset WAYLAND_DEBUG
eq "메뉴를 열기 전에는 표시가 없다" 없음 "$(mark menu)"
eq "처음 연 메뉴" 가나 "$(menu 1)"
eq "다시 연 메뉴, 열자마자" "가나 가나 가나" "$(menu 0) $(menu 0) $(menu 0.3)"

printf '가나다\ns' > /tmp/k.txt; kate -b /tmp/k.txt > /dev/null 2>&1 &
until_ 20 marked active 있음; sleep 3
press $DOWN; press $END; press $ALT $F; sleep 1
eq "다른 창의 메뉴는 앱 메뉴로 알리지 않는다" "없음 없음" "$(mark menu) $(mark active)"
press $S; sleep 1.5; press $CTRL $S; sleep 1
eq "글이 s 뿐인 줄에서 파일 메뉴의 s 를 눌러도 그 글은 그대로다" "가나다/s/" "$(tr '\n' '/' < /tmp/k.txt)"
pkill -x kate; down
echo "끝까지 돌았음"
