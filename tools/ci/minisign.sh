#!/bin/bash
# minisign 을 갖추고 실행 파일의 경로를 한 줄로 낸다 (#37): 확장 목록의 서명 (ext-publish.sh, ext-key.sh).
# 공식 릴리스의 정적 실행 파일을 고정한 sha256 으로 확인해 사용자 캐시에 한 번 푼다. runner 에 sudo 가 없어 apt 로 깔지 않는다.
# usage: tools/ci/minisign.sh
set -euo pipefail
VER=2.0.1
SHA256=a6e6f0eb5affcd13b730fcd04acc0537c9260ef03eee0b510af2c35255c4273d
dir=${XDG_CACHE_HOME:-$HOME/.cache}/pocketop/minisign-$VER
bin=$dir/minisign-linux/$(uname -m)/minisign

if [ ! -x "$bin" ]; then
  mkdir -p "$(dirname "$dir")"
  part=$(mktemp -d "$dir.XXXXXX")
  trap 'rm -rf "$part"' EXIT
  curl -fsSL --retry 3 --max-time 120 -o "$part/minisign.tar.gz" \
    "https://github.com/jedisct1/minisign/releases/download/$VER/minisign-$VER-linux.tar.gz"
  echo "$SHA256  $part/minisign.tar.gz" | sha256sum --check --quiet >&2
  tar -C "$part" -xzf "$part/minisign.tar.gz" --exclude='._*' --warning=no-unknown-keyword
  [ -x "$part/minisign-linux/$(uname -m)/minisign" ] || { echo "minisign.sh: $(uname -m) 용이 없음" >&2; exit 1; }
  # 다른 job 이 먼저 놓았으면 그것을 쓴다
  mv -T "$part" "$dir" 2>/dev/null || [ -x "$bin" ]
fi
echo "$bin"
