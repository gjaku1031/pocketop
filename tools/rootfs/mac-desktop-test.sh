#!/bin/bash
# 데스크탑 맥 배치(#418)·위 막대(#421) 시험: 진짜 Plasma 없이 1초.
#  1. 이어진 이름이 서로 맞는지: 위젯 id(metadata.json ↔ 배치 스크립트), 값 파일·소켓 이름(Java DesktopBar ↔ main.qml·pocketop-bar-say),
#     글꼴 자리(Java GuestScripts.FONTS ↔ main.qml), pocketop-desktop 이 file:// 읽기를 켜는지 (QML_XHR_ALLOW_FILE_READ)
#  2. 모니터 상단 바와 같은 값인지 (#421 B1): QML·배치 스크립트·패널 테마의 색·크기 상수 ↔ android ui/Palette·TopBarLayout
#  3. 배치 스크립트(pocketop-mac-layout.js, -2.js)를 가짜 Plasma 스크립트 API 로 node 에서 돌려, 옛 패널을 지우고 고정 아이콘을 독으로 옮기는지,
#     #418 배치를 새 배치로 옮기는지, 트레이가 없는 홈에 트레이를 다시 다는지(pocketop-tray.js, #449), 트레이에 알림만 남기는지(pocketop-tray-notify.js, #486)
#     (node 가 없으면 이 부분만 건너뛴다).
#  4. 바탕화면 단색(pocketop-wallpaper.js, #489): 색 = Pocketop ghostty.conf 의 background, 기본 그림인 바탕화면만 org.kde.color 로 (node 부분은 3 과 같이)
#  5. --plasma: 진짜 plasmashell 시험 tools/rootfs/plasma-container-test.sh 도 (docker, node 와 상관없이). 그 밖의 확인은 docs/DEBUGGING.md "데스크탑 맥 배치".
# usage: tools/rootfs/mac-desktop-test.sh [--plasma]
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
plasmoid=$root/guest/rootfs/usr/share/plasma/plasmoids/io.github.gjaku1031.pocketop.bar
updates=$root/guest/rootfs/usr/local/share/pocketop/desktop-tweaks/updates
layout=$updates/pocketop-mac-layout.js
layout2=$updates/pocketop-mac-layout-2.js
tray=$updates/pocketop-tray.js
wallpaper=$updates/pocketop-wallpaper.js
notify=$updates/pocketop-tray-notify.js
ui=$root/android/app/src/main/java/io/github/gjaku1031/pocketop/ui
java=$ui/DesktopBar.java
qml=$plasmoid/contents/ui
fail=0
eq() { # eq <이름> <기대> <실제>
  if [[ $2 == "$3" ]]; then printf 'ok   %s\n' "$1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$2" "$3"; fail=1; fi
}

# 확장(extensions/, #145)에 같은 것이 있다: 예전 홈이 쓰는 앱 안의 것과 어긋나지 않게
eq "확장 starter 의 위젯이 앱의 것과 같다" "" "$(diff -r "$plasmoid" "$root/extensions/starter/plasmoid" 2>&1)"
eq "확장 starter 의 테마가 앱의 것과 같다" "" "$(diff -r "$root/guest/rootfs/usr/share/plasma/desktoptheme/pocketop" "$root/extensions/starter/theme" 2>&1)"

id=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["KPlugin"]["Id"])' "$plasmoid/metadata.json")
eq "위젯 id = 폴더 이름" io.github.gjaku1031.pocketop.bar "$id"
eq "배치 스크립트가 위젯 둘을 위 막대에 넣음" 2 "$(grep -c "addWidget(\"$id\")" "$layout")"
file=$(sed -n 's/.*String FILE = "\([^"]*\)".*/\1/p' "$java")
eq "main.qml 이 Java 가 쓰는 파일을 읽음" 1 "$(grep -c "file:///run/pocketop/$file\"" "$qml/main.qml")"
sock=$(sed -n 's/.*String SOCKET = "\([^"]*\)".*/\1/p' "$java")
eq "pocketop-bar-say 가 Java 가 여는 소켓에 붙음" 1 "$(grep -c "\"$sock\"" "$root/guest/rootfs/usr/local/lib/pocketop/pocketop-bar-say")"
say=$(sed -n 's/.*property string say: "\([^"]*\)".*/\1/p' "$qml/main.qml")
eq "main.qml 이 부르는 pocketop-bar-say 가 저장소에 있고 실행 권한" yes "$([[ -x $root/guest/rootfs$say ]] && echo yes)"
fonts=$(sed -n 's/.*String FONTS = "\([^"]*\)".*/\1/p' "$root/android/app/src/main/java/io/github/gjaku1031/pocketop/guest/GuestScripts.java")
eq "main.qml 이 Pocketop 이 넣는 글꼴 자리에서 Pretendard 셋을 읽음" 3 "$(grep -c "file:///$fonts/Pretendard-\(Regular\|Medium\|Bold\)\.otf" "$qml/main.qml")"
eq "pocketop-desktop 이 file:// 읽기를 켬" 1 "$(grep -c '^export QML_XHR_ALLOW_FILE_READ=1$' "$root/guest/assets/linux/pocketop-desktop.sh")"
eq "pocketop-desktop-tweaks 가 패널 테마 pocketop 을 켬" 1 "$(grep -c 'key name pocketop ;;' "$root/guest/assets/linux/pocketop-desktop-tweaks.sh")"
# 바탕화면 단색 = 터미널 배경 (#489): ghostty.conf 의 background(#rrggbb) ↔ pocketop-wallpaper.js 의 COLOR(r,g,b)
gbg=$(sed -n 's/^background *= *#\{0,1\}\([0-9A-Fa-f]\{6\}\) *$/\1/p' "$root/guest/rootfs/usr/local/share/pocketop/ghostty.conf")
wcol=$(sed -n 's/^var COLOR = "\([0-9,]*\)".*/\1/p' "$wallpaper")
eq "Pocketop ghostty.conf 가 배경색을 적음 (#489)" yes "$([[ -n $gbg ]] && echo yes)"
eq "바탕화면 단색 = ghostty.conf background (#489)" "${gbg:+$((16#${gbg:0:2})),$((16#${gbg:2:2})),$((16#${gbg:4:2}))}" "$wcol"

