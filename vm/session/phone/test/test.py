#!/usr/bin/env python3
"""pocketop-screens 의 시험: 가짜 KWin 에 붙여 나오는 줄을, 가짜 kscreen-doctor 로 배율을 본다. 의존 없음, 몇 초.
usage: python3 vm/session/phone/test/test.py
진짜 KWin 으로는 desktop.py (QEMU)."""
import fcntl
import json
import os
import pathlib
import queue
import signal
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time
import unittest

SCREENS = pathlib.Path(__file__).parent.parent / "payload/bin/pocketop-screens"


def text(value):
    data = value.encode() + b"\0"
    return struct.pack("<I", len(data)) + data + b"\0" * (-len(data) % 4)


class KWin:
    """화면을 꽂고 빼고 옮기는 쪽. 붙은 것은 하나다"""

    def __init__(self, path, outputs):
        self.outputs = outputs                # 이름 번호 → [이름, x, y, w, h] 와, 배율이 있으면 픽셀 w, h
        self.server = socket.socket(socket.AF_UNIX)
        self.server.bind(path)
        self.server.listen(1)
        self.lock = threading.Lock()
        self.places = {}                      # 이름 번호 → zxdg_output_v1
        self.bound = {}                       # wl_output → 이름 번호
        threading.Thread(target=self.serve, daemon=True).start()

    def send(self, obj, opcode, payload=b""):
        self.conn.sendall(struct.pack("<II", obj, (8 + len(payload)) << 16 | opcode) + payload)

    def serve(self):
        self.conn, _ = self.server.accept()
        buffer = b""
        while data := self.conn.recv(65536):
            buffer += data
            while len(buffer) >= 8:
                obj, word = struct.unpack_from("<II", buffer)
                payload, buffer = buffer[8:word >> 16], buffer[word >> 16:]
                with self.lock:
                    self.request(obj, word & 0xffff, payload)

    def request(self, obj, opcode, payload):
        if obj == 1 and opcode == 1:
            (self.registry,) = struct.unpack("<I", payload)
            for name in self.outputs:
                self.send(self.registry, 0, struct.pack("<I", name) + text("wl_output") + struct.pack("<I", 4))
            self.send(self.registry, 0, struct.pack("<I", 99) + text("zxdg_output_manager_v1") + struct.pack("<I", 3))
        elif obj == 1:
            self.send(*struct.unpack("<I", payload), 0, bytes(4))
        elif obj == self.registry:
            (name,), (new,) = struct.unpack_from("<I", payload), struct.unpack("<I", payload[-4:])
            if name == 99:
                self.manager = new
                return
            self.bound[new] = name
            self.send(new, 4, text(self.outputs[name][0]))
            self.send(new, 1, struct.pack("<Iiii", 2, 640, 480, 60000))    # 쓰지 않는 꼴
            self.send(new, 1, struct.pack("<Iiii", 1, *(self.outputs[name][5:] or self.outputs[name][3:5]), 60000))
            self.send(new, 2)
        elif obj == self.manager:
            new, output = struct.unpack("<II", payload)
            self.places[self.bound[output]] = new
            self.tell(self.bound[output])

    def tell(self, name):
        _, x, y, w, h = self.outputs[name][:5]
        self.send(self.places[name], 0, struct.pack("<ii", x, y))
        self.send(self.places[name], 1, struct.pack("<ii", w, h))

    def plug(self, name, *what):
        with self.lock:
            self.outputs[name] = list(what)
            self.send(self.registry, 0, struct.pack("<I", name) + text("wl_output") + struct.pack("<I", 4))

    def unplug(self, name):
        with self.lock:
            del self.outputs[name]
            self.send(self.registry, 1, struct.pack("<I", name))

    def move(self, name, *where):
        with self.lock:
            self.outputs[name][1:] = where
            self.tell(name)


