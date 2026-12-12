#!/usr/bin/env python3
"""데스크탑으로 친 키가 빠지거나 더 들어가는지 잴 때의 몸 (#98). 폰 없이 돈다. 폰에서 재는 쪽은 key-count.sh.

usage: key-count.py gen <latin|hangul|mixed|stuck|probe|toggle> <몇 번> --events <파일> --expect <파일>
                    [--seed N] [--gap 40-130] [--hold 40-140] [--toggle ctrl-space|lang] [--chords <글자들>] [--plain]
       key-count.py judge <기대 파일> <기록 파일>

gen    사람이 치는 순서를 만든다: 앞 키를 떼기 전에 다음 키를 누르고, Ctrl 조합 열에 셋은 Ctrl 을 먼저 뗀다.
       --events  `adb shell uinput -` 에 그대로 넣는 명령 (가상 USB 키보드를 만들고 누름·뗌을 시각대로)
       --expect  터미널이 받아야 할 글 (raw 로 받은 바이트 그대로: 백스페이스 0x7f, Enter \\r, Ctrl+글자는 제어 문자)
       latin 은 영문 상태에서, hangul 은 한글 상태에서 시작해야 한다. mixed 는 영문에서 시작해 한/영을 바꿔 가며 친다.
       stuck 은 뗌이 게스트에 안 가던 두 순서만 친다 (한글 상태에서): 백스페이스를 떼기 전에 자모, Ctrl+글자에서 Ctrl 먼저 뗌.
       --chords 는 Ctrl 과 같이 누를 글자다 (기본 adefgklnoprtuwxy. 브라우저에서는 페이지가 막을 수 있는 것만 준다).
       --plain 은 겹쳐 누름과 Ctrl 먼저 뗌을 뺀다 (--gap 을 --hold 보다 크게 준다): 재는 길 자체가 맞는지 볼 때.
       probe 는 r 과 스페이스만 친다 (기록에 r 이 오면 영문, ㄱ 이 오면 한글 상태), toggle 은 한/영 바꾸기만 한다.
       같은 --seed 면 같은 순서다. 길게 누르기는 없다: 게스트가 스스로 되풀이하는 수는 기대 글에 적을 수 없다.
       ESC, Ctrl+C, ⌘·Alt 조합, Ctrl+Shift 조합은 넣지 않는다 (모니터의 다른 창·KDE·터미널의 단축키).
judge  기대와 기록을 견줘 빠진 글자, 더 들어간 글자, 자리가 바뀐 글자를 센다. 모두 0 이면 종료 0, 아니면 1.

기대 글은 앱의 규칙을 옮긴 것이다 (HangulInput·HangulComposer): 한/영 바꾸기, 두벌식 조합, 조합 중 백스페이스는 자모 하나,
글자가 아닌 키와 Ctrl 조합은 조합 중 글자를 먼저 확정한다.
"""
import argparse
import difflib
import json
import random
import sys

LETTERS = "qwertyuiopasdfghjklzxcvbnm"
LETTER_SCANS = [16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 30, 31, 32, 33, 34, 35, 36, 37, 38, 44, 45, 46, 47, 48, 49, 50]
SCAN = dict(zip(LETTERS, LETTER_SCANS))
BACKSPACE, ENTER, CTRL, SHIFT, SPACE, HANGEUL = 14, 28, 29, 42, 57, 122
# 글자·스페이스·백스페이스가 아닌 키: 숫자 1~0, Enter, 쉼표, 마침표
OTHERS = {2: "1", 3: "2", 4: "3", 5: "4", 6: "5", 7: "6", 8: "7", 9: "8", 10: "9", 11: "0", ENTER: "\r", 51: ",", 52: "."}
# Ctrl 과 같이 누를 글자: c(Ctrl+C)와 b(앱이 다음 글자를 영문으로 흘리는 접두키)는 뺀다
CHORD_LETTERS = "adefgklnoprtuwxy"

# 두벌식 (HangulComposer 와 같은 표)
CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
JUNG = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ"
JONG = "\0ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ"
VOWEL_PAIRS = {"ㅗㅏ": "ㅘ", "ㅗㅐ": "ㅙ", "ㅗㅣ": "ㅚ", "ㅜㅓ": "ㅝ", "ㅜㅔ": "ㅞ", "ㅜㅣ": "ㅟ", "ㅡㅣ": "ㅢ"}
JONG_PAIRS = {"ㄱㅅ": "ㄳ", "ㄴㅈ": "ㄵ", "ㄴㅎ": "ㄶ", "ㄹㄱ": "ㄺ", "ㄹㅁ": "ㄻ", "ㄹㅂ": "ㄼ", "ㄹㅅ": "ㄽ", "ㄹㅌ": "ㄾ", "ㄹㅍ": "ㄿ",
              "ㄹㅎ": "ㅀ", "ㅂㅅ": "ㅄ"}
