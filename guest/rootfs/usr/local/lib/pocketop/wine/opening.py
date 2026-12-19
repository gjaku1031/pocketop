#!/usr/bin/python3
"""윈도우 프로그램의 창이 뜨기까지 폰에 '여는 중' 을 둔다 (ADR-0071 결정 6). 감싸개(wine)가 데스크탑에서 프로그램을 띄울 때 따로 띄운다.

  opening.py <감싸개의 프로세스 번호> <보일 이름> <바로 띄우나 1|0>

감싸개는 폴더를 맞추기 전에 이것을 띄운다. 처음 준비와 x86 번역 때문에 창은 수십 초 늦게 뜰 수 있고 그동안 화면에는 아무것도 없다. 그래서:
  1. KWin 에 창이 생기거나 앞으로 오는 것을 알려 달라고 한다 (KWin 스크립트가 이 프로세스를 D-Bus 로 부른다)
  2. 잠깐(DELAY) 기다린다: 그 사이 창이 뜨거나 끝나면 아무것도 알리지 않는다 (빨리 뜨는 것, 창 없는 명령)
  3. 앱이 보는 폴더(/run/pocketop/wine-opening)에 <번호> 파일로 이름을 둔다. 앱이 폰 알림을 띄운다 (wine/WineOpenings)
  4. 윈도우 프로그램의 창(Wayland 의 클래스가 .exe 로 끝남)이 생기거나 앞으로 오면, 또는 띄운 것이 창 없이 끝나면, 또는 LIMIT 이 지나면
     파일을 지운다. 앱이 알림을 거둔다
프로그램 이름은 모른다: 처음 나온 윈도우 프로그램의 창을 그 창으로 친다.
"""
import os
import signal
import sys
import tempfile
import time

import gi
gi.require_version("Gio", "2.0")
from gi.repository import Gio, GLib  # noqa: E402

sys.path.insert(0, os.path.dirname(os.path.realpath(__file__)))
import programs  # noqa: E402

FOLDER = os.environ.get("POCKETOP_WINE_OPENING", "/run/pocketop/wine-opening")
DELAY = float(os.environ.get("POCKETOP_WINE_OPENING_DELAY", "1.5"))   # 초
LIMIT = float(os.environ.get("POCKETOP_WINE_OPENING_LIMIT", "180"))   # 초. 폰에서 처음 준비(1분쯤)와 설치 프로그램의 첫 창까지
PATH, INTERFACE = "/WineOpening", "io.github.gjaku1031.pocketop.WineOpening"
XML = ("<node><interface name='%s'><method name='Seen'><arg type='s' direction='in'/><arg type='s' direction='in'/></method></interface></node>"
       % INTERFACE)
# 창이 생기거나(added) 앞으로 오면(activated: 이미 떠 있던 프로그램이 제 창을 다시 보임) 클래스를 알린다
SCRIPT = """function tell(what) { return function (w) { if (w && w.resourceClass) callDBus(target, "%s", "%s", "Seen", what, String(w.resourceClass)); }; }
workspace.windowAdded.connect(tell("added"));
workspace.windowActivated.connect(tell("activated"));
""" % (PATH, INTERFACE)


class Opening:
    def __init__(self, pid, name, direct):
        self.pid, self.name, self.direct = pid, name, direct
        self.prefix = os.environ.get("WINEPREFIX", "")
        self.file = os.path.join(FOLDER, str(pid))
        self.shown = self.done = False
        self.started = time.monotonic()
        self.loop = GLib.MainLoop()
        self.bus = Gio.bus_get_sync(Gio.BusType.SESSION)
        self.bus.register_object_with_closures2(PATH, Gio.DBusNodeInfo.new_for_xml(XML).interfaces[0], self.call, None, None)
        self.script = "pocketop-wine-opening-%d" % os.getpid()
        self.load()

    def kwin(self, path, interface, method, args=None):
        return self.bus.call_sync("org.kde.KWin", path, interface, method, args, None, 0, 5000, None).unpack()

    def load(self):
        with tempfile.NamedTemporaryFile("w", suffix=".js") as f:
            f.write("const target = %r;\n" % self.bus.get_unique_name() + SCRIPT)
            f.flush()
            try:
                number = self.kwin("/Scripting", "org.kde.kwin.Scripting", "loadScript", GLib.Variant("(ss)", (f.name, self.script)))[0]
                self.kwin("/Scripting/Script%d" % number, "org.kde.kwin.Script", "run")
            except GLib.Error as e:
                print("opening: KWin 에 창 알림을 부탁하지 못함: " + e.message, file=sys.stderr)

    def unload(self):
        try:
            self.kwin("/Scripting", "org.kde.kwin.Scripting", "unloadScript", GLib.Variant("(s)", (self.script,)))
        except GLib.Error:
            pass

    def call(self, _bus, _who, _path, _interface, _method, args, invocation):
        invocation.return_value(None)
        what, kind = args.unpack()
        # 앞으로 온 것은 잠깐 뒤부터 센다: 메뉴를 닫으면 그 전에 쓰던 창(다른 윈도우 프로그램일 수 있다)이 앞으로 돌아온다
        # Wine 자신의 창은 세지 않는다: 처음 준비 때 wineboot 가 "맞추는 중" 창을 띄울 수 있다
        if kind.lower().endswith(".exe") and kind.lower() not in programs.WINE_OWN and (what == "added" or time.monotonic() - self.started >= DELAY):
            self.finish()

    def show(self):
        """앱에 알린다: 다 쓴 뒤 이름을 바꿔 앱이 반쯤 쓴 파일을 읽지 않게"""
        if self.done:
            return False
        try:
            temp = os.path.join(FOLDER, ".%d.new" % self.pid)
            with open(temp, "w", encoding="utf-8") as f:
                f.write(self.name + "\n")
            os.replace(temp, self.file)
            self.shown = True
        except OSError as e:
            print("opening: 알리지 못함: %s" % e, file=sys.stderr)
        return False

    def check(self):
        """띄운 것이 끝났으면: 바로 띄운 것이면 창 없이 끝난 것이다. start 로 띄운 것이면 start 만 끝났을 수 있으니 폴더의 Wine 이 다 끝날 때까지"""
        if not os.path.exists("/proc/%d" % self.pid):
            if self.direct or not (self.prefix and programs.server(self.prefix)):
                self.finish()
                return False
        return True

    def finish(self):
        if self.done:
            return
        self.done = True
        if self.shown:
            try:
                os.unlink(self.file)
            except OSError:
                pass
        self.loop.quit()

    def run(self):
        GLib.timeout_add(int(DELAY * 1000), self.show)
        GLib.timeout_add(500, self.check)
        GLib.timeout_add(int(LIMIT * 1000), lambda: self.finish() or False)
        for sig in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):
            GLib.unix_signal_add(GLib.PRIORITY_DEFAULT, sig, lambda: self.finish() or False)
        self.loop.run()
        self.unload()


def main(pid, name, direct):
    started = time.monotonic()
    Opening(int(pid), name, direct == "1").run()
    print("opening: %s %.1f초" % (name, time.monotonic() - started), file=sys.stderr)


if __name__ == "__main__":
    main(*sys.argv[1:])
