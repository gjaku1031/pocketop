#!/bin/bash
# 게스트 스크립트 글의 언어 (기획서 결정 128 "터미널 글은 영어만", 옛 #12 를 바꿈). 우분투·폰 없이, 1초.
#  - 터미널에만 찍는 것(pocketop·pocketop-open·sudo·glibc 패처): LANG·LC_ALL·POCKETOP_LANG 이 한국어여도 늘 영어
#  - 앱이 돌려 출력이 폰 화면(설치 단계·로그 칸)과 터미널(pocketop ubuntu …)에 같이 나가는 설치 스크립트: 앱이 넘기는 POCKETOP_LANG 만 본다.
#    한국어면 한 줄에 두 언어(한국어 U+001F 영어)를 내고 앱이 쪽을 고른다. 사람이 터미널에서 돌리면(POCKETOP_LANG 없음, LANG 은 한국어여도) 영어만
#  - 셸(bash)·파이썬·펄의 길을 하나씩, 실제 스크립트로. 데스크톱 GUI 의 글(kdialog·트레이)은 이 시험 밖이다 (LANG 을 따른다)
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
# has <이름> <영어> <한국어> <출력>: 영어가 있고 한국어가 없다
has() {
  case $4 in *"$3"*) echo "FAIL $1: 한국어 '$3' 가 나옴: $4"; fail=1; return ;; esac
  case $4 in *"$2"*) echo "ok   $1" ;; *) echo "FAIL $1: '$2' 가 없음: $4"; fail=1 ;; esac
}
# pair <이름> <한국어> <영어> <출력>: 한 줄에 두 언어 (한국어 U+001F 영어, 앱이 GuestInstall.SEP 로 가른다)
pair() {
  case $4 in *"$2"*$'\037'*"${3#== }"*) echo "ok   $1" ;; *) echo "FAIL $1: '$2' U+001F '${3#== }' 가 없음: $4"; fail=1 ;; esac
}
# app <이름> <한국어> <영어> <명령…>: 앱이 한국어로 돌리면 두 언어를 한 줄에(화면은 한국어, 터미널은 영어를 앱이 고름), 그 밖에는 영어만
app() {
  local name=$1 ko=$2 en=$3; shift 3
  pair "$name: 앱이 한국어" "$ko" "$en" "$(run POCKETOP_LANG=ko LANG=en_US.UTF-8 -- "$@")"
  has "$name: 앱이 영어" "$en" "$ko" "$(run POCKETOP_LANG=en LANG=ko_KR.UTF-8 -- "$@")"
  has "$name: 터미널 (LANG 만 한국어)" "$en" "$ko" "$(run LANG=ko_KR.UTF-8 -- "$@")"
  has "$name: 터미널 (LC_ALL 이 한국어)" "$en" "$ko" "$(run LC_ALL=ko_KR.UTF-8 -- "$@")"
  has "$name: 아무것도 없음" "$en" "$ko" "$(run HOME="$t" -- "$@")"
}
# both <이름> <한국어> <영어> <명령…>: 어떤 언어 환경에서도 영어
both() {
  local name=$1 ko=$2 en=$3; shift 3
  has "$name: 앱이 한국어" "$en" "$ko" "$(run POCKETOP_LANG=ko LANG=ko_KR.UTF-8 -- "$@")"
  has "$name: 앱이 영어" "$en" "$ko" "$(run POCKETOP_LANG=en LANG=ko_KR.UTF-8 -- "$@")"
  has "$name: LANG 만 한국어" "$en" "$ko" "$(run LANG=ko_KR.UTF-8 -- "$@")"
  has "$name: LC_ALL 이 한국어" "$en" "$ko" "$(run LC_ALL=ko_KR.UTF-8 -- "$@")"
  has "$name: 아무것도 없음" "$en" "$ko" "$(run HOME="$t" -- "$@")"
}

# 설치 스크립트는 시스템을 바꾸므로 첫 단계를 말하기까지의 머리만 돌린다
for s in pocketop-guest-setup pocketop-desktop-install; do
  sed '/^say() /q' "$S/$s" > "$t/$s"; echo 'say "1/6 가" "1/6 a"' >> "$t/$s"
  app "$s" "== 1/6 가" "== 1/6 a" bash "$t/$s"
done
both "pocketop-open" "사용법: pocketop-open" "usage: pocketop-open" python3 "$A/pocketop-open"
app "desktop_pack.py" "팩을 먼저 풀어야" "unpack the pack first" python3 "$L/desktop_pack.py" merge "$t"
app "pocketop-desktop-remove" "목록 없음" "list from the desktop install is missing" env POCKETOP_STATE="$t" bash "$S/pocketop-desktop-remove"
both "sudo" "이미 root" "already root" bash "$root/guest/rootfs/usr/local/bin/sudo" --version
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
