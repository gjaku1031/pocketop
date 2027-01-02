# parts.sh 가 쓰는, 지난 목록으로 데스크탑까지 깔린 우분투. 이미지와 날짜는 vm/Dockerfile 과 같다. 마지막 줄의 것은 시험의 도구다
FROM ubuntu:26.04@sha256:a8417def3fc37c2d8cf513fe69ef871d415a45a27847779fae461c5047710edd
ENV DEBIAN_FRONTEND=noninteractive LC_ALL=C.UTF-8
RUN apt-get update -qq && apt-get install -y -qq --no-install-recommends ca-certificates > /dev/null \
 && printf '%s\n' 'Types: deb' 'URIs: https://snapshot.ubuntu.com/ubuntu/20261230T000000Z' \
      'Suites: resolute resolute-updates resolute-security' 'Components: main universe' \
      'Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg' > /etc/apt/sources.list.d/ubuntu.sources
COPY dpkg/dpkg.cfg.d/pocketop /etc/dpkg/dpkg.cfg.d/
COPY apt/apt.conf.d/50pocketop /etc/apt/apt.conf.d/
ARG PACKAGES
RUN apt-get update -qq \
 && apt-get install -y -qq --no-install-recommends --allow-downgrades $PACKAGES language-pack-ko > /dev/null \
 && apt-get install -y -qq --no-install-recommends --allow-downgrades gettext-base imagemagick neovim openbox python3-pil xvfb > /dev/null \
 && printf '%s UTF-8\n' en_US.UTF-8 ko_KR.UTF-8 > /etc/locale.gen && locale-gen > /dev/null && echo LANG=ko_KR.UTF-8 > /etc/default/locale \
 && echo 'path-include=/usr/share/locale/ko/LC_MESSAGES/*.mo' > /etc/dpkg/dpkg.cfg.d/pocketop-lang \
 && { id ubuntu || useradd -m -u 1000 -U -s /bin/bash ubuntu; } > /dev/null && usermod -aG adm,sudo,video,render,input,audio ubuntu \
 && mkdir -p /var/lib/pocketop /var/lib/systemd/linger && touch /var/lib/systemd/linger/ubuntu /var/lib/pocketop/desktop \
 && echo "$PACKAGES" | xargs -n1 > /var/lib/pocketop/given-desktop \
 && systemctl mask -q systemd-udevd.service systemd-udevd-kernel.socket systemd-udevd-control.socket \
 && apt-get clean && rm -rf /var/lib/apt/lists/*
CMD ["/sbin/init"]
