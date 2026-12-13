#!/usr/bin/python3
"""클립보드 다리 (#87). 원본: 저장소 guest/assets/linux/deck-clip-bridge.py — 앱이 켤 때마다 덮어쓰니 여기서 고치지 마세요.

Deck 합성기(wayland-0)와 그 안에 중첩된 KWin(wayland-1)은 클립보드가 따로다: KWin 의 wayland 백엔드는 바깥 합성기의
선택을 자기 세션으로 옮기지도, 자기 선택을 바깥에 내지도 않는다. 이 다리가 두 합성기에 data-control 클라이언트로 붙어
한쪽 선택이 바뀌면 그 글을 다른 쪽 선택으로 넣는다. Deck 은 zwlr_data_control, KWin 6 은 ext_data_control 만 내준다
(둘은 요청·이벤트 번호가 같다). 게스트의 wl-clipboard 2.2.1 은 ext 를 몰라 KWin 에서 --watch 가 안 되고, wl-copy 는
잠깐 창을 띄워 포커스를 빼앗는 길로 돌아가므로 쓰지 않는다 — 그래서 Wayland 선(wire)을 직접 말한다 (의존 없음).

글(text)만, 1 MiB 까지 (합성기의 CLIP_MAX_BYTES 와 같음). 고리 막기 둘:
  - 다리가 낸 선택에는 표지 MIME(MARK)을 붙여, 그 선택이 돌아오면 읽지 않는다.
  - 마지막으로 옮긴 글의 해시를 기억해 같은 글은 건너뛴다 (Klipper 처럼 다른 클라이언트가 같은 글을 다시 내도).
처음 붙을 때는 바깥(폰 쪽)이 이긴다: 바깥 글을 안으로 넣고, 안쪽의 처음 선택(세션의 옛 글)은 바깥으로 보내지 않는다.
데스크탑 세션의 autostart 가 띄운다 (deck-desktop.sh). 한쪽 합성기가 끊기면 끝난다. 내용은 로그에 남기지 않는다 (길이만).
usage: deck-clip-bridge   (환경: XDG_RUNTIME_DIR, 바꾸려면 DECK_CLIP_OUTER·DECK_CLIP_INNER)
"""
import fcntl
import hashlib
import os
import select
import socket
import struct
import sys
import threading
import time

MAX = 1 << 20
MARK = "application/x-deck-clip-bridge"
# 복사한 앱이 비밀로 표시했다는 MIME (KeePassXC, Chrome 의 비밀번호 복사). 받는 쪽이 기록에 담지 않게 함께 옮긴다 (#160)
SECRET = "x-kde-passwordManagerHint"
# 읽을 때 고르는 순서이자 다리가 내는 글 MIME (뒤에 MARK, 비밀이면 SECRET 도)
TEXT = ("text/plain;charset=utf-8", "UTF8_STRING", "text/plain", "TEXT", "STRING")
READ_TIMEOUT = 3.0
MANAGERS = ("ext_data_control_manager_v1", "zwlr_data_control_manager_v1")

# 이벤트 인자 꼴: u=uint/int o=object(0=없음) n=new_id s=string h=fd (보조 데이터로 온다)
EVENTS = {
    "wl_display": {0: "uus", 1: "u"},  # error(object, code, message), delete_id
    "wl_registry": {0: "usu", 1: "u"},  # global(name, interface, version), global_remove
    "wl_callback": {0: "u"},  # done
    "wl_seat": {0: "u", 1: "s"},  # capabilities, name
    "manager": {},
    "device": {0: "n", 1: "o", 2: "", 3: "o"},  # data_offer, selection, finished, primary_selection
    "source": {0: "sh", 1: ""},  # send(mime, fd), cancelled
    "offer": {0: "s"},  # offer(mime)
}


def log(msg):
    print("[deck-clip] " + msg, file=sys.stderr, flush=True)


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


def pick_text(mimes):
    """고를 글 MIME. 다리가 낸 선택(MARK)이거나 글이 없으면 None."""
    if MARK in mimes:
        return None
    for m in TEXT:
        if m in mimes:
            return m
    return None


class Bridge:
    """옮길지 정하는 부분 (소켓과 따로라 시험한다). put(to, data, secret) 이 실제로 넣는다."""

    def __init__(self, put):
        self.put = put
        self.last = None

    def text(self, src, dst, data, secret=False):
        if not data:
            return False
        if len(data) > MAX:
            log(f"{src} → {dst}: {MAX}바이트 넘어 건너뜀")
            return False
        h = hashlib.sha256(data).digest(), secret  # 같은 글이라도 비밀 표시가 달라지면 다시 알린다
        if h == self.last:
            return False
        self.last = h
        self.put(dst, data, secret)
        log(f"{src} → {dst}: {len(data)}바이트" + (" [secret]" if secret else ""))
        return True


