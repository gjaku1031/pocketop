# 포트 넘기기의 시험이 도는 우분투 (test.py). 이미지와 날짜는 vm/session/sound/test/Dockerfile 과 같다
FROM ubuntu:26.04@sha256:a8417def3fc37c2d8cf513fe69ef871d415a45a27847779fae461c5047710edd
ENV DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8
RUN apt-get update -qq && apt-get install -y -qq --no-install-recommends ca-certificates > /dev/null \
 && printf '%s\n' 'Types: deb' 'URIs: https://snapshot.ubuntu.com/ubuntu/20261230T000000Z' \
      'Suites: resolute resolute-updates resolute-security' 'Components: main universe' \
      'Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg' > /etc/apt/sources.list.d/ubuntu.sources \
 && apt-get update -qq \
 && apt-get install -y -qq --no-install-recommends --allow-downgrades \
      openjdk-25-jdk-headless libandroid-json-org-java openssh-server openssh-client nftables iproute2 iputils-ping \
      systemd dbus dnsmasq-base curl python3 procps > /dev/null \
 && rm -rf /var/lib/apt/lists/*
RUN id ubuntu > /dev/null 2>&1 || useradd -m -u 1000 -s /bin/bash ubuntu
