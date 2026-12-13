#!/bin/bash
# 확장 목록을 ext-index 브랜치에 올린다 (#37, docs/adr/0042). 앱은 이 브랜치에서 받는다. 워크플로 ext-index.yml 이 부른다.
#
# 읽기와 올리기는 다른 job 이다. 읽는 쪽은 남의 저장소를 만지므로 쓰기 권한도 서명 키도 갖지 않고 파일 하나만 낸다.
# 올리는 쪽은 남의 저장소에 닿지 않고, 받은 파일을 다시 보아 맞는 것만 올린다.
#
# usage: tools/ci/ext-publish.sh read index <낼 파일>       공식 목록의 항목이 가리키는 묶음에서 manifest 를 꺼낸다 (ext-index.py fetch)
#        tools/ci/ext-publish.sh read community <낼 파일>   커뮤니티 색인을 새로 만든다. GH_TOKEN 을 검색에 쓴다
#        tools/ci/ext-publish.sh write index <받은 파일>       main 의 extensions/index.json 에 manifest 를 끼우고 서명해 올린다.
#                                            내용이 그대로면 올리지 않는다. RESIGN=1 이면 그대로여도 다시 서명한다 (키를 바꾼 뒤)
#        tools/ci/ext-publish.sh write community <받은 파일>   커뮤니티 목록을 올린다 (서명하지 않는다)
# env:   POCKETOP_INDEX_KEY(minisign 비밀키 파일의 내용), POCKETOP_INDEX_KEY_PASSWORD 는 write index 에만. 키가 없으면 만들어 보기만 하고 올리지 않는다
#
# 올리기는 작업 폴더를 건드리지 않고 커밋을 지어 push 한다. force 로 밀지 않는다: 두 목록이 같은 브랜치에 있어
# 그 사이에 다른 쪽이 올렸으면 새 끝에서 처음부터 다시 한다.
# 시험: tools/ci/ext-publish-test.sh (버릴 키로)
set -euo pipefail

BRANCH=ext-index
INDEX=extensions/index.json
SIGNATURE=$INDEX.minisig
COMMUNITY=extensions/community.json
KEYS=android/app/src/main/java/io/github/gjaku1031/pocketop/catalog/IndexKeys.java
TRIES=3
AGAIN=75

case "${1:-} ${2:-}" in
  "read index" | "read community" | "write index" | "write community") ;;
  *) sed -n '2,/^set /{/^#/p}' "$0" >&2; exit 2 ;;
esac
file=$(realpath -- "${3:?파일}")
cd "$(dirname "$0")/../.."
# git 과 도구들의 환경에 비밀값이 따라가지 않게 먼저 걷는다
key=${POCKETOP_INDEX_KEY:-}
password=${POCKETOP_INDEX_KEY_PASSWORD:-}
unset POCKETOP_INDEX_KEY POCKETOP_INDEX_KEY_PASSWORD

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

die() { echo "ext-publish.sh: $*" >&2; exit 1; }

# 앱에 박은 공개키로 서명을 확인하고, 확인된 글(trusted comment)을 낸다. 하나로도 확인되지 않으면 1
verify() { # <목록> <서명>
  local k
  for k in $(grep -oE '"RW[A-Za-z0-9+/]{54}"' "$KEYS" | tr -d '"'); do
    "$minisign" -V -Q -P "$k" -m "$1" -x "$2" 2>/dev/null && return 0
  done
  return 1
}

# 지금 올라가 있는 것을 $work/old 로. tip 은 브랜치의 끝, 브랜치가 없으면 빈 글
fetch_published() {
  local found=0 f
  rm -rf "$work/old"
  mkdir -p "$work/old/extensions"
  tip=
  git ls-remote --exit-code --heads origin "refs/heads/$BRANCH" > /dev/null || found=$?
  case $found in
    0) git fetch -q --no-tags origin "refs/heads/$BRANCH"; tip=$(git rev-parse FETCH_HEAD) ;;
    2) return 0 ;;   # 아직 한 번도 올리지 않았다
    *) die "origin 을 읽지 못함" ;;
  esac
  for f in "$INDEX" "$SIGNATURE" "$COMMUNITY"; do
    if git cat-file -e "$tip:$f" 2>/dev/null; then git show "$tip:$f" > "$work/old/$f"; fi
  done
}

