#!/usr/bin/python3
"""앱의 Wine(설정 › 우분투의 스위치)과 확장 kakaotalk 의 스크립트 시험 (#141). tools/rootfs/ext-engine-test.sh 가 우분투 26.04 컨테이너 안에서 돌린다. 네트워크는 쓰지 않는다.

진짜 Hangover 와 카카오톡을 받아 깔고 띄우는 것은 손으로 본다: 400 MB 를 받고, 약관에 답할 사람이 있어야 한다.
"""
import fcntl
import importlib.util
import io
import os
import shutil
import struct
import subprocess
import sys
import tarfile
import tempfile
import time
import unittest
import zlib

sys.dont_write_bytecode = True
REPO = os.environ.get("POCKETOP_REPO", "/repo")
WINE, KAKAO = REPO + "/guest/rootfs/usr/local/lib/pocketop/wine", REPO + "/extensions/kakaotalk"
SBIN = REPO + "/guest/rootfs/usr/local/sbin"
spec = importlib.util.spec_from_file_location("slim", WINE + "/slim.py")
slim = importlib.util.module_from_spec(spec)
spec.loader.exec_module(slim)
spec = importlib.util.spec_from_file_location("icon", KAKAO + "/lib/icon.py")
icon = importlib.util.module_from_spec(spec)
spec.loader.exec_module(icon)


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
        """명령의 자리에 남의 것(같은 이름의 명령을 내놓은 확장)이 있으면 아무것도 건드리지 않고 까닭을 말한다"""
        with open(self.env["POCKETOP_WINE_LINK"], "w") as f:
            f.write("#!/bin/sh\n# 엔진이 둔 명령\n")
        r = self.run_("pocketop-wine-install")
        self.assertEqual(1, r.returncode, r.stdout)
        self.assertIn("확장을 먼저 제거", r.stdout)
        self.assertEqual([], os.listdir(self.d + "/state"), "아무것도 적지 않았다")
        with open(self.env["POCKETOP_WINE_LINK"]) as f:
            self.assertIn("엔진이 둔 명령", f.read())

    def test_off_removes_what_on_added(self):
        """끄면 명령·표시·Hangover·켤 때 들어온 패키지가 가고, 윈도우 프로그램의 폴더(확장의 데이터)와 전부터 있던 패키지는 남는다"""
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


def resources(tree, rva):
    """자원 구역의 내용. tree: {번호: {…} 또는 자원의 내용}. 이름 있는 항목은 쓰지 않는다"""
    dirs, leaves = [], []

    def place(node):
        me = len(dirs)
        dirs.append([])
        for k in sorted(node):
            if isinstance(node[k], dict):
                dirs[me].append((k, True, place(node[k])))
            else:
                leaves.append(node[k])
                dirs[me].append((k, False, len(leaves) - 1))
        return me
    place(tree)
    at, where = 0, []
    for d in dirs:
        where.append(at)
        at += 16 + 8 * len(d)
    entries, datas = at, []
    at += 16 * len(leaves)
    for v in leaves:
        datas.append(at)
        at += (len(v) + 7) // 8 * 8
    out = bytearray(at)
    for d, o in zip(dirs, where):
        struct.pack_into("<HH", out, o + 12, 0, len(d))
        for i, (k, below, j) in enumerate(d):
            struct.pack_into("<II", out, o + 16 + 8 * i, k, (where[j] | 0x80000000) if below else entries + 16 * j)
    for j, v in enumerate(leaves):
        struct.pack_into("<II", out, entries + 16 * j, rva + datas[j], len(v))
        out[datas[j]:datas[j] + len(v)] = v
    return bytes(out)


