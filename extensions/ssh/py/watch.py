"""우분투가 켜져 있는 동안 떠 있는 서비스. 스스로 하는 일은 없고 부를 때만 움직인다:

- 막대의 칩이 값을 물으면 (데스크탑이 보일 때만 묻는다) 지난 값을 바로 주고, 오래됐으면 뒤에서 새로 받는다.
  붙은 머신은 사람이 이미 붙은 것이라 늘 본다. 붙지 않은 머신들에 로그인하는 것은 설정 '서버 지켜보기' 를 켰을 때만.
- 거르개(lib/herdr-pty)가 herdr 의 알림을 보내면 어느 패인인지 찾아 폰에 알린다.

거르개와는 앱의 것(GuestAlerts)과 같은 약속을 쓴다: 한 줄 "<머신>\\t<제목>\\t<본문>", 같은 uid 끼리만."""
import json
import os
import socket
import struct
import subprocess
import threading
import time
from concurrent.futures import ThreadPoolExecutor

import alerts
import machines
import stats
from link import AWAY, CHANGED_KEY, DENIED, DOWN, NEW_KEY, NO_SHELL, Failed, Link
from paths import GOTO_LEFT, MOVED, attached, setting
from words import t

# 거르개와 칩이 부르는 abstract 이름 (lib/go 의 DECK_ALERT_SOCKET 과 같다)
ADDRESS = "\0pocketop-ssh"
# 붙은 머신의 값을 다시 받는 간격, 머신들을 둘러보는 간격, 볼 머신 수, 쓰지 않는 연결을 닫는 시간
LOAD_S, ROUND_S, MANY, IDLE_S = 10, 45, 8, 90
# 폰 주소를 몰라도 Tailscale 의 길을 알 수 있다: 머신이 보는 상대 주소가 그 주소다
PROBE = 'deck_probe "${SSH_CONNECTION%% *}"'
# 서버의 CPU 가 이만큼 바쁘면 칩의 톱니바퀴가 돈다
BUSY = 0.3


def same_user(s):
    """abstract 이름은 폰의 다른 앱도 열 수 있다. 게스트 훅은 같은 uid 를 둘 다 0 으로 보인다"""
    return struct.unpack("3i", s.getsockopt(socket.SOL_SOCKET, socket.SO_PEERCRED, 12))[1] == os.getuid()


def why(reason):
    return {AWAY: t("닿지 않음", "No answer"), DENIED: t("로그인 안 됨", "Login failed"),
            NEW_KEY: t("처음 보는 서버", "New host key"), CHANGED_KEY: t("호스트 키가 바뀜", "Host key changed")}.get(reason, "")


def look(link):
    """머신 하나를 본 값: {"stats", "latency", "failed", "at"}"""
    out = {"stats": {}, "latency": None, "failed": None, "at": time.monotonic()}
    try:
        out["stats"] = stats.parse(link.ask(PROBE))
        out["latency"] = link.ping()
    except Failed as e:
        out["failed"] = e.args[0]
    return out


