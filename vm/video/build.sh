#!/bin/bash
# 영상 해독의 두 쪽을 도커 안에서 짓는다 (README.md): 우분투의 VA 드라이버와, 앱의 :video 프로세스가 여는 데몬.
#
#   vm/video/build.sh           guest 와 android
#   vm/video/build.sh guest     우분투의 드라이버 → out/guest/pocketop_drv_video.so
#   vm/video/build.sh android   앱의 데몬 → out/android/libpocketopvideo.so (arm64-v8a)
#   vm/video/build.sh host      이 기계에서 시험할 데몬. MediaCodec 은 libavcodec 으로 흉내 낸다 (test/lavc-mediandk.c) → out/host/
#   vm/video/build.sh phone     폰의 셸에서 재는 프로그램 vtest, vunits, venc → out/phone/
#   vm/video/build.sh fetch     상류를 받기만 한다
# 드라이버와 데몬은 한 벌이다(소켓의 약속이 같아야 한다). 둘 다 앱의 APK 에 든다: 드라이버는 initrd 안에, 데몬은 jniLibs 에.
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/../common.sh"
here=$vm/video work=$vm/build/video parts=$vm/../tools/video-decode-build
. "$here/SOURCE"
[ -n "${POCKETOP_IN_DOCKER:-}" ] || { in_docker video -- video/build.sh "$@"; exit; }

pin() { sed -n "s/^$1=\([0-9a-f]\{40\}\)\$/\1/p" "$parts/build.sh"; }
MESA=$(pin MESA) XDESK=$(pin XDESK) TERMUX_VA=$(pin TERMUX_VA)
[ -n "$MESA" ] && [ -n "$XDESK" ] && [ -n "$TERMUX_VA" ] || die "지금 판의 부품에서 커밋을 읽지 못함"

fetch() {
    get_git va-mesa "$VA_MESA_URL" "$MESA"
    get_git va-xdesk "$VA_XDESK_URL" "$XDESK"
    get_git termux-va "$TERMUX_VA_URL" "$TERMUX_VA"
}

# git 은 저장소 밖에서 불러야 온 트리에 얹는다: 안에서 부르면 저장소가 모르는 파일이라며 말없이 건너뛴다
lay() { (cd "$1" && GIT_CEILING_DIRECTORIES=$work git apply "$2") || die "얹지 못함: $2"; }

# fresh <폴더> <그것을 정하는 글과 파일…>: 상류나 고침이 바뀌었으면 비우고 참, 그대로면 거짓
fresh() {
    local dir=$1 want; shift
    want=$({ cat "$here/SOURCE" "${@:2}"; echo "$1"; } | sha256sum)
    [ "$(cat "$dir.stamp" 2> /dev/null)" != "$want" ] || return 1
    rm -rf "$dir" "$dir.stamp"; mkdir -p "$work"
    stamp=$want
}

# 데몬: 상류에 지금 판의 고침과 우리 것을 차례로 얹는다
daemon_tree() {
    local p lays=("$parts"/patches/termux-va.patch "$here"/patches/termux-va-*.patch)
    daemon=$work/termux-va
    fresh "$daemon" "$TERMUX_VA" "${lays[@]}" || return 0
    get_git termux-va "$TERMUX_VA_URL" "$TERMUX_VA"
    put_git termux-va "$TERMUX_VA" "$daemon"
    for p in "${lays[@]}"; do lay "$daemon" "$p"; done
    echo "$stamp" > "$daemon.stamp"
}

# 드라이버: 그 사이에 xdesk 의 고침이 있다
mesa_tree() {
    local p order hw=$work/xdesk/linux/hwvideo lays=("$parts"/patches/mesa-target.patch "$parts"/patches/mesa.patch "$here"/patches/mesa-*.patch)
    mesa=$work/mesa
    daemon_tree
    if fresh "$mesa" "$MESA $XDESK" "${lays[@]}"; then
        fetch
        rm -rf "$work/xdesk" "$work/meson"
        put_git va-mesa "$MESA" "$mesa"
        put_git va-xdesk "$XDESK" "$work/xdesk"
        # 고침과 그 차례는 xdesk 의 build-mesa.sh 에 적힌 그대로다 (patches="…")
        order=$(awk '/^patches="/{on=1; sub(/^patches="/,"")} on{l=$0; end=sub(/"$/,"",l); print l; if(end) exit}' "$hw/build-mesa.sh")
        [ "$(wc -w <<< "$order")" = 33 ] || die "xdesk 의 고침이 33개가 아니다"
        for p in $order; do lay "$mesa" "$hw/mesa-patches/$p.patch"; done
        for p in "${lays[@]}"; do lay "$mesa" "$p"; done
        rm -rf "$work/xdesk"
        echo "$stamp" > "$mesa.stamp"
    fi
    cmp "$mesa/src/gallium/frontends/va/tva_protocol.h" "$daemon/common/tva_protocol.h" || die "드라이버와 데몬의 약속이 다르다"
}

