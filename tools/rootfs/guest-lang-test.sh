#!/bin/bash
# 게스트 스크립트 글의 언어 (기획서 결정 128 "터미널 글은 영어만"). 우분투·폰 없이, 1초.
# 터미널에 찍는 것(pocketop-open)은 LANG·LC_ALL·POCKETOP_LANG 이 한국어여도 늘 영어다.
# usage: tools/rootfs/guest-lang-test.sh   하나라도 틀리면 1
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
fail=0
A=$root/guest/assets/linux
# run <환경…> -- <명령…>: 언어 환경을 비우고 돌린 출력 (stderr 포함)
run() {
  local e=(); while [ "$1" != -- ]; do e+=("$1"); shift; done; shift
  env -u POCKETOP_LANG -u LC_ALL -u LC_MESSAGES -u LANG -u LANGUAGE PYTHONUTF8=1 "${e[@]}" "$@" 2>&1 < /dev/null
}
# has <이름> <영어> <한국어> <출력>: 영어가 있고 한국어가 없다
has() {
  case $4 in *"$3"*) echo "FAIL $1: 한국어 '$3' 가 나옴: $4"; fail=1; return ;; esac
  case $4 in *"$2"*) echo "ok   $1" ;; *) echo "FAIL $1: '$2' 가 없음: $4"; fail=1 ;; esac
}
# both <이름> <한국어> <영어> <명령…>: 어떤 언어 환경에서도 영어
both() {
  local name=$1 ko=$2 en=$3; shift 3
  has "$name: 앱이 한국어" "$en" "$ko" "$(run POCKETOP_LANG=ko LANG=ko_KR.UTF-8 -- "$@")"
  has "$name: 앱이 영어" "$en" "$ko" "$(run POCKETOP_LANG=en LANG=ko_KR.UTF-8 -- "$@")"
  has "$name: LANG 만 한국어" "$en" "$ko" "$(run LANG=ko_KR.UTF-8 -- "$@")"
  has "$name: LC_ALL 이 한국어" "$en" "$ko" "$(run LC_ALL=ko_KR.UTF-8 -- "$@")"
  has "$name: 아무것도 없음" "$en" "$ko" "$(run HOME="$t" -- "$@")"
}

both "pocketop-open" "사용법: pocketop-open" "usage: pocketop-open" python3 "$A/pocketop-open"
exit $fail
