#!/bin/bash
# 앱의 판 이름 (#28, ADR-0039). 저장소 맨 위 VERSION 은 '다음 안정판' 의 번호(X.Y.Z)다.
#   개발판·PR·직접 한 빌드: X.Y.Z-dev.<versionCode>+<짧은 커밋>   안정판(태그 vX.Y.Z): X.Y.Z
#   avf 판(태그 avf-N): X.Y.Z-avf.N
# 안정판을 낸 뒤에는 main 의 VERSION 을 올린다. 안 올리면 개발판이 이미 나온 번호를 달게 되어 tools/ci/release.sh 가 멈춘다.
#
# usage: tools/ci/version-name.sh dev <versionCode> <커밋>
#        tools/ci/version-name.sh stable <태그>      태그가 vX.Y.Z 가 아니거나 VERSION 과 다르면 실패
#        tools/ci/version-name.sh avf <태그>         태그가 avf-N 이 아니면 실패
#        tools/ci/version-name.sh --selftest
set -euo pipefail
NUM='(0|[1-9][0-9]*)'
file=${VERSION_FILE:-$(cd "$(dirname "$0")/../.." && pwd)/VERSION}
die() { echo "version-name.sh: $*" >&2; exit 1; }

next() {
  local v; v=$(cat "$file")
  [[ $v =~ ^$NUM\.$NUM\.$NUM$ ]] || die "VERSION 은 X.Y.Z 한 줄: '$v'"
  echo "$v"
}

dev() {
  local v; v=$(next)
  [[ $1 =~ ^[0-9]+$ ]] || die "versionCode 가 숫자가 아님: $1"
  [[ $2 =~ ^[0-9a-f]{7,40}$ ]] || die "커밋이 아님: $2"
  echo "$v-dev.$1+${2:0:7}"
}

stable() {
  local v; v=$(next)
  [ "$1" = "v$v" ] || die "태그 $1 이 VERSION($v)과 다름. 안정판 태그는 v$v"
  echo "$v"
}

avf() {
  local v; v=$(next)
  [[ $1 =~ ^avf-[1-9][0-9]*$ ]] || die "avf 판의 태그는 avf-N: $1"
  echo "$v-avf.${1#avf-}"
}

selftest() {
  local t me=$0; t=$(mktemp); trap 'rm -f "$t"' RETURN
  expect() { local want=$1 got; shift; got=$(VERSION_FILE=$t "$me" "$@" 2>/dev/null) || got=실패; [ "$got" = "$want" ] || die "selftest: $* → '$got' (기대 '$want')"; }
  echo 1.2.0 > "$t"
  expect 1.2.0-dev.481234+abc1234 dev 481234 abc1234def
  expect 실패 dev x abc1234
  expect 1.2.0 stable v1.2.0
  expect 실패 stable v1.2.1
  expect 실패 stable 1.2.0
  expect 1.2.0-avf.12 avf avf-12
  expect 실패 avf avf-0
  expect 실패 avf v1.2.0
  echo 1.2 > "$t"; expect 실패 dev 1 abc1234
  echo 01.2.0 > "$t"; expect 실패 stable v01.2.0
  next_real=$("$me" dev 1 abcdef0) || die "selftest: 저장소의 VERSION 을 읽지 못함"
  echo "version-name.sh selftest 통과 ($next_real)"
}

case "${1:-}" in
  --selftest) selftest ;;
  dev) [ $# -eq 3 ] || die "usage: dev <versionCode> <커밋>"; dev "$2" "$3" ;;
  stable) [ $# -eq 2 ] || die "usage: stable <태그>"; stable "$2" ;;
  avf) [ $# -eq 2 ] || die "usage: avf <태그>"; avf "$2" ;;
  *) die "usage: dev <versionCode> <커밋> | stable <태그> | avf <태그> | --selftest" ;;
esac
