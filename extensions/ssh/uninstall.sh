#!/bin/sh
# 우리 줄을 지운다. 머신 목록은 설정 폴더에 남겨 다시 깔 때 되살린다 ('같이 지우기' 면 엔진이 그 폴더를 지운다). 파일은 엔진이 지운다
set -eu
start='# >>> pocketop:ssh >>>' end='# <<< pocketop:ssh <<<'
cut_block() {
  # 끝 표시가 없으면 건드리지 않는다: 어디까지가 우리 줄인지 모른다
  if ! grep -qxF "$start" "$1" 2>/dev/null || ! grep -qxF "$end" "$1"; then return 0; fi
  sed -n "/^$start\$/,/^$end\$/p" "$1" > "$2"
  sed "/^$start\$/,/^$end\$/d" "$1" > "$2.rest"
  cat "$2.rest" > "$1"   # 권한과 링크를 그대로 둔다
  rm -f "$2.rest"
}
mkdir -p "$POCKETOP_EXT_CONFIG"
cut_block "$HOME/.ssh/config" "$POCKETOP_EXT_CONFIG/machines"
cut_block "$HOME/.bashrc" "$POCKETOP_EXT_CONFIG/bashrc"
rm -f "$POCKETOP_EXT_CONFIG/bashrc"

# 이 확장이 받은 그대로의 herdr 만 지운다. 사람이 올렸거나 스스로 깐 것은 남는다
herdr=$HOME/.local/bin/herdr
sum=$(sed -n 's/^SHA256 = "\(.*\)"/\1/p' py/herdr.py)
if [ "${POCKETOP_PURGE:-0}" = 1 ] && [ -f "$herdr" ] && [ "$(sha256sum < "$herdr")" = "$sum  -" ]; then rm -f "$herdr"; fi
