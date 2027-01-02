#!/bin/bash
# CI 빌드 APK 와 그 소스 묶음(#9, source-bundle.sh)을 GitHub Release 로 올리고(publish), 오래된 build-* 릴리스를 지운다(prune) (#5).
# build 와 avf-release 워크플로의 publish 잡이 부른다. 직접 돌릴 일은 없지만, 돌리면 실제 릴리스가 바뀐다 (DRY_RUN=1 이면 만들기 바로 앞에서 멈춘다).
#
# usage: tools/ci/release.sh publish <apk> <소스 묶음.tar.gz>   필요한 env: CODE(=versionCode, tools/ci/version-code.sh), NAME(=판 이름, tools/ci/version-name.sh),
#                                            GITHUB_SHA, GH_REPO·GH_TOKEN. STABLE_TAG 가 있으면 안정판, TEST_TAG 가 있으면 시험 릴리스,
#                                            AVF_TAG 가 있으면 avf 판 (aapt2 와 apksigner 가 있어야 한다: $ANDROID_HOME/build-tools)
#        tools/ci/release.sh avf-next        다음 avf 판의 태그 (읽기만)
#        tools/ci/release.sh avf-check       AVF_TAG 를 CODE 로 내도 되는지 (읽기만)
#        tools/ci/release.sh prune           build-* 를 번호 큰 순으로 KEEP 개만 남긴다
#        tools/ci/release.sh --selftest      릴리스 목록 jq 식을 가짜 목록에, publish 를 가짜 gh 로 돌려 본다 (네트워크 없이, CI)
#
# 채널 둘 (#28, ADR-0039). 앱은 본문의 첫 두 줄(versionCode: N, versionName: 이름)과 아래 자산 이름을 읽는다 (update/Release).
#   개발판 build-<versionCode>: main 빌드. 늘 prerelease 라 GitHub 의 latest 가 되지 않는다. 자산 pocketop-<versionCode>.apk
#   안정판 vX.Y.Z: 그 태그의 빌드. latest 는 안정판만 갖는다 (앱이 releases/latest 로 묻는다). 자산 pocketop-X.Y.Z.apk. 지우지 않는다
#   avf 판 avf-N: 우분투가 가상 머신에서 도는 앱(앱 ID 가 다르다). 늘 prerelease 이고 latest 가 아니다. 자산 pocketop-avf-N.apk. 지우지 않는다.
#     본문의 셋째 줄 "oldestDisk: N" 은 이 판이 이어 쓰는 가장 옛 디스크의 꼴이고 APK 에서 읽는다
# 어느 쪽이든 APK 옆에 pocketop-<번호나 판>-source.tar.gz 를 같이 올린다 (GPL-3.0 의 대응 소스)
set -euo pipefail

PREFIX=build-   # 개발판 릴리스 태그 접두사
KEEP=20         # 남길 build-* 릴리스 개수
# gh release list --json 에 거는 jq 식 (selftest 가 같은 식을 jq 로 돌린다)
NUMBERS_JQ=".[] | select((.isDraft | not) and (.tagName | test(\"^${PREFIX}[0-9]+\$\"))) | .tagName | ltrimstr(\"${PREFIX}\")"

# 안정판의 번호 X.Y.Z 를 한 줄에 하나씩
STABLE_JQ='.[] | select((.isDraft | not) and (.isPrerelease | not) and (.tagName | test("^v[0-9]+[.][0-9]+[.][0-9]+$"))) | .tagName | ltrimstr("v")'

# 나온 avf 판의 번호를 한 줄에 하나씩
AVF_JQ='.[] | select((.isDraft | not) and (.tagName | test("^avf-[1-9][0-9]*$"))) | .tagName | ltrimstr("avf-")'

# 개발판 릴리스(초안 아님, prerelease 여도)의 번호를 한 줄에 하나씩. test-* 는 태그 모양이 달라 빠진다
release_numbers() {
  gh release list --limit 200 --json tagName,isDraft -q "$NUMBERS_JQ"
}

# ---- avf 판 ----
avf_numbers() { gh release list --limit 200 --json tagName,isDraft -q "$AVF_JQ" | sort -n; }

avf_next() { local top; top=$(avf_numbers | tail -n 1); echo "avf-$((${top:-0} + 1))"; }

