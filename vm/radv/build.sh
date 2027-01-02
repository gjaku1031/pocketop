#!/bin/bash
# 폰의 드라이버 대신 골라 쓸 RADV 를 도커 안에서 짓는다 → out/libvulkan_radeon.so (arm64-v8a)
#
#   vm/radv/build.sh          짓는다 (4코어에서 20분쯤)
#   vm/radv/build.sh probe    드라이버를 앱 없이 보는 프로그램 → out/probe/gpu-probe (폰), out/probe/gpu-probe-linux (이 기계)
#   vm/radv/build.sh fetch    소스를 받아 해시만 본다
#
# 상류의 build.sh 와 같은 설정이다. 다른 것: 컴파일러는 우분투의 clang(NDK 의 것은 x64 에서만 돈다, vm/common.sh 의 android_cc),
# 그리고 patches/. 상류가 함께 주는 PGO 기록은 고치지 않은 소스의 것이지만, 우리가 고친 함수는 시작할 때 몇 번만 불려 그대로 쓴다.
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/../common.sh"
here=$vm/radv work=$vm/build/radv
. "$here/SOURCE"
[ -n "${POCKETOP_IN_DOCKER:-}" ] || { in_docker build -- radv/build.sh "$@"; exit; }

fetch() {
    local name sha url
    get_git radv-xclipse "$RADV_URL" "$RADV_COMMIT"
    get "$PACKAGING_SHA256" "$PACKAGING_URL"
    while read -r name sha url; do
        [ -n "$name" ] || continue
        [ -f "$dl/$name" ] || { curl -fsSL --retry 3 --connect-timeout 20 -o "$dl/$name.part" "$url" && mv "$dl/$name.part" "$dl/$name"; }
        echo "$sha  $dl/$name" | sha256sum -c --quiet - || die "해시가 다르다: $name"
    done <<< "$RADV_WRAPS"
}

build() {
    local src=$work/src b=$work/meson out=$here/out want p name rest lib needed
    want=$(cat "$here/SOURCE" "$here"/patches/*.patch | sha256sum)
    fetch
    if [ "$(cat "$src/.pocketop-stamp" 2> /dev/null)" != "$want" ]; then
        rm -rf "$src" "$b"
        put_git radv-xclipse "$RADV_COMMIT" "$src"
        for p in "$here"/patches/*.patch; do patch -d "$src" -p1 --no-backup-if-mismatch -s < "$p"; done
        mkdir -p "$src/subprojects/packagecache"
        while read -r name rest; do [ -z "$name" ] || cp "$dl/$name" "$src/subprojects/packagecache/"; done <<< "$RADV_WRAPS"
        mkdir -p "$work/py"; unzip -qo "$dl/${PACKAGING_URL##*/}" -d "$work/py"
        echo "$want" > "$src/.pocketop-stamp"
    fi
    export PYTHONPATH=$work/py
    android_cc
    sed 's/exec clang /exec clang++ /' "$android_cc" > "$android_cc++"; chmod +x "$android_cc++"
    local link="'-resource-dir', '$android_rt', '-fuse-ld=lld', '--rtlib=compiler-rt', '--unwindlib=libunwind'"
    local flags="'-march=armv8.2-a', '-fprofile-use=$src/pgo/radv.profdata', '-Wno-profile-instr-unprofiled', '-Wno-profile-instr-out-of-date', '-Wno-backend-plugin'"
    cat > "$work/android.ini" <<EOF
[binaries]
c = '$android_cc'
cpp = '$android_cc++'
ar = 'llvm-ar'
strip = 'llvm-strip'
pkg-config = 'false'
[built-in options]
c_args = [$flags]
cpp_args = [$flags]
c_link_args = [$link]
cpp_link_args = [$link, '-static-libstdc++']
[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
[properties]
needs_exe_wrapper = true
EOF
    [ -f "$b/build.ninja" ] || meson setup "$b" "$src" --cross-file "$work/android.ini" --wrap-mode=default \
        -Dbuildtype=debugoptimized -Db_ndebug=true -Db_lto=true -Db_lto_mode=thin -Dallow-broken-lto=true \
        -Dplatforms=android -Dplatform-sdk-version=34 -Dandroid-stub=true -Dandroid-strict=false -Dandroid-libbacktrace=disabled \
        -Dvulkan-drivers=amd -Dgallium-drivers= -Dvulkan-layers= -Dtools= -Dllvm=disabled -Dzstd=disabled -Dlmsensors=disabled -Dperfetto=false \
        -Dglx=disabled -Dgbm=disabled -Degl=disabled -Dgles1=disabled -Dgles2=disabled \
        -Dallow-fallback-for=libdrm,perfetto --force-fallback-for=expat,libdrm,zlib \
        -Dlibdrm:default_library=static -Dexpat:default_library=static -Dzlib:default_library=static > "$b.log" 2>&1 || { tail -40 "$b.log"; rm -rf "$b"; exit 1; }
    ninja -C "$b" -j"$jobs" --quiet src/amd/vulkan/libvulkan_radeon.so
    # 패치 0004 의 시험: 이 기계의 컴파일러로 그 파일만 지어 답을 본다 (test/size-limit.c)
    cc -O1 -w -std=gnu11 -D_GNU_SOURCE -DHAVE_PTHREAD -DHAVE_STRUCT_TIMESPEC -DUTIL_ARCH_LITTLE_ENDIAN=1 -DUTIL_ARCH_BIG_ENDIAN=0 \
        -ffunction-sections -fdata-sections -Wl,--gc-sections -I/usr/include/libdrm -I"$src"/{src/amd/common,src/amd,src/amd/addrlib/inc,include,src,src/util} \
        -I"$b/src/amd/common" -I"$b/src" -o "$work/size-limit" "$here/test/size-limit.c"
    "$work/size-limit" || die "RADV 가 큰 그림을 들이지 못한다고 답한다 (docs/UPSTREAM.md U-54)"
    mkdir -p "$out"
    lib=$out/libvulkan_radeon.so
    cp "$b/src/amd/vulkan/libvulkan_radeon.so" "$out/libvulkan_radeon.debug.so"
    llvm-strip --strip-unneeded -o "$lib" "$out/libvulkan_radeon.debug.so"
    # 앱이 열 수 있는 라이브러리만: 앱의 이름 공간에는 공개된 것밖에 없다
    needed=$(llvm-readelf -d "$lib" | sed -n 's/.*NEEDED.*\[\(.*\)\]/\1/p' | sort | tr '\n' ' ')
    [ "$needed" = "libc.so libdl.so liblog.so libm.so libnativewindow.so libsync.so " ] || die "뜻밖의 라이브러리: $needed"
    ! llvm-readelf -lW "$lib" | grep '^ *LOAD' | grep -qv '0x4000$' || die "16KB 쪽에 맞지 않는다"
    sha256sum "$lib"; stat -c '%s 바이트' "$lib"
}

probe() {
    local out=$here/out/probe c=(-O2 -g -Wall -Wextra -Werror -std=gnu11 -D_GNU_SOURCE "$here/probe/gpu-probe.c")
    mkdir -p "$out"
    android_cc
    cc "${c[@]}" -o "$out/gpu-probe-linux" -ldl
    "$android_cc" "${c[@]}" -o "$out/gpu-probe" -resource-dir "$android_rt" -fuse-ld=lld --rtlib=compiler-rt --unwindlib=none \
        -Wl,-z,max-page-size=16384 -pie -lnativewindow -ldl
}

do=${1:-build}
case $do in
    build|probe|fetch) "$do" ;;
    *) sed -n '2,6p' "$0"; exit 2 ;;
esac
