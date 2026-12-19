#!/bin/bash
# build 워크플로의 preflight job 이 이 실행에서 무엇을 돌릴지 정한다 (ci-quick). 답은 GITHUB_OUTPUT 꼴(이름=값) 줄로 표준 출력에.
#
# usage: tools/ci/ci-plan.sh paths <바탕 커밋> <끝 커밋>   바뀐 파일로 무엇을 돌릴지: engine= kwin= ext_tools= apk= (true|false)
#                                                         apk 는 PR 에서 APK 를 끝까지 묶을지다 (아니면 컴파일·단위 시험·lint 만, android job).
#                                                         main·태그 push 는 워크플로가 apk=true 로 덮는다.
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

# 확장 엔진 시험(ext-engine job, tools/rootfs/ext-engine-test.sh)이 읽는 것: 엔진, 예제·우리 확장, 규격 검사, 컨테이너
engine_path() {
  case $1 in
    extensions/*|guest/rootfs/usr/local/lib/pocketop/ext_engine.py|guest/assets/linux/pocketop-ext) return 0 ;;
    tools/rootfs/ext-engine-test.sh|tools/rootfs/ext_*|tools/ci/ext-manifest-check.py) return 0 ;;
    tools/guest-bin/cross-run.sh|tools/guest-bin/cross-setup.sh) return 0 ;;
  esac
  return 1
}

# KWin 이 죽은 데스크탑 시험(kwin-death job): plasma-container/kwin-death.sh 가 까는 게스트 스크립트 둘과 컨테이너
kwin_path() {
  case $1 in
    guest/assets/linux/pocketop-desktop.sh|guest/assets/linux/pocketop-kwin.sh) return 0 ;;
    tools/rootfs/kwin-death-test.sh|tools/rootfs/plasma-container/*) return 0 ;;
    tools/guest-bin/cross-run.sh|tools/guest-bin/cross-setup.sh) return 0 ;;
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

# APK 를 끝까지 묶어야만 드러나는 것 (apk job): 빌드 스크립트·gradle(assets 를 만드는 guestAssets·legalAssets·copyExtensionSchema 도 여기),
# 네이티브(NDK·CMake), APK 에 들어가는 훅 바이너리, 라이선스(legal-check 가 APK 를 본다), debug 에만 있는 것, release 종류만의 시험,
# APK 를 보는 검사와 판 번호. Java·리소스·매니페스트는 PR 의 android job 이 컴파일로 잡는다.
# assets 의 내용만 바뀐 것(guest/rootfs·guest/assets 의 스크립트, src/main/assets 의 글)은 묶어도 더 드러나는 것이 없어 넣지 않는다:
# 게스트 파일 이름 규칙(. 이나 _ 로 시작하면 aapt 가 뺌)은 android job 이 :app:guestAssets 를 돌려 잡는다
apk_path() {
  case $1 in
    android/build.gradle|android/*/build.gradle|android/settings.gradle|android/gradle.properties|android/gradlew*|android/gradle/*) return 0 ;;
    android/app/src/main/cpp/*|android/moonlight/src/main/jni/*|android/third_party/*) return 0 ;;
    android/app/src/debug/*|android/app/src/testRelease/*|android/*/proguard*) return 0 ;;
    tools/guest-bin/*|tools/hook-build/*|guest/libpocketopgpu/*|extensions/schema/*) return 0 ;;
    LICENSE*|NOTICE*|COPYING*|licenses/*|*/LICENSE|*/LICENSE.*|*/LICENSE-*|*/COPYING|*/COPYING.*|*/NOTICE|*/NOTICE.txt|*OFL*.txt|*THIRD_PARTY_NOTICES*) return 0 ;;
    tools/ci/legal-check.py|tools/ci/release-apk-check.py|tools/ci/apk-align-check.py|tools/ci/version-code.sh|tools/ci/version-name.sh) return 0 ;;
  esac
  return 1
}

# 무엇을 돌릴지 정하는 것 자신: 고치면 job 정의나 경로 목록이 바뀌었을 수 있어 모두 돌린다
plan_path() {
  case $1 in
    .github/workflows/build.yml|tools/ci/ci-plan.sh) return 0 ;;
  esac
  return 1
}

# 표준 입력의 파일 이름(한 줄에 하나)을 보고 넷을 답한다
classify() {
  local engine=false kwin=false ext_tools=false apk=false f
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    if plan_path "$f"; then
      echo "ci-plan.sh: $f 을(를) 고쳐 모두 돌린다" >&2
      all; return
    fi
    if engine_path "$f"; then engine=true; fi
    if kwin_path "$f"; then kwin=true; fi
    if ext_tools_path "$f"; then ext_tools=true; fi
    if apk_path "$f"; then apk=true; fi
  done
  printf 'engine=%s\nkwin=%s\next_tools=%s\napk=%s\n' "$engine" "$kwin" "$ext_tools" "$apk"
}

all() { printf 'engine=true\nkwin=true\next_tools=true\napk=true\n'; }

