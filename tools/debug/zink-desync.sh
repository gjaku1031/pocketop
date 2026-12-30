#!/bin/bash
# zink 의 렌더 패스 추적이 어긋나는지 (F-191). ZINK_DEBUG=norp (docs/UPSTREAM.md U-26) 를 걷어도 되는지 이것으로 정한다.
# 폰 없이 우분투 컨테이너에서 돈다: 어긋나는 것은 Mesa 의 공통 코드라, GPU 대신 CPU 로 그리는 Vulkan(lavapipe) 위의 zink 에서도 똑같이 보인다.
# 보는 Mesa 는 우분투의 것이다. 데스크탑 팩의 것은 같은 판을 다시 지은 것이니 팩과 같은 판을 준다.
# usage: tools/debug/zink-desync.sh [Mesa 판]   판이 없으면 우분투 26.04 의 새 것. 예: 26.0.3-1ubuntu1
# 끝 코드: 0 = 추적을 켜도 맞음 (U-26 을 걷어도 된다), 1 = 추적을 켜면 틀림 (아직 필요하다), 2 = 못 돌렸거나 추적을 꺼도 틀림
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)
if [ "${1:-}" != in ]; then
  command -v docker > /dev/null || { echo "docker 없음" >&2; exit 2; }
  v=${1:+=$1}
  # 판을 주지 않았을 때 전에 만든 이미지의 옛 판을 보지 않게, 이미지를 남기지 않고 그때그때 깐다
  exec docker run --rm -v "$here:/debug:ro" ubuntu:26.04 bash -c "apt-get update -qq && DEBIAN_FRONTEND=noninteractive apt-get install -y -qq --no-install-recommends \
    gcc libc6-dev libegl-dev libgles-dev {libgl1-mesa-dri,libglx-mesa0,libegl-mesa0,libgbm1,mesa-libgallium,mesa-vulkan-drivers}$v > /tmp/apt.log 2>&1 || { tail -5 /tmp/apt.log >&2; exit 2; }
    exec bash /debug/zink-desync.sh in"
fi

gcc -O2 -Wall -Werror -o /tmp/zink-desync "$here/zink-desync.c" -lEGL -lGLESv2 || exit 2
# LIBGL_ALWAYS_SOFTWARE: 이것이 있어야 zink 가 CPU Vulkan 을 고른다
export LIBGL_ALWAYS_SOFTWARE=true MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink VK_ICD_FILENAMES=/usr/share/vulkan/icd.d/lvp_icd.json
both() { # both: 늘 틀리는 꼴(채움 0)과 묶음의 경계에서만 틀리는 꼴(채움 600). 끝 코드는 큰 쪽
  local worst=0 e
  for a in "100 0" "1200 600"; do
    # shellcheck disable=SC2086  # 인자 둘로 나눈다
    /tmp/zink-desync $a; e=$?
    [ $e -le $worst ] || worst=$e
  done
  return $worst
}
echo "추적을 끔 (ZINK_DEBUG=norp):"
ZINK_DEBUG=norp both || { echo "추적을 꺼도 틀리거나 돌지 못했다: 다른 까닭을 찾는다"; exit 2; }
echo "추적을 켬 (Mesa 의 기본):"
both; e=$?
case $e in
  0) echo "맞음: 이 판에서는 U-26 을 걷어도 된다" ;;
  1) echo "틀림: 이 판에는 U-26 이 필요하다" ;;
esac
exit $e
