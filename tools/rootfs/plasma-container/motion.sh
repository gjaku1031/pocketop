#!/bin/bash
# 컨테이너 안 (tools/rootfs/desktop-ext-test.sh motion 이 부른다): 스타터의 위젯이 막대의 톱니바퀴를 켠 동안에만 돌린다 (#179).
# 마스코트는 앱이 일한다(working)고 보내도 움직이지 않는다: 에이전트를 따라 움직이던 것은 #216 에서 뺐다.
# 앱 대신 값 파일을 쓴다: motion.json 은 앱의 그리기 코드가 낸 것 그대로이고 (WidgetChipTest 가 견준다) 여기서는 anim 만 켜고 끈다.
# 화면을 0.1초마다 찍어 칩마다 다른 그림이 몇 가지인지 센다. 줄마다 ok 나 FAIL. plasmashell 의 CPU 는 적기만 한다 (컨테이너는 소프트웨어 그리기라 폰의 값이 아니다)
set -u
export HOME=/root XDG_RUNTIME_DIR=/tmp/xdg LANG=C.UTF-8 DISPLAY=:1 QT_QPA_PLATFORM=xcb QML_XHR_ALLOW_FILE_READ=1
if [ "${1:-}" != in ]; then
  mkdir -p ~/.config ~/.local/share/plasma/plasmoids "$XDG_RUNTIME_DIR" /run/pocketop /usr/local/share/pocketop/fonts; chmod 700 "$XDG_RUNTIME_DIR"
  echo still > /tmp/app
  python3 - <<'PY' &
import json, os, time
b = json.load(open("/pocketop/motion.json"))
while True:
    # still·gear·mascot·both = 켠 움직임, old = 움직임을 모르는 앱(0.5.0)처럼 확장의 칩에 anim 이 없다, stale = 앱이 더 쓰지 않는다
    mode = open("/tmp/app").read().strip()
    for c in b["chips"]:
        if c["id"] == "ssh/link":
            c.pop("anim", None)
            if mode != "old":
                c["anim"] = {"spin": mode in ("gear", "both", "stale")}
        if c["id"] == "usage":
            c["anim"] = {"working": mode in ("mascot", "both", "stale")}
    b["at"] = int(time.time() * 1000) - (200000 if mode == "stale" else 0)
    with open("/run/pocketop/new", "w") as f:
        json.dump(b, f)
    os.replace("/run/pocketop/new", "/run/pocketop/pocketop-bar.json")
    time.sleep(1)
PY
  Xvfb :1 -screen 0 1280x800x24 > /dev/null 2>&1 &
  for _ in $(seq 50); do [ -S /tmp/.X11-unix/X1 ] && break; sleep 0.1; done
  dbus-run-session -- bash "$0" in
  chmod -R a+rwX /out
  exit
fi
eq() { if [[ $2 == "$3" ]]; then echo "ok   $1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$2" "$3"; fi; }
js() { qdbus6 org.kde.plasmashell /PlasmaShell org.kde.PlasmaShell.evaluateScript "$1" 2> /dev/null; }
up() { for _ in $(seq 150); do [ "$(js 'print(desktops().length > 0)')" = true ] && return; sleep 0.2; done; }
cpu() { awk '{ print $14 + $15 }' "/proc/$(pgrep -x plasmashell)/stat"; }
cp -r /ext/starter/plasmoid ~/.local/share/plasma/plasmoids/io.github.gjaku1031.pocketop.bar   # 스타터의 install.sh 가 하는 것 가운데 위젯만
plasmashell --no-respawn > /out/plasmashell.log 2>&1 &
up; sleep 5
js 'panels().forEach(p => p.remove()); var p = new Panel; p.location = "top"; p.height = 34; p.floating = false; p.addWidget("io.github.gjaku1031.pocketop.bar");'
sleep 6
import -window root /out/bar.png; convert /out/bar.png -crop 1280x40+0+0 +repage /out/top.png
# 칩의 왼쪽 끝들: 값 파일의 폭대로 줄을 선다 (사이 6). 첫 칩은 막대의 바탕색이 처음 바뀌는 곳
read -r gear mascot < <(python3 - <<'PY'
import json, re, subprocess
txt = subprocess.run(["convert", "/out/top.png", "-crop", "1280x1+0+6", "+repage", "txt:-"], capture_output=True, text=True, check=True).stdout
pill = [int(m[1]) for m in re.finditer(r"^(\d+),0: .*#313244", txt, re.M | re.I)]
first = json.load(open("/pocketop/motion.json"))["chips"][0]
x = min(pill) - 7 if pill else 0   # 둥근 모서리 몫
print(x + 8, x + round(first["w"]) + 6 + 8)
PY
)
word() { if [ "$1" = 1 ]; then echo 멈춤; elif [ "$1" -ge "$2" ]; then echo 돎; else echo "$1 가지"; fi; }
# looks <모드>: 그 모드로 3초 동안 찍어 톱니바퀴와 마스코트의 자리에 그림이 몇 가지인지 → "톱니 마스코트"
looks() {
  local i a b d=/tmp/shots/$1 from to
  echo "$1" > /tmp/app; sleep 3
  mkdir -p "$d"; from=$(cpu)
  for i in $(seq -w 30); do import -window root -crop 1280x34+0+0 +repage "$d/$i.png"; sleep 0.1; done
  to=$(cpu)
  for i in "$d"/*.png; do
    convert "$i" -crop "24x34+$gear+0" +repage rgb:- | md5sum >> "$d/a"
    convert "$i" -crop "24x34+$mascot+0" +repage rgb:- | md5sum >> "$d/b"
  done
  a=$(sort -u "$d/a" | wc -l) b=$(sort -u "$d/b" | wc -l)
  convert "$d"/0[1-8].png -append "/out/$1.png"
  echo "($1: 톱니 그림 $a 가지, 마스코트 그림 $b 가지, plasmashell CPU $((to - from)) 틱)" >&2
  echo "$(word "$a" 5) $(word "$b" 3)"
}
eq "아무도 바쁘지 않으면 둘 다 멈춘다" "멈춤 멈춤" "$(looks still)"
eq "확장이 spin 을 켜면 톱니바퀴만 돈다" "돎 멈춤" "$(looks gear)"
eq "앱이 일한다고 보내도 마스코트는 움직이지 않는다" "멈춤 멈춤" "$(looks mascot)"
eq "톱니바퀴만 돈다" "돎 멈춤" "$(looks both)"
eq "끝나면 다시 멈춘다" "멈춤 멈춤" "$(looks still)"
eq "움직임을 모르는 앱에서는 멈춘 아이콘이다" "멈춤 멈춤" "$(looks old)"
eq "앱이 더 쓰지 않으면 멈춘다" "멈춤 멈춤" "$(looks stale)"
eq "QML 이 탈 나지 않았다" "" "$(grep 'pocketop.bar' /out/plasmashell.log | grep -v 'Cannot load font')"
kill %1
echo "끝까지 돌았음"
