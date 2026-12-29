#!/bin/bash
# 다른 apt 가 잠금을 쥐고 있을 때 앱의 게스트 스크립트 다섯이 기다렸다 끝까지 도는지. 버리는 우분투 26.04 컨테이너의 진짜 apt·dpkg 와 여기서 만든 빈 꾸러미로 본다.
# 사람이 치는 apt 는 기다리게 하지 않는다: 옵션은 apt.conf.d 가 아니라 스크립트 안에만 있다. pocketop-kwin-install 은 kwin-install-test.sh 가 본다
# usage: tools/rootfs/apt-lock-test.sh   (docker, 이미지가 있으면 15초). 하나라도 틀리면 1. 스크립트마다 컨테이너를 따로 두고 나란히 돈다
#   POCKETOP_SBIN=<저장소 안의 폴더>  다른 판의 스크립트로 돌린다 (망가뜨린 것이 지는지 볼 때). 옆에 ../lib/pocketop 이 있어야 한다
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
SCRIPTS=(guest-setup desktop-install desktop-remove wine-install wine-remove)
if [ "${1:-}" != --inside ]; then
  out=$(mktemp -d); trap 'rm -rf "$out"' EXIT; pids=(); bad=0
  from=${POCKETOP_SBIN:-guest/rootfs/usr/local/sbin}
  # 잠금은 처음 한 번만 잡아 보므로, 그 뒤의 apt-get 에도 옵션이 있는지는 글로 본다
  for s in "${SCRIPTS[@]}"; do
    left=$(grep -nE 'apt-get +(-y +)?(install|purge|remove|upgrade|autoremove)' "$root/$from/pocketop-$s" | grep -vE '^[0-9]+: *#')
    if [ -z "$left" ]; then echo "ok   $s: 깔고 지우는 apt-get 이 모두 잠금을 기다린다"; else echo "FAIL $s: 기다리지 않는 apt-get: $left"; bad=1; fi
  done
  for s in "${SCRIPTS[@]}"; do
    docker run --rm --network none -e SBIN="/repo/$from" -v "$root:/repo:ro" ubuntu:26.04 bash /repo/tools/rootfs/apt-lock-test.sh --inside "$s" > "$out/$s" 2>&1 &
    pids+=($!)
  done
  for i in "${!pids[@]}"; do wait "${pids[i]}" || bad=1; cat "$out/${SCRIPTS[i]}"; done
  exit "$bad"
fi

