#!/usr/bin/python3
"""즐겨찾기 타일과 검색창의 게스트 스크립트(guest/assets/linux/pocketop-favourite.py) 시험 (#157, #160). 임시 홈과 가짜 gdbus·gio·세션 버스로, 몇 초.
진짜 KWin 의 창 목록과 앞으로 부르기는 tools/rootfs/desktop-ext-test.sh find-window 가 본다.
usage: python3 tools/rootfs/favourite-test.py
"""
import json
import os
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time
import unittest

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SCRIPT = os.path.join(ROOT, "guest/assets/linux/pocketop-favourite.py")

# 열려 있는 창은 $FAKE/window 의 이름 하나. 부른 것은 $FAKE/log 에
GDBUS = r"""#!/bin/bash
case "$*" in
  *krunner1.Match*) [ -s "$FAKE/window" ] && echo "([('0_{11-22}', 'x', '', 0, 1.0, {}), ('0_{33-44}', 'y', '', 0, 1.0, {})],)" ;;
  *getWindowInfo*55-66*) echo "({'caption': <'x'>},)" ;;
  *getWindowInfo*33-44*) echo "({'desktopFile': <'$(cat "$FAKE/window")'>, 'resourceClass': <'other'>},)" ;;
  *getWindowInfo*) echo "({'desktopFile': <'not.this'>, 'resourceClass': <'not.this'>},)" ;;
  *krunner1.Run*) echo "front $*" >> "$FAKE/log" ;;
  *loadScript*) for a; do case $a in *.js) cp "$a" "$FAKE/script.js" ;; esac; done; echo "(7,)" ;;
  *Script.run*) echo "run $*" >> "$FAKE/log" ;;
esac
"""
GIO = r"""#!/bin/bash
echo "gio $* session=$FROM_SESSION" >> "$FAKE/log"
[ -e "$FAKE/broken" ] && exit 1
[ -e "$FAKE/windowless" ] || basename "$2" .desktop > "$FAKE/window"
exit 0
"""


def png(side):
    return b"\x89PNG\r\n\x1a\n" + struct.pack(">I", 13) + b"IHDR" + struct.pack(">II", side, side) + b"\x08\x06\0\0\0"


def message(kind, fields, text):
    body = struct.pack("<I", len(text)) + text + b"\0"
    return struct.pack("<cBBBIII", b"l", kind, 0, 1, len(body), 9, len(fields)) + fields + b"\0" * (-len(fields) % 8) + body


def fake_bus(server, script, answer, plain):
    """세션 버스와 KWin 노릇: 인증하고 이름을 준 뒤, 스크립트가 실리면 answer 를 부름으로 보낸다. plain 이면 이름을 대야 받는다"""
    c, _ = server.accept()
    with c, c.makefile("rb") as f:
        f.read(1)
        while (line := f.readline()) != b"BEGIN\r\n":
            known = line.startswith(b"AUTH EXTERNAL ") if plain else line == b"DATA\r\n"
            c.sendall(b"OK 12\r\n" if known else b"REJECTED EXTERNAL\r\n" if plain else b"DATA\r\n")
        head = f.read(16)
        f.read((struct.unpack("<I", head[12:])[0] + 7) & ~7)
        c.sendall(message(2, b"", b":1.7") + message(4, b"signal", b"x"))
        while answer is not None and not os.path.exists(script):
            time.sleep(0.02)
        if answer is not None:
            c.sendall(message(1, b"other.Interface", b"no") + message(1, b"io.github.gjaku1031.pocketop.Search", answer))
        f.read()


class FavouriteTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.top = os.path.realpath(tmp.name)
        for d in ("bin", "run", "home", "fake", "share/applications", "mine/applications", "share/icons/hicolor/128x128/apps", "share/pixmaps"):
            os.makedirs(os.path.join(self.top, d))
        for name, text in (("gdbus", GDBUS), ("gio", GIO)):
            self.put("bin/" + name, text)
            os.chmod(os.path.join(self.top, "bin", name), 0o755)
        self.put("run/pocketop-session-env", 'declare -x FROM_SESSION="yes"\ndeclare -x POCKETOP_FAVOURITE="session"\n')
        self.env = {"PATH": os.path.join(self.top, "bin") + ":/usr/bin:/bin", "HOME": os.path.join(self.top, "home"), "FAKE": os.path.join(self.top, "fake"),
                    "XDG_RUNTIME_DIR": os.path.join(self.top, "run"), "XDG_DATA_HOME": os.path.join(self.top, "mine"), "XDG_DATA_DIRS": os.path.join(self.top, "share"),
                    "LANG": "ko_KR.UTF-8", "POCKETOP_WINDOW_WAIT": "1", "POCKETOP_SESSION_WAIT": "0.3", "POCKETOP_FAVOURITE": "mark"}

    def put(self, path, data):
        with open(os.path.join(self.top, path), "wb") as f:
            f.write(data if isinstance(data, bytes) else data.encode())

    def entry(self, key, more="", where="share", name="앱"):
        self.put("%s/applications/%s.desktop" % (where, key), "[Desktop Entry]\nType=Application\nName=%s\nExec=%s %%U\n%s\n[Desktop Action new]\nName=다른 것\n" % (name, key, more))

    def run_it(self, *args, **env):
        return subprocess.run([sys.executable, SCRIPT, *args], env={**self.env, **env}, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                              timeout=60, check=False, text=True)

    def log(self):
        try:
            with open(os.path.join(self.top, "fake/log"), encoding="utf-8") as f:
                return f.read()
        except FileNotFoundError:
            return ""

    # ---- 목록 ----
    def test_메뉴에_나오는_것만_제_언어의_이름으로(self):
        self.entry("org.kde.kate", "Name[ko]=케이트\nIcon=kate", name="Kate")
        self.entry("z-plain", name="Alpha")
        self.entry("hidden", "NoDisplay=true")
        self.entry("top", "Terminal=true")
        self.entry("gnome-only", "OnlyShowIn=GNOME;")
        self.entry("not-kde", "NotShowIn=KDE;")
        self.entry("both", "OnlyShowIn=GNOME;KDE;", name="Both")
        self.entry("gone")
        self.put("mine/applications/gone.desktop", "[Desktop Entry]\nType=Application\nHidden=true\n")   # 내 폴더에서 가린 것
        self.put("share/icons/hicolor/128x128/apps/kate.png", png(128))
        r = self.run_it("apps")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertEqual(r.stdout.splitlines(), ["z-plain\tAlpha\t", "both\tBoth\t", "org.kde.kate\t케이트\t%s/share/icons/hicolor/128x128/apps/kate.png" % self.top])
        self.assertIn("\tKate\t", self.run_it("apps", LANG="en_US.UTF-8").stdout)

    def test_아이콘은_그릴_수_있는_PNG_만_링크를_푼_자리로(self):
        self.put("share/real.png", png(64))
        os.symlink("../real.png", os.path.join(self.top, "share/pixmaps/linked.png"))
        self.put("share/big.png", png(1024))
        self.put("share/fake.png", "<svg/>")
        self.entry("a", "Icon=linked", name="A")
        self.entry("b", "Icon=%s/share/big.png" % self.top, name="B")
        self.entry("c", "Icon=%s/share/fake.png" % self.top, name="C")
        self.assertEqual([l.split("\t")[2] for l in self.run_it("apps").stdout.splitlines()], [self.top + "/share/real.png", "", ""])

    # ---- 열기 ----
    def test_없으면_세션의_환경으로_띄우고_창을_기다린다(self):
        self.entry("org.kde.dolphin")
        r = self.run_it("open", "org.kde.dolphin")
        self.assertEqual((r.returncode, r.stderr), (0, ""))
        self.assertEqual(self.log(), "gio launch %s/share/applications/org.kde.dolphin.desktop session=yes\n" % self.top)

    def test_떠_있으면_띄우지_않고_앞뒤를_바꾼다(self):
        self.entry("org.kde.dolphin", "StartupWMClass=Dolphin")
        self.put("fake/window", "org.kde.dolphin")
        for args, front in ((["open", "org.kde.dolphin"], "false"), (["open", "org.kde.dolphin", "front"], "true")):
            self.assertEqual(self.run_it(*args).returncode, 0)
            with open(os.path.join(self.top, "fake/script.js"), encoding="utf-8") as f:
                self.assertEqual(f.readline(), 'const names = ["dolphin", "org.kde.dolphin"], front = %s;\n' % front)
        self.assertNotIn("gio", self.log())
        self.assertIn("/Scripting/Script7", self.log())

    def test_안_된_까닭마다_끝_코드가_다르다(self):
        self.entry("app")
        self.assertEqual(self.run_it("open", "nope").returncode, 3)
        self.put("fake/windowless", "")
        self.assertEqual(self.run_it("open", "app").returncode, 5)
        self.put("fake/broken", "")
        self.assertEqual(self.run_it("open", "app").returncode, 4)
        os.remove(os.path.join(self.top, "run/pocketop-session-env"))
        self.assertEqual(self.run_it("open", "app").returncode, 6)

    # ---- 창 (검색창) ----
    def windows(self, answer, plain=False):
        """bus 를 세우고 windows 를 돌린다"""
        path = os.path.join(self.top, "run/bus")
        with socket.socket(socket.AF_UNIX) as server:
            server.bind(path)
            server.listen()
            t = threading.Thread(target=fake_bus, args=(server, os.path.join(self.top, "fake/script.js"), answer, plain), daemon=True)
            t.start()
            self.put("run/pocketop-session-env", 'declare -x DBUS_SESSION_BUS_ADDRESS="unix:path=%s,guid=12"\n' % path)
            r = self.run_it("windows", POCKETOP_KWIN_WAIT="1")
            t.join(5)
        os.remove(path)
        return r

    def test_열린_창은_KWin_이_준_차례로_앱_이름과_함께(self):
        self.entry("org.kde.kate", "Name[ko]=케이트")
        self.entry("settings", "StartupWMClass=KdeSettings", name="설정")
        found = [["{1-a}", "글\t하나\n둘", "org.kde.kate", "kate"], ["{2-b}", "", "", "kdesettings"], ["{3-c}", "메모장", "", "notepad.exe"]]
        for plain in (False, True):
            r = self.windows(json.dumps(found).encode(), plain)
            self.assertEqual((r.returncode, r.stderr), (0, ""))
            self.assertEqual(r.stdout.splitlines(), ["{1-a}\t글 하나 둘\t케이트\torg.kde.kate", "{2-b}\t\t설정\tkdesettings", "{3-c}\t메모장\tnotepad.exe\tnotepad.exe"])
        with open(os.path.join(self.top, "fake/script.js"), encoding="utf-8") as f:
            self.assertEqual(f.readline(), 'const to = ":1.7", ours = "io.github.gjaku1031.pocketop.Search";\n')

    def test_목록을_받지_못하면_4_이고_받은_글은_찍지_않는다(self):
        self.assertEqual(self.windows(None).returncode, 4)
        r = self.windows(b'[["secret')
        self.assertEqual((r.returncode, r.stdout, r.stderr), (4, "", "windows: JSONDecodeError\n"))
        self.assertEqual(self.run_it("windows").returncode, 4, "버스가 없다")
        os.remove(os.path.join(self.top, "run/pocketop-session-env"))
        for args in (["windows"], ["focus", "{55-66}"]):
            self.assertEqual(self.run_it(*args).returncode, 6)

    def test_창을_앞으로_부르고_없으면_3(self):
        self.assertEqual(self.run_it("focus", "{55-66}").returncode, 0)
        self.assertIn("org.kde.krunner1.Run 0_{55-66}", self.log())
        for gone in ("{11-22}", "x'", "0_{55-66}"):
            self.assertEqual(self.run_it("focus", gone).returncode, 3)
        self.assertEqual(self.log().count("front"), 1)

    # ---- 명령 ----
    def test_명령은_적은_그대로_돌고_끝_코드와_출력이_남는다(self):
        r = self.run_it("command", "echo \"a  b\" | tr a c; echo '$HOME' >&2; exit 7")
        self.assertEqual((r.returncode, r.stdout, r.stderr), (7, "c  b\n", "$HOME\n"))
        self.assertEqual(self.run_it("command", "no-such-command-x").returncode, 127)

    def test_데스크탑이_떠_있을_때만_세션의_환경을_입고_표시는_지킨다(self):
        show = 'echo "${FROM_SESSION:-no} $POCKETOP_FAVOURITE ${POCKETOP_DESKTOP_UP:-none}"'
        self.assertEqual(self.run_it("command", show, POCKETOP_DESKTOP_UP="1").stdout, "yes mark none\n")
        self.assertEqual(self.run_it("command", show, POCKETOP_DESKTOP_UP="0").stdout, "no mark none\n")

    def test_막혀_온_TERM_을_푼다(self):
        out = subprocess.run([sys.executable, "-c", "import signal, subprocess, sys\nsignal.pthread_sigmask(signal.SIG_BLOCK, [signal.SIGTERM])\n"
                              "sys.exit(subprocess.run([sys.executable, sys.argv[1], 'command', 'grep SigBlk /proc/self/status']).returncode)", SCRIPT],
                             env=self.env, stdout=subprocess.PIPE, text=True, check=True).stdout
        self.assertEqual(int(out.split()[1], 16), 0)

    def test_모르는_말은_2(self):
        for args in ([], ["open"], ["command"], ["nope"], ["command", "a", "b"], ["windows", "a"], ["focus"]):
            self.assertEqual(self.run_it(*args).returncode, 2, args)


if __name__ == "__main__":
    unittest.main()
