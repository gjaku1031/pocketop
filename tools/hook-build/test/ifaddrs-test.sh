#!/bin/bash
# 안드로이드가 앱의 netlink 장치 목록을 막아도 훅 아래의 getifaddrs·if_nameindex 가 장치를 돌려주는지 시험 (pocketop/ifaddrs.c, patches/pocketop-ifaddrs.patch, F-174).
# 폰의 SELinux 는 seccomp 로 흉내 낸다 (ifaddrs-test.c 머리): NETLINK_ROUTE 의 bind 와 SIOCGIFHWADDR 가 EACCES, /proc/net/route·/sys/class/net/*/carrier 도 EACCES. 그러면 훅 없는 glibc 는 Wine 처럼 errno 13 으로 끝난다.
# 막지 않았을 때 glibc 가 준 목록을 답으로 놓고 견준다. 이 기계에 있는 장치가 무엇이든 된다.
# CI 의 가상 머신에는 lo 뿐이다 (cross-setup.sh 의 init 이 켠다). 별칭(lo:1)·주소 없는 장치·브로드캐스트 장치는 12-15 에
# 망 이름공간에서 dummy 장치와 별칭을 만들어 이 시험으로 확인했다 (sudo unshare -nm; 저장소에는 root 가 드는 시험을 두지 않는다).
# 임시 rootfs 는 getcwd-test.sh 와 같다.
# usage: tools/hook-build/test/ifaddrs-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }

t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
root=$t/root; lib=$root/usr/lib/aarch64-linux-gnu
mkdir -p "$lib" "$root/usr/bin" "$root/tmp"
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"
cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
cp "$hook" "$root/usr/lib/libddnatv-hook.so"
gcc -O2 -o "$root/usr/bin/ifaddrs-test" "$here/ifaddrs-test.c"
gcc -O2 -static -DFILTER -o "$t/ifaddrs-filter" "$here/ifaddrs-test.c"

fail=0
preload=$root/usr/lib/libddnatv-hook.so
# guest <막기> <할 일>: 훅 아래에서 (preload 를 비우면 훅 없이)
guest() {
  local filter=(); [ "$1" = none ] || filter=("$t/ifaddrs-filter" "$1")
  env -i PATH=/usr/bin:/bin HOME=/root TMPDIR=/tmp DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root/usr/bin/ifaddrs-test" \
    LD_PRELOAD="$preload" GLIBC_TUNABLES=glibc.pthread.rseq=0 \
    "${filter[@]}" "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 ifaddrs-test "$root/usr/bin/ifaddrs-test" "$2" 2>&1 | sort
}
verdict() { # verdict <이름> <됐나(0)> <까닭>
  if [ "$2" = 0 ]; then echo "ok   $1"; else echo "FAIL $1"; printf '%s\n' "$3" | head -30 | sed 's/^/     | /'; fail=1; fi
}
same() { # same <이름> <바라는 것> <얻은 것>
  local d rc=0; d=$(diff <(printf '%s\n' "$2") <(printf '%s\n' "$3")) || rc=1; verdict "$1" "$rc" "$d"
}
# keep <주소 줄> <줄들> <이름 칸>: 주소 줄에 나온 장치의 줄만 (훅의 길은 주소가 있는 장치만 안다)
keep() { printf '%s\n' "$2" | awk -v k="$3" 'NR == FNR { has[$2] = 1; next } has[$k]' <(printf '%s\n' "$1") -; }

want=$(guest none dump)
echo "이 기계의 목록 (막지 않은 glibc):"; printf '%s\n' "$want" | sed 's/^/     | /'
grep -q '^addr lo 127.0.0.1/8 ' <<< "$want" || { echo "FAIL 막지 않아도 lo 의 127.0.0.1 이 없다: 시험할 수 없는 기계" >&2; exit 1; }

preload=; got=$(guest android dump) || true; preload=$root/usr/lib/libddnatv-hook.so
case $got in *"getifaddrs: Permission denied"*) verdict "흉내가 폰과 같다: 훅 없는 glibc 는 EACCES" 0 "" ;; *) verdict "흉내가 폰과 같다: 훅 없는 glibc 는 EACCES" 1 "$got" ;; esac

got=$(guest android dump)
want_index=$(keep "$(grep '^addr' <<< "$want")" "$(grep '^index' <<< "$want")" 3)
same "netlink 의 bind 가 막히면: 주소·넷마스크·브로드캐스트·플래그가 glibc 와 같다" "$(grep '^addr' <<< "$want")" "$(grep '^addr' <<< "$got")"
same "netlink 의 bind 가 막히면: if_nameindex 는 주소가 있는 장치 모두" "$want_index" "$(grep '^index' <<< "$got")"
grep -Eq '^addr lo 127\.0\.0\.1/8 - flags=0x4[0-9a-f]$' <<< "$got" && grep -Eq '^index 1 lo 1$' <<< "$got" && rc=0 || rc=1
verdict "lo 가 127.0.0.1/8, UP·RUNNING·LOOPBACK 으로" "$rc" "$got"

got=$(guest nonetlink dump)
want4=$(grep '^addr' <<< "$want" | awk '$3 !~ /:/')
same "netlink 가 아예 막히면 (SIOCGIFCONF): IPv4 주소는 glibc 와 같다" "$want4" "$(grep '^addr' <<< "$got")"
same "netlink 가 아예 막히면: if_nameindex 는 IPv4 가 있는 장치" "$(keep "$want4" "$(grep '^index' <<< "$want")" 3)" "$(grep '^index' <<< "$got")"

