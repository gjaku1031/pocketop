#!/bin/bash
# 확장 목록을 읽는 job 에서 올리는 job 으로 넘긴다 (docs/adr/0042). 워크플로 ext-index.yml 이 부른다.
# 아티팩트를 쓰지 않는다: 계정의 저장 한도가 차면 올리기가 막혀 목록이 나가지 못했다. 글 하나를 gzip+base64 로 job 의 output 에 싣는다.
#
# usage: tools/ci/ext-pass.sh pack <파일> >> "$GITHUB_OUTPUT"   'list=<글>' 한 줄을 낸다. 너무 크면 실패
#        EXT_LIST=<글> tools/ci/ext-pass.sh unpack <낼 파일>    받은 글을 푼다. 글은 남의 것일 수 있으니 환경 변수로만 준다 (셸에 끼워 넣지 않는다)
# 시험: tools/ci/ext-publish-test.sh
set -euo pipefail

MAX_TEXT=130000            # 리눅스는 환경 변수 하나를 이름까지 128 KiB 로 막는다. output 의 상한(1 MB)보다 작다
MAX_FILE=$((64 << 20))     # 푼 크기. ext-index.py 의 MAX_FETCHED 와 같다

die() { echo "ext-pass.sh: $*" >&2; exit 1; }

case "${1:-}" in
  pack)
    [ -s "${2:?파일}" ] || die "넘길 파일이 없거나 비었음: $2"
    text=$(gzip -9nc -- "$2" | base64 -w 0)
    [ "${#text}" -le "$MAX_TEXT" ] || die "목록이 커서 넘기지 못함: 줄여도 ${#text} 글자, $MAX_TEXT 글자까지"
    printf 'list=%s\n' "$text"
    ;;
  unpack)
    out=${2:?낼 파일}
    [ -n "${EXT_LIST:-}" ] || die "받은 목록이 없음 (EXT_LIST)"
    work=$(mktemp -d)
    trap 'rm -rf "$work"' EXIT
    base64 -d <<< "$EXT_LIST" > "$work/list.gz" 2> /dev/null || die "받은 목록이 base64 가 아님"
    # 조금 받아 크게 풀리는 것은 쓰는 크기의 상한에서 끊긴다
    (ulimit -f $((MAX_FILE / 1024)); exec gzip -dc < "$work/list.gz" > "$work/list") 2> /dev/null || die "받은 목록을 풀지 못함 (망가졌거나 $MAX_FILE 바이트보다 큼)"
    mv -- "$work/list" "$out"
    ;;
  *) sed -n '2,/^set /{/^#/p}' "$0" >&2; exit 2 ;;
esac
