#!/bin/bash
# 앱 단위 시험을 돌린다. 아무 worktree 에서나.
# usage: tools/dev/unit-test.sh [--avf] [gradle 인자…]
#   --avf → avf 판(:app:testAvfDebugUnitTest). 없으면 지금 판(:app:testHookDebugUnitTest). src/main 을 고쳤으면 둘 다 돌린다.
#   인자 없음 → 단위 시험 전체. 있으면 그대로 붙인다 (예: --tests 'io.github.gjaku1031.pocketop.FooTest' · --tests '*Bar*' --info).
# 어디서: 저장소 밖 설정 파일 ~/.config/pocketop/build-host 가 있으면 그 빌드 PC(Windows 의 WSL, x64)로 보내 돌리고, 없으면 이 기계에서 돌린다.
#   이 기계에서 돌리려면 JDK 21 과 ANDROID_HOME(또는 android/local.properties)이 있어야 한다. aarch64 리눅스는 공식 SDK 가 없어 빌드 PC 가 필요하다.
#   설정 파일은 셸 변수 셋이다. 기기 이름은 개인 정보라 저장소에 적지 않는다:
#     BUILD_HOST=<ssh 이름>  BUILD_DISTRO=<WSL 배포판, 기본 Ubuntu-24.04>  BUILD_USER=<WSL 사용자, 기본 runner = CI runner 의 사용자>
#   빌드 PC 에 있어야 할 것: /opt/android-sdk, 그 사용자의 ~/actions-runner* 에 CI 의 setup-java 가 받아 둔 JDK 21.
# 시험하는 것은 이 worktree 의 지금 그대로다: 커밋하지 않은 변경과 새 파일도 들어간다 (.gitignore 에 걸린 것만 빠진다).
# 부를 때마다 이름이 다른 빈 폴더에서 돌아 여럿이 동시에 돌려도 섞이지 않는다. 실패한 시험은 이름·메시지·스택을 끝에 찍는다.
# 빌드 PC 가 꺼져 있으면 알리고 멈춘다 (이 기계에서 대신 돌리지 않는다).
# shellcheck disable=SC2029  # ssh 명령의 값은 일부러 이쪽에서 채운다
set -euo pipefail
die() { echo "unit-test.sh: $*" >&2; exit 1; }
root=$(cd "$(dirname "$0")/../.." && pwd)
task=testHookDebugUnitTest
if [ "${1:-}" = --avf ]; then task=testAvfDebugUnitTest; shift; fi
conf=${POCKETOP_BUILD_HOST_FILE:-$HOME/.config/pocketop/build-host}
if [ ! -e "$conf" ]; then
  echo "unit-test.sh: $conf 이 없어 이 기계에서 돌린다" >&2
  cd "$root/android"
  exec ./gradlew ":app:$task" "$@"
fi
BUILD_HOST='' BUILD_DISTRO=Ubuntu-24.04 BUILD_USER=runner
# shellcheck source=/dev/null
. "$conf"
[ -n "$BUILD_HOST" ] || die "$conf 에 BUILD_HOST 가 없음"

# 빌드 PC 의 ssh 셸은 PowerShell 이라 명령은 따옴표 없는 wsl 한 줄로만 보낸다. 파일은 scp 로 Windows 홈에 두고, wsl 은 그 폴더에서 시작한다
on_host() { ssh -o ConnectTimeout=15 "$BUILD_HOST" "$@" < /dev/null; }
in_wsl() { on_host "wsl -d $BUILD_DISTRO -u $BUILD_USER -- $*"; }
if ! in_wsl true > /dev/null 2>&1; then   # 꺼진 WSL 은 이 확인이 깨운다
  if on_host exit > /dev/null 2>&1; then
    die "$BUILD_HOST 는 켜져 있는데 WSL($BUILD_DISTRO)이 답하지 않음. 깨우기: ssh $BUILD_HOST wsl --shutdown 뒤 다시 (도는 CI 는 끊긴다)"
  fi
  die "$BUILD_HOST 에 붙지 못함 — PC 가 꺼졌거나 잠들었다. 전원을 켠 뒤(Windows 로그온까지) 다시 돌린다"
fi

id=pocketop-test-$(date +%s)-$$-$RANDOM
tmp=$(mktemp -d); running=
# shellcheck disable=SC2317,SC2329  # trap 이 부른다 (번호는 shellcheck 판마다 다르다)
cleanup() {
  # Ctrl+C 로 끊으면 그쪽 빌드도 멈춘다 (ssh 가 끊겨도 WSL 안의 프로세스는 남는다)
  [ -z "$running" ] || in_wsl "pkill -f $id.sh" > /dev/null 2>&1 || true
  in_wsl "rm -f $id.tgz $id.sh" > /dev/null 2>&1 || true
  rm -rf "$tmp"
}
trap cleanup EXIT; trap 'exit 130' INT TERM

# 지운(아직 커밋 안 한) 파일은 ls-files 에 남아 있으니 있는 것만 보낸다
(cd "$root" && git ls-files -z --cached --others --exclude-standard | while IFS= read -r -d '' f; do
  if [ -e "$f" ] || [ -L "$f" ]; then printf '%s\0' "$f"; fi
done | tar --null -T - -czf "$tmp/$id.tgz")
args=; [ $# -eq 0 ] || printf -v args ' %q' "$@"
cat > "$tmp/$id.sh" <<EOF
#!/bin/bash
set -euo pipefail
win=\$PWD; base=~/localbuild; d=\$base/$id
trap 'rm -rf "\$d"' EXIT; trap 'exit 143' TERM HUP
mkdir -p "\$d"
find "\$base" -mindepth 1 -maxdepth 1 -name 'pocketop-*' -mmin +1440 -exec rm -rf {} +   # 전원이 꺼져 못 지운 것
tar -xzf "\$win/$id.tgz" -C "\$d"
# CI 와 같은 JDK: setup-java 가 runner 의 도구 캐시에 둔 JDK 21 가운데 가장 새 것
JAVA_HOME=\$(ls -d ~/actions-runner*/_work/_tool/Java_Temurin-Hotspot_jdk/21*/x64 | sort -V | tail -1)
export JAVA_HOME ANDROID_HOME=/opt/android-sdk ANDROID_SDK_ROOT=/opt/android-sdk
cd "\$d/android"
# --build-cache: 컴파일은 지난 결과를 다시 쓰되, --rerun 으로 시험은 늘 새로 돌린다
rc=0; ./gradlew :app:$task --rerun$args --no-daemon --build-cache --console=plain || rc=\$?
[ \$rc = 0 ] || python3 -I ../tools/dev/junit-failures.py app/build/test-results/$task
exit \$rc
EOF
echo "unit-test.sh: $BUILD_HOST 에서 시험 ($root 의 지금 파일 그대로)" >&2
scp -q "$tmp/$id.tgz" "$tmp/$id.sh" "$BUILD_HOST:" || die "$BUILD_HOST 로 보내지 못함"
running=1; rc=0
# wsl.exe 의 자기 글은 UTF-16 이라 NUL 이 섞인다
in_wsl "bash $id.sh" 2>&1 | tr -d '\0' || rc=$?
running=
exit "$rc"
