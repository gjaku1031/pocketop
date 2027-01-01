#!/bin/bash
# Venus 의 두 쪽을 도커 안에서 짓는다: 앱 안의 렌더러(virglrenderer + host/)와 게스트의 Vulkan 드라이버(Mesa).
#
#   vm/venus/build.sh             모두
#   vm/venus/build.sh android     앱에 넣을 렌더러 → out/android/libpocketop_venus.so (arm64-v8a, 머리 파일은 include/pocketop_venus.h)
#   vm/venus/build.sh linux       이 기계에서 시험할 렌더러와 앱을 흉내 내는 프로그램 → out/linux/
#   vm/venus/build.sh mesa        게스트의 드라이버 → out/mesa/
#   vm/venus/build.sh tests       게스트에서 돌 시험 프로그램 → out/tests/
#   vm/venus/build.sh asan        메모리 잘못을 잡는 렌더러와 나쁜 프로그램 시험 → out/asan/ (test-host.sh 가 돌린다)
#   vm/venus/build.sh initrd      디스크 없이 GPU 만 시험하는 initrd → out/test-initrd (vm/module/build.sh 가 먼저)
#   vm/venus/build.sh fetch       상류를 받아 해시만 본다
#   vm/venus/build.sh ndk         안드로이드의 머리 파일과 라이브러리(NDK)만 받는다. 짓는 도구라 배포할 소스에 넣지 않는다
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/../common.sh"
here=$vm/venus work=$vm/build/venus
. "$here/SOURCE"
[ -n "${POCKETOP_IN_DOCKER:-}" ] || {
    # initrd 는 우분투의 드라이버도 담으므로 게스트의 이미지에서 만든다
    [ "${1:-all}" = initrd ] || in_docker build -- venus/build.sh "$@"
    case ${1:-all} in all|initrd) in_docker guest -- venus/build.sh initrd ;; esac
    exit; }

# 안드로이드 15. NDK 27.1 이 아는 가장 새 판이고, 더 새 안드로이드에서도 그대로 돈다
API=35
# -Db_ndebug 와 최적화만 다른 두 벌이 같은 설정을 쓴다
virgl_options=(-Dvenus=true -Dvrend=false -Drender-server-mode=thread -Drender-server-worker=thread
    -Dplatforms=[] -Ddefault_library=static -Db_staticpic=true)

fetch() {
    get_git virglrenderer "$VIRGL_URL" "$VIRGL_COMMIT"
    get_git venus-protocol "$VENUS_PROTOCOL_URL" "$VENUS_PROTOCOL_COMMIT"
    get "$MESA_SHA256" "$MESA_URL"
}
ndk() { get "$NDK_SHA256" "$NDK_URL"; }

# 상류에 고침을 얹은 트리. 판이나 고침이 바뀌면 새로 편다
virgl() {
    src=$work/virglrenderer
    local want p; want=$(cat "$here/SOURCE" "$here"/patches/virglrenderer-*.patch | sha256sum)
    [ "$(cat "$src/.pocketop-stamp" 2> /dev/null)" != "$want" ] || return 0
    fetch
    rm -rf "$src" "$work"/meson-virgl-*
    put_git virglrenderer "$VIRGL_COMMIT" "$src"
    put_git venus-protocol "$VENUS_PROTOCOL_COMMIT" "$src/subprojects/venus-protocol-1.1.3"
    for p in "$here"/patches/virglrenderer-*.patch; do patch -d "$src" -p1 --no-backup-if-mismatch -s < "$p"; done
    echo "$want" > "$src/.pocketop-stamp"
}

linux() {
    virgl
    local b=$work/meson-virgl-linux out=$here/out/linux
    [ -f "$b/build.ninja" ] || meson setup "$b" "$src" --buildtype=debugoptimized -Db_ndebug=false "${virgl_options[@]}" > "$b.log"
    ninja -C "$b" -j"$jobs" --quiet
    rm -rf "$out"; mkdir -p "$out"
    "$here/host/link.sh" "$src" "$b" "$out" cc
    # libm: lavapipe 의 JIT 는 powf 같은 이름을 프로세스에 열린 것에서만 찾는다. 없으면 0 번지를 부른다.
    # shellcheck disable=SC2016  # $ORIGIN 은 로더가 읽는다
    cc -O2 -g -Wall -Wextra -Werror -std=gnu11 -I"$here/include" "$here/host/venus-host.c" "$here/host/fake-screen.c" \
        -o "$out/venus-host" -L"$out" -lpocketop_venus -lz -Wl,-rpath,'$ORIGIN' -Wl,--no-as-needed -lm
}

