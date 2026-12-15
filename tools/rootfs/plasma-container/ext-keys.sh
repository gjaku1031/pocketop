#!/bin/bash
# 컨테이너 안 (tools/rootfs/desktop-ext-test.sh keys 가 부른다, #175): 터미널과 런처가 깔자마자 쥐는 전역 단축키가 없는지, 1.1.0 에서 올린 뒤에도
# 찌꺼기가 없고 사람이 고른 것은 남는지를 진짜 KDE 에서 본다. 1.1.0 의 묶음은 /out/old 에 있다. 줄마다 ok 나 FAIL 시스템 설정에서 직접 건 키와 겹친 런처의 키, 빈 키로 굳은 런처 항목이 풀리는지도 본다 (#200)
set -u
export HOME=/root XDG_RUNTIME_DIR=/tmp/xdg LANG=C.UTF-8 XDG_CURRENT_DESKTOP=KDE XDG_MENU_PREFIX=plasma-
export WAYLAND_DISPLAY=wayland-5 QT_QPA_PLATFORM=wayland GDK_BACKEND=wayland
if [ "${1:-}" != in ]; then
  mkdir -p ~/.config "$XDG_RUNTIME_DIR"; chmod 700 "$XDG_RUNTIME_DIR"
  dbus-run-session -- bash "$0" in
  chmod -R a+rwX /out
  exit
fi
# shellcheck source=tools/rootfs/plasma-container/desktop-lib.sh
. /deck/desktop-lib.sh
APPS=/root/.local/share/applications RC=/root/.config/kglobalshortcutsrc
T=desktop-terminal L=launcher
OLD=$'Alt+1=browser\nAlt+T=terminal\nAlt+F=files\nAlt+,=settings'
conf() { echo "/root/.config/pocketop/ext/$1/settings.json"; }
save() { mkdir -p "$(dirname "$(conf "$1")")"; python3 -c 'import json, sys; json.dump(json.loads(sys.argv[2]), open(sys.argv[1], "w"))' "$(conf "$1")" "$2"; }
# 앱 대신: 설정값을 적는다 (pocketop-ext set). 알림은 /tmp/notified 에
cat > /usr/local/bin/pocketop-ext <<'P'
#!/usr/bin/python3
import json, os, sys
f = os.environ["POCKETOP_EXT_CONFIG"] + "/settings.json"
if sys.argv[1] == "notify":
    open("/tmp/notified", "a").write(sys.argv[-1] + "\n"); sys.exit()
v = json.load(open(f)); assert sys.argv[1] == "set"; v[sys.argv[2]] = sys.argv[3]; json.dump(v, open(f, "w"))
P
chmod +x /usr/local/bin/pocketop-ext
old() { EXT=/out/old "$@"; }
install_() { run "$1" install ./install.sh && run "$1" install ./reload.sh; }
update_() { POCKETOP_PREV_VERSION=1.1.0 run "$1" update ./install.sh && run "$1" update ./reload.sh; }
setup() { run $T "" $T setup; run $L "" $L keys; sleep 3; }
t_remove() { run $T uninstall ./uninstall.sh; rm -rf /root/.local/share/kwin/scripts/pocketop-desktop-terminal; rm -f $APPS/pocketop-terminal.desktop; run $T uninstall ./reload.sh; }
l_remove() { run $L uninstall ./uninstall.sh; run $L uninstall ./reload.sh; }
wipe() { rm -rf /root/.config/pocketop/ext/$T /root/.config/pocketop/ext/$L /root/.local/state/pocketop/ext/$T /root/.local/state/pocketop/ext/$L; }
# KDE 가 지금 쥔 전역 단축키 모두 (번호). 실행 항목과 kglobalshortcutsrc 에 적힌 우리 키
held() { gdbus call --session --dest org.kde.kglobalaccel --object-path /kglobalaccel --method org.kde.KGlobalAccel.allComponents | grep -o "'[^']*'" | tr -d "'" | while read -r c; do
  gdbus call --session --dest org.kde.kglobalaccel --object-path "$c" --method org.kde.kglobalaccel.Component.allShortcutInfos | grep -oE "\('[^']*', '[^']*', '[^']*', '[^']*', '[^']*', '[^']*', \[[^]]*\]" | sed -E "s/^\('([^']*)', '[^']*', '([^']*)'.*\[([^]]*)\]$/\2 \1 \3/" | grep -E '[0-9]$' | grep -v ' 0$'; done | sort; }
