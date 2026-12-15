"""서버의 에이전트가 폰의 Pocketop MCP 를 쓰게 잇는다 (#210, ADR-0066).

켜고 끄는 것은 앱이다: 설정 › 개발자 옵션의 '서버의 에이전트가 Pocketop 쓰기'. 켜져 있으면 앱이 MCP 소켓 옆에 표시 파일(mcp-servers)을 두고,
이 서비스가 그것을 보고 통로를 연다. 끄면 앱이 그 자리에서 서버의 연결을 끊고 표시를 지운다. 이 서비스는 그것을 보고 통로를 닫고
서버에 넣은 것을 뺀다.

어느 서버에 여나: 이번에 Pocketop 으로 붙은 서버들, '서버 지켜보기' 를 켰으면 목록의 모든 서버. 서버마다 ssh 연결 하나를 열어 두므로
지켜보기를 켜기 전에는 모든 서버에 로그인하지 않는다는 이 확장의 약속을 따른다. 한 번 연 통로는 앱이 끄거나 우분투가 내려갈 때까지 둔다:
사람이 끊고 나간 뒤에도 서버의 herdr 에서 혼자 도는 에이전트가 쓰게.

통로는 역방향 포워딩으로 서버의 ~/.pocketop/mcp.sock 을 우분투의 중계 소켓에 잇는다. 중계는 앱의 MCP 소켓에 다리(deck-mcp)와 같은 첫 줄과
서버 이름을 보낸 뒤 바이트만 옮긴다. 앱은 이 확장이 띄운 중계만, 켜져 있을 때만 받는다 (mcp.McpAuth).
서버에는 비밀값을 두지 않는다: 그 소켓(0600, 0700 폴더)에 닿는 것은 그 서버의 그 계정과 root 뿐이다. TCP 포트는 쓰지 않는다.
서버 쪽의 일(다리 놓기, Claude Code 설정에 넣고 빼기)은 lib/mcp-remote 를 서버의 python3 으로 돌린다."""
import hashlib
import json
import os
import re
import socket
import struct
import subprocess
import threading
import time

import machines
from link import OPTIONS, SILENT
from paths import LIB, STATE, attached, setting

HERE = os.path.join(STATE, "mcp")
PLACED = os.path.join(HERE, "placed")   # 다리를 놓고 Claude Code 에 넣은 서버들 (json 목록): 끄거나 지울 때 뺀다
SOCKETS = os.path.join(HERE, "s")
APP_SOCKET = os.environ.get("DECK_MCP_SOCKET", "/run/deck/mcp.sock")
APP_TOKEN = os.environ.get("DECK_MCP_TOKEN", os.path.join(os.path.dirname(APP_SOCKET), "mcp.token"))
# 앱이 켜 두었다는 표시 (mcp.McpSocket 이 쓰고 지운다). 힌트일 뿐이다: 같은 uid 의 프로그램도 만들 수 있고,
# 그러면 이 서비스가 통로를 열고 서버의 설정을 고치지만, 받을지는 앱이 첫 줄마다 제 스위치로 다시 본다
GATE = os.environ.get("DECK_MCP_SERVERS", os.path.join(os.path.dirname(APP_SOCKET), "mcp-servers"))
# 다시 붙는 간격(초): 늘려 가며. 이만큼 붙어 있었으면 처음부터
BACKOFF, STEADY_S = (30, 60, 120, 240, 300), 60
# 앱의 스위치와 붙은 서버를 보는 간격, 서버에서 빼지 못한 것을 다시 보는 간격
LOOK_S, RETRY_S = 15, 300


def _read(path):
    try:
        with open(path, encoding="utf-8") as f:
            v = json.load(f)
        return [n for n in v if isinstance(n, str) and machines.NAME.fullmatch(n)] if isinstance(v, list) else []
    except (OSError, ValueError):
        return []


def _write(path, value):
    os.makedirs(HERE, mode=0o700, exist_ok=True)
    with open(path + ".new", "w", encoding="utf-8") as f:
        json.dump(value, f, ensure_ascii=False)
    os.replace(path + ".new", path)


