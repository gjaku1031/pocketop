#!/usr/bin/env python3
"""key-count.py 의 시험. 폰 없이. usage: tools/debug/key-count-test.py"""
import importlib.util
import io
import pathlib
import unittest

spec = importlib.util.spec_from_file_location("kc", pathlib.Path(__file__).with_name("key-count.py"))
kc = importlib.util.module_from_spec(spec)
spec.loader.exec_module(kc)


def typed(keys, hangul=True):
    """영문 키 이름(대문자는 Shift)을 차례로 눌렀을 때 터미널로 나가는 글. 끝에 Enter 로 확정한다"""
    app = kc.App(hangul, "ctrl-space")
    for k in keys:
        app.down(kc.SCAN[k.lower()], k.isupper(), False)
    app.down(kc.ENTER, False, False)
    return "".join(app.out)


class Compose(unittest.TestCase):
    def test_두벌식(self):
        self.assertEqual(typed("gksrmf"), "한글\r")
        self.assertEqual(typed("rksk"), "가나\r", "받침이 다음 음절의 첫소리로 넘어간다")
        self.assertEqual(typed("ekfrdl"), "닭이\r", "겹받침")
        self.assertEqual(typed("ekfrk"), "달가\r", "겹받침이 갈라진다")
        self.assertEqual(typed("dhk"), "와\r", "겹모음")
        self.assertEqual(typed("Rk"), "까\r")
        self.assertEqual(typed("rr"), "ㄱㄱ\r")

    def test_음절을_치는_키가_그_음절을_만든다(self):
        for cho in range(19):
            for jung in range(21):
                for jong in (0, 1, 3, 9, 20, 27):
                    keys, want = kc.syllable_keys(cho, jung, jong)
                    got = typed("".join(k.upper() if shift else k for k, shift in keys))
                    self.assertEqual(got, want + "\r")

    def test_영문_상태와_글자가_아닌_키(self):
        self.assertEqual(typed("aB", hangul=False), "aB\r")
        app = kc.App(True, "ctrl-space")
        for scan, shift, ctrl in ((kc.SCAN["r"], False, False), (kc.SCAN["k"], False, False), (kc.SPACE, False, False),
                                  (kc.BACKSPACE, False, False), (kc.SCAN["a"], False, True), (3, False, False)):
            app.down(scan, shift, ctrl)
        self.assertEqual("".join(app.out), "가 \x7f\x012", "글자가 아닌 키와 Ctrl 조합은 조합 중 글자를 먼저 확정한다")

    def test_조합_중_백스페이스는_자모_하나(self):
        app = kc.App(True, "ctrl-space")
        for k in "gks":
            app.down(kc.SCAN[k], False, False)
        app.down(kc.BACKSPACE, False, False)
        app.down(kc.ENTER, False, False)
        self.assertEqual("".join(app.out), "하\r")

    def test_한영_바꾸기(self):
        app = kc.App(False, "ctrl-space")
        app.down(kc.SCAN["r"], False, False)
        app.down(kc.SPACE, False, True)
        app.down(kc.SCAN["r"], False, False)
        app.down(kc.SPACE, False, True)
        app.down(kc.SCAN["r"], False, False)
        self.assertEqual("".join(app.out), "rㄱr")
        lang = kc.App(False, "lang")
        lang.down(kc.SPACE, False, True)
        self.assertEqual(lang.hangul, False, "한/영 키만 쓰는 설정에서 Ctrl+Space 는 그대로 간다")
        lang.down(kc.HANGEUL, False, False)
        self.assertEqual(lang.hangul, True)


