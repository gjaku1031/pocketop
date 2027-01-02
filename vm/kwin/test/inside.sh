#!/bin/bash
# 컨테이너 안에서 KWin 을 가상 화면에 띄우고 대본대로 움직인다. test.sh 가 root 로 부른다: dbus 가 이름 있는 사용자를 바란다
# inside.sh <uid> <gid> <장치의 그룹들> <대본> <가로> <세로> <화면의 수>
# 효과와 게스트의 명령은 가상 머신에서와 같은 /run/pocketop 아래에 붙어 있다
set -eu
if [ "$(id -u)" = 0 ]; then
    grep -q ":x:$1:" /etc/passwd || echo "blur:x:$1:$2::/tmp:/bin/sh" >> /etc/passwd
    gcc -shared -fPIC -o /tmp/card.so /test/card.c
    mkdir /tmp/bin && cp /usr/bin/kwin_wayland /tmp/bin/   # 사본에는 파일의 권한(cap_sys_nice)이 없어 LD_PRELOAD 가 듣는다. 이름은 KWin 이 본다
    exec setpriv --reuid="$1" --regid="$2" --groups="$3" "$0" "$@"
fi
shift 3
export HOME=/tmp/home XDG_RUNTIME_DIR=/tmp/run QT_PLUGIN_PATH=/run/pocketop/kwin LIBGL_ALWAYS_SOFTWARE=1 KWIN_COMPOSE=${COMPOSE:-O2} \
    XCURSOR_THEME=${CURSOR:-breeze_cursors} XCURSOR_SIZE=24 BLUR_SCRIPT=/test/$1.script BLUR_OUT=/pictures
mkdir -p $HOME/.config
mkdir -m 700 $XDG_RUNTIME_DIR
# 흔드는 커서를 키우는 효과는 움직임을 흔듦으로 본다
printf '[Plugins]\n%sEnabled=%s\npocketop_blur_testEnabled=true\nshakecursorEnabled=false\n' "$EFFECT" "$([[ $1 = c* ]] && echo false || echo true)" > $HOME/.config/kwinrc
export WHAT=$1 SIZE="--width $2 --height $3 --output-count $4"

kwin() { LD_PRELOAD=/tmp/card.so exec /tmp/bin/kwin_wayland --virtual $SIZE --no-lockscreen > /tmp/log 2>&1; }
ask() { dbus-send --session --print-reply=literal --dest=org.kde.KWin /Effects "org.kde.kwin.Effects.$1" "${@:2}"; }
logged() { for _ in $(seq 400); do grep -q "BLURTEST $1" /tmp/log && return; sleep 0.25; done; }
blur() { echo "SAID $1 $("${2:-/run/pocketop/bin/pocketop-cursor-blur}" "${@:3}" 2>&1)"; }

# 게스트의 명령이 진짜 KWin 과 주고받는 것. 대본은 그동안 마우스를 돌리기만 한다
commands() {
    local cmd=/run/pocketop/bin/pocketop-cursor-blur
    blur fresh $cmd status
    blur on $cmd on
    blur now $cmd status
    blur measured $cmd measure 6
    blur still $cmd status
    blur off $cmd off
    blur after $cmd status
    blur once $cmd measure 4
    blur restored $cmd status
    # 우분투의 KWin 이 갱신된 것처럼
    mkdir /tmp/newer
    printf '#!/bin/sh\necho 4:6.6.8-0ubuntu0.1\n' > /tmp/newer/dpkg-query; chmod +x /tmp/newer/dpkg-query
    PATH=/tmp/newer:$PATH blur newer $cmd status
    PATH=/tmp/newer:$PATH blur newer-on $cmd on
    # KWin 만 새로 뜬 뒤. 부르는 것은 KWin 의 생애를 맡은 감시(vm/system 의 pocketop-desktop watch)라 여기서는 손으로 부른다
    $cmd on > /dev/null
    kill $kwin; wait $kwin || true
    blur closed $cmd status
    ! $cmd again crashed && echo "SAID unanswered later"
    anew; blur crashed $cmd again crashed
    blur again $cmd status
    # 감시가 죽인 것은 2분 안에 몇 번이든 세지 않는다
    anew; blur restarted $cmd again restarted
    anew; blur restarted-twice $cmd again restarted
    # 그사이 스스로 또 죽었다
    anew; $cmd again crashed
    blur stopped $cmd status
    anew; $cmd again restarted
    blur still-stopped $cmd status
    blur stopped-off $cmd off
    # 끈 것은 다시 싣지 않는다
    anew; $cmd again crashed
    blur left-off $cmd status
}
# KWin 을 새로 띄운다
anew() {
    kill $kwin 2> /dev/null; wait $kwin || true
    : > /tmp/log; (kwin) & kwin=$!
    logged ready; sleep 1
}

# 효과가 KWin 을 죽인다. KDE 의 래퍼처럼 다시 띄운다
crashes() {
    local cmd=/run/pocketop/bin/pocketop-cursor-blur
    given_up() { for _ in $(seq 120); do [ "$($cmd status)" = stopped ] && break; sleep 0.5; done; sleep 4; echo "DIED $1 $(wc -l < /tmp/died)"; }
    # 감시 대신. 죽인 것은 모두 효과다
    watch() {
        local known=$1 pid
        while sleep 0.5; do
            pid=$(pgrep -x kwin_wayland | head -1)
            [ -z "$pid" ] || [ "$pid" = "$known" ] || ! $cmd again crashed > /dev/null || known=$pid
        done
    }
    watch "$(pgrep -x kwin_wayland | head -1)" & local watch=$!
    blur on $cmd on
    given_up later
    blur stopped $cmd status
    blur stopped-on $cmd on
    blur stopped-measure $cmd measure 4
    given_up still
    blur off $cmd off
    blur after $cmd status
    # 싣는 자리에서 죽는 것
    touch /tmp/crash-now
    blur now $cmd on
    given_up now
    blur now-stopped $cmd status
    kill $watch
}

play() {
    if [ "$WHAT" = crash ]; then
        : > /tmp/died
        while :; do (kwin) || true; echo died >> /tmp/died; done & local wrapper=$!
        logged ready; crashes
        kill $wrapper; pkill -x kwin_wayland; cat /tmp/log
        return
    fi
    (kwin) & kwin=$!
    logged ready
    if [ "$WHAT" = command ]; then commands; else
        [ "$WHAT" != measure ] || ask debug string:$EFFECT string:measure > /dev/null
        logged 'done'
        echo "MEASURED $(ask debug string:$EFFECT string:result)"
        echo "STATE $(ask debug string:$EFFECT string:state)"
        ask unloadEffect string:$EFFECT
    fi
    sleep 0.5; kill -0 $kwin || echo "KWin 이 죽었다"
    kill $kwin; wait $kwin || true
    cat /tmp/log
}
export -f kwin ask logged blur commands anew crashes play
exec dbus-run-session -- bash -c play
