#!/usr/bin/env python3
"""guest/assets/linux/deck-clip-bridge.py 시험 (#87): 가짜 합성기 둘(바깥 wlr·안쪽 ext data-control)에 진짜 다리를 붙여
처음 맞추기(바깥이 이김), 양쪽 옮기기, 고리 막기(표지 MIME·해시), 1 MiB 상한, 글 아닌 선택, 합성기가 끝나면 다리도 끝나는지 본다.
가짜 합성기는 다리의 encode/decode 를 빌려 쓴다 (선 꼴이 맞는지는 폰 실기로 본다). usage: python3 tools/dev/clip-bridge-test.py
"""
import importlib.machinery
import importlib.util
import os
import select
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SRC = os.path.join(ROOT, "guest/assets/linux/deck-clip-bridge.py")
loader = importlib.machinery.SourceFileLoader("bridge", SRC)
B = importlib.util.module_from_spec(importlib.util.spec_from_loader("bridge", loader))
loader.exec_module(B)

# 가짜 합성기가 받는 요청의 꼴 (종류 → 번호 → 인자)
REQS = {
    "wl_display": {0: "n", 1: "n"},
    "wl_registry": {0: "usun"},
    "manager": {0: "n", 1: "no", 2: ""},
    "device": {0: "o", 1: "", 2: "o"},
    "source": {0: "s", 1: ""},
    "offer": {0: "sh", 1: ""},
    "wl_seat": {},
}


class Client:
    def __init__(self, sock):
        self.sock, self.buf, self.fds, self.objs, self.devices = sock, b"", [], {1: "wl_display"}, []

    def send(self, obj, op, fmt, *args, fds=()):
        msg = B.encode(obj, op, fmt, args)
        if fds:
            socket.send_fds(self.sock, [msg], list(fds))
        else:
            self.sock.sendall(msg)


class FakeComp:
    """data-control 만 아는 합성기. 선택 = (주인 Client 또는 None=시험이 낸 글, source id, MIME 목록, 글)."""

    def __init__(self, path, manager):
        self.manager, self.clients, self.lock = manager, [], threading.RLock()
        self.sel = None
        self.offer_ids, self.next_offer = {}, 0xFF000000
        self.srv = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.srv.bind(path)
        self.srv.listen()
        self.stop = False
        self.mimes = {}  # (client, source id) → MIME
        threading.Thread(target=self.loop, daemon=True).start()

    def loop(self):
        while not self.stop:
            socks = [self.srv] + [c.sock for c in self.clients]
            for s in select.select(socks, [], [], 0.1)[0]:
                with self.lock:
                    if s is self.srv:
                        self.clients.append(Client(self.srv.accept()[0]))
                        continue
                    c = next(c for c in self.clients if c.sock is s)
                    data, fds, _, _ = socket.recv_fds(s, 65536, 28)
                    if not data:
                        self.clients.remove(c)
                        continue
                    c.buf += data
                    c.fds += fds
                    while len(c.buf) >= 8:
                        obj, w = struct.unpack_from("<II", c.buf)
                        size, op = w >> 16, w & 0xFFFF
                        if len(c.buf) < size:
                            break
                        body, c.buf = c.buf[8:size], c.buf[size:]
                        kind = c.objs.get(obj)
                        self.request(c, obj, kind, op, B.decode(REQS[kind][op], body, c.fds))

    def request(self, c, obj, kind, op, a):
        if kind == "wl_display" and op == 1:
            c.objs[a[0]] = "wl_registry"
            c.send(a[0], 0, "usu", 1, "wl_seat", 7)
            c.send(a[0], 0, "usu", 2, self.manager, 1)
        elif kind == "wl_display":  # sync
            c.send(a[0], 0, "u", 0)
        elif kind == "wl_registry":
            c.objs[a[3]] = "wl_seat" if a[1] == "wl_seat" else "manager"
        elif kind == "manager" and op == 0:
            c.objs[a[0]] = "source"
            self.mimes[(c, a[0])] = []
        elif kind == "manager" and op == 1:
            c.objs[a[0]] = "device"
            c.devices.append(a[0])
            self.announce(c, a[0])
        elif kind == "source" and op == 0:
            self.mimes[(c, obj)].append(a[0])
        elif kind == "device" and op == 0:
            if self.sel and self.sel[0] and self.sel[1] != a[0]:
                self.sel[0].send(self.sel[1], 1, "")  # 앞 source 에 cancelled
            self.sel = (c, a[0], self.mimes[(c, a[0])], None) if a[0] else None
            self.broadcast()
        elif kind == "offer" and op == 0:
            self.serve(a[0], a[1])

    def announce(self, c, dev):
        if not self.sel:
            c.send(dev, 1, "o", 0)
            return
        oid = self.next_offer
        self.next_offer += 1
        c.objs[oid] = "offer"
        c.send(dev, 0, "n", oid)
        for m in self.sel[2]:
            c.send(oid, 0, "s", m)
        c.send(dev, 1, "o", oid)

    def broadcast(self):
        for c in self.clients:
            for d in c.devices:
                self.announce(c, d)

    def serve(self, mime, fd):
        owner, sid, _, data = self.sel
        if owner is None:
            threading.Thread(target=lambda: (os.write(fd, data) if data else None, os.close(fd)), daemon=True).start()
        else:
            owner.send(sid, 0, "sh", mime, fds=(fd,))
            os.close(fd)

    # 시험이 쓰는 것
    def set_text(self, data, mimes=("text/plain;charset=utf-8", "text/plain")):
        with self.lock:
            if self.sel and self.sel[0]:
                self.sel[0].send(self.sel[1], 1, "")
            self.sel = (None, 0, list(mimes), data)
            self.broadcast()

    def read(self):
        """지금 선택의 (글, MIME 목록). 주인이 다리면 다리에게 send 를 시켜 읽는다."""
        with self.lock:
            if not self.sel:
                return None, []
            owner, sid, mimes, data = self.sel
            if owner is None:
                return data, mimes
            r, w = os.pipe()
            owner.send(sid, 0, "sh", "text/plain;charset=utf-8", fds=(w,))
            os.close(w)
        out = b""
        while select.select([r], [], [], 3)[0]:
            chunk = os.read(r, 65536)
            if not chunk:
                break
            out += chunk
        os.close(r)
        return out, mimes

    def owner_is_bridge(self):
        with self.lock:
            return bool(self.sel and self.sel[0])

    def close(self):
        self.stop = True
        time.sleep(0.2)
        with self.lock:
            for c in self.clients:
                c.sock.close()
            self.srv.close()


