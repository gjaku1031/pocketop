#!/bin/bash
# cross-setup.sh 가 만든 우분투 안에서 명령을 돌린다: 사용자 네임스페이스 + chroot (sudo 불필요, 파일 주인은 부른 사용자 그대로).
# usage: cross-run.sh <환경>/root <저장소 폴더 | -> <명령…>   저장소는 안에서 /repo 로 보인다 (-: 없이). /tmp 는 부를 때마다 새것이라 여럿이 동시에 돌려도 된다
set -euo pipefail
root=$1 repo=$2; shift 2
# shellcheck disable=SC2016  # 네임스페이스 안의 셸에서 풀린다
exec unshare --user --map-root-user --mount --pid --fork --kill-child bash -c '
  set -e; root=$1 repo=$2; shift 2
  mount --rbind /dev "$root/dev"; mount -t proc proc "$root/proc"; mount -t tmpfs tmpfs "$root/tmp"
  touch "$root/etc/resolv.conf"; mount --bind "$(realpath /etc/resolv.conf)" "$root/etc/resolv.conf"
  [ "$repo" = - ] || { mount --bind "$repo" "$root/repo"; cd /; }
  exec env -i PATH=/usr/sbin:/usr/bin:/sbin:/bin HOME=/root LANG=C.UTF-8 chroot "$root" "$@"
' _ "$root" "$repo" "$@"
