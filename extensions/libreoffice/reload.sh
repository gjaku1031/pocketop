#!/bin/sh
# 떠 있는 데스크탑이 앱 메뉴와 기본 앱을 다시 읽게 한다. 꺼져 있으면 다음에 뜰 때 KDE 가 스스로 읽는다
[ "$POCKETOP_DESKTOP_UP" = 1 ] || exit 0
# 앱 목록은 세션의 환경으로 만들어야 KDE 의 메뉴를 찾는다 (앱이 남긴 파일)
session=${XDG_RUNTIME_DIR:-/run/pocketop}/pocketop-session-env
bash -c '[ -r "$1" ] && . "$1"; exec kbuildsycoca6' sh "$session" >/dev/null 2>&1
exit 0