class Conn:
    """합성기 하나에 붙은 data-control 클라이언트."""

    def __init__(self, name, path):
        self.name = name
        self.sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.sock.connect(path)
        self.buf, self.fds = b"", []
        self.next_id = 2
        self.objs = {1: "wl_display"}
        self.globals, self.done = {}, set()
        self.offers = {}  # 서버가 만든 offer id → MIME 목록
        self.selection = None
        self.payloads = {}  # 다리가 낸 source id → 글
        self.on_selection = None
        self.registry = self.new("wl_registry")
        self.req(1, 1, "n", self.registry)  # wl_display.get_registry
        self.roundtrip()
        seat = self.globals.get("wl_seat")
        mgr = next((m for m in MANAGERS if m in self.globals), None)
        if not seat or not mgr:
            raise RuntimeError(f"{name}: wl_seat·data-control 없음")
        self.seat = self.bind("wl_seat", seat[0], 1)
        self.mgr = self.bind("manager", self.globals[mgr][0], 1, mgr)
        self.device = self.new("device")
        self.req(self.mgr, 1, "no", self.device, self.seat)  # get_data_device
        self.roundtrip()  # 처음 선택이 온다 (on_selection 은 아직 없음)

    def new(self, kind):
        i = self.next_id
        self.next_id += 1
        self.objs[i] = kind
        return i

    def bind(self, kind, name, version, iface=None):
        i = self.new(kind)
        # wl_registry.bind(name, new_id): 꼴 없는 new_id 라 interface·version 이 앞에 붙는다
        self.req(self.registry, 0, "usun", name, iface or kind, version, i)
        return i

    def req(self, obj, op, fmt, *args, fds=()):
        msg = encode(obj, op, fmt, args)
        if fds:
            socket.send_fds(self.sock, [msg], list(fds))
        else:
            self.sock.sendall(msg)

    def roundtrip(self):
        cb = self.new("wl_callback")
        self.req(1, 0, "n", cb)  # wl_display.sync
        while cb not in self.done:
            self.pump()
        self.done.discard(cb)

    def pump(self):
        data, fds, _, _ = socket.recv_fds(self.sock, 65536, 28)
        if not data:
            raise EOFError(self.name)
        self.buf += data
        self.fds += fds
        while len(self.buf) >= 8:
            obj, w = struct.unpack_from("<II", self.buf)
            size, op = w >> 16, w & 0xFFFF
            if len(self.buf) < size:
                break
            body, self.buf = self.buf[8:size], self.buf[size:]
            kind = self.objs.get(obj)
            fmt = EVENTS.get(kind, {}).get(op)
            if fmt is None:
                continue  # 모르는(지운) 물체의 이벤트
            self.event(obj, kind, op, decode(fmt, body, self.fds))

    def event(self, obj, kind, op, a):
        if kind == "wl_display":
            if op == 0:
                raise RuntimeError(f"{self.name}: 프로토콜 오류 {a[1]} {a[2]}")
            self.objs.pop(a[0], None)  # delete_id
        elif kind == "wl_registry" and op == 0:
            self.globals.setdefault(a[1], (a[0], a[2]))
        elif kind == "wl_callback":
            self.done.add(obj)
        elif kind == "device":
            if op == 0:  # data_offer: 뒤따르는 offer 이벤트가 MIME 을 알린다
                self.objs[a[0]] = "offer"
                self.offers[a[0]] = []
            elif op == 1:
                old, self.selection = self.selection, a[0] or None
                if old and old != self.selection:
                    self.drop_offer(old)
                if self.on_selection:
                    self.on_selection(self)
            elif op == 2:
                raise EOFError(f"{self.name}: data-control 기기가 끝남")
            elif op == 3 and a[0]:
                self.drop_offer(a[0])  # 가운데 단추 선택은 옮기지 않는다
        elif kind == "offer":
            self.offers.setdefault(obj, []).append(a[0])
        elif kind == "source":
            if op == 0:
                self.serve(obj, a[0], a[1])
            else:  # cancelled: 다른 선택이 들어섰다
                self.payloads.pop(obj, None)
                self.req(obj, 1, "")  # destroy

    def drop_offer(self, oid):
        self.offers.pop(oid, None)
        self.req(oid, 1, "")  # offer.destroy

    def serve(self, sid, mime, fd):
        data = b"" if mime == MARK else b"secret" if mime == SECRET else self.payloads.get(sid, b"")

        def write():
            try:
                with os.fdopen(fd, "wb") as f:
                    f.write(data)
            except OSError:
                pass  # 받는 쪽이 먼저 닫음

        threading.Thread(target=write, daemon=True).start()

    def ours(self):
        """지금 선택이 다리가 낸 것(MARK)인가"""
        return bool(self.selection) and MARK in self.offers.get(self.selection, ())

    def secret(self):
        """지금 선택을 복사한 앱이 비밀로 표시했는가"""
        return bool(self.selection) and SECRET in self.offers.get(self.selection, ())

    def read_selection(self):
        """지금 선택의 글 (바이트). 다리가 낸 것·글 아님·시간 넘김이면 None. 상한을 넘으면 MAX+1 바이트까지."""
        oid = self.selection
        mime = pick_text(self.offers.get(oid, ())) if oid else None
        if not mime:
            return None
        r, w = os.pipe()
        try:
            self.req(oid, 0, "sh", mime, fds=(w,))  # offer.receive
        finally:
            os.close(w)
        out, end = b"", time.monotonic() + READ_TIMEOUT
        try:
            while True:
                left = end - time.monotonic()
                if left <= 0 or not select.select([r], [], [], left)[0]:
                    log(f"{self.name}: 글 읽기 시간 넘김")
                    return None
                chunk = os.read(r, 65536)
                if not chunk:
                    return out
                if len(out) <= MAX:
                    out += chunk[:MAX + 1 - len(out)]  # 넘은 나머지는 읽어 버린다 (보내는 쪽이 끊긴 파이프를 만나지 않게)
        finally:
            os.close(r)

    def set_text(self, data, secret=False):
        sid = self.new("source")
        self.req(self.mgr, 0, "n", sid)  # create_data_source
        for m in TEXT + (MARK,) + ((SECRET,) if secret else ()):
            self.req(sid, 0, "s", m)  # source.offer
        self.payloads[sid] = data
        self.req(self.device, 0, "o", sid)  # set_selection (앞 source 는 cancelled 로 치운다)


