#!/bin/bash
# build 워크플로의 preflight job 이 이 실행에서 무엇을 돌릴지 정한다 (ci-quick). 답은 GITHUB_OUTPUT 꼴(이름=값) 줄로 표준 출력에.
#
# usage: tools/ci/ci-plan.sh paths <바탕 커밋> <끝 커밋>   PR(빠른 층)에서 바뀐 파일로 무엇을 더 돌릴지: full= native= ext_tools= (true|false)
#                                                         full: 느린 층 전부(APK 묶기·훅·KWin). native: android job 이 네이티브(NDK·CMake)도 컴파일할지.
#                                                         ext_tools: 확장 목록 도구 시험.
#                                                         느린 층(손 실행)·릴리스 층(main·태그)은 워크플로가 모두 true 로 둔다.
#                                                         바탕을 모르면(빈 값, 0000…, 저장소에 없음) 모두 true
#        tools/ci/ci-plan.sh all                         모두 true (손으로 돌린 실행, 시험을 다 도는 태그)
#        tools/ci/ci-plan.sh main-run <커밋>             태그 실행: 같은 커밋의 main push build 가 끝나기를 기다려 tests= 를 답한다.
#                                                         초록이면 false(시험은 main 에서 돌았다), 실패·취소·없음·시간 초과면 true(태그에서 다 돈다).
#                                                         필요한 env: GH_REPO·GH_TOKEN (actions: read). 기다리는 동안 self-hosted 기계를 잡지 않게
#                                                         preflight 는 태그에서 GitHub 호스트 runner 에서 돈다
#        tools/ci/ci-plan.sh --selftest                  경로 고르기와 main-run 을 가짜 gh 로 (네트워크 없이, 1초)
#
# 경로 목록을 고칠 때: 그 시험이 읽는 파일이 빠지면 그 파일만 고친 PR 에서 시험이 돌지 않는다. 시험 스크립트의 /repo/… 와 import 를 본다.
# 판단할 수 없으면(바탕을 모름, merge base 없음, 이 스크립트나 build.yml 을 고침) 늘 모두 돌리는 쪽으로 넘어진다.
set -euo pipefail

# CI 의 세 층 (build.yml 머리): PR 은 빠른 층이라 APK 묶기·훅·KWin 시험을 돌지 않고, 손 실행(느린 층)과 main·태그(릴리스 층)가 돈다.
# 확장 엔진 시험(ext-engine)은 어느 층에서도 저절로 돌지 않는다 (손 실행의 입력 ext_engine, 0.6.0 에서 지울 코드, 사용자 12-20).

