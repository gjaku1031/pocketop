#!/bin/sh
# 해제한 뒤 (규격 3.7). 파일은 엔진이 이미 되돌렸다. 떠 있는 데스크탑이 다시 읽게 하는 것만 남았다
set -eu
[ "$POCKETOP_DESKTOP_UP" = 1 ] || exit 0
dbus-send --session --type=signal /KGlobalSettings org.kde.KGlobalSettings.notifyChange int32:0 int32:0   # 앱과 막대의 색
# 창 제목줄은 KWin 이 그리고, KWin 은 위의 것을 듣지 않는다 (F-163)
gdbus emit --session --object-path /kdeglobals --signal org.kde.kconfig.notify.ConfigChanged "{'WM': @aay []}"
theme/tell.sh
