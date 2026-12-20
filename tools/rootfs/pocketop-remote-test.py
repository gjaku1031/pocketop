#!/usr/bin/python3
"""원격 통로 pocketop-remote 의 끝-끝 시험 (docs/REMOTE.md). 폰 없이 이 컴퓨터에서, 십여 초.
이 사용자로 sshd 를 높은 포트에 띄워 '서버' 로 쓰고(서버의 홈은 임시 폴더, ForceCommand 로 바꾼다), 앱 대신 가짜 명령 소켓을 연다.
진짜 ssh 로 `ssh -R` 을 걸어 보는 것:
- 통로로 서버의 ~/.pocketop/pocketop help 가 돌고, 첫 줄이 통로 토큰이다 (게스트의 토큰이 아니다)
- 통로 끝은 명령 소켓뿐이다: 셸 명령을 보내도 셸이 열리지 않는다
- 닫으면(SIGTERM) 서버의 토큰 파일·소켓이 지워지고 서버의 명령줄은 '닫혀 있음' 으로 끝 코드 5
- 시간 한도가 지나면 닫는다
- ~/.ssh/config 에 없는 이름, ssh 의 옵션처럼 보이는 이름(-oProxyCommand=…)은 ssh 를 부르지 않고 거절한다
- 모르는 호스트 키는 묻지 않고 실패한다 (호스트 키 확인을 끄지 않는다)
sshd 가 없으면 건너뛴다(GitHub Actions 에서는 경고). usage: tools/rootfs/pocketop-remote-test.py
"""
import json
import os
import pathlib
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
REMOTE = ROOT / "guest/assets/linux/pocketop-remote"
CLIENT = ROOT / "guest/assets/linux/pocketop"
SSHD = shutil.which("sshd") or ("/usr/sbin/sshd" if os.path.exists("/usr/sbin/sshd") else None)
TOKEN = "ab" * 32


def free_port():
    s = socket.socket()
    s.bind(("127.0.0.1", 0))
    port = s.getsockname()[1]
    s.close()
    return port


def read_line(c):
    out = b""
    while not out.endswith(b"\n"):
        b = c.recv(1)
        if not b:
            break
        out += b
    return out.decode("utf-8", "replace").rstrip("\n")


class FakeApp:
    """앱의 command/CommandSocket 꼴: 첫 줄이 맞는 통로 토큰이어야 ok, 아니면 끝 줄 하나로 거절하고 닫는다"""

    def __init__(self, path):
        self.sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.sock.bind(str(path))
        self.sock.listen(8)
        self.hellos = []
        threading.Thread(target=self.serve, daemon=True).start()

    def serve(self):
        while True:
            try:
                c, _ = self.sock.accept()
            except OSError:
                return
            with c:
                try:
                    hello = read_line(c)
                    self.hellos.append(hello)
                    if hello != "pocketop-remote 1 " + TOKEN:
                        c.sendall(b'{"ok":false,"exit":2,"command":null,"text":"bad token"}\n')
                        continue
                    c.sendall(b"ok\n")
                    req = json.loads(read_line(c))
                    c.sendall((json.dumps({"ok": True, "exit": 0, "command": " ".join(req["argv"]), "text": "commands: " + " ".join(req["argv"])}) + "\n").encode())
                except (OSError, ValueError):
                    pass


# CI 에서 건너뛰면 실행 요약에 경고로 남긴다: 조용히 초록이 되면 시험이 돌았는지 모른다
if os.environ.get("GITHUB_ACTIONS") and not (SSHD and shutil.which("ssh")):
    print("::warning title=원격 통로 시험::sshd·ssh 가 없어 끝-끝 시험을 건너뜀 (러너에 openssh-server 필요)")


