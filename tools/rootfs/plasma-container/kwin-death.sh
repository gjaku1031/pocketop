#!/bin/bash
# 컨테이너 안 (kwin-death-test.sh 가 부른다): 바깥 가상 KWin(wayland-0, Pocketop 컴포지터 자리) 안에 저장소의 pocketop-desktop 을 띄우고 KWin 을 죽인다.
# 결과는 '열쇠=값' 줄로 표준 출력에. 저장소는 /repo
set -u
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/root XDG_RUNTIME_DIR=/run/pocketop LANG=C.UTF-8
export KCRASH_JIT_DRKONQI=1   # 폰처럼 죽은 프로그램이 drkonqi 를 바로 띄우게 (이 기계의 커널이 코어 덤프를 받으면 KCrash 는 그쪽에 맡긴다)
mkdir -p "$XDG_RUNTIME_DIR" ~/.config/pocketop /usr/local/share/applications; chmod 700 "$XDG_RUNTIME_DIR"
: > ~/.config/pocketop/desktop-software; : > ~/.config/pocketop/desktop-no-gpu   # 컨테이너에는 GPU 가 없다
for s in pocketop-desktop pocketop-kwin; do install -m 755 "/repo/guest/assets/linux/$s.sh" "/usr/local/bin/$s"; done
dbus-run-session -- kwin_wayland --virtual --width 1280 --height 720 --socket wayland-0 --no-lockscreen > /tmp/outer.log 2>&1 &
for _ in $(seq 100); do [ -S "$XDG_RUNTIME_DIR/wayland-0" ] && break; sleep 0.1; done

# 폰에서는 SIGTERM 이 막힌 채 데스크탑이 뜬다 (F-61). 여기서도 막고 띄운다: 그래야 TERM 으로 끝내려는 코드가 걸린다
blocked='import os, signal, sys; signal.pthread_sigmask(signal.SIG_BLOCK, [signal.SIGTERM]); os.execvp(sys.argv[1], sys.argv[1:])'
start() { WAYLAND_DISPLAY=wayland-0 python3 -c "$blocked" pocketop-desktop 1280 720 > "/tmp/$1.log" 2>&1 & top=$!; }
inner() { pgrep -f '^/usr/bin/kwin_wayland --wayland-fd'; }
# 켜진 때부터의 ms. 시간은 모두 이것으로 잰다: 벽시계(date, SECONDS)는 재는 사이에 맞춰지면 뒤로 간다 (걸린 시간이 -464ms 로 나온 적이 있다)
now() { local s; read -r s _ < /proc/uptime; echo "${s/./}0"; }
# until_ <초> <명령…>
until_() { local end=$(($(now) + $1 * 1000)); shift; until "$@" > /dev/null 2>&1; do (( $(now) < end )) || return 1; sleep 0.1; done; }
answers() { python3 /repo/tools/rootfs/plasma-container/wl-answers.py "$XDG_RUNTIME_DIR/wayland-1"; }
gone() { ! kill -0 "$top"; }
# ended <열쇠> <초>: 맨 위가 그 안에 끝나면 그 종료 값, 아니면 stuck. 부른 때부터 걸린 시간은 '<열쇠>_ms=' 로
ended() {
  local t0 ms; t0=$(now)
  if until_ "$2" gone; then ms=$(($(now) - t0)); wait "$top"; echo "$1=$?"; echo "$1_ms=$ms"; else echo "$1=stuck"; fi
}
# Qt 가 컴포지터에 이어질 때만 만드는 스레드. 앱의 DesktopLeftovers 가 보는 이름과 같다 (DesktopLeftoversTest 가 견준다)
QT_WAYLAND_THREAD=WaylandEventThr
# on_screen <pid>: DesktopLeftovers.onScreen 과 같은 규칙 (그 데스크탑의 환경 + wayland-1 + 그 스레드)
on_screen() {
  local env; env=$(tr '\0' '\n' < "/proc/$1/environ") 2> /dev/null
  grep -qx DD_DESKTOP=1 <<< "$env" && grep -qx WAYLAND_DISPLAY=wayland-1 <<< "$env" && grep -qsx "$QT_WAYLAND_THREAD" "/proc/$1/task/"*/comm
}
# 앱의 DesktopLeftovers 자리: 남은 데스크탑 프로그램을 치운다
sweep() { pkill -KILL -f 'startplasma-wayland|plasma_session|kwin_wayland_wrapper|kwin_wayland --wayland-fd|plasmashell|ksmserver|kded6'; sleep 0.5; }

