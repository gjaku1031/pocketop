#!/bin/sh
# 떠 있는 데스크탑에 알린다. 단축키: KDE 는 앱 목록(sycoca)이 새로 만들어질 때 X-KDE-Shortcuts 를 읽고 푼다.
# 배치: 지운 뒤에는 plasmashell 을 -9 로 끝낸다. 그냥 끝내면 기억하던 배치를 되돌린 파일 위에 도로 쓴다.
# 다시 띄우는 것은 앱의 지킴이(deck-plasmashell-keeper)가 5초 안에 한다.
[ "$POCKETOP_DESKTOP_UP" = 1 ] || exit 0
if [ "$POCKETOP_ACTION" = uninstall ] || [ "${POCKETOP_ROLLBACK:-}" = 1 ]; then pkill -9 -x plasmashell
elif [ "$POCKETOP_ACTION" = update ]; then bin/starter-mac menu-key off; fi   # 올린 뒤에는 startup 이 바로 돌지 않는다
# 앱 목록은 세션의 환경으로 만들어야 KDE 의 메뉴를 찾는다 (앱이 남긴 파일)
session=${XDG_RUNTIME_DIR:-/run/deck}/deck-session-env
bash -c '[ -r "$1" ] && . "$1"; exec kbuildsycoca6' sh "$session" >/dev/null 2>&1
exit 0
