#!/bin/bash
# 훅의 가짜 V4L2 카메라 /dev/video0 시험 (pocketop/camera.c + patches/pocketop-420-camera.patch, #420).
# 임시 rootfs(이 기계의 ld.so·libc 사본 + 훅 + 시험 클라이언트)를 만들어 앱이 게스트를 띄우는 방식(ld.so 로 직접, LD_PRELOAD 훅,
# DDNATV_ROOT·DDNATV_REAL_EXE)대로 돌린다. 앱 대신 camera-fake-app 이 rootfs 안 파일 소켓으로 답한다. 보는 것:
#   - /dev 에는 video0 하나만 보이고, 진짜 /dev/video*·/dev/v4l·/sys/class/video4linux 는 가려진다 (opendir·open·fopen).
#     CI 기계에는 V4L2 장치가 없어, rootfs 안 가짜 폴더(video1·v4l·sys)를 훅의 시험용 경로(DDNATV_CAMERA_DEV·_SYS)로 가리킨다
#   - 장치 폴더를 읽지 못하면(SELinux 가 /dev 를 막는 폰) rootfs /dev 를 대신 읽는다 (읽기 권한을 뺀 폴더로. root 로 돌리면 건너뛴다)
#   - 한 장치의 STREAMON 이 앱을 기다리는 동안 다른 장치의 ioctl 이 서지 않는다
#   - 형식은 full range BT.601 (Camera2 YUV 그대로)
#   - /dev/video0 은 stat·lstat·fstatat·statx·access·realpath·fstat 에 문자 장치(81, 0666)로 보인다 (Chromium 은 /dev 를 훑으며 stat 이 실패한 항목을 버린다)
#   - Chrome 이 밟는 ioctl 순서(QUERYCAP … STREAMON·DQBUF … STREAMOFF)가 되고, 크기는 앱의 답(가로·세로) 하나다
#   - 장치를 열 때 프로그램 이름이 가고, STREAMON 에서만 켜고(on), STREAMOFF 에 끈다(off)
#   - 다른 스레드가 fstat 하는 중에 fork 해도 자식이 멈추지 않는다: 카메라를 열지 않은 프로그램의 fstat 은 카메라의 잠금을 잡지 않고
#     (모든 우분투 프로그램이 여기를 지난다), 연 프로그램의 자식에서는 잠금이 새것이다
#   - 연 프로그램이 파일을 닫는 중에 시그널이 와서 처리기도 파일을 닫아도 멎지 않는다 (signal-locks-test.c, U-27)
#   - 켠 채로 libc 의 setgid 를 불러도 돌아온다: 프레임 스레드가 glibc 의 시그널 33 을 막지 않는다
#   - 두 번째 STREAMON 은 EBUSY, 권한이 없으면 EACCES, 앱이 끊으면 DQBUF 가 EIO, 앱이 없으면 open 이 ENODEV
# usage: tools/hook-build/test/camera-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
set -euo pipefail
# shellcheck source=tools/hook-build/test/rootfs.sh
. "$(dirname "$0")/rootfs.sh"
app_pid=
cleanup() { [ -z "$app_pid" ] || kill "$app_pid" 2>/dev/null; }
make_root
mkdir -p "$root/run/pocketop"
gcc -O2 -o "$root/usr/bin/camera-client" "$here/camera-client.c"
gcc -O2 -Wall -rdynamic -o "$root/usr/bin/hook-fork-test" "$here/hook-fork-test.c" -lpthread
gcc -O2 -o "$t/camera-fake-app" "$here/camera-fake-app.c" -lpthread
# 게스트 경로 /run/pocketop/camera.sock = rootfs 안 자리 (폰에서는 훅의 묶음이 앱 files/.wayland-rt 로 바꾼다)
sock=/run/pocketop/camera.sock

# 가리기 시험의 가짜 V4L2 자리 (게스트 경로 /testdev·/testsys = rootfs 안): 가릴 것(video1·v4l·sys 의 video1)과 그대로 둘 것(keep)
mkdir -p "$root/testdev/v4l/by-id" "$root/testsys/video1" "$root/dev/v4l" "$root/lockeddev"
: > "$root/testdev/video1"; : > "$root/testdev/keep"; echo cam > "$root/testsys/video1/name"; : > "$root/testdev/v4l/by-id/usb-cam"
# 대체 길: 읽을 수 없는 장치 폴더 → rootfs /dev (거기 video1 은 가리고 fbmark 는 보인다)
: > "$root/dev/video1"; : > "$root/dev/fbmark"; chmod 000 "$root/lockeddev"

