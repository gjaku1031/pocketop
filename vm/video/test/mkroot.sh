#!/bin/bash
# 게스트 이미지를 ext4 로 편다: mkroot.sh <이미지> <파일> <크기>
set -euo pipefail
d=$(dirname "$(realpath -m "$2")"); f=$(basename "$2")
c=$(docker create "$1")
docker export "$c" | nice -n 10 docker run --rm -i -v "$d:/b" pocketop-avf-video-host:1 sh -c "mkdir /r && tar -C /r -xf - && rm -f /b/$f && mke2fs -q -t ext4 -d /r /b/$f $3 && chown $(id -u):$(id -g) /b/$f"
docker rm "$c" > /dev/null
ls -la "$2"