guest() {
    mesa_tree
    local b=$work/meson out=$here/out/guest
    export MESA_GIT_SHA1_OVERRIDE=$MESA   # Mesa 가 제 판으로 바이너리에 적는다
    # 그리는 일은 하지 않는다. softpipe 는 그림의 크기와 자리를 셈하는 데만 쓴다 (tva_window.c)
    [ -f "$b/build.ninja" ] || meson setup "$b" "$mesa" --prefix=/usr --libdir=lib --buildtype=release -Dplatforms=wayland -Dgallium-drivers=softpipe \
        -Dvulkan-drivers= -Dvulkan-layers= -Dgallium-va=enabled -Dtermux-va-bridge=enabled -Dvideo-codecs=all -Dllvm=disabled \
        -Dglx=disabled -Degl=disabled -Dgbm=disabled -Dgles1=disabled -Dgles2=disabled -Dopengl=false -Dglvnd=disabled -Dvalgrind=disabled \
        -Dlibunwind=disabled -Dmicrosoft-clc=disabled -Dintel-rt=disabled -Dgallium-rusticl=false -Dteflon=false -Dbuild-tests=false -Dtools= \
        -Dlmsensors=disabled -Dzstd=disabled > "$b.log" || { tail -40 "$b.log"; exit 1; }
    # 상류의 경고는 로그에만
    ninja -C "$b" -j"$jobs" > "$b.ninja.log" 2>&1 || { tail -60 "$b.ninja.log"; exit 1; }
    rm -rf "$out"; mkdir -p "$out"
    strip -o "$out/pocketop_drv_video.so" "$b/src/gallium/targets/va/libgallium_drv_video.so"
    # 데스크탑을 깐 우분투에 늘 있는 것에만 기댄다
    local needed; needed=$(readelf -d "$out/pocketop_drv_video.so" | sed -n 's/.*NEEDED.*\[\(.*\)\]/\1/p' | sort | tr '\n' ' ')
    [ "$needed" = "ld-linux-aarch64.so.1 libc.so.6 libdrm.so.2 libexpat.so.1 libm.so.6 " ] || die "뜻밖의 라이브러리: $needed"
    echo "우분투용: $(stat -c %s "$out/pocketop_drv_video.so") 바이트"
}

# 부른 함수의 $o(오브젝트를 두는 곳), $cc, $ld 를 채운다
android_objects() {
    daemon_tree
    android_cc
    o=$work/android; rm -rf "$o"; mkdir -p "$o"
    cc=("$android_cc" -O2 -g -Wall -Werror -std=gnu11 -fPIC -I "$daemon/common" -I "$daemon/daemon")
    ld=(-resource-dir "$android_rt" -fuse-ld=lld --rtlib=compiler-rt --unwindlib=none)
    (cd "$o" && "${cc[@]}" -c "$daemon/daemon/tva_target.c")
}

android() {
    local out=$here/out/android lib needed o cc ld
    android_objects
    rm -rf "$out"; mkdir -p "$out"; lib=$out/libpocketopvideo.so
    (cd "$o" && "${cc[@]}" -Wno-unused-function -DTVA_NO_MAIN -I "$vm/../android/app/src/main/cpp" -c "$here/host/video_jni.c" "$daemon/daemon/termux-va.c"
        "${cc[@]}" -shared "${ld[@]}" -Wl,-z,max-page-size=16384 -Wl,--build-id=sha1 -Wl,-soname,libpocketopvideo.so -o "$out/libpocketopvideo.debug.so" \
            video_jni.o termux-va.o tva_target.o -lmediandk -llog -landroid)
    llvm-strip --strip-unneeded -o "$lib" "$out/libpocketopvideo.debug.so"   # 폰에서 죽은 자리는 debug 로 푼다
    needed=$(llvm-readelf -d "$lib" | sed -n 's/.*NEEDED.*\[\(.*\)\]/\1/p' | sort | tr '\n' ' ')
    [ "$needed" = "libandroid.so libc.so libdl.so liblog.so libmediandk.so " ] || die "뜻밖의 라이브러리: $needed"
    ! llvm-readelf -lW "$lib" | grep '^ *LOAD' | grep -qv '0x4000$' || die "16KB 쪽에 맞지 않는다"
    echo "안드로이드용: $(stat -c %s "$lib") 바이트"
}

phone() {
    local out=$here/out/phone o cc ld p
    android_objects
    rm -rf "$out"; mkdir -p "$out"
    for p in vtest vunits venc; do
        "${cc[@]}" -s "$here/phone/$p.c" "$o/tva_target.o" "${ld[@]}" -o "$out/$p" -lmediandk -lnativewindow
    done
}

host() {
    daemon_tree
    local out=$here/out/host ndk=$vm/../tools/video-decode-test/fake-ndk c
    rm -rf "$out"; mkdir -p "$out"
    c=(cc -O2 -g -Wall -Werror -std=gnu11 -D_GNU_SOURCE -I "$daemon/common" -I "$daemon/daemon" -I "$ndk" -include "$here/test/ndk-more.h")
    "${c[@]}" -Wno-unused-function -DTVA_NO_MAIN "$here/host/video-host.c" "$here/test/lavc-mediandk.c" "$daemon"/daemon/{termux-va,tva_target}.c \
        -o "$out/video-host" -lavcodec -lavutil -lpthread
    "${c[@]}" "$here/phone/vunits.c" "$here/test/lavc-mediandk.c" "$daemon/daemon/tva_target.c" -o "$out/vunits" -lavcodec -lavutil -lpthread
    "${c[@]}" "$here/phone/venc.c" "$here/test/lavc-mediandk.c" -o "$out/venc" -lavcodec -lavutil -lpthread
    "${c[@]}" -Wno-unused-function -DTVA_NO_MAIN "$here/test/maps.c" "$here/test/lavc-mediandk.c" "$daemon"/daemon/{termux-va,tva_target}.c \
        -o "$out/maps" -lavcodec -lavutil -lpthread
}

case ${1:-all} in
    all) guest; android ;;
    guest|android|host|phone|fetch) "$1" ;;
    *) sed -n '2,12p' "$0"; exit 2 ;;
esac
[ ! -d "$here/out" ] || (cd "$here/out" && find . -type f -printf '%P\n' | LC_ALL=C sort | xargs -r sha256sum)
