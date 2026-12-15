#!/usr/bin/env python3
"""guest/assets/linux/pocketop-herdr-pty 시험 (#412): herdr 알림(OSC 9·99) 빼내기 pty 거르개.

- 거르기: 알림만 빠지고 나머지 바이트는 그대로. OSC 가 read 둘(또는 여럿)에 걸쳐 와도 같은 결과
- pty: 소켓으로 알림이 가고, 바깥 크기·크기 바뀜(SIGWINCH)이 안쪽에 닿고, 종료 코드·시그널 종료가 그대로
- 붙여넣기 (#109): 시작 표시가 나뉘어 늦게 와도 한 번에 넘어가고, Esc·Alt+[·화살표·기능 키는 쥐지 않고, 로그에는 조각 길이와 틈만
- 지연: 바깥 터미널 → 거르개 → 안쪽 cat → 거르개 → 바깥 의 한 바퀴를 거르개 없이 cat 과 견준다
사용법: python3 tools/rootfs/herdr-pty-test.py
"""
import fcntl
import importlib.machinery
import importlib.util
import os
import pty
import random
import select
import socket
import statistics
import struct
import sys
import termios
import threading
import time

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SCRIPT = os.path.join(ROOT, "guest", "assets", "linux", "pocketop-herdr-pty")

loader = importlib.machinery.SourceFileLoader("pocketop_herdr_pty", SCRIPT)
spec = importlib.util.spec_from_loader("pocketop_herdr_pty", loader)
m = importlib.util.module_from_spec(spec)
loader.exec_module(m)

failures = []


def check(cond, what):
    if cond:
        print("ok   " + what)
    else:
        print("FAIL " + what)
        failures.append(what)


def run_chunks(chunks):
    f = m.OscFilter()
    out, alerts = bytearray(), []
    for c in chunks:
        o, a = f.feed(c)
        out += o
        alerts += a
    out += f.pending()
    return bytes(out), alerts


def splits(data, rnd):
    """data 를 아무 자리에서 자른 조각들"""
    cuts = sorted(rnd.sample(range(1, len(data)), min(len(data) - 1, rnd.randint(1, 6))))
    return [data[a:b] for a, b in zip([0] + cuts, cuts + [len(data)])]


# ---------- 거르기 ----------
OSC9 = b"\x1b]9;claude finished: Pocketop \xc2\xb7 1\x1b\\"
OSC9_BEL = b"\x1b]9;\xed\x95\x9c\xea\xb8\x80 \xec\x95\x8c\xeb\xa6\xbc\x07"
OSC99 = b"\x1b]99;i=1:d=0;pi\x1b\\\x1b]99;i=1:p=body;\xeb\x81\x9d\xeb\x82\xa8: 1\x1b\\"
KEEP = [
    b"\x1b]0;herdr title\x07",                      # 창 제목
    b"\x1b]2;dev: Pocketop\x1b\\",
    b"\x1b]9;4;1;50\x07",                          # ConEmu 진행 표시: 알림 아님
    b"\x1b]52;c;" + b"QUJD" * 5000 + b"\x07",     # 큰 클립보드 (붙잡지 않는다)
    b"\x1b]8;;https://x.y/\x1b\\link\x1b]8;;\x1b\\",
    b"\x1b[31mred\x1b[0m\x1b\x1b[H",              # CSI, ESC ESC
    "가나다 ✻ 줄\r\n".encode(),
]
stream = KEEP[0] + OSC9 + KEEP[1] + KEEP[5] + OSC9_BEL + KEEP[2] + KEEP[3] + KEEP[6] + OSC99 + KEEP[4] + KEEP[6]
want_out = KEEP[0] + KEEP[1] + KEEP[5] + KEEP[2] + KEEP[3] + KEEP[6] + KEEP[4] + KEEP[6]
want_alerts = [("", "claude finished: Pocketop · 1"), ("", "한글 알림"), ("pi", "끝남: 1")]

out, alerts = run_chunks([stream])
check(out == want_out, "알림만 빠지고 나머지 바이트는 그대로")
check(alerts == want_alerts, "OSC 9 (ST·BEL)·OSC 99 (제목+본문 두 조각) 알림: %r" % alerts)

out, alerts = run_chunks([bytes([b]) for b in stream])
check(out == want_out and alerts == want_alerts, "한 바이트씩 와도 같다")

rnd = random.Random(412)
ok = True
for _ in range(300):
    o, a = run_chunks(splits(stream, rnd))
    if o != want_out or a != want_alerts:
        ok = False
        break
check(ok, "아무 자리에서 잘려 와도 같다 (300번)")

