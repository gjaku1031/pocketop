"""시험의 가상 머신 하나와, 앱 노릇을 하는 연결. crosvm 이 주는 것(메모리의 자리만 빼고)과 같은 꼴로 QEMU 를 띄운다."""
import glob
import json
import os
import re
import signal
import socket
import struct
import subprocess
import threading
import time
import zlib

VM = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
MB = 1 << 20
RAM_BASE = 0x40000000
CONTROL, OPEN = 7000, 7003


class Link:
    def __init__(self, cid, port, timeout=30):
        self.s = socket.socket(socket.AF_VSOCK, socket.SOCK_STREAM)
        self.s.settimeout(timeout)
        self.buf = b""
        try:
            self.s.connect((cid, port))
        except OSError:
            self.s.close()
            raise

    def more(self):
        got = self.s.recv(65536)
        if not got:
            raise EOFError("closed")
        self.buf += got

    def line(self):
        while b"\n" not in self.buf:
            self.more()
        one, self.buf = self.buf.split(b"\n", 1)
        return json.loads(one)

    def exactly(self, n):
        while len(self.buf) < n:
            self.more()
        out, self.buf = self.buf[:n], self.buf[n:]
        return out

    def say(self, **o):
        self.s.sendall(json.dumps(o).encode() + b"\n")

    def close(self):
        self.s.close()


