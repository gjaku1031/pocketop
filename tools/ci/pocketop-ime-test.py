#!/usr/bin/env python3
"""pocketop-ime(guest/assets/linux/pocketop-ime)의 시험: 가짜 KWin(Wayland 소켓)을 세워, 확정 글자의 답이 KWin 이 처리한 뒤에 가는지 본다 (#98, F-55).

usage: tools/ci/pocketop-ime-test.py [pocketop-ime 의 경로]
"""
import os
import re
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
IME = sys.argv.pop(1) if len(sys.argv) > 1 and not sys.argv[1].startswith("-") else os.path.join(HERE, "../../guest/assets/linux/pocketop-ime")
CONTEXT = 0xff000000


def wl_string(value):
    data = value.encode() + b"\0"
    return struct.pack("<I", len(data)) + data + b"\0" * (-len(data) % 4)


class FakeKWin:
    """pocketop-ime 가 붙는 쪽. 받은 요청을 (객체, opcode, 내용) 으로 돌려주고, 이벤트는 시험이 보낸다"""

    def __init__(self, runtime):
        self.server = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.server.bind(os.path.join(runtime, "wayland-1"))
        self.server.listen(1)
        self.conn, self.buffer = None, b""

    def accept(self):
        self.server.settimeout(5)
        self.conn, _ = self.server.accept()

    def request(self, wait=2.0):
        """다음 요청 하나. 그 시간 안에 없으면 None"""
        until = time.monotonic() + wait
        while True:
            if len(self.buffer) >= 8:
                obj, word = struct.unpack_from("<II", self.buffer)
                size = word >> 16
                if len(self.buffer) >= size:
                    payload, self.buffer = self.buffer[8:size], self.buffer[size:]
                    return obj, word & 0xffff, payload
            left = until - time.monotonic()
            if left <= 0:
                return None
            self.conn.settimeout(left)
            try:
                data = self.conn.recv(65536)
            except socket.timeout:
                return None
            if not data:
                return None
            self.buffer += data

    def event(self, obj, opcode, payload=b""):
        self.conn.sendall(struct.pack("<II", obj, ((8 + len(payload)) << 16) | opcode) + payload)

    def done(self, callback):
        """콜백을 끝내고 그 번호를 지웠다고 알린다 (진짜 서버가 하는 차례)"""
        self.event(callback, 0, struct.pack("<I", 0))
        self.event(1, 1, struct.pack("<I", callback))


