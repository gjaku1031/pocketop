#!/bin/bash
# 우분투 영상 해독 부품(VA-API 드라이버와 데몬)을 짓는다 (ADR-0085, UPSTREAM.md U-23). 앱은 이것을 Release 에서 받아 쓴다 (GuestManifest.VIDEO_DECODE).
#   드라이버  Mesa(mesa-for-android-container) + xdesk 의 고침 33개 + patches/mesa-target.patch·mesa.patch  → termuxva_drv_video.so (우분투의 프로그램이 연다)
#   데몬      termux-va + patches/termux-va.patch  → termux-va (안드로이드 프로그램. 앱이 띄우고 MediaCodec 으로 푼다)
# 우리 것은 patches/ 뿐이다. 소스는 커밋으로, 우분투 꾸러미는 snapshot.ubuntu.com 의 날짜로, 이미지와 NDK 는 해시로 고정한다.
# 드라이버와 데몬은 한 벌이다 (소켓 규약): 하나만 바꾸지 않는다.
# GPL-3.0 이라 대응 소스 묶음(video-decode-source.tar.xz)도 낸다. zip 과 같은 Release 에 올린다.
# usage: tools/video-decode-build/build.sh <출력 폴더> [푼 소스 묶음]     (arm64 리눅스와 docker, 한 시간 안팎. JOBS=동시에 돌 컴파일, 기본 2)
#   둘째를 주면 git 에서 받지 않고 그 묶음(video-decode-source.tar.xz 를 푼 폴더)으로 짓는다. 나오는 zip 과 묶음은 어느 쪽이나 바이트까지 같다
set -euo pipefail
VERSION=2
MESA=b84f02a4514983ea9b2d96971cde72720c377320
XDESK=722218a12ef05ae7c14bc0f0888075a45f02e972
TERMUX_VA=faf10039dfc41756d16139926d323374811a322a
NDK=android-ndk-r29
NDK_SHA=4abbbcdc842f3d4879206e9695d52709603e52dd68d3c1fff04b3b5e7a308ecf
SNAPSHOT=20261220T000000Z
IMAGE=ubuntu:26.04@sha256:a8417def3fc37c2d8cf513fe69ef871d415a45a27847779fae461c5047710edd
here=$(cd "$(dirname "$0")" && pwd)

if [ "${1:-}" != --inside ]; then
  [ "$(uname -m)" = aarch64 ] || { echo "arm64 리눅스에서만 짓는다" >&2; exit 1; }
  out=$(realpath -m "${1:?출력 폴더}"); mkdir -p "$out"
  bundle=(); [ -z "${2:-}" ] || bundle=(-v "$(realpath "$2"):/bundle:ro")
  exec docker run --rm --cpus "${JOBS:-2}" -e "JOBS=${JOBS:-2}" -e "OWNER=$(id -u):$(id -g)" -v "$here:/build:ro" -v "$out:/out" "${bundle[@]}" \
    "$IMAGE" nice -n 10 bash /build/build.sh --inside
fi

export DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8 TZ=UTC PYTHONDONTWRITEBYTECODE=1
SOURCE_DATE_EPOCH=$(date -ud "${SNAPSHOT:0:4}-${SNAPSHOT:4:2}-${SNAPSHOT:6:2}" +%s); export SOURCE_DATE_EPOCH
# snapshot 은 https 만 되고, 이미지에는 인증서가 없다. 처음 한 번은 지금 저장소에서 받는다
apt-get update -qq; apt-get install -y -qq --no-install-recommends ca-certificates > /dev/null
cat > /etc/apt/sources.list.d/ubuntu.sources <<EOF
Types: deb
URIs: https://snapshot.ubuntu.com/ubuntu/$SNAPSHOT
Suites: resolute resolute-updates resolute-security
Components: main universe
Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg
EOF
apt-get update -qq
apt-get install -y -qq --no-install-recommends --allow-downgrades build-essential clang lld meson ninja-build pkg-config git curl zip unzip xz-utils \
  python3-mako python3-yaml python3-packaging flex bison glslang-tools spirv-tools libva-dev libdrm-dev zlib1g-dev libzstd-dev libexpat1-dev \
  libelf-dev libudev-dev libwayland-dev wayland-protocols libwayland-bin libx11-dev libxext-dev libxcb1-dev libx11-xcb-dev libxcb-dri3-dev \
  libxcb-present-dev libxcb-sync-dev libxcb-randr0-dev libxcb-xfixes0-dev libxcb-shm0-dev libxshmfence-dev libxfixes-dev libxrandr-dev \
  libxxf86vm-dev libdisplay-info-dev libarchive-dev libxml2-dev libvulkan-dev > /dev/null

# 경로가 지은 것에 남지 않게 늘 같은 자리에서 짓는다
mkdir -p /src; cd /src
if [ -d /bundle ]; then
  cp -r --preserve=mode /bundle/mesa /bundle/termux-va .
