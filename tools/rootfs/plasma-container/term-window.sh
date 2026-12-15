#!/bin/bash
# 컨테이너 안 (tools/rootfs/desktop-ext-test.sh window 가 부른다): 앱의 옛 손질의 터미널(0.5.0 에서 올린 뒤 #188), 확장의 터미널. 줄마다 ok 나 FAIL.
# 옛 손질은 앱 토글 단축키를 걸던 마지막 판의 파일 /out/tweaks (#199 앞), 0.5.0 의 것은 /out/old, 지금의 게스트 파일은 /guest, 확장은 /ext.
# 옛 손질은 Alt+T 를 KWin 에 키로 넣어, 확장은 toggle 을 불러 본다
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

# ---------- 1. 옛 손질: 바탕 터미널이 있던 앱 0.5.0 에서 올리기 (#188) ----------
KEEPER=/usr/local/lib/deck/deck-desktop-term KWS=/usr/share/kwin/scripts/deck-desktop-term
mkdir -p $APPS ~/.config/deck /usr/local/lib/deck /usr/share/kwin/scripts
guest() { # guest <게스트 파일의 폴더>: 앱이 데스크탑을 켜며 놓는 것과, KWin 이 뜨기 전에 deck-desktop 이 하는 것
  cp "$1/assets/linux/deck-toggle.sh" /usr/local/bin/deck-toggle; chmod +x /usr/local/bin/deck-toggle
  sed -n '/^drop_desktop_term() {$/,/^}$/p' "$1/assets/linux/deck-desktop.sh" > /tmp/drop.sh
  bash -c '. /tmp/drop.sh; ! declare -F drop_desktop_term > /dev/null || drop_desktop_term; . "$1/assets/linux/deck-desktop-tweaks.sh"' sh "$1" > /dev/null 2>> /out/tweaks.log; }
# 세션이 뜰 때 도는 것 (startplasma 는 여기 없다)
autostart() { local f=~/.config/autostart/deck-desktop-term.desktop; [ ! -e $f ] || (cd ~ && exec setsid "$(sed -n 's/^Exec=//p' $f)" >> /out/keeper.log 2>&1 &); }
start() { guest "${1:-/out/tweaks}"; up; autostart; }
stop() { pkill -f lib/deck/deck-desktop-term; down; pkill -x ghostty; until_ 10 gone ghostty; }
above() { kjs "workspace.stackingOrder.filter(w => w.resourceClass === 'a.other').forEach(w => print('OUT', w.keepAbove));"; }
loaded() { qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.isScriptLoaded deck-desktop-term; }
rule() { kwriteconfig6 --file kwinrulesrc --group "$1" --key "$2" "$3"; }
rule mine Description "내 규칙"; rule mine wmclass a.other; rule mine wmclassmatch 1; rule mine above true; rule mine aboverule 2; rule General rules mine; rule General count 1

cp /out/old/rootfs/usr/local/lib/deck/deck-desktop-term $KEEPER; chmod +x $KEEPER; cp -r /out/old/rootfs/usr/share/kwin/scripts/deck-desktop-term $KWS
start /out/old; until_ 20 has_win $DESK; sleep 2; other
eq "0.5.0: 바탕 터미널이 깔려 있고 내 규칙도 듣는다" "3 true true true bare / true true / mine,deck-desktop-term" "$(shape $DESK) / $(above) $(loaded) / $(kreadconfig6 --file kwinrulesrc --group General --key rules)"
alt_t; a=$(wins); s=$(shell_of $DESK); guest /out/tweaks; alt_t 0; until_ 20 has_win $WIN; sleep 2
eq "데스크탑을 켠 채 올라가도 떠 있는 바탕 터미널은 끄지 않고 Alt+T 는 보통 창을 연다" "a.other:down $DESK:up* / alive yes" "$a / $(alive "$s") $(has_win $WIN && echo yes)"
stop

