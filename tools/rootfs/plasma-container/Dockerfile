# Deck 데스크탑 시험용 Plasma (tools/rootfs/plasma-container-test.sh, #486). 게스트와 같은 ubuntu:26.04 (Plasma 6.6.7), 화면은 Xvfb.
# 이미지 이름에 이 파일의 해시가 붙는다: 고치면 시험이 새로 만든다
FROM ubuntu:26.04
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update && apt-get install -y --no-install-recommends plasma-workspace plasma-desktop xvfb dbus-x11 dbus-bin libnotify-bin x11-apps imagemagick python3 \
 && rm -rf /var/lib/apt/lists/*
RUN apt-get update && apt-get install -y --no-install-recommends xclip && rm -rf /var/lib/apt/lists/*
