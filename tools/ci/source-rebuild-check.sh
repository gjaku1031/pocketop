#!/bin/bash
# avf 판의 소스 묶음만으로 가상 머신에 드는 것을 다시 지어, APK 에 담은 것과 같은지 본다 (GPL 의 대응 소스가 정말 그 소스인지).
# usage: tools/ci/source-rebuild-check.sh <소스 묶음.tar.gz> <vm/kit.sh 의 출력 폴더>
# docker 와 Go 가 있는 arm64 리눅스에서. 이미지와 NDK(짓는 도구)를 받은 뒤로는 컨테이너의 망을 끊는다: 묶음에 빠진 소스가 있으면 받지 못해 멈춘다.
set -euo pipefail
bundle=$(realpath "$1") kit=$(realpath "$2")/kit.json
[ -s "$kit" ] || { echo "source-rebuild-check.sh: $kit 이 없음" >&2; exit 1; }
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
tar -xzf "$bundle" -C "$work" --strip-components=1
[ ! -e "$work/vm/out" ] || { echo "source-rebuild-check.sh: 묶음에 이미 지은 것이 들어 있음" >&2; exit 1; }
cd "$work/vm"
venus/build.sh ndk
export VM_OFFLINE=1 GOTOOLCHAIN=local GOPROXY=off
kernel/build.sh
module/build.sh
venus/build.sh android
venus/build.sh mesa
radv/build.sh
video/build.sh
kwin/build.sh
system/build.sh
./kit.sh collect > /dev/null
diff "$kit" out/kit.json || { echo "::error::소스 묶음에서 지은 것이 APK 에 담은 것과 다르다"; exit 1; }
echo "소스 묶음에서 지은 것이 APK 에 담은 것과 같음: $(sha256sum < out/assets/vm/Image | cut -c1-64) Image"
