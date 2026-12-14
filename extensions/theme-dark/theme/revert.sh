#!/bin/sh
# 해제한 뒤 (규격 3.7). 파일은 엔진이 이미 되돌렸다. 떠 있는 데스크탑에 색이 바뀌었다고 알려 다시 읽게 하는 것만 남았다
set -eu
[ "$POCKETOP_DESKTOP_UP" = 1 ] || exit 0
dbus-send --session --type=signal /KGlobalSettings org.kde.KGlobalSettings.notifyChange int32:0 int32:0   # 앱과 막대
# 창 제목줄은 KWin 이 그리고, KWin 은 위의 것을 듣지 않는다 (F-163). 색을 고른 적 없는 데스크탑에서는 읽고도 다시 그리지 않아 한 번 더 시킨다
# 함께 적은 숫자는 ColorScheme 이라는 글이다: kded 는 그 항목의 이름이 있어야 GTK 앱(Firefox 등)의 밝고 어두움을 되돌린다 (F-160)
gdbus emit --session --object-path /kdeglobals --signal org.kde.kconfig.notify.ConfigChanged \
  "{'WM': @aay [], 'General': [[byte 67, 111, 108, 111, 114, 83, 99, 104, 101, 109, 101]]}"
dbus-send --session --type=method_call --dest=org.kde.KWin /KWin org.kde.KWin.reconfigure
