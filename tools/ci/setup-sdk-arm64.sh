#!/bin/bash
# aarch64 리눅스에서 pocketop 을 빌드할 SDK 를 처음부터 꾸린다 (스크립트 자체는 sudo·apt 불필요, 설치 폴더에 쓸 수만 있으면 된다).
# 쓰임: setup-sdk-arm64.sh <설치 폴더>
# arm64 CI runner(#206)가 쓰는 SDK: runner 사용자로 `tools/ci/setup-sdk-arm64.sh /opt/android-sdk-arm64` 한 번.
#   runner 의 actions-runner/.env 에 ANDROID_HOME=<폴더>/sdk, GRADLE_OPTS=-Dorg.gradle.project.android.aapt2FromMavenOverride=<폴더>/aapt2/aapt2
# 아래 표의 파일은 sha256 과 맞아야 풀린다 (platforms·build-tools 는 sdkmanager 가 sha1 로 확인).
# Ubuntu pool 의 qemu-user·libc6 은 새 판이 나오면 pool 에서 빠진다 → 404 면 launchpad.net 의 같은 판 .deb 로 URL 만 바꾼다 (sha256 그대로).
# 표의 값은 2026-11-29 에 받은 파일의 것이다 (조사: Fable 11-29, 이슈 #206).
# NDK 만 커뮤니티 aarch64판(HomuHomu833)이다 — 공식 linux/arm64 NDK 가 나오면(r31 예정, android/ndk#1752) 바꾼다.
# AGP·NDK·CMake·build-tools 를 올리면 build.yml 의 패키지 목록과 함께 이 표도 고친다.
set -euo pipefail
root=$(realpath -m "${1:?설치 폴더를 주세요}")
dl=$root/dl; sdk=$root/sdk
mkdir -p "$dl" "$sdk"

# 이름 | sha256 | URL
list='
temurin21.tar.gz|8c72816a6b308842d5ed1f13e5826b69c567da4784f7238d7e800efa71fe54b1|https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jdk_aarch64_linux_hotspot_21.0.13.1_2.tar.gz
cmdline-tools-19.zip|7ec965280a073311c339e571cd5de778b9975026cfcbe79f2b1cdcb1e15317ee|https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip
cmake-kitware.tar.gz|b4cc788d63112b2749b40627e719eb5d3b8ed8f00c36d77189f4019cfe64bc9e|https://github.com/Kitware/CMake/releases/download/v3.31.6/cmake-3.31.6-linux-aarch64.tar.gz
ninja.zip|5c25c6570b0155e95fce5918cb95f1ad9870df5768653afe128db822301a05a1|https://github.com/ninja-build/ninja/releases/download/v1.12.1/ninja-linux-aarch64.zip
ndk-homu.tar.xz|ea41c433195b7d1cf5029d069e10113fd801e449c477b5818b81ca5cfd7453c1|https://github.com/HomuHomu833/android-ndk-custom/releases/download/r27/android-ndk-r27b-aarch64-linux-gnu.tar.xz
aapt2-google.jar|fa1014cb1431622d292ef55ba870e75882ea19987bec541698b912f446a2d08f|https://dl.google.com/android/maven2/com/android/tools/build/aapt2/9.5.3-16666295/aapt2-9.5.3-16666295-linux.jar
qemu-user.deb|78cb5cf93e3d603d2bb163e4f43508b6a2f5b64150bb1f22f4226c1b4ebf47d2|https://ports.ubuntu.com/pool/universe/q/qemu/qemu-user_10.2.1+ds-1ubuntu3.3_arm64.deb
libc6-amd64.deb|be83aefc14597fba683031a520f303950a7338b95d74decbe625faa51c49933e|https://archive.ubuntu.com/ubuntu/pool/main/g/glibc/libc6_2.43-2ubuntu2.7_amd64.deb
'
while IFS='|' read -r name sum url; do
  [ -n "$name" ] || continue
  [ -f "$dl/$name" ] || curl -fsSL --retry 3 -o "$dl/$name.part" "$url"
  [ -f "$dl/$name" ] || mv "$dl/$name.part" "$dl/$name"
  echo "$sum  $dl/$name" | sha256sum -c --quiet - || { echo "체크섬 다름: $name (지웠음, 다시 돌리면 새로 받는다)" >&2; rm -f "$dl/$name"; exit 1; }
done <<< "$list"

# JDK 21 (Temurin, aarch64 공식판)
mkdir -p "$root/jdk" && tar -xzf "$dl/temurin21.tar.gz" -C "$root/jdk" --strip-components=1

