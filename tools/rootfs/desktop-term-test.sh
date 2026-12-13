#!/bin/bash
# 바탕 터미널 시험 (#422): 진짜 KWin·ghostty 없이.
#  1. 지킴이(guest/rootfs/usr/local/lib/deck/deck-desktop-term)를 가짜 ghostty 로: 띄우는 인자, 끝나면 다시 띄움, 1분 안에 3번이면 멈춤,
#     끔 파일, 하나만 돎, 이미 떠 있는 바탕 터미널을 기다림.
#  2. 'rules' 가 쓰는 KWin 창 규칙을 가짜 kwriteconfig6·kreadconfig6 으로: 값, 있던 규칙 목록에 한 번만 더함.
#  3. KWin 스크립트(guest/rootfs/usr/share/kwin/scripts/deck-desktop-term)를 가짜 workspace 로 node 에서: 내리기·되돌리기·보이기, 처음 포커스.
#  5. 확장 desktop-terminal 의 KWin 스크립트 (#145): 같은 내리기·되돌리기, 창 모양을 스크립트가 정하고 지킨다.
#  6. 확장의 bin/desktop-terminal (pocketop #151): 보통 창과 바탕에 깔기, 바꿀 때, 지울 때 (가짜 ghostty·gdbus·qdbus6).
#  4. 이어진 이름이 서로 맞는지: class, 단축키 이름(deck-toggle), 플러그인 id(deck-desktop-tweaks).
# 진짜 데스크탑에서의 확인은 docs/DEBUGGING.md "바탕 터미널".
# usage: tools/rootfs/desktop-term-test.sh
# check 의 식은 나중에 eval 로 펼친다 (작은따옴표가 맞다), rc 는 run 이 남기고 check 가 읽는다
# shellcheck disable=SC2016,SC2034,SC2317,SC2329  # SC2317·SC2329: trap·check 의 eval 안에서 부르는 함수 (CI 의 0.9.0 은 SC2317, 새 판은 SC2329)
set -u
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
KEEPER=$ROOT/guest/rootfs/usr/local/lib/deck/deck-desktop-term
KWS=$ROOT/guest/rootfs/usr/share/kwin/scripts/deck-desktop-term
TOGGLE=$ROOT/guest/assets/linux/deck-toggle.sh
DESKTOP=$ROOT/guest/assets/linux/deck-desktop-tweaks.sh
T=$(mktemp -d)
# 시험이 띄운 것만 끝낸다 (지킴이 pid, 가짜 ghostty 가 적은 pid): 이 VM 의 다른 sleep 을 건드리지 않게
kill_fake() { local p; [ -f "$T/ghostty.pids" ] || return 0; while read -r p; do kill "$p" 2>/dev/null; done < "$T/ghostty.pids"; }
cleanup() { kill_fake; [ -n "${kp:-}" ] && kill "$kp" 2>/dev/null; rm -rf "$T"; }
trap cleanup EXIT
mkdir -p "$T/bin" "$T/run"
fail=0
check() { if eval "$1"; then echo "ok   $2"; else echo "FAIL $2"; fail=1; fi; }

