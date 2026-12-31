# 폰 파일 서버를 진짜 커널의 9P 에 붙이는 자리 (test.sh). 서버에는 아무것도 깔지 않는다.
FROM ubuntu:26.04 AS guest
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      systemd systemd-sysv dbus python3 rsync git tar unzip zip sqlite3 vim-tiny procps psmisc util-linux \
    && rm -rf /var/lib/apt/lists/*
RUN id ubuntu > /dev/null 2>&1 || useradd -m -u 1000 -s /bin/bash ubuntu
RUN rm -f /etc/resolv.conf 2> /dev/null; systemctl mask systemd-networkd-wait-online.service systemd-resolved.service console-getty.service \
      systemd-timesyncd.service apt-daily.timer apt-daily-upgrade.timer dpkg-db-backup.timer e2scrub_all.timer fstrim.timer motd-news.timer; true
COPY guest/pocketop-relay.service /etc/systemd/system/
RUN mkdir -p /etc/systemd/system/multi-user.target.wants \
    && ln -s ../pocketop-relay.service /etc/systemd/system/multi-user.target.wants/ && systemctl set-default multi-user.target

FROM ubuntu:26.04
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      qemu-system-arm python3 e2fsprogs openjdk-25-jdk-headless busybox-static cpio \
    && rm -rf /var/lib/apt/lists/*
RUN --mount=type=bind,from=guest,target=/guest mke2fs -q -t ext4 -L system -d /guest /guest.img 1200M && chmod 644 /guest.img
