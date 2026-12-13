#!/bin/bash
# OpenSSL 의 공식 소스를 받아 sha256 을 확인하고 libcrypto.a 와 헤더를 만든다 (#9). 앱은 CMakeLists.txt 가 부른다.
# usage: build.sh android <NDK 폴더> <API> <출력 폴더>   arm64-v8a
#        build.sh host <출력 폴더>                       이 기계용 (tools/ci/native-test.sh 의 시험)
# 필요한 것: perl, make, curl (처음 받을 때). host 는 cc 도.
# 소스는 OPENSSL_TARBALL, 이 폴더의 openssl-<판>.tar.gz (Release 의 소스 묶음에 들어 있다), 공식 릴리스 순으로 찾는다.
#
# 3.5 인 까닭: 지금 지원되는 3.x 가운데 하나뿐인 LTS 다 (2030-04-08 까지. 3.0 은 2026-09-07 에 끝났다).
# 판 올리기: 아래 두 줄을 고치고 docs/third-party.md 와 NOTICE 를 맞춘다. 해시는 릴리스의 .sha256 과 견주고 .asc 서명도 본다
#   (서명 키 B146 647E 45A7 B339 47AB 226B 2A2C 87D1 6169 2D40, https://openssl-library.org/source/).
set -euo pipefail
version=3.5.10
sha256=809c73022dfbda5dc7c6c6908cb838d59cbbace61c02f4e6b5cbf0b3c456ca03
url=https://github.com/openssl/openssl/releases/download/openssl-$version/openssl-$version.tar.gz

die() { echo "openssl/build.sh: $*" >&2; exit 1; }
here=$(cd "$(dirname "$0")" && pwd)
case "${1:-}" in
  --pin) echo "$sha256 $url"; exit 0 ;;   # 소스 묶음(tools/ci/source-bundle.sh)이 같은 값을 쓴다
  android)
    [ $# -eq 4 ] || die "usage: build.sh android <NDK> <API> <출력 폴더>"
    ndk=$(cd "$2" && pwd); out=$4
    bin=$(echo "$ndk"/toolchains/llvm/prebuilt/*/bin)
    [ -x "$bin/clang" ] || die "NDK 의 clang 이 없음: $ndk"
    export ANDROID_NDK_ROOT=$ndk PATH=$bin:$PATH
    target=(android-arm64 "-D__ANDROID_API__=$3") ;;
  host) [ $# -eq 2 ] || die "usage: build.sh host <출력 폴더>"; out=$2; target=() ;;
  *) die "usage: build.sh android <NDK> <API> <출력 폴더> | host <출력 폴더>" ;;
esac
for t in perl make shasum; do command -v "$t" > /dev/null || die "$t 이 없음"; done

work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
tar=${OPENSSL_TARBALL:-$here/openssl-$version.tar.gz}
if [ ! -f "$tar" ]; then
  [ -z "${OPENSSL_TARBALL:-}" ] || die "OPENSSL_TARBALL 이 없음: $tar"
  tar=$work/openssl.tar.gz
  curl -fsSL --retry 3 --connect-timeout 20 -o "$tar" "$url" || die "받지 못함: $url"
fi
echo "$sha256  $tar" | shasum -a 256 -c - > /dev/null || die "sha256 이 다름: $tar"
mkdir "$work/src"; tar -xzf "$tar" -C "$work/src" --strip-components=1
cd "$work/src"

# common-c 는 AES-GCM·AES-CBC·난수만 쓴다 (PlatformCrypto.c). TLS(libssl)는 쓰지 않아 만들지 않는다.
# 설정 파일·모듈을 읽는 길은 끈다: 폰에는 그 폴더가 없다.
# 같은 소스와 NDK 면 같은 파일이 나오게 시각과 설치 폴더를 고정한다 (빌드한 컴퓨터의 경로도 남지 않는다).
export SOURCE_DATE_EPOCH=0 LC_ALL=C
unset CC CFLAGS CPPFLAGS LDFLAGS CROSS_COMPILE CROSS_SYSROOT
# make 안에서 불려도 바깥 make 의 깃발을 물려받지 않는다
unset MAKEFLAGS MFLAGS MAKELEVEL
# 단계마다 따로 본다: 여러 명령을 { …; } || die 로 묶으면 set -e 가 꺼져, 앞 단계가 실패해도 다음으로 넘어간다
step() {   # <이름> <명령…>
  local name=$1 rc=0; shift
  "$@" > "$work/log" 2>&1 || rc=$?
  [ "$rc" = 0 ] && return
  # 병렬이라 첫 오류가 끝에 있지 않다: 오류 줄을 먼저, 그다음 끝부분
  { echo "--- $name: 오류 줄"; grep -nE 'rror|\*\*\*|annot|No such|denied|illed' "$work/log" | head -20
    echo "--- $name: 끝 60줄"; tail -60 "$work/log"; } >&2
  die "$name 실패 (끝 코드 $rc)"
}
jobs=$(getconf _NPROCESSORS_ONLN)
step Configure perl ./Configure ${target[@]+"${target[@]}"} --prefix=/usr/local --openssldir=/usr/local/ssl --libdir=lib \
  no-shared no-module no-dso no-engine no-autoload-config no-tests no-apps no-docs -fPIC
# 짓는 사이 컴퓨터의 시계가 뒤로 가면 방금 만든 Makefile 이 configdata.pm 보다 낡아 보이고, make 는 그것을 다시 만든 뒤 일부러 실패한다
touch -r configdata.pm Makefile
step "make build_generated" make -j"$jobs" build_generated
step "make libcrypto.a" make -j"$jobs" libcrypto.a
for leak in "$work" ${ndk:+"$ndk"}; do
  ! grep -qaF -- "$leak" libcrypto.a || die "libcrypto.a 에 빌드한 컴퓨터의 경로가 남음"
done

mkdir -p "$out/include"
rm -rf "$out/include/openssl"; mkdir "$out/include/openssl"
cp include/openssl/*.h "$out/include/openssl/"
cp libcrypto.a "$out/libcrypto.a.tmp"; mv "$out/libcrypto.a.tmp" "$out/libcrypto.a"   # 끊기면 반쪽 파일이 남지 않게
echo "OpenSSL $version: $(shasum -a 256 "$out/libcrypto.a" | cut -d' ' -f1) ($1)"
