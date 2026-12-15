#!/bin/bash
# 컨테이너 안 (tools/rootfs/desktop-ext-test.sh find-window 가 부른다): 모니터 검색창이 쓰는 창 목록과 앞으로 부르기를
# 진짜 KWin 에서 본다 (#160, guest/assets/linux/pocketop-favourite.py). 줄마다 ok 나 FAIL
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
. /pocketop/desktop-lib.sh
# 앱은 세션 밖에서 부른다
ask() { env -i PATH="$PATH" HOME=/root LANG=C.UTF-8 XDG_RUNTIME_DIR="$XDG_RUNTIME_DIR" python3 /guest/assets/linux/pocketop-favourite.py "$@"; }
list() { ask windows | cut -f3,4 | tr '\t' '/' | paste -sd' '; }
id_of() { ask windows | awk -F'\t' -v a="$1" '$4 == a { print $1; exit }'; }
title_of() { ask windows | awk -F'\t' -v a="$1" '$4 == a { print $2; exit }'; }
desktop() { kjs 'print("OUT", workspace.desktops.indexOf(workspace.currentDesktop));'; }

ask windows > /dev/null; eq "KWin 이 없으면 목록도 없다" 4 $?
up
eq "창이 없으면 빈 목록" "0/" "$(ask windows > /tmp/none; echo $?)/$(cat /tmp/none)"
konsole --title 'one two' > /dev/null 2>&1 & until_ 15 has_win konsole
dolphin > /dev/null 2>&1 & until_ 15 has_win dolphin
systemsettings > /dev/null 2>&1 & until_ 15 has_win systemsettings; sleep 2
eq "최근에 쓴 차례, 앱 이름" "KDE System Settings/kdesystemsettings Dolphin/org.kde.dolphin Konsole/org.kde.konsole" "$(list)"
a=$(date +%s%3N); ask windows > /dev/null; echo "(목록까지 $(($(date +%s%3N) - a))ms)"
eq "제목은 KWin 이 아는 그대로" "$(kjs 'print("OUT", workspace.stackingOrder.filter(w => w.desktopFileName === "org.kde.dolphin")[0].caption);')" "$(title_of org.kde.dolphin)"
kjs 'workspace.stackingOrder.filter(w => w.desktopFileName === "org.kde.konsole").forEach(w => { w.keepAbove = true; });'
eq "늘 위에 둔 창이 있어도 앞인 창이 먼저다" "KDE System Settings/kdesystemsettings" "$(list | cut -d' ' -f1-3)"
kjs 'workspace.stackingOrder.filter(w => w.desktopFileName === "org.kde.konsole").forEach(w => { w.keepAbove = false; });'
# 다른 가상 데스크탑에 있고 내려져 있는 창
kjs 'workspace.createDesktop(1, "two"); workspace.stackingOrder.filter(w => w.desktopFileName === "org.kde.dolphin").forEach(w => { w.desktops = [workspace.desktops[1]]; w.minimized = true; });'
sleep 1; eq "다른 가상 데스크탑의 창도 나온다" "0 1" "$(desktop) $(list | grep -c org.kde.dolphin)"
ask focus "$(id_of org.kde.dolphin)"; a=$?; sleep 1
eq "고르면 그 데스크탑으로 가서 올리고 앞으로" "0 1 org.kde.dolphin:up*" "$a $(desktop) $(wins | tr ' ' '\n' | grep dolphin)"
eq "쓴 것이 맨 앞으로" "Dolphin/org.kde.dolphin" "$(list | cut -d' ' -f1)"
ask focus "$(id_of org.kde.konsole)"; sleep 1; eq "첫 데스크탑의 창을 고르면 돌아온다" "0 org.kde.konsole:up*" "$(desktop) $(wins | tr ' ' '\n' | grep konsole)"
k=$(id_of org.kde.konsole); t=$(title_of org.kde.konsole); pkill -x konsole; sleep 1
ask focus "$k"; eq "그새 닫힌 창" 3 $?
ask focus "x'; nope"; eq "창의 id 가 아닌 것" 3 $?
eq "제목이 KWin 의 로그에 남지 않는다" "0 0" "$([ -n "$t" ] && grep -cF -- "$t" /out/kwin.log) $(grep -c 'pocketop.Search' /out/kwin.log)"
eq "남은 스크립트 파일 없음" 0 "$(find /tmp -name 'pocketop-favourite.*' | wc -l)"
down
echo "끝까지 돌았음"
