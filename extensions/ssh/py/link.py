"""머신에 붙여 둔 ssh 하나. 값을 볼 때마다 로그인하지 않으려고 `sh -s` 를 띄워 두고 한 줄씩 시킨다.

ControlMaster 는 쓰지 못한다: 폰의 앱은 link() 를 부를 수 없다 (FINDINGS F-144). 묻지 않고(BatchMode) 붙으므로 암호를 건 키로는 되지 않는다."""
import os
import select
import subprocess
import threading
import time

from paths import LIB

# 붙지 못한 까닭: 닿지 않음 · 로그인이 안 됨 · 처음 보는 호스트 키 · 호스트 키가 바뀜 · 로그인은 됐지만 sh 가 없음 (Windows)
AWAY, DENIED, NEW_KEY, CHANGED_KEY, NO_SHELL = "away", "denied", "new-key", "changed-key", "no-shell"
DOWN = (AWAY, DENIED, NEW_KEY, CHANGED_KEY)
OPTIONS = ["-o", "BatchMode=yes", "-o", "ConnectTimeout=8", "-o", "ServerAliveInterval=15", "-o", "ServerAliveCountMax=2", "-o", "LogLevel=ERROR"]

# 거쳐 갈 서버에 붙는 ssh 는 BatchMode 를 물려받지 않는다: 그것이 묻는 것도 답 없이 실패하게 한다
SILENT = {"SSH_ASKPASS": "/usr/bin/false", "SSH_ASKPASS_REQUIRE": "force"}


class Failed(Exception):
    """args[0] 은 위의 까닭"""


class Link:
    def __init__(self, host):
        self.host = host
        self.p = None
        self.left = b""
        self.used = 0.0
        self.lock = threading.Lock()

    def ask(self, line, timeout=10.0):
        """한 줄을 시키고 "@end" 까지의 글을 받는다. 붙어 있지 않으면 먼저 붙는다"""
        with self.lock:
            self.used = time.monotonic()
            if self.p is None or self.p.poll() is not None:
                self._open()
            try:
                return self._ask(line, timeout)
            except Failed:
                self._close()
                raise

    def ping(self):
        """한 번 다녀오는 시간 (ms)"""
        begin = time.monotonic()
        self.ask("echo @end")
        return round((time.monotonic() - begin) * 1000)

    def close(self):
        with self.lock:
            self._close()

    def _open(self):
        self._close()
        self.left = b""
        self.p = subprocess.Popen(["ssh"] + OPTIONS + [self.host, "sh -s"], env=dict(os.environ, **SILENT), stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        os.set_blocking(self.p.stdout.fileno(), False)
        with open(os.path.join(LIB, "probe.sh"), encoding="utf-8") as f:
            script = f.read()
        try:
            self._ask(script + "\necho @end", 15.0)
        except Failed:
            self._close()
            raise

    def _ask(self, line, timeout):
        try:
            self.p.stdin.write(line.encode() + b"\n")
            self.p.stdin.flush()
        except OSError:
            raise self._why() from None
        end = time.monotonic() + timeout
        while True:
            head, sep, rest = (b"\n" + self.left).partition(b"\n@end\n")
            if sep:
                self.left = rest
                return head.decode("utf-8", "replace").strip("\n")
            wait = end - time.monotonic()
            if wait <= 0 or not select.select([self.p.stdout], [], [], wait)[0]:
                raise Failed(AWAY)
            got = self.p.stdout.read(65536)
            if not got:
                raise self._why()
            self.left += got

    def _why(self):
        """ssh 가 끝났다: 스스로 실패했으면 255, 아니면 머신의 명령이 낸 코드다"""
        try:
            code = self.p.wait(3)
        except subprocess.TimeoutExpired:
            return Failed(AWAY)
        if code != 255:
            return Failed(NO_SHELL)
        said = self.p.stderr.read(4096).decode("utf-8", "replace").lower()
        if "host key verification failed" in said:   # 거쳐 가는 서버의 것도 같은 글이다
            return Failed(CHANGED_KEY if "identification has changed" in said else NEW_KEY)
        return Failed(DENIED if "permission denied" in said or "host key" in said else AWAY)

    def _close(self):
        p, self.p = self.p, None
        if p is None:
            return
        for pipe in (p.stdin, p.stdout):
            try:
                pipe.close()
            except OSError:
                pass
        if p.poll() is None:
            p.terminate()
            try:
                p.wait(2)
            except subprocess.TimeoutExpired:
                p.kill()
                p.wait()
        p.stderr.close()