class Script(unittest.TestCase):
    def test_씨앗이_같으면_같은_순서(self):
        self.assertEqual(kc.make("mixed", 300, 7), kc.make("mixed", 300, 7))
        self.assertNotEqual(kc.make("mixed", 300, 7)[0], kc.make("mixed", 300, 8)[0])

    def check(self, mode, **more):
        events, want = kc.make(mode, 3000, 98, **more)
        down = {}
        ctrl_with = []
        last = 0
        for t, scan, value in events:
            self.assertGreaterEqual(t, last, "시각 차례")
            last = t
            self.assertNotEqual(scan, 1, "ESC 는 넣지 않는다")
            if value:
                self.assertNotIn(scan, down, "떼기 전에 같은 키를 또 누르지 않는다")
                if kc.CTRL in down and scan != kc.CTRL:
                    ctrl_with.append(scan)
                    self.assertNotIn(kc.SHIFT, down, "Ctrl+Shift 조합은 넣지 않는다")
                down[scan] = t
            else:
                self.assertLess(t - down.pop(scan), 400, "길게 누르지 않는다 (안드로이드·게스트의 반복이 없게)")
        self.assertEqual(down, {}, "누른 것은 모두 뗀다")
        self.assertNotIn(kc.SCAN["c"], ctrl_with, "Ctrl+C 는 넣지 않는다")
        self.assertTrue(want.endswith("\r"))
        return events, want, ctrl_with

    def test_영문(self):
        events, want, ctrl_with = self.check("latin")
        self.assertNotIn(kc.SPACE, ctrl_with, "영문만: 한/영을 바꾸지 않는다")
        self.assertTrue(all(ord(c) < 128 for c in want))
        # 누름 하나에 글자 하나
        self.assertEqual(len(want), sum(v for _, scan, v in events if scan not in (kc.CTRL, kc.SHIFT)))

    def test_한글(self):
        _, want, _ = self.check("hangul")
        self.assertGreater(sum(1 for c in want if "가" <= c <= "힣"), 500)
        self.assertFalse(any("a" <= c.lower() <= "z" for c in want), "한글 상태에서 영문 글자는 나가지 않는다")

    def test_섞어(self):
        _, want, ctrl_with = self.check("mixed")
        self.assertGreater(ctrl_with.count(kc.SPACE), 50, "Ctrl+Space 로 바꿔 가며")
        self.assertTrue(any("가" <= c <= "힣" for c in want) and any("a" <= c <= "z" for c in want))
        events, _, _ = self.check("mixed", how="lang")
        self.assertGreater(sum(v for _, scan, v in events if scan == kc.HANGEUL), 50)

    def test_겹쳐_누름과_Ctrl_먼저_뗌이_들어_있다(self):
        events, _ = kc.make("hangul", 3000, 98)
        down, overlaps, ctrl_first = set(), 0, 0
        for _, scan, value in events:
            if value:
                overlaps += bool(down - {kc.CTRL, kc.SHIFT}) and scan not in (kc.CTRL, kc.SHIFT)
                down.add(scan)
            else:
                down.discard(scan)
                ctrl_first += scan == kc.CTRL and bool(down - {kc.SHIFT})
        self.assertGreater(overlaps, 300)
        self.assertGreater(ctrl_first, 10)

    def test_plain_은_겹쳐_누르지_않는다(self):
        events, _ = kc.make("mixed", 500, 98, gap=(250, 350), hold=(40, 80), plain=True)
        down = set()
        for _, scan, value in events:
            if value:
                self.assertFalse(down - {kc.CTRL, kc.SHIFT}, "앞 키를 뗀 뒤에 누른다")
                down.add(scan)
            else:
                down.discard(scan)
                self.assertFalse(scan == kc.CTRL and down, "Ctrl 은 글자를 뗀 뒤에 뗀다")

    def test_뗌이_안_가던_두_순서(self):
        events, want = kc.make("stuck", 0, 98)
        self.assertEqual(want, " \x7f가나다라 \x7f\x01\x01\r")
        order = [(scan, v) for _, scan, v in events]
        r = kc.SCAN["r"]
        self.assertLess(order.index((kc.BACKSPACE, 1)), order.index((r, 1)))
        self.assertLess(order.index((r, 1)), order.index((kc.BACKSPACE, 0)), "백스페이스를 떼기 전에 자모")
        a = kc.SCAN["a"]
        self.assertLess(order.index((kc.CTRL, 0)), order.index((a, 0)), "Ctrl 을 먼저 뗀다")

    def test_uinput_명령(self):
        events, _ = kc.make("probe", 0, 98)
        lines = list(kc.uinput_lines(events))
        self.assertEqual(lines[0]["command"], "register")
        self.assertEqual(lines[0]["configuration"][0], {"type": 100, "data": [1]}, "키만 내는 장치")
        injects = [line["events"] for line in lines if line["command"] == "inject"]
        self.assertEqual(injects, [[1, scan, value, 0, 0, 0] for _, scan, value in events])
        delays = [line["duration"] for line in lines if line["command"] == "delay"]
        self.assertEqual(sum(delays[1:-1]), events[-1][0], "사이의 기다림을 더하면 마지막 사건의 시각")
        self.assertTrue(all(d > 0 for d in delays))


class Judge(unittest.TestCase):
    def report(self, want, got):
        out = io.StringIO()
        ok = kc.report(want, got, out)
        return ok, out.getvalue()

    def test_같으면_통과(self):
        ok, text = self.report("가나 다\r", "가나 다\r")
        self.assertTrue(ok)
        self.assertIn("key-count: expect 5 got 5 missing 0 extra 0 moved 0 통과", text)

    def test_빠짐(self):
        ok, text = self.report("abc def\r", "abc df\r")
        self.assertFalse(ok)
        self.assertIn("빠짐 1: 글자 1", text)
        self.assertIn("missing 1 extra 0 moved 0 다름", text)
        self.assertIn("[e]", text)

    def test_더_들어감(self):
        ok, text = self.report(" \x7f가나다라 \r", " " + "\x7f" * 40 + "가나다라 \r")
        self.assertFalse(ok)
        self.assertIn("더 들어감 39: 백스페이스 39", text)
        self.assertIn("missing 0 extra 39 moved 0", text)
        self.assertIn("(39자)", text)

    def test_차례가_바뀐_것은_빠짐과_더_들어감으로_세지_않는다(self):
        ok, text = self.report("한 글\r", " 한글\r")
        self.assertFalse(ok)
        self.assertIn("missing 0 extra 0 moved 1", text)
        self.assertIn("자리 바뀜 1", text)

    def test_종류(self):
        self.assertEqual([kc.kind(c) for c in "\x7f \r\x01a가"], ["백스페이스", "스페이스", "Enter", "Ctrl 조합", "글자", "글자"])
        self.assertEqual(kc.show(" \x7f\r\x01a"), "␣⌫⏎^Aa")


if __name__ == "__main__":
    unittest.main()