# 모니터 상단 바와 같은 값 (#421 B1). 칩·창 모양은 Pocketop 이 그리기 목록으로 보내므로(DesktopBar) 여기 있는 것은 값이 없을 때의 빈 칩·막대·창 글 상수뿐
pal() { printf '#%s' "$(sed -n "s/.*[ ,]$1 = 0xFF\([0-9A-Fa-f]\{6\}\).*/\1/p" "$ui/Palette.java" | tr 'A-F' 'a-f')"; }
lay() { grep -o "[ ,]$1 = [0-9.]*" "$ui/TopBarLayout.java" | head -1 | sed 's/.* = //; s/\.0*$//'; }
qprop() { sed -n "s/.*readonly property [a-z]* $1: \"\{0,1\}\([^\"]*\)\"\{0,1\}$/\1/p" "$2" | head -1; }
for pair in pill:SURFACE0 subtext0:SUBTEXT0 textColor:TEXT; do
  eq "main.qml ${pair%%:*} = Palette.${pair#*:}" "$(pal "${pair#*:}")" "$(qprop "${pair%%:*}" "$qml/main.qml")"
done
for pair in yellow:YELLOW base:BASE surface1:SURFACE1; do
  eq "PocketopPopup.qml ${pair%%:*} = Palette.${pair#*:}" "$(pal "${pair#*:}")" "$(qprop "${pair%%:*}" "$qml/PocketopPopup.qml")"
done
for pair in barH:HEIGHT pillInset:PILL_INSET pillRadius:RADIUS chipGap:CHIP_GAP edge:EDGE chipText:CHIP_TEXT chipPad:CHIP_PAD chipMinW:CHIP_MIN_W; do
  eq "main.qml ${pair%%:*} = TopBarLayout.${pair#*:}" "$(lay "${pair#*:}")" "$(qprop "${pair%%:*}" "$qml/main.qml")"
done
for js in "$layout" "$layout2"; do
  eq "$(basename "$js") 막대 높이 = TopBarLayout.HEIGHT" "$(lay HEIGHT)" "$(grep -o 'height = [0-9]\+\|? [0-9]\+ :' "$js" | grep -o '[0-9]\+' | head -1)"
done
svg=$root/guest/rootfs/usr/share/plasma/desktoptheme/pocketop/widgets/panel-background.svg
eq "패널 테마 바탕 = Palette.CRUST" "$(pal CRUST)" "$(sed -n 's/.*id="north-center".*fill="\([^"]*\)".*/\1/p' "$svg")"
eq "패널 테마 아래 선 = Palette.MANTLE" "$(pal MANTLE)" "$(sed -n 's/.*id="north-bottom".*fill="\([^"]*\)".*/\1/p' "$svg")"
eq "패널 테마 아래 선 1px" 1 "$(sed -n 's/.*id="north-bottom".*height="\([^"]*\)".*/\1/p' "$svg")"
eq "패널 테마는 위 막대(north)만: 독이 쓰는 접두어 없는 바탕은 기본(Breeze) 그대로" 0 "$(grep -c 'id="center"[^>]*fill="#11111b"' "$svg")"
eq "패널 테마가 어두운 색을 가짐 (시스템 색 구성이 밝아도)" 1 "$(grep -c '^\[Colors:Window\]' "$(dirname "$(dirname "$svg")")/colors")"

# 아이콘 움직임 (#429): Java 가 적는 조각 이름(MeterPaint) ↔ PocketopMotion.qml 이 움직이는 이름. 멈춰 있으면 타이머가 돌지 않는다.
# 에이전트를 따라 움직이던 마스코트는 #216 에서 뺐다: 조각은 제자리에 그린다
eq "PocketopMotion.qml 은 에이전트의 움직임(working)을 모름" 0 "$(grep -c 'working' "$qml/PocketopMotion.qml" "$qml/main.qml" | awk -F: '{s+=$2} END {print s}')"
eq "PocketopMotion.qml 이 MeterPaint.SPIN 조각을 돌림" 1 "$(grep -c "part === \"$(sed -n 's/.*String SPIN = "\([^"]*\)".*/\1/p' "$ui/MeterPaint.java")\"" "$qml/PocketopMotion.qml")"
eq "PocketopMotion.qml 은 제 타이머가 없음 (박자는 main.qml 하나: 도는 칩이 모두 같은 장에)" 0 "$(grep -c 'Timer' "$qml/PocketopMotion.qml")"
eq "main.qml 박자 타이머는 움직일 때만 (running: root.moving)" 1 "$(grep -c '^ *running: root.moving$' "$qml/main.qml")"
eq "PocketopMotion 이 main.qml 박자를 받음" 1 "$(grep -c '^ *tick: root.tick$' "$qml/main.qml")"
eq "main.qml 이 칩 anim 을 PocketopMotion 에 넘김 (좁을 때 고른 칩에도)" 2 "$(grep -c 'anim: c.anim' "$qml/main.qml")"

# 위젯 QML 이 플라즈마에서 읽힌다 (#422): 파일 하나라도 못 읽으면 위젯이 통째로 사라진다 (12-07 실기: 지운 hoverRow 의
# onHoverRowChanged 가 남아 칩이 다 사라짐). qmllint 는 경고에도 0 으로 끝나 종료 코드로는 못 잡는다: 경고 목록을 본다.
#  1. 변경 처리 on<이름>Changed 는 그 파일에서 선언한 속성이거나 Qt·Plasma 기본 속성이어야 한다 (qmllint 없이도, 플라즈마 import 를 못 푸는 파일도)
known='visible width height x y z opacity enabled focus activeFocus text color source status count model currentIndex running interval checked pressed containsMouse implicitWidth implicitHeight'
bad=$(python3 - "$qml" "$known" <<'PY'
import pathlib, re, sys
known = set(sys.argv[2].split())
out = []
for f in sorted(pathlib.Path(sys.argv[1]).glob("*.qml")):
    src = f.read_text(encoding="utf-8")
    declared = set(re.findall(r"^\s*(?:readonly\s+|required\s+|default\s+)*property\s+[\w.<>]+\s+(\w+)", src, re.M))
    for n, line in ((m.group(1), src[:m.start()].count("\n") + 1) for m in re.finditer(r"^\s*on([A-Z]\w*)Changed\s*:", src, re.M)):
        name = n[0].lower() + n[1:]
        if name not in declared and name not in known:
            out.append("%s:%d on%sChanged" % (f.name, line, n))
print(" ".join(out))
PY
)
eq "위젯 QML 이 플라즈마에서 읽힌다: on<이름>Changed 는 있는 속성만 받는다" "" "$bad"
#  2. qmllint: QtQuick 만 쓰는 파일(PocketopOps·PocketopMotion)은 경고 0. 플라즈마를 import 하는 파일은 그 모듈을 못 풀어 경고가 많아 1 로만 본다
if lint=$("$root/tools/ci/qmllint.sh" ${CI:+--install}); then
  for f in "$qml"/*.qml; do
    grep -q '^import org\.kde' "$f" && continue
    w=$("$lint" --json - "$f" 2>/dev/null | python3 -c 'import json,sys; print(" | ".join("%d: %s" % (w.get("line", 0), w["message"]) for x in json.load(sys.stdin)["files"] for w in x["warnings"]))')
    eq "위젯 QML 이 플라즈마에서 읽힌다: qmllint $(basename "$f") 경고 0" "" "$w"
  done
elif [[ -n ${CI:-} ]]; then
  echo "FAIL qmllint 를 갖추지 못함 (CI 에서는 위젯 QML 시험을 건너뛰지 않는다)"; fail=1
else
  echo "skip qmllint (없음: tools/ci/qmllint.sh --install 로 갖춘다)"
fi

# pocketop-bar-say (#421): open 은 연결 하나로 붙어 있다가 Pocketop 이 끊으면 끝남. 연결 칩은 목록 창을 연다 (보기만, #412 ②): 머신 고르기가 없다
say=$root/guest/rootfs/usr/local/lib/pocketop/pocketop-bar-say
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
eq "pocketop-bar-say: 머신 고르기(connect <머신>)는 없다 (2)" 2 "$(python3 "$say" connect dev 2>/dev/null; echo $?)"
eq "pocketop-bar-say: 모르는 창은 거절 (2)" 2 "$(XDG_RUNTIME_DIR=$tmp python3 "$say" open pick 2>/dev/null; echo $?)"
eq "pocketop-bar-say: 확장의 위젯 id 가 아니면 누름도 거절 (2)" 2 "$(XDG_RUNTIME_DIR=$tmp python3 "$say" press 'a/b;c' 2>/dev/null; echo $?)"
eq "main.qml 은 연결 칩과 앱이 창을 보낸 칩을 누르면 창을 연다 (확장의 칩은 누를 것이 있을 때)" 1 "$(grep -c 'readonly property bool opens: modelData.id === "connect" || !!(root.bar && root.bar.panels && root.bar.panels\[modelData.id\]) || modelData.press === true$' "$qml/main.qml")"
eq "main.qml·PocketopPopup 에 고르기(hover·rows·pick)가 없다" 0 "$(grep -cE 'hover|\.rows|pick\(|"connect " *\+' "$qml/main.qml" "$qml/PocketopPopup.qml" | awk -F: '{s+=$2} END {print s}')"
eq "Java 위젯 소식 받기가 open connect 를 받는다" 1 "$(grep -c '"connect"' "$root/android/app/src/main/java/io/github/gjaku1031/pocketop/DesktopBarLink.java")"
# 데스크탑의 터미널에서 붙은 머신을 Pocketop 이 받는지 (#412): 세션이 주는 POCKETOP_TERM = HerdrTarget.DESKTOP, parse 가 desktop 줄을 받음
herdr=$root/android/app/src/main/java/io/github/gjaku1031/pocketop/connect/HerdrTarget.java
eq "데스크탑의 POCKETOP_TERM = HerdrTarget.DESKTOP (#412)" "$(sed -n 's/.*String DESKTOP = "\([^"]*\)".*/\1/p' "$herdr")" \
  "$(sed -n 's/^export POCKETOP_TERM=\(.*\)$/\1/p' "$root/guest/assets/linux/pocketop-desktop.sh")"
eq "HerdrTarget.parse 가 데스크탑 줄을 받음 (#412)" 1 "$(grep -c 'f\[2\]\.equals(DESKTOP)' "$herdr")"
# 가짜 Pocketop: 첫 줄에 ok 로 답하고 끊는다 → open 은 곧 끝나야 한다 (창이 닫히면 Pocketop 이 그 연결을 끊는다)
python3 - "$tmp/pocketop-bar.sock" > "$tmp/server.out" <<'PY' &
import socket, sys
s = socket.socket(socket.AF_UNIX); s.bind(sys.argv[1]); s.listen(1); s.settimeout(5)
c, _ = s.accept(); print(c.recv(64).decode().strip(), flush=True); c.sendall(b"ok\n"); c.close()
PY
for _ in 1 2 3 4 5 6 7 8 9 10; do [[ -S $tmp/pocketop-bar.sock ]] && break; sleep 0.1; done
start=$SECONDS; XDG_RUNTIME_DIR=$tmp timeout 10 python3 "$say" open connect 7; rc=$?; wait
eq "pocketop-bar-say open: 연결 칩을 누르면 'open connect' 를 보내고 Pocketop 이 끊으면 끝남 (0)" "open connect 0 yes" "$(cat "$tmp/server.out") $rc $( (( SECONDS - start < 8 )) && echo yes)"

# 확장의 칩 (#144): main.qml 의 고르기(chips·fit)를 그대로 떼어 node 로 돌린다
if command -v node > /dev/null; then
  got=$(node - "$qml/main.qml" <<'JS'
const src = require("fs").readFileSync(process.argv[2], "utf8");
const filter = /readonly property var chips: !bar \? \[\] : (.*)$/m.exec(src)[1];
const take = name => { const i = src.indexOf("    function " + name + "("); const end = src.indexOf("\n    }\n", i), line = src.indexOf("\n", i); return src.slice(i, name === "chipsWidth" ? line : end + 6); };
const bar = { chips: [["connect", 50], ["a/x", 40, "start"], ["a/y", 40, "end"], ["b/z", 40, "end"], ["machine", 60], ["usage", 60], ["clock", 50]].map(([id, w, side]) => ({ id, w, side })), panels: { connect: {}, machine: {}, usage: {} } };
const run = (connectPart, avail) => new Function("bar", "connectPart", "chipGap", "edge", "avail", "const chips = " + filter + ";" + take("chipsWidth") + take("fit") + "return fit(avail).map(c => c.id).join(',');")(bar, connectPart, 6, 10, avail);
console.log([run(true, 400), run(true, 60), run(false, 900), run(false, 280), run(false, 200), run(false, 10)].join(" "));
JS
)
  eq "확장의 칩은 제자리에 서고, 좁으면 창이 있는 앱의 칩보다 먼저 빠진다" "connect,a/x connect a/y,b/z,machine,usage,clock a/y,machine,usage,clock machine,usage,clock clock" "$got"
fi

# 트레이에 알림만 (#486): 트레이를 다는 스크립트마다 notifyOnly 를 옮겨 적었다 (loadTemplate 으로 한 벌만 둘 수도 있지만 같음 시험이 더 싸다)
fn() { sed -n '/^ \* 트레이에 알림만/,/^}$/p' "$1"; }
for js in "$layout" "$layout2" "$tray"; do
  eq "$(basename "$js") 의 notifyOnly = pocketop-tray-notify.js 의 것" "$(fn "$notify")" "$(fn "$js")"
done
eq "notifyOnly 가 있음" 1 "$(fn "$notify" | grep -c '^function notifyOnly(tray) {$')"
# 클립보드 기능은 트레이 밖에서 (#486): 상태 위젯이 PocketopClipboard.qml 을 Loader 로 (비공개 모듈이라 못 읽어도 칩은 남게)
eq "main.qml 이 상태 위젯에서만 PocketopClipboard.qml 을 Loader 로 읽음" 1 "$(grep -c '^ *Loader { active: !root.connectPart && !root.deskPart; source: "PocketopClipboard.qml" }$' "$qml/main.qml")"
eq "PocketopClipboard.qml 이 Klipper 기록 모델·D-Bus 를 만듦" 2 "$(grep -cE '^ *Klipper\.(HistoryModel|KlipperInterface) \{\}$' "$qml/PocketopClipboard.qml")"
# 알림 종 색 = Pocketop 칩 글자색 (#486): 위 막대 아이콘은 패널 테마 색 [Colors:Window] ForegroundNormal 을 따른다
rgb=$(sed -n '/^\[Colors:Window\]$/,/^\[/s/^ForegroundNormal=//p' "$(dirname "$(dirname "$svg")")/colors")
IFS=, read -r r g b <<< "$rgb"
eq "패널 테마 Window 글자색 = Palette.TEXT = main.qml textColor" "$(pal TEXT) $(pal TEXT)" "$(printf '#%02x%02x%02x' "$r" "$g" "$b") $(qprop textColor "$qml/main.qml")"

# 진짜 plasmashell (#486, node 와 상관없이): 트레이 항목·notify-send·클립보드·종과 칩 사이 간격
if [[ ${1:-} == --plasma ]]; then "$root/tools/rootfs/plasma-container-test.sh" || fail=1; fi

if ! command -v node >/dev/null; then
  # CI 에서는 건너뛰지 않는다: build.yml 의 shellcheck job 이 setup-node 로 갖춘다
  if [[ -n ${CI:-} ]]; then echo "FAIL node 없음 (CI 에서는 배치 스크립트 시험을 건너뛰지 않는다)"; exit 1; fi
  echo "skip 배치 스크립트 돌리기 (node 없음)"
  exit $fail
fi

# 가짜 Plasma 스크립트 API: panels()·Panel·gridUnit·위젯 readConfig/writeConfig. 끝에 남은 패널을 JSON 으로
run() { # run <처음 패널 JSON> [스크립트 …]: 스크립트들을 차례로 돌린다 (기본 pocketop-mac-layout.js)
  local start=$1; shift
  node - "$start" "${@:-$layout}" <<'EOF'
const fs = require("fs");
const [start, ...scripts] = process.argv.slice(2);
const all = [];
let nextId = 1;
function widget(type, cfg, shortcut) {
  const w = { type, id: nextId++, cfg: cfg || {}, currentConfigGroup: [], globalShortcut: shortcut || "" };
  const at = () => w.currentConfigGroup.join("/");
  w.readConfig = (k) => w.cfg[(at() ? at() + "/" : "") + k];
  w.writeConfig = (k, v) => { w.cfg[(at() ? at() + "/" : "") + k] = v; };
  // 지금 무리 바로 아래 열쇠·무리 이름
  const under = () => Object.keys(w.cfg).filter((k) => !at() || k.startsWith(at() + "/")).map((k) => (at() ? k.slice(at().length + 1) : k));
  Object.defineProperty(w, "configKeys", { get: () => under().filter((k) => !k.includes("/")) });
  Object.defineProperty(w, "configGroups", { get: () => [...new Set(under().filter((k) => k.includes("/")).map((k) => k.split("/")[0]))] });
  return w;
}
function Panel(type) {
  this.type = type; this.ws = []; this.removed = false; this.location = "bottom"; this.hiding = "none";
  this.addWidget = (t) => { const w = widget(t); this.ws.push(w); return w; };
  this.widgets = (t) => this.ws.filter((w) => !t || w.type === t);
  this.height = 29; this.alignment = "left"; this.order = null; this.currentConfigGroup = [];
  this.readConfig = (k) => (this.currentConfigGroup.join("/") === "General" && k === "AppletOrder" ? this.order : undefined);
  this.writeConfig = (k, v) => { if (this.currentConfigGroup.join("/") === "General" && k === "AppletOrder") this.order = v; };
  this.remove = () => { this.removed = true; };
  all.push(this);
}
for (const p of JSON.parse(start)) {
  const panel = new Panel("org.kde.panel");
  panel.location = p.location;
  if (p.height) panel.height = p.height;
  for (const w of p.widgets) panel.ws.push(widget(w.type, w.cfg, w.shortcut));
  if (p.order) panel.order = p.order.map((i) => panel.ws[i].id).join(";");   // 보이는 차례 (위젯 목록의 번호)
}
const panels = () => all.filter((p) => !p.removed);
const gridUnit = 18;
const knownWidgetTypes = ["org.kde.plasma.clipboard", "org.kde.plasma.notifications", "org.kde.plasma.kickoff"];   // 설치된 위젯 (가짜)
for (const s of scripts) (0, eval)("(function () {" + fs.readFileSync(s, "utf8") + "\n})")();
console.log(JSON.stringify(panels().map((p) => ({
  location: p.location, hiding: p.hiding, floating: p.floating, lengthMode: p.lengthMode, height: p.height,
  widgets: p.ws.map((w) => w.type + (w.cfg["General/part"] ? ":" + w.cfg["General/part"] : "")), cfg: p.ws.map((w) => w.cfg),
  // 보이는 차례 (AppletOrder 를 따름, 없는 것은 뒤에 원래 차례로)
  shown: p.ws.slice().sort((a, b) => {
    const o = String(p.order || "").split(";"), r = (w) => (o.indexOf(String(w.id)) < 0 ? o.length + p.ws.indexOf(w) : o.indexOf(String(w.id)));
    return r(a) - r(b);
  }).map((w) => w.type + (w.cfg["General/part"] ? ":" + w.cfg["General/part"] : "")),
  shortcuts: p.ws.map((w) => w.globalShortcut), launchers: (p.ws.find((w) => w.type === "org.kde.plasma.icontasks") || { cfg: {} }).cfg["General/launchers"],
}))));
EOF
}
field() { python3 -c 'import json,sys; v=json.loads(sys.argv[1]); exec("print(" + sys.argv[2] + ")")' "$1" "$2"; }

# 팩 기본 배치: 아래 패널 하나 (작업 표시줄의 고정 아이콘은 쉼표로 이은 글)
out=$(run '[{"location":"bottom","widgets":[{"type":"org.kde.plasma.kickoff"},
  {"type":"org.kde.plasma.icontasks","cfg":{"General/launchers":"applications:org.kde.dolphin.desktop,applications:google-chrome.desktop"}},
  {"type":"org.kde.plasma.systemtray"}]}]')
eq "패널 둘: 위·왼쪽 (아래 패널 없음)" "top left" "$(field "$out" '" ".join(p["location"] for p in v)')"
eq "위 막대 위젯 차례 (KDE 시계 없음, #421)" "org.kde.plasma.kickoff io.github.gjaku1031.pocketop.bar:connect org.kde.plasma.appmenu org.kde.plasma.panelspacer org.kde.plasma.systemtray io.github.gjaku1031.pocketop.bar:status" \
  "$(field "$out" '" ".join(v[0]["widgets"])')"
eq "위 막대 높이 34" 34 "$(field "$out" 'v[0]["height"]')"
eq "위 막대는 늘 보이고 떠 있지 않음" "none False" "$(field "$out" 'v[0]["hiding"], v[0]["floating"]')"
eq "독: 자동 숨김·내용 길이·떠 있음" "autohide fit True" "$(field "$out" 'v[1]["hiding"], v[1]["lengthMode"], v[1]["floating"]')"
eq "독은 작업 표시줄 하나" "org.kde.plasma.icontasks" "$(field "$out" '" ".join(v[1]["widgets"])')"
eq "옛 고정 아이콘이 독으로" "applications:org.kde.dolphin.desktop applications:google-chrome.desktop" "$(field "$out" '" ".join(v[1]["launchers"])')"

# 패널이 여럿이고 고정 아이콘이 목록·겹침이면: 차례대로 한 번씩
out=$(run '[{"location":"bottom","widgets":[{"type":"org.kde.plasma.icontasks","cfg":{"General/launchers":["applications:a.desktop","applications:b.desktop"]}}]},
  {"location":"top","widgets":[{"type":"org.kde.plasma.taskmanager","cfg":{"General/launchers":"applications:b.desktop,applications:c.desktop"}}]}]')
eq "패널 여럿도 모두 지움" "top left" "$(field "$out" '" ".join(p["location"] for p in v)')"
eq "고정 아이콘 합치기 (겹침 한 번)" "applications:a.desktop applications:b.desktop applications:c.desktop" "$(field "$out" '" ".join(v[1]["launchers"])')"

# 빈 홈에서 팩의 droiddeck-text-editor.js 가 먼저 돈 경우: 기본 아래 패널의 작업 표시줄에 Kate 하나만 적혀 있다 → Pocketop 기본 넷
out=$(run '[{"location":"bottom","widgets":[{"type":"org.kde.plasma.kickoff"},
  {"type":"org.kde.plasma.icontasks","cfg":{"General/launchers":["applications:org.kde.kate.desktop"]}}]}]')
eq "Kate 만 있으면 Pocketop 기본 넷" \
  "applications:google-chrome.desktop applications:org.kde.dolphin.desktop applications:com.mitchellh.ghostty.desktop applications:systemsettings.desktop" \
  "$(field "$out" '" ".join(v[1]["launchers"])')"
eq "Kate 만 있을 때도 아래 패널 없음" "top left" "$(field "$out" '" ".join(p["location"] for p in v)')"
# Kate 와 다른 것이 함께 있으면 사용자가 고른 것이니 그대로
out=$(run '[{"location":"bottom","widgets":[{"type":"org.kde.plasma.icontasks","cfg":{"General/launchers":"applications:a.desktop,applications:org.kde.kate.desktop"}}]}]')
eq "Kate 와 다른 것이 있으면 그대로" "applications:a.desktop applications:org.kde.kate.desktop" "$(field "$out" '" ".join(v[1]["launchers"])')"

# 빈 설정(고정 아이콘 없음): Pocketop 기본 넷
out=$(run '[]')
eq "고정 아이콘이 없으면 Chrome·Dolphin·터미널·설정" \
  "applications:google-chrome.desktop applications:org.kde.dolphin.desktop applications:com.mitchellh.ghostty.desktop applications:systemsettings.desktop" \
  "$(field "$out" '" ".join(v[1]["launchers"])')"

# #418 배치가 이미 돈 홈 (#421 pocketop-mac-layout-2.js): 시계를 빼고 Pocketop 칩 둘을 새 자리에, 기본 높이면 34
old418='[{"location":"top","height":29,"widgets":[{"type":"org.kde.plasma.kickoff"},{"type":"org.kde.plasma.appmenu"},{"type":"org.kde.plasma.panelspacer"},
  {"type":"io.github.gjaku1031.pocketop.bar"},{"type":"org.kde.plasma.systemtray"},{"type":"org.kde.plasma.digitalclock"}]},{"location":"left","widgets":[{"type":"org.kde.plasma.icontasks"}]}]'
out=$(run "$old418" "$layout2")
top='[p for p in v if p["location"]=="top"][0]'
eq "#418 홈 → 새 차례" "org.kde.plasma.kickoff io.github.gjaku1031.pocketop.bar:connect org.kde.plasma.appmenu org.kde.plasma.panelspacer org.kde.plasma.systemtray io.github.gjaku1031.pocketop.bar:status" \
  "$(field "$out" '" ".join('"$top"'["widgets"])')"
eq "#418 홈 → 기본 높이는 34" 34 "$(field "$out" "$top"'["height"]')"
eq "#418 홈 → 독은 그대로" "org.kde.plasma.icontasks" "$(field "$out" '" ".join([p for p in v if p["location"]=="left"][0]["widgets"])')"
eq "#418 홈 → 새 패널을 먼저 만들고 옛 패널을 지움 (위 막대 하나)" 1 "$(field "$out" 'len([p for p in v if p["location"]=="top"])')"
# 사용자가 바꾼 것: 보이는 차례(AppletOrder), 같은 종류 둘, 위젯 설정·단축키, 트레이 설정(옮기지 않음), 높이
custom='[{"location":"top","height":40,"order":[1,0,2,3,4,5,6],"widgets":[{"type":"org.kde.plasma.kickoff","cfg":{"General/icon":"my-icon","General/sub/x":"1"},"shortcut":"Alt+F1"},
  {"type":"org.kde.plasma.pager"},{"type":"org.kde.plasma.panelspacer"},{"type":"io.github.gjaku1031.pocketop.bar"},{"type":"org.kde.plasma.panelspacer"},
  {"type":"org.kde.plasma.systemtray","cfg":{"SystrayContainmentId":"9"}},{"type":"org.kde.plasma.digitalclock"}]}]'
out=$(run "$custom" "$layout2")
eq "보이는 차례·같은 종류 둘을 지킴, 연결 칩은 시작 메뉴 뒤" "org.kde.plasma.pager org.kde.plasma.kickoff io.github.gjaku1031.pocketop.bar:connect org.kde.plasma.panelspacer org.kde.plasma.panelspacer org.kde.plasma.systemtray io.github.gjaku1031.pocketop.bar:status" \
  "$(field "$out" '" ".join(v[0]["widgets"])')"
eq "위젯 설정(아래 무리까지)·단축키 옮김" "my-icon 1 Alt+F1" "$(field "$out" 'v[0]["cfg"][1]["General/icon"], v[0]["cfg"][1]["General/sub/x"], v[0]["shortcuts"][1]')"
eq "트레이 설정은 옮기지 않음 (옛 패널과 지워질 안쪽 컨테이너를 가리킴)" "None" "$(field "$out" 'v[0]["cfg"][5].get("SystrayContainmentId")')"
eq "바꾼 높이는 그대로" 40 "$(field "$out" 'v[0]["height"]')"
# 사용자가 Pocketop 위젯을 지웠으면: 손대지 않는다 (KDE 시계도 남김)
out=$(run '[{"location":"top","height":29,"widgets":[{"type":"org.kde.plasma.kickoff"},{"type":"org.kde.plasma.systemtray"},{"type":"org.kde.plasma.digitalclock"}]}]' "$layout2")
eq "Pocketop 위젯을 지운 홈: 그대로 (KDE 시계 남김)" "org.kde.plasma.kickoff org.kde.plasma.systemtray org.kde.plasma.digitalclock 29" "$(field "$out" '" ".join(v[0]["widgets"]), v[0]["height"]')"
# 빈 홈: 두 스크립트가 어느 차례로 돌아도 같은 새 배치 (Plasma 는 갱신 스크립트를 이름 차례로 돌리지 않는다)
a=$(run '[]' "$layout" "$layout2"); b=$(run '[]' "$layout2" "$layout")
eq "빈 홈: 차례와 상관없이 같은 배치" "$(field "$a" 'v[0]["widgets"]')" "$(field "$b" 'v[0]["widgets"]')"

# 트레이가 없는 홈 (#449: 데스크탑 알림은 트레이 안 알림 위젯이 맡는다). 12-07 폰 홈이 이 모양이었다
notray='[{"location":"top","height":34,"widgets":[{"type":"org.kde.plasma.kickoff"},{"type":"io.github.gjaku1031.pocketop.bar","cfg":{"General/part":"connect"}},
  {"type":"org.kde.plasma.appmenu"},{"type":"org.kde.plasma.panelspacer"},{"type":"io.github.gjaku1031.pocketop.bar","cfg":{"General/part":"status"}}]},{"location":"left","widgets":[{"type":"org.kde.plasma.icontasks"}]}]'