LOWER = "ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔㅁㄴㅇㄹㅎㅗㅓㅏㅣㅋㅌㅊㅍㅠㅜㅡ"
UPPER = "ㅃㅉㄸㄲㅆㅛㅕㅑㅒㅖㅁㄴㅇㄹㅎㅗㅓㅏㅣㅋㅌㅊㅍㅠㅜㅡ"


def jamo_keys(jamo):
    """자모 하나(겹모음·겹받침 포함)를 치는 키: [(영문 키, shift)]"""
    for pairs in (VOWEL_PAIRS, JONG_PAIRS):
        for two, one in pairs.items():
            if one == jamo:
                return jamo_keys(two[0]) + jamo_keys(two[1])
    if jamo in LOWER:
        return [(LETTERS[LOWER.index(jamo)], False)]
    return [(LETTERS[UPPER.index(jamo)], True)]


def syllable_keys(cho, jung, jong):
    """음절(초성·중성·종성의 번호)을 치는 키와 그 글자"""
    keys = jamo_keys(CHO[cho]) + jamo_keys(JUNG[jung]) + (jamo_keys(JONG[jong]) if jong else [])
    return keys, chr(0xAC00 + (cho * 21 + jung) * 28 + jong)


class Composer:
    """HangulComposer 를 옮긴 것: input 은 확정된 글을 돌려준다"""

    def __init__(self):
        self.cho = self.jung = self.jong = ""
        self.keys = []

    def composing(self):
        if self.cho and self.jung:
            return chr(0xAC00 + (CHO.index(self.cho) * 21 + JUNG.index(self.jung)) * 28 + (JONG.index(self.jong) if self.jong else 0))
        return self.cho or self.jung

    def commit(self):
        s = self.composing()
        self.cho = self.jung = self.jong = ""
        self.keys = []
        return s

    def input(self, j):
        out = ""
        if j in JUNG:
            if not self.cho and not self.jung:
                self.jung = j
                self.keys.append(j)
            elif self.jong:
                two = next((k for k, v in JONG_PAIRS.items() if v == self.jong), None)
                if two:
                    self.jong, moved = two[0], two[1]
                else:
                    moved, self.jong = self.jong, ""
                out += self.commit()
                self.cho, self.jung = moved, j
                self.keys += [moved, j]
            elif self.jung:
                v = VOWEL_PAIRS.get(self.jung + j)
                if v:
                    self.jung = v
                    self.keys.append(j)
                else:
                    out += self.commit()
                    self.jung = j
                    self.keys.append(j)
            else:
                self.jung = j
                self.keys.append(j)
        elif not self.jung:
            if self.cho:
                out += self.commit()
            self.cho = j
            self.keys.append(j)
        elif not self.cho:
            out += self.commit()
            self.cho = j
            self.keys.append(j)
        elif not self.jong:
            if JONG.find(j) > 0:
                self.jong = j
                self.keys.append(j)
            else:
                out += self.commit()
                self.cho = j
                self.keys.append(j)
        else:
            f = JONG_PAIRS.get(self.jong + j)
            if f:
                self.jong = f
                self.keys.append(j)
            else:
                out += self.commit()
                self.cho = j
                self.keys.append(j)
        return out

    def backspace(self):
        keys = self.keys[:-1]
        self.commit()
        for k in keys:
            self.input(k)


