#!/bin/bash
# 우분투에서 폰 파일 쓰기 (ADR-0078): 폰 폴더가 백업에 담기지 않고, 꺼져 있으면 보이지 않는지 진짜 훅으로 본다.
# 훅은 묶기가 없는 /sdcard·/storage 를 안드로이드의 경로로 그대로 지나가게 두고, 묶기는 경로를 바꿔 흉내 내므로 tar 의 --one-file-system 이
# 알아보지 못한다. 그래서 앱은 늘 rootfs 의 같은 이름으로 묶어 가린다 (guest/PhoneBind.hide). 임시 rootfs 에서:
#   1. 가린 채 백업하면 rootfs 의 sdcard 폴더는 제 내용대로 담기고 폰의 파일은 없다. 폰을 가리키는 링크는 링크로만 담긴다
#   2. 켜면 /sdcard 로 폰의 파일이 보이고, 가리면 /sdcard 로도 폰을 가리키는 링크로도 보이지 않는다
#   3. 켠 묶기로 백업하면 폰의 파일이 담긴다: 앱의 백업에 켠 묶기를 주지 않는 까닭. 이것이 담기지 않게 되면 훅이 바뀐 것이니 PhoneBind 의 설명을 고친다
#   4. 묶기도 가리기도 없으면 /sdcard 가 rootfs 가 아니라 이 기계의 것으로 간다: 가려야 하는 까닭
# usage: tools/hook-build/test/phone-files-test.sh <libddnatv-hook.so>   (aarch64 리눅스)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }

t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
files=$t/data/files; root=$files/linuxfs; lib=$root/usr/lib/aarch64-linux-gnu; phone=$t/phone
mkdir -p "$lib" "$root/usr/bin" "$root/home/ubuntu" "$root/sdcard" "$phone/Download"
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"
cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
cp "$hook" "$root/usr/lib/libddnatv-hook.so"
cp -L "$(command -v tar)" "$root/usr/bin/tar"
ldd "$(command -v tar)" | awk '$3 ~ /^\// { print $3 }' | while read -r so; do [ -e "$lib/${so##*/}" ] || cp -L "$so" "$lib/"; done
echo phone > "$phone/Download/phone.txt"
echo mine > "$root/sdcard/mine.txt"            # 사용자가 rootfs 에 만든 진짜 폴더
ln -s "$phone" "$root/home/ubuntu/Phone"       # 게스트에서 ln -s /sdcard ~/Phone 하면 훅이 진짜 경로로 적는다

# guest_tar <묶기> <tar 인자…>: 앱이 띄우는 방식(ld.so 로 직접, LD_PRELOAD 훅)
guest_tar() {
  local binds=$1; shift
  (cd "$root/home/ubuntu" && env -i PATH=/usr/bin HOME=/home/ubuntu DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root/usr/bin/tar" DDNATV_BINDS="$binds" \
    LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" GLIBC_TUNABLES=glibc.pthread.rseq=0 \
    "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 tar "$root/usr/bin/tar" "$@")
}
none=$files:$files
hidden="$none|$root/sdcard:/sdcard|$root/storage:/storage|$root/no-phone:$phone"   # 끝의 것은 폰에서 /storage 를 가린 것의 대역
shown="$none|$phone:/sdcard"
backup=(--create --file=- --one-file-system --directory="$files" linuxfs)   # backup/GuestTar.createArgs 와 같은 뼈대
list() { guest_tar "$@" 2>/dev/null | tar -tf - 2>/dev/null || true; }

fail=0
has() { if grep -q -- "$2" <<< "$3"; then echo "ok   $1"; else echo "FAIL $1: '$2' 가 없음"; fail=1; fi; }
hasnt() { if grep -q -- "$2" <<< "$3"; then echo "FAIL $1: '$2' 가 있음"; fail=1; else echo "ok   $1"; fi; }

if guest_tar "$hidden" "${backup[@]}" > "$t/backup.tar"; then echo "ok   가린 백업이 오류 없이 끝난다"; else echo "FAIL 가린 백업이 실패"; fail=1; fi
out=$(tar -tf "$t/backup.tar")
hasnt "가린 백업에 폰의 파일이 없다" phone.txt "$out"
has "가린 백업에 rootfs 의 sdcard 폴더는 제 내용대로 있다" linuxfs/sdcard/mine.txt "$out"
has "폰을 가리키는 링크는 링크로만 담긴다" 'linuxfs/home/ubuntu/Phone$' "$out"
has "켜면 /sdcard 에 폰의 파일이 보인다" Download/phone.txt "$(list "$shown" --create --file=- --directory=/sdcard .)"
hasnt "가리면 /sdcard 에 폰의 파일이 없다" phone.txt "$(list "$hidden" --create --file=- --directory=/sdcard .)"
hasnt "가리면 폰을 가리키는 링크로도 보이지 않는다" phone.txt "$(list "$hidden" --create --file=- --directory=/home/ubuntu/Phone .)"
has "켠 묶기로 백업하면 폰의 파일이 담긴다 (그래서 앱의 백업에는 주지 않는다)" linuxfs/sdcard/Download/phone.txt "$(list "$shown" "${backup[@]}")"
hasnt "가리지 않으면 rootfs 의 sdcard 가 아니라 기계의 것으로 간다 (그래서 늘 가린다)" linuxfs/sdcard/mine.txt "$(list "$none" "${backup[@]}")"
rm -r "$root/sdcard"
if guest_tar "$hidden" "${backup[@]}" > "$t/backup.tar"; then echo "ok   rootfs 에 sdcard 폴더가 없어도 백업이 된다"; else echo "FAIL rootfs 에 sdcard 폴더가 없을 때 백업이 실패"; fail=1; fi
hasnt "그때도 폰의 파일이 없다" phone.txt "$(tar -tf "$t/backup.tar")"
[ "$(cat "$phone/Download/phone.txt")" = phone ] || { echo "FAIL 폰의 파일이 바뀜"; fail=1; }
exit $fail
