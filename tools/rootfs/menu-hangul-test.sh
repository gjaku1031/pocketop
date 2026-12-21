#!/bin/bash
# 앱 메뉴의 한글 시험 (F-171): 컨테이너의 진짜 Plasma·KWin(화면 없음)에서 앱 메뉴를 열고 바로 친 첫 글자가 한글이 되는지 본다 (plasma-container/menu-hangul.sh).
# 확장(스타터·런처)의 데스크탑 시험은 확장 엔진과 함께 없앴다 (ADR-0069).
# usage: tools/rootfs/menu-hangul-test.sh   로그는 끝에 알리는 폴더에. 처음에는 이미지를 만드느라 몇 분 걸린다
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
here=$root/tools/rootfs/plasma-container
command -v docker > /dev/null || { echo "FAIL docker 없음"; exit 1; }
base=pocketop-plasma-test:$(sha256sum < "$here/Dockerfile" | cut -c1-12)
docker image inspect "$base" > /dev/null 2>&1 || docker build -q -t "$base" - < "$here/Dockerfile" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
# 게스트에는 있고 시험 이미지에는 없는 것: gdbus 와 앱 몇
more="FROM $base
RUN apt-get update && apt-get install -y --no-install-recommends libglib2.0-bin libgl1-mesa-dri konsole dolphin systemsettings kate && rm -rf /var/lib/apt/lists/*"
image=pocketop-menu-hangul-test:$(sha256sum <<< "$more" | cut -c1-12)
docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" - <<< "$more" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
out=$(mktemp -d "${TMPDIR:-/tmp}/pocketop-menu-hangul-test.XXXXXX")
timeout 900 docker run --rm --cap-add SYS_NICE -v "$root/guest:/guest:ro" -v "$here:/pocketop:ro" -v "$out:/out" "$image" bash /pocketop/menu-hangul.sh > "$out/all.log" 2>&1
grep -A2 -E '^(ok|FAIL) |^\(' "$out/all.log" | grep -E '^(ok|FAIL) |^\(|^  (기대|실제)'
echo "로그: $out"
grep -q '^끝까지 돌았음$' "$out/all.log" || { echo "FAIL 시험이 중간에 멈춤"; exit 1; }
! grep -q '^FAIL ' "$out/all.log"