def pe_icons(icons, wide=True, groups=None):
    """아이콘 묶음 하나를 품은 작은 PE. icons: [(번호, 내용, 변, 비트)]. groups 를 주면 그 묶음들을 그대로 쓴다"""
    group = struct.pack("<HHH", 0, 1, len(icons)) + b"".join(
        struct.pack("<BBBBHHIH", side % 256, side % 256, 0, 0, 1, bits, len(data), n) for n, data, side, bits in icons)
    body = resources({3: {n: {1042: data} for n, data, _, _ in icons}, 14: groups or {1: {1042: group}}}, 0x2000)
    optional = bytearray(240 if wide else 224)
    struct.pack_into("<H", optional, 0, 0x20B if wide else 0x10B)
    struct.pack_into("<II", optional, (112 if wide else 96) + 16, 0x2000, len(body))
    raw = (len(body) + 0x1FF) // 0x200 * 0x200
    heads = struct.pack("<8sIIII16x", b".text", 0x200, 0x1000, 0x200, 0x400) + struct.pack("<8sIIII16x", b".rsrc", len(body), 0x2000, raw, 0x600)
    head = b"MZ".ljust(60, b"\0") + struct.pack("<I", 64) + b"PE\0\0" + struct.pack("<HHIIIHH", 0x8664, 2, 0, 0, 0, len(optional), 0) + optional + heads
    return head.ljust(0x400, b"\0") + bytes(0x200) + body.ljust(raw, b"\0")


def read_png(b):
    """우리 PNG(RGBA 8비트, 거르개 없음) → (폭, 높이, RGBA)"""
    assert b[:8] == icon.PNG
    width, height = struct.unpack_from(">II", b, 16)
    at, idat = 8, b""
    while at < len(b):
        size, kind = struct.unpack_from(">I4s", b, at)
        if kind == b"IDAT":
            idat += b[at + 8:at + 8 + size]
        at += 12 + size
    rows = zlib.decompress(idat)
    return width, height, b"".join(rows[y * (width * 4 + 1) + 1:(y + 1) * (width * 4 + 1)] for y in range(height))


