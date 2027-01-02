#!/bin/bash
# 앱에 담을 adb 를 짓는다 (ADR-0086). 우분투가 뜨기 전에 앱이 이것으로 이 폰의 무선 디버깅에 붙는다 (pacesetter/AppAdb).
# AOSP 의 adb 를 android-tools 의 묶음으로 받아, adb 만 안드로이드용 정적 실행 파일로 짓는다 (안드로이드의 libc·liblog·libz 만 바깥 것).
# 우리 것은 이 폴더의 CMakeLists.txt, USB 를 뺀 stubs.cpp, 안드로이드에서 지어지게 하는 patches/ 다.
# 소스와 NDK 는 해시로, 우분투 꾸러미는 snapshot.ubuntu.com 의 날짜로, 이미지는 digest 로 고정한다.
# usage: tools/adb-build/build.sh <출력 폴더>     (docker 가 있는 리눅스. JOBS=동시에 돌 컴파일, 기본 2)
#   arm64 만 짓는다: x86_64 에뮬레이터의 google_apis 이미지(API 36)는 arm64 실행 파일을 번역해 돌린다.
#   나오는 것: <출력 폴더>/arm64-v8a/libpocketop_adb.so 와 <출력 폴더>/LICENSES/. 이름이 lib*.so 여야 안드로이드가 실행할 수 있는 자리에 풀어 준다.
set -euo pipefail
VERSION=37.0.1
TOOLS_SHA=bf9647dd9cdfebf9540765c075c002b4a562bae911d226ef47be4db38a37cc03
PROTOBUF_SHA=4eab9b524aa5913c6fffb20b2a8abf5ef7f95a80bc0701f3a6dbb4c607f73460   # 우분투의 protoc 3.21.12 와 같은 판이어야 한다
BROTLI_SHA=98d35d11a78dc453aebb7d10c3748f3f73ff78c8267c0dc697b8631f67bf7e8f
LZ4_SHA=537512904744b35e232912055ccf8ec66d768639ff3abe5788d90d792ec5f48b
ZSTD_SHA=eb33e51f49a15e023950cd7825ca74a4a2b43db8354825ac24fc1b7ee09e6fa3
NDK=android-ndk-r29
NDK_SHA=4abbbcdc842f3d4879206e9695d52709603e52dd68d3c1fff04b3b5e7a308ecf
API=30
SNAPSHOT=20261220T000000Z
IMAGE=ubuntu:26.04@sha256:a8417def3fc37c2d8cf513fe69ef871d415a45a27847779fae461c5047710edd
here=$(cd "$(dirname "$0")" && pwd)

if [ "${1:-}" != --inside ]; then
  out=$(realpath -m "${1:?출력 폴더}"); mkdir -p "$out"
  exec docker run --rm --cpus "${JOBS:-2}" -e "JOBS=${JOBS:-2}" -e "OWNER=$(id -u):$(id -g)" -v "$here:/build:ro" -v "$out:/out" \
    "$IMAGE" nice -n 10 bash /build/build.sh --inside
fi

export DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8 TZ=UTC
# snapshot 은 https 만 되고, 이미지에는 인증서가 없다. 처음 한 번은 지금 저장소에서 받는다
apt-get update -qq; apt-get install -y -qq --no-install-recommends ca-certificates > /dev/null
cat > /etc/apt/sources.list.d/ubuntu.sources <<SOURCES
Types: deb
URIs: https://snapshot.ubuntu.com/ubuntu/$SNAPSHOT
Suites: resolute resolute-updates resolute-security
Components: main universe
Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg
SOURCES
apt-get update -qq
apt-get install -y -qq --no-install-recommends --allow-downgrades clang lld llvm cmake ninja-build protobuf-compiler curl unzip xz-utils patch file > /dev/null