start; sleep 8
eq "올린 뒤: 바탕 터미널이 뜨지 않는다" "" "$(wins)"
eq "올린 뒤: KWin 스크립트와 자동 시작이 없다" "false no no" "$(loaded) $([ -e $KWS ] && echo yes || echo no) $([ -e ~/.config/autostart/deck-desktop-term.desktop ] && echo yes || echo no)"
eq "올린 뒤: 우리 이름이 설정에 남지 않는다" "" "$(grep -rlE 'deck-desktop-term|deck\.desktop-term|바탕 터미널' ~/.config)"
other; eq "올린 뒤: 내 KWin 규칙은 그대로 듣는다" "true mine 1" "$(above) $(kreadconfig6 --file kwinrulesrc --group General --key rules) $(kreadconfig6 --file kwinrulesrc --group General --key count)"
kjs "workspace.stackingOrder.filter(w => w.resourceClass === 'a.other').forEach(w => w.closeWindow());" > /dev/null; until_ 15 no_win a.other; sleep 1
for g in mine General; do for k in Description wmclass wmclassmatch above aboverule rules count; do kwriteconfig6 --file kwinrulesrc --group $g --key $k --delete; done; done
qdbus6 org.kde.KWin /KWin org.kde.KWin.reconfigure > /dev/null; sleep 1; other
alt_t 0; alt_t 0; alt_t 0; until_ 20 has_win $WIN; sleep 4
eq "Alt+T 를 잇달아 눌러도 보통 창 하나가 열린다" "a.other:up $WIN:up*" "$(wins)"
eq "제목 막대, 옮기기, 크기, 독, Alt+Tab. 최대화하지 않고 다른 창 아래로 가지 않는다" "0 false false false title / true true" "$(shape $WIN) / $(kjs "workspace.stackingOrder.filter(w => w.resourceClass === '$WIN').forEach(w => print('OUT', w.moveable, w.resizeable));")"
s=$(shell_of $WIN); ancestry old-window "$s"; eq "DECK_TERM" 1 "$(env_of "$s")"
alt_t; a=$(wins); alt_t; b=$(wins); kjs 'workspace.activeWindow = workspace.stackingOrder.filter(w => w.resourceClass === "a.other")[0];' > /dev/null; sleep 1; c=$(wins); alt_t
eq "앞이면 내리고, 내려가 있으면 올리고, 뒤에 있으면 앞으로" "a.other:up* $WIN:down / a.other:up $WIN:up* / a.other:up* $WIN:up / a.other:up $WIN:up*" "$a / $b / $c / $(wins)"
python3 /deck/press.py 125 49; sleep 3; eq "⌘N: 새 창" "a.other:up $WIN:up $WIN:up*" "$(wins)"
close $WIN; sleep 4; a=$(wins); alt_t 0; until_ 20 has_win $WIN
eq "닫으면 다시 뜨지 않고, 누르면 열린다" "a.other:up* / a.other:up $WIN:up*" "$a / $(wins)"
stop; start; alt_t 0; until_ 20 has_win $WIN; sleep 2
logout_; close $WIN; login; eq "로그아웃할 때 떠 있던 터미널을 KDE 가 다시 열지 않는다. 창은 독의 아이콘에 붙는다" "appId=deck-toggle-terminal.desktop / " "$(grep appId /tmp/state) / $(wins)"
(ghostty --gtk-single-instance=true > /dev/null 2>&1 &); until_ 20 has_win com.mitchellh.ghostty; sleep 2
alt_t; a=$(wins); alt_t; eq "시작 메뉴에서 연 ghostty 도 같은 터미널이다" "com.mitchellh.ghostty:down / com.mitchellh.ghostty:up*" "$a / $(wins)"
stop

# ---------- 2. 옛 손질이 있는 데스크탑에 확장을 깔았다 지우기 ----------
T=desktop-terminal; command_ $T
t_install() { run $T install ./install.sh && run $T install ./reload.sh; }
t_remove() { run $T uninstall ./uninstall.sh
  rm -rf /root/.local/share/kwin/scripts/pocketop-desktop-terminal; rm -f $APPS/pocketop-terminal.desktop
  run $T uninstall ./reload.sh; }
start; other; t_install; run $T "" $T setup; sleep 2
alt_t 0; until_ 20 has_win $WIN; sleep 2; a=$(wins); run $T "" $T toggle; sleep 2; b=$(wins); run $T "" $T toggle; sleep 2
eq "옛 손질: 확장을 깔아도 터미널은 하나이고, 확장의 것을 눌러도 그 창이 내려가고 올라온다" "a.other:up $WIN:up* / a.other:up* $WIN:down / a.other:up $WIN:up*" "$a / $b / $(wins)"
t_remove; sleep 2; alt_t; a=$(wins); alt_t
eq "옛 손질: 확장을 지운 뒤에도 Alt+T 가 듣는다" "a.other:up* $WIN:down / a.other:up $WIN:up*" "$a / $(wins)"
stop

