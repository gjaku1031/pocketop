#!/bin/bash
# 컨테이너 안 (tools/rootfs/desktop-ext-test.sh desk 가 부른다): 확장 topbar-chips 의 위젯을 바탕에 놓으면 카드를 그리고,
# 창에 다 가려졌는지를 앱에 알린다 (#160, 규격 3.6 의 desktop). 앱 대신 값 파일을 쓰고 deck-bar-say 가 받은 말을 적는다. 줄마다 ok 나 FAIL
set -u
export HOME=/root XDG_RUNTIME_DIR=/tmp/xdg LANG=C.UTF-8 XDG_CURRENT_DESKTOP=KDE XDG_MENU_PREFIX=plasma- QML_XHR_ALLOW_FILE_READ=1
export WAYLAND_DISPLAY=wayland-5 QT_QPA_PLATFORM=wayland GDK_BACKEND=wayland
if [ "${1:-}" != in ]; then
  mkdir -p ~/.config "$XDG_RUNTIME_DIR" /run/deck /usr/local/lib/deck; chmod 700 "$XDG_RUNTIME_DIR"
  echo seen > /tmp/app
  # shellcheck disable=SC2016  # 만드는 스크립트가 푼다
  printf '#!/bin/bash\necho "$*" >> /out/said\n[ "$1" != desk ] || echo "$2" > /tmp/app\n[ "$1" != open ] || sleep 30\n' > /usr/local/lib/deck/deck-bar-say
  chmod +x /usr/local/lib/deck/deck-bar-say; : > /out/said
  python3 - <<'PY' &
import json, os, time
card = {"id": "ssh/link", "w": 300, "h": 90, "press": True, "ops": [["r", 0, 0, 300, 90, 12, "#1e1e2e"], ["r", 14, 40, 286, 48, 4, "#313244"]]}
panel = {"w": 340, "h": 120, "at": 0, "ops": [["r", 0, 0, 340, 120, 12, "#313244"]]}
while True:
    seen = open("/tmp/app").read().strip() != "covered"
    with open("/run/deck/new", "w") as f:
        json.dump({"v": 2, "at": int(time.time() * 1000), "zone": [0, 0, 0], "chips": [], "panels": {"ssh/link": panel}, "desk": {"seen": seen, "cards": [card]}}, f)
    os.replace("/run/deck/new", "/run/deck/deck-bar.json")
    time.sleep(1)
PY
  dbus-run-session -- bash "$0" in
  chmod -R a+rwX /out
  exit
fi
# shellcheck source=tools/rootfs/plasma-container/desktop-lib.sh
. /deck/desktop-lib.sh
said() { tail -n 1 /out/said; }
now() { [ "$(said)" = "$1" ]; }
tells() { until_ 8 now "$1"; said; }   # 바뀐 뒤의 마지막 말
each() { kjs "workspace.stackingOrder.filter(w => w.normalWindow).forEach(w => { $1 });"; }
peek() { qdbus6 org.kde.kglobalaccel /component/kwin invokeShortcut "Show Desktop"; }

run topbar-chips install ./install.sh; up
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
down
echo "끝까지 돌았음"
