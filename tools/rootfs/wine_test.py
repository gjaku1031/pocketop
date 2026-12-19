#!/usr/bin/python3
"""앱의 Wine(설정 › 우분투의 스위치) 스크립트 시험 (#141). tools/rootfs/wine-script-test.sh 가 우분투 26.04 컨테이너 안에서 돌린다. 네트워크는 쓰지 않는다.

진짜 Hangover 를 받아 깔고 윈도우 프로그램을 띄우는 것은 손으로 본다: 400 MB 를 받는다.
"""
import importlib.util
import io
import os
import shutil
import struct
import subprocess
import sys
import tarfile
import tempfile
import unittest

sys.dont_write_bytecode = True
REPO = os.environ.get("POCKETOP_REPO", "/repo")
WINE = REPO + "/guest/rootfs/usr/local/lib/pocketop/wine"
SBIN = REPO + "/guest/rootfs/usr/local/sbin"
spec = importlib.util.spec_from_file_location("slim", WINE + "/slim.py")
slim = importlib.util.module_from_spec(spec)
spec.loader.exec_module(slim)


def pe(*sections):
    """작은 PE 파일. sections: (이름, 내용)…. 긴 이름은 심볼 표 뒤의 글에 둔다 (Wine 의 파일처럼)"""
    strings, heads, body = b"", b"", b""
    start = 0x400
    for i, (name, data) in enumerate(sections):
        data = data.ljust(0x200, b"\0")
        if len(name) > 8:
            short = b"/%d" % (4 + len(strings))
            strings += name + b"\0"
        else:
            short = name
        heads += struct.pack("<8sIIII16x", short, len(data), 0x1000 * (i + 1), len(data), start + len(body))
        body += data
    symbols = start + len(body)
    optional = bytearray(240)
    struct.pack_into("<I", optional, 32, 0x1000)
    struct.pack_into("<I", optional, 56, 0x1000 * (len(sections) + 1))
    head = b"MZ".ljust(60, b"\0") + struct.pack("<I", 64) + b"PE\0\0"
    head += struct.pack("<HHIIIHH", 0xAA64, len(sections), 0, symbols, 1, len(optional), 0) + optional + heads
    return head.ljust(start, b"\0") + body + bytes(18) + struct.pack("<I", 4 + len(strings)) + strings


class Slim(unittest.TestCase):
    def test_debug_sections_go(self):
        full = pe((b".text", b"code"), (b".rsrc", b"icon"), (b".debug_info", b"x" * 4096), (b".debug_line", b"y" * 4096))
        small = slim.slim_pe(full)
        self.assertEqual(0x400 + 0x400, len(small))
        self.assertEqual(full[0x400:0x800], small[0x400:], "코드와 그림은 그대로")
        self.assertEqual((2, 0, 0, 0), struct.unpack_from("<HIII", small, 64 + 6), "구역 수, 심볼 표 없음")
        self.assertEqual(0x3000, struct.unpack_from("<I", small, 64 + 24 + 56)[0], "메모리 크기")
        self.assertNotIn(b".debug", small)
        self.assertEqual(small, slim.slim_pe(small), "두 번 해도 같다")

    def test_unknown_shapes_stay(self):
        """디버그 구역이 없거나, 가운데 끼었거나, PE 가 아니면 손대지 않는다"""
        for b in (pe((b".text", b"code")), pe((b".debug_info", b"x"), (b".text", b"code")), b"\x7fELF" + bytes(100), b"MZ" + bytes(200), b""):
            self.assertEqual(b, slim.slim_pe(b))

    def test_deb(self):
        """tar 안의 deb 을 줄여 다시 묶는다: dpkg 가 깔 수 있고, 깔린 것이 패키지의 기록과 같다"""
        d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, d)
        tree = d + "/tree"
        dll = pe((b".text", b"code"), (b".debug_info", b"x" * 100000))
        files = {"/usr/lib/wine/aarch64-windows/pkt.dll": dll, "/usr/lib/wine/aarch64-windows/libpkt.a": b"a", "/usr/include/pkt.h": b"h",
                 "/usr/share/pkt-wine/note": b"note"}
        for path, data in files.items():
            os.makedirs(os.path.dirname(tree + path), exist_ok=True)
            with open(tree + path, "wb") as f:
                f.write(data)
        os.symlink("note", tree + "/usr/share/pkt-wine/link")
        os.makedirs(tree + "/DEBIAN")
        with open(tree + "/DEBIAN/control", "w") as f:
            f.write("Package: pkt-wine\nVersion: 1.0~x\nArchitecture: all\nInstalled-Size: 999\nMaintainer: Test <test@example.com>\nDescription: test\n")
        subprocess.run(["dpkg-deb", "--root-owner-group", "--build", tree, d + "/pkt-wine.deb"], check=True, stdout=subprocess.DEVNULL)
        with tarfile.open(d + "/all.tar", "w") as t:
            t.add(d + "/pkt-wine.deb", "pkt-wine.deb")
            t.addfile(tarfile.TarInfo("README"), io.BytesIO())
        os.makedirs(d + "/out")
        subprocess.run([WINE + "/slim.py", d + "/all.tar", d + "/out"], check=True, stdout=subprocess.DEVNULL)
        self.assertEqual(["pkt-wine.deb"], os.listdir(d + "/out"))
        self.assertFalse(os.path.exists(d + "/all.tar"), "받은 것은 지워 자리를 비운다")
        self.addCleanup(subprocess.run, ["dpkg", "--purge", "pkt-wine"], stdout=subprocess.DEVNULL)
        subprocess.run(["dpkg", "-i", d + "/out/pkt-wine.deb"], check=True, stdout=subprocess.DEVNULL)

        def ask(*argv):
            return subprocess.run(argv, stdout=subprocess.PIPE, text=True, check=True).stdout
        self.assertEqual("1.0~x+pocketop1", ask("dpkg-query", "-W", "-f", "${Version}", "pkt-wine"))
        self.assertEqual("", ask("dpkg", "--verify", "pkt-wine"))
        listed = ask("dpkg", "-L", "pkt-wine")
        self.assertIn("/usr/share/pkt-wine/link", listed)
        self.assertNotIn("/usr/include/pkt.h", listed)
        self.assertNotIn("libpkt.a", listed)
        self.assertEqual(0x600, os.path.getsize("/usr/lib/wine/aarch64-windows/pkt.dll"))


