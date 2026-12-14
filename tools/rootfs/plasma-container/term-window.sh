#!/bin/bash
# 컨테이너 안 (tools/rootfs/desktop-ext-test.sh window 가 부른다): 앱의 옛 손질의 터미널(보통 창, 바탕에 깔기 #151), 확장의 터미널, 1.0 에서 올리기(#169). 줄마다 ok 나 FAIL.
# 옛 손질은 /guest 의 진짜 파일, 확장은 /ext, 1.0 은 /old (저장소의 옛 커밋에서). Alt+T 를 KWin 에 키로 넣어 본다
set -u
export HOME=/root XDG_RUNTIME_DIR=/tmp/xdg LANG=C.UTF-8 XDG_CURRENT_DESKTOP=KDE XDG_MENU_PREFIX=plasma-
export WAYLAND_DISPLAY=wayland-5 QT_QPA_PLATFORM=wayland GDK_BACKEND=wayland SHELL=/bin/bash
APPS=/root/.local/share/applications
if [ "${1:-}" != in ]; then
  mkdir -p ~/.config "$XDG_RUNTIME_DIR"; chmod 700 "$XDG_RUNTIME_DIR"
  dbus-run-session -- bash "$0" in
  chmod -R a+rwX /out
  exit
fi
# shellcheck source=tools/rootfs/plasma-container/desktop-lib.sh
. /deck/desktop-lib.sh
DESK=deck.desktop-term WIN=pocketop.ghostty
no_win() { ! has_win "$1"; }
alt_t() { python3 /deck/press.py 56 20; sleep "${1:-2}"; }
is() { [ "$(wins)" = "$1" ]; }
other() { (ghostty --gtk-single-instance=false --class=a.other > /dev/null 2>&1 &); until_ 20 has_win a.other; sleep 2; }
term_pid() { pgrep -x ghostty | while read -r p; do tr '\0' ' ' < "/proc/$p/cmdline" | grep -q -- "--class=$1 " && echo "$p"; done; }
shell_of() { pgrep -P "$(term_pid "$1")" | head -1; }   # 그 터미널의 첫 셸
close() { kjs "workspace.stackingOrder.filter(w => w.resourceClass === '$1').forEach(w => w.closeWindow());" > /dev/null; until_ 15 no_win "$1"; sleep 2; }
alive() { if kill -0 "$1" 2> /dev/null; then echo alive; else echo gone; fi; }
# 앱이 MCP 를 허락할지 보는 것(guest/GuestCaller)을 이 기계 밖에서 돌려 보게, 셸에서 위로 올라간 /proc 을 남긴다
ancestry() { # ancestry <이름> <pid>
  local p=$2 d=/out/proc/$1; mkdir -p "$d"; echo "$p" > "$d/from"
  while [ "$p" -gt 1 ]; do
    mkdir -p "$d/$p"; cat "/proc/$p/environ" > "$d/$p/environ"; cat "/proc/$p/stat" > "$d/$p/stat"; cat "/proc/$p/status" > "$d/$p/status"
    p=$(awk '/^PPid:/ { print $2 }' "/proc/$p/status")
  done; }
shape() { kjs "workspace.stackingOrder.filter(w => w.resourceClass === '$1').forEach(w => print('OUT', w.maximizeMode, w.keepBelow, w.skipTaskbar, w.skipSwitcher, !w.noBorder && w.frameGeometry.height > w.clientGeometry.height ? 'title' : 'bare'));"; }
env_of() { tr '\0' '\n' < "/proc/$1/environ" | grep -c '^DECK_TERM=desktop$'; }

