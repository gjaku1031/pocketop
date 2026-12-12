#!/bin/bash
# usage: tools/ci/native-test.sh — 안드로이드 없이 돌 수 있는 네이티브 코드의 시험을 호스트 컴파일러로 돌린다 (#13).
# CI(build.yml 의 shellcheck job)와 손으로 둘 다. 모니터 시계(순수 계산)와 모니터 박자(가짜 컴포지터·가짜 fence, 진짜 스레드) —
# android/app/src/main/cpp/deckpace/. 몇 초 걸린다.
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
src=$root/android/app/src/main/cpp/deckpace
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
# 한글 함수 이름을 쓰므로 -fextended-identifiers 가 기본인 컴파일러(gcc 10+, clang)가 필요하다
flags=(-std=c11 -O1 -g -Wall -Wextra -Werror "-fsanitize=address,undefined" -fno-sanitize-recover=undefined)
"${CC:-cc}" "${flags[@]}" -o "$out/monitor_clock_test" "$src/monitor_clock.c" "$src/test/monitor_clock_test.c" -lm
"$out/monitor_clock_test"
"${CC:-cc}" "${flags[@]}" -DMONITOR_PACE_TEST -pthread -o "$out/monitor_pace_test" \
  "$src/monitor_clock.c" "$src/monitor_pace.c" "$src/pace_record.c" "$src/test/monitor_pace_test.c" -lm
"$out/monitor_pace_test"
