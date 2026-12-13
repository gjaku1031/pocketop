#!/bin/bash
# 컨테이너 안 (tools/rootfs/desktop-ext-test.sh menu-key 가 부른다): 맥 스타일 스타터는 ⌘ 만 눌렀다 뗄 때 시작 메뉴를 열지 않는다.
# 화면 없는 KWin 에 키를 넣어 본다 (press.py). 줄마다 ok 나 FAIL
set -u
export HOME=/root XDG_RUNTIME_DIR=/tmp/xdg LANG=C.UTF-8 XDG_CURRENT_DESKTOP=KDE XDG_MENU_PREFIX=plasma-
export WAYLAND_DISPLAY=wayland-5 QT_QPA_PLATFORM=wayland GDK_BACKEND=wayland
if [ "${1:-}" != in ]; then
  mkdir -p ~/.config "$XDG_RUNTIME_DIR"; chmod 700 "$XDG_RUNTIME_DIR"
  dbus-run-session -- bash "$0" in
  chmod -R a+rwX /out
  exit
fi
# shellcheck source=tools/rootfs/plasma-container/desktop-lib.sh
. /deck/desktop-lib.sh
M=starter-mac ALT=56 F1=59 META=125
popup() { [ -n "$(kjs 'workspace.stackingOrder.filter(w => w.appletPopup).forEach(w => print("OUT", w.resourceClass));')" ]; }
shut() { ! popup; }
# press <키…>: 시작 메뉴가 열리면 menu (Esc 로 닫는다), 아니면 silent
press() { python3 /deck/press.py "$@"; if until_ 4 popup; then echo menu; python3 /deck/press.py 1; until_ 5 shut || echo stuck; else echo silent; fi; }
keys() { kreadconfig6 --file kglobalshortcutsrc --group plasmashell --key 'activate application launcher' | cut -d, -f1 | tr '\t' ' '; }
set_keys() { gdbus call --session --dest org.kde.kglobalaccel --object-path /kglobalaccel --method org.kde.KGlobalAccel.setForeignShortcut "['plasmashell', 'activate application launcher', '', '']" "$1" > /dev/null; sleep 1; }
on() { for e in topbar-chips $M; do run $e install ./install.sh; done; run $M install ./reload.sh; run $M "" $M place; sleep 3; }
off() { run $M uninstall ./uninstall.sh; sleep 1; }

up; eq "깔기 전: KDE 는 ⌘ 로 연다" "menu Meta Alt+F1" "$(press $META) $(keys)"
on; eq "깐 뒤: ⌘ 만 누르면 아무 일이 없고 Alt+F1 은 연다" "silent menu Alt+F1" "$(press $META) $(press $ALT $F1) $(keys)"
down; up; run $M "" $M place; eq "데스크탑을 다시 켜도 같다" "silent Alt+F1" "$(press $META) $(keys)"
off; eq "지우면 바로 돌아온다" "menu Meta Alt+F1" "$(press $META) $(keys)"
# 1.0.0 에서 올리기: 배치는 놓였는데 키는 살아 있다. startup 은 돌지 않는다
run $M update ./install.sh; run $M update ./reload.sh; sleep 1; eq "올리면 바로 풀린다" "silent" "$(press $META)"
UP=0; down; off; eq "꺼진 채 지우면 기본값으로 (적힌 것이 없음)" "" "$(keys)"
# shellcheck disable=SC2034  # run 이 읽는다
UP=1; up; eq "그 뒤에 켜면 ⌘ 로 연다" menu "$(press $META)"
# 사람이 정한 키
on; set_keys '[16777264]'; run $M "" $M place; off; eq "깐 뒤에 사람이 F1 로 바꿨으면 지워도 F1" "F1 silent menu" "$(keys) $(press $META) $(press $F1)"
on; off; eq "⌘ 가 이미 빠져 있었으면 건드리지 않는다" "F1" "$(keys)"
set_keys '[16777250]'; on; a=$(press $META); off; eq "⌘ 하나뿐이었으면 비웠다가 ⌘ 로" "silent menu Meta" "$a $(press $META) $(keys)"
down
echo "끝까지 돌았음"
