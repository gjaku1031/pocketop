#!/bin/bash
# 우리 커널에 붙는 모듈 셋을 짓는다. vm/kernel/build.sh 를 먼저 돌린다 (그 out/headers.tar.zst 만 있으면 된다).
#
# 나오는 것 (vm/module/out/):
#   pocketop_gpu.ko   GPU 와 화면. 소스는 이 폴더 (GPL-2.0-only)
#   pocketop_swap.ko  폰의 램을 스왑으로. 소스는 이 폴더의 swap.c 와 ../swap/pocketop_swap_proto.h (GPL-2.0-only)
#   v4l2loopback.ko   카메라. 상류에 patches/ 를 얹는다 (GPL-2.0-or-later, 판은 SOURCE)
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/../common.sh"
[ -n "${POCKETOP_IN_DOCKER:-}" ] || { in_docker build -- module/build.sh "$@"; exit; }

here=$vm/module out=$vm/module/out work=$vm/build/module headers=$vm/kernel/out/headers.tar.zst
. "$here/SOURCE"
get "$V4L2LOOPBACK_SHA256" "$V4L2LOOPBACK_URL"
[ "${1:-}" != fetch ] || exit 0
[ -f "$headers" ] || die "커널이 없다. vm/kernel/build.sh 를 먼저 돌린다"
rm -rf "$work" "$out"; mkdir -p "$work/gpu" "$work/v4l2loopback" "$work/venus" "$out"
tar -C "$work" -xf "$headers"
# 짓는 찌꺼기가 소스 폴더에 남지 않게 사본에서 짓는다
cp "$here"/Kbuild "$here"/*.[ch] "$work/gpu/"
cp -R "$vm/venus/include" "$work/venus/"
cp -R "$vm/swap" "$work/"
tar -C "$work/v4l2loopback" --strip-components=1 -xf "$dl/${V4L2LOOPBACK_URL##*/}"
for p in "$here"/patches/v4l2loopback-*.patch; do patch -d "$work/v4l2loopback" -p1 --no-backup-if-mismatch -s < "$p"; done

mk() { make -C "$work/linux" -s ARCH=arm64 -j"$jobs" M="$1" modules; }
mk "$work/gpu"
mk "$work/v4l2loopback"
for ko in "$work"/gpu/pocketop_{gpu,swap}.ko "$work/v4l2loopback/v4l2loopback.ko"; do
    strip --strip-debug -o "$out/${ko##*/}" "$ko"
    echo "${ko##*/}: $(modinfo -F license "$out/${ko##*/}"), $(modinfo -F vermagic "$out/${ko##*/}")"
done
echo "통로 판 $(modinfo -F pocketop_venus_proto "$out/pocketop_gpu.ko")"
(cd "$out" && sha256sum -- *)
