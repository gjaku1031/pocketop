#!/usr/bin/env python3
"""컨테이너 안 (tools/dev/clip-bridge-test.py --kwin 이 부른다): 저장소의 deck-desktop 을 진짜 KWin·Klipper·지킴이로 띄우고,
폰 쪽만 가짜 합성기(wayland-phone)로 두어 클립보드 다리가 F-170 의 차례에서 사는지, 죽어도 되살아나는지,
켤 때 Klipper 가 되살린 옛 글이 폰의 글을 덮지 않는지(F-172) 본다."""
import importlib.machinery
import importlib.util
import os
import select
import shutil
import signal
import subprocess
import sys
import threading
import time

loader = importlib.machinery.SourceFileLoader("clip_test", "/repo/tools/dev/clip-bridge-test.py")
T = importlib.util.module_from_spec(importlib.util.spec_from_loader("clip_test", loader))
loader.exec_module(T)
B, check, until = T.B, T.check, T.until
RT = "/run/deck"


class Desk:
    """데스크탑의 프로그램: KWin 에 붙어 복사하고 지금 선택을 읽는다"""

    def __init__(self):
        self.c, self.lock = B.Conn("desk", RT + "/wayland-1"), threading.RLock()
        threading.Thread(target=self.run, daemon=True).start()

    def run(self):
        try:
            while True:
                select.select([self.c.sock], [], [])
                with self.lock:
                    self.c.pump()
        except (EOFError, OSError, RuntimeError):
            pass  # KWin 이 끝남

    def copy(self, data, extra=()):
        with self.lock:
            sid = self.c.new("source")
            self.c.req(self.c.mgr, 0, "n", sid)
            for m in ("text/plain;charset=utf-8", "text/plain", *extra):
                self.c.req(sid, 0, "s", m)
            self.c.payloads[sid] = data
            self.c.req(self.c.device, 0, "o", sid)

    def clear(self):
        with self.lock:
            self.c.req(self.c.device, 0, "o", 0)

    def mimes(self):
        with self.lock:
            return list(self.c.offers.get(self.c.selection, ()))

    def read(self):
        with self.lock:
            mime = next((m for m in B.TEXT if m in self.mimes()), None)
            if not mime:
                return None
            r, w = os.pipe()
            self.c.req(self.c.selection, 0, "sh", mime, fds=(w,))
            os.close(w)
        out = b""
        while select.select([r], [], [], 3)[0]:
            chunk = os.read(r, 65536)
            if not chunk:
                break
            out += chunk
        os.close(r)
        return out


def pids(name):
    """돌고 있는 것 (끝났지만 거두지 않은 것은 빼고)"""
    found = []
    for p in filter(str.isdigit, os.listdir("/proc")):
        try:
            with open(f"/proc/{p}/cmdline", "rb") as f:
                if any(os.path.basename(a) == name for a in f.read().decode(errors="replace").split("\0")[:2]):
                    found.append(int(p))
        except OSError:
            pass
    return found


