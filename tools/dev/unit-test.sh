#!/bin/bash
# 앱 단위 시험(:app:testDebugUnitTest)을 이 VM·아무 worktree 에서 돌린다 (#309).
# usage: tools/dev/unit-test.sh [gradle 인자…]
#   인자 없음 → 단위 시험 전체. 있으면 그대로 붙인다 (예: --tests 'io.github.gjaku1031.pocketop.FooTest' · --tests '*Bar*' --info).
# 새 worktree 엔 local.properties 가 없어 그냥 ./gradlew 는 "SDK location not found" 로 끝난다 — SDK 가 없다는 뜻이 아니다
#   (12-01 회고: 메인이 그걸 보고 이 VM 에 SDK 가 없다고 잘못 결론 냈다). local.properties 는 만들지 않는다 (git 밖 파일을 worktree 마다 남기지 않게).
# SDK: ANDROID_HOME → ANDROID_SDK_ROOT → 알려진 자리(/opt/android-sdk-arm64/sdk = arm64 runner 의 것, tools/ci/setup-sdk-arm64.sh,
#   $HOME/Android/Sdk, /opt/android-sdk, /usr/lib/android-sdk) 순서. 그 SDK 옆에 jdk/·aapt2/aapt2 가 있으면(setup-sdk-arm64.sh 꼴)
#   JAVA_HOME(없을 때)과 aarch64 용 aapt2 를 같이 잡는다.
set -euo pipefail
die() { echo "unit-test.sh: $*" >&2; exit 1; }
root=$(cd "$(dirname "$0")/../.." && pwd)

is_sdk() { [ -n "$1" ] && [ -d "$1/platforms" ]; }
if [ -n "${ANDROID_HOME:-}" ] && ! is_sdk "$ANDROID_HOME"; then die "ANDROID_HOME=$ANDROID_HOME 에 platforms/ 가 없음 — SDK 폴더가 맞는지 확인"; fi
sdk=
for c in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" /opt/android-sdk-arm64/sdk "$HOME/Android/Sdk" /opt/android-sdk /usr/lib/android-sdk; do
  if is_sdk "$c"; then sdk=$c; break; fi
done
[ -n "$sdk" ] || die "Android SDK 를 못 찾음 (ANDROID_HOME·ANDROID_SDK_ROOT 가 비었거나 platforms/ 없음, 알려진 자리에도 없음).
  ANDROID_HOME=<SDK 폴더> 로 주거나, aarch64 리눅스면 tools/ci/setup-sdk-arm64.sh <설치 폴더> 로 꾸린다."
export ANDROID_HOME=$sdk ANDROID_SDK_ROOT=$sdk
up=$(dirname "$sdk")
if [ -z "${JAVA_HOME:-}" ] && [ -x "$up/jdk/bin/java" ]; then export JAVA_HOME=$up/jdk; fi
if [ -n "${JAVA_HOME:-}" ]; then export PATH=$JAVA_HOME/bin:$PATH; fi
command -v java >/dev/null || die "java 를 못 찾음 — JDK 21 을 JAVA_HOME 으로 주세요"
# aarch64 호스트: Google 의 aapt2 는 x86_64 전용 → setup-sdk-arm64.sh 가 qemu 로 감싼 aapt2 를 쓴다 (runner .env 와 같은 값)
if [ "$(uname -m)" = aarch64 ] && [ -x "$up/aapt2/aapt2" ] && [[ ${GRADLE_OPTS:-} != *aapt2FromMavenOverride* ]]; then
  export GRADLE_OPTS="${GRADLE_OPTS:+$GRADLE_OPTS }-Dorg.gradle.project.android.aapt2FromMavenOverride=$up/aapt2/aapt2"
fi
echo "unit-test.sh: SDK $sdk, JDK ${JAVA_HOME:-$(command -v java)}" >&2
cd "$root/android"
exec ./gradlew :app:testDebugUnitTest "$@"
