"""클립보드 시험(test.py)이 쓰는 가짜 합성기: data-control 만 안다. 없는 객체로 온 요청을 진짜처럼 끊고,
KWin 처럼 cancelled 를 두 번 보낼 수 있다 (F-170). 선 꼴이 맞는지는 진짜 KWin 으로만 알 수 있다."""
import os
import select
import socket
import struct
import threading
import time


def encode(obj, op, fmt, args):
    """요청 한 개의 바이트 (fd 인자는 따로 보내므로 fmt 에서 h 는 건너뛴다)."""
    body = b""
    for t, a in zip(fmt, args):
        if t in "uon":
            body += struct.pack("<I", a or 0)
        elif t == "s":
            if a is None:
                body += struct.pack("<I", 0)
            else:
                b = a.encode() + b"\0"
                body += struct.pack("<I", len(b)) + b + b"\0" * (-len(b) % 4)
        elif t != "h":
            raise ValueError(t)
    return struct.pack("<II", obj, (8 + len(body)) << 16 | op) + body


def decode(fmt, body, fds):
    """이벤트 몸통 → 인자 목록. h 는 fds 앞에서 하나씩 꺼낸다."""
    out, i = [], 0
    for t in fmt:
        if t in "uon":
            out.append(struct.unpack_from("<I", body, i)[0])
            i += 4
        elif t == "s":
            n = struct.unpack_from("<I", body, i)[0]
            i += 4
            out.append(body[i:i + n - 1].decode(errors="replace") if n else None)
            i += n + (-n % 4)
        elif t == "h":
            out.append(fds.pop(0) if fds else -1)
    return out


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
        msg = encode(obj, op, fmt, args)
        if fds:
            socket.send_fds(self.sock, [msg], list(fds))
        else:
            self.sock.sendall(msg)


class FakeComp:
    """data-control 만 아는 합성기. 선택 = (주인 Client 또는 None=시험이 낸 글, source id, MIME 목록, 글)."""

    def __init__(self, path, manager, cancels=1):
        self.cancels = cancels  # 물러난 source 에 보내는 cancelled 의 수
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
                    try:
                        data, fds, _, _ = socket.recv_fds(s, 65536, 28)
                    except OSError:
                        data = b""
                    if not data:
                        self.drop(c)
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
                        if kind is None:
                            c.send(1, 0, "uus", obj, 0, f"invalid object {obj}")
                            self.drop(c)
                            break
                        self.request(c, obj, kind, op, decode(REQS[kind][op], body, c.fds))

    def drop(self, c):
        self.clients.remove(c)
        c.sock.close()
        if self.sel and self.sel[0] is c:  # 주인이 사라지면 선택도 빈다
            self.sel = None
            self.broadcast()

    def cancel(self):
        """물러나는 선택의 주인에게"""
        if self.sel and self.sel[0]:
            for _ in range(self.cancels):
                self.sel[0].send(self.sel[1], 1, "")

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
            self.cancel()
            self.sel = (c, a[0], self.mimes[(c, a[0])], None) if a[0] else None
            self.broadcast()
        elif kind == "offer" and op == 0:
            self.serve(a[0], a[1])
        elif kind in ("source", "offer") and op == 1:  # destroy
            del c.objs[obj]
            if kind == "source":
                c.send(1, 1, "u", obj)  # delete_id (클라이언트가 만든 번호에만)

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
        if not self.sel:  # 그새 비었다
            os.close(fd)
            return
        owner, sid, _, data = self.sel
        if owner is None:
            threading.Thread(target=lambda: (os.write(fd, data) if data else None, os.close(fd)), daemon=True).start()
        else:
            owner.send(sid, 0, "sh", mime, fds=(fd,))
            os.close(fd)

    # 시험이 쓰는 것
    def set_text(self, data, mimes=("text/plain;charset=utf-8", "text/plain")):
        with self.lock:
            self.cancel()
            self.sel = (None, 0, list(mimes), data)
            self.broadcast()

    def clear(self):
        with self.lock:
            self.cancel()
            self.sel = None
            self.broadcast()

    def read(self, mime="text/plain;charset=utf-8"):
        """지금 선택의 (그 MIME 의 내용, MIME 목록). 주인이 프로그램이면 send 를 시켜 읽는다."""
        with self.lock:
            if not self.sel:
                return None, []
            owner, sid, mimes, data = self.sel
            if owner is None:
                return data, mimes
            r, w = os.pipe()
            owner.send(sid, 0, "sh", mime, fds=(w,))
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
        """선택의 주인이 시험이 아니라 붙은 프로그램(데몬)인가"""
        with self.lock:
            return bool(self.sel and self.sel[0])

    def close(self):
        self.stop = True
        time.sleep(0.2)
        with self.lock:
            for c in self.clients:
                c.sock.close()
            self.srv.close()


def until(f, secs=10):
    end = time.monotonic() + secs
    while time.monotonic() < end:
        if f():
            return True
        time.sleep(0.05)
    return False