script=$2; fail=0
same() { if [ "$2" = "$3" ]; then echo "ok   $script: $1"; else echo "FAIL $script: $1: '$3' (바란 것 '$2')"; tail -20 /tmp/log; fail=1; fi; }
# 빈 꾸러미를 저장소 /debs 에: deb <이름> [판]. 판을 주지 않으면 진짜 것보다 높다 (낮으면 이미 있는 꾸러미와 부딪힌다)
deb() {
  local d f; d=$(mktemp -d); f=/debs/$1_${2:-99}_arm64.deb; mkdir -p "$d/DEBIAN" /debs
  printf 'Package: %s\nVersion: %s\nArchitecture: all\nMaintainer: test <test@example.com>\nDescription: test\n' "$1" "${2:-9:99}" > "$d/DEBIAN/control"
  dpkg-deb -b "$d" "$f" > /dev/null
  { cat "$d/DEBIAN/control"; printf 'Filename: .%s\nSize: %s\nSHA256: %s\n\n' "${f#/debs}" "$(stat -c %s "$f")" "$(sha256sum "$f" | cut -d' ' -f1)"; } >> /debs/Packages
}
status() { dpkg-query -W -f='${db:Status-Status}' "$1" 2> /dev/null || echo gone; }
# 스크립트 안의 배열 하나: array <이름>
array() { bash -c "$(awk -v n="$1=(" 'index($0, n) == 1 { on = 1 } on { print } on && /\)$/ { exit }' "$SBIN/pocketop-$script"); printf '%s\n' \"\${$1[@]}\""; }
rm -f /etc/apt/sources.list.d/*; echo 'deb [trusted=yes] file:/debs ./' > /etc/apt/sources.list.d/test.list
state=/var/lib/pocketop; mkdir -p "$state" /usr/local/share/pocketop /usr/local/sbin
KWIN=(kwin-common kwin-data kwin-wayland libkwin6)

case $script in
guest-setup)
  mapfile -t want < <(array PACKAGES); for p in "${want[@]}"; do deb "$p"; done
  echo 7 > /usr/local/share/pocketop/guest-rev; : > "$state/base"
  mkdir -p /usr/lib/locale/{en_US,ko_KR}.utf8 ;;
desktop-install)
  for p in "${KWIN[@]}"; do deb "$p"; done; dpkg -i /debs/*.deb > /dev/null
  mapfile -t want < <(array EXTRA); for p in "${want[@]}"; do deb "$p"; done
  # 묶음에서 꺼내 둔 Mesa 는 같은 이름의 빈 꾸러미, 해시는 파일이 있으면 맞다고 한다 (꺼내기는 desktop_pack_test.py 가 본다)
  while IFS=_ read -r p v _; do deb "$p" "$v"; want+=("$p"); done < <(array MESA)
  mkdir -p /var/cache/pocketop/debs; while read -r f _; do cp "/debs/$f" /var/cache/pocketop/debs/; done < <(array MESA)
  mkdir -p /fake /usr/local/share/pocketop/desktop-overlay; : > /usr/bin/startplasma-wayland
  # shellcheck disable=SC2016  # 가짜 명령의 글 그대로
  printf '#!/bin/bash\nread -r _ f; [ -e "$f" ]\n' > /fake/sha256sum
  printf '#!/bin/bash\n' | tee /usr/local/sbin/pocketop-removed-apps > /usr/local/sbin/pocketop-runpath-sync
  chmod +x /fake/* /usr/local/sbin/* ;;
desktop-remove)
  want=(plasma-workspace "${KWIN[@]}" plasma-dep); for p in "${want[@]}"; do deb "$p"; done
  dpkg -i /debs/*.deb > /dev/null; apt-mark hold "${KWIN[@]}" > /dev/null; printf '%s\n' "${want[@]}" > "$state/desktop-packages" ;;
wine-install)
  # 이미 깔린 Hangover 와 FEX 의 판을 스크립트에서 읽어 받을 것이 없게 한다
  eval "$(grep -oE '^(VERSION=[^ ]+ TAIL=[^ ]+|FEX_VERSION=[^ ]+)' "$SBIN/pocketop-wine-install" | tr ' ' '\n')"
  deb hangover-wine "$VERSION~resolute$TAIL"; deb fex-emu-wine "$FEX_VERSION"; dpkg -i /debs/*.deb > /dev/null
  deb wine-dep; want=(hangover-wine fex-emu-wine wine-dep); export POCKETOP_WINE_APT=wine-dep
  mkdir -p /fake; printf '#!/bin/bash\n' > /fake/python3; chmod +x /fake/python3 ;;
wine-remove)
  want=(hangover-wine wine-dep); for p in "${want[@]}"; do deb "$p"; done
  dpkg -i /debs/*.deb > /dev/null; echo wine-dep > "$state/wine-packages" ;;
esac
# 지난번에 깔다가 끊긴 것: 풀기만 한 꾸러미와, dpkg 가 상태에 합치지 못한 기록. 이 기록이 남으면 apt-get 은 "dpkg was interrupted" 로 실패한다.
# 잠금을 기다리지 않고 dpkg --configure -a 를 부르면 그 마무리를 건너뛰어 여기에 걸린다
deb half; dpkg --unpack /debs/half_*.deb > /dev/null
awk 'BEGIN { RS = ""; ORS = "\n\n" } /^Package: half\n/' /var/lib/dpkg/status > /var/lib/dpkg/updates/0001
# 목록은 받아 두지 않는다: apt-get update 가 목록의 잠금에 걸리면 깔 것을 찾지 못한다
# shellcheck disable=SC1091,SC2329  # say 는 wait_apt 가 부른다
same "기다릴 것이 없으면 말이 없다" "" "$(say() { echo "$@"; }; . "$SBIN/../lib/pocketop/apt-wait.sh"; wait_apt)"

# 다른 apt 처럼 dpkg 의 잠금 둘을 3초, 목록의 잠금을 5초 쥔다 (fcntl)
mkdir -p /var/lib/apt/lists
perl -MFcntl -e '
sub take {
    open(my $h, ">>", $_[0]) or die;
    my $all = pack("s s x4 q q i x4", F_WRLCK, 0, 0, 0, 0);
    fcntl($h, F_SETLK, $all) or die "lock: $!";
    return $h;
}
my @dpkg = map { take("/var/lib/dpkg/$_") } ("lock-frontend", "lock");
my $lists = take("/var/lib/apt/lists/lock");
open(my $r, ">", "/tmp/held"); close $r; sleep 3; open($r, ">", "/tmp/freed"); close $_ for @dpkg; sleep 2;' &
for _ in {1..100}; do [ ! -e /tmp/held ] || break; sleep 0.05; done
dpkg --configure -a > /dev/null 2>&1; same "잠금이 잡혀 있다" 2 $?
PATH=/fake:$PATH bash "$SBIN/pocketop-$script" > /tmp/log 2>&1; code=$?
same "끝까지 돈다" 0 "$code"
same "잠금이 풀린 뒤에 끝난다" yes "$([ -e /tmp/freed ] && echo yes)"
case $script in *-remove) end=gone ;; *) end=installed ;; esac
same "꾸러미가 모두 $end" "" "$(for p in "${want[@]}"; do [ "$(status "$p")" = "$end" ] || echo "$p"; done)"
same "끊긴 것을 마저 한다" installed "$(status half)"
same "기다린다고 한 번 말한다" 1 "$(grep -c '^== Waiting for another apt' /tmp/log)"
[ "$script" != desktop-install ] || same "묶음을 건다" "$(array HOLD | sort)" "$(apt-mark showhold | sort)"
wait
exit "$fail"
