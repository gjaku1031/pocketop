#!/bin/bash
# 우분투에서 폰 파일 쓰기 (ADR-0078): 폰 폴더가 백업에 담기지 않는지, 끈 뒤 무엇으로 막히는지 진짜 훅으로 본다.
# 폰의 이름(/storage/emulated/0, /sdcard)이 그대로 있는 작은 뿌리 안에서 돈다 (unshare, 막힌 기계면 bwrap 이나 docker): 훅은 안드로이드 이름을 따로 다뤄
# 다른 이름의 대역으로는 진짜와 다른 길을 탄다.
#   1. 가린 채(guest/PhoneBind.hide) 백업하면 rootfs 의 sdcard 폴더는 제 내용대로 담기고 폰의 파일은 없다. 폰을 가리키는 링크는 링크로만 담긴다
#   2. 켜면 /sdcard 로 폰의 파일이 보이고, 가리면 그 이름으로는 보이지 않는다
#      켜져 있으면 폰의 이름(/storage/emulated/0, /storage/self/primary)과 폰을 가리키는 링크로도 닿는다: 폰 저장소를 제 이름으로 묶은 줄이 훅에게 켜졌다는
#      표시다 (DroidDeck#4626). 그 줄이 없으면 켜 두어도 /storage/self/primary 가 막힌다
#   3. 가려도 폰을 가리키는 링크로는 읽고 쓰고 지울 수 있다: 그래서 끄기는 안드로이드의 권한까지 내려놓고, 그 전에는 꺼졌다고 답하지 않는다
#      (phonefiles/PhoneFilesSwitch). 훅은 전체 경로로 연 링크 하나(~/one.jpg)만 막고, 상대 경로와 길 가운데의 링크는 커널이 따라간다.
#      이것까지 막히게 되면 훅이 바뀐 것이니 그 설명을 고친다
#   4. 권한이 거둬지면(대역: 같은 이름에 남의 것이라 열 수 없는 폴더 /root) 어느 링크로도 읽거나 쓰거나 지울 수 없다
#   5. 켠 묶기로 백업하면 폰의 파일이 담긴다: 앱의 백업에 켠 묶기를 주지 않는 까닭
#   6. 가리는 묶기가 없으면 SD 카드(/storage/<이름>)가 보인다: 훅이 스스로 가리는 것은 폰 저장소뿐이라 우리가 가려야 하는 까닭
# usage: tools/hook-build/test/phone-files-test.sh <libddnatv-hook.so>   (aarch64 리눅스)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }

t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
files=$t/data/files; root=$files/linuxfs; lib=$root/usr/lib/aarch64-linux-gnu; phone=$t/phone; ns=$t/ns
sd=/storage/emulated/0
storage=$phone   # sd 자리에 무엇이 보이나
mkdir -p "$lib" "$root/usr/bin" "$root/home/ubuntu" "$root/sdcard" "$phone/Download" "$phone/DCIM"
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"
cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
cp "$hook" "$root/usr/lib/libddnatv-hook.so"
for p in tar cat cp rm; do
  cp -L "/usr/bin/$p" "$root/usr/bin/$p"
  ldd "/usr/bin/$p" | awk '$3 ~ /^\// { print $3 }' | while read -r so; do [ -e "$lib/${so##*/}" ] || cp -L "$so" "$lib/"; done
done
echo phone > "$phone/Download/phone.txt"
echo photo > "$phone/DCIM/photo.jpg"
echo mine > "$root/sdcard/mine.txt"            # 사용자가 rootfs 에 만든 진짜 폴더
echo mine > "$root/home/ubuntu/mine.txt"
ln -s $sd "$root/home/ubuntu/Phone"            # 게스트에서 ln -s /sdcard ~/Phone 하면 훅이 진짜 경로로 적는다
ln -s /storage/self/primary/DCIM "$root/home/ubuntu/Photos"
ln -s $sd/DCIM/photo.jpg "$root/home/ubuntu/one.jpg"

