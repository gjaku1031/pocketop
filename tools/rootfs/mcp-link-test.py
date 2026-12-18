#!/usr/bin/env python3
"""guest/assets/linux/pocketop-mcp-link 시험 (#210, ADR-0066). 게스트 없이 돈다: 빈 홈, 이 기계의 sh 로 이어 주는 가짜 ssh, 앱의 MCP 소켓 흉내.

서버 이름이 할 일을 정한다: away = 닿지 않음. 나머지는 이 기계의 sh 로, 서버의 홈은 <홈>/<이름>.
사용법: python3 tools/rootfs/mcp-link-test.py"""
import importlib.machinery
import importlib.util
import json
import os
import shutil
import socket
import subprocess
import sys
import tempfile
import textwrap
import threading
import time
import unittest

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
ASSETS = os.path.join(REPO, "guest/assets/linux")

# 시험이 이 기계의 홈을 건드리지 않게, 모듈을 읽기 전에 홈부터 바꾼다
HOME = tempfile.mkdtemp(prefix="mcp-link-")
LIB = tempfile.mkdtemp(prefix="mcp-link-lib-")
BIN = tempfile.mkdtemp(prefix="mcp-link-bin-")
shutil.copy(os.path.join(ASSETS, "pocketop-mcp-server-setup.py"), os.path.join(LIB, "mcp-server-setup.py"))
shutil.copy(os.path.join(ASSETS, "pocketop-mcp-server-bridge"), os.path.join(LIB, "mcp-server-bridge"))
os.environ.update(HOME=HOME, POCKETOP_MCP_LIB=LIB, POCKETOP_LANG="ko", POCKETOP_MCP_SOCKET=os.path.join(HOME, "run/mcp.sock"),
                  PATH=BIN + os.pathsep + os.environ.get("PATH", ""))
sys.dont_write_bytecode = True
_loader = importlib.machinery.SourceFileLoader("mcp_link", os.path.join(ASSETS, "pocketop-mcp-link"))
_spec = importlib.util.spec_from_loader("mcp_link", _loader)
link = importlib.util.module_from_spec(_spec)
_loader.exec_module(link)


def put(path, text, mode=0o644):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(textwrap.dedent(text))
    os.chmod(path, mode)