out=$(run "$notray" "$tray")
eq "트레이 없는 홈: 트레이를 Pocketop 상태 칩 바로 앞에 (#449)" "org.kde.plasma.kickoff io.github.gjaku1031.pocketop.bar:connect org.kde.plasma.appmenu org.kde.plasma.panelspacer org.kde.plasma.systemtray io.github.gjaku1031.pocketop.bar:status" \
  "$(field "$out" '" ".join(v[0]["shown"])')"
eq "트레이 없는 홈: 독은 그대로" "org.kde.plasma.icontasks" "$(field "$out" '" ".join(v[1]["widgets"])')"
# 사용자가 차례를 바꾼 위 막대: 그 차례를 지키고 상태 칩 앞에만 끼운다
out=$(run '[{"location":"top","order":[2,0,1],"widgets":[{"type":"org.kde.plasma.kickoff"},{"type":"io.github.gjaku1031.pocketop.bar","cfg":{"General/part":"status"}},{"type":"org.kde.plasma.pager"}]}]' "$tray")
eq "트레이 없는 홈: 바꾼 차례를 지키고 상태 칩 앞에" "org.kde.plasma.pager org.kde.plasma.kickoff org.kde.plasma.systemtray io.github.gjaku1031.pocketop.bar:status" "$(field "$out" '" ".join(v[0]["shown"])')"
# 상태 칩이 없으면 끝에
out=$(run '[{"location":"top","widgets":[{"type":"org.kde.plasma.kickoff"},{"type":"io.github.gjaku1031.pocketop.bar"}]}]' "$tray")
eq "트레이 없는 홈: 상태 칩이 없으면 끝에" "org.kde.plasma.kickoff io.github.gjaku1031.pocketop.bar org.kde.plasma.systemtray" "$(field "$out" '" ".join(v[0]["shown"])')"
# 어느 패널에든 트레이가 있으면 아무것도 하지 않는다 (독에 옮긴 것도)
out=$(run '[{"location":"top","widgets":[{"type":"io.github.gjaku1031.pocketop.bar","cfg":{"General/part":"status"}}]},{"location":"left","widgets":[{"type":"org.kde.plasma.systemtray"}]}]' "$tray")
eq "트레이가 어디든 있으면 그대로" "io.github.gjaku1031.pocketop.bar:status|org.kde.plasma.systemtray" "$(field "$out" '"|".join(" ".join(p["widgets"]) for p in v)')"
# Pocketop 위젯을 지운 위 막대(사용자가 바꾼 홈)는 손대지 않는다
out=$(run '[{"location":"top","widgets":[{"type":"org.kde.plasma.kickoff"},{"type":"org.kde.plasma.digitalclock"}]}]' "$tray")
eq "Pocketop 위젯 없는 위 막대: 그대로" "org.kde.plasma.kickoff org.kde.plasma.digitalclock" "$(field "$out" '" ".join(v[0]["widgets"])')"
# 빈 홈에서 배치 스크립트들과 어느 차례로 돌아도 트레이는 하나 (기본 아래 패널·#418 배치가 이미 트레이를 단다)
for order in "$tray $layout $layout2" "$layout $tray $layout2" "$layout $layout2 $tray"; do
  # shellcheck disable=SC2086  # 스크립트 경로 셋을 나눠 넘긴다
  out=$(run '[{"location":"bottom","widgets":[{"type":"org.kde.plasma.kickoff"},{"type":"org.kde.plasma.systemtray"}]}]' $order)
  eq "빈 홈 ($(for f in $order; do basename "$f" .js; done | tr '\n' ' ')): 트레이 하나" 1 "$(field "$out" 'sum(" ".join(p["widgets"]).split().count("org.kde.plasma.systemtray") for p in v)')"
