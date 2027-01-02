#!/bin/bash
# KWin 의 효과 pocketop_cursor_blur 를 우분투의 KWin 판마다 짓는다 (SOURCE). 몇 분, 이미지가 있으면 30초
#   vm/kwin/build.sh          → vm/kwin/out/pocketop_cursor_blur_<판>.so
# 파일 이름이 곧 효과의 이름이다. 게스트의 pocketop-cursor-blur 가 깔린 libkwin6 의 판으로 이름을 만들어 찾는다
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/../common.sh"
here=$vm/kwin
# shellcheck source=vm/kwin/SOURCE
. "$here/SOURCE"

# kwin_image <build|test> <판> <날짜> → 이미지 이름. 없으면 짓는다
kwin_image() {
    local name; name=pocketop-kwin-$1:$({ cat "$here/Dockerfile"; echo "$2 $3"; } | sha256sum | cut -c1-12)
    docker image inspect "$name" > /dev/null 2>&1 \
        || docker build -q --target "$1" --build-arg "KWIN=$2" --build-arg "SNAPSHOT=$3" -t "$name" - < "$here/Dockerfile" >&2
    echo "$name"
}
# 꾸러미의 판 → 파일 이름에 쓸 글자. 게스트의 pocketop-cursor-blur 와 같아야 한다
name_of() { tr -c 'a-z0-9\n' _ <<< "$1"; }

# compile <이미지> <나올 폴더> [cmake 인자…]
compile() {
    docker run --rm --init --network none --user "$(id -u):$(id -g)" --env HOME=/tmp --volume "$here:/pocketop/vm/kwin:ro" --volume "$2:/out" "$1" nice -n 10 sh -ec '
        cmake -S /pocketop/vm/kwin/effect -B /tmp/b -G Ninja -DCMAKE_BUILD_TYPE=Release "$@" > /tmp/log 2>&1 && ninja -C /tmp/b -j'"$jobs"' >> /tmp/log 2>&1 || { tail -60 /tmp/log; exit 1; }
        ! grep "warning: " /tmp/log
        for so in $(find /tmp/b -name "pocketop_*.so"); do strip -o "/out/${so##*/}" "$so"; done' sh "${@:3}"
}

[ "${BASH_SOURCE[0]}" = "$0" ] || return 0
[ "$(uname -m)" = aarch64 ] || die "arm64 리눅스에서만 짓는다"
rm -rf "$here/out"; mkdir -p "$here/out"
for line in "${KWINS[@]}"; do
    read -r version date <<< "$line"
    id=$(name_of "$version")
    compile "$(kwin_image build "$version" "$date")" "$here/out" "-DID=$id"
    # 늦게 찾는 기호가 있으면 데스크탑이 뜬 뒤에 KWin 이 죽는다
    readelf -d "$here/out/pocketop_cursor_blur_$id.so" | grep -q 'FLAGS.*NOW' || die "-z now 가 빠졌다"
done
(cd "$here/out" && sha256sum ./*.so && ls -l)
