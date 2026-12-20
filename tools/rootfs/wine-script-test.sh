#!/bin/bash
# 앱의 Wine 시험 (데스크탑의 일부, #141): 버리는 우분투 26.04 컨테이너에서 진짜 dpkg·apt 로 pocketop-wine-install·remove 와 deb 줄이기를 돌려 본다 (같은 폴더의 wine_test.py, 1분쯤).
# 컨테이너는 사용자 네임스페이스 + chroot 다 (sudo·Docker 없이, tools/guest-bin/cross-run.sh). 게스트처럼 계정이 root 하나뿐이다.
# 사용자 네임스페이스를 막아 둔 기계에서는 docker 로 돈다. 아키텍처는 이 기계의 것이다 (aarch64 면 게스트와 같은 arm64, CI 의 x64 runner 면 amd64).
# 처음 한 번은 우분투 base 를 받아 python3 을 깐다 (~/.cache/pocketop-wine-test/<이 파일의 해시>/, 150 MB, 1분쯤). 시험 자체는 네트워크를 쓰지 않는다.
# usage: tools/rootfs/wine-script-test.sh [unittest 인자…]   예: tools/rootfs/wine-script-test.sh -k Switch
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); repo=$(cd "$here/../.." && pwd)
# PATH 는 앱이 게스트의 명령에 주는 것과 같다 (LinuxRuntime.PATH). 정하지 않으면 docker 와 cross-run.sh 가 저마다 다른 것을 준다: 뒤의 것에는 /usr/local/bin 이 없다
run=(env PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin PYTHONPATH=/repo/tools/rootfs PYTHONDONTWRITEBYTECODE=1 python3 -m unittest -v "$@" wine_test)
# named <명령…>: 돌리고, 실패하면 끝에 실패한 시험의 이름(FAIL·ERROR 줄)을 다시 적는다.
# 긴 출력의 끝만 보면(tail, CI 요약) 어느 시험인지 모를 때가 있었다
named() {
  local out rc; out=$(mktemp)
  set +e; "$@" 2>&1 | tee "$out"; rc=${PIPESTATUS[0]}; set -e
  if [ "$rc" != 0 ]; then
    echo "wine-script-test.sh: 실패 (끝 코드 $rc). 실패한 시험:" >&2
    grep -E '^(FAIL|ERROR): ' "$out" | sed 's/^/  /' >&2 || echo "  (unittest 가 시험 이름을 남기기 전에 끝났다: 위 출력의 끝을 본다)" >&2
  fi
  rm -f "$out"; return "$rc"
}
if ! unshare --user --map-root-user true 2> /dev/null; then
  command -v docker > /dev/null || { echo "wine-script-test.sh: 사용자 네임스페이스도 docker 도 쓸 수 없음" >&2; exit 1; }
  # shellcheck disable=SC2016  # 컨테이너 안의 셸에서 풀린다
  rc=0; named docker run --rm -v "$repo:/repo:ro" ubuntu:26.04 bash -c '
    export DEBIAN_FRONTEND=noninteractive
    { apt-get update && apt-get install -y --no-install-recommends python3; } > /tmp/setup.log 2>&1 || { tail -20 /tmp/setup.log; exit 1; }
    cp /repo/guest/rootfs/etc/apt/apt.conf.d/50pocketop /etc/apt/apt.conf.d/
    exec "$@"' _ "${run[@]}" || rc=$?
  exit $rc
fi
# 우분투 base 의 고정값은 tools/guest-bin/cross-setup.sh 와 같다
case $(uname -m) in
  x86_64) arch=amd64 sha=a496a960472ce474a59590b8987d3a1135d3cbef1991f3b1abe8cacfea8bf85a ;;
  aarch64) arch=arm64 sha=5a1906794ced63a71a8119c3f211ef5f0bbe0a243001b4bbd41fdf80c5b219fd ;;
  *) echo "wine-script-test.sh: 모르는 아키텍처 $(uname -m)" >&2; exit 1 ;;
esac
base=${POCKETOP_WINE_TEST_CACHE:-$HOME/.cache/pocketop-wine-test}
env=$base/$(sha256sum "$0" | cut -c1-12)
mkdir -p "$base"
exec 9> "$base/lock"; flock 9   # runner 둘이 동시에 처음 부를 때
if [ ! -e "$env/ok" ]; then
  echo "wine-script-test.sh: 시험용 우분투를 만든다 → $env (처음 한 번, 1분쯤)" >&2
  rm -rf "$env"
  find "$base" -mindepth 2 -maxdepth 2 -name ok -mtime +14 -printf '%h\0' | xargs -0r rm -rf   # 2주 동안 안 쓴 옛것
  mkdir -p "$env/root"
  f=ubuntu-base-26.04.1-base-$arch.tar.gz
  curl -fsSL --retry 3 -o "$env/$f" "https://cdimage.ubuntu.com/ubuntu-base/releases/26.04/release/$f"
  echo "$sha  $env/$f" | sha256sum -c --quiet - >&2
  tar -xzf "$env/$f" -C "$env/root" --no-same-owner --exclude='dev/*'; rm "$env/$f"
  mkdir -p "$env/root/repo"
  "$here/../guest-bin/cross-run.sh" "$env/root" - bash -c '
    export DEBIAN_FRONTEND=noninteractive
    { apt-get -o APT::Sandbox::User=root update && apt-get -o APT::Sandbox::User=root install -y --no-install-recommends python3 && apt-get clean
    } > /setup.log 2>&1 || { tail -20 /setup.log >&2; exit 1; }'
  touch "$env/ok"
fi
touch "$env/ok"
flock -u 9
work=$(mktemp -d "${TMPDIR:-/tmp}/pocketop-wine-test.XXXXXX"); trap 'rm -rf "$work"' EXIT
cp -a "$env/root" "$work/root"
# 게스트와 같은 apt 기본값 (폰은 앱이 이것을 둔다): 받기·풀기를 _apt 사용자로 넘기지 않는다. 네임스페이스에 uid 가 하나뿐이라
# 넘기면 apt 가 setgroups·seteuid 에서 100 으로 끝난다 (CI 의 빌드 기계, 12-20). 시험 쪽 환경만 맞추는 것이고 스크립트는 그대로다
cp "$repo/guest/rootfs/etc/apt/apt.conf.d/50pocketop" "$work/root/etc/apt/apt.conf.d/"
rc=0; named "$here/../guest-bin/cross-run.sh" "$work/root" "$repo" "${run[@]}" || rc=$?
exit $rc
