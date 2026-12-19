#!/bin/bash
# build.sh 가 만든 훅(guest/build/rootfs)의 동작 시험: tools/hook-build/test 의 rawtrap(#308)·readlink(#386)·camera(#420)·pidfd(#59)·ghostty-pool(pocketop#150)·qt-vfork(pocketop#122)·qt-focus(pocketop#147)·gettext(pocketop#121)·long-sock(pocketop#165, #166)·gosys-sock(pocketop#166)·getcwd(pocketop#168)·sysusers(pocketop#167)·openat2(guest-tar)·ifaddrs(F-174)·names(이름 찾기 소켓)와
# 터미널이 죽은 자리를 남기는 것(guest/libpocketopgpu/crash.c)의 crash(pocketop#150).
# aarch64 리눅스면 그대로(20초쯤), x86_64 면 cross-setup.sh 의 arm64 가상 머신(qemu-system, 진짜 arm64 커널)에서 돌린다 (흉내 낸 CPU 라 5~10분, 빌드 PC 가 바쁘면 더).
# usage: tools/guest-bin/test.sh   시험 하나라도 실패하면 1
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); repo=$(cd "$here/../.." && pwd)
hook=guest/build/rootfs/usr/lib/libddnatv-hook.so
[ -f "$repo/$hook" ] || { echo "test.sh: $hook 이 없음 — tools/guest-bin/build.sh 먼저" >&2; exit 1; }
run="rc=0; for t in rawtrap readlink camera pidfd ghostty-pool qt-vfork qt-focus gettext long-sock gosys-sock getcwd sysusers openat2 ifaddrs names crash; do echo \"== \$t\"; bash tools/hook-build/test/\$t-test.sh $hook || rc=1; done; exit \$rc"
if [ "$(uname -m)" = aarch64 ]; then cd "$repo"; exec bash -c "$run"; fi

env=$("$here/cross-setup.sh")
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
printf '%s\n' "$run" > "$work/vm-run.sh"
tar -cf "$work/in.tar" -C "$work" vm-run.sh -C "$repo" tools/hook-build guest/libpocketopgpu "$hook"
truncate -s %1M "$work/in.tar"   # 디스크로 붙이려면 512 바이트의 배수
# snapshot=on: 디스크에 쓴 것은 버린다 (동시에 여럿이 같은 디스크로 떠도 된다)
timeout 1200 "$here/cross-run.sh" "$env/root" "$work" qemu-system-aarch64 -M virt -cpu cortex-a76 -accel tcg,thread=multi -smp 4 -m 2048 \
  -nographic -no-reboot -nic none -kernel /vm/Image -append "console=ttyAMA0 root=/dev/vda rw init=/pocketop/init quiet panic=-1" \
  -drive file=/vm/disk.img,if=none,id=a,format=raw,snapshot=on -device virtio-blk-pci,drive=a \
  -drive file=/repo/in.tar,if=none,id=b,format=raw,readonly=on -device virtio-blk-pci,drive=b \
  < /dev/null | stdbuf -oL tr -d '\r' | tee "$work/out" || { echo "test.sh: 가상 머신이 끝나지 않았거나 뜨지 못함" >&2; exit 1; }
# 끝 줄이 없으면(커널이 멈춤·죽음) 통과로 치지 않는다
grep -qx 'POCKETOP-VM-EXIT 0' "$work/out" || { echo "test.sh: 실패" >&2; exit 1; }
