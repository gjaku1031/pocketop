#!/bin/bash
# 시험 게스트의 첫 프로그램
export PATH=/usr/sbin:/usr/bin:/sbin:/bin HOME=/run LANG=C.UTF-8 XDG_RUNTIME_DIR=/run/user
mount -t proc proc /proc; mount -t sysfs sysfs /sys; mount -t tmpfs tmpfs /run; mount -t tmpfs tmpfs /tmp
mkdir -p /dev/shm /dev/pts /run/user /run/pocketop; chmod 700 /run/user; mount -t tmpfs tmpfs /dev/shm; mount -t devpts devpts /dev/pts
exec </dev/null >/dev/ttyAMA0 2>&1
stats=/sys/devices/platform/pocketop-gpu/stats
say() { echo "PT|$1|$2|$3"; }
stat() { tr ' ' '\n' < $stats | sed -n "s/^$1=//p"; }
insmod /pt/pocketop_gpu.ko $(sed -n 's/.*pt\.module=\([^ ]*\).*/\1/p' /proc/cmdline | tr , ' ')
for i in $(seq 300); do [ "$(stat link)" = 1 ] && break; sleep 0.1; done
say link "$([ "$(stat link)" = 1 ] && echo PASS || echo FAIL)" "$(tr '\n' ' ' < $stats)"
ip link set lo up 2>/dev/null
/pt/pocketop-relay > /run/relay.log 2>&1 &
for i in $(seq 100); do [ -S /run/pocketop/video.sock ] && break; sleep 0.1; done
ls -la /run/pocketop /dev/dri
export LIBVA_DRIVERS_PATH=/pt LIBVA_DRIVER_NAME=pocketop TERMUX_VA_BRIDGE=1 TERMUX_VA_GPU_BACKEND=window TERMUX_VA_SOCKET=/run/pocketop/video.sock LIBVA_MESSAGING_LEVEL=1
bash /pt/steps.sh
tail -5 /run/relay.log
echo "stats $(tr '\n' ' ' < $stats)"
dmesg | grep -i "pocketop\|oops\|BUG\|WARN" | tail -20
echo "PT|done|PASS|"
sync; echo o > /proc/sysrq-trigger; sleep 10
