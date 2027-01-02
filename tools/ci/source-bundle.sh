#!/bin/bash
# GPL-3.0 이 요구하는 대응 소스를 한 파일로 묶는다 (#9). Release 의 APK 옆에 붙는다 (build.yml 의 publish 잡, avf 판은 avf-release.yml).
# usage: tools/ci/source-bundle.sh [--avf] <commit> <출력.tar.gz>   그 커밋의 저장소와 source-bundle.txt 의 남의 소스
#          --avf   avf 판의 것: 훅 쪽의 소스를 빼고 source-bundle-avf.txt 와, 가상 머신에 드는 것의 소스(vm/dl)를 더한다. docker 가 있는 arm64 리눅스에서
#        tools/ci/source-bundle.sh --check                   받지 않고 되는 것만 (PR 마다): 목록이 build.gradle 과 맞는지, 지금 커밋이 검사를 지나가는지
#
# 저장소는 git archive 로만 꺼낸다: 커밋에 든 파일뿐이라, 작업 폴더에 있는 서명 키·local.properties·빌드 산출물은 들어갈 길이 없다.
# 꺼낸 것은 tools/privacy-check 를 지나가야 한다. 남의 소스는 해시나 commit 으로 고정해 공개된 그대로 넣는다.
set -euo pipefail
die() { echo "source-bundle.sh: $*" >&2; exit 1; }
root=$(cd "$(dirname "$0")/../.." && pwd)
ssl=android/moonlight/src/main/jni/moonlight-core/openssl
avf=''; if [ "${1:-}" = --avf ]; then avf=1; shift; fi
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT

# 저장소를 꺼내 검사한다. 목록과 고정값도 작업 폴더가 아니라 꺼낸 것(= 그 커밋)에서 읽는다
take_repo() {   # <commit> → $sha $name $top
  sha=$(git -C "$root" rev-parse --verify --quiet "$1^{commit}") || die "그런 커밋이 없음: $1"
  name=pocketop-${sha:0:7}; top=$work/$name
  mkdir "$top"
  git -C "$root" archive "$sha" | tar -xf - -C "$top"
  (cd "$top" && tools/privacy-check .) || die "개인 정보 검사를 지나가지 못함 ($sha)"
  list=$top/tools/ci/source-bundle.txt avf_list=$top/tools/ci/source-bundle-avf.txt
}

