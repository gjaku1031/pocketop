#!/bin/bash
# 컨테이너 안 (tools/rootfs/desktop-ext-test.sh menu-hangul 이 부른다): KDE 의 앱 메뉴는 첫 글자를 받고서야 검색칸에 포커스를 준다 (F-171).
# 영문 키로 간 그 글자를 입력기(deck-ime)가 지우고 한글을 넣을 수 있는지 진짜 메뉴와 KRunner 에서 본다. 앱이 할 일은 여기서 대신한다. 줄마다 ok 나 FAIL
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
. /deck/desktop-lib.sh
printf '[Desktop Entry]\nType=Application\nName=deck-ime\nExec=python3 /guest/assets/linux/deck-ime\nX-KDE-Wayland-VirtualKeyboard=true\n' > /usr/local/share/applications/deck-ime.desktop
kwriteconfig6 --file kwinrc --group Wayland --key InputMethod /usr/local/share/applications/deck-ime.desktop
ESC=1 R=19 ALT=56 F1=59
press() { python3 /deck/press.py "$@"; }
ime() { python3 -c 'import socket, sys; s = socket.socket(socket.AF_UNIX); s.connect("/tmp/xdg/deck-ime.sock"); s.sendall("".join(x + "\n" for x in sys.argv[1:]).encode())' "$@"; }
field() { [ -e "$XDG_RUNTIME_DIR/deck-ime.active" ] && echo 있음 || echo 없음; }
# holds <글>: 입력란의 글이 꼭 그것이다 (deck-ime 가 알린다)
holds() { [ "$(cat "$XDG_RUNTIME_DIR/deck-ime.latin" 2> /dev/null)" = "$1" ]; }
# type_first: 입력란이 없을 때 r 을 키로 보내고, 생긴 입력란에서 '가나' 로 바꾼다
type_first() {
  local before; before=$(field)
  ime Lr; press $R
  until_ 3 holds r || { echo "$before r 이 들어가지 않음"; return; }
  ime Rr Pㄱ P가 C가 Pㄴ P나 C나 L가나
  if until_ 3 holds 가나; then echo "$before 가나"; else echo "$before 바뀌지 않음"; fi
  ime L
}
up
press $ALT $F1; sleep 2
eq "앱 메뉴: 열었을 때는 입력란이 없고, 첫 글자부터 한글이 된다" "없음 가나" "$(type_first)"
press $ESC; sleep 1; press $ESC; sleep 1
eq "바탕화면에서 치면 뜨는 KRunner 도 같다" "없음 가나" "$(type_first)"
down
echo "끝까지 돌았음"
