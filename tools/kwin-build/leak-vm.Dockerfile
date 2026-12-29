# 화면 버퍼 누수 시험의 가상 머신 (leak-test.sh). DRM 장치가 있어야 KWin 이 버퍼를 직접 넘기므로 가상 GPU 모듈(vgem)이 든 커널이 필요하다.
# 이미지 이름에 이 파일의 해시가 붙는다: 고치면 시험이 새로 만든다
FROM ubuntu:26.04 AS guest
ENV DEBIAN_FRONTEND=noninteractive
# 데스크탑 팩(ubuntu-r1-rc9)과 같은 KWin: DroidDeck 이 deb 를 따로 내지 않아 런타임 묶음의 앞부분에서 꺼낸다 (GuestManifest.DEBS 와 같은 것).
# 앞부분뿐이라 zstd 는 끝에서 실패한다: 다 꺼냈는지는 ls 가 본다. 재는 libkwin6 만 시험 때 갈아 끼운다
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates curl zstd && mkdir /debs \
 && curl -fsSL --retry 3 -r 0-67108863 -o /bundle https://gitlab.com/api/v4/projects/90847639/packages/generic/release-files/ubuntu-r1-rc9/ubuntu-r1-rc9.tar.zst \
 && echo "124b7731a007334c5dbe51f2c8203d6cf0ea0c6819108393bccfd7bab747c762  /bundle" | sha256sum -c - \
 && { zstd -dcq /bundle 2>/dev/null | tar -x -C /debs --strip-components=5 --wildcards './var/lib/droiddeck/apt/*kwin*' 2>/dev/null || true; } \
 && rm /bundle /debs/kwin-dev_* && ls /debs/kwin-common_*.deb /debs/kwin-data_*.deb /debs/kwin-wayland_*.deb /debs/libkwin6_*.deb
RUN apt-get update && apt-get install -y --no-install-recommends /debs/*.deb dbus-bin dbus-daemon python3 kmod mesa-libgallium libgl1-mesa-dri libegl-mesa0 \
      gcc libc6-dev pkgconf libwayland-dev libwayland-bin wayland-protocols libgbm-dev \
 && kernel=$(apt-cache depends linux-image-virtual | awk '/Depends: linux-image-[0-9]/ { print $2; exit }') \
 && mkdir /kernel && cd /kernel && apt-get download "$kernel" "linux-modules-${kernel#linux-image-}" \
 && for d in ./*.deb; do dpkg-deb -x "$d" /kernel; done && cp -a /kernel/usr/lib/modules /usr/lib/ 2>/dev/null || cp -a /kernel/lib/modules /usr/lib/ \
 ; cp /kernel/boot/vmlinuz-* /vmlinuz && rm -rf /kernel /debs /var/lib/apt/lists/* /var/cache/apt/archives/*.deb \
 && depmod "$(ls /usr/lib/modules)" && setcap -r /usr/bin/kwin_wayland
COPY leak-init.sh /leak-init.sh

FROM ubuntu:26.04
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update && apt-get install -y --no-install-recommends qemu-system-arm e2fsprogs zstd binutils && rm -rf /var/lib/apt/lists/*
COPY --from=guest / /guest
# 우분투 arm64 커널은 EFI 묶음(.linux 에 zboot, zstd 압축)이라 qemu 가 바로 못 읽는다: 알맹이를 꺼낸다 (tools/guest-bin/cross-setup.sh 와 같다)
RUN set -e; objcopy -O binary --only-section=.linux /guest/vmlinuz /zboot; [ "$(tail -c +5 /zboot | head -c 4)" = zimg ]; \
    set -- $(od -An -t u4 -j 8 -N 8 /zboot); tail -c "+$(($1 + 1))" /zboot | head -c "$2" | zstd -dq > /Image; \
    mke2fs -q -t ext4 -O ^has_journal -d /guest /disk.img 3000M; rm -rf /zboot
