# 백업을 들여오고 내보내는 것을 진짜 relay 에 이어 보는 자리 (../test.sh). 서버에는 아무것도 깔지 않는다.
FROM ubuntu:26.04
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      openjdk-25-jdk-headless python3 procps gnupg apt-utils && rm -rf /var/lib/apt/lists/*
RUN id ubuntu > /dev/null 2>&1 || useradd -m -u 1000 -s /bin/bash ubuntu
