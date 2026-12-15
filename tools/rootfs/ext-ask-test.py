#!/usr/bin/python3
"""앱의 소켓에 붙는 게스트 명령의 시험 (#70, ADR-0048). 앱 대신 가짜 소켓을 열고 진짜 스크립트를 돌린다. 우분투·폰 없이, 몇 초.
usage: tools/rootfs/ext-ask-test.py
"""
import json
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
        return subprocess.run([sys.executable, LINUX / "pocketop-mcp", *args], input=stdin, capture_output=True, timeout=30,
                              env={"PATH": os.environ["PATH"], "POCKETOP_LANG": "en", "POCKETOP_MCP_SOCKET": str(self.dir / "mcp.sock")})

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
        self.assertEqual(["pocketop-mcp 1 secret"], self.got)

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


class AskCase(Case):
    """확장의 부탁을 받는 가짜 앱"""

    def app(self, *answers):
        """answers 를 차례로 답하는 가짜 앱"""
        self.got, left = [], list(answers)

        def handle(c):
            self.got.append(json.loads(line(c)))
            c.sendall(left.pop(0))
        self.serve("ext.sock", handle)

    def env(self, **more):
        return {"PATH": os.environ["PATH"], "POCKETOP_LANG": "en", "HOME": str(self.dir), "POCKETOP_EXT_SOCKET": str(self.dir / "ext.sock"), **more}


class Ask(AskCase):
    """확장의 명령 pocketop-ext"""

    def ext(self, *args):
        r = subprocess.run([sys.executable, LINUX / "pocketop-ext", *args], stdin=subprocess.DEVNULL, capture_output=True, timeout=30, env=self.env())
        return r.returncode, r.stdout

    def test_부탁의_꼴과_끝_코드(self):
        self.app(b"0\n", b"1\n", b"0\np\xc3\xa4ss \n x", b"2\n", b"0\n", b"3\n", b"0\ntmux", b"0\n", b"0\n", b"6\n", b"4\n")
        self.assertEqual((0, b""), self.ext("notify", "--title", "a", "b"))
        self.assertEqual((1, b""), self.ext("confirm", "--title", "a", "--body", "b", "--timeout", "5"))
        self.assertEqual((0, b"p\xc3\xa4ss \n x\n"), self.ext("secret", "--title", "a"))
        self.assertEqual((2, b""), self.ext("secret", "--title", "a"))
        self.assertEqual((0, b""), self.ext("share", "ssh-ed25519 AAAA"))
        self.assertEqual((3, b""), self.ext("notify", "b"))
        self.assertEqual((0, b"tmux\n"), self.ext("get", "session"))
        self.assertEqual((0, b"\n"), self.ext("get", "picture"))
        self.assertEqual((0, b""), self.ext("set", "session", "ssh"))
        self.assertEqual((6, b""), self.ext("set", "session", "telnet"))
        self.assertEqual((4, b""), self.ext("refresh", "disk"))
        self.assertEqual([{"do": "notify", "title": "a", "text": "b"}, {"do": "confirm", "title": "a", "body": "b", "timeout": 5},
                          {"do": "secret", "title": "a"}, {"do": "secret", "title": "a"}, {"do": "share", "text": "ssh-ed25519 AAAA"},
                          {"do": "notify", "text": "b"}, {"do": "get", "setting": "session"}, {"do": "get", "setting": "picture"},
                          {"do": "set", "setting": "session", "value": "ssh"}, {"do": "set", "setting": "session", "value": "telnet"}, {"do": "refresh", "widget": "disk"}], self.got)

    def test_알림의_묶음과_조용히(self):
        self.app(b"0\n", b"0\n")
        self.assertEqual((0, b""), self.ext("notify", "--tag", "dev w1:p2", "--quiet", "done"))
        self.assertEqual((0, b""), self.ext("notify", "--tag", "dev w1:p2", "done"))
        self.assertEqual([{"do": "notify", "tag": "dev w1:p2", "quiet": True, "text": "done"}, {"do": "notify", "tag": "dev w1:p2", "text": "done"}], self.got)

    def test_대상을_적고_끄고_켠다(self):
        self.app(b"0\n", b"0\n", b"0\n", b"0\na b\nc", b"0\n")
        self.assertEqual((0, b""), self.ext("notify", "--target", "dev worker", "done"))
        self.assertEqual((0, b""), self.ext("mute", "dev worker"))
        self.assertEqual((0, b""), self.ext("unmute", "dev worker"))
        self.assertEqual((0, b"a b\nc\n"), self.ext("muted"))
        self.assertEqual((0, b""), self.ext("muted"), "끈 것이 없으면 빈 줄도 내지 않는다")
        self.assertEqual([{"do": "notify", "target": "dev worker", "text": "done"}, {"do": "mute", "target": "dev worker"}, {"do": "unmute", "target": "dev worker"},
                          {"do": "muted"}, {"do": "muted"}], self.got)

    def test_잘못_부르면_앱에_닿지_않고_6(self):
        for args in ((), ("nope",), ("confirm",), ("secret",), ("notify",), ("mute",), ("muted", "x"), ("confirm", "--title", "a", "--timeout", "x")):
            self.assertEqual((6, b""), self.ext(*args), args)

    def test_앱이_없거나_답_없이_끊기면_5(self):
        self.assertEqual((5, b""), self.ext("notify", "x"))
        self.app(b"")
        self.assertEqual((5, b""), self.ext("secret", "--title", "x"))

    def test_기다리다_죽으면_소켓이_닫힌다(self):
        gone, asked = threading.Event(), threading.Event()

        def handle(c):
            line(c)
            asked.set()
            if c.recv(1) == b"":
                gone.set()
        self.serve("ext.sock", handle)
        p = subprocess.Popen([sys.executable, LINUX / "pocketop-ext", "confirm", "--title", "a"], env=self.env(), stderr=subprocess.DEVNULL)
        self.assertTrue(asked.wait(20))
        self.assertFalse(gone.is_set())
        p.terminate()
        p.wait(10)
        self.assertTrue(gone.wait(10))


