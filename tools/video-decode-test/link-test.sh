#!/bin/bash
# 앱이 만드는 인자·환경·경로 그대로(app-launch.txt) 데몬과 드라이버를 띄워 정말 이어지는지 본다 (ADR-0085). 버리는 우분투 26.04 컨테이너에서.
#   어디서나: 고정한 소스의 데몬(MediaCodec 만 흉내, fake-mediandk.c)이 드라이버가 여는 그 주소에서 듣는지, 앱처럼 SIGTERM 이 막힌 채 떠도
#            앱이 보내는 SIGKILL 로 끝나는지, 남은 소켓 파일 위에 다시 뜨는지
#   arm64 만: Release 의 드라이버(바이너리가 arm64 뿐이다)로 ffmpeg 가 H.264 를 풀어 데몬이 낸 그림을 받는지, Chrome 의 GPU 프로세스로 보일 때만
#            색을 고쳐 쓰는지 (F-183), 데몬이 없으면 드라이버가 물러나는지.
#            실시간 영상처럼 한 장을 넣고 받은 뒤 다음 장을 넣어도 코덱마다 바로 풀리고 그림이 CPU 와 같은지 (F-189).
#            이때 데몬의 MediaCodec 흉내는 libavcodec 으로 정말 푼다. 진짜 해독 칩이 내는 차례와 속도는 여기서 볼 수 없다
#            GPU 가 없으므로 TERMUX_VA_GPU_BACKEND 만 sw 로 바꾼다
# usage: tools/video-decode-test/link-test.sh   (docker 와 망. 2분쯤). 하나라도 틀리면 1
#   APP_LAUNCH=<파일>  다른 app-launch.txt 로 (어긋난 것이 지는지 볼 때)
set -euo pipefail
repo=$(cd "$(dirname "$0")/../.." && pwd)
if [ "${1:-}" != --inside ]; then
  exec docker run --rm -v "$repo:/repo:ro" -v "$(realpath "${APP_LAUNCH:-$repo/tools/video-decode-test/app-launch.txt}"):/launch.txt:ro" \
    ubuntu:26.04 bash /repo/tools/video-decode-test/link-test.sh --inside
fi

build=/repo/tools/video-decode-build here=/repo/tools/video-decode-test; export DEBIAN_FRONTEND=noninteractive
arm=; [ "$(uname -m)" != aarch64 ] || arm=1
apt-get update -qq
apt-get install -y -qq --no-install-recommends gcc libc6-dev git ca-certificates python3 ${arm:+curl unzip ffmpeg libva-drm2 kvazaar pkg-config libavcodec-dev libavformat-dev libavutil-dev} > /dev/null 2>&1
eval "$(grep -E '^(VERSION|TERMUX_VA)=' $build/build.sh)"
files=/app/files; root=$files/linuxfs; run=$files/.wayland-rt; parts=/usr/local/lib/pocketop-video/video-decode-$VERSION
mkdir -p "$root$parts" $run /src /usr/local/lib; chmod 700 $run
ln -s $run /run/pocketop; ln -s "$root/usr/local/lib/pocketop-video" /usr/local/lib/pocketop-video   # 게스트에서 보이는 자리
cd /src; git init -q .; git fetch -q --depth 1 https://github.com/n2ray/termux-va.git "$TERMUX_VA"; git checkout -q FETCH_HEAD; git apply $build/patches/termux-va.patch
gcc -O1 -std=gnu11 -w -I $here/fake-ndk -I common -o "$root$parts/termux-va" daemon/termux-va.c $here/fake-mediandk.c -lpthread -ldl
if [ -n "$arm" ]; then
  url=$(grep -o 'https://[^"]*/video-decode-[0-9]*\.zip' /repo/android/app/src/main/java/io/github/gjaku1031/pocketop/guest/GuestManifest.java)
  sum=$(grep -A2 -F "$url" /repo/android/app/src/main/java/io/github/gjaku1031/pocketop/guest/GuestManifest.java | grep -oE '[0-9a-f]{64}')
  curl -fsSL --retry 3 -o v.zip "$url"; echo "$sum  v.zip" | sha256sum -c --quiet; unzip -q v.zip termuxva_drv_video.so -d "$root$parts"
  gcc -shared -fPIC -O2 -o /gpu.so /repo/guest/libpocketopgpu/pocketopgpu.c -ldl
  gcc -O1 -std=gnu11 -w -DREAL -I $here/fake-ndk -I common -o /termux-va-real daemon/termux-va.c $here/fake-mediandk.c $(pkg-config --cflags --libs libavcodec libavutil) -lpthread -ldl
  gcc -O2 -Wall -o /one-by-one $here/one-by-one.c $(pkg-config --cflags --libs libavformat libavcodec libavutil)
  mkdir -p /dev/dri; mknod /dev/dri/renderD128 c 1 3   # 가짜 렌더 노드
fi
exec python3 $here/link-test.py "$root" $run ${arm:+arm}