class App:
    """앱이 키 누름 하나에 터미널로 내보내는 글 (HangulInput.Composition.key 를 옮긴 것. 뗌은 글을 내지 않는다)"""

    def __init__(self, hangul, toggle):
        self.hangul = hangul
        self.toggle = toggle
        self.c = Composer()
        self.out = []

    def down(self, scan, shift, ctrl):
        if scan == HANGEUL or (self.toggle == "ctrl-space" and scan == SPACE and ctrl):
            self.out.append(self.c.commit())
            self.hangul = not self.hangul
            return
        letter = LETTERS[LETTER_SCANS.index(scan)] if scan in LETTER_SCANS else None
        if letter and not ctrl and self.hangul:
            self.out.append(self.c.input((UPPER if shift else LOWER)[LETTERS.index(letter)]))
            return
        if scan == BACKSPACE and not ctrl and self.hangul and self.c.composing():
            self.c.backspace()
            return
        self.out.append(self.c.commit())
        if letter:
            self.out.append(chr(ord(letter) & 0x1F) if ctrl else letter.upper() if shift else letter)
        elif scan == SPACE:
            self.out.append("\0" if ctrl else " ")
        elif scan == BACKSPACE:
            self.out.append("\x7f")
        else:
            self.out.append(OTHERS[scan])


class Typist:
    """누름·뗌을 시각과 함께 쌓는다"""

    def __init__(self, r, gap, hold, plain):
        self.r, self.gap, self.hold, self.plain = r, gap, hold, plain
        self.t = 0
        self.raw = []      # (시각 ms, 넣은 차례, 스캔코드, 1 누름·0 뗌)
        self.up_at = {}    # 키마다 마지막 뗌 시각: 같은 키를 떼기 전에 또 누를 수는 없다
        self.strokes = 0

    def _add(self, scan, down, up):
        self.raw.append((down, len(self.raw), scan, 1))
        self.raw.append((up, len(self.raw), scan, 0))
        self.up_at[scan] = up

    def tap(self, scan, shift=False, gap=None):
        hold = self.r.randint(*self.hold)
        t = max(self.t, self.up_at.get(scan, 0) + 5)
        if shift:
            t = max(t, self.up_at.get(SHIFT, 0) + 5)
            self._add(SHIFT, t, t + 30 + hold + 20)
            t += 30
        self._add(scan, t, t + hold)
        self.t = t + (gap if gap is not None else self.r.randint(*self.gap))
        if shift:
            self.t = max(self.t, t + hold + 25)   # 다음 키는 Shift 를 뗀 뒤에: 눌린 채면 그 키도 Shift 조합이 된다
        self.strokes += 1

    def chord(self, mod, scan, mod_first=None):
        r = self.r
        t = max(self.t, self.up_at.get(mod, 0) + 5, self.up_at.get(scan, 0) + 5, self.up_at.get(SHIFT, 0) + 5)
        key_down = t + r.randint(30, 90)
        key_up = key_down + r.randint(40, 130)
        if mod_first is None:
            mod_first = not self.plain and r.random() < 0.3
        mod_up = key_down + r.randint(15, key_up - key_down - 1) if mod_first else key_up + r.randint(10, 70)
        self._add(mod, t, mod_up)
        self._add(scan, key_down, key_up)
        # 다음 키는 수식키를 뗀 뒤에: 눌린 채면 그 키와의 조합이 된다
        self.t = max(key_down + r.randint(*self.gap), mod_up + 5)
        self.strokes += 1

    def rest(self, ms):
        self.t = max(self.t, max(self.up_at.values(), default=0)) + ms

    def events(self):
        return [(t, scan, value) for t, _, scan, value in sorted(self.raw)]


def toggle(ty, how):
    if how == "lang":
        ty.tap(HANGEUL)
    else:
        ty.chord(CTRL, SPACE, mod_first=False)


def make(mode, strokes, seed, gap=(40, 130), hold=(40, 140), how="ctrl-space", plain=False, chords=CHORD_LETTERS):
    """→ (누름·뗌 [(시각 ms, 스캔코드, 1|0)], 기대 글)"""
    r = random.Random(seed)
    ty = Typist(r, gap, hold, plain)
    ty.t = 0
    if mode == "stuck":
        stuck(ty)
    elif mode == "probe":
        ty.tap(SCAN["r"], gap=200)
        ty.tap(SPACE, gap=200)
    elif mode == "toggle":
        toggle(ty, how)
    else:
        hangul = mode == "hangul"
        queue = []          # 치던 음절의 남은 키
        until_toggle = r.randint(15, 40)
        while ty.strokes < strokes:
            if queue:
                key, shift = queue.pop(0)
                ty.tap(SCAN[key], shift)
                continue
            if mode == "mixed":
                until_toggle -= 1
                if until_toggle <= 0:
                    toggle(ty, how)
                    hangul = not hangul
                    until_toggle = r.randint(15, 40)
                    continue
            kind = r.randrange(100)
            if kind < 5:
                ty.chord(CTRL, SCAN[r.choice(chords)])
            elif kind < 17:
                ty.tap(SPACE)
            elif kind < 24:
                ty.tap(BACKSPACE)
            elif kind < 30:
                ty.tap(r.choice(list(OTHERS)))
            elif hangul:
                queue, _ = syllable_keys(r.randrange(19), r.randrange(21), r.randrange(28) if r.random() < 0.45 else 0)
            else:
                ty.tap(SCAN[r.choice(LETTERS)], r.randrange(12) == 0)
            if r.randrange(100) < 2:
                ty.rest(r.randint(700, 1500))   # 치다 쉰다: 게스트에 눌린 채 남은 키가 있으면 이 사이에 혼자 되풀이한다
        for key, shift in queue:
            ty.tap(SCAN[key], shift)
    if mode not in ("probe", "toggle"):
        ty.rest(300)
        ty.tap(ENTER, gap=0)   # 조합 중이던 글자를 확정한다
    events = ty.events()
    return events, expect(events, mode in ("hangul", "stuck"), how)


