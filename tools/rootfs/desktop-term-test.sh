#!/bin/bash
# 확장 desktop-terminal 의 시험 (#145, #151). 진짜 KWin·ghostty 없이.
#  1. KWin 스크립트를 가짜 workspace 로 node 에서: 앞으로, 내리기.
#  2. bin/desktop-terminal: 열기, 설정, 지울 때 (가짜 ghostty·gdbus·qdbus6).
# 진짜 데스크탑에서는 desktop-ext-test.sh.
# usage: tools/rootfs/desktop-term-test.sh
# check 의 식은 나중에 eval 로 펼친다 (작은따옴표가 맞다), rc 는 run 이 남기고 check 가 읽는다
# shellcheck disable=SC2016,SC2034,SC2317,SC2329  # SC2317·SC2329: trap·check 의 eval 안에서 부르는 함수 (CI 의 0.9.0 은 SC2317, 새 판은 SC2329)
set -u
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
T=$(mktemp -d)
# 시험이 띄운 것만 끝낸다 (가짜 ghostty 가 적은 pid): 이 VM 의 다른 sleep 을 건드리지 않게
kill_fake() { local p; [ -f "$T/ghostty.pids" ] || return 0; while read -r p; do kill "$p" 2>/dev/null; done < "$T/ghostty.pids"; }
cleanup() { kill_fake; rm -rf "$T"; }
trap cleanup EXIT
mkdir -p "$T/bin" "$T/run"
fail=0
check() { if eval "$1"; then echo "ok   $2"; else echo "FAIL $2"; fail=1; fi; }

launches() { grep -c . "$T/ghostty.log" 2>/dev/null || echo 0; }
# wait_for <식> <초>: 식이 참이 될 때까지
wait_for() { local end=$((SECONDS + $2)); until eval "$1"; do [ "$SECONDS" -ge "$end" ] && return 1; sleep 0.1; done; }
# 지금 떠 있는 가짜 ghostty 를 kill (마지막 것)
kill_last() { local p; p=$(tail -1 "$T/ghostty.pids" 2>/dev/null) && [ -n "$p" ] && kill "$p"; }

# 1. KWin 스크립트
if ! command -v node >/dev/null; then
  # CI 에서는 건너뛰지 않는다: build.yml 의 shellcheck job 이 setup-node 로 갖춘다
  if [[ -n ${CI:-} ]]; then echo "FAIL node 없음 (CI 에서는 KWin 스크립트 시험을 건너뛰지 않는다)"; exit 1; fi
  echo "skip KWin 스크립트 시험 (node 없음)"
  exit $fail
fi
node - "$ROOT/extensions/desktop-terminal/kwin/contents/code/main.js" <<'EOF' || fail=1
const fs = require("fs"), vm = require("vm");
let bad = 0;
const check = (ok, what) => { console.log((ok ? "ok   " : "FAIL ") + "확장: " + what); if (!ok) bad = 1; };
const sig = () => { const fns = []; return { connect: (f) => fns.push(f), emit: (...a) => fns.forEach((f) => f(...a)) }; };
const ws = { stackingOrder: [], activeWindow: null, windowAdded: sig(), windowRemoved: sig() };
const keys = {};
const win = (cls) => ({ resourceClass: cls, normalWindow: true, minimized: false, maximizeMode: 0 });
const add = (w) => { ws.stackingOrder.push(w); ws.windowAdded.emit(w); return w; };
const other = win("chrome");
ws.stackingOrder.push(other);
vm.runInNewContext(fs.readFileSync(process.argv[2], "utf8"), { workspace: ws, registerShortcut: (n, text, key, f) => { keys[n] = { key, f }; } });
const press = keys.DeckDesktopTerm.f;
check(Object.keys(keys).join() === "DeckDesktopTerm" && keys.DeckDesktopTerm.key === "", "단축키 하나, 키 없음 (키는 실행 항목이 쥔다)");
ws.activeWindow = other;
press();
check(ws.activeWindow === other && !other.minimized, "터미널이 없으면 아무것도 하지 않는다");
const w1 = add(win("pocketop.ghostty")), w2 = add(win("com.mitchellh.ghostty"));
check([other, w1].every((w) => w.maximizeMode === 0 && !("noBorder" in w)), "새로 뜬 창의 모양을 건드리지 않는다");
press();
check(ws.activeWindow === w2 && !w1.minimized && !other.minimized, "뒤에 있는 창을 앞으로");
press();
check(w1.minimized && w2.minimized && !other.minimized, "앞에 있으면 모두 내린다");
press();
check(!w1.minimized && !w2.minimized && ws.activeWindow === w2, "내려가 있으면 올린다");
process.exit(bad);
EOF

