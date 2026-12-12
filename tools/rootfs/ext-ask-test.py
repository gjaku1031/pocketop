#!/usr/bin/python3
"""앱의 소켓에 붙는 게스트 명령의 시험 (#70, ADR-0048). 앱 대신 가짜 소켓을 열고 진짜 스크립트를 돌린다. 우분투·폰 없이, 몇 초.
usage: tools/rootfs/ext-ask-test.py
"""
import os
import pathlib
import socket
import subprocess
import sys
import tempfile
import threading
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
LINUX = ROOT / "guest/assets/linux"


class Server:
    """한 번에 하나씩 받는 가짜 앱. handler(연결) 이 끝나면 닫는다"""

    def __init__(self, path, handler):
        self.sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.sock.bind(str(path))
        self.sock.listen(8)
        self.handler = handler
        self.errors = []
        threading.Thread(target=self.serve, daemon=True).start()

    def serve(self):
        while True:
            try:
                c, _ = self.sock.accept()
            except OSError:
                return
            with c:
                try:
                    self.handler(c)
                except (BrokenPipeError, ConnectionResetError):
                    pass   # 붙은 쪽이 먼저 끝났다
                except Exception as e:   # 시험이 끝에 본다
                    self.errors.append(e)

    def close(self):
        self.sock.close()


def line(c):
    out = b""
    while not out.endswith(b"\n"):
        b = c.recv(1)
        if not b:
            break
        out += b
    return out.decode().rstrip("\n")


class Case(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = pathlib.Path(tmp.name)

    def serve(self, name, handler):
        s = Server(self.dir / name, handler)
        self.addCleanup(lambda: self.assertEqual([], s.errors))
        self.addCleanup(s.close)
        return s


class Bridge(Case):
    def run_bridge(self, *args, stdin=b""):
        return subprocess.run([sys.executable, LINUX / "deck-mcp", *args], input=stdin, capture_output=True, timeout=30,
                              env={"PATH": os.environ["PATH"], "DECK_LANG": "en", "DECK_MCP_SOCKET": str(self.dir / "mcp.sock")})

    def app(self, answer):
        (self.dir / "mcp.token").write_text("secret\n")
        self.got = []

        def handle(c):
            self.got.append(line(c))
            c.sendall(answer)
            if answer.startswith(b"ok\n"):
                while True:
                    data = c.recv(65536)
                    if not data:
                        return
                    c.sendall(data.upper())
        self.serve("mcp.sock", handle)

    def test_토큰을_먼저_보내고_그_뒤는_바이트_그대로(self):
        self.app(b"ok\n")
        r = self.run_bridge(stdin=b'{"a":1}\n{"b":2}\n')
        self.assertEqual((0, b'{"A":1}\n{"B":2}\n'), (r.returncode, r.stdout), r.stderr)
        self.assertEqual(["deck-mcp 1 secret"], self.got)

    def test_답과_한_덩이로_온_글을_잃지_않는다(self):
        self.app(b"ok\nhello")
        self.assertEqual(b"helloX", self.run_bridge(stdin=b"x").stdout)

    def test_check_도_받아_주는지까지_본다(self):
        self.app(b"ok\n")
        self.assertEqual(0, self.run_bridge("--check").returncode)

    def test_확장이면_까닭을_말하고_끝난다(self):
        self.app(b"no extension\n")
        r = self.run_bridge("--check")
        self.assertEqual((1, b""), (r.returncode, r.stdout))
        self.assertIn(b"started by an extension", r.stderr)

    def test_거절이나_끊김(self):
        for answer in (b'{"error":{}}\n', b""):
            with self.subTest(answer):
                (self.dir / "mcp.sock").unlink(missing_ok=True)
                self.app(answer)
                r = self.run_bridge()
                self.assertEqual((1, b""), (r.returncode, r.stdout))
                self.assertIn(b"refused", r.stderr)

    def test_토큰_파일이_없으면_알린다(self):
        self.app(b"ok\n")
        (self.dir / "mcp.token").unlink()
        r = self.run_bridge("--check")
        self.assertEqual(1, r.returncode)
        self.assertIn(b"refused", r.stderr)


if __name__ == "__main__":
    unittest.main()
