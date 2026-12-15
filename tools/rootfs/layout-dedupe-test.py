#!/usr/bin/env python3
"""guest/assets/linux/pocketop-layout-dedupe.py 시험 (pocketop #47): 두 벌로 저장된 것만 하나로, 사용자가 바꾼 것은 그대로. 1초.
usage: tools/rootfs/layout-dedupe-test.py"""
import os
import subprocess
import sys
import tempfile
import unittest

SCRIPT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../guest/assets/linux/pocketop-layout-dedupe.py")
LAYOUT, VIEWS = "plasma-org.kde.plasma.desktop-appletsrc", "plasmashellrc"
BAR = "io.github.gjaku1031.pocketop.bar"


def widget(panel, n, plugin, conf="", extra=""):
    s = f"[Containments][{panel}][Applets][{n}]\nimmutability=1\nplugin={plugin}\n{extra}\n"
    return s + (f"[Containments][{panel}][Applets][{n}][Configuration][General]\n{conf}\n\n" if conf else "")


def panel(n, location, widgets, ids):
    return (f"[Containments][{n}]\nformfactor=2\nlastScreen=0\nlocation={location}\nplugin=org.kde.panel\n\n" + widgets
            + f"[Containments][{n}][General]\nAppletOrder={';'.join(map(str, ids))}\n\n")


def view(n, thickness=60):
    return f"[PlasmaViews][Panel {n}]\nfloating=1\npanelVisibility=1\n\n[PlasmaViews][Panel {n}][Defaults]\nthickness={thickness}\n\n"


def dock(n, w, launchers="a,b"):
    return panel(n, 5, widget(n, w, "org.kde.plasma.icontasks", "launchers=" + launchers), [w])


DESKTOP = "[ActionPlugins][0]\nRightButton;NoModifier=org.kde.contextmenu\n\n[Containments][1]\nplugin=org.kde.plasma.folder\n\n"
TOP_ONE = panel(25, 3, widget(25, 27, BAR, "part=connect") + widget(25, 30, "org.kde.plasma.systemtray") + widget(25, 45, BAR, "part=status"), [27, 30, 45])
TOP_TWO = panel(25, 3, widget(25, 27, BAR, "part=connect") + widget(25, 30, "org.kde.plasma.systemtray") + widget(25, 42, BAR, "part=status")
                + widget(25, 45, BAR, "part=status"), [27, 30, 45, 42])


class Dedupe(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)

    def path(self, name):
        return os.path.join(self.dir.name, name)

    def read(self, name):
        with open(self.path(name), encoding="utf-8") as f:
            return f.read()

    def write(self, layout, views):
        for name, text in ((LAYOUT, layout), (VIEWS, views)):
            with open(self.path(name), "w", encoding="utf-8") as f:
                f.write(text)

    def run_it(self):
        subprocess.run([sys.executable, SCRIPT, self.dir.name], check=True, capture_output=True)

    def same(self, layout, views):
        self.write(layout, views)
        self.run_it()
        self.assertEqual((layout, views), (self.read(LAYOUT), self.read(VIEWS)))
        self.assertFalse(os.path.exists(self.path(LAYOUT + ".before-dedupe")))

    def test_두_벌을_하나로_하고_앞의_파일을_남긴다(self):
        layout, views = DESKTOP + TOP_TWO + dock(43, 44) + dock(46, 47), view(25, 34) + view(43) + view(46)
        self.write(layout, views)
        self.run_it()
        self.assertEqual(DESKTOP + TOP_ONE + dock(43, 44), self.read(LAYOUT))
        self.assertEqual(view(25, 34) + view(43), self.read(VIEWS))
        self.assertEqual(layout, self.read(LAYOUT + ".before-dedupe"))
        self.assertEqual(views, self.read(VIEWS + ".before-dedupe"))

    def test_한_벌이면_한_글자도_바꾸지_않는다(self):
        self.same(DESKTOP + TOP_ONE + dock(43, 44), view(25, 34) + view(43))

    def test_설정이_다른_Pocketop_위젯은_둔다(self):
        self.same(TOP_TWO.replace("[Applets][45][Configuration][General]\npart=status", "[Applets][45][Configuration][General]\npart=status\nmine=1"), view(25))

    def test_다른_위젯은_같아도_둔다(self):
        sep = "org.kde.plasma.panelspacer"
        self.same(panel(25, 3, widget(25, 1, sep) + widget(25, 2, BAR, "part=status") + widget(25, 3, sep), [1, 2, 3]), view(25))

    def test_아이콘이나_두께나_자리가_다른_독은_둔다(self):
        for other, views in ((dock(46, 47, "a,c"), view(46)), (dock(46, 47), view(46, 80)), (dock(46, 47).replace("location=5", "location=6"), view(46))):
            with self.subTest(other=other, views=views):
                self.setUp()
                self.same(dock(43, 44) + other, view(43) + views)

    def test_차례에_같은_번호가_두_번_있어도_하나뿐인_위젯은_둔다(self):
        self.same(TOP_ONE.replace("AppletOrder=27;30;45", "AppletOrder=27;30;45;45"), view(25))

    def test_한_번만_한다(self):
        self.same(DESKTOP + TOP_ONE, view(25))
        layout = DESKTOP + TOP_TWO
        self.write(layout, view(25))
        self.run_it()
        self.assertEqual(layout, self.read(LAYOUT))

    def test_파일이_없어도_된다(self):
        self.run_it()
        self.assertEqual(["pocketop"], os.listdir(self.dir.name))


if __name__ == "__main__":
    unittest.main()
