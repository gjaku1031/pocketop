#!/bin/bash
# 폰에서 재는 프로그램 vtest·vunits 와, 앱의 :video 가 여는 libpocketopvideo.so(데몬)를 안드로이드용으로 짓는다: build.sh <termux-va 소스(고침을 얹은 것)> <NDK 폴더> <출력 폴더>. NDK 의 도구는 x86_64 라 머리 파일과 라이브러리만 쓴다
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd) src=$(realpath "$1") ndk=$(realpath "$2") out=$(realpath "$3")
docker run --rm --user "$(id -u):$(id -g)" -v "$here:/p:ro" -v "$here/../host:/h:ro" -v "$here/../../../android/app/src/main/cpp:/j:ro" -v "$src:/s:ro" -v "$ndk:/ndk:ro" -v "$out:/out" pocketop-avf-video:1 bash -ec '
l=/ndk/toolchains/llvm/prebuilt/linux-x86_64
# NEON 머리 파일은 컴파일러와 짝이라 우분투 clang 의 것을, compiler-rt 는 NDK 의 것을 쓴다
cc="clang --target=aarch64-linux-android33 --sysroot=$l/sysroot -O2 -Wall -Werror -std=gnu11"
cd /tmp; $cc -I /s/common -I /s/daemon -fPIC -c /p/vtest.c /p/vunits.c /s/daemon/tva_target.c
$cc -s -resource-dir $(echo $l/lib/clang/*) -fuse-ld=lld --rtlib=compiler-rt --unwindlib=none -o /out/vtest vtest.o tva_target.o -lmediandk -lnativewindow
$cc -s -resource-dir $(echo $l/lib/clang/*) -fuse-ld=lld --rtlib=compiler-rt --unwindlib=none -o /out/vunits vunits.o tva_target.o -lmediandk
$cc -Wno-unused-function -fPIC -DTVA_NO_MAIN -I /s/common -I /s/daemon -I /j -c /h/video_jni.c /s/daemon/termux-va.c
$cc -s -shared -fPIC -resource-dir $(echo $l/lib/clang/*) -fuse-ld=lld --rtlib=compiler-rt --unwindlib=none -Wl,-z,max-page-size=16384 -Wl,-soname,libpocketopvideo.so \
  -o /out/libpocketopvideo.so video_jni.o termux-va.o tva_target.o -lmediandk -llog -landroid
ls -l /out'