# 로그아웃할 때 KDE 가 떠 있던 프로그램을 적는 것과, 다음에 여는 것. 적는 이름은 작업 표시줄이 그 창을 붙이는 실행 항목이다
libexec=$(dirname /usr/lib/*/libexec/plasma-fallback-session-save) state=~/.local/state/plasmasessionrestorestaterc
logout_() { # 창의 목록을 다 받기 전에 끝나 비어 있을 때가 있다: 적힐 때까지
  for _ in 1 2 3 4 5; do sleep 3; "$libexec/plasma-fallback-session-save" >> /out/session.log 2>&1; grep -q appId $state && break; done; cp $state /tmp/state; }
login() { cp /tmp/state $state; "${@:-true}"; "$libexec/plasma-fallback-session-restore" >> /out/session.log 2>&1; sleep 6; }
cut_() { eval "$(grep '^sed .*plasmasessionrestorestaterc' /guest/assets/linux/deck-desktop.sh)"; }   # deck-desktop 이 세션 앞에 하는 것

# ---------- 1. 옛 손질 ----------
OFF=~/.config/deck/desktop-term-off; mkdir -p ~/.config/deck
cp /guest/assets/linux/deck-toggle.sh /usr/local/bin/deck-toggle; chmod +x /usr/local/bin/deck-toggle
mkdir -p /usr/local/lib/deck; cp /guest/rootfs/usr/local/lib/deck/deck-desktop-term /usr/local/lib/deck/; chmod +x /usr/local/lib/deck/deck-desktop-term
mkdir -p /usr/share/kwin/scripts; cp -r /guest/rootfs/usr/share/kwin/scripts/deck-desktop-term /usr/share/kwin/scripts/
tweaks() { mkdir -p $APPS; bash -c '. /guest/assets/linux/deck-desktop-tweaks.sh' > /dev/null 2>&1; }
# 세션이 뜰 때 도는 것 (startplasma 는 여기 없다)
autostart() { (cd ~ && exec setsid "$(sed -n 's/^Exec=//p' ~/.config/autostart/deck-desktop-term.desktop)" >> /out/keeper.log 2>&1 &); }
start() { tweaks; up; autostart; }
stop() { pkill -f lib/deck/deck-desktop-term; down; until_ 10 gone ghostty; rm -f $OFF; }

start; until_ 20 has_win $DESK; sleep 2
eq "옛 손질, 바탕에 깔기: 창의 모양은 전과 같다" "3 true true true bare" "$(shape $DESK)"
other; alt_t; a=$(wins); alt_t
eq "Alt+T: 다른 창을 내리고, 한 번 더면 되돌린다" "a.other:down $DESK:up* / a.other:up* $DESK:up" "$a / $(wins)"
s=$(shell_of $DESK); ancestry old-desk "$s"
: > $OFF; sleep 1; alt_t; a=$(wins); alt_t
eq "떠 있는 채 보통 창으로 바꿔도 셸은 살아 있고, 닫을 때까지 전처럼 움직인다" "a.other:down $DESK:up* / a.other:up* $DESK:up / alive" "$a / $(wins) / $(alive "$s")"
kill "$(term_pid $DESK)"; until_ 10 no_win $DESK; sleep 4
eq "닫으면 다시 뜨지 않는다" "a.other:up*" "$(wins)"
alt_t 0; alt_t 0; alt_t 0; until_ 20 has_win $WIN; sleep 4
eq "Alt+T 를 잇달아 눌러도 보통 창 하나가 열린다" "a.other:up $WIN:up*" "$(wins)"
eq "제목 막대, 옮기기, 크기, 독, Alt+Tab. 최대화하지 않고 다른 창 아래로 가지 않는다" "0 false false false title / true true" "$(shape $WIN) / $(kjs "workspace.stackingOrder.filter(w => w.resourceClass === '$WIN').forEach(w => print('OUT', w.moveable, w.resizeable));")"
s=$(shell_of $WIN); ancestry old-window "$s"; eq "DECK_TERM" 1 "$(env_of "$s")"
alt_t; a=$(wins); alt_t; b=$(wins); kjs 'workspace.activeWindow = workspace.stackingOrder.filter(w => w.resourceClass === "a.other")[0];' > /dev/null; sleep 1; c=$(wins); alt_t
eq "앞이면 내리고, 내려가 있으면 올리고, 뒤에 있으면 앞으로" "a.other:up* $WIN:down / a.other:up $WIN:up* / a.other:up* $WIN:up / a.other:up $WIN:up*" "$a / $b / $c / $(wins)"
python3 /deck/press.py 125 49; sleep 3; eq "⌘N: 새 창" "a.other:up $WIN:up $WIN:up*" "$(wins)"
rm -f $OFF; alt_t; alt_t; eq "바탕에 깔기로 되돌려도 떠 있는 창은 그대로 움직인다" "a.other:up $WIN:up $WIN:up* / alive" "$(wins) / $(alive "$s")"
close $WIN; alt_t 0; until_ 20 has_win $DESK; sleep 2; eq "닫은 뒤의 Alt+T 는 바탕 터미널을 띄운다" "3 true true true bare" "$(shape $DESK)"
stop

: > $OFF; start; sleep 8
eq "보통 창: 데스크탑을 켜도 저절로 뜨지 않는다" "" "$(wins)"
alt_t 0; until_ 20 has_win $WIN; sleep 2; close $WIN; sleep 4; a=$(wins); alt_t 0; until_ 20 has_win $WIN
eq "닫으면 다시 뜨지 않고, 누르면 열린다" "/$WIN:up*" "$a/$(wins)"
logout_; close $WIN; login; eq "로그아웃할 때 떠 있던 터미널을 KDE 가 다시 열지 않는다. 창은 독의 아이콘에 붙는다" "appId=deck-toggle-terminal.desktop / " "$(grep appId /tmp/state) / $(wins)"
alt_t 0; until_ 20 has_win $WIN; sleep 2
close $WIN; (ghostty --gtk-single-instance=true > /dev/null 2>&1 &); until_ 20 has_win com.mitchellh.ghostty; sleep 2
alt_t; a=$(wins); alt_t; eq "시작 메뉴에서 연 ghostty 도 같은 터미널이다" "com.mitchellh.ghostty:down / com.mitchellh.ghostty:up*" "$a / $(wins)"
pkill -x ghostty; stop

# ---------- 2. 옛 손질이 있는 데스크탑에 확장을 깔았다 지우기 ----------
T=desktop-terminal; command_ $T
t_install() { run $T install ./install.sh && run $T install ./reload.sh; }
t_remove() { run $T uninstall ./uninstall.sh
  rm -rf /root/.local/share/kwin/scripts/pocketop-desktop-terminal; rm -f $APPS/pocketop-terminal.desktop
  run $T uninstall ./reload.sh; }
start; until_ 20 has_win $DESK; other
t_install; run $T "" $T setup; sleep 2; alt_t; a=$(wins); alt_t; t_remove; sleep 2; alt_t; b=$(wins); alt_t
eq "옛 손질: 확장을 깔아도, 지운 뒤에도 Alt+T 가 듣는다" "a.other:down $DESK:up* / a.other:down $DESK:up* / a.other:up* $DESK:up" "$a / $b / $(wins)"
stop
rm -rf /usr/local/bin/deck-toggle /usr/local/lib/deck /usr/share/kwin/scripts/deck-desktop-term $APPS/deck-toggle-*.desktop ~/.config/deck ~/.config/ghostty ~/.config/k* ~/.config/plasma* ~/.config/autostart

# ---------- 3. 확장 ----------
e_start() { up; run $T "" $T setup; sleep 3; }
e_stop() { down; until_ 10 gone ghostty; }
rm -rf ~/.config/pocketop ~/.local/state/pocketop; run $T install ./install.sh; e_start; sleep 4
eq "확장: 저절로 뜨지 않고 바탕화면은 그대로다" " / org.kde.image" "$(wins) / $(wall)"
alt_t 0; alt_t 0; until_ 20 has_win $WIN; sleep 4
eq "Alt+T 를 잇달아 눌러도 보통 창 하나가 열린다" "$WIN:up* / 0 false false false title" "$(wins) / $(shape $WIN)"
other; alt_t; a=$(wins); alt_t; b=$(wins); alt_t
eq "뒤에 있으면 앞으로, 앞이면 내리고, 내려가 있으면 올린다" "a.other:up $WIN:up* / a.other:up* $WIN:down / a.other:up $WIN:up*" "$a / $b / $(wins)"
python3 /deck/press.py 125 49; sleep 3; eq "⌘N: 새 창" "a.other:up $WIN:up $WIN:up*" "$(wins)"
s=$(shell_of $WIN); ancestry ext-window "$s"; eq "DECK_TERM" 1 "$(env_of "$s")"
close $WIN; sleep 3; a=$(wins)
# 런처의 Alt+T 가 여는 것: 다른 확장이 내놓은 명령을 부른다
run launcher "" /opt/pocketop/bin/$T toggle; until_ 20 has_win $WIN; sleep 3; ancestry launcher-window "$(shell_of $WIN)"
eq "닫으면 다시 뜨지 않고, 부르면 열린다" "a.other:up* / a.other:up $WIN:up*" "$a / $(wins)"
e_stop; e_start; sleep 4; eq "데스크탑을 다시 켜도 저절로 뜨지 않는다" "" "$(wins)"
alt_t 0; until_ 20 has_win $WIN; logout_; close $WIN; login; a=$(wins); close $WIN; login cut_
eq "로그아웃할 때 떠 있던 터미널을 KDE 가 다시 열지 않는다 (deck-desktop 이 빼지 않으면 연다)" "appId=pocketop-terminal.desktop / $WIN:up* / " "$(grep appId /tmp/state) / $a / $(wins)"
alt_t 0; until_ 20 has_win $WIN; sleep 3; s=$(shell_of $WIN); t_remove; sleep 2
eq "확장을 지워도 떠 있는 보통 창은 끄지 않는다" "$WIN:up* alive" "$(wins) $(alive "$s")"
e_stop

# ---------- 4. 1.0 이 바탕에 깔아 둔 채로 올리기 ----------
rm -rf ~/.config/pocketop ~/.local/state/pocketop
old() { # old <때> <명령…>: run 과 같은 환경에서 1.0 의 것을
  local action=$1; shift; mkdir -p ~/.config/pocketop/ext/$T ~/.local/state/pocketop/ext/$T
  (cd /old/$T && env POCKETOP_EXT_ID=$T POCKETOP_EXT_DIR=/old/$T POCKETOP_EXT_CONFIG="$HOME/.config/pocketop/ext/$T" \
    POCKETOP_EXT_STATE="$HOME/.local/state/pocketop/ext/$T" POCKETOP_DESKTOP_UP=$UP POCKETOP_ACTION="$action" PATH="/old/$T/bin:$PATH" "$@"); }
marked() { grep -lzxF "POCKETOP_RUN=service:$T/window" /proc/[0-9]*/environ 2> /dev/null | wc -l; }
old_up() { mkdir -p ~/.config/pocketop/ext/$T; echo "{\"mode\": \"$1\"}" > ~/.config/pocketop/ext/$T/settings.json
  old install ./install.sh; up; (POCKETOP_RUN=service:$T/window old "" $T run >> /out/service.log 2>&1 &); old "" $T setup; }
