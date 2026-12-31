#!/usr/bin/python3
"""클립보드 다리 (#87). 원본: 저장소 guest/assets/linux/pocketop-clip-bridge.py — 앱이 켤 때마다 덮어쓰니 여기서 고치지 마세요.

Pocketop 합성기(wayland-0)와 그 안에 중첩된 KWin(wayland-1)은 클립보드가 따로다: KWin 의 wayland 백엔드는 바깥 합성기의
선택을 자기 세션으로 옮기지도, 자기 선택을 바깥에 내지도 않는다. 이 다리가 두 합성기에 data-control 클라이언트로 붙어
한쪽 선택이 바뀌면 그 글을 다른 쪽 선택으로 넣는다. Pocketop 은 zwlr_data_control, KWin 6 은 ext_data_control 만 내준다
(둘은 요청·이벤트 번호가 같다). 게스트의 wl-clipboard 2.2.1 은 ext 를 몰라 KWin 에서 --watch 가 안 되고, wl-copy 는
잠깐 창을 띄워 포커스를 빼앗는 길로 돌아가므로 쓰지 않는다 — 그래서 Wayland 선(wire)을 직접 말한다 (의존 없음).

글(text)만, 1 MiB 까지 (합성기의 CLIP_MAX_BYTES 와 같음). 고리 막기 둘:
  - 다리가 낸 선택에는 표지 MIME(MARK)을 붙여, 그 선택이 돌아오면 읽지 않는다.
  - 마지막으로 옮긴 글의 해시를 기억해 같은 글은 건너뛴다 (Klipper 처럼 다른 클라이언트가 같은 글을 다시 내도).
처음 붙을 때는 바깥(폰 쪽)이 이긴다: 바깥 글을 안으로 넣고, 안쪽의 처음 선택(세션의 옛 글)은 바깥으로 보내지 않는다.
지킴이(pocketop-plasmashell-keeper)가 띄우고, 죽으면 다시 띄운다. 한쪽 합성기가 끊기면 끝난다. 다시 떴을 때는 죽어 있던 동안 한쪽에서만
새로 복사한 글만 옮긴다 (Memory). 내용은 로그에 남기지 않는다 (길이만, 비밀은 길이도).
usage: pocketop-clip-bridge   (환경: XDG_RUNTIME_DIR, POCKETOP_CLIP_STATE_FD=기억을 적을 열린 파일, 바꾸려면 POCKETOP_CLIP_OUTER·POCKETOP_CLIP_INNER)
"""
import fcntl
import hashlib
import json
import os
import select
import socket
import struct
import sys
import threading
import time
import urllib.parse

MAX = 1 << 20
MARK = "application/x-pocketop-clip-bridge"
# 복사한 앱이 비밀로 표시했다는 MIME (KeePassXC, Chrome 의 비밀번호 복사, 폰의 것은 합성기가 붙인다). 받는 쪽이 기록에 담지 않게 함께 옮긴다 (#160)
SECRET = "x-kde-passwordManagerHint"
# Klipper 가 빈 클립보드를 메우느라 내놓은 것에 붙이는 MIME: 사람이 새로 복사한 것이 아니다
REFILL = "application/x-kde-onlyReplaceEmpty"
# 읽을 때 고르는 순서이자 다리가 내는 글 MIME (뒤에 MARK, 비밀이면 SECRET 도)
TEXT = ("text/plain;charset=utf-8", "UTF8_STRING", "text/plain", "TEXT", "STRING")
READ_TIMEOUT = 3.0
KLIPPER_WAIT = 120  # 데스크탑을 켠 뒤 Klipper 가 기록을 되살리기를 기다리는 시간 (초)
KLIPPER_AGAIN = 2  # 처음 되살린 뒤 이 안에 또 내놓는 같은 글도 Klipper 의 것이다: 빈 자리를 메우는 것과 겹치면 몇 ms 사이에 여러 번 온다 (초)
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
    print("[pocketop-clip] " + msg, file=sys.stderr, flush=True)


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
        self.forget()

    def forget(self):
        self.last = self.held = None  # held: 폰이 들고 있는 (글, 비밀). 데스크탑 쪽이 비어도 그대로다

    def text(self, src, dst, data, secret=False):
        if not data:
            return False
        if len(data) > MAX:
            log(f"{src} → {dst}: {MAX}바이트 넘어 건너뜀")
            return False
        h = hashlib.sha256(data).digest(), secret  # 같은 글이라도 비밀 표시가 달라지면 다시 알린다
        if h == self.last:
            return False
        self.last, self.held = h, (data, secret)
        self.put(dst, data, secret)
        if secret:
            log(f"{src} → {dst}: [secret]")
        else:
            log(f"{src} → {dst}: {len(data)}바이트")
        return True


EMPTY, OTHER = "", "other"  # 글이 아닌 선택의 지문. 글이면 해시


