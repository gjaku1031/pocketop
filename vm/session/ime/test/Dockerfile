# 입력기의 시험이 도는 우분투: vm/Dockerfile 과 같은 이미지와 날짜. 꾸러미는 데스크탑에 깔리는 목록 그대로이고(run.sh 가 준다), zenity 는 GTK4 의 입력란이다
FROM ubuntu:26.04@sha256:a8417def3fc37c2d8cf513fe69ef871d415a45a27847779fae461c5047710edd
ENV DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8
RUN apt-get update -qq && apt-get install -y -qq --no-install-recommends ca-certificates > /dev/null \
 && printf '%s\n' 'Types: deb' 'URIs: https://snapshot.ubuntu.com/ubuntu/20261230T000000Z' \
      'Suites: resolute resolute-updates resolute-security' 'Components: main universe' \
      'Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg' > /etc/apt/sources.list.d/ubuntu.sources
ARG PACKAGES
RUN apt-get update -qq \
 && apt-get install -y -qq --no-install-recommends --allow-downgrades $PACKAGES dbus-daemon python3 zenity > /dev/null \
 && rm -rf /var/lib/apt/lists/*
