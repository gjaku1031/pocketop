#!/usr/bin/env python3
"""guest/assets/linux/pocketop-clip-bridge.py 시험 (#87): 가짜 합성기 둘(바깥 wlr·안쪽 ext data-control)에 진짜 다리를 붙여
처음 맞추기(바깥이 이김), 양쪽 옮기기, 고리 막기(표지 MIME·해시), 1 MiB 상한, 글 아닌 선택, 합성기가 끝나면 다리도 끝나는지 본다.
가짜 합성기는 없는 객체로 온 요청을 진짜처럼 끊고, 안쪽은 KWin 처럼 cancelled 를 두 번 보낸다 (F-170). 다리를 죽이고 진짜 지킴이
(pocketop-plasmashell-keeper.sh, 5초 바퀴만 줄인 것)가 되살리는지, 옛 글이 새 글을 덮지 않는지도 본다.
가짜 합성기는 다리의 encode/decode 를 빌려 쓴다: 선 꼴이 맞는지는 --kwin 이 본다.
usage: python3 tools/dev/clip-bridge-test.py            40초
       python3 tools/dev/clip-bridge-test.py --kwin     안쪽을 진짜 KWin + Klipper 로 (docker, plasma-container/Dockerfile 의 이미지). 1분쯤
"""
import hashlib
import importlib.machinery
import importlib.util
import os
import select
import shutil
import signal
import socket
import sqlite3
import struct
import subprocess
import sys
import tempfile
import threading
import time

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SRC = os.path.join(ROOT, "guest/assets/linux/pocketop-clip-bridge.py")
KEEPER = os.path.join(ROOT, "guest/assets/linux/pocketop-plasmashell-keeper.sh")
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
                        self.request(c, obj, kind, op, B.decode(REQS[kind][op], body, c.fds))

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
        """지금 선택의 (그 MIME 의 내용, MIME 목록). 주인이 다리면 다리에게 send 를 시켜 읽는다."""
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


def until(f, secs=10):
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
    inner = FakeComp(os.path.join(tmp, "wayland-1"), "ext_data_control_manager_v1", cancels=2)
    outer.set_text("폰 글".encode())
    inner.set_text(b"old session text")
    env = dict(os.environ, XDG_RUNTIME_DIR=tmp, XDG_DATA_HOME=tmp)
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

        # F-170: KWin 은 같은 이가 선택을 이어 바꾸면 물러난 source 에 cancelled 를 두 번 보낸다
        for i in range(5):
            outer.set_text(b"phone a%d" % i)
            outer.set_text(b"phone b%d" % i)
            until(lambda want=b"phone b%d" % i: inner.read()[0] == want)
            inner.set_text(b"desk %d" % i)
            if not until(lambda want=b"desk %d" % i: outer.read()[0] == want):
                break
        check("폰 글 둘 → 데스크탑 복사를 다섯 번 되풀이해도 산다", p.poll() is None and outer.read()[0] == b"desk 4")
        outer.set_text(b"phone 2\n")
        until(lambda: inner.read()[0] == b"phone 2\n")

        # Klipper 처럼 다른 클라이언트가 같은 글을 다시 내면 해시로 건너뛴다
        inner.set_text(b"phone 2\n")
        time.sleep(0.4)
        check("같은 글을 다른 이가 다시 내도 건너뜀", not outer.owner_is_bridge())

        # 비밀번호 관리자의 표시가 바깥 선택에도 붙는다 (#160)
        check("표시 없는 글에는 비밀 MIME 이 없음", B.SECRET not in inner.read()[1])
        inner.set_text(b"hunter2", mimes=("text/plain;charset=utf-8", "text/plain", B.SECRET))
        check("비밀 표시도 함께 옮김", until(lambda: outer.owner_is_bridge() and outer.read()[0] == b"hunter2") and B.SECRET in outer.read()[1])
        outer.set_text(b"hunter2 of phone", mimes=("text/plain;charset=utf-8", "text/plain", B.SECRET))
        check("폰의 비밀도 표시와 함께 안으로", until(lambda: inner.owner_is_bridge() and inner.read()[0] == b"hunter2 of phone") and B.SECRET in inner.read()[1])
        check("표시의 값은 secret (Klipper 가 이 값을 본다)", inner.read(B.SECRET)[0] == b"secret")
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
    secrets = [line for line in err.splitlines() if "[secret]" in line]
    check("비밀은 길이도 없음", len(secrets) == 2 and not any("바이트" in line for line in secrets) and "16바이트" not in err)
    if fail:
        print(err, file=sys.stderr)
    memory_test()
    klipper_test()
    keeper_test()
    return fail


