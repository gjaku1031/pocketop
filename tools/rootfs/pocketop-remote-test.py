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
- config 의 RemoteForward 등 통로 밖의 것이 있는 Host 는 열지 않고, ControlMaster/ControlPersist 가 있어도 닫은 뒤 ssh 가 남지 않는다
- 허용 창에 보인 닿을 곳과 지금 풀린 곳이 다르면 열지 않는다
sshd 가 없으면 이것들은 건너뛴다(GitHub Actions 에서는 경고). 가짜 ssh 로 하는 FakeSshTest 는 늘 돈다 (CI 가 지키는 것):
ssh 에 주는 옵션과 `--` 자리, 토큰은 표준 입력으로만, ssh -G 로 거절, 이름 거르기, 서버가 준 이상한 홈, 닫으면 ssh 가 끝남.
usage: tools/rootfs/pocketop-remote-test.py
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
    print("::warning title=원격 통로 시험::sshd·ssh 가 없어 끝-끝 시험을 건너뜀 (tools/ci/user-sshd.sh 의 로그를 본다)")


def ssh_left(mark):
    """mark(시험의 임시 폴더)를 명령줄에 단 ssh 프로세스들 (닫은 뒤 남은 것이 없어야 한다)"""
    left = []
    for pid in filter(str.isdigit, os.listdir("/proc")):
        try:
            cmd = pathlib.Path("/proc", pid, "cmdline").read_bytes().split(b"\0")
        except OSError:
            continue
        # 진짜 ssh (argv[0] = ssh, mux 마스터는 "ssh: …[mux]") 와 가짜 ssh (python3 <임시>/ssh). sshd 는 빼고
        if any(os.path.basename(c) == b"ssh" or c.startswith(b"ssh: ") for c in cmd[:2]) and any(mark.encode() in c for c in cmd):
            left.append(b" ".join(cmd).decode("utf-8", "replace"))
    return left


def wait_gone(mark, seconds=10):
    deadline = time.time() + seconds
    while ssh_left(mark) and time.time() < deadline:
        time.sleep(0.2)
    return ssh_left(mark)


FAKE_SSH = r'''#!/usr/bin/python3
# 가짜 ssh: 받은 argv 와 표준 입력을 적고, -G 에는 정해 둔 글을, 서버 맞추기에는 홈을, 통로에는 ready 를 낸다
import json, os, sys, time
d = os.environ["FAKE_DIR"]
n = len([x for x in os.listdir(d) if x.startswith("call-")])
rec = {"argv": sys.argv[1:], "pid": os.getpid()}
def save():
    with open(os.path.join(d, "call-%d.json" % n), "w") as f:
        json.dump(rec, f)
def hang(name):   # 답하지 않는 서버처럼
    if os.path.exists(os.path.join(d, name)):
        time.sleep(60)
if "-G" in sys.argv:
    save()
    hang("hang-G")
    sys.stdout.write(open(os.path.join(d, "G")).read())
    sys.exit(0)
if sys.argv[-2:] == ["python3", "-"]:
    rec["stdin"] = sys.stdin.read()[:200]
    save()
    hang("hang-prep")
    print("@pocketop-remote ok " + open(os.path.join(d, "home")).read())
    sys.exit(0)
rec["stdin"] = sys.stdin.readline()
save()
print("@pocketop-remote ready", flush=True)
if os.path.exists(os.path.join(d, "drop")):   # 망이 끊긴 진짜 ssh 처럼
    sys.exit(255)
while sys.stdin.buffer.read(4096):
    pass
rec["closed"] = True
save()
'''

G_OK = """user me
hostname 192.0.2.10
port 22
proxyjump none
controlmaster false
forwardagent no
forwardx11 no
tunnel false
sessiontype default
stdinnull no
forkafterauthentication no
"""


