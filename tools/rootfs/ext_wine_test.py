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

sys.dont_write_bytecode = True
REPO = os.environ.get("POCKETOP_REPO", "/repo")
WINE, KAKAO = REPO + "/extensions/wine", REPO + "/extensions/kakaotalk"
spec = importlib.util.spec_from_file_location("slim", WINE + "/lib/slim.py")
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
