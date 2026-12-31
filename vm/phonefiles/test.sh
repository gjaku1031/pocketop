#!/bin/bash
# 폰 파일(9P)의 시험. 폰은 필요 없고 docker 와 arm64 리눅스가 있어야 한다. 앱의 진짜 자바 코드를 돈다: 안드로이드의 android.system.Os 만 host/ 의 껍데기다.
# usage: vm/phonefiles/test.sh disk          진짜 파일로: 폴더 밖으로 나가는 길, 스위치, 서버만의 빠르기. 1분
#        vm/phonefiles/test.sh qemu [단계…]  진짜 커널의 9P 로 붙여서. KERNEL=<Image>, Go, /dev/vhost-vsock. 단계는 qemu.py 머리에
set -euo pipefail
kernel=${KERNEL:+$(realpath "$KERNEL")}   # 부른 자리에서 본 경로다
cd "$(dirname "$0")"
root=$(cd ../.. && pwd)
java=android/app/src/avf/java/io/github/gjaku1031/pocketop
mode=${1:-}; shift || true
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
image=${PHONEFILES_IMAGE:-pocketop-phonefiles:1}
build() {
  [ -n "${PHONEFILES_IMAGE:-}" ] || docker build -q -t "$image" . > /dev/null
  mkdir -p "$work/classes"
  (cd "$root" && find vm/phonefiles/host "$java/ninep" "$java"/phonefiles/Phone{Disk,Folder}.java "$java"/relay/{FdLink,RelayLink}.java \
    android/app/src/testAvf/java/io/github/gjaku1031/pocketop/ninep/NineClient.java -name '*.java' -printf '/src/%p\n') > "$work/files"
  docker run --rm -u "$(id -u):$(id -g)" -v "$root:/src:ro" -v "$work:/work" -e LC_ALL=C.UTF-8 "$image" \
    javac -encoding UTF-8 -nowarn -d /work/classes @/work/files
}
case $mode in
  disk)
    build
    docker run --rm --init -u "$(id -u):$(id -g)" -v "$work/classes:/classes:ro" -e LC_ALL=C.UTF-8 \
      --tmpfs /work:mode=1777 --tmpfs /work/phone:mode=1777 --tmpfs /work/phone/mounted:mode=1777 --tmpfs /small:mode=1777,size=20m "$image" \
      nice -n 10 java --enable-native-access=ALL-UNNAMED --add-opens java.base/java.io=ALL-UNNAMED -cp /classes \
      io.github.gjaku1031.pocketop.phonefiles.DiskTest /work /small
    ;;
  qemu)
    [ -n "$kernel" ] || { echo "KERNEL 에 arm64 커널 Image 의 경로를 준다"; exit 2; }
    build
    "$root/vm/relay/build.sh" arm64
    mkdir -p "$work/phone"
    # 도커의 기본 seccomp 와 AppArmor 틀은 AF_VSOCK 을 막는다. 이 컨테이너에서만 풀고 보통 사용자로 돈다
    docker run --rm --init -u "$(id -u):$(id -g)" --group-add "$(stat -c %g /dev/vhost-vsock)" --device /dev/vhost-vsock \
      --security-opt seccomp=unconfined --security-opt apparmor=unconfined \
      -v "$root/vm:/vm:ro" -v "$root/$java/phonefiles/PhoneMount.java:/PhoneMount.java:ro" -v "$work/classes:/classes:ro" -v "$work/phone:/phone" -v "$kernel:/Image:ro" \
      --tmpfs /small:mode=1777,size=20m --tmpfs /tmp:mode=1777 -e LC_ALL=C.UTF-8 \
      -v "$work:/work" "$image" nice -n 10 python3 -B /vm/phonefiles/qemu.py "$@"
    ;;
  *) sed -n '3,5p' "$0"; exit 2 ;;
esac
