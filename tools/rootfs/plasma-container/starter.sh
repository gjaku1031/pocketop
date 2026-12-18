#!/bin/bash
# 컨테이너 안 (tools/rootfs/starter-test.sh 가 부른다): /ext 의 스타터를 깔고 지운다. 결과는 /out/result.txt 에 열쇠=값 줄
set -u
export HOME=/root XDG_RUNTIME_DIR=/tmp/xdg LANG=C.UTF-8 XDG_CURRENT_DESKTOP=KDE XDG_MENU_PREFIX=plasma-
if [ "${1:-}" != in ]; then
  mkdir -p ~/.config "$XDG_RUNTIME_DIR"; chmod 700 "$XDG_RUNTIME_DIR"
  Xvfb :1 -screen 0 1280x800x24 > /dev/null 2>&1 &
  for _ in $(seq 50); do [ -S /tmp/.X11-unix/X1 ] && break; sleep 0.1; done
  # 화면 변수는 세션 밖에서: D-Bus 가 띄우는 kactivitymanagerd 도 받아야 plasmashell 이 막대를 읽는다
  DISPLAY=:1 QT_QPA_PLATFORM=xcb QML_XHR_ALLOW_FILE_READ=1 dbus-run-session -- bash "$0" in
  chmod -R a+rwX /out
  exit
fi
printf '%s\n' "$DBUS_SESSION_BUS_ADDRESS" > "$XDG_RUNTIME_DIR/pocketop-session-bus"
export -p > "$XDG_RUNTIME_DIR/pocketop-session-env"
R=/out/result.txt
# 엔진처럼 permissions.apt 를 먼저 깐다: 스타터의 Chrome 은 Google 저장소를 https 로 읽는다 (받기에 네트워크와 arm64 가 필요하다)
apt-get update -qq > /dev/null 2>&1; apt-get install -y -qq --no-install-recommends ca-certificates > /dev/null 2>&1
KEPT=(plasma-org.kde.plasma.desktop-appletsrc plasmashellrc plasmarc)
say() { echo "$1=$2" >> $R; }
js() { qdbus6 org.kde.plasmashell /PlasmaShell org.kde.PlasmaShell.evaluateScript "$1"; }
# 앱의 지킴이처럼: 없으면 다시 띄운다
up() { pgrep -x plasmashell > /dev/null || setsid plasmashell --no-respawn >> /out/plasmashell.log 2>&1 &
  for _ in $(seq 60); do [ "$(qdbus6 org.freedesktop.DBus / org.freedesktop.DBus.NameHasOwner org.kde.plasmashell)" = true ] && break; sleep 0.5; done
  sleep 4; }
down() { pkill -x plasmashell; while pgrep -x plasmashell > /dev/null; do sleep 0.2; done; }
# 확장의 프로그램을 엔진과 같은 환경으로 (규격 4.2)
run() { # run <확장> <때> <명령…>
  local id=$1 action=$2; shift 2
  mkdir -p "$HOME/.config/pocketop/ext/$id" "$HOME/.local/state/pocketop/ext/$id"
  (cd "/ext/$id" && env POCKETOP_EXT_ID="$id" POCKETOP_EXT_DIR="/ext/$id" POCKETOP_EXT_CONFIG="$HOME/.config/pocketop/ext/$id" \
    POCKETOP_EXT_STATE="$HOME/.local/state/pocketop/ext/$id" POCKETOP_DESKTOP_UP=1 POCKETOP_ACTION="$action" PATH="/ext/$id/bin:$PATH" "$@")
}
layout() { js 'print(panels().map(function (p) {
  return p.location + ":" + p.widgets().map(function (w) { w.currentConfigGroup = ["General"]; return w.type === "io.github.gjaku1031.pocketop.bar" ? w.readConfig("part") : w.type; }).join(",");
}).sort().reverse().join(" "))'; }
dock() { js "panels().forEach(function (p) { if (p.location === 'left') { var t = p.widgets('org.kde.plasma.icontasks')[0]; t.currentConfigGroup = ['General']; print($1); } })"; }
bar() { js 'panels().forEach(function (p) { if (p.location === "top") print(p.height); })'; }
# 앱처럼 막대의 값을 쓴다: 칩마다 <id>:<색>, 폭 36. red·lime 칩의 왼쪽 끝 x (없으면 -)
chips() { mkdir -p /run/pocketop; python3 - "$@" <<'PY'
import json, os, sys, time
chips = [{"id": i, "w": 36, "tip": None, "ops": [["r", 0, 4, 36, 30, 7, c]]} for i, c in (a.split(":") for a in sys.argv[1:])]
with open("/run/pocketop/new", "w") as f:
    json.dump({"at": int(time.time() * 1000), "v": 2, "zone": [0, 0, 0], "days": list("일월화수목금토"), "chips": chips, "panels": {}}, f)
os.rename("/run/pocketop/new", "/run/pocketop/pocketop-bar.json")
PY
}
at() { import -display :1 -window root "/out/$1.png"
  for c in red lime; do x=$(convert "/out/$1.png" -fill black +opaque "$c" -fill white -opaque "$c" -format '%@' info: 2> /dev/null | sed -n 's/^[1-9][0-9]*x[0-9]*+\([0-9]*\)+.*/\1/p'); echo "${x:--}"; done | paste -sd' '; }
