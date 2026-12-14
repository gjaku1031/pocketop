#!/bin/bash
# KDE 는 앱 목록(sycoca)이 새로 만들어질 때 단축키를 등록하고 푼다. 세션의 환경으로 만들어야 메뉴를 찾는다 (앱이 남긴 파일)
[ "$POCKETOP_DESKTOP_UP" = 1 ] || exit 0
# 올린 뒤: 1.1.0 이 기본으로 쥐던 키를 푼다 (startup 은 다시 돌지 않는다)
if [ "$POCKETOP_ACTION" != uninstall ] && [ "${POCKETOP_ROLLBACK:-}" != 1 ]; then bin/launcher keys; fi
session=${XDG_RUNTIME_DIR:-/run/deck}/deck-session-env
bash -c '[ -r "$1" ] && . "$1"; exec kbuildsycoca6' sh "$session" > /dev/null 2>&1
exit 0