done

# 바탕화면 단색 (#489): 가짜 desktops() 에 pocketop-wallpaper.js 를 돌려 바탕화면마다 [플러그인, 그림, 색] 을 본다
wp() { # wp <바탕화면 JSON: [{"plugin":…, "image":…}]>
  node - "$1" "$wallpaper" <<'EOF'
const fs = require("fs");
const [start, script] = process.argv.slice(2);
const ds = JSON.parse(start).map((x) => {
  const cfg = {}; if (x.image !== undefined) cfg["Wallpaper/org.kde.image/General/Image"] = x.image;
  const d = { wallpaperPlugin: x.plugin, currentConfigGroup: [], cfg };
  const at = (k) => d.currentConfigGroup.concat(k).join("/");
  d.readConfig = (k) => d.cfg[at(k)];
  d.writeConfig = (k, v) => { d.cfg[at(k)] = v; };
  return d;
});
const desktops = () => ds;
(0, eval)("(function () {" + fs.readFileSync(script, "utf8") + "\n})")();
console.log(ds.map((d) => [d.wallpaperPlugin, d.cfg["Wallpaper/org.kde.image/General/Image"] || "", d.cfg["Wallpaper/org.kde.color/General/Color"] || ""].join(" ")).join("|"));
EOF
}
eq "바탕화면: 기본 그림 KubuntuBlack → 단색 ghostty 배경 (#489)" "org.kde.color file:///usr/share/wallpapers/KubuntuBlack/ $wcol" \
  "$(wp '[{"plugin":"org.kde.image","image":"file:///usr/share/wallpapers/KubuntuBlack/"}]')"
