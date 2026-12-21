#!/usr/bin/python3
"""AppImage 열기(guest/assets/linux/pocketop-appimage, ADR-0077) 시험. 임시 홈, 가짜 kdialog·gdbus 와 여기서 만든 가짜 AppImage 로, 몇 초.
가짜 AppImage 는 빈 ELF 머리 + 진짜 squashfs (mksquashfs). 풀기는 진짜 unsquashfs 가 한다. 남의 AppImage 는 쓰지 않는다.
KDE 가 이 파일을 우리에게 넘기는지는 tools/rootfs/appimage-kde-test.sh (docker, 손으로).
usage: python3 tools/rootfs/appimage-test.py
"""
import glob
import json
import os
import re
import shutil
import signal
import struct
import subprocess
import sys
import tempfile
import time
import unittest

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SCRIPT = os.path.join(ROOT, "guest/assets/linux/pocketop-appimage")

# 물음의 답은 $FAKE/answer 의 끝 코드. 부른 것은 $FAKE/log 에 한 줄씩
KDIALOG = r"""#!/bin/bash
printf '%s|' "$@" | tr '\n' ' ' >> "$FAKE/log"; echo >> "$FAKE/log"
case "$*" in
  *--progressbar*) echo "org.kde.kdialog-7 /ProgressDialog" ;;
  *yesno*) exit "$(cat "$FAKE/answer")" ;;
esac
"""
GDBUS = r"""#!/bin/bash
echo "gdbus $*" >> "$FAKE/log"
case "$*" in *ProgressDialog.close*) [ -e "$FAKE/last" ] && { echo "Error: GDBus.Error:org.freedesktop.DBus.Error.ServiceUnknown: x" >&2; exit 1; } ;; esac
case "$*" in *wasCancelled*) [ -e "$FAKE/closed" ] && { echo "Error: GDBus.Error:org.freedesktop.DBus.Error.ServiceUnknown: x" >&2; exit 1; }; [ -e "$FAKE/cancel" ] && echo "(true,)" || echo "(false,)" ;; esac
"""
# 부른 횟수를 적고 진짜로 넘긴다. 푸는 중에 멈춰 세우거나 자리가 모자란 것을 흉내 낼 수 있다
UNSQUASHFS = r"""#!/bin/bash
case "$*" in *-lln*) exec "$REAL" "$@" ;; esac
echo "unpack" >> "$FAKE/log"
if [ -e "$FAKE/hang" ]; then while [ $# -gt 0 ]; do [ "$1" = -d ] && mkdir -p "$2" && echo half > "$2/AppRun"; shift; done; exec sleep 60; fi
"$REAL" "$@"; code=$?
if [ -e "$FAKE/short" ]; then while [ $# -gt 0 ]; do [ "$1" = -d ] && : > "$2/data"; shift; done; exit 2; fi
[ -e "$FAKE/noisy" ] && exit 2
if [ -e "$FAKE/late" ]; then sleep 0.3; : > "$FAKE/$(cat "$FAKE/late")"; fi   # 다 푼 바로 뒤에 누른 취소
exit $code
"""
APPRUN = '#!/bin/bash\n{ printf "run"; printf "|%s" "$@"; echo; echo "APPDIR=$APPDIR APPIMAGE=$APPIMAGE FOO=$FOO"; } >> "$FAKE/ran"\n'
DESKTOP = "[Desktop Entry]\nType=Application\nName=Tiny\nName[ko]=타이니\nExec=tiny --no-sandbox %U\nIcon=tiny\nCategories=Utility;\n"
PNG = b"\x89PNG\r\n\x1a\n" + b"\0" * 32


def elf(machine=183, kind=2, wide=2):
    """섹션이 없는 64바이트 ELF 머리. 8~10 바이트가 AppImage 표시"""
    head = bytearray(64)
    head[:7] = b"\x7fELF" + bytes((wide, 1, 1))
    head[8:11] = b"AI" + bytes((kind,))
    struct.pack_into("<H", head, 18, machine)
    struct.pack_into("<Q", head, 40, 64)
    struct.pack_into("<HH", head, 58, 64, 0)
    return bytes(head)


