#!/usr/bin/env python3
"""pocketop-clip 의 시험: 가짜 KWin 과 가짜 앱 사이에 진짜 데몬을 둔다. 의존 없음, 몇 초.
usage: python3 vm/session/clip/test.py
진짜 KWin 과 Klipper 로는 vm/session/test/run.py (QEMU)."""
import hashlib
import importlib.machinery
import importlib.util
import os
import socket
import sqlite3
import subprocess
import sys
import tempfile
import threading
import time
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
CLIP = os.path.join(HERE, "payload/bin/pocketop-clip")
# 가짜 합성기는 지금 판의 다리 시험이 쓰는 것이다
loader = importlib.machinery.SourceFileLoader("bridge_test", os.path.join(HERE, "../../../tools/dev/clip-bridge-test.py"))
B = importlib.util.module_from_spec(importlib.util.spec_from_loader("bridge_test", loader))
loader.exec_module(B)

MARK, SECRET, REFILL = "application/x-pocketop-clip", "x-kde-passwordManagerHint", "application/x-kde-onlyReplaceEmpty"
LONG = "긴 글 ".encode() * 40_000    # 파이프와 소켓의 버퍼보다 크다
NOTHING = ("none", b"")


class App:
    """:gpu 의 DesktopClip 노릇"""

    def __init__(self, runtime):
        path, self.buf = os.path.join(runtime, "pocketop-clip.sock"), b""
        B.until(lambda: os.path.exists(path))
        self.s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.s.settimeout(5)
        self.s.connect(path)
        self.run = self.line().removeprefix("run ")

    def more(self):
        got = self.s.recv(1 << 16)
        if not got:
            raise EOFError
        self.buf += got

    def line(self):
        while b"\n" not in self.buf:
            self.more()
        line, self.buf = self.buf.split(b"\n", 1)
        return line.decode()

    def got(self):
        kind, size = self.line().split(" ")
        while len(self.buf) < int(size):
            self.more()
        data, self.buf = self.buf[:int(size)], self.buf[int(size):]
        return kind, data

    def quiet(self, wait=0.4):
        """이 동안 아무것도 오지 않는다"""
        self.s.settimeout(wait)
        try:
            return self.got()
        except socket.timeout:
            return None
        finally:
            self.s.settimeout(5)

    def put(self, kind, data):
        self.s.sendall(f"{kind} {len(data)}\n".encode() + data)


