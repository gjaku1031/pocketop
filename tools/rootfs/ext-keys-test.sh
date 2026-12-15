#!/bin/bash
# 스타터의 앱 단축키가 사람이 고르지 않은 단축키를 쥐지 않는지 (#175): 새로 깔기, 사람이 고른 것 지키기, 확장 launcher 에서 갈아탄 홈 (#216).
# 다른 단축키가 쥔 키를 걸지 않고 굳은 항목을 옮기는지 (#200). ⌘⌥D (맥 스타일 배치의 독).
# KDE 없이 가짜 qdbus6·gdbus·kbuildsycoca6·pocketop-ext 로 파일과 부른 것만 본다. 진짜 KDE 로는 desktop-ext-test.sh keys. 몇 초
# usage: tools/rootfs/ext-keys-test.sh
set -uo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
T=$(mktemp -d "${TMPDIR:-/tmp}/ext-keys-test.XXXXXX")
trap 'rm -rf "$T"' EXIT
fail=0
eq() { if [[ $2 == "$3" ]]; then echo "ok   $1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$2" "$3"; fail=1; fi; }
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

fresh() { rm -rf "${T:?}/home" "$T/fake"; mkdir -p "$T/home" "$T/run" "$T/fake"; echo 268435542 > "$T/fake/paste"; : > "$T/fake/log"; : > "$T/run/pocketop-session-env"; UP=1; }
conf() { echo "$T/home/.config/pocketop/ext/$1"; }
state() { echo "$T/home/.local/state/pocketop/ext/$1"; }
run() { # run <확장> <때> <명령…>
  local id=$1 action=$2; shift 2
  mkdir -p "$(conf "$id")" "$(state "$id")"
  (cd "$ROOT/extensions/$id" && env FAKE="$T/fake" HOME="$T/home" XDG_RUNTIME_DIR="$T/run" DBUS_SESSION_BUS_ADDRESS=x POCKETOP_EXT_ID="$id" POCKETOP_EXT_DIR="$PWD" \
    POCKETOP_EXT_CONFIG="$(conf "$id")" POCKETOP_EXT_STATE="$(state "$id")" POCKETOP_DESKTOP_UP=$UP POCKETOP_ACTION="$action" PATH="$T/bin:$PATH" "$@" 2>&1)
}
save() { mkdir -p "$(conf "$1")"; printf '%s\n' "$2" > "$(conf "$1")/settings.json"; }
held() { grep -hs '^X-KDE-Shortcuts=' "$T"/home/.local/share/applications/*.desktop | cut -d= -f2 | sort | paste -sd' '; }
# install.sh 는 /usr/local 에도 쓴다: 여기서는 그 가운데 홈에 쓰는 실행 항목만 (install.sh 의 마지막 줄)
put() { run "$1" "$2" bin/starter entries; run "$1" "$2" ./reload.sh; }
old_entry() { mkdir -p "$T/home/.local/share/applications"; printf '[Desktop Entry]\nType=Application\n%sX-KDE-Shortcuts=%s\n' "${3:+X-Pocketop-Key=$3$'\n'}" "$2" > "$T/home/.local/share/applications/$1.desktop"; }
# ---------- 새로 깐다 ----------
fresh; put starter install; run starter "" bin/starter keys
eq "새로 깔면 쥐는 단축키가 없다" "" "$(held)"
eq "기본값: 짝은 비었다" "''" "$(python3 - "$ROOT" <<'P'
import json, sys
d = {s["id"]: s.get("default") for s in json.load(open("%s/extensions/starter/extension.json" % sys.argv[1]))["settings"]}
print(repr(d["keys"]))
P
)"
save starter '{"keys": "Alt+2=org.kde.kate\nAlt+F=files"}'; run starter "" bin/starter keys > /dev/null
eq "사람이 고른 짝을 건다. 실행 항목은 스타터의 명령을 부른다" "Alt+2 Alt+F/2" "$(held)/$(grep -l '^Exec=/opt/pocketop/bin/starter open ' "$T"/home/.local/share/applications/pocketop-launcher-key-*.desktop | wc -l)"

lkey() { grep -lFx "X-Pocketop-Key=$1" "$T"/home/.local/share/applications/pocketop-launcher-key-*.desktop | sed 's/.*key-//; s/\.desktop$//'; }
# ---------- 확장 launcher 에서 갈아탄 홈 (#216): 엔진이 설정 폴더를 합쳐 주고, 실행 항목은 같은 이름 그대로다 ----------
fresh; old_entry pocketop-launcher-key-1 Alt+2 Alt+2; old_entry pocketop-launcher-key-2 Alt+F Alt+F
sed -i 's#$#\nExec=/opt/pocketop/bin/launcher open x#' "$T"/home/.local/share/applications/pocketop-launcher-key-*.desktop
save starter '{"keys": "Alt+2=org.kde.kate\nAlt+F=files"}'; put starter install
eq "같은 키는 같은 파일에 남고 (KDE 가 기억한 이름), 명령만 스타터의 것이 된다. 설정을 고쳐 쓰지 않는다" "1 2/0/0" "$(lkey Alt+2) $(lkey Alt+F)/$(grep -l 'bin/launcher' "$T"/home/.local/share/applications/*.desktop | wc -l)/$(sed -n '/keys/p' "$T/fake/log" | grep -c 'pocketop-ext set')"

# ---------- 앱의 옛 손질이 있는 데스크탑: 그 단축키는 그쪽의 것이다 ----------
fresh; old_entry pocketop-toggle-browser Alt+1; old_entry pocketop-toggle-dock Meta+Alt+D; put starter install
run starter "" env POCKETOP_SETTING=keys POCKETOP_VALUE=$'Alt+1=browser\nAlt+2=files' bin/starter keys
eq "옛 손질의 키는 그대로, 더한 키만" "Alt+1 Alt+2 Meta+Alt+D" "$(held)"

# ---------- 시스템 설정에서 직접 건 키 (#200): kglobalshortcutsrc 에만 있어 KDE 에 물어야 안다 ----------
ALT_V=134217814
lkey() { grep -lFx "X-Pocketop-Key=$1" "$T"/home/.local/share/applications/pocketop-launcher-key-*.desktop | sed 's/.*key-//; s/\.desktop$//'; }
told() { grep -c "^pocketop-ext notify .*Alt+V" "$T/fake/log"; }
fresh; put starter install; echo code.desktop > "$T/fake/held-$ALT_V"; save starter '{"keys": "Alt+V=org.kde.kate\nAlt+2=files"}'
run starter "" env POCKETOP_SETTING=keys POCKETOP_VALUE=$'Alt+V=org.kde.kate\nAlt+2=files' bin/starter keys > /dev/null
a="$(held)/$(told)"; run starter "" bin/starter keys > /dev/null
eq "다른 것이 쥔 키는 걸지 않고 알린다. 데스크탑이 다시 떠도 같은 말을 다시 하지 않는다" "Alt+2/1/1" "$a/$(told)"
run starter "" env POCKETOP_SETTING=keys POCKETOP_VALUE=$'Alt+V=org.kde.kate\nAlt+2=files' bin/starter keys > /dev/null
eq "다시 저장하면 다시 알린다" 2 "$(told)"
rm "$T/fake/held-$ALT_V"; run starter "" bin/starter keys > /dev/null
eq "그쪽을 지우면 다음에 걸린다" "Alt+2 Alt+V/1" "$(held)/$(lkey Alt+V)"
echo pocketop-launcher-key-1.desktop > "$T/fake/held-$ALT_V"; run starter "" env POCKETOP_SETTING=keys POCKETOP_VALUE=$'Alt+V=org.kde.kate\nAlt+2=files' bin/starter keys > /dev/null
eq "제 항목이 쥔 키는 그대로" "Alt+2 Alt+V/2" "$(held)/$(told)"

# ---------- 빈 키로 굳은 항목 (#200): KDE 가 기억하지 않은 자리로 옮긴다 ----------
rm "$T/fake/held-$ALT_V"; : > "$T/fake/stuck-pocketop-launcher-key-1.desktop"; run starter "" bin/starter keys > /dev/null
a="$(held)/$(lkey Alt+V)/$(lkey Alt+2)/$(grep -c '^X-' "$T/home/.local/share/applications/pocketop-launcher-key-1.desktop")"
run starter "" bin/starter keys > /dev/null
eq "KDE 가 0 으로 답하는 항목의 키는 빈 자리로 옮기고, 남은 키는 제 파일에. 다음에는 옮기지 않는다" "Alt+2 Alt+V/3/2/0/3" "$a/$(lkey Alt+V)"
fresh; UP=0; mkdir -p "$T/home/.config"
printf '[services][pocketop-launcher-key-1.desktop]\n_k_friendly_name=x\n_launch=\n\n[services][pocketop-launcher-key-2.desktop]\n_launch=Ctrl+Q\n\n[kwin]\n_launch=\n' > "$T/home/.config/kglobalshortcutsrc"
save starter '{"keys": "Alt+V=org.kde.kate\nAlt+2=files"}'; put starter install
eq "kglobalshortcutsrc 에 KDE 가 기억한 자리는 새 키에 쓰지 않는다 (데스크탑이 꺼져 있어도)" "3 4" "$(lkey Alt+V) $(lkey Alt+2)"


# ---------- 스타터의 ⌘⌥D: 옛 손질이 쥐던 데스크탑에 깔았다가 손질이 빠지면 (앱 #199) ----------
dock_entry() { [ -e "$T/home/.local/share/applications/pocketop-dock.desktop" ] && sed -n 's/^X-KDE-Shortcuts=//p' "$T/home/.local/share/applications/pocketop-dock.desktop" || echo none; }
place() { mkdir -p "$(state starter)"; : > "$(state starter)/placed"; : > "$T/fake/log"; run starter "" bin/starter place > /dev/null; }
fresh; mkdir -p "$T/home/.local/share/applications"; printf '[Desktop Entry]\nExec=/usr/local/bin/pocketop-toggle dock\n' > "$T/home/.local/share/applications/pocketop-toggle-dock.desktop"
place; a=$(dock_entry); rm "$T/home/.local/share/applications/pocketop-toggle-dock.desktop"
place; b="$(dock_entry) $(grep -c '^kbuildsycoca6' "$T/fake/log")"
printf 'X-Mine=1\n' >> "$T/home/.local/share/applications/pocketop-dock.desktop"; place
eq "스타터: 옛 손질이 ⌘⌥D 를 쥐면 놓지 않고, 손질이 빠지면 startup 이 놓고 KDE 에 알린다. 있으면 건드리지 않는다" "none/Meta+Alt+D 1/1 0" \
  "$a/$b/$(grep -c X-Mine "$T/home/.local/share/applications/pocketop-dock.desktop") $(grep -c '^kbuildsycoca6' "$T/fake/log")"

[ $fail = 0 ] && echo "모두 통과"
exit $fail