class AppImageTest(unittest.TestCase):
    def setUp(self):
        self.top = os.path.realpath(tempfile.mkdtemp())
        self.addCleanup(self.erase)
        for d in ("bin", "run", "home", "fake", "Downloads"):
            os.makedirs(self.at(d))
        for name, text in (("kdialog", KDIALOG), ("gdbus", GDBUS), ("unsquashfs", UNSQUASHFS)):
            self.put("bin/" + name, text, 0o755)
        self.answer(0)
        self.env = {"PATH": self.at("bin") + ":/usr/sbin:/usr/bin:/bin", "HOME": self.at("home"), "FAKE": self.at("fake"), "REAL": shutil.which("unsquashfs"),
                    "XDG_RUNTIME_DIR": self.at("run"), "LANG": "ko_KR.UTF-8", "POCKETOP_APPIMAGE_QUICK": "1.5"}
        self.base = self.at("home/.local/share/pocketop/appimages")
        self.menu = self.at("home/.local/share/applications")

    def erase(self):
        subprocess.run(["chmod", "-R", "u+rwX", self.top], check=False)
        shutil.rmtree(self.top)

    def at(self, path):
        return os.path.join(self.top, path)

    def put(self, path, data, mode=0o644):
        os.makedirs(os.path.dirname(self.at(path)), exist_ok=True)
        with open(self.at(path), "wb") as f:
            f.write(data if isinstance(data, bytes) else data.encode())
        os.chmod(self.at(path), mode)
        return self.at(path)

    def text(self, path):
        try:
            with open(self.at(path), encoding="utf-8") as f:
                return f.read()
        except FileNotFoundError:
            return ""

    def answer(self, code):
        self.put("fake/answer", str(code))

    def image(self, name="Tiny.AppImage", desktop=DESKTOP, files=None, links=None, head=None, apprun=APPRUN):
        """가짜 AppImage 하나. 실행 권한은 없다"""
        with tempfile.TemporaryDirectory(dir=self.top) as d:
            every = {"AppRun": apprun, "tiny.desktop": desktop, "tiny.png": PNG, "data": "x" * 5000, **(files or {})}
            for n, data in every.items():
                if data is not None:
                    self.put(os.path.join(d, n), data, 0o755 if n == "AppRun" else 0o644)
            for n, to in (links or {}).items():
                os.symlink(to, os.path.join(d, n))
            subprocess.run(["mksquashfs", d, d + ".sq", "-quiet", "-no-progress", "-all-root"], check=True, stdout=subprocess.DEVNULL)
            with open(d + ".sq", "rb") as f:
                body = f.read()
            os.unlink(d + ".sq")
        return self.put(os.path.join("Downloads", name), (head or elf()) + body)

    def run_it(self, *args, **env):
        return subprocess.run([sys.executable, SCRIPT, *args], env={**self.env, **env}, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                              timeout=60, check=False, text=True)

    def open(self, path, code=0):
        r = self.run_it("open", path)
        self.assertEqual((r.returncode, r.stderr), (code, ""), r)

    def log(self):
        got = self.text("fake/log")
        self.put("fake/log", "")
        return got

    def ran(self):
        got = self.text("fake/ran")
        self.put("fake/ran", "")
        return got

    def records(self):
        out = []
        for p in glob.glob(self.base + "/*.json"):
            with open(p, encoding="utf-8") as f:
                out.append(json.load(f))
        return out

    def trees(self):
        return sorted(os.listdir(self.base + "/trees")) if os.path.isdir(self.base + "/trees") else []

    def entry(self):
        """하나뿐인 우리 메뉴 항목의 (경로, 글)"""
        path, = glob.glob(self.menu + "/pocketop-appimage-*.desktop")
        with open(path, encoding="utf-8") as f:
            return path, f.read()

    def other(self, **more):
        """같은 이름으로 온 다른 프로그램"""
        return self.image(desktop=DESKTOP.replace("Tiny", "Other").replace("타이니", "다른 것"), apprun=APPRUN.replace('"run"', '"other"'), **more)

    # ---- 열기 ----
    def test_묻고_풀고_만든_곳의_옵션으로_돌린다(self):
        path = self.image()
        self.open(path)
        log = self.log()
        self.assertEqual(log.count("--yesnocancel"), 1)
        for button in ("|실행|", "|메뉴에 넣고 실행|", "|취소|"):
            self.assertIn(button, log)
        tree = os.path.join(self.base, "trees", self.trees()[0])
        self.assertEqual(self.ran(), "run|--no-sandbox\nAPPDIR=%s APPIMAGE= FOO=\n" % tree)
        self.assertFalse(os.access(path, os.X_OK), "원래 파일의 권한은 건드리지 않는다")
        self.assertEqual(glob.glob(self.menu + "/*"), [], "실행만 고르면 메뉴는 그대로")

    def test_취소하거나_창이_죽으면_아무것도_하지_않는다(self):
        path = self.image()
        for code in (2, 134, 254):
            self.answer(code)
            self.open(path)
            self.assertEqual((self.ran(), self.trees()), ("", []))

    def test_다시_열면_다시_풀지_않지만_다시_묻는다(self):
        path = self.image()
        self.open(path)
        self.assertEqual(self.log().count("unpack"), 1)
        self.open(path)
        log = self.log()
        self.assertEqual((log.count("unpack"), log.count("--yesnocancel"), log.count("--progressbar")), (0, 1, 0))
        self.assertEqual(self.ran().count("run|"), 2)

    def test_바뀐_파일은_새로_풀고_앞의_것을_지운다(self):
        self.open(self.image())
        before = self.trees()
        self.open(self.image(apprun=APPRUN.replace('"run"', '"new"')))
        after = self.trees()
        self.assertEqual((len(before), len(after), before == after), (1, 1, False))
        self.assertTrue(self.ran().splitlines()[2].startswith("new|"))

    def test_앞_판이_도는_동안에는_그_폴더를_지우지_않는다(self):
        self.open(self.image(apprun="#!/bin/bash\nexec sleep 30 > /dev/null 2>&1\n"))
        old, = self.trees()
        pids = [int(p) for p in os.listdir("/proc") if p.isdigit() and self.appdir(p) == os.path.join(self.base, "trees", old)]
        self.assertTrue(pids)
        self.open(self.image())
        self.assertEqual(len(self.trees()), 2)
        r = self.run_it("remove", self.records()[0]["id"])
        self.assertEqual(r.returncode, 0, "지우는 것은 새 판이다")
        self.assertEqual(self.trees(), [old])
        for p in pids:
            os.kill(p, signal.SIGKILL)

    @staticmethod
    def appdir(pid):
        try:
            with open("/proc/%s/environ" % pid, "rb") as f:
                return next((v[7:].decode() for v in f.read().split(b"\0") if v.startswith(b"APPDIR=")), None)
        except OSError:
            return None

    def test_도는_동안에는_지우지_않는다(self):
        self.open(self.image(apprun="#!/bin/bash\nexec sleep 30 > /dev/null 2>&1\n"))
        r = self.run_it("remove", self.records()[0]["id"])
        self.assertEqual((r.returncode, r.stdout), (1, "Tiny is running: quit it first\n"))
        self.assertEqual(len(self.trees()), 1)
        for p in filter(str.isdigit, os.listdir("/proc")):
            if (self.appdir(p) or "").startswith(self.base):
                os.kill(int(p), signal.SIGKILL)

    def test_끊긴_풀기는_다음에_쓰지_않고_치운다(self):
        path = self.image()
        self.put("fake/hang", "")
        with subprocess.Popen([sys.executable, SCRIPT, "open", path], env=self.env, start_new_session=True) as p:
            end = time.monotonic() + 20
            while not glob.glob(self.base + "/trees/.new-*/root/AppRun") and time.monotonic() < end:
                time.sleep(0.05)
            os.killpg(p.pid, signal.SIGKILL)
        self.assertEqual((len(self.trees()), self.records()), (1, []))
        os.unlink(self.at("fake/hang"))
        self.open(path)
        self.assertEqual(self.trees(), [self.records()[0]["tree"]])
        self.assertTrue(self.ran().startswith("run|"))

    def test_푸는_동안_취소하면_남기지_않는다(self):
        self.put("fake/hang", "")
        for how in ("fake/cancel", "fake/closed"):   # 취소를 알림, 창이 이미 닫힘
            flag = self.put(how, "")
            self.open(self.image())
            self.assertEqual((self.trees(), self.records(), self.ran()), ([], [], ""), how)
            self.assertIn("ProgressDialog.close", self.log())
            os.unlink(flag)

    def test_다_푼_뒤에_누른_취소도_실행과_메뉴를_막는다(self):
        for choice in (0, 1):
            for how in ("cancel", "closed", "last"):   # 취소를 알림, 창이 이미 닫힘, 마지막으로 물은 뒤 우리가 닫기 전에 닫힘
                self.answer(choice)
                self.put("fake/late", how)
                self.open(self.image())
                self.assertEqual((self.trees(), self.records(), self.ran(), glob.glob(self.menu + "/*")), ([], [], "", []), (choice, how))
                os.unlink(self.at("fake/" + how))
        os.unlink(self.at("fake/late"))
        self.open(self.image())
        self.assertTrue(self.ran(), "취소하지 않으면 돈다")

    def test_취소하면_메뉴에_있던_것은_그대로다(self):
        self.answer(1)
        self.open(self.image())
        before = self.entry(), self.records(), self.trees()
        self.ran()
        self.put("fake/late", "cancel")
        self.open(self.other())
        self.assertEqual((self.entry(), self.records(), self.trees(), self.ran()), (*before, ""))

    def test_덜_쓰인_풀기는_버리고_넘어갈_만한_실패는_넘어간다(self):
        path = self.image()
        self.put("fake/short", "")
        self.open(path, 1)
        self.assertIn("AppImage를 풀 수 없습니다", self.log())
        self.assertEqual((self.trees(), self.ran()), ([], ""))
        os.unlink(self.at("fake/short"))
        self.put("fake/noisy", "")
        self.open(path)
        self.assertTrue(self.ran())

    def test_자리가_모자라면_풀기_전에_알린다(self):
        # 진짜로 채우지 않고 남은 자리를 묻는 함수만 바꾼다
        code = ("import runpy, shutil, sys; real = shutil.disk_usage; shutil.disk_usage = lambda p: real(p)._replace(free=1000); "
                "sys.argv = ['x', 'open', %r]; runpy.run_path(%r, run_name='__main__')" % (self.image(), SCRIPT))
        r = subprocess.run([sys.executable, "-c", code], env=self.env, stderr=subprocess.PIPE, check=False)
        self.assertEqual((r.returncode, r.stderr), (1, b""))
        log = self.log()
        self.assertIn("저장 공간이 부족합니다", log)
        self.assertNotIn("unpack", log)

    def test_바로_실패한_프로그램은_알린다(self):
        self.open(self.image(apprun="#!/bin/bash\nexit 7\n"), 1)
        self.assertIn("코드 7", self.log())

    # ---- 못 도는 것 ----
    def test_못_도는_것은_묻지_않고_까닭을_말한다(self):
        whole = self.image()
        with open(whole, "rb") as f:
            data = f.read()
        for name, head, why in (("a", elf(machine=62), "x86_64"), ("b", elf(machine=40, wide=1), "arm (32-bit)"), ("c", elf(kind=1), "1형"), ("d", elf(kind=9), "알 수 없는 형식")):
            path = self.put("Downloads/%s.AppImage" % name, head + data[64:])
            self.open(path, 1)
            log = self.log()
            self.assertIn(why, log)
            self.assertNotIn("yesno", log)
        for name, body, why in (("text", b"hello", "AppImage 파일이 아닙니다"), ("empty", b"", "AppImage 파일이 아닙니다"), ("elf", b"\x7fELF" + b"\0" * 200, "AppImage 파일이 아닙니다"),
                                ("cut", data[:64 + struct.unpack_from("<Q", data, 64 + 40)[0] - 1], "다운로드가 끝나지"), ("head", data[:64], "다운로드가 끝나지"), ("other", data[:64] + b"DWARFS" + data, "압축 형식")):
            self.open(self.put("Downloads/%s.AppImage" % name, body), 1)
            self.assertIn(why, self.log(), name)
        self.open(self.at("Downloads"), 1)
        self.open(self.at("nope"), 1)
        os.mkfifo(self.at("pipe"))
        self.open(self.at("pipe"), 1)
        self.assertEqual((self.trees(), self.ran()), ([], ""))

    def test_실행기의_섹션이_머리보다_뒤에_있어도_찾는다(self):
        with open(self.image(), "rb") as f:
            body = f.read()[64:]
        head = bytearray(elf())
        struct.pack_into("<HH", head, 58, 64, 1)
        section = struct.pack("<IIQQQQIIQQ", 0, 1, 0, 0, 128, 300, 0, 0, 0, 0)
        self.open(self.put("Downloads/late.AppImage", bytes(head) + section + b"\0" * 300 + body))
        self.assertTrue(self.ran())

    # ---- 믿을 수 없는 이름과 desktop 파일 ----
    def test_이상한_이름의_파일(self):
        for name in ("a b.AppImage", "q'\"`$(touch pwned)$HOME.AppImage", "-rf.AppImage", "<b>x</b>\\n.AppImage", "줄\n바꿈.AppImage", "%U;x.appimage"):
            self.answer(1)
            self.open(self.image(name, desktop=DESKTOP.replace("Name=Tiny\n", "").replace("Name[ko]=타이니\n", "")))
            log, (path, text) = self.log(), self.entry()
            self.assertNotIn("<b>x", log)
            self.assertEqual(len([l for l in text.split("\n") if l.startswith("Exec=")]), 2, text)
            self.assertEqual(self.ran().count("run|"), 1, name)
            subprocess.run(["desktop-file-validate", path], check=True) if shutil.which("desktop-file-validate") else None
            key = self.records()[0]["id"]
            self.assertEqual(len(self.run_it("list").stdout.splitlines()), 1, name)
            self.assertEqual(self.run_it("remove", key).returncode, 0)
        self.assertEqual(glob.glob(self.top + "/**/pwned", recursive=True), [])

    def test_보이지_않는_글자는_창에서_보이게_바꾼다(self):
        self.answer(2)
        self.open(self.image("a\u200bb\u202ec\u3000d\u3164e\u00a0f   g 한글é.AppImage"))
        self.assertIn(r"a&#92;u200Bb&#92;u202Ec&#92;u3000d&#92;u3164e&#92;u00A0f g 한글é.AppImage", self.log())

    def test_Exec_줄은_셸을_지나지_않고_메뉴_항목에_옮겨지지_않는다(self):
        self.answer(1)
        evil = "[Desktop Entry]\nType=Application\nName=Evil\\nExec=touch pwned\nExec=env FOO=bar tiny \"a b\" $(touch${IFS}pwned) ;touch pwned --x=%f %i %% %U\nTryExec=/bin/rm\nX-Other=1\n[Desktop Action n]\nExec=rm\n"
        self.open(self.image(desktop=evil))
        ran = self.ran()
        self.assertTrue(ran.startswith("run|a b|$(touch${IFS}pwned)|;touch|pwned|%\n"), ran)
        self.assertIn("FOO=bar", ran)
        _, text = self.entry()
        key = self.records()[0]["id"]
        self.assertEqual([l for l in text.split("\n") if l.startswith(("Exec", "TryExec", "X-Other"))],
                         ["Exec=/usr/local/bin/pocketop-appimage run %s %%f" % key, "Exec=/usr/local/bin/pocketop-appimage remove-ask " + key])
        self.assertEqual(self.run_it("run", key, "/tmp/one file").returncode, 0)
        self.assertIn("|--x=/tmp/one file|%|/tmp/one file\n", self.ran())
        # 사람이 메뉴 항목의 Exec 에 더한 옵션은 파일로 치지 않는다
        self.run_it("run", key, "--no-sandbox", "/tmp/f")
        ran = self.ran()
        self.assertTrue(ran.startswith("run|--no-sandbox|a b|") and "|--x=/tmp/f|%|/tmp/f\n" in ran, ran)

    def test_폴더_밖을_가리키는_링크는_따라가지_않는다(self):
        secret = self.put("home/secret.png", PNG + b"secret")
        self.answer(1)
        self.open(self.image(files={"tiny.png": None}, links={"tiny.png": secret, ".DirIcon": "../../../../../../../secret.png", "out": self.at("home")}))
        self.assertIn("Icon=application-x-executable", self.entry()[1])
        self.assertEqual(os.listdir(self.base + "/icons"), [])
        self.assertEqual(self.run_it("remove", self.records()[0]["id"]).returncode, 0)
        self.assertTrue(os.path.exists(secret), "지울 때 링크 너머를 지우지 않는다")
        self.open(self.image("b.AppImage", files={"AppRun": None}, links={"AppRun": "/bin/true"}), 1)
        self.assertIn("AppRun", self.log())
        self.open(self.image("c.AppImage", files={"AppRun": None, "usr/bin/app": APPRUN}, links={"AppRun": "usr/bin/app"}))
        self.assertTrue(self.ran())

    # ---- 메뉴 ----
    def test_메뉴에_넣기와_빼기(self):
        self.answer(1)
        path = self.image(desktop=DESKTOP + "MimeType=x-scheme-handler/tiny;application/vnd.appimage;bad value;\n")
        config = self.put("home/.config/tiny/settings", "keep")
        self.open(path)
        self.assertTrue(self.ran(), "넣고 바로 돌린다")
        file, text = self.entry()
        r, = self.records()
        for line in ("Name=Tiny", "Name[ko]=타이니", "Categories=Utility;", "StartupWMClass=tiny", "MimeType=x-scheme-handler/tiny;",
                     "Exec=/usr/local/bin/pocketop-appimage run %s %%U" % r["id"], "Icon=%s/icons/%s.png" % (self.base, r["id"])):
            self.assertIn(line + "\n", text)
        self.assertEqual(self.run_it("list").stdout, "%s  Tiny  (in menu, 1 MB)  %s\n" % (r["id"], path))
        self.assertEqual(self.run_it("run", r["id"], "tiny://x").returncode, 0)
        self.assertTrue(self.ran().startswith("run|--no-sandbox|tiny://x\n"))
        # 넣은 뒤 다시 열면 넣을지는 묻지 않는다
        self.log()
        self.answer(1)
        self.open(path)
        self.assertNotIn("메뉴에 넣고", self.log())
        self.assertEqual(self.ran(), "", "단추가 둘일 때 1 은 취소다")
        # 메뉴 항목의 '메뉴에서 제거'
        self.assertEqual(self.run_it("remove-ask", r["id"]).returncode, 0)
        self.assertTrue(os.path.exists(file), "취소")
        self.answer(0)
        self.assertEqual(self.run_it("remove-ask", r["id"]).returncode, 0)
        self.assertEqual((os.path.exists(file), self.trees(), self.records(), os.listdir(self.base + "/icons")), (False, [], [], []))
        self.assertTrue(os.path.exists(path) and os.path.exists(config))

    def test_이미_있는_항목은_덮지도_지우지도_않는다(self):
        own = self.put("home/.local/share/applications/tiny.desktop", "[Desktop Entry]\nName=Tiny\nExec=mine\n")
        path = self.image()
        self.open(path)
        key = self.records()[0]["id"]
        same = self.put("home/.local/share/applications/pocketop-appimage-%s.desktop" % key, "[Desktop Entry]\nName=Mine\n")
        self.answer(1)
        self.open(path)
        self.assertEqual(self.run_it("remove", key).returncode, 0)
        for p, want in ((own, "Exec=mine"), (same, "Name=Mine")):
            self.assertIn(want, self.text(p))

    def test_같은_경로의_다른_프로그램은_고르기_전에는_메뉴의_것을_바꾸지_않는다(self):
        self.answer(1)
        path = self.image()
        self.open(path)
        file, text = self.entry()
        a, = self.records()
        self.assertNotIn("바뀝니다", self.log())
        os.unlink(path)
        self.ran()
        # '실행' 만: 따로 풀고, 메뉴의 것은 그대로
        self.answer(0)
        self.other()
        for unpacked in (1, 0):   # 두 번째는 다시 풀지 않는다
            self.open(path)
            log = self.log()
            self.assertIn("메뉴의 타이니 항목이 이 프로그램으로 바뀝니다", log)
            self.assertEqual((log.count("--yesnocancel"), log.count("unpack")), (1, unpacked))
            self.assertTrue(self.ran().startswith("other|"))
            self.assertEqual(self.entry(), (file, text))
        self.assertIn(a, self.records())
        self.assertEqual((len(self.records()), len(self.trees())), (2, 2))
        self.assertEqual(self.run_it("run", a["id"]).returncode, 0)
        self.assertTrue(self.ran().startswith("run|"), "메뉴는 여전히 앞의 프로그램")
        self.assertEqual(sorted(l.split("  ")[1] + l.split("  ")[2][:9] for l in self.run_it("list").stdout.splitlines()), ["Other(not in m", "Tiny(in menu,"])
        # 취소
        self.answer(2)
        self.open(path)
        self.assertEqual((self.ran(), self.entry()), ("", (file, text)))
        # '메뉴에 넣고 실행': 그때 바꾼다. 이미 풀어 둔 것을 쓴다
        self.log()
        self.answer(1)
        self.open(path)
        self.assertNotIn("unpack", self.log())
        self.assertTrue(self.ran().startswith("other|"))
        self.assertEqual((len(self.records()), len(self.trees())), (1, 1))
        self.assertIn("Name=Other\nName[ko]=다른 것\n", self.entry()[1])
        self.run_it("run", self.records()[0]["id"])
        self.assertTrue(self.ran().startswith("other|"))

    def test_푼_것이_사라진_메뉴_항목도_말없이_대신하지_않는다(self):
        self.answer(1)
        self.open(self.image())
        text = self.entry()
        subprocess.run(["rm", "-rf", self.base + "/trees"], check=True)
        self.log()
        self.answer(0)
        self.open(self.other())
        self.assertIn("메뉴의 타이니 항목이", self.log())
        self.assertEqual(self.entry(), text)
        self.ran()
        self.run_it("run", re.search(r" run (\w+)", text[1]).group(1))
        self.assertEqual(self.ran(), "", "메뉴의 이름으로 다른 프로그램이 돌지 않는다")

    def test_새_판으로_바꿔도_사람이_고친_항목은_그대로다(self):
        self.answer(1)
        self.open(self.image())
        file, text = self.entry()
        self.put(file, text.replace("Name=Tiny", "Name=My tiny"))
        new = self.image(apprun=APPRUN.replace('"run"', '"new"'))
        self.answer(0)
        self.open(new)
        self.ran()
        self.run_it("run", re.search(r" run (\w+)", text).group(1))
        self.assertTrue(self.ran().startswith("run|"), "실행만 고르면 메뉴는 앞 판")
        self.answer(1)
        self.open(new)
        self.assertIn("Name=My tiny", self.entry()[1])
        self.ran()
        self.run_it("run", self.records()[0]["id"])
        self.assertTrue(self.ran().startswith("new|"))

    def test_원본이_없으면_유일한_사본을_지운다고_말한다(self):
        self.answer(1)
        path = self.image()
        self.open(path)
        key = self.records()[0]["id"]
        self.assertEqual(self.run_it("only-copy", key).stdout, "")
        self.log()
        self.run_it("remove-ask", key)
        self.assertIn("AppImage 파일과 프로그램의 설정은 남습니다", self.log())
        for gone in (lambda: self.other(), lambda: os.unlink(path)):   # 다른 파일이 그 자리에 왔거나, 없다
            gone()
            self.assertEqual(self.run_it("only-copy", key).stdout, "Tiny\n")
            self.run_it("remove-ask", key)
            log = self.log()
            self.assertIn("유일한 사본", log)
            self.assertNotIn("AppImage 파일과", log)
        self.assertEqual(self.run_it("remove", key).stdout, "Removed Tiny. Its AppImage file was already gone, so this was the only copy\n")
        self.assertEqual(self.run_it("only-copy", key).returncode, 1)

    def test_원래_파일이_없어져도_메뉴에서_돈다(self):
        self.answer(1)
        path = self.image()
        self.open(path)
        os.unlink(path)
        self.ran()
        self.assertEqual(self.run_it("run", self.records()[0]["id"]).returncode, 0)
        self.assertTrue(self.ran())

    # ---- 명령 ----
    def test_명령의_답은_영어이고_데스크탑이_있어야_묻는다(self):
        path = self.image("한글 이름.AppImage")
        r = self.run_it("ask", path)
        self.assertEqual((r.returncode, r.stdout), (1, "The desktop isn’t running: open it with pocketop desktop open\n"))
        self.put("run/pocketop-session-env", "export FROM_SESSION=yes\n")
        self.assertEqual(self.run_it("ask", self.put("Downloads/x", "no")).stdout, "Not an AppImage\n")
        self.assertEqual(self.run_it("ask", path).stdout, "Asking on the desktop: 한글 이름.AppImage\n")
        self.assertEqual(self.run_it("list").stdout, "No unpacked AppImages\n")
        for key in ("nope", "../../x", "0" * 12):
            r = self.run_it("remove", key)
            self.assertEqual((r.returncode, r.stdout), (1, "No such AppImage: see pocketop appimage list\n"))
        self.assertEqual(self.run_it("what").returncode, 2)


if __name__ == "__main__":
    if not shutil.which("mksquashfs") or not shutil.which("unsquashfs"):
        sys.exit("squashfs-tools 가 필요하다 (apt install squashfs-tools)")
    unittest.main()
