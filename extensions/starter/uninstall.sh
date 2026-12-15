#!/bin/sh
# KDE 의 단축키는 엔진이 모른다: ⌘ 로 시작 메뉴를 여는 것을 되돌린다
bin/starter menu-key on
# 배치 파일은 엔진이 사본으로 되돌린다. 다시 깔면 배치를 또 놓도록 표시만 지운다
rm -f "$POCKETOP_EXT_STATE/placed" "$POCKETOP_EXT_STATE/unplace"
# 앱 단축키의 실행 항목: 설정을 바꾸면 다시 쓰므로 엔진의 눈에는 고쳐진 파일이다. 남지 않게 여기서 지운다
rm -f "$HOME"/.local/share/applications/pocketop-launcher-*.desktop