class PocketopImeTest(unittest.TestCase):
    def start_bus(self, rt):
        """세션 버스가 없어도 한글은 들어간다"""
        return {}

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        rt = self.dir.name
        self.kwin = FakeKWin(rt)
        env = dict(os.environ, XDG_RUNTIME_DIR=rt, WAYLAND_DISPLAY="wayland-1")
        env.pop("WAYLAND_SOCKET", None)
        env.pop("DBUS_SESSION_BUS_ADDRESS", None)
        env.update(self.start_bus(rt))
        self.ime = subprocess.Popen([sys.executable, IME], env=env, stderr=subprocess.DEVNULL)
        self.kwin.accept()
        self.assertEqual(self.kwin.request(), (1, 1, struct.pack("<I", 2)), "get_registry")
        self.kwin.event(2, 0, struct.pack("<I", 7) + wl_string("zwp_input_method_v1") + struct.pack("<I", 1))
        obj, opcode, payload = self.kwin.request()
        self.assertEqual((obj, opcode), (2, 0), "bind")
        self.assertEqual(struct.unpack_from("<I", payload, len(payload) - 4)[0], 3, "입력기 객체의 번호")
        self.ctrl = None

    def tearDown(self):
        if self.ctrl:
            self.ctrl.close()
        self.ime.kill()
        self.ime.wait()
        self.kwin.conn.close()
        self.kwin.server.close()
        self.dir.cleanup()

    def activate(self):
        self.kwin.event(3, 0, struct.pack("<I", CONTEXT))
        flag = os.path.join(self.dir.name, "pocketop-ime.active")
        until = time.monotonic() + 5
        while not os.path.exists(flag):
            self.assertLess(time.monotonic(), until, "입력란 표시가 생기지 않음")
            time.sleep(0.01)

    def control(self):
        path = os.path.join(self.dir.name, "pocketop-ime.sock")
        until = time.monotonic() + 5
        while True:
            try:
                self.ctrl = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
                self.ctrl.connect(path)
                return
            except OSError:
                self.ctrl.close()
                self.assertLess(time.monotonic(), until, "제어 소켓이 열리지 않음")
                time.sleep(0.01)

    def reply(self, wait):
        self.ctrl.settimeout(wait)
        try:
            return self.ctrl.recv(16)
        except socket.timeout:
            return None

    def told(self, n):
        """알림 n 줄"""
        got = b""
        while got.count(b"\n") < n:
            got += self.reply(2) or self.fail("알림이 오지 않음: %r" % got)
        return got

    def cleared(self):
        """KWin 에 맡긴 commit 값이 비었다. 남으면 다음 키 앞에서 KWin 이 같은 글자를 한 번 더 넣는다 (F-192)"""
        obj, opcode, payload = self.kwin.request()
        self.assertEqual((obj, opcode, payload[4:]), (CONTEXT, 2, wl_string("") * 2), "빈 preedit_string")

    def commit(self, text):
        """'C' 를 보내고 KWin 이 받은 commit_string 과 sync 의 콜백 번호를 돌려준다"""
        self.ctrl.sendall(("C" + text + "\n").encode())
        obj, opcode, payload = self.kwin.request()
        self.assertEqual((obj, opcode), (CONTEXT, 1), "commit_string")
        self.assertEqual(payload[4:], wl_string(text))
        self.cleared()
        sync = self.kwin.request(0.5)
        self.assertIsNotNone(sync, "wl_display.sync 가 없다: KWin 이 글자를 처리했는지 모르고 답한다")
        self.assertEqual(sync[:2], (1, 0), "wl_display.sync")
        return struct.unpack("<I", sync[2])[0]

    def test_확정_글자의_답은_KWin_이_처리한_뒤에_간다(self):
        self.activate()
        self.control()
        callback = self.commit("가")
        self.assertIsNone(self.reply(0.2), "KWin 이 처리하기 전에 답했다: 뒤따르는 키가 글자를 앞지른다")
        self.kwin.done(callback)
        self.assertEqual(self.reply(2), b"k\n")

    def test_콜백_번호는_빈_번호_없이_주고_끝난_번호를_다시_쓴다(self):
        self.activate()
        self.control()
        first = self.commit("가")
        self.assertEqual(first, 4, "객체 1·2·3 다음 번호")
        self.kwin.done(first)
        self.assertEqual(self.reply(2), b"k\n")
        self.assertEqual(self.commit("나"), 4, "지워진 번호를 다시 쓴다")
        self.assertEqual(self.commit("다"), 5, "아직 안 끝난 번호는 다시 쓰지 않는다")
        self.kwin.done(4)
        self.kwin.done(5)
        self.assertEqual(self.reply(2) + (self.reply(0.5) or b""), b"k\nk\n")

    def test_입력란이_없으면_바로_답하고_KWin_에는_보내지_않는다(self):
        self.control()
        self.ctrl.sendall("C가\n".encode())
        self.assertEqual(self.reply(2), b"k\n")
        self.assertIsNone(self.kwin.request(0.2))

    def test_빈_확정은_넣는_것_없이_앞의_조합까지_처리한_뒤에_답한다(self):
        self.activate()
        self.control()
        self.ctrl.sendall(b"P\nC\n")
        self.assertEqual(self.kwin.request()[:2], (CONTEXT, 4), "preedit_cursor")
        self.assertEqual(self.kwin.request()[:2], (CONTEXT, 2), "preedit_string")
        obj, opcode, payload = self.kwin.request()
        self.assertEqual((obj, opcode), (1, 0), "wl_display.sync")
        self.assertIsNone(self.reply(0.2), "KWin 이 지운 조합을 아직 쥐고 있는데 답했다")
        self.kwin.done(struct.unpack("<I", payload)[0])
        self.assertEqual(self.reply(2), b"k\n")

    def test_KWin_이_입력기로_보지_않을_자판의_이름이_relay_가_만드는_것과_같다(self):
        root = os.path.join(HERE, "../..")
        with open(os.path.join(root, "vm/session/ime/user-units/plasma-kwin_wayland.service.d/pocketop-ime.conf"), encoding="utf-8") as f:
            name = re.search('KWIN_DEVICE_SKIPS_INPUT_METHOD=([^"]+)"', f.read()).group(1)
        with open(os.path.join(root, "vm/relay/uinput.go"), encoding="utf-8") as f:
            self.assertIn('"%s"' % name, f.read())

    def test_조합_중_글자는_답_없이_보낸다(self):
        self.activate()
        self.control()
        self.ctrl.sendall("Pㄱ\n".encode())
        self.assertEqual(self.kwin.request()[:2], (CONTEXT, 4), "preedit_cursor")
        obj, opcode, payload = self.kwin.request()
        self.assertEqual((obj, opcode), (CONTEXT, 2), "preedit_string")
        self.assertEqual(payload[4:], wl_string("ㄱ") + wl_string("ㄱ"))
        self.assertIsNone(self.reply(0.2))

    def test_표시를_청한_연결에는_지금_것과_바뀔_때마다_알린다(self):
        self.control()
        self.ctrl.sendall(b"W\n")
        self.assertEqual(self.told(2), b"a\nm\n", "아직 아무것도 없다")
        self.activate()
        self.assertEqual(self.reply(2), b"a1\n")
        late, self.ctrl = self.ctrl, None
        self.control()
        self.ctrl.sendall(b"W\n")
        self.assertEqual(self.told(2), b"a1\nm\n", "나중에 붙어도 지금 것을 안다")
        late.close()    # 끊긴 연결이 남은 연결에 알리는 것을 막지 않는다
        time.sleep(0.1)
        self.kwin.event(3, 1, struct.pack("<I", CONTEXT))
        self.assertEqual(self.reply(2), b"a\n")

    def test_청하지_않은_연결에는_표시가_가지_않는다(self):
        self.control()
        self.activate()
        self.assertIsNone(self.reply(0.2), "지금 판의 앱은 답을 'k' 로만 안다")


