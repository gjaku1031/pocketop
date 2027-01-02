#!/bin/bash
# 가상 머신의 영상 해독을 QEMU 에서 처음부터 끝까지 돌린다: 게스트의 프로그램 → VA 드라이버 → 진짜 relay → vsock → 진짜 데몬(MediaCodec 만 흉내)
# → 렌더러(venus-host)가 빌려준 창 밖의 자원 → 게스트의 GPU.
#   vm/video/test-qemu.sh                   decode encode gpu crowd alone (15분쯤)
#   vm/video/test-qemu.sh decode chrome     고른 단계만
#     decode  다섯 편(네 코덱과 방송 꼴의 AV1)을 VA 로만 풀어 CPU 로 푼 것과 장마다 견준다. 안드로이드가 AV1 에 바라는 꼴도 본다
#     gpu     같은 그림을 게스트의 GPU 로 읽는다
#     crowd   창 밖의 메모리를 다른 프로그램이 다 쥐어도 해독이 CPU 로 가고 화면이 그려진다
#     alone   데몬이 없을 때: 프로그램이 곧바로 CPU 로 풀고 화면은 그려진다. 짝이 안 맞는 판도 아래의 자리로 바꿔 같은 것을 본다
#     chrome  실행 옵션 없는 Chrome 이 네 코덱을 어느 해독기로 푸는지 (30분쯤. CI 는 돌지 않는다)
#             칩이 도중에 포기한 뒤: LAVC_STOP=60 WAYS=hw VIDEOS=vp9.webm,vp9.webm,hevc.mp4,hevc.mp4. 둘째 VP9 는 Chrome 의 CPU 로, HEVC 는 둘 다 우리에게 온다
#     encode  만드는 쪽: ffmpeg 이 VA 로 만든 H.264 의 그림과 비트레이트
#             회의에 보내는 영상: VIDEOS=rtc:h264:1280x720:30:1500 ENCODE=1 CHROME_ARGS=--enable-features=AcceleratedVideoEncoder,--allow-loopback-in-peer-connection (WAYS=hw 와 함께 chrome 단계로).
#             칩이 안 될 때는 LAVC_ENC=none, LAVC_ENC_STOP=12, LAVC_ENC_HANG=12 를 더한다: Chrome 이 제 CPU 로 잇는다
#     plane   게스트의 GPU 가 면마다 제자리를 읽는지 (폰에서도 도는 것)
# 먼저: vm/kit.sh build, vm/video/build.sh host. 필요한 것: docker, /dev/vhost-vsock, /dev/udmabuf.
# 기록: vm/build/test-video/<단계>-{console,host,video,qemu}.log, chrome 의 화면은 *.png
# 짝을 바꿔 보는 자리 (폴더나 파일): MODULE=pocketop_gpu.ko, RENDERER=venus-host 가 있는 폴더, DRIVER=pocketop_drv_video.so, DAEMON=video-host(none 이면 없음)
# 그 밖: WAYS=hw,cpu VIDEOS=vp9.webm,multi:… SECS=20 (test/cr.py), KILL_AFTER=<초> 뒤에 데몬을 죽였다 다시 띄움, GUEST_MB, WINDOW_MB, OUTSIDE_MB, LAVC_* (test/lavc-mediandk.c)
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/../common.sh"
here=$vm/video work=$vm/build/test-video clips=$vm/build/video-clips
MB=$((1024 * 1024))

if [ -z "${POCKETOP_IN_DOCKER:-}" ]; then
    for f in /dev/vhost-vsock /dev/udmabuf; do [ -c $f ] || die "$f 가 없다"; done
    [ -x "$here/out/host/video-host" ] || "$here/build.sh" host
    guest_disk video-guest 2200M
    case " $* " in *" chrome "*) guest_disk chrome 3600M ;; esac
    if [ "$(cat "$clips/.id" 2> /dev/null)" != "$(sha256sum < "$here/test/clips.sh")" ]; then
        rm -rf "$clips"; mkdir -p "$clips"
        docker run --rm --init --user "$(id -u):$(id -g)" --volume "$here/test:/t:ro" --volume "$clips:/out" "$(image video-guest)" nice -n 10 bash /t/clips.sh
        sha256sum < "$here/test/clips.sh" > "$clips/.id"
    fi
    swap=(); for v in MODULE RENDERER DRIVER DAEMON; do
        [ -n "${!v:-}" ] || continue
        if [ "${!v}" = none ]; then swap+=(--env "$v=none"); else swap+=(--volume "$(realpath "${!v}"):/swap/$v:ro" --env "$v=/swap/$v"); fi
    done
    in_docker video --security-opt seccomp=unconfined --security-opt apparmor=unconfined --shm-size 4g \
        --device /dev/vhost-vsock --group-add "$(stat -c %g /dev/vhost-vsock)" --device /dev/udmabuf --group-add "$(stat -c %g /dev/udmabuf)" \
        "${swap[@]}" --env KILL_AFTER --env GUEST_MB --env WINDOW_MB --env OUTSIDE_MB --env WAYS --env VIDEOS --env SECS --env SCREEN \
        --env LAVC_ENC --env LAVC_ENC_STOP --env LAVC_ENC_HANG --env ENCODE --env CHROME_ARGS --env LAVC_LAYOUT --env LAVC_MAX --env LAVC_STOP --env LAVC_DUMP --env LAVC_LAX -- video/test-qemu.sh "$@"
    exit