def stuck(ty):
    """한글 상태에서, 뗌이 게스트에 가지 않던 두 순서 (#98). 사이에 쉬어 게스트가 혼자 되풀이할 틈을 준다"""
    r, k = ty._add, SCAN
    # 백스페이스(조합 중이 아니라 게스트로 간다)를 떼기 전에 자모를 누른다
    ty.tap(SPACE, gap=150)
    t = ty.t
    r(BACKSPACE, t, t + 90)
    r(k["r"], t + 60, t + 130)          # ㄱ: 조합이 시작된다. 그 뒤에 온 백스페이스 뗌을 조합기가 먹었다
    ty.t = t + 200
    for key in "kskekfk":               # 가나다라: 이 음절들이 조합되는 사이에 게스트는 백스페이스를 눌린 것으로 안다
        ty.tap(k[key], gap=110)
    ty.rest(2500)
    ty.tap(SPACE, gap=150)
    ty.tap(BACKSPACE, gap=300)          # 게스트에 눌린 채였다면 이 뗌에서 풀린다
    # Ctrl+글자에서 Ctrl 을 먼저 뗀다: 글자의 뗌이 자모의 뗌으로 보여 조합기가 먹었다
    ty.chord(CTRL, k["a"], mod_first=True)
    ty.rest(2500)
    ty.chord(CTRL, k["a"], mod_first=False)   # 눌린 채였다면 이 누름은 버려지고 뗌에서 풀린다


def expect(events, hangul, how):
    app = App(hangul, how)
    held = set()
    for _, scan, value in events:
        if scan in (CTRL, SHIFT):
            (held.add if value else held.discard)(scan)
        elif value and not (scan == HANGEUL and how != "lang"):
            app.down(scan, SHIFT in held, CTRL in held)
    return "".join(app.out)


def uinput_lines(events):
    """`adb shell uinput -` 의 명령: 가상 USB 키보드를 만들고, 누름·뗌 사이를 delay 로 띄운다"""
    yield {"id": 1, "command": "register", "name": "Pocketop test keyboard", "vid": 0x18D1, "pid": 0x4E23, "bus": "usb",
           "configuration": [{"type": 100, "data": [1]}, {"type": 101, "data": list(range(1, 128))}]}
    yield {"id": 1, "command": "delay", "duration": 2000}   # 안드로이드가 새 키보드를 알아볼 때까지
    now = 0
    for t, scan, value in events:
        if t > now:
            yield {"id": 1, "command": "delay", "duration": t - now}
            now = t
        yield {"id": 1, "command": "inject", "events": [1, scan, value, 0, 0, 0]}
    yield {"id": 1, "command": "delay", "duration": 3000}   # 눌린 채 남은 키가 있으면 게스트가 되풀이할 틈


def show(text):
    """제어 문자를 보이게"""
    names = {"\x7f": "⌫", "\r": "⏎", " ": "␣", "\0": "^@", "�": "?"}
    return "".join(names.get(c, "^" + chr(ord(c) + 64) if ord(c) < 32 else c) for c in text)


def kind(c):
    if c == "\x7f":
        return "백스페이스"
    if c == " ":
        return "스페이스"
    if c == "\r":
        return "Enter"
    if ord(c) < 32:
        return "Ctrl 조합"
    return "글자"