# 네이티브를 컴파일해야 드러나는 것 (PR 의 android job 이 :app:mergeDebugNativeLibs 를 더한다): C/C++·JNI, 남의 코드, CMake 를 부르는 gradle 설정
native_path() {
  case $1 in
    android/app/src/main/cpp/*|android/moonlight/src/main/jni/*|android/third_party/*) return 0 ;;
    android/build.gradle|android/*/build.gradle|android/settings.gradle|android/gradle.properties|android/gradlew*|android/gradle/*) return 0 ;;
  esac
  return 1
}

# 확장 목록 도구의 시험(shellcheck job 의 ext-index-test.py·ext-publish-test.sh)이 읽는 것.
# ext-publish-test.sh 는 ext-index.yml 의 run: 에 ${{ }} 를 끼우지 않았는지(셸 주입)도 본다: 서명 키를 쓰는 워크플로라 빠지면 안 된다
ext_tools_path() {
  case $1 in
    tools/ci/ext-*|tools/ci/minisign.sh|tools/ci/osi-licenses.txt|extensions/index.json|extensions/schema/*) return 0 ;;
    .github/workflows/ext-index.yml) return 0 ;;
  esac
  return 1
}

# 무엇을 돌릴지 정하는 것 자신: 고치면 job 정의나 경로 목록이 바뀌었을 수 있어 PR 에서도 느린 층까지 모두 돌린다
plan_path() {
  case $1 in
    .github/workflows/build.yml|tools/ci/ci-plan.sh) return 0 ;;
  esac
  return 1
}

# 표준 입력의 파일 이름(한 줄에 하나)을 보고 셋을 답한다
classify() {
  local native=false ext_tools=false f
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    # quotePath=false 여도 git 은 줄바꿈·따옴표·역빗금이 든 이름을 "…" 로 싼다: 무엇인지 모르니 모두
    if [[ $f == '"'* ]]; then
      echo "ci-plan.sh: 이름을 읽을 수 없는 파일($f) → 모두 돌린다" >&2
      all; return
    fi
    if plan_path "$f"; then
      echo "ci-plan.sh: $f 을(를) 고쳐 모두 돌린다" >&2
      all; return
    fi
    if native_path "$f"; then native=true; fi
    if ext_tools_path "$f"; then ext_tools=true; fi
  done
  printf 'full=false\nnative=%s\next_tools=%s\n' "$native" "$ext_tools"
}

all() { printf 'full=true\nnative=true\next_tools=true\n'; }

paths() {
  local base=${1:-} head=${2:?끝 커밋}
  if [[ -z $base || $base =~ ^0+$ ]] || ! git cat-file -e "$base^{commit}" 2> /dev/null; then
    echo "ci-plan.sh: 바탕 커밋을 몰라($base) 모두 돌린다" >&2
    all; return
  fi
  local files
  # 세 점: 바탕과 끝이 갈라진 뒤 끝 쪽에서 바뀐 것 (PR 이 바꾼 것. main push 는 바탕이 끝의 조상이라 두 점과 같다).
  # merge base 가 없으면(이력이 다른 force push) git 이 실패한다 → 모두.
  # core.quotePath=false: 한글 같은 비ASCII 이름을 8진수와 따옴표로 싸지 않고 그대로 (그래야 경로 목록에 맞는다)
  if ! files=$(git -c core.quotePath=false diff --name-only "$base...$head"); then
    echo "ci-plan.sh: $base...$head 의 바뀐 파일을 못 셈 → 모두 돌린다" >&2
    all; return
  fi
  echo "ci-plan.sh: 바뀐 파일 $(printf '%s' "$files" | grep -c . || true)개 ($base...$head)" >&2
  printf '%s\n' "$files" | classify
}

# 같은 커밋의 main push build 실행들. 한 줄에 "status conclusion"
main_runs() {
  gh api "repos/${GH_REPO:?}/actions/workflows/build.yml/runs?head_sha=$1&event=push&branch=main&per_page=20" \
    --jq '.workflow_runs[] | "\(.status) \(.conclusion // "-")"'
}

main_run() {
  local sha=${1:?커밋} poll=${CI_PLAN_POLL:-30} none_wait=${CI_PLAN_NONE_WAIT:-180} limit=${CI_PLAN_LIMIT:-5400}
  local start=$SECONDS runs
  while :; do
    runs=$(main_runs "$sha") || { echo "ci-plan.sh: 실행 목록을 못 읽음 → 태그에서 시험을 다 돈다" >&2; echo tests=true; return; }
    if grep -qx 'completed success' <<< "$runs"; then
      echo "ci-plan.sh: main 의 build 가 이 커밋($sha)에서 초록 → 태그에서는 시험을 건너뛴다" >&2
      echo tests=false; return
    fi
    if (( SECONDS - start >= limit )); then
      echo "ci-plan.sh: main 의 build 를 $((limit / 60))분 기다렸다 → 태그에서 시험을 다 돈다" >&2
      echo tests=true; return
    fi
    if [ -z "$runs" ] && (( SECONDS - start < none_wait )); then
      # 태그를 main 과 같이 올리면 main 실행이 몇 초 늦게 생긴다
      echo "ci-plan.sh: main 의 build 실행이 아직 없음" >&2
    elif [ -n "$runs" ] && grep -qv '^completed ' <<< "$runs"; then
      echo "ci-plan.sh: main 의 build 가 아직 돈다: $(tr '\n' ',' <<< "$runs")" >&2
    else
      echo "ci-plan.sh: main 의 build 에 초록이 없음(${runs:-실행 없음}) → 태그에서 시험을 다 돈다" >&2
      echo tests=true; return
    fi
    sleep "$poll"
  done
}

selftest() (
  fail() { echo "selftest: $*" >&2; exit 1; }
  want() { [ "$1" = "$2" ] || fail "$3: 바란 것 '$2', 받은 것 '$1'"; }
  one() { classify <<< "$1" 2> /dev/null | tr '\n' ' '; }
  want "$(one 'README.md')" 'full=false native=false ext_tools=false ' '문서만'
  want "$(one $'android/app/src/main/java/io/example/A.java\nandroid/app/src/main/res/values/strings.xml\nandroid/app/src/test/java/io/example/ATest.java\nandroid/moonlight/src/main/java/B.java')" 'full=false native=false ext_tools=false ' 'Java·리소스·시험'
  want "$(one $'guest/assets/linux/pocketop-open\nguest/rootfs/etc/profile.d/x.sh\nandroid/app/src/main/assets/mcp/instructions.md')" 'full=false native=false ext_tools=false ' 'assets 의 내용'
  want "$(one $'tools/hook-build/patches/a.patch\ntools/guest-bin/build.sh\nguest/libpocketopgpu/drm.c')" 'full=false native=false ext_tools=false ' '훅 (느린 층이 본다)'
  want "$(one $'guest/assets/linux/pocketop-kwin.sh\ntools/rootfs/plasma-container/Dockerfile')" 'full=false native=false ext_tools=false ' 'KWin (느린 층이 본다)'
  want "$(one $'guest/rootfs/usr/local/lib/pocketop/ext_engine.py\nextensions/wine/install.sh\ntools/rootfs/ext_wine_test.py')" 'full=false native=false ext_tools=false ' '확장 엔진 (손으로만)'
  want "$(one 'android/app/src/main/cpp/pocketoppace/clock.c')" 'full=false native=true ext_tools=false ' '네이티브'
  want "$(one 'android/app/src/main/cpp/CMakeLists.txt')" 'full=false native=true ext_tools=false ' 'CMake'
  want "$(one 'android/moonlight/src/main/jni/moonlight-core/openssl/build.sh')" 'full=false native=true ext_tools=false ' '문라이트 네이티브'
  want "$(one 'android/third_party/x/LICENSE')" 'full=false native=true ext_tools=false ' '남의 코드'
  want "$(one 'android/app/build.gradle')" 'full=false native=true ext_tools=false ' 'gradle'
  want "$(one 'android/gradle/wrapper/gradle-wrapper.properties')" 'full=false native=true ext_tools=false ' 'gradle wrapper'
  want "$(one $'android/app/build.gradle\n.github/workflows/build.yml')" 'full=true native=true ext_tools=true ' 'build 워크플로'
  want "$(one 'tools/ci/ci-plan.sh')" 'full=true native=true ext_tools=true ' '이 스크립트'
  want "$(one '.github/workflows/ext-index.yml')" 'full=false native=false ext_tools=true ' '목록 워크플로'
  want "$(one 'extensions/schema/extension-v1.schema.json')" 'full=false native=false ext_tools=true ' '확장 스키마'
  want "$(one 'tools/ci/ext-publish.sh')" 'full=false native=false ext_tools=true ' '목록 도구'
  want "$(one 'extensions/index.json')" 'full=false native=false ext_tools=true ' '목록'
  want "$(one '"android/app/src/main/cpp/a\nb.c"')" 'full=true native=true ext_tools=true ' '따옴표로 싼 이름'
  want "$(one 'android/app/src/main/cpp.txt')" 'full=false native=false ext_tools=false ' '이름이 비슷한 다른 파일'

  t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
  git init -q "$t/r"
  g() { git -C "$t/r" -c user.name=t -c user.email=t@example.com "$@"; }
  g commit -q --allow-empty -m 첫; base=$(g rev-parse HEAD)
  mkdir -p "$t/r/android/app/src/main/cpp"; : > "$t/r/android/app/src/main/cpp/x.c"; g add -A; g commit -q -m 네이티브
  want "$(cd "$t/r" && paths "$base" HEAD 2> /dev/null | tr '\n' ' ')" 'full=false native=true ext_tools=false ' 'git diff'
  b2=$(g rev-parse HEAD); : > "$t/r/android/app/src/main/cpp/한글.c"; g add -A; g commit -q -m 한글
  want "$(cd "$t/r" && paths "$b2" HEAD 2> /dev/null | tr '\n' ' ')" 'full=false native=true ext_tools=false ' 'git diff 한글 이름'
  b2=$(g rev-parse HEAD); : > "$t/r/README"$'\n'"x"; g add -A; g commit -q -m 줄바꿈
  want "$(cd "$t/r" && paths "$b2" HEAD 2> /dev/null | tr '\n' ' ')" 'full=true native=true ext_tools=true ' 'git diff 줄바꿈 이름'
  want "$(cd "$t/r" && paths 0000000000000000000000000000000000000000 HEAD 2> /dev/null | tr '\n' ' ')" 'full=true native=true ext_tools=true ' '새 브랜치'
  want "$(cd "$t/r" && paths 1234567890123456789012345678901234567890 HEAD 2> /dev/null | tr '\n' ' ')" 'full=true native=true ext_tools=true ' '없는 바탕'
  g checkout -q --orphan other; g rm -rq --cached . ; g commit -q --allow-empty -m 딴; other=$(g rev-parse HEAD)
  want "$(cd "$t/r" && paths "$other" "$base" 2> /dev/null | tr '\n' ' ')" 'full=true native=true ext_tools=true ' 'merge base 없음'

  # main-run: 가짜 gh 가 차례로 답한다 (파일 한 줄 = 한 번의 답, 줄 안의 | 는 줄바꿈)
  export GH_REPO=example/repo CI_PLAN_POLL=0 CI_PLAN_NONE_WAIT=0 CI_PLAN_LIMIT=100
  gh() { local n; n=$(cat "$t/n" 2> /dev/null || echo 1); echo $((n + 1)) > "$t/n"; sed -n "${n}p" "$t/answers" | tr '|' '\n' | sed '/^$/d'; }
  ask() { printf '%s\n' "$@" > "$t/answers"; rm -f "$t/n"; main_run abc 2> /dev/null; }
  want "$(ask 'completed success')" tests=false '초록'
  want "$(ask 'in_progress -' 'queued -' 'completed success')" tests=false '도는 것을 기다림'
  want "$(ask 'completed failure')" tests=true '빨강'
  want "$(ask 'completed cancelled|in_progress -' 'completed cancelled|completed success')" tests=false '다시 돈 것'
  want "$(ask '')" tests=true '실행 없음'
  want "$(CI_PLAN_LIMIT=0 ask 'in_progress -')" tests=true '시간 초과'
  echo "ci-plan.sh selftest: ok"
)

case ${1:-} in
  paths) shift; paths "$@" ;;
  all) all ;;
  main-run) shift; main_run "$@" ;;
  --selftest) selftest ;;
  *) sed -n '3,9s/^# //p' "$0" >&2; exit 2 ;;
esac
