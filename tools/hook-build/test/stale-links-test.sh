#!/bin/bash
# 지운 하드 링크의 칸이 남거나 남의 칸이 지워져, 상관없는 두 파일이 서로의 링크로 보이지 않는지 시험 (docs/UPSTREAM.md U-28).
# 앱의 백업이 쓰는 tar 옵션은 훅이 속는 짝에서도 저마다의 내용을 담는지까지 본다.
# usage: tools/hook-build/test/stale-links-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc, GNU tar)
#   번호를 바로 다시 쓰는 틈은 ext4 에서만 난다 (tmpfs 는 다시 쓰지 않는다). 이 서버처럼 /tmp 가 tmpfs 이면 TMPDIR 로 자리를 바꾼다.
set -euo pipefail
# shellcheck source=tools/hook-build/test/rootfs.sh
. "$(dirname "$0")/rootfs.sh"
make_root
mkdir -p "$root/w" "$root/var/lib"
gcc -O2 -Wall -o "$root/usr/bin/stale-links-test" "$here/stale-links-test.c"
gcc -O2 -static -DNO_LINK -o "$t/android-filter" "$here/android-filter.c"
wrap=("$t/android-filter")   # 하드 링크를 막아야 훅이 흉내 낸다 (폰의 SELinux)

# links <이름> <일> [인자]
links() {
  local got; got=$(in_guest /usr/bin/stale-links-test "${@:2}" 2>&1) || true
  if [ "$got" = ok ]; then echo "ok   $1"; else echo "FAIL $1"; printf '%s\n' "$got" | sed 's/^/     | /'; fail=1; fi
}
links "프로세스 셋이 3000번씩 만들고 지워도 링크의 수가 맞고 칸이 남지 않는다" storm 3 3000
links "다른 프로세스가 표를 쓰는 동안 물으면 기다려서 맞게 답한다" writing
links "쓰다 죽은 프로세스가 남긴 표에서도 답하고, 표를 돌려놓는다" died
links "이름을 바꾸거나 chmod 해도 링크로 남고, 쓰거나 덮으면 끊긴다" kept
links "번호를 물려받은 새 파일: mtime 이 같은 초" same "같은 초"
links "번호를 물려받은 새 파일: ctime 이 다르다" same "다른 ctime"
links "번호를 물려받은 새 파일: 전 판의 훅이 적은, mtime 이 초 단위인 칸" same "전 판의 칸"

# 앱의 백업 (android/…/backup/GuestTar.java 의 createArgs). 속는 짝을 링크로 적으면 새 파일에 옛 내용이 담긴다
packer=$here/../../../android/app/src/main/java/io/github/gjaku1031/pocketop/backup/GuestTar.java
if [ ! -f "$packer" ]; then echo "     앱의 코드가 없어 백업의 옵션은 보지 않는다 (arm64 가상 머신에는 훅의 폴더만 간다)"
elif grep -q '"--hard-dereference"' "$packer"; then echo "ok   앱의 백업은 --hard-dereference 로 묶는다"
else echo "FAIL 앱의 백업에 --hard-dereference 가 없다"; fail=1; fi
cp -L "$(command -v tar)" "$root/usr/bin/tar"
ldd "$(command -v tar)" | awk '/=> \//{print $3}' | while read -r so; do cp -Ln "$so" "$lib/" 2>/dev/null || true; done
links "속는 짝을 꾸민다" pair
# 두 파일이 저마다의 내용으로 담겼나. 폴더를 읽는 차례에 따라 어느 쪽이든 링크로 적힐 수 있어 둘 다 본다
packed() {
  rm -rf "$t/out"; mkdir "$t/out"
  in_guest /usr/bin/tar --create --file=- --format=gnu "$@" --directory=/w pair | tar -xf - -C "$t/out"
  [ "$(cat "$t/out/pair/old")" = "old content" ] && [ "$(cat "$t/out/pair/new")" = "NEW CONTENT" ]
}
if packed; then echo "FAIL 꾸민 짝에 tar 가 속지 않는다: 아래 시험이 헛돈다"; fail=1; fi
if packed --hard-dereference; then echo "ok   백업의 옵션이면 속는 짝도 저마다의 내용으로 담긴다"
else echo "FAIL 백업의 옵션인데 파일의 내용이 다르다"; fail=1; fi
finish
