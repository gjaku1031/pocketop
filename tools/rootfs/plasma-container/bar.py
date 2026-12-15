"""bar.py <스크린샷.png>: 위 막대 오른쪽 절반에서 알림 종 글리프와 그 뒤 Pocketop 칩 바탕의 x 를 잰다 (plasma-container-test, #486).
종 = 밝은 화소(셋의 합 > 450: 종은 Palette.TEXT, 막대 바탕·흐린 칩 글자는 어둡다), 칩 = 종 오른쪽에서 막대 가운데 줄(y 17)이 바탕색과 처음 달라지는 x.
찾으면 열쇠=값 줄을 내고 0, 아니면 1. ImageMagick convert 로 화소를 읽는다 (컨테이너에 PIL 이 없다)."""
import re
import subprocess
import sys

txt = subprocess.run(["convert", sys.argv[1], "-crop", "640x34+640+0", "+repage", "txt:-"],
                     capture_output=True, text=True, check=True).stdout
px = {}
for line in txt.splitlines():
    m = re.match(r"(\d+),(\d+): \(([\d.]+),([\d.]+),([\d.]+)", line)
    if m:
        px[(int(m[1]) + 640, int(m[2]))] = tuple(round(float(v)) for v in m.groups()[2:])
bright = [x for (x, y), c in px.items() if sum(c) > 450]
if not bright:
    sys.exit(1)
left, right = min(bright), max(bright)
ys = [y for (x, y), c in px.items() if sum(c) > 450]
bg = px[(right + 1, 17)]
pill = next((x for x in range(right + 1, 1280) if px.get((x, 17)) != bg), None)
if pill is None:
    sys.exit(1)
print("bell_x=%d-%d" % (left, right))
print("bell_w=%d" % (right - left + 1))
print("bell_h=%d" % (max(ys) - min(ys) + 1))
print("chip_x=%d" % pill)
print("gap=%d" % (pill - right - 1))
