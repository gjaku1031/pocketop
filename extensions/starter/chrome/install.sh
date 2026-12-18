#!/bin/bash
# Google Chrome 을 깔고 기본 브라우저로 둔다. install.sh 가 부른다 (깔 때와 올릴 때). 여러 번 돌아도 같은 결과다.
#  - 받기: Google 의 공식 apt 저장소. 서명 키는 이 폴더에 있다 (google-linux-signing-key.asc,
#    지문 EB4C 1BFD 4F04 2F6D DDCC EC91 7721 F63B D38B 4796, https://dl.google.com/linux/linux_signing_key.pub).
#    깔 때만 그 키로 저장소를 잠깐 더한다. 그 뒤의 업데이트 저장소는 Chrome 패키지가 스스로 놓고, 지울 때 함께 치운다.
#  - 묻지 않는다: apt 의 물음은 모두 기본값으로 넘긴다. 이미 깔린 Chrome 은 받지 않고 그대로 쓴다.
#  - 실행 항목: 게스트는 root 로 돌아 Chrome 이 샌드박스 없이만 뜬다. 패키지의 항목을 홈에 베껴 실행 줄마다 --no-sandbox 를 붙인다
#    (홈의 항목이 /usr/share 의 같은 이름을 가린다). --test-type 은 그 플래그의 경고 막대를 감춘다.
#  - 기본 브라우저: /etc/xdg/kde-mimeapps.list. KDE 데스크탑에서는 /etc/xdg/mimeapps.list 보다 먼저 읽히고,
#    사람이 KDE 에서 고른 것(~/.config/mimeapps.list)이 이긴다.
#  - 지우면: 엔진이 위 두 파일을 설치 전으로 되돌리고, 이 설치가 새로 깐 Chrome 만 지운다. 원래 있던 Chrome 과 프로필은 남는다.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
case ${POCKETOP_LANG:-${LC_ALL:-${LC_MESSAGES:-${LANG:-}}}} in ko*) ko=1 ;; *) ko='' ;; esac
t() { if [ -n "$ko" ]; then printf '%s\n' "$1"; else printf '%s\n' "$2"; fi; }
NEED=700   # MB. 받은 것 + 깔린 것
PKG=google-chrome-stable
ENTRY=/usr/share/applications/google-chrome.desktop
installed() { [ "$(dpkg-query -W -f '${db:Status-Abbrev}' "$PKG" 2>/dev/null)" = "ii " ]; }

if ! installed; then
  free=$(df -Pm / | awk 'NR == 2 { print $4 }')
  [ "$free" -ge $NEED ] || { t "Chrome 설치 공간 부족: ${NEED}MB 필요, ${free}MB 남음" "Not enough space for Chrome: ${NEED} MB needed, ${free} MB free"; exit 1; }
  work=$(mktemp -d "${POCKETOP_EXT_STATE:?}/apt.XXXXXX")
  trap 'rm -rf "${work:?}"' EXIT
  # 우분투의 저장소에 Google 의 저장소를 더한 목록을 이 설치에만 쓴다 (게스트의 /etc/apt 에는 쓰지 않는다)
  mkdir "$work/parts"
  for f in /etc/apt/sources.list.d/*.list /etc/apt/sources.list.d/*.sources; do
    [ -e "$f" ] && ln -s "$f" "$work/parts/"
  done
  cp "$here/google-linux-signing-key.asc" "$work/google.asc"
  printf 'Types: deb\nURIs: https://dl.google.com/linux/chrome/deb/\nSuites: stable\nComponents: main\nArchitectures: arm64\nSigned-By: %s\n' "$work/google.asc" > "$work/parts/pocketop-chrome.sources"
  # 키는 이 설치의 상태 폴더에 있어 apt 의 _apt 사용자가 읽지 못한다: 이 두 번만 root 로 받는다
  apt=(apt-get -o Dir::Etc::sourceparts="$work/parts" -o APT::Sandbox::User=root -o DPkg::Lock::Timeout=60
       -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold)
  t "Google 저장소 읽는 중" "Reading Google’s repository"
  "${apt[@]}" update ||
    { t "Google 저장소를 읽을 수 없습니다. 네트워크를 확인하고 다시 설치하십시오" "Couldn’t read Google’s repository. Check the network and install again"; exit 1; }
  t "Chrome 받아 설치하는 중 (약 140MB)" "Downloading and installing Chrome (about 140 MB)"
  DEBIAN_FRONTEND=noninteractive "${apt[@]}" install -y --no-install-recommends "$PKG" ||
    { t "Chrome을 설치할 수 없습니다" "Couldn’t install Chrome"; exit 1; }
fi

[ -r "$ENTRY" ] || { t "Chrome의 실행 항목이 없습니다 ($ENTRY)" "Chrome’s launcher entry is missing ($ENTRY)"; exit 1; }
apps=$HOME/.local/share/applications
mkdir -p "$apps"
sed -e '/^Exec=/{/--no-sandbox/!s/^Exec=\([^ ]*\)/Exec=\1 --no-sandbox --test-type/}' "$ENTRY" > "$apps/google-chrome.desktop.new"
mv "$apps/google-chrome.desktop.new" "$apps/google-chrome.desktop"

mime=/etc/xdg/kde-mimeapps.list
mkdir -p "${mime%/*}"
printf '%s\n' '# Pocketop 스타터: 기본 브라우저는 Chrome. KDE 에서 다른 것을 고르면 그것이 이긴다' \
  '[Default Applications]' \
  'text/html=google-chrome.desktop' \
  'application/xhtml+xml=google-chrome.desktop' \
  'x-scheme-handler/http=google-chrome.desktop' \
  'x-scheme-handler/https=google-chrome.desktop' > "$mime.new"
mv "$mime.new" "$mime"
