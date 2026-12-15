#!/bin/bash
# 컨테이너 안 시작 (plasma-container-test.sh 가 부른다): 저장소의 Pocketop 갱신 스크립트를 넣고, Pocketop 패널 테마를 켜고, Xvfb 위에서 session.sh 를 새 D-Bus 세션으로.
# 묶어 넣는 자리: /pocketop-updates(갱신 스크립트), /pocketop/(이 폴더), /out(결과). 위젯·패널 테마는 /usr/share/plasma/… 에 바로 묶는다
set -u
export HOME=/root XDG_RUNTIME_DIR=/tmp/xdg QML_XHR_ALLOW_FILE_READ=1 DISPLAY=:1 QT_QPA_PLATFORM=xcb LANG=C.UTF-8
mkdir -p ~/.config "$XDG_RUNTIME_DIR"; chmod 700 "$XDG_RUNTIME_DIR"
cp /pocketop-updates/pocketop-*.js /usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/
kwriteconfig6 --file plasmarc --group Theme --key name pocketop
Xvfb :1 -screen 0 1280x800x24 > /dev/null 2>&1 &
for _ in $(seq 50); do [ -S /tmp/.X11-unix/X1 ] && break; sleep 0.1; done
dbus-run-session -- bash /pocketop/session.sh
chmod -R a+rwX /out
