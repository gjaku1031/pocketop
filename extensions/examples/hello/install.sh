#!/bin/sh
# 선언한 파일 둘을 만든다. 업데이트와 다시 깔기에도 불리므로 여러 번 돌아도 같은 결과여야 한다 (규격 3.10).
# 지우는 스크립트는 없다: 패키지와 선언한 파일은 엔진이 지운다.
# 파일에는 설치 폴더가 아니라 /opt/pocketop/bin 의 명령을 적는다: 설치 폴더의 경로는 판마다 다르다 (규격 4.1)
set -eu

cat > /etc/profile.d/hello-example.sh << 'EOF'
# shellcheck shell=sh
[ -t 1 ] && [ -x /opt/pocketop/bin/hello-example ] && /opt/pocketop/bin/hello-example line
EOF

apps=$HOME/.local/share/applications
mkdir -p "$apps"
cat > "$apps/hello-example.desktop" << 'EOF'
[Desktop Entry]
Type=Application
Name=Hello
Name[ko]=인사
Exec=/opt/pocketop/bin/hello-example show
Icon=utilities-terminal
Terminal=true
Categories=Utility;
EOF
