#!/usr/bin/env python3
"""relay 를 진짜 커널에 넣고 앱 노릇을 한다: 다른 시험이 TCP 로 흉내 낸 vsock, uinput, 시계, 끄기.

test.sh qemu 가 docker 안에서 돌린다. 앱처럼 vsock 에 읽기·쓰기·닫기만 쓴다 (shutdown 은 폰에서 막힌다).
  KERNEL  arm64 커널 Image. vsock·uinput·devtmpfs·devpts 가 들어 있어야 한다
  RELAY   정식으로 지은 relay (bench 아님)
에뮬레이션이라 빠르기는 뜻이 없다.
"""
import json
import os
import select
import shutil
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))
CID = 50000 + os.getpid() % 10000
CONTROL, INPUT, OPEN, CALL, PHONE = 7000, 7002, 7003, 7004, 7005
failed = 0


def check(what, ok, detail=""):
    global failed
    failed += not ok
    print(f"{'ok  ' if ok else 'FAIL'} {what} {detail if detail or not ok else ''}", flush=True)


class Link:
    """앱의 연결. 소켓은 SOCK_STREAM 이고 shutdown 을 부르지 않는다."""

    def __init__(self, port, timeout=60):
        self.s = socket.socket(socket.AF_VSOCK, socket.SOCK_STREAM)
        self.s.settimeout(timeout)
        self.s.connect((CID, port))
        self.buf = b""

    def line(self):
        while b"\n" not in self.buf:
            got = self.s.recv(65536)
            if not got:
                raise EOFError("closed")
            self.buf += got
        one, self.buf = self.buf.split(b"\n", 1)
        return json.loads(one)

    def exactly(self, n):
        while len(self.buf) < n:
            got = self.s.recv(65536)
            if not got:
                raise EOFError("closed")
            self.buf += got
        out, self.buf = self.buf[:n], self.buf[n:]
        return out

    def say(self, **o):
        self.s.sendall(json.dumps(o).encode() + b"\n")

    def push(self, data, limit):
        """앱의 FdLink 처럼 쓴다: 자리가 나기를 기다리되 1초마다 그래도 써 본다. 커널은 읽지 않은 것이 남아 있으면
        상대가 닫은 것을 POLLOUT 으로 알리지 않는다."""
        self.s.setblocking(False)
        ready = select.poll()
        ready.register(self.s, select.POLLOUT)
        end = time.time() + limit
        try:
            while data:
                ready.poll(1000)
                try:
                    data = data[self.s.send(data):]
                except BlockingIOError:
                    if time.time() > end:
                        raise TimeoutError("still blocked")
        finally:
            self.s.settimeout(60)

    def frame(self, kind, body=b""):
        self.s.sendall(struct.pack("<BI", kind, len(body)) + body)

    def read_frame(self):
        kind, n = struct.unpack("<BI", self.exactly(5))
        return kind, self.exactly(n)

    def eof(self):
        try:
            return not self.buf and self.s.recv(1) == b""
        except ConnectionResetError:
            return True

    def close(self):
        self.s.close()


def opened(**head):
    l = Link(OPEN)
    l.say(**head)
    r = l.line()
    if not r["ok"]:
        raise RuntimeError(r)
    return l


def finish(l):
    out = b""
    while True:
        kind, body = l.read_frame()
        if kind in (1, 2):
            out += body
        if kind == 5:
            ended = l.eof()
            l.close()
            return out, struct.unpack("<iB", body), ended


def until(l, want):
    out = b""
    while want not in out:
        kind, body = l.read_frame()
        if kind == 1:
            out += body
    return out


def sh(script, **head):
    return finish(opened(open="run", argv=["sh", "-c", script], **head))


def record(op, slot=0, code=0, x=0, y=0):
    return struct.pack("<BBHii", op, slot, code, x, y)


def build_initrd(work):
    root = f"{work}/root"
    os.makedirs(f"{root}/bin")
    os.makedirs(f"{root}/etc")
    shutil.copy("/usr/bin/busybox", f"{root}/bin/busybox")
    shutil.copy(os.environ["RELAY"], f"{root}/bin/pocketop-relay")
    shutil.copy(f"{HERE}/init", f"{root}/init")
    os.chmod(f"{root}/init", 0o755)
    with open(f"{root}/etc/passwd", "w") as f:
        f.write("root:x:0:0:root:/root:/bin/sh\nubuntu:x:1000:1000::/home/ubuntu:/bin/sh\n")
    with open(f"{root}/etc/group", "w") as f:
        f.write("root:x:0:\ntty:x:5:\nubuntu:x:1000:\n")
    names = subprocess.run(["find", "."], cwd=root, check=True, capture_output=True).stdout
    with open(f"{work}/initrd", "wb") as f:
        subprocess.run(["cpio", "-o", "-H", "newc", "--quiet", "--owner=0:0"], cwd=root, input=names, stdout=f, check=True)
    return f"{work}/initrd"


