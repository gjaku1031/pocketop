#!/bin/bash
# 가상 머신의 첫 프로세스 (leak-test.sh). 바깥 가상 KWin(폰의 Pocketop 컴포지터 자리) 안에 데스크탑의 KWin 을 띄우고, 그 안에서 전체 화면 프로그램을 돌린다.
# 둘째 디스크(tar)에 leak-client.c·press.py 와 잴 libkwin.so 의 폴더들이 있다. 결과는 '이름 열쇠=값…' 줄로 콘솔에.
export PATH=/usr/sbin:/usr/bin:/sbin:/bin HOME=/root LANG=C.UTF-8 XDG_RUNTIME_DIR=/run/leak
mount -t proc proc /proc; mount -t sysfs sys /sys; mount -t devtmpfs dev /dev 2> /dev/null
mkdir -p /dev/shm; for d in /tmp /run /dev/shm /root; do mount -t tmpfs -o mode=1777 tmpfs $d; done
ln -sfn /proc/self/fd /dev/fd
mkdir -m 700 "$XDG_RUNTIME_DIR"; mkdir /tmp/w; tar -xmf /dev/vdb -C /tmp/w; cd /tmp/w || exit
# vgem 은 렌더 노드로 버퍼를 만들 수 없는데 KWin 과 Mesa 는 렌더 노드를 고른다: 그 이름을 카드 노드로 잇는다.
# 바깥 KWin 은 CI 가 있으면 card1 을 연다 (KWin 이 제 CI 를 vgem 으로 돌리는 길)
modprobe vgem; for _ in $(seq 50); do [ -e /dev/dri/card0 ] && [ -e /dev/dri/renderD128 ] && break; sleep 0.1; done
rm /dev/dri/renderD128; mknod /dev/dri/renderD128 c 226 0; ln -s card0 /dev/dri/card1
for p in stable/xdg-shell/xdg-shell stable/linux-dmabuf/linux-dmabuf-v1; do
  x=$(pkgconf --variable=pkgdatadir wayland-protocols)/$p.xml
  wayland-scanner client-header "$x" "${p##*/}.h"; wayland-scanner private-code "$x" "${p##*/}.c"
done
# shellcheck disable=SC2046  # 낱말로 나뉘어야 한다
gcc -O1 -o leak-client leak-client.c xdg-shell.c linux-dmabuf-v1.c $(pkgconf --cflags --libs wayland-client gbm) || echo "client=no"
export KWIN_WAYLAND_NO_PERMISSION_CHECKS=1 QT_LOGGING_RULES='kwin*.debug=false'
wait_socket() { local _; for _ in $(seq 600); do [ -S "$XDG_RUNTIME_DIR/$1" ] && return; sleep 0.2; done; echo "socket_$1=no"; }
for lib in lib-*/; do
  name=${lib%/}; name=${name#lib-}
  CI=1 dbus-run-session -- kwin_wayland --virtual --width 1280 --height 720 --socket outer --no-lockscreen > /tmp/outer.log 2>&1 & outer=$!
  wait_socket outer
  WAYLAND_DISPLAY=outer WAYLAND_DEBUG=client DROIDDECK_NESTED_SCALE=1 KWIN_RENDER_NODES=/dev/dri/renderD128 LD_LIBRARY_PATH=$PWD/$lib dbus-run-session -- \
    kwin_wayland --width 1280 --height 720 --socket inner --no-lockscreen > /tmp/inner.log 2>&1 & inner=$!
  wait_socket inner; sleep 5
  WAYLAND_DISPLAY=outer python3 press.py hold 640 360 & mouse=$!   # 폰에는 마우스가 늘 있다: 없으면 안쪽 KWin 이 커서를 숨긴다
  sleep 3
  # XBGR8888 = 875709016: 프로그램의 버퍼가 그대로 바깥에 건너간 수 (leak-client.c 머리)
  direct() { grep -c 'create_immed(.*, 875709016, ' /tmp/inner.log; }
  WAYLAND_DISPLAY=inner timeout 200 ./leak-client 5 > /dev/null   # 첫 장면들은 셰이더를 짓느라 느리다: 재지 않는다
  n=$(direct); echo "$name $(WAYLAND_DISPLAY=inner timeout 900 ./leak-client 60) direct=$(($(direct) - n))"
  [ -z "$SHOW" ] || { echo '-- 안'; grep -v '^\[' /tmp/inner.log | tail -20; echo '-- 밖'; tail -20 /tmp/outer.log; }
  kill $mouse $inner $outer; sleep 3; pkill -KILL kwin_wayland; sleep 1; rm -f "$XDG_RUNTIME_DIR"/{inner,outer}*
done
echo "leak-vm=done"
echo o > /proc/sysrq-trigger; sleep 30
