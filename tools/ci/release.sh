#!/bin/bash
# CI 빌드 APK 와 그 소스 묶음(#9, source-bundle.sh)을 GitHub Release 로 올리고(publish), 오래된 build-* 릴리스를 지운다(prune) (#5).
# build 워크플로의 publish 잡이 부른다. 직접 돌릴 일은 없지만, 돌리면 실제 릴리스가 바뀐다.
#
# usage: tools/ci/release.sh publish <apk> <소스 묶음.tar.gz>   필요한 env: CODE(=versionCode, tools/ci/version-code.sh), GITHUB_SHA, GH_REPO·GH_TOKEN
#                                            TEST_TAG 가 있으면 그 태그로 시험 릴리스(prerelease, latest 아님)
#        tools/ci/release.sh prune           build-* 를 번호 큰 순으로 KEEP 개만 남긴다
#        tools/ci/release.sh --selftest      릴리스 목록 jq 식을 가짜 목록에, publish 를 가짜 gh 로 돌려 본다 (네트워크 없이, CI)
#
# 릴리스는 개발판 build-<versionCode> (main 빌드) 하나뿐이다. 안정판 v<판> 은 #303 에서 없앴다 (ADR-0026).
# Deck 은 릴리스 목록에서 build-* 중 본문 첫 줄(versionCode: N)이 가장 큰 것을 고른다 (update/Release.pick).
set -euo pipefail

PREFIX=build-   # 개발판 릴리스 태그 접두사
KEEP=20         # 남길 build-* 릴리스 개수
# gh release list --json 에 거는 jq 식 (selftest 가 같은 식을 jq 로 돌린다)
NUMBERS_JQ=".[] | select((.isDraft | not) and (.tagName | test(\"^${PREFIX}[0-9]+\$\"))) | .tagName | ltrimstr(\"${PREFIX}\")"

# 개발판 릴리스(초안 아님, prerelease 여도)의 번호를 한 줄에 하나씩. test-* 는 태그 모양이 달라 빠진다
release_numbers() {
  gh release list --limit 200 --json tagName,isDraft -q "$NUMBERS_JQ"
}

