#!/usr/bin/env python3
"""확장 ssh (extensions/ssh) 시험 (#144). 게스트 없이 돈다: 빈 홈, 이 기계의 sh 로 이어 주는 가짜 ssh, 가짜 pocketop-ext.

사용법: python3 tools/rootfs/ssh-ext-test.py"""
import fcntl
import filecmp
import json
import os
import pty
import select
import shutil
import socket
import struct
import subprocess
import sys
import tempfile
import textwrap
import threading
import time
import unittest

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
EXT = os.path.join(REPO, "extensions/ssh")
LIB = os.path.join(EXT, "lib")
APP = os.path.join(EXT, "bin/pocketop-ssh")

# 시험이 이 기계의 홈을 건드리지 않게, 모듈을 읽기 전에 홈부터 바꾼다
HOME = tempfile.mkdtemp(prefix="ssh-ext-")
os.environ.update(HOME=HOME, POCKETOP_SSH_LIB=LIB, POCKETOP_SSH_APP=APP, DECK_LANG="ko", DECK_MCP_SOCKET=os.path.join(HOME, "run/mcp.sock"))
for gone in ("DDNATV_ROOT", "DECK_TERM", "DECK_HERDR_TARGET"):
    os.environ.pop(gone, None)
sys.dont_write_bytecode = True
sys.path.insert(0, os.path.join(EXT, "py"))
import alerts  # noqa: E402
import herdr  # noqa: E402
import link  # noqa: E402
import machines  # noqa: E402
import paths  # noqa: E402
import phone_mcp  # noqa: E402
import stats  # noqa: E402
import watch  # noqa: E402

BIN = os.path.join(HOME, "fake")
LOG = os.path.join(HOME, "ssh.log")


def put(path, text, mode=0o644):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(textwrap.dedent(text))
    os.chmod(path, mode)