# client <이름> <모드> <가로> <세로> [프레임 수]. camenv 에 훅 환경 변수를 더 줄 수 있다
camenv=()
client() {
  local name=$1 out rc=0; shift
  local vars=("${camenv[@]}" DDNATV_CAMERA_SOCKET="$sock")
  out=$(in_guest /usr/bin/camera-client "$@" 2>&1) || rc=$?
  if [ "$rc" = 0 ] && [[ $out == *"ok "* ]]; then echo "ok   $name: $(grep '^ok ' <<<"$out")"
  else echo "FAIL $name: 종료 $rc"; printf '%s\n' "$out" | sed 's/^/     | /'; fail=1; fi
}

# fork_fstat <이름> <바라는 답> [먼저 열어 둘 장치]
fork_fstat() {
  local got vars=(DDNATV_CAMERA_SOCKET="$sock")
  got=$(in_guest /usr/bin/hook-fork-test fstat "${@:3}" 2>&1) || true
  if [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1"; printf '%s\n' "$got" | sed 's/^/     | /'; fail=1; fi
}

stop_app() { [ -z "$app_pid" ] || { kill "$app_pid"; wait "$app_pid" 2>/dev/null || true; app_pid=; rm -f "$root$sock"; }; }

# 앱 흉내의 기록에 그 줄이 (곧) 있어야 한다
expect_log() {
  for _ in $(seq 30); do grep -qsE "$2" "$t/app.log" && { echo "ok   $1"; return; }; sleep 0.1; done
  echo "FAIL $1: 앱 기록에 '$2' 가 없음"; sed 's/^/     | /' "$t/app.log"; fail=1
}
# app_mode <가로> <세로> <normal|denied|drop=N>: 앱 흉내를 띄우고 소켓이 열릴 때까지 기다린다
app_mode() { stop_app; : > "$t/app.log"; "$t/camera-fake-app" "$root$sock" "$1" "$2" "$t/app.log" "$3" & app_pid=$!
  for _ in $(seq 50); do grep -qs ready "$t/app.log" && return; sleep 0.1; done; echo "FAIL 앱 흉내가 뜨지 않음"; exit 1; }

client "진짜 V4L2 자리 가리기 (이 기계의 /dev)" hidden 1280 720
camenv=(DDNATV_CAMERA_DEV=/testdev DDNATV_CAMERA_SYS=/testsys)
client "진짜 V4L2 자리 가리기 (가짜 video1·v4l·sys)" hidden 1280 720
if [ "$(id -u)" != 0 ]; then
  camenv=(DDNATV_CAMERA_DEV=/lockeddev DDNATV_CAMERA_SYS=/testsys)
  client "장치 폴더를 읽지 못하면 rootfs /dev 로" fallback 1280 720
else
  echo "skip 대체 길: root 로 돌아 읽기 권한을 막을 수 없음"
fi
camenv=()

fork_fstat "카메라를 열지 않은 프로그램: fstat 중의 fork (쥔 잠금 0)" "ok 0"

app_mode 1280 720 normal
fork_fstat "카메라를 연 프로그램: fstat 중의 fork (쥔 잠금 1)" "ok 1" /dev/video0
app_mode 1280 720 normal
gcc -O2 -Wall -rdynamic -o "$root/usr/bin/signal-locks-test" "$here/signal-locks-test.c" -lpthread
mkdir -p "$root/w"
got=$(vars=(DDNATV_CAMERA_SOCKET="$sock"); in_guest /usr/bin/signal-locks-test close /dev/video0 2>&1) || true
if [[ $got =~ ^ok\ [1-9] ]]; then echo "ok   카메라를 연 프로그램: 닫는 중에 온 시그널의 처리기도 닫는다 ($got)"
else echo "FAIL 카메라를 연 프로그램: 닫는 중에 온 시그널의 처리기도 닫는다"; printf '%s\n' "$got" | sed 's/^/     | /'; fail=1; fi
app_mode 1280 720 normal
client "켠 채로 setgid" setid 1280 720
app_mode 1280 720 normal
client "가로 1280x720" stream 1280 720 30
expect_log "열 때 프로그램 이름" '^open camera-client$'
expect_log "STREAMON 에 켜고 STREAMOFF 에 끔" '^off [0-9]+$'
[ "$(grep -c '^on$' "$t/app.log")" = 1 ] || { echo "FAIL 켜기가 STREAMON 한 번이 아님"; fail=1; }

app_mode 720 1280 normal
client "세로 720x1280" stream 720 1280 10
client "두 장치: 두 번째 STREAMON 은 EBUSY" busy 720 1280

app_mode 1280 720 denied
client "권한 없음" denied 1280 720
app_mode 1280 720 slow=600
client "STREAMON 왕복 동안 다른 장치가 서지 않음" slowon 1280 720
app_mode 1280 720 drop=5
client "앱이 끊음 (Pocketop 이 다시 뜸)" eio 1280 720 30

stop_app
client "앱 없음" noapp 1280 720

finish