def get(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


# 가짜 ssh: 옵션을 건너뛰고, -R 이면 역방향 포워딩 흉내, 아니면 서버의 홈에서 명령을 돈다
put(os.path.join(BIN, "ssh"), """\
    #!/bin/bash
    echo "$*" >> "$HOME/ssh.log"
    fwd=
    while [ $# -gt 0 ]; do case $1 in -o) shift 2 ;; -t|-N|-T) shift ;; -R) fwd=$2; shift 2 ;; *) break ;; esac; done
    host=$1; shift
    case $host in
      away) echo "connect timed out" >&2; exit 255 ;;
    esac
    export HOME="$HOME/$host"
    mkdir -p "$HOME"
    [ -n "$fwd" ] && exec python3 "${0%/*}/forward.py" "$fwd"
    exec bash -c "$*"
    """, 0o755)
# 서버 쪽 경로에서 받아 우분투 쪽 소켓으로 잇는다. 진짜 ssh 처럼 우분투 쪽에 붙는 것은 이 프로세스다
put(os.path.join(BIN, "forward.py"), """\
    import os, socket, sys, threading
    remote, local = sys.argv[1].rsplit(":", 1)
    srv = socket.socket(socket.AF_UNIX); srv.bind(remote); srv.listen(4)
    def pump(a, b):
        while True:
            d = a.recv(65536)
            if not d:
                break
            b.sendall(d)
        b.shutdown(socket.SHUT_WR)
    while True:
        c, _ = srv.accept()
        l = socket.socket(socket.AF_UNIX); l.connect(local)
        threading.Thread(target=pump, args=(c, l), daemon=True).start()
        threading.Thread(target=pump, args=(l, c), daemon=True).start()
    """)


class Case(unittest.TestCase):
    def setUp(self):
        for name in os.listdir(HOME):
            p = os.path.join(HOME, name)
            shutil.rmtree(p) if os.path.isdir(p) else os.unlink(p)
        put(link.SSH_CONFIG, "Host dev bare away\nHost *.example !x\n")
        self.server = os.path.join(HOME, "dev")
        self.claude = os.path.join(self.server, ".claude.json")

    def until(self, what):
        end = time.monotonic() + 15
        while not what():
            self.assertLess(time.monotonic(), end, "기다리다 지침")
            time.sleep(0.05)

    def app(self):
        """앱의 MCP 소켓 흉내: 첫 줄을 받아 두고 ok, 그 뒤로는 받은 것을 돌려준다"""
        os.makedirs(os.path.dirname(link.APP_SOCKET), exist_ok=True)
        put(link.APP_TOKEN, "t0ken\n", 0o600)
        srv = socket.socket(socket.AF_UNIX)
        srv.bind(link.APP_SOCKET)
        srv.listen(4)
        self.addCleanup(srv.close)
        self.hellos = []

        def one(c):
            line = b""
            while not line.endswith(b"\n"):
                line += c.recv(1)
            self.hellos.append(line.decode().strip())
            c.sendall(b"ok\n")
            while True:
                d = c.recv(65536)
                if not d:
                    break
                c.sendall(d)
            c.close()

        def serve():
            while True:
                try:
                    c, _ = srv.accept()
                except OSError:
                    return
                threading.Thread(target=one, args=(c,), daemon=True).start()
        threading.Thread(target=serve, daemon=True).start()


class Servers(Case):
    def test_names_from_ssh_config(self):
        put(link.SSH_CONFIG, "Host a b\n  HostName 192.0.2.4\nhost=c # 주석\nHost * !d e?\nHOST a f.g\nMatch host x\n")
        self.assertEqual(link.servers(), ["a", "b", "c", "f.g"])
        os.unlink(link.SSH_CONFIG)
        self.assertEqual(link.servers(), [])


class Ubuntu(Case):
    """우분투의 Claude Code 설정"""

    def test_links_and_unlinks_only_ours(self):
        self.assertEqual(link.link_claude(), "none", "Claude Code 가 없다")
        self.assertFalse(os.path.exists(link.CLAUDE))
        put(link.CLAUDE, json.dumps({"mcpServers": {"mine": {"command": "x"}}, "numStartups": 3}))
        self.assertEqual(link.link_claude(), "linked")
        root = json.loads(get(link.CLAUDE))
        self.assertEqual(root["mcpServers"]["pocketop"], {"type": "stdio", "command": "/usr/local/bin/pocketop-mcp", "args": []})
        self.assertEqual(list(root), ["mcpServers", "numStartups"], "다른 내용은 차례째 그대로")
        self.assertEqual(link.link_claude(), "linked", "두 번 해도 같다")
        self.assertTrue(link.unlink_claude())
        self.assertEqual(json.loads(get(link.CLAUDE)), {"mcpServers": {"mine": {"command": "x"}}, "numStartups": 3})
        self.assertFalse(link.unlink_claude())

    def test_leaves_what_a_person_put(self):
        put(link.CLAUDE, json.dumps({"mcpServers": {"pocketop": {"command": "theirs"}}}))
        self.assertEqual(link.link_claude(), "theirs")
        self.assertFalse(link.unlink_claude())
        self.assertEqual(json.loads(get(link.CLAUDE))["mcpServers"]["pocketop"], {"command": "theirs"})

    def test_unknown_shape_is_left_alone(self):
        put(link.CLAUDE, "[1, 2]")
        with self.assertRaises(ValueError):
            link.link_claude()
        self.assertEqual(get(link.CLAUDE), "[1, 2]")


class Remote(Case):
    def test_places_and_removes_on_the_server(self):
        put(self.claude, json.dumps({"mcpServers": {"mine": {"command": "x"}}, "other": 1}))
        got, home = link.remote("dev", "add")
        self.assertEqual((got, home), ("linked", self.server))
        bridge = os.path.join(self.server, ".pocketop/mcp-bridge")
        self.assertEqual(json.loads(get(self.claude))["mcpServers"]["pocketop"], {"type": "stdio", "command": bridge, "args": []})
        self.assertEqual(os.stat(os.path.dirname(bridge)).st_mode & 0o777, 0o700)
        self.assertTrue(os.access(bridge, os.X_OK))
        self.assertEqual(get(bridge), get(os.path.join(ASSETS, "pocketop-mcp-server-bridge")))
        self.assertEqual(link.remote("dev", "add")[0], "linked", "두 번 해도 같다")
        self.assertEqual(link.remote("dev", "remove")[0], "removed")
        self.assertEqual(json.loads(get(self.claude)), {"mcpServers": {"mine": {"command": "x"}}, "other": 1})
        self.assertFalse(os.path.exists(os.path.dirname(bridge)))

    def test_leaves_what_a_person_put(self):
        put(self.claude, json.dumps({"mcpServers": {"pocketop": {"command": "theirs"}}}))
        self.assertEqual(link.remote("dev", "add")[0], "theirs")
        self.assertEqual(link.remote("dev", "remove")[0], "removed")
        self.assertEqual(json.loads(get(self.claude))["mcpServers"]["pocketop"], {"command": "theirs"})
        self.assertEqual(link.remote("bare", "add")[0], "no-claude")
        self.assertTrue(os.path.exists(os.path.join(HOME, "bare/.pocketop/mcp-bridge")))
        self.assertEqual(link.remote("away", "add"), ("away", None))

    def test_home_from_the_server_is_checked(self):
        self.assertEqual(link.answer("x\n@pocketop-mcp linked /srv/me\n"), ("linked", "/srv/me"))
        for bad in ("srv/me", "/srv/me:/tmp/x", "/srv/m e", "/srv/\x1bme", ""):
            self.assertEqual(link.answer("@pocketop-mcp linked " + bad + "\n"), ("bad-home", None), repr(bad))
        self.assertEqual(link.answer("@pocketop-mcp linked\n"), ("bad-home", None))
        self.assertIsNone(link.answer("nothing\n"))

    def test_descends(self):
        child = subprocess.Popen(["sh", "-c", "sleep 30 & wait"])
        self.addCleanup(child.kill)
        self.until(lambda: subprocess.run(["pgrep", "-P", str(child.pid)], capture_output=True).stdout)
        grand = int(subprocess.run(["pgrep", "-P", str(child.pid)], capture_output=True, text=True).stdout.split()[0])
        self.assertTrue(link.descends(grand, child.pid))
        self.assertTrue(link.descends(child.pid, child.pid))
        self.assertFalse(link.descends(os.getpid(), child.pid))
        self.assertFalse(link.descends(0, child.pid))
        os.kill(grand, 9)


class Run(Case):
    def test_tunnel_relays_to_the_app_and_off_removes_everything(self):
        self.app()
        put(self.claude, "{}")
        put(link.CLAUDE, "{}")
        put(link.SSH_CONFIG, "Host dev\n")
        body = link.Link()
        self.addCleanup(body.stop)
        body.look()
        self.assertIn("pocketop", json.loads(get(link.CLAUDE))["mcpServers"], "우분투의 Claude Code")
        self.assertEqual(list(body.tunnels), ["dev"])
        sock = os.path.join(self.server, ".pocketop/mcp.sock")
        self.until(lambda: os.path.exists(sock))
        bridge = subprocess.Popen(["python3", os.path.join(self.server, ".pocketop/mcp-bridge")], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        bridge.stdin.write(b'{"jsonrpc":"2.0","id":1}\n')
        bridge.stdin.flush()
        self.assertEqual(bridge.stdout.readline(), b'{"jsonrpc":"2.0","id":1}\n')
        self.assertEqual(self.hellos, ["pocketop-mcp 1 t0ken server dev"])

        # 우분투의 다른 프로그램이 중계 소켓에 바로 붙으면 앱에 잇지 않는다
        with socket.socket(socket.AF_UNIX) as outsider:
            outsider.settimeout(5)
            outsider.connect(link.local_socket("dev"))
            outsider.sendall(b'{"jsonrpc":"2.0","id":2}\n')
            try:
                self.assertEqual(outsider.recv(100), b"")
            except ConnectionResetError:
                pass   # 읽지 않은 글을 둔 채 닫으면 끊김으로 온다
        self.assertEqual(self.hellos, ["pocketop-mcp 1 t0ken server dev"])
        self.assertIn("pocketop", json.loads(get(self.claude))["mcpServers"])
        self.assertEqual(link.placed(), ["dev"])

        body.stop()
        self.assertEqual(bridge.stdout.read(), b"", "내리면 열린 연결도 끊긴다")
        bridge.wait(5)
        bridge.stdin.close()
        bridge.stdout.close()
        self.assertEqual(link.off(), 0)
        self.assertNotIn("pocketop", json.loads(get(self.claude))["mcpServers"])
        self.assertNotIn("pocketop", json.loads(get(link.CLAUDE))["mcpServers"])
        self.assertEqual(link.placed(), [])

    def test_every_server_and_leaving_the_config(self):
        body = link.Link()
        real = link.Tunnel.start
        link.Tunnel.start = lambda self: None   # 붙지 않고 무엇을 열려는지만 본다
        try:
            body.look()
            self.assertEqual(sorted(body.tunnels), ["away", "bare", "dev"])
            link.mark("bare", True)
            put(link.SSH_CONFIG, "Host dev away\n")
            body.look()
            self.assertEqual(sorted(body.tunnels), ["away", "dev"])
            self.assertEqual(link.placed(), [], "빠진 서버는 이름만으로 붙지 않고 잊는다")
        finally:
            link.Tunnel.start = real
            body.tunnels = {}

    def test_off_keeps_what_it_could_not_reach(self):
        link.mark("away", True)
        link.mark("gone", True)
        self.assertEqual(link.off(), 1)
        self.assertEqual(link.placed(), ["away"], "닿지 않은 서버는 다음 off 때 다시")

    def test_one_run_and_off_stops_it(self):
        env = dict(os.environ)
        p = subprocess.Popen([sys.executable, os.path.join(ASSETS, "pocketop-mcp-link"), "run"], env=env, stdout=subprocess.DEVNULL, stderr=subprocess.STDOUT)
        self.addCleanup(lambda: p.poll() is None and p.kill())
        self.until(lambda: os.path.exists(link.LOCK) and get(link.LOCK).strip() == str(p.pid))
        second = subprocess.run([sys.executable, os.path.join(ASSETS, "pocketop-mcp-link"), "run"], env=env, capture_output=True, timeout=30)
        self.assertEqual(second.returncode, 3, "하나만 뜬다")
        put(link.SSH_CONFIG, "")
        off = subprocess.run([sys.executable, os.path.join(ASSETS, "pocketop-mcp-link"), "off"], env=env, capture_output=True, text=True, timeout=60)
        self.assertEqual(p.wait(10), 0, "off 가 떠 있는 것을 내린다")
        self.assertIn(off.returncode, (0, 1), off.stdout)


if __name__ == "__main__":
    unittest.main()
