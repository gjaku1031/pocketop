#!/usr/bin/env python3
"""Wayland 소켓의 컴포지터가 답하는지: wl_display.sync 를 보내 2초 안에 답이 오면 0. gui/WaylandProbe.java 와 같은 바이트다.
usage: wl-answers.py <소켓>"""
import socket
import struct
import sys

s = socket.socket(socket.AF_UNIX)
s.settimeout(2)
try:
    s.connect(sys.argv[1])
    s.sendall(struct.pack("=III", 1, 12 << 16, 2))   # wl_display(1).sync(opcode 0, 12바이트) → 새 콜백 2
    ok = len(s.recv(8)) == 8
except OSError:
    ok = False
sys.exit(0 if ok else 1)