o, a = run_chunks([b"\x1b]99;i=7:e=1;" + __import__("base64").b64encode("제목".encode()) + b"\x07"])
check(o == b"" and a == [("제목", "")], "OSC 99 base64 (e=1)")

o, a = run_chunks([b"\x1b]9;a\tb\nc\x07"])
check(a == [("", "a b c")], "알림 글의 탭·줄바꿈은 빈칸으로 (소켓 줄의 나눔표)")

o, a = run_chunks([b"abc\x1b]9;" + "끝나지 않음".encode()])
check(o == b"abc\x1b]9;" + "끝나지 않음".encode() and a == [], "끝나지 않은 OSC 는 끝날 때 그대로 낸다")

big = b"\x1b]9;" + b"x" * (m.MAX_ALERT + 10) + b"\x07"
o, a = run_chunks([big])
check(o == big and a == [], "상한을 넘는 OSC 9 는 알림으로 보지 않고 그대로")
logged = []
f = m.OscFilter(log=logged.append)
o, a = f.feed(big)
check(o == big and len(logged) == 1 and "8192" in logged[0], "상한을 넘겨 흘린 것은 로그에 남긴다: %r" % logged)

# 작은 것들 (#412 리뷰)
o, a = run_chunks([b"\x1b]99;i=1:p=close;\x1b\\\x1b]9;\x07\x1b]99;;\x01\x1b\\"])
check(o == b"" and a == [], "빈 알림(OSC 99 p=close·빈 OSC 9)은 빼기만 하고 알리지 않는다: %r" % a)
o, a = run_chunks(["\x1b]9;a\x01b\u0085c\x7fd\x1b\\".encode()])
check(a == [("", "abcd")], "알림 글의 제어 문자(C0·DEL·C1)는 지운다: %r" % a)
o, a = run_chunks([b"\x1bPtmux;\x1b\x1b]9;hi\x1b\x1b\\\x1b\\"])
check(a == [("", "hi")], "tmux 가 DCS 로 감싼 알림의 끝 ESC 가 본문에 남지 않는다: %r" % a)


# 창 제목의 머신 표시 (#412 리뷰 B1): 데스크탑 ghostty(바탕 터미널, #422)의 탭·창 제목에서 어느 머신인지 보인다
def run_marked(chunks, mark=b"[dev] "):
    f = m.OscFilter(mark)
    out, alerts = bytearray(), []
    for c in chunks:
        o, a = f.feed(c)
        out += o
        alerts += a
    return bytes(out + f.pending()), alerts


TITLED = b"\x1b]0;herdr\x07x\x1b]2;\xe2\x9c\xb3 Claude\x1b\\" + OSC9 + b"\x1b]21;k\x07\x1b]22;text\x07\x1b]0;[dev] y\x07"
WANT_TITLED = (b"\x1b]0;[dev] herdr\x07x\x1b]2;[dev] \xe2\x9c\xb3 Claude\x1b\\" + b"\x1b]21;k\x07\x1b]22;text\x07"
               + b"\x1b]0;[dev] y\x07")
o, a = run_marked([TITLED])
check(o == WANT_TITLED and a == [("", "claude finished: Pocketop · 1")],
      "제목(OSC 0·2) 앞에 머신 표시, 이미 있으면 그대로, OSC 21·22 는 건드리지 않고 알림은 그대로 빠진다: %r" % o)
ok = all(run_marked(splits(TITLED, rnd))[0] == WANT_TITLED for _ in range(300))
check(ok and run_marked([bytes([b]) for b in TITLED])[0] == WANT_TITLED, "제목도 아무 자리에서 잘려 와도 같다 (300번·한 바이트씩)")
check(run_chunks([TITLED])[0] == TITLED.replace(OSC9, b""), "표시가 없으면(데스크탑 밖) 제목을 건드리지 않는다")


# ---------- pty ----------
class FakePocketop:
    """Pocketop 의 @pocketop-alert 자리: 받은 줄을 쌓는다"""

    def __init__(self):
        self.name = "@pocketop-alert-test-%d" % os.getpid()
        self.address = "\0" + self.name[1:]
        self.lines = []
        self.times = []
        self.s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.s.bind(self.address)
        self.s.listen(8)
        threading.Thread(target=self._serve, daemon=True).start()

    def _serve(self):
        while True:
            c, _ = self.s.accept()
            with c:
                data = b""
                while not data.endswith(b"\n"):
                    got = c.recv(4096)
                    if not got:
                        break
                    data += got
                if not data:
                    continue   # 보내지 않고 끊은 상대 (상대 uid 가 맞지 않아 그만둔 거르개)
                self.times.append(time.monotonic())
                self.lines.append(data.decode())
                try:
                    c.sendall("받음\n".encode())
                except OSError:
                    pass


