#!/usr/bin/python3
"""컨테이너 안 (tools/rootfs/wine-tray-test.sh 가 부른다): /ext/lib/tray.py 를 흉내 Wine 으로 띄워 KDE 의 트레이 감시자에 무엇이 오르는지 본다."""
import os
import shutil
import signal
import struct
import subprocess
import sys
import tempfile
import time
import unittest

from gi.repository import Gio, GLib

BUS = Gio.bus_get_sync(Gio.BusType.SESSION)
# 도우미 자리: $T/say 에 적힌 줄을 말하고, 들은 줄을 $T/heard 에 적는다. 프로그램 자리: $T/program 에 한 줄 적고 $T/stop 이 생길 때까지 산다
WINE = """#!/bin/bash
case $1 in
  *tray.exe) echo $$ > $T/helper; tail -n +1 -f $T/say & trap "kill $!" EXIT; cat >> $T/heard ;;
  wineboot) echo "$*" >> $T/ended; kill -9 $(cat $T/helper) ;;
  *) echo "$*" >> $T/program; until [ -e $T/stop ]; do sleep 0.1; done ;;
esac
"""


def data(hwnd=70, number=5, flags=7, message=2000, tip="Example", color=b"", mask=b"", size=2, state=0, info=""):
    """Wine 의 struct notify_data 와 그림"""
    u = lambda s, n: s.encode("utf-16-le").ljust(n * 2, b"\0")
    return struct.pack("<iIII4I256sII512sI128sI16s4I", hwnd, number, flags, message, size, size, 1, 32, u(tip, 128), state, 1, u(info, 256), 0, u("", 64), 0, b"", 0, 0, 0, 0) + mask + color


