#!/usr/bin/python3
"""확장 wine·kakaotalk 의 스크립트 시험 (#141). tools/rootfs/ext-engine-test.sh 가 우분투 26.04 컨테이너 안에서 돌린다. 네트워크는 쓰지 않는다.

진짜 Hangover 와 카카오톡을 받아 깔고 띄우는 것은 손으로 본다: 400 MB 를 받고, 약관에 답할 사람이 있어야 한다.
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
import zlib

sys.dont_write_bytecode = True
REPO = os.environ.get("POCKETOP_REPO", "/repo")
WINE, KAKAO = REPO + "/extensions/wine", REPO + "/extensions/kakaotalk"
spec = importlib.util.spec_from_file_location("slim", WINE + "/lib/slim.py")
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
        subprocess.run([WINE + "/lib/slim.py", d + "/all.tar", d + "/out"], check=True, stdout=subprocess.DEVNULL)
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

        def install():
            subprocess.run([KAKAO + "/install.sh"], cwd=KAKAO, env=dict(os.environ, HOME=home), check=True)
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
