#!/bin/bash
# cross-setup.sh 의 arm64 가상 머신(qemu-system, 진짜 arm64 커널, 흉내 낸 CPU)에서 시험 하나를 돌린다. 망은 없다.
# in.tar 를 둘째 디스크로 붙이면 가상 머신의 /pocketop/init 이 /tmp/w 에 풀어 그 안의 vm-run.sh 를 보통 사용자(uid 1000)로 돌린다.
# HOME 과 /tmp 는 tmpfs (메모리의 반. 메모리는 POCKETOP_VM_MEM 메가바이트, 기본 2048). 가상 머신의 디스크는 우분투 26.04 arm64 + gcc 이고, 쓴 것은 버린다 (여럿이 동시에 떠도 된다).
# 끝 줄 'POCKETOP-VM-EXIT 0' 이 있어야 통과다: 없으면(커널이 멈춤·죽음) 실패로 친다.
# usage: tools/guest-bin/vm.sh <cross-setup.sh 의 환경> <in.tar>   (x86_64, test.sh·tools/rootfs/glibc-apt-test.sh 가 부른다)
set -euo pipefail
# -k: cross-run.sh 의 unshare --fork 는 TERM 을 무시한다. KILL 이어야 끝나고, 안의 것도 함께 끝난다 (--kill-child). 한도는 바쁜 빌드 PC 에서도 다 도는 만큼
here=$(cd "$(dirname "$0")" && pwd)
env=$1 tar=$(realpath "$2")
truncate -s %1M "$tar"   # 디스크로 붙이려면 512 바이트의 배수
out=$(mktemp); trap 'rm -f "$out"' EXIT
timeout -k 10 2400 "$here/cross-run.sh" "$env/root" "$(dirname "$tar")" qemu-system-aarch64 -M virt -cpu cortex-a76 -accel tcg,thread=multi -smp 4 -m "${POCKETOP_VM_MEM:-2048}" \
  -nographic -no-reboot -nic none -kernel /vm/Image -append "console=ttyAMA0 root=/dev/vda rw init=/pocketop/init quiet panic=-1" \
  -drive file=/vm/disk.img,if=none,id=a,format=raw,snapshot=on -device virtio-blk-pci,drive=a \
  -drive "file=/repo/${tar##*/},if=none,id=b,format=raw,readonly=on" -device virtio-blk-pci,drive=b \
  < /dev/null | stdbuf -oL tr -d '\r' | tee "$out" || { echo "vm.sh: 가상 머신이 끝나지 않았거나 뜨지 못함" >&2; exit 1; }
grep -qx 'POCKETOP-VM-EXIT 0' "$out" || { echo "vm.sh: 실패" >&2; exit 1; }
