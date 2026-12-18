#!/bin/sh
# Chrome(기본 브라우저), 패널 테마, KWin 기본값, ⌘⌥D, 칩 위젯, 앱 단축키의 실행 항목을 놓는다. 여러 번 돌아도 같은 결과다 (규격 3.10).
# 배치는 여기서 바꾸지 않는다: 막대는 뜬 plasmashell 만 만들 수 있어 데스크탑이 뜰 때(startup, bin/starter place) 한 번 한다.
set -eu
# Chrome 을 깔고 기본 브라우저로 (chrome/install.sh). 못 깔면 스타터 설치가 실패하고 엔진이 되돌린다
bash chrome/install.sh
share=/usr/local/share/pocketop-starter
theme=$HOME/.local/share/plasma/desktoptheme/pocketop
apps=$HOME/.local/share/applications
env=$HOME/.config/plasma-workspace/env
# 칩 위젯의 id 는 앱의 옛 손질이 /usr/share 에 두는 위젯과 같다: 홈의 것이 먼저라, 그 위젯을 이미 막대에 둔 데스크탑도 배치가 그대로다
chips=$HOME/.local/share/plasma/plasmoids/io.github.gjaku1031.pocketop.bar
rm -rf "$share" "$theme" "$chips"
mkdir -p "$share" "$theme" "$apps" "$env" "${chips%/*}"
cp -r xdg "$share/"
cp -r theme/. "$theme/"
cp -r plasmoid "$chips"
cp desktop/env.sh "$env/pocketop-starter.sh"
# 앱의 옛 손질을 쓰는 데스크탑에는 ⌘⌥D 가 이미 있다. 같은 키를 둘이 쥐면 나중 것이 빈 키로 굳는다. 손질이 그것을 치우면 startup 이 놓는다 (bin/starter)
[ -e "$apps/pocketop-toggle-dock.desktop" ] || cp desktop/dock.desktop "$apps/pocketop-dock.desktop"
exec bin/starter entries