publish() {
  local apk=$1 bundle=$2
  # GPL-3.0 6조: 바이너리만 올리지 않는다
  [ -s "$bundle" ] || { echo "release.sh: 소스 묶음이 없음: $bundle" >&2; exit 1; }
  : "${CODE:?}" "${GITHUB_SHA:?}"
  [[ $CODE =~ ^[0-9]+$ ]] || { echo "release.sh: CODE 가 숫자가 아님: $CODE" >&2; exit 1; }
  local short=${GITHUB_SHA:0:7} tag latest name=${GITHUB_SHA:0:7}
  local -a flags
  if [ -n "${TEST_TAG:-}" ]; then
    [[ $TEST_TAG =~ ^test-[A-Za-z0-9._-]+$ ]] || { echo "release.sh: 시험 태그는 test-* 만 (받은 값: $TEST_TAG)" >&2; exit 1; }
    tag=$TEST_TAG; flags=(--prerelease --latest=false)
  else
    tag=$PREFIX$CODE
  fi

  # publish 잡만 다시 실행(re-run)하면 apk 잡의 versionCode·태그가 같다 → 자산 둘까지 올라간 릴리스가 있으면 건너뛴다.
  # 초안이거나 자산 업로드 중에 끊겨 APK 나 소스 묶음이 없는 릴리스는 지우고 다시 만든다
  local state draft count
  if state=$(gh release view "$tag" --json isDraft,assets -q '"\(.isDraft) \(.assets | length)"' 2>/dev/null); then
    read -r draft count <<< "$state"
    if [ "$draft" = false ] && [ "$count" -ge 2 ]; then echo "이미 있음: $tag"; return 0; fi
    echo "불완전한 릴리스(초안 $draft, 자산 $count개) → 지우고 다시: $tag"
    gh release delete "$tag" --yes --cleanup-tag
  fi

  # 프로세스 치환(< <(...))의 실패는 set -e 가 못 잡는다 → 먼저 변수로 받아, 목록을 못 읽으면 멈춘다
  # (빈 목록으로 착각하면 latest 판단과 커밋 목록이 틀어진다)
  local listed
  listed=$(release_numbers) || { echo "release.sh: 릴리스 목록을 읽지 못함" >&2; exit 1; }
  local -a nums=()
  [ -z "$listed" ] || mapfile -t nums < <(sort -n <<< "$listed")
  if [ -z "${TEST_TAG:-}" ]; then
    # 옛 run 을 다시 돌려도 latest 가 뒤로 가지 않게, 가장 큰 번호일 때만 latest
    latest=true
    if [ ${#nums[@]} -gt 0 ] && [ "${nums[-1]}" -gt "$CODE" ]; then latest=false; fi
    flags=(--latest="$latest")
  fi

  # 커밋 목록: 이 번호보다 작은 가장 큰 build-* 이후. 없거나 지금 이력에 없으면 최근 20개
  local prev="" n since="최근 20개"
  for n in "${nums[@]}"; do if [ "$n" -lt "$CODE" ]; then prev=$PREFIX$n; fi; done
  local -a range=(-20 "$GITHUB_SHA")
  if [ -n "$prev" ] && git merge-base --is-ancestor "$prev" "$GITHUB_SHA" 2>/dev/null; then
    range=("$prev..$GITHUB_SHA"); since="$prev 이후"
  fi

  local dir notes asset source
  dir=$(mktemp -d); notes=$dir/notes.md; asset=$dir/deck-$CODE.apk; source=$dir/pocketop-$CODE-source.tar.gz
  {
    echo "versionCode: $CODE"
    echo "versionName: $name"
    echo
    echo "## 커밋 ($since)"
    git log --format='- %s (%h)' "${range[@]}"
    echo
    echo "## 소스"
    echo "이 APK 를 만든 소스(커밋 $GITHUB_SHA, 묶은 라이브러리 포함): pocketop-$CODE-source.tar.gz"
  } > "$notes"
  cat "$notes"
  cp "$apk" "$asset"; cp "$bundle" "$source"
  local title="Pocketop $CODE ($short)"
  gh release create "$tag" "$asset" "$source" --target "$GITHUB_SHA" \
    --title "$title" --notes-file "$notes" "${flags[@]}"
  gh release view "$tag" --json tagName,name,isPrerelease,assets -q '{tagName,name,isPrerelease,assets:[.assets[].name]}'
}

prune() {
  local t
  release_numbers | sort -rn | tail -n +$((KEEP + 1)) | while read -r t; do
    echo "지움: $PREFIX$t"
    gh release delete "$PREFIX$t" --yes --cleanup-tag
  done
}

selftest() {
  local list got
  list='[{"tagName":"build-480800","isDraft":false,"isPrerelease":false},{"tagName":"build-12","isDraft":true,"isPrerelease":false},
         {"tagName":"test-261","isDraft":false,"isPrerelease":true},{"tagName":"v0.1.0","isDraft":false,"isPrerelease":false},
         {"tagName":"v0.2.0-rc.1","isDraft":false,"isPrerelease":true},{"tagName":"v1.2","isDraft":false,"isPrerelease":false},
         {"tagName":"vx.1","isDraft":false,"isPrerelease":false},{"tagName":"v1x2","isDraft":false,"isPrerelease":false}]'
  got=$(jq -r "$NUMBERS_JQ" <<<"$list" | paste -sd ' ' -)
  [ "$got" = 480800 ] || { echo "selftest: 개발판 번호는 초안·test-*·옛 v* 를 빼고 480800 만 (받은 값 '$got')" >&2; exit 1; }

  # publish: 가짜 gh 로. 자산 둘이 같이 올라가는지, 묶음이 없으면 아무것도 하지 않는지, 반쪽 릴리스를 다시 만드는지
  local tmp; tmp=$(mktemp -d); echo apk > "$tmp/a.apk"; echo src > "$tmp/s.tar.gz"
  export CODE=480801 GITHUB_SHA; GITHUB_SHA=$(git rev-parse HEAD); unset TEST_TAG
  gh() {
    echo "$*" >> "$tmp/calls"
    case "$1 $2" in
      'release view') if [ -s "$tmp/state" ]; then cat "$tmp/state"; else return 1; fi ;;
      'release create') : > "$tmp/state" ;;
    esac
  }
  run() { : > "$tmp/calls"; (publish "$@") > "$tmp/out" 2>&1; }
  ! run "$tmp/a.apk" "$tmp/none" || { echo "selftest: 소스 묶음이 없는데 올렸다" >&2; exit 1; }
  [ ! -s "$tmp/calls" ] || { echo "selftest: 소스 묶음이 없는데 gh 를 불렀다" >&2; exit 1; }
  # view 는 처음에는 없음(1), 마지막 확인에서는 그냥 빈 답이라 실패해도 된다
  run "$tmp/a.apk" "$tmp/s.tar.gz" || true
  grep -qE '^release create build-480801 [^ ]+/deck-480801\.apk [^ ]+/pocketop-480801-source\.tar\.gz --target' "$tmp/calls" \
    || { echo "selftest: APK 와 소스 묶음을 같이 올리지 않았다" >&2; cat "$tmp/calls" "$tmp/out" >&2; exit 1; }
  echo 'false 1' > "$tmp/state"; run "$tmp/a.apk" "$tmp/s.tar.gz" || true
  grep -q '^release delete build-480801' "$tmp/calls" || { echo "selftest: 자산이 하나뿐인 릴리스를 그대로 뒀다" >&2; exit 1; }
  echo 'false 2' > "$tmp/state"; run "$tmp/a.apk" "$tmp/s.tar.gz"
  ! grep -qE '^release (create|delete)' "$tmp/calls" || { echo "selftest: 이미 있는 릴리스를 건드렸다" >&2; exit 1; }
  rm -rf "$tmp"; unset -f gh run
  echo "release.sh selftest 통과"
}

case "${1:-}" in
  --selftest) selftest ;;
  publish) [ $# -eq 3 ] || { echo "usage: release.sh publish <apk> <소스 묶음>" >&2; exit 1; }; publish "$2" "$3" ;;
  prune) prune ;;
  *) echo "usage: release.sh publish <apk> <소스 묶음> | prune | --selftest" >&2; exit 1 ;;
esac