class Screens(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.home = pathlib.Path(folder.name)
        self.addCleanup(lambda: self.kwin.server.close())
        self.kwin = KWin(str(self.home / "wayland-0"), {1: ["Virtual-1", 0, 0, 1920, 1080]})
        # 부른 것을 적고, -j 면 정해 둔 것을 답하는 kscreen-doctor
        doctor = self.home / "kscreen-doctor"
        doctor.write_text('#!/bin/sh\n[ "$1" = -j ] && exec cat %s/outputs\necho "$QT_QPA_PLATFORM $WAYLAND_DISPLAY $*" >> %s/asked\n' % (self.home, self.home))
        doctor.chmod(0o755)

    def env(self):
        env = dict(os.environ, HOME=str(self.home), XDG_RUNTIME_DIR=str(self.home), PATH="%s:%s" % (self.home, os.environ["PATH"]))
        env.pop("XDG_CONFIG_HOME", None)
        env.pop("WAYLAND_DISPLAY", None)
        return env

    def desktop(self, width, height, scale):
        """kscreen-doctor 가 답할 데스크탑"""
        modes = [{"id": "1", "size": {"width": 640, "height": 480}}, {"id": "2", "size": {"width": width, "height": height}}]
        (self.home / "outputs").write_text(json.dumps({"outputs": [{"name": "Virtual-2", "scale": 9}, {"name": "Virtual-1", "scale": scale, "currentModeId": "2", "modes": modes}]}))

    def monitor(self, width, height, dpi, scale):
        """데스크탑이 이 크기이고 배율이 scale 일 때 모니터를 알린다. 바꾸라고 한 배율. 그대로면 None"""
        self.desktop(width, height, scale)
        (self.home / "asked").unlink(missing_ok=True)
        subprocess.run([sys.executable, str(SCREENS), "monitor", str(width), str(height), str(dpi)], env=self.env(), check=True, stdout=subprocess.DEVNULL)
        asked = (self.home / "asked").read_text() if (self.home / "asked").exists() else ""
        return float(asked.split("output.Virtual-1.scale.")[1]) if asked else None

    def start(self):
        env = self.env()
        p = subprocess.Popen([sys.executable, str(SCREENS)], env=env, stdout=subprocess.PIPE, text=True)
        self.addCleanup(p.stdout.close)
        self.addCleanup(p.wait)
        self.addCleanup(p.kill)
        lines = queue.Queue()
        threading.Thread(target=lambda: [lines.put(line.strip()) for line in p.stdout], daemon=True).start()
        return p, lines

    def quiet(self, lines):
        with self.assertRaises(queue.Empty):
            print("더 나온 줄:", lines.get(timeout=0.3))

    def test_follows_the_screens(self):
        p, lines = self.start()
        self.assertEqual(lines.get(timeout=5), "0 0 1920 1080 0 0 1 1 0")
        self.kwin.plug(2, "Virtual-2", 1920, 0, 2340, 1080)
        self.assertEqual(lines.get(timeout=5), "0 0 1920 1080 1920 0 2340 1080 1")
        self.assertEqual((self.home / "asked").read_text(), "wayland wayland-0 output.Virtual-2.scale.2.25 output.Virtual-2.position.440,1082\n")
        self.kwin.move(2, 440, 1082, 1040, 480)
        self.assertEqual(lines.get(timeout=5), "0 0 1920 1080 440 1082 1040 480 1")
        self.kwin.move(2, 440, 1082, 1040, 480)
        self.quiet(lines)
        self.kwin.unplug(2)
        self.assertEqual(lines.get(timeout=5), "0 0 1920 1080 0 0 1 1 0")
        self.kwin.conn.shutdown(socket.SHUT_RDWR)
        self.assertEqual(p.wait(5), 1)

    def test_scale_fits_the_screen(self):
        for pixels, scale in (((1080, 2340), "2.25"), ((720, 1600), "1.5"), ((800, 400), "1"), ((2184, 1968), "3")):
            (self.home / "asked").unlink(missing_ok=True)
            (self.home / ".config/pocketop/phone-output-set").unlink(missing_ok=True)
            self.kwin.server.close()
            os.unlink(self.home / "wayland-0")
            self.kwin = KWin(str(self.home / "wayland-0"), {1: ["Virtual-1", 0, 0, 1920, 1080], 2: ["Virtual-2", 1920, 0, *pixels]})
            _, lines = self.start()
            lines.get(timeout=5)
            self.assertIn(" output.Virtual-2.scale.%s output" % scale, (self.home / "asked").read_text())

    def test_leaves_a_placed_phone_alone(self):
        (self.home / ".config/pocketop").mkdir(parents=True)
        (self.home / ".config/pocketop/phone-output-set").touch()
        self.kwin.outputs[2] = ["Virtual-2", 0, 0, 810, 374]
        self.kwin.outputs[1][1:3] = 810, 0
        _, lines = self.start()
        self.assertEqual(lines.get(timeout=5), "810 0 1920 1080 0 0 810 374 1")
        self.quiet(lines)
        self.assertFalse((self.home / "asked").exists())

    def test_phone_follows_a_resized_monitor(self):
        (self.home / ".config/pocketop").mkdir(parents=True)
        placed = self.home / ".config/pocketop/phone-output-set"
        placed.touch()
        self.kwin.outputs[2] = ["Virtual-2", 440, 1082, 1040, 480]
        _, lines = self.start()
        self.assertEqual(lines.get(timeout=5), "0 0 1920 1080 440 1082 1040 480 1")
        self.quiet(lines)
        self.assertFalse((self.home / "asked").exists())
        self.kwin.move(1, 0, 0, 2560, 1600)
        lines.get(timeout=5)
        self.assertIn(" output.Virtual-2.position.760,1602\n", (self.home / "asked").read_text())
        # 사람이 옮긴 것은 그대로 둔다: 오른쪽, 위에서 100 내려온 자리
        self.kwin.move(2, 2560, 100, 480, 1040)
        lines.get(timeout=5)
        self.quiet(lines)
        self.assertEqual(json.loads(placed.read_text())["phone"], [2560, 100, 480, 1040])
        # 빠져 있는 동안 모니터가 바뀌었다
        self.kwin.unplug(2)
        lines.get(timeout=5)
        self.kwin.move(1, 0, 0, 1280, 800)
        lines.get(timeout=5)
        self.kwin.plug(2, "Virtual-2", 2560, 100, 480, 1040)
        lines.get(timeout=5)
        self.assertEqual((self.home / "asked").read_text().splitlines()[1:], ["wayland wayland-0 output.Virtual-2.position.1280,0"])

    def test_each_monitor_keeps_its_scale(self):
        self.assertIsNone(self.monitor(2560, 1440, 109, 1.0), "쓰던 배율을 처음에 바꾸면 안 된다")
        self.assertEqual(self.monitor(2560, 1600, 168, 1.0), 1.75)
        self.assertIsNone(self.monitor(2560, 1600, 168, 1.75))
        # 사람이 150% 로 바꾼 뒤 앞의 모니터로 갔다 온다
        self.assertEqual(self.monitor(2560, 1440, 109, 1.5), 1.0)
        self.assertEqual(self.monitor(2560, 1600, 168, 1.0), 1.5)
        self.assertIsNone(self.monitor(1920, 1080, 0, 1.5), "인치를 모르면 그대로 둔다")
        self.assertEqual(self.monitor(3840, 2160, 57, 1.5), 1.85, "큰 텔레비전")
        self.assertEqual(self.monitor(1920, 1080, 92, 1.85), 1.0)

    def test_gives_up_a_monitor_that_has_gone(self):
        self.monitor(2560, 1440, 109, 1.0)
        # 1920x1200 에 맞추기 전에 2560x1600 으로 또 바뀌었다
        self.desktop(2560, 1600, 1.0)
        old = subprocess.Popen([sys.executable, str(SCREENS), "monitor", "1920", "1200", "168"], env=self.env(), stdout=subprocess.PIPE, text=True)
        self.addCleanup(old.stdout.close)
        self.addCleanup(old.wait)
        self.addCleanup(old.kill)
        time.sleep(1.5)
        self.assertIsNone(old.poll(), "그 크기가 되기를 기다려야 한다")
        with open(self.home / "pocketop-screens.lock", "w") as lock:
            end = time.monotonic() + 2
            while True:    # 볼 때마다 잠깐은 쥔다
                try:
                    fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
                    break
                except BlockingIOError:
                    self.assertLess(time.monotonic(), end, "기다리는 동안 차례를 쥐고 있다")
                    time.sleep(0.01)
        old.send_signal(signal.SIGTERM)
        self.assertEqual(old.wait(3), 1)
        self.assertIn("another monitor came", old.stdout.read())
        self.assertEqual(self.monitor(2560, 1600, 168, 1.0), 1.75)
        known = json.loads((self.home / ".config/pocketop/monitor-scales").read_text())
        self.assertEqual(known, {"last": "2560x1600@168", "scales": {"2560x1440@109": 1.0, "2560x1600@168": 1.75}})

    def test_says_why_without_a_desktop(self):
        os.unlink(self.home / "wayland-0")
        p, lines = self.start()
        self.assertIn("pocketop-screens: ", lines.get(timeout=5))
        self.assertEqual(p.wait(5), 1)


if __name__ == "__main__":
    unittest.main()
