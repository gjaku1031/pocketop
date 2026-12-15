#!/bin/bash
# 컨테이너 안 (tools/rootfs/desktop-ext-test.sh desk 가 부른다): 스타터의 위젯을 바탕에 놓으면 카드를 그리고,
# 창에 다 가려졌는지를 앱에 알린다 (#160, 규격 3.6 의 desktop). 앱 대신 값 파일을 쓰고 pocketop-bar-say 가 받은 말을 적는다. 줄마다 ok 나 FAIL
set -u
export HOME=/root XDG_RUNTIME_DIR=/tmp/xdg LANG=C.UTF-8 XDG_CURRENT_DESKTOP=KDE XDG_MENU_PREFIX=plasma- QML_XHR_ALLOW_FILE_READ=1
export WAYLAND_DISPLAY=wayland-5 QT_QPA_PLATFORM=wayland GDK_BACKEND=wayland
if [ "${1:-}" != in ]; then
  mkdir -p ~/.config "$XDG_RUNTIME_DIR" /run/pocketop /usr/local/lib/pocketop; chmod 700 "$XDG_RUNTIME_DIR"
  echo seen > /tmp/app; echo 1 > /tmp/cards
  # shellcheck disable=SC2016  # 만드는 스크립트가 푼다
  printf '#!/bin/bash\necho "$*" >> /out/said\n[ "$1" != desk ] || echo "$2" > /tmp/app\n[ "$1" != open ] || sleep 30\n' > /usr/local/lib/pocketop/pocketop-bar-say
  chmod +x /usr/local/lib/pocketop/pocketop-bar-say; : > /out/said
  python3 - <<'PY' &
import copy, json, os, time
card = {"id": "ssh/link", "w": 300, "h": 90, "press": True, "ops": [["r", 0, 0, 300, 90, 12, "#1e1e2e"], ["r", 14, 40, 286, 48, 4, "#313244"]]}
panel = {"w": 340, "h": 120, "at": 0, "ops": [["r", 0, 0, 340, 120, 12, "#313244"]]}
def cards():   # /tmp/cards = 카드의 수
    out = []
    for i in range(int(open("/tmp/cards").read())):
        c = copy.deepcopy(card)
        c["id"] = "ssh/link" if not i else "ssh/w%d" % i
        out.append(c)
    return out
while True:
    seen = open("/tmp/app").read().strip() != "covered"
    with open("/run/pocketop/new", "w") as f:
        json.dump({"v": 2, "at": int(time.time() * 1000), "zone": [0, 0, 0], "chips": [], "panels": {"ssh/link": panel}, "desk": {"seen": seen, "cards": cards()}}, f)
    os.replace("/run/pocketop/new", "/run/pocketop/pocketop-bar.json")
    time.sleep(1)
PY
  dbus-run-session -- bash "$0" in
  chmod -R a+rwX /out
  exit
fi
# shellcheck source=tools/rootfs/plasma-container/desktop-lib.sh
. /pocketop/desktop-lib.sh
said() { tail -n 1 /out/said; }
now() { [ "$(said)" = "$1" ]; }
tells() { until_ 8 now "$1"; said; }   # 바뀐 뒤의 마지막 말
each() { kjs "workspace.stackingOrder.filter(w => w.normalWindow).forEach(w => { $1 });"; }
peek() { qdbus6 org.kde.kglobalaccel /component/kwin invokeShortcut "Show Desktop"; }

run starter install ./install.sh; up
qdbus6 org.kde.plasmashell /PlasmaShell org.kde.PlasmaShell.evaluateScript 'desktops()[0].addWidget("io.github.gjaku1031.pocketop.bar", 400, 100, 320, 280)' > /dev/null
sleep 6
eq "배치 파일에서 바탕은 formfactor=0 이다 (앱의 DesktopBarWidget 이 읽는다)" "0" \
  "$(awk -F'[][]' '/^\[/ { at=$0; c=$4 } /^formfactor=/ && at == "[Containments][" c "]" { f[c]=substr($0, 12) } /^plugin=io.github.gjaku1031.pocketop.bar$/ { print f[c] }' ~/.config/plasma-org.kde.plasma.desktop-appletsrc)"