def memory_test():
    """다시 떴을 때 어느 쪽을 옮기나 (Memory.resume)"""
    old, new, new2 = (hashlib.sha256(x).hexdigest() for x in (b"old", b"new", b"new2"))
    m = B.Memory(None)
    check("기억 없음(처음): 바깥 글이 이긴다", (m.resume(old, new), m.resume("", new)) == ("in", None))
    m.first = False
    check("앞의 것을 모르면 둘 다 그대로 두고, 안이 비었을 때만 넣는다", (m.resume(old, new), m.resume(old, "")) == (None, "in"))
    m.outer = m.inner = old
    for name, outer, inner, put, want in (
            ("그대로", old, old, True, None),
            ("폰만 새로 복사", new, old, True, "in"),
            ("데스크탑만 새로 복사", old, new, True, "out"),
            ("데스크탑만 새로 복사 (바깥은 다리와 함께 비었다)", "", new, False, "out"),
            ("둘 다 새로 복사: 나중을 모른다", new, new2, True, None),
            ("다리가 넣은 글이 사라짐: 되돌린다", old, "", True, "in"),
            ("데스크탑 앱이 제 글을 지움: 되살리지 않는다", old, "", False, None),
            ("데스크탑에 그림을 복사", old, B.OTHER, True, None),
            ("폰에 그림을 복사: 데스크탑의 옛 글이 덮지 않는다", B.OTHER, old, True, None)):
        m.put = put
        check("다시 뜸, " + name, m.resume(outer, inner) == want)
    with tempfile.TemporaryFile() as f:
        check("기억 파일: 처음은 처음, 붙기 전에 죽은 뒤는 처음이 아니다", B.Memory(f.fileno()).first and not B.Memory(f.fileno()).first)
        os.pwrite(f.fileno(), b"\0garbage", 0)
        m = B.Memory(f.fileno())
        check("깨진 기억은 모름으로 친다", (m.first, m.outer, m.inner) == (False, None, None))


