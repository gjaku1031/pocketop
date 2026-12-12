#!/bin/bash
# 공식 확장 목록의 서명 키를 만들고, 백업하고, 저장소의 Actions secret 에 넣는다 (#37, docs/adr/0042). 메인테이너가 한 번 돌린다.
#
# usage: tools/ci/ext-key.sh <백업 폴더>    폴더는 미리 만들어 둔다 (나만 볼 수 있게, 700). gh 에 로그인돼 있어야 한다
#
# 하는 일: 비밀번호를 지어 키를 만들고(백업 폴더에 세 파일) → 백업에서 다시 읽어 서명해 보고 → secret 둘을 넣는다.
# 비밀값은 화면에도 명령의 인자에도 나오지 않는다. 화면에 찍는 것은 공개키뿐이고, 그것을 IndexKeys.java 에 넣어 커밋한다.
# 이미 있는 키나 secret 은 덮지 않는다. 키를 바꾸는 차례는 ADR-0042 "키를 바꿀 때".
# 시험: tools/ci/ext-publish-test.sh (가짜 gh 와 버릴 키로)
set -euo pipefail
NAME=POCKETOP_INDEX_KEY
KEYS=android/app/src/main/java/io/github/gjaku1031/pocketop/catalog/IndexKeys.java

die() { echo "ext-key.sh: $*" >&2; exit 1; }

[ $# = 1 ] || { sed -n '2,/^set /{/^#/p}' "$0" >&2; exit 2; }
[ -d "$1" ] || die "백업 폴더가 없음"
dir=$(cd "$1" && pwd -P)
cd "$(dirname "$0")/../.."
[ "$(stat -c '%u %a' "$dir")" = "$(id -u) 700" ] || die "백업 폴더는 내 것이고 권한이 700 이어야 함 (chmod 700)"
if git -C "$dir" rev-parse --is-inside-work-tree > /dev/null 2>&1; then die "백업 폴더가 git 저장소 안에 있음"; fi
for f in pocketop-index.key pocketop-index.pub pocketop-index.password; do
  [ ! -e "$dir/$f" ] || die "이미 있음: $f"
done
listed=$(gh secret list --json name -q '.[].name') || die "gh 로 secret 목록을 읽지 못함"
if grep -qE "^$NAME(_PASSWORD)?\$" <<< "$listed"; then die "secret 이 이미 있음: 지금 CI 가 쓰는 키다"; fi

minisign=$(tools/ci/minisign.sh)
umask 077
head -c 30 /dev/urandom | base64 > "$dir/pocketop-index.password"
# 비밀번호를 두 번 묻는다
cat "$dir/pocketop-index.password" "$dir/pocketop-index.password" \
  | "$minisign" -G -E -p "$dir/pocketop-index.pub" -s "$dir/pocketop-index.key" > /dev/null || die "키를 만들지 못함"

# 넣기 전에 백업만으로 서명이 되는지 본다. 이 뒤로는 secret 을 다시 읽을 수 없다
public=$(sed -n 2p "$dir/pocketop-index.pub")
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
date > "$work/probe"
"$minisign" -S -s "$dir/pocketop-index.key" -m "$work/probe" < "$dir/pocketop-index.password" > /dev/null || die "백업한 키로 서명하지 못함"
"$minisign" -V -q -P "$public" -m "$work/probe" || die "백업한 키의 서명이 확인되지 않음"

# 비밀번호를 먼저: 키가 있으면 CI 가 서명을 시작한다
gh secret set "${NAME}_PASSWORD" < "$dir/pocketop-index.password"
gh secret set "$NAME" < "$dir/pocketop-index.key"

cat <<END

끝. 남은 일:
1. 공개키를 $KEYS 의 OFFICIAL 에 넣어 커밋한다 (비밀이 아니다):
     "$public"
2. 백업 폴더의 세 파일(pocketop-index.*)을 이 기계 밖에도 한 벌 둔다.
END
