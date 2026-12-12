#!/bin/bash
# 데스크탑의 KWin 띄우기. 원본: 저장소 guest/assets/linux/deck-kwin.sh (앱이 켤 때마다 덮어씀)
# usage: deck-kwin <데스크탑 맨 위 pid> <kwin_wayland 인자…>   (deck-desktop 이 만든 kwin_wayland 가 부른다)
# kwin_wayland_wrapper 는 KWin 이 죽으면 열 번까지 혼자 다시 띄운다. 그러면 세션의 맨 위가 살아 있어 앱은 죽은 줄 모르고,
# 다시 뜬 KWin 에는 클립보드 다리와 Chrome 이 없다 (pocketop #114). 그래서 한 데스크탑에서 두 번째로 불리면 KWin 이 죽은 것으로 보고
# 데스크탑을 끝낸다: 다시 띄울지는 앱(gui/DesktopOwner)이 정한다
top=$1; shift
mark=$XDG_RUNTIME_DIR/deck-kwin-started   # deck-desktop 이 시작할 때 지운다
if [ -e "$mark" ]; then
  echo "[deck] KWin 이 끝나 데스크탑을 끝냄"
  kill "$top"
  exit 0   # 0 이면 래퍼도 다시 띄우지 않고 끝난다
fi
: > "$mark"
# KWin 이 죽으면 KCrash 가 충돌 보고 창(drkonqi)을 띄우고 그 창이 닫힐 때까지 KWin 을 붙잡는다. 창을 그릴 데스크탑은 이미 없어 영영 끝나지 않고,
# 래퍼는 죽은 줄도 모른다. 이 값이 있으면 KCrash 가 끼어들지 않는다
export KDE_DEBUG=1
exec /usr/bin/kwin_wayland "$@"
