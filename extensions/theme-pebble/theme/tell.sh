#!/bin/sh
# 떠 있는 데스크탑에 아이콘과 창틀이 바뀌었다고 알린다. 입힐 때와 해제할 때 부른다
set -eu
bytes() { printf '%s' "$1" | od -An -v -tu1 | xargs | sed 's/ /, /g; s/.*/[byte &]/'; }   # 글 → KConfig 의 알림이 쓰는 꼴
changed() { gdbus emit --session --object-path "/$1" --signal org.kde.kconfig.notify.ConfigChanged "{'$2': [$3]}"; }
for group in 0 1 2 3 4 5; do dbus-send --session --type=signal /KIconLoader org.kde.KIconLoader.iconChanged int32:$group; done
# 아래 셋을 듣는 것은 KDE 의 설정을 GTK 앱(Firefox 등)에 옮기는 kded 다: 밝은지 어두운지, 아이콘, 창 단추를 놓는 쪽
changed kdeglobals General "$(bytes ColorScheme)"
changed kdeglobals Icons "$(bytes Theme)"
changed kwinrc org.kde.kdecoration2 "$(bytes ButtonsOnLeft), $(bytes ButtonsOnRight)"
dbus-send --session --type=method_call --dest=org.kde.KWin /KWin org.kde.KWin.reconfigure
