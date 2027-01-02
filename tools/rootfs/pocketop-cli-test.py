#!/usr/bin/python3
"""게스트 명령 pocketop 의 시험 (ADR-0070). 앱 대신 가짜 소켓을 열고 진짜 스크립트를 돌린다. 우분투·폰 없이, 몇 초.
보는 것: 첫 줄 토큰과 요청의 꼴, 끝 코드를 그대로 넘기기, --json, 진행은 표준 오류, 앱에 닿지 못하면 5, 토큰이 틀린 답.
usage: tools/rootfs/pocketop-cli-test.py
"""
import base64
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
SCRIPT = ROOT / "guest/assets/linux/pocketop"
TOKEN = "example-token"


def read_line(c):
    out = b""
    while not out.endswith(b"\n"):
        b = c.recv(1)
        if not b:
            break
        out += b
    return out.decode().rstrip("\n")


class FakeApp:
    """앱의 command/CommandSocket 꼴: 토큰 → ok → 요청 한 줄 → 진행 줄들과 끝 줄"""

    def __init__(self, path, answer):
        self.sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.sock.bind(str(path))
        self.sock.listen(4)
        self.answer = answer
        self.got = []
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
                    hello = read_line(c)
                    self.got.append(hello)
                    if hello != "pocketop 1 " + TOKEN:
                        c.sendall(b'{"ok":false,"exit":2,"command":null,"text":"bad token"}\n')
                        continue
                    c.sendall(b"ok\n")
                    req = json.loads(read_line(c))
                    self.got.append(req)
                    for out in self.answer(req["argv"]):
                        c.sendall((json.dumps(out, ensure_ascii=False) + "\n").encode())
                except (BrokenPipeError, ConnectionResetError):
                    pass
                except Exception as e:
                    self.errors.append(e)

    def close(self):
        self.sock.close()


