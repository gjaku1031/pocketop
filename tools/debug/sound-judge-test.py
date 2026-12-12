#!/usr/bin/env python3
"""sound-judge.py 의 시험. 폰 없이, 지어낸 녹음으로. usage: tools/debug/sound-judge-test.py"""
import array
import importlib.util
import math
import pathlib
import random
import re
import socket
import struct
import threading
import unittest

spec = importlib.util.spec_from_file_location("judge", pathlib.Path(__file__).with_name("sound-judge.py"))
j = importlib.util.module_from_spec(spec)
spec.loader.exec_module(j)
R = j.RATE


def noise(n, level, seed=1):
    r = random.Random(seed)
    return [r.gauss(0, level) for _ in range(n)]


def mix(*parts):
    return [sum(p) for p in zip(*parts)]


def room(x, gain=0.05, seed=2, noise_level=20):
    """스피커 → 방 → 마이크: 작아지고, 높이마다 다르게 들리고, 울림이 남고(0.1초에 -20dB), 방 소음이 섞인다"""
    r = random.Random(seed)
    taps = [(0, 1.0)] + [(r.randrange(100, 4800), 0) for _ in range(14)]
    taps = [(d, g or r.choice((-1, 1)) * 0.5 * 10 ** (-d / 4800)) for d, g in taps]
    out = noise(len(x), noise_level, seed)
    for d, g in taps:
        g *= gain
        for i in range(d, len(x)):
            out[i] += g * x[i - d]
    return out


def cut(x, at, length):
    """그사이 소리가 빠짐 (시험음은 계속 흐른다)"""
    a, b = round(at * R), round((at + length) * R)
    return [*x[:a], *[0] * (b - a), *x[b:]]


def faults(lines):
    return [line for line in lines if re.match(r"[0-9.]+초: ", line)]


