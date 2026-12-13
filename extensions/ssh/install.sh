#!/bin/sh
# 사람의 셸이 부르는 파일을 판이 바뀌어도 같은 자리에 놓고, ~/.bashrc 에 그것을 읽는 줄을 넣는다. 여러 번 돌아도 같은 결과다 (규격 3.10)
set -eu
lib=/usr/local/lib/pocketop-ssh
start='# >>> pocketop:ssh >>>' end='# <<< pocketop:ssh <<<'
rc=$HOME/.bashrc

# 앱이 머신 붙기를 준비해 주던 우분투면 하던 대로 이어 간다 (py/watch.keep_old_ways). 앱의 줄은 이 설치가 끝난 뒤 앱이 거둔다
if [ "$POCKETOP_ACTION" = install ] && grep -q '^# >>> Deck: herdr ' "$rc" 2>/dev/null; then
  mkdir -p "$POCKETOP_EXT_STATE"
  : > "$POCKETOP_EXT_STATE/moved"
fi

# 옆에 다 놓고 이름을 바꾼다: 도는 herdr 가 부르는 파일이 반쯤 쓰인 때가 없게
mkdir -p "$lib/herdr-bin" "$lib/bin"
(cd lib && find . -type f) | while read -r f; do
  cp "lib/$f" "$lib/$f.new"
  mv -f "$lib/$f.new" "$lib/$f"
done

if ! grep -qxF "$start" "$rc" 2>/dev/null; then
  if [ -s "$rc" ] && [ -n "$(tail -c 1 "$rc")" ]; then echo >> "$rc"; fi
  printf '%s\n' "$start" "[ -r $lib/aliases.sh ] && . $lib/aliases.sh" "$end" >> "$rc"
fi

# 지난번에 지우며 남긴 머신들. 새로 깔 때만이다: 업데이트 때 블록이 없으면 사람이 다 뺀 것이다.
# 남긴 파일은 여기서 지우지 않는다: 이 설치가 실패하면 엔진이 ~/.ssh/config 를 되돌려 목록이 어디에도 없게 된다. uninstall.sh 가 치운다
saved=$POCKETOP_EXT_CONFIG/machines
if [ "$POCKETOP_ACTION" = install ] && [ -s "$saved" ]; then
  python3 -B -c 'import sys; sys.path.insert(0, "py"); import machines; machines.restore(sys.argv[1])' "$saved"
fi

# Claude 를 쓰는 사람에게: 패인별 알림을 끄는 법
if [ -d "$HOME/.claude" ]; then
  mkdir -p "$HOME/.claude/skills/pocketop-ssh"
  cp skill.md "$HOME/.claude/skills/pocketop-ssh/SKILL.md"
fi