# SIOCGIFHWADDR: 루프백은 772(ARPHRD_LOOPBACK), 브로드캐스트를 하고 점대점이 아닌 장치는 1(ARPHRD_ETHER), 나머지는 막힌 그대로.
# 주소: machine-id 가 없으면 0 (아래에서 machine-id 를 두고 지어낸 주소를 본다)
want_hw=$(keep "$(grep '^addr' <<< "$want")" "$(guest none hw)" 2 | while read -r _ name rest; do
  flags=${rest##* }; f=$((${flags#flags=}))
  if ((f & 0x8)); then kind="772 zero"; elif ((f & 0x2)) && ! ((f & 0x10)); then kind="1 zero"; else kind="Permission denied"; fi
  echo "hw $name $kind $flags"
done | sort)
same "SIOCGIFHWADDR 가 막히면 장치의 종류만 (Wine 이 lo 를 루프백으로 안다)" "$want_hw" "$(guest android hw)"

# 경로 표: 앱은 /proc/net/route 를 못 연다 (F-08). 훅이 bind 없는 RTM_GETROUTE 로 같은 줄을 만든다. 커널 파일은 main 표만이라 이 기계(표가 main 뿐)에서 견준다
want_route=$(guest none route)
grep -q '^route ' <<< "$want_route" || echo "알림: 이 기계는 경로가 없다 (CI 의 격리된 망). 빈 표끼리 견준다"
preload=; got=$(guest noroute route) || true; preload=$root/usr/lib/libddnatv-hook.so
case $got in *"route: Permission denied"*) verdict "흉내가 폰과 같다: 훅 없이는 /proc/net/route 가 EACCES" 0 "" ;; *) verdict "흉내가 폰과 같다: 훅 없이는 /proc/net/route 가 EACCES" 1 "$got" ;; esac
same "/proc/net/route 가 막히면: 장치·목적지·게이트웨이·플래그·메트릭·마스크가 커널의 파일과 같다" "$want_route" "$(guest noroute route)"

# 지어낸 고정 MAC: 게스트의 /etc/machine-id 와 장치 이름으로. 로컬 관리·유니캐스트(첫 바이트 아래 두 비트가 10), 다시 물어도 같고, 진짜 주소가 아니다
mkdir -p "$root/etc"; echo 0123456789abcdef0123456789abcdef > "$root/etc/machine-id"
ether=$(keep "$(grep '^addr' <<< "$want")" "$(guest none hw)" 2 | while read -r _ name rest; do
  f=$((${rest##*flags=})); ((f & 0x8)) || ! ((f & 0x2)) || ((f & 0x10)) || echo "$name"; done)
first=$(guest android mac); again=$(guest android mac)
same "지어낸 MAC 은 다시 물어도 같다" "$first" "$again"
rc=1; if grep -q '^mac lo 772 00:00:00:00:00:00$' <<< "$first"; then rc=0; fi
verdict "루프백의 주소는 0" "$rc" "$first"
if [ -z "$ether" ]; then
  echo "알림: 이 기계에는 브로드캐스트 장치가 없다 (CI 의 가상 머신은 lo 뿐). 지어낸 MAC 은 아래의 계산만 본다"
else
  for name in $ether; do
    m=$(awk -v n="$name" '$2 == n { print $4 }' <<< "$first"); real=$(cat "/sys/class/net/$name/address" 2>/dev/null || true)
    rc=1; m=${m:-00:00:00:00:00:00}; b=$((16#${m:0:2}))
    if [ -n "$m" ] && [ "$m" != 00:00:00:00:00:00 ] && [ $((b & 3)) = 2 ] && [ "$m" != "$real" ]; then rc=0; fi
    verdict "$name: 지어낸 로컬 관리 주소 ($m), 진짜 주소가 아니다" "$rc" "$first"
  done
  rm "$root/etc/machine-id"
  got=$(guest android mac); rc=0
  for name in $ether; do grep -q "^mac $name 1 00:00:00:00:00:00$" <<< "$got" || rc=1; done
  verdict "machine-id 가 없으면 0 주소 (전과 같다)" "$rc" "$got"
  echo 0123456789abcdef0123456789abcdef > "$root/etc/machine-id"
fi

# /sys/class/net/<장치>/carrier·address: 앱은 못 연다. carrier 는 장치가 RUNNING 이면 1 (Wine 의 '연결됨'), address 는 위의 지어낸 주소
want_sys=$(keep "$(grep '^addr' <<< "$want")" "$(guest none sys | grep ' carrier ')" 2)
got=$(guest noroute sys)
same "carrier 가 막히면: 커널의 carrier 와 같다 (켜진 장치)" "$want_sys" "$(keep "$(grep '^addr' <<< "$want")" "$(grep ' carrier ' <<< "$got")" 2)"
want_addr=$(keep "$(grep '^addr' <<< "$want")" "$(guest android mac | awk '{ print "sys " $2 " address " $4 }')" 2)
same "address 가 막히면: SIOCGIFHWADDR 와 같은 주소 (루프백은 0, 브로드캐스트 장치는 지어낸 것)" "$want_addr" "$(keep "$(grep '^addr' <<< "$want")" "$(grep ' address ' <<< "$got" | grep -v ' address [A-Z]')" 2)"
rm "$root/etc/machine-id"

rc=0; got=$(guest android memory) || rc=$?; verdict "되풀이해도 메모리가 늘지 않는다 (freeifaddrs·if_freenameindex 가 다 푼다)" "$rc" "$got"

if [ "$fail" != 0 ]; then echo "ifaddrs-test: 실패" >&2; exit 1; fi
echo "ifaddrs-test: 모두 통과"