class FakeSshTest(unittest.TestCase):
    """sshd 없이 늘 돈다: pocketop-remote 가 ssh 를 어떻게 부르는지 (POCKETOP_SSH 를 가짜 ssh 로)"""

    def setUp(self):
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="pf-"))
        self.addCleanup(shutil.rmtree, self.tmp, True)
        (self.tmp / "ssh").write_text(FAKE_SSH)
        os.chmod(self.tmp / "ssh", 0o755)
        (self.tmp / "G").write_text(G_OK)
        (self.tmp / "home").write_text("/srv/fake")
        (self.tmp / "config").write_text("Host dev\n  HostName 192.0.2.10\nHost *.example.com !bad -dash\n  User x\nInclude other\nHost Other.Name_1\n")

    def env(self):
        e = {k: v for k, v in os.environ.items() if not k.startswith(("SSH_AUTH", "POCKETOP"))}
        e.update(FAKE_DIR=str(self.tmp), POCKETOP_SSH=str(self.tmp / "ssh"), POCKETOP_SSH_CONFIG=str(self.tmp / "config"),
                 POCKETOP_CLIENT=str(CLIENT), POCKETOP_SOCKET="/run/pocketop/pocketop.sock", LANG="ko_KR.UTF-8")
        return e

    def run_remote(self, *argv, token=TOKEN, wait=True, like_app=False):
        # like_app: 앱이 띄운 것처럼 SIGTERM 이 막힌 채 (F-61)
        block = (lambda: signal.pthread_sigmask(signal.SIG_BLOCK, [signal.SIGTERM])) if like_app else None
        p = subprocess.Popen([sys.executable, str(REMOTE)] + list(argv), stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                             env=self.env(), universal_newlines=True, preexec_fn=block)
        self.addCleanup(RemoteTest.finish, p)
        p.stdin.write(token + "\n")
        p.stdin.flush()
        if wait:
            out, _ = p.communicate(timeout=30)
            return p, out.strip().splitlines()
        return p, None

    def calls(self):
        got = []
        for f in sorted(self.tmp.glob("call-*.json"), key=lambda x: int(x.stem.split("-")[1])):
            got.append(json.loads(f.read_text()))
        return got

    def test_ssh_에_주는_옵션과_토큰(self):
        p, _ = self.run_remote("dev", "60", "me@192.0.2.10:22", wait=False)
        self.assertEqual("@ready", p.stdout.readline().strip())
        calls = self.calls()
        self.assertEqual(3, len(calls), calls)
        g, prep, tunnel = calls
        self.assertIn("-G", g["argv"])
        must = ["BatchMode=yes", "ForwardAgent=no", "ForwardX11=no", "ForwardX11Trusted=no", "PermitLocalCommand=no", "ControlMaster=no",
                "ControlPath=none", "ControlPersist=no", "Tunnel=no", "RemoteCommand=none"]
        for c in (g, prep, tunnel):
            a = c["argv"]
            for opt in must:
                self.assertIn(opt, a, (opt, a))
                self.assertEqual("-o", a[a.index(opt) - 1])
            self.assertEqual("dev", a[a.index("--") + 1], "Host 는 -- 바로 뒤")
            self.assertNotIn(TOKEN, " ".join(a), "토큰은 argv 에 없다")
        self.assertIn("-T", prep["argv"])
        self.assertIn("-R", tunnel["argv"])
        self.assertIn("ExitOnForwardFailure=yes", tunnel["argv"])
        r = tunnel["argv"][tunnel["argv"].index("-R") + 1]
        self.assertRegex(r, r"^/srv/fake/\.pocketop/r-[0-9a-f]{16}\.sock:/run/pocketop/pocketop\.sock$")
        self.assertEqual(TOKEN + "\n", tunnel["stdin"], "토큰은 통로 ssh 의 표준 입력으로만")
        self.assertNotIn(TOKEN, prep["stdin"])
        # 닫으면 통로 ssh 의 표준 입력을 닫고 ssh 가 끝난다
        p.send_signal(signal.SIGTERM)
        self.assertEqual("@closed stopped", p.stdout.readline().strip())
        p.wait(10)
        self.assertTrue(self.calls()[-1].get("closed"), "가짜 ssh 가 표준 입력의 끝을 보고 끝났다")
        self.assertEqual([], wait_gone(str(self.tmp)), "ssh 가 남지 않는다")

    def test_초가_0_이면_닫을_때까지_열려_있다(self):
        p, _ = self.run_remote("dev", "0", "me@192.0.2.10:22", wait=False)
        self.assertEqual("@ready", p.stdout.readline().strip())
        time.sleep(2)
        self.assertIsNone(p.poll(), "0 초는 곧바로 닫는 것이 아니라 한도 없음")
        p.send_signal(signal.SIGTERM)
        self.assertEqual("@closed stopped", p.stdout.readline().strip())
        p.wait(10)

    def test_연결이_끊긴_것과_죽임당한_것을_가른다(self):
        # 앱은 lost 일 때만 "통로가 끊김" 을 폰에 알린다 (remote.AndroidRemote)
        (self.tmp / "drop").touch()
        p, _ = self.run_remote("dev", "0", "me@192.0.2.10:22", wait=False)
        self.assertEqual("@ready", p.stdout.readline().strip())
        self.assertEqual("@closed lost", p.stdout.readline().strip(), "ssh 가 255 로 끝남: 망이 끊김")
        p.wait(10)
        (self.tmp / "drop").unlink()
        for sig in (signal.SIGTERM, signal.SIGKILL):
            p, _ = self.run_remote("dev", "0", "me@192.0.2.10:22", wait=False)
            self.assertEqual("@ready", p.stdout.readline().strip())
            os.kill(self.calls()[-1]["pid"], sig)   # 앱 종료·우분투 다시 설치가 우분투의 프로그램을 모두 끝낼 때
            self.assertEqual("@closed killed", p.stdout.readline().strip(), sig)
            p.wait(10)

    def test_SIGTERM_이_막힌_채_떠도_닫으라고_하면_곧_닫힌다(self):
        p, _ = self.run_remote("dev", "0", "me@192.0.2.10:22", wait=False, like_app=True)
        self.assertEqual("@ready", p.stdout.readline().strip())
        status = pathlib.Path("/proc", str(self.calls()[-1]["pid"]), "status").read_text()
        blocked = int(status.split("SigBlk:")[1].split()[0], 16)
        with self.subTest("통로 ssh 도 막힘을 물려받지 않는다"):
            self.assertEqual(0, blocked >> (signal.SIGTERM - 1) & 1)
        p.send_signal(signal.SIGTERM)
        self.assertEqual(0, p.wait(4), "앱은 10초 뒤 강제로 죽인다")
        self.assertEqual("@closed stopped", p.stdout.readline().strip())
        self.assertEqual([], wait_gone(str(self.tmp), 2), "ssh 가 남지 않는다")

    def test_SIGTERM_이_막힌_채_떠도_답을_기다리던_것이_곧_끝난다(self):
        for hang, argv, calls in (("hang-G", ("--resolve", "dev"), 1), ("hang-prep", ("dev", "0", "me@192.0.2.10:22"), 2)):
            with self.subTest(hang):
                for f in self.tmp.glob("call-*.json"):
                    f.unlink()
                (self.tmp / hang).touch()
                p, _ = self.run_remote(*argv, wait=False, like_app=True)
                deadline = time.time() + 10
                while len(list(self.tmp.glob("call-*.json"))) < calls and time.time() < deadline:
                    time.sleep(0.05)
                time.sleep(0.3)
                p.send_signal(signal.SIGTERM)
                try:
                    self.assertEqual(143, p.wait(4))
                    self.assertEqual([], wait_gone(str(self.tmp), 2), "ssh 가 남지 않는다")
                finally:
                    (self.tmp / hang).unlink()
                    for pid in [json.loads(f.read_text())["pid"] for f in self.tmp.glob("call-*.json")]:
                        try:
                            os.kill(pid, signal.SIGKILL)
                        except ProcessLookupError:
                            pass
                    RemoteTest.finish(p)

    def test_통로_밖의_것이_설정된_Host_는_ssh_를_잇지_않는다(self):
        for extra, word in (("remoteforward 127.0.0.1:9 127.0.0.1:22\n", "remoteforward"), ("localforward 127.0.0.1:9 127.0.0.1:22\n", "localforward"),
                            ("dynamicforward 127.0.0.1:1080\n", "dynamicforward"), ("forkafterauthentication yes\n", "forkafterauthentication"),
                            ("stdinnull yes\n", "stdinnull")):
            for f in self.tmp.glob("call-*.json"):
                f.unlink()
            g = G_OK.replace("forkafterauthentication no\n", "") if "fork" in extra else G_OK.replace("stdinnull no\n", "") if "stdin" in extra else G_OK
            (self.tmp / "G").write_text(g + extra)
            for argv in (("--resolve", "dev"), ("dev", "60", "me@192.0.2.10:22")):
                p, out = self.run_remote(*argv)
                self.assertTrue(out[-1].startswith("@fail ") and word in out[-1], (extra, out))
                self.assertEqual(2, p.returncode)
            self.assertTrue(all("-G" in c["argv"] for c in self.calls()), "-G 말고는 ssh 를 부르지 않는다")
        (self.tmp / "G").write_text(G_OK.replace("tunnel false", "tunnel point-to-point"))
        self.assertIn("tunnel", self.run_remote("--resolve", "dev")[1][-1])

    def test_닿을_곳을_읽고_다르면_열지_않는다(self):
        self.assertEqual(["@dest me@192.0.2.10:22"], self.run_remote("--resolve", "dev")[1])
        (self.tmp / "G").write_text(G_OK.replace("proxyjump none", "proxyjump jump.example.com"))
        self.assertEqual(["@dest me@192.0.2.10:22 via jump.example.com"], self.run_remote("--resolve", "dev")[1])
        for f in self.tmp.glob("call-*.json"):
            f.unlink()
        p, out = self.run_remote("dev", "60", "me@192.0.2.10:22")
        self.assertTrue(out[-1].startswith("@fail ") and "points elsewhere" in out[-1], out)
        self.assertEqual(1, len(self.calls()), "서버에 붙지 않는다")
        (self.tmp / "G").write_text(G_OK.replace("hostname 192.0.2.10", "hostname 192.0.2.10\x1b]52;c;eA==\x07"))
        line = self.run_remote("--resolve", "dev")[1][-1]
        self.assertNotIn("\x1b", line, "제어 글자는 걷는다")

    def test_이름은_config_의_Host_만(self):
        for bad in ("*.example.com", "!bad", "-dash", "other", "nosuch", "-oProxyCommand=x", "a b"):
            p, out = self.run_remote("--resolve", bad)
            self.assertTrue(out and out[-1].startswith("@fail "), (bad, out))
        self.assertEqual([], self.calls(), "ssh 를 부르지 않는다")
        self.assertTrue(self.run_remote("--resolve", "Other.Name_1")[1][-1].startswith("@dest "))

    def test_서버가_준_이상한_홈은_쓰지_않는다(self):
        for home in ("/a:b", "/has space", "relative", "/" + "x" * 100):
            for f in self.tmp.glob("call-*.json"):
                f.unlink()
            (self.tmp / "home").write_text(home)
            p, out = self.run_remote("dev", "60", "me@192.0.2.10:22")
            self.assertTrue(out[-1].startswith("@fail ") and "home path" in out[-1], (home, out))
            self.assertFalse(any("-R" in c["argv"] for c in self.calls()), "통로를 열지 않는다")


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

