#!/bin/bash
# 게스트(glibc aarch64)용 바이너리를 빌드해 guest/build/rootfs/ 아래에 rootfs 경로 그대로 놓는다 (#230, ADR-0024).
# Gradle 의 guestAssets 가 guest/rootfs/** 와 함께 APK assets 로 묶고, 앱이 게스트에 넣는다 (guest/GuestFiles.java).
#   usr/lib/libddnatv-hook.so     게스트 훅: DroidDeck tools/nativeguest (Apache-2.0), 같은 폴더의 droiddeck-commit + tools/hook-build/patches
#   usr/local/lib/libpocketopgpu.so   KGSL 가짜 렌더 노드 보조: guest/libpocketopgpu (drm.c 는 DroidDeck, GPL-3.0)
# 우분투 26.04 의 gcc 로 만든다: aarch64 리눅스면 그 기계의 gcc, x86_64(CI 의 guest-bin job)면 cross-setup.sh 의 교차 gcc.
# 둘의 결과는 바이트까지 같다 (12-12 확인). 시험은 test.sh.
# usage: tools/guest-bin/build.sh [DroidDeck 저장소 폴더]   — 폴더를 안 주면 고정 commit 만 받아 온다 (git fetch --depth 1)
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); repo=$(cd "$here/../.." && pwd)
out=$repo/guest/build/rootfs
if [ "$(uname -m)" != aarch64 ] && [ -z "${CROSS_COMPILE:-}" ]; then
  [ $# -eq 0 ] || { echo "x86_64 에서는 DroidDeck 폴더를 줄 수 없다 (고정 commit 을 받는다)" >&2; exit 1; }
  env=$("$here/cross-setup.sh")
  exec "$here/cross-run.sh" "$env/root" "$repo" env CROSS_COMPILE=aarch64-linux-gnu- bash /repo/tools/guest-bin/build.sh
fi
cc=${CROSS_COMPILE:-}gcc

# 훅을 빌드할 DroidDeck commit. tools/hook-build/patches 는 이 commit 에 얹는 것이라 같이 올린다
commit=$(cat "$here/droiddeck-commit")
[[ $commit =~ ^[0-9a-f]{40}$ ]] || { echo "tools/guest-bin/droiddeck-commit 이 40자 commit 이 아님" >&2; exit 1; }

work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
dd=${1:-}
if [ -z "$dd" ]; then
  dd=$work/DroidDeck
  git init -q "$dd"
  git -C "$dd" fetch -q --depth 1 https://github.com/Droid-Deck/DroidDeck.git "$commit"
  git -C "$dd" checkout -q FETCH_HEAD
fi
got=$(git -C "$dd" rev-parse HEAD)
[ "$got" = "$commit" ] || { echo "DroidDeck 이 고정 commit 이 아님: $got (바라는 것 $commit)" >&2; exit 1; }

rm -rf "$out"; mkdir -p "$out/usr/lib" "$out/usr/local/lib"
bash "$here/../hook-build/build-hook.sh" "$dd" "$out/usr/lib/libddnatv-hook.so"
# 16 KB 쪽: 폰 커널이 16 KB 쪽이어도 올라가게 (훅의 빌드와 같은 값)
"$cc" -shared -fPIC -O2 -Wl,-z,max-page-size=16384 -o "$out/usr/local/lib/libpocketopgpu.so" "$repo/guest/libpocketopgpu/pocketopgpu.c" -ldl -lpthread
chmod 755 "$out/usr/lib/libddnatv-hook.so" "$out/usr/local/lib/libpocketopgpu.so"
(cd "$out" && sha256sum usr/lib/libddnatv-hook.so usr/local/lib/libpocketopgpu.so)
echo "DroidDeck $commit, $("$cc" --version | head -1)"
