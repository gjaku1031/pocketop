#!/bin/bash
# 테마 확장을 진짜 엔진과 진짜 Plasma 로 입혔다 해제한다 (#43, 규격 3.7). ext_engine_theme_test.py 는 KDE 없이 엔진만 본다.
#  - 데스크탑이 떠 있을 때와 꺼져 있을 때 모두, 해제하면 홈의 파일이 입히기 전과 같다
#  - 입힐 때 바뀐 파일은 테마의 files 에 다 적혀 있다 (적지 않은 것은 되돌아가지 않는다)
#  - 떠 있는 데스크탑은 입힐 때도 해제할 때도 바로 새 색으로 그린다. 앱이 주는 환경 그대로다 (화면도 D-Bus 주소도 없다)
#  - 배경화면: 기본 그림·고른 그림·고른 단색에서 걸었다 해제하면 화면이 돌아오고, 그 사이에 사람이 고른 것과 막대에 더한 것은 남는다
#  - 배경화면 확장(extensions/wallpaper)의 사진: 걸고, 넘기고, 테마와 쌓고, 지우면 돌아온다 (ADR-0060)
#  - 맥 스타일 스타터와 함께: 어느 것을 먼저 하고 어느 것을 먼저 그만두어도 남은 것은 그대로다 (테마의 배경화면이 색일 때)
#  - 창 제목줄(KWin 이 그린다)도 바로 테마의 밝기가 되고, 해제하면 돌아온다 (F-163)
# 이미지는 plasma-container-test.sh 의 것(plasma-container/Dockerfile)에 gdbus 와 제목줄을 볼 창 하나를 더한 것이다. 없으면 몇 분 걸려 만든다.
# usage: tools/rootfs/theme-plasma-test.sh [테마 확장 폴더, 기본 extensions/examples/paper]   OUT=<폴더> 를 주면 스타터와 함께인 화면을 거기 둔다
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
here=$root/tools/rootfs/plasma-container
ext=$(cd "${1:-$root/extensions/examples/paper}" && pwd)
command -v docker > /dev/null || { echo "FAIL docker 없음"; exit 1; }
base=${DECK_PLASMA_IMAGE:-deck-plasma-test:$(sha256sum < "$here/Dockerfile" | cut -c1-12)}
if ! docker image inspect "$base" > /dev/null 2>&1; then
  echo "… docker 이미지 $base 만드는 중 (ubuntu:26.04 + Plasma, 몇 분)"
  docker build -q -t "$base" - < "$here/Dockerfile" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
fi
more="FROM $base
RUN apt-get update && apt-get install -y --no-install-recommends libglib2.0-bin konsole && rm -rf /var/lib/apt/lists/*"
image=deck-theme-test:$(sha256sum <<< "$more" | cut -c1-12)
docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" - <<< "$more" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
out=${OUT:-$(mktemp -d "${TMPDIR:-/tmp}/deck-theme-test.XXXXXX")}
exec docker run --rm --cap-add SYS_NICE -v "$root:/repo:ro" -v "$ext:/ext:ro" -v "$(cd "$out" && pwd):/out" "$image" python3 /repo/tools/rootfs/plasma-container/theme.py