class Watch:
    def __init__(self, notify):
        self.notify = notify
        self.links = {}
        self.seen = {}        # 머신 → look() 의 값
        self.tries = {}       # 붙은 머신에 잇달아 못 붙은 횟수
        self.running = set()  # 도는 중인 일: "load", "round"
        self.round_at = None
        self.told = []
        self.lock = threading.RLock()
        self.alert_lock = threading.Lock()

    # ---- 값 받기 ----
    def link(self, host):
        with self.lock:
            return self.links.setdefault(host, Link(host))

    def once(self, name, work, *args):
        """같은 일이 겹치지 않게 뒤에서"""
        with self.lock:
            if name in self.running:
                return
            self.running.add(name)

        def run():
            try:
                work(*args)
            finally:
                with self.lock:
                    self.running.discard(name)
        threading.Thread(target=run, daemon=True).start()

    def load(self, host):
        got = look(self.link(host))
        with self.lock:
            self.seen[host] = got
            self.tries[host] = self.tries.get(host, 0) + 1 if got["failed"] else 0

    def round(self, hosts, keep):
        def one(host):
            got = look(self.link(host))
            with self.lock:
                self.seen[host] = got
            if host != keep:
                self.link(host).close()
        with ThreadPoolExecutor(4) as pool:
            list(pool.map(one, hosts))

    def refresh(self):
        """칩이 물었다: 오래된 값을 뒤에서 새로 받는다 → (붙은 머신, 둘러보는 머신들)"""
        now, host = time.monotonic(), attached()
        if host and host != "@local":
            old = self.seen.get(host)
            # 못 붙으면 10분까지 늘려 가며: 머신에 실패한 로그인이 쌓이지 않게
            wait = min(600, LOAD_S * 2 ** min(6, self.tries.get(host, 0)))
            if old is None or now - old["at"] >= wait:
                self.once("load", self.load, host)
        hosts = machines.every()[:MANY] if setting("watch", False) else []
        if hosts and (self.round_at is None or now - self.round_at >= ROUND_S):
            self.round_at = now
            self.once("round", self.round, hosts, host)
        return host, hosts

    def tidy(self):
        """한동안 쓰지 않은 연결을 닫는다 → 아직 열린 것이 있나"""
        with self.lock:
            links = [l for l in self.links.values() if l.p is not None]
        for l in links:
            if time.monotonic() - l.used > IDLE_S:
                l.close()
        return any(l.p is not None for l in links)

    # ---- 칩 ----
    def chip(self, which):
        host, hosts = self.refresh()
        return self.load_chip(host) if which == "load" else self.link_chip(host, hosts)

    def link_chip(self, host, hosts):
        # label false: 위젯의 이름 '서버' 는 막대에 쓰지 않고 마우스를 올리면 보인다 (앱 0.5.2 부터, 그 앞의 앱은 이름을 쓴다)
        out = {"icon": "nf:f233", "label": False, "text": t("안 붙음", "not connected"), "tone": "muted"}
        if host == "@local":
            out.update(text="herdr", tone="normal")
        elif host:
            bad = (self.seen.get(host) or {}).get("failed") in DOWN
            out.update(text=host, tone="bad" if bad else "ok")
        if not hosts:
            return out
        items, up = [], 0
        for name in hosts:
            v = self.seen.get(name)
            item = {"label": name, "text": "…", "tone": "muted"}
            if v:
                down = v["failed"] in DOWN
                up += not down
                s = v["stats"]
                note = ["CPU %d%%" % round(s["cpu"] * 100)] if "cpu" in s else []
                note += [t("메모리 %d%%", "Memory %d%%") % round(s["mem"][0] / s["mem"][1] * 100)] if "mem" in s else []
                note += [stats.path(s)] if stats.path(s) else []
                item = {"label": name, "text": why(v["failed"]) if down else "%dms" % v["latency"] if v["latency"] is not None else t("켜짐", "On"),
                        "tone": "bad" if down else "ok", "note": " · ".join(note)}
            items.append(item)
        if not host:
            out["text"] = "%d/%d" % (up, len(hosts))
        out["detail"] = {"title": t("서버", "Servers"), "items": items}
        return out

    def load_chip(self, host):
        v = self.seen.get(host)
        if not host or host == "@local" or v and v["failed"] == NO_SHELL:
            return {"hidden": True}
        s = v["stats"] if v else {}
        bars = [{"label": "CPU", "value": s["cpu"]}] if "cpu" in s else []
        if "mem" in s:
            part = s["mem"][0] / s["mem"][1]
            bars.append({"label": t("메모리", "Memory"), "value": part, "tone": stats.tone(part)})
        # spin 은 앱 0.5.1 부터 안다: 그 앞의 앱에서는 멈춘 톱니바퀴다
        out = {"icon": "nf:f013", "spin": s.get("cpu", 0) >= BUSY, "label": False, "items": bars, "detail": {"title": host, "items": stats.rows(s, v["latency"]) if v else []}}
        if not bars:
            out["text"] = why(v["failed"]) if v else "…"
            out["detail"]["items"] = [{"label": out["text"]}]
        return out

    # ---- 알림 ----
    def alert(self, machine, title, body):
        title, body = alerts.split(title, body)
        tag, found, about = machine or "herdr", None, ()
        # 하나씩: 같은 스페이스의 두 알림이 같은 패인을 가리키지 않게
        with self.alert_lock:
            # 이름은 소켓으로 온 글이다: "-" 로 시작하면 ssh 의 옵션이 된다
            if machines.NAME.fullmatch(machine) and alerts.is_agent(title, body):
                try:
                    found = alerts.find(title, body, alerts.agents(self.link(machine).ask("deck_agents", 5.0))[0], self.told)
                except Failed:
                    pass
            if found:
                if found["event"]:
                    self.told = (self.told + [found["event"]])[-32:]
                if found["muted"]:
                    return
                title, body, tag = found["title"], found["body"], machine + " " + found["pane"]
                about = (alerts.target(machine, title),)
        self.notify(title, body, tag, *about)

    # ---- 듣기 ----
    def serve(self, s):
        with s:
            s.settimeout(3)
            if not same_user(s):
                return
            line = b""
            while not line.endswith(b"\n") and len(line) < 16384:
                got = s.recv(4096)
                if not got:
                    break
                line += got
            words = line.decode("utf-8", "replace").rstrip("\n").split("\t")
            if words[0] == "@chip" and len(words) == 2:
                s.sendall(json.dumps(self.chip(words[1]), ensure_ascii=False).encode())
            elif len(words) == 3:
                s.sendall(b"ok\n")
                s.close()
                self.alert(*words)

    def _serve(self, s):
        try:
            self.serve(s)
        except OSError as e:
            print("답하지 못함:", e, flush=True)

    def run(self, address=ADDRESS):
        with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as server:
            server.bind(address)
            server.listen(16)
            while True:
                # 열린 연결이 없으면 끝없이 기다린다: 쓰지 않을 때 폰을 깨우지 않는다
                server.settimeout(30 if self.tidy() else None)
                try:
                    s, _ = server.accept()
                except TimeoutError:
                    continue
                threading.Thread(target=self._serve, args=(s,), daemon=True).start()