def deb(test, d, name, version="1.0"):
    """깔 수 있는 빈 패키지 하나를 dpkg 로 깐다. 시험이 끝나면 (남았으면) 지운다"""
    tree = os.path.join(d, name)
    os.makedirs(tree + "/DEBIAN")
    with open(tree + "/DEBIAN/control", "w") as f:
        f.write("Package: %s\nVersion: %s\nArchitecture: all\nMaintainer: Test <test@example.com>\nDescription: test\n" % (name, version))
    subprocess.run(["dpkg-deb", "--root-owner-group", "--build", tree, tree + ".deb"], check=True, stdout=subprocess.DEVNULL)
    subprocess.run(["dpkg", "-i", tree + ".deb"], check=True, stdout=subprocess.DEVNULL)
    test.addCleanup(subprocess.run, ["dpkg", "--purge", name], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def status(name):
    return subprocess.run(["dpkg-query", "-W", "-f", "${db:Status-Status}", name], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True).stdout


class Switch(unittest.TestCase):
    """설정 › 우분투의 Wine 스위치가 부르는 pocketop-wine-install·pocketop-wine-remove. Hangover 를 받는 길은 손으로 본다 (wine-raise-test.sh)"""

    def setUp(self):
        self.d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.d)
        self.env = dict(os.environ, LANG="ko_KR.UTF-8", POCKETOP_STATE=self.d + "/state", POCKETOP_WINE_HOME=WINE,
                        POCKETOP_WINE_LINK=self.d + "/bin/pocketop-wine", POCKETOP_WINE_HANGUL=self.d + "/hangul")
        os.makedirs(self.d + "/state")
        os.makedirs(self.d + "/bin")

    def run_(self, script):
        return subprocess.run([SBIN + "/" + script], env=self.env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)

    def test_someone_elses_command(self):
        """명령의 자리에 남의 것(사람이 둔 같은 이름의 명령)이 있으면 아무것도 건드리지 않고 까닭을 말한다"""
        with open(self.env["POCKETOP_WINE_LINK"], "w") as f:
            f.write("#!/bin/sh\n# 사람이 둔 명령\n")
        r = self.run_("pocketop-wine-install")
        self.assertEqual(1, r.returncode, r.stdout)
        self.assertIn("치운 뒤 다시 켜십시오", r.stdout)
        self.assertEqual([], os.listdir(self.d + "/state"), "아무것도 적지 않았다")
        with open(self.env["POCKETOP_WINE_LINK"]) as f:
            self.assertIn("사람이 둔 명령", f.read())

    def test_off_removes_what_on_added(self):
        """끄면 명령·표시·Hangover·켤 때 들어온 패키지가 가고, 윈도우 프로그램의 폴더(그 안의 데이터)와 전부터 있던 패키지는 남는다"""
        deb(self, self.d, "hangover-wine")
        deb(self, self.d, "pkt-wine-dep")
        deb(self, self.d, "pkt-wine-had")
        subprocess.run(["apt-mark", "manual", "pkt-wine-dep", "pkt-wine-had"], check=True, stdout=subprocess.DEVNULL)
        os.symlink(WINE + "/pocketop-wine", self.env["POCKETOP_WINE_LINK"])
        with open(self.d + "/state/wine-installed", "w") as f:
            f.write("11.16~resolute+pocketop1\n")
        with open(self.d + "/state/wine-packages", "w") as f:
            f.write("pkt-wine-dep\n")
        os.makedirs(self.d + "/hangul/rules")
        prefix = self.d + "/home/.local/share/kakaotalk/drive_c"
        os.makedirs(prefix)
        r = self.run_("pocketop-wine-remove")
        self.assertEqual(0, r.returncode, r.stdout)
        self.assertIn("== 끝: Wine을 껐어요", r.stdout)
        self.assertFalse(os.path.lexists(self.env["POCKETOP_WINE_LINK"]))
        self.assertEqual([], os.listdir(self.d + "/state"))
        self.assertFalse(os.path.exists(self.d + "/hangul"))
        self.assertEqual(("not-installed", "not-installed", "installed"), tuple(status(n) or "not-installed" for n in ("hangover-wine", "pkt-wine-dep", "pkt-wine-had")))
        self.assertTrue(os.path.isdir(prefix), "윈도우 프로그램의 폴더는 그대로")
        self.assertEqual(0, self.run_("pocketop-wine-remove").returncode, "다시 돌려도 된다")

    def test_off_leaves_someone_elses_command(self):
        with open(self.env["POCKETOP_WINE_LINK"], "w") as f:
            f.write("#!/bin/sh\n")
        self.assertEqual(0, self.run_("pocketop-wine-remove").returncode)
        self.assertTrue(os.path.isfile(self.env["POCKETOP_WINE_LINK"]))


if __name__ == "__main__":
    unittest.main()
