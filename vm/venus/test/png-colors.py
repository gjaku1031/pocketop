#!/usr/bin/python3
"""컴포지터가 찍은 화면(PNG)에 window.c 의 네 색이 제 넓이만큼 있는지 본다.

usage: png-colors.py <파일> <색 하나의 화소 수>
"""
import struct
import sys
import zlib

COLORS = {(255, 0, 0): "빨강", (0, 255, 0): "초록", (0, 0, 255): "파랑", (255, 255, 255): "하양"}


def rows(data):
    """화소의 바이트 수와 줄들. 8비트 RGB(A) 만 안다"""
    at, body, head = 8, b"", None
    while at < len(data):
        size, kind = struct.unpack(">I4s", data[at:at + 8])
        part = data[at + 8:at + 8 + size]
        head = struct.unpack(">IIBBBBB", part) if kind == b"IHDR" else head
        body += part if kind == b"IDAT" else b""
        at += size + 12
    width, height, depth, color, _, _, interlaced = head
    if depth != 8 or color not in (2, 6) or interlaced:
        raise ValueError(f"모르는 PNG: {head}")
    step, raw = {2: 3, 6: 4}[color], zlib.decompress(body)
    stride, before, out = width * step, bytearray(width * step), []
    for y in range(height):
        kind, line = raw[y * (stride + 1)], bytearray(raw[y * (stride + 1) + 1:(y + 1) * (stride + 1)])
        for i in range(stride):
            a, b, c = line[i - step] if i >= step else 0, before[i], before[i - step] if i >= step else 0
            if kind == 4:
                near = a + b - c
                a = min((abs(near - a), 0, a), (abs(near - b), 1, b), (abs(near - c), 2, c))[2]
            line[i] = (line[i] + (0, a, b, (a + b) // 2, a)[kind]) & 255
        out.append(line)
        before = line
    return step, out


def main(path, want):
    with open(path, "rb") as f:
        step, lines = rows(f.read())
    count = dict.fromkeys(COLORS, 0)
    for line in lines:
        for i in range(0, len(line), step):
            pixel = tuple(line[i:i + 3])
            if pixel in count:
                count[pixel] += 1
    print(", ".join(f"{COLORS[c]} {n}" for c, n in count.items()) + f" (저마다 {want})")
    # 컴포지터의 막대가 창의 위쪽을 조금 가린다
    return 0 if all(want * 0.8 <= n for c, n in count.items()) else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1], int(sys.argv[2])))