save() { rm -rf /tmp/kept; mkdir /tmp/kept; for f in "${KEPT[@]}"; do [ -e ~/.config/"$f" ] && cp ~/.config/"$f" /tmp/kept/; done; }
put_back() { for f in "${KEPT[@]}"; do if [ -e /tmp/kept/"$f" ]; then cp /tmp/kept/"$f" ~/.config/; else rm -f ~/.config/"$f"; fi; done; }
install() { run starter install ./install.sh; run starter install ./reload.sh; run starter install starter place; }
uninstall() { run starter uninstall ./uninstall.sh; put_back
  rm -rf ~/.local/share/plasma/desktoptheme/pocketop ~/.config/plasma-workspace/env/pocketop-starter.sh ~/.local/share/applications/pocketop-dock.desktop /usr/local/share/pocketop-starter
  "${@:-:}"   # 엔진이 파일을 치우는 사이에 할 일
  rm -rf ~/.local/share/plasma/plasmoids
  run starter uninstall ./reload.sh; }

# 1. 빈 데스크탑
up; down; save; up
say before "$(layout)"
import -display :1 -window root /out/1-before.png
install > /out/install.log 2>&1
sleep 3
say placed "$(layout)"; say launchers "$(dock 't.readConfig("launchers")')"; say hiding "$(dock p.hiding)"
say theme "$(kreadconfig6 --file plasmarc --group Theme --key name)"
say chrome "$(grep -c -- '^Exec=[^ ]* --no-sandbox' ~/.local/share/applications/google-chrome.desktop) $(sed -n 's/^x-scheme-handler\/https=//p' /etc/xdg/kde-mimeapps.list)"
run starter install starter dock toggle; a=$(dock p.hiding); sleep 1
import -display :1 -window root /out/2-dock.png
run starter install starter dock toggle; say toggled "$a $(dock p.hiding)"
run starter install env POCKETOP_SETTING=dock-autohide POCKETOP_VALUE=false starter dock; say setting "$(dock p.hiding)"
heights=$(bar)
for h in 44 28; do
  run starter install env POCKETOP_SETTING=bar-height POCKETOP_VALUE=$h starter bar; sleep 2; heights="$heights $(bar)"
  import -display :1 -window root /out/2-bar-$h.png
done
run starter install starter place
sleep 2; down; up; run starter install starter place
say again "$(layout)"; say height "$heights $(bar)"
# 설정 '메뉴 막대와 독' (#216): 끄면 아래 막대 하나에 독의 아이콘, 켜면 다시
conf=~/.config/pocketop/ext/starter/settings.json   # 앱이 값을 적고 apply 를 부른다
say docked "$(dock 't.readConfig("launchers")')"   # 다시 로그인한 뒤의 것: 이 컨테이너에 없는 앱(브라우저)은 Plasma 가 뺀다
echo '{"layout": false}' > $conf; run starter install env POCKETOP_SETTING=layout POCKETOP_VALUE=false starter layout; sleep 2; say unplaced "$(layout)"; say unpinned "$(js 'panels().forEach(function (p) { p.widgets("org.kde.plasma.icontasks").forEach(function (t) { t.currentConfigGroup = ["General"]; print(t.readConfig("launchers")); }); })')"
run starter install starter place; say unplaced_kept "$(layout)"
echo '{"layout": true}' > $conf; run starter install env POCKETOP_SETTING=layout POCKETOP_VALUE=true starter layout; sleep 2; say replaced "$(layout)"
import -display :1 -window root /out/3-again.png
# 칩은 온 차례대로, 2초 안에 (#159)
chips clock:#313244; sleep 5; a=$(at 3-none)
chips camera:#ff0000 mic:#00ff00 clock:#313244; sleep 2; read -r c m <<< "$(at 3-media)"
chips mic:#00ff00 clock:#313244 camera:#ff0000; sleep 2; read -r c2 m2 <<< "$(at 3-order)"
say media "$a / $((m - c)) / $((c2 - m2))"
rm -r /run/pocketop
uninstall
say restored "$(for f in "${KEPT[@]}"; do cmp -s /tmp/kept/"$f" ~/.config/"$f" || { [ ! -e /tmp/kept/"$f" ] && [ ! -e ~/.config/"$f" ]; } || echo "$f"; done | grep . || echo same)"
up; say after "$(layout)"
import -display :1 -window root /out/4-after.png

