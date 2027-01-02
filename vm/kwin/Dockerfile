# KWin 의 효과를 짓고(build) 가상 화면에서 시험하는(test) 자리. vm/kwin/build.sh 가 SOURCE 의 줄마다 하나씩 짓는다.
# vm/Dockerfile 에 넣지 않은 까닭: 우분투의 KWin 이 오를 때마다 날짜를 바꿔야 하는데, 그때마다 커널과 Mesa 까지 새로 짓지 않게.
FROM ubuntu:26.04@sha256:a8417def3fc37c2d8cf513fe69ef871d415a45a27847779fae461c5047710edd AS build
ARG KWIN SNAPSHOT
ENV DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8 TZ=UTC
RUN apt-get update -qq && apt-get install -y -qq --no-install-recommends ca-certificates > /dev/null \
 && printf '%s\n' 'Types: deb' "URIs: https://snapshot.ubuntu.com/ubuntu/$SNAPSHOT" \
      'Suites: resolute resolute-updates resolute-security' 'Components: main universe' \
      'Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg' > /etc/apt/sources.list.d/ubuntu.sources \
 && apt-get update -qq
RUN apt-get install -y -qq --no-install-recommends --allow-downgrades "libkwin6=$KWIN" "kwin-dev=$KWIN" \
      g++ cmake ninja-build extra-cmake-modules qt6-base-dev qt6-declarative-dev \
      libkf6config-dev libkf6coreaddons-dev libkf6windowsystem-dev \
      libdrm-dev libegl-dev libepoxy-dev libwayland-dev libxcb1-dev libxkbcommon-dev > /dev/null

FROM build AS test
ARG KWIN
RUN apt-get install -y -qq --no-install-recommends --allow-downgrades "kwin-wayland=$KWIN" breeze-cursor-theme dbus systemd libegl1 libgl1-mesa-dri libgles2 > /dev/null