class Machine:
    """켜진 가상 머신. 제어 연결을 쥐고, 끊기면 앱처럼 다시 건다. 사건은 이름마다 마지막 것과 온 차례 모두를 남긴다."""

    def __init__(self, work, name, disks, initrd=None, kernel_args="", mem=2048, clock=True, screen=None, swap=0, attach=True):
        """swap: 폰의 램을 이만큼(MB) 스왑으로 준다. 메모리와 창은 S26 의 값(앱의 vm/SwapPlan.java)이 된다. attach=False 면 자리만 주고 잇지 않는다"""
        self.name, self.cid = name, 10000 + int.from_bytes(os.urandom(2), "little")
        self.clock, self.last, self.events, self.control = clock, {}, [], None
        self.lock, self.answers, self.closing, self.up = threading.Condition(), {}, False, 0
        self.console, self.qmp, self.work = f"{work}/{name}.console", f"{work}/{name}.qmp", work
        self.start, self.disks = time.time(), disks
        window = (640 if swap else 512) * MB
        area = 2 * MB if swap else 0   # 창의 끝
        ram = mem * MB
        off = ram - 2 * MB - window
        self.mem_file = f"/dev/shm/{name}-ram"
        for f in (self.console, self.mem_file):
            if os.path.exists(f):
                os.unlink(f)
        cmd = ["qemu-system-aarch64", "-M", "virt,gic-version=3,memory-backend=ram", "-cpu", "max,pauth-impdef=on",
               "-accel", "tcg,thread=multi", "-smp", "4", "-m", f"{mem}M",
               "-object", f"memory-backend-file,id=ram,mem-path={self.mem_file},size={ram},share=on",
               "-display", "none", "-monitor", "none", "-qmp", f"unix:{work}/{name}.qmp,server=on,wait=off", "-nodefaults", "-no-reboot", "-serial", f"file:{self.console}",
               "-device", f"vhost-vsock-pci,disable-legacy=on,guest-cid={self.cid}",
               "-netdev", "user,id=n,net=192.0.2.0/24,host=192.0.2.2,dns=192.0.2.3,ipv6=off",
               "-device", "virtio-net-pci,netdev=n,romfile="]
        for i, disk in enumerate(disks):
            cmd += ["-drive", f"file={disk},format=raw,if=none,id=d{i},discard=unmap", "-device", f"virtio-blk-pci,drive=d{i}"]
        cmd += ["-kernel", f"{VM}/kernel/out/Image", "-initrd", initrd or f"{VM}/system/out/initrd", "-append",
                f"console=ttyAMA0 loglevel=4 panic=0 pocketop_window={RAM_BASE + off:#x},{window:#x}{f',{area:#x} pocketop.swap' if swap else ''} {kernel_args}"]
        self.qemu = subprocess.Popen(cmd, stderr=open(f"{work}/{name}.qemu", "wb"))
        self.host = self.swap = None
        while self.qemu.poll() is None and (not os.path.exists(self.mem_file) or os.path.getsize(self.mem_file) != ram):
            time.sleep(0.1)
        if swap:
            self.swap_log = f"{work}/{name}.swap"
            self.swap_args = [f"{work}/swap-host", self.mem_file, str(off + window - area), str(self.cid), str(swap), "200", "0", "100"]   # 담은 지 100ms 지난 것을 이 기계의 스왑으로 보낸다
            if attach:
                self.start_swap()
        if screen:
            self.host_args = [f"{VM}/venus/out/linux/venus-host", self.mem_file, str(off), str(window - area), str(self.cid), screen, work]
            self.host_log = f"{work}/{name}.host"
            self.start_screen()
            threading.Thread(target=self._keep_screen, daemon=True).start()
        threading.Thread(target=self._talk, daemon=True).start()

    def start_swap(self):
        """앱의 vm/SwapHost.java 노릇. 게스트의 모듈이 들을 때까지 스스로 다시 건다"""
        with open(self.swap_log, "wb") as log:
            self.swap = subprocess.Popen(self.swap_args, stdout=log, stderr=subprocess.STDOUT)

    def start_screen(self):
        env = dict(os.environ, VK_DRIVER_FILES="/usr/share/vulkan/icd.d/lvp_icd.json", MALLOC_ARENA_MAX="1")
        with open(self.host_log, "ab") as log:
            self.host_said = log.tell()
            self.host = subprocess.Popen(self.host_args, stdout=log, stderr=subprocess.STDOUT, env=env)

    def _keep_screen(self):
        """켜지는 동안 게스트가 바쁘면 첫 인사가 한도를 넘겨 venus-host 가 끝난다. 앱처럼(gui/ScreenOwner) 1초 뒤 다시 잇는다.
        한 번 붙은(READY) 뒤에 끝난 것은 렌더러의 잘못이니 그대로 둔다"""
        while True:
            host = self.host
            host.wait()
            time.sleep(1)
            with self.lock:
                if self.closing:
                    return
                if self.host is not host:   # 시험이 스스로 다시 이었다
                    continue
                with open(self.host_log, "rb") as f:
                    f.seek(self.host_said)
                    if b"READY\n" in f.read():
                        return
                print(f"INFO {self.name}: 화면이 이어지지 않아 다시 잇는다", flush=True)
                self.start_screen()

    # ---- 제어 ----

    def _talk(self):
        while not self.closing and self.qemu.poll() is None:
            try:
                c = Link(self.cid, CONTROL, 3600)
                c.line()
                c.say(hello={"proto": 1, "app": "test"})
                if self.clock:
                    c.say(id=0, do="time", ms=int(time.time() * 1000))
                with self.lock:
                    self.control = c
                    self.up += 1
                    self.lock.notify_all()
                while True:
                    m = c.line()
                    with self.lock:
                        if "event" in m:
                            m["at"] = time.time() - self.start
                            self.last[m["event"]] = m
                            self.events.append(m)
                        else:
                            self.answers[m.get("id")] = m
                        self.lock.notify_all()
            except (OSError, EOFError):
                with self.lock:
                    self.control = None
                time.sleep(0.5)

    def ask(self, timeout=60, **q):
        with self.lock:
            q["id"] = n = 1 + len(self.answers) + self.up * 1000
            assert self.lock.wait_for(lambda: self.control, timeout), "제어 연결이 없다"
            self.control.say(**q)
            assert self.lock.wait_for(lambda: n in self.answers, timeout), f"답이 없다: {q}"
            return self.answers[n]

    def wait(self, what, timeout):
        """what(사건) 이 참인 사건이 올 때까지. 이미 온 것도 본다. 멈췄거나 한도를 넘으면 None"""
        end, seen = time.time() + timeout, 0
        with self.lock:
            while True:
                for e in self.events[seen:]:
                    if what(e):
                        return e
                seen = len(self.events)
                if time.time() > end or self.qemu.poll() is not None:
                    return None
                self.lock.wait(1)

    def sh(self, script, user="root", timeout=600, how="run"):
        """(끝 코드, 출력). how="pty" 면 앱의 터미널이 도는 길로"""
        end = time.time() + timeout
        while True:
            try:
                link = Link(self.cid, OPEN, timeout)
                break
            except OSError:
                if time.time() > end:
                    raise
                time.sleep(1)
        link.say(open=how, argv=["bash", "-c", script], user=user, **({"merge": True} if how == "run" else {}))
        r = link.line()
        if not r["ok"]:
            raise RuntimeError(r)
        out = b""
        while True:
            kind, n = struct.unpack("<BI", link.exactly(5))
            body = link.exactly(n)
            if kind == 1:
                out += body
            if kind == 5:
                link.close()
                return struct.unpack("<iB", body)[0], out.decode(errors="replace").strip()

    def put(self, path, data, mode="0755"):
        link = Link(self.cid, OPEN, 120)
        link.say(open="file", do="put", path=path, size=len(data), mode=mode, parents=True, user="root")
        assert link.line()["ok"]
        link.s.sendall(data)
        assert link.line()["ok"]
        link.close()

    # ---- 바깥에서 하는 것 ----

    def monitor(self, *commands):
        with socket.socket(socket.AF_UNIX) as s:
            s.connect(self.qmp)
            f = s.makefile("rw")
            f.readline()
            for c in ("qmp_capabilities",) + commands:
                f.write(json.dumps({"execute": c}) + "\n")
                f.flush()
                while "return" not in (r := json.loads(f.readline())):
                    assert "error" not in r, r

    def copy_disks(self, to):
        """돌고 있는 디스크의 사본. 게스트가 디스크로 보낸 것만 들므로 이 순간에 전원이 끊긴 디스크와 같다"""
        self.monitor("stop")
        for a, b in zip(self.disks, to):
            subprocess.run(["cp", "--sparse=always", a, b], check=True)
        self.monitor("cont")

    def shoot(self, name):
        """화면 한 장을 <name>.png 로"""
        before = set(glob.glob(f"{self.work}/screen-*.png"))
        self.host.send_signal(signal.SIGUSR2)
        for _ in range(100):
            time.sleep(0.3)
            if new := set(glob.glob(f"{self.work}/screen-*.png")) - before:
                time.sleep(2)
                os.replace(new.pop(), f"{self.work}/{name}.png")
                return True
        return False

    def look(self, name):
        """그 장의 (색의 수, 아래 패널 자리에서 가장 흔한 색의 비율). 검은 바탕에 커서뿐이면 색이 열도 안 되고, 바탕 그림만 있으면 비율이 낮다(0.10. 패널은 비쳐 보여 0.39).
        fake-screen.c 가 쓰는 꼴(RGB, 거르개 0)만 안다"""
        with open(f"{self.work}/{name}.png", "rb") as f:
            png = f.read()
        width, size = struct.unpack(">I", png[16:20])[0], struct.unpack(">I", png[33:37])[0]
        raw = zlib.decompress(png[41:41 + size])
        row = 1 + width * 3
        line = lambda y, step: [raw[y * row + 1 + x * 3:y * row + 4 + x * 3] for x in range(0, width, step)]
        height = len(raw) // row
        panel = line(height - 14, 1)
        return len({c for y in range(0, height, 4) for c in line(y, 4)}), max(map(panel.count, set(panel))) / width

    # ---- 콘솔 ----

    def text(self):
        try:
            with open(self.console, errors="replace") as f:
                return f.read().replace("\r", "")
        except FileNotFoundError:
            return ""

    def printed(self, pattern, timeout):
        end = time.time() + timeout
        while time.time() < end and self.qemu.poll() is None:
            if m := re.search(pattern, self.text()):
                return m.group(0)
            time.sleep(0.05)
        return None

    # ---- 끄기 ----

    def cut(self):
        """전원을 끊는다: 게스트가 디스크로 보내지 않은 것은 사라진다"""
        self.closing = True
        self.qemu.send_signal(signal.SIGKILL)
        self._gone()

    def power_off(self, timeout=30):
        """앱처럼 끄라고 하고 기다린다. 걸린 초, 한도를 넘으면 None"""
        start = time.time()
        self.ask(do="poweroff")
        try:
            self.qemu.wait(timeout)
            took = time.time() - start
        except subprocess.TimeoutExpired:
            took = None
        self.closing = True
        if took is None:
            self.qemu.kill()
        self._gone()
        return took

    def _gone(self):
        self.qemu.wait()
        with self.lock:   # closing 을 적은 뒤다: 여기서부터 _keep_screen 이 바꾸지 않는다
            host = self.host
        if host:
            host.terminate()
            try:
                host.wait(20)
            except subprocess.TimeoutExpired:
                host.kill()
                host.wait()
        if self.swap:
            try:
                self.swap.wait(20)   # 게스트가 끊으면 스스로 끝난다
            except subprocess.TimeoutExpired:
                self.swap.kill()
                self.swap.wait()
        if os.path.exists(self.mem_file):
            os.unlink(self.mem_file)
