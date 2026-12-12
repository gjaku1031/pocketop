#!/bin/bash
# 공식 Ubuntu base 이미지의 고정값(GuestManifest.java 의 주소·sha256·크기)을 Canonical 서명으로 확인한다 (#230, ADR-0024).
# 폰은 GPG 를 돌리지 않고 APK 에 고정한 sha256 만 본다. 그 고정값을 바꿀 때 이 스크립트로 확인하고 바꾼다:
#   1) SHA256SUMS.gpg 가 Ubuntu CD Image 서명 키로 SHA256SUMS 에 한 서명인지 (gpgv, ubuntu-keyring)
#   2) SHA256SUMS 안의 그 파일 값이 고정 sha256 과 같은지
#   3) (--download) 파일을 실제로 받아 sha256·크기가 고정값과 같은지
# usage: tools/rootfs/verify-base.sh [--download]
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
manifest=$here/../../android/app/src/main/java/io/github/gjaku1031/pocketop/guest/GuestManifest.java
# Ubuntu CD Image Automatic Signing Key (2012) <cdimage@ubuntu.com>
KEY=843938DF228D22F7B3742BC0D94AA3F0EFE21092
KEYRING=/usr/share/keyrings/ubuntu-archive-keyring.gpg

field() { sed -n "s/.*BASE_$1 = \"\{0,1\}\([^\";L]*\).*/\1/p" "$manifest" | head -1; }
url=$(field URL); sha=$(field SHA256); size=$(field SIZE)
if [ -z "$url" ] || [ -z "$sha" ] || [ -z "$size" ]; then
  echo "GuestManifest.java 에서 BASE_URL·BASE_SHA256·BASE_SIZE 를 읽지 못함" >&2
  exit 1
fi
name=${url##*/}; dir=${url%/*}
[ -r "$KEYRING" ] || { echo "$KEYRING 없음 (apt install ubuntu-keyring)" >&2; exit 1; }

work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
fetch() { curl -fsSL --proto '=https' --proto-redir '=https' --retry 3 -o "$1" "$2"; }
fetch "$work/SHA256SUMS" "$dir/SHA256SUMS"
fetch "$work/SHA256SUMS.gpg" "$dir/SHA256SUMS.gpg"
gpgv --status-fd 1 --keyring "$KEYRING" "$work/SHA256SUMS.gpg" "$work/SHA256SUMS" 2>/dev/null \
  | grep -Eq "^\[GNUPG:\] VALIDSIG .* $KEY\$" || { echo "서명 확인 실패: $dir/SHA256SUMS.gpg" >&2; exit 1; }
echo "서명 확인: SHA256SUMS ← $KEY"
grep -qx "$sha \*$name" "$work/SHA256SUMS" || { echo "SHA256SUMS 의 $name 값이 고정 sha256 과 다름" >&2; grep " \*$name\$" "$work/SHA256SUMS" >&2 || true; exit 1; }
echo "sha256 일치: $name $sha"
if [ "${1:-}" = --download ]; then
  fetch "$work/$name" "$url"
  echo "$sha  $work/$name" | sha256sum -c - >/dev/null
  got=$(stat -c %s "$work/$name")
  [ "$got" = "$size" ] || { echo "크기가 다름: 받은 것 $got, 고정값 $size" >&2; exit 1; }
  echo "받은 파일 확인: $size B"
fi
