#!/bin/sh
# 패널 테마, KWin 기본값, ⌘⌥D 를 놓는다. 여러 번 돌아도 같은 결과다 (규격 3.10).
# 배치는 여기서 바꾸지 않는다: 막대는 뜬 plasmashell 만 만들 수 있어 데스크탑이 뜰 때(startup, bin/starter-mac place) 한 번 한다.
set -eu
share=/usr/local/share/pocketop-starter-mac
theme=$HOME/.local/share/plasma/desktoptheme/deck
apps=$HOME/.local/share/applications
env=$HOME/.config/plasma-workspace/env
rm -rf "$share" "$theme"
mkdir -p "$share" "$theme" "$apps" "$env"
cp -r xdg "$share/"
cp -r theme/. "$theme/"
cp desktop/env.sh "$env/pocketop-starter-mac.sh"
# 앱의 옛 손질을 쓰는 데스크탑에는 ⌘⌥D 가 이미 있다. 같은 키를 둘이 쥐면 나중 것이 빈 키로 굳는다. 손질이 그것을 치우면 startup 이 놓는다 (bin/starter-mac)
[ -e "$apps/deck-toggle-dock.desktop" ] || cp desktop/dock.desktop "$apps/pocketop-dock.desktop"
