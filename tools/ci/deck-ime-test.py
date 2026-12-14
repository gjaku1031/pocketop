#!/usr/bin/env python3
"""deck-ime(guest/assets/linux/deck-ime)의 시험: 가짜 KWin(Wayland 소켓)을 세워, 확정 글자의 답이 KWin 이 처리한 뒤에 가는지 본다 (#98, F-55).

usage: tools/ci/deck-ime-test.py [deck-ime 의 경로]
"""
import os
import socket
import struct
import subprocess
import sys
import tempfile
import time
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
IME = sys.argv.pop(1) if len(sys.argv) > 1 and not sys.argv[1].startswith("-") else os.path.join(HERE, "../../guest/assets/linux/deck-ime")
CONTEXT = 0xff000000


def wl_string(value):
    data = value.encode() + b"\0"
    return struct.pack("<I", len(data)) + data + b"\0" * (-len(data) % 4)


class FakeKWin:
    """deck-ime 가 붙는 쪽. 받은 요청을 (객체, opcode, 내용) 으로 돌려주고, 이벤트는 시험이 보낸다"""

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


class DeckImeTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        rt = self.dir.name
        self.kwin = FakeKWin(rt)
        env = dict(os.environ, XDG_RUNTIME_DIR=rt, WAYLAND_DISPLAY="wayland-1")
        env.pop("WAYLAND_SOCKET", None)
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
        flag = os.path.join(self.dir.name, "deck-ime.active")
        until = time.monotonic() + 5
        while not os.path.exists(flag):
            self.assertLess(time.monotonic(), until, "입력란 표시가 생기지 않음")
            time.sleep(0.01)

    def control(self):
        path = os.path.join(self.dir.name, "deck-ime.sock")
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

    def commit(self, text):
        """'C' 를 보내고 KWin 이 받은 commit_string 과 sync 의 콜백 번호를 돌려준다"""
        self.ctrl.sendall(("C" + text + "\n").encode())
        obj, opcode, payload = self.kwin.request()
        self.assertEqual((obj, opcode), (CONTEXT, 1), "commit_string")
        self.assertEqual(payload[4:], wl_string(text))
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

    def test_빈_확정은_바로_답한다(self):
        self.activate()
        self.control()
        self.ctrl.sendall(b"C\n")
        self.assertEqual(self.reply(2), b"k\n")
        self.assertIsNone(self.kwin.request(0.2))

    def test_조합_중_글자는_답_없이_보낸다(self):
        self.activate()
        self.control()
        self.ctrl.sendall("Pㄱ\n".encode())
        self.assertEqual(self.kwin.request()[:2], (CONTEXT, 4), "preedit_cursor")
        obj, opcode, payload = self.kwin.request()
        self.assertEqual((obj, opcode), (CONTEXT, 2), "preedit_string")
        self.assertEqual(payload[4:], wl_string("ㄱ") + wl_string("ㄱ"))
        self.assertIsNone(self.reply(0.2))

    def latin(self, want):
        """영문 글자 표시가 그 글이 된다 (없으면 "")"""
        path, until, got = os.path.join(self.dir.name, "deck-ime.latin"), time.monotonic() + 1, None
        while got != want and time.monotonic() < until:
            time.sleep(0.02)
            try:
                with open(path) as f:
                    got = f.read()
            except FileNotFoundError:
                got = ""
        self.assertEqual(got, want)

    def surrounding(self, text, cursor, anchor=None):
        self.kwin.event(CONTEXT, 0, wl_string(text) + struct.pack("<II", cursor, cursor if anchor is None else anchor))

    def test_영문_키로_보낸_글자로_생긴_입력란을_알리고_그_글자를_지운다(self):
        self.control()
        self.ctrl.sendall(b"Lr\n")
        self.activate()
        self.latin("")
        self.surrounding("r", 1)
        self.latin("r")
        self.ctrl.sendall("Rr\nPㄱ\n".encode())
        obj, opcode, payload = self.kwin.request()
        self.assertEqual((obj, opcode, payload), (CONTEXT, 5, struct.pack("<iI", -1, 1)), "delete_surrounding_text")
        obj, opcode, payload = self.kwin.request()
        self.assertEqual((obj, opcode, payload[4:]), (CONTEXT, 1, wl_string("")), "Qt 는 commit_string 때 지운다")
        self.assertEqual(self.kwin.request()[:2], (CONTEXT, 4), "preedit_cursor")
        self.latin("")

    def test_입력란의_글이_보낸_글자와_다르면_알리지도_지우지도_않는다(self):
        self.control()
        self.activate()
        self.surrounding("r", 1)
        time.sleep(0.2)
        self.latin("")             # 보냈다고 하지 않은 글은 적지 않는다
        self.ctrl.sendall(b"Lrk\n")
        time.sleep(0.2)
        self.latin("")
        self.surrounding("rk", 2)
        self.latin("rk")
        self.surrounding("rk", 2, 0)   # 골라 둔 글
        self.latin("")
        self.ctrl.sendall(b"Rrk\n")
        self.assertIsNone(self.kwin.request(0.3))


if __name__ == "__main__":
    unittest.main()