else
  fetch() { git init -q "$1"; git -C "$1" fetch -q --depth 1 "$2" "$3"; git -C "$1" checkout -q --detach FETCH_HEAD; [ "$(git -C "$1" rev-parse HEAD)" = "$3" ]; }
  fetch mesa https://github.com/n2ray/mesa-for-android-container.git "$MESA"
  fetch xdesk https://github.com/n2ray/xdesk.git "$XDESK"
  fetch termux-va https://github.com/n2ray/termux-va.git "$TERMUX_VA"

  # xdesk 의 고침과 그 차례는 xdesk 의 build-mesa.sh 에 적힌 그대로다 (patches="…")
  hw=/src/xdesk/linux/hwvideo
  order=$(awk '/^patches="/{on=1; sub(/^patches="/,"")} on{l=$0; end=sub(/"$/,"",l); print l; if(end) exit}' $hw/build-mesa.sh)
  [ "$(wc -w <<< "$order")" = 33 ] || { echo "xdesk 의 고침이 33개가 아니다" >&2; exit 1; }
  for p in $order; do git -C mesa apply "$hw/mesa-patches/$p.patch"; done
  git -C mesa apply /build/patches/mesa-target.patch /build/patches/mesa.patch
  git -C termux-va apply /build/patches/termux-va.patch
fi
export MESA_GIT_SHA1_OVERRIDE=$MESA   # Mesa 가 제 판으로 바이너리에 적는다. 묶음에는 .git 이 없다

curl -fsSLO --retry 3 "https://dl.google.com/android/repository/$NDK-linux.zip"
echo "$NDK_SHA  $NDK-linux.zip" | sha256sum -c -
# NDK 의 도구는 x86_64 라 쓰지 못한다: 안드로이드의 머리 파일·라이브러리만 꺼내 우분투의 clang 으로 짓는다
llvm=$NDK/toolchains/llvm/prebuilt/linux-x86_64
unzip -q "$NDK-linux.zip" "$llvm/sysroot/*" "$llvm/lib/clang/*"
clang --target=aarch64-linux-android29 --sysroot="/src/$llvm/sysroot" -resource-dir "$(echo /src/"$llvm"/lib/clang/*)" -fuse-ld=lld \
  --rtlib=compiler-rt --unwindlib=none -O2 -Wall -Werror -std=c11 -s -I termux-va/common -o termux-va.bin termux-va/daemon/termux-va.c -lmediandk -llog -landroid

meson setup /src/b mesa --prefix=/opt/pocketop-video --libdir=lib -Dbuildtype=release -Dplatforms=wayland -Dgallium-drivers=freedreno,softpipe,zink \
  -Dvulkan-drivers= -Dvulkan-layers= -Dfreedreno-kmds=kgsl -Dgallium-va=enabled -Dtermux-va-bridge=enabled -Dvideo-codecs=all -Dllvm=disabled \
  -Dglx=disabled -Degl=disabled -Dgbm=disabled -Dgles1=disabled -Dgles2=disabled -Dopengl=true -Dglvnd=disabled -Dvalgrind=disabled \
  -Dlibunwind=disabled -Dmicrosoft-clc=disabled -Dintel-rt=disabled -Dgallium-rusticl=false -Dteflon=false -Dbuild-tests=false -Dtools= \
  -Dlmsensors=disabled > meson.log 2>&1 || { tail -40 meson.log; exit 1; }
ninja -C /src/b -j "$JOBS" > ninja.log 2>&1 || { tail -60 ninja.log; exit 1; }

pkg=/src/pkg; mkdir -p $pkg/LICENSES
strip -o $pkg/termuxva_drv_video.so /src/b/src/gallium/targets/va/libgallium_drv_video.so
cp termux-va.bin $pkg/termux-va
chmod 755 $pkg/termuxva_drv_video.so $pkg/termux-va
cp termux-va/LICENSE $pkg/LICENSES/GPL-3.0.txt
cp mesa/licenses/MIT $pkg/LICENSES/Mesa-MIT.txt
cat > $pkg/NOTICE <<EOF
Pocketop video decode parts $VERSION
termuxva_drv_video.so: Mesa (MIT and others) with the termux-va bridge (GPL-3.0-or-later, (c) 2026 lfdevs)
  https://github.com/n2ray/mesa-for-android-container $MESA
  33 patches from https://github.com/n2ray/xdesk $XDESK (linux/hwvideo/mesa-patches, GPL-3.0)
termux-va: GPL-3.0-or-later, (c) 2026 lfdevs
  https://github.com/n2ray/termux-va $TERMUX_VA
Both with changes by the Pocketop contributors. Source: video-decode-source.tar.xz in the same release.
EOF
find $pkg -exec touch -d "@$SOURCE_DATE_EPOCH" {} +
(cd $pkg && find . -type f | LC_ALL=C sort | zip -q -X -9 "/out/video-decode-$VERSION.zip" -@)
mkdir -p source/build; cp -r /build/. source/build/
for r in mesa termux-va; do cp -r $r source/$r; rm -rf "source/$r/.git"; done
tar --sort=name --owner=0 --group=0 --numeric-owner --mtime="@$SOURCE_DATE_EPOCH" -C source -cJf /out/video-decode-source.tar.xz .
cd /out; sha256sum "video-decode-$VERSION.zip" video-decode-source.tar.xz; stat -c '%n %s' ./*; chown -R "$OWNER" /out