class SshExample(AskCase):
    """예제 ssh 확장: 진짜 ssh-keygen 과"""
    KEY = ".ssh/pocketop_example_ed25519"

    def example(self):
        bin_ = self.dir / "bin"
        bin_.mkdir(exist_ok=True)
        cmd = bin_ / "pocketop-ext"
        if not cmd.exists():
            cmd.symlink_to(LINUX / "pocketop-ext")
        return subprocess.run([ROOT / "extensions/examples/ssh/bin/ssh-example"], stdin=subprocess.DEVNULL, capture_output=True, timeout=60,
                              env=self.env(PATH="%s:%s" % (bin_, os.environ["PATH"])))

    def opens(self, passphrase):
        return subprocess.run(["ssh-keygen", "-y", "-P", passphrase, "-f", self.dir / self.KEY], capture_output=True).returncode == 0

    def test_암호를_받아_만들고_공개키를_내보낸다(self):
        word = "two  words \\ '\" 암호"
        self.app(b"0\n" + word.encode(), b"0\n" + word.encode(), b"0\n", b"0\n", b"0\n")
        r = self.example()
        self.assertEqual((0, b""), (r.returncode, r.stdout), r.stderr)
        self.assertEqual(["secret", "secret", "notify", "share"], [g["do"] for g in self.got])
        self.assertTrue(self.opens(word))
        self.assertFalse(self.opens(""))
        self.assertEqual((self.dir / (self.KEY + ".pub")).read_text().strip(), self.got[-1]["text"])
        self.assertNotIn("암호", json.dumps(self.got[2:], ensure_ascii=False))
        # 있는 키는 다시 만들지 않는다
        self.assertEqual(0, self.example().returncode)
        self.assertEqual("share", self.got[-1]["do"])
        self.assertEqual(5, len(self.got))

    def test_거절하거나_다르면_키를_만들지_않는다(self):
        for answers, code in (((b"1\n",), 1), ((b"2\n",), 2), ((b"3\n",), 3), ((b"0\nabcdef", b"0\nabcdeg", b"0\n"), 1),
                              ((b"0\nabcdef", b"1\n"), 1), ((b"0\nabc", b"0\n"), 1)):
            with self.subTest(answers):
                (self.dir / "ext.sock").unlink(missing_ok=True)
                self.app(*answers)
                self.assertEqual(code, self.example().returncode)
                self.assertFalse((self.dir / self.KEY).exists())


class WaterExample(AskCase):
    """예제 water: 알림마다 대상을 적는다 (ADR-0063). 확장 ssh 말고도 같은 것을 쓴다"""

    def test_한_잔과_목표는_따로_끌_수_있는_대상이다(self):
        self.app(*[b"4\n", b"0\n"] * 9)
        bin_ = self.dir / "bin"
        bin_.mkdir()
        (bin_ / "pocketop-ext").symlink_to(LINUX / "pocketop-ext")
        for _ in range(9):
            subprocess.run([ROOT / "extensions/examples/water/bin/water-example", "add"], check=True, capture_output=True, timeout=30,
                           env=self.env(PATH="%s:%s" % (bin_, os.environ["PATH"]), POCKETOP_EXT_STATE=str(self.dir / "state"), LANG="en_US.UTF-8"))
        told = [g for g in self.got if g["do"] == "notify"]
        self.assertEqual(["Each glass"] * 7 + ["Daily goal", "Each glass"], [g["target"] for g in told])
        self.assertEqual({"do": "notify", "target": "Each glass", "quiet": True, "text": "1/8"}, told[0])


if __name__ == "__main__":
    unittest.main()
