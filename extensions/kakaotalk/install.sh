#!/bin/sh
# 앱 메뉴에 항목 하나. 카카오톡은 사람이 그것을 처음 누를 때 받는다 (bin/kakaotalk): 약관을 읽고 답할 사람이 화면 앞에 있을 때
# 로고는 깔린 카카오톡에서 꺼낸 그림(lib/icon.py)이다. 항목은 그 자리만 가리키고, 그림은 bin/kakaotalk 가 띄울 때마다 맞춘다:
# 항목은 엔진이 지킬 파일이라 깐 뒤에 고치면 지울 때 남는다 (규격 3.3 own). 그림이 아직 없으면 KDE 는 '모름' 아이콘을 그린다.
# StartupWMClass: Wine 의 창은 프로세스 이름(소문자)을 app_id 로 쓴다. 이것이 있어야 독·작업 표시줄이 창과 이 항목을 하나로 보고, 런처가 열린 창을 찾는다
set -eu
apps=$HOME/.local/share/applications
folder=$HOME/.local/share/kakaotalk
mkdir -p "$apps"
cat > "$apps/pocketop-kakaotalk.desktop" << EOF
[Desktop Entry]
Type=Application
Name=KakaoTalk
Name[ko]=카카오톡
Comment=Windows version, running on Wine
Comment[ko]=윈도우 판을 Wine 으로 돌려요
Exec=/opt/pocketop/bin/kakaotalk
Icon=$folder/pocketop-icon.png
StartupWMClass=kakaotalk.exe
Categories=Network;InstantMessaging;
Actions=setup;

[Desktop Action setup]
Name=Download and install again
Name[ko]=새로 받아 다시 설치
Exec=/opt/pocketop/bin/kakaotalk setup
EOF
# 카카오톡이 이미 깔려 있으면 (다시 깔기·업데이트) 로고를 지금 꺼낸다. 못 꺼내도 설치는 된다: 띄울 때 다시 해 본다
exe="$folder/drive_c/Program Files/Kakao/KakaoTalk/KakaoTalk.exe"
if [ -e "$exe" ]; then
  python3 lib/icon.py "$exe" "$folder/pocketop-icon.png" || true
fi
