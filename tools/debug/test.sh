#!/bin/bash
# 폰 없이 도는 분석 스크립트(moon-frames.py, stuffing.py)의 시험. usage: tools/debug/test.sh
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
fail=0
ok() { printf 'ok   %s\n' "$1"; }
bad() { printf 'FAIL %s\n' "$1"; printf '%s\n' "$out" | sed 's/^/     /'; fail=1; }
# has <이름> <들어 있어야 할 글>: 방금 돌린 출력($out)에 그 글이 있는가
has() { if grep -qF -- "$2" <<<"$out"; then ok "$1"; else bad "$1"; fi; }
# code <이름> <기대 종료 코드>
code() { if [ "$rc" = "$2" ]; then ok "$1"; else bad "$1 (종료 코드 $rc)"; fi; }

echo "== moon-frames.py: 만든 기록으로"
rc=0; out=$(python3 "$here/moon-frames.py" --selftest 2>&1) || rc=$?
has "자체 시험" "moon-frames.py 자체 시험 통과"
code "자체 시험의 종료 코드" 0

echo "== stuffing.py: 만든 기록으로"
rc=0; out=$(python3 "$here/stuffing.py" --selftest 2>&1) || rc=$?
has "자체 시험" "stuffing selftest 통과"
code "자체 시험의 종료 코드" 0

if [ "$fail" = 0 ]; then echo "모두 통과"; else echo "실패 있음"; exit 1; fi
