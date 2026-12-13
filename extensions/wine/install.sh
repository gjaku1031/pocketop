#!/bin/bash
# Hangover(arm64 Wine)를 공식 Release 에서 받아 확인하고, 줄여서 깐다. 우리는 주소와 sha256 만 갖고 있다.
set -euo pipefail
case ${LANG:-} in ko*) ko=1 ;; *) ko='' ;; esac
t() { if [ -n "$ko" ]; then printf '%s\n' "$1"; else printf '%s\n' "$2"; fi; }
VERSION=11.16 TAIL=+pocketop1
FILE=hangover_${VERSION}_ubuntu2604_resolute_arm64.tar
URL=https://github.com/AndreRH/hangover/releases/download/hangover-$VERSION/$FILE
SHA=bdf7d91d67367a3dc6e856be3c6ab16e8d3b9049e7cd197844df20a7e4b45c52
NEED=1500   # MB. 받은 것 + 줄인 deb + 깔린 것 (재 본 값에 여유를 더함)

mkdir -p /usr/local/share/pocketop-wine/hangul
python3 lib/hangul-keyboards.py /usr/local/share/pocketop-wine/hangul

# 다시 깔기: 이미 이 판이면 받지 않는다
[ "$(dpkg-query -W -f '${db:Status-Abbrev}${Version}' hangover-wine 2>/dev/null)" != "ii $VERSION~resolute$TAIL" ] || exit 0

free=$(df -Pm / | awk 'NR == 2 { print $4 }')
[ "$free" -ge $NEED ] || { t "빈자리가 모자라요: ${NEED} MB 가 있어야 하는데 ${free} MB 남았어요" "Not enough space: ${NEED} MB needed, ${free} MB free"; exit 1; }

# 받은 것은 상태 폴더의 새 폴더에 둔다. 끝나면(실패해도) 지운다
mkdir -p "${POCKETOP_EXT_STATE:?}"
work=$(mktemp -d "$POCKETOP_EXT_STATE/work.XXXXXX")
trap 'rm -rf "${work:?}"' EXIT
t "Hangover $VERSION 받는 중 (308 MB)" "Downloading Hangover $VERSION (308 MB)"
curl -fsSL --retry 5 --proto '=https' --proto-redir '=https' -o "$work/$FILE" "$URL" ||
  { t "Hangover 를 받지 못했어요. 네트워크를 확인하고 다시 설치하세요" "Couldn’t download Hangover. Check the network and install again"; exit 1; }
echo "$SHA  $work/$FILE" | sha256sum -c --quiet - ||
  { t "받은 Hangover 가 확인된 파일과 달라서 설치하지 않았어요" "The downloaded Hangover doesn’t match the checked file, so it wasn’t installed"; exit 1; }
t "줄이는 중" "Trimming"
python3 lib/slim.py "$work/$FILE" "$work"
t "설치하는 중" "Installing"
# --no-remove: 우분투의 wine 과는 같이 깔 수 없다. 사람이 깐 것을 지우지 않고 멈춘다
apt-get install -y --no-install-recommends --no-remove -o DPkg::Lock::Timeout=60 "$work"/*.deb ||
  { t "Hangover 를 설치하지 못했어요. 우분투의 wine 이 깔려 있으면 먼저 지우세요" "Couldn’t install Hangover. If Ubuntu’s wine is installed, remove it first"; exit 1; }
