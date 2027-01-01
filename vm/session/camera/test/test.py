"""pocketop-camera 의 시험. 진짜 v4l2loopback 이 든 게스트 안에서 돈다 (run.sh). 앱 노릇(App)과 카메라를 쓰는 프로그램 노릇(Program)을 한다.
장마다 번호를 넣은 무늬를 보내고, 프로그램이 받은 장이 그 번호의 무늬와 한 바이트까지 같은지 본다."""
import fcntl
import mmap
import os
import random
import select
import signal
import socket
import struct
import subprocess
import sys
import threading
import time
import unittest

DAEMON, SOCK, DEVICE = "/run/pocketop/bin/pocketop-camera", "/run/pocketop/camera.sock", "/dev/video0"
WIDE, TALL = (1280, 720), (720, 1280)
CAPTURE = 1
SPARE = 3       # 안 읽은 장이 이만큼까지는 모두 준다: 버퍼 여섯에서 셋을 뺀 것 (vm/module/patches)


def until(what, limit=30):
    end = time.monotonic() + limit
    while time.monotonic() < end:
        if got := what():
            return got
        time.sleep(0.05)
    raise AssertionError("시간이 다 됨")


def picture(size, n):
    """번호 n 의 장. 앞 4바이트가 번호, 나머지는 번호마다 다른 줄무늬. 검은 장(0, 128)과 겹치지 않는다"""
    total = size[0] * size[1] * 3 // 2
    row = bytes(1 + (n * 7 + i) % 120 for i in range(997))
    return struct.pack("<I", n) + (row * (total // 997 + 1))[:total - 4]


def black(size):
    return b"\x10" * (size[0] * size[1]) + b"\x80" * (size[0] * size[1] // 2)


class App:
    """CameraFeed 노릇. size 를 말해 주고, stream 을 받으면 번호 붙은 장을 30fps 로 보낸다"""

    fps = 30

    def __init__(self, size=WIDE, frames=True):
        self.size, self.frames, self.said, self.sent = size, frames, [], 0
        self.lock, self.conns, self.on = threading.Lock(), [], None
        self.open()

    def open(self):
        if os.path.exists(SOCK):
            os.unlink(SOCK)
        self.door = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.door.bind(SOCK)
        self.door.listen()
        threading.Thread(target=self.serve, daemon=True).start()

    def serve(self):
        while True:
            try:
                s = self.door.accept()[0]
            except OSError:
                return
            self.conns.append(s)
            threading.Thread(target=self.talk, args=(s,), daemon=True).start()

    def tell(self, s, size):
        with self.lock:
            s.sendall(struct.pack("<4sIII", b"DCAM", *size, 0))

    def turn(self, size):
        """폰에서 가로·세로를 바꿨다"""
        self.size = size
        if not self.on:
            self.tell(self.conns[-1], size)

    def talk(self, s):
        try:
            for line in s.makefile():
                self.said.append(line.strip())
                word = line.split()
                if word[0] == "sizes":
                    self.tell(s, self.size)
                elif word[0] == "stream":
                    self.on = on = threading.Event()
                    threading.Thread(target=self.film, args=(s, (int(word[1]), int(word[2])), on), daemon=True).start()
                elif word[0] == "off":
                    self.on.set()
                    self.on = None
                    self.tell(s, self.size)
        except OSError:
            pass

    def film(self, s, size, on):
        at = time.monotonic()
        while not on.wait(max(0, at - time.monotonic())):
            at = max(at + 1 / self.fps, time.monotonic())
            if not self.frames:
                continue
            self.sent += 1
            data = self.picture(size, self.sent)
            with self.lock:
                if on.is_set():
                    return
                try:
                    s.sendall(struct.pack("<4sIII", b"DCAM", *size, len(data)) + data)
                except OSError:
                    return

    def picture(self, size, n):
        return picture(size, n)

    def close(self):
        """앱이 죽었다"""
        if self.on:
            self.on.set()
        self.door.close()
        os.unlink(SOCK)
        for s in self.conns:
            try:
                s.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
            s.close()

    def streams(self):
        return [x for x in self.said if x.startswith("stream")]


def ioctl(fd, way, nr, data):
    return fcntl.ioctl(fd, way << 30 | len(data) << 16 | ord("V") << 8 | nr, data)


class Program:
    """카메라를 쓰는 프로그램. Chrome 처럼 버퍼를 mmap 으로 받는다. 넷을 청해도 모듈은 데몬의 것을 모두 준다"""

    left = []       # 닫지 않은 것. 떨어진 시험이 남긴 것이 다음 시험의 카메라를 쥐지 않게 tearDown 이 닫는다

    def __init__(self, start=True):
        self.fd = os.open(DEVICE, os.O_RDWR | os.O_NONBLOCK)
        try:
            self.format = struct.unpack_from("<12I", ioctl(self.fd, 3, 4, struct.pack("<I", CAPTURE).ljust(208, b"\0")), 8)
        except OSError:
            os.close(self.fd)
            raise
        self.size, self.maps = self.format[:2], []
        Program.left.append(self)
        if start:
            self.start()

    def stop(self):
        ioctl(self.fd, 1, 19, struct.pack("<i", CAPTURE))
        for m in self.maps:
            m.close()
        self.maps = []
        ioctl(self.fd, 3, 8, struct.pack("<5I", 0, CAPTURE, 1, 0, 0))

    def start(self):
        ioctl(self.fd, 3, 5, struct.pack("<2I12I", CAPTURE, 0, *self.format).ljust(208, b"\0"))
        count = struct.unpack_from("<I", ioctl(self.fd, 3, 8, struct.pack("<5I", 4, CAPTURE, 1, 0, 0)))[0]
        for i in range(count):
            b = ioctl(self.fd, 3, 9, self.buffer(i))
            self.maps.append(mmap.mmap(self.fd, struct.unpack_from("<I", b, 72)[0], prot=mmap.PROT_READ, offset=struct.unpack_from("<I", b, 64)[0]))
            ioctl(self.fd, 3, 15, self.buffer(i))
        ioctl(self.fd, 1, 18, struct.pack("<I", CAPTURE))

    @staticmethod
    def buffer(i):
        return struct.pack("<2I", i, CAPTURE).ljust(60, b"\0") + struct.pack("<I", 1).ljust(28, b"\0")

    def frame(self, limit=20):
        """받은 장 하나. 시간이 다 되면 None"""
        if not select.select([self.fd], [], [], limit)[0]:
            return None
        return self.take()[0]

    def take(self, hold=0):
        """기다리는 장을 꺼내 hold 초 쥐었다가 읽는다: 장, 데몬이 낸 뒤로 읽기를 마칠 때까지 걸린 초"""
        b = ioctl(self.fd, 3, 17, self.buffer(0))
        i, _, used = struct.unpack_from("<3I", b)
        time.sleep(hold)
        data = self.maps[i][:used]
        shown = struct.unpack_from("<2q", b, 24)
        late = time.monotonic() - shown[0] - shown[1] / 1e6
        ioctl(self.fd, 3, 15, self.buffer(i))
        return data, late

    def real(self, limit=30):
        """검지 않은 장이 올 때까지"""
        dark = black(self.size)
        return until(lambda: (f := self.frame()) is not None and f != dark and f, limit)

    def close(self):
        Program.left.remove(self)
        for m in self.maps:
            m.close()
        os.close(self.fd)


class CameraTest(unittest.TestCase):
    def setUp(self):
        self.app, self.daemon = App(), None
        self.addCleanup(lambda: self.daemon.kill())
        self.spawn()
        until(lambda: self.app.said == ["sizes"])
        time.sleep(0.5)

    def spawn(self):
        self.daemon = subprocess.Popen([sys.executable, "-u", DAEMON], env=dict(os.environ, PYTHONDONTWRITEBYTECODE="1"))

    def tearDown(self):
        for p in Program.left[:]:
            p.close()
        self.app.close()
        self.assertIsNone(self.daemon.poll(), "데몬이 죽었다")
        self.daemon.send_signal(signal.SIGTERM)
        self.assertEqual(self.daemon.wait(10), 0)

    def same(self, size, data):
        n = struct.unpack_from("<I", data)[0]
        self.assertEqual(data, picture(size, n), f"장 {n} 이 섞였다")
        return n

    def test_looking_does_not_film(self):
        """카메라를 열어 무엇인지 보는 것으로는 폰의 카메라가 켜지지 않는다. Chrome 이 고르는 조건도 본다"""
        out = subprocess.run(["v4l2-ctl", "-d", DEVICE, "--all", "--list-formats-ext"], capture_output=True, text=True).stdout
        print(out)
        for want in ("Pocketop Camera", "Video Capture", "1280x720", "30.000 fps", "'YU12'", "Limited Range", "SMPTE 170M"):
            self.assertIn(want, out)
        self.assertNotIn("Video Output", out)
        self.assertEqual(self.app.said, ["sizes"])

    def test_film_and_stop(self):
        """그림이 한 바이트까지 같고, 그만두면 앱에 끄라고 하고, 다음 프로그램에 앞의 그림이 남지 않는다"""
        p = Program()
        first = self.same(WIDE, p.real())
        for _ in range(20):
            n = self.same(WIDE, p.frame())
            self.assertGreaterEqual(n, first)
            first = n
        self.assertEqual(self.app.said, ["sizes", "stream 1280 720 python3"])
        p.close()
        until(lambda: self.app.said[-1] == "off")
        time.sleep(1)
        self.app.frames = False
        p = Program()
        for _ in range(3):
            self.assertEqual(p.frame(), black(WIDE))
        p.close()
        until(lambda: self.app.said[2:] == ["off", "stream 1280 720 python3", "off"])

    def test_restarting_program(self):
        """Chrome 처럼 껐다 바로 켜면 폰의 카메라는 켜진 채다. 다른 프로그램이 이어 쓰면 앱에 새로 청해 이름이 맞는다"""
        p = Program()
        self.same(WIDE, p.real())
        for _ in range(3):
            p.stop()
            time.sleep(0.2)
            p.start()
            self.same(WIDE, p.real())
        self.assertEqual(self.app.said[1:], ["stream 1280 720 python3"])
        p.stop()
        with open("/proc/self/comm", "w") as f:
            f.write("another")
        try:
            p.start()
            until(lambda: self.app.said[2:] == ["off", "stream 1280 720 another"])
            self.same(WIDE, p.real())
        finally:
            with open("/proc/self/comm", "w") as f:
                f.write("python3")
        p.close()
        until(lambda: self.app.said[-1] == "off")

    def test_killed_program(self):
        """프로그램이 죽어도 꺼진다"""
        child = subprocess.Popen(["v4l2-ctl", "-d", DEVICE, "--stream-mmap", "--stream-to=/dev/null"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.addCleanup(child.kill)
        until(lambda: self.app.sent > 3)
        self.assertEqual(self.app.said[1:], ["stream 1280 720 v4l2-ctl"])
        child.kill()
        child.wait()
        until(lambda: self.app.said[-1] == "off")

    def test_turning_the_phone(self):
        """가로·세로는 쓰는 이가 없을 때 바로, 있으면 그만 쓴 뒤에 바뀐다"""
        self.app.turn(TALL)
        until(lambda: self.size() == TALL)
        p = Program()
        self.same(TALL, p.real())
        self.assertEqual(self.app.streams(), ["stream 720 1280 python3"])
        self.app.turn(WIDE)
        time.sleep(1)
        self.assertEqual(len(p.frame()), 720 * 1280 * 3 // 2)
        self.assertEqual(self.size(), TALL)
        p.close()
        until(lambda: self.size() == WIDE)

    @staticmethod
    def size():
        """지금 보이는 크기. 데몬이 크기를 바꾸는 사이면 None"""
        try:
            p = Program(start=False)
        except OSError:
            return None
        p.close()
        return p.size

    def test_app_restarts(self):
        """찍는 중에 앱이 죽으면 검은 장이 이어지고, 다시 뜨면 스스로 다시 찍는다"""
        p = Program()
        p.real()
        self.app.close()
        until(lambda: p.frame() == black(WIDE))
        start = time.monotonic()
        for _ in range(20):
            self.assertEqual(p.frame(), black(WIDE))
        self.assertLess(time.monotonic() - start, 10, "검은 장이 드물다")
        self.app = App()
        self.same(WIDE, p.real())
        self.assertEqual(self.app.said, ["sizes", "stream 1280 720 python3"])
        p.close()
        until(lambda: self.app.said[-1] == "off")

    def test_no_app(self):
        """앱이 없을 때 시작한 프로그램도 검은 장을 받고, 그만둔 것을 나중에 온 앱이 켜지 않는다"""
        self.app.close()
        p = Program()
        for _ in range(5):
            self.assertEqual(p.frame(), black(WIDE))
        p.close()
        time.sleep(2)
        self.app = App()
        until(lambda: self.app.said)
        time.sleep(1)
        self.assertEqual(self.app.said, ["sizes"])

    def test_silent_app(self):
        """앱이 살아 있는데 장을 못 보내도 프로그램이 한 장도 못 받는 채로 있지 않는다. 반만 온 장은 나머지가 온 뒤에 제대로 나온다"""
        p = Program()
        p.real()
        self.app.frames = False
        until(lambda: p.frame() == black(WIDE))
        half, s = picture(WIDE, 9999), self.app.conns[-1]
        s.sendall(struct.pack("<4sIII", b"DCAM", *WIDE, len(half)) + half[:500_000])
        for _ in range(3):
            self.assertEqual(p.frame(), black(WIDE))
        s.sendall(half[500_000:])
        self.assertEqual(self.same(WIDE, p.real()), 9999)
        p.close()
        until(lambda: self.app.said[-1] == "off")

    def test_daemon_restarts(self):
        """찍는 중에 데몬이 죽었다 다시 떠도 같은 프로그램이 이어 받는다"""
        p = Program()
        p.real()
        self.daemon.kill()
        self.daemon.wait()
        self.app.on.set()
        self.app.turn(TALL)    # 그사이 방향이 바뀌어도 쓰던 크기로 다시 찍는다
        self.spawn()
        until(lambda: len(self.app.streams()) == 2)
        self.assertEqual(self.app.streams()[-1], "stream 1280 720 python3")
        self.same(WIDE, p.real())
        p.close()
        until(lambda: self.app.said[-1] == "off")
        until(lambda: self.size() == TALL)

    def test_no_frame_is_lost(self):
        """30fps 의 장을 하나도 빠뜨리지 않고 차례로 준다. 프로그램이 가끔 세 장까지 밀려도 같다. 흉내 CPU 로도 30fps 가 나오게 작은 장으로 본다"""
        small, rnd = (320, 180), random.Random(2)
        self.app.turn(small)
        until(lambda: self.size() == small)
        p = Program()
        last = self.same(small, p.real())
        start, lost = time.monotonic(), 0
        for i in range(600):
            if i >= 300 and i % 10 == 0:
                time.sleep(rnd.uniform(0, 0.09))
            n = self.same(small, p.frame())
            self.assertGreater(n, last, "묵은 장이 뒤에 왔다")
            if n > last + 1:
                # 이 기계가 멎어 더 밀렸으면 버리는 것이 맞다. 밀린 수는 앱이 보낸 번호로 안다
                self.assertGreater(self.app.sent - last, SPARE, f"{last} 다음에 {n} 이 왔다")
                lost += n - last - 1
            last = n
        print(f"600장, 초당 {600 / (time.monotonic() - start):.1f}장, 시험 기계가 멎어 버린 것 {lost}")

    def test_slow_program(self):
        """우분투가 바빠 프로그램이 몇 장씩 밀려도 반쯤 바뀐 장이나 묵은 장을 받지 않는다"""
        rnd, dark = random.Random(1), black(WIDE)
        p = Program()
        last = self.same(WIDE, p.real())
        total, torn, lates = 0, [], []
        end = time.monotonic() + 30
        while time.monotonic() < end:
            time.sleep(rnd.uniform(0, 0.3))
            got = []
            while select.select([p.fd], [], [], 0)[0] and len(got) < 6:
                got.append(p.take(rnd.choice((0, 0, 0, 0.03))))
            for data, late in got:
                if data == dark:
                    continue
                total += 1
                lates.append(late)
                n = struct.unpack_from("<I", data)[0]
                if data != picture(WIDE, n):
                    torn.append(round(late * 1000))
                self.assertGreater(n, last, "묵은 장이 뒤에 왔다")
                last = n
        print(f"장 {total}, 섞임 {len(torn)}, 가장 늦게 읽은 것 {max(lates) * 1000:.0f}ms")
        self.assertGreater(max(lates), 3 / self.app.fps, "밀린 적이 없어 보지 못했다")
        self.assertEqual(torn, [], "섞인 장을 읽기까지 걸린 ms")

    def test_again_and_again(self):
        """빠르게 켜고 꺼도 앱에 가는 말의 짝이 맞고 끝은 꺼짐이다"""
        for i in range(24):
            p = Program()
            if i % 4 == 3:
                self.same(WIDE, p.real())
            p.close()
        time.sleep(3)
        said = self.app.said[1:]
        self.assertEqual(said[::2], ["stream 1280 720 python3"] * (len(said) // 2))
        self.assertEqual(said[1::2], ["off"] * (len(said) // 2))


if __name__ == "__main__":
    names = ["CameraTest.test_" + n for n in sys.argv[1:]]
    suite = unittest.defaultTestLoader.loadTestsFromNames(names, sys.modules["__main__"]) if names else unittest.defaultTestLoader.loadTestsFromTestCase(CameraTest)
    sys.exit(not unittest.TextTestRunner(stream=sys.stdout, verbosity=2).run(suite).wasSuccessful())
