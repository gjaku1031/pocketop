#!/bin/bash
# 데스크탑 위 막대 위젯 시험 (#421): 진짜 Plasma 없이 1초. 위젯과 패널 테마는 확장 starter 의 것이다 (앱 안의 손질은 0.5.5 에서 뺐다, #187).
#  1. 이어진 이름이 서로 맞는지: 값 파일·소켓 이름(Java DesktopBar ↔ main.qml·pocketop-bar-say),
#     글꼴 자리(Java GuestScripts.FONTS ↔ main.qml), pocketop-desktop 이 file:// 읽기를 켜는지 (QML_XHR_ALLOW_FILE_READ)
#  2. 모니터 상단 바와 같은 값인지 (#421 B1): QML·패널 테마의 색·크기 상수 ↔ android ui/Palette·TopBarLayout
#  3. 위젯 QML 이 플라즈마에서 읽히는지 (#422, qmllint), pocketop-bar-say, 확장의 칩 고르기 (node 가 없으면 그 부분만 건너뛴다)
# 진짜 plasmashell 로 보는 것은 tools/rootfs/plasma-container/starter.sh (theme-plasma-test.sh). 그 밖의 확인은 docs/DEBUGGING.md
# usage: tools/rootfs/mac-desktop-test.sh
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
plasmoid=$root/extensions/starter/plasmoid
theme=$root/extensions/starter/theme
ui=$root/android/app/src/main/java/io/github/gjaku1031/pocketop/ui
java=$ui/DesktopBar.java
qml=$plasmoid/contents/ui
fail=0
eq() { # eq <이름> <기대> <실제>
  if [[ $2 == "$3" ]]; then printf 'ok   %s\n' "$1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$2" "$3"; fail=1; fi
}

id=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["KPlugin"]["Id"])' "$plasmoid/metadata.json")
eq "위젯 id = 폴더 이름" io.github.gjaku1031.pocketop.bar "$id"
file=$(sed -n 's/.*String FILE = "\([^"]*\)".*/\1/p' "$java")
eq "main.qml 이 Java 가 쓰는 파일을 읽음" 1 "$(grep -c "file:///run/pocketop/$file\"" "$qml/main.qml")"
sock=$(sed -n 's/.*String SOCKET = "\([^"]*\)".*/\1/p' "$java")
eq "pocketop-bar-say 가 Java 가 여는 소켓에 붙음" 1 "$(grep -c "\"$sock\"" "$root/guest/rootfs/usr/local/lib/pocketop/pocketop-bar-say")"
say=$(sed -n 's/.*property string say: "\([^"]*\)".*/\1/p' "$qml/main.qml")
eq "main.qml 이 부르는 pocketop-bar-say 가 저장소에 있고 실행 권한" yes "$([[ -x $root/guest/rootfs$say ]] && echo yes)"
fonts=$(sed -n 's/.*String FONTS = "\([^"]*\)".*/\1/p' "$root/android/app/src/main/java/io/github/gjaku1031/pocketop/guest/GuestScripts.java")
eq "main.qml 이 Pocketop 이 넣는 글꼴 자리에서 Pretendard 셋을 읽음" 3 "$(grep -c "file:///$fonts/Pretendard-\(Regular\|Medium\|Bold\)\.otf" "$qml/main.qml")"
eq "pocketop-desktop 이 file:// 읽기를 켬" 1 "$(grep -c '^export QML_XHR_ALLOW_FILE_READ=1$' "$root/guest/assets/linux/pocketop-desktop.sh")"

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
svg=$theme/widgets/panel-background.svg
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
eq "Java 위젯 소식 받기는 확장의 위젯 id(빗금)만 연다 (#187)" 1 "$(grep -c "want.indexOf('/') < 0" "$root/android/app/src/main/java/io/github/gjaku1031/pocketop/DesktopBarLink.java")"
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

# 클립보드 기능은 트레이 밖에서 (#486): 상태 위젯이 PocketopClipboard.qml 을 Loader 로 (비공개 모듈이라 못 읽어도 칩은 남게)
eq "main.qml 이 상태 위젯에서만 PocketopClipboard.qml 을 Loader 로 읽음" 1 "$(grep -c '^ *Loader { active: !root.connectPart && !root.deskPart; source: "PocketopClipboard.qml" }$' "$qml/main.qml")"
eq "PocketopClipboard.qml 이 Klipper 기록 모델·D-Bus 를 만듦" 2 "$(grep -cE '^ *Klipper\.(HistoryModel|KlipperInterface) \{\}$' "$qml/PocketopClipboard.qml")"
# 알림 종 색 = Pocketop 칩 글자색 (#486): 위 막대 아이콘은 패널 테마 색 [Colors:Window] ForegroundNormal 을 따른다
rgb=$(sed -n '/^\[Colors:Window\]$/,/^\[/s/^ForegroundNormal=//p' "$(dirname "$(dirname "$svg")")/colors")
IFS=, read -r r g b <<< "$rgb"
eq "패널 테마 Window 글자색 = Palette.TEXT = main.qml textColor" "$(pal TEXT) $(pal TEXT)" "$(printf '#%02x%02x%02x' "$r" "$g" "$b") $(qprop textColor "$qml/main.qml")"

exit $fail
