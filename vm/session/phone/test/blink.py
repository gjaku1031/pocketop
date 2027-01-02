#!/usr/bin/python3
"""모니터를 가득 채운 창이 박자마다 바뀐다. desktop.py 가 게스트에 넣어 돌린다. 프로그램을 더 깔지 않으려고 Wayland 에 바로 말한다.

usage: blink.py <초>
"""
import mmap
import os
import socket
import struct
import sys
import time

REGISTRY, SYNCED, COMPOSITOR, SHM, SHELL, SURFACE, XDG, WINDOW = range(2, 10)
sock = socket.socket(socket.AF_UNIX)
buffer = b""


def text(value):
    data = value.encode() + b"\0"
    return struct.pack("<I", len(data)) + data + bytes(-len(data) % 4)


def send(obj, opcode, payload=b"", fds=()):
    socket.send_fds(sock, [struct.pack("<II", obj, (8 + len(payload)) << 16 | opcode) + payload], fds)


def events():
    """받은 사건: (객체, 번호, 내용)"""
    global buffer
    buffer += sock.recv(65536)
    while len(buffer) >= 8 and len(buffer) >= (size := struct.unpack_from("<I", buffer, 4)[0] >> 16):
        (obj, word), payload, buffer = struct.unpack_from("<II", buffer), buffer[8:size], buffer[size:]
        if obj == 1 and word & 0xffff == 0:
            sys.exit(f"blink: {payload[12:]}")
        yield obj, word & 0xffff, payload


def main():
    end = time.time() + float(sys.argv[1])
    sock.connect(os.path.join(os.environ["XDG_RUNTIME_DIR"], os.environ.get("WAYLAND_DISPLAY", "wayland-0")))
    send(1, 1, struct.pack("<I", REGISTRY))
    send(1, 0, struct.pack("<I", SYNCED))
    names, synced = {}, False
    while not synced:
        for obj, opcode, payload in events():
            if obj == REGISTRY and opcode == 0:
                names[payload[8:7 + struct.unpack_from("<I", payload, 4)[0]].decode()] = payload[:4]
            synced |= obj == SYNCED
    for interface, version, obj in (("wl_compositor", 4, COMPOSITOR), ("wl_shm", 1, SHM), ("xdg_wm_base", 1, SHELL)):
        send(REGISTRY, 0, names[interface] + text(interface) + struct.pack("<II", version, obj))
    send(COMPOSITOR, 0, struct.pack("<I", SURFACE))
    send(SHELL, 2, struct.pack("<II", XDG, SURFACE))
    send(XDG, 1, struct.pack("<I", WINDOW))
    send(WINDOW, 11, struct.pack("<I", 0))    # set_fullscreen
    send(SURFACE, 6)

    last, size, wanted, buffers, frames = WINDOW, None, None, [], 0
    while time.time() < end:
        for obj, opcode, payload in events():
            draw = obj == last and buffers    # 앞 장이 나갔다
            if obj == SHELL:
                send(SHELL, 3, payload)       # pong
            elif obj == WINDOW and opcode == 0:
                wanted = struct.unpack_from("<ii", payload)
            elif obj == XDG:
                send(XDG, 4, payload)         # ack_configure
                if wanted != size and all(wanted):
                    size, (width, height) = wanted, wanted
                    one = width * height * 4
                    fd = os.memfd_create("blink")
                    os.ftruncate(fd, one * 2)
                    mmap.mmap(fd, one * 2)[:] = b"\x40\x40\xc0\xff" * (one // 4) + b"\xc0\x80\x40\xff" * (one // 4)
                    pool, buffers, last = last + 1, [last + 2, last + 3], last + 3
                    send(SHM, 0, struct.pack("<Ii", pool, one * 2), [fd])
                    for i, b in enumerate(buffers):
                        send(pool, 0, struct.pack("<IiiiiI", b, i * one, width, height, width * 4, 1))
                    draw = True
            if draw:
                last, frames = last + 1, frames + 1
                send(SURFACE, 1, struct.pack("<Iii", buffers[frames % 2], 0, 0))
                send(SURFACE, 9, struct.pack("<iiii", 0, 0, *size))    # 창 전체가 바뀌었다
                send(SURFACE, 3, struct.pack("<I", last))
                send(SURFACE, 6)
    print("blink: %dx%d, %d" % (*size, frames))


if __name__ == "__main__":
    main()
