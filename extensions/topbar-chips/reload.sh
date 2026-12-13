#!/bin/sh
# 올린 위젯을 보이게 plasmashell 을 다시 띄운다: 뜬 plasmashell 은 읽어 둔 QML 을 버리지 않는다.
# 처음 깔 때는 아직 막대에 위젯이 없고, 지울 때는 이 확장에 기대는 스타터가 먼저 배치를 되돌린 뒤다.
# 죽은 plasmashell 은 앱의 지킴이(deck-plasmashell-keeper)가 5초 안에 다시 띄운다.
[ "$POCKETOP_DESKTOP_UP" = 1 ] && [ "$POCKETOP_ACTION" = update ] || exit 0
pkill -x plasmashell
exit 0