# 준 파일만 바꾼 커밋을 tip 위에 지어 올린다. 그 사이에 브랜치가 나아갔으면 AGAIN
push() { # <커밋 제목> <브랜치 안의 자리>…
  local title=$1 f blob tree commit
  shift
  export GIT_INDEX_FILE=$work/git-index
  rm -f "$GIT_INDEX_FILE"
  if [ -n "$tip" ]; then git read-tree "$tip"; fi
  for f in "$@"; do
    blob=$(git hash-object -w --no-filters "$work/new/$f")
    git update-index --add --cacheinfo "100644,$blob,$f"
  done
  tree=$(git write-tree)
  unset GIT_INDEX_FILE
  commit=$(git -c user.name='github-actions[bot]' -c user.email='github-actions[bot]@users.noreply.github.com' \
    commit-tree -m "$title" ${tip:+-p "$tip"} "$tree")
  git push -q origin "$commit:refs/heads/$BRANCH" || exit "$AGAIN"
}

# 올라가 있는 공식 목록을 previous 로. 서명이 확인된 것만. signed 는 서명된 글
signed_index() {
  previous=() signed=
  fetch_published
  if [ -f "$work/old/$INDEX" ] && [ -f "$work/old/$SIGNATURE" ] && signed=$(verify "$work/old/$INDEX" "$work/old/$SIGNATURE"); then
    previous=(--previous "$work/old/$INDEX")
  fi
}

read_index() {
  signed_index
  python3 tools/ci/ext-index.py fetch --out "$file" "${previous[@]}"
}

read_community() {
  local previous=()
  fetch_published
  if [ -f "$work/old/$COMMUNITY" ]; then previous=(--previous "$work/old/$COMMUNITY"); fi
  python3 tools/ci/ext-index.py community --out "$file" "${previous[@]}"
}

write_index() {
  local before=0 stamp
  signed_index
  [[ $signed =~ ^timestamp:([0-9]+) ]] && before=${BASH_REMATCH[1]}
  python3 tools/ci/ext-index.py build --fetched "$file" --out "$work/new/$INDEX" "${previous[@]}"
  if [ -z "$key" ]; then
    echo "::notice::서명 키 없음: 공식 목록을 올리지 않았다 (secret POCKETOP_INDEX_KEY)"
    return 0
  fi
  if [ -n "$signed" ] && [ -z "${RESIGN:-}" ] && cmp -s "$work/old/$INDEX" "$work/new/$INDEX"; then
    echo "공식 목록이 그대로라 올리지 않는다"
    return 0
  fi

  # 앱은 이미 본 것보다 앞선 때에 서명된 목록을 거절한다. 시계가 뒤로 간 runner 에서도 늘 앞으로 가게
  stamp=$(date +%s)
  if [ "$stamp" -le "$before" ]; then stamp=$((before + 1)); fi
  # 비밀번호를 파이프로 주지 않는다: 비밀번호 없는 키면 minisign 이 읽지 않고 끝나, 늦게 쓴 쪽의 실패(pipefail)가 서명의 실패로 보인다
  "$minisign" -S -s <(printf '%s\n' "$key") -m "$work/new/$INDEX" -x "$work/new/$SIGNATURE" \
    -c 'Pocketop extension index' -t "timestamp:$stamp"$'\t''file:index.json' < <(printf '%s\n' "$password") > /dev/null || die "서명하지 못함 (비밀키나 비밀번호가 틀림)"
  verify "$work/new/$INDEX" "$work/new/$SIGNATURE" > /dev/null || die "앱이 이 키를 모른다: 공개키가 $KEYS 에 없음. 올리지 않았다"
  push "공식 확장 목록: main $(git rev-parse --short HEAD)" "$INDEX" "$SIGNATURE"
  echo "공식 목록을 올렸다 (서명한 때 $stamp)"
}

write_community() {
  fetch_published
  python3 tools/ci/ext-index.py recheck --made "$file" --out "$work/new/$COMMUNITY"
  if cmp -s "$work/old/$COMMUNITY" "$work/new/$COMMUNITY"; then
    echo "커뮤니티 목록이 그대로라 올리지 않는다"
    return 0
  fi
  push "커뮤니티 확장 목록" "$COMMUNITY"
  echo "커뮤니티 목록을 올렸다"
}

minisign=
if [ "$2" = index ]; then minisign=$(tools/ci/minisign.sh); fi
if [ "$1" = read ]; then
  [ -z "$key$password" ] || die "읽는 쪽에는 서명 키를 주지 않는다"
  if [ "$2" = index ]; then read_index; else read_community; fi
  exit
fi

for try in $(seq "$TRIES"); do
  rm -rf "$work/new"
  mkdir -p "$work/new/extensions"
  # '||' 뒤에 두면 안쪽에서 set -e 가 꺼져, 실패한 만들기를 지나 올리기까지 간다
  set +e
  (set -e; if [ "$2" = index ]; then write_index; else write_community; fi)
  status=$?
  set -e
  [ "$status" = "$AGAIN" ] || exit "$status"
  echo "올리지 못함 ($try/$TRIES): 그 사이에 다른 쪽이 올렸으면 새 끝에서 다시 한다"
  sleep $((try * 3))
done
die "$TRIES 번 해도 올리지 못함"
