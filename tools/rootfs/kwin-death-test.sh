#!/bin/bash
# KWin 이 죽은 데스크탑 시험 (#114): 저장소의 deck-desktop·deck-kwin 을 컨테이너의 진짜 Plasma 로 띄우고 KWin 을 죽인다 (plasma-container/kwin-death.sh).
#  - 쓰는 중에 죽든 뜨는 도중에 죽든 데스크탑의 맨 위 프로세스가 끝난다: 앱(gui/DesktopOwner)은 그것으로 죽은 줄 안다
#  - 치우고 다시 띄우면 뜬다. 열려 있던 프로그램은 닫힌다 (모니터 안내가 그렇게 말한다)
#  - 멈춘 KWin 은 소켓이 열려 있어도 답하지 않는다: 앱이 '떴다' 로 보지 않는다 (GuiService.answers)
#  - 로그아웃은 죽은 것으로 보지 않는다
# 이미지는 plasma-container-test.sh 와 같다 (없으면 만든다, 몇 분). 시험은 1분쯤.
# usage: tools/rootfs/kwin-death-test.sh   (이미지를 고르려면 DECK_PLASMA_IMAGE, 게스트 로그까지 보려면 SHOW=1)
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
here=$root/tools/rootfs/plasma-container
command -v docker > /dev/null || { echo "FAIL docker 없음"; exit 1; }
image=${DECK_PLASMA_IMAGE:-deck-plasma-test:$(sha256sum < "$here/Dockerfile" | cut -c1-12)}
if ! docker image inspect "$image" > /dev/null 2>&1; then
  echo "… docker 이미지 $image 만드는 중 (ubuntu:26.04 + Plasma, 몇 분)"
  docker build -q -t "$image" - < "$here/Dockerfile" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
fi
# SYS_NICE: 컨테이너의 kwin_wayland 파일에 그 권한이 붙어 있어 없으면 실행되지 않는다
out=$(timeout 400 docker run --rm --cap-add SYS_NICE -e SHOW="${SHOW:-}" -v "$root/guest/assets/linux:/guest:ro" -v "$here:/deck:ro" "$image" \
  bash /deck/kwin-death.sh 2>&1) || true
[ -z "${SHOW:-}" ] || printf '%s\n' "$out"
fail=0
eq() { # eq <이름> <열쇠> <기대>
  local got; got=$(sed -n "s/^$2=//p" <<< "$out")
  if [[ $got == "$3" ]]; then printf 'ok   %s\n' "$1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$3" "$got"; fail=1; fi
}
eq "데스크탑이 떠서 답한다" up yes
eq "프로그램 하나를 연다" app_before yes
eq "쓰는 중에 KWin 이 SEGV: 데스크탑이 끝난다 (143 = deck-kwin 이 끝냄)" crash_end 143
eq "열려 있던 프로그램은 닫힌다" app_after no
eq "치우고 다시 띄우면 뜬다" again yes
eq "멈춘 KWin 은 답하지 않는다" stopped no
eq "KWin 이 KILL: 데스크탑이 끝난다" kill_end 143
eq "뜨는 도중에 KWin 이 KILL: 데스크탑이 끝난다" early_end 143
eq "로그아웃: 데스크탑이 스스로 끝난다" logout_end 0
eq "로그아웃을 KWin 의 죽음으로 보지 않는다" logout_log 0
exit $fail