pocketop = FakePocketop()

# 상대 확인 (#412 리뷰): @pocketop-alert 를 다른 앱(다른 uid)이 열었으면 알림 내용을 보내지 않고 로그에만
with __import__("tempfile").NamedTemporaryFile("r", suffix=".log") as lf:
    s_other = m.Sender(pocketop.address, lf.name, uid=os.getuid() + 1)
    s_other.send("dev", "제목", "몰래 볼 본문")
    s_other.flush()
    check(pocketop.lines == [] and "상대가 Pocketop 이 아님" in lf.read(), "상대가 같은 uid 가 아니면 보내지 않고 로그에 남긴다")

# Pocketop 이 받지도 답하지도 않아도 끝날 때 기다림은 한도까지만 (flush)
silent = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
silent.bind("\0pocketop-alert-silent-%d" % os.getpid())
silent.listen(1)
s_silent = m.Sender("\0pocketop-alert-silent-%d" % os.getpid())
s_silent.send("dev", "제목", "본문")
t0 = time.monotonic()
s_silent.flush(0.3)
took = time.monotonic() - t0
check(0.2 < took < 1.0, "Pocketop 이 답하지 않으면 flush 는 한도(0.3초)에서 돌아온다: %.2f초" % took)


def spawn(argv, rows=30, cols=100, env=None):
    """바깥 터미널 자리(pty) 안에서 거르개를 띄운다 → (pid, 바깥 master)"""
    pid, master = pty.fork()
    if pid == 0:
        fcntl.ioctl(0, termios.TIOCSWINSZ, struct.pack("HHHH", rows, cols, 0, 0))
        e = dict(os.environ, POCKETOP_ALERT_SOCKET=pocketop.name, XDG_CACHE_HOME="/nonexistent-cache", POCKETOP_LANG="en")
        e.pop("POCKETOP_TERM", None)   # 창 제목 표시는 시험이 준 때만
        e.update(env or {})
        try:
            os.execve(sys.executable, [sys.executable, SCRIPT] + argv, e)
        finally:
            os._exit(99)
    fcntl.ioctl(master, termios.TIOCSWINSZ, struct.pack("HHHH", rows, cols, 0, 0))
    return pid, master


def read_until(master, want, timeout=5.0):
    buf = b""
    end = time.monotonic() + timeout
    while want not in buf and time.monotonic() < end:
        r, _, _ = select.select([master], [], [], 0.05)
        if r:
            try:
                got = os.read(master, 65536)
            except OSError:
                break
            if not got:
                break
            buf += got
    return buf


def drain(master, pid):
    buf = b""
    while True:
        try:
            got = os.read(master, 65536)
        except OSError:
            break
        if not got:
            break
        buf += got
    _, status = os.waitpid(pid, 0)
    return buf, status


CHILD = r'''
import os, signal, struct, fcntl, termios, sys, time
def size():
    r, c, _, _ = struct.unpack("HHHH", fcntl.ioctl(0, termios.TIOCGWINSZ, b"\0" * 8))
    return "%dx%d" % (r, c)
def on_winch(*_):
    os.write(1, ("winch " + size() + "\n").encode())
signal.signal(signal.SIGWINCH, on_winch)
os.write(1, ("size " + size() + " tty " + str(os.isatty(0)) + "\n").encode())
# OSC 9 를 두 write 로 나눠 낸다 (거르개가 두 read 로 받게)
os.write(1, b"A\x1b]9;herdr: ")
time.sleep(0.15)
os.write(1, "나뉜 알림\x1b\\B\n".encode())
line = sys.stdin.readline()
os.write(1, ("got " + line.strip() + "\n").encode())
sys.exit(int(os.environ.get("CODE", "0")))
'''

pid, master = spawn([sys.executable, "-c", CHILD], rows=30, cols=100, env={"CODE": "7", "POCKETOP_HERDR_TARGET": "my-host.lan"})
buf = read_until(master, b"B\n")
check(b"size 30x100 tty True" in buf, "안쪽 pty 가 바깥 크기로 뜬다: %r" % buf[:40])
check(b"A" in buf and b"]9;" not in buf and "나뉜".encode() not in buf, "두 read 에 걸친 OSC 9 가 바깥에 가지 않는다")
fcntl.ioctl(master, termios.TIOCSWINSZ, struct.pack("HHHH", 40, 120, 0, 0))
os.kill(pid, 28)   # SIGWINCH: 바깥 터미널이 크기를 바꾸면 커널이 앞 프로세스 묶음에 보낸다
buf = read_until(master, b"winch 40x120")
check(b"winch 40x120" in buf, "크기 바뀜(SIGWINCH)이 안쪽에 닿는다")
os.write(master, b"hello\r")
buf = read_until(master, b"got hello")
check(b"got hello" in buf, "바깥 입력이 안쪽에 간다")
_, status = drain(master, pid)
check(os.WIFEXITED(status) and os.WEXITSTATUS(status) == 7, "종료 코드를 그대로 돌려준다 (7): %r" % status)
deadline = time.monotonic() + 3
while not pocketop.lines and time.monotonic() < deadline:
    time.sleep(0.02)
