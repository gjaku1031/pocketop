#!/bin/bash
# docs/COMMANDS.md 를 명령의 선언(command/CommandCatalog 와 각 *Commands)에서 다시 만든다. 손으로 고치지 않는다.
# usage: tools/dev/commands-doc.sh
# 하는 일: 단위 시험 CommandsDocTest 하나를 tools/dev/unit-test.sh 로 돌린다.
#   이 기계에서 돌면 POCKETOP_WRITE_COMMANDS_DOC=1 을 보고 시험이 파일을 바로 쓴다.
#   빌드 PC 에서 돌면 파일이 그쪽 임시 폴더에 남으니, 시험이 실패 글에 싣는 base64 한 줄을 받아 여기서 쓴다.
# CI 의 단위 시험에 같은 시험이 있어 선언과 문서가 다르면 빨갛다.
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
out=$(mktemp); trap 'rm -f "$out"' EXIT
export POCKETOP_WRITE_COMMANDS_DOC=1
rc=0; "$root/tools/dev/unit-test.sh" --tests 'io.github.gjaku1031.pocketop.command.CommandsDocTest' > "$out" 2>&1 || rc=$?
if [ "$rc" = 0 ]; then echo "commands-doc.sh: docs/COMMANDS.md 는 선언과 같다 (또는 이 기계에서 다시 썼다)"; exit 0; fi
b64=$(sed -n 's/^.*COMMANDS\.md base64: \([A-Za-z0-9+/=]*\).*$/\1/p' "$out" | head -1)
if [ -z "$b64" ]; then cat "$out" >&2; echo "commands-doc.sh: 시험이 문서와 상관없는 까닭으로 실패했다 (위 출력)" >&2; exit 1; fi
printf '%s' "$b64" | base64 -d > "$root/docs/COMMANDS.md"
echo "commands-doc.sh: docs/COMMANDS.md 를 다시 썼다"
