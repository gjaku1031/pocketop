#!/bin/sh
# 사람의 셸이 부르는 파일을 판이 바뀌어도 같은 자리에 놓는다. 여러 번 돌아도 같은 결과다 (규격 3.10)
set -eu
lib=/usr/local/lib/pocketop-ssh bin=/usr/local/bin sbin=/usr/local/sbin
mkdir -p "$POCKETOP_EXT_STATE"

# 앱이 머신 붙기를 준비해 주던 우분투면 하던 대로 이어 간다 (py/watch.keep_old_ways). 앱의 줄은 이 설치가 끝난 뒤 앱이 거둔다
if [ "$POCKETOP_ACTION" = install ] && grep -q '^# >>> Deck: herdr ' "$HOME/.bashrc" 2>/dev/null; then
  : > "$POCKETOP_EXT_STATE/moved"
fi

# 옆에 다 놓고 이름을 바꾼다: 도는 herdr 가 부르는 파일이 반쯤 쓰인 때가 없게
put() {
  mkdir -p "${2%/*}"
  cp "$1" "$2.new"
  mv -f "$2.new" "$2"
}
(cd lib && find . -type f) | while read -r f; do put "lib/$f" "$lib/$f"; done
rm -f "$lib/aliases.sh"   # 1.0.2 까지 있던 것
put lib/bin/goto "$bin/goto"
put lib/bin/herdr "$sbin/herdr"

# 지난번에 지우며 남긴 머신들. 새로 깔 때만이다: 업데이트 때 블록이 없으면 사람이 다 뺀 것이다.
# 남긴 파일은 여기서 지우지 않는다: 이 설치가 실패하면 엔진이 ~/.ssh/config 를 되돌려 목록이 어디에도 없게 된다. uninstall.sh 가 치운다
saved=$POCKETOP_EXT_CONFIG/machines
if [ "$POCKETOP_ACTION" = install ] && [ -s "$saved" ]; then
  python3 -B -c 'import sys; sys.path.insert(0, "py"); import machines; machines.restore(sys.argv[1])' "$saved"
fi
: > "$POCKETOP_EXT_STATE/installed"   # uninstall.sh 가 본다

# Claude 를 쓰는 사람에게: 패인별 알림을 끄는 법
if [ -d "$HOME/.claude" ]; then
  mkdir -p "$HOME/.claude/skills/pocketop-ssh"
  cp skill.md "$HOME/.claude/skills/pocketop-ssh/SKILL.md"
fi

# 이름만 쳐서 붙던 홈이면 그 이름들을 남긴다. ~/.bashrc 는 선언한 파일이 아니라 엔진이 되돌리지 못하므로 맨 끝에 한다
python3 -B -c 'import sys; sys.path.insert(0, "py"); import keep_names; keep_names.main()'