# 게스트가 보내는 것으로 렌더러의 메모리가 깨지는지 본다. 시험이 명령을 만드는 머리 파일은 Mesa 의 것이다
asan() {
    virgl
    mesa_src
    local b=$work/meson-virgl-asan out=$here/out/asan san=("-fsanitize=address,undefined" -fno-omit-frame-pointer)
    # shift: 규약의 만들어진 코드가 1 << 31 을 쓴다. 뜻대로 된다
    [ -f "$b/build.ninja" ] || meson setup "$b" "$src" --buildtype=debugoptimized -Db_ndebug=true -Db_sanitize=address,undefined \
        -Db_lundef=false "-Dc_args=-Wno-maybe-uninitialized -fno-sanitize=shift" "${virgl_options[@]}" > "$b.log" || { tail -30 "$b.log"; exit 1; }
    ninja -C "$b" -j"$jobs" --quiet src/libvirglrenderer.a src/mesa/libmesa.a
    rm -rf "$out"; mkdir -p "$out"
    # 검사 함수들은 실행 파일이 준다. 경고는 검사를 켜면 헛것이 섞이므로 linux() 에서만 오류로 본다
    LINK_ARGS="-lm -ldl ${san[*]} -Wl,-z,undefs" "$here/host/link.sh" "$src" "$b" "$out" cc "${san[@]}" -Wno-error
    # shellcheck disable=SC2016
    cc -O1 -g -Wall -Wextra -Werror -std=gnu11 -D_GNU_SOURCE "${san[@]}" -I"$here/test/driver-shim" -isystem "$mesa/src/virtio/venus-protocol" \
        -isystem "$mesa/include" -I"$here/include" "$here/test/bad-guest.c" -o "$out/bad-guest" -L"$out" -lpocketop_venus \
        -Wl,-rpath,'$ORIGIN' -Wl,--no-as-needed -lm
}

# NDK 의 컴파일러는 x64 전용이라, 머리 파일·라이브러리만 꺼내 우분투의 clang 으로 짓는다 (tools/adb-build 와 같은 방식)
android() {
    virgl
    local b=$work/meson-virgl-android out=$here/out/android ndk=$work/ndk llvm sys rt lib needed exported
    llvm=android-ndk-r27b/toolchains/llvm/prebuilt/linux-x86_64
    [ -d "$ndk" ] || { ndk; rm -rf "$ndk.new"; unzip -q "$dl/${NDK_URL##*/}" "$llvm/sysroot/*" "$llvm/lib/clang/*" -d "$ndk.new"; mv "$ndk.new" "$ndk"; }
    sys=$ndk/$llvm/sysroot rt=$(echo "$ndk/$llvm"/lib/clang/*)
    printf '#!/bin/sh\nexec clang --target=aarch64-linux-android%s --sysroot=%s "$@"\n' "$API" "$sys" > "$work/android-cc"
    chmod +x "$work/android-cc"
    cat > "$work/android.ini" <<EOF
[binaries]
c = '$work/android-cc'
ar = 'llvm-ar'
strip = 'llvm-strip'
pkg-config = 'false'
[built-in options]
c_link_args = ['-resource-dir', '$rt', '-fuse-ld=lld', '--rtlib=compiler-rt', '--unwindlib=none']
[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'armv8-a'
endian = 'little'
[properties]
needs_exe_wrapper = true
EOF
    rm -rf "$b" "$out"; mkdir -p "$out"
    meson setup "$b" "$src" --cross-file "$work/android.ini" --buildtype=release -Db_ndebug=true "${virgl_options[@]}" > "$b.log" ||
        { tail -30 "$b.log"; exit 1; }
    ninja -C "$b" -j"$jobs" --quiet src/libvirglrenderer.a src/mesa/libmesa.a
    # 16KB 쪽을 쓰는 기기에서도 열리게 맞춘다
    # 링크할 때의 compiler-rt 는 안드로이드용인 NDK 의 것을, 컴파일할 때의 머리 파일은 컴파일러와 짝인 우분투의 것을 쓴다
    LINK_ARGS="-resource-dir $rt -fuse-ld=lld --rtlib=compiler-rt --unwindlib=none -Wl,-z,max-page-size=16384 -Wl,--build-id=sha1 -llog -lnativewindow -lm -ldl" \
        "$here/host/link.sh" "$src" "$b" "$out" "$work/android-cc" -DVK_USE_PLATFORM_ANDROID_KHR -DNDEBUG
    lib=$out/libpocketop_venus.so
    # 기호가 든 것은 폰에서 죽은 자리를 풀 때 쓴다. 앱에는 넣지 않는다
    mv "$lib" "$out/libpocketop_venus.debug.so"
    llvm-strip --strip-unneeded -o "$lib" "$out/libpocketop_venus.debug.so"
    needed=$(llvm-readelf -d "$lib" | sed -n 's/.*NEEDED.*\[\(.*\)\]/\1/p' | sort | tr '\n' ' ')
    [ "$needed" = "libc.so libdl.so liblog.so libm.so libnativewindow.so " ] || die "뜻밖의 라이브러리: $needed"
    # 앱이 부르는 것 말고는 내보내지 않는다: 앱의 다른 라이브러리와 이름이 섞이면 안 된다
    exported=$(llvm-nm -D --defined-only --format=just-symbols "$lib" | grep -v '^pocketop_venus_' || true)
    [ -z "$exported" ] || die "내보내면 안 되는 이름: $exported"
    ! llvm-readelf -lW "$lib" | grep '^ *LOAD' | grep -qv '0x4000$' || die "16KB 쪽에 맞지 않는다"
    echo "안드로이드용: $(stat -c %s "$lib") 바이트"
}

mesa_src() {
    mesa=$work/mesa-$MESA_VERSION
    local want p; want=$(cat "$here/SOURCE" "$here"/patches/mesa-*.patch | sha256sum)
    [ "$(cat "$mesa/.pocketop-stamp" 2> /dev/null)" != "$want" ] || return 0
    get "$MESA_SHA256" "$MESA_URL"
    mkdir -p "$work"
    rm -rf "$mesa" "$work/meson-mesa"
    tar -C "$work" -xf "$dl/${MESA_URL##*/}"
    for p in "$here"/patches/mesa-*.patch; do patch -d "$mesa" -p1 --no-backup-if-mismatch -s < "$p"; done
    echo "$want" > "$mesa/.pocketop-stamp"
}

