#!/bin/bash
# CI 빌드의 versionCode (#231): 2026-01-01 00:00 UTC 부터 지난 분.
# 예전엔 Actions run number 였다 (#5). run number 는 워크플로 이름·저장소가 바뀌거나(공개 전환·fork·#232 이름 바꾸기)
# GitHub-hosted 로 옮겨도 이어지지 않아, 1 부터 다시 세면 폰에 깔린 것보다 작아져 덮어쓰기 설치가 안 된다.
# 시각은 어느 runner·저장소에서든 앞으로만 간다 → PR·main·안정판 빌드가 지금처럼 한 줄로 커진다.
# 2026-11-30 에 약 48만 (run number 시절의 마지막 build-486 보다 크다), int 최대(21억)까지 4천 년.
# 같은 분에 두 빌드면 번호가 같다: 같은 번호 위 설치는 막히지 않는다 (내려가는 것만 막힌다).
#
# usage: tools/ci/version-code.sh [유닉스 초]   (비우면 지금)
#        tools/ci/version-code.sh --selftest
set -euo pipefail

EPOCH=1767225600   # 2026-01-01T00:00:00Z
FLOOR=1000         # run number 시절 번호(486)보다 늘 커야 한다

code_at() {
  local now=$1
  [[ $now =~ ^[0-9]+$ ]] || { echo "version-code.sh: 초가 숫자가 아님: $now" >&2; return 1; }
  local code=$(( (now - EPOCH) / 60 ))
  [ "$code" -gt "$FLOOR" ] || { echo "version-code.sh: 시계가 이상함 ($now → $code)" >&2; return 1; }
  echo "$code"
}

selftest() {
  local got
  got=$(code_at 1796083200)   # 2026-12-01T00:00:00Z
  [ "$got" = 480960 ] || { echo "selftest: 12-01 은 480960 이어야 함 (받은 값 $got)" >&2; exit 1; }
  got=$(code_at 1796083259)   # 같은 분
  [ "$got" = 480960 ] || { echo "selftest: 같은 분이면 같은 번호 (받은 값 $got)" >&2; exit 1; }
  if code_at 1767225600 2>/dev/null; then echo "selftest: 2026-01-01 은 거절해야 함" >&2; exit 1; fi
  if code_at abc 2>/dev/null; then echo "selftest: 숫자가 아니면 거절해야 함" >&2; exit 1; fi
  echo "version-code.sh selftest 통과"
}

case "${1:-}" in
  --selftest) selftest ;;
  "") code_at "$(date -u +%s)" ;;
  *) code_at "$1" ;;
esac
