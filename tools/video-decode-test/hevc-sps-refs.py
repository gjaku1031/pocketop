"""참조 목록을 SPS 의 표에 둔 HEVC 를 만든다 (F-189). 하드웨어 인코더가 흔히 이렇게 적는데, x265 는 보통 장마다 슬라이스에 바로 적는다.
x265 가 만든 영상의 머리만 고친다: 쓰인 목록을 모아 SPS 에 넣고, 슬라이스에는 그 번호를 적는다. 그림의 데이터는 그대로라 CPU 로 풀면 원래와 같다.
usage: python3 hevc-sps-refs.py <x265 의 annexb> <출력> [predicted]     predicted: 번호 대신, 표의 목록에서 미루어 적는 꼴(inter RPS)로"""
import re
import subprocess
import sys

src, dst, predicted = sys.argv[1], sys.argv[2], "predicted" in sys.argv[3:]


def ue(v):
    b = bin(v + 1)[2:]
    return "0" * (len(b) - 1) + b


def bits(data):
    """NAL 의 비트 (끼워 넣은 3 은 뺀다)"""
    return "".join(f"{b:08b}" for b in re.sub(rb"\x00\x00\x03", b"\x00\x00", data))


def raw(b):
    """비트를 NAL 로 (끼워 넣는 3 을 다시)"""
    out, zeros = bytearray(), 0
    for i in range(0, len(b), 8):
        v = int(b[i:i + 8], 2)
        if zeros >= 2 and v <= 3:
            out.append(3)
            zeros = 0
        out.append(v)
        zeros = 0 if v else zeros + 1
    return bytes(out)


def explicit(s, first):
    """st_ref_pic_set() 을 다 풀어 적은 꼴. s: ((거리, 지금 쓰는가), …)"""
    back, ahead = sorted((x for x in s if x[0] < 0), reverse=True), sorted(x for x in s if x[0] > 0)
    b = ("" if first else "0") + ue(len(back)) + ue(len(ahead))
    for side in back, ahead:
        at = 0
        for d, now in side:
            b += ue(abs(d) - at - 1) + str(now)
            at = abs(d)
    return b


def order(s):
    return [d for d, _ in sorted((x for x in s if x[0] < 0), reverse=True)] + [d for d, _ in sorted(x for x in s if x[0] > 0)]


def inter(s):
    """슬라이스에서 표의 목록에 한 값을 더해 적는 꼴. 그렇게 적을 수 없으면 None"""
    want = dict(s)
    for i, r in enumerate(table):
        for step in (-1, 1, -2, 2, -3, 3, -4, 4):
            made = [d + step for d in order(r)] + [step]
            if set(want) <= set(made):
                b = "1" + ue(len(table) - i - 1) + str(int(step < 0)) + ue(abs(step) - 1)
                return b + "".join("1" if want.get(d) else "01" if d in want else "00" for d in made)
    return None


# 자리는 ffmpeg 의 trace_headers 에서: "비트자리  이름  비트들 = 값", NAL 마다 자리가 0 부터
trace = subprocess.run(["ffmpeg", "-nostdin", "-v", "verbose", "-f", "hevc", "-i", src, "-c", "copy", "-bsf:v", "trace_headers", "-f", "null", "-"],
                       capture_output=True, text=True, check=True).stderr
heads = []
for at, name, value in re.findall(r"\] (\d+) +(\S+) +[01]+ = (-?\d+)", trace):
    if name == "forbidden_zero_bit":
        heads.append([])
    heads[-1].append((int(at), name, int(value)))
nals = re.split(rb"\x00\x00\x00?\x01", open(src, "rb").read())[1:]
# 처음의 머리(extradata)는 trace 에 한 번 더 나온다
heads = heads[len(heads) - len(nals):]
assert [h[1][2] for h in heads] == [n[0] >> 1 & 63 for n in nals], "trace 와 NAL 이 어긋난다"


def at(h, name):
    return next((i for i, x in enumerate(h) if x[1] == name), None)


sets = {}   # NAL 번호 → (비트의 처음, 끝, 목록)
for i, h in enumerate(heads):
    k = at(h, "short_term_ref_pic_set_sps_flag")
    if k is None:
        continue
    s, last, sign, k = [], 0, 0, k + 1
    begin = h[k][0]
    while not re.match(r"(num_negative|num_positive|delta_poc|used_by_curr|inter_ref)", h[k][1]) is None:
        name, v = h[k][1], h[k][2]
        if name.startswith("delta_poc_s"):
            side = 1 if "_s1_" in name else -1
            last = v + 1 + (last if side == sign else 0)
            sign = side
        elif name.startswith("used_by_curr"):
            s.append((sign * last, v))
        k += 1
    sets[i] = begin - 1, h[k][0], tuple(s)
used = sorted({s for _, _, s in sets.values()})
# 아무 장도 쓰지 않는 번호를 하나 둔다. 인코더의 표에는 그런 것이 있다
table = used + [((-9, 1),)]
if predicted:
    table = [((-1, 1),), *(s for s in used if len(s) > 1)]
width = (len(table) - 1).bit_length()

out, turned = b"", 0
for i, (h, n) in enumerate(zip(heads, nals)):
    kind, b = n[0] >> 1 & 63, None
    if kind == 33:
        b = bits(n)
        p = h[at(h, "num_short_term_ref_pic_sets")][0]
        assert b[p] == "1", "SPS 에 이미 표가 있다"
        b = b[:p] + ue(len(table)) + "".join(explicit(s, not j) for j, s in enumerate(table)) + b[p + 1:].rstrip("0")
    elif i in sets:
        begin, end, s = sets[i]
        whole = bits(n)
        body = h[-1][0] + 1   # 머리의 끝은 바이트를 채우는 1 하나와 0 들이다
        head = whole[:body].rstrip("0")[:-1]
        written = inter(s) if predicted else None
        turned += written is not None
        b = head[:begin] + ("0" + written if written else "1" + f"{table.index(s):b}".zfill(width) if s in table else "0" + "0" + explicit(s, True)) + head[end:] + "1"
        b += "0" * (-len(b) % 8) + whole[body:]
    if b:
        n = raw(b + "0" * (-len(b) % 8))
    out += b"\x00\x00\x00\x01" + n
open(dst, "wb").write(out)
print(f"표 {len(table)}개, 슬라이스 {len(sets)}개" + (f", 미루어 적은 것 {turned}개" if predicted else ""))
