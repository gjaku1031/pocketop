#!/bin/bash
# LibreOffice 확장 시험 (#147): extensions/libreoffice 를 진짜 엔진으로, 우분투 저장소의 진짜 패키지로 깔고, 쓰고, 지운다.
#  - 처음 켠 Writer·Calc·Impress 에 안내창 없이 한글이 쳐지고(pocketop-ime), 고쳐 저장한 것을 다시 열면 남아 있다
#  - docx·xlsx·pptx 가 LibreOffice 로 열린다
#  - 지우면 패키지와 파일과 기본 앱이 깔기 전과 같고 문서는 남는다
# 게스트 훅의 고침 하나(tools/hook-build/pocketop/qt-focus.c)를 따로 빌드해 LibreOffice 에 얹는다 (훅 전체는 앱의 rootfs 없이는 자식에 이어지지 않는다). 이것이 없으면 Calc 와 Writer 의 '친 것이 남아 있다' 가 가끔 떨어진다:
#  파일을 열 때 Qt 가 포커스를 놓쳐 한글을 버린다 (pocketop#147, docs/FINDINGS.md F-159). CPUSET=0 처럼 코어 하나로 묶으면 이것이 없을 때 거의 늘 떨어져 견주기 좋다.
#  고침은 aarch64 에만 있다: x86_64 에서는 그대로 난다.
# 네트워크를 쓴다 (약 150 MB). docker 가 있어야 해서 CI 에는 넣지 않았다. 10분쯤, 처음에는 이미지를 만드느라 몇 분 더.
# usage: tools/rootfs/libreoffice-ext-test.sh   스크린샷과 로그는 끝에 알리는 폴더에
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
here=$root/tools/rootfs/plasma-container
command -v docker > /dev/null || { echo "FAIL docker 없음"; exit 1; }
base=pocketop-plasma-test:$(sha256sum < "$here/Dockerfile" | cut -c1-12)
docker image inspect "$base" > /dev/null 2>&1 || docker build -q -t "$base" - < "$here/Dockerfile" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
# 게스트에는 있고 시험 이미지에는 없는 것
more="FROM $base
RUN apt-get update && apt-get install -y --no-install-recommends xdotool xdg-utils kde-cli-tools fonts-noto-cjk language-pack-ko ark kate okular && rm -rf /var/lib/apt/lists/*"
image=pocketop-libreoffice-ext-test:$(sha256sum <<< "$more" | cut -c1-12)
docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" - <<< "$more" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
out=$(mktemp -d "${TMPDIR:-/tmp}/pocketop-libreoffice-ext-test.XXXXXX")
gcc -shared -fPIC -O2 -D_GNU_SOURCE -include dlfcn.h -include link.h -include string.h -include stdint.h -o "$out/qt-focus.so" "$root/tools/hook-build/pocketop/qt-focus.c" || { echo "FAIL 고침 빌드"; exit 1; }
timeout 2400 docker run --rm --cap-add SYS_NICE ${CPUSET:+--cpuset-cpus "$CPUSET"} -v "$root:/repo:ro" -v "$out:/out" "$image" python3 /repo/tools/rootfs/plasma-container/libreoffice.py > "$out/all.log" 2>&1
grep -A2 -E '^(ok|FAIL) |^\(' "$out/all.log" | grep -E '^(ok|FAIL) |^\(|^  (기대|실제)'
echo "스크린샷·로그: $out"
grep -q '^끝까지 돌았음$' "$out/all.log" || { echo "FAIL 시험이 중간에 멈춤"; exit 1; }
! grep -q '^FAIL ' "$out/all.log"
