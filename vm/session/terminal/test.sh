#!/bin/bash
# 터미널, 우분투에서 부른 pocketop 명령, 주소 열기, 원격 통로(vm/session/net)를 진짜 relay 로 이어 본다. 앱의 진짜 자바 코드가 돌고, 껍데기는 안드로이드의 로그와 Handler 뿐이다
# (test/host). 폰도 가상 머신도 필요 없다. 데스크탑이 있어야 하는 것(즐겨찾기, 브라우저)은 여기서 보지 않는다.
# usage: vm/session/terminal/test.sh     2분쯤. 처음에는 이미지를 만드느라 더 걸린다
# 필요한 것: docker, Go (PATH 나 GO=<go 의 경로>), ANDROID_JAR=<compileSdk 의 android.jar>, ANNOTATION_JAR=<androidx.annotation 의 jar>,
#            ORG_JSON=<org.json 의 jar>,
#            APP_JARS=<앱과 android/moonlight 이 쓰는 라이브러리의 jar 가 든 폴더: bcprov, bcpkix, bcutil, okhttp, okio, jcodec (판은 android/moonlight/build.gradle)>
set -euo pipefail
: "${ANDROID_JAR:?ANDROID_JAR 에 SDK 의 android.jar 를 준다}" "${ANNOTATION_JAR:?ANNOTATION_JAR 에 androidx.annotation 의 jar 를 준다}" "${ORG_JSON:?ORG_JSON 에 org.json 의 jar 를 준다}" "${APP_JARS:?APP_JARS 에 bcprov·bcpkix·bcutil·okhttp·okio·jcodec 의 jar 가 든 폴더를 준다}"
root=$(cd "$(dirname "$0")/../../.." && pwd)
arch=$("${GO:-go}" env GOARCH)
"$root/vm/relay/build.sh" --bench "$arch"
image=pocketop-terminal-test:$(sha256sum "$root/vm/session/terminal/test/Dockerfile" | cut -c1-12)
docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" - < "$root/vm/session/terminal/test/Dockerfile" > /dev/null
# relay 가 사용자를 바꾸므로 root 로 돈다. 그래서 쓰기로 붙이는 폴더가 없다
docker run --rm --init -v "$root:/pocketop:ro" -v "$(realpath "$ANDROID_JAR"):/jar/android.jar:ro" -v "$(realpath "$ANNOTATION_JAR"):/jar/annotation.jar:ro" \
  -v "$(realpath "$ORG_JSON"):/jar/json.jar:ro" -v "$(realpath "$APP_JARS"):/jar/app:ro" -e RELAY="/pocketop/vm/relay/out/$arch-bench/pocketop-relay" -e LC_ALL=C.UTF-8 \
  "$image" nice -n 10 bash /pocketop/vm/session/terminal/test/inside.sh