update() { run $T update ./install.sh; run $T update ./reload.sh; sleep 3; }
old_up desktop; until_ 20 has_win $DESK; sleep 3
eq "1.0: 바탕에 깔려 있다" "3 true true true bare / org.kde.color #282c34" "$(shape $DESK) / $(wall)"
other; s=$(shell_of $DESK); update
eq "올려도 창과 셸은 그대로. 보통 창으로 풀리고 바탕화면은 돌아온다" "0 false false false alive / org.kde.image" "$(shape $DESK | cut -d' ' -f1-4) $(alive "$s") / $(wall)"
kjs 'workspace.activeWindow = workspace.stackingOrder.filter(w => w.resourceClass === "a.other")[0];' > /dev/null; sleep 1
alt_t; a=$(wins); alt_t; b=$(wins); alt_t
eq "Alt+T 로 앞으로, 내리기, 올리기" "a.other:up $DESK:up* / a.other:up* $DESK:down / a.other:up $DESK:up* / alive" "$a / $b / $(wins) / $(alive "$s")"
kill "$(term_pid $DESK)"; until_ 10 no_win $DESK; sleep 5
eq "닫으면 다시 뜨지 않고, 1.0 의 서비스도 남지 않는다" "a.other:up* 0" "$(wins) $(marked)"
alt_t 0; until_ 20 has_win $WIN; sleep 3; eq "그 뒤의 Alt+T 는 보통 창" "0 false false false title" "$(shape $WIN)"
t_remove; pkill -x ghostty; e_stop
old_up window; sleep 3; a=$(marked); update
eq "1.0 을 보통 창으로 쓰던 때: 기다리기만 하던 서비스를 끝낸다" "yes 0" "$([ "$a" -gt 0 ] && echo yes) $(marked)"
t_remove; e_stop

echo "끝까지 돌았음"