def dib(width, height, bits, pixels, mask=None):
    """아이콘의 BMP. pixels: 위 줄부터 (R, G, B, A). mask: 위 줄부터 0·1"""
    stride, mask_stride = (width * bits // 8 + 3) // 4 * 4, (width + 31) // 32 * 4
    colour, masks = b"", b""
    for y in reversed(range(height)):
        row = b"".join(bytes((b_, g, r, a)[:bits // 8]) for r, g, b_, a in pixels[y * width:(y + 1) * width])
        colour += row.ljust(stride, b"\0")
        m = bytearray(mask_stride)
        for x in range(width):
            if mask and mask[y * width + x]:
                m[x // 8] |= 0x80 >> (x % 8)
        masks += bytes(m)
    return struct.pack("<IiiHHIIiiII", 40, width, height * 2, 1, bits, 0, 0, 0, 0, 0, 0) + colour + masks


def fakes(test, scripts):
    """흉내 명령들을 둔 폴더 (PATH 앞에 둔다). 스크립트 안의 $D 는 그 폴더: 기록과 표시 파일을 거기 둔다"""
    d = tempfile.mkdtemp()
    test.addCleanup(shutil.rmtree, d)
    for name, body in scripts.items():
        with open(os.path.join(d, name), "w") as f:
            f.write("#!/bin/sh\nD=%s\n%s\n" % (d, body))
        os.chmod(os.path.join(d, name), 0o755)
    return d


def lines(path):
    try:
        with open(path) as f:
            return f.read().splitlines()
    except FileNotFoundError:
        return []


class Icon(unittest.TestCase):
    """깔린 카카오톡의 로고 꺼내기 (lib/icon.py). 진짜 KakaoTalk.exe 는 쓰지 않는다: 작은 PE 를 여기서 만든다"""

    BIG = icon.png(2, 1, bytes((1, 2, 3, 255, 4, 5, 6, 128)))

    def take(self, exe):
        d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, d)
        with open(d + "/KakaoTalk.exe", "wb") as f:
            f.write(exe)
        out = d + "/pocketop-icon.png"
        code = subprocess.run([sys.executable, KAKAO + "/lib/icon.py", d + "/KakaoTalk.exe", out], stderr=subprocess.DEVNULL).returncode
        self.assertEqual([], [n for n in os.listdir(d) if n.startswith(".icon.")], "쓰다 만 파일이 남지 않는다")
        if code:
            self.assertFalse(os.path.exists(out))
            return None
        with open(out, "rb") as f:
            return f.read()

    def test_largest_png(self):
        """가장 큰 것을 고르고, PNG 는 그대로 쓴다. 32비트·64비트 파일 모두"""
        small = icon.png(1, 1, bytes(4))
        for wide in (True, False):
            exe = pe_icons([(1, small, 16, 32), (2, self.BIG, 256, 32), (3, small, 48, 32)], wide=wide)
            self.assertEqual(self.BIG, self.take(exe))

    def test_first_group(self):
        """묶음이 여럿이면 첫 묶음 (탐색기가 보이는 것)"""
        def group(n, side):
            return {1042: struct.pack("<HHH", 0, 1, 1) + struct.pack("<BBBBHHIH", side % 256, side % 256, 0, 0, 1, 32, 0, n)}
        small = icon.png(1, 1, bytes(4))
        exe = pe_icons([(1, small, 32, 32), (2, self.BIG, 256, 32)], groups={101: group(1, 32), 102: group(2, 256)})
        self.assertEqual(small, self.take(exe))

    def test_bmp(self):
        """BMP 는 PNG 로 바꾼다: 위아래를 바로 하고, 투명도가 없으면 가림판을 쓴다"""
        pixels = [(255, 0, 0, 255), (0, 255, 0, 128), (0, 0, 255, 0), (9, 9, 9, 255), (1, 2, 3, 255), (4, 5, 6, 255)]
        self.assertEqual((3, 2, bytes(sum(pixels, ()))), read_png(self.take(pe_icons([(1, dib(3, 2, 32, pixels), 3, 32)]))))
        flat = [(r, g, b, 0) for r, g, b, _ in pixels]
        mask = [0, 1, 0, 0, 0, 1]
        want = bytes(sum(((r, g, b, 0 if m else 255) for (r, g, b, _), m in zip(pixels, mask)), ()))
        self.assertEqual((3, 2, want), read_png(self.take(pe_icons([(1, dib(3, 2, 32, flat, mask), 3, 32)]))), "32비트인데 투명도가 비었다")
        self.assertEqual((3, 2, want), read_png(self.take(pe_icons([(1, dib(3, 2, 24, pixels, mask), 3, 24)]))), "24비트")

    def test_skip_what_it_cannot_draw(self):
        """8비트 그림은 건너뛰고 다음 크기를 쓴다"""
        exe = pe_icons([(1, dib(2, 1, 8, [(0, 0, 0, 0)] * 2), 256, 8), (2, self.BIG, 48, 32)])
        self.assertEqual(self.BIG, self.take(exe))

    def test_nothing_to_take(self):
        """그림이 없거나 PE 가 아니면 1 로 끝나고 아무것도 쓰지 않는다"""
        self.assertIsNone(self.take(pe_icons([], groups={})))
        self.assertIsNone(self.take(pe((b".text", b"code"))))
        self.assertIsNone(self.take(b"MZ" + bytes(200)))
        self.assertIsNone(self.take(b""))
        self.assertIsNone(self.take(pe_icons([(1, dib(2, 1, 8, [(0, 0, 0, 0)] * 2), 256, 8)])))

    def test_install(self):
        """앱 메뉴의 항목은 꺼낸 그림의 자리를 가리키고 창의 이름(Wine 의 app_id)을 안다. 카카오톡이 깔려 있으면 깔 때 꺼낸다"""
        home = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, home)

        bin_ = fakes(self, {"pocketop-ext": "exit 0"})

        def install():
            subprocess.run([KAKAO + "/install.sh"], cwd=KAKAO, check=True,
                           env=dict(os.environ, HOME=home, POCKETOP_EXT_STATE=home + "/state", PATH=bin_ + ":" + os.environ["PATH"]))
            with open(home + "/.local/share/applications/pocketop-kakaotalk.desktop") as f:
                return f.read()
        folder = home + "/.local/share/kakaotalk"
        entry = install()
        self.assertIn("\nIcon=%s/pocketop-icon.png\n" % folder, entry)
        self.assertIn("\nStartupWMClass=kakaotalk.exe\n", entry)
        self.assertFalse(os.path.exists(folder), "카카오톡이 없으면 데이터 폴더를 만들지 않는다")
        os.makedirs(folder + "/drive_c/Program Files/Kakao/KakaoTalk")
        with open(folder + "/drive_c/Program Files/Kakao/KakaoTalk/KakaoTalk.exe", "wb") as f:
            f.write(pe_icons([(1, self.BIG, 256, 32)]))
        self.assertEqual(entry, install(), "항목은 같다 (엔진이 지키는 파일)")
        with open(folder + "/pocketop-icon.png", "rb") as f:
            self.assertEqual(self.BIG, f.read())


# 앱에 부탁한 것을 $D/ext 에 적는다. $D/ended 가 있으면 띄운 프로그램이 끝난 뒤에 부탁한 것이다. $D/code 가 있으면 그 코드로, $D/old 면 clear 만 4 (0.5.2 전의 앱)
EXT = """{ printf '%s' "$*"; [ ! -e $D/ended ] || printf ' (끝난 뒤)'; echo; } >> $D/ext
[ "$1" != clear ] || [ ! -e $D/old ] || exit 4
[ ! -e $D/code ] || exit "$(cat $D/code)"
exit 0"""


class Guide(unittest.TestCase):
    """깐 뒤의 안내 (install.sh): 카카오톡을 받기 전에 한 번만 알린다"""

    def setUp(self):
        self.home = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.home)
        self.d = fakes(self, {"pocketop-ext": EXT})
        self.folder = self.home + "/.local/share/kakaotalk"

    def install(self, action="install"):
        subprocess.run([KAKAO + "/install.sh"], cwd=KAKAO, check=True, env=dict(
            os.environ, HOME=self.home, LANG="ko_KR.UTF-8", POCKETOP_ACTION=action, POCKETOP_EXT_STATE=self.home + "/state",
            PATH=self.d + ":" + os.environ["PATH"]))
        return [x for x in lines(self.d + "/ext") if x.startswith("notify --tag guide ")]

    def test_once(self):
        """깔고, 다시 깔고(업데이트), 올려도 처음 한 번만"""
        said = self.install()
        self.assertEqual(1, len(said))
        self.assertIn("설치 창", said[0])
        self.assertIn("30초", said[0])
        self.assertEqual(1, len(self.install("update")))
        self.assertEqual(1, len(self.install("update")))

    def test_again_when_not_told(self):
        """앱에 닿지 못했으면 다음 설치·업데이트 때 다시 해 본다"""
        with open(self.d + "/code", "w") as f:
            f.write("5")
        self.assertEqual(1, len(self.install()))
        os.unlink(self.d + "/code")
        self.assertEqual(2, len(self.install("update")))
        self.assertEqual(2, len(self.install("update")))

    def test_not_when_installed(self):
        """카카오톡이 이미 깔려 있으면 (1.0.0 에서 쓰던 사람이 올림) 알릴 것이 없다"""
        os.makedirs(self.folder + "/drive_c/Program Files/Kakao/KakaoTalk")
        with open(self.folder + "/drive_c/Program Files/Kakao/KakaoTalk/KakaoTalk.exe", "wb") as f:
            f.write(pe_icons([(1, Icon.BIG, 256, 32)]))
        self.assertEqual([], self.install("update"))


class Opening(unittest.TestCase):
    """bin/kakaotalk 이 띄우는 동안의 '여는 중': 창이 뜨거나 띄운 것이 끝나면 거둔다. KWin 과 Wine 은 흉내다"""

    WINE = "/opt/pocketop/bin/pocketop-wine"

    def setUp(self):
        if os.path.exists(self.WINE):
            self.skipTest(self.WINE + " 가 이미 있다")
        made = [p for p in ("/opt/pocketop", "/opt/pocketop/bin") if not os.path.isdir(p)]
        for p in made:
            os.mkdir(p)
        self.addCleanup(lambda: [os.rmdir(p) for p in reversed(made)])
        self.home = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.home)
        # $D/show 가 있으면 1초 뒤에 창이 뜬다. 프로그램은 4초 돌고 끝난다
        self.d = fakes(self, {
            "pocketop-ext": EXT,
            "gdbus": """case "$*" in
  *WindowsRunner*) if [ -e $D/window ]; then echo "([('0_{1234}', 'KakaoTalk', '', 100, 1.0, {})],)"; else echo "([],)"; fi ;;
  *getWindowInfo*) echo "({'caption': <'KakaoTalk'>, 'resourceClass': <'kakaotalk.exe'>},)" ;;
esac""",
            "pocketop-wine": """[ "$1" = run ] || exit 0
echo "$*" >> $D/run
if [ -e $D/show ]; then sleep 1; : > $D/window; fi
sleep 3
: > $D/ended"""})
        with open(self.WINE, "w") as f:
            f.write("#!/bin/sh\nexec %s/pocketop-wine \"$@\"\n" % self.d)
        os.chmod(self.WINE, 0o755)
        self.addCleanup(os.unlink, self.WINE)
        self.folder = self.home + "/.local/share/kakaotalk"
        os.makedirs(self.folder + "/drive_c/Program Files/Kakao/KakaoTalk")
        with open(self.folder + "/drive_c/Program Files/Kakao/KakaoTalk/KakaoTalk.exe", "wb") as f:
            f.write(b"MZ")
        with open(self.folder + "/pocketop-icon.png", "wb") as f:
            f.write(b"png")
        os.utime(self.folder + "/pocketop-icon.png", (time.time() + 60,) * 2)   # 꺼낸 로고가 새것이다

    def launch(self, want=3):
        subprocess.run([KAKAO + "/bin/kakaotalk"], check=True, timeout=60, env=dict(
            os.environ, HOME=self.home, LANG="ko_KR.UTF-8", PATH=self.d + ":" + os.environ["PATH"]))
        self.assertEqual(1, len(lines(self.d + "/run")), "띄웠다")
        deadline = time.time() + 15   # 지켜보는 것은 따로 돈다: 거둘 때까지 기다린다
        while time.time() < deadline and len(lines(self.d + "/ext")) < want:
            time.sleep(0.2)
        return lines(self.d + "/ext")

    def test_until_the_window(self):
        open(self.d + "/show", "w").close()
        said = self.launch()
        self.assertEqual("clear opening", said[0])
        self.assertTrue(said[1].startswith("notify --tag opening --quiet 카카오톡 여는 중"), said[1])
        self.assertEqual(["clear opening"], said[2:], "창이 떴을 때, 프로그램이 끝나기 전에 거둔다")
        self.assertFalse([x for x in said if "guide" in x], "깐 뒤의 안내는 띄울 때 다시 나오지 않는다")

    def test_until_the_end(self):
        """창이 뜨지 못하고 끝나면 그때 거둔다"""
        self.assertEqual(["clear opening (끝난 뒤)"], self.launch()[2:])

    def test_not_when_running(self):
        """이미 떠 있으면 (트레이가 잠금을 쥠) 창은 곧바로 나온다: 알리지 않는다"""
        with open(self.folder + "/.pocketop-tray", "a+") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            self.assertEqual([], self.launch(0))

    def test_not_on_old_app(self):
        """거두기가 없는 앱에는 알리지 않는다: 거두지 못한 줄이 남는다"""
        open(self.d + "/old", "w").close()
        self.assertEqual(["clear opening"], self.launch(1))


class WineOff(unittest.TestCase):
    """Wine 을 끈 뒤에 카카오톡을 열면 아무것도 하지 않고 켤 곳을 말한다. 로그인과 대화는 건드리지 않는다"""

    def test_says_where_to_turn_on(self):
        if os.path.exists("/opt/pocketop/bin/pocketop-wine"):
            self.skipTest("/opt/pocketop/bin/pocketop-wine 이 이미 있다")
        home = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, home)
        d = fakes(self, {"kdialog": 'echo "$*" >> $D/said'})
        r = subprocess.run([KAKAO + "/bin/kakaotalk"], timeout=30, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
                           env=dict(os.environ, HOME=home, LANG="ko_KR.UTF-8", PATH=d + ":" + os.environ["PATH"]))
        self.assertEqual(1, r.returncode, r.stderr)
        self.assertIn("설정 › 우분투에서 Wine을 켜십시오", "".join(lines(d + "/said")))
        self.assertFalse(os.path.exists(home + "/.local/share/kakaotalk"), "폴더를 만들지 않는다")