# 가짜 ghostty: 인자를 한 줄로 적고, FAKE_GHOSTTY=exit 면 곧 끝나고 아니면 오래 산다 (kill 로 끝낸다)
cat > "$T/bin/ghostty" <<G
#!/bin/bash
echo "\$*" >> "$T/ghostty.log"
[ "\${FAKE_GHOSTTY:-}" = exit ] && exit 3
echo \$\$ >> "$T/ghostty.pids"
exec sleep 30
G
chmod +x "$T/bin/ghostty"
keeper() { # keeper [환경…]: 뒤로 띄운다 (pid 는 kp)
  env PATH="$T/bin:$PATH" XDG_RUNTIME_DIR="$T/run" DECK_DESKTOP_TERM_OFF="$T/off" DECK_GHOSTTY="$T/bin/ghostty" "$@" \
    bash "$KEEPER" >> "$T/keeper.out" 2>&1 &
  kp=$!
}
launches() { grep -c . "$T/ghostty.log" 2>/dev/null || echo 0; }
# wait_for <식> <초>: 식이 참이 될 때까지
wait_for() { local end=$((SECONDS + $2)); until eval "$1"; do [ $SECONDS -ge "$end" ] && return 1; sleep 0.1; done; }
reset() { kill_fake; wait 2>/dev/null; rm -f "$T"/*.log "$T"/ghostty.pids "$T/keeper.out" "$T/off"; }
# 지금 떠 있는 가짜 ghostty 를 kill (마지막 것)
kill_last() { local p; p=$(tail -1 "$T/ghostty.pids" 2>/dev/null) && [ -n "$p" ] && kill "$p"; }

# 1. 지킴이
reset
keeper FAKE_GHOSTTY=exit DECK_DESKTOP_TERM_PAUSE=0
wait "$kp"; rc=$?
check '[ $rc = 1 ] && [ "$(launches)" = 3 ] && grep -q "3번 끝나 다시 띄우지 않음" "$T/keeper.out"' "계속 죽으면 3번 띄운 뒤 멈추고 로그를 남긴다"
check 'grep -qx -- "--class=deck.desktop-term --gtk-single-instance=false --window-decoration=none --working-directory=home --keybind=super+n=ignore --keybind=ctrl+shift+n=ignore --keybind=super+k=ignore" "$T/ghostty.log"' \
  "ghostty 인자: class·따로 된 프로세스·장식 없음·홈에서 셸·⌘N·Ctrl+Shift+N 풀기"

reset
keeper
check 'wait_for "[ \$(launches) = 1 ]" 3' "처음 한 번 띄운다"
start=$SECONDS
kill_last
check 'wait_for "[ \$(launches) = 2 ]" 5' "kill 하면 5초 안에 다시 띄운다 ($((SECONDS - start))초)"
first=$kp
keeper
wait "$kp"; rc=$?
kp=$first
check '[ $rc = 0 ] && [ "$(launches)" = 2 ]' "지킴이는 하나만 돈다 (둘째는 곧 끝남)"
: > "$T/off"
wait_for '[ "$(grep -c . "$T/ghostty.pids")" = 2 ]' 3
kill_last
check 'wait_for "! kill -0 $kp 2>/dev/null" 5 && [ "$(launches)" = 2 ] && grep -q "끔 파일이 생겨" "$T/keeper.out"' "끔 파일이 생기면 다시 띄우지 않고 끝난다"

reset
: > "$T/off"
keeper
wait "$kp"; rc=$?
check '[ $rc = 0 ] && [ "$(launches)" = 0 ]' "끔 파일이 있으면 띄우지 않는다"

reset
# 지킴이만 죽었다 다시 뜬 때: 이 class 의 바탕 터미널이 이미 있으면 띄우지 않고 그것이 끝나기를 기다린다
bash -c 'sleep 2; :' old --class=deck.desktop-term --x &   # '; :' = bash 가 sleep 으로 바뀌지 않게 (명령줄이 남는다)
old=$!
echo "$old" > "$T/run/deck-desktop-term.pid"
keeper
sleep 1
check '[ "$(launches)" = 0 ] && grep -q "이미 떠 있음 (pid $old)" "$T/keeper.out"' "이미 떠 있는 바탕 터미널이 있으면 새 창을 띄우지 않는다"
check 'wait_for "[ \$(launches) = 1 ]" 5' "그것이 끝나면 띄운다"
kill "$kp" 2>/dev/null
reset

# 2. KWin 창 규칙 (가짜 kwriteconfig6·kreadconfig6: "파일|무리|열쇠" → 값)
cat > "$T/bin/kcfg.py" <<'PY'
import json, os, sys
store = os.environ["KCFG"]
a = sys.argv[1:]
mode = a.pop(0)
f, groups, key = None, [], None
while a and a[0].startswith("--"):
    o = a.pop(0)
    if o == "--file": f = a.pop(0)
    elif o == "--group": groups.append(a.pop(0))
    elif o == "--key": key = a.pop(0)
d = json.load(open(store)) if os.path.exists(store) else {}
k = f + "|" + "/".join(groups) + "|" + key
if mode == "write": d[k] = a[0]; json.dump(d, open(store, "w"))
else: print(d.get(k, ""))
PY
printf '#!/bin/sh\nexec python3 %s write "$@"\n' "$T/bin/kcfg.py" > "$T/bin/kwriteconfig6"
printf '#!/bin/sh\nexec python3 %s read "$@"\n' "$T/bin/kcfg.py" > "$T/bin/kreadconfig6"
chmod +x "$T/bin/kwriteconfig6" "$T/bin/kreadconfig6"
export KCFG=$T/kcfg.json
echo '{"kwinrulesrc|General|rules": "1,9bd6", "kwinrulesrc|General|count": "2"}' > "$KCFG"
rules() { PATH="$T/bin:$PATH" XDG_RUNTIME_DIR="$T/run" bash "$KEEPER" rules; }
rm -f "$T"/run/*
val() { python3 -c 'import json,sys; print(json.load(open(sys.argv[1])).get("kwinrulesrc|" + sys.argv[2], ""))' "$KCFG" "$1"; }
rules; rc=$?
check '[ $rc = 0 ] && [ "$(launches)" = 0 ] && [ ! -e "$T/run/deck-desktop-term.lock" ]' "rules 는 규칙만 쓰고 끝난다 (지킴이가 아님)"
check '[ "$(val General\|rules)" = "1,9bd6,deck-desktop-term" ] && [ "$(val General\|count)" = 3 ]' "있던 규칙 목록 뒤에 더한다"
rules
check '[ "$(val General\|rules)" = "1,9bd6,deck-desktop-term" ] && [ "$(val General\|count)" = 3 ]' "다시 써도 목록에 한 번만"
check '[ "$(val deck-desktop-term\|wmclass) $(val deck-desktop-term\|wmclassmatch) $(val deck-desktop-term\|wmclasscomplete) $(val deck-desktop-term\|types)" = "deck.desktop-term 1 false 1" ]' \
  "이 class 의 보통 창만 (class 같음)"
forced=yes
for k in maximizehoriz maximizevert noborder below skiptaskbar skippager skipswitcher; do
  [ "$(val "deck-desktop-term|$k") $(val "deck-desktop-term|${k}rule")" = "true 2" ] || forced="$k"
done
check '[ $forced = yes ]' "최대화·테두리 없음·keep-below·작업 표시줄·독·Alt+Tab 에서 뺌을 강제 ($forced)"
check '[ "$(val deck-desktop-term\|minimize) $(val deck-desktop-term\|minimizerule)" = "false 2" ] && [ -z "$(val deck-desktop-term\|fullscreen)" ]' \
  "최소화 안 됨, fullscreen 은 쓰지 않음 (위 막대를 가린다)"
rm -f "$KCFG"; rules
check '[ "$(val General\|rules) $(val General\|count)" = "deck-desktop-term 1" ]' "규칙이 없던 홈"

# 4. 이어진 이름
cls() { sed -n 's/^CLASS=\(.*\)$/\1/p' "$KEEPER"; }
check '[ "$(cls)" = deck.desktop-term ] && grep -q "^const CLASS = \"$(cls)\";" "$KWS/contents/code/main.js"' "KWin 스크립트와 지킴이의 class 가 같다"
id=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["KPlugin"]["Id"])' "$KWS/metadata.json")
check '[ "$id" = "$(basename "$KWS")" ] && grep -q "key ${id}Enabled true" "$DESKTOP"' "deck-desktop 이 KWin 스크립트 플러그인(폴더 이름 = id)을 켠다"
check 'grep -q "^  \$DT rules$" "$DESKTOP" && grep -q "^DT=/usr/local/lib/deck/deck-desktop-term$" "$DESKTOP"' "deck-desktop 이 KWin 을 띄우기 전에 규칙을 쓴다"
for n in DeckDesktopTerm DeckDesktopTermFront; do
  check 'grep -q "registerShortcut(\"$n\"" "$KWS/contents/code/main.js" && grep -q "name=$n\\b\|=$n\$\|&& name=$n$" "$TOGGLE"' "단축키 이름 $n 이 KWin 스크립트와 deck-toggle 에 같다"
done
check '[ "$(grep -c "$(basename "$KEEPER")" "$TOGGLE")" -ge 1 ]' "deck-toggle terminal 이 지킴이를 깨운다"
check 'grep -q "applications:deck-toggle-terminal.desktop" "$DESKTOP"' "독에 고정된 ghostty 를 deck-toggle terminal 항목으로"

# 3. KWin 스크립트
if ! command -v node >/dev/null; then
  # CI 에서는 건너뛰지 않는다: build.yml 의 shellcheck job 이 setup-node 로 갖춘다
  if [[ -n ${CI:-} ]]; then echo "FAIL node 없음 (CI 에서는 KWin 스크립트 시험을 건너뛰지 않는다)"; exit 1; fi
  echo "skip KWin 스크립트 시험 (node 없음)"
  exit $fail
fi
node - "$KWS/contents/code/main.js" <<'EOF' || fail=1
const fs = require("fs"), vm = require("vm");
let bad = 0;
const check = (ok, what) => { console.log((ok ? "ok   " : "FAIL ") + what); if (!ok) bad = 1; };
function load() {
  const sig = () => { const fns = []; return { connect: (f) => fns.push(f), emit: (w) => fns.forEach((f) => f(w)) }; };
  const ws = { stackingOrder: [], activeWindow: null, windowAdded: sig(), windowRemoved: sig() };
  const keys = {};
  vm.runInNewContext(fs.readFileSync(process.argv[2], "utf8"), { workspace: ws, registerShortcut: (n, text, key, f) => { keys[n] = { key, f }; } });
  const win = (id, cls, more) => Object.assign({ id, resourceClass: cls, normalWindow: true, minimized: false, minimizable: true }, more || {});
  const add = (w) => { ws.stackingOrder.push(w); ws.windowAdded.emit(w); return w; };
  const remove = (w) => { ws.stackingOrder = ws.stackingOrder.filter((x) => x !== w); ws.windowRemoved.emit(w); };
  const shown = () => ws.stackingOrder.filter((w) => !w.minimized).map((w) => w.id).join(" ");
  return { ws, keys, win, add, remove, shown };
}

let k = load();
check(Object.keys(k.keys).sort().join(" ") === "DeckDesktopTerm DeckDesktopTermFront" && k.keys.DeckDesktopTerm.key === "" && k.keys.DeckDesktopTermFront.key === "",
  "단축키 둘, 키 없음 (Alt+T 는 deck-toggle 이 쥔다)");
k.keys.DeckDesktopTerm.f();
check(k.ws.activeWindow === null, "바탕 터미널이 없으면 아무것도 하지 않는다");
const t = k.add(k.win("t", "deck.desktop-term"));
check(k.ws.activeWindow === t, "데스크탑이 뜨면 바탕 터미널에 포커스");
const chrome = k.add(k.win("chrome", "google-chrome")), mini = k.add(k.win("mini", "org.kde.dolphin", { minimized: true }));
const dolphin = k.add(k.win("dolphin", "org.kde.dolphin")), panel = k.add(k.win("panel", "plasmashell", { normalWindow: false }));
k.ws.activeWindow = dolphin;
const t2 = k.add(k.win("t2", "deck.desktop-term"));
check(k.ws.activeWindow === dolphin, "다시 뜬 바탕 터미널은 포커스를 뺏지 않는다 (처음 한 번만)");
k.remove(t2);

k.keys.DeckDesktopTerm.f();
check(k.shown() === "t panel" && k.ws.activeWindow === t, "Alt+T: 보이는 다른 창을 내리고 바탕 터미널에 키보드");
k.keys.DeckDesktopTerm.f();
check(k.shown() === "t chrome dolphin panel" && k.ws.activeWindow === dolphin && mini.minimized, "한 번 더: 내렸던 창만 되돌리고 맨 위였던 창에 키보드");

k.keys.DeckDesktopTermFront.f();
k.keys.DeckDesktopTermFront.f();
check(k.shown() === "t panel" && k.ws.activeWindow === t, "줄 누름(front): 늘 보이기만, 두 번 눌러도");
k.remove(chrome);
k.keys.DeckDesktopTerm.f();
check(k.shown() === "t dolphin panel" && k.ws.activeWindow === dolphin, "줄 누름 뒤 Alt+T 는 되돌린다, 그동안 닫힌 창은 빼고");

k.keys.DeckDesktopTerm.f();
const late = k.add(k.win("late", "google-chrome"));
k.ws.activeWindow = t;
k.keys.DeckDesktopTerm.f();
check(k.shown() === "t panel" && late.minimized && k.ws.activeWindow === t, "바탕 터미널이 앞이어도 그 위에 보이는 창이 있으면 되돌리지 않고 내린다");
k.keys.DeckDesktopTerm.f();
check(k.shown() === "t panel late", "그때 되돌리는 것은 마지막에 내린 창");
const fixed = k.add(k.win("fixed", "x", { minimizable: false }));
k.keys.DeckDesktopTerm.f();
check(!fixed.minimized, "최소화할 수 없는 창은 건드리지 않는다");
process.exit(bad);
EOF

node - "$ROOT/extensions/desktop-terminal/kwin/contents/code/main.js" <<'EOF' || fail=1
const fs = require("fs"), vm = require("vm");
let bad = 0;
const check = (ok, what) => { console.log((ok ? "ok   " : "FAIL ") + "확장: " + what); if (!ok) bad = 1; };
const sig = () => { const fns = []; return { connect: (f) => fns.push(f), emit: (...a) => fns.forEach((f) => f(...a)) }; };
const ws = { stackingOrder: [], activeWindow: null, windowAdded: sig(), windowRemoved: sig() };
const keys = {};
const win = (cls) => ({ resourceClass: cls, normalWindow: true, minimized: false, minimizable: true, maximizeMode: 0, keepBelow: false,
  minimizedChanged: sig(), keepBelowChanged: sig(), maximizedChanged: sig(), setMaximize(v, h) { this.maximizeMode = v && h ? 3 : 0; } });
const add = (w) => { ws.stackingOrder.push(w); ws.windowAdded.emit(w); return w; };
const placed = (w) => w.maximizeMode === 3 && w.noBorder && w.keepBelow && w.skipTaskbar && w.skipPager && w.skipSwitcher && !w.minimized;
const first = win("deck.desktop-term");
ws.stackingOrder.push(first);
vm.runInNewContext(fs.readFileSync(process.argv[2], "utf8"), { workspace: ws, registerShortcut: (n, text, key, f) => { keys[n] = { key, f }; } });
check(Object.keys(keys).join() === "DeckDesktopTerm" && keys.DeckDesktopTerm.key === "", "단축키 하나, 키 없음 (키는 실행 항목이 쥔다)");
check(placed(first) && ws.activeWindow === null, "스크립트를 읽기 전에 떠 있던 터미널도 바탕에 붙이고, 키보드는 뺏지 않는다");
first.minimized = true; first.minimizedChanged.emit();
first.maximizeMode = 0; first.maximizedChanged.emit();
first.keepBelow = false; first.keepBelowChanged.emit();
check(placed(first), "내리거나 크기를 바꾸거나 위로 올려도 제자리로");
const other = add(win("chrome"));
check(other.maximizeMode === 0 && !other.keepBelow && !other.noBorder, "다른 창은 건드리지 않는다");
ws.activeWindow = other;
keys.DeckDesktopTerm.f();
check(other.minimized && ws.activeWindow === first, "부르면 다른 창을 내리고 터미널에 키보드");
keys.DeckDesktopTerm.f();
check(!other.minimized && ws.activeWindow === other, "한 번 더: 되돌린다");
// 보통 창 (pocketop #151)
const bare = (w) => w.maximizeMode === 0 && !w.noBorder && !w.keepBelow && !w.skipTaskbar && !w.skipSwitcher;
const w1 = add(win("pocketop.ghostty")), w2 = add(win("com.mitchellh.ghostty"));
check(bare(w1) && bare(w2), "보통 창은 모양을 건드리지 않는다");
ws.activeWindow = other;
keys.DeckDesktopTerm.f();
check(ws.activeWindow === first && w1.minimized, "바탕 터미널이 떠 있으면 그것을 보인다");
keys.DeckDesktopTerm.f();
ws.stackingOrder = ws.stackingOrder.filter((w) => w !== first); ws.windowRemoved.emit(first);
ws.activeWindow = other;
keys.DeckDesktopTerm.f();
check(ws.activeWindow === w2 && !w1.minimized && !other.minimized, "바탕 터미널이 없으면: 뒤에 있는 보통 창을 앞으로, 다른 창은 그대로");
keys.DeckDesktopTerm.f();
check(w1.minimized && w2.minimized && !other.minimized, "앞에 있으면 내린다");
keys.DeckDesktopTerm.f();
check(!w1.minimized && !w2.minimized && ws.activeWindow === w2, "내려가 있으면 올린다");
process.exit(bad);
EOF

# 6. 확장의 bin/desktop-terminal: 가짜 ghostty·gdbus·qdbus6 로 (pocketop #151)
EXT=$ROOT/extensions/desktop-terminal
reset
mkdir -p "$T/home" "$T/conf" "$T/state" "$T/xrun"
printf '#!/bin/bash\n[ -e "%s/menu" ] && case "$*" in *krunner1.Match*) echo "0_{1}" | sed "s/.*/\x27&\x27/" ;; *getWindowInfo*) echo "\x27resourceClass\x27: <\x27com.mitchellh.ghostty\x27>" ;; esac\nexit 0\n' "$T" > "$T/bin/gdbus"
printf '#!/bin/bash\necho "$*" >> "%s/qdbus.log"\n' "$T" > "$T/bin/qdbus6"
printf '#!/bin/bash\nexec %s -u %s "$@"\n' "$(command -v pgrep)" "$(id -u)" > "$T/bin/pgrep"   # 이 기계의 컨테이너에서 도는 진짜 터미널을 세지 않게
chmod +x "$T/bin/gdbus" "$T/bin/qdbus6" "$T/bin/pgrep"
: > "$T/xrun/deck-session-env"
ext() { env PATH="$T/bin:$PATH" HOME="$T/home" XDG_RUNTIME_DIR="$T/xrun" DBUS_SESSION_BUS_ADDRESS=x POCKETOP_EXT_DIR="$EXT" POCKETOP_EXT_CONFIG="$T/conf" \
  POCKETOP_EXT_STATE="$T/state" POCKETOP_DESKTOP_UP=1 "$EXT/bin/desktop-terminal" "$@"; }
mode() { echo "{\"mode\": \"$1\"}" > "$T/conf/settings.json"; }
shown() { grep -c "invokeShortcut DeckDesktopTerm default" "$T/qdbus.log" 2>/dev/null; }
opens() { grep -c -- "--class=$1 " "$T/ghostty.log" 2>/dev/null || [ -e "$T/ghostty.log" ] || echo 0; }
# 가짜 ghostty 는 sleep 이 되어 이름을 잃는다: 이 시험에서는 이름을 지닌 채 산다
cat > "$T/bin/ghostty" <<G
#!/bin/bash
echo "\$*" >> "$T/ghostty.log"
echo \$\$ >> "$T/ghostty.pids"
trap 'kill \$!; exit' TERM
trap 'echo usr2 >> "$T/usr2.log"' USR2
while :; do sleep 30 & wait \$!; done
G
(ext run > "$T/run.out" 2>&1 &) ; sleep 2
check '[ "$(launches)" = 0 ]' "확장: 처음 값은 보통 창이고, 데스크탑이 떠도 저절로 뜨지 않는다"
ext toggle; ext toggle
check 'wait_for "[ \$(opens pocketop.ghostty) = 1 ]" 5 && sleep 1 && [ "$(launches)" = 1 ]' "확장: 부르면 보통 창을 열고, 잇달아 눌러도 하나다"
check 'grep -q -- "--keybind=super+n=new_window" "$T/ghostty.log" && ! grep -qE -- "--maximize|--window-decoration|=ignore" "$T/ghostty.log"' "확장: 보통 창의 인자 (새 창을 여는 키, 테두리와 크기는 그대로)"
rm -f "$T/qdbus.log"; ext toggle
check '[ "$(shown)" = 1 ] && [ "$(launches)" = 1 ]' "확장: 떠 있으면 KWin 스크립트가 앞뒤를 바꾼다"
first=$(tail -1 "$T/ghostty.pids")
mode desktop; POCKETOP_SETTING=mode POCKETOP_VALUE=desktop ext apply; sleep 3
check 'kill -0 "$first" && [ "$(opens deck.desktop-term)" = 0 ]' "확장: 바탕에 깔기로 바꿔도 떠 있는 보통 창을 끄지 않고, 닫을 때까지 기다린다"
check 'grep -q usr2 "$T/usr2.log"' "확장: 떠 있는 보통 창도 설정을 다시 읽는다"
kill_last
check 'wait_for "[ \$(opens deck.desktop-term) = 1 ]" 8' "확장: 닫으면 서비스가 바탕 터미널을 띄운다"
check 'grep -- "--class=deck.desktop-term " "$T/ghostty.log" | grep -q -- "--window-decoration=none --maximize=true --keybind=super+n=ignore --keybind=ctrl+shift+n=ignore"' "확장: 바탕 터미널의 인자는 전과 같다"
first=$(tail -1 "$T/ghostty.pids")
mode window; POCKETOP_SETTING=mode POCKETOP_VALUE=window ext apply; rm -f "$T/qdbus.log"; ext toggle
check 'kill -0 "$first" && [ "$(shown)" = 1 ] && [ "$(launches)" = 2 ]' "확장: 보통 창으로 바꿔도 떠 있는 바탕 터미널을 끄지 않고, 닫을 때까지 그것을 보인다"
kill_last; sleep 2
timeout 3 bash -c "$(declare -f ext); T=$T EXT=$EXT; ext run" ; pkill -x -f "sleep 1510000000"   # 앱이 서비스를 다시 띄운 것
check '[ "$(launches)" = 2 ]' "확장: 닫으면 다시 뜨지 않는다"
touch "$T/menu"; rm -f "$T/qdbus.log"; ext toggle; sleep 1
check '[ "$(shown)" = 1 ] && [ "$(launches)" = 2 ]' "확장: 시작 메뉴에서 연 ghostty 가 있으면 그것의 앞뒤를 바꾼다"
rm "$T/menu"
# 앱의 옛 손질이 있는 데스크탑에서 지우기: 같은 이름의 단축키는 그쪽의 것이다
reload() { rm -f "$T/qdbus.log"; env PATH="$T/bin:$PATH" HOME="$T/home" XDG_RUNTIME_DIR="$T/xrun" POCKETOP_DESKTOP_UP=1 POCKETOP_ACTION=uninstall "$EXT/reload.sh" > /dev/null 2>&1; }
reload; check 'grep -q "unregister kwin DeckDesktopTerm" "$T/qdbus.log"' "확장: 지우면 단축키 이름을 푼다"
mkdir -p "$T/home/.local/share/applications"; touch "$T/home/.local/share/applications/deck-toggle-terminal.desktop"
reload; check '! grep -q unregister "$T/qdbus.log"' "확장: 옛 손질이 있으면 지워도 그쪽의 단축키를 풀지 않는다"
check 'grep -q "\"$(sed -n "s/^WINDOW=\([^ ]*\).*/\1/p" "$EXT/bin/desktop-terminal")\"" "$EXT/kwin/contents/code/main.js" && grep -qx "StartupWMClass=$(sed -n "s/^WINDOW=\([^ ]*\).*/\1/p" "$EXT/bin/desktop-terminal")" "$EXT/desktop/terminal.desktop"' "확장: 보통 창의 이름이 KWin 스크립트와 실행 항목에 같다"

[ $fail = 0 ] && echo "모두 통과"
exit $fail
