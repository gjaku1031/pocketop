#!/bin/bash
# CI 가 만든 시험판(debug 종류)을 받아 폰에 덮어 깐다. 앱 데이터는 남는다.
# usage: tools/dev/deploy.sh install [브랜치]        받아서 깔기 (기본: 지금 브랜치)
#        tools/dev/deploy.sh download [브랜치]       받기만 (~/.cache/pocketop/app-debug.apk)
#        tools/dev/deploy.sh install --apk <파일>    받아 둔 것이나 직접 빌드한 것 깔기
#   예: POCKETOP_ADB_SERIAL=192.0.2.10 tools/dev/deploy.sh install main
# 기기를 정하는 법은 tools/dev/adb-env.sh. 받으려면 저장소를 볼 수 있는 계정으로 `gh auth login` 을 해 둔다.
# 받는 곳: 그 브랜치에서 성공한 가장 새 build 실행의 아티팩트(3일 보관), 없으면 같은 커밋의 개발판 Release build-*(main 만, release 종류라 run-as 가 안 된다).
# 깔린 것과 서명이 다르면 안드로이드가 거절한다. 그때는 무엇을 할지 알리고 멈춘다. 이 도구는 앱을 지우지 않는다.
set -euo pipefail
# shellcheck source=tools/dev/adb-env.sh
. "$(dirname "$0")/adb-env.sh"
root=$(cd "$dev_here/../.." && pwd)
usage() { sed -n '3,5s/^# //p' "$0" >&2; exit 2; }
mode=${1:-}; [ $# -eq 0 ] || shift
case $mode in install|download) ;; *) usage ;; esac
apk=; branch=
case ${1:-} in
  --apk)
    if [ "$mode" != install ] || [ $# -ne 2 ]; then usage; fi
    apk=$2; [ -f "$apk" ] || die "파일이 없음: $apk" ;;
  -*) usage ;;
  *) [ $# -le 1 ] || usage; branch=${1:-$(git -C "$root" rev-parse --abbrev-ref HEAD)} ;;
esac
# 받기 전에 본다: 폰이 없거나 남이 쓰는 중이면 받을 것도 없다
if [ "$mode" = install ]; then pick_device; need_free; fi
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT

sha=
if [ -z "$apk" ]; then
  cd "$root"
  # 포크에서 온 PR 의 실행은 뺀다: 브랜치 이름이 main 이어도 남의 코드다
  runs=$(gh api "repos/{owner}/{repo}/actions/workflows/build.yml/runs?status=success&per_page=10&branch=$(jq -rn --arg b "$branch" '$b | @uri')" \
    -q '.workflow_runs[] | select(.head_repository.full_name == .repository.full_name) | "\(.id) \(.head_sha)"') \
    || die "GitHub 에서 빌드 목록을 읽지 못함 (gh auth status). 직접 빌드했으면 install --apk <파일>"
  tags=$(gh api "repos/{owner}/{repo}/releases?per_page=100" \
    -q '.[] | select((.draft | not) and (.tag_name | test("^build-[0-9]+$"))) | "\(.target_commitish) \(.tag_name)"') || die "Release 목록을 읽지 못함"
  while read -r run c; do
    [ -n "$run" ] || continue
    if [ -n "$(gh api "repos/{owner}/{repo}/actions/runs/$run/artifacts" -q '.artifacts[] | select(.name == "app-debug" and (.expired | not)) | .id')" ]; then
      from="아티팩트 (실행 $run)"; sha=$c
      gh run download "$run" -n app-debug -D "$tmp"; break
    fi
    tag=$(awk -v c="$c" '$1 == c { print $2; exit }' <<< "$tags")
    if [ -n "$tag" ]; then
      from="Release $tag"; sha=$c
      gh release download "$tag" -p '*.apk' -D "$tmp"; break
    fi
  done <<< "$runs"
  if [ -z "$sha" ] && [ -n "$runs" ]; then
    # 계정의 아티팩트 한도가 차면 올리기만 실패하고 실행은 성공으로 남는다
    die "'$branch' 의 빌드는 성공했지만 APK 가 남아 있지 않음 (3일이 지났거나 아티팩트 한도가 참). 시험 Release 로 받는다:
  gh workflow run build --ref $branch -f release_tag=test-1    # 끝나면
  gh release download test-1 -p '*.apk' -D <폴더>  뒤  tools/dev/deploy.sh install --apk <파일>"
  fi
  [ -n "$sha" ] || die "'$branch' 에 받을 빌드가 없음. push 한 뒤 CI 를 기다리거나 (gh workflow run build --ref $branch), 직접 빌드해 install --apk <파일>"
  got=$(find "$tmp" -name '*.apk' | head -1)
  [ -n "$got" ] || die "$from 에 APK 가 없음"
  apk=$HOME/.cache/pocketop/app-debug.apk
  mkdir -p "${apk%/*}"; mv "$got" "$apk"
  echo "받음: $from, 커밋 ${sha:0:7} → $apk"
  # 옛 빌드를 깔고 고침이 안 듣는다고 헤매지 않게
  git fetch -q origin main "$branch" 2>/dev/null || true
  for ref in "origin/$branch" origin/main; do
    n=$(git rev-list --count "$sha..$ref" 2>/dev/null) || continue
    [ "$n" = 0 ] || echo "주의: 이 빌드에는 $ref 의 커밋 ${n}개가 없음" >&2
    [ "$branch" != main ] || break
  done
fi
[ "$mode" = install ] || exit 0

# 안 깔려 있으면 none, adb 가 안 되면 빈 값
field() { a shell "dumpsys package $PKG | grep -m1 -o '$1=[^ ].*' || echo none" 2>/dev/null | tr -d '\r' | head -1 || true; }
before=$(field lastUpdateTime)
[ -n "$before" ] || die "폰이 답하지 않음 ($serial)"
# 앱 화면이 앞에 있으면 설치 중에 다시 켜졌다가 한 번 더 죽고, 설치 뒤의 자동 시작도 빠진다
a shell input keyevent HOME || true
sleep "${DEPLOY_POLL:-1}"
(sleep 20; echo "아직 설치 중. 폰에 Play 프로텍트 창이 떠 있으면 '세부정보 더보기 > 무시하고 설치하기' 를 누른다" >&2) & hint=$!
# -d: 버전 번호가 낮은 옛 브랜치 빌드도 데이터를 두고 덮는다
out=$(a install -r -d "$apk" 2>&1) || true
pkill -P "$hint" 2>/dev/null || true; kill "$hint" 2>/dev/null || true
case $out in
  *INSTALL_FAILED_UPDATE_INCOMPATIBLE*)
    cat >&2 <<M