SAID = """PE checksum   : 056FE1EC

Signature Index: 0  (Primary Signature)

Signer's certificate:
\t------------------
\tSigner #0:
\t\tSubject: %s
\t\tIssuer : %s
\t\tSerial : 00

Timestamp verified using:
\t------------------
\tSigner #0:
\t\tSubject: CN=Kakao Corp.,O=Kakao Corp.,L=Jeju-si,ST=Jeju-do,C=KR
\t\tIssuer : CN=DigiCert Trusted Root G4,O=DigiCert\\, Inc.,C=US
"""


class Signature(unittest.TestCase):
    """카카오톡의 서명 판정. osslsigncode 는 흉내다: 진짜가 낸 글의 꼴(2026-12-13, 2.x)을 따른다"""

    def verdict(self, subject, issuer, code=0):
        d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, d)
        with open(d + "/said", "w") as f:
            f.write(SAID % (subject, issuer))
        with open(d + "/osslsigncode", "w") as f:
            f.write("#!/bin/sh\ncat %s/said\nexit %d\n" % (d, code))
        os.chmod(d + "/osslsigncode", 0o755)
        return subprocess.run([KAKAO + "/bin/kakaotalk", "verify", "/dev/null"], env=dict(os.environ, PATH=d + ":" + os.environ["PATH"])).returncode == 0

    def test_only_kakao(self):
        kakao = "CN=Kakao Corp.,O=Kakao Corp.,L=Jeju-si,ST=Jeju-do,C=KR"
        digicert = "CN=DigiCert Trusted G4 Code Signing RSA4096 SHA384 2021 CA1,O=DigiCert\\, Inc.,C=US"
        self.assertTrue(self.verdict(kakao, digicert))
        self.assertFalse(self.verdict(kakao, digicert, code=1), "서명이 깨졌다")
        self.assertFalse(self.verdict("CN=Example Corp.,O=Example Corp.,C=KR", digicert), "남의 서명")
        self.assertFalse(self.verdict("CN=Kakao Corp.,O=Example Corp.,C=KR", digicert), "회사 이름만 흉내")
        self.assertFalse(self.verdict("CN=Kakao Corp.,O=Kakao Corp.\\, Example,C=KR", digicert), "이름 뒤에 덧붙임")
        self.assertFalse(self.verdict(kakao, "CN=Kakao Corp.,O=Kakao Corp.,C=KR"), "스스로 서명")


if __name__ == "__main__":
    unittest.main()
