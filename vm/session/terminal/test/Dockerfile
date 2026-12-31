# 터미널과 명령을 진짜 relay 에 이어 보는 자리 (../test.sh). 서버에는 아무것도 깔지 않는다.
FROM ubuntu:26.04
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      openjdk-25-jdk-headless python3 neovim tmux procps psmisc locales openssh-server openssh-client \
    && locale-gen ko_KR.UTF-8 en_US.UTF-8 && rm -rf /var/lib/apt/lists/*
RUN id ubuntu > /dev/null 2>&1 || useradd -m -u 1000 -s /bin/bash ubuntu
