#!/usr/bin/env python3
"""sound-judge.py 의 시험. 폰 없이, 지어낸 녹음으로. usage: tools/debug/sound-judge-test.py"""
import array
import importlib.util
import math
import pathlib
import random
import re
import struct
import unittest

spec = importlib.util.spec_from_file_location("judge", pathlib.Path(__file__).with_name("sound-judge.py"))
j = importlib.util.module_from_spec(spec)
spec.loader.exec_module(j)
R = j.RATE


def tone(seconds, gaps=()):
    return j.tone(seconds, gaps, R)


def noise(n, level, seed=1):
    r = random.Random(seed)
    return [r.gauss(0, level) for _ in range(n)]


def mix(*parts):
    return [sum(p) for p in zip(*parts)]


def room(x, gain=0.05, seed=2, noise_level=20):
    """스피커 → 방 → 마이크: 작아지고, 높이마다 다르게 들리고, 울림이 남고(0.1초에 -20dB), 방 소음이 섞인다"""
    r = random.Random(seed)
    taps = [(0, 1.0)] + [(r.randrange(33, 1600), 0) for _ in range(14)]
    taps = [(d, g or r.choice((-1, 1)) * 0.5 * 10 ** (-d / 1600)) for d, g in taps]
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
        t = tone(14)
        for start in (0, 4115, 5 * R + 259):
            self.check(t[start:start + 6 * R], j.OK, "끊긴 곳 없음")

    def test_quiet_but_clean(self):
        self.check([v * 0.02 for v in tone(4)], j.OK)

    def test_nothing_played(self):
        self.check([0] * (4 * R), j.BAD, "소리가 없음")
        self.check(noise(4 * R, 1), j.BAD, "소리가 없음")

    def test_noise_is_not_sound(self):
        self.check(noise(4 * R, 3000), j.BAD, "시험음이 아님")

    def test_other_sound(self):
        hum = [8000 * math.sin(i * 2 * math.pi * 1150 / R) for i in range(4 * R)]
        self.check(hum, j.BAD, "시험음이 아님")

    def test_gap_200ms_paused(self):
        line = faults(self.check(tone(6, [(2.345, 0.2)]), j.BAD, "멈췄다 이어서 남", n=1))[0]
        at, ms = re.match(r"([0-9.]+)초: 무음 (\d+)ms", line).groups()
        self.assertAlmostEqual(float(at), 2.345, delta=0.01)
        self.assertAlmostEqual(int(ms), 200, delta=6)

    def test_gap_200ms_lost(self):
        self.check(cut(tone(6), 3.07, 0.2), j.BAD, "3.07초: 무음 ", "그사이 소리 200ms 가 빠짐", n=1)

    def test_short_gap(self):
        self.check(cut(tone(4), 1.5, 0.01), j.BAD, "1.50초: 무음 ", n=1)

    def test_many_gaps(self):
        x = tone(6, [(1, 0.05), (2, 0.1), (4, 0.3)])
        self.check(x, j.BAD, n=3)

    def test_skip_without_silence(self):
        t = tone(8)
        self.check([*t[:3 * R], *t[3 * R + R // 4:]], j.BAD, "무음 없이 소리 250ms 건너뜀", n=1)
        self.check([*t[:3 * R], *t[3 * R - R // 4:]], j.BAD, "무음 없이 소리 250ms 되돌아감", n=1)

    def test_stopped_midway(self):
        self.check([*tone(3), *[0] * (3 * R)], j.BAD, "3.00초: 무음 3000ms", n=1)
        self.check([*tone(1), *[0] * (7 * R)], j.BAD)

    def test_covered_by_noise(self):
        t = list(tone(5))
        t[2 * R:2 * R + R // 5] = noise(R // 5, 6000)
        self.check(t, j.BAD, "뭉개지거나", n=1)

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
            self.check(room(tone(6), seed=seed), j.OK)

    def test_gap(self):
        for x in (tone(6, [(2.5, 0.2)]), cut(tone(6), 2.5, 0.2)):
            lines = faults(self.check(room(x), j.BAD, "사라짐"))
            self.assertEqual(len(lines), 1, lines)
            at, ms = re.match(r"([0-9.]+)초: 소리가 약 (\d+)ms", lines[0]).groups()
            self.assertAlmostEqual(float(at), 2.5, delta=0.12)
            self.assertAlmostEqual(int(ms), 200, delta=90)

    def test_not_heard_is_not_a_fault(self):
        self.check(noise(5 * R, 60), j.UNSURE, "들리지 않음")
        self.check(room(tone(5), gain=0.0005, noise_level=60), j.UNSURE)
        self.check([0] * (3 * R), j.UNSURE, "모두 0")

    def test_burst_in_the_room_is_not_a_gap(self):
        x = room(tone(6))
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


class Record(unittest.TestCase):
    def test_record(self):
        t = tone(3).tobytes()
        self.assertEqual(j.record(b"snd1" + struct.pack(">I", 12) + t, "app", 3)[0], j.OK)
        for data, why in ((b"", "녹음하지 못함"), (b"SecurityException: no", "SecurityException"),
                          (b"snd1\0\0\0\0" + t[:R], "중간에 끝남"), (b"snd1" + struct.pack(">I", 120) + t, "120ms 를 놓침")):
            code, lines = j.record(data, "app", 3)
            self.assertEqual(code, j.UNSURE)
            self.assertIn(why, "\n".join(lines))


if __name__ == "__main__":
    unittest.main()
