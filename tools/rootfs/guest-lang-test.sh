#!/bin/bash
# 게스트 스크립트의 글이 앱의 언어를 따르는지 (#12). 우분투·폰 없이, 1초.
#  - 앱이 넘기는 POCKETOP_LANG 이 먼저고, 없으면 LC_ALL·LC_MESSAGES·LANG. 한국어가 아니면 영어다
#  - 셸(bash·dash)·파이썬·펄의 길을 하나씩, 실제 스크립트로
# usage: tools/rootfs/guest-lang-test.sh   하나라도 틀리면 1
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
fail=0
A=$root/guest/assets/linux S=$root/guest/rootfs/usr/local/sbin L=$root/guest/rootfs/usr/local/lib/pocketop
# run <환경…> -- <명령…>: 언어 환경을 비우고 돌린 출력 (stderr 포함)
run() {
  local e=(); while [ "$1" != -- ]; do e+=("$1"); shift; done; shift
  env -u POCKETOP_LANG -u LC_ALL -u LC_MESSAGES -u LANG -u LANGUAGE PYTHONUTF8=1 "${e[@]}" "$@" 2>&1 < /dev/null
}
has() { case $3 in *"$2"*) echo "ok   $1" ;; *) echo "FAIL $1: '$2' 가 없음: $3"; fail=1 ;; esac; }
# both <이름> <한국어> <영어> <명령…>
both() {
  local name=$1 ko=$2 en=$3; shift 3
  has "$name: 앱이 한국어" "$ko" "$(run POCKETOP_LANG=ko LANG=en_US.UTF-8 -- "$@")"
  has "$name: 앱이 영어" "$en" "$(run POCKETOP_LANG=en LANG=ko_KR.UTF-8 -- "$@")"
  has "$name: LANG 만 한국어" "$ko" "$(run LANG=ko_KR.UTF-8 -- "$@")"
  has "$name: LC_ALL 이 LANG 을 이긴다" "$en" "$(run LC_ALL=C.UTF-8 LANG=ko_KR.UTF-8 -- "$@")"
  has "$name: 아무것도 없으면 영어" "$en" "$(run HOME="$t" -- "$@")"
}

# 설치 스크립트는 시스템을 바꾸므로 첫 단계를 말하기까지의 머리만 돌린다
for s in pocketop-guest-setup pocketop-desktop-install; do
  sed '/^say() /q' "$S/$s" > "$t/$s"; echo 'say "1/6 가" "1/6 a"' >> "$t/$s"
  both "$s" "== 1/6 가" "== 1/6 a" bash "$t/$s"
done
both "pocketop-firefox-install" "데스크탑을 설치하세요" "Install the Ubuntu desktop" bash "$S/pocketop-firefox-install"
# Chrome 은 언어를 인자로 받는다: 실행하는 줄을 글로 바꿔 본다
sed 's#^exec /opt/google/chrome/google-chrome#echo#' "$A/pocketop-chrome.sh" > "$t/pocketop-chrome"
has "pocketop-chrome: 앱이 한국어" "--lang=ko " "$(run POCKETOP_LANG=ko LANG=en_US.UTF-8 HOME="$t" -- bash "$t/pocketop-chrome")"
has "pocketop-chrome: 앱이 영어" "--lang=en-US " "$(run POCKETOP_LANG=en LANG=ko_KR.UTF-8 HOME="$t" -- bash "$t/pocketop-chrome")"
both "pocketop-herdr (sh)" "사용법: pocketop-herdr" "usage: pocketop-herdr" sh "$A/pocketop-herdr" ""
both "pocketop-open" "사용법: pocketop-open" "usage: pocketop-open" python3 "$A/pocketop-open"
both "pocketop-herdr-pty" "사용법: pocketop-herdr-pty" "usage: pocketop-herdr-pty" python3 "$A/pocketop-herdr-pty"
both "desktop_pack.py" "팩을 먼저 풀어야" "unpack the pack first" python3 "$L/desktop_pack.py" merge "$t"
both "pocketop-desktop-remove" "목록이 없어요" "list from the desktop install is missing" env POCKETOP_STATE="$t" bash "$S/pocketop-desktop-remove"
# 확장의 로그 (#36): 없는 명령을 적은 서비스를 띄우면 그 확장의 로그에 까닭이 남는다
mkdir -p "$t/.local/state/pocketop/engine/records"
echo '{"id": "t-log", "version": "1.0.0", "state": "installed", "dir": "'"$t"'", "scripts": {}, "services": [{"id": "x", "cmd": ["no-such-command"]}]}' \
  > "$t/.local/state/pocketop/engine/records/t-log.json"
# shellcheck disable=SC2016  # 안쪽 셸에서 풀린다
both "ext_engine.py run" "명령을 찾지 못함: no-such-command" "command not found: no-such-command" env HOME="$t" \
  bash -c 'python3 "$1" run t-log service x; tail -n 1 "$HOME/.local/state/pocketop/ext/t-log/log/service-x.log"' _ "$L/ext_engine.py"
both "sudo" "이미 root 라" "already root" bash "$root/guest/rootfs/usr/local/bin/sudo" --version
# 펄: 패치가 안 되는 libc 를 흉내 낸다 (실행 구간에 x8 을 99 로 두고 svc 를 부르는 줄이 규칙 밖의 꼴로 남은 ELF)
python3 - "$t/libc" <<'P'
import struct
import sys
code = struct.pack("<IIII", 0x52800c68, 0xd503201f, 0xd4000001, 0xd65f03c0) * 4
head = bytearray(64)
head[:4] = b"\x7fELF"
struct.pack_into("<Q", head, 32, 64)
struct.pack_into("<HH", head, 54, 56, 1)
phdr = struct.pack("<IIQQQQQQ", 1, 5, 120, 0, 0, len(code), len(code), 4)
open(sys.argv[1], "wb").write(bytes(head) + phdr + code)
P
both "pocketop-glibc-patch" "패치하지 못했어요" "couldn’t patch" perl "$S/pocketop-glibc-patch" --file "$t/libc"
exit $fail
