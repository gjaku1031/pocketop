#!/bin/sh
# KWin 스크립트와 실행 항목을 놓는다. 여러 번 돌아도 같은 결과다 (규격 3.10).
# 앱의 옛 손질을 쓰는 데스크탑에는 같은 일을 하는 KWin 스크립트가 이미 있다: 둘이면 창을 서로 내렸다 올린다. 손질이 빠지면 startup 이 깐다 (bin/desktop-terminal setup)
set -eu
script=$HOME/.local/share/kwin/scripts/pocketop-desktop-terminal
rm -rf "$script"
if [ ! -e "$HOME/.local/share/applications/deck-toggle-terminal.desktop" ]; then
  mkdir -p "${script%/*}"
  cp -r kwin "$script"
fi
bin/desktop-terminal place