@unittest.skipUnless(SSHD and shutil.which("ssh"), "sshd·ssh 없음")
class RemoteTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = pathlib.Path(tempfile.mkdtemp(prefix="pr-"))   # 소켓 경로가 짧게
        t = cls.tmp
        for d in ("guest/.ssh", "server", "run", "etc"):
            (t / d).mkdir(parents=True)
        subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", str(t / "etc/host")], check=True)
        subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", str(t / "guest/.ssh/id")], check=True)
        shutil.copy(t / "guest/.ssh/id.pub", t / "etc/authorized_keys")
        cls.port = free_port()
        # 서버의 홈을 임시 폴더로: 이 컴퓨터의 진짜 홈에 아무것도 놓지 않는다
        (t / "etc/sshd_config").write_text(f"""Port {cls.port}
ListenAddress 127.0.0.1
HostKey {t}/etc/host
PidFile {t}/etc/sshd.pid
AuthorizedKeysFile {t}/etc/authorized_keys
PasswordAuthentication no
KbdInteractiveAuthentication no
UsePAM no
StrictModes no
AllowStreamLocalForwarding yes
AllowAgentForwarding no
X11Forwarding no
ForceCommand HOME={t}/server; export HOME; cd "$HOME" && eval "$SSH_ORIGINAL_COMMAND"
""")
        cls.sshd = subprocess.Popen([SSHD, "-D", "-e", "-f", str(t / "etc/sshd_config")], cwd="/", stderr=subprocess.DEVNULL)
        for _ in range(50):
            try:
                socket.create_connection(("127.0.0.1", cls.port), 0.2).close()
                break
            except OSError:
                time.sleep(0.1)
        host_pub = (t / "etc/host.pub").read_text().split()[:2]
        (t / "guest/.ssh/known_hosts").write_text(f"[127.0.0.1]:{cls.port} {' '.join(host_pub)}\n")
        (t / "guest/.ssh/config").write_text(f"""Host testsrv
  HostName 127.0.0.1
  Port {cls.port}
  User {os.environ.get('USER') or os.getlogin()}
  IdentityFile {t}/guest/.ssh/id
  IdentitiesOnly yes
  UserKnownHostsFile {t}/guest/.ssh/known_hosts

Host newkey
  HostName 127.0.0.1
  Port {cls.port}
  IdentityFile {t}/guest/.ssh/id
  IdentitiesOnly yes
  UserKnownHostsFile {t}/guest/.ssh/empty_known_hosts

Host *.example.com
  User nobody
""")
        cls.app = FakeApp(t / "run/pocketop.sock")

    @classmethod
    def tearDownClass(cls):
        cls.sshd.terminate()
        cls.sshd.wait(5)
        shutil.rmtree(cls.tmp, ignore_errors=True)

    def env(self):
        e = {k: v for k, v in os.environ.items() if not k.startswith(("SSH_AUTH", "POCKETOP"))}
        e.update(HOME=str(self.tmp / "guest"), POCKETOP_SOCKET=str(self.tmp / "run/pocketop.sock"), POCKETOP_CLIENT=str(CLIENT), POCKETOP_SSH_CONFIG=str(self.tmp / "guest/.ssh/config"), LANG="ko_KR.UTF-8")
        return e

    def start(self, host, seconds=60, token=TOKEN):
        p = subprocess.Popen([sys.executable, str(REMOTE), host, str(seconds)], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                             env=self.env(), universal_newlines=True)
        p.stdin.write(token + "\n")
        p.stdin.flush()
        self.addCleanup(self.finish, p)
        return p

    @staticmethod
    def finish(p):
        if p.poll() is None:
            p.kill()
        p.wait(10)
        for f in (p.stdin, p.stdout, p.stderr):
            try:
                f.close()
            except OSError:
                pass

    def first_line(self, p, timeout=30):
        got = []
        th = threading.Thread(target=lambda: got.append(p.stdout.readline()))
        th.start()
        th.join(timeout)
        self.assertTrue(got, "답 없음")
        return got[0].strip()

    def server_cli(self, *argv):
        e = {k: v for k, v in os.environ.items() if not k.startswith("POCKETOP")}
        e.update(HOME=str(self.tmp / "server"), LANG="ko_KR.UTF-8")
        return subprocess.run([sys.executable, str(self.tmp / "server/.pocketop/pocketop")] + list(argv), stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                              universal_newlines=True, env=e, timeout=20)

    def server_files(self):
        d = self.tmp / "server/.pocketop"
        return sorted(n for n in os.listdir(d)) if d.exists() else []

    def test_1_통로로_명령이_돌고_닫으면_끊긴다(self):
        p = self.start("testsrv")
        self.assertEqual("@ready", self.first_line(p), p.stderr.read() if p.poll() is not None else "")
        files = self.server_files()
        self.assertIn("pocketop", files)
        self.assertIn("remote", files)
        self.assertEqual(oct(os.stat(self.tmp / "server/.pocketop").st_mode & 0o777), "0o700")
        self.assertEqual(oct(os.stat(self.tmp / "server/.pocketop/remote").st_mode & 0o777), "0o600")
        r = self.server_cli("help")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual("commands: help", r.stdout.strip())
        self.assertEqual("pocketop-remote 1 " + TOKEN, self.app.hellos[-1], "통로 토큰을 보낸다 (게스트의 토큰이 아니다)")

        # 셸이 열리지 않는다: 통로 끝은 명령 소켓이고 첫 줄이 토큰이 아니면 끝 줄 하나로 닫힌다
        sock_name = (self.tmp / "server/.pocketop/remote").read_text().split()[0]
        s = socket.socket(socket.AF_UNIX)
        s.connect(str(self.tmp / "server/.pocketop" / sock_name))
        s.sendall(b"id; echo shell-opened\n")
        s.settimeout(10)
        answer = b""
        while True:
            chunk = s.recv(4096)
            if not chunk:
                break
            answer += chunk
        s.close()
        self.assertNotIn(b"shell-opened", answer)
        self.assertNotIn(b"uid=", answer)
        self.assertIn(b"bad token", answer)

        p.send_signal(signal.SIGTERM)
        self.assertEqual("@closed stopped", self.first_line(p))
        p.wait(10)
        deadline = time.time() + 10
        while "remote" in self.server_files() and time.time() < deadline:
            time.sleep(0.2)
        self.assertNotIn("remote", self.server_files(), "토큰 파일을 지운다")
        self.assertFalse(any(n.endswith(".sock") for n in self.server_files()), "소켓을 지운다")
        r = self.server_cli("help")
        self.assertEqual(5, r.returncode)
        self.assertIn("통로가 닫혀 있음", r.stderr)

    def test_2_시간_한도가_지나면_닫는다(self):
        p = self.start("testsrv", seconds=2)
        self.assertEqual("@ready", self.first_line(p))
        self.assertEqual("@closed time", self.first_line(p, 20))
        p.wait(10)

    def test_3_이름은_ssh_config_의_Host_만(self):
        marker = self.tmp / "injected"
        for bad in ("-oProxyCommand=touch " + str(marker), "-oProxyCommand=x", "nosuch", "x.example.com", "*.example.com", "a%h", "a b"):
            p = self.start(bad)
            line = self.first_line(p)
            self.assertTrue(line.startswith("@fail "), (bad, line))
            p.wait(10)
            self.assertEqual(2, p.returncode, bad)
        self.assertFalse(marker.exists(), "ProxyCommand 가 돌지 않았다")

    def test_4_모르는_호스트_키는_묻지_않고_실패한다(self):
        p = self.start("newkey")
        line = self.first_line(p)
        self.assertTrue(line.startswith("@fail ") and "호스트 키" in line, line)
        p.wait(10)

    def test_5_토큰은_표준_입력으로만(self):
        p = self.start("testsrv", token="not-a-token")
        self.assertEqual("@fail token", self.first_line(p))
        p.wait(10)


if __name__ == "__main__":
    unittest.main(verbosity=1)