def klipper_test():
    """켤 때 Klipper 가 기록의 맨 위 글을 되살린다 (F-172): 폰 글이 남는지, 진짜로 복사한 글은 그대로 가는지"""
    def run(phone, act, history="old top"):
        """다리를 새로 띄우고 act(안쪽) 를 한 뒤의 (폰의 글, 데스크탑의 글, 바깥에 다리가 낸 글인가, 안쪽에 비밀 표시가 있나, 로그)"""
        tmp = tempfile.mkdtemp()
        outer = FakeComp(os.path.join(tmp, "wayland-0"), "zwlr_data_control_manager_v1")
        inner = FakeComp(os.path.join(tmp, "wayland-1"), "ext_data_control_manager_v1", cancels=2)
        if history:
            os.mkdir(os.path.join(tmp, "klipper"))
            db = sqlite3.connect(os.path.join(tmp, "klipper/history3.sqlite"))
            db.execute("CREATE TABLE main (uuid char(40) PRIMARY KEY, added_time REAL, last_used_time REAL, mimetypes TEXT, text NTEXT, starred BOOLEAN)")
            # 나중에 더한 것이 아니라 나중에 쓴 것이 맨 위다 (Plasma 6.6.7 에서 봄)
            db.executemany("INSERT INTO main VALUES (?, ?, ?, 'text/plain', ?, 0)", [("a", 1, 9, history), ("b", 5, 5, "added later")])
            db.commit()
            db.close()
        if phone:
            outer.set_text(phone)
        p = subprocess.Popen([sys.executable, SRC], env=dict(os.environ, XDG_RUNTIME_DIR=tmp, XDG_DATA_HOME=tmp), stderr=subprocess.PIPE, text=True)
        until(lambda: inner.owner_is_bridge() if phone else inner.clients and inner.clients[-1].devices)
        time.sleep(0.3)
        act(inner, outer)
        time.sleep(0.4)
        got = outer.read()[0], inner.read()[0], outer.owner_is_bridge(), B.SECRET in inner.read()[1]
        p.kill()
        log = p.communicate()[1]
        for c in (outer, inner):
            c.close()
        shutil.rmtree(tmp, ignore_errors=True)
        return *got, log

    def copies(*texts):
        def act(inner, _):
            for t in texts:
                inner.set_text(t)
                time.sleep(0.3)
        return act

    def secret_then_top(inner, _):
        inner.set_text(b"pw", mimes=("text/plain", B.SECRET))
        time.sleep(0.3)
        inner.set_text(b"old top")

    got = run(b"phone", copies(b"old top"))
    check("켤 때 Klipper 가 옛 글을 되살려도 폰 글이 남고 데스크탑에도 그 글이다", got[:3] == (b"phone", b"phone", False))
    check("그 로그에 글이 없다", "phone" not in got[4] and "old top" not in got[4])

    def later(inner, _):
        inner.set_text(b"old top")
        time.sleep(B.KLIPPER_AGAIN + 0.3)
        inner.set_text(b"old top")
    check("그 뒤에 같은 글을 진짜로 복사하면 폰으로 간다", run(b"phone", later)[:2] == (b"old top", b"old top"))
    check("켠 직후 복사한 다른 글은 폰으로 간다", run(b"phone", copies(b"fresh"))[:2] == (b"fresh", b"fresh"))
    check("복사한 다음에 Klipper 가 뜨면 복사한 글이 남는다", run(b"phone", copies(b"fresh", b"old top"))[:2] == (b"fresh", b"fresh"))
    check("폰 쪽이 비어 있으면 되살린 글이 폰으로 간다", run(None, copies(b"old top"))[:2] == (b"old top", b"old top"))
    check("비밀을 도로 넣을 때도 표시가 붙는다", run(b"phone", secret_then_top)[:4] == (b"pw", b"pw", True, True))

    # 되살리기보다 먼저 데스크탑이 한 번 빈 차례: 복사한 프로그램이 곧 끝났다 (노트20 에서 8번에 한 번)
    def gone(wait):
        def act(inner, _):
            with inner.lock:
                inner.set_text(b"gone soon")
                if not wait:
                    inner.clear()  # 다리가 읽기도 전에
            time.sleep(wait)
            inner.clear()
            time.sleep(0.2)
            inner.set_text(b"old top")
        return act
    check("복사한 프로그램이 글을 건네기 전에 끝나고 Klipper 가 뜨면 폰 글이 남는다", run(b"phone", gone(0))[:3] == (b"phone", b"phone", False))
    check("건넨 뒤에 끝났으면 그 글이 남는다", run(b"phone", gone(0.3))[:2] == (b"gone soon", b"gone soon"))

    def many(inner, _):
        inner.clear()
        for mark in ((B.REFILL,), (), (B.REFILL,), (B.REFILL,)):
            inner.set_text(b"old top", mimes=("text/plain", *mark))
            time.sleep(0.02)
    check("Klipper 가 메우기와 되살리기를 겹쳐 여러 번 내놓아도 폰 글이 남는다", run(b"phone", many)[:3] == (b"phone", b"phone", False))

    def wiped(inner, _):
        inner.set_text(b"pw", mimes=("text/plain", B.SECRET))
        time.sleep(0.3)
        inner.clear()
        time.sleep(0.1)
        inner.set_text(b"old top")
    check("지운 비밀은 데스크탑에 도로 넣지 않는다", run(b"phone", wiped)[:2] == (b"old top", b"old top"))
    check("Klipper 기록이 없어도 돈다", run(b"phone", copies(b"old top"), history=None)[:2] == (b"old top", b"old top"))