def judge(want, got):
    """→ (빠짐 [(기대 자리, 글자)], 더 들어감 [(기록 자리, 글자)], 자리 바뀜 [(기대 자리, 글자)])"""
    missing, extra = [], []
    for op, i1, i2, j1, j2 in difflib.SequenceMatcher(None, want, got, autojunk=False).get_opcodes():
        if op == "equal":
            continue
        missing += [(i, want[i], j1) for i in range(i1, i2)]
        extra += [(j, got[j]) for j in range(j1, j2)]
    # 같은 글자가 가까운 자리(기록에서 4자 안)에서 빠지고 들어갔으면 차례가 바뀐 것이다
    moved = []
    for m in list(missing):
        near = next((e for e in extra if e[1] == m[1] and abs(e[0] - m[2]) <= 4), None)
        if near:
            missing.remove(m)
            extra.remove(near)
            moved.append((m[0], m[1]))
    return [(i, c) for i, c, _ in missing], extra, moved


def tally(items):
    count = {}
    for _, c in items:
        count[kind(c)] = count.get(kind(c), 0) + 1
    return ", ".join(f"{k} {n}" for k, n in sorted(count.items(), key=lambda kv: -kv[1]))


def report(want, got, out=sys.stdout):
    missing, extra, moved = judge(want, got)
    print(f"기대 {len(want)}자, 기록 {len(got)}자", file=out)
    for name, items, text in (("빠짐", missing, want), ("더 들어감", extra, got), ("자리 바뀜", moved, want)):
        if not items:
            continue
        print(f"{name} {len(items)}: {tally(items)}", file=out)
        # 이어진 자리는 한 줄로, 앞의 다섯 곳만
        runs = []
        for i, c in items:
            if runs and i == runs[-1][0] + len(runs[-1][1]):
                runs[-1][1] += c
            else:
                runs.append([i, c])
        for i, run in runs[:5]:
            print(f"  {i}번째: {show(text[max(0, i - 6):i])}[{show(run[:40])}{'…' if len(run) > 40 else ''}]"
                  f"{show(text[i + len(run):i + len(run) + 6])}  ({len(run)}자)", file=out)
        if len(runs) > 5:
            print(f"  … 그 밖에 {len(runs) - 5}곳", file=out)
    ok = not (missing or extra or moved)
    print(f"key-count: expect {len(want)} got {len(got)} missing {len(missing)} extra {len(extra)} moved {len(moved)} "
          f"{'통과' if ok else '다름'}", file=out)
    return ok


def span(text):
    lo, hi = text.split("-")
    return int(lo), int(hi)


def main():
    p = argparse.ArgumentParser(usage=__doc__)
    sub = p.add_subparsers(dest="cmd", required=True)
    g = sub.add_parser("gen")
    g.add_argument("mode", choices=["latin", "hangul", "mixed", "stuck", "probe", "toggle"])
    g.add_argument("strokes", type=int)
    g.add_argument("--events", required=True)
    g.add_argument("--expect", required=True)
    g.add_argument("--seed", type=int, default=98)
    g.add_argument("--gap", type=span, default=(40, 130))
    g.add_argument("--hold", type=span, default=(40, 140))
    g.add_argument("--toggle", choices=["ctrl-space", "lang"], default="ctrl-space")
    g.add_argument("--chords", default=CHORD_LETTERS)
    g.add_argument("--plain", action="store_true")
    j = sub.add_parser("judge")
    j.add_argument("expect")
    j.add_argument("record")
    a = p.parse_args()
    if a.cmd == "gen":
        if not a.chords or any(c not in LETTERS or c in "bc" for c in a.chords):
            p.error("--chords 는 영문 소문자만, b 와 c 는 뺀다")
        events, want = make(a.mode, a.strokes, a.seed, a.gap, a.hold, a.toggle, a.plain, a.chords)
        with open(a.events, "w", encoding="utf-8") as f:
            for line in uinput_lines(events):
                f.write(json.dumps(line) + "\n")
        with open(a.expect, "w", encoding="utf-8", newline="") as f:
            f.write(want)
        downs = sum(v for _, _, v in events)
        print(f"key-count: downs {downs} expect {len(want)} seconds {events[-1][0] / 1000 + 5:.0f}")
        return 0
    with open(a.expect, encoding="utf-8", newline="") as f:
        want = f.read()
    with open(a.record, "rb") as f:
        got = f.read().decode("utf-8", errors="replace")
    return 0 if report(want, got) else 1


if __name__ == "__main__":
    sys.exit(main())