# 플랫폼(아키텍처 무관)과 build-tools(x86_64 바이너리는 안 쓰이고, jar·폴더가 있어야 AGP 가 통과한다)는 CI 처럼 sdkmanager 로.
# cmdline-tools 는 19.0 을 쓴다: 최신(23.0)의 sdkmanager 는 x86_64 전용 android 바이너리를 불러 aarch64 에서 안 돈다 (19.0 은 Java).
# zip 을 손으로 풀면 package.xml 이 없어 AGP 가 android-37.0 을 못 알아본다 (해 봄)
mkdir -p "$sdk/cmdline-tools" "$sdk/ndk" "$sdk/cmake/3.31.6" "$root/tmp"
unzip -q -o "$dl/cmdline-tools-19.zip" -d "$root/tmp/c" && rm -rf "$sdk/cmdline-tools/19.0" && mv "$root/tmp/c/cmdline-tools" "$sdk/cmdline-tools/19.0"
export JAVA_HOME=$root/jdk
sm="$sdk/cmdline-tools/19.0/bin/sdkmanager"
(yes || true) | "$sm" --sdk_root="$sdk" --licenses > /dev/null
"$sm" --sdk_root="$sdk" --install "platforms;android-37.0" "build-tools;37.0.0" > "$root/sdkmanager.log" 2>&1 || { tail -5 "$root/sdkmanager.log"; exit 1; }

# CMake 3.31.6 (Kitware 공식 aarch64) + Ninja 1.12.1 (ninja-build 공식 aarch64). AGP 는 source.properties 로 버전을 읽는다
tar -xzf "$dl/cmake-kitware.tar.gz" -C "$sdk/cmake/3.31.6" --strip-components=1
unzip -q -o "$dl/ninja.zip" -d "$sdk/cmake/3.31.6/bin"
printf 'Pkg.Revision = 3.31.6\nPkg.Path = cmake;3.31.6\nPkg.Desc = CMake 3.31.6\n' > "$sdk/cmake/3.31.6/source.properties"

# NDK r27b: 커뮤니티 aarch64 호스트판 (HomuHomu833/android-ndk-custom, sha256 고정). sysroot·sources 는 공식판과 파일 단위로 같다
rm -rf "$sdk/ndk/27.1.12297006" && mkdir -p "$root/tmp/n" && tar -xJf "$dl/ndk-homu.tar.xz" -C "$root/tmp/n" && mv "$root/tmp/n/android-ndk-r27b" "$sdk/ndk/27.1.12297006"

# aapt2: Google Maven 의 공식 x86_64 바이너리를 qemu-user 로 실행 (Ubuntu 패키지에서 꺼낸 정적 qemu + amd64 glibc)
mkdir -p "$root/qemu" "$root/amd64-root" "$root/aapt2-google" "$root/aapt2"
dpkg-deb -x "$dl/qemu-user.deb" "$root/qemu"
dpkg-deb -x "$dl/libc6-amd64.deb" "$root/amd64-root"
ln -sfn usr/lib "$root/amd64-root/lib"; ln -sfn usr/lib64 "$root/amd64-root/lib64"
unzip -q -o "$dl/aapt2-google.jar" aapt2 -d "$root/aapt2-google" && chmod +x "$root/aapt2-google/aapt2"
cat > "$root/aapt2/aapt2" <<EOF
#!/bin/sh
# 공식 aapt2(x86_64)를 qemu-user 로 실행. AGP 는 파일 이름이 aapt2 인지 확인한다
exec "$root/qemu/usr/bin/qemu-x86_64" -L "$root/amd64-root" "$root/aapt2-google/aapt2" "\$@"
EOF
chmod +x "$root/aapt2/aapt2"
rm -rf "$root/tmp"

# 빌드 때 읽을 환경. aapt2 덮어쓰기는 저장소를 고치지 않게 시스템 속성(-Dorg.gradle.project.*)으로 넘긴다
cat > "$root/env.sh" <<EOF
export JAVA_HOME=$root/jdk
export PATH=\$JAVA_HOME/bin:\$PATH
export ANDROID_HOME=$sdk
export ANDROID_SDK_ROOT=$sdk
export GRADLE_OPTS="-Dorg.gradle.project.android.aapt2FromMavenOverride=$root/aapt2/aapt2"
EOF
"$root/aapt2/aapt2" version
"$sdk/ndk/27.1.12297006/toolchains/llvm/prebuilt/linux-x86_64/bin/clang" --version | head -1
"$sdk/cmake/3.31.6/bin/cmake" --version | head -1
echo "끝: source $root/env.sh 뒤 android/ 에서 ./gradlew assembleDebug testDebugUnitTest lint"