paths() {
  local base=${1:-} head=${2:?끝 커밋}
  if [[ -z $base || $base =~ ^0+$ ]] || ! git cat-file -e "$base^{commit}" 2> /dev/null; then
    echo "ci-plan.sh: 바탕 커밋을 몰라($base) 모두 돌린다" >&2
    all; return
  fi
  local files
  # 세 점: 바탕과 끝이 갈라진 뒤 끝 쪽에서 바뀐 것 (PR 이 바꾼 것. main push 는 바탕이 끝의 조상이라 두 점과 같다).
  # merge base 가 없으면(이력이 다른 force push) git 이 실패한다 → 모두
  if ! files=$(git diff --name-only "$base...$head"); then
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
  want "$(one 'README.md')" 'engine=false kwin=false ext_tools=false apk=false ' '문서만'
  want "$(one $'android/app/src/main/java/io/example/A.java\nandroid/app/src/main/res/values/strings.xml\nandroid/app/src/test/java/io/example/ATest.java\nandroid/moonlight/src/main/java/B.java')" 'engine=false kwin=false ext_tools=false apk=false ' 'Java·리소스·시험'
  want "$(one $'guest/assets/linux/pocketop-open\nguest/rootfs/etc/profile.d/x.sh\nandroid/app/src/main/assets/mcp/instructions.md')" 'engine=false kwin=false ext_tools=false apk=false ' 'assets 의 내용'
  want "$(one 'android/app/build.gradle')" 'engine=false kwin=false ext_tools=false apk=true ' 'gradle'
  want "$(one 'android/gradle/wrapper/gradle-wrapper.properties')" 'engine=false kwin=false ext_tools=false apk=true ' 'gradle wrapper'
  want "$(one 'android/app/src/main/cpp/pocketoppace/clock.c')" 'engine=false kwin=false ext_tools=false apk=true ' '네이티브'
  want "$(one 'android/moonlight/src/main/jni/moonlight-core/openssl/build.sh')" 'engine=false kwin=false ext_tools=false apk=true ' '문라이트 네이티브'
  want "$(one 'android/app/src/debug/AndroidManifest.xml')" 'engine=false kwin=false ext_tools=false apk=true ' 'debug 만'
  want "$(one 'NOTICE')" 'engine=false kwin=false ext_tools=false apk=true ' '고지'
  want "$(one 'android/third_party/x/LICENSE')" 'engine=false kwin=false ext_tools=false apk=true ' '남의 코드 라이선스'
  want "$(one 'tools/hook-build/patches/a.patch')" 'engine=false kwin=false ext_tools=false apk=true ' '훅 패치'
  want "$(one $'android/app/build.gradle\n.github/workflows/build.yml')" 'engine=true kwin=true ext_tools=true apk=true ' 'build 워크플로'
  want "$(one 'tools/ci/ci-plan.sh')" 'engine=true kwin=true ext_tools=true apk=true ' '이 스크립트'
  want "$(one '.github/workflows/ext-index.yml')" 'engine=false kwin=false ext_tools=true apk=false ' '목록 워크플로'
  want "$(one 'extensions/wine/install.sh')" 'engine=true kwin=false ext_tools=false apk=false ' '확장'
  want "$(one 'guest/rootfs/usr/local/lib/pocketop/ext_engine.py')" 'engine=true kwin=false ext_tools=false apk=false ' '엔진'
  want "$(one 'tools/rootfs/ext_wine_test.py')" 'engine=true kwin=false ext_tools=false apk=false ' '엔진 시험'
  want "$(one 'guest/assets/linux/pocketop-kwin.sh')" 'engine=false kwin=true ext_tools=false apk=false ' 'KWin 스크립트'
  want "$(one 'tools/rootfs/plasma-container/Dockerfile')" 'engine=false kwin=true ext_tools=false apk=false ' 'Plasma 컨테이너'
  want "$(one 'tools/guest-bin/cross-run.sh')" 'engine=true kwin=true ext_tools=false apk=true ' '컨테이너 도구'
  want "$(one 'extensions/schema/extension-v1.schema.json')" 'engine=true kwin=false ext_tools=true apk=true ' '확장 스키마 (앱 assets)'
  want "$(one 'tools/ci/ext-publish.sh')" 'engine=false kwin=false ext_tools=true apk=false ' '목록 도구'
  want "$(one 'extensions/index.json')" 'engine=true kwin=false ext_tools=true apk=false ' '목록'
  want "$(one 'guest/assets/linux/pocketop-desktop.sh.bak')" 'engine=false kwin=false ext_tools=false apk=false ' '이름이 비슷한 다른 파일'

  t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
  git init -q "$t/r"
  g() { git -C "$t/r" -c user.name=t -c user.email=t@example.com "$@"; }
  g commit -q --allow-empty -m 첫; base=$(g rev-parse HEAD)
  mkdir -p "$t/r/extensions/a"; : > "$t/r/extensions/a/x"; g add -A; g commit -q -m 확장
  want "$(cd "$t/r" && paths "$base" HEAD 2> /dev/null | tr '\n' ' ')" 'engine=true kwin=false ext_tools=false apk=false ' 'git diff'
  want "$(cd "$t/r" && paths 0000000000000000000000000000000000000000 HEAD 2> /dev/null | tr '\n' ' ')" 'engine=true kwin=true ext_tools=true apk=true ' '새 브랜치'
  want "$(cd "$t/r" && paths 1234567890123456789012345678901234567890 HEAD 2> /dev/null | tr '\n' ' ')" 'engine=true kwin=true ext_tools=true apk=true ' '없는 바탕'
  g checkout -q --orphan other; g rm -rq --cached . ; g commit -q --allow-empty -m 딴; other=$(g rev-parse HEAD)
  want "$(cd "$t/r" && paths "$other" "$base" 2> /dev/null | tr '\n' ' ')" 'engine=true kwin=true ext_tools=true apk=true ' 'merge base 없음'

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
