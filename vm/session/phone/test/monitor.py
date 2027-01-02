#!/usr/bin/python3
"""데스크탑이 켜진 채 모니터를 크기·주사율·인치가 다른 것으로 바꿔 꽂는 것을 QEMU 의 진짜 KWin 과 Plasma 에서 본다. 앱 노릇은 여기서, 모니터 노릇은 venus-host 가 한다.

usage: monitor.py <다 깔린 디스크가 있는 폴더(system.img, home.img)>      vm/common.sh 의 in_docker 안에서 (../desktop-test.sh 가 monitor 로)
"""
import json
import os
import re
import signal
import struct
import subprocess
import sys
import time

from desktop import ENV, SLOW, STATS, VM, Screens, check, machine, results, until

WORK = f"{VM}/build/test-monitor"
DOCTOR = ENV + "QT_QPA_PLATFORM=wayland WAYLAND_DISPLAY=wayland-0 kscreen-doctor "
# KWin 이 아는 모니터와, 창마다의 번호·자리를 로그에 적는 KWin 스크립트
LOOK = ('print("LOOK " + JSON.stringify({at: [workspace.cursorPos.x, workspace.cursorPos.y], screens: workspace.screens.map(s => [s.name, s.geometry.width, s.geometry.height]),'
        ' windows: workspace.windowList().filter(w => w.normalWindow).map(w => [w.resourceClass, String(w.internalId), w.output.name, w.frameGeometry.x, w.frameGeometry.y, w.frameGeometry.width, w.frameGeometry.height])}));')
FILL = "for (const w of workspace.windowList()) if (w.normalWindow) w.setMaximize(true, true);"


