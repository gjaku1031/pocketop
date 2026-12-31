# 소리의 시험이 도는 우분투: vm/Dockerfile 과 같은 이미지와 날짜, 게스트에 깔리는 것과 같은 꾸러미
FROM ubuntu:26.04@sha256:a8417def3fc37c2d8cf513fe69ef871d415a45a27847779fae461c5047710edd
ENV DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8
RUN apt-get update -qq && apt-get install -y -qq --no-install-recommends ca-certificates > /dev/null \
 && printf '%s\n' 'Types: deb' 'URIs: https://snapshot.ubuntu.com/ubuntu/20261230T000000Z' \
      'Suites: resolute resolute-updates resolute-security' 'Components: main universe' \
      'Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg' > /etc/apt/sources.list.d/ubuntu.sources \
 && apt-get update -qq \
 && apt-get install -y -qq --no-install-recommends --allow-downgrades \
      pipewire pipewire-pulse pipewire-alsa pipewire-bin wireplumber pulseaudio-utils dbus python3 procps > /dev/null \
 && rm -rf /var/lib/apt/lists/*
