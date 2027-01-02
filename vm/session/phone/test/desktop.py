#!/usr/bin/python3
"""폰의 화면을 둘째 모니터로 꽂고 빼는 것을 QEMU 의 진짜 KWin 과 Plasma 에서 본다. 앱 노릇은 여기서, 폰의 화면 노릇은 venus-host 가 한다.

usage: desktop.py <다 깔린 디스크가 있는 폴더(system.img, home.img)>      vm/common.sh 의 in_docker 안에서 (../desktop-test.sh)
"""
import os
import re
import signal
import struct
import subprocess
import sys
import threading
import time

VM = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
sys.path.insert(0, f"{VM}/system/test")
import machine  # noqa: E402

WORK = f"{VM}/build/test-phone"
SLOW = float(os.environ.get("SLOW", "1"))
# 폰은 1440x720 이고 배율이 150% 다. 모니터와 2픽셀 떨어져 있다 (pocketop-screens 의 GAP)
ONE, WIDE, TALL = "0 0 1280 800 0 0 1 1 0", "0 0 1280 800 160 802 960 480 1", "0 0 1280 800 160 802 480 960 1"
ENV = "export XDG_RUNTIME_DIR=/run/user/1000; "
# 커서의 자리와, 창마다 있는 화면을 로그에 적는 KWin 스크립트
LOOK = 'print("LOOK " + workspace.cursorPos.x + "," + workspace.cursorPos.y + workspace.windowList().filter(w => w.normalWindow).map(w => " " + w.resourceClass + "@" + w.output.name).join(""));'
MOVE = "for (const w of workspace.windowList()) if (w.normalWindow) workspace.sendClientToScreen(w, workspace.screens[1]);"
STATS = "/sys/devices/platform/pocketop-gpu/stats"
results = []


def check(name, ok, detail=""):
    results.append(bool(ok))
    print("ok  " if ok else "FAIL", name, "" if ok else f"\n     {detail}", flush=True)


def until(what, seconds):
    end = time.time() + seconds * SLOW
    while not (got := what()) and time.time() < end:
        time.sleep(0.5)
    return got


class Screens:
    """gui/LayoutFeed 노릇"""

    def __init__(self, vm):
        self.link = machine.Link(vm.cid, machine.OPEN, 3600)
        self.link.say(open="run", argv=["/run/pocketop/bin/pocketop-screens"], user="ubuntu", merge=True)
        assert self.link.line()["ok"]
        self.said = b""
        threading.Thread(target=self.read, daemon=True).start()

    def read(self):
        kind = 0
        try:
            while kind != 5:
                kind, size = struct.unpack("<BI", self.link.exactly(5))
                self.said += self.link.exactly(size) if kind != 5 else b""
        except (EOFError, OSError):
            pass   # 가상 머신이 꺼졌다

    def now(self):
        return self.said.decode().splitlines()[-1:]


