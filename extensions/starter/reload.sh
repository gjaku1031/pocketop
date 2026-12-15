#!/bin/sh
# 떠 있는 데스크탑에 알린다. 데스크탑이 떠 있지 않으면 할 일이 없다.
#  - 지웠을 때(설치를 되돌린 때도): plasmashell 을 -9 로 끝낸다. 그냥 끝내면 기억하던 배치를 되돌린 파일 위에 도로 쓴다.
#    앱의 옛 손질을 쓰는 데스크탑은 같은 칩 위젯을 /usr/share 에도 두므로, 다시 뜬 plasmashell 은 그것을 읽는다 (F-157)
#  - 깔거나 올렸을 때: 바뀐 칩 위젯이 보이게 막대에 칩이 있으면 plasmashell 을 다시 띄운다 (뜬 plasmashell 은 파일을 다시 읽지 않는다).
#    맥 스타일 스타터·상단바 칩에서 갈아탄 데스크탑이 그렇다. 앱 단축키를 맞춘다 (startup 은 올린 뒤에는 돌지 않는다)
# 죽은 plasmashell 은 앱의 지킴이(pocketop-plasmashell-keeper)가 5초 안에 다시 띄운다.
[ "$POCKETOP_DESKTOP_UP" = 1 ] || exit 0
if [ "$POCKETOP_ACTION" = uninstall ] || [ "${POCKETOP_ROLLBACK:-}" = 1 ]; then
  pkill -9 -x plasmashell
else
  [ "$POCKETOP_ACTION" != update ] || bin/starter menu-key off
  bin/starter keys
  ! grep -qsxF plugin=io.github.gjaku1031.pocketop.bar "$HOME/.config/plasma-org.kde.plasma.desktop-appletsrc" || pkill -x plasmashell
fi
# 앱 목록은 세션의 환경으로 만들어야 KDE 의 메뉴를 찾는다 (앱이 남긴 파일). KDE 는 이때 단축키를 등록하고 푼다
session=${XDG_RUNTIME_DIR:-/run/pocketop}/pocketop-session-env
bash -c '[ -r "$1" ] && . "$1"; exec kbuildsycoca6' sh "$session" >/dev/null 2>&1
exit 0