def main():
    os.environ.update(PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", HOME="/root", XDG_RUNTIME_DIR=RT, LANG="C.UTF-8",
                      KWIN_WAYLAND_NO_PERMISSION_CHECKS="1", DECK_CLIP_OUTER="wayland-phone")
    for d in (RT, "/root/.config/deck", "/root/.config/autostart", "/usr/local/share/applications"):
        os.makedirs(d, exist_ok=True)
    os.chmod(RT, 0o700)
    for f in ("desktop-software", "desktop-no-gpu"):  # 컨테이너에는 GPU 가 없다
        open("/root/.config/deck/" + f, "w").close()
    for src in ("deck-desktop.sh", "deck-kwin.sh", "deck-plasmashell-keeper.sh", "deck-clip-bridge.py"):
        shutil.copy("/repo/guest/assets/linux/" + src, "/usr/local/bin/" + src.split(".")[0])
        os.chmod("/usr/local/bin/" + src.split(".")[0], 0o755)
    # 1분 산 다리를 오래 산 것으로 치는 것만 5초로: 여러 번 죽이는 시험이 쉬는 사이가 늘어난 것을 기다리지 않게 (늘어나는 것은 clip-bridge-test.py 가 본다)
    with open("/usr/local/bin/deck-plasmashell-keeper", "r+") as f:
        text = f.read()
        assert "++lived < 12" in text
        f.seek(0)
        f.truncate()
        f.write(text.replace("++lived < 12", "++lived < 1"))
    # 예전 앱이 만든 자동 시작이 남은 홈
    with open("/root/.config/autostart/deck-clip-bridge.desktop", "w") as f:
        f.write("[Desktop Entry]\nType=Application\nName=x\nExec=/usr/local/bin/deck-clip-bridge\n")
    phone = T.FakeComp(RT + "/wayland-phone", "zwlr_data_control_manager_v1")
    outer = subprocess.Popen(["dbus-run-session", "--", "kwin_wayland", "--virtual", "--width", "1280", "--height", "720", "--socket", "wayland-0",
                              "--no-lockscreen"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    until(lambda: os.path.exists(RT + "/wayland-0"), 20)
    outer_kwin = pids("kwin_wayland")[0]

    def boot():
        with open("/tmp/desktop.log", "w") as out:
            return subprocess.Popen(["deck-desktop", "1280", "720"], env=dict(os.environ, WAYLAND_DISPLAY="wayland-0"), stdout=out, stderr=out)

    def ready():
        ok = until(lambda: "다리 놓음" in log(), 90)
        until(lambda: pids("plasmashell"), 30)
        time.sleep(10)  # Klipper 가 뜬다
        return ok

    def log():
        with open("/tmp/desktop.log", errors="replace") as f:
            return f.read()

    def one():
        return len(pids("deck-clip-bridge")) == 1

    # 앞 데스크탑에서 복사한 글을 Klipper 기록에 남기고 끈다. 그사이 폰에서 새로 복사하고 다시 켠다
    top = boot()
    ready()
    desk = Desk()
    desk.copy(b"desk before")
    check("폰이 비어 있을 때 데스크탑에서 복사: 폰으로 간다", until(lambda: phone.read()[0] == b"desk before"))
    time.sleep(3)  # Klipper 가 기록을 파일에 적는다

    def restart():
        """끄고, 그사이 폰에서 복사하고, 다시 켠다"""
        top.terminate()
        for name in ("deck-plasmashell-keeper", "deck-clip-bridge", "plasmashell", "startplasma-wayland", "plasma_session", "ksmserver", "kded6",
                     "kwin_wayland_wrapper", "kwin_wayland"):  # 앱의 gui/DesktopLeftovers 자리
            for p in pids(name):
                if p != outer_kwin:
                    os.kill(p, signal.SIGKILL)
        top.wait()
        time.sleep(1)
        phone.set_text(b"phone first")
        return boot()

    # Klipper 가 뜨기 전에 데스크탑의 클립보드가 한 번 빈다 (복사한 프로그램이 바로 끝났다)
    top = restart()
    until(lambda: "다리 놓음" in log(), 90)
    early = Desk()
    early.copy(b"gone")
    early.clear()
    until(lambda: "Klipper 가 되살린 옛 글" in log() or phone.read()[0] == b"desk before", 30)
    time.sleep(B.KLIPPER_AGAIN + 0.5)
    check("되살리기 전에 데스크탑이 한 번 비어도 옛 글이 폰 글을 덮지 않는다", early.read() in (b"phone first", b"gone") and phone.read()[0] == early.read())
    early.copy(b"desk before")  # 다음 켜기의 맨 위 글
    time.sleep(3)
    top = restart()
    check("지킴이가 다리를 띄운다", ready())
    desk = Desk()
    time.sleep(0.5)
    check("다리는 하나다 (예전 자동 시작은 치운다)", one() and "이미 도는 중" not in log())
    check("켤 때 Klipper 가 옛 글을 되살린다 (이 시험의 바탕)", "Klipper 가 되살린 옛 글" in log())
    check("처음: 폰 글이 데스크탑으로 가고 폰에도 그대로다", desk.read() == b"phone first" and phone.read()[0] == b"phone first" and not phone.owner_is_bridge())
    first, rounds = pids("deck-clip-bridge"), 0
    for i in range(20):
        for x in "ab":
            phone.set_text(f"phone {i}{x}".encode())
            time.sleep(0.4)
        in_ok = until(lambda want=f"phone {i}b".encode(): desk.read() == want)
        desk.copy(f"desk {i}".encode())
        if not (in_ok and until(lambda want=f"desk {i}".encode(): phone.read()[0] == want)):
            break
        rounds += 1
    check(f"폰 글 둘 → 데스크탑 복사 20번 ({rounds})", rounds == 20 and pids("deck-clip-bridge") == first)

    def revive(between):
        time.sleep(6)
        n = log().count("다리 놓음")
        os.kill(pids("deck-clip-bridge")[0], signal.SIGKILL)
        time.sleep(0.3)  # Klipper 가 빈 자리를 메울 틈
        between()
        t = time.monotonic()
        ok = until(lambda: log().count("다리 놓음") > n, 60)
        time.sleep(1)
        print(f"     되살아나기까지 {time.monotonic() - t - 1:.1f}초", flush=True)
        return ok and one()

    phone.set_text(b"phone held")
    until(lambda: desk.read() == b"phone held")
    time.sleep(1)
    check("죽으면 다시 뜬다: 폰 글이 데스크탑에 있고 폰으로 되가지 않는다",
          revive(lambda: None) and desk.read() == b"phone held" and not phone.owner_is_bridge())
    check("죽은 동안 데스크탑에서 복사: 그 글이 남고 폰으로 간다",
          revive(lambda: desk.copy(b"desk new")) and desk.read() == b"desk new" and phone.read()[0] == b"desk new")
    check("죽은 동안 폰에서 복사: 데스크탑으로 온다", revive(lambda: phone.set_text(b"phone new"))
          and desk.read() == b"phone new" and phone.read()[0] == b"phone new")
    desk.copy(b"hunter2", (B.SECRET,))
    check("비밀 표시도 함께 간다", until(lambda: phone.read()[0] == b"hunter2") and B.SECRET in phone.read()[1])
    with phone.lock:
        sent = []
        real = phone.request

        def spy(c, obj, kind, op, a):
            if kind == "device" and op == 0:
                sent.append(a)
            real(c, obj, kind, op, a)
        phone.request = spy
    check("죽은 동안 비밀을 지움: 되살리지 않고, Klipper 가 메운 옛 글을 폰으로 보내지 않는다",
          revive(desk.clear) and desk.read() != b"hunter2" and not sent)
    print("     지운 뒤 데스크탑 선택의 MIME:", desk.mimes(), flush=True)
    check("로그에 글이 없다", not any(x in log() for x in ("phone held", "desk new", "phone new", "hunter2")))

    # 끄기: 맨 위가 끝나도 KWin 은 남아 있어 앱이 치운다 (gui/DesktopLeftovers). 앱은 지킴이도 함께 치우지만, 여기서는 남겨 두고 본다
    top.terminate()
    until(lambda: top.poll() is not None, 10)
    print("     맨 위가 끝난 뒤 남은 KWin:", len(pids("kwin_wayland")) - 1, flush=True)  # 하나는 바깥 것
    for p in pids("kwin_wayland_wrapper") + [p for p in pids("kwin_wayland") if p != outer_kwin]:
        os.kill(p, signal.SIGKILL)
    ended = until(lambda: not pids("deck-clip-bridge"), 10)
    outer.kill()  # 지킴이는 이름으로 KWin 을 찾는다: 시험의 바깥 KWin 도 없어야 폰과 같다
    for p in pids("kwin_wayland"):
        os.kill(p, signal.SIGKILL)
    n = log().count("클립보드 다리 다시 띄움")
    time.sleep(12)
    check("데스크탑이 꺼지면 지킴이가 남아 있어도 되살리지 않는다",
          ended and pids("deck-plasmashell-keeper") and not pids("deck-clip-bridge") and log().count("클립보드 다리 다시 띄움") == n)
    if T.fail:
        print("\n".join(x for x in log().splitlines() if "deck" in x))
    return T.fail


if __name__ == "__main__":
    sys.exit(main())
