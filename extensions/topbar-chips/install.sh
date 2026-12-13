#!/bin/sh
# 위젯 꾸러미를 사용자 홈에 놓는다. 여러 번 돌아도 같은 결과다 (규격 3.10). 지우는 일은 엔진이 한다.
# id 는 앱의 옛 손질이 /usr/share 에 두는 위젯과 같다: 홈의 것이 먼저라, 그 위젯을 이미 막대에 둔 데스크탑도 배치가 그대로다.
set -eu
to=$HOME/.local/share/plasma/plasmoids/io.github.gjaku1031.pocketop.bar
rm -rf "$to"
mkdir -p "${to%/*}"
cp -r plasmoid "$to"