def boot(work):
    return subprocess.Popen(
        ["qemu-system-aarch64", "-M", "virt,gic-version=3", "-cpu", "max,pauth-impdef=on", "-smp", "2", "-m", "768M",
         "-kernel", os.environ["KERNEL"], "-initrd", build_initrd(work), "-append", "console=ttyAMA0 panic=-1",
         "-nodefaults", "-display", "none", "-no-reboot", "-serial", f"file:{work}/console",
         "-device", f"vhost-vsock-pci,guest-cid={CID}"])


def control():
    l = Link(CONTROL)
    hello = l.line()["hello"]
    l.say(hello={"proto": 1, "app": "qemu"})
    return l, hello


def ask(l, **q):
    l.say(id=1, **q)
    while True:
        r = l.line()
        if r.get("id") == 1:
            return r


def test():
    c, hello = control()
    check("hello", hello["proto"] == 1, hello["kernel"])
    r = ask(c, do="status")
    check("status", r["ok"] and r["mem_total_kb"] > 0, f"up {r['up_ms']} ms")

    now = int(time.time() * 1000)
    r = ask(c, do="time", ms=now)
    guest = int(sh("date +%s")[0])
    check("clock", r["ok"] and r["set"] and abs(guest - time.time()) < 5, f"was off by {r['offset_ms']} ms")

    out, (code, sig), ended = sh("id -u; pwd; echo err >&2; exit 3")
    check("run", out == b"1000\n/home/ubuntu\nerr\n" and code == 3 and sig == 0 and ended, out)
    p = opened(open="pty", argv=["sh", "-c", "stty size; trap 'stty size; exit' WINCH; echo ready; while :; do sleep 0.1; done"],
               size=[120, 40, 1920, 1080])
    first = until(p, b"ready")
    p.frame(3, struct.pack("<4H", 200, 50, 0, 0))
    check("pty size", b"40 120" in first and b"50 200" in finish(p)[0])
    p = opened(open="pty", argv=["sh"])
    p.frame(0, b"echo sta''rt; sleep 60\n")
    until(p, b"start\r\n")
    time.sleep(1)
    p.frame(4, b"\x02")
    p.frame(0, b"echo la''st; exit 5\n")
    until(p, b"last\r\n")
    check("signal to the front program", finish(p)[1] == (5, 0))

    # 가운데에 끊기: 앱은 close 만 한다
    for kind in ("run", "pty"):
        mark = f"/tmp/hup-{kind}"
        p = opened(open=kind, argv=["sh", "-c", f"trap 'echo x > {mark}; exit' HUP; echo ready; while :; do sleep 0.1; done"])
        until(p, b"ready")
        p.close()
        got = sh(f"for i in $(seq 100); do [ -e {mark} ] && exit 0; sleep 0.1; done; exit 1")
        check(f"disconnect hangs up ({kind})", got[1][0] == 0)
    # 앱이 읽지 않아 relay 의 쓰기가 막힌 채 끊기
    p = opened(open="pty", argv=["sh", "-c", "echo $$ > /tmp/yes; exec yes"])
    time.sleep(2)
    p.close()
    got = sh("for i in $(seq 100); do kill -0 $(cat /tmp/yes) 2>/dev/null || exit 0; sleep 0.1; done; exit 1", user="root")
    check("disconnect while blocked", got[1][0] == 0)

    n = 64 << 20
    start = time.time()
    l = opened(open="run", argv=["dd", "if=/dev/zero", "bs=65536", f"count={n >> 16}"])
    got = 0
    while True:
        kind, body = l.read_frame()
        if kind == 1:
            got += len(body)
        if kind == 5:
            break
    check("64 MB of output", got == n, f"{n / 1e6 / (time.time() - start):.0f} MB/s (emulated)")
    l.close()
    # 느린 앱: 프로그램이 끝난 뒤 한참 지나 읽어도 다 있다
    l = opened(open="run", argv=["head", "-c", "1000000", "/dev/zero"])
    time.sleep(3)
    check("slow reader", len(finish(l)[0]) == 1000000)

    ptys = [opened(open="pty", argv=["cat"], size=[80 + i, 24, 0, 0]) for i in range(64)]
    bad = []
    for i, p in enumerate(ptys):
        p.frame(0, f"line {i}\n".encode())
    for i, p in enumerate(ptys):
        p.frame(0, b"\x04")
        out, end, _ = finish(p)
        if out.count(f"line {i}\r\n".encode()) != 2 or end != (0, 0):
            bad.append((i, out, end))
    check("64 terminals at once", not bad, bad[:2] or "")
    # 끝났다는 말이 먼저 나가고 세던 것은 그 뒤에 준다
    end = time.time() + 10
    while (jobs := ask(c, do="status")["jobs"]) and time.time() < end:
        time.sleep(0.1)
    check("no jobs left", jobs == 0, jobs or "")

    # 파일: 앱이 닫기 전에 답을 받으므로 shutdown 없이 된다
    data = os.urandom(3_000_000)
    l = opened(open="file", do="put", path="~/f", size=len(data))
    l.s.sendall(data)
    check("put", l.line() == {"ok": True, "size": len(data)})
    l.close()
    l = Link(OPEN)
    l.say(open="file", do="get", path="~/f")
    size = l.line()["size"]
    start = time.time()
    got = l.exactly(size)
    check("get", got == data and l.eof(), f"{size / 1e6 / (time.time() - start):.1f} MB/s (emulated)")
    l.close()
    l = Link(OPEN)
    l.say(open="file", do="stat", path="~/f")
    r = l.line()
    check("the file is the user's", r["uid"] == 1000 and r["type"] == "file", r)

    # 자리가 차면 relay 가 까닭을 남기고 닫는다. 끊겨서 쓰기가 실패한 뒤에도 vsock 에서 그 답이 읽히는지
    sh("mkdir -p /small && mount -t tmpfs -o size=1m tmpfs /small", user="root")
    l = opened(open="file", do="put", path="/small/x", user="root")
    start = time.time()
    try:
        while time.time() - start < 60:
            l.push(struct.pack("<BI", 0, 65536) + bytes(65536), 30)
        broke = "never"
    except OSError as e:
        broke = repr(e)
    r = l.line()
    check("the reason survives the cut", r.get("error") == "no-space" and "BrokenPipe" in broke,
          f"{broke} after {time.time() - start:.0f}s")
    l.close()

    # 게스트가 앱을 부르기. 스크립트가 쓰는 길로
    def answer(l):
        call = l.line()
        word = l.exactly(3)
        l.s.sendall(f"{call['name']} {call['uid']} {word.decode()}".encode())
        l.close()
    l = Link(CALL)
    l.say(serve=["command"])
    t = threading.Thread(target=answer, args=(l,))
    t.start()
    for _ in range(50):
        if ask(c, do="status")["calls"].get("command") == 1:
            break
        time.sleep(0.1)
    out = sh("echo -n abc | pocketop-relay call command")[0]
    check("call from the guest", out == b"command 1000 abc", out)
    t.join(10)

    # 입력: 게스트의 /dev/input 에서 나온 것을 읽는다
    names = sh("cat /sys/class/input/event*/device/name")[0].decode().split("\n")
    event = next(i for i in sh("ls /sys/class/input")[0].decode().split()
                 if i.startswith("event") and b"keyboard" in sh(f"cat /sys/class/input/{i}/device/name")[0])
    check("input devices", all(f"Pocketop {n}" in names for n in ("keyboard", "pointer", "touchscreen")), names)
    reader = opened(open="run", argv=["sh", "-c", f"echo ready; exec cat /dev/input/{event}"], user="root")
    until(reader, b"ready\n")
    time.sleep(1)
    i = Link(INPUT)
    check("input hello", i.exactly(12) == record(8, code=1))
    i.s.sendall(record(1, code=30, x=1) + record(0) + record(8, x=5, y=6))
    check("input ping", i.exactly(12) == record(8, x=5, y=6))
    i.close()  # 누른 채 끊는다: 게스트가 떼어야 한다
    raw = b""
    while len(raw) < 4 * 24:
        kind, body = reader.read_frame()
        raw += body
    events = [struct.unpack("<qqHHi", raw[k:k + 24])[2:] for k in range(0, 4 * 24, 24)]
    check("keys reach the kernel and are let go", events == [(1, 30, 1), (0, 0, 0), (1, 30, 0), (0, 0, 0)], events)
    reader.close()

    # 메모리가 모자라 커널이 프로그램을 끝내면 앱이 안다
    sh("echo 1000 > /proc/self/oom_score_adj; exec tail /dev/zero")
    while (told := c.line()).get("event") != "oom":
        pass
    check("an out-of-memory kill is told", told == {"event": "oom", "killed": 1, "last": "tail"}, told)

    # 여기는 initrd 라 폰의 파일을 받지 않는다. 우분투에 붙는 것은 vm/phonefiles/test.sh 가 본다
    check("this is not Ubuntu yet", hello["ubuntu"] is False)
    l = Link(PHONE)
    r = ask(c, do="mount")
    check("an initrd does not take the phone's files", r.get("error") == "failed" and "not started" in r["message"], r)
    l.close()

    # 새 제어 연결이 앞의 것을 밀어낸다
    d, _ = control()
    check("the new control replaces the old", c.eof())
    r = ask(d, do="poweroff")
    check("poweroff is answered", r["ok"])


def main():
    work = tempfile.mkdtemp()
    vm = boot(work)
    try:
        start = time.time()
        while True:
            try:
                Link(CONTROL, 2).close()
                break
            except OSError:
                if vm.poll() is not None or time.time() - start > 180:
                    raise SystemExit("게스트가 답하지 않는다:\n" + open(f"{work}/console", errors="replace").read()[-3000:])
                time.sleep(0.5)
        print(f"booted in {time.time() - start:.0f}s", flush=True)
        test()
        try:
            check("the machine turned off", vm.wait(60) == 0)
        except subprocess.TimeoutExpired:
            check("the machine turned off", False)
    finally:
        if vm.poll() is None:
            vm.kill()
        text = open(f"{work}/console", errors="replace").read()
        if failed or sys.exc_info()[0]:
            print(text[-4000:])
        shutil.rmtree(work, ignore_errors=True)
    print("QEMU PASS" if not failed else f"QEMU FAIL {failed}")
    sys.exit(failed > 0)


main()