eq "바탕화면: 그림이 비었으면(기본값) 단색" "org.kde.color  $wcol" "$(wp '[{"plugin":"org.kde.image"}]')"
eq "바탕화면: 사용자가 고른 그림·다른 플러그인은 그대로, 바탕화면마다 따로" \
  "org.kde.image file:///home/ubuntu/cat.png |org.kde.slideshow  |org.kde.color /usr/share/wallpapers/KubuntuBlack $wcol" \
  "$(wp '[{"plugin":"org.kde.image","image":"file:///home/ubuntu/cat.png"},{"plugin":"org.kde.slideshow"},{"plugin":"org.kde.image","image":"/usr/share/wallpapers/KubuntuBlack"}]')"

# 트레이에 알림만 (#486): 클립보드·밝기 등 KDE 기본 항목은 끄고 알림 종은 늘 보이게. knownItems 는 설치된 위젯 전부 (기본 항목을 다시 켜지 않게)
NOTIFY=org.kde.plasma.notifications
# 패널마다 트레이 설정 (extraItems/shownItems/hiddenItems/knownItems 를 | 로, 트레이마다 공백으로)
trays='"|".join(" ".join("/".join(",".join(c.get("General/" + k) or []) for k in ("extraItems", "shownItems", "hiddenItems", "knownItems")) for t, c in zip(p["widgets"], p["cfg"]) if t == "org.kde.plasma.systemtray") for p in v)'
only="$NOTIFY/$NOTIFY//org.kde.plasma.clipboard,$NOTIFY,org.kde.plasma.kickoff"
withtray='[{"location":"top","widgets":[{"type":"org.kde.plasma.kickoff"},{"type":"org.kde.plasma.systemtray","cfg":{"General/extraItems":["org.kde.plasma.clipboard","'$NOTIFY'"],"General/hiddenItems":["org.kde.plasma.clipboard"]}},
  {"type":"io.github.gjaku1031.pocketop.bar","cfg":{"General/part":"status"}}]},{"location":"left","widgets":[{"type":"org.kde.plasma.icontasks"}]}]'
