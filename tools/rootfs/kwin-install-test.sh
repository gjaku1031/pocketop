#!/bin/bash
# pocketop-kwin-install 이 무엇을 바꾸고 언제 손대지 않는지 (ADR-0084). 버리는 우분투 26.04 컨테이너의 진짜 apt·dpkg 로, 여기서 만든 빈 KWin 꾸러미로 본다.
# 진짜 KWin deb 로 보는 것은 손으로: tools/kwin-build/leak-test.sh 의 이미지에서 (ADR-0084)
# usage: tools/rootfs/kwin-install-test.sh   (docker, 이미지가 있으면 20초). 하나라도 틀리면 1. 서로 상관없는 묶음은 컨테이너를 따로 두고 나란히 돈다
#   POCKETOP_KWIN_INSTALL=<저장소 안의 경로>  다른 판의 스크립트로 돌린다 (고치기 전 것이 지는지 볼 때)
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
GROUPS_=(keep "cut 1 8" "cut 9 15" hold)
if [ "${1:-}" != --inside ]; then
  out=$(mktemp -d); trap 'rm -rf "$out"' EXIT; pids=(); bad=0
  for i in "${!GROUPS_[@]}"; do
    # shellcheck disable=SC2086  # 묶음의 이름과 인자
    docker run --rm --network none -e POCKETOP_KWIN_INSTALL -v "$root:/repo:ro" ubuntu:26.04 bash /repo/tools/rootfs/kwin-install-test.sh --inside ${GROUPS_[i]} > "$out/$i" 2>&1 &
    pids+=($!)
  done
  for i in "${!pids[@]}"; do wait "${pids[i]}" || bad=1; echo "== ${GROUPS_[i]}"; cat "$out/$i"; done
  exit "$bad"
fi
script=/repo/${POCKETOP_KWIN_INSTALL:-guest/rootfs/usr/local/sbin/pocketop-kwin-install}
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
run() { bash "$script" "$@" > /tmp/log 2>&1; }
mark=/var/lib/pocketop/desktop-installed; mkdir -p "${mark%/*}"
# 진짜 꾸러미와 같은 의존성: kwin-common 과 kwin-wayland 가 같은 판의 kwin-data·kwin-common 과 그 판 이상의 libkwin6 를 바란다
for v in 1 2; do
  d=/old; [ $v = 1 ] || d=/new
  deb $d kwin-data 4:$v
  deb $d kwin-common 4:$v "Depends: kwin-data (= 4:$v), libkwin6 (>= 4:$v)"
  deb $d kwin-wayland 4:$v "Depends: kwin-common (= 4:$v), kwin-data (= 4:$v), libkwin6 (>= 4:$v)"
