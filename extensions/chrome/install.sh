#!/bin/bash
# Google Chrome 을 Google 의 공식 apt 저장소에서 깔고, 데스크탑에서 Pocketop 설정으로 뜨게 한다 (#187, 결정 105).
# 저장소의 서명 키는 묶음에 있다 (etc/google-linux-signing-key.asc, 지문 EB4C 1BFD 4F04 2F6D DDCC EC91 7721 F63B D38B 4796).
# 깔 때만 그 키로 저장소를 잠깐 더한다. 그 뒤의 업데이트 저장소는 Chrome 패키지가 스스로 놓는다 (/etc/apt/sources.list.d/google-chrome.sources,
# 패키지를 지울 때 함께 지운다). 약관은 쓰는 사람이 Chrome 을 처음 열 때 읽고 동의한다 (bin/chrome): 설치 스크립트는 사람에게 물을 수 없다.
# 이미 깔려 있던 Chrome 은 받지 않고 그대로 쓴다. 엔진은 이 설치로 새로 생긴 패키지만 제거 때 지우므로, 원래 있던 Chrome 은 확장을 지워도 남는다.
set -euo pipefail
case ${POCKETOP_LANG:-${LC_ALL:-${LC_MESSAGES:-${LANG:-}}}} in ko*) ko=1 ;; *) ko='' ;; esac
t() { if [ -n "$ko" ]; then printf '%s\n' "$1"; else printf '%s\n' "$2"; fi; }
NEED=700   # MB. 받은 것 + 깔린 것
state=${POCKETOP_EXT_STATE:?}
mkdir -p "$state"
installed() { [ "$(dpkg-query -W -f '${db:Status-Abbrev}' google-chrome-stable 2>/dev/null)" = "ii " ]; }

# 처음 깔 때 Chrome 이 이미 있었으면 앱(0.5.4 까지)이나 사람이 깔면서 약관에 동의했다: 다시 묻지 않는다
if [ ! -e "$state/seen" ]; then
  if installed; then : > "$state/agreed"; fi
  : > "$state/seen"
fi

if ! installed; then
  free=$(df -Pm / | awk 'NR == 2 { print $4 }')
  [ "$free" -ge $NEED ] || { t "공간 부족: ${NEED}MB 필요, ${free}MB 남음" "Not enough space: ${NEED} MB needed, ${free} MB free"; exit 1; }
  work=$(mktemp -d "$state/apt.XXXXXX")
  trap 'rm -rf "${work:?}"' EXIT
  # 우분투의 저장소에 Google 의 저장소를 더한 목록을 이 설치에만 쓴다 (게스트의 /etc/apt 에는 쓰지 않는다)
  mkdir "$work/parts"
  for f in /etc/apt/sources.list.d/*.list /etc/apt/sources.list.d/*.sources; do
    [ -e "$f" ] && ln -s "$f" "$work/parts/"
  done
  cp etc/google-linux-signing-key.asc "$work/google.asc"
  printf 'Types: deb\nURIs: https://dl.google.com/linux/chrome/deb/\nSuites: stable\nComponents: main\nArchitectures: arm64\nSigned-By: %s\n' "$work/google.asc" > "$work/parts/pocketop-chrome.sources"
  # 키는 이 설치의 상태 폴더에 있어 apt 의 _apt 사용자가 읽지 못한다: 이 두 번만 root 로 받는다
  apt=(apt-get -o Dir::Etc::sourceparts="$work/parts" -o APT::Sandbox::User=root -o DPkg::Lock::Timeout=60)
  t "Google 저장소 읽는 중" "Reading Google’s repository"
  "${apt[@]}" update ||
    { t "Google 저장소를 읽을 수 없습니다. 네트워크를 확인하고 다시 설치하십시오" "Couldn’t read Google’s repository. Check the network and install again"; exit 1; }
  t "Chrome 받아 설치하는 중 (약 140MB)" "Downloading and installing Chrome (about 140 MB)"
  DEBIAN_FRONTEND=noninteractive "${apt[@]}" install -y --no-install-recommends google-chrome-stable ||
    { t "Chrome을 설치할 수 없습니다" "Couldn’t install Chrome"; exit 1; }
fi

# 메모리 절약 정책 (#312)
mkdir -p /etc/opt/chrome/policies/managed
cp etc/policy.json /etc/opt/chrome/policies/managed/pocketop-chrome.json
# 앱 메뉴의 Chrome 을 이 확장의 실행기로 (같은 이름이라 패키지의 항목을 가린다. 기본 브라우저로 골라도 이것이 뜬다)
apps=$HOME/.local/share/applications
mkdir -p "$apps"
sed 's#^Exec=/usr/bin/google-chrome-stable#Exec=/opt/pocketop/bin/chrome#' /usr/share/applications/google-chrome.desktop > "$apps/google-chrome.desktop"
