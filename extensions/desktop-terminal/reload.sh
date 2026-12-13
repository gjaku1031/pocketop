#!/bin/bash
# 떠 있는 KWin 에 알린다. KWin 은 설정을 다시 읽을 때 새로 생긴 스크립트를 띄우지만, 없어지거나 바뀐 것은 내리지 않는다: 먼저 내린다.
[ "$POCKETOP_DESKTOP_UP" = 1 ] || exit 0
kwin() { timeout 10 qdbus6 org.kde.KWin "$@" > /dev/null 2>&1; }
kwin /Scripting org.kde.kwin.Scripting.unloadScript pocketop-desktop-terminal
if [ "$POCKETOP_ACTION" = uninstall ] || [ "${POCKETOP_ROLLBACK:-}" = 1 ]; then
  timeout 10 qdbus6 org.kde.kglobalaccel /kglobalaccel org.kde.KGlobalAccel.unregister kwin DeckDesktopTerm > /dev/null 2>&1
fi
kwin /KWin org.kde.KWin.reconfigure
# 앱 목록은 세션의 환경으로 만들어야 KDE 의 메뉴를 찾는다 (앱이 남긴 파일). 단축키도 이때 등록되고 풀린다
session=${XDG_RUNTIME_DIR:-/run/deck}/deck-session-env
bash -c '[ -r "$1" ] && . "$1"; exec kbuildsycoca6' sh "$session" > /dev/null 2>&1
exit 0
