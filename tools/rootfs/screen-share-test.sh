#!/bin/bash
# 화면 공유용 PipeWire 시험 (ADR-0007): 저장소의 지킴이가 띄운 것에 KWin 과 포털만 붙는지, 죽으면 되살아나는지, 지킴이와 함께 끝나는지.
# 화면이 진짜로 흐르는지는 보지 않는다: GL 로 그리는 KWin 과 브라우저가 있어야 한다.
# usage: tools/rootfs/screen-share-test.sh   하나라도 틀리면 1. docker 가 있어야 하고 처음에는 이미지를 만드느라 1분쯤 걸린다
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
if [ "${1:-}" != in ]; then
  command -v docker > /dev/null || { echo "FAIL docker 없음"; exit 1; }
  more='FROM ubuntu:26.04
RUN apt-get update && apt-get install -y --no-install-recommends pulseaudio pipewire wireplumber && rm -rf /var/lib/apt/lists/*'
  image=pocketop-screen-share-test:$(sha256sum <<< "$more" | cut -c1-12)
  docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" - <<< "$more" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
  exec docker run --rm --init -v "$root:/repo:ro" "$image" bash /repo/tools/rootfs/screen-share-test.sh in
fi

export XDG_RUNTIME_DIR=/run/pocketop HOME=/root
mkdir -p "$XDG_RUNTIME_DIR" /tmp/bin
A=$root/guest/assets/linux
install -m 755 "$A/pocketop-screen-share.sh" /usr/local/bin/pocketop-screen-share
printf '#!/bin/sh\nexec sleep 1000\n' | tee /usr/local/bin/pocketop-clip-bridge > /usr/local/bin/plasmashell; chmod 755 /usr/local/bin/*
mkdir -p /etc/pipewire && cp -R "$root/guest/rootfs/etc/pipewire/." /etc/pipewire/
fail=0
eq() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1"; echo "  기대: $2"; echo "  실제: $3"; fail=1; fi; }
until_() { local end=$((SECONDS + $1)); shift; until "$@"; do (( SECONDS < end )) || return 1; sleep 0.2; done; }
# shellcheck disable=SC2329  # until_ 와 yes_ 가 부른다
both() { pgrep -x pipewire > /dev/null && pgrep -x wireplumber > /dev/null; }
# shellcheck disable=SC2329
none() { ! pgrep -x pipewire > /dev/null && ! pgrep -x wireplumber > /dev/null; }
yes_() { if "$@" > /dev/null 2>&1; then echo yes; else echo no; fi; }
# 이 이름의 프로그램이 되어 붙어 본다 (client.conf 의 규칙은 실행 파일의 이름을 본다)
as() { cp "$(readlink -f "$(command -v pw-cli)")" "/tmp/bin/$1"; yes_ timeout 5 "/tmp/bin/$1" info 0; }

bash "$A/pocketop-plasmashell-keeper.sh" > /tmp/keeper.log 2>&1 &
keeper=$!
until_ 15 both; until_ 5 test -S "$XDG_RUNTIME_DIR/pocketop-share"
eq "지킴이가 둘을 띄운다" yes "$(yes_ both)"
eq "기본 이름의 소켓은 없다" no "$(yes_ test -e "$XDG_RUNTIME_DIR/pipewire-0")"
for p in kwin_wayland xdg-desktop-portal xdg-desktop-portal-kde; do eq "$p 는 붙는다" yes "$(as $p)"; done
for p in plasmashell chrome; do eq "$p 에는 없는 것과 같다" no "$(as $p)"; done
eq "홈에 남기는 것이 없다" no "$(yes_ test -e "$HOME/.local/state/wireplumber")"
eq "pulseaudio 는 그대로 깔려 있다" yes "$(yes_ command -v pulseaudio)"

old=$(pgrep -x pipewire); kill -9 "$old"
until_ 5 none
eq "pipewire 가 죽으면 wireplumber 도 끝난다" yes "$(yes_ none)"
until_ 20 both
eq "지킴이가 다시 띄운다" yes "$(yes_ both)"
eq "다시 뜬 것에 붙는다" yes "$(until_ 5 test -S "$XDG_RUNTIME_DIR/pocketop-share"; as kwin_wayland)"

kill -9 "$keeper"; until_ 5 none
eq "지킴이가 죽으면 둘 다 끝난다" yes "$(yes_ none)"
exit $fail
