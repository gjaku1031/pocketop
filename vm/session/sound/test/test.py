"""소리의 시험 (run.sh 가 컨테이너 안에서 돌린다). 앱 노릇은 relay 의 7003 으로, 프로그램 노릇은 pacat 과 parec 으로 한다.
표본마다 번호를 실어 보내므로 끊기면 몇 표본이 빠졌는지, 얼마나 늦었는지가 그대로 나온다."""
import array
import json
import os
import re
import select
import signal
import socket
import subprocess
import sys
import threading
import time

SLOW = float(os.environ["SLOW"])
RATE = 48000
RUNTIME = "/run/user/1000"
ENV = {"XDG_RUNTIME_DIR": RUNTIME, "HOME": "/home/ubuntu", "LC_ALL": "C", "PATH": os.environ["PATH"], "DBUS_SESSION_BUS_ADDRESS": f"unix:path={RUNTIME}/bus"}
failed = []


def check(name, ok, detail=""):
    if not ok:
        failed.append(name)
    print(f"{'ok  ' if ok else 'FAIL'} {name}{': ' + str(detail) if detail != '' else ''}", flush=True)


def ubuntu(*argv, **kw):
    return subprocess.Popen(argv, env=ENV, user="ubuntu", group="ubuntu", extra_groups=[], **kw)


def sh(line):
    return ubuntu("bash", "-c", line, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True).communicate()[0]


def until(what, seconds=10):
    end = time.monotonic() + seconds * SLOW
    while not (got := what()) and time.monotonic() < end:
        time.sleep(0.1)
    return got


def say_line(s, value):
    s.sendall(json.dumps(value).encode() + b"\n")


def hear(s):
    line = b""
    while not line.endswith(b"\n"):
        c = s.recv(1)
        if not c:
            raise OSError("closed before the greeting")
        line += c
    return line.decode().strip()


def attach(name):
    """앱이 하듯 붙는다 → 소켓, 인사"""
    s = socket.create_connection(("127.0.0.1", 7003), 5)
    try:
        say_line(s, {"open": "socket", "path": f"{RUNTIME}/{name}"})
        answer = json.loads(hear(s))
        if not answer["ok"]:
            raise OSError(answer["error"])
        hello = hear(s)
        s.settimeout(None)
        return s, hello
    except OSError:
        s.close()
        raise


def reattach(name, seconds=15):
    def tried():
        try:
            return attach(name)
        except OSError:
            return None
    return until(tried, seconds)


# ================= 띄우고 내리기 =================
daemons = {}


def start(name, *argv):
    daemons[name] = ubuntu(*argv, stderr=open(f"/tmp/{name}.log", "ab"))


def start_pipewire():
    start("pipewire", "pipewire")
    until(lambda: os.path.exists(RUNTIME + "/pipewire-0"))
    start("wireplumber", "wireplumber")
    start("pipewire-pulse", "pipewire-pulse")
    return until(lambda: "pocketop_mic" in sh("pactl info; pactl list short sources"), 20)


def start_sound():
    start("pocketop-sound", "python3", "/sound/payload/bin/pocketop-sound")
    until(lambda: os.path.exists(RUNTIME + "/pocketop-mic.sock"))


def stop_pipewire():
    for name in ("pipewire", "wireplumber", "pipewire-pulse"):
        daemons[name].kill()
        daemons[name].wait()
    # 남은 소켓을 보고 start_pipewire 가 WirePlumber 를 너무 일찍 띄우면 그냥 끝난다 (게스트에서는 systemd 가 소켓을 쥔다)
    for name in ("pipewire-0", "pipewire-0-manager"):
        if os.path.exists(RUNTIME + "/" + name):
            os.unlink(RUNTIME + "/" + name)