_placed_lock = threading.Lock()


def placed():
    return _read(PLACED)


def _mark(name, on):
    with _placed_lock:
        now = [n for n in _read(PLACED) if n != name]
        _write(PLACED, now + [name] if on else now)


def gate():
    """앱의 개발자 옵션에서 켜 두었나"""
    return os.path.exists(GATE)


def _ssh_failed(code, said):
    """서버에서 할 일이 끝나지 못한 까닭 (로그에 남는 낱말)"""
    said = said.lower()
    if code == 127 or "python3: not found" in said or "python3: command not found" in said:
        return "no-python"
    if "permission denied" in said or "host key" in said:
        return "denied"
    if "forwarding failed" in said:
        return "forward"
    return "away"


# 서버가 알려 준 홈: -R 의 "<서버 경로>:<우분투 경로>" 에 그대로 들어가므로 절대 경로이고 : 와 빈칸·제어 문자가 없어야 한다
HOME_PATH = re.compile(r"/[^\s:\x00-\x1f\x7f]{0,200}")


def answer(text):
    """서버 쪽 스크립트가 낸 글에서 마지막 "@pocketop-mcp <결과> <홈>" → (결과, 홈). 없으면 None, 홈이 이상하면 ("bad-home", None)"""
    for line in reversed(text.splitlines()):
        if line.startswith("@pocketop-mcp "):
            parts = line.split(" ", 2)
            if len(parts) < 3 or not HOME_PATH.fullmatch(parts[2]):
                return "bad-home", None
            return parts[1], parts[2]
    return None


def remote(name, action, timeout=30):
    """서버에서 할 일 하나 → (결과 낱말, 서버의 홈 또는 None)"""
    with open(os.path.join(LIB, "mcp-remote"), encoding="utf-8") as f:
        script = f.read()
    bridge = ""
    if action == "add":
        with open(os.path.join(LIB, "mcp-bridge"), encoding="utf-8") as f:
            bridge = f.read()
    script += "\nmain(%r, %r)\n" % (action, bridge)
    try:
        p = subprocess.run(["ssh"] + OPTIONS + [name, "python3 -"], input=script.encode(), env=dict(os.environ, **SILENT),
                           stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout, check=False)
    except subprocess.TimeoutExpired:
        return "away", None
    got = answer(p.stdout.decode("utf-8", "replace"))
    if got:
        return got
    return _ssh_failed(p.returncode, p.stderr.decode("utf-8", "replace")), None


def local_socket(name):
    """우분투 쪽 중계 소켓. 유닉스 소켓 경로의 한도(108)를 넘지 않게 이름을 줄인다"""
    return os.path.join(SOCKETS, hashlib.sha256(name.encode()).hexdigest()[:16] + ".sock")


# ---- 중계 ----
def _pump(src, dst):
    try:
        while True:
            data = src.recv(65536)
            if not data:
                break
            dst.sendall(data)
    except OSError:
        pass
    try:
        dst.shutdown(socket.SHUT_WR)
    except OSError:
        pass


def hello(name):
    """앱의 MCP 소켓에 붙어 첫 줄을 주고받는다 → 붙은 소켓. 앱이 받지 않으면 OSError"""
    with open(APP_TOKEN, encoding="ascii") as f:
        token = f.read().strip()
    app = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    try:
        app.settimeout(10)
        app.connect(APP_SOCKET)
        app.sendall(("deck-mcp 1 %s server %s\n" % (token, name)).encode())
        line = b""
        while not line.endswith(b"\n") and len(line) < 4096:
            c = app.recv(1)   # 뒤에 오는 JSON 을 먹지 않게 하나씩
            if not c:
                break
            line += c
        if line.strip() != b"ok":
            raise OSError("앱이 받지 않음: " + line.decode("utf-8", "replace").strip()[:200])
        app.settimeout(None)
        return app
    except BaseException:
        app.close()
        raise


