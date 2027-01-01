#!/bin/bash
# 시험 게스트의 첫 프로그램. 뒤에 단계의 것(steps.sh)을 이 셸에서 돌린다
export PATH=/usr/sbin:/usr/bin:/sbin:/bin HOME=/run LANG=C.UTF-8 XDG_RUNTIME_DIR=/run/user
mount -t proc proc /proc; mount -t sysfs sysfs /sys; mount -t tmpfs tmpfs /run; mount -t tmpfs tmpfs /tmp
mkdir -p /dev/shm /dev/pts /run/user /run/pocketop; chmod 700 /run/user; mount -t tmpfs tmpfs /dev/shm; mount -t devpts devpts /dev/pts
exec </dev/null >/dev/ttyAMA0 2>&1
stats=/sys/devices/platform/pocketop-gpu/stats
say() { echo "PT|$1|$2|$3"; }
# 게스트의 Mesa 를 시험 디스크의 것으로: 화면과 프로그램이 zink → Venus 로 그린다
icd() { sed 's#"library_path": *"[^"]*"#"library_path": "/pt/mesa/libvulkan_virtio.so"#' /pt/mesa/virtio_icd.json > /run/icd.json; export VK_DRIVER_FILES=/run/icd.json MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink D3D_ALWAYS_SOFTWARE=1; }
stat() { tr ' ' '\n' < $stats | sed -n "s/^$1=//p"; }
insmod /pt/pocketop_gpu.ko
for _ in $(seq 300); do [ "$(stat link)" = 1 ] && break; sleep 0.1; done
say link "$([ "$(stat link)" = 1 ] && echo PASS || echo FAIL)" "$(tr '\n' ' ' < $stats)"
ip link set lo up 2>/dev/null
ln -s /proc/self/fd /dev/fd   # udev 가 없다
/pt/pocketop-relay > /run/relay.log 2>&1 &
for _ in $(seq 100); do [ -S /run/pocketop/video.sock ] && break; sleep 0.1; done
ls -la /run/pocketop /dev/dri
# 앱이 데스크탑을 켜기 직전에 하는 그대로 (vm/session/video). 환경은 데스크탑의 유닛 대신 여기서 읽는다
export LIBVA_MESSAGING_LEVEL=1
mkdir /run/pocketop/video; cp /pt/pocketop_drv_video.so.gz /run/pocketop/video/ 2>/dev/null
on=$(/pt/pocketop-video h264 hevc vp9 av1 2>&1) && { set -a; . /run/pocketop/video.conf; set +a; }
if [ -f /pt/pocketop_drv_video.so.gz ]; then say on "$([ "$on" = "h264 hevc vp9 av1" ] && echo PASS || echo FAIL)" "$on"; fi
. /pt/steps.sh
/pt/pocketop-video > /run/off
left=$(cat /run/off; find /run/pocketop -name '*.so' -o -name 'video.conf*')
say off "$([ -z "$left" ] && echo PASS || echo FAIL)" "끈 뒤에 남은 것: ${left:-없음}"
tail -5 /run/relay.log
echo "stats $(tr '\n' ' ' < $stats)"
dmesg | grep -i "pocketop\|oops\|BUG\|WARN" | tail -20
echo "PT|done|PASS|"
sync; echo o > /proc/sysrq-trigger; sleep 10