check(pocketop.lines == ["my-host.lan\t\therdr: 나뉜 알림\n"], "알림 한 줄 '머신\\t제목\\t본문' 이 Pocketop 소켓에: %r" % pocketop.lines)

before = len(pocketop.lines)
pid, master = spawn([sys.executable, "-c", "import os; os.write(1, b'\\x1b]9;x\\x07')"], env={"POCKETOP_HERDR_TARGET": "$(rm -rf /)"})
drain(master, pid)
deadline = time.monotonic() + 3
while len(pocketop.lines) == before and time.monotonic() < deadline:
    time.sleep(0.02)
check(pocketop.lines[before:] == ["\t\tx\n"], "머신 이름 꼴이 틀리면 머신 없이: %r" % pocketop.lines[before:])

TITLE_CHILD = "import os; os.write(1, b'\\x1b]0;herdr\\x07end\\n')"
pid, master = spawn([sys.executable, "-c", TITLE_CHILD], env={"POCKETOP_HERDR_TARGET": "dev", "POCKETOP_TERM": "desktop"})
buf, _ = drain(master, pid)
check(buf.startswith(b"\x1b]2;[dev] herdr\x1b\\") and b"\x1b]0;[dev] herdr\x07end" in buf,
      "데스크탑에서 머신에 붙으면 처음부터 제목에 머신 표시, herdr 의 제목에도: %r" % buf[:60])
for env in ({"POCKETOP_HERDR_TARGET": "dev", "POCKETOP_TERM": "monitor"}, {"POCKETOP_HERDR_TARGET": "", "POCKETOP_TERM": "desktop"}):
    pid, master = spawn([sys.executable, "-c", TITLE_CHILD], env=env)
    buf, _ = drain(master, pid)
    check(b"[dev]" not in buf and b"\x1b]0;herdr\x07end" in buf, "모니터·폰 터미널이나 로컬 세션이면 제목 그대로: %r" % env)

# Python 이 무시로 둔 SIGPIPE(13)·SIGXFSZ(25)를 안쪽에 물려주지 않는다 (#412 리뷰)
pid, master = spawn(["/bin/sh", "-c", "grep SigIgn /proc/self/status"])
buf, _ = drain(master, pid)
ign = int(buf.split(b":")[1].split()[0], 16) if b"SigIgn:" in buf else -1
check(ign >= 0 and ign & ((1 << 12) | (1 << 24)) == 0, "안쪽은 SIGPIPE·SIGXFSZ 를 무시하지 않는다: %r" % buf.strip())

pid, master = spawn([sys.executable, "-c", "import os,time; os.kill(os.getpid(), 15)"])
_, status = drain(master, pid)
check(os.WIFEXITED(status) and os.WEXITSTATUS(status) == 128 + 15, "시그널로 끝나면 128+번호 (143): %r" % status)

pid, master = spawn(["/nonexistent/herdr"])
buf, status = drain(master, pid)
check(os.WEXITSTATUS(status) == 127 and "can’t start /nonexistent/herdr".encode() in buf, "명령이 없으면 127")

# Pocketop 이 없어도 herdr 화면은 막히지 않는다
pid, master = spawn([sys.executable, "-c", "import os; os.write(1, b'x\\x1b]9;a\\x07y\\n')"],
                    env={"POCKETOP_ALERT_SOCKET": "@pocketop-alert-nobody"})
buf, status = drain(master, pid)
check(b"xy" in buf and os.WEXITSTATUS(status) == 0, "Pocketop 소켓이 없어도 출력·종료는 그대로")

# 바깥 HUP(창 닫힘)은 안쪽에 넘긴다
pid, master = spawn([sys.executable, "-c", "import os,time; os.write(1,b'up\\n'); time.sleep(30)"])
read_until(master, b"up")
os.kill(pid, 1)
_, status = drain(master, pid)
check(os.WIFEXITED(status) and os.WEXITSTATUS(status) == 128 + 1, "HUP 을 안쪽에 넘기고 129 로 끝난다: %r" % status)

