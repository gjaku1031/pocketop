#!/bin/sh
# 위젯 파일을 바꾸거나 지운 뒤 plasmashell 을 다시 띄운다: 뜬 plasmashell 은 파일을 다시 읽지 않는다.
#  - 올렸을 때: 새 위젯이 보이게
#  - 지웠을 때(설치를 되돌린 때도): 앱의 옛 손질을 쓰는 데스크탑은 같은 위젯을 /usr/share 에도 두고 막대에 얹어 둔다. 스타터를 지우며
#    다시 뜨던 plasmashell 이 홈의 것을 골랐는데 읽기 전에 지워지면 칩이 깨진 그림으로 남는다 (F-157). /usr/share 의 것을 읽게 한다.
#    막대에 칩이 없으면(스타터가 배치를 되돌렸다) 둔다
# 처음 깔 때는 아직 막대에 위젯이 없거나 /usr/share 의 같은 것이 떠 있다.
# 죽은 plasmashell 은 앱의 지킴이(deck-plasmashell-keeper)가 5초 안에 다시 띄운다.
[ "$POCKETOP_DESKTOP_UP" = 1 ] || exit 0
if [ "$POCKETOP_ACTION" != update ]; then
  [ "$POCKETOP_ACTION" = uninstall ] || [ "${POCKETOP_ROLLBACK:-}" = 1 ] || exit 0
  grep -qsxF plugin=io.github.gjaku1031.pocketop.bar "$HOME/.config/plasma-org.kde.plasma.desktop-appletsrc" || exit 0
fi
pkill -x plasmashell
exit 0
