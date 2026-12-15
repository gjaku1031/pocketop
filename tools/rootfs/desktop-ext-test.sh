#!/bin/bash
# 터미널과 런처 확장 시험 (#145): extensions/desktop-terminal·launcher 를 컨테이너의 진짜 Plasma·KWin·ghostty 에 깔고 지운다
# (plasma-container/desktop-ext.sh, 화면 없는 KWin). 엔진이 하는 일(사본, 허락, 기록)은 ext-engine-test.sh 가 본다.
# window 를 주면 터미널의 창을 앱의 옛 손질(앱 0.5.0 에서 올린 뒤도, #188)과 확장에서 본다 (#151, plasma-container/term-window.sh).
# menu-key 를 주면 맥 스타일 스타터가 ⌘ 만 눌러 시작 메뉴가 열리는 것을 끄고 되돌리는지 본다 (plasma-container/menu-key.sh).
# desk 를 주면 바탕에 놓은 Pocketop 위젯이 가려졌는지를 앱에 알리는지 본다 (#160, plasma-container/desk.sh).
# motion 을 주면 막대의 톱니바퀴와 마스코트가 켠 동안에만 움직이는지 본다 (#179, plasma-container/motion.sh).
# find-window 를 주면 모니터 검색창의 창 찾기(guest/assets/linux/pocketop-favourite.py 의 windows·focus)를 본다 (#160, plasma-container/find-window.sh).
# menu-hangul 을 주면 앱 메뉴를 열고 바로 친 첫 글자가 한글이 되는지 본다 (F-171, plasma-container/menu-hangul.sh).
# keys 를 주면 깔자마자 쥐는 전역 단축키가 없는지, 1.1.0 에서 올린 뒤에 찌꺼기가 없는지, 런처가 겹친 키와 굳은 항목을 다루는지 본다 (#175, #200, plasma-container/ext-keys.sh).
# usage: tools/rootfs/desktop-ext-test.sh [keys|window|menu-key|menu-hangul|desk|motion|find-window]   로그는 끝에 알리는 폴더에. 처음에는 이미지를 만드느라 몇 분 걸린다
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
case ${1:-} in '') script=desktop-ext ;; keys) script=ext-keys ;; window) script=term-window ;; menu-key) script=menu-key ;; menu-hangul|desk|motion|find-window) script=$1 ;; *) echo "usage: $0 [keys|window|menu-key|menu-hangul|desk|motion|find-window]" >&2; exit 2 ;; esac
here=$root/tools/rootfs/plasma-container
command -v docker > /dev/null || { echo "FAIL docker 없음"; exit 1; }
base=deck-plasma-test:$(sha256sum < "$here/Dockerfile" | cut -c1-12)
docker image inspect "$base" > /dev/null 2>&1 || docker build -q -t "$base" - < "$here/Dockerfile" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
# 게스트에는 있고 시험 이미지에는 없는 것: gdbus, 그리고 확장이 까는 ghostty 와 앱 몇
more="FROM $base
RUN apt-get update && apt-get install -y --no-install-recommends ghostty libglib2.0-bin libgl1-mesa-dri konsole dolphin systemsettings kate && rm -rf /var/lib/apt/lists/*"
image=deck-desktop-ext-test:$(sha256sum <<< "$more" | cut -c1-12)
docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" - <<< "$more" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
out=$(mktemp -d "${TMPDIR:-/tmp}/deck-desktop-ext-test.XXXXXX")
if [ "$script" = ext-keys ]; then   # 단축키를 쥐던 마지막 판 (두 확장의 1.1.0)
  mkdir "$out/old"
  git -C "$root" archive 87d70fc6 extensions/desktop-terminal extensions/launcher | tar -x -C "$out/old" --strip-components=1 || { echo "FAIL 1.1.0 의 묶음 꺼내기"; exit 1; }
fi
if [ "$script" = term-window ]; then   # 바탕 터미널이 있던 마지막 판의 게스트 파일 (앱 0.5.0)
  mkdir "$out/old"
  git -C "$root" archive 87d70fc6 guest/assets/linux guest/rootfs/usr | tar -x -C "$out/old" --strip-components=1 || { echo "FAIL 0.5.0 의 파일 꺼내기"; exit 1; }
  mkdir "$out/tweaks"   # 손질이 앱 토글 단축키를 걸던 마지막 판 (#199 앞)
  git -C "$root" archive 6fec4a8d guest/assets/linux | tar -x -C "$out/tweaks" --strip-components=1 || { echo "FAIL 토글을 걸던 판의 파일 꺼내기"; exit 1; }
fi
timeout 900 docker run --rm --cap-add SYS_NICE -v "$root/extensions:/ext:ro" -v "$root/guest:/guest:ro" -v "$here:/deck:ro" -v "$out:/out" "$image" bash "/deck/$script.sh" > "$out/all.log" 2>&1
grep -A2 -E '^(ok|FAIL) |^\(' "$out/all.log" | grep -E '^(ok|FAIL) |^\(|^  (기대|실제)'
echo "로그: $out"
grep -q '^끝까지 돌았음$' "$out/all.log" || { echo "FAIL 시험이 중간에 멈춤"; exit 1; }
! grep -q '^FAIL ' "$out/all.log"