# 큰 붙여넣기 (#412 리뷰): 안쪽이 한동안 입력을 읽지 않고 출력만 내는 사이 바깥이 1.5MB 를 넣어도 멈추지 않는다.
# 안쪽 pty 에 막히는 쓰기를 하면 거르개가 출력을 읽지 못해 안쪽 쓰기도 막혀 둘 다 섰다 (28KB 에서 멈춤).
# 차례는 시간이 아니라 본 것으로 정한다: 바쁜 기계에서는 거르개가 늦게 뜨고, 바깥이 raw 가 되기 전에 넣은 것은 버려진다.
# 안쪽은 제 입력이 가득 찬 것을 본 뒤 1MB 를 더 내고 조금만 읽기를 세 번 한다. 첫 바퀴에는 커널 버퍼가 조각의 끝에서 딱 맞게 차
# 막히는 쓰기가 드러나지 않을 때가 있다. 그 사이 거르개에 쌓인 것을 다음 바퀴에 한 번에 쓰면 늘 가운데서 막힌다
PASTE, FULL, MORE = 1_500_000, 4000, 1_000_000   # FULL: raw 터미널이 쥐는 입력은 4095 바이트까지다
BUSY = r'''
import fcntl, os, struct, termios, tty
def waiting():
    return struct.unpack("i", fcntl.ioctl(0, termios.FIONREAD, b"\0" * 4))[0]
tty.setraw(0)
os.write(1, b"UP")
n = 0
for _ in range(3):
    while waiting() < %d:
        os.write(1, b"x" * 4096)
    for _ in range(%d // 4096):
        os.write(1, b"x" * 4096)
    n += len(os.read(0, 4096))
while n < %d:
    d = os.read(0, 65536)
    if not d:
        break
    n += len(d)
os.write(1, b"\r\nDONE %%d\r\n" %% n)
''' % (FULL, MORE, PASTE)


def paste(timeout=20.0):
    pid, master = spawn([sys.executable, "-c", BUSY])
    up = b"UP" in read_until(master, b"UP", timeout)   # 안쪽의 첫 출력은 거르개가 바깥을 raw 로 바꾼 뒤에 온다
    os.set_blocking(master, False)
    data = b"p" * PASTE
    sent, buf, t0 = 0, b"", time.monotonic()
    while time.monotonic() - t0 < timeout and b"DONE" not in buf:
        r, w, _ = select.select([master], [master] if sent < len(data) else [], [], 0.1)
        if r:
            try:
                got = os.read(master, 65536)
            except OSError:
                break
            if not got:
                break
            buf = buf[-64:] + got
        if w:
            try:
                sent += os.write(master, data[sent:sent + 65536])
            except BlockingIOError:
                pass
    took = time.monotonic() - t0
    os.kill(pid, 9)
    os.waitpid(pid, 0)
    os.close(master)
    if b"DONE" not in buf:
        return "안쪽이 뜸=%s, 넣은 것 %d" % (up, sent), took
    return buf[buf.find(b"DONE"):].split(b"\r")[0], took


done, took = paste()
check(done == b"DONE %d" % PASTE, "바쁜 안쪽에 1.5MB 붙여넣기가 멈추지 않는다 (%.1f초): %r" % (took, done))


# ---------- 나뉘어 온 붙여넣기 시작 표시 (#109) ----------
START, END = b"\x1b[200~", b"\x1b[201~"
BODY = "비밀 글\r둘째 줄".encode()
KITTY_ON = b"\x1b[?7u"   # herdr 가 켜고 물으면 kitty 키보드 방식 터미널이 하는 답


def paste_start(kitty):
    logs = []
    p = m.PasteStart(logs.append)
    if kitty:
        p.feed(KITTY_ON, 0.0)
    return p, logs


# 시간을 손으로 주어: 무엇을 쥐고 무엇을 바로 넘기는가
whole = [b"\x1b", b"\x1b[A", b"\x1bOP", b"\x1b[2~", b"\x1b[20~", b"\x1b[200;5u", b"\x1b[27u", b"\x1b[91;3u", b"\x1b[<0;20;3M", b"a",
         "가".encode(), START + BODY + END]
for kitty in (False, True):
    p, logs = paste_start(kitty)
    got = [p.feed(k, 1.0) for k in whole]
    check(got == whole and p.wait(1.0) is None and not logs, "키·마우스·온전한 붙여넣기는 바로 그대로 (kitty %s): %r" % (kitty, got))
