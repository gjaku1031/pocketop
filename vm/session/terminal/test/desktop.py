#!/usr/bin/python3
"""즐겨찾기와 브라우저를 QEMU 의 진짜 데스크탑에서 본다. 앱이 부르는 명령을 그대로 relay 로 부른다. 에뮬레이션이라 30분쯤.

usage: desktop.py <다 깔린 디스크가 있는 폴더(system.img, home.img)>      vm/common.sh 의 in_docker 안에서 (../desktop-test.sh)
"""
import os
import re
import struct
import subprocess
import sys
import time
from urllib.parse import unquote

VM = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
sys.path.insert(0, f"{VM}/system/test")
import machine  # noqa: E402
import mirror  # noqa: E402

WORK = f"{VM}/build/test-terminal"
BIN = "/run/pocketop/bin"
FAVOURITE = f"env LANG=ko_KR.UTF-8 BROWSER={BIN}/pocketop-open POCKETOP_FAVOURITE=mark python3 {BIN}/pocketop-favourite.py"
IN_DESKTOP = "systemd-run --user --quiet --collect --wait --pipe --expand-environment=no --property=KillMode=process --property=RuntimeMaxSec=90 --"   # gui/DesktopBrowser
# systemd 와 셸이 바꾸려 들 꼴도 그대로 가야 한다. 빈칸(%20)을 끝에 두지 않는다: vm.sh 가 답의 끝을 다듬는다
URL = "https://example.com/?a=1&b=${HOME}&c=$$x&d=$HOME&e=%20z"
# KWin 이 본 창: 이름, 내려갔나, 맨 앞인가
WINDOWS = r"""export XDG_RUNTIME_DIR=/run/user/1000 DBUS_SESSION_BUS_ADDRESS=unix:path=/run/user/1000/bus
echo 'workspace.stackingOrder.filter(w => w.normalWindow).forEach(w => print("WIN" + MARK, w.desktopFileName, w.minimized, w === workspace.activeWindow));' | sed "s/MARK/'$1'/" > /tmp/w.js
id=$(gdbus call --session --dest org.kde.KWin --object-path /Scripting --method org.kde.kwin.Scripting.loadScript /tmp/w.js "w$1" | tr -dc 0-9)
gdbus call --session --dest org.kde.KWin --object-path /Scripting/Script$id --method org.kde.kwin.Script.run > /dev/null
sleep 3; journalctl -b --no-pager -o cat --user-unit=plasma-kwin_wayland.service --user-unit=pocketop-desktop.service _UID=1000 | grep -o "WIN$1.*"
gdbus call --session --dest org.kde.KWin --object-path /Scripting --method org.kde.kwin.Scripting.unloadScript "w$1" > /dev/null"""
results = []


def check(name, ok, detail=""):
    results.append(bool(ok))
    print("ok  " if ok else "FAIL", name, "" if ok else f"\n     {detail}", flush=True)


