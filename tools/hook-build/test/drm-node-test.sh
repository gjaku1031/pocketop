#!/bin/bash
# libpocketopgpu 의 drmGetNodeTypeFromFd (ADR-0085): 영상 해독을 켜고 libva 가 물을 때만 "렌더 노드" 라고 답하고, 나머지는 늘 진짜 libdrm 의 답 그대로인지.
# 이 라이브러리는 데스크탑의 모든 프로그램에 얹히고, Xwayland 와 Mesa 의 EGL 이 이 답으로 화면 그리는 길을 가른다.
# KGSL 은 /dev/null 로, libdrm 은 77 과 errno 를 답하는 가짜로 흉내 낸다. 부르는 라이브러리는 링크한 것과 dlopen 한 것 둘 다.
# usage: tools/hook-build/test/drm-node-test.sh   (gcc 만 있으면 아무 리눅스에서나, 1초. 인자는 받지 않는다)
set -euo pipefail
repo=$(cd "$(dirname "$0")/../../.." && pwd); w=$(mktemp -d); trap 'rm -rf "$w"' EXIT; cd "$w"
gcc -shared -fPIC -O2 -o gpu.so "$repo/guest/libpocketopgpu/pocketopgpu.c" -ldl
printf '#include <errno.h>\nint drmGetNodeTypeFromFd(int fd) { errno = 5; return 77; }\n' > drm.c
gcc -shared -fPIC -Wl,-soname,libdrm.so.2 -o libdrm.so.2 drm.c
for l in libva-drm.so.2 libEGL_mesa.so.0; do
  printf 'int drmGetNodeTypeFromFd(int);\nint ask(int fd) { int r = drmGetNodeTypeFromFd(fd); return r; }\n' > ask.c
  gcc -shared -fPIC -O0 -Wl,-soname,$l -o $l ask.c -L. -l:libdrm.so.2 -Wl,-rpath,"$w"
done
cat > linked.c <<'C'
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
int ask(int);
int main(int c, char **v) { errno = 0; int r = ask(open(v[1], O_RDWR)); printf("%d errno=%d\n", r, errno); }
C
cat > opened.c <<'C'
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
int main(int c, char **v) {
  int (*ask)(int) = (int (*)(int))dlsym(dlopen(v[2], RTLD_NOW | RTLD_LOCAL), "ask");
  errno = 0; int r = ask(open(v[1], O_RDWR)); printf("%d errno=%d\n", r, errno);
}
C
gcc -o opened opened.c -ldl
gcc -o linked-libva-drm.so.2 linked.c -L. -l:libva-drm.so.2 -Wl,-rpath,"$w"; gcc -o linked-libEGL_mesa.so.0 linked.c -L. -l:libEGL_mesa.so.0 -Wl,-rpath,"$w"
fail=0
check() { # 이름 바라는답 실제답
  if [ "$2" = "$3" ]; then echo "ok   $1: $3"; else echo "실패 $1: $3 (바란 것 $2)"; fail=1; fi
}
for l in libva-drm.so.2 libEGL_mesa.so.0; do
  for how in "./linked-$l DEV" "./opened DEV $w/$l"; do
    for dev in /dev/null /dev/zero; do   # KGSL 흉내, 다른 장치
      cmd=${how/DEV/$dev}; name="$l ${how%% *} $dev"; want="77 errno=5"
      # shellcheck disable=SC2086  # 낱말로 나눈다
      check "얹지 않음 $name" "$want" "$($cmd)"
      # shellcheck disable=SC2086
      check "꺼짐 $name" "$want" "$(DD_DRM_STANDIN=/dev/null LD_PRELOAD=$w/gpu.so $cmd)"
      if [ "$l $dev" = "libva-drm.so.2 /dev/null" ]; then want=2; fi   # 우리 답이면 errno 는 뜻이 없다
      # shellcheck disable=SC2086
      got=$(TERMUX_VA_BRIDGE=1 DD_DRM_STANDIN=/dev/null LD_PRELOAD=$w/gpu.so $cmd); [ "$want" != 2 ] || got=${got%% *}
      check "켜짐 $name" "$want" "$got"
    done
  done
done
exit $fail
