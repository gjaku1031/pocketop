#!/bin/bash
# 게스트의 데몬 pocketop-relay 를 짓는다. 바깥 모듈도 C 도 쓰지 않아 어느 기계에서나 정적 실행 파일 하나가 나온다.
# usage: vm/relay/build.sh [--bench] [arm64|amd64 …]     기본 arm64. 결과: vm/relay/out/<아키텍처>/pocketop-relay
#   --bench   폰 없는 시험대의 것: vsock 대신 TCP 로 듣는 선택(-tcp)이 든다. 누구인지 묻지 않으므로 APK 에 넣지 않는다.
#             결과: vm/relay/out/<아키텍처>-bench/pocketop-relay
# 필요한 것: go.mod 에 적힌 판의 Go (PATH 나 GO=<go 의 경로>)
set -euo pipefail
cd "$(dirname "$0")"
go=${GO:-go}
tags='' suffix=''
if [ "${1:-}" = --bench ]; then tags=bench suffix=-bench; shift; fi
[ $# -gt 0 ] || set -- arm64
# 소스 묶음에는 git 이 없고 커밋이 COMMIT 에 적혀 있다 (tools/ci/source-bundle.sh)
version=$(git describe --always --dirty --abbrev=7 --exclude '*' 2> /dev/null || cut -c1-7 ../../COMMIT 2> /dev/null || echo unknown)
for arch in "$@"; do
  out=out/$arch$suffix/pocketop-relay
  # -trimpath 와 빈 buildid: 같은 소스와 같은 Go 면 어느 기계에서 지어도 같은 바이트
  CGO_ENABLED=0 GOOS=linux GOARCH=$arch "$go" build -trimpath -buildvcs=false -tags "$tags" \
    -ldflags "-s -w -buildid= -X main.version=$version" -o "$out" .
  echo "$out $(stat -c %s "$out") bytes, $version"
done