class App(unittest.TestCase):
    def test_order(self):
        pairs = list(zip(j.ORDER, j.ORDER[1:] + j.ORDER[:1]))
        self.assertEqual(len(pairs), 56)
        self.assertEqual(len(set(pairs)), 56)
        self.assertTrue(all(a != b for a, b in pairs))
        self.assertTrue(all(j.ORDER[i] not in (j.ORDER * 2)[i + 1:i + 5] for i in range(56)))

    def check(self, x, code, *words, n=None):
        got, lines = j.judge_app(x)
        self.assertEqual(got, code, lines)
        for w in words:
            self.assertIn(w, "\n".join(lines))
        if n is not None:
            self.assertEqual(len(faults(lines)), n, lines)
        return lines

    def test_clean_from_any_start(self):
        t = j.tone(14)
        for start in (0, 12345, 5 * R + 777):
            self.check(t[start:start + 6 * R], j.OK, "끊긴 곳 없음")

    def test_quiet_but_clean(self):
        self.check([v * 0.02 for v in j.tone(4)], j.OK)

    def test_nothing_played(self):
        self.check([0] * (4 * R), j.BAD, "소리가 없음")
        self.check(noise(4 * R, 1), j.BAD, "소리가 없음")

    def test_noise_is_not_sound(self):
        self.check(noise(4 * R, 3000), j.BAD, "시험음이 아님")

    def test_other_sound(self):
        hum = [8000 * math.sin(i * 2 * math.pi * 1150 / R) for i in range(4 * R)]
        self.check(hum, j.BAD, "시험음이 아님")

    def test_gap_200ms_paused(self):
        line = faults(self.check(j.tone(6, [(2.345, 0.2)]), j.BAD, "멈췄다 이어서 남", n=1))[0]
        at, ms = re.match(r"([0-9.]+)초: 무음 (\d+)ms", line).groups()
        self.assertAlmostEqual(float(at), 2.345, delta=0.01)
        self.assertAlmostEqual(int(ms), 200, delta=6)

    def test_gap_200ms_lost(self):
        self.check(cut(j.tone(6), 3.07, 0.2), j.BAD, "3.07초: 무음 ", "그사이 소리 200ms 가 빠짐", n=1)

    def test_short_gap(self):
        self.check(cut(j.tone(4), 1.5, 0.01), j.BAD, "1.50초: 무음 ", n=1)

    def test_many_gaps(self):
        x = j.tone(6, [(1, 0.05), (2, 0.1), (4, 0.3)])
        self.check(x, j.BAD, n=3)

    def test_skip_without_silence(self):
        t = j.tone(8)
        self.check([*t[:3 * R], *t[3 * R + R // 4:]], j.BAD, "무음 없이 소리 250ms 건너뜀", n=1)
        self.check([*t[:3 * R], *t[3 * R - R // 4:]], j.BAD, "무음 없이 소리 250ms 되돌아감", n=1)

    def test_stopped_midway(self):
        self.check([*j.tone(3), *[0] * (3 * R)], j.BAD, "3.00초: 무음 3000ms", n=1)
        self.check([*j.tone(1), *[0] * (7 * R)], j.BAD)

    def test_covered_by_noise(self):
        t = list(j.tone(5))
        t[2 * R:2 * R + R // 5] = noise(R // 5, 6000)
        self.check(t, j.BAD, "뭉개지거나", n=1)

    def test_one_side(self):
        t = j.tone(3)
        code, lines = j.judge_app([v / 2 for v in t], (t, [0] * len(t)))
        self.assertEqual(code, j.BAD)
        self.assertIn("오른쪽 소리가 없음", "\n".join(lines))

    def test_any(self):
        self.assertEqual(j.judge_any(noise(3 * R, 900))[0], j.OK)
        self.assertEqual(j.judge_any([0] * (3 * R))[0], j.BAD)
        self.assertEqual(j.judge_any([*noise(R // 5, 900), *[0] * (3 * R)])[0], j.BAD)


class Mic(unittest.TestCase):
    def check(self, x, code, *words):
        got, lines = j.judge_mic(x)
        self.assertEqual(got, code, lines)
        for w in words:
            self.assertIn(w, "\n".join(lines))
        return lines

    def test_clean(self):
        for seed in (2, 3, 4, 5, 6):
            self.check(room(j.tone(6), seed=seed), j.OK)

    def test_gap(self):
        for x in (j.tone(6, [(2.5, 0.2)]), cut(j.tone(6), 2.5, 0.2)):
            lines = faults(self.check(room(x), j.BAD, "사라짐"))
            self.assertEqual(len(lines), 1, lines)
            at, ms = re.match(r"([0-9.]+)초: 소리가 약 (\d+)ms", lines[0]).groups()
            self.assertAlmostEqual(float(at), 2.5, delta=0.12)
            self.assertAlmostEqual(int(ms), 200, delta=90)

    def test_not_heard_is_not_a_fault(self):
        self.check(noise(5 * R, 60), j.UNSURE, "들리지 않음")
        self.check(room(j.tone(5), gain=0.0005, noise_level=60), j.UNSURE)
        self.check([0] * (3 * R), j.UNSURE, "모두 0")

    def test_burst_in_the_room_is_not_a_gap(self):
        x = room(j.tone(6))
        x[3 * R:3 * R + R // 5] = mix(x[3 * R:3 * R + R // 5], noise(R // 5, 1500))
        self.check(x, j.OK)


class Volume(unittest.TestCase):
    DUMP = """Stream volumes (device: index)
- STREAM_RING:
   Muted: true
   streamVolume:0
- STREAM_MUSIC:
   Muted: {muted}
   Muted Internally: false
   Min: 0
   Max: 15
   streamVolume:{level}
   Current: 2 (speaker): 7, 400 (hdmi): 15
   Devices: hdmi(400)
- STREAM_ALARM:
   Muted: true
"""

    def test_volume(self):
        for muted, level, code in (("false", 7, j.OK), ("true", 7, j.BAD), ("false", 0, j.BAD), ("false", "?", j.UNSURE)):
            self.assertEqual(j.volume(self.DUMP.format(muted=muted, level=level))[0], code)
        self.assertEqual(j.volume("")[0], j.UNSURE)


class Receive(unittest.TestCase):
    def serve(self, head, x=(), hole=0):
        """가짜 scrcpy 서버: 첫 연결은 바로 끊고(아직 안 뜬 것처럼) 둘째에 보낸다. hole: 1초 뒤 시각이 그만큼 건너뛴다(ms)"""
        s = socket.create_server(("127.0.0.1", 0))
        self.addCleanup(s.close)

        def run():
            s.accept()[0].close()
            c, _ = s.accept()
            with c:
                try:
                    c.sendall(head)
                    for i in range(0, len(x), 960):
                        body = array.array("h", [v for v in x[i:i + 960] for _ in (0, 1)]).tobytes()
                        c.sendall(struct.pack(">QI", 1 << 61 | (5_000_000 + i * 1000 // 48 + (hole * 1000 if i > R else 0)), len(body)) + body)
                except OSError:
                    pass
        threading.Thread(target=run, daemon=True).start()
        return s.getsockname()[1]

    def test_record(self):
        t = j.tone(4)
        self.assertEqual(j.record(self.serve(b"\0\0raw", t), 3, "app")[0], j.OK)
        self.assertEqual(j.record(self.serve(b"\0\0\0\0\0"), 3, "app"), (j.UNSURE, ["안드로이드가 녹음을 막음"]))
        self.assertIn("중간에 끝남", j.record(self.serve(b"\0\0raw", t[:R]), 3, "app")[1][0])
        self.assertIn("녹음 쪽이 120ms 를 놓침", j.record(self.serve(b"\0\0raw", t, 120), 3, "app")[1][0])


if __name__ == "__main__":
    unittest.main()
