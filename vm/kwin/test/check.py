#!/usr/bin/python3
"""blurtest 가 남긴 그림(ppm)을 본다. usage: check.py one|two|swap|measure|command|crash <폴더> <BLURTEST 줄이 든 파일>"""
import re
import sys

what, folder, log = sys.argv[1:]
lines = dict(line.split()[1:3] for line in open(log) if line.startswith("BLURTEST") and len(line.split()) == 3)
bad = 0


def check(ok, text):
    global bad
    bad += not ok
    print(("  됨    " if ok else "  실패  ") + text)


class Picture:
    def __init__(self, name):
        with open(f"{folder}/{name}.ppm", "rb") as f:
            magic, w, h, _ = f.readline(), *f.readline().split(), f.readline()
            self.w, self.h, self.data = int(w), int(h), f.read()
        assert magic == b"P6\n" and len(self.data) == self.w * self.h * 3

    def at(self, x, y):
        return self.data[(y * self.w + x) * 3]

    def marks(self, ground):
        """바탕과 다른 점들"""
        return {(x, y) for y in range(self.h) for x in range(self.w) if self.at(x, y) != ground}


def box(points):
    xs, ys = [p[0] for p in points], [p[1] for p in points]
    return (min(xs), min(ys), max(xs), max(ys)) if points else None


def near(points, x, y, r=34):
    """커서의 그림이 들 만한 자리"""
    return {p for p in points if x - 16 <= p[0] <= x + r and y - 16 <= p[1] <= y + r}


def lightness(r, g, b):
    """CIE L*: 사람이 보는 밝기, 0~100"""
    y = sum(k * (v / 255 / 12.92 if v <= 10 else ((v / 255 + 0.055) / 1.055) ** 2.4) for k, v in zip((0.2126, 0.7152, 0.0722), (r, g, b)))
    return 116 * y ** (1 / 3) - 16 if y > 0.008856 else 903.3 * y


