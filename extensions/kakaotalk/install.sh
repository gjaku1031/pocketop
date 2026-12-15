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
  exit 0
fi
# 아직 카카오톡을 받지 않았으면 다음 할 일을 한 번 알린다 (폰 화면 오른쪽 칸, 규격 4.3 notify). 확장을 깐 것만으로는 아무 창도 뜨지 않는다.
# install 은 업데이트와 다시 깔기에도 돈다 (규격 3.10): 알렸으면 상태 폴더에 적어 두고 다시 알리지 않는다. 못 알렸으면 다음에 다시 해 본다
guided=${POCKETOP_EXT_STATE:?}/guided
[ ! -e "$guided" ] || exit 0
case ${POCKETOP_LANG:-${LC_ALL:-${LC_MESSAGES:-${LANG:-}}}} in ko*) ko=1 ;; *) ko='' ;; esac
t() { if [ -n "$ko" ]; then printf '%s' "$1"; else printf '%s' "$2"; fi; }
if pocketop-ext notify --tag guide --title "$(t "이렇게 시작해요" "Getting started")" "$(t \
"데스크탑의 앱 메뉴나 검색창에서 카카오톡을 여세요 (런처 확장에서 여는 키도 정할 수 있어요). 처음 열면 받기를 묻고, 카카오의 PC 판 설치 창이 떠요 → 설치 → 로그인. 처음 준비와 설치에 몇 분 걸리고, 그 뒤로는 창이 뜨기까지 30초쯤 걸려요." \
"Open KakaoTalk from the desktop’s app menu or search (the Launcher extension can also give it a key). The first time, it asks to download, then Kakao’s PC installer opens → install → log in. Getting ready and installing takes a few minutes the first time. After that the window takes about 30 seconds to appear.")"; then
  mkdir -p "$POCKETOP_EXT_STATE"
  : > "$guided"
fi