def ticks():
    """소리에 드는 프로세스들이 쓴 CPU (1/100초)"""
    sum_ = {}
    for name, p in [*daemons.items(), ("relay", relay)]:
        with open(f"/proc/{p.pid}/stat") as f:
            c = f.read().rsplit(")", 1)[1].split()
        sum_[name] = int(c[11]) + int(c[12])
    return sum_


# ================= 번호를 실은 소리 =================
class Heard(threading.Thread):
    """앱이 받는 소리(float 스테레오)를 읽으며 번호를 센다"""

    def __init__(self, s, stall=0):
        super().__init__(daemon=True)
        self.s, self.stall = s, stall
        self.first = self.last = self.last_at = None
        self.gaps, self.torn, self.bytes, self.longest, self.closed = [], 0, 0, 0, False
        self.arrivals = []   # (때, 번호)
        self.start()

    def run(self):
        rest = b""
        while True:
            if self.stall and self.bytes > RATE * 8:
                time.sleep(self.stall)
                self.stall = 0
                self.woke = time.monotonic()
            try:
                data = self.s.recv(1 << 16)
            except OSError:
                data = b""
            if not data:
                self.closed = True
                return
            now = time.monotonic()
            if self.last_at and self.last:
                self.longest = max(self.longest, now - self.last_at)
            self.bytes += len(data)
            rest += data
            n = len(rest) // 8 * 8
            a, rest = array.array("f", rest[:n]), rest[n:]
            for left, right in zip(a[::2], a[1::2]):
                k = round(left * 8388608)
                if left != -right:
                    self.torn += 1
                elif k:
                    if self.last and k != self.last + 1:
                        self.gaps.append((self.last, k))
                    self.first = self.first or k
                    self.last = k
            self.last_at = now
            self.arrivals.append((now, self.last))


def numbered(seconds):
    a = array.array("f")
    for k in range(1, int(seconds * RATE) + 1):
        a.extend((k / 8388608, -k / 8388608))
    return a.tobytes()


class Player:
    """소리를 내는 프로그램. 10ms 씩 제때 넣는다"""

    def __init__(self, seconds):
        self.p = ubuntu("pacat", "--playback", "--raw", "--format=float32le", "--rate=48000", "--channels=2", "--latency-msec=20", stdin=subprocess.PIPE)
        self.data, self.began = numbered(seconds), time.monotonic()
        threading.Thread(target=self.feed, daemon=True).start()

    def feed(self):
        try:
            for i in range(0, len(self.data), 3840):
                time.sleep(max(0, self.began + i / 384000 - time.monotonic()))
                self.p.stdin.write(self.data[i:i + 3840])
                self.p.stdin.flush()
            self.p.stdin.close()
        except OSError:
            pass

    def late(self, at, k):
        return at - self.began - k / RATE

    def stop(self):
        self.p.kill()
        self.p.wait()


# ================= 시험 =================
def test_devices():
    info = sh("pactl info")
    check("처음부터 우리 것이 기본 출력과 마이크다", "Default Sink: pocketop\n" in info and "Default Source: pocketop_mic\n" in info, info.split("Default Sink")[1].split("Cookie")[0].split())


def output():
    """우리 출력의 (음소거, 음량 %). KDE 의 음량 아이콘이 보이는 것이다"""
    return re.findall(r"Mute: (\w+)|/ +(\d+)% /", sh("pactl get-sink-mute pocketop; pactl get-sink-volume pocketop"))


def test_mute():
    """처음에는 소리가 나고, 사람이 끈 것은 우분투를 다시 켜도 꺼져 있다"""
    was = output()
    check("처음 뜬 출력은 음소거가 아니고 100% 다", was == [("no", ""), ("", "100"), ("", "100")], was)
    for mute, volume in (("yes", "40"), ("no", "70")):
        sh(f"pactl set-sink-mute pocketop {mute}; pactl set-sink-volume pocketop {volume}%")
        want = [(mute, ""), ("", volume), ("", volume)]
        time.sleep(2 * SLOW)   # WirePlumber 는 1초 모아 디스크에 적는다
        stop_pipewire()
        start_pipewire()
        until(lambda: output() == want, 5)
        check(f"다시 떠도 음소거 {mute}, 음량 {volume}% 그대로다", output() == want, output())
    sh("pactl set-sink-volume pocketop 100%")