p, logs = paste_start(False)
check(p.feed(b"\x1b[", 1.0) == b"\x1b[" and p.wait(1.0) is None, "kitty 방식이 아닌 터미널의 Alt+[ (ESC [) 는 쥐지 않는다")
check(p.feed(b"200~x", 1.2) == b"200~x" and len(logs) == 1 and "2+4 바이트, 틈 200 ms, 앞 조각은 이미 넘김" in logs[0],
      "쥐지 않고 넘긴 표시도 나뉘어 온 것을 로그에: %r" % logs)
p, logs = paste_start(True)
check(p.feed(b"\x1b", 1.0) == b"\x1b" and p.feed(b"[200~x", 1.3) == b"[200~x" and len(logs) == 1 and "1+5 바이트, 틈 300 ms, 앞 조각은 이미 넘김" in logs[0],
      "ESC 하나는 kitty 방식에서도 쥐지 않고 로그에만: %r" % logs)
p, logs = paste_start(True)
check(p.feed(b"\x1b[2", 1.0) == b"" and p.expire(2.9) == b"" and p.expire(3.0) == b"\x1b[2" and p.expire(9.0) == b"" and p.wait(9.0) is None,
      "나머지가 오지 않으면 2초 뒤 한 번만 그대로 낸다")
check(p.feed(b"00~x", 4.5) == b"00~x" and "3+3 바이트, 틈 3500 ms, 앞 조각은 이미 넘김" in "".join(logs), "2초를 넘긴 틈도 로그에: %r" % logs)
p, logs = paste_start(True)
check(p.feed(b"\x1b[", 1.0) == b"" and p.feed(b"<0;1;1M", 1.1) == b"\x1b[<0;1;1M" and not logs, "쥔 것이 붙여넣기가 아니면(나뉜 마우스 보고) 이어서 바로 내고 로그 없음")
p, logs = paste_start(False)
p.feed(b"\x1b[?", 0.0)
p.feed(b"7u\x1b[?62c", 0.1)
check(p.feed(b"\x1b[", 1.0) == b"", "kitty 방식의 답이 나뉘어 와도 알아본다")
p, logs = paste_start(False)
p.feed(b"\x1b[?0u", 0.0)
check(p.feed(b"\x1b[", 1.0) == b"\x1b[", "답이 '꺼져 있음'(0)이면 Alt+[ 를 쥐지 않는다")

# 아무 자리에서 잘려 와도 바이트를 잃거나 차례를 바꾸지 않는다
mixed = KITTY_ON + b"ab\x1b[A" + START + BODY + END + b"\x1b\x1b[" + START + b"\x1b[20" + END + b"\x1b[200"
ok = True
for _ in range(1000):
    p, _logs = paste_start(False)
    now, got = 0.0, b""
    for c in splits(mixed, rnd):
        got += p.feed(c, now)
        now += rnd.choice((0.01, 1.0, 3.0))
        got += p.expire(now)
    got += p.expire(now + 9)
    if got != mixed:
        ok = False
        break
check(ok, "섞인 입력이 아무 자리에서 아무 틈으로 잘려 와도 바이트와 차례가 그대로 (1000번): %r" % (b"" if ok else got))

# pty 를 거쳐: 안쪽은 read 하나마다 받은 때와 바이트를 적는다
READS = r"""
import os, sys, time, tty
tty.setraw(0)
os.write(1, b"ready\n")
while True:
    d = os.read(0, 65536)
    if d == b"q":
        break
    os.write(1, ("%.6f %s\n" % (time.monotonic(), d.hex())).encode())
"""


class Reads:
    def __init__(self, kitty, cache):
        self.pid, self.master = spawn([sys.executable, "-c", READS], env={"XDG_CACHE_HOME": cache})
        read_until(self.master, b"ready")
        if kitty:
            self.send([KITTY_ON], 0)

    def send(self, pieces, gap, want=None):
        """조각들을 틈을 두고 넣고, 안쪽이 받은 [(첫 조각을 넣은 뒤 지난 초, 바이트)]"""
        t0 = time.monotonic()
        for i, c in enumerate(pieces):
            if i:
                time.sleep(gap)
            os.write(self.master, c)
        want = b"".join(pieces) if want is None else want
        buf, got = b"", []
        end = time.monotonic() + 5
        while b"".join(d for _, d in got) != want and time.monotonic() < end:
            buf += read_until(self.master, b"\n", 0.2)
            got = [(float(l.split()[0]) - t0, bytes.fromhex(l.split()[1].decode())) for l in buf.split(b"\n")[:-1] if l.strip()]
        return got

    def close(self):
        os.write(self.master, b"q")
        drain(self.master, self.pid)


