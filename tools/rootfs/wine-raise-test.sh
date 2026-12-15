#!/bin/bash
# 윈도우 프로그램이 제 창을 앞으로 부를 때 KWin 에서도 앞으로 오는지 (#141 카카오톡: 열린 채팅방을 다시 열어도 뒤에 남음).
# 진짜 Hangover 와 KWin 으로 본다: 확장 wine 의 install.sh 가 Hangover(308 MB)를 받아 이미지에 깐다. 처음 한 번은 몇 분 걸린다.
# usage: tools/rootfs/wine-raise-test.sh
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
here=$root/tools/rootfs/plasma-container
command -v docker > /dev/null || { echo "FAIL docker 없음"; exit 1; }
base=deck-plasma-test:$(sha256sum < "$here/Dockerfile" | cut -c1-12)
docker image inspect "$base" > /dev/null 2>&1 || docker build -q -t "$base" - < "$here/Dockerfile" > /dev/null
# Hangover 의 판이 바뀌면(install.sh) 이미지도 새로
image=deck-wine-raise-test:$( (cat "$here/Dockerfile" "$root/extensions/wine/install.sh") | sha256sum | cut -c1-12)
docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" -f - "$root/extensions/wine" > /dev/null << END
FROM $base
RUN apt-get update && apt-get install -y --no-install-recommends python3-gi clang lld llvm fonts-nanum curl ca-certificates && rm -rf /var/lib/apt/lists/*
COPY install.sh /wine/install.sh
COPY lib /wine/lib
RUN cd /wine && apt-get update && POCKETOP_EXT_STATE=/tmp/wine-state ./install.sh && rm -rf /var/lib/apt/lists/* /tmp/wine-state /wine
END
out=$(mktemp -d); trap 'rm -rf "$out"' EXIT
docker run --rm --cap-add SYS_NICE -v "$root/extensions/wine:/ext:ro" -v "$here:/deck:ro" -v "$out:/out" "$image" bash /deck/wine-raise.sh 2>&1 |
  grep -v '^dbus-run-session: ignoring' | tee "$out/all.log"
! grep -q '^FAIL' "$out/all.log" && grep -q '^끝까지 돌았음' "$out/all.log"