def wait_socket(path, secs=30):
    end = time.monotonic() + secs
    while not os.path.exists(path) and time.monotonic() < end:
        time.sleep(0.5)
    return os.path.exists(path)


def main():
    rt = os.environ.get("XDG_RUNTIME_DIR", "/run/deck")
    outer_name = os.environ.get("DECK_CLIP_OUTER", "wayland-0")
    inner_name = os.environ.get("DECK_CLIP_INNER", "wayland-1")
    lock = open(os.path.join(rt, "deck-clip-bridge.run"), "w")
    try:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)  # 한 세션에 하나만
    except OSError:
        log("이미 도는 중")
        return 0
    paths = [os.path.join(rt, n) for n in (outer_name, inner_name)]
    if not all(wait_socket(p) for p in paths):
        log(f"소켓 없음 ({outer_name}, {inner_name}): 다리 안 놓음")
        return 0
    try:
        outer, inner = Conn(outer_name, paths[0]), Conn(inner_name, paths[1])
    except (EOFError, OSError, RuntimeError) as e:
        log(f"다리 안 놓음: {e}")
        return 0
    conns = {outer.name: outer, inner.name: inner}
    bridge = Bridge(lambda dst, data, secret: conns[dst].set_text(data, secret))

    def changed(c):
        other = inner if c is outer else outer
        secret = c.secret()  # 읽는 동안 선택이 바뀔 수 있다: 먼저 본다
        data = c.read_selection()
        if data is not None:
            bridge.text(c.name, other.name, data, secret)
        elif not c.ours():
            # 글이 아닌 것(그림)을 복사했거나 선택이 비었다: 같은 글을 다시 복사해도 옮기게 기억을 지운다 (12-05 리뷰)
            bridge.last = None

    # 처음: 바깥 글을 안으로. 안쪽의 처음 선택은 버린다 (옛 글이 폰 쪽 글을 덮지 않게)
    changed(outer)
    outer.on_selection = inner.on_selection = changed
    log(f"다리 놓음 ({outer.name} ↔ {inner.name})")
    by_fd = {c.sock.fileno(): c for c in conns.values()}
    try:
        while True:
            for fd in select.select(list(by_fd), [], [])[0]:
                by_fd[fd].pump()
    except (EOFError, OSError, RuntimeError) as e:
        log(f"다리 끝: {e}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
