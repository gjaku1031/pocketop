#!/bin/bash
# 지금 판의 (지어낸) 백업을 새 우분투로 옮기고, 새 앱의 백업을 뜨고 되돌리는 것을 진짜 relay 로 이어 본다. 앱의 진짜 자바 코드가 돈다.
# 우분투는 컨테이너다: systemd 와 가상 머신의 디스크는 여기서 보지 않는다.
# usage: vm/session/import/test.sh          3분쯤
#        BIG=1 vm/session/import/test.sh    8GB 를 넘는 파일도 (메모리 10GB)
# 필요한 것: docker, Go (PATH 나 GO=<go 의 경로>), ANDROID_JAR=<compileSdk 의 android.jar>, ANNOTATION_JAR=<androidx.annotation 의 jar>,
#            ORG_JSON=<org.json 의 jar>
set -euo pipefail
: "${ANDROID_JAR:?ANDROID_JAR 에 SDK 의 android.jar 를 준다}" "${ANNOTATION_JAR:?ANNOTATION_JAR 에 androidx.annotation 의 jar 를 준다}" "${ORG_JSON:?ORG_JSON 에 org.json 의 jar 를 준다}"
root=$(cd "$(dirname "$0")/../../.." && pwd)
arch=$("${GO:-go}" env GOARCH)
"$root/vm/relay/build.sh" --bench "$arch"
image=pocketop-import-test:$(sha256sum "$root/vm/session/import/test/Dockerfile" | cut -c1-12)
docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" - < "$root/vm/session/import/test/Dockerfile" > /dev/null
# relay 가 사용자를 바꾸므로 root 로 돈다. 그래서 쓰기로 붙이는 폴더가 없다. /home 은 tmpfs 여야 한다: 백업을 뜰 때 그 파일 시스템을 읽기 전용으로
# 돌리는데, 서버의 디스크를 붙이면 서버의 것이 돌아간다 (inside.sh 가 먼저 본다)
docker run --rm --init --cap-add SYS_ADMIN --security-opt apparmor=unconfined --tmpfs "/home:exec,mode=755,size=$([ -n "${BIG:-}" ] && echo 10g || echo 512m)" \
  -v "$root:/pocketop:ro" -v "$(realpath "$ANDROID_JAR"):/jar/android.jar:ro" -v "$(realpath "$ANNOTATION_JAR"):/jar/annotation.jar:ro" \
  -v "$(realpath "$ORG_JSON"):/jar/json.jar:ro" -e RELAY="/pocketop/vm/relay/out/$arch-bench/pocketop-relay" -e LC_ALL=C.UTF-8 -e BIG \
  "$image" nice -n 10 bash /pocketop/vm/session/import/test/inside.sh
