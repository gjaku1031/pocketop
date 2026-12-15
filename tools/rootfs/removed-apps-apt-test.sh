#!/bin/bash
# 지운 앱을 apt 가 다시 깔지 않는지, 사람이 apt install 로 깔면 깔리는지 (결정 104): 진짜 apt 로, 우분투 컨테이너에서 1~2분.
# 처음에 우분투 저장소에서 python3 을 받는다. 저장소의 removed_apps.py·pocketop-removed-apps·apt 껍데기·apt 훅을 넣고, 작은 가짜 패키지(앱 kate, 데스크탑 세션, kate 를 추천하는 묶음)를
# 컨테이너 안의 저장소에 올려 쓴다:
#  1. apt 로 지운 앱은 dpkg 가 돈 뒤 목록과 Pin -1 에 들고, 추천으로도 다시 깔리지 않는다
#  2. apt install kate (껍데기를 거친 이름만 준 설치) 는 깔리고 목록에서 빠진다
#  3. 깔린 채 파일만 지운 앱은 apt update 뒤 적혀, 새 판이 나와도 apt upgrade 가 되살리지 않는다. apt install 로 이름을 주면 새 판이 온다
# 규칙 자체(무엇을 적나, 파일 걷기)는 removed_apps_test.py.
# usage: tools/rootfs/removed-apps-apt-test.sh   (이미지를 고르려면 POCKETOP_APT_IMAGE, 기본 ubuntu:24.04)
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
command -v docker > /dev/null || { echo "FAIL docker 없음"; exit 1; }
R=$root/guest/rootfs
docker run --rm -i \
  -v "$R/usr/local/lib/pocketop:/usr/local/lib/pocketop:ro" \
  -v "$R/usr/local/sbin/pocketop-removed-apps:/usr/local/sbin/pocketop-removed-apps:ro" \
  -v "$R/usr/local/sbin/apt:/usr/local/sbin/apt:ro" -v "$R/usr/local/sbin/apt-get:/usr/local/sbin/apt-get:ro" \
  -v "$R/etc/apt/apt.conf.d/70pocketop-removed:/etc/apt/apt.conf.d/70pocketop-removed:ro" \
  "${POCKETOP_APT_IMAGE:-ubuntu:24.04}" bash -s <<'IN'
set -uo pipefail
export DEBIAN_FRONTEND=noninteractive PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
fail=0
eq() { if [ "$2" = "$3" ]; then echo "ok   $1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$2" "$3"; fail=1; fi; }
ver() { dpkg-query -W -f='${db:Status-Status} ${Version}' "$1" 2>/dev/null; }
# 게스트에는 python3 이 있다 (데스크탑 설치가 쓴다). base 이미지에는 없어 먼저 받고, 그 뒤로는 이 저장소만 쓴다
/usr/bin/apt-get update -qq > /dev/null && /usr/bin/apt-get install -y -qq --no-install-recommends python3-minimal > /dev/null 2>&1 || { echo "FAIL python3 받기"; exit 1; }
rm -f /etc/apt/sources.list.d/* /etc/apt/sources.list
mkdir -p /repo /tmp/b
deb() { # deb <이름> <판> [Depends] [Recommends]: kate 면 실행 파일과 실행 항목을 넣는다
  local d=/tmp/b/$1-$2; rm -rf "$d"; mkdir -p "$d/DEBIAN"
  printf 'Package: %s\nVersion: %s\nArchitecture: all\nMaintainer: t <t@example.com>\nDescription: t\n' "$1" "$2" > "$d/DEBIAN/control"
  [ -z "${3:-}" ] || echo "Depends: $3" >> "$d/DEBIAN/control"
  [ -z "${4:-}" ] || echo "Recommends: $4" >> "$d/DEBIAN/control"
  if [ "$1" = kate ]; then
    mkdir -p "$d/usr/bin" "$d/usr/share/applications"
    echo "#!/bin/sh" > "$d/usr/bin/kate"; chmod +x "$d/usr/bin/kate"
    printf '[Desktop Entry]\nName=Kate\nExec=kate\nType=Application\n' > "$d/usr/share/applications/org.kde.kate.desktop"
  fi
  dpkg-deb -b "$d" "/repo/$1_$2_all.deb" > /dev/null
}
publish() { # 저장소 목록 (base 이미지에는 apt-ftparchive 가 없다)
  local f
  for f in /repo/*.deb; do
    dpkg-deb -f "$f"; printf 'Filename: ./%s\nSize: %s\nSHA256: %s\n\n' "${f##*/}" "$(stat -c %s "$f")" "$(sha256sum < "$f" | cut -d' ' -f1)"
  done > /repo/Packages
  /usr/bin/apt-get update -qq > /dev/null 2>&1
}
deb plasma-workspace 1; deb kwin-wayland 1; deb kate 1; deb kde-apps 1 "" kate
echo 'deb [trusted=yes] file:/repo ./' > /etc/apt/sources.list.d/repo.list
publish
apt-get install -y -qq --no-install-recommends plasma-workspace kwin-wayland kate > /dev/null 2>&1
# 깐 데스크탑의 모양: 표시, 팩에 든 이름, 앱 목록
mkdir -p /var/lib/pocketop /usr/local/share/pocketop
echo pack=x > /var/lib/pocketop/desktop-installed
printf 'plasma-workspace\nkwin-wayland\nkate\nkde-apps\n' > /var/lib/pocketop/desktop-pack-names
printf '# t\nkate\n' > /usr/local/share/pocketop/desktop-apps.list
/usr/local/sbin/pocketop-removed-apps sync
eq "깔린 앱은 적지 않는다" "" "$(cat /var/lib/pocketop/removed-apps 2>/dev/null)"

