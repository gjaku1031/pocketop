#!/bin/bash
# 가상 머신의 영상 해독을 QEMU 에서 처음부터 끝까지 돌린다 (시제품): 게스트의 프로그램 → VA 드라이버 → 진짜 relay → vsock → 데몬(흉내 MediaCodec)
# → 렌더러(venus-host)가 빌려준 창 밖의 자원 → 게스트의 GPU.
#   run.sh <걸음 스크립트> [게스트 MB] [커널 인자]
# VIDEO_WORK 아래에 미리 지어 둔 것: work/{drv,video-host}, clips/, guest.ext4(ROOT 로 바꿈). relay 는 RELAY 폴더에서, 기록은 VIDEO_WORK/out/<걸음>(NAME 으로 바꿈).
set -euo pipefail
A=${VIDEO_WORK:-$HOME/.cache/pocketop/avf-video} V=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd) # V 는 저장소의 vm/
if [ -z "${IN:-}" ]; then
  name=${NAME:-$(basename "${1%.sh}")}; out=$A/out/$name; rm -rf "$out"; mkdir -p "$out"
  exec docker run --rm --init --name "avf-video-$name" --user "$(id -u):$(id -g)" -e IN=1 -e HOME=/tmp -e ROOT="${ROOT:-guest.ext4}" -e KILL_AFTER -e WINDOW_MB -e OUTSIDE_MB -e LAVC_LAYOUT -e LAVC_MAX -e DRV -e LAVC_EXYNOS -e LAVC_STOP -e LAVC_DUMP -e DISK_MB -e SCREEN \
    --security-opt seccomp=unconfined --security-opt apparmor=unconfined --shm-size 4g --device /dev/vhost-vsock --group-add "$(stat -c %g /dev/vhost-vsock)" \
    --device /dev/udmabuf --group-add "$(stat -c %g /dev/udmabuf)" -v "$V:/vm:ro" -v "$A:/a:ro" -v "${CLIPS:-$A/clips}:/base:ro" \
    -v "${RELAY:-$V/relay/out/arm64}:/relay:ro" -v "$out:/out" pocketop-avf-video-host:1 bash /vm/video/test/run.sh "/vm/video/test/$(basename "$1")" "${2:-1024}" "${3:-}"
fi
MB=$((1024 * 1024)) ram=$(($2 * 1024 * 1024)) window=$((${WINDOW_MB:-256} * 1024 * 1024)) base=$((0x40000000))
off=$((ram - 2 * MB - window)) mem=/dev/shm/guest-ram cid=$((RANDOM + 10000))
mkdir -p /tmp/d; cp /vm/module/out/*.ko /relay/pocketop-relay "/a/work/${DRV:-drv}/pocketop_drv_video.so" /tmp/d/; cp /a/clips/* /tmp/d/; cp -R /vm/venus/out/mesa /tmp/d/mesa
cp /vm/video/test/init.sh /tmp/d/init; cp "$1" /tmp/d/steps.sh; cp /vm/video/test/{cr.py,hog.py,page.html} /vm/venus/out/tests/* /tmp/d/; chmod +x /tmp/d/init
mke2fs -q -t ext4 -d /tmp/d /tmp/pt.ext4 "${DISK_MB:-96}M"
export VK_DRIVER_FILES=/usr/share/vulkan/icd.d/lvp_icd.json
qemu-system-aarch64 -M virt,gic-version=3,memory-backend=ram -cpu max,pauth-impdef=on -accel tcg,thread=multi -smp 3 -m "$2M" -object memory-backend-file,id=ram,mem-path=$mem,size=$ram,share=on \
  -display none -monitor none -nodefaults -no-reboot -serial file:/out/console.log -device vhost-vsock-pci,disable-legacy=on,guest-cid=$cid -kernel /vm/kernel/out/Image \
  -drive "file=/a/$ROOT,format=raw,if=none,id=root,snapshot=on" -device virtio-blk-pci,drive=root -drive file=/tmp/pt.ext4,format=raw,if=none,id=pt,snapshot=on -device virtio-blk-pci,drive=pt \
  -append "console=ttyAMA0 loglevel=5 panic=-1 pocketop_window=$(printf '0x%x,0x%x' $((base + off)) $window) root=/dev/vda ro $3 init=/bin/sh -- -c \"mount /dev/vdb /pt && exec /pt/init\"" > /out/qemu.log 2>&1 &
q=$!
until [ "$(stat -c %s $mem 2>/dev/null)" = $ram ]; do kill -0 $q; sleep 0.1; done
PV_SHARE=avf-video PV_OUTSIDE_MB=${OUTSIDE_MB:-1024} /vm/venus/out/linux/venus-host $mem $off $window $cid ${SCREEN:-} ${SCREEN:+/out} > /out/host.log 2>&1 & h=$!
video() { /a/work/video-host $cid avf-video >> /out/video.log 2>&1 & v=$!; }; video
trap 'kill $q $h $v 2>/dev/null || true' EXIT
while kill -0 $q 2>/dev/null; do
  kill -0 $h 2>/dev/null || { echo "렌더러가 먼저 끝남"; break; }
  kill -0 $v 2>/dev/null || { echo "데몬이 먼저 끝남"; break; }
  # KILL_AFTER=<초>: 첫 해독이 열리고 그만큼 뒤에 데몬을 한 번 죽이고 2초 뒤에 다시 띄운다
  if [ -n "${KILL_AFTER:-}" ] && grep -aq "handshake ok" /out/video.log; then
    sleep "$KILL_AFTER"; kill -9 $v; echo "==== 데몬을 죽임 $(date +%T)" >> /out/video.log; sleep 2; video; echo "==== 다시 띄움" >> /out/video.log; KILL_AFTER=
  fi
  n=$(grep -ac '^SHOOT' /out/console.log || true); [ "$n" -le "${shot:-0}" ] || { shot=$n; kill -USR2 $h; }
  sleep 0.5
done
grep -a '^PT|' /out/console.log | tr -d '\r' || true
for n in $(grep -ao "^PNG-BEGIN [^ ]*" /out/console.log | tr -d "\r" | cut -d" " -f2); do sed -n "/^PNG-BEGIN $n\r*\$/,/^PNG-END/{//!p}" /out/console.log | tr -d "\r" | base64 -d > "/out/$n"; done
wait $h || echo "렌더러 끝 값 $?"
grep -a '^STATS' /out/host.log | tail -1
tail -4 /out/video.log
