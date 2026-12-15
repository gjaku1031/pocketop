#!/bin/bash
# 터미널과 런처 확장이 사람이 고르지 않은 단축키를 쥐지 않는지 (#175): 새로 깔기, 1.1.0 에서 올리기, 사람이 고른 것 지키기, ⌘V 되돌리기. 런처가 다른 단축키가 쥔 키를 걸지 않고 굳은 항목을 옮기는지 (#200).
# KDE 없이 가짜 qdbus6·gdbus·kbuildsycoca6·pocketop-ext 로 파일과 부른 것만 본다. 진짜 KDE 로는 desktop-ext-test.sh keys. 몇 초
# usage: tools/rootfs/ext-keys-test.sh
set -uo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
T=$(mktemp -d "${TMPDIR:-/tmp}/ext-keys-test.XXXXXX")
trap 'rm -rf "$T"' EXIT
fail=0
eq() { if [[ $2 == "$3" ]]; then echo "ok   $1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$2" "$3"; fail=1; fi; }
OLD=$'Alt+1=browser\nAlt+T=terminal\nAlt+F=files\nAlt+,=settings'   # 1.1.0 의 기본값
mkdir "$T/bin"
cat > "$T/bin/fake" <<'F'
#!/bin/bash
# 가짜 KDE 와 앱. ⌘V 는 $FAKE/paste 에 (268435542 나 빈 글), 부른 것은 $FAKE/log 에
echo "${0##*/} $*" >> "$FAKE/log"
case "${0##*/} $*" in
  "pocketop-ext set "*) [ ! -e "$FAKE/app-gone" ] || exit 5
    python3 - "$POCKETOP_EXT_CONFIG/settings.json" "$2" "$3" <<'P'
import json, sys
v = json.load(open(sys.argv[1])); v[sys.argv[2]] = sys.argv[3]; json.dump(v, open(sys.argv[1], "w"))
P
    ;;
  # kglobalaccel: $FAKE/held-<키 번호> 에 그 키를 쥔 항목, $FAKE/stuck-<항목> 이 있으면 그 항목은 등록됐고 키가 0 이다 (빈 키로 굳음)
  gdbus*globalShortcutsByKey*) code=$(grep -o '(\[[0-9]*, 0, 0, 0\],)' <<< "$*" | cut -d, -f1 | tr -dc 0-9)   # 네 칸이 아니면 답하지 않는다 (진짜는 KWin 이 죽는다)
    if [ -s "$FAKE/held-$code" ]; then echo "([('_launch', 'x', '$(cat "$FAKE/held-$code")', 'x', 'default', 'Default Context', [$code], [$code])],)"; else echo "(@a(ssssssaiai) [],)"; fi ;;
  gdbus*allComponents*) printf "([objectpath '/component/kwin'"
    for f in "$FAKE"/stuck-*; do c=${f##*/stuck-}; [ ! -e "$HOME/.local/share/applications/$c" ] || printf ", '/component/%s'" "${c//[-.]/_}"; done; echo "],)" ;;
  gdbus*shortcutKeys*) c=$(grep -o "pocketop-launcher-key-[0-9]*\.desktop" <<< "$*")
    if [ -e "$FAKE/stuck-$c" ]; then echo "([([0, 0, 0, 0],)],)"; else echo "(@a(ai) [],)"; fi ;;
  gdbus*hortcut*) [ ! -e "$FAKE/late" ] || { echo "(@ai [],)"; exit; } ;;&   # plasmashell 이 아직 등록하지 않았다
  gdbus*defaultShortcut*) echo "([268435542],)" ;;
  gdbus*setForeignShortcut*) case $* in *'[]') : > "$FAKE/paste" ;; *) echo 268435542 > "$FAKE/paste" ;; esac ;;
  gdbus*.shortcut*) [ ! -e "$FAKE/kde-gone" ] || exit 1; echo "([$(cat "$FAKE/paste")],)" ;;
  qdbus6*desktops*) echo true ;;
esac
F
chmod +x "$T/bin/fake"
for n in qdbus6 gdbus kbuildsycoca6 pocketop-ext; do ln -s fake "$T/bin/$n"; done

