#!/bin/bash
# 카메라 데몬의 시험: 우리 커널과 v4l2loopback 이 든 QEMU 에서, 앱과 카메라를 쓰는 프로그램 노릇을 한다. 폰도 진짜 카메라도 필요 없다. 5분쯤.
# usage: vm/session/camera/test/run.sh [시험 이름…]     이름은 test.py 의 test_ 뒤
# 먼저: vm/kernel/build.sh, vm/module/build.sh. 필요한 것: docker. 기록: vm/build/test-camera/console
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/../../../common.sh"
here=$vm/session/camera work=$vm/build/test-camera
if [ -z "${POCKETOP_IN_DOCKER:-}" ]; then
    [ -f "$vm/kernel/out/Image" ] && [ -f "$vm/module/out/v4l2loopback.ko" ] || die "커널과 모듈이 없다"
    name=pocketop-camera-test:$(sha256sum "$here/test/Dockerfile" | cut -c1-12)
    docker image inspect "$name" > /dev/null 2>&1 || docker build -q -t "$name" - < "$here/test/Dockerfile"
    mkdir -p "$work"
    if [ "$(cat "$work/root.id" 2> /dev/null)" != "$name" ]; then
        c=$(docker create "$name")
        docker export "$c" > "$work/root.tar"; docker rm "$c" > /dev/null
        echo "$name" > "$work/root.id"; rm -f "$work/root.ext4"
    fi
    in_docker build -- session/camera/test/run.sh "$@"
    exit
fi
if [ ! -f "$work/root.ext4" ]; then
    mkdir /tmp/root; tar -C /tmp/root --exclude='dev/*' -xf "$work/root.tar"; rm "$work/root.tar"
    mke2fs -q -t ext4 -d /tmp/root "$work/root.part" 400M && mv "$work/root.part" "$work/root.ext4"
fi
mkdir -p /tmp/pt/{bin,modules}
cp "$here"/payload/bin/* /tmp/pt/bin/; cp "$vm/module/out/v4l2loopback.ko" /tmp/pt/modules/
cp "$here"/units/pocketop-camera.service "$here"/test/{test.py,init} /tmp/pt/
rm -f "$work/pt.ext4"; mke2fs -q -t ext4 -d /tmp/pt "$work/pt.ext4" 8M
: > "$work/console"
timeout "${LIMIT:-1200}" qemu-system-aarch64 -M virt,gic-version=3 -cpu max,pauth-impdef=on -accel tcg,thread=multi -smp 3 -m 768M \
    -display none -monitor none -nodefaults -no-reboot -serial "file:$work/console" -kernel "$vm/kernel/out/Image" \
    -drive "file=$work/root.ext4,format=raw,if=none,id=root,snapshot=on" -device virtio-blk-pci,drive=root \
    -drive "file=$work/pt.ext4,format=raw,if=none,id=pt,snapshot=on" -device virtio-blk-pci,drive=pt \
    -append "console=ttyAMA0 loglevel=4 panic=-1 root=/dev/vda ro pt.tests=$(IFS=,; echo "$*") init=/bin/sh -- -c \"mount /dev/vdb /pt && exec /pt/init\"" || true
sed '1,/insmod\|^test_\|^.*init as init process/{/^\[/d}' "$work/console" | tr -d '\r'
grep -aq '^PT|done|0' "$work/console" || die "실패 또는 끝까지 가지 못함"