class ClipTest(unittest.TestCase):
    old = None    # Klipper 기록의 맨 위 글

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        rt = self.dir.name
        os.mkdir(rt + "/klipper")
        if self.old:
            db = sqlite3.connect(rt + "/klipper/history3.sqlite")
            db.execute("CREATE TABLE main (text TEXT, added_time REAL, last_used_time REAL)")
            db.execute("INSERT INTO main VALUES (?, 1, NULL)", (self.old.decode(),))
            db.commit()
            db.close()
        self.kwin = B.FakeComp(rt + "/wayland-0", "ext_data_control_manager_v1", cancels=2)    # KWin 처럼 두 번 (F-170)
        self.log, self.starts = open(rt + "/log", "w+"), 0
        self.start()

    def start(self, **env):
        env = dict(os.environ, XDG_RUNTIME_DIR=self.dir.name, XDG_DATA_HOME=self.dir.name, **env)
        env.pop("WAYLAND_DISPLAY", None)
        self.daemon = subprocess.Popen([sys.executable, CLIP], env=env, stderr=self.log)
        self.addCleanup(self.daemon.wait)
        self.addCleanup(self.daemon.kill)
        self.starts += 1
        self.assertTrue(B.until(lambda: self.logged().count("ready") == self.starts), self.logged())

    def logged(self):
        with open(self.log.name) as f:
            return f.read()

    def tearDown(self):
        self.kwin.close()
        self.log.close()
        self.dir.cleanup()

    def app(self):
        a = App(self.dir.name)
        self.addCleanup(a.s.close)
        return a

    def desktop_has(self, data):
        self.assertTrue(B.until(lambda: self.kwin.read()[0] == data, 5), "데스크탑에 들어가지 않음\n" + self.logged())

    def test_폰의_글이_데스크탑에_들어가고_되돌아오지_않는다(self):
        a = self.app()
        a.put("text/plain", "가나다\n둘째 줄".encode())
        self.desktop_has("가나다\n둘째 줄".encode())
        self.assertIn("UTF8_STRING", self.kwin.read()[1])
        self.assertIsNone(a.quiet())

    def test_데스크탑의_글이_폰에_가고_같은_글을_다시_내면_또_보내지_않는다(self):
        a = self.app()
        self.kwin.set_text("한글".encode())
        self.assertEqual(a.got(), ("text/plain", "한글".encode()))
        self.kwin.set_text("한글".encode())
        self.assertIsNone(a.quiet())
        a.put("text/plain", "한글".encode())    # 폰의 되돌림
        time.sleep(0.2)
        self.assertFalse(self.kwin.owner_is_bridge(), "데스크탑이 이미 든 것을 다시 넣어 복사한 프로그램의 것을 밀어냈다")

    def test_긴_글도_양쪽으로_간다(self):
        a = self.app()
        a.put("text/plain", LONG)
        self.desktop_has(LONG)
        self.kwin.set_text(LONG + b"more")
        self.assertEqual(a.got(), ("text/plain", LONG + b"more"))

    def test_그림을_복사하면_넘기지_않고_앞의_글로_덮지도_않는다(self):
        a, reads = self.app(), []
        a.put("text/plain", b"before")
        self.desktop_has(b"before")
        serve, self.kwin.serve = self.kwin.serve, lambda mime, fd: (reads.append(mime), os.close(fd))
        self.kwin.set_text(b"\x89PNG", ("image/png", "image/jpeg"))
        self.assertEqual(a.got(), NOTHING)
        self.assertIsNone(a.quiet(), "한 번만 알린다")
        a.s.close()
        a = self.app()    # 앱의 프로세스만 다시 떴다
        self.assertIsNone(a.quiet())
        self.assertFalse(self.kwin.owner_is_bridge(), "그림이 그대로 있다")
        self.assertEqual(reads, [], "읽지도 않는다")
        self.kwin.serve = serve
        self.kwin.set_text(b"after")
        self.assertEqual(a.got(), ("text/plain", b"after"))

    def test_앱이_글이_아닌_것을_보내면_버린다(self):
        a = self.app()
        self.kwin.set_text(b"mine")
        self.assertEqual(a.got(), ("text/plain", b"mine"))
        a.put("image/png", b"\x89PNG")
        time.sleep(0.2)
        self.assertFalse(self.kwin.owner_is_bridge())
        a.put("text/plain", b"fine")
        self.desktop_has(b"fine")

    def test_글과_그림을_함께_내면_글이다(self):
        a = self.app()
        self.kwin.set_text(b"1\t2", ("image/png", "text/html", "text/plain"))
        self.assertEqual(a.got(), ("text/plain", b"1\t2"))

    def test_폰의_비밀은_표시와_함께_들어가고_로그에는_길이도_없다(self):
        a = self.app()
        a.put("secret", b"hunter2-secret")
        self.desktop_has(b"hunter2-secret")
        self.assertIn(SECRET, self.kwin.read()[1])
        self.assertEqual(self.kwin.read(SECRET)[0], b"secret", "Klipper 는 표시의 값을 보고 기록하지 않는다")
        self.assertIsNone(a.quiet())
        a.put("text/plain", b"in the open")
        self.desktop_has(b"in the open")
        self.assertNotIn(SECRET, self.kwin.read()[1])
        a.put("secret", b"in the open")    # 같은 글이라도 표시가 달라지면 다시 낸다
        self.assertTrue(B.until(lambda: SECRET in self.kwin.read()[1], 5))
        for word in ("hunter2", "open", "14 bytes"):
            self.assertNotIn(word, self.logged())

    def test_데스크탑의_비밀은_비밀로_폰에_가고_로그에는_길이도_없다(self):
        a = self.app()
        self.kwin.set_text(b"hunter2-secret", ("text/plain", SECRET))
        self.assertEqual(a.got(), ("secret", b"hunter2-secret"))
        a.put("secret", b"hunter2-secret")    # 폰의 되돌림
        time.sleep(0.2)
        self.assertFalse(self.kwin.owner_is_bridge())
        self.kwin.set_text(b"in the open")
        self.assertEqual(a.got(), ("text/plain", b"in the open"))
        for word in ("hunter2", "open", "14 bytes"):
            self.assertNotIn(word, self.logged())

    def test_지운_비밀을_도로_넣지_않는다(self):
        a = self.app()
        self.kwin.set_text(b"hunter2", ("text/plain", SECRET))
        self.assertEqual(a.got(), ("secret", b"hunter2"))
        self.kwin.clear()    # 비밀번호 관리자는 몇 초 뒤 지운다
        self.kwin.set_text(b"older text", ("text/plain", REFILL))
        self.assertIsNone(a.quiet())
        self.assertFalse(self.kwin.owner_is_bridge(), "지운 비밀을 되살렸다")
        a.put("secret", b"hunter2")
        self.desktop_has(b"hunter2")    # 폰에서 다시 복사하면 들어간다

    def test_앱이_없는_동안_지운_비밀은_늦게_보내지_않는다(self):
        self.kwin.set_text(b"hunter2", ("text/plain", SECRET))
        self.assertTrue(B.until(lambda: "no app yet" in self.logged()))
        self.kwin.clear()
        time.sleep(0.2)
        self.assertIsNone(self.app().quiet())

    def test_데몬이_다시_뜨면_비밀은_남지_않는다(self):
        self.app().put("secret", b"hunter2")
        self.desktop_has(b"hunter2")
        self.daemon.kill()
        self.daemon.wait()
        os.unlink(self.dir.name + "/pocketop-clip.sock")
        self.start()
        self.assertIsNone(self.app().quiet())
        self.assertFalse(self.kwin.owner_is_bridge())

    def test_넘기지_않는_것을_복사한_뒤에는_앞의_글을_다시_받아들인다(self):
        a = self.app()
        a.put("text/plain", b"same")
        self.desktop_has(b"same")
        self.kwin.set_text(b"file", ("application/x-something",))
        self.assertEqual(a.got(), NOTHING)
        a.put("text/plain", b"same")
        self.desktop_has(b"same")

    def test_너무_큰_글은_넘기지_않고_다음_것은_간다(self):
        a = self.app()
        self.kwin.set_text(b"x" * ((1 << 20) + 1))
        self.assertEqual(a.got(), NOTHING)
        a.put("text/plain", b"y" * ((1 << 20) + 1))
        a.put("text/plain", b"small")
        self.desktop_has(b"small")

    def test_조금씩만_주는_프로그램에_붙잡히지_않는다(self):
        self.daemon.kill()
        self.daemon.wait()
        self.start(POCKETOP_CLIP_READ_LIMIT="1")
        a, serve = self.app(), self.kwin.serve

        def drip(mime, fd):
            def write():
                with open(fd, "wb", buffering=0) as f:
                    for _ in range(100):
                        try:
                            f.write(b"x")
                        except BrokenPipeError:
                            return
                        time.sleep(0.1)
            threading.Thread(target=write, daemon=True).start()

        self.kwin.serve = drip
        self.kwin.set_text(b"dripping")
        self.assertEqual(a.got(), NOTHING)
        self.kwin.serve = serve
        self.kwin.set_text(b"next")
        self.assertEqual(a.got(), ("text/plain", b"next"))

    def test_앱이_없는_동안_복사한_것은_붙으면_간다(self):
        self.kwin.set_text(b"alone")
        self.assertTrue(B.until(lambda: "no app yet" in self.logged()))
        a = self.app()
        self.assertEqual(a.got(), ("text/plain", b"alone"))
        a.s.close()
        time.sleep(0.2)
        self.assertIsNone(self.app().quiet(), "이미 보낸 것은 다시 보내지 않는다")

    def test_새로_붙은_앱이_앞의_것을_밀어낸다(self):
        a, b = self.app(), self.app()
        self.assertRaises(EOFError, a.got)
        self.kwin.set_text(b"new one")
        self.assertEqual(b.got(), ("text/plain", b"new one"))
        self.assertEqual(a.run, b.run)

    def test_알아들을_수_없는_말이면_끊고_다시_받는다(self):
        a = self.app()
        a.s.sendall(b"hello\n")
        self.assertRaises(EOFError, a.got)
        self.app().put("text/plain", b"fine")
        self.desktop_has(b"fine")

    def test_데몬이_다시_뜨면_앱이_안다(self):
        run = self.app().run
        self.daemon.kill()
        self.daemon.wait()
        os.unlink(self.dir.name + "/pocketop-clip.sock")
        self.start()
        self.assertNotEqual(self.app().run, run)

    def test_KWin_이_끝나면_데몬도_끝난다(self):
        self.kwin.close()
        self.assertEqual(self.daemon.wait(5), 1)

    def test_복사한_프로그램이_끝나_Klipper_가_메운_글은_폰에_보내지_않는다(self):
        a = self.app()
        self.kwin.set_text(b"mine")
        self.assertEqual(a.got(), ("text/plain", b"mine"))
        self.kwin.clear()
        self.kwin.set_text(b"older text", ("text/plain", REFILL))
        self.desktop_has(b"mine")
        self.assertIsNone(a.quiet())

    def test_그림_뒤에_Klipper_가_메운_글도_폰에_보내지_않는다(self):
        a = self.app()
        self.kwin.set_text(b"\x89PNG", ("image/png",))
        self.assertEqual(a.got(), NOTHING)
        self.kwin.clear()
        self.kwin.set_text(b"older text", ("text/plain", REFILL))
        self.assertIsNone(a.quiet())


