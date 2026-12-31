#!/bin/bash
# libpocketop_venus.so 를 만든다: 우리 C 파일 넷 + 지어 둔 virglrenderer 의 정적 묶음.
#   host/link.sh <virglrenderer 소스> <meson 빌드 폴더> <나올 폴더> <컴파일러> [더 줄 인자…]
set -euo pipefail
here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
src=$1 build=$2 out=$3 cc=$4
shift 4
inc=()
for d in "$build" "$build/src" "$build/src/mesa" "$build/subprojects/venus-protocol-1.1.3" "$src" "$src/include" "$src/src" "$src/src/venus" "$src/src/mesa" \
    "$src/src/mesa/compat" "$src/src/mesa/pipe" "$src/src/mesa/util" "$src/subprojects/venus-protocol-1.1.3"; do
    inc+=(-isystem "$d")
done
# --exclude-libs: 묶은 것의 이름이 앱의 다른 라이브러리와 섞이지 않게 한다
"$cc" -shared -fPIC -O2 -g -std=gnu11 -Wall -Wextra -Werror -fvisibility=hidden -pthread \
    -D_GNU_SOURCE -DHAVE_CONFIG_H=1 -imacros "$build/config.h" -I"$here/../include" -I"$here" "${inc[@]}" "$@" \
    "$here/host.c" "$here/ctx.c" "$here/probe.c" "$here/display.c" -o "$out/libpocketop_venus.so" \
    -Wl,--start-group "$build/src/libvirglrenderer.a" "$build/src/mesa/libmesa.a" -Wl,--end-group \
    -Wl,--exclude-libs,ALL -Wl,-z,defs -Wl,-z,nodelete -Wl,-soname,libpocketop_venus.so ${LINK_LIBS:--lm -ldl}
