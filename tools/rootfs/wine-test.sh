#!/bin/bash
# 확장 wine 을 진짜 Hangover 와 KWin 으로 보는 시험들의 공통 (wine-raise-test.sh, wine-paste-test.sh): 이미지를 만들고 plasma-container 의 시험 하나를 돌린다.
# 확장 wine 의 install.sh 가 Hangover(308 MB)를 받아 이미지에 깐다. 처음 한 번은 몇 분 걸린다.
# usage: tools/rootfs/wine-test.sh <plasma-container 안의 시험 이름> [확장 wine 의 폴더, 기본은 이 저장소의 것]
#   폴더를 주면 그 묶음으로 돈다: 고치기 전 것과 견줄 때 (예: git worktree 의 extensions/wine)
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
here=$root/tools/rootfs/plasma-container
name=$1 ext=$(realpath "${2:-$root/extensions/wine}")
command -v docker > /dev/null || { echo "FAIL docker 없음"; exit 1; }
base=pocketop-plasma-test:$(sha256sum < "$here/Dockerfile" | cut -c1-12)
docker image inspect "$base" > /dev/null 2>&1 || docker build -q -t "$base" - < "$here/Dockerfile" > /dev/null
# Hangover 의 판이 바뀌면(install.sh) 이미지도 새로
image=pocketop-wine-raise-test:$( (cat "$here/Dockerfile" "$root/extensions/wine/install.sh") | sha256sum | cut -c1-12)
docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" -f - "$root/extensions/wine" > /dev/null << END
FROM $base
RUN apt-get update && apt-get install -y --no-install-recommends python3-gi clang lld llvm fonts-nanum curl ca-certificates && rm -rf /var/lib/apt/lists/*
COPY install.sh /wine/install.sh
COPY lib /wine/lib
RUN cd /wine && apt-get update && POCKETOP_EXT_STATE=/tmp/wine-state ./install.sh && rm -rf /var/lib/apt/lists/* /tmp/wine-state /wine
END
# 시험에만 쓰는 도구는 그 위에 따로 얹는다: 고쳐도 Hangover 를 다시 받지 않는다
tools="RUN apt-get update && apt-get install -y --no-install-recommends wl-clipboard && rm -rf /var/lib/apt/lists/*"
image2=pocketop-wine-test:$(printf '%s\n%s\n' "$image" "$tools" | sha256sum | cut -c1-12)
docker image inspect "$image2" > /dev/null 2>&1 || printf 'FROM %s\n%s\n' "$image" "$tools" | docker build -q -t "$image2" - > /dev/null
out=$(mktemp -d); trap 'rm -rf "$out"' EXIT
docker run --rm --cap-add SYS_NICE -v "$ext:/ext:ro" -v "$here:/pocketop:ro" -v "$out:/out" "$image2" bash "/pocketop/$name.sh" 2>&1 |
  grep -v '^dbus-run-session: ignoring' | tee "$out/all.log"
! grep -q '^FAIL' "$out/all.log" && grep -q '^끝까지 돌았음' "$out/all.log"
