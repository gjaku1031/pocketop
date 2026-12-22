#!/bin/bash
# KWin 이 직접 넘긴 화면 버퍼를 돌려주는지 (F-181, ADR-0084). 폰과 GPU 없이, 버리는 가상 머신에서 진짜 KWin 둘을 겹쳐 띄워 본다.
# 폰과 같은 것: 데스크탑 팩의 KWin, 중첩 Wayland 백엔드, dma-buf 를 그대로 넘기는 길, 숨었다 나타나는 커서.
# 다른 것: 바깥은 Pocketop 컴포지터가 아니라 KWin 이고, GPU 는 가짜(vgem)라 그리기는 CPU 가 한다.
#   고치기 전(팩의 libkwin6): 얼마 안 가 버퍼 세 장이 모두 돌아오지 않아 프로그램이 멈춘다 (이것이 안 보이면 시험이 헛돈 것이라 실패)
#   고친 뒤(인자의 deb): 끝까지 돈다
# usage: tools/kwin-build/leak-test.sh <고친 libkwin6 deb>    (arm64 리눅스와 docker. 처음에 이미지 5분, 그 뒤 KWin 하나에 3~5분. SHOW=1 이면 KWin 의 글도)
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
fixed=$(realpath "${1:?고친 libkwin6 deb}")
[ "$(uname -m)" = aarch64 ] || { echo "arm64 리눅스에서만 돈다" >&2; exit 1; }
image=pocketop-kwin-leak:$(cat "$here/leak-vm.Dockerfile" "$here/leak-init.sh" | sha256sum | cut -c1-12)
docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" -f "$here/leak-vm.Dockerfile" "$here"

t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
mkdir -p "$t/in/lib-fixed"
dpkg-deb --fsys-tarfile "$fixed" | tar -x -C "$t/in/lib-fixed" --strip-components=4 --wildcards './usr/lib/*/libkwin.so*'
cp "$here/leak-client.c" "$here/../rootfs/plasma-container/press.py" "$t/in/"
mkdir "$t/in/lib-before"   # 빈 폴더: 이미지에 깔린 팩의 것을 쓴다
tar -cf "$t/in.tar" -C "$t/in" .; truncate -s %1M "$t/in.tar"
docker run --rm --cpus 2 -v "$t/in.tar:/in.tar:ro" "$image" nice -n 10 timeout 1500 \
  qemu-system-aarch64 -M virt -cpu cortex-a76 -accel tcg,thread=multi -smp 2 -m 3072 -nographic -no-reboot -nic none \
  -kernel /Image -append "console=ttyAMA0 root=/dev/vda rw init=/leak-init.sh quiet panic=-1 SHOW=${SHOW:-}" \
  -drive file=/disk.img,if=none,id=a,format=raw,snapshot=on -device virtio-blk-pci,drive=a \
  -drive file=/in.tar,if=none,id=b,format=raw,readonly=on -device virtio-blk-pci,drive=b < /dev/null | tr -d '\r' > "$t/log" || true
[ -z "${SHOW:-}" ] || cat "$t/log"

fail=0
line() { grep "^$1 " "$t/log" || true; }
is() { if [[ $(line "$2") =~ $3 ]]; then echo "ok   $1"; else echo "FAIL $1"; fail=1; fi; line "$2"; }
is "고치기 전: 버퍼가 다 없어져 멈춘다" before 'leaked=2 stuck=yes direct=[1-9]'
is "고친 뒤: 끝까지 돌고 버퍼가 다 돌아온다. 직접 넘기기도 그대로 쓴다" fixed 'committed=60 leaked=0 stuck=no direct=[1-9]'
grep -q '^leak-vm=done' "$t/log" || { echo "FAIL 가상 머신이 끝까지 돌지 못함"; tail -30 "$t/log"; fail=1; }
exit $fail
