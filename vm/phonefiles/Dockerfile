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

# 쓴 것을 모아 두었다가 닫을 때에야 자리가 없다고 말하는 저장소. 폰의 저장소가 그렇다. libfuse 의 예제를 그대로 짓는다
FROM ubuntu:26.04 AS lazy
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends gcc libc6-dev pkgconf libfuse3-dev
RUN cd /tmp && apt-get download libfuse3-dev && dpkg-deb -x libfuse3-dev*.deb x \
    && gcc -O2 -o /lazy x/usr/share/doc/libfuse3-dev/examples/passthrough_ll.c $(pkg-config --cflags --libs fuse3)

FROM ubuntu:26.04
COPY --from=lazy /lazy /usr/local/bin/lazy
# mount-lazy <밑의 폴더> <붙일 자리>. fusermount3 는 이름 없는 사용자를 받지 않는다
RUN chmod 666 /etc/passwd && printf '%s\n' '#!/bin/sh' 'id -un > /dev/null 2>&1 || echo "tester:x:$(id -u):$(id -g)::/tmp:/bin/sh" >> /etc/passwd' \
      'mkdir "$2" && exec lazy -o writeback,source="$1" "$2"' > /usr/local/bin/mount-lazy && chmod 755 /usr/local/bin/mount-lazy
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      qemu-system-arm python3 e2fsprogs openjdk-25-jdk-headless busybox-static cpio fuse3 \
    && rm -rf /var/lib/apt/lists/*
RUN --mount=type=bind,from=guest,target=/guest mke2fs -q -t ext4 -L system -d /guest /guest.img 1200M && chmod 644 /guest.img