def main():
    os.makedirs(WORK, exist_ok=True)
    disks = [f"{WORK}/{n}" for n in ("system.img", "home.img")]
    for d in disks:
        subprocess.run(["cp", "--sparse=always", f"{sys.argv[1]}/{os.path.basename(d)}", d], check=True)
    vm = machine.Machine(WORK, "monitor", disks, screen="direct:1280x800@60:6")
    check("켜진다", vm.wait(lambda e: e["event"] == "install" and e.get("state") == "done", 1800), vm.last)
    vm.sh("mkdir -p /run/systemd/system/pocketop-desktop.service.d /run/systemd/system/pocketop-desktop-ready.service.d;"
          "printf '[Service]\\nEnvironment=D3D_ALWAYS_SOFTWARE=1\\n' > /run/systemd/system/pocketop-desktop.service.d/test.conf;"
          "printf '[Service]\\nEnvironment=POCKETOP_DESKTOP_WAIT=900\\n' > /run/systemd/system/pocketop-desktop-ready.service.d/test.conf; systemctl daemon-reload;"
          "systemctl start --no-block pocketop-desktop.service")
    check("데스크탑이 뜬다", vm.wait(lambda e: e["event"] == "desktop" and e.get("state") == "up", 3000), vm.last)
    time.sleep(60 * SLOW)   # Plasma 가 다 뜨게

    def main_screen(shape):
        with open(f"{WORK}/main", "w") as f:
            f.write(shape)
        vm.host.send_signal(signal.SIGQUIT)
        until(lambda: False, 1)

    def second(shape):
        with open(f"{WORK}/second", "w") as f:
            f.write(shape)
        vm.host.send_signal(signal.SIGHUP)

    def scale(width, height, dpi):
        """gui/MonitorScale 노릇. 배율이 무엇에서 무엇이 됐는지"""
        return vm.sh(ENV + f"/run/pocketop/bin/pocketop-screens monitor {width} {height} {dpi}", user="ubuntu")[1]

    def script(js):
        vm.put("/tmp/look.js", js.encode(), "0644")
        vm.sh(ENV + "n=$(busctl --user call org.kde.KWin /Scripting org.kde.kwin.Scripting loadScript ss /tmp/look.js look$RANDOM | cut -d' ' -f2);"
                    "busctl --user call org.kde.KWin /Scripting/Script$n org.kde.kwin.Script run", user="ubuntu")
        time.sleep(2 * SLOW)

    def look():
        script(LOOK)
        return json.loads(vm.sh("journalctl -b --no-pager -o cat | grep -o 'LOOK .*' | tail -1")[1][5:])

    def size():
        """KWin 이 쓰는 모드와 논리 크기"""
        found = look()["screens"]
        return next(([w, h] for name, w, h in found if name == "Virtual-1"), None)

    def host():
        """렌더러의 셈"""
        with open(vm.host_log, "rb") as f:
            at = f.seek(0, 2)
        vm.host.send_signal(signal.SIGUSR1)
        time.sleep(1)
        with open(vm.host_log, "rb") as f:
            f.seek(at)
            return {k: int(v) for k, v in re.findall(r"(\w+)=(\d+)", f.read().decode(errors="replace").split("STATS", 1)[1].splitlines()[0])}

    def paths(act=lambda: None):
        """4초 동안 커서를 움직이는 사이 (바로 낸 장, 복사한 장). 길만 본다: 장의 수는 이 기계가 얼마나 바쁜지에 달렸다"""
        a = host()
        for i in range(200):
            point(100 + i % 40 * 20, 200 + i % 7 * 30)
            time.sleep(0.02)
        act()
        b = host()
        return b["direct_frames"] - a["direct_frames"], b["copied_frames"] - a["copied_frames"]

    def memory(name):
        return int(vm.sh(f"awk '/^Pss:/ {{ print $2 }}' /proc/$(pgrep -x {name})/smaps_rollup")[1])

    keys = machine.Link(vm.cid, 7002)
    keys.exactly(12)
    extent = [1280, 800]

    def point(x, y):
        keys.s.sendall(struct.pack("<BBHii", 2, 0, 0, int((x + 0.5) * 65536 / extent[0]), int((y + 0.5) * 65536 / extent[1])) + bytes(12))

    def went(name, shape, width, height, logical):
        """모니터를 바꾸고, 데스크탑이 꽉 차고 창이 그대로인지"""
        before = look()
        since = vm.sh("cut -d' ' -f1 /proc/uptime")[1]
        main_screen(shape)
        ok = until(lambda: size() == logical, 60)
        now = look()
        check(f"{name}: 데스크탑이 {logical[0]}x{logical[1]} 이 된다", ok, now)
        check(f"{name}: 창이 그대로 있고 채운 창은 새 모니터를 채운다",
              [w[:3] for w in now["windows"]] == [w[:3] for w in before["windows"]] and all(w[5] == logical[0] and w[6] > logical[1] * 0.8 for w in now["windows"]), (before, now))
        extent[:] = logical
        point(logical[0] - 1, logical[1] // 2)
        time.sleep(1)
        check(f"{name}: 마우스가 오른쪽 끝까지 간다", (got := look()["at"]) == [logical[0] - 1, logical[1] // 2], got)
        return since

    vm.sh(ENV + "systemd-run --user --quiet konsole", user="ubuntu")
    check("창이 뜬다", until(lambda: look()["windows"], 120), look())
    script(FILL)
    kwin, pids = vm.sh("pgrep -x kwin_wayland")[1], vm.sh("pgrep -x konsole; pgrep -x plasmashell")[1]
    check("처음에는 배율을 바꾸지 않는다", (got := scale(1280, 800, 96)) == "1 -> 1", got)
    got = paths()
    check("60Hz 에서는 바로 그린다", got[0] >= 5 and got[1] <= 2, got)

    went("큰 모니터", "direct:1920x1200@60:6", 1920, 1200, [1920, 1200])
    got = paths()
    check("바꾼 모니터에도 바로 그린다", got[0] >= 5 and got[1] <= 2, got)
    vm.shoot("monitor-large")
    check("글자가 작은 모니터면 배율을 올린다", (got := scale(1920, 1200, 168)) == "1 -> 1.5" and until(lambda: size() == [1280, 800], 30), (got, size()))
    vm.sh(DOCTOR + "output.Virtual-1.scale.1.25", user="ubuntu")
    check("사람이 배율을 바꾼다", until(lambda: size() == [1536, 960], 30), size())

    main_screen("direct:1280x800@60:6")
    until(lambda: size() == [1024, 640], 60)
    check("앞의 모니터로 돌아오면 거기서 쓰던 배율이다", (got := scale(1280, 800, 96)) == "1.25 -> 1" and until(lambda: size() == [1280, 800], 30), (got, size()))
    main_screen("direct:1920x1200@60:6")
    until(lambda: size() == [1920, 1200], 60)
    check("다시 바꾸면 사람이 고른 배율이다", (got := scale(1920, 1200, 168)) == "1 -> 1.25" and until(lambda: size() == [1536, 960], 30), (got, size()))

    flips = lambda: int(re.search(r"(?:^| )flips=(\d+)", vm.sh(f"cat {STATS}")[1], re.M)[1])
    main_screen("1920x1200@120:4")
    check("크기가 같고 75Hz 를 넘는 모니터: 120Hz 가 된다", until(lambda: "1920x1200@120" in vm.sh(DOCTOR + "-o", user="ubuntu")[1], 60), vm.sh(DOCTOR + "-o", user="ubuntu")[1])
    got = paths()
    check("그때는 복사한다", got[1] >= 5 and got[0] == 0, got)
    main_screen("direct:1920x1200@60:6")
    until(lambda: "1920x1200@60" in vm.sh(DOCTOR + "-o", user="ubuntu")[1], 60)
    got = paths()
    print(f"     크기가 같은 60Hz 로 돌아온 뒤: 바로 {got[0]}, 복사 {got[1]}", flush=True)
    check("돌아와도 그림이 나온다", sum(got) >= 5, got)

    for shape in ("direct:1280x800@60:6", "1600x900@90:4", "direct:2560x1440@60:6", "direct:1680x1050@60:6"):
        main_screen(shape)
    got = scale(1680, 1050, 96)
    check("잇달아 바꾸면 마지막 모니터에 맞는다", got == "1.25 -> 1" and until(lambda: size() == [1680, 1050], 60), (got, size()))

    # 1600x900 에 맞추는 사이 또 바뀌었다: 앱이 앞의 것에 SIGTERM 을 보낸다 (gui/MonitorScale)
    vm.sh(ENV + "systemd-run --user --quiet --unit=late-monitor /run/pocketop/bin/pocketop-screens monitor 1600 900 168", user="ubuntu")
    time.sleep(3 * SLOW)
    waiting = vm.sh(ENV + "systemctl --user is-active late-monitor", user="ubuntu")[1]
    began = time.monotonic()
    vm.sh(ENV + "systemctl --user kill --signal=TERM late-monitor", user="ubuntu")
    got = scale(1680, 1050, 96)
    check("지나간 모니터를 기다리던 것은 바로 그만둔다", waiting == "active" and got == "1 -> 1" and time.monotonic() - began < 10 * SLOW
          and vm.sh(ENV + "systemctl --user is-active late-monitor; true", user="ubuntu")[1] != "active", (waiting, got, time.monotonic() - began))
    check("지나간 모니터는 기억하지 않는다", "1600x900" not in (got := vm.sh("cat /home/ubuntu/.config/pocketop/monitor-scales")[1]), got)

    screens = Screens(vm)
    second("1440x720@60")
    check("폰의 화면을 꽂는다", until(lambda: screens.now() == ["0 0 1680 1050 360 1052 960 480 1"], 60), screens.said)
    main_screen("direct:1280x800@60:6")
    check("폰이 꽂힌 채 모니터를 바꾸면 폰도 다시 아래 가운데에 붙는다", until(lambda: screens.now() == ["0 0 1280 800 160 802 960 480 1"], 60), screens.said)
    main_screen("direct:1920x1200@60:6")
    got = scale(1920, 1200, 168)
    check("배율까지 바뀌어도 그렇다", until(lambda: screens.now() == ["0 0 1536 960 288 962 960 480 1"], 60), (got, screens.said))
    second("off")
    until(lambda: screens.now() == ["0 0 1536 960 0 0 1 1 0"], 60)
    main_screen("direct:1280x800@60:6")
    scale(1280, 800, 96)
    second("1440x720@60")
    check("폰이 빠진 동안 바뀌었어도 꽂으면 붙는다", until(lambda: screens.now() == ["0 0 1280 800 160 802 960 480 1"], 60), screens.said)
    second("off")
    until(lambda: screens.now() == ["0 0 1280 800 0 0 1 1 0"], 60)

    # 렌더러의 메모리는 게스트의 공유 창에서 건드린 쪽(shmem)과 나머지(anon)를 가른다: 창은 크기가 정해져 있고 한 번 건드린 쪽은 남는다
    def resident():
        with open(f"/proc/{vm.host.pid}/status") as f:
            return [int(v) // 1024 for v in re.findall(r"^Rss(?:Anon|Shmem):\s+(\d+)", f.read(), re.M)]

    seen = []
    for i in range(48):
        main_screen(("direct:1920x1200@60:6", "1600x900@90:4", "direct:1280x800@60:6")[i % 3])
        time.sleep(3 * SLOW)
        if i % 6 == 5:
            time.sleep(5 * SLOW)
            h = host()
            seen.append((*resident(), h["fds"], h["threads"], h["resources"], memory("kwin_wayland") // 1024))
            print(f"     {i + 1}번 바꾼 뒤: 렌더러 anon·shmem MB, 파일, 스레드, 자원, KWin MB: {seen[-1]}", flush=True)
    # 잴 때마다 수십 MB 씩 오르내린다. 쌓이면 나중의 가장 작은 것도 처음의 가장 큰 것을 넘는다: 화면 한 벌은 50MB 다
    early, late = [max(v) for v in zip(*seen[1:4])], [min(v) for v in zip(*seen[-3:])]
    check("되풀이해 바꿔도 쌓이는 것이 없다", all(b <= a + most for a, b, most in zip(early, late, (10, 10, 4, 1, 4, 10))), (early, late))

    check("KWin 과 프로그램이 죽지 않았다", (vm.sh("pgrep -x kwin_wayland")[1], vm.sh("pgrep -x konsole; pgrep -x plasmashell")[1]) == (kwin, pids))
    got = vm.sh("dmesg | grep -i -e WARNING -e BUG: -e Oops; true")[1]
    check("커널 경고가 없다", not got, got)
    print("     " + vm.sh(f"cat {STATS}")[1].replace("\n", " "), flush=True)
    vm.cut()
    sys.exit(not all(results))


if __name__ == "__main__":
    main()