start first
echo "up=$(until_ 60 answers && echo yes || echo no)"
until_ 30 pgrep -x plasmashell; sleep 3
# 사용자가 연 Qt 프로그램 자리. 데스크탑 안의 것처럼 plasma_session 의 환경(QT_WAYLAND_RECONNECT 등)을 물려준다
mapfile -d '' -t session < "/proc/$(pgrep -x plasmashell | head -1)/environ"
env -i "${session[@]}" QT_QPA_PLATFORM=wayland plasma-emojier > /tmp/app.log 2>&1 & app=$!
# 하나 더: KWin 이 죽을 때 다른 것을 기다리느라 멈춰 있던 프로그램 (F-110). 그리고 데스크탑 터미널에서 뒤로 돌린 일: 환경은 같다.
# 위와 다른 프로그램이어야 한다: plasma-emojier 는 둘째가 첫째에게 D-Bus 로 묻고 기다려, 하나가 멈추면 다른 것도 끝나지 않는다
env -i "${session[@]}" QT_QPA_PLATFORM=wayland kfontview > /tmp/hung.log 2>&1 & hung=$!
env -i "${session[@]}" setsid sleep 600 & job=$!
until_ 20 on_screen $hung; until_ 20 on_screen $app
sleep 3; echo "app_before=$(kill -0 $app 2>/dev/null && echo yes || echo no)"
echo "screen_rule=$(for p in $app $hung $job; do on_screen "$p" && echo -n 'yes ' || echo -n 'no '; done)"
kill -STOP $hung
# 코어 덤프를 받는 커널(CI)에서는 덤프하는 동안 KWin 이 끝나지 않는다. 아래의 1초가 그 기계의 속도에 걸리지 않게 pocketop-kwin 이 끈다
echo "core_limit=$(awk '/^Max core file size/{print $5}' "/proc/$(inner)/limits")"
kill -SEGV "$(inner)"
ended crash_end 10
echo "crash_log=$(grep -c 'KWin 이 끝나' /tmp/first.log)"
sweep
# 프로그램은 KWin 이 죽은 뒤 다시 이으려다 스스로 끝난다: 보통 1초, 느린 기계에서 3초. 한 번만 보면 그 앞일 때가 있다.
# 다시 띄우기 전에 본다: 그때까지 멈춰 있던 프로그램은 새 KWin 에 이어져 산다
closed() { ! kill -0 "$app"; }
echo "app_after=$(until_ 15 closed && echo no || echo yes)"
# 멈춰 있던 것은 스스로 끝나지 않아 앱이 치운다 (멈춘 프로세스에는 KILL 만 듣는다)
echo "hung_left=$(kill -0 $hung 2> /dev/null && echo yes || echo no)"
for p in $(pgrep .); do on_screen "$p" && kill -KILL "$p"; done
hung_gone() { ! kill -0 "$hung"; }
echo "hung_after=$(until_ 5 hung_gone && echo no || echo yes)"
start second
echo "again=$(until_ 60 answers && echo yes || echo no)"
echo "job_after=$(kill -0 $job 2> /dev/null && echo yes || echo no)"; kill $job
# 래퍼가 소켓을 쥐고 있어 KWin 이 멈춰도 연결은 된다: 답으로 가려야 한다
k=$(inner); kill -STOP "$k"; echo "stopped=$(answers && echo yes || echo no)"; kill -CONT "$k"
until_ 30 pgrep -x plasmashell; sleep 3
kill -KILL "$k"; ended kill_end 10; sweep
# 뜨는 도중에 죽음: 래퍼에 맡기면 세션이 끝나지 않고 멈춘다
start third; until_ 20 inner; kill -KILL "$(inner)"; ended early_end 10; sweep
# 로그아웃은 KWin 이 죽은 것이 아니다
start fourth; until_ 60 answers; until_ 30 pgrep -x plasmashell; sleep 5
DBUS_SESSION_BUS_ADDRESS=$(cat "$XDG_RUNTIME_DIR/pocketop-session-bus") qdbus6 org.kde.Shutdown /Shutdown org.kde.Shutdown.logout > /dev/null 2>&1
ended logout_end 30; echo "logout_log=$(grep -c 'KWin 이 끝나' /tmp/fourth.log)"
sweep
# 끄기: 앱은 맨 위에 SIGTERM 을 보내고(GuiService.quit) 남은 것을 치운다
start fifth; until_ 60 answers; until_ 30 pgrep -x plasmashell; sleep 3
kill "$top"; ended quit_end 10; sleep 1; echo "quit_log=$(grep -c 'KWin 이 끝나' /tmp/fifth.log)"; sweep
# GPU 를 바랐는데 얻지 못함 (F-154): 한 번은 데스크탑을 끝내 앱이 다시 띄우게 하고, 이어서 또 그러면 그대로 둔다. 컨테이너에는 GPU 가 없어 늘 얻지 못한다
rm ~/.config/pocketop/desktop-no-gpu
start sixth; ended nogpu_end 40; echo "nogpu_log=$(grep -c 'GPU 를 얻지 못해 데스크탑을 다시 띄움' /tmp/sixth.log)"; sweep
kept() { grep -q '이번에도 GPU 를 얻지 못함' /tmp/seventh.log; }
start seventh; until_ 40 kept; sleep 2
echo "nogpu_again=$(if kept && ! gone && answers; then echo kept; else echo no; fi)"; kill "$top"; until_ 5 gone; sweep
[ -z "${SHOW:-}" ] || tail -n 25 /tmp/first.log /tmp/app.log /tmp/fourth.log /tmp/sixth.log /tmp/seventh.log
