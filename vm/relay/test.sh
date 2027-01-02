#!/bin/bash
# relay 의 시험. 폰도 가상 머신도 필요 없다.
# usage: vm/relay/test.sh          gofmt·vet, Go 시험(TCP 로), 두 아키텍처로 짓기
#        vm/relay/test.sh root     root 로만 되는 것: 사용자 바꾸기, 새 파일의 주인, OOM 점수. docker 의 우분투 안에서 돈다
#        vm/relay/test.sh interop  앱의 진짜 자바 코드를 진짜 relay 에 붙인다. JDK 17 이상과 ORG_JSON=<org.json 의 jar>
#        vm/relay/test.sh qemu     진짜 커널에서 vsock·uinput·끄기. KERNEL=<arm64 Image>, docker 와 /dev/vhost-vsock
# 필요한 것: Go (PATH 나 GO=<go 의 경로>)
set -euo pipefail
cd "$(dirname "$0")"
export GO=${GO:-go}
work=$(mktemp -d)
relay=
cleanup() { [ -z "$relay" ] || kill "$relay" 2> /dev/null || true; rm -rf "$work"; }
trap cleanup EXIT

case ${1:-} in
  '')
    bad=$("$(dirname "$(command -v "$GO")")/gofmt" -l .)
    [ -z "$bad" ] || { echo "gofmt 가 필요하다: $bad"; exit 1; }
    "$GO" vet ./... && "$GO" vet -tags bench ./...
    "$GO" test -count=1 ./...
    ./build.sh arm64 amd64
    ;;
  root)
    CGO_ENABLED=0 "$GO" test -c -o "$work/relay.test" .
    # shellcheck disable=SC2016  # 안쪽 셸이 푼다
    docker run --rm -v "$work:/t:ro" -v "$PWD/testdata:/src/testdata:ro" -w /src --tmpfs /small:size=1m --cap-add SYS_RESOURCE ubuntu:26.04 bash -c '
      id ubuntu > /dev/null 2>&1 || useradd -m -u 1000 -s /bin/bash ubuntu
      groupadd -f -g 4321 relaytest; usermod -aG relaytest ubuntu
      RELAY_ROOT=1 /t/relay.test -test.v -test.run "^TestRoot"'
    ;;
  interop)
    : "${ORG_JSON:?ORG_JSON 에 org.json 의 jar 를 준다}"
    host=$("$GO" env GOARCH)
    ./build.sh --bench "$host"
    src=../../android/app/src/avf/java/io/github/gjaku1031/pocketop/relay
    # FdLink 만 안드로이드 API 를 쓴다
    find "$src" -name '*.java' ! -name FdLink.java > "$work/files"
    echo ../../android/app/src/testAvf/java/io/github/gjaku1031/pocketop/relay/TcpLink.java >> "$work/files"
    javac --release 17 -d "$work/classes" -cp "$ORG_JSON" "@$work/files" interop/Interop.java
    base=$((20000 + RANDOM % 12000)) # 32768 부터는 커널이 나가는 연결에 나눠 주는 번호다
    "out/$host-bench/pocketop-relay" -tcp 127.0.0.1 -tcp-base "$base" -run-dir "$work/run" -user "$(id -un)" 2> "$work/log" &
    relay=$!
    for _ in $(seq 100); do grep -qs 'protocol' "$work/log" && break; sleep 0.1; done
    java -cp "$work/classes:$ORG_JSON" Interop 127.0.0.1 "$base" "$work/run" "out/$host-bench/pocketop-relay" ||
      { cat "$work/log"; exit 1; }
    ;;
  qemu)
    : "${KERNEL:?KERNEL 에 arm64 커널 Image 의 경로를 준다}"
    ./build.sh arm64
    image=${QEMU_IMAGE:-pocketop-relay-qemu:1}
    [ -n "${QEMU_IMAGE:-}" ] || docker build -q -t "$image" qemu
    # 도커의 기본 seccomp 와 AppArmor 틀은 AF_VSOCK 을 막는다. 이 컨테이너에서만 풀고 보통 사용자로 돈다
    docker run --rm --init --user "$(id -u):$(id -g)" --group-add "$(stat -c %g /dev/vhost-vsock)" --device /dev/vhost-vsock \
      --security-opt seccomp=unconfined --security-opt apparmor=unconfined \
      -v "$PWD:/relay:ro" -v "$(realpath "$KERNEL"):/Image:ro" -e KERNEL=/Image -e RELAY=/relay/out/arm64/pocketop-relay \
      "$image" nice -n 10 python3 -B /relay/qemu/test.py
    ;;
  *) sed -n '2,8p' "$0"; exit 2 ;;
esac
