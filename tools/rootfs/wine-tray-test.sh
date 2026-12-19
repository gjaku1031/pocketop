#!/bin/bash
# 윈도우 프로그램의 트레이 아이콘 시험 (#141): Wine 의 tray.py(guest/rootfs/usr/local/lib/pocketop/wine)를 컨테이너의 진짜 KDE 트레이 감시자(kded6)에 붙여 본다 (plasma-container/wine_tray.py, 1분쯤).
# Wine 은 흉내다: 도우미(tray.exe)가 할 말을 대신 한다. 진짜 Wine 과 카카오톡으로 보는 것은 손으로 한다 (받을 것이 400 MB 이고, 약관에 답할 사람이 있어야 한다).
# 저장소의 tray.exe 가 소스에서 나온 것인지도 본다: 같은 컴파일러로 다시 빌드해 견준다.
# usage: tools/rootfs/wine-tray-test.sh
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
here=$root/tools/rootfs/plasma-container
command -v docker > /dev/null || { echo "FAIL docker 없음"; exit 1; }
base=pocketop-plasma-test:$(sha256sum < "$here/Dockerfile" | cut -c1-12)
docker image inspect "$base" > /dev/null 2>&1 || docker build -q -t "$base" - < "$here/Dockerfile" > /dev/null
image=pocketop-wine-tray-test:${base#*:}
docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" - > /dev/null << END
FROM $base
RUN apt-get update && apt-get install -y --no-install-recommends python3-gi clang lld llvm && rm -rf /var/lib/apt/lists/*
END
docker run --rm -v "$root/guest/rootfs/usr/local/lib/pocketop/wine:/wine:ro" -v "$root/guest/wine-tray:/src:ro" -v "$here:/pocketop:ro" "$image" bash -c '
  /src/build.sh /tmp/tray.exe && cmp /tmp/tray.exe /wine/tray.exe || { echo "FAIL tray.exe 가 소스와 다르다: guest/wine-tray/build.sh 로 다시 빌드한다"; exit 1; }
  echo "ok   tray.exe = 소스를 빌드한 것"
  export XDG_RUNTIME_DIR=/tmp/xdg KDE_FULL_SESSION=true KDE_SESSION_VERSION=6 XDG_CURRENT_DESKTOP=KDE QT_QPA_PLATFORM=offscreen LANG=C.UTF-8
  mkdir -m 700 $XDG_RUNTIME_DIR
  exec dbus-run-session -- python3 /pocketop/wine_tray.py -v'