def _peer_pid(s):
    return struct.unpack("3i", s.getsockopt(socket.SOL_SOCKET, socket.SO_PEERCRED, 12))[0]


def descends(pid, root):
    """pid 가 root 이거나 그 후손인가: /proc 의 부모를 따라 올라간다"""
    for _ in range(32):
        if pid == root:
            return True
        if pid <= 1:
            return False
        try:
            with open("/proc/%d/stat" % pid, "rb") as f:
                stat = f.read()
            pid = int(stat[stat.rindex(b")") + 2:].split()[1])   # 이름에 빈칸과 괄호가 들 수 있다
        except (OSError, ValueError, IndexError):
            return False
    return False


class Tunnel:
    """서버 하나의 통로: 중계 소켓과 그것을 서버로 잇는 ssh"""

    def __init__(self, name):
        self.name = name
        self.stopped = threading.Event()
        self.lock = threading.Lock()
        self.proc = None
        self.server = None
        self.open = set()   # 열린 중계 연결 (양쪽 소켓)
        self.thread = threading.Thread(target=self._run, daemon=True)

    def start(self):
        self.thread.start()

    def stop(self):
        """그 자리에서 끊는다: ssh, 중계 소켓, 열린 연결 모두"""
        self.stopped.set()
        with self.lock:
            proc, server, conns = self.proc, self.server, list(self.open)
            self.open.clear()
        if proc and proc.poll() is None:
            proc.terminate()
            try:
                proc.wait(3)
            except subprocess.TimeoutExpired:
                proc.kill()
        for s in [server] + conns:
            if s is None:
                continue
            try:
                s.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
            s.close()
        try:
            os.unlink(local_socket(self.name))
        except OSError:
            pass
        print("폰 MCP: %s 통로를 닫음" % self.name, flush=True)

    def _listen(self):
        os.makedirs(SOCKETS, mode=0o700, exist_ok=True)
        os.chmod(SOCKETS, 0o700)
        path = local_socket(self.name)
        try:
            os.unlink(path)
        except FileNotFoundError:
            pass
        s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        s.bind(path)
        s.listen(8)
        with self.lock:
            if self.stopped.is_set():
                s.close()
                return
            self.server = s
        threading.Thread(target=self._accept, args=(s,), daemon=True).start()

    def _accept(self, server):
        while not self.stopped.is_set():
            try:
                client, _ = server.accept()
            except OSError:
                return
            threading.Thread(target=self._relay, args=(client,), daemon=True).start()

    def _relay(self, client):
        # 중계 소켓은 0700 폴더에 있어도 우분투의 같은 uid 프로그램(다른 확장 포함)이 붙을 수 있다. 그것이 '서버의 에이전트' 로
        # 앱에 붙으면 앱의 조상 검사(ADR-0048)를 건너뛴다: 이 통로의 ssh(와 그 후손)가 연 연결만 잇는다
        with self.lock:
            proc = self.proc
        try:
            peer = _peer_pid(client)
        except OSError:
            peer = 0
        if proc is None or proc.poll() is not None or not descends(peer, proc.pid):
            print("폰 MCP: %s 의 중계 소켓에 통로 밖의 프로그램(pid %d)이 붙어 거절함" % (self.name, peer), flush=True)
            client.close()
            return
        try:
            app = hello(self.name)
        except OSError as e:
            print("폰 MCP: %s 의 연결을 앱에 잇지 못함: %s" % (self.name, e), flush=True)
            client.close()
            return
        with self.lock:
            if self.stopped.is_set():
                app.close()
                client.close()
                return
            self.open.update((client, app))
        print("폰 MCP: %s 의 에이전트가 붙음" % self.name, flush=True)
        t1 = threading.Thread(target=_pump, args=(client, app), daemon=True)
        t1.start()
        _pump(app, client)
        t1.join()
        with self.lock:
            self.open.discard(client)
            self.open.discard(app)
        client.close()
        app.close()
        print("폰 MCP: %s 의 에이전트가 끊음" % self.name, flush=True)

    def _run(self):
        tries = 0
        try:
            self._listen()
        except OSError as e:
            print("폰 MCP: %s 의 중계 소켓을 열지 못함: %s" % (self.name, e), flush=True)
            return
        while not self.stopped.is_set():
            began = time.monotonic()
            why = self._once()
            if self.stopped.is_set():
                return
            print("폰 MCP: %s 통로가 끊김 (%s)" % (self.name, why), flush=True)
            tries = 0 if time.monotonic() - began >= STEADY_S else tries + 1
            self.stopped.wait(BACKOFF[min(tries, len(BACKOFF) - 1)])

    def _once(self):
        """서버를 준비하고 ssh 를 띄워 끝날 때까지 → 끊긴 까닭 낱말"""
        _mark(self.name, True)   # 먼저 적는다: 답을 못 받아도 끌 때 빼 보게
        got, home = remote(self.name, "add")   # 홈의 꼴은 answer 가 보았다
        if home is None or got == "unwritable":
            return got
        if self.stopped.is_set():
            return "stopped"
        argv = ["ssh", "-N", "-T", "-o", "ExitOnForwardFailure=yes"] + OPTIONS + ["-R", "%s/.pocketop/mcp.sock:%s" % (home, local_socket(self.name)), self.name]
        with self.lock:
            if self.stopped.is_set():
                return "stopped"
            self.proc = subprocess.Popen(argv, env=dict(os.environ, **SILENT), stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
        proc = self.proc
        print("폰 MCP: %s 통로를 엶 (%s)" % (self.name, got), flush=True)
        said = proc.stderr.read().decode("utf-8", "replace")
        code = proc.wait()
        proc.stderr.close()
        return _ssh_failed(code, said)


class Agents:
    """앱이 켜 두었으면 서버마다 통로 하나. 서비스가 쥔다"""

    def __init__(self):
        self.tunnels = {}
        self.seen = set()     # 이번에 붙은 서버들
        self.retry_at = 0.0

    def start(self):
        threading.Thread(target=self._loop, daemon=True).start()

    def _loop(self):
        while True:
            try:
                self.look()
            except Exception as e:   # 이 스레드가 죽으면 끈 뒤에도 통로가 남는다
                print("폰 MCP: 보지 못함: %s" % e, flush=True)
            time.sleep(LOOK_S)

    def look(self):
        """앱의 스위치와 붙은 서버를 보고 통로를 맞춘다"""
        names = machines.every()
        now = attached()
        if now in names:
            self.seen.add(now)
        want = [] if not gate() else names if setting("watch", False) else [n for n in names if n in self.seen]
        for n in [n for n in self.tunnels if n not in want]:
            self.tunnels.pop(n).stop()
            self.retry_at = 0.0   # 껐으면 서버에 넣은 것도 바로 뺀다
        for n in want:
            if n not in self.tunnels:
                print("폰 MCP: %s 통로를 준비함" % n, flush=True)
                self.tunnels[n] = Tunnel(n)
                self.tunnels[n].start()
        if time.monotonic() >= self.retry_at:
            self.retry_at = time.monotonic() + RETRY_S
            for n in placed():
                if n in self.tunnels:
                    continue
                if n not in names:
                    print("폰 MCP: %s 이(가) 목록에 없어 서버에 넣은 것을 빼지 못한 채 잊음" % n, flush=True)
                    _mark(n, False)
                    continue
                got, _ = remote(n, "remove")
                print("폰 MCP: %s 에서 뺌: %s" % (n, got), flush=True)
                if got == "removed":
                    _mark(n, False)


def forget_all(timeout=20):
    """확장을 지운다: 다리를 놓은 서버 모두에서 뺀다. 닿지 않은 서버에는 죽은 소켓을 가리키는 항목이 남는다"""
    for n in placed():
        got, _ = remote(n, "remove", timeout)
        print("%s: %s" % (n, got), flush=True)
        if got == "removed":
            _mark(n, False)