class KlipperTest(ClipTest):
    """Klipper 의 기록에 옛 글이 있을 때 (F-172). 위의 시험도 다시 돈다"""
    old = "앞 데스크탑의 글".encode()

    def restored(self, kind):
        a = self.app()
        a.put(kind, b"phone")
        self.desktop_has(b"phone")
        for _ in range(2):    # 몇 ms 사이에 여러 번 내놓기도 한다
            self.kwin.set_text(self.old)
            self.desktop_has(b"phone")
        self.assertEqual(SECRET in self.kwin.read()[1], kind == "secret")
        self.assertIsNone(a.quiet())

    def test_되살린_옛_글이_폰의_글을_덮지_않는다(self):
        self.restored("text/plain")

    def test_되살린_옛_글이_폰의_비밀을_덮지_않는다(self):
        self.restored("secret")

    def test_폰이_비었으면_되살린_글을_두고_폰에는_보내지_않는다(self):
        a = self.app()
        self.kwin.set_text(self.old)
        self.assertIsNone(a.quiet())
        self.assertFalse(self.kwin.owner_is_bridge())
        time.sleep(2)
        self.kwin.set_text(self.old)
        self.assertEqual(a.got(), ("text/plain", self.old), "그 뒤에 사람이 복사하면 간다")

    def test_앱이_오기_전에_되살린_글은_밀린_것이_아니다(self):
        self.kwin.set_text(self.old)
        time.sleep(0.3)
        self.assertIsNone(self.app().quiet())


if __name__ == "__main__":
    unittest.main()
