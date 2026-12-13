#!/bin/sh
# 앱 메뉴에 항목 하나. 카카오톡은 사람이 그것을 처음 누를 때 받는다 (bin/kakaotalk): 약관을 읽고 답할 사람이 화면 앞에 있을 때
set -eu
apps=$HOME/.local/share/applications
mkdir -p "$apps"
cat > "$apps/pocketop-kakaotalk.desktop" << 'EOF'
[Desktop Entry]
Type=Application
Name=KakaoTalk
Name[ko]=카카오톡
Comment=Windows version, running on Wine
Comment[ko]=윈도우 판을 Wine 으로 돌려요
Exec=/opt/pocketop/bin/kakaotalk
Icon=internet-chat
Categories=Network;InstantMessaging;
Actions=setup;

[Desktop Action setup]
Name=Download and install again
Name[ko]=새로 받아 다시 설치
Exec=/opt/pocketop/bin/kakaotalk setup
EOF