# 2. bin/desktop-terminal
EXT=$ROOT/extensions/desktop-terminal
mkdir -p "$T/home" "$T/conf" "$T/state" "$T/xrun"
printf '#!/bin/bash\n[ -e "%s/menu" ] && case "$*" in *krunner1.Match*) echo "0_{1}" | sed "s/.*/\x27&\x27/" ;; *getWindowInfo*) echo "\x27resourceClass\x27: <\x27com.mitchellh.ghostty\x27>" ;; esac\nexit 0\n' "$T" > "$T/bin/gdbus"
printf '#!/bin/bash\necho "$*" >> "%s/qdbus.log"\ncase "$*" in *"desktops().length"*) echo true ;; esac\n' "$T" > "$T/bin/qdbus6"
printf '#!/bin/bash\nexec %s -u %s "$@"\n' "$(command -v pgrep)" "$(id -u)" > "$T/bin/pgrep"   # 이 기계의 컨테이너에서 도는 진짜 터미널을 세지 않게
chmod +x "$T/bin/gdbus" "$T/bin/qdbus6" "$T/bin/pgrep"
: > "$T/xrun/deck-session-env"
ext() { env PATH="$T/bin:$PATH" HOME="$T/home" XDG_RUNTIME_DIR="$T/xrun" DBUS_SESSION_BUS_ADDRESS=x POCKETOP_EXT_DIR="$EXT" POCKETOP_EXT_CONFIG="$T/conf" \
  POCKETOP_EXT_STATE="$T/state" POCKETOP_DESKTOP_UP=1 "$EXT/bin/desktop-terminal" "$@"; }
shown() { grep -c "invokeShortcut DeckDesktopTerm default" "$T/qdbus.log" 2>/dev/null; }
opens() { grep -c -- "--class=$1 " "$T/ghostty.log" 2>/dev/null || [ -e "$T/ghostty.log" ] || echo 0; }
# 가짜 ghostty: 인자를 한 줄로 적고, 이름을 지닌 채 산다 (kill 로 끝낸다)
cat > "$T/bin/ghostty" <<G
#!/bin/bash
echo "\$*" >> "$T/ghostty.log"
echo \$\$ >> "$T/ghostty.pids"
trap 'kill \$!; exit' TERM
trap 'echo usr2 >> "$T/usr2.log"' USR2
while :; do sleep 30 & wait \$!; done
G
chmod +x "$T/bin/ghostty"
ext setup > /dev/null 2>&1
check '[ "$(launches)" = 0 ]' "확장: 데스크탑이 떠도 저절로 뜨지 않는다"
# 옛 손질이 있던 데스크탑에 깔면 install.sh 가 KWin 스크립트를 깔지 않는다: 손질이 빠진 뒤의 setup 이 깔고 띄운다 (앱 #199)
check 'cmp -s "$EXT/kwin/contents/code/main.js" "$T/home/.local/share/kwin/scripts/pocketop-desktop-terminal/contents/code/main.js" && grep -q "loadScript $T/home/.local/share/kwin/scripts/pocketop-desktop-terminal/contents/code/main.js pocketop-desktop-terminal" "$T/qdbus.log" && grep -q "Scripting.start" "$T/qdbus.log"' "확장: KWin 스크립트가 없으면 setup 이 깔고 띄운다"
rm -f "$T/qdbus.log"; ext setup > /dev/null 2>&1
check '! grep -q loadScript "$T/qdbus.log"' "확장: 이미 깔려 있으면 setup 은 다시 띄우지 않는다"
ext toggle; ext toggle
check 'wait_for "[ \$(opens pocketop.ghostty) = 1 ]" 5 && sleep 1 && [ "$(launches)" = 1 ]' "확장: 부르면 보통 창을 열고, 잇달아 눌러도 하나다"
check 'grep -q -- "--keybind=super+n=new_window" "$T/ghostty.log" && ! grep -qE -- "--maximize|--window-decoration|=ignore" "$T/ghostty.log"' "확장: 보통 창의 인자 (새 창을 여는 키, 테두리와 크기는 그대로)"
rm -f "$T/qdbus.log"; ext toggle
check '[ "$(shown)" = 1 ] && [ "$(launches)" = 1 ]' "확장: 떠 있으면 KWin 스크립트가 앞뒤를 바꾼다"
first=$(tail -1 "$T/ghostty.pids")
echo '{"mode": "desktop", "font-size": 15}' > "$T/conf/settings.json"   # 1.0 의 설정값이 남아 있어도
POCKETOP_SETTING=font-size POCKETOP_VALUE=15 ext apply; sleep 1
check 'grep -q usr2 "$T/usr2.log" && grep -qx "font-size = 15" "$T/state/ghostty.conf" && kill -0 "$first"' "확장: 떠 있는 창이 설정을 다시 읽는다"
kill_last; sleep 2
check '[ "$(launches)" = 1 ]' "확장: 닫으면 다시 뜨지 않는다"
ext toggle
check 'wait_for "[ \$(opens pocketop.ghostty) = 2 ]" 5 && [ "$(opens deck.desktop-term)" = 0 ]' "확장: 다시 부르면 보통 창이 열린다"
kill_last; sleep 1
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
