#!/bin/sh
# 우리 줄을 지운다. 머신 목록은 설정 폴더에 남겨 다시 깔 때 되살린다 ('같이 지우기' 면 엔진이 그 폴더를 지운다). 파일은 엔진이 지운다
set -eu
start='# >>> pocketop:ssh >>>' end='# <<< pocketop:ssh <<<'
cut_block() {
  # 끝 표시가 없으면 건드리지 않는다: 어디까지가 우리 줄인지 모른다
  if ! grep -qxF "$start" "$1" 2>/dev/null || ! grep -qxF "$end" "$1"; then return 0; fi
  sed -n "/^$start\$/,/^$end\$/p" "$1" > "$2.new"
  mv -f "$2.new" "$2"
  # 옆에 쓰고 바꾼다: 쓰다 끊겨도 사람의 파일이 비지 않는다. 링크면 그 끝을 바꾸고, 권한은 cp 가 옮긴다
  real=$(realpath "$1")
  cp -p "$real" "$real.pocketop-new"
  sed "/^$start\$/,/^$end\$/d" "$real" > "$real.pocketop-new"
  mv -f "$real.pocketop-new" "$real"
}
# 폰 MCP 를 허용했던 서버에서 다리와 Claude Code 의 항목을 뺀다 (#210). 머신 목록을 거두기 전에: 그 이름으로 닿는다.
# 닿지 않은 서버에는 죽은 소켓을 가리키는 항목이 남는다 (다리가 "Pocketop 에 닿지 않아요" 로 끝난다)
python3 -B -c 'import sys; sys.path.insert(0, "py"); import phone_mcp; phone_mcp.forget_all()' || true
mkdir -p "$POCKETOP_EXT_CONFIG"
saved=$POCKETOP_EXT_CONFIG/machines
# 블록이 없으면 사람이 머신을 다 뺀 것이니 지난번에 남긴 목록도 버린다. 설치가 남긴 표시가 있을 때만 그렇게 보고 그 표시를 먼저 지운다:
# 머신을 옮겨 적은 뒤 끊겨 다시 돌면 블록은 없고 목록은 방금 것이다
installed=$POCKETOP_EXT_STATE/installed
if [ -e "$installed" ] && ! grep -qxF "$start" "$HOME/.ssh/config" 2>/dev/null; then rm -f "$saved"; fi
rm -f "$installed"
cut_block "$HOME/.ssh/config" "$saved"

# 이 확장이 받은 그대로의 herdr 만 지운다. 사람이 올렸거나 스스로 깐 것은 남는다
herdr=$HOME/.local/bin/herdr
sum=$(sed -n 's/^SHA256 = "\(.*\)"/\1/p' py/herdr.py)
if [ "${POCKETOP_PURGE:-0}" = 1 ] && [ -f "$herdr" ] && [ "$(sha256sum < "$herdr")" = "$sum  -" ]; then rm -f "$herdr"; fi