out=$(run "$withtray" "$notify")
eq "트레이가 있던 홈: 알림만, 종은 늘 보임 (#486)" "$only|" "$(field "$out" "$trays")"
eq "트레이가 있던 홈: 위젯·차례는 그대로" "org.kde.plasma.kickoff org.kde.plasma.systemtray io.github.gjaku1031.pocketop.bar:status" "$(field "$out" '" ".join(v[0]["shown"])')"
out=$(run '[{"location":"top","widgets":[{"type":"org.kde.plasma.systemtray","cfg":{"General/extraItems":["org.kde.plasma.clipboard"]}}]}]' "$notify")
eq "Pocketop 위젯 없는 위 막대의 트레이: 그대로" "org.kde.plasma.clipboard///" "$(field "$out" "$trays")"
out=$(run "$notray" "$tray")
eq "트레이를 다시 단 홈 (pocketop-tray.js): 알림만" "$only|" "$(field "$out" "$trays")"
out=$(run "$old418" "$layout2")
eq "#418 홈 → 새 배치 (pocketop-mac-layout-2.js): 알림만" "$only" "$(field "$out" "$trays" | tr -d '|')"
# 빈 홈: 네 스크립트가 어느 차례로 돌아도 트레이는 하나, 알림만 (Plasma 는 이름 차례로 돌리지 않는다: 알림만 스크립트가 배치보다 먼저 돌 수 있다)
empty='[{"location":"bottom","widgets":[{"type":"org.kde.plasma.kickoff"},{"type":"org.kde.plasma.systemtray"}]}]'
for order in "$notify $layout $layout2 $tray" "$layout $notify $layout2 $tray" "$tray $layout2 $layout $notify" "$layout2 $tray $notify $layout"; do
  # shellcheck disable=SC2086  # 스크립트 경로 넷을 나눠 넘긴다
  out=$(run "$empty" $order)
  eq "빈 홈 ($(for f in $order; do basename "$f" .js; done | tr '\n' ' ')): 트레이 하나, 알림만" "$only" "$(field "$out" "$trays" | tr -d '|')"
done
exit $fail
