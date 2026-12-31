#!/bin/bash
# build.sh 가 만든 훅(guest/build/rootfs)의 동작 시험: tools/hook-build/test 의 rawsys(F-37)·readlink(#386)·camera(#420)·pidfd(#59)·ghostty-pool·qt-vfork·qt-focus·gettext·long-sock·gosys-sock·gosys-far(Go 프로그램에 코드를 넣는 자리)·getcwd·sysusers·openat2(guest-tar)·ifaddrs(F-174)·uevent(F-186)·webrtc(F-187)·names(이름 찾기 소켓)·signal-locks(U-27)·exec-signal(U-29)·stale-links(U-28)·phone-files(폰 폴더 가리기)와
# 터미널이 죽은 자리를 남기는 것(guest/libpocketopgpu/crash.c)의 crash, 영상 해독의 렌더 노드 답(ADR-0085)의 drm-node.
# aarch64 리눅스면 그대로(20초쯤), x86_64 면 cross-setup.sh 의 arm64 가상 머신(vm.sh: qemu-system, 진짜 arm64 커널)에서 돌린다 (흉내 낸 CPU 라 5~10분, 빌드 PC 가 바쁘면 더).
# usage: tools/guest-bin/test.sh   시험 하나라도 실패하면 1
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); repo=$(cd "$here/../.." && pwd)
hook=guest/build/rootfs/usr/lib/libddnatv-hook.so
[ -f "$repo/$hook" ] || { echo "test.sh: $hook 이 없음 — tools/guest-bin/build.sh 먼저" >&2; exit 1; }
# 시험 하나의 한도(초): 멎으면 어디서 섰는지 남기고 다음 시험으로 간다. 이 기계에서 바로 돌면 모두 합쳐 1분쯤이고, 흉내 낸 CPU 에서는 rawsys 하나가 5분을 넘기도 한다
if [ "$(uname -m)" = aarch64 ]; then limit=180; else limit=900; fi
run="rc=0; for t in rawsys readlink camera pidfd ghostty-pool qt-vfork qt-focus gettext long-sock gosys-sock gosys-far getcwd sysusers openat2 ifaddrs uevent webrtc names signal-locks exec-signal stale-links phone-files crash drm-node; do echo \"== \$t\"; bash tools/hook-build/test/limited.sh $limit bash tools/hook-build/test/\$t-test.sh $hook || rc=1; done; exit \$rc"
if [ "$(uname -m)" = aarch64 ]; then cd "$repo"; exec bash -c "$run"; fi

env=$("$here/cross-setup.sh")
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
printf '%s\n' "$run" > "$work/vm-run.sh"
tar -cf "$work/in.tar" -C "$work" vm-run.sh -C "$repo" tools/hook-build guest/libpocketopgpu "$hook"
"$here/vm.sh" "$env" "$work/in.tar"