def test_idle():
    s, hello = attach("pocketop-sound.sock")
    h = Heard(s)
    time.sleep(8)   # 세션 관리자가 쉬는 출력을 재울 때까지
    was = ticks()
    time.sleep(20)
    used = {n: t - was[n] for n, t in ticks().items()}
    check("소리가 없으면 한 바이트도 오지 않는다", h.bytes == 0 and not h.closed, h.bytes)
    check("20초 동안 CPU 를 쓰지 않는다 (1/100초)", sum(used.values()) <= 2, used)
    s.close()


def test_sound():
    s, hello = attach("pocketop-sound.sock")
    h, p = Heard(s), Player(30)
    p.p.wait()
    time.sleep(1)
    late = sorted(p.late(t, k) for t, k in h.arrivals if k)
    check("30초의 소리가 하나도 빠지지 않는다", h.last == 30 * RATE and h.first == 1 and not h.gaps and not h.torn, f"{h.last} 표본, 끊김 {len(h.gaps)}")
    check("프로그램이 낸 소리가 앱에 닿기까지", late[len(late) // 2] < 0.12 * SLOW,
          f"가운데 {late[len(late) // 2] * 1000:.0f}ms, 가장 늦은 것 {late[-1] * 1000:.0f}ms, 가장 긴 틈 {h.longest * 1000:.0f}ms")
    was = h.bytes
    time.sleep(8)
    check("프로그램이 끝나면 멎는다", h.bytes == was, h.bytes - was)
    s.close()


def test_stall():
    """앱이 멎었다 깨면 밀린 것은 끊겨도 프레임은 어긋나지 않고 지금 소리로 돌아온다"""
    s, hello = attach("pocketop-sound.sock")
    h, p = Heard(s, stall=8), Player(14)
    p.p.wait()
    time.sleep(1)
    end = [p.late(t, k) for t, k in h.arrivals if t > h.woke + 1]
    check("8초 멎었다 깨어도 왼쪽과 오른쪽이 바뀌지 않는다", not h.torn and h.last == 14 * RATE, f"끊김 {h.gaps}")
    check("깬 뒤의 소리는 지금 것이다", max(end) < 0.25 * SLOW, f"{max(end) * 1000:.0f}ms")
    s.close()


def test_again():
    p = Player(20)
    a, hello = attach("pocketop-sound.sock")
    first = Heard(a)
    until(lambda: first.last)
    b, again = attach("pocketop-sound.sock")   # :gpu 가 죽고 새로 떴다. 옛 연결이 끊긴 것을 게스트는 아직 모를 수 있다
    second = Heard(b)
    check("새로 붙으면 앞의 연결을 끊고 이어 준다", until(lambda: second.last and first.closed) and again == hello)
    b.close()
    time.sleep(1)
    c, again = attach("pocketop-sound.sock")
    third, at = Heard(c), time.monotonic()
    until(lambda: third.arrivals)
    t, k = third.arrivals[-1]
    check("끊긴 사이에 밀린 소리는 오지 않는다", third.last and p.late(t, k) < 0.2 * SLOW, f"{(t - at) * 1000:.0f}ms 뒤 첫 소리, 늦음 {p.late(t, k) * 1000:.0f}ms")
    time.sleep(2)
    check("이어진 뒤로는 끊기지 않는다", not third.gaps and not third.torn, third.gaps)
    stop_pipewire()
    p.stop()
    check("PipeWire 가 죽으면 앱의 연결도 끊긴다", until(lambda: third.closed, 3))
    start_pipewire()
    d, fresh = reattach("pocketop-sound.sock")
    fourth, p = Heard(d), Player(3)
    p.p.wait()
    check("다시 뜬 PipeWire 의 소리가 난다", until(lambda: fourth.last == 3 * RATE) and not fourth.gaps, fourth.last)
    check("다시 뜬 것을 인사로 안다", fresh != hello)
    d.close()


def test_volume():
    wrong = []
    for steps in (15, 25, 150):
        for i in range(0, steps + 1, max(1, steps // 25)):
            raw = int(i * 65536 / steps + 0.5)
            sh(f"pactl set-sink-volume pocketop {raw}")
            got = max(map(int, re.findall(r"(\d+)\s*/\s*\d+%", sh("pactl get-sink-volume pocketop"))))
            if got != raw:
                wrong.append((raw, got))
    check("써 넣은 음량이 그대로 읽힌다 (다르면 폰과 우분투가 서로 되울린다)", not wrong, wrong)
    sh("pactl set-sink-volume pocketop 32768")
    s, hello = attach("pocketop-sound.sock")
    got = b""
    p = ubuntu("pacat", "--playback", "--raw", "--format=float32le", "--rate=48000", "--channels=2", stdin=subprocess.PIPE)
    p.stdin.write(array.array("f", [0.5] * 2 * RATE).tobytes())
    p.stdin.close()
    while len(got) < 200000:
        got += s.recv(1 << 16)
    loud = max(array.array("f", got[:len(got) // 8 * 8]))
    check("음량만큼 깎이는 배수가 앱이 되돌리는 것과 같다 (gui/GuestGain)", abs(loud / 0.5 - 0.125) < 0.001, f"50% 에서 {loud / 0.5:.4f}")
    s.close()
    sh("pactl set-sink-volume pocketop 65536")


class Phone(threading.Thread):
    """폰의 마이크 노릇: 10ms 묶음을 speed 배 빠르기로. 표본 = 번호 % 30000 + 1"""

    def __init__(self, s, seconds, speed=1.0):
        super().__init__(daemon=True)
        self.s, self.n, self.speed = s, int(seconds * 100), speed
        self.sent = {}
        self.began = time.monotonic()
        self.start()

    def run(self):
        try:
            for i in range(self.n):
                time.sleep(max(0, self.began + i * 0.01 / self.speed - time.monotonic()))
                self.sent[i] = time.monotonic()
                self.s.sendall(array.array("h", ((i * 480 + j) % 30000 + 1 for j in range(480))).tobytes())
        except OSError:
            pass


class Recorder(threading.Thread):
    """녹음하는 프로그램. 번호가 100표본 넘게 이어지면 이어진 소리로 친다: 빼거나 채운 자리는 겹쳐 잇느라 번호가 아니다"""

    def __init__(self):
        super().__init__(daemon=True)
        self.p = ubuntu("parec", "--raw", "--format=s16le", "--rate=48000", "--channels=1", "--latency-msec=20", stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        self.runs, self.marks = [], []
        self.start()

    def run(self):
        prev, run, rest = 0, 0, b""
        while data := self.p.stdout.read1(1 << 16):
            now, rest = time.monotonic(), rest + data
            n = len(rest) // 2 * 2
            a, rest = array.array("h", rest[:n]), rest[n:]
            for v in a:
                run = run + 1 if v and (v - prev) % 30000 == 1 else 0
                prev = v
                if run == 100:
                    self.runs.append([now, v, v])
                elif run > 100:
                    self.runs[-1][2] = v
            if run > 100:
                self.marks.append((now, prev))

    def lost(self):
        """이어진 토막 사이에서 빠진 표본"""
        return [(b[1] - a[2] - 100) % 30000 for a, b in zip(self.runs, self.runs[1:])]

    def late(self, phone):
        """끝에서 읽은 표본마다 폰이 보낸 때부터. 번호가 625ms 마다 되풀이되므로 가장 가까운 것"""
        out = []
        for at, v in self.marks:
            about = int((at - phone.began) * 100 * phone.speed)
            for i in range(about, about - 62, -1):
                if i in phone.sent and (i * 480) % 30000 <= v - 1 < (i * 480) % 30000 + 480 or i in phone.sent and (v - 1 - i * 480) % 30000 < 480:
                    out.append(at - phone.sent[i])
                    break
        return out

    def stop(self):
        self.p.kill()
        self.p.wait()


def test_mic():
    seconds = 20
    for speed in (1.0, 1.005, 0.995):   # 진짜 시계의 차이는 이것의 백분의 일쯤이다
        r = Recorder()
        time.sleep(0.5)
        s, hello = attach("pocketop-mic.sock")
        phone = Phone(s, seconds, speed)
        if speed == 1.0:
            time.sleep(2)
            check("마이크를 넣는 것은 소리를 내는 프로그램으로 보이지 않는다", not sh("pactl list short sink-inputs").strip(), sh("pactl list short sink-inputs"))
            outputs = sh("pactl list short source-outputs").strip().splitlines()
            check("마이크를 쓰는 프로그램은 하나로 보인다 (media/MicDemand)", len(outputs) == 1, outputs)
        phone.join()
        late, lost = r.late(phone), r.lost()
        begin, end = late[len(late) // 5:len(late) // 2], late[-len(late) // 5:]
        drift = abs(speed - 1) * seconds * 100   # 시계의 차이로 넣거나 빼야 하는 묶음
        # 바쁜 기계에서는 PipeWire 가 한 박자를 거르기도 한다
        check(f"마이크가 이어진다 (폰의 시계 {speed}배)", len(lost) <= drift + 4 * SLOW, f"빼거나 채운 곳 {len(lost)}, 시계로는 {drift:.0f}")
        check(f"늦음이 쌓이지 않는다 (폰의 시계 {speed}배)", max(end) < 0.15 * SLOW,
              f"앞 {sorted(begin)[len(begin) // 2] * 1000:.0f}ms, 끝 {sorted(end)[len(end) // 2] * 1000:.0f}ms, 가장 늦은 것 {max(late) * 1000:.0f}ms")
        s.close()
        r.stop()


def test_mic_again():
    r = Recorder()
    time.sleep(0.5)
    a, hello = attach("pocketop-mic.sock")
    Phone(a, 30)
    until(lambda: r.marks)
    b, hello = attach("pocketop-mic.sock")
    a.settimeout(3)
    check("새로 붙으면 앞의 마이크를 끊는다", a.recv(1) == b"")
    time.sleep(0.5)
    r.marks.clear()
    Phone(b, 30)
    check("이어진 마이크가 녹음에 들어간다", until(lambda: r.marks, 3))
    b.close()
    time.sleep(1)
    c, hello = attach("pocketop-mic.sock")
    Phone(c, 30)
    c.settimeout(3)
    r.marks.clear()
    until(lambda: r.marks, 5)   # 자식이 다 뜬 뒤에
    daemons["pocketop-sound"].kill()   # 마이크만 쥔 데몬이 죽었다. 앱이 보내는 것은 relay 가 계속 받는다
    try:
        got = c.recv(1)
    except OSError as e:
        got = e
    check("데몬이 죽으면 앱이 읽는 쪽의 끝으로 안다 (media/MicPipe)", got == b"", got)
    check("데몬이 갑자기 죽어도 자식이 남지 않는다", until(lambda: not sh("pgrep -x pw-cat").strip(), 2))
    start_sound()
    r.marks.clear()
    d, hello = reattach("pocketop-mic.sock")
    Phone(d, 30)
    check("다시 뜬 데몬에 이으면 녹음에 들어간다", until(lambda: r.marks, 5))
    d.close()
    time.sleep(1)
    check("폰이 끊으면 넣던 것도 끝난다", not until(lambda: False, 1) and not sh("pgrep -x pw-cat").strip())
    r.stop()


def test_mic_hang():
    """게스트가 멎었다 깬다. 앱은 찬 통로로 멎은 것을 알고, 자리가 나는 것으로 깬 것을 안다 (media/MicPipe)"""
    r = Recorder()
    time.sleep(0.5)
    s, hello = attach("pocketop-mic.sock")
    p = Phone(s, 3)
    p.join()
    s.setblocking(False)
    sound = daemons["pocketop-sound"]
    sound.send_signal(signal.SIGSTOP)
    sent, refused, began = 0, 0, time.monotonic()
    while refused < 100 and sent < 64 << 20:   # 빨리 채운다. 1초 내내 받지 않으면 찬 것이다
        try:
            sent += s.send(bytes(960))
        except BlockingIOError:
            refused += 1
            time.sleep(0.01)
    check("멎은 게스트의 통로는 찬다", refused == 100, f"{sent >> 10}KB = {sent / 96000:.1f}초치")
    room = lambda ms: select.select([s], [s], [], ms)[:2]
    check("멎어 있는 동안은 자리가 나지 않는다", room(3) == ([], []))
    sound.send_signal(signal.SIGCONT)
    began = time.monotonic()
    got = room(5)
    check("깨어나면 앱이 보내지 않아도 자리가 난다", got == ([], [s]), f"{(time.monotonic() - began) * 1000:.0f}ms 뒤")
    r.marks.clear()
    s.setblocking(True)
    s.sendall(bytes(sent % 2))   # 반쪽만 간 표본을 채운다. 앱은 이때 통로를 새로 연다
    Phone(s, 30)
    check("같은 통로로 다시 녹음에 들어간다", until(lambda: r.marks, 5), f"{time.monotonic() - began:.1f}초 만에")
    s.close()
    r.stop()


def test_mic_first():
    """새로 뜬 PipeWire 의 첫 녹음은 소스에 뒤늦게 이어진다. 앱은 번호 4294967295 를 보면 다시 센다 (media/MicDemand)"""
    late, never = 0, []
    for i in range(8):
        stop_pipewire()
        start_pipewire()
        time.sleep(i % 3)
        mic = re.search(r"(\d+)\tpocketop_mic", sh("pactl list short sources")).group(1)
        r = Recorder()
        seen = set()
        def linked():
            m = re.search(r"Source: (\d+)", sh("LC_ALL=C pactl list source-outputs"))
            seen.add(m and m.group(1))
            return m and m.group(1) == mic
        if not until(linked, 5):
            never.append(sorted(map(str, seen)))
        late += "4294967295" in seen
        odd = seen - {None, mic, "4294967295"}
        r.stop()
        if odd:
            never.append(sorted(map(str, odd)))
    check("첫 녹음은 우리 마이크로 이어지고, 그 앞에는 번호가 4294967295 뿐이다", not never, f"뒤늦은 것 {late}/8 {never}")


os.chmod(RUNTIME, 0o700)
sh(f"dbus-daemon --session --address=unix:path={RUNTIME}/bus --fork")
relay = subprocess.Popen(["/relay/pocketop-relay", "-tcp", "127.0.0.1"], stderr=open("/tmp/relay.log", "ab"))
check("PipeWire 가 뜬다", start_pipewire())
start_sound()
wanted = sys.argv[1:] or [n[5:] for n in list(globals()) if n.startswith("test_")]
for name in wanted:
    print(f"== {name}", flush=True)
    try:
        globals()["test_" + name]()
    except Exception as e:  # 하나가 넘어져도 나머지를 본다
        check(name, False, repr(e))
if failed:
    for name in ("pocketop-sound", "pipewire", "relay"):
        print(f"--- {name}\n" + "".join(open(f"/tmp/{name}.log", errors="replace").readlines()[-30:]))
print(f"실패 {len(failed)}" if failed else "모두 통과")
sys.exit(bool(failed))