def notify(title, body, tag, target=None):
    """글은 앱의 한도(제목 80자, 글 500자)까지. 본문이 없으면 제목이 글이다. target 은 사람이 이것만 끌 수 있는 대상 (alerts.target)"""
    head = (["--title", title[:80]] if title and body else []) + ["--tag", tag[:80]]
    text = ["--", (body or title)[:500]]

    def send(about):
        return subprocess.run(["pocketop-ext", "notify"] + head + about + text, stdin=subprocess.DEVNULL, check=False).returncode
    code = send(["--target", target] if target else [])
    if code == 6 and target:
        code = send([])   # 앱 0.5.0 까지의 명령은 --target 을 몰라 앱에 보내지 않고 끝난다. 3(사람이 껐다)에는 다시 보내지 않는다
    if code:
        print("알리지 못함 (%d)" % code, flush=True)


def keep_old_ways():
    """앱이 준비해 주던 우분투에서 옮겨 왔으면 하던 대로 둔다: 머신을 지켜보고, 늘 herdr 로 붙는다"""
    if not os.path.exists(MOVED):
        return
    done = [subprocess.run(["pocketop-ext", "set", k, v], stdin=subprocess.DEVNULL, check=False).returncode for k, v in (("watch", "true"), ("session", "herdr"))]
    if not any(done):
        os.unlink(MOVED)


def tell_goto_left():
    """1.2.0 에서 goto 가 없어졌다. 사람이 고쳐 쓴 줄은 건드리지 않고 무엇을 바꾸면 되는지 한 번 알린다"""
    try:
        with open(GOTO_LEFT, encoding="utf-8") as f:
            names = f.read().split()
        os.unlink(GOTO_LEFT)
    except OSError:
        return
    if names:
        notify(t("goto 명령이 없어졌어요", "The goto command is gone"),
               t("~/.bashrc 나 ~/.bash_aliases 에 goto 를 부르는 줄이 남아 있어요 (%s). goto 를 %s 로 바꾸세요",
                 "~/.bashrc or ~/.bash_aliases still calls goto (%s). Replace goto with %s") % (", ".join(names)[:200], "/opt/pocketop/bin/pocketop-ssh connect"), "goto")


def main():
    keep_old_ways()
    tell_goto_left()
    Watch(notify).run()