Host fwd
  HostName 127.0.0.1
  Port {cls.port}
  IdentityFile {t}/guest/.ssh/id
  IdentitiesOnly yes
  UserKnownHostsFile {t}/guest/.ssh/known_hosts
  RemoteForward 127.0.0.1:{free_port()} 127.0.0.1:{free_port()}

Host cm
  HostName 127.0.0.1
  Port {cls.port}
  IdentityFile {t}/guest/.ssh/id
  IdentitiesOnly yes
  UserKnownHostsFile {t}/guest/.ssh/known_hosts
  ControlMaster auto
  ControlPath {t}/cm-%C
  ControlPersist 60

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

    def resolve(self, host):
        r = subprocess.run([sys.executable, str(REMOTE), "--resolve", host], stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                           env=self.env(), universal_newlines=True, timeout=30)
        return r.stdout.strip()

    def start(self, host, seconds=60, token=TOKEN, dest=None):
        if dest is None:
            got = self.resolve(host)
            dest = got[len("@dest "):] if got.startswith("@dest ") else "x"
        p = subprocess.Popen([sys.executable, str(REMOTE), host, str(seconds), dest], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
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
        self.assertIn("the tunnel is closed", r.stderr)
        self.assertEqual([], wait_gone(str(self.tmp)), "닫으면 ssh 가 남지 않는다")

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
        self.assertTrue(line.startswith("@fail ") and "host key" in line, line)
        p.wait(10)

    def test_6_통로_밖의_포워딩이_있는_Host_는_열지_않는다(self):
        line = self.resolve("fwd")
        self.assertTrue(line.startswith("@fail ") and "remoteforward" in line, line)
        p = self.start("fwd", dest="me@127.0.0.1:22")
        line = self.first_line(p)
        self.assertTrue(line.startswith("@fail ") and "remoteforward" in line, line)
        p.wait(10)
        self.assertEqual([], wait_gone(str(self.tmp)))

    def test_7_ControlPersist_가_있어도_닫으면_ssh_가_남지_않는다(self):
        p = self.start("cm")
        self.assertEqual("@ready", self.first_line(p))
        self.assertEqual(0, self.server_cli("help").returncode)
        p.send_signal(signal.SIGTERM)
        self.assertEqual("@closed stopped", self.first_line(p))
        p.wait(10)
        self.assertEqual([], wait_gone(str(self.tmp)), "마스터가 배경에 남지 않는다")
        self.assertFalse(list(self.tmp.glob("cm-*")), "ControlPath 소켓을 만들지 않았다")

    def test_8_허용한_곳과_다르면_열지_않는다(self):
        p = self.start("testsrv", dest="me@192.0.2.99:22")
        line = self.first_line(p)
        self.assertTrue(line.startswith("@fail ") and "points elsewhere" in line, line)
        p.wait(10)

    def test_5_토큰은_표준_입력으로만(self):
        p = self.start("testsrv", token="not-a-token")
        self.assertEqual("@fail token", self.first_line(p))
        p.wait(10)


if __name__ == "__main__":
    unittest.main(verbosity=1)