def klipper_top():
    """Klipper 기록의 맨 위 글의 지문, 없으면 None. Klipper 는 뜰 때 이 글을 사람이 복사한 것과 똑같은 꼴로 다시 내놓는다 (F-172)."""
    path = os.path.join(os.environ.get("XDG_DATA_HOME") or os.path.expanduser("~/.local/share"), "klipper/history3.sqlite")
    try:
        import sqlite3
    except ImportError:
        return None
    try:
        db = sqlite3.connect(f"file:{urllib.parse.quote(path)}?mode=ro", uri=True, timeout=1)
        try:
            row = db.execute("SELECT text FROM main ORDER BY coalesce(last_used_time, added_time) DESC LIMIT 1").fetchone()
        finally:
            db.close()
    except sqlite3.Error:
        return None  # 아직 기록이 없거나 꼴이 바뀌었다
    return hashlib.sha256(row[0].encode()).hexdigest() if row and row[0] else None


class Memory:
    """두 쪽이 마지막으로 들고 있던 것. 다리가 죽었다 다시 떴을 때 어느 쪽이 새 글인지 가른다.

    지킴이가 쥔, 이름 없는 파일(fd)에 지문만 적는다: 다리가 어떻게 죽어도 남고 데스크탑이 끝나면 사라진다. fd 가 없으면 늘 처음으로 친다.
    """

    def __init__(self, fd):
        self.fd = fd
        self.outer = self.inner = None  # None = 모름
        self.put = False  # 안쪽 글이 다리가 넣은 것인가 (다리가 죽으면 함께 사라진다)
        try:
            raw = os.pread(fd, 4096, 0) if fd is not None else b""
        except OSError:
            self.fd, raw = None, b""
        self.first = not raw
        try:
            self.outer, self.inner, self.put = json.loads(raw or b"[null, null, false]")
        except ValueError:
            pass  # 모름으로 둔다
        self.save()  # 붙기 전에 죽어도 다음은 처음이 아니다

    def save(self):
        if self.fd is not None:
            os.pwrite(self.fd, json.dumps([self.outer, self.inner, self.put]).encode().ljust(256), 0)

    def resume(self, outer, inner):
        """붙은 때의 두 지문 → 옮길 방향 ("in", "out", None). 어느 쪽이 나중인지 모르면 둘 다 그대로 둔다."""
        text = outer not in (EMPTY, OTHER)
        if self.first:
            return "in" if text else None
        if outer == inner:
            return None
        new_outer, new_inner = outer not in (EMPTY, self.outer), inner not in (EMPTY, self.inner)
        if new_outer and new_inner:
            return None
        if new_outer:
            return "in" if text else None
        if new_inner:
            return "out" if inner != OTHER else None
        # 다리가 넣어 둔 글이 다리와 함께 사라졌다: 그 글만 되돌린다 (사람이 지운 것이면 put 이 아니다)
        return "in" if text and inner == EMPTY and self.put and outer == self.inner else None


class Conn:
    """합성기 하나에 붙은 data-control 클라이언트."""

    def __init__(self, name, path):
        self.name = name
        self.sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.sock.connect(path)
        self.buf, self.fds = b"", []
        self.next_id = 2
        self.objs = {1: "wl_display"}
        self.globals, self.done = {}, {}  # done: 기다리는 wl_callback id → 답이 오면 부를 것
        self.offers = {}  # 서버가 만든 offer id → MIME 목록
        self.selection = None
        self.payloads = {}  # 다리가 낸, 아직 치우지 않은 source id → 글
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

    def sync(self, done):
        """여기까지 보낸 것을 합성기가 다 받아들이면 done 을 부른다"""
        cb = self.new("wl_callback")
        self.done[cb] = done
        self.req(1, 0, "n", cb)  # wl_display.sync

    def roundtrip(self):
        back = []
        self.sync(lambda: back.append(1))
        while not back:
            self.pump()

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
            self.done.pop(obj, lambda: None)()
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
            self.offers[obj].append(a[0])
        elif kind == "source":
            if op == 0:
                self.serve(obj, a[0], a[1])
            elif obj in self.payloads:
                # cancelled: 다른 선택이 들어섰다. KWin 은 같은 source 에 두 번 보내는데, destroy 를 두 번 보내면 없는 객체라며 연결을
                # 끊는다 (F-170). objs 에는 delete_id 까지 남긴다: 그 사이에 온 send 의 fd 를 세어야 다음 것과 어긋나지 않는다
                del self.payloads[obj]
                self.req(obj, 1, "")  # destroy

    def drop_offer(self, oid):
        if self.offers.pop(oid, None) is not None:  # 이미 치운 것이면 다시 보내지 않는다
            del self.objs[oid]  # 서버가 만든 번호에는 delete_id 가 오지 않는다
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

    def fingerprint(self, data):
        """지금 선택의 지문. data 는 read_selection 이 준 것"""
        if not self.selection or data == b"" or REFILL in self.offers.get(self.selection, ()):
            return EMPTY
        return OTHER if data is None or len(data) > MAX else hashlib.sha256(data).hexdigest()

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

    def set_text(self, data, secret, done):
        """글을 이 쪽 선택으로 낸다. 합성기가 받아들이면 done 을 부른다"""
        sid = self.new("source")
        self.req(self.mgr, 0, "n", sid)  # create_data_source
        for m in TEXT + (MARK,) + ((SECRET,) if secret else ()):
            self.req(sid, 0, "s", m)  # source.offer
        self.payloads[sid] = data
        self.req(self.device, 0, "o", sid)  # set_selection (앞 source 는 cancelled 로 치운다)
        self.sync(done)