class Cli(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = pathlib.Path(tmp.name)
        (self.dir / "pocketop.token").write_text(TOKEN + "\n")

    def app(self, answer):
        a = FakeApp(self.dir / "pocketop.sock", answer)
        self.addCleanup(lambda: self.assertEqual([], a.errors))
        self.addCleanup(a.close)
        return a

    def run_cli(self, *args, lang="en", **more):
        env = {"PATH": os.environ["PATH"], "POCKETOP_LANG": lang, "POCKETOP_SOCKET": str(self.dir / "pocketop.sock"), "POCKETOP_WAIT": "0", **more}
        return subprocess.run([sys.executable, SCRIPT, *args], capture_output=True, timeout=30, env=env, text=True)

    def test_낱말을_그대로_넘기고_답은_표준_출력(self):
        a = self.app(lambda argv: [{"ok": True, "exit": 0, "command": "settings get", "text": "mouseSpeed = 1.6"}])
        r = self.run_cli("settings", "get", "mouseSpeed")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual("mouseSpeed = 1.6\n", r.stdout)
        self.assertEqual("", r.stderr)
        self.assertEqual(["pocketop 1 " + TOKEN, {"argv": ["settings", "get", "mouseSpeed"]}], a.got)

    def test_빈칸과_한글이_든_낱말(self):
        a = self.app(lambda argv: [{"ok": True, "exit": 0, "command": "notify", "text": "shown"}])
        self.assertEqual(0, self.run_cli("notify", "빌드 끝", "--group", "ci").returncode)
        self.assertEqual({"argv": ["notify", "빌드 끝", "--group", "ci"]}, a.got[1])

    def test_알림의_그림은_읽어서_내용으로_넘긴다(self):
        a = self.app(lambda argv: [{"ok": True, "exit": 0, "command": "notify", "text": "shown"}])
        icon = self.dir / "a b.png"
        icon.write_bytes(os.urandom(64 << 10))   # 한도까지: PNG 인지는 앱이 본다
        b64 = base64.b64encode(icon.read_bytes()).decode()
        for given, sent in ((["--icon", str(icon)], ["--icon", b64]), (["--icon=%s" % icon], ["--icon=" + b64]), (["icon=%s" % icon], ["icon=" + b64])):
            self.assertEqual(0, self.run_cli("notify", "빌드", *given, "--group", "ci").returncode)
            self.assertEqual({"argv": ["notify", "빌드", *sent, "--group", "ci"]}, a.got[-1])
        self.assertEqual(0, self.run_cli("settings", "get", "--icon", "x").returncode)
        self.assertEqual({"argv": ["settings", "get", "--icon", "x"]}, a.got[-1], "notify 가 아니면 그대로")

    def test_읽지_못하거나_큰_그림이면_앱에_보내지_않고_2(self):
        a = self.app(lambda argv: [])
        big = self.dir / "big.png"
        big.write_bytes(bytes((64 << 10) + 1))
        for path, why in ((self.dir / "none.png", "No such file"), (self.dir, "directory"), (big, "up to 64 KB")):
            r = self.run_cli("notify", "빌드", "--icon", str(path))
            self.assertEqual((2, ""), (r.returncode, r.stdout))
            self.assertIn(why, r.stderr)
            self.assertIn(str(path), r.stderr)
        self.assertEqual(2, json.loads(self.run_cli("notify", "빌드", "--icon", str(big), "--json").stdout)["exit"])
        self.assertEqual([], a.got)

    def test_인자가_없거나_help_옵션이면_help(self):
        a = self.app(lambda argv: [{"ok": True, "exit": 0, "command": "help", "text": "list"}])
        self.run_cli()
        self.run_cli("--help")
        self.run_cli("-h", "settings")
        self.assertEqual([["help"], ["help"], ["help", "settings"]], [g["argv"] for g in a.got if isinstance(g, dict)])

    def test_앱의_끝_코드를_넘기고_까닭은_표준_오류(self):
        for code in (1, 2, 3, 4, 6, 7):
            self.app(lambda argv, code=code: [{"ok": False, "exit": code, "command": "settings set", "text": "why %d" % code}])
            r = self.run_cli("settings", "set", "a", "b")
            self.assertEqual(code, r.returncode)
            self.assertEqual("", r.stdout)
            self.assertEqual("pocketop: why %d\n" % code, r.stderr)
            (self.dir / "pocketop.sock").unlink()

    def test_진행은_표준_오류에_답보다_먼저(self):
        self.app(lambda argv: [{"progress": "allow on phone"}, {"progress": "working"}, {"ok": True, "exit": 0, "command": "settings reset-all", "text": "done"}])
        r = self.run_cli("settings", "reset-all")
        self.assertEqual(0, r.returncode)
        self.assertEqual("done\n", r.stdout)
        self.assertEqual("pocketop: allow on phone\npocketop: working\n", r.stderr)

    def test_json_은_끝_줄만_표준_출력에(self):
        end = {"ok": False, "exit": 3, "command": "log read", "text": "developer options are off"}
        self.app(lambda argv: [{"progress": "x"}, end])
        r = self.run_cli("log", "read", "app", "--json")
        self.assertEqual(3, r.returncode)
        self.assertEqual(end, json.loads(r.stdout))
        self.assertEqual("", r.stderr, "--json 이면 진행도 찍지 않는다")

    def test_앱에_닿지_못하면_5(self):
        r = self.run_cli("status")
        self.assertEqual(5, r.returncode)
        self.assertIn("Couldn’t reach Pocketop", r.stderr)
        r = self.run_cli("status", "--json")
        self.assertEqual(5, r.returncode)
        self.assertEqual(5, json.loads(r.stdout)["exit"])
        r = self.run_cli("status", lang="ko_KR.UTF-8")
        self.assertIn("Couldn’t reach Pocketop", r.stderr, "터미널 글은 언어와 상관없이 영어 (결정 128)")

    def test_토큰_파일이_없으면_5(self):
        self.app(lambda argv: [])
        (self.dir / "pocketop.token").unlink()
        self.assertEqual(5, self.run_cli("status").returncode)

    def test_토큰이_틀리면_앱의_답을_그대로(self):
        self.app(lambda argv: [])
        (self.dir / "pocketop.token").write_text("other\n")
        r = self.run_cli("status")
        self.assertEqual(2, r.returncode)
        self.assertEqual("pocketop: bad token\n", r.stderr)

    def test_앱이_읽지_않고_거절하고_닫아도_끝_코드는_2(self):
        # 앱이 첫 줄을 다 읽기 전에 거절 답을 쓰고 닫는 가장 나쁜 꼴: 보내기가 EPIPE 로 실패하거나, 답 뒤에 RST(ECONNRESET)가 와도 답을 읽는다
        srv = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        srv.bind(str(self.dir / "pocketop.sock"))
        srv.listen(64)
        self.addCleanup(srv.close)

        def serve():
            while True:
                try:
                    c, _ = srv.accept()
                except OSError:
                    return
                with c:
                    try:
                        c.sendall(b'{"ok":false,"exit":2,"command":null,"text":"bad token"}\n')
                    except OSError:
                        pass
        threading.Thread(target=serve, daemon=True).start()
        for _ in range(20):
            r = self.run_cli("status")
            self.assertEqual(2, r.returncode, r.stderr)
            self.assertEqual("pocketop: bad token\n", r.stderr)

    def test_끝_줄_없이_끊기면_5(self):
        self.app(lambda argv: [{"progress": "x"}])
        self.assertEqual(5, self.run_cli("status").returncode)

    # ---- 가상 머신의 우분투: 소켓을 앱이 아니라 pocketop-relay 가 연다 ----
    def relayed(self, serve):
        """처음부터 살아 있는 소켓. serve(몇 번째, 연결) 이 맡는다"""
        srv = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        srv.bind(str(self.dir / "pocketop.sock"))
        srv.listen(4)
        self.addCleanup(srv.close)

        def loop():
            n = 0
            while True:
                try:
                    c, _ = srv.accept()
                except OSError:
                    return
                with c:
                    serve(n, c)
                n += 1
        threading.Thread(target=loop, daemon=True).start()
        return {"POCKETOP_RELAY": str(SCRIPT), "POCKETOP_WAIT": "5"}   # 있기만 하면 되는 파일

    def answer(self, c, token):
        ok = read_line(c) == "pocketop 1 " + token
        read_line(c)
        c.sendall(b'ok\n{"ok":true,"exit":0,"text":"done"}\n' if ok else b'{"ok":false,"exit":2,"command":null,"text":"bad token"}\n')

    def test_앱이_아직이라_답_없이_끊기면_한도까지_다시_붙는다(self):
        env = self.relayed(lambda n, c: self.answer(c, TOKEN) if n >= 2 else None)
        r = self.run_cli("status", **env)
        self.assertEqual((0, "done\n", ""), (r.returncode, r.stdout, r.stderr))

    def test_끝까지_답이_없으면_5(self):
        r = self.run_cli("status", **{**self.relayed(lambda n, c: None), "POCKETOP_WAIT": "0.5"})
        self.assertEqual(5, r.returncode)
        self.assertIn("the app closed the connection", r.stderr)

    def test_앱이_다시_떠_토큰이_바뀌었으면_새_토큰으로_다시(self):
        def serve(n, c):
            if n == 0:   # 옛 토큰을 보낸 뒤에 새 토큰이 놓였다
                read_line(c)
                (self.dir / "pocketop.token").write_text("new\n")
                c.sendall(b'{"ok":false,"exit":2,"command":null,"text":"bad token"}\n')
            else:
                self.answer(c, "new")
        r = self.run_cli("status", **self.relayed(serve))
        self.assertEqual((0, "done\n"), (r.returncode, r.stdout), r.stderr)

    def test_토큰이_그대로인데_거절되면_다시_하지_않는다(self):
        seen = []
        r = self.run_cli("status", **self.relayed(lambda n, c: (seen.append(n), self.answer(c, "other"))))
        self.assertEqual((2, [0]), (r.returncode, seen))

    def test_명령이_돌기_시작한_뒤_끊기면_다시_하지_않는다(self):
        seen = []

        def serve(n, c):
            seen.append(n)
            read_line(c)
            read_line(c)
            c.sendall(b'ok\n{"progress":"x"}\n')
        r = self.run_cli("status", **self.relayed(serve))
        self.assertEqual((5, [0]), (r.returncode, seen))


if __name__ == "__main__":
    unittest.main()