# build.gradle 에 바로 적힌 의존성(시험용 빼고)과 avf 판의 adb 를 짓는 데 받는 것은 모두 목록에 있어야 한다
check_list() {
  local dep artifact version missing=0
  while read -r dep; do
    version=${dep##*:}; artifact=${dep%:*}; artifact=${artifact##*:}
    grep -qE "^file [0-9a-f]{64} https://[^ ]*/$artifact(-jvm)?-$version-sources\.jar\$" "$list" "$avf_list" \
      || { echo "source-bundle.txt 에 없음: $dep" >&2; missing=1; }
  done < <(sed -nE "s/^[[:space:]]*(implementation|avfImplementation|api|runtimeOnly)[[:space:]]*\(?['\"]([^'\"]+:[^'\"]+:[^'\"]+)['\"].*/\2/p" \
             "$top/android/app/build.gradle" "$top/android/moonlight/build.gradle" | sort -u)
  while read -r dep; do
    grep -q "^file $dep " "$avf_list" || { echo "source-bundle-avf.txt 에 없음: tools/adb-build/build.sh 의 $dep" >&2; missing=1; }
  done < <(sed -nE '/^NDK_SHA=/d; s/^[A-Z0-9]+_SHA=([0-9a-f]{64}).*/\1/p' "$top/tools/adb-build/build.sh")
  [ "$missing" = 0 ] || die "앱에 묶는 라이브러리의 소스를 목록에 더한다"
}

get_file() {   # <sha256> <url> <놓을 폴더>
  local f=$3/${2##*/}
  # 멈춘 서버가 publish 의 시간을 다 쓰지 않게 끊는다 (12-23 gitlab.freedesktop.org 가 503 과 멈춤으로 20분을 넘겼다)
  if ! curl -fsSL --retry 2 --connect-timeout 20 --speed-limit 1024 --speed-time 30 --max-time 180 -o "$f" "$2"; then
    echo "받지 못함, 앞 Release 의 소스 묶음에서 찾는다: $2" >&2
    from_last_release "${2##*/}" "$f" || die "받지 못함: $2"
  fi
  [ "$(sha256sum "$f" | cut -d' ' -f1)" = "$1" ] || die "sha256 이 다름: $2"
}

last_bundle() {   # 가장 새 안정판의 소스 묶음을 $old 에. avf 판은 가장 새 avf 판의 것이고 아직 없으면 안정판의 것
  local tag=''
  old=$work/last-source.tar.gz
  [ ! -s "$old" ] || return 0
  if [ -n "$avf" ]; then
    tag=$(cd "$root" && gh release list --limit 100 --json tagName -q '[.[].tagName | select(test("^avf-[0-9]+$"))] | sort_by(ltrimstr("avf-") | tonumber) | last // ""') || return 1
  fi
  (cd "$root" && timeout 600 gh release download ${tag:+"$tag"} -p 'pocketop-*-source.tar.gz' -O "$old" --clobber)
}

from_last_release() {   # <파일 이름> <놓을 파일>: 앞 소스 묶음에 든 같은 이름의 파일. 맞는지는 부른 쪽이 sha256 으로 본다
  local old inside
  last_bundle || return 1
  inside=$(tar -tzf "$old" | awk -v n="/$1" 'length($0) >= length(n) && substr($0, length($0) - length(n) + 1) == n && !hit { hit = $0 } END { print hit }')
  [ -n "$inside" ] || return 1
  tar -xzOf "$old" "$inside" > "$2"
}

get_git() {   # <이름[:폴더[,폴더…]]> <저장소> <commit> [얹을 commit…]. 저장소가 droiddeck 이면 주소는 fetch-droiddeck.sh 가 안다
  local dir=${1%%:*} sub='' url=$2 base=$3 c g=$work/git
  local -a subs=()
  case $1 in *:*) sub=${1#*:}; IFS=, read -ra subs <<< "$sub" ;; esac
  shift 3
  rm -rf "$g"
  if [ "$url" = droiddeck ]; then "$top/tools/guest-bin/fetch-droiddeck.sh" "$g" "$base"
  else git init -q "$g"; git -C "$g" fetch -q --depth 1 "$url" "$base"; fi
  git -C "$g" checkout -q FETCH_HEAD
  for c in "$@"; do
    git -C "$g" fetch -q --depth 2 "$url" "$c"   # 부모까지 있어야 얹는다
    git -C "$g" -c user.name=bundle -c user.email=bundle@example.com cherry-pick --allow-empty "$c" > /dev/null || die "$dir 에 $c 를 얹지 못함"
  done
  mkdir "$third/$dir"
  git -C "$g" archive HEAD "${subs[@]}" | tar -xf - -C "$third/$dir"
}

# 가상 머신에 드는 것의 소스를 vm/dl 에: 묶음을 푼 자리에서 vm/kit.sh 가 받지 않고 짓는다. 받는 목록과 해시는 짓는 스크립트가 안다
get_vm() {
  local old g commit
  if ! "$top/vm/kit.sh" fetch; then
    echo "받지 못한 것을 앞 avf 판의 소스 묶음에서 찾는다" >&2
    last_bundle || die "앞 소스 묶음도 받지 못함"
    mkdir "$work/last"
    tar -xzf "$old" -C "$work/last" --strip-components=1 --wildcards '*/vm/dl/*' || die "앞 소스 묶음에 vm/dl 이 없음"
    cp -Rn "$work/last/vm/dl/." "$top/vm/dl/"
    "$top/vm/kit.sh" fetch || die "앞 소스 묶음에도 없는 것이 있음"   # 해시는 여기서 다시 본다
  fi
  # 받은 저장소의 압축은 서버가 그때그때 만든다. 다시 묶어 같은 커밋이면 같은 바이트가 되게 한다
  for g in "$top"/vm/dl/*.git; do
    if [ -f "$g/FETCH_HEAD" ]; then
      commit=$(git -C "$g" rev-parse FETCH_HEAD)
      git -C "$g" update-ref refs/heads/source "$commit"
      git -C "$g" symbolic-ref HEAD refs/heads/source
    fi
    git -C "$g" -c pack.threads=1 repack -adfq
    rm -rf "$g"/{FETCH_HEAD,hooks,info,logs,description}
  done
  rm -rf "$top/vm/build"
}

bundle() {   # <commit> <출력>
  local sha name top list third kind pin out=$2 a b rest
  case $out in /*) ;; *) out=$PWD/$out ;; esac
  take_repo "$1"; check_list
  third=$top/third_party_sources; mkdir "$third"
  # OpenSSL 은 build.sh 가 찾는 자리에 둔다: 묶음만으로 (받지 않고) 지을 수 있다
  pin=$(bash "$top/$ssl/build.sh" --pin)
  get_file "${pin%% *}" "${pin#* }" "$top/$ssl"
  while read -r kind a b rest; do
    # shellcheck disable=SC2086  # rest 는 commit 여럿
    case $kind in
      ''|'#'*) ;;
      file) get_file "$a" "$b" "$third" ;;
      hook-file) [ -n "$avf" ] || get_file "$a" "$b" "$third" ;;
      git) get_git "$a" "$b" $rest ;;
      *) die "source-bundle.txt 의 모르는 줄: $kind $a" ;;
    esac
  done < <(cat "$list"; [ -z "$avf" ] || cat "$avf_list")
  if [ -n "$avf" ]; then avf_rest; else hook_rest; fi
  # 같은 커밋이면 같은 파일이 나오게
  tar -C "$work" --sort=name --owner=0 --group=0 --numeric-owner --mtime="@$(git -C "$root" show -s --format=%ct "$sha")" -cf - "$name" \
    | gzip -9n > "$out.tmp"
  mv "$out.tmp" "$out"
  echo "소스 묶음: $name, $(stat -c %s "$out") 바이트, sha256 $(sha256sum "$out" | cut -d' ' -f1)"
}

hook_rest() {
  # 훅의 net.c·posix_shm.c 가 부르는 guest_dns.h·named_semaphores.h 도 (tools/hook-build/build-hook.sh)
  get_git DroidDeck:tools/nativeguest,tools/linuxfs/preload/guest_dns.h,tools/linuxfs/preload/named_semaphores.h droiddeck "$(cat "$top/tools/guest-bin/droiddeck-commit")"
  cat > "$top/SOURCES.md" <<EOF
# Pocketop 소스 묶음

같은 Release 에 있는 APK 를 만든 소스다. 커밋 $sha

This archive is the corresponding source for the APK in the same release.

- 빌드하는 법: CONTRIBUTING.md
- OpenSSL: $ssl/ 의 tar.gz 와 build.sh (있으면 다시 받지 않는다)
- 게스트 훅: \`tools/hook-build/build-hook.sh third_party_sources/DroidDeck <출력.so>\`
- 터미널(libghostty-vt): third_party_sources/ghostty, 만드는 법은 android/third_party/ghostty-vt/UPSTREAM.md
- Opus, Wayland, libffi, Mesa(Turnip), Java 라이브러리: third_party_sources/
- 화면 효과의 셰이더: android/app/src/main/cpp/shaders/ 의 .frag·.vert
- 출처를 아직 다 확인하지 못한 것: docs/third-party.md 의 "확인 필요"
EOF
}

avf_rest() {
  echo "$sha" > "$top/COMMIT"   # relay 의 버전에 들어간다 (vm/relay/build.sh)
  get_vm
  cat > "$top/SOURCES.md" <<EOF
# Pocketop AVF 소스 묶음

같은 Release 에 있는 APK 를 만든 소스다. 커밋 $sha

This archive is the corresponding source for the APK in the same release,
including the Linux kernel, its modules, the GPU renderer and the programs in
the initrd.

- 앱을 짓는 법: CONTRIBUTING.md
- 가상 머신에 드는 것(커널, 모듈, 렌더러, RADV, 영상 해독, initrd)을 짓는 법: vm/README.md. 상류와 우분투의 소스가 vm/dl/ 에 있어 다시 받지 않는다.
  docker 가 있는 arm64 리눅스와 Go(vm/relay/go.mod 의 버전)가 있어야 하고, 받는 것은 짓는 도구뿐이다
  (\`vm/Dockerfile\` 의 이미지, \`vm/venus/build.sh ndk\`):

      vm/venus/build.sh ndk && VM_OFFLINE=1 vm/kit.sh build

  나온 vm/out/kit.json 의 sha256 이 APK 에 든 assets/vm/Image, assets/vm/initrd, libpocketop_venus.so, libvulkan_radeon.so, libpocketopvideo.so 의 것과 같다
- initrd 에 든 우분투 프로그램의 소스 꾸러미: vm/system/sources.txt 의 차례로 vm/dl/ 에
- OpenSSL: $ssl/ 의 tar.gz 와 build.sh (있으면 다시 받지 않는다)
- 터미널(libghostty-vt): third_party_sources/ghostty, 만드는 법은 android/third_party/ghostty-vt/UPSTREAM.md
- adb: tools/adb-build/ 와 third_party_sources/ 의 android-tools, protobuf, brotli, lz4, zstd
- Opus, Java 라이브러리: third_party_sources/
EOF
}

case "${1:-}" in
  --check) [ -z "$avf" ] || die "--check 는 두 판을 함께 본다"; take_repo HEAD; check_list; echo "source-bundle.sh: 목록과 저장소 검사 통과" ;;
  -*|'') die "usage: source-bundle.sh [--avf] <commit> <출력.tar.gz> | --check" ;;
  *) [ $# -eq 2 ] || die "usage: source-bundle.sh [--avf] <commit> <출력.tar.gz>"; bundle "$1" "$2" ;;
esac