# ---------- 2-1. 옛 손질에 확장을 깐 채 손질이 토글을 걸지 않는 앱으로 올리기 (#199) ----------
start; t_install; run $T "" $T setup; a=$([ -e ~/.local/share/kwin/scripts/pocketop-desktop-terminal ] && echo yes || echo no); stop
start /guest; run $T "" $T setup; sleep 2
eq "올린 뒤: 토글 항목이 없고, 옛 손질 때 깔지 않은 KWin 스크립트를 setup 이 깔고 띄운다" "no / / true" \
  "$a / $(cd $APPS && ls deck-toggle-* 2> /dev/null) / $(qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.isScriptLoaded pocketop-desktop-terminal)"
other; run $T "" $T toggle; until_ 20 has_win $WIN; sleep 3; a=$(wins); run $T "" $T toggle; sleep 2
eq "올린 뒤: 확장의 toggle 로 앞뒤로 간다" "a.other:up $WIN:up* / a.other:up* $WIN:down" "$a / $(wins)"
t_remove; stop
rm -rf /usr/local/bin/deck-toggle /usr/local/lib/deck /usr/share/kwin/scripts/deck-desktop-term $APPS/deck-toggle-*.desktop ~/.config/deck ~/.config/ghostty ~/.config/k* ~/.config/plasma* ~/.config/autostart

# ---------- 3. 확장 ----------
flip() { run $T "" $T toggle; sleep "${1:-2}"; }   # 독과 런처가 부르는 것. 확장은 키를 쥐지 않는다 (#175)
e_start() { up; run $T "" $T setup; sleep 3; }
e_stop() { down; until_ 10 gone ghostty; }
rm -rf ~/.config/pocketop ~/.local/state/pocketop; run $T install ./install.sh; e_start; sleep 4
eq "확장: 저절로 뜨지 않고 바탕화면은 그대로다" " / org.kde.image" "$(wins) / $(wall)"
flip 0; flip 0; until_ 20 has_win $WIN; sleep 4
eq "독을 잇달아 눌러도 보통 창 하나가 열린다" "$WIN:up* / 0 false false false title" "$(wins) / $(shape $WIN)"
other; flip; a=$(wins); flip; b=$(wins); flip
eq "뒤에 있으면 앞으로, 앞이면 내리고, 내려가 있으면 올린다" "a.other:up $WIN:up* / a.other:up* $WIN:down / a.other:up $WIN:up*" "$a / $b / $(wins)"
python3 /deck/press.py 125 49; sleep 3; eq "⌘N: 새 창" "a.other:up $WIN:up $WIN:up*" "$(wins)"
s=$(shell_of $WIN); ancestry ext-window "$s"; eq "DECK_TERM" 1 "$(env_of "$s")"
close $WIN; sleep 3; a=$(wins)
# 런처의 Alt+T 가 여는 것: 다른 확장이 내놓은 명령을 부른다
run launcher "" /opt/pocketop/bin/$T toggle; until_ 20 has_win $WIN; sleep 3; ancestry launcher-window "$(shell_of $WIN)"
eq "닫으면 다시 뜨지 않고, 부르면 열린다" "a.other:up* / a.other:up $WIN:up*" "$a / $(wins)"
e_stop; e_start; sleep 4; eq "데스크탑을 다시 켜도 저절로 뜨지 않는다" "" "$(wins)"
flip 0; until_ 20 has_win $WIN; logout_; close $WIN; login; a=$(wins); close $WIN; login cut_
eq "로그아웃할 때 떠 있던 터미널을 KDE 가 다시 열지 않는다 (deck-desktop 이 빼지 않으면 연다)" "appId=pocketop-terminal.desktop / $WIN:up* / " "$(grep appId /tmp/state) / $a / $(wins)"
flip 0; until_ 20 has_win $WIN; sleep 3; s=$(shell_of $WIN); t_remove; sleep 2
eq "확장을 지워도 떠 있는 보통 창은 끄지 않는다" "$WIN:up* alive" "$(wins) $(alive "$s")"
e_stop

echo "끝까지 돌았음"
