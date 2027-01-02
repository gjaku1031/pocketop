"""run.sh 의 컨테이너에서 도는 시험. 앱 노릇은 vm/session/test/run.py 의 것을 빌리고, 키는 KWin 의 시험용 프로토콜(fake_input)로 넣는다"""
import importlib.machinery
import importlib.util
import os
import signal
import socket
import struct
import subprocess
import sys
import time

SESSION, RUNTIME, OUT = "/pocketop/vm/session", "/run/user/1000", "/tmp/out"
ENV = {"HOME": "/home/ubuntu", "USER": "ubuntu", "PATH": "/usr/bin:/bin", "LANG": "C.UTF-8", "XDG_RUNTIME_DIR": RUNTIME, "XDG_CURRENT_DESKTOP": "KDE",
       "XDG_SESSION_TYPE": "wayland", "KDE_FULL_SESSION": "true", "KDE_SESSION_VERSION": "6", "WAYLAND_DISPLAY": "wayland-0", "QT_QPA_PLATFORM": "wayland",
       "DBUS_SESSION_BUS_ADDRESS": f"unix:path={RUNTIME}/bus", "KWIN_WAYLAND_NO_PERMISSION_CHECKS": "1", "SLOW": os.environ.get("SLOW", "1")}


def as_ubuntu():
    """우리 것을 게스트의 자리에 놓고, 환경을 세션의 것으로 갈아 사용자로 다시 뜬다"""
    os.makedirs("/run/pocketop")
    for part in ("clip/payload", "ime/payload"):
        subprocess.run(["cp", "-RL", f"{SESSION}/{part}/.", "/run/pocketop/"], check=True)
    subprocess.run(["cp", "-RL", f"{SESSION}/ime/disk/.", "/"], check=True)
    subprocess.run(["install", "-d", "-o", "1000", "-g", "1000", "-m", "700", RUNTIME, OUT], check=True)
    os.execvpe("setpriv", ["setpriv", "--reuid=1000", "--regid=1000", "--init-groups", "python3", "-Bu", __file__], ENV)


if os.getuid() == 0:
    as_ubuntu()
sys.path.insert(0, f"{SESSION}/test")
import run as app  # noqa: E402
load = importlib.machinery.SourceFileLoader("clip", "/run/pocketop/bin/pocketop-clip")
clip = importlib.util.module_from_spec(importlib.util.spec_from_loader("clip", load))
load.exec_module(clip)


def start(name, *argv):
    return subprocess.Popen(argv, stdout=open(f"{OUT}/{name}.log", "ab"), stderr=subprocess.STDOUT, start_new_session=True)


class Local(app.Link):
    """relay 를 지나지 않고 데몬의 소켓에 바로"""

    def __init__(self, path):
        self.s, self.buf = socket.socket(socket.AF_UNIX), b""
        self.s.connect(path)


class Keyboard:
    pressed = False   # app.Ime 가 본다: 누른 뒤의 글자는 KWin 이 그 키를 지났다는 답을 기다린다

    def __init__(self):
        name = "org_kde_kwin_fake_input"
        self.kwin = clip.Desktop(f"{RUNTIME}/wayland-0", lambda mimes: None)
        self.id = self.kwin.new()
        self.kwin.send(2, 0, struct.pack("<I", self.kwin.globals[name]) + clip.wl_string(name) + struct.pack("<II", 4, self.id))   # wl_registry.bind
        self.kwin.send(self.id, 0, clip.wl_string("test") + clip.wl_string("test"))   # authenticate
        self.kwin.roundtrip()
        time.sleep(1)

    def press(self, name):
        for down in (1, 0):
            self.kwin.send(self.id, 10, struct.pack("<II", app.KEYS[name], down))   # keyboard_key
            self.kwin.roundtrip()
        self.pressed = True

    def settle(self):
        """press 가 이미 KWin 의 답까지 기다렸다"""


def read(path):
    try:
        with open(path) as f:
            return f.read()
    except FileNotFoundError:
        return ""


def typed(name, keys, ime, *argv):
    """프로그램을 띄워 한글과 키를 섞어 치고, 적힌 것을 본다. 프로그램은 친 것을 <name>.txt 에 적는다"""
    before = ime.marks["a"]
    program = start(name, *argv)
    end = time.time() + 30 * app.SLOW
    while ime.marks["a"] in ("", before) and time.time() < end:
        time.sleep(0.1)
    app.check(f"{name}/입력란을 알린다", ime.marks["a"] not in ("", before), ime.marks)
    time.sleep(2 * app.SLOW)
    ime.word("ㅎ 하 한", "ㄱ 그 글")
    keys.press("space")
    ime.word("ㅇ 아 안")
    keys.press("x")
    keys.press("enter")
    got = app.until(lambda: read(f"{OUT}/{name}.txt"), 10)
    app.check(f"{name}/한글", got == "한글 안x\n", repr(got))
    return program


def main():
    app.socket_of = lambda vm, name: Local(f"{RUNTIME}/{name}")
    start("bus", "dbus-daemon", "--session", f"--address={ENV['DBUS_SESSION_BUS_ADDRESS']}", "--nofork", "--nopidfile")
    time.sleep(1)
    start("kwin", "kwin_wayland", "--virtual", "--width", "1280", "--height", "800", "--no-lockscreen", "--socket", "wayland-0")
    ime = app.Ime(None, Keyboard)   # 입력기의 소켓이 생길 때까지 기다린다
    keys = ime.keys = Keyboard()
    konsole = typed("qt", keys, ime, "konsole", "-e", "bash", "-c", f"read -r x; echo \"$x\" > {OUT}/qt.txt; cat > {OUT}/qt-again.txt")
    before = ime.marks["a"]
    typed("gtk4", keys, ime, "bash", "-c", f"zenity --entry > {OUT}/gtk4.txt")
    # 창이 닫히면 뒤의 창이 다시 받는다
    app.until(lambda: ime.marks["a"] not in ("", before), 10)
    time.sleep(1)
    ime.word("ㄷ 다 다", "ㅅ 시")
    keys.press("enter")
    got = app.until(lambda: read(f"{OUT}/qt-again.txt"), 10)
    app.check("창을 오간 뒤/한글", got == "다시\n", repr(got))
    os.killpg(konsole.pid, signal.SIGTERM)
    if not all(app.results):
        for name in sorted(os.listdir(OUT)):
            if name.endswith(".log"):
                print(f"---- {name}\n" + "".join(open(f"{OUT}/{name}", errors="replace").readlines()[-15:]))
    print(f"{app.results.count(True)}/{len(app.results)}")
    return not all(app.results)


if __name__ == "__main__":
    sys.exit(main())