def get(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


def settings(**values):
    put(paths.SETTINGS, json.dumps(values))


class Case(unittest.TestCase):
    def setUp(self):
        for name in os.listdir(HOME):
            shutil.rmtree(os.path.join(HOME, name)) if os.path.isdir(os.path.join(HOME, name)) else os.unlink(os.path.join(HOME, name))
        # 머신 이름이 할 일을 정한다: away = 닿지 않음, denied = 로그인 안 됨, newkey·changed = 호스트 키, win = sh 가 없음, drop = 붙었다 끊김. 나머지는 이 기계의 sh
        put(os.path.join(BIN, "ssh"), """\
            #!/bin/bash
            echo "$*" >> "$HOME/ssh.log"; case "$*" in *BatchMode*) echo "$SSH_ASKPASS" >> "$HOME/ask.log" ;; esac
            fwd=
            while [ $# -gt 0 ]; do case $1 in -o) shift 2 ;; -t|-N|-T) shift ;; -R) fwd=$2; shift 2 ;; *) break ;; esac; done
            host=$1; shift
            case $host in
              away) echo "connect timed out" >&2; exit 255 ;;
              denied) echo "Permission denied (publickey)." >&2; exit 255 ;;
              newkey) echo "Host key verification failed." >&2; exit 255 ;;
              changed) printf '%s\\r\\n' "@    WARNING: REMOTE HOST IDENTIFICATION HAS CHANGED!     @" "Host key verification failed." >&2; exit 255 ;;
              win) echo "'sh' is not recognized" >&2; exit 1 ;;
              drop) n=$(cat "$HOME/drops" 2>/dev/null || echo 0); echo $((n + 1)) > "$HOME/drops"; [ "$n" -lt 2 ] && exit 255; exit 7 ;;
            esac
            export SSH_CONNECTION="192.0.2.9 5000 192.0.2.1 22" HOME="$HOME/$host" PATH="$HOME/$host/bin:/usr/bin:/bin"
            mkdir -p "$HOME"
            [ -n "$fwd" ] && exec python3 "${0%/*}/forward.py" "$fwd"
            if [ $# -gt 0 ]; then exec bash -c "$*"; else echo "shell on $host"; fi
            """, 0o755)
        # 역방향 포워딩 흉내: 서버 쪽 경로에서 받아 우분투 쪽 소켓으로 잇는다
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
        put(os.path.join(BIN, "pocketop-ext"), '#!/bin/sh\nfor a in "$@"; do printf "%s|" "$a"; done >> "$HOME/ext.log"; echo >> "$HOME/ext.log"; [ "$1" = secret ] && echo from-phone; exit 0\n', 0o755)
        os.environ["PATH"] = BIN + ":/usr/bin:/bin"

    def lines(self, path=LOG):
        return get(path).splitlines() if os.path.exists(path) else []


class Copies(unittest.TestCase):
    def test_same_as_the_app(self):
        """앱이 쓰던 우분투에 넣는 것과 같은 파일들. 앱의 것을 고치면 이것도 고치고 확장의 판을 올린다"""
        for ours, app in (("probe.sh", "deck-machine-probe"), ("herdr-pty", "deck-herdr-pty"), ("herdr-bin/ssh", "deck-herdr-ssh"),
                          ("herdr-bin/bash", "deck-herdr-shell"), ("herdr-bin/xdg-open", "deck-herdr-open")):
            self.assertTrue(filecmp.cmp(os.path.join(LIB, ours), os.path.join(REPO, "guest/assets/linux", app), shallow=False), ours)

    def test_skill_and_manifest_name_real_commands(self):
        with open(os.path.join(EXT, "extension.json"), encoding="utf-8") as f:
            m = json.load(f)
        self.assertEqual({s["id"]: s["default"] for s in m["settings"] if "default" in s}, {"session": "auto", "watch": False})


class Shims(Case):
    """훅 없이 도는 herdr 가 부르는 껍데기. 폰의 /system/bin 은 이 기계의 것으로, 게스트 ld.so 는 받은 것을 적는 가짜로 바꿔 돌린다"""

    def setUp(self):
        super().setUp()
        self.root = os.path.join(HOME, "root")
        self.shim = os.path.join(HOME, "shims/wl-paste")
        real = {b: shutil.which(b) for b in ("timeout", "env")}
        text = get(os.path.join(LIB, "herdr-bin/wl-paste"))
        for b, at in real.items():
            text = text.replace("/system/bin/%s " % b, at + " ")
        put(self.shim, text.replace("#!/system/bin/sh", "#!/bin/sh"), 0o755)

    def paste(self, loader, *args):
        put(os.path.join(self.root, "usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1"), loader, 0o755)
        # herdr 의 PATH: 껍데기, 폰의 것, 그리고 훅 밖에서는 없는 게스트의 자리. 첫 cat 이 걸리면 폰에서 훅과 부딪친다
        put(os.path.join(HOME, "phone/cat"), "#!/bin/sh\necho phone-cat\n", 0o755)
        env = {"DDNATV_ROOT": self.root, "PATH": "%s:%s:/nowhere" % (os.path.dirname(self.shim), os.path.join(HOME, "phone")), "WAYLAND_DISPLAY": "wayland-1"}
        return subprocess.run([shutil.which("env"), "wl-paste", *args], env=env, stdin=subprocess.DEVNULL, capture_output=True, timeout=10)

    def test_reads_without_a_window_first(self):
        """창을 띄우지 않는 clip-read 가 먼저다. 그것이 답하면 (읽음 0, 그 형식이 없음 1) 게스트의 wl-paste 는 뜨지 않는다 (#169)"""
        for code in (0, 1):
            out = self.paste("""\
                #!/bin/bash
                [ "$4 $5 $6 $7 $8" = "python3 $DDNATV_ROOT/usr/bin/python3 -I -S /usr/local/lib/pocketop-ssh/clip-read" ] || exit 9
                [ "$DDNATV_REAL_EXE" = "$DDNATV_ROOT/usr/bin/python3" ] || exit 8
                printf '\\211PNG%%s' "${*:9}"
                exit %d
                """ % code, "--type", "image/png")
            self.assertEqual((out.returncode, out.stdout), (code, b"\x89PNG--type image/png"), out.stderr)

    def test_guest_wl_paste(self):
        """그 길이 없으면 게스트의 wl-paste 를 훅과 함께 띄우고, 그것이 부르는 cat 은 게스트의 PATH 로 찾는다. 그림의 바이트와 끝 코드가 그대로 온다"""
        for code in (2, 127):
            out = self.paste("""\
                #!/bin/bash
                [ "$LD_PRELOAD" = "$DDNATV_ROOT/usr/lib/libddnatv-hook.so" ] || exit 9
                [ "$4" = python3 ] && exit %d
                [ "$DDNATV_REAL_EXE" = "$DDNATV_ROOT/usr/bin/wl-paste" ] || exit 8
                [ "$WAYLAND_DISPLAY $3 $4 $5" = "wayland-1 --argv0 wl-paste $DDNATV_ROOT/usr/bin/wl-paste" ] || exit 7
                unset LD_PRELOAD
                printf '\\211PNG\\r\\n\\0\\377%%s' "${*:6}" | cat
                exit 3
                """ % code, "--type", "image/png")
            self.assertEqual((out.returncode, out.stdout), (3, b"\x89PNG\r\n\0\xff--type image/png"), out.stderr)

    def test_does_not_hang(self):
        """KWin 이 포커스를 주지 않으면 wl-paste 는 끝나지 않는다. 그동안 herdr 의 화면과 입력이 멈춘다"""
        began = time.monotonic()
        self.assertNotEqual(self.paste("#!/bin/bash\nexec sleep 30\n").returncode, 0)
        self.assertLess(time.monotonic() - began, 5)

    def test_copying_is_left_to_the_terminal(self):
        """herdr 는 복사할 때 wl-copy·xclip·xsel 을 먼저 찾고, 하나도 없어야 터미널에 맡긴다 (OSC 52). 까닭은 lib/go 의 머리글"""
        self.assertEqual(sorted(os.listdir(os.path.join(LIB, "herdr-bin"))), ["bash", "ssh", "wl-paste", "xdg-open"])
        for f in os.listdir(os.path.join(LIB, "herdr-bin")):
            self.assertTrue(os.access(os.path.join(LIB, "herdr-bin", f), os.X_OK), f)


class ClipRead(Case):
    """lib/clip-read: 진짜 KWin 대신, ext_data_control 로 그림 하나를 내주는 가짜 합성기와"""
    IMAGE = bytes(range(256)) * 1000

    def serve(self, server, manager):
        s, _ = server.accept()
        with s:
            buf, fds, ids = b"", [], {}

            def event(obj, op, body):
                s.sendall(struct.pack("<2I", obj, (8 + len(body)) << 16 | op) + body)

            def text(v):
                b = v.encode() + b"\0"
                return struct.pack("<I", len(b)) + b + b"\0" * (-len(b) % 4)
            while True:
                got, new, _, _ = socket.recv_fds(s, 65536, 4)
                if not got:
                    return
                buf, fds = buf + got, fds + new
                while len(buf) >= 8:
                    obj, w = struct.unpack_from("<2I", buf)
                    body, buf = buf[8:w >> 16], buf[w >> 16:]
                    if obj == 1 and w & 0xFFFF == 1:
                        for k, name in enumerate(("wl_seat", manager)):
                            event(2, 0, struct.pack("<I", 10 + k) + text(name) + struct.pack("<I", 1))
                    elif obj == 1:
                        event(struct.unpack("<I", body)[0], 0, struct.pack("<I", 0))
                    elif obj == 2:
                        ids[struct.unpack("<I", body[-4:])[0]] = struct.unpack_from("<I", body)[0]
                    elif ids.get(obj) == 11:   # get_data_device: 옛 선택 하나, 지금 선택 하나
                        device = struct.unpack_from("<I", body)[0]
                        for offer, mime in ((0xFF000001, "image/gif"), (0xFF000002, "image/png")):
                            event(device, 0, struct.pack("<I", offer))
                            event(offer, 0, text(mime))
                            event(device, 1, struct.pack("<I", offer))
                    elif obj == 0xFF000002:
                        with os.fdopen(fds.pop(), "wb") as f:
                            f.write(self.IMAGE)

    def read(self, *args, manager="ext_data_control_manager_v1"):
        with socket.socket(socket.AF_UNIX) as server:
            path = os.path.join(HOME, "wayland-9")
            if os.path.exists(path):
                os.unlink(path)
            server.bind(path)
            server.listen()
            threading.Thread(target=self.serve, args=(server, manager), daemon=True).start()
            return subprocess.run([sys.executable, "-I", "-S", os.path.join(LIB, "clip-read"), *args], capture_output=True, timeout=10, check=False,
                                  env={"XDG_RUNTIME_DIR": HOME, "WAYLAND_DISPLAY": "wayland-9"})

    def test_read(self):
        got = self.read("--type", "image/png")
        self.assertEqual((got.returncode, got.stdout == self.IMAGE), (0, True), got.stderr)
        self.assertEqual((self.read("--type", "image/gif").returncode), 1)   # 지난 선택의 형식이다

    def test_hands_over(self):
        """모르는 합성기와 모르는 인자는 게스트의 wl-paste 에 맡긴다 (2)"""
        self.assertEqual(self.read("--type", "image/png", manager="zwlr_data_control_manager_v1").returncode, 2)
        for args, env in ((["--type", "image/png"], {}), (["--list-types"], {"XDG_RUNTIME_DIR": HOME, "WAYLAND_DISPLAY": "none"}),
                          (["--type", "image/png"], {"XDG_RUNTIME_DIR": HOME, "WAYLAND_DISPLAY": "none"})):
            self.assertEqual(subprocess.run([sys.executable, "-I", "-S", os.path.join(LIB, "clip-read"), *args], env=env, capture_output=True, check=False).returncode, 2)


class Machines(Case):
    def m(self, name="dev", host="192.0.2.1", user="me", port="2222", **more):
        return dict(machines.EMPTY, name=name, host=host, user=user, port=port, **more)

    def test_only_our_block_changes(self):
        mine = "ServerAliveInterval 60\n\n# 내 머신\nHost home h2 *.example.com\n  HostName 192.0.2.9\n"
        put(paths.SSH_CONFIG, mine, 0o600)
        machines.put(self.m())
        self.assertTrue(get(paths.SSH_CONFIG).endswith("\nHost *\n" + machines.END + "\n" + mine))
        self.assertEqual(os.stat(paths.SSH_CONFIG).st_mode & 0o777, 0o600)
        self.assertEqual(machines.every(), ["home", "h2", "dev"])
        self.assertEqual(machines.ours(), [self.m()])
        machines.put(self.m(host="192.0.2.2", port=""), old="dev")
        self.assertEqual(machines.ours(), [self.m(host="192.0.2.2", port="")])
        machines.drop("dev")
        self.assertEqual(get(paths.SSH_CONFIG), mine)

    @unittest.skipUnless(shutil.which("ssh"), "ssh 가 없음")
    def test_real_ssh_reads_it(self):
        """블록 뒤에 오는 사람의 전역 줄은 모든 머신에 그대로 듣고, 사람의 Host * 는 우리 값을 밀어내지 못한다"""
        put(paths.SSH_CONFIG, "ServerAliveInterval 61\nHost home\n  HostName 192.0.2.9\nHost *\n  User other\n", 0o600)
        put(paths.KEY, "key", 0o600)
        put(os.path.join(HOME, ".ssh/id_ed25519"), "key", 0o600)
        machines.put(self.m())

        def g(name):
            out = subprocess.run(["/usr/bin/ssh", "-F", paths.SSH_CONFIG, "-G", name], capture_output=True, text=True, check=True).stdout
            return [l for l in out.splitlines() if l.split()[0] in ("hostname", "user", "port", "serveraliveinterval", "identityfile")]
        dev = g("dev")
        for want in ("hostname 192.0.2.1", "user me", "port 2222", "serveraliveinterval 61", "identityfile ~/.ssh/pocketop_ed25519", "identityfile ~/.ssh/id_ed25519"):
            self.assertIn(want, dev)
        self.assertIn("serveraliveinterval 61", g("home"))
        self.assertIn("user other", g("home"))
        self.assertNotIn("identityfile ~/.ssh/pocketop_ed25519", g("home"))

    def test_jump(self):
        """거쳐 갈 서버: 비우면 줄이 없고, 이름을 바꾸면 따라가고, 되돌아오는 길과 셸에 뜻이 있는 글자는 받지 않는다"""
        put(paths.SSH_CONFIG, "Host home\n", 0o600)
        machines.put(self.m())
        self.assertNotIn("ProxyJump", get(paths.SSH_CONFIG))
        for jump in ("home", "dev", "kim@192.0.2.5:2200", "home,kim@dev:22", "[2001:db8::1]:22"):
            machines.put(self.m("lab", jump=jump))
            self.assertEqual(machines.ours()[1], self.m("lab", jump=jump))
            machines.drop("lab")
        for bad in ("a b", "-oProxyCommand=x", "a;b", "$(x)", "a,", ",a", "a@b@c", "lab", "kim@lab:22", "a'b", "`x`", "a\nHost b", "[x]"):
            with self.assertRaises(machines.Bad, msg=bad):
                machines.put(self.m("lab", jump=bad))
        machines.put(self.m("lab", jump="home,kim@dev:22"))
        with self.assertRaises(machines.Bad):
            machines.put(self.m(jump="lab"), old="dev")   # dev → lab → dev
        with self.assertRaises(machines.Bad):
            machines.drop("dev")
        machines.put(self.m("box"), old="dev")
        self.assertEqual(machines.ours(), [self.m("box"), self.m("lab", jump="home,kim@box:22")])

    @unittest.skipUnless(os.path.exists("/usr/bin/ssh"), "ssh 가 없음")
    def test_real_ssh_jumps(self):
        machines.put(self.m())
        machines.put(self.m("lab", jump="dev"))
        out = subprocess.run(["/usr/bin/ssh", "-F", paths.SSH_CONFIG, "-G", "lab"], capture_output=True, text=True, check=True).stdout
        self.assertIn("proxyjump dev", out)

    def test_refuses(self):
        put(paths.SSH_CONFIG, "Host home\n")
        for bad in (self.m(name="a b"), self.m(name="-x"), self.m(name="home"), self.m(host="-oProxyCommand=x"), self.m(host="a\nHost b"), self.m(host=""),
                    self.m(user="a b"), self.m(user="-x"), self.m(port="0"), self.m(port="x"), self.m(port="²")):
            with self.assertRaises(machines.Bad, msg=bad):
                machines.put(bad)
        with self.assertRaises(machines.Bad):
            machines.drop("home")
        self.assertEqual(get(paths.SSH_CONFIG), "Host home\n")
        put(paths.SSH_CONFIG, machines.START + "\nHost dev\n사람의 줄\n")   # 끝 표시가 지워졌다
        with self.assertRaises(machines.Bad):
            machines.put(self.m())

    def test_writes_through_a_link(self):
        real = os.path.join(HOME, "dotfiles/config")
        put(real, "Host home\n")
        os.makedirs(os.path.dirname(paths.SSH_CONFIG))
        os.symlink(real, paths.SSH_CONFIG)
        machines.put(self.m())
        self.assertTrue(os.path.islink(paths.SSH_CONFIG))
        self.assertIn("Host dev", get(real))


class Values(Case):
    def test_probe(self):
        v = stats.parse(link.Link("dev").ask(watch.PROBE))
        self.assertTrue(0 <= v["cpu"] <= 1 and v["cores"] > 0 and v["mem"][1] > 0 and v["disk"][1] > 0 and v["rx"] >= 0, v)
        self.assertLessEqual(len(stats.rows(dict(v, swap=(1, 2), path="direct", herdr=2), 5)), 8)

    def test_parse(self):
        v = stats.parse("@t0\n@stat\ncpu 0 0 0 100 0 0 0 0 0 0\n@uptime\n10.0 1\n@net\nlo: 9 0 0 0 0 0 0 0 9 0\neth0: 1000 0 0 0 0 0 0 0 0 0\n"
                        "@t1\n@stat\ncpu 25 0 0 175 0 0 0 0 0 0\ncpu0 25 0 0 175 0 0 0 0 0 0\n@uptime\n10.5 1\n@net\neth0: 2000 0 0 0 0 0 0 0 500 0\n"
                        "@mem\nMemTotal: 1000 kB\nMemAvailable: 250 kB\n@ts-peer\n" "192.0.2.9 p u linux active; relay \"x\", tx 1\n")
        self.assertEqual((v["cpu"], v["cores"], v["rx"], v["tx"], v["mem"], v["path"]), (0.25, 1, 2000, 1000, (750, 1000), "relay"))
        self.assertEqual(stats.parse(""), {})
        self.assertEqual([stats.size(512 * 1024), stats.size(1.5 * 1024 * 1024), stats.rate(500), stats.rate(20480), stats.rate(3 << 20)], ["512M", "1.5G", "500B/s", "20K/s", "3M/s"])

    def test_failures(self):
        for host, why in (("away", link.AWAY), ("denied", link.DENIED), ("newkey", link.NEW_KEY), ("changed", link.CHANGED_KEY), ("win", link.NO_SHELL)):
            with self.assertRaises(link.Failed) as e:
                link.Link(host).ask("echo @end")
            self.assertEqual(e.exception.args[0], why)
            self.assertEqual(bool(watch.why(why)), why in link.DOWN)
            out = subprocess.run([os.path.join(os.path.dirname(LIB), "bin/pocketop-ssh"), "test", host], capture_output=True, text=True, check=False)
            self.assertEqual((out.returncode, "호스트 키" in out.stdout, "공개키" in out.stdout), (int(host != "win"), host in ("newkey", "changed"), host == "denied"), out)

    def test_one_login(self):
        l = link.Link("dev")
        l.ask(watch.PROBE)
        l.ping()
        self.assertEqual(l.ask("echo a; echo b; echo @end"), "a\nb")
        self.assertEqual(len(self.lines()), 1)
        l.close()
        self.assertEqual(self.lines(os.path.join(HOME, "ask.log")), ["/usr/bin/false"])   # 거쳐 갈 서버의 ssh 도 묻지 못하게


AGENTS = [("w1:p1", "워커", "idle", 5), ("w1:p2", "도우미", "idle", 9), ("w1:p3", "", "working", 2)]


def listed(rows=AGENTS, mute=()):
    return "\n".join(["@agents", json.dumps({"result": {"agents": [{"pane_id": p, "agent_status": s, "workspace_id": "w1", "cwd": "/x/app-wt/side/src", "state_change_seq": q} for p, _, s, q in rows]}}),
                      "@workspaces", json.dumps({"result": {"workspaces": [{"workspace_id": "w1", "label": "Main", "number": 1}]}}),
                      "@panes", json.dumps({"result": {"panes": [{"pane_id": p, "label": n} for p, n, _, _ in rows]}}), "@tabs", "", "@mute", "# 메모"] + list(mute))


class Alerts(unittest.TestCase):
    def find(self, title="claude finished", body="Main · 1", told=(), **kw):
        got = alerts.find(title, body, alerts.agents(listed(**kw))[0], told)
        return got and (got["pane"], got["title"], got["muted"])

    def test_find(self):
        self.assertEqual(self.find(), ("w1:p2", "도우미", False))
        self.assertEqual(self.find(told=["w1:p2#9"]), ("w1:p1", "워커", False))
        self.assertIsNone(self.find(body="Other · 2"))
        self.assertIsNone(self.find(title="claude needs attention"))
        self.assertIsNone(self.find(title="hello"))
        # 고른 것보다 나중에 바뀐 패인이 있으면 그것의 끝남일 수 있다
        self.assertIsNone(self.find(rows=AGENTS + [("w1:p4", "x", "working", 12)]))
        self.assertEqual(alerts.agents(listed())[0][2]["name"], "side")

    def test_muted(self):
        self.assertEqual(self.find(mute=["도우*", "워커"]), ("w1:p2", "도우미", True))
        self.assertIsNone(self.find(mute=["도우미"]))   # 안 끈 '워커' 의 것일 수 있다: 알린다
        self.assertEqual(self.find(mute=["*"], told=["w1:p1#5", "w1:p2#9"]), (None, "", True))

    def test_target(self):
        self.assertEqual(alerts.target("dev", "a\tb\n"), "dev a b ")
        self.assertEqual(len(alerts.target("dev", "x" * 200)), 80)

    def test_mute_command(self):
        self.assertEqual(alerts.mute_command(True, " a'b "), "deck_mute add 'a'\\''b'")
        for bad in ("", "#x", "@x", "a\nb", "x" * 201):
            with self.assertRaises(ValueError):
                alerts.mute_command(True, bad)


class Service(Case):
    def setUp(self):
        super().setUp()
        self.said = []
        self.w = watch.Watch(lambda *a: self.said.append(a))
        put(paths.SSH_CONFIG, "Host dev away\nHost win\n")
        self.addCleanup(lambda: [l.close() for l in self.w.links.values()])
        self.addCleanup(self.w.shown.clear)   # 폰의 줄을 지켜보는 스레드가 다음 시험까지 남지 않게

    def attach(self, name):
        put(os.path.join(paths.ATTACHED, str(os.getpid())), name + " phone\n")

    def until(self, what):
        end = time.monotonic() + 15
        while not what():
            self.assertLess(time.monotonic(), end, "기다리다 지침")
            time.sleep(0.05)

    def test_no_login_unless_asked_for(self):
        """처음 값에서는 어느 머신에도 로그인하지 않는다"""
        settings(session="auto", watch=False)
        self.assertNotIn("detail", self.w.chip("link"))
        self.assertEqual(self.w.chip("load"), {"hidden": True})
        self.assertEqual((self.w.running, self.lines()), (set(), []))

    def test_round(self):
        settings(watch=True)
        self.w.chip("link")
        self.until(lambda: not self.w.running)
        got = self.w.chip("link")
        self.assertEqual(got["text"], "2/3")
        self.assertEqual([(i["label"], i["tone"]) for i in got["detail"]["items"]], [("dev", "ok"), ("away", "bad"), ("win", "ok")])
        self.assertEqual(len(self.lines()), 3)   # 45초 안에 또 물어도 다시 로그인하지 않는다
        self.assertTrue(all(l.p is None for l in self.w.links.values()))

    def test_attached(self):
        settings()
        self.attach("dev")
        self.assertEqual(self.w.chip("load")["text"], "…")
        self.until(lambda: "dev" in self.w.seen)
        got = self.w.chip("load")
        self.assertEqual([i["label"] for i in got["items"]], ["CPU", "메모리"])
        self.assertEqual(self.w.chip("link")["text"], "dev")
        self.assertEqual(len(self.lines()), 1)
        self.assertEqual(got["icon"], "nf:f013")
        # 칩에는 이름('서버', '서버 상태') 없이 값만: 이름은 마우스를 올리면 (앱 0.5.2)
        self.assertEqual((got["label"], self.w.chip("link")["label"]), (False, False))
        self.w.links["dev"].used -= watch.IDLE_S + 1
        self.assertFalse(self.w.tidy())
        self.attach("@local")
        self.assertEqual(self.w.chip("load"), {"hidden": True})

    def test_gear(self):
        """막대 맨 앞의 톱니바퀴: 서버 CPU 가 30% 부터 돈다. 값을 모르면 멈춰 있다"""
        self.attach("dev")
        for seen, spin in ((None, False), ({"stats": {"cpu": 0.299, "cores": 4}, "failed": None}, False), ({"stats": {"cpu": 0.3, "cores": 4}, "failed": None}, True),
                           ({"stats": {}, "failed": "away"}, False)):
            if seen:
                self.w.seen["dev"] = dict(seen, latency=None, at=time.monotonic())
            got = self.w.load_chip("dev")
            self.assertEqual((got["icon"], got["spin"]), ("nf:f013", spin), seen)

    def test_backs_off(self):
        settings()
        self.attach("denied")
        self.w.chip("link")
        self.until(lambda: self.w.tries.get("denied") == 1)
        self.w.seen["denied"]["at"] -= watch.LOAD_S + 1
        self.w.chip("link")
        self.assertEqual(len(self.lines()), 1)
        self.assertEqual(self.w.chip("load")["text"], "로그인 안 됨")

    def test_dead_mark(self):
        put(os.path.join(paths.ATTACHED, "999999999"), "dev phone\n")
        self.assertIsNone(paths.attached())
        self.assertEqual(os.listdir(paths.ATTACHED), [])

    def fake_herdr(self, **kw):
        out = dict(zip(("agent", "workspace", "pane"), [l for l in listed(**kw).splitlines() if l.startswith("{")]))
        put(os.path.join(HOME, "dev/bin/herdr"), "#!/bin/sh\ncase $1 in\n" + "".join("%s) echo '%s' ;;\n" % kv for kv in out.items()) + "esac\n", 0o755)

    def test_alerts(self):
        self.fake_herdr()
        self.w.alert("dev", "", "claude finished: Main · 1")
        self.w.alert("dev", "", "claude finished: Main · 1")
        self.w.alert("dev", "", "build: ok")
        self.w.alert("", "claude finished", "Main · 1")
        self.w.alert("away", "claude finished", "Main · 1")   # 머신을 못 읽어도 알림은 잃지 않는다
        self.assertEqual(self.said, [("도우미", "Main · 끝남", "dev w1:p2", "dev 도우미", "other", ["pocketop-ssh", "focus", "dev", "w1:p2"]),
                                     ("워커", "Main · 끝남", "dev w1:p1", "dev 워커", "other", ["pocketop-ssh", "focus", "dev", "w1:p1"]), ("build", "ok", "dev"),
                                     ("claude finished", "Main · 1", "herdr"), ("claude finished", "Main · 1", "away")])
        before = self.lines()
        self.w.alert("-oProxyCommand=x", "claude finished", "Main · 1")   # 이름이 아닌 것은 ssh 에 넘기지 않는다
        self.assertEqual((len(self.said), self.lines()), (6, before))

    def test_mute_on_the_machine(self):
        self.fake_herdr()
        run = lambda *a: subprocess.run([APP, *a], capture_output=True, text=True, check=False)  # noqa: E731
        self.assertIn("끈 이름: 도우미", run("mute", "dev", "도우미").stdout)
        run("mute", "dev", "워커")
        self.assertEqual(get(os.path.join(HOME, "dev/.config/deck/alert-mute")), "도우미\n워커\n")
        self.w.alert("dev", "claude finished", "Main · 1")
        self.assertEqual(self.said, [])
        self.assertIn("끈 이름: 워커", run("unmute", "dev", "도우미").stdout)
        self.assertEqual(run("mute", "away", "x").returncode, 1)

    def phone(self, muted=(), old=False):
        """앱의 pocketop-ext 흉내: 끈 대상을 기억한다. old 는 대상을 모르는 앱(0.5.0 까지)의 것: 앱에 보내지 않고 6 으로 끝난다"""
        put(os.path.join(HOME, "muted"), "".join(m + "\n" for m in muted))
        put(os.path.join(BIN, "pocketop-ext"), """#!/bin/sh
if [ -n "%s" ]; then case "$*" in mute*|unmute*|*--target*) echo 'pocketop-ext: unrecognized' >&2; exit 6 ;; esac; fi
case $1 in
  notify|clear) printf '%%s|' "$@" >> ~/said; echo >> ~/said
    while [ $# -gt 0 ]; do if [ "$1" = --target ] && grep -qxF -- "$2" ~/muted; then exit 3; fi; shift; done ;;
  muted) cat ~/muted ;;
  unmute) grep -vxF -- "$2" ~/muted > ~/muted.new; mv ~/muted.new ~/muted ;;
esac
""" % ("old" if old else ""), 0o755)

    def test_old_app_gets_the_row_without_agent_and_open(self):
        """0.5.1 의 앱은 --agent·--open 을 몰라 6 이다: 그것만 빼고 다시 보낸다 (#195)"""
        put(os.path.join(BIN, "pocketop-ext"), """#!/bin/sh
printf '%s|' "$@" >> ~/said; echo >> ~/said
case "$*" in *--agent*|*--open*) exit 6 ;; esac
""", 0o755)
        watch.notify("워커", "Main · 끝남", "dev w1:p1", "dev 워커", "claude", ["pocketop-ssh", "focus", "dev", "w1:p1"])
        self.assertEqual(self.lines(os.path.join(HOME, "said")), ["notify|--title|워커|--tag|dev w1:p1|--target|dev 워커|--agent|claude|--open|pocketop-ssh focus dev w1:p1|--|Main · 끝남|",
                                                                  "notify|--title|워커|--tag|dev w1:p1|--target|dev 워커|--|Main · 끝남|"])

    def test_row_leaves_when_the_agent_works_again(self):
        """폰의 줄은 그 에이전트가 다시 일하거나, 포커스가 옮겨 와 머물면 거둔다. 이미 포커스였던 패인은 거두지 않는다 (#195)"""
        self.phone()
        self.fake_herdr()
        self.w.alert("dev", "", "claude finished: Main · 1")
        self.w.alert("dev", "", "claude finished: Main · 1")
        self.assertEqual(sorted(self.w.shown), ["dev w1:p1", "dev w1:p2"])
        old = watch.SHOWN_S
        watch.SHOWN_S = 0.05
        self.addCleanup(setattr, watch, "SHOWN_S", old)
        self.fake_herdr(rows=[("w1:p2", "도우미", "working", 10), ("w1:p1", "워커", "idle", 9)])
        self.until(lambda: list(self.w.shown) == ["dev w1:p1"])
        self.assertIn("clear|dev w1:p2|", self.lines(os.path.join(HOME, "said")))

    def test_one_notification_whatever_the_app(self):
        """대상을 모르는 앱에는 대상 없이 다시, 대상을 끈 앱에는 다시 보내지 않는다: 어느 쪽이든 한 번이다"""
        self.phone()
        watch.notify("워커", "끝남 · Main", "dev w1:p1", "dev 워커")
        self.assertEqual(self.lines(os.path.join(HOME, "said")), ["notify|--title|워커|--tag|dev w1:p1|--target|dev 워커|--|끝남 · Main|"])
        os.unlink(os.path.join(HOME, "said"))
        self.phone(muted=["dev 워커"])
        watch.notify("워커", "끝남 · Main", "dev w1:p1", "dev 워커")
        self.assertEqual(len(self.lines(os.path.join(HOME, "said"))), 1)
        os.unlink(os.path.join(HOME, "said"))
        self.phone(old=True)
        watch.notify("워커", "끝남 · Main", "dev w1:p1", "dev 워커")
        self.assertEqual(self.lines(os.path.join(HOME, "said")), ["notify|--title|워커|--tag|dev w1:p1|--|끝남 · Main|"])

    def test_muted_on_the_phone(self):
        """폰에서 끈 패인도 여기서 보이고 켜진다. 머신의 목록은 그대로 원본이다"""
        self.fake_herdr()
        self.phone(muted=["dev 도우미", "dev 옛것", "other 도우미"])
        run = lambda *a: subprocess.run([APP, *a], capture_output=True, text=True, check=False)  # noqa: E731
        got = run("alerts", "dev").stdout
        self.assertRegex(got, "도우미 .*폰에서 끔")
        self.assertNotRegex(got, "워커 .*끔")
        self.assertIn("이 폰에서 끈 이름: 도우미, 옛것", got)
        self.assertEqual(run("unmute", "away", "도우미").returncode, 1)
        self.assertEqual(self.lines(os.path.join(HOME, "muted")), ["dev 도우미", "dev 옛것", "other 도우미"], "서버에 못 붙으면 바뀐 것이 없다")
        self.assertNotIn("폰에서 끔", run("unmute", "dev", "도우*").stdout)
        self.assertEqual(self.lines(os.path.join(HOME, "muted")), ["dev 옛것", "other 도우미"])
        self.phone(old=True)
        self.assertEqual((run("alerts", "dev").returncode, run("alerts", "dev").stderr), (0, ""))

    def test_sockets(self):
        """거르개가 하는 말과 칩의 명령이 하는 말, 진짜 소켓으로"""
        # 소켓의 이름은 기계에 하나다: 같은 때 도는 다른 시험과 겹치지 않게 줄을 선다
        turn = open("/tmp/pocketop-ssh-ext-test.lock", "a")
        self.addCleanup(turn.close)
        fcntl.flock(turn, fcntl.LOCK_EX)
        self.fake_herdr()
        settings(watch=False)
        p = subprocess.Popen([APP, "watch"])
        self.addCleanup(lambda: (p.terminate(), p.wait()))

        def up():
            with socket.socket(socket.AF_UNIX) as s:
                return s.connect_ex(watch.ADDRESS) == 0
        self.until(up)
        with socket.socket(socket.AF_UNIX) as s:
            s.connect(watch.ADDRESS)
            s.sendall("dev\t\tclaude finished: Main · 1\n".encode())
            s.shutdown(socket.SHUT_WR)
            self.assertEqual(s.recv(64), b"ok\n")
        log = os.path.join(HOME, "ext.log")
        self.until(lambda: os.path.exists(log) and get(log).endswith("\n"))
        self.assertEqual(get(log), "notify|--title|도우미|--tag|dev w1:p2|--target|dev 도우미|--agent|other|--open|pocketop-ssh focus dev w1:p2|--|Main · 끝남|\n")
        link = json.loads(subprocess.run([APP, "chip", "link"], capture_output=True, check=True).stdout)
        self.assertEqual((link["text"], link["label"]), ("안 붙음", False))

    def test_moved_home_keeps_its_ways(self):
        put(paths.MOVED, "")
        watch.keep_old_ways()
        watch.keep_old_ways()
        self.assertEqual(self.lines(os.path.join(HOME, "ext.log")), ["set|watch|true|", "set|session|herdr|"])


class PhoneMcp(Case):
    """서버의 에이전트가 폰의 MCP 를 쓰는 통로 (#210)"""

    def setUp(self):
        super().setUp()
        put(paths.SSH_CONFIG, "Host dev bare away\n")
        self.server = os.path.join(HOME, "dev")
        self.claude = os.path.join(self.server, ".claude.json")

    def app(self):
        """앱의 MCP 소켓 흉내: 첫 줄을 받아 두고 ok, 그 뒤로는 받은 것을 돌려준다"""
        run = os.path.dirname(phone_mcp.APP_SOCKET)
        os.makedirs(run, exist_ok=True)
        put(phone_mcp.APP_TOKEN, "t0ken\n", 0o600)
        srv = socket.socket(socket.AF_UNIX)
        srv.bind(phone_mcp.APP_SOCKET)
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

    def until(self, what):
        end = time.monotonic() + 15
        while not what():
            self.assertLess(time.monotonic(), end, "기다리다 지침")
            time.sleep(0.05)

    def test_places_and_removes_on_the_server(self):
        put(self.claude, json.dumps({"mcpServers": {"mine": {"command": "x"}}, "other": 1}))
        got, home = phone_mcp.remote("dev", "add")
        self.assertEqual((got, home), ("linked", self.server))
        bridge = os.path.join(self.server, ".pocketop/mcp-bridge")
        self.assertEqual(json.loads(get(self.claude))["mcpServers"]["pocketop"], {"type": "stdio", "command": bridge, "args": []})
        self.assertEqual(os.stat(os.path.dirname(bridge)).st_mode & 0o777, 0o700)
        self.assertTrue(os.access(bridge, os.X_OK))
        self.assertEqual(phone_mcp.remote("dev", "add")[0], "linked", "두 번 해도 같다")
        self.assertEqual(phone_mcp.remote("dev", "remove")[0], "removed")
        self.assertEqual(json.loads(get(self.claude)), {"mcpServers": {"mine": {"command": "x"}}, "other": 1})
        self.assertFalse(os.path.exists(os.path.dirname(bridge)))

    def test_leaves_what_a_person_put(self):
        put(self.claude, json.dumps({"mcpServers": {"pocketop": {"command": "theirs"}}}))
        self.assertEqual(phone_mcp.remote("dev", "add")[0], "theirs")
        self.assertEqual(phone_mcp.remote("dev", "remove")[0], "removed")
        self.assertEqual(json.loads(get(self.claude))["mcpServers"]["pocketop"], {"command": "theirs"})
        self.assertEqual(phone_mcp.remote("bare", "add")[0], "no-claude")
        self.assertTrue(os.path.exists(os.path.join(HOME, "bare/.pocketop/mcp-bridge")))
        self.assertEqual(phone_mcp.remote("away", "add"), ("away", None))

    def test_only_while_the_app_says_so(self):
        self.app()
        put(self.claude, "{}")
        put(os.path.join(paths.ATTACHED, str(os.getpid())), "dev phone\n")
        agents = phone_mcp.Agents()
        self.addCleanup(lambda: [t.stop() for t in agents.tunnels.values()])
        agents.look()
        self.assertEqual(agents.tunnels, {}, "앱이 켜지 않았다")
        self.assertFalse(os.path.exists(os.path.join(self.server, ".pocketop")))

        put(phone_mcp.GATE, "on\n")
        agents.look()
        self.assertEqual(list(agents.tunnels), ["dev"], "붙은 서버만: 지켜보기를 켜지 않았다")
        sock = os.path.join(self.server, ".pocketop/mcp.sock")
        self.until(lambda: os.path.exists(sock))
        bridge = subprocess.Popen(["python3", os.path.join(self.server, ".pocketop/mcp-bridge")], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        bridge.stdin.write(b'{"jsonrpc":"2.0","id":1}\n')
        bridge.stdin.flush()
        self.assertEqual(bridge.stdout.readline(), b'{"jsonrpc":"2.0","id":1}\n')
        self.assertEqual(self.hellos, ["deck-mcp 1 t0ken server dev"])

        # 우분투의 다른 프로그램이 중계 소켓에 바로 붙으면 앱에 잇지 않는다
        with socket.socket(socket.AF_UNIX) as outsider:
            outsider.settimeout(5)
            outsider.connect(phone_mcp.local_socket("dev"))
            outsider.sendall(b'{"jsonrpc":"2.0","id":2}\n')
            try:
                self.assertEqual(outsider.recv(100), b"")
            except ConnectionResetError:
                pass   # 읽지 않은 글을 둔 채 닫으면 끊김으로 온다
        self.assertEqual(self.hellos, ["deck-mcp 1 t0ken server dev"])
        self.assertIn("pocketop", json.loads(get(self.claude))["mcpServers"])
        self.assertEqual(phone_mcp.placed(), ["dev"])

        os.unlink(phone_mcp.GATE)
        agents.look()
        self.assertEqual(agents.tunnels, {})
        self.assertEqual(bridge.stdout.read(), b"", "끄면 열린 연결도 끊긴다")
        bridge.wait(5)
        self.assertNotIn("pocketop", json.loads(get(self.claude))["mcpServers"])
        self.assertEqual(phone_mcp.placed(), [])

    def test_home_from_the_server_is_checked(self):
        self.assertEqual(phone_mcp.answer("x\n@pocketop-mcp linked /srv/me\n"), ("linked", "/srv/me"))
        for bad in ("srv/me", "/srv/me:/tmp/x", "/srv/m e", "/srv/\x1bme", ""):
            self.assertEqual(phone_mcp.answer("@pocketop-mcp linked " + bad + "\n"), ("bad-home", None), repr(bad))
        self.assertEqual(phone_mcp.answer("@pocketop-mcp linked\n"), ("bad-home", None))
        self.assertIsNone(phone_mcp.answer("nothing\n"))

    def test_descends(self):
        child = subprocess.Popen(["sh", "-c", "sleep 30 & wait"])
        self.addCleanup(child.kill)
        self.until(lambda: subprocess.run(["pgrep", "-P", str(child.pid)], capture_output=True).stdout)
        grand = int(subprocess.run(["pgrep", "-P", str(child.pid)], capture_output=True, text=True).stdout.split()[0])
        self.assertTrue(phone_mcp.descends(grand, child.pid))
        self.assertTrue(phone_mcp.descends(child.pid, child.pid))
        self.assertFalse(phone_mcp.descends(os.getpid(), child.pid))
        self.assertFalse(phone_mcp.descends(0, child.pid))
        os.kill(grand, 9)

    def test_watch_servers_means_every_server(self):
        put(phone_mcp.GATE, "on\n")
        settings(watch=True)
        agents = phone_mcp.Agents()
        agents.tunnels = {}
        phone_mcp.Tunnel.start = lambda self: None   # 붙지 않고 무엇을 열려는지만 본다
        try:
            agents.look()
        finally:
            del phone_mcp.Tunnel.start
        self.assertEqual(sorted(agents.tunnels), ["away", "bare", "dev"])


class Go(Case):
    def go(self, *args, typed=b"", wait=20, **env):
        """터미널 안에서 lib/go → (끝 코드, 화면의 글)"""
        pid, fd = pty.fork()
        if pid == 0:
            os.environ.update(env)
            os.execv(os.path.join(LIB, "go"), ["go", *args])
        out, end = b"", time.monotonic() + wait
        while time.monotonic() < end:
            if select.select([fd], [], [], 0.2)[0]:
                try:
                    got = os.read(fd, 65536)
                except OSError:
                    break
                if not got:
                    break
                out += got
                if typed and b"[y/N]" in out:
                    os.write(fd, typed)
                    typed = b""
        os.close(fd)
        return os.waitstatus_to_exitcode(os.waitpid(pid, 0)[1]), out.decode("utf-8", "replace")

    def tool(self, host, name, text):
        put(os.path.join(HOME, host, "bin", name), "#!/bin/sh\n" + text + "\n", 0o755)

    def local_herdr(self):
        put(herdr.BINARY, '#!/bin/sh\necho "herdr[$*] $DECK_HERDR_TARGET $TERM_PROGRAM id=${POCKETOP_EXT_ID:-none}"; cat ~/.local/state/pocketop/ext/ssh/attached/* 2>/dev/null; exit 0\n', 0o755)

    def test_plain(self):
        settings(session="plain")
        code, out = self.go("dev")
        self.assertEqual((code, "shell on dev" in out), (0, True))
        self.assertEqual(len(self.lines()), 1)

    def test_auto(self):
        self.tool("dev", "tmux", 'echo "tmux[$*]"')
        code, out = self.go("dev")
        self.assertIn("tmux[new-session -A -s pocketop]", out)
        self.assertEqual((code, get(os.path.join(paths.STATE, "has/dev"))), (0, "tmux\n"))
        self.assertEqual(self.go("win")[0], 1)
        self.assertEqual(get(os.path.join(paths.STATE, "has/win")), "plain\n")
        code, out = self.go("away")
        self.assertEqual((code, "timed out" in out), (255, True))
        self.assertFalse(os.path.exists(os.path.join(paths.STATE, "has/away")))

    def test_herdr(self):
        self.tool("dev", "herdr", "")
        self.local_herdr()
        code, out = self.go("dev", DECK_TERM="phone")
        self.assertEqual(code, 0)
        self.assertIn("herdr[--remote dev] dev iTerm.app id=none", out)
        self.assertIn("dev phone", out)
        self.assertEqual(os.listdir(paths.ATTACHED), [])
        seen, end = os.path.join(paths.STATE, "delivery/dev"), time.monotonic() + 15   # 뒤에서 본 것은 다음에 붙을 때 말한다
        while not self.lines(seen) and time.monotonic() < end:
            time.sleep(0.05)
        self.assertIn('delivery = "terminal"', self.go("dev")[1])
        self.assertEqual(set(self.lines(os.path.join(HOME, "ask.log"))), {"/usr/bin/false"})   # 뒤에서 보는 것은 묻지 않는다

    def test_herdr_by_name(self):
        self.local_herdr()
        env = dict(os.environ)
        said = subprocess.run([os.path.join(LIB, "bin/herdr"), "pane", "list"], capture_output=True, text=True, env=env, check=True).stdout
        self.assertIn("herdr[pane list]", said)
        self.assertIn("@local", self.go("--herdr")[1])

    def test_no_herdr_here(self):
        """머신에는 herdr 가 있고 우분투에는 없다: 물어보고, 싫다면 그냥 ssh 로"""
        self.tool("dev", "herdr", "")
        code, out = self.go("dev", typed=b"n\n")
        self.assertIn("GitHub 에서 받을까요?", out)
        self.assertIn("shell on dev", out)
        self.assertFalse(os.path.exists(herdr.BINARY))
        settings(session="herdr")
        self.assertEqual(self.go("dev", typed=b"n\n")[0], 127)

    def test_reconnects(self):
        settings(session="plain")
        code, out = self.go("drop", POCKETOP_SSH_LINKED="0")
        self.assertEqual((code, out.count("다시 붙어요"), get(os.path.join(HOME, "drops"))), (7, 2, "3\n"))
        os.unlink(os.path.join(HOME, "drops"))
        self.assertEqual(self.go("drop")[0], 255)   # 붙은 적이 없으면 되풀이하지 않는다
        self.assertEqual(get(os.path.join(HOME, "drops")), "1\n")

    def app(self, *args, typed=None):
        return subprocess.run([APP, *args], input=typed, capture_output=True, text=True, check=False, timeout=20)

    def test_connect_leaves_the_mark(self):
        """alias 가 부르는 connect 와 서버 목록의 번호는 같은 길이다: 붙은 동안 막대의 칩과 패널 목록이 보는 표시가 같은 자리에 같은 꼴로 있고, 끝나면 없다"""
        settings(session="herdr")
        self.local_herdr()
        put(paths.SSH_CONFIG, "Host dev\n")
        for args, typed in ((("connect", "dev"), None), (("machines",), "1\nq\n")):
            r = self.app(*args, typed=typed)
            self.assertEqual(r.returncode, 0, r.stderr)
            self.assertIn("herdr[--remote dev] dev iTerm.app id=none\ndev unknown\n", r.stdout, args)
            self.assertEqual(os.listdir(paths.ATTACHED), [])
        for bad in ("", "-oProxyCommand=x"):
            no = self.app("connect", bad)
            self.assertEqual((no.returncode, "pocketop-ssh connect <서버 이름>" in no.stderr), (2, True), bad)

    def test_open_list(self):
        """설정의 '서버 목록 열기': 데스크탑이 떠 있으면 터미널 창에, 아니면 여는 법을 폰에 알린다"""
        put(os.path.join(BIN, "konsole"), '#!/bin/sh\necho "konsole[$*] $DECK_TERM $GPU" >> "$HOME/opened"\n', 0o755)
        put(os.path.join(HOME, "run/deck-session-env"), "export GPU=zink\n")
        env = dict(os.environ, XDG_RUNTIME_DIR=os.path.join(HOME, "run"), LANG="ko_KR.UTF-8")
        run = lambda up: subprocess.run([os.path.join(EXT, "bin/open-list")], env=dict(env, POCKETOP_DESKTOP_UP=up), check=True)
        run("1")
        put(os.path.join(BIN, "ghostty"), '#!/bin/sh\necho "ghostty[$*] $DECK_TERM $GPU" >> "$HOME/opened"\n', 0o755)
        run("1")
        self.assertEqual(self.lines(os.path.join(HOME, "opened")), [
            "konsole[--separate -e /opt/pocketop/bin/pocketop-ssh machines] desktop zink",
            "ghostty[--class=pocketop.servers --gtk-single-instance=false --quit-after-last-window-closed=true -e /opt/pocketop/bin/pocketop-ssh machines] desktop zink"])
        self.assertFalse(os.path.exists(os.path.join(HOME, "ext.log")))
        run("0")
        self.assertIn("notify|--tag|servers|데스크탑을 켜고", get(os.path.join(HOME, "ext.log")))

    def test_refuses_options(self):
        self.assertEqual(self.go("-oProxyCommand=x")[0], 2)
        self.assertEqual(self.lines(), [])

    def test_askpass(self):
        ask = os.path.join(LIB, "askpass")
        said = subprocess.run([ask, "Enter passphrase for key '~/.ssh/pocketop_ed25519': "], capture_output=True, text=True, check=True, start_new_session=True).stdout
        self.assertEqual(said, "from-phone\n")
        self.assertIn("secret|--timeout|120|--title|ssh 키의 암호: pocketop_ed25519|", get(os.path.join(HOME, "ext.log")))
        put(os.path.join(BIN, "pocketop-ext"), '#!/bin/sh\necho "$*" >> "$HOME/refused.log"; exit 3\n', 0o755)
        no = subprocess.run([ask, "Enter passphrase for key 'k': "], capture_output=True, text=True, check=False, start_new_session=True)
        self.assertEqual((no.returncode, no.stdout, "로그인하지 않아요" in no.stderr), (1, "", True))
        # 나머지는 터미널로 가고, 여기에는 터미널이 없다. 앞의 (사용자@머신) 은 머신이 보낸 물음에 ssh 가 붙이는 것이다:
        # 폰의 '키의 암호' 창에 뜨면 머신이 키의 암호를 받아 낼 수 있다
        for asked in ("kim@dev's password: ", "(kim@dev) Enter passphrase for key '/home/ubuntu/.ssh/id_ed25519': ", "(kim@dev) Passphrase: ", "Passphrase: "):
            self.assertEqual(subprocess.run([ask, asked], check=False, start_new_session=True).returncode, 1, asked)
        self.assertEqual(len(self.lines(os.path.join(HOME, "refused.log"))), 1)


class Herdr(Case):
    def test_only_the_reviewed_file(self):
        import hashlib
        src = os.path.join(HOME, "new")
        put(src, "program")
        good = hashlib.sha256(b"program").hexdigest()
        for digest, size in ((herdr.SHA256, 7), (good, 6), (good, 8)):
            with self.assertRaises(ValueError):
                herdr.download("file://" + src, digest, size)
            self.assertEqual(os.listdir(os.path.dirname(herdr.BINARY)), [])
        herdr.download("file://" + src, good, 7)
        self.assertTrue(os.access(herdr.BINARY, os.X_OK))

    def test_toast(self):
        herdr.terminal_toast()
        herdr.terminal_toast()
        self.assertEqual(get(herdr.CONFIG), '[ui.toast]\ndelivery = "terminal"\n')
        put(herdr.CONFIG, "[theme]\nx = 1")
        herdr.terminal_toast()
        self.assertEqual(get(herdr.CONFIG), '[theme]\nx = 1\n\n[ui.toast]\ndelivery = "terminal"\n')
        put(herdr.CONFIG, "[ui.toast]\nduration = 3\n")
        herdr.terminal_toast()
        self.assertEqual(get(herdr.CONFIG), "[ui.toast]\nduration = 3\n")


class Commands(Case):
    def run_app(self, *args, typed=""):
        return subprocess.run([APP, *args], input=typed, capture_output=True, text=True, check=False)

    def test_menu(self):
        put(paths.SSH_CONFIG, "Host home\n")
        out = self.run_app("machines", typed="\n".join("a,dev,192.0.2.1,me,,home,n,e,2,,192.0.2.7,,22,,a,lab,192.0.2.8,,,kim@192.0.2.5,n,e,3,,,,,-,d,1,y,q,".split(","))).stdout
        self.assertEqual(machines.ours(), [{"name": "dev", "host": "192.0.2.7", "user": "me", "port": "22", "jump": "home"},
                                            {"name": "lab", "host": "192.0.2.8", "user": "", "port": "", "jump": ""}])
        self.assertIn("me@192.0.2.1", out)
        self.assertIn("직접 고치세요", out)
        self.assertIn("me@192.0.2.1 (home 을(를) 거쳐)", out)
        self.assertIn("(kim@192.0.2.5 을(를) 거쳐)", out)
        self.assertEqual(out.count("그 서버도 목록에 더하고"), 1)
        self.assertEqual(self.run_app("list").stdout, "home\ndev\nlab\n")

    def test_add_test_remove(self):
        self.assertEqual(self.run_app("add", "dev", "192.0.2.1").returncode, 0)
        self.assertEqual(self.run_app("add", "dev", "192.0.2.1").returncode, 1)
        self.assertIn("✓", self.run_app("test").stdout)
        self.assertEqual(self.run_app("test", "away").returncode, 1)
        self.assertEqual(self.run_app("test", "-oProxyCommand=x").returncode, 1)
        self.assertEqual(self.run_app("remove", "dev").returncode, 0)
        self.assertEqual(self.run_app("nope").returncode, 2)
        self.assertEqual(self.run_app("add", "lab", "192.0.2.3", "", "", "kim@192.0.2.5").returncode, 0)
        self.assertEqual(machines.ours(), [dict(machines.EMPTY, name="lab", host="192.0.2.3", jump="kim@192.0.2.5")])

    @unittest.skipUnless(shutil.which("ssh-keygen"), "ssh-keygen 이 없음")
    def test_key(self):
        self.run_app("add", "dev", "192.0.2.1")
        for answer, phrase in (("n\n", ""), ("y\n", "from-phone")):
            self.assertEqual(self.run_app("key", typed=answer).returncode, 0)
            self.assertEqual(subprocess.run(["ssh-keygen", "-y", "-P", phrase, "-f", paths.KEY], capture_output=True, check=False).returncode, 0)
            self.assertIn("share|--timeout|120|--title|ssh 공개키|ssh-ed25519 ", get(os.path.join(HOME, "ext.log")))
            self.assertIn("IdentityFile ~/.ssh/pocketop_ed25519", get(paths.SSH_CONFIG))
            os.unlink(paths.KEY)
            os.unlink(paths.KEY + ".pub")


class Install(Case):
    """스크립트는 진짜 자리(/usr/local/lib)를 쓰므로 사본에서 그 자리만 바꿔 돌린다"""

    def script(self, name, **env):
        box = os.path.join(HOME, "box")
        if not os.path.isdir(box):
            shutil.copytree(EXT, box, ignore=shutil.ignore_patterns("__pycache__"))
            put(os.path.join(box, "py/keep_names.py"), get(os.path.join(box, "py/keep_names.py")).replace("/opt/", HOME + "/opt/"))
            put(os.path.join(box, "install.sh"), get(os.path.join(box, "install.sh")).replace("/usr/local/", HOME + "/usr/"), 0o755)
        dirs = {"POCKETOP_EXT_STATE": paths.STATE, "POCKETOP_EXT_CONFIG": os.path.dirname(paths.SETTINGS)}
        os.makedirs(dirs["POCKETOP_EXT_CONFIG"], exist_ok=True)
        subprocess.run([os.path.join(box, name)], cwd=box, env=dict(os.environ, POCKETOP_ACTION="install", POCKETOP_SSH_LIB=HOME + "/usr/lib/pocketop-ssh", **dirs) | env, check=True)

    def test_there_and_back(self):
        rc, conf = "alias ll='ls -l'", "Host home\n  User me\n"
        put(os.path.join(HOME, ".bashrc"), rc)
        put(paths.SSH_CONFIG, conf, 0o600)
        self.script("install.sh")
        self.script("install.sh", POCKETOP_ACTION="update")
        self.assertFalse(os.path.exists(paths.MOVED))
        self.assertFalse(os.path.exists(os.path.join(HOME, ".claude")))
        self.assertTrue(os.access(os.path.join(HOME, "usr/lib/pocketop-ssh/herdr-bin/ssh"), os.X_OK))
        self.assertTrue(os.access(os.path.join(HOME, "usr/sbin/herdr"), os.X_OK))
        self.assertFalse(os.path.exists(os.path.join(HOME, "usr/bin/goto")))
        self.assertFalse(os.path.exists(paths.GOTO_LEFT))
        machines.put(dict(machines.EMPTY, name="dev", host="192.0.2.1", jump="home"))
        self.script("uninstall.sh")
        self.assertEqual((get(os.path.join(HOME, ".bashrc")), get(paths.SSH_CONFIG)), (rc, conf))   # 새로 깐 홈의 ~/.bashrc 는 건드리지 않는다
        self.assertEqual(os.stat(paths.SSH_CONFIG).st_mode & 0o777, 0o600)
        self.script("install.sh")
        self.assertEqual(machines.every(), ["home", "dev"])

    def test_the_persons_own_host_wins(self):
        """지우고 사람이 같은 이름을 직접 쓴 뒤 다시 깔면, 되살리는 것은 나머지뿐이다"""
        self.script("install.sh")
        machines.put(dict(machines.EMPTY, name="dev", host="192.0.2.10", user="kim"))
        machines.put(dict(machines.EMPTY, name="lab", host="192.0.2.11", user=""))
        self.script("uninstall.sh")
        put(paths.SSH_CONFIG, "Host dev\n  HostName 192.0.2.77\n", 0o600)
        self.script("install.sh")
        self.assertEqual((machines.theirs(), [m["name"] for m in machines.ours()]), (["dev"], ["lab"]))
        self.script("uninstall.sh")
        put(paths.SSH_CONFIG, "Host dev lab\n  HostName 192.0.2.77\n", 0o600)
        self.script("install.sh")
        self.assertEqual(get(paths.SSH_CONFIG), "Host dev lab\n  HostName 192.0.2.77\n")

    def test_a_removed_machine_stays_removed(self):
        self.script("install.sh")
        machines.put(dict(machines.EMPTY, name="dev", host="192.0.2.10", user="kim"))
        self.script("uninstall.sh")
        self.script("install.sh")
        machines.drop("dev")
        self.script("install.sh", POCKETOP_ACTION="update")
        self.assertEqual(machines.every(), [])
        self.script("uninstall.sh")
        self.script("install.sh")
        self.assertEqual(machines.every(), [])

    def test_a_failed_install_loses_nothing(self):
        """되살린 뒤 설치가 실패하면 엔진이 ~/.ssh/config 를 되돌린다. 남긴 목록은 다음 설치가 또 쓴다. 제거가 끊겨 다시 돌아도 같다"""
        self.script("install.sh")
        machines.put(dict(machines.EMPTY, name="dev", host="192.0.2.10", user="kim"))
        self.script("uninstall.sh")
        self.script("uninstall.sh")
        before = get(paths.SSH_CONFIG)
        self.script("install.sh")
        put(paths.SSH_CONFIG, before, 0o600)
        self.script("install.sh")
        self.assertEqual(machines.every(), ["dev"])

    def test_files_behind_links(self):
        """~/.bashrc 와 ~/.ssh/config 를 링크로 관리하는 홈: 링크와 권한이 그대로이고 옆에 쓰던 파일이 남지 않는다"""
        real = os.path.join(HOME, "dotfiles")
        put(os.path.join(real, "rc"), "a=1\n", 0o640)
        put(os.path.join(real, "conf"), "Host home\n", 0o600)
        os.makedirs(os.path.dirname(paths.SSH_CONFIG))
        os.symlink(os.path.join(real, "rc"), os.path.join(HOME, ".bashrc"))
        os.symlink(os.path.join(real, "conf"), paths.SSH_CONFIG)
        self.script("install.sh")
        machines.put(dict(machines.EMPTY, name="dev", host="192.0.2.10", user=""))
        self.script("uninstall.sh")
        self.script("install.sh")
        self.assertEqual(machines.every(), ["home", "dev"])
        self.script("uninstall.sh")
        self.assertTrue(os.path.islink(os.path.join(HOME, ".bashrc")) and os.path.islink(paths.SSH_CONFIG))
        self.assertEqual({f: (get(os.path.join(real, f)), os.stat(os.path.join(real, f)).st_mode & 0o777) for f in os.listdir(real)},
                         {"rc": ("a=1\n", 0o640), "conf": ("Host home\n", 0o600)})

    APP_RC = "# >>> Deck: herdr alias (Deck 이 고쳐 씀) >>>\nalias dev='deck-herdr dev'\nalias two='deck-herdr two'\n# <<< Deck: herdr alias <<<\n"
    OLD_RC = "# >>> pocketop:ssh >>>\n[ -r /usr/local/lib/pocketop-ssh/aliases.sh ] && . /usr/local/lib/pocketop-ssh/aliases.sh\n# <<< pocketop:ssh <<<\n"

    def shell(self, line):
        """그 ~/.bashrc 를 읽은 셸에서. 엔진이 내놓는 명령은 깔려 있다"""
        if not os.path.exists(os.path.join(HOME, "gone")):
            put(os.path.join(HOME, "opt/pocketop/bin/pocketop-ssh"), "#!/bin/sh\necho \"$*\"\n", 0o755)
        env = dict(os.environ, PATH=HOME + "/usr/sbin:" + HOME + "/usr/bin:/usr/bin:/bin")
        return subprocess.run(["bash", "--norc", "-c", "shopt -s expand_aliases; . ~/.bashrc; " + line], capture_output=True, text=True, check=False, env=env).stdout.splitlines()

    @staticmethod
    def alias(name):
        return "alias %s='%s/opt/pocketop/bin/pocketop-ssh connect %s'" % (name, HOME, name)

    # 1.1 이 ~/.bashrc 에 남긴 글 그대로
    RC_1_1 = ("# 서버 이름만 쳐서 붙는 alias. 저절로 되던 것을 서버 연결 확장이 한 번 적어 두었어요. 이제 직접 고치거나 지우세요 [pocketop-ssh]\n"
              "if command -v goto >/dev/null; then\n  alias dev='goto dev'\n%s  alias two='goto two'\n  PATH=/usr/local/lib/pocketop-ssh/bin:$PATH   # herdr\nfi\n")

    def test_updating_from_1_1(self):
        """1.1 이 goto 로 적어 준 줄은 글이 그대로일 때만 한 번 바꾼다. 링크와 앞뒤 줄은 그대로이고, goto 를 부르는 줄이 남으면 한 번 알린다"""
        rc, real = os.path.join(HOME, ".bashrc"), os.path.join(HOME, "dotfiles/rc")
        put(real, "a=1\n" + self.RC_1_1 % "" + "b=2", 0o640)
        os.symlink(real, rc)
        put(paths.SSH_CONFIG, "Host dev two\n")
        put(os.path.join(HOME, "usr/lib/pocketop-ssh/bin/goto"), "")
        self.script("install.sh", POCKETOP_ACTION="update")
        want = "a=1\n" + self.RC_1_1.replace("command -v goto >/dev/null", "[ -x %s/opt/pocketop/bin/pocketop-ssh ]" % HOME) % "" + "b=2"
        for n in ("dev", "two"):
            want = want.replace("alias %s='goto %s'" % (n, n), self.alias(n))
        self.assertEqual((get(rc), os.path.islink(rc), os.stat(real).st_mode & 0o777), (want, True, 0o640))
        self.assertEqual(self.shell("alias; eval dev"), [self.alias("dev"), self.alias("two"), "connect dev"])
        self.assertFalse(os.path.exists(os.path.join(HOME, "usr/lib/pocketop-ssh/bin/goto")) or os.path.exists(paths.GOTO_LEFT))
        self.script("install.sh", POCKETOP_ACTION="update")
        self.assertEqual(get(rc), want)

        # 사람이 고친 줄, 사람이 따로 쓴 줄, 지운 뒤 새로 까는 홈
        mine = "alias d='TERM=xterm goto dev'\n# goto two\nalias two='goto two'\n"
        put(real, self.RC_1_1 % "  alias x='goto dev'  # 내 것\n" + mine)
        self.script("install.sh")
        text = get(rc)
        self.assertTrue(text.endswith("fi\n" + mine) and "  alias x='goto dev'  # 내 것\n" in text and "  " + self.alias("dev") + "\n" in text, text)
        for _ in range(2):
            watch.tell_goto_left()
        said = self.lines(os.path.join(HOME, "ext.log"))
        self.assertEqual(len(said), 1, said)
        self.assertIn("(dev, two). goto 를 /opt/pocketop/bin/pocketop-ssh connect 로 바꾸세요", said[0])
        put(real, "goto() { cd \"$1\"; }\ngoto dev\n")   # 사람의 goto
        self.script("install.sh")
        self.assertFalse(os.path.exists(paths.GOTO_LEFT))

    def test_moving_from_the_app(self):
        """앱이 만들어 주던 이름들이 사람의 alias 로 남는다. 앱은 제 블록만 거두고, 확장을 지워도 그 줄은 남되 걸리지 않는다"""
        rc = os.path.join(HOME, ".bashrc")
        put(rc, "alias mine='ssh mine'\nfn() { :; }\n" + self.APP_RC, 0o640)
        put(paths.SSH_CONFIG, "Host dev ls *.x mine fn\nHost=two\n")
        self.script("install.sh")
        self.script("install.sh")   # 끊겨 다시 돌아도 한 번만
        self.assertTrue(os.path.exists(paths.MOVED))
        self.assertEqual(os.stat(rc).st_mode & 0o777, 0o640)
        want = [self.alias("dev"), "alias mine='ssh mine'", self.alias("two")]
        self.assertEqual(self.shell("alias; command -v herdr"), want + [HOME + "/usr/sbin/herdr"])
        left = get(rc).replace(self.APP_RC, "")   # 앱이 하는 일 (GuestHerdr.withdraw)
        put(rc, left)
        self.assertEqual((self.shell("alias"), left.count("[pocketop-ssh]")), (want, 1))
        self.script("install.sh", POCKETOP_ACTION="update")
        self.script("uninstall.sh")
        self.assertEqual(get(rc), left)
        os.unlink(os.path.join(HOME, "opt/pocketop/bin/pocketop-ssh"))   # 엔진이 지운다
        put(os.path.join(HOME, "gone"), "")
        self.assertEqual(self.shell("alias"), ["alias mine='ssh mine'"])

    def test_updating_from_1_0_2(self):
        """1.0.2 의 블록 자리에 사람의 alias 가 남는다. 앞뒤의 줄과 링크는 그대로다"""
        rc, real = os.path.join(HOME, ".bashrc"), os.path.join(HOME, "dotfiles/rc")
        put(real, "a=1\n" + self.OLD_RC + "alias two=mine\n")
        os.symlink(real, rc)
        put(paths.SSH_CONFIG, "Host dev ls two\n")
        put(os.path.join(HOME, "usr/lib/pocketop-ssh/aliases.sh"), "")
        self.script("install.sh", POCKETOP_ACTION="update")
        self.script("install.sh", POCKETOP_ACTION="update")
        self.assertFalse(os.path.exists(os.path.join(HOME, "usr/lib/pocketop-ssh/aliases.sh")))
        self.assertTrue(os.path.islink(rc))
        text = get(rc)
        self.assertTrue(text.startswith("a=1\n# ") and text.endswith("\nif [ -x %s/opt/pocketop/bin/pocketop-ssh ]; then\n  %s\nfi\nalias two=mine\n" % (HOME, self.alias("dev"))), text)
        self.assertEqual(self.shell("alias"), [self.alias("dev"), "alias two='mine'"])
        put(real, self.OLD_RC + "a=1\n")   # 남길 이름이 없다
        put(paths.SSH_CONFIG, "")
        self.script("install.sh", POCKETOP_ACTION="update")
        self.assertEqual(get(rc), self.OLD_RC + "a=1\n")   # 엔진이 걷는다 (ext_engine_test.py)
        self.script("install.sh")
        self.assertEqual(get(rc), "a=1\n")

    def test_updating_keeps_the_herdr_that_runs(self):
        """~/.local/bin 이 PATH 의 앞인 홈: 1.0.2 는 채비 있는 herdr 를 그 앞에 두었다"""
        rc, first = os.path.join(HOME, ".bashrc"), 'PATH="$HOME/.local/bin:$PATH"\n'
        put(herdr.BINARY, "#!/bin/sh\n", 0o755)
        put(rc, first + self.OLD_RC)
        self.script("install.sh", POCKETOP_ACTION="update")
        self.assertEqual(self.shell("command -v herdr"), [HOME + "/usr/lib/pocketop-ssh/bin/herdr"])

    def test_purge_takes_only_our_herdr(self):
        self.script("install.sh")
        put(herdr.BINARY, "사람이 깐 것")
        self.script("uninstall.sh", POCKETOP_PURGE="1")
        self.assertTrue(os.path.exists(herdr.BINARY))


if __name__ == "__main__":
    try:
        unittest.main(verbosity=1)
    finally:
        shutil.rmtree(HOME, ignore_errors=True)