# 폰의 이름이 있는 뿌리: 이 기계의 /usr 와 임시 폴더, 폰의 대역. 권한(4)을 보려면 root 의 힘이 없어야 한다
mkdir -p "$ns$t" "$ns/usr" "$ns/proc" "$ns/dev" "$ns$sd" "$ns/storage/self" "$t/card"
echo card > "$t/card/card.txt"; ln -s "$t/card" "$ns/storage/ABCD-1234"
ln -s usr/bin "$ns/bin"; ln -s usr/lib "$ns/lib"; ln -s $sd "$ns/sdcard"; ln -s $sd "$ns/storage/self/primary"
if unshare -rm true 2>/dev/null; then
  inside() {
    # shellcheck disable=SC2016  # 안쪽 셸이 편다
    unshare -rm bash -c 'ns=$1 t=$2 sd=$3 from=$4; shift 4
      mount --bind "$t" "$ns$t"; mount --rbind "$from" "$ns$sd"; mount --rbind /usr "$ns/usr"; mount --rbind /proc "$ns/proc"; mount --rbind /dev "$ns/dev"
      exec chroot "$ns" /usr/bin/setpriv --bounding-set=-all --inh-caps=-all "$@"' - "$ns" "$t" "$sd" "$storage" "$@"
  }
elif command -v bwrap > /dev/null; then
  inside() {
    bwrap --ro-bind /usr /usr --symlink usr/bin /bin --symlink usr/lib /lib --proc /proc --dev /dev --bind "$t" "$t" \
      --bind "$storage" $sd --symlink $sd /sdcard --symlink $sd /storage/self/primary --symlink "$t/card" /storage/ABCD-1234 "$@"
  }
elif docker info > /dev/null 2>&1; then   # GitHub 의 기계: 사용자 네임스페이스가 막혀 있고 bwrap 이 없다 (tools/rootfs/kwin-death-test.sh 와 같은 갈래)
  inside() {
    docker run --rm -i --network none --user "$(id -u):$(id -g)" --tmpfs /home:mode=755 -v /usr:/usr:ro -v "$t:$t" \
      -v "$storage:$sd" -v "$storage:/sdcard" -v "$storage:/storage/self/primary" -v "$t/card:/storage/ABCD-1234" ubuntu:26.04 "$@"
  }
  docker pull -q ubuntu:26.04 > /dev/null
else echo "FAIL unshare 도 bwrap 도 docker 도 되지 않아 폰의 이름을 만들 수 없음" >&2; exit 1; fi
inside /usr/bin/test -f /sdcard/DCIM/photo.jpg || { echo "FAIL 폰의 이름이 있는 뿌리를 만들지 못함" >&2; exit 1; }

# guest <묶기> <프로그램> <인자…>: 앱이 띄우는 방식(ld.so 로 직접, LD_PRELOAD 훅)
guest() {
  local binds=$1 p=$2; shift 2
  inside /usr/bin/env -i -C "$root/home/ubuntu" PATH=/usr/bin HOME=/home/ubuntu DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root/usr/bin/$p" DDNATV_BINDS="$binds" \
    LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" GLIBC_TUNABLES=glibc.pthread.rseq=0 \
    "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 "$p" "$root/usr/bin/$p" "$@"
}
none=$files:$files
hidden="$none|$root/sdcard:/sdcard|$root/storage:/storage"
shown="$none|$sd:$sd|$sd:/sdcard"
backup=(--create --file=- --one-file-system --directory="$files" linuxfs)   # backup/GuestTar.createArgs 와 같은 뼈대
list() { local b=$1; shift; guest "$b" tar "$@" 2>/dev/null | tar -tf - 2>/dev/null || true; }

fail=0
ok() { echo "ok   $1"; }
bad() { echo "FAIL $1"; fail=1; }
has() { if grep -q -- "$2" <<< "$3"; then ok "$1"; else bad "$1: '$2' 가 없음"; fi; }
hasnt() { if grep -q -- "$2" <<< "$3"; then bad "$1: '$2' 가 있음"; else ok "$1"; fi; }
can() { local n=$1; shift; if guest "$@" > /dev/null 2>&1; then ok "$n"; else bad "$n: 되지 않음"; fi; }
cannot() { local n=$1; shift; if guest "$@" > /dev/null 2>&1; then bad "$n: 됨"; else ok "$n"; fi; }