def wait_socket(path, secs=30):
    end = time.monotonic() + secs
    while not os.path.exists(path) and time.monotonic() < end:
        time.sleep(0.5)
    return os.path.exists(path)


def main():
    rt = os.environ.get("XDG_RUNTIME_DIR", "/run/pocketop")
    outer_name = os.environ.get("POCKETOP_CLIP_OUTER", "wayland-0")
    inner_name = os.environ.get("POCKETOP_CLIP_INNER", "wayland-1")
    lock = open(os.path.join(rt, "pocketop-clip-bridge.run"), "w")
    try:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)  # 한 세션에 하나만
    except OSError:
        log("이미 도는 중")
        return 0
    fd = os.environ.get("POCKETOP_CLIP_STATE_FD", "")
    memory = Memory(int(fd) if fd.isdigit() else None)
    top = klipper_top() if memory.first else None  # Klipper 가 이번 글을 적기 전에 읽는다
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

    def put(dst, data, secret):
        def taken():  # 끊긴 합성기에 쓴 것을 옮긴 것으로 적지 않게, 받아들인 뒤에 적는다
            memory.outer = memory.inner = hashlib.sha256(data).hexdigest()
            memory.put = dst == inner.name
            memory.save()
        conns[dst].set_text(data, secret, taken)

    bridge = Bridge(put)

    def klipper_refilled(c, data):
        """방금 뜬 Klipper 가 되살린 옛 글이면 폰이 들고 있는 글을 도로 넣고 True. 폰이 비었으면 여느 글로 친다."""
        nonlocal top, until
        if c is outer or not top or not data or time.monotonic() > until or hashlib.sha256(data).hexdigest() != top:
            return False
        if not bridge.held or bridge.held[0] == data:
            top = None
            return False
        until = min(until, time.monotonic() + KLIPPER_AGAIN)
        log("Klipper 가 되살린 옛 글: 들고 있던 글을 도로 넣음")
        put(inner.name, *bridge.held)
        return True

    def changed(c):
        other = inner if c is outer else outer
        secret = c.secret()  # 읽는 동안 선택이 바뀔 수 있다: 먼저 본다
        data = c.read_selection()
        if klipper_refilled(c, data):
            return
        if data is not None:
            if bridge.text(c.name, other.name, data, secret):
                return
        elif c.ours():
            return
        else:
            # 글이 아닌 것(그림)을 복사했거나 선택이 비었다: 같은 글을 다시 복사해도 옮기게 기억을 지운다 (12-05 리뷰)
            held = bridge.held
            bridge.forget()
            if c is inner and held and not held[1] and c.fingerprint(data) == EMPTY:
                bridge.held = held  # 데스크탑이 비어도 폰의 글은 남아 있다 (F-172). 지운 비밀은 도로 넣지 않게 잊는다
        if c is outer:
            memory.outer = c.fingerprint(data)
        else:
            memory.inner, memory.put = c.fingerprint(data), False
        memory.save()

    try:
        now = [c.fingerprint(c.read_selection()) for c in (outer, inner)]
        way = memory.resume(*now)
        until = time.monotonic() + KLIPPER_WAIT
        if now[1] == top:
            top = None  # Klipper 가 먼저 떠서 이미 되살렸다: 그 글은 처음 선택으로 버린다
        if not memory.first:
            log("다시 붙음: " + {"in": "바깥 글을 안으로", "out": "안쪽 새 글을 바깥으로", None: "옮길 것 없음"}[way])
        if way:
            changed(outer if way == "in" else inner)
        else:
            # 폰이 이미 가진 글은 누가 다시 내도 보내지 않는다 (다리가 낸 선택은 다리와 함께 사라져 바깥이 비어 보인다)
            held = now[0] if now[0] not in (EMPTY, OTHER) else memory.outer
            bridge.last = (bytes.fromhex(held), False) if held not in (None, EMPTY, OTHER) else None
            memory.outer, memory.inner = now[0] or memory.outer, now[1]
            memory.put = False
            memory.save()
        outer.on_selection = inner.on_selection = changed
        log(f"다리 놓음 ({outer.name} ↔ {inner.name})")
        by_fd = {c.sock.fileno(): c for c in conns.values()}
        while True:
            for fd in select.select(list(by_fd), [], [])[0]:
                by_fd[fd].pump()
    except (EOFError, OSError, RuntimeError) as e:
        log(f"다리 끝: {e}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