fail = 0


def check(name, cond):
    global fail
    print(("ok   " if cond else "FAIL ") + name)
    if not cond:
        fail = 1


def until(f, secs=3):
    end = time.monotonic() + secs
    while time.monotonic() < end:
        if f():
            return True
        time.sleep(0.05)
    return False


def main():
    # 순수 부분: pick_text·Bridge
    check("pick_text: utf-8 먼저", B.pick_text(["text/plain", "text/plain;charset=utf-8"]) == "text/plain;charset=utf-8")
    check("pick_text: 다리 표지면 None", B.pick_text(["text/plain", B.MARK]) is None)
    check("pick_text: 글 없으면 None", B.pick_text(["image/png"]) is None)
    puts = []
    br = B.Bridge(lambda d, x, secret: puts.append((d, x, secret)))
    br.text("a", "b", b"x")
    br.text("b", "a", b"x")
    br.text("a", "b", b"")
    br.text("a", "b", b"y" * (B.MAX + 1))
    check("Bridge: 같은 글·빈 글·상한 넘음은 건너뜀", puts == [("b", b"x", False)])
    br.text("a", "b", b"x", True)
    check("Bridge: 같은 글이 비밀로 다시 오면 알린다", puts[-1] == ("b", b"x", True))

    tmp = tempfile.mkdtemp()
    outer = FakeComp(os.path.join(tmp, "wayland-0"), "zwlr_data_control_manager_v1")
    inner = FakeComp(os.path.join(tmp, "wayland-1"), "ext_data_control_manager_v1")
    outer.set_text("폰 글".encode())
    inner.set_text(b"old session text")
    env = dict(os.environ, XDG_RUNTIME_DIR=tmp)
    p = subprocess.Popen([sys.executable, SRC], env=env, stderr=subprocess.PIPE, text=True)
    try:
        check("처음: 바깥 글이 안으로 (안쪽 옛 글은 바깥으로 안 감)",
              until(inner.owner_is_bridge) and inner.read()[0] == "폰 글".encode() and outer.read()[0] == "폰 글".encode())
        check("다리가 낸 선택에 표지 MIME", B.MARK in inner.read()[1])
        check("안쪽 옮긴 뒤 바깥 주인은 그대로 (되돌아오지 않음)", not outer.owner_is_bridge())

        inner.set_text(b"from kde")
        check("안 → 바깥", until(lambda: outer.owner_is_bridge() and outer.read()[0] == b"from kde"))
        time.sleep(0.3)
        check("되돌아오는 고리 없음 (안쪽 주인은 시험 그대로)", not inner.owner_is_bridge())

        outer.set_text(b"phone 2\n")
        check("바깥 → 안 (끝 줄바꿈 그대로)", until(lambda: inner.owner_is_bridge() and inner.read()[0] == b"phone 2\n"))

        # Klipper 처럼 다른 클라이언트가 같은 글을 다시 내면 해시로 건너뛴다
        inner.set_text(b"phone 2\n")
        time.sleep(0.4)
        check("같은 글을 다른 이가 다시 내도 건너뜀", not outer.owner_is_bridge())

        # 비밀번호 관리자의 표시가 바깥 선택에도 붙는다 (#160)
        check("표시 없는 글에는 비밀 MIME 이 없음", B.SECRET not in inner.read()[1])
        inner.set_text(b"hunter2", mimes=("text/plain;charset=utf-8", "text/plain", B.SECRET))
        check("비밀 표시도 함께 옮김", until(lambda: outer.owner_is_bridge() and outer.read()[0] == b"hunter2") and B.SECRET in outer.read()[1])
        outer.set_text(b"phone 3")
        until(lambda: inner.owner_is_bridge() and inner.read()[0] == b"phone 3")

        inner.set_text(b"\x89PNG", mimes=("image/png",))
        time.sleep(0.3)
        check("글 아닌 선택은 안 옮김", not outer.owner_is_bridge())

        big = b"z" * (B.MAX + 1)
        inner.set_text(big)
        time.sleep(0.5)
        check("1 MiB 넘으면 안 옮김", not outer.owner_is_bridge())
        ok_size = b"q" * B.MAX
        inner.set_text(ok_size)
        check("딱 1 MiB 는 옮김", until(lambda: outer.owner_is_bridge() and outer.read()[0] == ok_size, 5))

        inner.close()
        try:
            p.wait(5)
            ended = True
        except subprocess.TimeoutExpired:
            ended = False
        check("안쪽 합성기가 끝나면 다리도 끝남", ended)
    finally:
        if p.poll() is None:
            p.kill()
        err = p.communicate()[1]
        outer.close()
    check("로그에 글 내용 없음", "폰 글" not in err and "from kde" not in err and "phone 2" not in err and "hunter2" not in err)
    if fail:
        print(err, file=sys.stderr)
    return fail


if __name__ == "__main__":
    sys.exit(main())