entries() { grep -hs '^X-KDE-Shortcuts=' $APPS/pocketop-*.desktop | sort | paste -sd' '; }
rc() { grep -i 'pocketop-' $RC 2> /dev/null | sort | paste -sd' '; }
keys_setting() { python3 -c 'import json, sys; print(repr(json.load(open(sys.argv[1])).get("keys")))' "$(conf $L)"; }
new_keys() { held > /tmp/now; comm -13 /tmp/before /tmp/now | paste -sd' '; }
lost_keys() { comm -23 /tmp/before /tmp/now | paste -sd' '; }
look() { echo "($1) 새 키 [$(new_keys)] 없어진 키 [$(lost_keys)] 항목 [$(entries)] kglobalshortcutsrc $(wc -l < $RC)줄 [$(rc)]"; }
clean() { eq "$1" "///" "$(new_keys)/$(lost_keys)/$(entries)/$(rc)"; }

up; down; up; held > /tmp/before   # KDE 는 두 번째 로그인에서 제 단축키 둘을 더 등록한다
echo "(깔기 전에 쥔 키 $(wc -l < /tmp/before)개)"

# ---------- 새 데스크탑에 깐다 ----------
install_ $T; install_ $L; setup; clean "새로 깔면 전역 단축키가 하나도 늘지 않고 KDE 의 것도 그대로다 (검색창의 키는 앱이 받는다)"
down; up; setup; clean "다시 로그인해도"
t_remove; l_remove; wipe; sleep 2

# ---------- 1.1.0 을 깔고 손대지 않은 데스크탑 ----------
was() { # was <터미널의 값> <런처의 짝>: 1.1.0 을 깔고 쓰던 것으로
  old install_ $T; old install_ $L
  save $T "{\"font-size\": 12, \"color\": \"dark\", \"command\": \"\", \"key\": \"$1\"}"
  save $L "$(python3 -c 'import json, sys; print(json.dumps({"keys": sys.argv[1]}))' "$2")"
  [ "$1" = alt-t ] || old run $T "" env POCKETOP_SETTING=key POCKETOP_VALUE="$1" $T apply
  [ "$2" = "$OLD" ] || old run $L "" env POCKETOP_SETTING=keys POCKETOP_VALUE="$2" $L keys
  old setup; }
was alt-t "$OLD"; look "1.1.0"
eq "1.1.0 은 ⌘V 를 끈다" none "$(paste_key)"
update_ $T; update_ $L; sleep 4; clean "켜진 채 올리면 1.1.0 의 단축키가 모두 풀리고 ⌘V 가 돌아온다"
eq "설정 화면의 짝도 빈다" "''" "$(keys_setting)"
down; up; setup; clean "올린 뒤 다시 로그인해도"
t_remove; l_remove; sleep 2; clean "지운 뒤에도"; wipe

was alt-t "$OLD"; down
UP=0; update_ $T; update_ $L; UP=1; up; look "꺼진 채 올리고 켠 직후"; setup; sleep 3; clean "꺼진 채 올려도, 켜면"
down; up; setup; clean "그 뒤 다시 로그인해도"
t_remove; l_remove; wipe; sleep 2

# ---------- 1.1.0 에서 사람이 고른 것 ----------
was f12 $'Alt+2=org.kde.kate\nAlt+F=files'; look "1.1.0 에서 고름"
update_ $T; update_ $L; sleep 4
mine="Alt+2 Alt+F F12"
eq "사람이 고른 단축키는 올려도 남는다" "$mine" "$(entries | sed 's/X-KDE-Shortcuts=//g')"
eq "런처의 짝도 그대로" "'Alt+2=org.kde.kate\\nAlt+F=files'" "$(keys_setting)"
save $T '{"font-size": 12, "color": "dark", "command": "", "cmd-copy-paste": false}'   # 올린 뒤 앱이 적는 것: 없어진 항목의 값은 버려진다
down; up; setup; a=$(entries | sed 's/X-KDE-Shortcuts=//g')
eq "다시 로그인해도, KDE 가 쥐고 있다" "$mine 3 Meta+V" "$a $(new_keys | grep -o 'pocketop-[a-z0-9-]*.desktop' | wc -l) $(paste_key)"
t_remove; l_remove; wipe; sleep 2; clean "지우면 모두 풀린다"

