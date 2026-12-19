#!/bin/sh
# 떠 있는 카카오톡을 끝낸다. 파일과 패키지는 엔진이 지우고, 로그인과 대화가 든 폴더(data)는 엔진이 묻고 지운다
# Wine 을 껐으면 도는 것도 없다 (끌 때 모두 끝낸다)
[ -x /opt/pocketop/bin/pocketop-wine ] || exit 0
exec /opt/pocketop/bin/pocketop-wine stop "$HOME/.local/share/kakaotalk"