if guest "$hidden" tar "${backup[@]}" > "$t/backup.tar"; then ok "가린 백업이 오류 없이 끝난다"; else bad "가린 백업이 실패"; fi
out=$(tar -tf "$t/backup.tar")
hasnt "가린 백업에 폰의 파일이 없다" 'phone.txt\|photo.jpg' "$out"
has "가린 백업에 rootfs 의 sdcard 폴더는 제 내용대로 있다" linuxfs/sdcard/mine.txt "$out"
has "폰을 가리키는 링크는 링크로만 담긴다" 'linuxfs/home/ubuntu/Phone$' "$out"
has "켜면 /sdcard 에 폰의 파일이 보인다" Download/phone.txt "$(list "$shown" --create --file=- --directory=/sdcard .)"
hasnt "가리면 /sdcard 에 폰의 파일이 없다" phone.txt "$(list "$hidden" --create --file=- --directory=/sdcard .)"
names=("$sd/DCIM/photo.jpg" /storage/self/primary/DCIM/photo.jpg /sdcard/DCIM/photo.jpg)
for at in "${names[@]}"; do cannot "가리면 $at 를 읽지 못한다" "$hidden" cat "$at"; done
for at in "${names[@]}" Phone/DCIM/photo.jpg /home/ubuntu/Photos/photo.jpg /home/ubuntu/one.jpg one.jpg; do can "켜면 $at 가 읽힌다" "$shown" cat "$at"; done
cannot "켜도 제 이름으로 묶은 줄이 없으면 /storage/self 는 막힌다 (그래서 그 줄을 준다)" "$none|$sd:/sdcard" cat /storage/self/primary/DCIM/photo.jpg
has "켠 묶기로 백업하면 폰의 파일이 담긴다 (그래서 앱의 백업에는 주지 않는다)" linuxfs/sdcard/Download/phone.txt "$(list "$shown" "${backup[@]}")"
can "가리지 않으면 SD 카드가 보인다 (그래서 늘 가린다)" "$none" cat /storage/ABCD-1234/card.txt
cannot "가리면 SD 카드가 보이지 않는다" "$hidden" cat /storage/ABCD-1234/card.txt

# 3. 가리기만 했고 권한은 남은 사이 (앱이 "아직 꺼지는 중" 이라고 답하는 사이)
links=(/home/ubuntu/Phone/DCIM/photo.jpg /home/ubuntu/Photos/photo.jpg one.jpg)
cannot "가리면 전체 경로로 연 파일 링크는 훅이 막는다" "$hidden" cat /home/ubuntu/one.jpg
for l in "${links[@]}"; do can "가려도 권한이 남아 있으면 링크 $l 로 읽힌다 (그래서 권한을 내려놓는다)" "$hidden" cat "$l"; done

# 4. 권한이 거둬진 뒤 ("꺼짐" 이라고 답하는 때). 우리 폴더를 chmod 000 으로 막으면 안 된다: 훅이 root 흉내로 권한을 되살린다. 남의 폴더는 그러지 못한다 (폰도 그렇다)
storage=/root
for l in "${links[@]}"; do cannot "권한이 거둬지면 링크 $l 로 읽지 못한다" "$hidden" cat "$l"; done
cannot "권한이 거둬지면 링크로 쓰지 못한다" "$hidden" cp /home/ubuntu/mine.txt /home/ubuntu/Phone/Download/new
cannot "권한이 거둬지면 링크 너머를 지우지 못한다" "$hidden" rm -r /home/ubuntu/Phone/DCIM
cannot "묶기도 가리기도 없는 프로그램도 읽지 못한다" "$none" cat /sdcard/DCIM/photo.jpg
[ "$(cd "$phone" && find . -type f -exec cat {} + | sort | tr '\n' ' ')" = "phone photo " ] || bad "폰의 파일이 바뀜"
exit $fail