mesa() {
    mesa_src
    local src=$mesa b=$work/meson-mesa out=$here/out/mesa
    rm -rf "$out"; mkdir -p "$out"
    # x11: 없으면 Xwayland 위의 GL 이 죽는다. Zink 는 vkCreateXcbSurfaceKHR 가 있는지 보지 않고 부른다.
    [ -f "$b/build.ninja" ] || meson setup "$b" "$src" --prefix=/usr --libdir=lib/aarch64-linux-gnu --buildtype=release \
        -Dvulkan-drivers=virtio -Dgallium-drivers= -Dplatforms=wayland,x11 -Dxlib-lease=disabled -Dopengl=false -Dgles1=disabled -Dgles2=disabled \
        -Dglx=disabled -Degl=disabled -Dgbm=disabled -Dllvm=disabled -Dvideo-codecs= > "$b.log" || { tail -30 "$b.log"; exit 1; }
    ninja -C "$b" -j"$jobs" --quiet
    strip -o "$out/libvulkan_virtio.so" "$b/src/virtio/vulkan/libvulkan_virtio.so"
    # "./" 로 적으면 로더가 이 json 의 옆에서 찾는다: 어느 폴더에 두어도 된다
    sed 's|"library_path": *"[^"]*"|"library_path": "./libvulkan_virtio.so"|' \
        "$(ls "$b"/src/virtio/vulkan/virtio_*icd*.json | head -1)" > "$out/virtio_icd.json"
}

tests() {
    local out=$here/out/tests gen=$work/shaders s drm
    rm -rf "$out"; mkdir -p "$out" "$gen"
    for s in compute.comp triangle.vert triangle.frag; do
        glslangValidator -V --quiet --vn "${s/./_}" -o "$gen/$s.h" "$here/test/$s"
    done
    drm=$(pkg-config --cflags libdrm)
    local c=(cc -O2 -g -Wall -Wextra -Werror -std=gnu11 -I"$gen" "$drm")
    "${c[@]}" "$here/test/vktest.c" -o "$out/vktest" -lvulkan
    "${c[@]}" "$here/test/kmstest.c" -o "$out/kmstest" -ldrm
    "${c[@]}" -DWITH_GL "$here/test/kmstest.c" "$here/test/gl-paint.c" -o "$out/kmstest-gl" -ldrm -lgbm -lEGL -lGLESv2
    "${c[@]}" "$here/test/wl-close.c" -o "$out/wl-close" -lwayland-client -lwayland-egl -lEGL -lGLESv2
    "${c[@]}" "$here/test/plane.c" -o "$out/plane" -ldl
}

# 모듈, 우분투의 Vulkan 로더와 Venus 드라이버, 상류의 드라이버, 시험 프로그램
initrd() {
    local r v lib; r=$(mktemp -d) v=$r/pt/venus
    mkdir -p "$v/ubuntu" "$v/upstream" "$r"/{dev,proc,sys,tmp,lib,usr/lib/aarch64-linux-gnu}
    install -m 755 "$here/test/initrd-init.sh" "$r/init"
    install -m 755 "$here/test/phone-tests.sh" "$v/run"
    cp "$vm/module/out/pocketop_gpu.ko" /usr/bin/busybox "$here/out/tests/vktest" /usr/bin/vulkaninfo "$v/"
    cp "$here"/out/mesa/* "$v/upstream/"
    cp /usr/lib/aarch64-linux-gnu/libvulkan_virtio.so "$here/out/mesa/virtio_icd.json" "$v/ubuntu/"
    cp -L /lib/ld-linux-aarch64.so.1 "$r/lib/"
    ldd "$v/vktest" "$v/vulkaninfo" "$v"/*/*.so | sed -n 's/.*=> \(\/[^ ]*\).*/\1/p' | sort -u |
        while read -r lib; do cp -L --update=none "$lib" "$r/usr/lib/aarch64-linux-gnu/"; done
    pack "$r" > "$here/out/test-initrd"
    rm -rf "$r"
}

case ${1:-all} in
    all) linux; android; mesa; tests; asan ;;
    android|linux|mesa|tests|asan|initrd|fetch|ndk) "$1" ;;
    *) sed -n '2,13p' "$0"; exit 2 ;;
esac
[ ! -d "$here/out" ] || (cd "$here/out" && find . -type f -printf '%P\n' | LC_ALL=C sort | xargs -r sha256sum)