done
deb /old libkwin6 4:1
deb /new libkwin6 4:2+fix
LIB=broken deb /bad libkwin6 4:3
deb /needs libkwin6 4:3 'Depends: not-here'
deb /removes libkwin6 4:3 'Conflicts: kwin-common'
busy=/var/lib/pocketop/kwin-installing
fresh() { rm -f "$busy"; dpkg -i --force-all /old/*.deb > /dev/null 2>&1; apt-mark hold "${NAMES[@]}" > /dev/null; printf 'pack=p\nkwin=old\nmesa=m\n' > "$mark"; }
held() { apt-mark showhold | xargs; }
# 판이 그대로고 hold 가 남았는지
kept() { same "$1: 실패로 끝난다" 1 "$((code != 0))"; same "$1: 앞 판이 남는다" "4:1 4:1 4:1 4:1 " "$(have)"; same "$1: hold 가 남는다" "${NAMES[*]}" "$(held)"; same "$1: 표시를 고치지 않는다" kwin=old "$(grep kwin= $mark)"; }

# 앱처럼 부른다 (KwinUpdate.needed): 판이 다르거나 끝나지 않은 꾸러미의 deb 만 주고, 깔 것이 없는데 표시가 남았으면 묶기만
resume() {
  local p v need=()
  for p in "${NAMES[@]}"; do
    v=4:2; [ "$p" != libkwin6 ] || v=4:2+fix
    [ "$(dpkg-query -W -f='${db:Status-Status} ${Version}' "$p")" = "installed $v" ] || need+=("/new/${p}_${v#4:}.deb")
  done
  if [ ${#need[@]} != 0 ]; then run "${need[@]}"; elif [ -e "$busy" ]; then run --holds; fi
}
# 다 됐는지: 판·묶음·성한 apt, 남긴 것 없음
whole() { same "$1" "4:2 4:2 4:2 4:2+fix / ${NAMES[*]} / 0 / " "$(have)/ $(held) / $(apt-get check > /dev/null 2>&1; echo $?) / $(ls -A /var/tmp; ls -d "$busy" 2> /dev/null)"; }

case ${2:-} in
keep)
fresh; run /bad/libkwin6_3.deb; code=$?; kept "새 KWin 이 뜨지 않으면"
run /needs/libkwin6_3.deb; code=$?; kept "의존성이 맞지 않으면"
run /removes/libkwin6_3.deb; code=$?; kept "다른 꾸러미를 지워야 하면"
cp /new/libkwin6_2+fix.deb '/tmp/libkwin6_4:2.deb'; run '/tmp/libkwin6_4:2.deb'; code=$?; kept "apt 가 deb 를 건너뛰면"
run libkwin6; same "경로가 아니면 돌지 않는다" 2 $?

run /new/{kwin-common_2,kwin-data_2,kwin-wayland_2,libkwin6_2+fix}.deb; same "묶어 둔 것도 넷 다 올린다" 0 $?
same "바뀐 판" "4:2 4:2 4:2 4:2+fix " "$(have)"
same "hold 를 다시 건다" "${NAMES[*]}" "$(held)"
same "표시의 kwin 줄만 고친다" "pack=p mesa=m kwin=4:2" "$(xargs < "$mark")"
same "임시 폴더를 남기지 않는다" "" "$(ls /var/tmp)"
run /new/libkwin6_2+fix.deb; same "다시 돌려도 된다" 0 $?
;;
cut)
# 꾸러미 넷을 까는 도중에 죽은 자리: 어느 것이 풀렸든 이어서 끝난다. 묶음은 dpkg 가 풀었고 표시 파일이 남아 있다
for ((m = $3; m <= $4; m++)); do
  fresh; cut=(); names=''
  for k in 0 1 2 3; do (( (m >> k) & 1 )) || continue; cut+=("$(ls /new/"${NAMES[k]}"_*.deb)"); names+=" ${NAMES[k]}"; done
  echo "${NAMES[*]} " > "$busy"; dpkg --force-all --unpack "${cut[@]}" > /dev/null 2>&1
  resume; whole "풀린 채 끊긴 것을 이어서 끝낸다:$names"
done
;;
hold)
# 꾸러미 하나를 푸는 도중에 죽은 것 (reinstreq half-installed): 그대로는 apt 가 아무 일도 하지 않는다
half() { awk 'BEGIN { RS = ""; ORS = "\n\n" } /^Package: libkwin6\n/ { sub(/Status: [^\n]*/, "Status: install reinstreq half-installed") } { print }' /var/lib/dpkg/status > /tmp/status; cp /tmp/status /var/lib/dpkg/status; }
new() { fresh; dpkg -i --force-all /new/*.deb > /dev/null 2>&1; }   # 다 깔리고 묶음은 dpkg 가 푼 상태
fresh; echo "${NAMES[*]} " > "$busy"; half; resume; whole "푸는 도중에 끊긴 것을 이어서 끝낸다"
fresh; dpkg --force-all --unpack /new/kwin-common_2.deb > /dev/null 2>&1; before=$(have)
run /needs/libkwin6_3.deb /new/kwin-{data,wayland}_2.deb; same "끊긴 뒤라도 의존성이 맞지 않으면 실패로 끝난다" 1 $?
same "끊긴 뒤라도 의존성이 맞지 않으면 손대지 않는다" "$before" "$(have)"

# 다 깔린 뒤 다시 묶기 전에 죽은 것
apt-mark hold "${NAMES[@]}" > /dev/null
(
  # 묶는 순간에 스크립트를 죽이는 apt-mark
  mkdir -p /tmp/die
  # shellcheck disable=SC2016  # $PPID 는 그 apt-mark 가 읽는다
  printf '#!/bin/bash\nkill -9 $PPID\n' > /tmp/die/apt-mark; chmod +x /tmp/die/apt-mark
  fresh; PATH=/tmp/die:$PATH run /new/{kwin-common_2,kwin-data_2,kwin-wayland_2,libkwin6_2+fix}.deb
) 2> /dev/null
same "묶기 전에 죽으면 풀린 채다" "4:2 4:2 4:2 4:2+fix / " "$(have)/ $(held)"
resume; whole "묶기 전에 끊긴 것을 다시 묶는다"
new; resume; same "표시가 없으면 사람이 푼 것이라 묶지 않는다" "" "$(held)"
fresh; apt-mark unhold kwin-data > /dev/null; run /new/{kwin-common_2,kwin-data_2,kwin-wayland_2,libkwin6_2+fix}.deb
same "사람이 미리 푼 꾸러미는 풀린 채로 둔다" "kwin-common kwin-wayland libkwin6" "$(held)"

# 다른 apt 가 잠금을 쥐고 있다: 끝까지 안 놓으면 75, 곧 놓으면 기다렸다 한다
lock() { perl -e 'use Fcntl; open(my $f, ">", "/var/lib/dpkg/lock-frontend") or die; my $l = pack("s s x4 q q i x4", F_WRLCK, 0, 0, 0, 0); fcntl($f, F_SETLK, $l) or die; $| = 1; print "x\n"; close STDOUT; sleep shift' "$1" > /tmp/locked & for _ in {1..50}; do [ ! -s /tmp/locked ] || return 0; sleep 0.1; done; echo "FAIL 잠그지 못함"; fail=1; }
fresh; lock 40; run /new/{kwin-common_2,kwin-data_2,kwin-wayland_2,libkwin6_2+fix}.deb; code=$?; kept "다른 apt 가 돌면"; same "다른 apt 가 돌면 75" 75 $code
kill %% 2> /dev/null; wait; rm -f /tmp/locked
lock 3; resume; whole "잠금을 곧 놓으면 기다렸다 한다"
;;
esac
exit $fail