class FakeBus:
    """pocketop-ime 가 붙는 세션 버스. 이름을 받은 것만 보고, 부름은 시험이 보낸다"""

    def __init__(self, runtime):
        self.server = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.server.bind(os.path.join(runtime, "bus"))
        self.server.listen(1)
        self.greeting = threading.Thread(target=self.greet)
        self.greeting.start()

    def greet(self):
        self.server.settimeout(5)
        self.conn, _ = self.server.accept()
        self.conn.settimeout(5)
        self.until(b"\0AUTH EXTERNAL\r\n")     # uid 를 대면 폰의 버스가 거절한다
        self.conn.sendall(b"DATA\r\n")
        self.until(b"DATA\r\n")
        self.conn.sendall(b"OK 0\r\n")
        self.until(b"io.github.gjaku1031.pocketop.Ime\0")

    def until(self, mark):
        got = b""
        while mark not in got:
            data = self.conn.recv(4096)
            assert data, "pocketop-ime 가 버스를 끊음"
            got += data

    def popup(self, text):
        fields = struct.pack("<B3sI", 3, b"\1s\0", 5) + b"Popup\0"
        body = struct.pack("<I", len(text)) + text.encode() + b"\0"
        self.conn.sendall(struct.pack("<cBBBIII", b"l", 1, 0, 1, len(body), 9, len(fields)) + fields + b"\0" * (-len(fields) % 8) + body)


