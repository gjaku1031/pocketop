#!/bin/bash
# pocketop-desktop watch 가 렌더러가 바뀔 때마다 KWin 을 꼭 한 번 다시 띄우는지, 그 밖에는 건드리지 않는지 본다 (FINDINGS.md F-211). 25초.
# KWin 과 그것을 다시 띄우는 래퍼, 커널 모듈의 stats 는 흉내다. 시간은 열 배 빠르다. 진짜 Plasma 로 보는 것은 vm/system/test.sh desktop
set -euo pipefail
here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
t=$(mktemp -d); wrapper='' watch='' bad=0
# shellcheck disable=SC2329,SC2317  # trap 이 부른다
cleanup() { kill $watch $wrapper 2> /dev/null || true; pkill -P $$ 2> /dev/null || true; rm -rf "$t"; }
trap cleanup EXIT
mkdir "$t/bin"
sed "s#/sys/devices/platform/pocketop-gpu#$t#; s#/run/pocketop/desktop-#$t/desktop-#g; s#^user=ubuntu#user=$(id -un)#" "$here/../payload/bin/pocketop-desktop" > "$t/desktop"
printf '#!/bin/sh\nexec /bin/sleep $(awk "BEGIN { print $1 / 10 }")\n' > "$t/bin/sleep"
printf '#!/bin/sh\ncat %s/main\n' "$t" > "$t/bin/systemctl"
printf '#!/bin/sh\n[ ! -e %s/hung ]\n' "$t" > "$t/bin/setpriv"   # kwin_answers
printf '#!/bin/bash\nread -r <> <(:)\n' > "$t/kwin_wayland"   # 죽을 때까지 기다린다
chmod +x "$t"/bin/* "$t/kwin_wayland"

link() { echo "link=$1 gen=$2 contexts=1" > "$t/stats.new"; mv "$t/stats.new" "$t/stats"; }
# begin <이어졌나> <번호> <KWin 이 뜨기까지의 초>: 세션 하나. KWin 은 죽는 대로 0.05초 뒤에 다시 뜬다
begin() {
    link "$1" "$2"; rm -f "$t/hung"; : > "$t/born"; : > "$t/log"
    ( sleep "$3"; while :; do "$t/kwin_wayland" & echo $! >> "$t/born"; wait $! || true; sleep 0.05; done ) 2> /dev/null & wrapper=$!
    echo $wrapper | tee "$t/main" > "$t/desktop-shown"
    PATH=$t/bin:$PATH bash "$t/desktop" watch > "$t/log" 2>&1 & watch=$!
}
born() { for _ in $(seq 100); do [ "$(wc -l < "$t/born")" -lt "$1" ] || return 0; sleep 0.02; done; return 1; }
# ends <이름> <KWin 이 모두 몇 번 떴어야 하나>: 감시가 두 번 넘게 더 볼 틈을 주고 센다
ends() {
    sleep 1.6
    local n; n=$(wc -l < "$t/born")
    kill $watch $wrapper 2> /dev/null || true; kill "$(tail -1 "$t/born")" 2> /dev/null || true; wait 2> /dev/null || true
    if [ "$n" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: KWin 이 $2번이어야 하는데 $n번 떴다"; sed 's/^/     /' "$t/log"; bad=1; fi
}

begin 1 1 0;    born 1; sleep 0.8;                                                            ends "아무 일도 없다" 1
begin 1 1 0;    born 1; sleep 0.8; link 0 1;                                                  ends "끊겨만 있다" 1
begin 1 1 0;    born 1; sleep 0.8; link 0 1; sleep 0.1; link 1 2;                             ends "떠 있는 동안 바뀐다" 2
begin 1 1 0.2;  born 1; sleep 0.1; link 0 1; sleep 0.05; link 1 2;                            ends "KWin 이 막 뜬 뒤에 바뀐다" 2
begin 1 1 0.2;  born 1; sleep 0.1; link 0 1; sleep 1.2; link 1 2;                             ends "막 뜬 뒤에 끊기고 한참 뒤에 이어진다" 2
begin 0 1 0.2;  born 1; sleep 0.1; link 1 2;                                                  ends "끊긴 사이에 뜬 KWin 은 다음 렌더러를 쓴다" 1
begin 0 1 0.2;  born 1; sleep 0.1; link 1 2; sleep 0.1; link 1 3;                             ends "끊긴 사이에 뜨고 두 번 바뀐다" 2
begin 1 1 0;    born 1; sleep 0.8; link 1 2; born 2; sleep 0.1; link 1 3;                     ends "다시 띄운 KWin 이 막 뜬 뒤에 또 바뀐다" 3
begin 1 1 0;    born 1; sleep 0.8; link 1 2; sleep 0.01; link 1 3;                            ends "한 번 보는 사이에 두 번 바뀐다" 2
begin 1 1 0;    born 1; sleep 0.8; kill "$(tail -1 "$t/born")";                               ends "KWin 이 스스로 죽었다 뜬다" 2
exit $bad
