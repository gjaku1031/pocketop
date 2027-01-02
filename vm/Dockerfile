# 짓고 시험하는 자리. build = 커널·모듈·Venus 를 짓고 QEMU 를 띄우는 곳, video = 영상 해독을 짓는 곳, guest = QEMU 안에서 도는 우분투(영상 시험은 video-guest, chrome).
# 이미지는 digest 로, 꾸러미는 snapshot.ubuntu.com 의 날짜로 고정한다: 컴파일러가 바뀌면 산출물도 바뀌기 때문이다.
# vm/common.sh 가 이 파일의 해시로 이름을 붙여 짓는다. 고치면 저절로 새로 지어진다.
FROM ubuntu:26.04@sha256:a8417def3fc37c2d8cf513fe69ef871d415a45a27847779fae461c5047710edd AS base
ENV DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8 TZ=UTC
# snapshot 은 https 만 되고 이미지에는 인증서가 없다. 처음 한 번은 지금 저장소에서 받는다
RUN apt-get update -qq && apt-get install -y -qq --no-install-recommends ca-certificates > /dev/null \
 && printf '%s\n' 'Types: deb' 'URIs: https://snapshot.ubuntu.com/ubuntu/20261230T000000Z' \
      'Suites: resolute resolute-updates resolute-security' 'Components: main universe' \
      'Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg' > /etc/apt/sources.list.d/ubuntu.sources \
 && apt-get update -qq
# 저장소를 다른 uid 로 끼워도 지나갈 수 있게
RUN chmod 755 /home/ubuntu

# util-linux 와 그 라이브러리를 적은 까닭: initrd 에 들어가는데 바탕 이미지의 것에는 보안 고침이 빠져 있다 (docs/UPSTREAM.md 의 쓰는 법)
FROM base AS build
RUN apt-get install -y -qq --no-install-recommends --allow-downgrades \
      build-essential bc bison flex libssl-dev libelf-dev cpio kmod xz-utils zstd unzip patch rsync file \
      curl git gpg gpgv python3 python3-numpy python3-yaml python3-mako \
      musl-tools busybox-static device-tree-compiler e2fsprogs qemu-system-arm ipxe-qemu procps gdb \
      clang lld llvm meson ninja-build pkgconf glslang-tools \
      libdrm-dev libvulkan-dev libgbm-dev libegl-dev libgles-dev mesa-vulkan-drivers \
      libwayland-dev libwayland-egl-backend-dev wayland-protocols zlib1g-dev libexpat1-dev libudev-dev libzstd-dev \
      libx11-dev libx11-xcb-dev libxcb1-dev libxcb-dri3-dev libxcb-present-dev libxcb-randr0-dev libxcb-shm0-dev \
      libxcb-sync-dev libxcb-xfixes0-dev libxshmfence-dev util-linux libblkid1 libuuid1 > /dev/null && rm -rf /var/lib/apt/lists/*

# build 에 바로 넣지 않는 까닭: Venus 의 Mesa 가 있는 것을 찾아 쓰면 산출물이 달라진다. 뒤의 둘은 시험용 데몬만 쓴다 (vm/video/build.sh host)
FROM build AS video
RUN apt-get update -qq && apt-get install -y -qq --no-install-recommends --allow-downgrades libva-dev libavcodec-dev libavutil-dev > /dev/null && rm -rf /var/lib/apt/lists/*

# Mesa 는 배포판의 것 그대로다. 끝의 넷은 커널의 네트워크와 카메라를 보는 데만 쓴다 (test/guest-init.sh 의 stage_kernel). xwayland 는 X11 창을 본다 (stage_x11)
FROM base AS guest
RUN apt-get install -y -qq --no-install-recommends --allow-downgrades \
      kmod mesa-vulkan-drivers libgl1-mesa-dri libegl1 libgles2 libgl1 libgbm1 vulkan-tools mesa-utils mesa-utils-bin \
      weston xwayland glmark2-es2-wayland strace procps busybox-static cpio \
      iproute2 nftables iptables v4l-utils > /dev/null && rm -rf /var/lib/apt/lists/* && mkdir -p /pt

FROM guest AS video-guest
RUN apt-get update -qq && apt-get install -y -qq --no-install-recommends --allow-downgrades ffmpeg vainfo libva2 libva-drm2 libva-wayland2 python3 > /dev/null && rm -rf /var/lib/apt/lists/*

# 손으로 돌리는 시험만 쓴다 (vm/video/test-qemu.sh chrome). 구글의 저장소에서 이 판이 사라지면 새 판으로 고친다
FROM video-guest AS chrome
RUN curl --version > /dev/null 2>&1 || { apt-get update -qq && apt-get install -y -qq --no-install-recommends --allow-downgrades curl > /dev/null; }
RUN curl -fsSL -o /tmp/chrome.deb https://dl.google.com/linux/chrome/deb/pool/main/g/google-chrome-stable/google-chrome-stable_159.0.8154.112-1_arm64.deb \
 && echo "532edb79c34742f2c1a474581ac519c0bcb9fa0a9428e69aa581334e52646d5b  /tmp/chrome.deb" | sha256sum -c --quiet \
 && apt-get update -qq && apt-get install -y -qq --no-install-recommends --allow-downgrades /tmp/chrome.deb > /dev/null && rm -rf /tmp/chrome.deb /var/lib/apt/lists/*