def main():
    os.makedirs(WORK, exist_ok=True)
    disks = [f"{WORK}/{n}" for n in ("system.img", "home.img")]
    for d in disks:
        subprocess.run(["cp", "--sparse=always", f"{sys.argv[1]}/{os.path.basename(d)}", d], check=True)
    vm = machine.Machine(WORK, "phone", disks, screen="1280x800@60")
    check("켜진다", vm.wait(lambda e: e["event"] == "install" and e.get("state") == "done", 1800), vm.last)
    vm.sh("mkdir -p /run/systemd/system/pocketop-desktop.service.d /run/systemd/system/pocketop-desktop-ready.service.d;"
          "printf '[Service]\\nEnvironment=D3D_ALWAYS_SOFTWARE=1\\n' > /run/systemd/system/pocketop-desktop.service.d/test.conf;"
          "printf '[Service]\\nEnvironment=POCKETOP_DESKTOP_WAIT=900\\n' > /run/systemd/system/pocketop-desktop-ready.service.d/test.conf; systemctl daemon-reload;"
          "systemctl start --no-block pocketop-desktop.service")
    check("데스크탑이 뜬다", vm.wait(lambda e: e["event"] == "desktop" and e.get("state") == "up", 3000), vm.last)

    def second(shape):
        with open(f"{WORK}/second", "w") as f:
            f.write(shape)
        vm.host.send_signal(signal.SIGHUP)

    def script(js):
        vm.put("/tmp/look.js", js.encode(), "0644")
        vm.sh(ENV + "n=$(busctl --user call org.kde.KWin /Scripting org.kde.kwin.Scripting loadScript ss /tmp/look.js look$RANDOM | cut -d' ' -f2);"
                    "busctl --user call org.kde.KWin /Scripting/Script$n org.kde.kwin.Script run", user="ubuntu")
        time.sleep(3 * SLOW)

    def look():
        script(LOOK)
        return vm.sh("journalctl -b --no-pager -o cat | grep -o 'LOOK .*' | tail -1")[1]

    def flips():
        return [int(n) for n in re.findall(r"(?:^|second_)flips=(\d+)", vm.sh(f"cat {STATS}")[1], re.M)]

    def used():
        return int(vm.sh("sync; echo 3 > /proc/sys/vm/drop_caches; sleep 2; awk '/MemTotal/ { t = $2 } /MemAvailable/ { print int((t - $2) / 1024) }' /proc/meminfo")[1])

    time.sleep(60 * SLOW)   # Plasma 가 다 뜨게
    screens = Screens(vm)
    check("켜기 전에는 모니터 하나다", until(lambda: screens.now() == [ONE], 20), screens.said)
    before = used()

    keys = machine.Link(vm.cid, 7002)
    keys.exactly(12)

    def point(x, y, height=1282):
        """gui/PointerMap 노릇: 두 화면을 담는 1280x1282 의 한 픽셀. 하나면 1280x800"""
        keys.s.sendall(struct.pack("<BBHii", 2, 0, 0, int((x + 0.5) * 65536 / 1280), int((y + 0.5) * 65536 / height)) + bytes(12))

    def mouse(x, y, height=1282):
        point(x, y, height)
        time.sleep(3 * SLOW)

    def wiggle(x, y):
        """그 자리에서 3초 동안 움직이는 사이에 {모니터, 둘째} 가 낸 장"""
        a = flips()
        for i in range(150):
            point(x + i % 20 * 5, y)
            time.sleep(0.02)
        time.sleep(1)
        return [n - m for m, n in zip(a, flips())]

    mouse(0, 0, 800)
    corner = look().split()[1]   # KWin 은 구석에서 커서를 조금 민다
    print(f"     모니터 하나의 0,0: {corner}", flush=True)

    second("1440x720@60")
    check("꽂으면 배율이 맞춰지고 모니터의 아래 가운데에 놓인다", until(lambda: screens.now() == [WIDE], 60), screens.said)
    print("     " + re.sub(r"\x1b\[[0-9;]*m", "", vm.sh(ENV + "QT_QPA_PLATFORM=wayland WAYLAND_DISPLAY=wayland-0 kscreen-doctor -o | grep -a -e Output -e Scale -e Geometry", user="ubuntu")[1]).replace("\n", " | "), flush=True)
    time.sleep(20 * SLOW)
    print(f"     우분투가 쓰는 메모리: 꽂기 전 {before}MB, 꽂은 뒤 {used()}MB", flush=True)
    check("둘째에 그림이 나온다", flips()[1] > 0, flips())

    for x, y in ((1279, 799), (1, 1), (300, 1000)):
        mouse(x, y)
        check(f"마우스가 {x},{y} 에 간다", (got := look()).split()[1] == f"{x},{y}", got)

    # 배율이 다른 화면이 맞닿아 있으면 KWin 이 둘째까지 그린다 (docs/FINDINGS.md F-214)
    with open(f"{VM}/session/phone/test/blink.py", "rb") as f:
        vm.put("/tmp/blink.py", f.read())
    mouse(600, 300)   # 새 창은 커서가 있는 화면에 뜬다
    vm.sh(ENV + "systemd-run --user --quiet python3 /tmp/blink.py 20", user="ubuntu")
    time.sleep(8)
    a = flips()
    time.sleep(8)
    got = [n - m for m, n in zip(a, flips())]
    time.sleep(6)
    check("모니터를 채운 창이 계속 바뀌어도 둘째는 가만히 있는다", got[0] > 20 and got[1] <= 3, got)
    print(f"     모니터를 채운 창이 바뀌는 8초에 낸 장: {got}", flush=True)

    got = wiggle(600, 300)
    check("모니터에서 커서가 움직이면 모니터에만 새 장이 나온다", got[0] > 10 and got[1] <= 2, got)
    got = wiggle(600, 1000)
    check("둘째에서 커서가 움직이면 둘째에 새 장이 나온다", got[1] > 10, got)
    print(f"     둘째에서 움직인 3초에 낸 장: {got}", flush=True)

    mouse(0, 0)
    check("구석은 모니터가 하나일 때와 같다", look().split()[1] == corner, (look(), corner))

    vm.sh(ENV + "systemd-run --user --quiet konsole", user="ubuntu")
    check("창이 뜬다", until(lambda: "konsole" in look(), 120), look())
    script(MOVE)
    check("창이 둘째로 간다", "konsole@Virtual-2" in (got := look()), got)
    a = flips()
    time.sleep(10 * SLOW)
    print(f"     가만히 둔 10초에 낸 장: 모니터와 둘째 {[y - x for x, y in zip(a, flips())]}", flush=True)
    vm.shoot("phone-window")

    second("720x1440@60")
    check("돌려도 자리와 창이 그대로다", until(lambda: screens.now() == [TALL], 60) and "konsole@Virtual-2" in look(), (screens.said, look()))
    second("off")
    check("빼면 창이 모니터로 온다", until(lambda: screens.now() == [ONE], 60) and "konsole@Virtual-1" in look(), (screens.said, look()))
    kwin = vm.sh("pgrep -x kwin_wayland")[1]
    second("1440x720@60")
    check("다시 꽂으면 그 자리에 놓이고 창도 돌아간다", until(lambda: screens.now() == [WIDE], 60) and "konsole@Virtual-2" in look(), (screens.said, look()))

    vm.host.kill()   # 렌더러가 죽었다. 앱은 다시 잇고, 사람이 둘째를 다시 켠다
    time.sleep(3)
    vm.start_screen()
    check("렌더러를 다시 이으면 둘째는 빠져 있다", until(lambda: vm.sh("cat /sys/class/drm/card*-Virtual-2/status")[1] == "disconnected", 60))
    second("1440x720@60")

    def again():
        fresh = Screens(vm)   # KWin 이 아직 없으면 곧 끝난다
        return until(lambda: fresh.now() == [WIDE], 15)

    check("새 KWin 에도 꽂힌다", until(lambda: vm.sh("pgrep -x kwin_wayland")[1] not in ("", kwin), 300) and until(again, 300))
    vm.cut()
    sys.exit(not all(results))


if __name__ == "__main__":
    main()