# 2. 고정한 아이콘이 있는 막대
js 'panels().forEach(function (p) { p.widgets("org.kde.plasma.icontasks").forEach(function (t) { t.currentConfigGroup = ["General"]; t.writeConfig("launchers", ["applications:org.kde.dolphin.desktop", "applications:org.kde.kate.desktop"]); }); })'
install >> /out/install.log 2>&1; say pinned "$(dock 't.readConfig("launchers")')"

# 3. 앱의 옛 손질이 놓은 막대: 표시가 없어도 그대로 둔다
rm ~/.local/state/pocketop/ext/starter/placed
say legacy "$(run starter install starter place | sed -n 's/^배치: //p')"
down; uninstall

# 3-2. 그 막대의 칩은 확장을 지운 뒤에도 그려진다 (F-157): 같은 위젯이 /usr/share 에도 있다 (앱의 rootfs).
# 스타터를 지우며 끝낸 plasmashell 이 다시 뜨는 도중에 홈의 파일이 지워지는 때를 만든다: 홈의 것을 고른 뒤, 읽기 전
bar=io.github.gjaku1031.pocketop.bar
mkdir -p /usr/share/plasma/plasmoids; cp -r /ext/starter/plasmoid /usr/share/plasma/plasmoids/$bar
rm -rf ~/.config/plasma* ~/.local/state/pocketop; up
js 'var p = new Panel; p.location = "top"; p.height = 34; ["connect", "status"].forEach(function (k) { var w = p.addWidget("'$bar'"); w.currentConfigGroup = ["General"]; w.writeConfig("part", k); });'
part() { convert "/out/$1.png" -crop "$2x34+$3+0" +repage rgb:- | sha256sum; }   # part <그림> <폭> <x>
sleep 12; import -display :1 -window root /out/5-chips.png; was=$(layout)
run starter install ./install.sh; save
rising() { setsid plasmashell --no-respawn >> /out/plasmashell.log 2>&1 & sleep 1; }
uninstall rising; sleep 1; up; sleep 8
import -display :1 -window root /out/6-chips-after.png
# 시계는 바뀌니 왼쪽의 연결 칩으로 견준다. 깔기 전의 막대에 칩이 있기는 했는지도 본다 (빈 자리와 다르다)
say chips "$([ "$(part 5-chips 60 100)" != "$(part 5-chips 60 900)" ] && echo had) $([ "$(part 5-chips 50 8)" = "$(part 6-chips-after 50 8)" ] && echo drawn || echo broken) $([ "$(layout)" = "$was" ] && echo same)"
down

# 4. KWin (화면 없이). 세션처럼 env 폴더의 스크립트를 읽고 띄운다
kwin() { (for f in ~/.config/plasma-workspace/env/*.sh; do [ -e "$f" ] || continue
    # shellcheck source=/dev/null
    . "$f"; done
  unset QT_QPA_PLATFORM DISPLAY
  KWIN_COMPOSE=Q exec kwin_wayland --virtual --socket wayland-5 --no-lockscreen) >> /out/kwin.log 2>&1 & sleep 6; }
# 뜬 KWin 의 환경으로 설정을 읽는다. 효과가 정말 꺼졌는지는 GPU 가 없어 여기서 볼 수 없다 (흔들기 효과는 아예 뜨지 않는다)
corner() { (export "$(tr '\0' '\n' < "/proc/$(pgrep -x kwin_wayland | head -1)/environ" | grep '^XDG_CONFIG_DIRS=' || echo X=)"
  echo "$(kreadconfig6 --file kwinrc --group ElectricBorders --key Top)/$(kreadconfig6 --file kwinrc --group Plugins --key shakecursorEnabled)"); }
key() { qdbus6 org.kde.kglobalaccel | grep -c pocketop_dock; }
kbuildsycoca6 > /dev/null 2>&1
kwin; s=$(corner); k=$(key)
run starter install ./install.sh; run starter install ./reload.sh
sleep 3; k="$k $(key)"
pkill -x kwin_wayland; sleep 2; kwin; say kwin "$s $(corner)"
uninstall; sleep 3; say shortcut "$k $(key)"
pkill -x kwin_wayland
