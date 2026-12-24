#!/bin/bash
# 안드로이드가 netlink 의 묶기와 RTM_GETLINK 를 막아도, 훅 아래에서 Chrome 처럼 묻는 프로그램이 망 장치를 아는지 시험 (pocketop/webrtc.c, patches/pocketop-webrtc.patch, F-187).
# 폰의 SELinux 흉내는 webrtc-test.c 머리. 막지 않은 이 기계의 답과 견준다. 이 기계에 있는 장치가 무엇이든 된다.
# 주소가 바뀐 소식과 많은 장치는 새 망 이름공간에서 본다: root 이거나 사용자 이름공간이 열린 기계에서만 돌고, 아니면 알리고 건너뛴다.
# 공개 CI 는 일반 사용자라 건너뛴다. webrtc.c 를 고쳤으면 sudo 로 한 번 돌린다.
# 진짜 Chrome 으로 보는 것은 webrtc-chrome.sh (손으로).
# 임시 rootfs 는 rootfs.sh 가 만든다.
# usage: tools/hook-build/test/webrtc-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
set -euo pipefail
# shellcheck source=tools/hook-build/test/rootfs.sh
. "$(dirname "$0")/rootfs.sh"
make_root
gcc -O2 -o "$root/usr/bin/webrtc-test" "$here/webrtc-test.c" -pthread
cp "$root/usr/bin/webrtc-test" "$root/usr/bin/wine-webrtc-test"
gcc -O2 -static -DFILTER -o "$t/webrtc-filter" "$here/webrtc-test.c"

# run <막기> <할 일>: 훅 아래에서 (preload 를 비우면 훅 없이, prog 로 다른 프로그램을)
prog=webrtc-test
run() { wrap=("$t/webrtc-filter" "$1"); in_guest "/usr/bin/$prog" "$2" 2>&1; }
verdict() { # verdict <이름> <됐나(0)> <까닭>
  if [ "$2" = 0 ]; then echo "ok   $1"; else echo "FAIL $1 (끝 $2)"; printf '%s\n' "$3" | head -30 | sed 's/^/     | /'; fail=1; fi
}
check() { # check <이름> <막기> <할 일>
  local rc=0 got; got=$(run "$2" "$3") || rc=$?
  if [ "$rc" = 77 ]; then echo "알림: 이 기계에서는 보지 못한다: $1"; else verdict "$1" "$rc" "$got"; fi
}
same() { # same <이름> <바라는 것> <얻은 것>
  local d rc=0; d=$(diff <(sort -u <<< "$2") <(sort -u <<< "$3")) || rc=1; verdict "$1" "$rc" "$d"
}

hooked=$preload
preload=; check "흉내가 폰과 같다: 훅 없이는 묶기와 RTM_GETLINK 가 EACCES, RTM_GETADDR 는 된다" android refused
want=$(run none list); preload=$hooked
echo "이 기계의 목록 (막지 않고 훅 없이):"; sort -u <<< "$want" | sed 's/^/     | /'
grep -q '^net ' <<< "$want" || echo "알림: 이 기계에는 lo 뿐이다. 장치의 플래그만 견준다"

same "막지 않으면: 훅이 있어도 같은 목록" "$want" "$(run none list)"
same "막히면: 장치의 이름·플래그와 WebRTC 에 줄 주소가 막지 않았을 때와 같다" "$want" "$(run android list || true)"

mkdir -p "$root/etc"; echo 0123456789abcdef0123456789abcdef > "$root/etc/machine-id"
got=$(run android mac) || true; rc=0
grep -q '^mac lo 772 00:00:00:00:00:00$' <<< "$got" || rc=1
while read -r word name _ mac; do
  if [ "$word" != mac ] || [ "$name" = lo ]; then continue; fi
  real=$(cat "/sys/class/net/$name/address" 2>/dev/null || true)
  if [ "$mac" = "$real" ] || [ $((16#${mac:0:2} & 3)) != 2 ]; then rc=1; got+=$'\n'"$name: $mac 이 지어낸 주소가 아니다"; fi
done <<< "$got"
verdict "진짜 MAC 은 주지 않는다: 루프백은 0, 나머지는 지어낸 로컬 관리 주소" "$rc" "$got"

check "recv·recvfrom·recvmsg·MSG_PEEK·MSG_TRUNC 로 읽어도 커널의 덤프 꼴" android readers
check "다 읽으면 조용하고, 다시 묻고 되풀이해도 된다" android quiet
check "대신하지 않는 청은 막힌 그대로 (소식 없는 묶기, 이웃·경로, 덤프가 아닌 것)" android asks
check "다른 소켓으로 들어온 닮은 글은 바꾸지 않는다" android alike
prog=wine-webrtc-test; check "Wine 은 막힌 채로 둔다" android wine; prog=webrtc-test
check "주소를 더하고 지우면 소식이 오고, 새 주소에는 그 장치가 붙는다" android-net notify
check "장치가 200개여도 모두 온다" android-net many
check "여러 스레드가 묻는 중에 fork 300번: 자식이 멈추지 않는다" android fork

finish