cache = __import__("tempfile").mkdtemp(prefix="pocketop-paste-test-")
try:
    os.makedirs(os.path.join(cache, "pocketop"), exist_ok=True)
    for kitty in (True, False):
        r = Reads(kitty, cache)
        bad = []
        # kitty 방식이 아닌 터미널의 ESC [ 는 Alt+[ 와 같은 바이트라 쥐지 않는다 (위에서 봄)
        for cut in range(2 if kitty else 3, len(START)):
            for gap in (0.07, 0.2, 0.7, 1.5):
                got = r.send([START[:cut], START[cut:] + BODY + END], gap)
                if not got or not got[0][1].startswith(START):
                    bad.append((cut, gap, got))
        check(not bad, "시작 표시를 어디서 끊어 0.07~1.5초 늦게 줘도 안쪽은 한 번에 받는다 (kitty %s): %r" % (kitty, bad))
        if kitty:
            got = r.send([START[:2], b"2", b"00", b"~" + BODY + END], 0.3)
            check(bool(got) and got[0][1].startswith(START), "여러 조각으로 와도 한 번에: %r" % got)
            got = r.send([b"\x1b["], 0)
            check(len(got) == 1 and 1.9 < got[0][0] < 3.0, "나머지가 오지 않으면 쥔 것을 2초쯤에 낸다: %r" % got)
        keys = {"Esc": b"\x1b", "Esc (kitty)": b"\x1b[27u", "Alt+[": b"\x1b[91;3u" if kitty else b"\x1b[", "위": b"\x1b[A", "F1": b"\x1bOP",
                "Insert": b"\x1b[2~", "F9": b"\x1b[20~", "Ctrl+오른쪽": b"\x1b[1;5C"}
        late = {}
        for name, key in keys.items():
            # 바쁜 runner 에서 한 번 튀는 것에 흔들리지 않게 다섯 번 중 가장 빠른 것
            took = []
            for _ in range(5):
                got = r.send([key], 0)
                took.append(got[0][0] if got and got[0][1] == key else 9.0)
            if min(took) > 0.03:
                late[name] = took
        check(not late, "Esc·Alt+[·화살표·기능 키는 바로 닿는다 (30ms 안, kitty %s): %r" % (kitty, late))
        r.close()
    with open(os.path.join(cache, "pocketop", "herdr-alerts.log"), encoding="utf-8") as f:
        log = f.read()
    check(log.count("나뉘어 옴: 조각 2+4 바이트, 틈 ") >= 4 and "조각 2+1+2+1 바이트" in log and "비밀" not in log and "둘째" not in log,
          "로그에 조각 길이와 틈이 남고 붙인 글은 없다: %r" % log[:200])
finally:
    __import__("shutil").rmtree(cache, ignore_errors=True)

# ---------- pocketop-herdr 껍데기 ----------
# 가짜 herdr: 부모가 거르개인지 적고, 알림을 내고, 5 로 끝난다
import re
import shutil
import subprocess
import tempfile

