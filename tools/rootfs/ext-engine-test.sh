#!/bin/bash
# 확장 엔진 시험 (#33, #36, #35, #43): 버리는 우분투 26.04 컨테이너에서 진짜 apt·dpkg 로 깔고 올리고 지워 본다 (같은 폴더의 ext_engine_*test.py, 15분쯤). wine·kakaotalk 확장의 스크립트 시험(ext_wine_test.py)과 배경화면 확장의 돌리기 시험(ext_wallpaper_test.py)도 같이 돈다.
# 컨테이너는 사용자 네임스페이스 + chroot 다 (sudo·Docker 없이, tools/guest-bin/cross-run.sh). 게스트처럼 계정이 root 하나뿐이다.
# 사용자 네임스페이스를 막아 둔 기계에서는 docker 로 돈다. 아키텍처는 이 기계의 것이다 (aarch64 면 게스트와 같은 arm64, CI 의 x64 runner 면 amd64).
# 처음 한 번은 우분투 base 를 받아 python3 을 깐다 (~/.cache/pocketop-ext-test/<이 파일의 해시>/, 150 MB, 1분쯤). 시험 자체는 네트워크를 쓰지 않는다.
# usage: tools/rootfs/ext-engine-test.sh [unittest 인자…]   예: tools/rootfs/ext-engine-test.sh -k examples
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); repo=$(cd "$here/../.." && pwd)
# PATH 는 앱이 게스트의 명령에 주는 것과 같다 (LinuxRuntime.PATH). 정하지 않으면 docker 와 cross-run.sh 가 저마다 다른 것을 준다: 뒤의 것에는 /usr/local/bin 이 없다
run=(env PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin PYTHONPATH=/repo/tools/rootfs PYTHONDONTWRITEBYTECODE=1 python3 -m unittest -v "$@" ext_engine_test ext_engine_update_test ext_engine_fresh_test ext_engine_theme_test ext_wine_test ext_wallpaper_test)
if ! unshare --user --map-root-user true 2> /dev/null; then
  command -v docker > /dev/null || { echo "ext-engine-test.sh: 사용자 네임스페이스도 docker 도 쓸 수 없음" >&2; exit 1; }
  # shellcheck disable=SC2016  # 컨테이너 안의 셸에서 풀린다
  exec docker run --rm -v "$repo:/repo:ro" ubuntu:26.04 bash -c '
    export DEBIAN_FRONTEND=noninteractive
    { apt-get update && apt-get install -y --no-install-recommends python3; } > /tmp/setup.log 2>&1 || { tail -20 /tmp/setup.log; exit 1; }
    exec "$@"' _ "${run[@]}"
fi
# 우분투 base 의 고정값은 tools/guest-bin/cross-setup.sh 와 같다
case $(uname -m) in
  x86_64) arch=amd64 sha=a496a960472ce474a59590b8987d3a1135d3cbef1991f3b1abe8cacfea8bf85a ;;
  aarch64) arch=arm64 sha=5a1906794ced63a71a8119c3f211ef5f0bbe0a243001b4bbd41fdf80c5b219fd ;;
  *) echo "ext-engine-test.sh: 모르는 아키텍처 $(uname -m)" >&2; exit 1 ;;
esac
base=${POCKETOP_EXT_TEST_CACHE:-$HOME/.cache/pocketop-ext-test}
env=$base/$(sha256sum "$0" | cut -c1-12)
mkdir -p "$base"
exec 9> "$base/lock"; flock 9   # runner 둘이 동시에 처음 부를 때
if [ ! -e "$env/ok" ]; then
  echo "ext-engine-test.sh: 시험용 우분투를 만든다 → $env (처음 한 번, 1분쯤)" >&2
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
work=$(mktemp -d "${TMPDIR:-/tmp}/pocketop-ext-test.XXXXXX"); trap 'rm -rf "$work"' EXIT
cp -a "$env/root" "$work/root"
"$here/../guest-bin/cross-run.sh" "$work/root" "$repo" "${run[@]}"
