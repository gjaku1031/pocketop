#!/bin/bash
# 컨테이너 안 (tools/rootfs/desktop-ext-test.sh keys 가 부른다, #175): 스타터가 깔자마자 쥐는 전역 단축키가 ⌘⌥D 하나뿐인지,
# 확장 launcher 에서 갈아탄 뒤에도 사람이 고른 키가 같은 자리에 걸려 있는지(#216)를 진짜 KDE 에서 본다. launcher 의 마지막 묶음은 /out/old 에 있다.
# 줄마다 ok 나 FAIL. 시스템 설정에서 직접 건 키와 겹친 키, 빈 키로 굳은 항목이 풀리는지도 본다 (#200)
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
. /pocketop/desktop-lib.sh
APPS=/root/.local/share/applications RC=/root/.config/kglobalshortcutsrc
L=starter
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
setup() { run $L "" $L keys; sleep 3; }
l_remove() { run $L uninstall ./uninstall.sh; rm -rf ~/.local/share/applications/pocketop-dock.desktop; run $L uninstall ./reload.sh; }
wipe() { rm -rf /root/.config/pocketop/ext/* /root/.local/state/pocketop/ext/*; }
# KDE 가 지금 쥔 전역 단축키 모두 (번호). 실행 항목과 kglobalshortcutsrc 에 적힌 우리 키
held() { gdbus call --session --dest org.kde.kglobalaccel --object-path /kglobalaccel --method org.kde.KGlobalAccel.allComponents | grep -o "'[^']*'" | tr -d "'" | while read -r c; do
  gdbus call --session --dest org.kde.kglobalaccel --object-path "$c" --method org.kde.kglobalaccel.Component.allShortcutInfos | grep -oE "\('[^']*', '[^']*', '[^']*', '[^']*', '[^']*', '[^']*', \[[^]]*\]" | sed -E "s/^\('([^']*)', '[^']*', '([^']*)'.*\[([^]]*)\]$/\2 \1 \3/" | grep -E '[0-9]$' | grep -v ' 0$'; done | sort; }
entries() { grep -hs '^X-KDE-Shortcuts=' $APPS/pocketop-launcher-*.desktop | sort | paste -sd' '; }
new_keys() { held > /tmp/now; comm -13 /tmp/before /tmp/now | grep -v '^pocketop-dock.desktop ' | paste -sd' '; }
lost_keys() { comm -23 /tmp/before /tmp/now | paste -sd' '; }
clean() { eq "$1" "//" "$(new_keys)/$(lost_keys)/$(entries)"; }

up; down; up; held > /tmp/before   # KDE 는 두 번째 로그인에서 제 단축키 둘을 더 등록한다
echo "(깔기 전에 쥔 키 $(wc -l < /tmp/before)개)"

# ---------- 새 데스크탑에 깐다 ----------
install_ $L; setup; clean "새로 깔면 ⌘⌥D 말고는 전역 단축키가 늘지 않고 KDE 의 것도 그대로다 (검색창의 키는 앱이 받는다)"
eq "⌘⌥D 는 독의 것" 1 "$(held | grep -c '^pocketop-dock.desktop ')"
down; up; setup; clean "다시 로그인해도"
l_remove; wipe; sleep 2

# ---------- 확장 launcher 에서 갈아탄다 (#216) ----------
# 엔진이 하는 것: launcher 의 설정 폴더를 스타터의 것에 합치고, launcher 의 스크립트는 돌리지 않고 기록만 넘긴 뒤 스타터를 깐다
old install_ launcher; save launcher '{"keys": "Alt+2=org.kde.kate\nAlt+F=files"}'
old run launcher "" env POCKETOP_SETTING=keys POCKETOP_VALUE=$'Alt+2=org.kde.kate\nAlt+F=files' launcher keys; sleep 3; down; up
was=$(held | grep pocketop-launcher | paste -sd' ')
mkdir -p "$(dirname "$(conf $L)")"; cp "$(conf launcher)" "$(conf $L)"; rm -rf /root/.config/pocketop/ext/launcher
install_ $L; setup
eq "갈아탄 뒤에도 같은 항목이 같은 키를 쥔다" "$was" "$(held | grep pocketop-launcher | paste -sd' ')"
eq "항목은 스타터의 명령을 부른다" 2 "$(grep -l '^Exec=/opt/pocketop/bin/starter open' $APPS/pocketop-launcher-key-*.desktop | wc -l)"
down; up; setup
eq "다시 로그인해도" "$was" "$(held | grep pocketop-launcher | paste -sd' ')"
l_remove; sleep 2; eq "지우면 모두 풀린다" "" "$(held | grep pocketop-launcher)"; wipe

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