tmp = tempfile.mkdtemp(prefix="pocketop-herdr-test-")
try:
    os.makedirs(os.path.join(tmp, ".local", "bin"))
    fake = os.path.join(tmp, ".local", "bin", "herdr")
    with open(fake, "w") as f:
        f.write("#!/bin/sh\n"
                "case $(tr '\\0' ' ' < /proc/$PPID/cmdline) in *pocketop-herdr-pty" "*) w=wrapped ;; *) w=direct ;; esac\n"
                "printf '%s %s %s\\n' \"$w\" \"$TERM_PROGRAM\" \"$*\"\n"
                "[ -f \"$POCKETOP_HERDR_MARK\" ] && sed 's/^/mark: /' \"$POCKETOP_HERDR_MARK\"\n"
                "printf '\\033]9;claude finished: dev\\033\\\\'\n"
                "exit 5\n")
    os.chmod(fake, 0o755)
    mark = os.path.join(tmp, "herdr-target")
    shell = os.path.join(ROOT, "guest", "assets", "linux", "pocketop-herdr")
    as_herdr = os.path.join(tmp, "herdr")
    os.symlink(shell, as_herdr)

    def shell_run(argv):
        before = len(pocketop.lines)
        pid, master = pty.fork()
        if pid == 0:
            e = dict(os.environ, HOME=tmp, XDG_CACHE_HOME=os.path.join(tmp, "cache"), POCKETOP_ALERT_SOCKET=pocketop.name,
                     POCKETOP_HERDR_PTY=SCRIPT, POCKETOP_TERM="desktop", POCKETOP_HERDR_MARK=mark)
            e.pop("DDNATV_ROOT", None)
            try:
                os.execve("/bin/sh", ["/bin/sh"] + argv, e)
            finally:
                os._exit(99)
        buf, status = drain(master, pid)
        end = time.monotonic() + 3
        while len(pocketop.lines) == before and time.monotonic() < end and b"wrapped" in buf:
            time.sleep(0.02)
        return buf, os.WEXITSTATUS(status), pocketop.lines[before:]

    # 붙은 herdr 표시 (#412): 줄은 붙은 차례로 쌓이고 끝나면 제 줄만 빠진다. 죽은 셸의 줄은 고칠 때 지운다
    live = subprocess.Popen(["sleep", "60"])
    with open(mark, "w") as f:
        f.write("dev %d monitor\nold 999999 desktop\n" % live.pid)
    buf, code, got = shell_run([shell, "pocketop-test-nohost"])
    seen = [l.split(None, 1)[1] for l in buf.decode(errors="replace").splitlines() if l.startswith("mark: ")]
    check(len(seen) == 2 and seen[0] == "dev %d monitor" % live.pid and re.fullmatch(r"pocketop-test-nohost \d+ desktop", seen[1]),
          "도는 동안 표시: 앞의 살아 있는 줄 뒤에 내 줄, 죽은 셸의 줄은 지움: %r" % seen)
    with open(mark) as f:
        after = f.read()
    check(after == "dev %d monitor\n" % live.pid, "끝나면 내 줄만 빠진다 (앞 줄은 그대로): %r" % after)
    live.kill()
    live.wait()
    check(b"wrapped iTerm.app --remote pocketop-test-nohost" in buf, "pocketop-herdr <머신> 은 거르개를 거쳐 herdr 를 띄운다: %r" % buf[:80])
    check(b"]9;" not in buf and got == ["pocketop-test-nohost\t\tclaude finished: dev\n"], "그 알림은 바깥 터미널 대신 Pocketop 소켓으로, 그 머신을 실어: %r" % got)
    check(code == 5, "herdr 의 종료 코드 (5) 를 그대로")
    buf, code, got = shell_run([as_herdr])
    check(b"wrapped" in buf and code == 5 and got == ["\t\tclaude finished: dev\n"], "인자 없는 herdr (로컬 세션) 도 거르고, 머신 칸은 빈칸: %r" % got)
    buf, code, got = shell_run([as_herdr, "pane", "report-agent"])
    check(b"direct" in buf and b"]9;" in buf and got == [], "herdr CLI (pane …) 는 거르지 않는다")
finally:
    shutil.rmtree(tmp, ignore_errors=True)


# ---------- 지연 ----------
def roundtrip(argv, n=200):
    pid, master = pty.fork()
    if pid == 0:
        try:
            os.execve(argv[0], argv, dict(os.environ, POCKETOP_ALERT_SOCKET=pocketop.name, XDG_CACHE_HOME="/nonexistent-cache"))
        finally:
            os._exit(99)
    attrs = termios.tcgetattr(master)
    read_until(master, b"\x00", 0.5)   # 띄우는 동안 나온 것 비우기
    times = []
    for i in range(n):
        msg = b"k%d\n" % i
        t0 = time.perf_counter()
        os.write(master, msg)
        got = read_until(master, msg.strip(), 2.0)
        times.append((time.perf_counter() - t0) * 1000)
        if msg.strip() not in got:
            break
    os.write(master, b"\x04")
    os.kill(pid, 15)
    try:
        drain(master, pid)
    except ChildProcessError:
        pass
    del attrs
    return statistics.median(times), max(times)


# 두 쪽 모두 바깥 pty 를 raw·echo 끔으로 두고 잰다 (cat 이 되돌려 준 것만 센다: 줄 규칙의 echo 를 빼고).
# 바쁜 runner 에서 한 번 튀는 것에 흔들리지 않게 세 번까지 재어 가장 작은 것을 본다 (#412 리뷰)
added = []
for _ in range(3):
    direct = roundtrip(["/bin/sh", "-c", "stty raw -echo; exec cat"])
    wrapped = roundtrip(["/bin/sh", "-c", 'stty raw -echo; exec "$0" "$1" cat', sys.executable, SCRIPT])
    added.append(wrapped[0] - direct[0])
    print("지연 (ms, 200번 왕복의 중앙값/최대): cat 바로 %.3f/%.3f, 거르개 거침 %.3f/%.3f, 더해짐 %.3f" %
          (direct[0], direct[1], wrapped[0], wrapped[1], added[-1]))
    if added[-1] < 2.0:
        break
check(min(added) < 2.0, "거르개가 더하는 지연이 중앙값 2ms 미만 (세 번 중 가장 작은 것)")

if failures:
    print("\n실패 %d개" % len(failures))
    sys.exit(1)
print("\n모두 통과")
