#!/bin/bash
# 소리의 시험: 진짜 PipeWire 와 pocketop-sound 를 띄우고, 앱 노릇을 하며 진짜 relay 의 7003 으로 붙는다. 폰도 가상 머신도 필요 없다. 3분.
# usage: vm/session/sound/test/run.sh [시험 이름…]     이름은 test.py 의 test_ 뒤. SLOW=<배수> 로 한도를 늘린다
# 필요한 것: docker, Go (PATH 나 GO=<go 의 경로>)
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
sound=$(dirname "$here")
relay=$sound/../../relay
arch=$(uname -m); arch=${arch/aarch64/arm64}; arch=${arch/x86_64/amd64}
"$relay/build.sh" --bench "$arch"
image=pocketop-sound-test:$(sha256sum "$here/Dockerfile" | cut -c1-12)
docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" - < "$here/Dockerfile"
# relay 가 사용자를 바꾸므로 root 다. 쓰기로 붙인 것은 없다
exec docker run --rm --init --cpus 2 --env SLOW="${SLOW:-1}" --tmpfs /run/user/1000:uid=1000,gid=1000,mode=700 --tmpfs /run/pocketop \
    --volume "$sound:/sound:ro" --volume "$(realpath "$relay/out/$arch-bench"):/relay:ro" \
    --volume "$sound/disk/etc/pipewire/pipewire.conf.d:/etc/pipewire/pipewire.conf.d:ro" "$image" python3 -u /sound/test/test.py "$@"
