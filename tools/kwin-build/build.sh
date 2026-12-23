#!/bin/bash
# 고친 libkwin6 deb 를 짓는다 (ADR-0084, UPSTREAM.md U-21): 우분투 KWin 소스 + DroidDeck 패치 + patches/ 의 상류 고침.
# 우리 것은 patches/ 의 상류 커밋뿐이다 (KDE 저장소의 것 그대로. 저장소 규칙에 따라 머리에서 지은이의 메일 주소만 뺐다). 나머지는 데스크탑 팩에 든 KWin(+droiddeck1)을 지은 재료와 같다.
#   우분투 소스     Launchpad 의 kwin 4:6.6.7-0ubuntu0.1 (.dsc 의 sha256 으로 고정하고, 나머지 둘의 해시는 .dsc 에 있다)
#   DroidDeck 패치  팩 ubuntu-r1-rc7 을 지은 commit 의 tools/ubuntu/patches/kwin
#   빌드 의존성     snapshot.ubuntu.com 의 그 팩이 지어진 때. 게스트의 Qt 와 어긋난 판에 묶이지 않게
# 고친 코드는 libkwin.so 에만 들어가 libkwin6 만 내보낸다. 다른 KWin 꾸러미는 libkwin6 를 '이 판 이상' 으로만 기대므로 그대로 쓴다.
# 소스 꾸러미(.dsc·.orig·.debian)도 같이 낸다: GPL 이 요구하는 대응 소스라 deb 와 같은 Release 에 올린다.
# usage: tools/kwin-build/build.sh <출력 폴더>     (arm64 리눅스와 docker, 한 시간 안팎. JOBS=동시에 돌 컴파일, 기본 2)
set -euo pipefail
UPSTREAM=6.6.7-0ubuntu0.1
SUFFIX=+droiddeck1+pocketop1
DSC_SHA=9cdfac3f0b3dd5de75f39902b21b41824ea08ef782a15e22c3d6233634de19e8
DROIDDECK=0a77f42803d940c056a5b490371239b3a55c1cb5
SNAPSHOT=20261127T230000Z
IMAGE=ubuntu:26.04@sha256:a8417def3fc37c2d8cf513fe69ef871d415a45a27847779fae461c5047710edd
here=$(cd "$(dirname "$0")" && pwd)

if [ "${1:-}" != --inside ]; then
  [ "$(uname -m)" = aarch64 ] || { echo "arm64 리눅스에서만 짓는다" >&2; exit 1; }
  out=$(realpath -m "${1:?출력 폴더}"); mkdir -p "$out"
  exec docker run --rm --cpus "${JOBS:-2}" -e "JOBS=${JOBS:-2}" -e "OWNER=$(id -u):$(id -g)" -v "$here:/kwin-build:ro" -v "$out:/out" \
    "$IMAGE" nice -n 10 bash /kwin-build/build.sh --inside
fi

export DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8 DEBFULLNAME='Pocketop contributors' DEBEMAIL=pocketop@example.com
# 빌드 날짜가 deb 에 들어가지 않게: changelog 의 날짜(아래)를 쓴다
SOURCE_DATE_EPOCH=$(date -ud "${SNAPSHOT:0:4}-${SNAPSHOT:4:2}-${SNAPSHOT:6:2} ${SNAPSHOT:9:2}:${SNAPSHOT:11:2}" +%s); export SOURCE_DATE_EPOCH
# snapshot 은 https 만 되고, 이미지에는 인증서가 없다. 처음 한 번은 지금 저장소에서 받는다
apt-get update -qq; apt-get install -y -qq --no-install-recommends ca-certificates > /dev/null
cat > /etc/apt/sources.list.d/ubuntu.sources <<EOF
Types: deb
URIs: https://snapshot.ubuntu.com/ubuntu/$SNAPSHOT
Suites: resolute resolute-updates resolute-security
Components: main universe
Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg
EOF
apt-get update -qq
apt-get install -y -qq --no-install-recommends --allow-downgrades build-essential devscripts equivs git patch curl > /dev/null

work=$(mktemp -d); cd "$work"
base=https://launchpad.net/ubuntu/+archive/primary/+sourcefiles/kwin/4:$UPSTREAM
curl -fsSLO --retry 3 "$base/kwin_$UPSTREAM.dsc"
echo "$DSC_SHA  kwin_$UPSTREAM.dsc" | sha256sum -c -
for f in "kwin_${UPSTREAM%%-*}.orig.tar.xz" "kwin_$UPSTREAM.debian.tar.xz"; do
  curl -fsSLO --retry 3 "$base/$f"
  # .dsc 의 Checksums-Sha256 칸: " <sha256> <크기> <이름>"
  awk -v f="$f" '/^Checksums-Sha256:/{on=1;next} /^[^ ]/{on=0} on && $3==f{print $1 "  " f}' "kwin_$UPSTREAM.dsc" | sha256sum -c -
done
dpkg-source --no-check -x "kwin_$UPSTREAM.dsc" kwin
git init -q droiddeck
git -C droiddeck fetch -q --depth 1 https://github.com/Droid-Deck/DroidDeck.git "$DROIDDECK"
git -C droiddeck checkout -q FETCH_HEAD -- tools/ubuntu/patches/kwin

cd kwin
# 소스 꾸러미만 받아도 무엇을 얹었는지 보이게 debian/patches 에 넣는다 (나중에 얹은 것이 뒤)
mkdir -p debian/patches; touch debian/patches/series
for p in "$work"/droiddeck/tools/ubuntu/patches/kwin/*.patch /kwin-build/patches/*.patch; do
  cp "$p" debian/patches/
  echo "${p##*/}" >> debian/patches/series
done
dpkg-source --before-build .   # 어긋나게 얹히는 것(fuzz)은 받지 않는다: 그러면 여기서 멈춘다
{ printf 'kwin (4:%s%s) resolute; urgency=medium\n\n' "$UPSTREAM" "$SUFFIX"
  printf '  * DroidDeck patches from commit %s.\n' "$DROIDDECK"
  printf '  * Backport KWin commit 5b20548dcb8e (6.7.0): direct scanout leaked buffers in the nested backend.\n'
  printf '\n -- %s <%s>  %s\n\n' "$DEBFULLNAME" "$DEBEMAIL" "$(date -uR -d "@$SOURCE_DATE_EPOCH")"
  cat debian/changelog; } > "$work/changelog"
mv "$work/changelog" debian/changelog
apt-get build-dep -y -qq --no-install-recommends ./ > /dev/null
export DEB_BUILD_OPTIONS="nocheck noddebs parallel=$JOBS"
dpkg-buildpackage -sa -us -uc --build=source,any > "$work/build.log" 2>&1 || { tail -60 "$work/build.log"; exit 1; }
cd "$work"
cp "libkwin6_$UPSTREAM${SUFFIX}_arm64.deb" "kwin_$UPSTREAM$SUFFIX.dsc" "kwin_$UPSTREAM$SUFFIX.debian.tar.xz" "kwin_${UPSTREAM%%-*}.orig.tar.xz" /out/
cp "$work/build.log" /out/build.log
cd /out; sha256sum ./*.deb ./*.dsc ./*.tar.xz; chown -R "$OWNER" /out
