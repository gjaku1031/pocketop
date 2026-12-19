#!/usr/bin/python3
"""컨테이너 안 (tools/rootfs/wine-tray-test.sh 가 부른다): 폴더의 도우미 /wine/tray.py 를 흉내 Wine 으로 띄워 KDE 의 트레이 감시자에 무엇이 오르는지 본다."""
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
# 진짜 Wine 의 흉내. 도우미 자리(tray.exe): $T/say 에 적힌 줄을 말하고, 들은 줄을 $T/heard 에 적는다. taskkill 은 $T/killed 에 적는다
WINE = """#!/bin/bash
case $1 in
  *tray.exe) echo $$ > $T/helper; tail -n +1 -f $T/say & trap "kill $!" EXIT; cat >> $T/heard ;;
  taskkill) echo "$*" >> $T/killed ;;
esac
"""


def hex16(s):
    return s.encode("utf-16-le").hex()


def data(hwnd=70, number=5, flags=7, message=2000, tip="Example", color=b"", mask=b"", size=2, state=0, info=""):
    """Wine 의 struct notify_data 와 그림"""
    u = lambda s, n: s.encode("utf-16-le").ljust(n * 2, b"\0")
    return struct.pack("<iIII4I256sII512sI128sI16s4I", hwnd, number, flags, message, size, size, 1, 32, u(tip, 128), state, 1, u(info, 256), 0, u("", 64), 0, b"", 0, 0, 0, 0) + mask + color


class WineTray(unittest.TestCase):
    """폴더 하나의 도우미 tray.py. 진짜 Wine 은 흉내(WINE), /proc 도 흉내: $T/proc 에 둔 것이 그 폴더에서 도는 프로그램이다"""

    def setUp(self):
        self.t = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.t)
        self.prefix = self.t + "/prefix"
        for d in ("bin", "proc", "prefix"):
            os.mkdir(os.path.join(self.t, d))
        with open(self.t + "/bin/wine", "w") as f:
            f.write(WINE)
        os.chmod(self.t + "/bin/wine", 0o755)
        open(self.t + "/say", "w").close()
        self.program(300, "C:\\app\\Example.exe")
        self.env = dict(os.environ, T=self.t, POCKETOP_LANG="ko", POCKETOP_WINE_REAL=self.t + "/bin/wine", POCKETOP_WINE_PROC=self.t + "/proc",
                        POCKETOP_WINE_TRAY_GRACE="1", POCKETOP_WINE_TRAY_LOOK="1", POCKETOP_WINE_TRAY_QUIT="2")
        self.tray = self.start()
        self.addCleanup(self.tray.wait)
        self.addCleanup(self.tray.kill)
        self.until(lambda: self.file("helper"), "tray.exe 가 뜬다")
        self.say("ready")

    def program(self, pid, path):
        """그 폴더에서 도는 윈도우 프로그램 하나 (흉내 /proc)"""
        d = "%s/proc/%d" % (self.t, pid)
        os.mkdir(d)
        for name, value in (("cmdline", path.encode() + b"\0"), ("environ", b"WINEPREFIX=" + self.prefix.encode() + b"\0"), ("comm", b"x\n")):
            with open(d + "/" + name, "wb") as f:
                f.write(value)

    def start(self):
        return subprocess.Popen([sys.executable, "/wine/tray.py", self.prefix], env=self.env)

    def say(self, line):
        with open(self.t + "/say", "a") as f:
            f.write(line + "\n")

    def icon(self, what, *args, pid=300, **kw):
        self.say("%d %d %s" % (what, pid, data(*args, **kw).hex()))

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

    def event(self, item, number):
        self.call(item, "/MenuBar", "com.canonical.dbusmenu", "Event", GLib.Variant("(isvu)", (number, "clicked", GLib.Variant("i", 0), 0)))

    def test_icon_press_menu(self):
        """아이콘의 이름은 그 프로그램의 실행 파일 이름 (tray.exe 의 name 줄). 그림·글·숨김이 따라가고, 누르면 프로그램에 누름이 간다"""
        self.with_lock_number()
        self.say("name 300 " + hex16("Example.exe"))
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
        layout = self.call(item, "/MenuBar", "com.canonical.dbusmenu", "GetLayout", GLib.Variant("(iias)", (0, -1, [])))[1]
        self.assertEqual([(1, "열기"), (2, None), (3, "끝내기")], [(i, p.get("label")) for i, p, _ in layout[2]])
        self.event(item, 1)
        self.until(lambda: self.file("heard") == press * 2, "'열기' 도 누름이다")

    def with_lock_number(self):
        self.until(lambda: self.file("prefix/.pocketop-tray.pid").strip() == str(self.tray.pid), "번호 파일에 제 번호를 적는다")

    def test_quit_ends_that_program_only(self):
        """'끝내기' 는 그 프로그램에만 윈도우를 끌 때의 말을 보낸다 (tray.exe 에 번호 한 줄). 끝나면 끝내 버리지 않는다"""
        self.program(400, "C:\\other\\Other.exe")
        self.icon(0, flags=5)
        self.icon(0, hwnd=80, flags=5, pid=400)
        self.until(lambda: len(self.items()) == 2, "둘 다 오른다")
        first = [i for i in self.items() if self.get(i, "Title") == "Example"]
        self.event(first[0] if first else self.items()[0], 3)
        self.until(lambda: self.file("heard") in ("300\n", "400\n"), "그 프로그램의 번호만 간다")
        who = self.file("heard").strip()
        shutil.rmtree("%s/proc/%s" % (self.t, who))
        self.say("gone " + who)
        self.until(lambda: len(self.items()) == 1, "그 아이콘만 사라진다")
        time.sleep(3)
        self.assertEqual("", self.file("killed"), "스스로 끝났으면 끝내 버리지 않는다")
        self.assertIsNone(self.tray.poll(), "다른 프로그램이 남아 도우미는 그대로")

    def test_quit_forces_a_stuck_program(self):
        """끝내라는 말에 QUIT 초 안에 끝나지 않으면 taskkill 로 끝낸다"""
        self.icon(0, flags=5)
        item = self.until(self.items, "트레이에 오른다")[0]
        self.event(item, 3)
        self.until(lambda: self.file("killed"), "끝내 버린다", limit=10)
        self.assertEqual("taskkill /f /pid 300\n", self.file("killed"))

    def test_idle_exit(self):
        """프로그램도 아이콘도 없으면 GRACE 초 뒤 끝나 tray.exe 를 닫는다 (그래야 wineserver 가 끝난다). 아이콘이 있는 동안은 남는다"""
        self.icon(0, flags=5)
        self.until(self.items, "트레이에 오른다")
        shutil.rmtree(self.t + "/proc/300")
        time.sleep(3)
        self.assertIsNone(self.tray.poll(), "아이콘이 남아 있으면 끝나지 않는다")
        self.say("gone 300")
        self.until(lambda: not self.items(), "아이콘이 사라진다")
        self.assertEqual(0, self.tray.wait(15))
        self.assertFalse(os.path.exists(os.path.join(self.t, "prefix/.pocketop-tray.pid")), "번호 파일을 거둔다")

    def test_one_per_prefix(self):
        """같은 폴더의 도우미는 하나: 둘째는 바로 끝난다"""
        self.with_lock_number()
        self.assertEqual(0, self.start().wait(10))
        self.assertIsNone(self.tray.poll())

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
