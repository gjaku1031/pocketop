#!/bin/bash
# 우분투의 포트를 폰에서 여는 것의 시험: 앱의 진짜 코드(PhonePorts), 진짜 relay, 진짜 sshd 를 네트워크 네임스페이스 넷(우분투, 폰, 노트북, 모바일
# 너머)에 나눠 놓고 잇는다. 폰도 가상 머신도 필요 없다. 2분쯤, 처음에는 이미지를 만드느라 더 걸린다.
# usage: vm/session/net/test/run.sh [시험 이름…]     이름은 test.py 의 test_ 뒤. units 는 units.sh
# 필요한 것: docker, Go (PATH 나 GO=<go 의 경로>)
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../../../.." && pwd)
arch=$(uname -m); arch=${arch/aarch64/arm64}; arch=${arch/x86_64/amd64}
"$root/vm/relay/build.sh" --bench "$arch"
image=pocketop-net-test:$(sha256sum "$here/Dockerfile" | cut -c1-12)
docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" - < "$here/Dockerfile"
if [ $# = 0 ] || [ "$*" = units ]; then
    "$here/units.sh" "$image"
    [ $# = 0 ] || exit 0
fi
# 네임스페이스를 만들므로 권한이 크다. 저장소는 읽기만으로 붙이고 바깥 네트워크는 주지 않는다
exec docker run --rm --init --network none --cpus 2 --cap-add NET_ADMIN --cap-add SYS_ADMIN --cap-add NET_BROADCAST --cap-add BPF --security-opt apparmor=unconfined \
    --volume "$root:/pocketop:ro" --env RELAY="/pocketop/vm/relay/out/$arch-bench/pocketop-relay" "$image" \
    python3 -u /pocketop/vm/session/net/test/test.py "$@"
