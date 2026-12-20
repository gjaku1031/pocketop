#!/bin/bash
# usage: tools/ci/user-sshd.sh — 이 기계에 sshd 가 없을 때, 깔지 않고(root·sudo 없이) 쓸 수 있는 sshd 를 차려 그 폴더를 표준 출력에 낸다.
# build.yml 의 "원격 통로 시험" 이 PATH 앞에 붙여 tools/rootfs/pocketop-remote-test.py 의 끝-끝 시험을 돌린다 (시험은 이 사용자로 높은 포트에 띄운다).
# 이 기계 apt 의 openssh-server(와 없는 libwrap0) deb 를 받아(apt-get download, 받기만) 풀고, 라이브러리 길을 넣은 감싸개 sshd 를 둔다.
# 판마다 ~/.cache/pocketop-sshd/<판>/ 에 한 번만 받는다. 받지 못하거나 라이브러리가 모자라면 1 (부르는 쪽은 시험을 건너뛰게 둔다).
set -euo pipefail
if ! command -v apt-get > /dev/null || ! command -v dpkg-deb > /dev/null; then echo "user-sshd.sh: apt-get·dpkg-deb 가 없음" >&2; exit 1; fi
ver=$(apt-cache policy openssh-server 2> /dev/null | sed -n 's/^ *Candidate: *//p')
if [ -z "$ver" ] || [ "$ver" = '(none)' ]; then echo "user-sshd.sh: apt 에 openssh-server 가 없음" >&2; exit 1; fi
dir=${POCKETOP_SSHD_CACHE:-$HOME/.cache/pocketop-sshd}/${ver//[^A-Za-z0-9.+~-]/_}
mkdir -p "$dir"
exec 9> "$dir/lock"; flock 9   # runner 둘이 동시에 처음 부를 때
if [ ! -x "$dir/bin/sshd" ]; then
  work=$(mktemp -d "$dir/work.XXXXXX"); trap 'rm -rf "$work"' EXIT
  (cd "$work" && apt-get download -q openssh-server > /dev/null)
  dpkg-deb -x "$work"/openssh-server_*.deb "$dir/root"
  lib=$dir/root/usr/lib/$(dpkg-architecture -qDEB_HOST_MULTIARCH 2> /dev/null || gcc -print-multiarch)
  # 우분투 24.04 의 sshd 는 libwrap.so.0 을 링크하는데 그 패키지는 openssh-server 와 함께가 아니면 깔려 있지 않다
  if LD_LIBRARY_PATH=$lib ldd "$dir/root/usr/sbin/sshd" | grep -q 'libwrap.so.0 => not found'; then
    (cd "$work" && apt-get download -q libwrap0 > /dev/null)
    dpkg-deb -x "$work"/libwrap0_*.deb "$dir/root"
  fi
  if missing=$(LD_LIBRARY_PATH=$lib ldd "$dir/root/usr/sbin/sshd" | grep 'not found'); then
    echo "user-sshd.sh: sshd 의 라이브러리가 모자람: $missing" >&2; exit 1
  fi
  mkdir -p "$dir/bin"
  # sshd 는 절대 경로로 띄워야 다시 실행(re-exec)한다
  printf '#!/bin/sh\nLD_LIBRARY_PATH=%s exec %s "$@"\n' "$lib" "$dir/root/usr/sbin/sshd" > "$dir/bin/sshd.new"
  chmod +x "$dir/bin/sshd.new"; mv "$dir/bin/sshd.new" "$dir/bin/sshd"
fi
"$dir/bin/sshd" -V 2>&1 | head -1 >&2 || true
echo "$dir/bin"
