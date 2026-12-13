#!/bin/sh
# 해제한 뒤 (규격 3.7). 파일은 엔진이 이미 되돌렸다. 떠 있는 데스크탑에 색이 바뀌었다고 알려 다시 읽게 하는 것만 남았다
set -eu
[ "$POCKETOP_DESKTOP_UP" = 1 ] || exit 0
dbus-send --session --type=signal /KGlobalSettings org.kde.KGlobalSettings.notifyChange int32:0 int32:0