deploy.sh: 깔지 않음. 폰의 앱과 이 APK 의 서명이 다르다. 폰은 그대로다.
  CI 빌드는 release 키, 직접 한 빌드는 그 컴퓨터의 debug 키로 서명된다. 서로 덮어 깔리지 않는다.
  · 앱 데이터를 지킬 것이면 깔린 것과 같은 키로 만든 APK 를 쓴다.
  · 갈아탈 것이면 앱을 지워야 한다. 우분투·설정·페어링이 모두 지워지니 앱의 백업을 먼저 내보낸다:
      adb -s $serial uninstall $PKG
    그 뒤 다시: tools/dev/deploy.sh install --apk $apk
M
    exit 1 ;;
  *INSTALL_FAILED_VERSION_DOWNGRADE*)
    die "깔린 판의 번호가 더 높다. 깔린 것이 release 종류면 안드로이드가 낮은 번호를 덮지 않는다. 그 브랜치를 다시 빌드하면 번호가 올라간다 (gh workflow run build --ref <브랜치>). 폰은 그대로다" ;;
  *INSTALL_*|*'Failure ['*) die "설치 실패: $out" ;;
esac
# 무선 연결은 설치 중에 끊겨 실패처럼 보일 때가 있다: 종료 코드 대신 깔린 시각이 바뀌었는지로 정한다
after=$(field lastUpdateTime); end=$((SECONDS + ${DEPLOY_WAIT:-120}))
while [ -z "$after" ] && [ "$SECONDS" -lt "$end" ]; do
  sleep "${DEPLOY_POLL:-5}"
  (pick_device) >/dev/null 2>&1 || true   # 주소로 붙은 기기를 다시 잇는다
  after=$(field lastUpdateTime)
done
[ -n "$after" ] || die "설치 뒤 폰에 다시 붙지 못함. 깔렸는지 모른다: $out"
if [ "$after" = none ] || [ "$after" = "$before" ]; then die "깔리지 않음 (깔린 시각 그대로): $out"; fi
name=$(field versionName)
# 판 이름은 X.Y.Z-dev.<번호>+<커밋> (tools/ci/version-name.sh)
if [ -n "$sha" ] && [[ $name != *"+${sha:0:7}" ]]; then die "깔린 판이 받은 것과 다름: $name, 받은 커밋 ${sha:0:7}"; fi
echo "깔림: $name, $(field versionCode), $after ($serial)"