# ---------- ⌘C·⌘V 설정 ----------
install_ $T; setup
run $T "" env POCKETOP_SETTING=cmd-copy-paste POCKETOP_VALUE=true $T apply; sleep 2; a=$(paste_key)
run $T "" env POCKETOP_SETTING=cmd-copy-paste POCKETOP_VALUE=false $T apply; sleep 2
eq "⌘C·⌘V 를 켜면 KDE 의 ⌘V 가 풀리고 끄면 돌아온다" "none Meta+V" "$a $(paste_key)"
save $T '{"cmd-copy-paste": true}'; down; up; setup; a=$(paste_key); t_remove; sleep 2
eq "꺼져 있을 때 켠 것은 다음에 뜰 때, 지우면 돌아온다" "none Meta+V" "$a $(paste_key)"
clean "끝"

# ---------- 시스템 설정에서 직접 건 키와 겹침, 빈 키로 굳은 항목 (#200) ----------
ALT_V=134217814
l_file() { grep -lFx "X-Pocketop-Key=$1" $APPS/pocketop-launcher-key-*.desktop; }
l_key() { local f; f=$(l_file "$1"); [ -n "$f" ] && key "${f##*/}"; }
l_placed() { grep -qs '^X-KDE-Shortcuts=' "$(l_file "$1")" && echo placed || echo none; }
forget() { # forget <항목.desktop>: 데스크탑이 꺼진 동안 kglobalshortcutsrc 에서 그 묶음을 지운다
  awk -v g="[services][$1]" '/^\[/ { skip = ($0 == g) } !skip' $RC > $RC.new && mv $RC.new $RC; }
down; printf '\n[services][org.kde.kate.desktop]\n_launch=Alt+V\n' >> $RC; up   # 시스템 설정에서 Kate 에 건 Alt+V: 실행 항목에는 없다
install_ $L; save $L '{"keys": "Alt+V=org.kde.kate"}'; rm -f /tmp/notified
run $L "" env POCKETOP_SETTING=keys POCKETOP_VALUE=Alt+V=org.kde.kate $L keys; sleep 3
eq "시스템 설정에서 건 키는 런처가 걸지 않고 알린다" "$ALT_V/none/1" "$(key org.kde.kate.desktop)/$(l_placed Alt+V)/$(grep -c 'Alt+V' /tmp/notified)"
down; forget org.kde.kate.desktop; up; run $L "" $L keys; sleep 3
eq "시스템 설정에서 지우면 데스크탑을 다시 켤 때 걸린다" "$ALT_V/placed" "$(l_key Alt+V)/$(l_placed Alt+V)"
# 앱 0.5.2 까지의 런처가 겹친 키를 걸어 KDE 가 빈 키로 기억한 것 (손질이 없는 홈)
was_at=$(l_file Alt+V); was_at=${was_at##*/}
down; forget "$was_at"; printf '\n[services][%s]\n_launch=\n' "$was_at" >> $RC; up
eq "빈 키로 굳은 항목: KDE 가 그 항목의 키를 0 으로 답한다" 0 "$(key "$was_at")"
run $L "" $L keys; sleep 3; now_at=$(l_file Alt+V); now_at=${now_at##*/}
eq "런처가 기억이 없는 자리로 옮겨 Alt+V 가 걸린다" "$ALT_V/moved" "$(l_key Alt+V)/$([ "$now_at" != "$was_at" ] && echo moved)"
down; up; run $L "" $L keys; sleep 3
eq "다시 로그인해도 그 자리에서 걸려 있다" "$ALT_V/$now_at" "$(l_key Alt+V)/$(f=$(l_file Alt+V); echo "${f##*/}")"
l_remove; wipe

echo "끝까지 돌았음"
pkill -x plasmashell; pkill -x kwin_wayland
