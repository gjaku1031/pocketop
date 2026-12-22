#!/usr/bin/env python3
"""키보드와 마우스로 한 것처럼 KWin 에 넣는다 (org_kde_kwin_fake_input). KWin 은 KWIN_WAYLAND_NO_PERMISSION_CHECKS=1 로 떠 있어야 한다.
usage: press.py <키…>   evdev 번호를 차례로 누르고 거꾸로 뗀다. Alt+T 는 56 20, ⌘N 은 125 49
       press.py drag <x1> <y1> <x2> <y2>   왼쪽 단추로 끈다. 먼저 근처에서 머문다: 편집 모드의 손잡이는 가리켜야 나온다
       press.py hold <x> <y>   마우스를 그 자리에 두고 죽일 때까지 붙어 있는다. 이 프로그램이 끝나면 마우스도 빠져 커서가 숨는다"""
import os
import socket
import struct
import sys
import time

s = socket.socket(socket.AF_UNIX)
s.settimeout(5)
s.connect(os.path.join(os.environ["XDG_RUNTIME_DIR"], os.environ["WAYLAND_DISPLAY"]))


def send(obj, opcode, body=b""):
    s.sendall(struct.pack("=II", obj, (8 + len(body)) << 16 | opcode) + body)


def text(v):
    b = v.encode() + b"\0"
    return struct.pack("=I", len(b)) + b + b"\0" * (-len(b) % 4)


def events():
    """답을 sync(콜백 번호 last) 까지 읽는다"""
    global last, buf
    last += 1
    send(1, 0, struct.pack("=I", last))
    while True:
        while len(buf) < 8 or len(buf) < struct.unpack("=I", buf[4:8])[0] >> 16:
            got = s.recv(65536)
            if not got:
                sys.exit("KWin 이 연결을 끊음")
            buf += got
        obj, word = struct.unpack("=II", buf[:8])
        body, buf = buf[8:word >> 16], buf[word >> 16:]
        if obj == last:
            return
        yield obj, word & 0xffff, body


last, buf = 2, b""
send(1, 1, struct.pack("=I", 2))   # get_registry → 2
found = None
for obj, opcode, body in events():
    if obj == 2 and opcode == 0:
        name, n = struct.unpack("=II", body[:8])
        if body[8:8 + n - 1] == b"org_kde_kwin_fake_input":
            found = name, struct.unpack("=I", body[-4:])[0]
if not found or found[1] < 4:
    sys.exit("fake_input 이 없음: %s" % (found,))
last += 1
fake = last
send(2, 0, struct.pack("=I", found[0]) + text("org_kde_kwin_fake_input") + struct.pack("=II", 4, fake))
send(fake, 0, text("test") + text("test"))


def done():
    for _ in events():
        pass


if sys.argv[1] == "drag":
    x1, y1, x2, y2 = map(float, sys.argv[2:])
    steps = [(x1 - 60, y1 - 60, 1.5), (x1 - 20, y1 - 20, 1.5), (x1, y1, 0.5)]
    moves = [(x1 + (x2 - x1) * i / 20, y1 + (y2 - y1) * i / 20, 0.05) for i in range(1, 21)]
    for n, (x, y, rest) in enumerate(steps + moves):
        if n == len(steps):
            send(fake, 2, struct.pack("=II", 0x110, 1))
        send(fake, 9, struct.pack("=ii", int(x * 256), int(y * 256)))
        done()
        time.sleep(rest)
    send(fake, 2, struct.pack("=II", 0x110, 0))
    done()
    sys.exit()
if sys.argv[1] == "hold":
    x, y = map(float, sys.argv[2:])
    send(fake, 9, struct.pack("=ii", int(x * 256), int(y * 256)))
    done()
    while True:
        time.sleep(60)
keys = [int(k) for k in sys.argv[1:]]
for key, state in [(k, 1) for k in keys] + [(k, 0) for k in reversed(keys)]:
    send(fake, 10, struct.pack("=II", key, state))
    done()
    time.sleep(0.03)