eq "QML 이 다 읽혔다" "" "$(grep 'pocketop.bar' /out/plasmashell.log | grep -v 'Cannot load font')"
eq "창이 없으면 알릴 것이 없다" "" "$(said)"
konsole > /dev/null 2>&1 &
until_ 15 has_win konsole; sleep 3; eq "작은 창은 가린 것이 아니다" "" "$(said)"
each 'w.setMaximize(true, true);'; eq "최대화하면 가렸다" "desk covered" "$(tells 'desk covered')"
peek; eq "바탕 보기를 켜면 보인다" "desk seen" "$(tells 'desk seen')"
peek; eq "끄면 다시 가렸다" "desk covered" "$(tells 'desk covered')"
each 'w.minimized = true;'; eq "내리면 보인다" "desk seen" "$(tells 'desk seen')"
each 'w.minimized = false; w.setMaximize(false, false); w.fullScreen = true;'; eq "전체 화면이면 가렸다" "desk covered" "$(tells 'desk covered')"
n=$(wc -l < /out/said); sleep 20; eq "그대로면 다시 알리지 않는다" "$n" "$(wc -l < /out/said)"
echo seen > /tmp/app; sleep 17; eq "앱이 다시 떠 잊었으면 다시 알린다" "desk covered $((n + 1))" "$(said) $(wc -l < /out/said)"
pkill konsole; eq "닫으면 보인다" "desk seen" "$(tells 'desk seen')"

# 키: 사람이 크기를 바꾸기 전까지 카드에 맞춰 는다. 카드 하나가 90, 사이가 10
high() { qdbus6 org.kde.plasmashell /PlasmaShell org.kde.PlasmaShell.evaluateScript 'var w = desktops()[0].widgets("io.github.gjaku1031.pocketop.bar")[0]; w.currentConfigGroup = ["General"]; print(w.readConfig("deskHeight", 0))'; }
edit() { qdbus6 org.kde.plasmashell /PlasmaShell org.freedesktop.DBus.Properties.Set org.kde.PlasmaShell editMode "$1" > /dev/null; sleep 2; }
fits() { [ "$1" -ge "$2" ] && [ "$1" -lt "$(($2 + 20))" ] && echo yes; }   # 바탕이 제 격자에 맞춰 조금 키운다
echo 4 > /tmp/cards; sleep 4; h=$(high); eq "카드가 늘면 키도 는다 ($h)" yes "$(fits "$h" 390)"
echo 2 > /tmp/cards; sleep 4; eq "줄어도 키는 그대로다" "$h" "$(high)"
edit true; edit false; eq "편집만 했다 나오면 그대로 맞춘다" "$h" "$(high)"
echo 5 > /tmp/cards; sleep 4; h=$(high); eq "그 뒤로도 카드가 늘면 는다 ($h)" yes "$(fits "$h" 490)"
echo 4 > /tmp/cards; sleep 2; edit true; sleep 2
# 편집 모드에서는 바탕이 줄어 보인다 (0.834 배, 왼쪽 위가 85 52): 400 100 에 놓은 320 폭 위젯의 오른쪽 아래 손잡이
read -r x y < <(awk -v h="$h" 'BEGIN { print 85 + 720 * 0.834, 52 + (96 + h) * 0.834 }')
# 손잡이는 가리켜야 나와서 흉내가 이따금 못 잡는다: 편집 중에 크기가 정말 줄 때까지만 다시 끈다
tall() { qdbus6 org.kde.plasmashell /PlasmaShell org.kde.PlasmaShell.evaluateScript 'print(Math.round(desktops()[0].widgets("io.github.gjaku1031.pocketop.bar")[0].geometry.height))'; }
for _ in 1 2 3 4 5; do
  python3 /pocketop/press.py drag "$x" "$y" "$x" "$(awk -v y="$y" 'BEGIN { print y - 120 }')"; sleep 1
  t=$(tall); [ "$t" -ge "$h" ] || break
done
eq "편집 모드에서 손잡이로 줄였다 ($h → $t)" yes "$([ "$t" -lt "$h" ] && echo yes)"; edit false
eq "사람이 줄이면 사람의 것이다" "-1" "$(high)"
echo 20 > /tmp/cards; sleep 4; eq "그 뒤로는 카드가 늘어도 건드리지 않는다" "-1" "$(high)"
eq "줄인 키가 그대로다" "$t" "$(tall)"
eq "그동안 QML 이 탈 나지 않았다" "" "$(grep 'pocketop.bar' /out/plasmashell.log | grep -v 'Cannot load font')"
down
echo "끝까지 돌았음"