def keeper_test():
    """진짜 지킴이가 진짜 다리를 띄운다. 5초 바퀴는 0.1초로, kwin_wayland 가 떠 있는지는 파일로 흉내 낸다"""
    tmp = tempfile.mkdtemp()
    outer = FakeComp(os.path.join(tmp, "wayland-0"), "zwlr_data_control_manager_v1")
    inner = FakeComp(os.path.join(tmp, "wayland-1"), "ext_data_control_manager_v1", cancels=2)
    bin_, kwin, starts, ticks = (os.path.join(tmp, x) for x in ("bin", "kwin-up", "starts", "ticks"))
    os.mkdir(bin_)

    def program(name, body):
        path = os.path.join(bin_, name)
        with open(path + ".new", "w") as f:
            f.write(body)
        os.chmod(path + ".new", 0o755)
        os.replace(path + ".new", path)
        return path

    program("sleep", f"#!/bin/sh\nprintf . >> {ticks}\nexec {shutil.which('sleep')} 0.1\n")
    program("pidof", f'#!/bin/sh\n[ "$1" != kwin_wayland ] || [ -e {kwin} ]\n')
    real = f"#!/bin/bash\necho $$ >> {starts}\nexec {sys.executable} {SRC}\n"
    bridge = program("pocketop-clip-bridge", real)
    with open(KEEPER) as f:
        keeper = program("keeper", f.read().replace("/usr/local/bin/pocketop-clip-bridge", bridge))
    for path in (kwin, starts, ticks):
        open(path, "w").close()

    def pids():
        with open(starts) as f:
            return [int(x) for x in f.read().split()]

    def rounds(n):
        """지킴이가 n 바퀴 더 돌기를 기다린다. 바쁜 기계에서는 한 바퀴가 길어져 시계로는 잴 수 없다"""
        end = os.path.getsize(ticks) + n
        return until(lambda: os.path.getsize(ticks) >= end, 60)

    def attached():
        return bool(inner.clients and inner.clients[-1].devices and outer.clients and outer.clients[-1].devices)

    def revive(between):
        """다리를 KILL 로 죽이고, 죽어 있는 동안 between 을 한 뒤 다시 붙기를 기다린다"""
        n = len(pids())
        rounds(14)  # 12바퀴 넘게 산 다리는 쉬지 않고 되살린다
        os.remove(kwin)  # 그동안은 되살리지 않게
        os.kill(pids()[-1], signal.SIGKILL)
        until(lambda: not inner.clients and not outer.clients)
        between()
        open(kwin, "w").close()
        ok = until(lambda: len(pids()) == n + 1 and attached(), 10)
        time.sleep(0.5)
        return ok

    outer.set_text(b"phone old")
    inner.set_text(b"session old")
    with open(os.path.join(tmp, "log"), "w+") as err:
        p = subprocess.Popen(["bash", keeper], env=dict(os.environ, XDG_RUNTIME_DIR=tmp, XDG_DATA_HOME=tmp, PATH=bin_ + ":" + os.environ["PATH"]),
                             stdout=err, stderr=err, start_new_session=True)
        try:
            check("지킴이가 다리를 띄운다", until(lambda: inner.read()[0] == b"phone old", 10))
            check("죽으면 다시 뜨고, 다리와 함께 사라진 폰 글을 되돌린다",
                  revive(lambda: None) and inner.read()[0] == b"phone old" and not outer.owner_is_bridge())
            check("죽은 동안 데스크탑에서 복사: 폰의 옛 글이 덮지 않고 폰으로 간다",
                  revive(lambda: inner.set_text(b"desk new")) and inner.read()[0] == b"desk new" and outer.read()[0] == b"desk new")
            check("그대로 다시 뜸: 이미 간 글을 폰으로 또 보내지 않는다", revive(lambda: None) and not outer.owner_is_bridge())
            inner.set_text(b"desk new")
            time.sleep(0.4)
            check("그 글을 다른 이가 다시 내도 보내지 않는다", not outer.owner_is_bridge())
            check("죽은 동안 폰에서 복사: 데스크탑의 옛 글이 덮지 않고 안으로 온다",
                  revive(lambda: outer.set_text(b"phone new")) and inner.read()[0] == b"phone new" and outer.read()[0] == b"phone new")
            check("둘 다 복사: 그대로 둔다", revive(lambda: (outer.set_text(b"P"), inner.set_text(b"D")))
                  and inner.read()[0] == b"D" and outer.read()[0] == b"P")
            secret = ("text/plain;charset=utf-8", "text/plain", B.SECRET)
            check("죽은 동안 복사한 비밀도 표시째 간다", revive(lambda: inner.set_text(b"hunter2", mimes=secret))
                  and outer.read()[0] == b"hunter2" and B.SECRET in outer.read()[1])
            check("비밀을 지운 뒤 다시 뜨면 되살리지 않는다",
                  revive(lambda: (inner.clear(), outer.set_text(b"hunter2"))) and inner.read()[0] is None)
            check("기억 파일은 이름이 남지 않는다", not [x for x in os.listdir(tmp) if x.startswith("pocketop-clip.")])
            with open(os.path.join(tmp, "log")) as f:
                log = f.read()
            check("로그에 글이 없다", not any(x in log for x in ("phone", "desk", "hunter2")))

            # 계속 죽는 다리: 쉬는 사이가 2, 4, 8, 16 바퀴로 늘어난다. 적는 때가 한 바퀴 안에서 앞뒤일 수 있어 하나를 뺀 것과 견준다
            def deaths():
                with open(starts + ".dead") as f:
                    return [int(x) for x in f.read().split()]

            open(starts + ".dead", "w").close()
            program("pocketop-clip-bridge", f"#!/bin/sh\nwc -c < {ticks} >> {starts}.dead\n")
            rounds(14)
            os.kill(pids()[-1], signal.SIGKILL)
            until(lambda: len(deaths()) >= 5, 60)
            at = deaths()[:5]
            gaps = [b - a for a, b in zip(at, at[1:])]
            check(f"계속 죽으면 띄우는 사이가 늘어난다 (바퀴 {gaps})", len(gaps) == 4 and all(g >= 2 ** i - 1 for i, g in enumerate(gaps, 1)))
            os.remove(kwin)
            rounds(2)
            n = len(deaths())
            rounds(70)
            check("데스크탑이 꺼지면 되살리지 않는다", len(deaths()) == n)
        finally:
            os.killpg(p.pid, signal.SIGKILL)
            p.wait()
            if fail:
                err.seek(0)
                print(err.read(), file=sys.stderr)
    for c in (outer, inner):
        c.close()
    shutil.rmtree(tmp, ignore_errors=True)


def kwin():
    """진짜 KWin 시험을 컨테이너에서 (plasma-container/clip-bridge.py)"""
    folder = os.path.join(ROOT, "tools/rootfs/plasma-container")
    with open(os.path.join(folder, "Dockerfile"), "rb") as f:
        recipe = f.read()
    image = "pocketop-plasma-test:" + hashlib.sha256(recipe).hexdigest()[:12]
    if subprocess.run(["docker", "image", "inspect", image], capture_output=True, check=False).returncode:
        print(f"… docker 이미지 {image} 만드는 중 (몇 분)", flush=True)
        subprocess.run(["docker", "build", "-q", "-t", image, "-"], input=recipe, check=True)
    return subprocess.run(["docker", "run", "--rm", "--cap-add", "SYS_NICE", "-v", f"{ROOT}:/repo:ro", image, "timeout", "400",
                           "python3", "/repo/tools/rootfs/plasma-container/clip-bridge.py"], check=False).returncode


if __name__ == "__main__":
    sys.exit(kwin() if "--kwin" in sys.argv[1:] else main())