# 나온 것보다 새것만 낸다: 번호나 versionCode 가 낮으면 앱이 새 버전으로 보지 않거나 덮어 깔리지 않는다. 앞 avf 판의 번호를 $avf_prev 에 (없으면 빈 것)
avf_check() {
  : "${CODE:?}" "${AVF_TAG:?}"
  [[ $AVF_TAG =~ ^avf-[1-9][0-9]*$ ]] || { echo "release.sh: avf 판의 태그는 avf-N (받은 값: $AVF_TAG)" >&2; exit 1; }
  local n=${AVF_TAG#avf-} listed code
  listed=$(avf_numbers) || { echo "release.sh: 릴리스 목록을 읽지 못함" >&2; exit 1; }
  avf_prev=$(grep -vx "$n" <<< "$listed" | tail -n 1 || true)
  echo "avf 판 $AVF_TAG (versionCode $CODE), 앞 판: ${avf_prev:+avf-}${avf_prev:-없음}"
  [ -n "$avf_prev" ] || return 0
  [ "$n" -gt "$avf_prev" ] || { echo "::error::avf-$avf_prev 이 이미 나왔다: 태그는 $(avf_next)" >&2; exit 1; }
  code=$(gh release view "avf-$avf_prev" --json body -q .body | sed -nE 's/^versionCode: ([0-9]+).*/\1/p' | head -n 1)
  [ -n "$code" ] || { echo "release.sh: avf-$avf_prev 의 versionCode 를 읽지 못함" >&2; exit 1; }
  [ "$CODE" -gt "$code" ] || { echo "::error::versionCode $CODE 가 avf-$avf_prev 의 $code 보다 크지 않다: 더 새 커밋에 태그를 단다" >&2; exit 1; }
}

build_tool() { "$(find "${ANDROID_HOME:?}/build-tools" -mindepth 2 -maxdepth 2 -name "$1" | sort -V | tail -n 1)" "${@:2}"; }

# 이 APK 가 이어 쓰는 가장 옛 디스크의 꼴 (src/avf/AndroidManifest.xml)
oldest_disk() {
  build_tool aapt2 dump xmltree --file AndroidManifest.xml "$1" \
    | awk '/^ *E: /{hit=0} /OLDEST_DISK"/{hit=1} hit && /:value\(/{sub(/.*=/, ""); print; exit}' | grep -xE '[0-9]+'
}

signer() { build_tool apksigner verify --print-certs "$1" | sed -nE 's/.*certificate SHA-256 digest: ([0-9a-f]{64}).*/\1/p' | sort -u; }

# 앞 avf 판과 같은 열쇠여야 덮어 깔린다. 처음이면 안정판의 것과 같아야 한다 (두 앱이 한 열쇠를 쓴다). 다르면 3 으로 끝난다
same_signer() {
  local dir ours theirs; dir=$(mktemp -d)
  gh release download ${avf_prev:+"avf-$avf_prev"} -p 'pocketop-*.apk' -O "$dir/last.apk" || { echo "release.sh: 견줄 APK 를 받지 못함" >&2; exit 1; }
  ours=$(signer "$1") theirs=$(signer "$dir/last.apk"); rm -rf "$dir"
  [ -n "$ours" ] && [ -n "$theirs" ] || { echo "release.sh: 서명을 읽지 못함" >&2; exit 1; }
  [ "$ours" = "$theirs" ] || { echo "::error::서명한 열쇠가 앞 판의 것과 다르다: 이대로 내면 덮어 깔리지 않는다" >&2; exit 3; }
}

publish() {
  local apk=$1 bundle=$2 oldest=''
  # GPL-3.0 6조: 바이너리만 올리지 않는다
  [ -s "$bundle" ] || { echo "release.sh: 소스 묶음이 없음: $bundle" >&2; exit 1; }
  : "${CODE:?}" "${NAME:?}" "${GITHUB_SHA:?}"
  [[ $CODE =~ ^[0-9]+$ ]] || { echo "release.sh: CODE 가 숫자가 아님: $CODE" >&2; exit 1; }
  local short=${GITHUB_SHA:0:7} tag kind=dev file=pocketop-$CODE.apk src=pocketop-$CODE-source.tar.gz
  local -a flags=(--prerelease --latest=false)
  if [ -n "${TEST_TAG:-}" ]; then
    [[ $TEST_TAG =~ ^test-[A-Za-z0-9._-]+$ ]] || { echo "release.sh: 시험 태그는 test-* 만 (받은 값: $TEST_TAG)" >&2; exit 1; }
    tag=$TEST_TAG kind=test
  elif [ -n "${AVF_TAG:-}" ]; then
    local avf_prev; avf_check
    [[ $NAME == *-avf.${AVF_TAG#avf-} ]] || { echo "release.sh: 태그 $AVF_TAG 와 판 이름 $NAME 이 다름" >&2; exit 1; }
    oldest=$(oldest_disk "$apk") || { echo "release.sh: APK 에서 디스크의 꼴을 읽지 못함" >&2; exit 1; }
    if [ -n "${DRY_RUN:-}" ]; then
      # 예행의 APK 는 시험용 열쇠로 서명한다. 견주는 검사가 그것을 막는지 본다
      local rc=0; (same_signer "$apk") 2> /dev/null || rc=$?
      [ "$rc" = 3 ] || { echo "release.sh: 예행의 APK 가 정식 열쇠로 서명됐거나 견주지 못함 ($rc)" >&2; exit 1; }
      echo "예행: 시험용 열쇠라 앞 판과 서명이 다름. 진짜라면 여기서 멈춘다"
    else same_signer "$apk"; fi
    tag=$AVF_TAG kind=avf file=pocketop-$AVF_TAG.apk src=pocketop-$AVF_TAG-source.tar.gz
  elif [ -n "${STABLE_TAG:-}" ]; then
    [ "$STABLE_TAG" = "v$NAME" ] || { echo "release.sh: 태그 $STABLE_TAG 와 판 이름 $NAME 이 다름" >&2; exit 1; }
    tag=$STABLE_TAG kind=stable file=pocketop-$NAME.apk src=pocketop-$NAME-source.tar.gz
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
    # 안정판과 avf 판의 태그는 사람이 만든 것이라 남긴다
    if [ -n "${DRY_RUN:-}" ]; then echo "예행: 지우지 않음"; elif [ "$kind" = stable ] || [ "$kind" = avf ]; then gh release delete "$tag" --yes; else gh release delete "$tag" --yes --cleanup-tag; fi
  fi

  # 프로세스 치환(< <(...))의 실패는 set -e 가 못 잡는다 → 먼저 변수로 받아, 목록을 못 읽으면 멈춘다
  # (빈 목록으로 착각하면 latest 판단과 커밋 목록이 틀어진다)
  local listed
  listed=$(release_numbers) || { echo "release.sh: 릴리스 목록을 읽지 못함" >&2; exit 1; }
  local -a nums=()
  [ -z "$listed" ] || mapfile -t nums < <(sort -n <<< "$listed")
  local stables top=''
  stables=$(gh release list --limit 200 --exclude-pre-releases --json tagName,isDraft,isPrerelease -q "$STABLE_JQ") || { echo "release.sh: 안정판 목록을 읽지 못함" >&2; exit 1; }
  [ -z "$stables" ] || top=$(sort -V <<< "$stables" | tail -1)
  local prev="" n since="최근 20개"
  case $kind in
    dev)
      # 안정판을 낸 뒤 VERSION 을 올리지 않으면 개발판이 이미 나온 안정판보다 낮은 이름을 단다
      if [ -n "$top" ] && ! newer "${NAME%%-*}" "$top"; then
        echo "::error::VERSION(${NAME%%-*})이 나온 안정판 $top 보다 높지 않음. main 의 VERSION 을 다음 안정판 번호로 올린다" >&2; exit 1
      fi ;;
    stable)
      # 옛 안정판을 급히 고친 것(release/X.Y)은 latest 를 가져가지 않는다
      flags=(--latest=false)
      if [ -z "$top" ] || newer "$NAME" "$top"; then flags=(--latest=true); fi ;;
  esac
  # 커밋 목록: 안정판은 앞의 안정판 이후, avf 판은 앞의 avf 판 이후, 개발판은 이 번호보다 작은 가장 큰 build-* 이후. 없거나 지금 이력에 없으면 최근 20개
  if [ "$kind" = stable ]; then
    while read -r n; do if [ -n "$n" ] && newer "$NAME" "$n"; then prev=v$n; fi; done < <(sort -V <<< "$stables")
  elif [ "$kind" = avf ]; then
    prev=${avf_prev:+avf-$avf_prev}
  else
    for n in "${nums[@]}"; do if [ "$n" -lt "$CODE" ]; then prev=$PREFIX$n; fi; done
  fi
  local -a range=(-20 "$GITHUB_SHA")
  if [ -n "$prev" ] && git merge-base --is-ancestor "$prev" "$GITHUB_SHA" 2>/dev/null; then
    range=("$prev..$GITHUB_SHA"); since="$prev 이후"
  fi

  local dir notes asset source
  dir=$(mktemp -d); notes=$dir/notes.md; asset=$dir/$file; source=$dir/$src
  {
    echo "versionCode: $CODE"
    echo "versionName: $NAME"
    [ -z "$oldest" ] || echo "oldestDisk: $oldest"
    echo
    # 안정판은 써 둔 출시 글(docs/releases/X.Y.Z.md)을 본문으로 쓴다: 커밋 목록은 수백 줄이라 읽히지 않는다.
    # 글 안의 저장소 상대 링크(../파일)는 Release 화면에서 깨지므로 그 태그의 주소로 바꾼다. 글이 없으면 커밋 목록으로
    if [ "$kind" = stable ] && [ -s "docs/releases/$NAME.md" ]; then
      sed "s#](\.\./#](https://github.com/${GH_REPO:?}/blob/$tag/docs/#g" "docs/releases/$NAME.md"
      [ -z "$prev" ] || { echo; echo "모든 커밋: https://github.com/$GH_REPO/compare/$prev...$tag"; }
    else
      echo "## 커밋 ($since)"
      git log --format='- %s (%h)' "${range[@]}"
    fi
    echo
    echo "## 소스"
    echo "이 APK 를 만든 소스(커밋 $GITHUB_SHA, 묶은 라이브러리 포함): $src"
  } > "$notes"
  cat "$notes"
  cp "$apk" "$asset"; cp "$bundle" "$source"
  local title="Pocketop $CODE ($short)"
  [ "$kind" != stable ] || title="Pocketop $NAME"
  [ "$kind" != avf ] || title="Pocketop ${NAME%-avf.*} (${AVF_TAG#avf-})"
  if [ -n "${DRY_RUN:-}" ]; then echo "예행: 여기까지. 만들지 않음: $tag ${flags[*]} $title"; ls -l "$asset" "$source"; return 0; fi
  gh release create "$tag" "$asset" "$source" --target "$GITHUB_SHA" \
    --title "$title" --notes-file "$notes" "${flags[@]}"
  gh release view "$tag" --json tagName,name,isPrerelease,assets -q '{tagName,name,isPrerelease,assets:[.assets[].name]}'
}

# $1 이 $2 보다 높은 X.Y.Z 인지
newer() { [ "$1" != "$2" ] && [ "$(printf '%s\n%s\n' "$1" "$2" | sort -V | tail -1)" = "$1" ]; }

prune() {
  local t
  release_numbers | sort -rn | tail -n +$((KEEP + 1)) | while read -r t; do
    echo "지움: $PREFIX$t"
    gh release delete "$PREFIX$t" --yes --cleanup-tag
  done
}

# 가짜 gh 로 publish 를 돌려, 만들 때 넘긴 인자를 본다
selftest_publish() (
  t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
  git init -q "$t/repo"; cd "$t/repo"
  git -c user.name=t -c user.email=t@example.com commit -q --allow-empty -m 첫
  : > a.apk; echo src > s.tar.gz; GITHUB_SHA=$(git rev-parse HEAD); export GITHUB_SHA
  gh() {
    case "$1 $2" in
      'release view') if [[ $* == *'--json body'* ]]; then echo "versionCode: ${LAST_CODE-}"; elif [ -s "$t/state" ]; then cat "$t/state"; else [ -e "$t/made" ] && echo '{}'; fi ;;
      'release list') if [[ $* == *--exclude-pre-releases* ]]; then printf '%s' "${STABLES?}"; elif [[ $* == *avf-* ]]; then printf '%s' "${AVFS-}"; else printf '%s' "$BUILDS"; fi ;;
      'release delete') : > "$t/state"; echo "$*" > "$t/delete" ;;
      'release create') touch "$t/made"; echo "$*" > "$t/create" ;;
    esac
  }
  try() { rm -f "$t/made" "$t/create" "$t/delete"; (publish a.apk "${SRC-s.tar.gz}") > "$t/out" 2>&1; }
  want() { grep -qF -- "$1" "$t/create" || { echo "selftest: '$1' 이 없음: $(cat "$t/create" "$t/out" 2>&1)" >&2; exit 1; }; }
  BUILDS=90 STABLES='' CODE=100 NAME=0.1.0-dev.100+abc1234 try; want 'create build-100 '; want '/pocketop-100.apk '; want '/pocketop-100-source.tar.gz --target'; want '--prerelease --latest=false'
  if STABLES=0.1.0 BUILDS='' CODE=100 NAME=0.1.0-dev.100+abc1234 try; then echo "selftest: VERSION 을 올리지 않은 개발판을 올림" >&2; exit 1; fi
  STABLES=0.1.0 BUILDS='' CODE=100 NAME=0.2.0 STABLE_TAG=v0.2.0 try; want 'create v0.2.0 '; want '/pocketop-0.2.0.apk '; want '/pocketop-0.2.0-source.tar.gz --target'; want '--latest=true'
  if grep -q -- --prerelease "$t/create"; then echo "selftest: 안정판이 prerelease" >&2; exit 1; fi
  # 안정판의 본문은 써 둔 출시 글이고(상대 링크는 태그 주소로), 커밋 목록은 싣지 않는다
  mkdir -p docs/releases; printf '## 바뀐 점\n- 글 ([문서](../X.md))\n' > docs/releases/0.2.0.md
  STABLES=0.1.0 BUILDS='' CODE=100 NAME=0.2.0 STABLE_TAG=v0.2.0 GH_REPO=o/r try
  if ! grep -qF '](https://github.com/o/r/blob/v0.2.0/docs/X.md)' "$t/out" || ! grep -qF 'compare/v0.1.0...v0.2.0' "$t/out" || grep -qF '## 커밋' "$t/out"; then
    echo "selftest: 안정판 본문이 출시 글이 아님: $(cat "$t/out")" >&2; exit 1
  fi
  rm -rf docs
  STABLES=0.2.0 BUILDS='' CODE=100 NAME=0.1.1 STABLE_TAG=v0.1.1 try; want '--latest=false'
  if STABLES='' BUILDS='' CODE=100 NAME=0.1.0 STABLE_TAG=v0.2.0 try; then echo "selftest: 태그와 이름이 다른데 올림" >&2; exit 1; fi
  STABLES='' BUILDS='' CODE=100 NAME=0.1.0-dev.100+abc1234 TEST_TAG=test-1 try; want 'create test-1 '; want '--prerelease --latest=false'
  # avf 판: 늘 prerelease 이고, 나온 것보다 새것만, 같은 열쇠로만. 다시 만들 때 태그를 남긴다
  oldest_disk() { echo 3; }; same_signer() { [ -z "${OTHER_KEY-}" ] || exit 3; }
  avf() { STABLES=0.2.0 BUILDS=90 CODE=${CODE-100} NAME=0.3.0-avf.${AVF_TAG#avf-} try; }
  AVF_TAG=avf-1 avf; want 'create avf-1 '; want '/pocketop-avf-1.apk '; want '/pocketop-avf-1-source.tar.gz --target'; want '--title Pocketop 0.3.0 (1) --notes-file'; want '--prerelease --latest=false'
  [ "$(grep -A2 -m1 '^versionCode: 100$' "$t/out" | tail -n 1)" = 'oldestDisk: 3' ] || { echo "selftest: 본문에 디스크의 꼴이 없음: $(cat "$t/out")" >&2; exit 1; }
  AVFS=$'9\n10' LAST_CODE=99 AVF_TAG=avf-11 avf; want 'create avf-11 '
  refused() { if avf || [ -e "$t/create" ]; then echo "selftest: $1 올림" >&2; exit 1; fi; }
  AVFS=$'9\n10' LAST_CODE=99 AVF_TAG=avf-8 refused '번호가 뒤로 간 것을'
  AVFS=10 LAST_CODE=100 AVF_TAG=avf-11 refused '앞 판보다 크지 않은 versionCode 를'
  OTHER_KEY=1 AVF_TAG=avf-1 refused '다른 열쇠로 서명한 것을'
  if ! OTHER_KEY=1 DRY_RUN=1 AVF_TAG=avf-1 avf || [ -e "$t/create" ]; then echo "selftest: 예행이 실패하거나 올림: $(cat "$t/out")" >&2; exit 1; fi
  DRY_RUN=1 AVF_TAG=avf-1 refused '정식 열쇠로 서명한 예행을'
  if STABLES='' BUILDS='' CODE=100 NAME=0.3.0-avf.2 AVF_TAG=avf-1 try; then echo "selftest: 태그와 이름이 다른 avf 판을 올림" >&2; exit 1; fi
  echo 'false 1' > "$t/state"; AVF_TAG=avf-1 avf; want 'create avf-1 '
  [ "$(cat "$t/delete")" = 'release delete avf-1 --yes' ] || { echo "selftest: avf 판을 다시 만들며 태그를 지움" >&2; exit 1; }
  rm "$t/state"
  # 소스 묶음이 없으면 올리지 않고, APK 만 올라간 안정판은 태그를 남기고 다시 만들며, 둘 다 있으면 건드리지 않는다
  export STABLES='' BUILDS='' CODE=100 NAME=0.2.0 STABLE_TAG=v0.2.0
  if SRC=none try || [ -e "$t/create" ]; then echo "selftest: 소스 묶음이 없는데 올림" >&2; exit 1; fi
  echo 'false 1' > "$t/state"; try; want '/pocketop-0.2.0-source.tar.gz --target'
  [ "$(cat "$t/delete")" = 'release delete v0.2.0 --yes' ] || { echo "selftest: APK 만 있는 안정판을 다시 만들지 않음" >&2; exit 1; }
  echo 'false 2' > "$t/state"; try
  if [ -e "$t/create" ] || [ -e "$t/delete" ]; then echo "selftest: 이미 있는 릴리스를 건드림" >&2; exit 1; fi
)

selftest() {
  local list got
  list='[{"tagName":"build-480800","isDraft":false,"isPrerelease":false},{"tagName":"build-12","isDraft":true,"isPrerelease":false},
         {"tagName":"test-261","isDraft":false,"isPrerelease":true},{"tagName":"v0.1.0","isDraft":false,"isPrerelease":false},
         {"tagName":"v0.2.0-rc.1","isDraft":false,"isPrerelease":true},{"tagName":"v1.2","isDraft":false,"isPrerelease":false},
         {"tagName":"vx.1","isDraft":false,"isPrerelease":false},{"tagName":"v1x2","isDraft":false,"isPrerelease":false}]'
  got=$(jq -r "$NUMBERS_JQ" <<<"$list" | paste -sd ' ' -)
  [ "$got" = 480800 ] || { echo "selftest: 개발판 번호는 초안·test-*·옛 v* 를 빼고 480800 만 (받은 값 '$got')" >&2; exit 1; }
  got=$(jq -r "$STABLE_JQ" <<<"$list" | paste -sd ' ' -)
  [ "$got" = 0.1.0 ] || { echo "selftest: 안정판은 vX.Y.Z 이고 초안·prerelease 가 아닌 것만 (받은 값 '$got')" >&2; exit 1; }
  got=$(jq -r "$AVF_JQ" <<<'[{"tagName":"avf-2","isDraft":false},{"tagName":"avf-3","isDraft":true},{"tagName":"build-9","isDraft":false},{"tagName":"avf-x","isDraft":false}]' | paste -sd ' ' -)
  [ "$got" = 2 ] || { echo "selftest: avf 판의 번호는 초안을 뺀 avf-N 만 (받은 값 '$got')" >&2; exit 1; }
  if ! newer 0.10.0 0.9.1 || newer 0.1.0 0.1.0 || newer 0.1.9 0.2.0; then echo "selftest: 판 견주기가 틀림" >&2; exit 1; fi
  selftest_publish
  echo "release.sh selftest 통과"
}

case "${1:-}" in
  --selftest) selftest ;;
  publish) [ $# -eq 3 ] || { echo "usage: release.sh publish <apk> <소스 묶음>" >&2; exit 1; }; publish "$2" "$3" ;;
  prune) prune ;;
  avf-next) avf_next ;;
  avf-check) avf_check ;;
  *) echo "usage: release.sh publish <apk> <소스 묶음> | prune | avf-next | avf-check | --selftest" >&2; exit 1 ;;
esac
