# relay 를 진짜 커널에서 시험하는 자리 (test.sh qemu). 서버에는 아무것도 깔지 않는다.
FROM ubuntu:26.04
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      qemu-system-arm busybox-static cpio python3 \
    && rm -rf /var/lib/apt/lists/*
