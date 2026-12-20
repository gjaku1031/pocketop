#!/bin/bash
# gradlew 를 부르되, 의존성 받기가 HTTP 429(Too Many Requests)로 실패하면 물러서며 다시 한다. 다른 실패는 그대로 낸다.
# usage: (android 폴더에서) ../tools/ci/gradle-retry.sh <gradlew 인자…>
# 까닭: 공개 뒤 GitHub-hosted 기계에서 Maven Central 이 429 를 돌려 apk job 이 설정 단계에서 두 번 연달아 떨어졌다 (rc5 손 실행).
# 물러섬: 60·120·240초 뒤 다시 (세 번까지). 출력에 429 가 없는 실패(시험·컴파일·lint)는 다시 돌리지 않는다.
set -uo pipefail
log=$(mktemp)
trap 'rm -f "$log"' EXIT
wait=${GRADLE_RETRY_WAIT:-60}
rc=1
for try in 1 2 3 4; do
  ./gradlew "$@" 2>&1 | tee "$log"
  rc=${PIPESTATUS[0]}
  [ "$rc" = 0 ] && exit 0
  grep -q 'status code 429' "$log" || exit "$rc"
  [ "$try" = 4 ] && break
  echo "::warning::의존성 받기가 HTTP 429 (Too Many Requests): ${wait}초 뒤 다시 ($try/3)"
  sleep "$wait"
  wait=$((wait * 2))
done
echo "::error::의존성 받기가 네 번 모두 HTTP 429 였다"
exit "$rc"
