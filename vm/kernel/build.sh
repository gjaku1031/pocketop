#!/bin/bash
# 게스트 커널을 도커 안에서 짓는다 (arm64 리눅스, 6~15분).
#
#   vm/kernel/build.sh            소스 확인 → 설정 → 커널 → 산출물 검사
#   vm/kernel/build.sh config     pocketop.fragment 를 고친 뒤: config 만 다시 만든다. 조각과 함께 커밋한다
#   vm/kernel/build.sh fetch      소스를 받아 해시와 서명만 본다
#   vm/kernel/build.sh check      지은 산출물만 다시 검사한다
#   vm/kernel/build.sh shell      같은 컨테이너의 셸
#
# 나오는 것 (vm/kernel/out/):
#   Image            압축 없는 커널. crosvm 이 바로 읽는 형식. 앱의 src/avf/assets/vm/Image 가 된다
#   System.map       check.py 가 기계어를 찾을 때 쓴다
#   headers.tar.zst  바깥 모듈을 짓는 데 드는 것 (vm/module/build.sh). 커널 트리가 없어도 된다
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/../common.sh"
[ -n "${POCKETOP_IN_DOCKER:-}" ] || {
    tty=(); [ "${1:-}" != shell ] || tty=(-it)
    in_docker build "${tty[@]}" -- kernel/build.sh "$@"; exit; }

here=$vm/kernel out=$vm/kernel/out
. "$here/SOURCE"
tree=$vm/build/linux-$KERNEL_VERSION
# 지은 때와 기계가 커널에 남지 않게 한다
export KBUILD_BUILD_USER=pocketop KBUILD_BUILD_HOST=vm KBUILD_BUILD_TIMESTAMP=$KERNEL_DATE
mk() { make -C "$tree" -s ARCH=arm64 -j"$jobs" "$@"; }

fetch() {
    local tar=$dl/linux-$KERNEL_VERSION.tar.xz sign=$dl/linux-$KERNEL_VERSION.tar.sign ring status
    get "$KERNEL_SHA256" "$KERNEL_URL"
    [ -f "$sign" ] || curl -fsSL --retry 3 -o "$sign" "${KERNEL_URL%.xz}.sign"
    # 서명은 압축을 푼 tar 에 되어 있다
    ring=$(mktemp)
    gpg --batch --quiet --dearmor < "$here/gregkh.asc" > "$ring"
    status=$(xz -dc "$tar" | gpgv --keyring "$ring" --status-fd 1 "$sign" - 2> /dev/null) || die "커널 소스의 서명이 틀리다"
    grep -q "VALIDSIG $KERNEL_SIGNER" <<< "$status" || die "서명한 열쇠가 다르다"
    rm -f "$ring"
    echo "소스 확인: linux-$KERNEL_VERSION 의 sha256 과 서명이 맞다"
}

# 소스나 패치가 바뀌면 트리를 새로 편다
unpack() {
    local want p; want=$(cat "$here/SOURCE" "$here"/patches/*.patch | sha256sum)
    [ "$(cat "$tree/.pocketop-stamp" 2> /dev/null)" != "$want" ] || return 0
    fetch
    rm -rf "$tree"; mkdir -p "$vm/build"
    tar -C "$vm/build" -xf "$dl/linux-$KERNEL_VERSION.tar.xz"
    for p in "$here"/patches/*.patch; do patch -d "$tree" -p1 --no-backup-if-mismatch -s < "$p"; done
    echo "$want" > "$tree/.pocketop-stamp"
}

config() { mk KCONFIG_ALLCONFIG="$here/pocketop.fragment" alldefconfig; }

kernel() {
    unpack
    config
    # 조각 한 줄이 끌고 오는 것까지 리뷰에서 보이게, 마지막 설정을 커밋해 두고 견준다
    diff "$here/config" "$tree/.config" || die "vm/kernel/config 가 조각과 다르다. build.sh config 를 돌려 함께 커밋한다"
    mk Image modules
    rm -rf "$out"; mkdir -p "$out"
    cp "$tree/arch/arm64/boot/Image" "$tree/System.map" "$out/"
    local h; h=$(mktemp -d)
    # shellcheck disable=SC2016  # srctree 는 make 가 푼다
    mk run-command KBUILD_RUN_COMMAND='$(srctree)/scripts/package/install-extmod-build '"$h/linux"
    find "$h" -exec touch -hd @0 {} +
    tar -C "$h" --sort=name --owner=0 --group=0 --numeric-owner -cf - linux | zstd -q -10 -o "$out/headers.tar.zst"
    rm -rf "$h"
    python3 -I "$here/check.py" "$out"
    (cd "$out" && sha256sum -- *)
}

case ${1:-all} in
    all) kernel ;;
    config) unpack; config; cp "$tree/.config" "$here/config" ;;
    fetch) fetch ;;
    check) python3 -I "$here/check.py" "$out" ;;
    shell) exec bash ;;
    *) sed -n '2,16p' "$0"; exit 2 ;;
esac