fresh() { rm -rf "${T:?}/home" "$T/fake"; mkdir -p "$T/home" "$T/run" "$T/fake"; echo 268435542 > "$T/fake/paste"; : > "$T/fake/log"; : > "$T/run/deck-session-env"; UP=1; }
conf() { echo "$T/home/.config/pocketop/ext/$1"; }
state() { echo "$T/home/.local/state/pocketop/ext/$1"; }
run() { # run <확장> <때> <명령…>
  local id=$1 action=$2; shift 2
  mkdir -p "$(conf "$id")" "$(state "$id")"
  (cd "$ROOT/extensions/$id" && env FAKE="$T/fake" HOME="$T/home" XDG_RUNTIME_DIR="$T/run" DBUS_SESSION_BUS_ADDRESS=x POCKETOP_EXT_ID="$id" POCKETOP_EXT_DIR="$PWD" \
    POCKETOP_EXT_CONFIG="$(conf "$id")" POCKETOP_EXT_STATE="$(state "$id")" POCKETOP_DESKTOP_UP=$UP POCKETOP_ACTION="$action" PATH="$T/bin:$PATH" "$@" 2>&1)
}
save() { mkdir -p "$(conf "$1")"; printf '%s\n' "$2" > "$(conf "$1")/settings.json"; }
saved() { python3 -c 'import json, sys; print(json.load(open(sys.argv[1]))["keys"])' "$(conf launcher)/settings.json"; }
held() { grep -hs '^X-KDE-Shortcuts=' "$T"/home/.local/share/applications/*.desktop | cut -d= -f2 | sort | paste -sd' '; }
put() { run "$1" "$2" ./install.sh; run "$1" "$2" ./reload.sh; }
old_entry() { mkdir -p "$T/home/.local/share/applications"; printf '[Desktop Entry]\nType=Application\n%sX-KDE-Shortcuts=%s\n' "${3:+X-Pocketop-Key=$3$'\n'}" "$2" > "$T/home/.local/share/applications/$1.desktop"; }
old_entries() { old_entry pocketop-launcher-key-1 Alt+1 Alt+1; old_entry pocketop-launcher-key-3 Alt+F Alt+F; old_entry pocketop-launcher-key-4 'Alt+\,' Alt+,; old_entry pocketop-terminal Alt+T; }
was() { # was <터미널의 key> <런처의 keys>: 1.1.0 이 깔려 있던 홈
  fresh; old_entries; mkdir -p "$(state desktop-terminal)"; : > "$(state desktop-terminal)/paste-key"; : > "$T/fake/paste"
  save desktop-terminal "{\"font-size\": 12, \"key\": \"$1\"}"; save launcher "$(python3 -c 'import json, sys; print(json.dumps({"keys": sys.argv[1]}))' "$2")"; }

# ---------- 새로 깐다 ----------
fresh; put desktop-terminal install; put launcher install; run desktop-terminal "" bin/desktop-terminal setup; run launcher "" bin/launcher keys
eq "새로 깔면 쥐는 단축키가 없고 KDE 의 ⌘V 를 건드리지 않는다" "/268435542/0" "$(held)/$(cat "$T/fake/paste")/$(grep -c setForeignShortcut "$T/fake/log")"
eq "기본값: 런처의 짝은 비었고 ⌘C·⌘V 는 꺼져 있다" "'' False" "$(python3 - "$ROOT" <<'P'
import json, sys
d = {s["id"]: s.get("default") for e in ("launcher", "desktop-terminal") for s in json.load(open("%s/extensions/%s/extension.json" % (sys.argv[1], e)))["settings"]}
print(repr(d["keys"]), d.get("cmd-copy-paste"))
P
)"

# ---------- 1.1.0 에서 올린다 ----------
was alt-t "$OLD"; put desktop-terminal update; put launcher update
eq "손대지 않은 1.1.0: 키를 모두 풀고, ⌘V 를 되돌리고, 설정의 짝도 비운다" "/268435542/" "$(held)/$(cat "$T/fake/paste")/$(saved)"
# 앱이 받지 못해도 (설정 화면에는 남아도) 키는 쥐지 않고, 다음에 다시 비운다
was alt-t "$OLD"; : > "$T/fake/app-gone"; put launcher update; a=$(saved | wc -l)$(held | tr -d ' '); rm "$T/fake/app-gone"; run launcher "" bin/launcher keys
eq "앱에 닿지 못하면 다음에 비운다" "4Alt+T/" "$a/$(saved)"
run launcher "" env POCKETOP_SETTING=keys POCKETOP_VALUE="$OLD" bin/launcher keys; save launcher "$(python3 -c 'import json, sys; print(json.dumps({"keys": sys.argv[1]}))' "$OLD")"; run launcher "" bin/launcher keys
eq "그 뒤에 사람이 똑같은 넷을 적으면 사람의 것이다" "4 Alt+1 Alt+F Alt+T Alt+\\," "$(saved | wc -l) $(held | tr ' ' '\n' | LC_ALL=C sort | grep -v ',' | paste -sd' ') $(held | tr ' ' '\n' | grep ',')"
was f12 $'Alt+F=files\nAlt+2=org.kde.kate'; put desktop-terminal update; put launcher update
save desktop-terminal '{"font-size": 12, "cmd-copy-paste": false}'; run desktop-terminal "" bin/desktop-terminal setup; put desktop-terminal update
eq "사람이 고른 F12 와 짝은 남는다" "Alt+2 Alt+F F12" "$(held)"
was none ""; rm "$T"/home/.local/share/applications/*; put desktop-terminal update; put launcher update; eq "없음을 골랐으면 없다" "" "$(held)"
was alt-t "$OLD"; UP=0; put desktop-terminal update; put launcher update; a=$(held)/$(cat "$T/fake/paste"); UP=1; run desktop-terminal "" bin/desktop-terminal setup
eq "꺼진 채 올리면 ⌘V 는 다음에 데스크탑이 뜰 때 돌아온다" "//268435542" "$a/$(cat "$T/fake/paste")"
was alt-t "$OLD"; : > "$T/fake/kde-gone"; put desktop-terminal update; a=$(cat "$T/fake/paste"); rm "$T/fake/kde-gone"; run desktop-terminal "" bin/desktop-terminal setup
eq "KDE 가 답하지 않았으면 다음에 되돌린다" "/268435542" "$a/$(cat "$T/fake/paste")"
was alt-t "$OLD"; run desktop-terminal update env POCKETOP_ROLLBACK=1 ./reload.sh; run launcher update env POCKETOP_ROLLBACK=1 ./reload.sh
eq "되돌린 뒤의 reload 는 키를 건드리지 않는다" "4/" "$(held | wc -w)/$(cat "$T/fake/paste")"

# ---------- ⌘C·⌘V ----------
fresh; put desktop-terminal install; binds() { grep -o 'super+[cv]=.*' "$(state desktop-terminal)/ghostty.conf" | paste -sd' '; }
toggle() { run desktop-terminal "" env POCKETOP_SETTING=cmd-copy-paste POCKETOP_VALUE="$1" bin/desktop-terminal apply; echo "$(binds)/$(cat "$T/fake/paste")"; }
eq "켜면 터미널이 ⌘C·⌘V 를 쓰고 KDE 의 ⌘V 가 꺼진다" "super+c=copy_to_clipboard super+v=paste_from_clipboard/" "$(toggle true)"
eq "끄면 되돌린다" "super+c=ignore super+v=ignore/268435542" "$(toggle false)"
toggle true > /dev/null; run desktop-terminal uninstall ./uninstall.sh; eq "켠 채 지워도 되돌린다" 268435542 "$(cat "$T/fake/paste")"
# 첫 시작에서 plasmashell 이 ⌘V 를 setup 보다 늦게 등록한다
late() { fresh; : > "$T/fake/late"; put desktop-terminal install; save desktop-terminal '{"cmd-copy-paste": true}'; SECONDS=0; run desktop-terminal "" bin/desktop-terminal setup > /dev/null; took=$SECONDS; sleep 3; was_=$(cat "$T/fake/paste"); }
off_in() { for _ in $(seq "$1"); do [ -s "$T/fake/paste" ] || break; sleep 1; done; cat "$T/fake/paste"; }
late; rm "$T/fake/late"; eq "⌘V 가 늦게 등록돼도 뒤에서 기다렸다 끄고, setup 은 기다리지 않고 끝난다" "268435542//quick" "$was_/$(off_in 10)/$([ "$took" -lt 10 ] && echo quick)"
sleep 2; eq "끈 것을 적어 두어, 지우면 되돌린다" "yes/268435542" "$([ -e "$(state desktop-terminal)/paste-key" ] && echo yes)/$(run desktop-terminal uninstall ./uninstall.sh; cat "$T/fake/paste")"
late; run desktop-terminal uninstall ./uninstall.sh; rm "$T/fake/late"; sleep 5; eq "기다리는 사이에 지우면 끄지 않는다" 268435542 "$(cat "$T/fake/paste")"
late; save desktop-terminal '{"cmd-copy-paste": false}'; rm "$T/fake/late"; sleep 5; eq "기다리는 사이에 설정을 끄면 끄지 않는다" 268435542 "$(cat "$T/fake/paste")"

# ---------- 앱의 옛 손질이 있는 데스크탑: 그 단축키는 그쪽의 것이다 ----------
fresh; old_entry deck-toggle-browser Alt+1; old_entry deck-toggle-terminal Alt+T; put desktop-terminal install; put launcher install
run launcher "" env POCKETOP_SETTING=keys POCKETOP_VALUE=$'Alt+1=browser\nAlt+2=files' bin/launcher keys
eq "옛 손질의 키는 그대로, 더한 키만" "Alt+1 Alt+2 Alt+T" "$(held)"

# ---------- 시스템 설정에서 직접 건 키 (#200): kglobalshortcutsrc 에만 있어 KDE 에 물어야 안다 ----------
ALT_V=134217814
lkey() { grep -lFx "X-Pocketop-Key=$1" "$T"/home/.local/share/applications/pocketop-launcher-key-*.desktop | sed 's/.*key-//; s/\.desktop$//'; }
told() { grep -c "^pocketop-ext notify .*Alt+V" "$T/fake/log"; }
fresh; put launcher install; echo code.desktop > "$T/fake/held-$ALT_V"; save launcher '{"keys": "Alt+V=org.kde.kate\nAlt+2=files"}'
run launcher "" env POCKETOP_SETTING=keys POCKETOP_VALUE=$'Alt+V=org.kde.kate\nAlt+2=files' bin/launcher keys > /dev/null
a="$(held)/$(told)"; run launcher "" bin/launcher keys > /dev/null
eq "다른 것이 쥔 키는 걸지 않고 알린다. 데스크탑이 다시 떠도 같은 말을 다시 하지 않는다" "Alt+2/1/1" "$a/$(told)"
run launcher "" env POCKETOP_SETTING=keys POCKETOP_VALUE=$'Alt+V=org.kde.kate\nAlt+2=files' bin/launcher keys > /dev/null
eq "다시 저장하면 다시 알린다" 2 "$(told)"
rm "$T/fake/held-$ALT_V"; run launcher "" bin/launcher keys > /dev/null
eq "그쪽을 지우면 다음에 걸린다" "Alt+2 Alt+V/1" "$(held)/$(lkey Alt+V)"
echo pocketop-launcher-key-1.desktop > "$T/fake/held-$ALT_V"; run launcher "" env POCKETOP_SETTING=keys POCKETOP_VALUE=$'Alt+V=org.kde.kate\nAlt+2=files' bin/launcher keys > /dev/null
eq "제 항목이 쥔 키는 그대로" "Alt+2 Alt+V/2" "$(held)/$(told)"

# ---------- 빈 키로 굳은 항목 (#200): KDE 가 기억하지 않은 자리로 옮긴다 ----------
rm "$T/fake/held-$ALT_V"; : > "$T/fake/stuck-pocketop-launcher-key-1.desktop"; run launcher "" bin/launcher keys > /dev/null
a="$(held)/$(lkey Alt+V)/$(lkey Alt+2)/$(grep -c '^X-' "$T/home/.local/share/applications/pocketop-launcher-key-1.desktop")"
run launcher "" bin/launcher keys > /dev/null
eq "KDE 가 0 으로 답하는 항목의 키는 빈 자리로 옮기고, 남은 키는 제 파일에. 다음에는 옮기지 않는다" "Alt+2 Alt+V/3/2/0/3" "$a/$(lkey Alt+V)"
fresh; UP=0; mkdir -p "$T/home/.config"
printf '[services][pocketop-launcher-key-1.desktop]\n_k_friendly_name=x\n_launch=\n\n[services][pocketop-launcher-key-2.desktop]\n_launch=Ctrl+Q\n\n[kwin]\n_launch=\n' > "$T/home/.config/kglobalshortcutsrc"
save launcher '{"keys": "Alt+V=org.kde.kate\nAlt+2=files"}'; put launcher install
eq "kglobalshortcutsrc 에 KDE 가 기억한 자리는 새 키에 쓰지 않는다 (데스크탑이 꺼져 있어도)" "3 4" "$(lkey Alt+V) $(lkey Alt+2)"


# ---------- 맥 스타일 스타터의 ⌘⌥D: 옛 손질이 쥐던 데스크탑에 깔았다가 손질이 빠지면 (앱 #199) ----------
dock_entry() { [ -e "$T/home/.local/share/applications/pocketop-dock.desktop" ] && sed -n 's/^X-KDE-Shortcuts=//p' "$T/home/.local/share/applications/pocketop-dock.desktop" || echo none; }
place() { mkdir -p "$(state starter-mac)"; : > "$(state starter-mac)/placed"; : > "$T/fake/log"; run starter-mac "" bin/starter-mac place > /dev/null; }
fresh; mkdir -p "$T/home/.local/share/applications"; printf '[Desktop Entry]\nExec=/usr/local/bin/deck-toggle dock\n' > "$T/home/.local/share/applications/deck-toggle-dock.desktop"
place; a=$(dock_entry); rm "$T/home/.local/share/applications/deck-toggle-dock.desktop"
place; b="$(dock_entry) $(grep -c '^kbuildsycoca6' "$T/fake/log")"
printf 'X-Mine=1\n' >> "$T/home/.local/share/applications/pocketop-dock.desktop"; place
eq "스타터: 옛 손질이 ⌘⌥D 를 쥐면 놓지 않고, 손질이 빠지면 startup 이 놓고 KDE 에 알린다. 있으면 건드리지 않는다" "none/Meta+Alt+D 1/1 0" \
  "$a/$b/$(grep -c X-Mine "$T/home/.local/share/applications/pocketop-dock.desktop") $(grep -c '^kbuildsycoca6' "$T/fake/log")"

[ $fail = 0 ] && echo "모두 통과"
exit $fail