class WineTray(unittest.TestCase):
    def setUp(self):
        self.t = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.t)
        os.mkdir(self.t + "/bin")
        for name, body in (("wine", WINE), ("wineserver", "#!/bin/sh\necho \"$*\" >> $T/server\n")):
            with open(self.t + "/bin/" + name, "w") as f:
                f.write(body)
            os.chmod(self.t + "/bin/" + name, 0o755)
        open(self.t + "/say", "w").close()
        self.env = dict(os.environ, T=self.t, PATH=self.t + "/bin:" + os.environ["PATH"], POCKETOP_LANG="ko")
        self.tray = self.start()
        self.addCleanup(self.tray.wait)
        self.addCleanup(self.tray.kill)
        self.say("ready")
        self.until(lambda: self.file("program"), "프로그램이 뜬다")

    def start(self):
        return subprocess.Popen(["/ext/bin/pocketop-wine", "run", "--tray", self.t, "C:\\app\\Example.exe", "-x"], env=self.env)

    def say(self, line):
        with open(self.t + "/say", "a") as f:
            f.write(line + "\n")

    def icon(self, what, *args, **kw):
        self.say("%d 300 %s" % (what, data(*args, **kw).hex()))

    def file(self, name):
        try:
            with open(os.path.join(self.t, name)) as f:
                return f.read()
        except FileNotFoundError:
            return ""

    def until(self, what, why, limit=30):
        end = time.time() + limit
        while time.time() < end:
            got = what()
            if got:
                return got
            time.sleep(0.1)
        self.fail("안 됨: " + why)

    def call(self, name, path, interface, method, args=None):
        return BUS.call_sync(name, path, interface, method, args, None, 0, 5000, None).unpack()

    def items(self):
        try:
            got = self.call("org.kde.StatusNotifierWatcher", "/StatusNotifierWatcher", "org.freedesktop.DBus.Properties", "Get",
                            GLib.Variant("(ss)", ("org.kde.StatusNotifierWatcher", "RegisteredStatusNotifierItems")))[0]
        except GLib.Error:
            return []
        return [i.split("/")[0] for i in got]

    def get(self, item, name):
        return self.call(item, "/StatusNotifierItem", "org.freedesktop.DBus.Properties", "Get", GLib.Variant("(ss)", ("org.kde.StatusNotifierItem", name)))[0]

    def test_icon_press_menu(self):
        self.assertEqual("C:\\app\\Example.exe -x\n", self.file("program"))
        # 2x2: 파랑(불투명)·나머지 투명
        self.icon(0, color=b"\xff\x00\x00\xff" + bytes(12), mask=b"\0\0")
        item = self.until(self.items, "트레이에 오른다")[0]
        self.assertEqual(("Example", "Example", "Active", False), tuple(self.get(item, n) for n in ("Id", "Title", "Status", "ItemIsMenu")))
        self.assertEqual([(2, 2, list(b"\xff\x00\x00\xff" + bytes(12)))], [(w, h, list(b)) for w, h, b in self.get(item, "IconPixmap")], "ARGB 로 바뀐다")
        # 그림과 글이 바뀐다 (안 읽은 수)
        self.icon(1, flags=6, tip="Example 3", color=bytes(16), mask=b"\x7f\xff\xff\xff")
        self.until(lambda: self.get(item, "Title") == "Example 3", "제목이 바뀐다")
        # 숨김
        self.icon(1, flags=8, state=1)
        self.until(lambda: self.get(item, "Status") == "Passive", "숨는다")
        self.icon(1, flags=8, state=0)
        self.until(lambda: self.get(item, "Status") == "Active", "다시 보인다")
        # 누름
        self.call(item, "/StatusNotifierItem", "org.kde.StatusNotifierItem", "Activate", GLib.Variant("(ii)", (0, 0)))
        press = "70 2000 5 513\n70 2000 5 514\n70 2000 5 515\n70 2000 5 514\n"
        self.until(lambda: self.file("heard") == press, "누름이 간다")
        # 앱 메뉴에서 또 열면 프로그램을 더 띄우지 않고 누른 것으로 친다
        self.assertEqual(0, self.start().wait(20))
        self.until(lambda: self.file("heard") == press * 2, "또 열면 누름이 간다")
        self.assertEqual(1, len(self.file("program").splitlines()))
        # 메뉴
        layout = self.call(item, "/MenuBar", "com.canonical.dbusmenu", "GetLayout", GLib.Variant("(iias)", (0, -1, [])))[1]
        self.assertEqual([(1, "열기"), (2, None), (3, "끝내기")], [(i, p.get("label")) for i, p, _ in layout[2]])
        event = lambda i: self.call(item, "/MenuBar", "com.canonical.dbusmenu", "Event", GLib.Variant("(isvu)", (i, "clicked", GLib.Variant("i", 0), 0)))
        event(1)
        self.until(lambda: self.file("heard") == press * 3, "'열기' 도 누름이다")
        event(3)
        self.assertEqual(0, self.tray.wait(20))
        self.assertIn("--end-session", self.file("ended"), "프로그램에 먼저 알린다")
        self.assertIn("-k", self.file("server"), "남은 것을 끝낸다")
        self.until(lambda: not self.items(), "아이콘이 사라진다")

    def test_program_ends(self):
        """프로그램이 죽으면 아이콘이 사라진다. 다시 열면 같은 tray.py 가 다시 띄운다"""
        self.icon(0, flags=5)
        item = self.until(self.items, "트레이에 오른다")[0]
        self.assertEqual("application-x-executable", self.get(item, "IconName"), "그림이 없으면")
        open(self.t + "/stop", "w").close()
        self.say("gone 300")
        self.until(lambda: not self.items(), "아이콘이 사라진다")
        self.assertEqual(None, self.tray.poll(), "스스로 업데이트하고 다시 뜰 때를 잠시 기다린다")
        time.sleep(1)
        self.assertEqual(0, self.start().wait(20))
        self.until(lambda: len(self.file("program").splitlines()) == 2, "다시 띄운다")

    def test_watcher_restarts(self):
        """데스크탑의 트레이가 다시 떠도 아이콘이 돌아온다"""
        self.icon(0)
        self.until(self.items, "트레이에 오른다")
        subprocess.run(["pkill", "-KILL", "-x", "kded6"], check=True)
        kded()
        self.until(self.items, "돌아온다")


def kded():
    subprocess.Popen(["kded6"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


if __name__ == "__main__":
    signal.signal(signal.SIGCHLD, signal.SIG_DFL)
    kded()
    unittest.main()
