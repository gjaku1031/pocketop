#!/bin/bash
# DroidDeck 의 commit 하나를 받아 빈 git 저장소에 둔다 (FETCH_HEAD). 주소는 같은 폴더의 droiddeck-urls 를 차례로 해 본다.
# usage: tools/guest-bin/fetch-droiddeck.sh <새 폴더> <40자 commit>
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
dir=${1:?새 폴더} commit=${2:?commit}
git init -q "$dir"
while read -r url; do
  case $url in ''|'#'*) continue ;; esac
  if git -C "$dir" fetch -q --depth 1 "$url" "$commit"; then exit 0; fi
  echo "fetch-droiddeck.sh: 받지 못함: $url" >&2
done < "$here/droiddeck-urls"
echo "fetch-droiddeck.sh: DroidDeck $commit 을 어느 주소에서도 받지 못함 (tools/guest-bin/droiddeck-urls)" >&2
exit 1