def main():
    done = sys.argv[1]
    os.makedirs(WORK, exist_ok=True)
    upstream = {h: a.split(",") for h, _, a in (x.partition("=") for x in os.environ["UPSTREAM"].split())}
    net = mirror.Mirror("/cache", "192.0.2.2", upstream)  # noqa: F841  # 목록에 더한 꾸러미를 받는다
    disks = [f"{WORK}/{n}" for n in ("system.img", "home.img")]
    for d in disks:
        subprocess.run(["cp", "--sparse=always", f"{done}/{os.path.basename(d)}", d], check=True)
    vm = machine.Machine(WORK, "terminal", disks, kernel_args="pocketop.lang=ko_KR.UTF-8 pocketop.tz=Asia/Seoul", screen="1280x800@60")
    marks = iter(range(1000))

    def user(script, **kw):
        return vm.sh(script, user="ubuntu", **kw)

    def windows():
        return dict((w[0], (w[1], w[2])) for w in (line.split()[1:] for line in user("set -- %d\n%s" % (next(marks), WINDOWS))[1].splitlines()) if len(w) == 3)

    def shown(name, seconds=300):
        end = time.time() + seconds
        while name not in windows():
            if time.time() > end:
                return False
            time.sleep(5)
        return True

    check("켜고 더 깐다", vm.wait(lambda e: e["event"] == "install" and e.get("state") == "done", 1800), vm.last)
    check("gio 와 gdbus 가 있다", user("command -v gio gdbus && command -v pocketop")[0] == 0)

    # ---- 데스크탑이 없을 때 ----
    code, out = user(f"{FAVOURITE} apps")
    # 그림은 PNG 가 있는 앱만 준다
    check("앱 목록", code == 0 and any(re.match(r"org\.kde\.konsole\tKonsole\t", x) for x in out.splitlines()) and re.search(r"\t/usr/share/icons/.+\.png$", out, re.M), (code, out[:600]))
    check("명령", user(f"POCKETOP_DESKTOP_UP=0 {FAVOURITE} command 'echo \"$HOME ${{WAYLAND_DISPLAY:-none}}\"; exit 7'") == (7, "/home/ubuntu none"))
    check("데스크탑이 없으면 앱을 열지 못한다고 한다", user(f"POCKETOP_SESSION_WAIT=1 {FAVOURITE} open org.kde.konsole")[0] == 6)
    check("명령은 토큰이 없으면 까닭을 말한다", user("POCKETOP_WAIT=0 pocketop status")[0] == 5)

    # ---- 데스크탑 (vm/system/test/run.py 의 stage_desktop 과 같은 준비) ----
    vm.sh("mkdir -p /run/systemd/system/pocketop-desktop.service.d /run/systemd/system/pocketop-desktop-ready.service.d;"
          "printf '[Service]\\nEnvironment=D3D_ALWAYS_SOFTWARE=1\\n' > /run/systemd/system/pocketop-desktop.service.d/test.conf;"
          "printf '[Service]\\nEnvironment=POCKETOP_DESKTOP_WAIT=900\\n' > /run/systemd/system/pocketop-desktop-ready.service.d/test.conf; systemctl daemon-reload")
    # 기본 브라우저 자리: 받은 주소를 적고 창을 여는 가짜. 창의 이름은 프로그램이 정하므로 (konsole 은 --desktopfile 을 줘도 제 이름이다) 그 이름의 자리를 빌린다
    user(r"""mkdir -p ~/.local/share/applications ~/.config
printf '#!/bin/sh\necho "$@" >> ~/opened\nexec kcalc\n' > ~/fakeweb; chmod +x ~/fakeweb
printf '[Desktop Entry]\nType=Application\nName=Fake Web\nExec=/home/ubuntu/fakeweb %%u\nMimeType=x-scheme-handler/https;x-scheme-handler/http;text/html;\n' > ~/.local/share/applications/org.kde.kcalc.desktop
printf '[Default Applications]\nx-scheme-handler/https=org.kde.kcalc.desktop\nx-scheme-handler/http=org.kde.kcalc.desktop\ntext/html=org.kde.kcalc.desktop\n' > ~/.config/mimeapps.list""")
    # 켜지는 동안 게스트가 바쁘면 첫 인사가 시간을 넘겨 화면이 붙지 않는다. 앱은 다시 잇는다 (gui/ScreenOwner). 시험용 화면은 한 번만 붙으므로 여기서 한다
    for _ in range(5):
        if vm.sh("grep -qx connected /sys/class/drm/card*-*/status")[0] == 0:
            break
        vm.host.kill()
        vm.host.wait()
        vm.start_screen()
        time.sleep(20)
    check("화면이 이어진다", vm.sh("grep -qx connected /sys/class/drm/card*-*/status")[0] == 0)
    vm.sh("systemctl start --no-block pocketop-desktop.service")
    up = vm.wait(lambda e: e["event"] == "desktop" and e.get("state") == "up", 3000)
    check("데스크탑이 뜬다", up, vm.last.get("desktop"))
    if not up:
        return
    link = machine.Link(vm.cid, machine.OPEN, 60)
    link.say(open="socket", path="/run/user/1000/wayland-0")
    ok = link.line()["ok"]
    link.s.sendall(struct.pack("<IIII", 1, 12 << 16, 2, 0)[:12])
    check("KWin 이 살아 있는지 묻는 말에 답한다", ok and link.exactly(8))
    link.close()

    began = time.time()
    code, out = user(f"POCKETOP_WINDOW_WAIT=300 {FAVOURITE} open org.kde.konsole")
    check(f"앱을 연다 ({time.time() - began:.0f}초)", code == 0, (code, out))
    time.sleep(5)
    check("부른 연결이 끊겨도 창이 남고 맨 앞이다", (now := windows()).get("org.kde.konsole") == ("false", "true"), now)
    code, out = user("cat /proc/$(pgrep -x konsole | head -1)/cgroup; tr '\\0' '\\n' < /proc/$(pgrep -x konsole | head -1)/environ | grep -E '^(BROWSER|WAYLAND_DISPLAY|POCKETOP_FAVOURITE)='")
    check("세션의 묶음에서 세션의 환경으로 돈다", "/app.slice/" in out and "WAYLAND_DISPLAY=" in out and "BROWSER=" not in out, out)
    user(f"{FAVOURITE} open org.kde.konsole")
    check("다시 누르면 내려간다", (now := windows()).get("org.kde.konsole", [""])[0] == "true", now)
    user(f"{FAVOURITE} open org.kde.konsole front")
    check("앞으로", (now := windows()).get("org.kde.konsole") == ("false", "true"), now)

    code, out = user(f"POCKETOP_DESKTOP_UP=1 {FAVOURITE} command 'echo $WAYLAND_DISPLAY; (kcalc 2>&1 & echo left)'")
    check("명령이 데스크탑의 환경을 받는다", code == 0 and "wayland-0" in out, (code, out))
    time.sleep(30)
    check("명령이 띄우고 간 창이 남는다", "org.kde.kcalc" in (now := windows()), now)
    code, out = user(f"{BIN}/pocketop-end-marked POCKETOP_FAVOURITE mark; echo $?; pgrep -x kcalc; pgrep -x plasmashell > /dev/null && echo shell")
    check("표시한 것만 끝난다", out == "0\nshell", out)

    # ---- 브라우저 ----
    check("systemd 가 주소를 바꾸지 않는다", user(f"{IN_DESKTOP} /usr/bin/printf %s '{URL}'") == (0, URL))
    code, out = user(f"{IN_DESKTOP} {BIN}/pocketop-browser '{URL}'")
    check("주소를 연다", code == 0, (code, out))
    # 에뮬레이션에서는 창이 뜨는 데 pocketop-toggle 이 기다리는 것보다 오래 걸린다
    check("주소를 받은 창이 뜬다", shown("org.kde.kcalc"), windows())
    code, out = user(f"{IN_DESKTOP} {BIN}/pocketop-toggle browser front")
    check("브라우저를 앞으로", code == 0, (code, out))
    # KDE 는 주소를 규격대로 다시 적는다({ → %7B). 뜻이 같은지 본다
    opened = user("cat ~/opened")[1]
    check("그 주소로 한 번", unquote(opened) == unquote(URL), opened)
    check("맨 앞이다", (now := windows()).get("org.kde.kcalc") == ("false", "true"), now)
    user("pkill -x kcalc; rm ~/opened; sleep 3")
    code, out = user(f"{IN_DESKTOP} {BIN}/pocketop-toggle browser front")
    check("주소 없이 앞으로: 없으면 띄우고, 부른 것이 끝나도 남는다", shown("org.kde.kcalc"), (code, out, windows()))
    check("앱이 없다고 하는 까닭", user(f"{FAVOURITE} open no.such.app")[0] == 3)
    check("데스크탑이 끝나면 같이 끝난다", vm.sh("systemctl stop pocketop-desktop.service; sleep 3; ! pgrep -x konsole")[0] == 0)
    vm.power_off(60)


main()
print(f"{'모두 통과' if all(results) else '어긋난 것 %d' % results.count(False)} ({len(results)})")
sys.exit(not all(results))
