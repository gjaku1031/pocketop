#!/bin/bash
# 스타터의 앱 단축키 시험 (#145, #216): extensions/starter 를 컨테이너의 진짜 Plasma·KWin 에 깔고 지운다
# (plasma-container/desktop-ext.sh, 화면 없는 KWin). 엔진이 하는 일(사본, 허락, 기록)은 ext-engine-test.sh 가, 막대와 독은 starter-test.sh 가 본다.
# 터미널 확장(desktop-terminal)의 시험은 #216 에서 그 확장과 함께 저장소를 떠났다.
# menu-key 를 주면 스타터가 ⌘ 만 눌러 시작 메뉴가 열리는 것을 끄고 되돌리는지 본다 (plasma-container/menu-key.sh).
# desk 를 주면 바탕에 놓은 Pocketop 위젯이 가려졌는지를 앱에 알리는지 본다 (#160, plasma-container/desk.sh).
# motion 을 주면 막대의 톱니바퀴가 켠 동안에만 돌고 마스코트는 움직이지 않는지 본다 (#179, plasma-container/motion.sh).
# find-window 를 주면 모니터 검색창의 창 찾기(guest/assets/linux/pocketop-favourite.py 의 windows·focus)를 본다 (#160, plasma-container/find-window.sh).
# menu-hangul 을 주면 앱 메뉴를 열고 바로 친 첫 글자가 한글이 되는지 본다 (F-171, plasma-container/menu-hangul.sh).
# keys 를 주면 깔자마자 쥐는 전역 단축키가 없는지, launcher 에서 갈아탄 뒤에도 키가 그대로인지, 겹친 키와 굳은 항목을 다루는지 본다 (#175, #200, #216, plasma-container/ext-keys.sh).
# usage: tools/rootfs/desktop-ext-test.sh [keys|menu-key|menu-hangul|desk|motion|find-window]   로그는 끝에 알리는 폴더에. 처음에는 이미지를 만드느라 몇 분 걸린다
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
case ${1:-} in '') script=desktop-ext ;; keys) script=ext-keys ;; menu-key) script=menu-key ;; menu-hangul|desk|motion|find-window) script=$1 ;; *) echo "usage: $0 [keys|menu-key|menu-hangul|desk|motion|find-window]" >&2; exit 2 ;; esac
here=$root/tools/rootfs/plasma-container
command -v docker > /dev/null || { echo "FAIL docker 없음"; exit 1; }
base=pocketop-plasma-test:$(sha256sum < "$here/Dockerfile" | cut -c1-12)
docker image inspect "$base" > /dev/null 2>&1 || docker build -q -t "$base" - < "$here/Dockerfile" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
# 게스트에는 있고 시험 이미지에는 없는 것: gdbus 와 앱 몇
more="FROM $base
RUN apt-get update && apt-get install -y --no-install-recommends libglib2.0-bin libgl1-mesa-dri konsole dolphin systemsettings kate && rm -rf /var/lib/apt/lists/*"
image=pocketop-desktop-ext-test:$(sha256sum <<< "$more" | cut -c1-12)
docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" - <<< "$more" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
out=$(mktemp -d "${TMPDIR:-/tmp}/pocketop-desktop-ext-test.XXXXXX")
if [ "$script" = ext-keys ]; then   # 확장 launcher 의 1.2.1 (스타터가 이어받는 판, #216)
  mkdir "$out/old"
  git -C "$root" archive 8573f56921e87e5834cd7647b27f278777a3da18 extensions/launcher | tar -x -C "$out/old" --strip-components=1 || { echo "FAIL launcher 의 묶음 꺼내기"; exit 1; }
fi
timeout 900 docker run --rm --cap-add SYS_NICE -v "$root/extensions:/ext:ro" -v "$root/guest:/guest:ro" -v "$here:/pocketop:ro" -v "$out:/out" "$image" bash "/pocketop/$script.sh" > "$out/all.log" 2>&1
grep -A2 -E '^(ok|FAIL) |^\(' "$out/all.log" | grep -E '^(ok|FAIL) |^\(|^  (기대|실제)'
echo "로그: $out"
grep -q '^끝까지 돌았음$' "$out/all.log" || { echo "FAIL 시험이 중간에 멈춤"; exit 1; }
! grep -q '^FAIL ' "$out/all.log"
