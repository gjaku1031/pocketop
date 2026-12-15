#!/bin/bash
# 진짜 plasmashell 로 데스크탑 위 막대 시험 (#486): 저장소의 Pocketop 파일(갱신 스크립트·위젯·패널 테마)을 컨테이너의 Plasma 6.6.7 에 넣고 띄운다.
# 빈 홈과 알림만이 아니던 홈(#449 까지 거친 홈) 둘 다 (plasma-container/session.sh):
#  - 트레이 안 위젯은 알림 하나, 알림 서버 주인이 생기고 notify-send 가 1초 안 (트레이·알림 위젯이 없으면 25초, F-48)
#  - 클립보드 기능은 삶: Klipper D-Bus 가 생기고, 복사한 프로그램이 끝난 뒤에도 붙여넣기 (Pocketop 위젯의 PocketopClipboard.qml)
#  - 종 글리프와 Pocketop 칩 사이 = 칩끼리 간격 TopBarLayout.CHIP_GAP (사용자 12-09)
# 처음에 docker 이미지(plasma-container/Dockerfile, 이름에 그 해시)를 만든다 — 몇 분. 스크린샷·로그는 끝에 알리는 폴더에 남는다.
# usage: tools/rootfs/plasma-container-test.sh   (mac-desktop-test.sh --plasma 도 이것을 부른다. 이미지를 고르려면 POCKETOP_PLASMA_IMAGE)
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
here=$root/tools/rootfs/plasma-container
plasma=$root/guest/rootfs/usr/share/plasma
fail=0
eq() { # eq <이름> <기대> <실제>
  if [[ $2 == "$3" ]]; then printf 'ok   %s\n' "$1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$2" "$3"; fail=1; fi
}
command -v docker > /dev/null || { echo "FAIL docker 없음"; exit 1; }
image=${POCKETOP_PLASMA_IMAGE:-pocketop-plasma-test:$(sha256sum < "$here/Dockerfile" | cut -c1-12)}
if ! docker image inspect "$image" > /dev/null 2>&1; then
  echo "… docker 이미지 $image 만드는 중 (ubuntu:26.04 + Plasma, 몇 분)"
  docker build -q -t "$image" - < "$here/Dockerfile" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
fi
out=$(mktemp -d "${TMPDIR:-/tmp}/pocketop-plasma-test.XXXXXX")
docker run --rm -v "$root/guest/rootfs/usr/local/share/pocketop/desktop-tweaks/updates:/pocketop-updates:ro" -v "$here:/pocketop:ro" \
  -v "$plasma/plasmoids/io.github.gjaku1031.pocketop.bar:/usr/share/plasma/plasmoids/io.github.gjaku1031.pocketop.bar:ro" \
  -v "$plasma/desktoptheme/pocketop:/usr/share/plasma/desktoptheme/pocketop:ro" -v "$out:/out" "$image" bash /pocketop/start.sh > /dev/null 2>&1 || true
gap=$(grep -o 'CHIP_GAP = [0-9]*' "$root/android/app/src/main/java/io/github/gjaku1031/pocketop/ui/TopBarLayout.java" | grep -o '[0-9]*$')
for home in empty old; do
  v() { sed -n "s/^$1=//p" "$out/$home.txt" 2>/dev/null; }
  eq "plasmashell ($home 홈): 트레이 안 위젯은 알림 하나" org.kde.plasma.notifications "$(v trays)"
  eq "plasmashell ($home 홈): 알림 서버 주인이 생기고 notify-send 1초 안 ($(v notify_secs)초)" "yes yes" \
    "$(v notify_owner) $(awk -v s="$(v notify_secs)" 'BEGIN { print (s != "" && s < 1) ? "yes" : "no" }')"
  eq "plasmashell ($home 홈): Klipper D-Bus, 복사한 프로그램이 끝난 뒤 붙여넣기 (클립보드 기능은 삶)" "yes pocketop-clip-$home pocketop-clip-$home" \
    "$(v klipper_owner) $(v paste) $(v klipper)"
  eq "plasmashell ($home 홈): 종과 Pocketop 칩 사이 = CHIP_GAP (종 x $(v bell_x), 칩 x $(v chip_x), 종 $(v bell_w)×$(v bell_h))" "$gap" "$(v gap)"
done
echo "위 막대 스크린샷: $out/empty-top.png $out/old-top.png (plasmashell 로그 $out/*.log)"
exit $fail