fi

[ $# -gt 0 ] || set -- decode encode gpu crowd alone
export VK_DRIVER_FILES=/usr/share/vulkan/icd.d/lvp_icd.json
mem=/dev/shm/guest-ram bad=0 qemu='' renderer='' daemon=''
# shellcheck disable=SC2086
trap 'kill $qemu $renderer $daemon 2> /dev/null || true' EXIT
mkdir -p "$work"

video() { PV_ENCODE=1 LAVC_OUT=$work "${DAEMON:-$here/out/host/video-host}" "$cid" pocketop-video-test >> "$log-video.log" 2>&1 & daemon=$!; }

# 단계 하나에 가상 머신 하나
stage() {
    local name=$1 mb=${GUEST_MB:-1024} root=video-guest screen=${SCREEN:-check:800x600@60:4:10} DAEMON=${DAEMON:-} off base=$((0x40000000)) ram window d p shot=0 n
    case $name in chrome) mb=${GUEST_MB:-2048} root=chrome screen= ;; alone) [ -n "$DAEMON$MODULE$RENDERER$DRIVER" ] || DAEMON=none ;; esac
    ram=$((mb * MB)) window=$((${WINDOW_MB:-256} * MB)) off=$((mb * MB - 2 * MB - ${WINDOW_MB:-256} * MB)) cid=$((RANDOM + 10000)) log=$work/$name
    rm -f "$log"-*.log "$mem"
    d=$(mktemp -d)
    cp "$vm"/module/out/*.ko "$vm/relay/out/arm64/pocketop-relay" "$vm/session/video/payload/bin/pocketop-video" "$clips"/* "$here"/test/{cr.py,hog.py,page.html,rtc.js} "$vm"/venus/out/tests/* "$d/"
    [ -z "$MODULE" ] || cp "$MODULE" "$d/pocketop_gpu.ko"
    [ "$DRIVER" = none ] || gzip -1n < "${DRIVER:-$here/out/guest/pocketop_drv_video.so}" > "$d/pocketop_drv_video.so.gz"
    cp -R "$vm/venus/out/mesa" "$d/mesa"
    install -m 755 "$here/test/guest-init.sh" "$d/init"; cp "$here/test/$name.sh" "$d/steps.sh"
    rm -f "$work/pt.ext4"; mke2fs -q -t ext4 -d "$d" "$work/pt.ext4" $(($(du -sm "$d" | cut -f1) * 5 / 4 + 16))M; rm -rf "$d"
    qemu-system-aarch64 -M virt,gic-version=3,memory-backend=ram -cpu max,pauth-impdef=on -accel tcg,thread=multi -smp 3 -m "${mb}M" \
        -object memory-backend-file,id=ram,mem-path=$mem,size=$ram,share=on -display none -monitor none -nodefaults -no-reboot -serial "file:$log-console.log" \
        -device vhost-vsock-pci,disable-legacy=on,guest-cid=$cid -kernel "$vm/kernel/out/Image" \
        -drive "file=$vm/build/$root.ext4,format=raw,if=none,id=root,snapshot=on" -device virtio-blk-pci,drive=root \
        -drive "file=$work/pt.ext4,format=raw,if=none,id=pt,snapshot=on" -device virtio-blk-pci,drive=pt \
        -append "console=ttyAMA0 loglevel=5 panic=-1 pocketop_window=$(printf '0x%x,0x%x' $((base + off)) $window) root=/dev/vda ro \
pt.ways=${WAYS:-} pt.videos=${VIDEOS:-} pt.secs=${SECS:-} pt.encode=${ENCODE:-} pt.args=${CHROME_ARGS:-} init=/bin/sh -- -c \"mount /dev/vdb /pt && exec /pt/init\"" > "$log-qemu.log" 2>&1 &
    qemu=$!
    until [ "$(stat -c %s $mem 2> /dev/null)" = $ram ]; do kill -0 $qemu; sleep 0.1; done
    # shellcheck disable=SC2086
    PV_SHARE=pocketop-video-test PV_OUTSIDE_MB=${OUTSIDE_MB:-1024} "${RENDERER:-$vm/venus/out/linux}/venus-host" $mem $off $window $cid $screen ${screen:+"$work"} > "$log-host.log" 2>&1 &
    renderer=$!
    daemon=''; [ "$DAEMON" = none ] || video
    while kill -0 $qemu 2> /dev/null; do
        for p in $renderer $daemon; do
            ! kill -0 "$p" 2> /dev/null || continue
            # 게스트가 마치고 전원을 내리면 렌더러가 QEMU 보다 조금 먼저 끝난다. 어떻게 끝났는지는 아래의 wait 가 본다
            [ "$p" != "$renderer" ] || ! grep -aqs '^PT|done' "$log-console.log" || continue
            echo "PT|$name|FAIL|렌더러나 데몬이 먼저 끝남"; bad=1; kill $qemu; break
        done
        if [ -n "${KILL_AFTER:-}" ] && grep -aqs "handshake ok" "$log-video.log"; then
            sleep "$KILL_AFTER"; kill -9 $daemon; echo "==== 데몬을 죽임 $(date +%T)" >> "$log-video.log"; sleep 2; video; echo "==== 다시 띄움" >> "$log-video.log"; KILL_AFTER=
        fi
        n=$(grep -ac '^SHOOT' "$log-console.log" || true); [ "$n" -le "$shot" ] || { shot=$n; kill -USR2 $renderer; }
        sleep 0.5
    done
    grep -a '^PT|' "$log-console.log" | tr -d '\r' | sed "s/^PT|/PT|$name-/" || true
    ! grep -aq '^PT|[^|]*|FAIL|' "$log-console.log" || bad=1
    grep -aq '^PT|done' "$log-console.log" || { echo "PT|$name|FAIL|끝까지 가지 못함"; bad=1; }
    for n in $(grep -ao '^PNG-BEGIN [^ ]*' "$log-console.log" | tr -d '\r' | cut -d' ' -f2); do
        sed -n "/^PNG-BEGIN $n\r*\$/,/^PNG-END/{//!p}" "$log-console.log" | tr -d '\r' | base64 -d > "$work/$n"
    done
    n=0; wait $renderer || n=$?
    if [ $n = 0 ] && ! grep -aq '놓지 못함' "$log-host.log"; then echo "PT|$name-host|PASS|렌더러가 자원을 모두 놓고 끝남"
    else echo "PT|$name-host|FAIL|렌더러가 $n 로 끝남 또는 남은 자원"; bad=1; fi
    [ -z "$daemon" ] || { kill $daemon 2> /dev/null || true; wait $daemon 2> /dev/null || true; }
    [ "$name" != decode ] || { av1_units; "$here/out/host/maps" || bad=1; }
}

# 안드로이드의 해독기가 AV1 에 바라는 것: 입력 하나에 보이는 장이 꼭 하나 (F-208). 흉내가 해독기를 닫을 때 센 것을 본다
av1_units() {
    local line seen=0 wrong=0
    while read -r line; do
        seen=$((seen + 1)); case $line in *"그림 없는 입력 0, 둘 넘는 입력 0") ;; *) wrong=$((wrong + 1)) ;; esac
    done < <(grep -a '^lavc: av1 입력' "$log-video.log" || true)
    if [ $seen -ge 2 ] && [ $wrong = 0 ]; then echo "PT|decode-av1-units|PASS|AV1 $seen 편의 입력마다 그림이 하나씩"
    else echo "PT|decode-av1-units|FAIL|AV1 $seen 편 가운데 $wrong 편이 어김: $(grep -a '^lavc: av1 입력' "$log-video.log" | tail -2 | tr '\n' ' ')"; bad=1; fi
}

MODULE=${MODULE:-} RENDERER=${RENDERER:-} DRIVER=${DRIVER:-}
for s in "$@"; do [ -f "$here/test/$s.sh" ] || die "그런 단계가 없다: $s"; done
for s in "$@"; do stage "$s"; done
exit $bad
