#!/bin/sh
# KDE 의 단축키는 엔진이 모른다: ⌘ 로 시작 메뉴를 여는 것을 되돌린다
bin/starter-mac menu-key on
# 배치 파일은 엔진이 사본으로 되돌린다. 다시 깔면 배치를 또 놓도록 표시만 지운다
rm -f "$POCKETOP_EXT_STATE/placed"
