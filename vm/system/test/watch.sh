#!/bin/bash
# pocketop-desktop watch 가 KWin 의 생애를 맞게 맡는지 본다: 렌더러가 바뀔 때마다(FINDINGS.md F-211), 멎었을 때마다(UPSTREAM.md U-33) 꼭 한 번 다시
# 띄우고, 그 밖에는 건드리지 않고, KWin 이 새로 뜰 때마다 커서 블러에 까닭을 맞게 말한다. 40초.
# KWin 과 그것을 다시 띄우는 래퍼, 커널 모듈의 답은 흉내다. 시간은 열 배 빠르다. 모듈의 답이 맞는지는 vm/venus/test-qemu.sh restart,
# 진짜 Plasma 로 보는 것은 vm/system/test.sh desktop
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
# ubuntu 로 부르는 것 둘: 커서 블러의 again 과, KWin 이 답하는지 묻는 것
cat > "$t/bin/setpriv" <<X
#!/bin/bash
case "\$*" in
    *"$t/pocketop-cursor-blur again "*) echo "\${*: -1}" >> $t/again; [ ! -e $t/busy ] || { rm $t/busy; exit 1; } ;;
    *) [ ! -e $t/hung ] && read -r pid _ < $t/compositor && kill -0 \$pid ;;
esac
X
printf '#!/bin/bash\nread -r <> <(:)\n' > "$t/kwin_wayland"   # 죽을 때까지 기다린다
chmod +x "$t"/bin/* "$t/kwin_wayland"
: > "$t/stats"

# 커널 모듈: 이음, 렌더러의 번호, 컴포지터와 그것이 쓰는 렌더러의 번호. 끊긴 동안 뜬 컴포지터는 다음 것을 쓴다 (vm/module/gpu.c 의 compositor_show)
module() {
    local link gen pid of
    exec 9> "$t/lock"; flock 9
    read -r link gen pid of < "$t/module"
    case $1 in link) link=$2 gen=$3 ;; born) pid=$2 of=$((gen + (link == 0))) ;; esac
    echo "$link $gen $pid $of" > "$t/module"
    echo "$pid $((link == 1 && of < gen))" > "$t/compositor.new"; mv "$t/compositor.new" "$t/compositor"
    exec 9>&-
}
link() { module link "$1" "$2"; }
# begin <이어졌나> <번호> <KWin 이 뜨기까지의 초>: 세션 하나. KWin 은 죽는 대로 0.05초 뒤에 다시 뜬다 ($t/gone 이 있으면 뜨지 않는다)
begin() {
    echo "$1 $2 0 $2" > "$t/module"; echo "0 0" > "$t/compositor"
    rm -f "$t"/{hung,busy,gone}; : > "$t/born"; : > "$t/log"; : > "$t/again"
    ( sleep "$3"; while [ ! -e "$t/gone" ]; do "$t/kwin_wayland" & module born $!; echo $! >> "$t/born"; wait $! || true; sleep 0.05; done; sleep 9 ) 2> /dev/null & wrapper=$!
    echo $wrapper | tee "$t/main" > "$t/desktop-shown"
    PATH=$t/bin:$PATH POCKETOP_DESKTOP_WAIT=${WAIT:-60} bash "$t/desktop" watch > "$t/log" 2>&1 & watch=$!
}
born() { for _ in $(seq 250); do [ "$(wc -l < "$t/born")" -lt "$1" ] || return 0; sleep 0.02; done; return 1; }
crash() { kill "$(tail -1 "$t/born")"; }
# ends <이름> <KWin 이 모두 몇 번 떴어야 하나> [커서 블러가 들었어야 할 까닭들]: 감시가 두 번 넘게 더 볼 틈을 주고 센다
ends() {
    sleep 1.6
    local n said; n=$(wc -l < "$t/born") said=$(xargs < "$t/again")
    kill $watch $wrapper 2> /dev/null || true; crash 2> /dev/null || true; wait 2> /dev/null || true
    if [ "$n" = "$2" ] && [ "$said" = "${3:-}" ]; then echo "ok   $1"; return; fi
    echo "FAIL $1: KWin 이 $2번 뜨고 블러가 '${3:-}' 를 들어야 하는데 $n번 뜨고 '$said' 를 들었다"; sed 's/^/     /' "$t/log"; bad=1
}

begin 1 1 0;    born 1; sleep 0.8;                                                            ends "아무 일도 없다" 1
begin 1 1 0;    born 1; sleep 0.8; link 0 1;                                                  ends "끊겨만 있다" 1
begin 1 1 0;    born 1; sleep 0.8; link 0 1; sleep 0.1; link 1 2;                             ends "떠 있는 동안 바뀐다" 2 restarted
begin 1 1 0.2;  born 1; sleep 0.1; link 0 1; sleep 0.05; link 1 2;                            ends "KWin 이 막 뜬 뒤에 바뀐다" 2
begin 1 1 0.2;  born 1; sleep 0.1; link 0 1; sleep 1.2; link 1 2;                             ends "막 뜬 뒤에 끊기고 한참 뒤에 이어진다" 2 restarted
begin 0 1 0.2;  born 1; sleep 0.1; link 1 2;                                                  ends "끊긴 사이에 뜬 KWin 은 다음 렌더러를 쓴다" 1
begin 0 1 0.2;  born 1; sleep 0.1; link 1 2; sleep 0.1; link 1 3;                             ends "끊긴 사이에 뜨고 두 번 바뀐다" 2
begin 1 1 0;    born 1; sleep 0.8; link 1 2; born 2; sleep 0.1; link 1 3;                     ends "다시 띄운 KWin 이 막 뜬 뒤에 또 바뀐다" 3 restarted
begin 1 1 0;    born 1; sleep 0.8; link 1 2; sleep 0.01; link 1 3;                            ends "한 번 보는 사이에 두 번 바뀐다" 2 restarted
begin 1 1 0;    born 1; sleep 0.8; crash;                                                     ends "KWin 이 스스로 죽었다 뜬다" 2 crashed
begin 1 1 0;    born 1; sleep 0.8; crash; born 2; sleep 1.2; link 1 2;                        ends "스스로 죽었다 뜬 뒤에 바뀐다" 3 "crashed restarted"
begin 1 1 0;    born 1; sleep 0.8; crash; born 2; link 1 2;                                   ends "스스로 죽었다 뜨자마자 바뀐다: 블러가 겪은 것은 죽은 것이다" 3 crashed
begin 1 1 0;    born 1; sleep 0.8; link 1 2; born 2; crash;                                   ends "감시가 죽인 뒤 뜨다가 죽는다: 그때는 블러가 실려 있지 않았다" 3 restarted
begin 1 1 0;    born 1; sleep 0.8; : > "$t/busy"; crash;                                      ends "블러가 KWin 의 답을 못 들으면 한 번 더 부른다" 2 "crashed crashed"
export WAIT=20   # 두 번 답이 없으면
begin 1 1 0;    born 1; sleep 0.8; : > "$t/hung"; born 2; rm "$t/hung";                       ends "멎는다" 2 restarted
begin 1 1 0;    born 1; rm "$t/desktop-shown"; : > "$t/hung";                                 ends "바탕 화면이 나오기 전의 KWin 은 답이 늦어도 둔다" 1
begin 1 1 0;    disown $wrapper; born 1; sleep 0.8; : > "$t/gone"; crash; sleep 1.5
kill -0 $wrapper 2> /dev/null && { echo "FAIL KWin 이 다시 뜨지 않는데 세션이 그대로다"; bad=1; }
                                                                                        ends "KWin 이 다시 뜨지 않으면 세션을 새로 띄운다" 1
exit $bad
