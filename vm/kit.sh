#!/bin/bash
# 가상 머신에 드는 것을 처음부터 짓고, 앱에 넣을 자리대로 vm/out/ 에 모은다. docker 가 있는 arm64 리눅스에서 돈다.
#
#   vm/kit.sh build     커널 → 모듈 → Venus → RADV → 영상 해독 → KWin 의 효과 → initrd → 모으기 (4코어에서 35~50분, 바뀐 것만 다시 짓는다). Go 도 있어야 한다
#   vm/kit.sh collect   지어 둔 것을 모으기만
#   vm/kit.sh test      지은 것으로 렌더러의 시험과 QEMU 시험 모두 (/dev/vhost-vsock, /dev/udmabuf 가 있어야 한다)
#   vm/kit.sh fetch     상류와 우분투의 소스를 vm/dl/ 에 받아 해시만 본다. 배포할 때 함께 낸다 (tools/ci/source-bundle.sh)
#
# 나오는 것 (vm/out/). assets 와 jniLibs 는 android/app/src/avf/ 아래의 자리 그대로다:
#   assets/vm/Image                              커널
#   assets/vm/{initrd,system.json}               우분투를 깔고 켜는 것, 처음에 받을 양 (vm/system)
#   jniLibs/arm64-v8a/libpocketop_venus.so       앱 쪽 렌더러
#   jniLibs/arm64-v8a/libvulkan_radeon.so        폰의 드라이버 대신 골라 쓸 Vulkan 드라이버 (vm/radv)
#   jniLibs/arm64-v8a/libpocketopvideo.so        앱 쪽 영상 해독. 게스트 쪽 드라이버는 initrd 에 있다
#   guest/{pocketop_gpu,pocketop_swap,v4l2loopback}.ko    initrd 에 담을 모듈
#   guest/mesa/                                  게스트의 Venus 드라이버
#   kit.json                                     판과 파일마다의 sha256. "venus_proto" 는 앱과 모듈이 말하는 통로의 판
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/common.sh"

collect() {
    local out=$vm/out lib mod
    rm -rf "$out"; mkdir -p "$out/assets/vm" "$out/jniLibs/arm64-v8a" "$out/guest/mesa"
    cp "$vm/kernel/out/Image" "$vm/system/out/initrd" "$vm/system/out/system.json" "$out/assets/vm/"
    cp "$vm/venus/out/android/libpocketop_venus.so" "$vm/radv/out/libvulkan_radeon.so" "$vm/video/out/android/libpocketopvideo.so" "$out/jniLibs/arm64-v8a/"
    cp "$vm"/module/out/*.ko "$out/guest/"
    cp "$vm"/venus/out/mesa/* "$out/guest/mesa/"
    # 통로의 두 끝이 같은 판을 말하는지 산출물에서 읽는다. 둘 다 "pocketop_venus_proto=4" 이라는 글을 품고 있다
    proto() { grep -aom1 'pocketop_venus_proto=[0-9]*' "$1" | cut -d= -f2; }
    lib=$(proto "$out/jniLibs/arm64-v8a/libpocketop_venus.so") mod=$(proto "$out/guest/pocketop_gpu.ko")
    [ -n "$lib" ] && [ "$lib" = "$mod" ] || die "통로의 판이 다르다: 앱 쪽 ${lib:-없음}, 모듈 ${mod:-없음}"
    (
        . "$vm/kernel/SOURCE"; . "$vm/module/SOURCE"; . "$vm/venus/SOURCE"; . "$vm/radv/SOURCE"
        cd "$out"
        printf '{\n  "venus_proto": %s,\n  "kernel": "%s",\n  "v4l2loopback": "%s",\n  "mesa": "%s",\n  "virglrenderer": "%s",\n  "radv": "%s",\n  "sha256": {\n' \
            "$lib" "$KERNEL_VERSION" "$V4L2LOOPBACK_VERSION" "$MESA_VERSION" "$VIRGL_COMMIT" "$RADV_COMMIT"
        find . -type f ! -name kit.json -printf '%P\n' | LC_ALL=C sort | xargs sha256sum | sed 's/\(.*\)  \(.*\)/    "\2": "\1",/; $s/,$//'
        printf '  }\n}\n'
    ) > "$out/kit.json"
    cat "$out/kit.json"
}

case ${1:-} in
    build) "$vm/kernel/build.sh"; "$vm/module/build.sh"; "$vm/venus/build.sh"; "$vm/radv/build.sh"; "$vm/video/build.sh"; "$vm/kwin/build.sh"; "$vm/system/build.sh"; collect ;;
    test) "$vm/venus/test-host.sh"; "$vm/kernel/test-qemu.sh"; "$vm/venus/test-qemu.sh"; "$vm/video/test-qemu.sh"; "$vm/kwin/test.sh" trail; "$vm/kwin/test.sh" screen; "$vm/system/test.sh" ;;
    collect) collect ;;
    fetch) "$vm/kernel/build.sh" fetch; "$vm/module/build.sh" fetch; "$vm/venus/build.sh" fetch; "$vm/radv/build.sh" fetch; "$vm/video/build.sh" fetch; "$vm/system/sources.sh" fetch ;;
    *) sed -n '2,17p' "$0"; exit 2 ;;
esac
