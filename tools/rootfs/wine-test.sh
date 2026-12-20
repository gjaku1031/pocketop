#!/bin/bash
# 앱의 Wine 을 진짜 Hangover 와 KWin 으로 보는 시험들의 공통 (wine-app-test.sh, wine-raise-test.sh, wine-paste-test.sh): 이미지를 만들고 plasma-container 의 시험 하나를 돌린다.
# 앱이 데스크탑과 함께·Windows 프로그램 준비로 부르는 pocketop-wine-install 이 Hangover(308 MB)와 FEX(2 MB)를 받아 이미지에 깐다. 처음 한 번은 몇 분 걸린다.
# usage: tools/rootfs/wine-test.sh <plasma-container 안의 시험 이름> [Wine 폴더, 기본은 이 저장소의 guest/rootfs/usr/local/lib/pocketop/wine]
#   폴더를 주면 그 파일로 돈다: 고치기 전 것과 견줄 때 (예: git worktree 의 같은 폴더)
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
here=$root/tools/rootfs/plasma-container
home=$root/guest/rootfs/usr/local/lib/pocketop/wine
name=$1 wine=$(realpath "${2:-$home}")
command -v docker > /dev/null || { echo "FAIL docker 없음"; exit 1; }
base=pocketop-plasma-test:$(sha256sum < "$here/Dockerfile" | cut -c1-12)
docker image inspect "$base" > /dev/null 2>&1 || docker build -q -t "$base" - < "$here/Dockerfile" > /dev/null
# Hangover 의 판이 바뀌면(pocketop-wine-install) 이미지도 새로
install=$root/guest/rootfs/usr/local/sbin/pocketop-wine-install
# 켜짐 표시·어느 FEX 인지(/var/lib/pocketop)와 스크립트(/wine-install, --status 를 본다)는 남긴다. 감싸개 링크는 시험이 잇는다
recipe="FROM $base
RUN apt-get update && apt-get install -y --no-install-recommends python3-gi clang lld llvm fonts-nanum curl ca-certificates && rm -rf /var/lib/apt/lists/*
COPY . /wine-install
RUN apt-get update && POCKETOP_WINE_HOME=/wine-install POCKETOP_WINE_LINK=/tmp/wine-link /wine-install/pocketop-wine-install && rm -rf /var/lib/apt/lists/* /tmp/wine-link"
image=pocketop-wine-raise-test:$( (cat "$here/Dockerfile" "$install"; echo "$recipe") | sha256sum | cut -c1-12)
ctx=$(mktemp -d); trap 'rm -rf "$ctx"' EXIT
cp "$install" "$home/slim.py" "$home/hangul-keyboards.py" "$ctx/"
docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" -f - "$ctx" <<< "$recipe" > /dev/null
# 시험에만 쓰는 도구는 그 위에 따로 얹는다: 고쳐도 Hangover 를 다시 받지 않는다
tools="RUN apt-get update && apt-get install -y --no-install-recommends wl-clipboard && rm -rf /var/lib/apt/lists/*"
image2=pocketop-wine-test:$(printf '%s\n%s\n' "$image" "$tools" | sha256sum | cut -c1-12)
docker image inspect "$image2" > /dev/null 2>&1 || printf 'FROM %s\n%s\n' "$image" "$tools" | docker build -q -t "$image2" - > /dev/null
out=$(mktemp -d); trap 'rm -rf "$ctx" "$out"' EXIT
docker run --rm --cap-add SYS_NICE -v "$wine:/wine:ro" -v "$here:/pocketop:ro" -v "$out:/out" "$image2" bash "/pocketop/$name.sh" 2>&1 |
  grep --line-buffered -v '^dbus-run-session: ignoring' | tee "$out/all.log"
! grep -q '^FAIL' "$out/all.log" && grep -q '^끝까지 돌았음' "$out/all.log"
