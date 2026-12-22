# 화면 버퍼 누수 시험의 가상 머신 (leak-test.sh). DRM 장치가 있어야 KWin 이 버퍼를 직접 넘기므로 가상 GPU 모듈(vgem)이 든 커널이 필요하다.
# 이미지 이름에 이 파일의 해시가 붙는다: 고치면 시험이 새로 만든다
FROM ubuntu:26.04 AS guest
ENV DEBIAN_FRONTEND=noninteractive
# 데스크탑 팩(ubuntu-r1-rc7)과 같은 KWin. 재는 libkwin6 만 시험 때 갈아 끼운다
ADD --checksum=sha256:e6256e044901978f485bb19b7b3389a0429dbd0b07e09636eef8e78123cb8fa5 https://github.com/Droid-Deck/DroidDeck-Components/releases/download/ubuntu-r1-rc7/kwin-common_6.6.7-0ubuntu0.1+droiddeck1_arm64.deb /debs/
ADD --checksum=sha256:5c0664601c93ff75b4fa4696e4bca50681fdd577f2865a18c5f0ff5f7f2fdb55 https://github.com/Droid-Deck/DroidDeck-Components/releases/download/ubuntu-r1-rc7/kwin-data_6.6.7-0ubuntu0.1+droiddeck1_all.deb /debs/
ADD --checksum=sha256:06f13f8cf1466d00411138d2995ae1974e2817d26d1cea3a3d3c5693c07df4e3 https://github.com/Droid-Deck/DroidDeck-Components/releases/download/ubuntu-r1-rc7/kwin-wayland_6.6.7-0ubuntu0.1+droiddeck1_arm64.deb /debs/
ADD --checksum=sha256:9ce8312a619181ecede306a55388b270a647dcb79a350aa52a73b3cb919e753d https://github.com/Droid-Deck/DroidDeck-Components/releases/download/ubuntu-r1-rc7/libkwin6_6.6.7-0ubuntu0.1+droiddeck1_arm64.deb /debs/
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