def contrast(picture, ground, top):
    """60 에서 300 까지 간 번짐의 가운데 절반이 바탕과 얼마나 다른가. 커서의 몸통 높이에서 평균.
    L* 차이 4 는 사용자가 거의 안 보인다고 한 것이고, 7 을 보이는 것으로 친다"""
    flat = lightness(*bytes.fromhex(ground))
    rows = []
    for y in range(top, top + 18):
        line = picture.data[(y * picture.w + 120) * 3:(y * picture.w + 240) * 3]
        rows.append(abs(sum(lightness(*line[i:i + 3]) - flat for i in range(0, len(line), 3)) / (len(line) // 3)))
    return sum(rows) / len(rows)


def fits(fast, stop, end, middle, top, scale, when):
    """번짐의 높이가 커서와 같은가. 커서에서 가장 넓은 줄이 번짐에서도 가장 짙다: 그림이 뒤집히거나 밀리거나 크기가 다르면 어긋난다"""
    rows = range(int(top * scale) - 10, min(stop.h, int((top + 50) * scale)))
    wide = [sum(255 - stop.at(x, y) for x in range(int((end - 10) * scale), min(stop.w, int((end + 50) * scale)))) for y in rows]
    deep = [255 - fast.at(int(middle * scale), y) for y in rows]
    a, b = wide.index(max(wide)), deep.index(max(deep))
    check(max(deep) > 10 and abs(a - b) <= scale and all(d <= 3 for w, d in zip(wide, deep) if w == 0), f"{when}번짐의 높이가 커서와 같다 ({a}, {b})")
    return sum(w > 0 for w in wide)


def swap():
    """도는 동안 모니터의 배율과 커서의 크기가 바뀐다"""
    tall = {}
    for name, scale, size, when in (("first", 1, 24, "처음: "), ("scaled", 1.75, 24, "배율 1.75 로: "), ("back", 1, 24, "배율 1 로 돌아와: "),
                                    ("large", 1, 48, "커서를 48 로: "), ("large-scaled", 1.75, 48, "커서 48, 배율 1.75 로: ")):
        fast, stop = Picture(name), Picture(name + "-stop")
        tall[name] = fits(fast, stop, 210, 120, 60, scale, when)
        still = stop.marks(255)
        check(still == near(still, 210 * scale, 60 * scale, 34 * scale * size / 24), f"{when}멈추면 커서만 남는다")
        check(box(fast.marks(255))[0] < 80 * scale, f"{when}꼬리가 지난 장의 자리까지 닿는다")
    check(tall["back"] == tall["first"] and tall["scaled"] > 1.5 * tall["first"] and tall["large"] > 1.6 * tall["first"] and tall["large-scaled"] > 1.5 * tall["large"], f"커서의 크기가 정말 바뀌었다 {tall}")


def one():
    white, black = 255, 0
    fast, stop = Picture("w-fast"), Picture("w-stop")
    trail, still = fast.marks(white), stop.marks(white)
    check(still == near(still, 300, 60), "멈춘 다음 장에는 커서만 남는다")
    check("none" == lines["w-idle"], "멈춰 있으면 장이 나오지 않는다")
    check("none" == lines["w-still"], "천천히 움직이다 멈춰도 더 나오지 않는다")
    check(box(trail)[2] <= box(still)[2], "커서보다 앞에는 아무것도 없다")
    check(box(trail)[0] < 80, "꼬리가 지난 장의 자리까지 닿는다")
    darks = [255 - min(fast.at(x, y) for y in range(56, 84)) for x in (100, 140, 180, 220, 255)]
    check(darks == sorted(darks) and darks[0] > 4 and darks[-1] < 160, f"꼬리는 커서에서 멀수록 옅고 커서보다 옅다 {darks}")
    steps = [abs(fast.at(x, 66) - fast.at(x + 1, 66)) for x in range(90, 255)]
    check(max(steps) <= 4, f"꼬리에 마디가 없다 (옆 점과의 차이 {max(steps)})")
    solid = [p for p in still if stop.at(*p) < 60]
    check(len(solid) > 30 and all(fast.at(*p) < 60 for p in solid), "움직이는 커서의 몸통이 또렷하다")
    bent = Picture("w-bent").marks(white)
    check(any(y < 110 and x > 295 for x, y in bent) and not any(x < 280 and y < 160 for x, y in bent), "꺾은 길을 따라가고 질러가지 않는다")
    slow = Picture("w-slow").marks(white)
    check(slow == near(slow, 186, 180) and len(slow) == len(still), "천천히 움직이면 번지지 않는다")
    check(len(Picture("w-short").marks(white)) > len(still), "20 을 넘게 움직이면 번진다")
    warp = Picture("w-warp").marks(white)
    check(warp == near(warp, 60, 60), "옮겨진 커서는 번지지 않는다")
    dark, rest = Picture("b-fast"), Picture("b-stop").marks(black)
    check(rest == near(rest, 300, 220), "검은 바탕에도 남지 않는다")
    lights = [max(dark.at(x, y) for y in range(216, 244)) for x in (100, 180, 255)]
    check(lights == sorted(lights) and lights[-1] > 20, f"검은 바탕에서는 밝게 번진다 {lights}")
    fits(fast, stop, 300, 200, 60, 1, "")
    for ground in ("000000", "1e1e1e", "282c34", "808080", "d0d0d0", "ffffff"):
        seen = contrast(Picture("g-" + ground if ground != "000000" else "b-fast"), ground, 220 if ground == "000000" else 60)
        check(seen >= 7, f"바탕 #{ground} 에서 번짐이 보인다 (L* 차이 {seen:.1f})")
    # 커서 바로 뒤에는 커서의 모양이 남는다: 번짐만 있으면 옆 점과의 차이가 작다
    shape = [max(abs(fast.at(x, y) - fast.at(x + 1, y)) for y in range(62, 76)) for x in range(262, 298)]
    check(sum(s > 12 for s in shape) >= 3, f"커서 뒤에 커서의 모양이 옅게 남는다 (가장 큰 차이 {max(shape)})")
    text, hand = Picture("w-text").marks(white), Picture("w-hand").marks(white)
    check(box(text)[2] > 300 and box(hand)[0] < 180, "글자 입력과 손 모양도 번진다")
    shapes = [len(Picture(n).marks(white)) for n in ("w-stop", "w-text-stop", "w-hand-stop")]
    check(len(set(shapes)) == 3, f"모양이 셋 다 다르다 {shapes}")
    edge = Picture("w-edge-stop").marks(white)
    check(edge == near(edge, 479, 60), "화면 가장자리에서 멈춰도 남지 않는다")
    move = Picture("w-move").marks(white)
    check(box(move)[2] - box(move)[0] < 40, "창을 끄는 동안은 번지지 않는다")


def two():
    """화면 둘, 배율 2: 왼쪽은 0~240, 오른쪽은 240~480"""
    fast = Picture("fast").marks(255)
    check(box(fast)[0] < 230 and box(fast)[1] > 100 and box(fast)[3] < 190, "배율 2 에서 자리와 크기가 맞는다")
    left, right = Picture("cross"), Picture("cross-Virtual-1")
    a = min(left.at(470, y) for y in range(120, 160))
    b = min(right.at(10, y) for y in range(120, 160))
    check(a < 250 and b < 250 and abs(a - b) < 12, f"화면을 넘어가는 번짐이 이어진다 ({a}, {b})")
    check(not {p for p in Picture("stop").marks(255)}, "떠난 화면에 아무것도 남지 않는다")
    still = Picture("stop-Virtual-1").marks(255)
    check(still == near(still, 160, 120, 60), "넘어간 화면에는 커서만 남는다")
    check("none" == lines["stop"] and "none" == lines["idle"], "두 화면 모두 쉰다")


def measure():
    line = next(line for line in open(log) if line.startswith("MEASURED"))
    got = {k: int(v) for k, v in (word.split("=") for word in line.split()[1:])}
    print("  " + line.strip())
    check(min(got["on_frames"], got["off_frames"]) > 50, "블러를 켠 장과 끈 장을 번갈아 쟀다")
    check(got["on_cpu50"] > 0 and got["off_cpu50"] > 0, "그리는 데 쓴 CPU 의 시간이 있다")
    check(not got["gpu"] or got["on_gpu50"] > 0, "GPU 의 시간이 있다")
    check(got["on_shown"] > 50 and got["on_late"] <= got["on_shown"], "화면에 나온 간격을 셌다")


def command():
    """게스트의 pocketop-cursor-blur 가 한 말"""
    said = {}
    for line in open(log):
        if line.startswith("SAID "):
            name, _, text = line[5:].strip().partition(" ")
            said[name] = text
    print("  " + repr(said))
    for name, want in {"fresh": "off", "on": "on", "now": "on", "still": "on", "off": "off", "after": "off", "restored": "off",
                       "newer": "outdated 4:6.6.8-0ubuntu0.1", "newer-on": "outdated 4:6.6.8-0ubuntu0.1", "closed": "closed", "unanswered": "later", "crashed": "on", "again": "on",
                       "restarted": "on", "restarted-twice": "on", "stopped": "stopped", "still-stopped": "stopped", "stopped-off": "off", "left-off": "off"}.items():
        check(said.get(name) == want, f"{name}: {want}")
    for name in ("measured", "once"):
        check(re.match(r"measured gpu=\d on_frames=[1-9]\d+ .* off_frames=[1-9]\d+ ", said.get(name, "")), f"{name}: 잰 값이 있다")
    check("KWin 이 죽었다" not in open(log).read(), "KWin 이 살아 있다")


def crash():
    """효과가 KWin 을 죽이면 두 번째에 그만둔다"""
    said, died = {}, {}
    for line in open(log):
        word, _, rest = line.strip().partition(" ")
        name, _, text = rest.partition(" ")
        if word in ("SAID", "DIED"):
            (said if word == "SAID" else died)[name] = text
    print("  " + repr((said, died)))
    for name, want in {"on": "on", "stopped": "stopped", "stopped-on": "stopped", "stopped-measure": "stopped", "off": "off", "after": "off", "now": "refused", "now-stopped": "stopped"}.items():
        check(said.get(name) == want, f"{name}: {want}")
    check(died == {"later": "2", "still": "2", "now": "4"}, f"실린 뒤 죽든 싣다 죽든 두 번에 그친다 {died}")


{"one": one, "two": two, "swap": swap, "measure": measure, "command": command, "crash": crash}[what]()
sys.exit(bad != 0)