# 1. apt 로 지움
apt-get remove -y -qq kate > /dev/null 2>&1
eq "1. 지운 앱이 목록에 든다 (dpkg 뒤 훅)" kate "$(cat /var/lib/pocketop/removed-apps)"
eq "1. apt 규칙" "-1" "$(apt-cache policy kate | sed -n 's/^ *1 \(-1\)$/\1/p' | head -1)"
apt-get install -y -qq kde-apps > /dev/null 2>&1
eq "1. 다른 패키지가 추천해도 깔리지 않는다" not-installed "$(ver kate | cut -d" " -f1)"
/usr/bin/apt-get install -y -qq kate > /dev/null 2>&1
eq "1. 껍데기를 지나지 않은 이름만 준 설치는 막힌다 (Pin -1)" not-installed "$(ver kate | cut -d" " -f1)"

# 2. 사람이 apt install 로 다시 깜
apt install -y -qq kate > /dev/null 2>&1
eq "2. apt install kate 는 깔린다" "installed 1" "$(ver kate)"
eq "2. 목록에서 빠지고 규칙 파일도 없다" ":no" "$(cat /var/lib/pocketop/removed-apps):$([ -e /etc/apt/preferences.d/pocketop-removed ] && echo yes || echo no)"

# 3. 깔린 채 파일만 지움 (Firefox 의 폴더를 지운 것처럼), 그 뒤 새 판
rm /usr/bin/kate /usr/share/applications/org.kde.kate.desktop
deb kate 2; publish   # /usr/bin/apt-get update 는 껍데기를 지나지 않아도 훅(APT::Update::Post-Invoke)이 적는다
eq "3. apt update 뒤 적힌다" kate "$(cat /var/lib/pocketop/removed-apps)"
apt-get upgrade -y -qq > /dev/null 2>&1; apt full-upgrade -y -qq > /dev/null 2>&1
eq "3. apt upgrade 가 새 판으로 되살리지 않는다" "installed 1:no" "$(ver kate):$([ -e /usr/bin/kate ] && echo yes || echo no)"
apt-get install -y -qq kate > /dev/null 2>&1
eq "3. apt-get install kate 는 새 판을 깐다" "installed 2:yes" "$(ver kate):$([ -e /usr/bin/kate ] && echo yes || echo no)"
eq "3. 목록에서 빠진다" "" "$(cat /var/lib/pocketop/removed-apps)"
exit $fail
IN