mkdir -p /src/deps; cd /src
get() { curl -fsSL --retry 3 -o "$1" "$3"; echo "$2  $1" | sha256sum -c --quiet -; }
unpack() { mkdir "$2"; tar -xf "$1" -C "$2" --strip-components=1; }
get tools.txz "$TOOLS_SHA" "https://github.com/nmeum/android-tools/releases/download/$VERSION/android-tools-$VERSION.tar.xz"
get protobuf.tgz "$PROTOBUF_SHA" https://github.com/protocolbuffers/protobuf/releases/download/v21.12/protobuf-cpp-3.21.12.tar.gz
get brotli.tgz "$BROTLI_SHA" https://github.com/google/brotli/archive/refs/tags/v1.2.1.tar.gz
get lz4.tgz "$LZ4_SHA" https://github.com/lz4/lz4/releases/download/v1.10.0/lz4-1.10.0.tar.gz
get zstd.tgz "$ZSTD_SHA" https://github.com/facebook/zstd/releases/download/v1.5.7/zstd-1.5.7.tar.gz
get ndk.zip "$NDK_SHA" "https://dl.google.com/android/repository/$NDK-linux.zip"
unpack tools.txz tools
for d in protobuf brotli lz4 zstd; do unpack $d.tgz deps/$d; done
for p in /build/patches/*.patch; do patch -s -p1 -d tools < "$p"; done

# NDK 의 도구는 x86_64 라 arm64 기계에서 쓰지 못한다: 머리 파일·라이브러리만 꺼내 우분투의 clang 으로 짓는다
llvm=$NDK/toolchains/llvm/prebuilt/linux-x86_64
unzip -q ndk.zip "$llvm/sysroot/*" "$llvm/lib/clang/*"
resource=$(echo /src/"$llvm"/lib/clang/*)
# 컴파일러의 머리 파일(arm_neon.h 등)은 컴파일러와 짝이라 우분투의 것을, 링크할 때의 compiler-rt·libunwind 는 안드로이드용이라 NDK 의 것을 쓴다 (-resource-dir)
# 16KB 페이지의 폰에서도 뜨게 (max-page-size). 경로가 지은 것에 남지 않게 prefix-map
common="--target=aarch64-linux-android$API --sysroot=/src/$llvm/sysroot -ffile-prefix-map=/src=. -D_FORTIFY_SOURCE=2 -fstack-protector-strong"
cat > toolchain.cmake <<TOOLCHAIN
set(CMAKE_SYSTEM_NAME Linux)
set(CMAKE_SYSTEM_PROCESSOR aarch64)
set(CMAKE_C_COMPILER clang)
set(CMAKE_CXX_COMPILER clang++)
set(CMAKE_ASM_COMPILER clang)
set(CMAKE_C_FLAGS_INIT "$common")
set(CMAKE_ASM_FLAGS_INIT "$common")
set(CMAKE_CXX_FLAGS_INIT "$common -stdlib=libc++")
set(CMAKE_EXE_LINKER_FLAGS_INIT "-resource-dir $resource -fuse-ld=lld --rtlib=compiler-rt --unwindlib=libunwind -static-libstdc++ -pie -Wl,-z,max-page-size=16384 -Wl,-z,relro,-z,now -Wl,--gc-sections")
set(CMAKE_FIND_ROOT_PATH_MODE_PROGRAM NEVER)
set(CMAKE_FIND_ROOT_PATH_MODE_LIBRARY ONLY)
set(CMAKE_FIND_ROOT_PATH_MODE_INCLUDE ONLY)
TOOLCHAIN
cmake -S /build -B b -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_TOOLCHAIN_FILE=/src/toolchain.cmake -DANDROID_TOOLS=/src/tools -DDEPS=/src/deps \
  -DANDROID_VERSION="$VERSION" > cmake.log 2>&1 || { tail -40 cmake.log; exit 1; }
ninja -C b -k 0 -j "$JOBS" adb > ninja.log 2>&1 || { grep -E "error:|undefined" ninja.log | sort | uniq -c | head -60; cp ninja.log /out/; chown -R "$OWNER" /out; exit 1; }

mkdir -p "/out/arm64-v8a" /out/LICENSES
llvm-strip -o "/out/arm64-v8a/libpocketop_adb.so" b/adb
chmod 755 "/out/arm64-v8a/libpocketop_adb.so"
cp tools/vendor/adb/NOTICE /out/LICENSES/adb.txt
cp tools/vendor/boringssl/LICENSE /out/LICENSES/boringssl.txt
cp tools/vendor/fmtlib/LICENSE /out/LICENSES/fmt.txt
cp deps/protobuf/LICENSE /out/LICENSES/protobuf.txt
cp deps/brotli/LICENSE /out/LICENSES/brotli.txt
cp deps/lz4/lib/LICENSE /out/LICENSES/lz4.txt
# 라이선스 파일이 따로 없는 것은 소스의 첫 주석에서 꺼낸다. AOSP 의 다른 파일은 Apache-2.0 인데 sockets.cpp 하나가 BSD 다
notice() { sed -n '/^\/\*/,/\*\//p;/\*\//q' "$1" | sed '1d;/\*\//d;s/^ *\* \{0,1\}//;/You can contact the author/,$d'; }
notice tools/vendor/core/libcutils/sockets.cpp > /out/LICENSES/libcutils.txt
notice deps/lz4/lib/xxhash.c > /out/LICENSES/xxhash.txt
cp deps/zstd/LICENSE /out/LICENSES/zstd.txt
# 바깥 것은 안드로이드에 늘 있는 라이브러리뿐이어야 한다
needed=$(llvm-readelf -d "/out/arm64-v8a/libpocketop_adb.so" | sed -n 's/.*NEEDED.*\[\(.*\)\]/\1/p' | sort | tr '\n' ' ')
[ "$needed" = "libc.so libdl.so liblog.so libm.so libz.so " ] || { echo "뜻밖의 라이브러리: $needed" >&2; exit 1; }
chown -R "$OWNER" /out
cd /out; sha256sum "arm64-v8a/libpocketop_adb.so"; stat -c '%n %s' "arm64-v8a/libpocketop_adb.so"
