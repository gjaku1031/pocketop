#!/bin/bash
# 커서의 모션 블러를 시험한다.
#   vm/kwin/test.sh trail           길의 셈. g++ 만 있으면 된다
#   vm/kwin/test.sh screen [판]     진짜 KWin 을 가상 화면에 띄워 커서를 움직이고, 나온 장을 본다. 그림은 vm/build/test-kwin/ 에 남는다
#                                   docker 와 /dev/dri 가 있어야 한다 (없으면 modprobe vgem). GPU 는 쓰지 않는다
set -euo pipefail
# shellcheck source=vm/kwin/build.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/build.sh"

trail() {
    local out; out=$(mktemp)
    g++ -std=c++23 -O1 -Wall -Wextra -Werror -o "$out" "$here/test/trail-test.cpp"
    "$out"; rm "$out"
}

# play <이미지> <대본> <가로> <세로> <화면의 수>
play() {
    local pictures=$work/$2
    rm -rf "$pictures"; mkdir -p "$pictures"
    docker run --rm --init --network none --tmpfs /tmp:exec,mode=1777 --volume "$here/test:/test:ro" --volume "$work/${PLUGINS:-plugins}:/run/pocketop/kwin/kwin/effects/plugins:ro" --volume "$vm/session/cursor/payload/bin:/run/pocketop/bin:ro" --volume "$pictures:/pictures" \
        --device "$card" --device "$node" --env COMPOSE --env EFFECT="pocketop_cursor_blur_$(name_of "$version")" --env CARD="$card" --env NODE="$node" "$1" timeout 180 /test/inside.sh \
        "$(id -u)" "$(id -g)" "$(stat -c %g "$card"),$(stat -c %g "$node")" "${@:2}" > "$work/$2.log" || { cat "$work/$2.log"; die "KWin 이 돌지 못함"; }
    python3 "$here/test/check.py" "$2" "$pictures" "$work/$2.log" || { cat "$work/$2.log"; return 1; }
}

screen() {
    local version date img
    read -r version date <<< "$(printf '%s\n' "${KWINS[@]}" | grep -F "${1:-}" | tail -1)"
    [ -n "$version" ] || die "SOURCE 에 없는 판"
    card=$(find /dev/dri -name 'card*' | sort | head -1) node=$(find /dev/dri -name 'renderD*' | sort | head -1)
    [ -n "$card" ] && [ -n "$node" ] || die "/dev/dri 가 없다"
    img=$(kwin_image test "$version" "$date")
    work=$vm/build/test-kwin
    rm -rf "$work"; mkdir -p "$work/plugins"
    compile "$img" "$work/plugins" "-DID=$(name_of "$version")" -DTESTS=ON
    play "$img" one 480 270 1
    play "$img" two 480 270 2
    play "$img" swap 480 270 1
    play "$img" measure 480 270 1
    play "$img" command 480 270 1
    # KWin 을 죽이는 효과를 우리 효과의 이름으로
    mkdir "$work/plugins-crash"
    mv "$work/plugins/pocketop_crash.so" "$work/plugins-crash/pocketop_cursor_blur_$(name_of "$version").so"
    cp "$work/plugins/pocketop_blur_test.so" "$work/plugins-crash/"
    PLUGINS=plugins-crash play "$img" crash 480 270 1
    COMPOSE=O2ES play "$img" one 480 270 1
}

case ${1:-} in
    trail | screen) "$@" ;;
    *) sed -n '2,6p' "$0"; exit 2 ;;
esac
