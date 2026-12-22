#!/bin/bash
# pocketop-kwin-install 이 무엇을 바꾸고 언제 손대지 않는지 (ADR-0084). 버리는 우분투 26.04 컨테이너의 진짜 apt·dpkg 로, 여기서 만든 빈 KWin 꾸러미로 본다.
# 진짜 KWin deb 로 보는 것은 손으로: tools/kwin-build/leak-test.sh 의 이미지에서 (ADR-0084)
# usage: tools/rootfs/kwin-install-test.sh   (docker, 이미지가 있으면 10초). 하나라도 틀리면 1
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
if [ "${1:-}" != --inside ]; then
  exec docker run --rm --network none -v "$root:/repo:ro" ubuntu:26.04 bash /repo/tools/rootfs/kwin-install-test.sh --inside
fi
fail=0; NAMES=(kwin-common kwin-data kwin-wayland libkwin6)
same() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: '$3' (바란 것 '$2')"; tail -20 /tmp/log; fail=1; fi; }
# 꾸러미 하나: deb <폴더> <이름> <판> [control 에 더할 줄]. KWin 은 '--version' 에 답하는 스크립트이고, libkwin.so.6 자리의 파일이 'ok' 일 때만 뜬다
deb() {
  local d; d=$(mktemp -d); mkdir -p "$d/DEBIAN" "$1"
  printf 'Package: %s\nVersion: %s\nArchitecture: all\nMaintainer: test <test@example.com>\nDescription: test\n' "$2" "$3" > "$d/DEBIAN/control"
  [ -z "${4:-}" ] || printf '%s\n' "$4" >> "$d/DEBIAN/control"
  case $2 in
    libkwin6) mkdir -p "$d/usr/lib/test-linux-gnu"; echo "${LIB:-ok}" > "$d/usr/lib/test-linux-gnu/libkwin.so.6" ;;
    kwin-wayland) mkdir -p "$d/usr/bin"; cat > "$d/usr/bin/kwin_wayland" <<'S'
#!/bin/bash
IFS=:; for p in $LD_LIBRARY_PATH; do [ ! -e "$p/libkwin.so.6" ] || { read -r l < "$p/libkwin.so.6"; [ "$l" = ok ]; exit; }; done
read -r l < /usr/lib/test-linux-gnu/libkwin.so.6; [ "$l" = ok ]
S
      chmod +x "$d/usr/bin/kwin_wayland" ;;
  esac
  dpkg-deb -b "$d" "$1/$2_${3#*:}.deb" > /dev/null
}
have() { dpkg-query -W -f='${Version} ' "${NAMES[@]}"; }
run() { bash /repo/guest/rootfs/usr/local/sbin/pocketop-kwin-install "$@" > /tmp/log 2>&1; }
mark=/var/lib/pocketop/desktop-installed; mkdir -p "${mark%/*}"
for p in "${NAMES[@]}"; do deb /old "$p" 4:1; deb /new "$p" 4:2; done
deb /new libkwin6 4:2+fix
LIB=broken deb /bad libkwin6 4:3
deb /needs libkwin6 4:3 'Depends: not-here'
deb /removes libkwin6 4:3 'Conflicts: kwin-common'
fresh() { dpkg -i --force-all /old/*.deb > /dev/null 2>&1; apt-mark hold "${NAMES[@]}" > /dev/null; printf 'pack=p\nkwin=old\nmesa=m\n' > "$mark"; }
held() { apt-mark showhold | xargs; }
# 판이 그대로고 hold 가 남았는지
kept() { same "$1: 실패로 끝난다" 1 "$((code != 0))"; same "$1: 앞 판이 남는다" "4:1 4:1 4:1 4:1 " "$(have)"; same "$1: hold 가 남는다" "${NAMES[*]}" "$(held)"; same "$1: 표시를 고치지 않는다" kwin=old "$(grep kwin= $mark)"; }

fresh; run /bad/libkwin6_3.deb; code=$?; kept "새 KWin 이 뜨지 않으면"
run /needs/libkwin6_3.deb; code=$?; kept "의존성이 맞지 않으면"
run /removes/libkwin6_3.deb; code=$?; kept "다른 꾸러미를 지워야 하면"
cp /new/libkwin6_2.deb '/tmp/libkwin6_4:2.deb'; run '/tmp/libkwin6_4:2.deb'; code=$?; kept "apt 가 deb 를 건너뛰면"
run libkwin6; same "경로가 아니면 돌지 않는다" 2 $?

run /new/{kwin-common_2,kwin-data_2,kwin-wayland_2,libkwin6_2+fix}.deb; same "묶어 둔 것도 넷 다 올린다" 0 $?
same "바뀐 판" "4:2 4:2 4:2 4:2+fix " "$(have)"
same "hold 를 다시 건다" "${NAMES[*]}" "$(held)"
same "표시의 kwin 줄만 고친다" "pack=p mesa=m kwin=4:2" "$(xargs < "$mark")"
same "임시 폴더를 남기지 않는다" "" "$(ls /var/tmp)"
run /new/libkwin6_2+fix.deb; same "다시 돌려도 된다" 0 $?

fresh; dpkg --force-all --unpack /new/libkwin6_2+fix.deb > /dev/null 2>&1   # 깔다가 죽은 것
run /new/{kwin-common_2,kwin-data_2,kwin-wayland_2,libkwin6_2+fix}.deb; same "깔다 끊긴 것을 이어서 끝낸다" 0 $?
same "끝난 뒤의 판" "4:2 4:2 4:2 4:2+fix " "$(have)"
exit $fail
