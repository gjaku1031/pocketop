#!/bin/bash
# 스타터 확장 시험 (#145, #216): extensions/starter 를 컨테이너의 진짜 Plasma·KWin 에 깔고 지운다 (plasma-container/starter.sh).
#  - 설정 '메뉴 막대와 독' 을 끄면 아래 막대 하나가 되고 독의 아이콘을 그리로 옮긴다. 켜면 다시 위 막대와 독
#  - 기본 막대가 위 막대와 왼쪽 독이 되고, 고정한 아이콘이 독으로 간다. 다시 로그인해도, 또 불러도 그대로다
#  - 지우면 배치 파일이 깔기 전 사본과 같고 기본 막대가 돌아온다
#  - 앱의 옛 손질을 쓰던 막대는 건드리지 않는다. 지운 뒤에 그 막대의 칩이 깨진 그림으로 남지 않는다 (F-157)
#  - KWin 이 더한 기본값(모서리, 흔들기)을 읽는 길에 두고, ⌘⌥D 가 등록되고, 지우면 풀린다
#  - Chrome 을 Google 저장소에서 깔고(네트워크와 arm64 가 필요하다), 실행 줄마다 --no-sandbox, 기본 브라우저로 둔다
# 엔진이 하는 일(사본, 허락, 기록)은 ext-engine-test.sh 가 본다. 여기서는 시험이 사본을 뜨고 되돌린다.
# usage: tools/rootfs/starter-test.sh   스크린샷과 로그는 끝에 알리는 폴더에. 이미지를 고르려면 POCKETOP_PLASMA_IMAGE
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
here=$root/tools/rootfs/plasma-container
fail=0
eq() { # eq <이름> <기대> <실제>
  if [[ $2 == "$3" ]]; then printf 'ok   %s\n' "$1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$2" "$3"; fail=1; fi
}
command -v docker > /dev/null || { echo "FAIL docker 없음"; exit 1; }
image=${POCKETOP_PLASMA_IMAGE:-pocketop-plasma-test:$(sha256sum < "$here/Dockerfile" | cut -c1-12)}
docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" - < "$here/Dockerfile" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
out=$(mktemp -d "${TMPDIR:-/tmp}/pocketop-starter-test.XXXXXX")
timeout 600 docker run --rm --cap-add SYS_NICE -v "$root/extensions:/ext:ro" -v "$here:/pocketop:ro" -v "$out:/out" "$image" bash /pocketop/starter.sh > "$out/all.log" 2>&1
v() { sed -n "s/^$1=//p" "$out/result.txt" 2>/dev/null; }
before=$(v before)
eq "깔기 전: KDE 기본 막대 하나 (아래)" "bottom" "${before%%:*}"
placed="top:org.kde.plasma.kickoff,connect,org.kde.plasma.appmenu,org.kde.plasma.panelspacer,org.kde.plasma.systemtray,status left:org.kde.plasma.icontasks"
eq "깐 뒤: 위 막대와 왼쪽 독" "$placed" "$(v placed)"
eq "고른 것이 없으면 독에 기본 넷" "preferred://browser,preferred://filemanager,applications:org.kde.konsole.desktop,applications:systemsettings.desktop" "$(v launchers)"
eq "막대 테마" "pocketop" "$(v theme)"
eq "Chrome: 실행 줄 셋에 --no-sandbox, 기본 브라우저" "3 google-chrome.desktop" "$(v chrome)"
eq "독은 저절로 숨는다" "autohide" "$(v hiding)"
eq "⌘⌥D 두 번: 보임, 숨김" "none autohide" "$(v toggled)"
eq "설정에서 끄면 보인다" "none" "$(v setting)"
eq "막대 높이: 처음 값, 설정에서 바꾼 값, 다시 로그인한 뒤" "34 44 28 28" "$(v height)"
eq "또 불러도, 다시 로그인해도 그대로" "$placed" "$(v again)"
eq "배치를 끄면 아래 막대 하나 (KDE 의 처음 차례)" "bottom:org.kde.plasma.kickoff,org.kde.plasma.pager,org.kde.plasma.icontasks,org.kde.plasma.marginsseparator,org.kde.plasma.systemtray,org.kde.plasma.digitalclock,org.kde.plasma.showdesktop" "$(v unplaced)"
eq "독의 아이콘은 아래 막대로" "$(v docked)" "$(v unpinned)"
eq "끈 동안에는 데스크탑이 떠도 다시 놓지 않는다" "$(v unplaced)" "$(v unplaced_kept)"
eq "다시 켜면 위 막대와 독" "$placed" "$(v replaced)"
eq "카메라·마이크 칩: 없다가 2초 안에 나란히 서고, 차례를 바꾸면 자리도 바뀐다" "- - / 42 / 84" "$(v media)"
eq "지우면 배치 파일이 깔기 전과 같다" "same" "$(v restored)"
eq "지운 뒤의 막대 = 깔기 전" "$before" "$(v after)"
eq "고정한 아이콘은 독으로 옮긴다" "applications:org.kde.dolphin.desktop,applications:org.kde.kate.desktop" "$(v pinned)"
eq "Pocketop 위젯이 있는 위 막대는 그대로" "kept" "$(v legacy)"
eq "옛 손질의 막대: 지운 뒤에도 칩이 그려지고 배치가 같다" "had drawn same" "$(v chips)"
eq "KWin: 다음에 뜰 때 모서리·흔들기 끄기를 읽는다" "/ None/false" "$(v kwin)"
eq "KWin: ⌘⌥D 가 등록되고 지우면 풀린다" "0 1 0" "$(v shortcut)"
echo "스크린샷·로그: $out"
exit $fail