class MenuTest(PocketopImeTest):
    """앱 메뉴 (F-171). 위의 시험도 버스가 있는 채로 다시 돈다"""

    def start_bus(self, rt):
        self.bus = FakeBus(rt)
        return {"DBUS_SESSION_BUS_ADDRESS": "unix:path=%s/bus,guid=0" % rt}

    def setUp(self):
        super().setUp()
        self.bus.greeting.join()

    def tearDown(self):
        super().tearDown()
        self.bus.conn.close()
        self.bus.server.close()

    def menu(self, want):
        path, until = os.path.join(self.dir.name, "pocketop-ime.menu"), time.monotonic() + 1
        while os.path.exists(path) != want and time.monotonic() < until:
            time.sleep(0.01)
        self.assertEqual(os.path.exists(path), want, "앱 메뉴 표시")

    def test_앱_메뉴가_열리고_닫히는_것을_알린다(self):
        self.menu(False)
        self.bus.popup("1")
        self.menu(True)
        self.control()
        self.ctrl.sendall(b"W\n")
        self.assertEqual(self.told(2), b"a\nm1\n")
        self.bus.popup("0")
        self.menu(False)
        self.assertEqual(self.told(1), b"m\n")

    def test_검색칸이_생길_때까지_글자를_쥐었다가_차례대로_넣는다(self):
        self.control()
        self.bus.popup("1")
        self.menu(True)
        self.ctrl.sendall("F\nPㄱ\nC가\n".encode())
        self.assertIsNone(self.reply(0.1), "넣기 전에 답하면 뒤의 키가 앞지른다")
        self.activate()
        self.assertIsNone(self.kwin.request(0.1), "KWin 이 새 입력란의 상태를 알린 뒤에 넣는다")
        self.kwin.event(CONTEXT, 4, struct.pack("<I", 3))
        self.assertEqual([self.kwin.request()[1] for _ in range(3)], [4, 2, 1], "preedit_cursor, preedit_string, commit_string")
        self.cleared()
        self.kwin.done(struct.unpack("<I", self.kwin.request()[2])[0])
        self.assertEqual(self.reply(2), b"k\n")

    def test_메뉴가_열리며_잠깐_준_입력란에는_넣지_않는다(self):
        self.control()
        self.activate()
        self.kwin.event(CONTEXT, 4, struct.pack("<I", 1))
        self.ctrl.sendall("F\nPㄱ\n".encode())
        self.kwin.event(3, 1, struct.pack("<I", CONTEXT))
        self.assertEqual(self.kwin.request()[:2], (CONTEXT, 0), "글자 없이 context.destroy")
        self.kwin.event(3, 0, struct.pack("<I", CONTEXT + 1))
        self.kwin.event(CONTEXT + 1, 4, struct.pack("<I", 2))
        self.assertEqual([self.kwin.request()[:2] for _ in range(2)], [(CONTEXT + 1, 4), (CONTEXT + 1, 2)])

    def test_입력란이_그대로면_조금_뒤에_넣는다(self):
        self.control()
        self.activate()
        self.ctrl.sendall("F\nPㄱ\n".encode())
        self.assertIsNone(self.kwin.request(0.1))
        self.assertEqual(self.kwin.request()[:2], (CONTEXT, 4))

    def test_검색칸이_없는_메뉴면_쥔_글자를_놓고_표시를_지운다(self):
        self.control()
        self.bus.popup("1")
        self.menu(True)
        self.ctrl.sendall("F\nC가\n".encode())
        self.assertEqual(self.reply(2), b"k\n")
        self.menu(False)
        self.assertIsNone(self.kwin.request(0.1))

    def test_KWin_이_끝나면_표시를_남기지_않는다(self):
        self.bus.popup("1")
        self.menu(True)
        self.kwin.conn.close()
        self.menu(False)


if __name__ == "__main__":
    unittest.main()
