#!/usr/bin/python3
"""윈도우 폴더(WINEPREFIX) 하나의 도우미 (ADR-0071 결정 3). 감싸개(wine)가 데스크탑에서 그 폴더의 프로그램을 띄울 때 없으면 띄운다.

  tray.py <폴더>    환경은 감싸개가 준 것 그대로. 그 폴더의 도우미가 이미 돌면 그냥 끝난다 (잠금 <폴더>/.pocketop-tray, 번호는 .pocketop-tray.pid)

그 폴더의 모든 프로그램에 대해 (프로그램 이름은 모른다):
  - 트레이 아이콘을 KDE 의 트레이에 둔다 (StatusNotifierItem). 아이콘은 tray.exe 가 프로그램에게서 받는다 (소스는 저장소의 guest/wine-tray/tray.c).
    누르면 그 프로그램에 왼쪽 누름을 전하고 그 창을 앞으로 부른다. 오른쪽 메뉴는 우리 것이다: 프로그램의 메뉴는 Wayland 에서 포인터 자리에 뜨지 못한다.
    '끝내기' 는 그 프로그램만 윈도우를 끌 때처럼 끝낸다 (폴더의 다른 프로그램은 그대로)
  - 데스크탑에서 복사한 그림을 붙여넣을 수 있게 한다 (tray.exe 가 한다)
  - 프로그램이 제 창을 앞으로 부르면(이미 열린 대화방을 다시 열 때) KWin 에 그 창을 앞으로 부르게 한다: Wayland 의 Wine 은 이를 KWin 에 알리지 못한다.
    사람이 그 프로그램의 창을 쓰는 중이거나 막 프로그램을 띄웠을 때만 한다 (감싸개가 SIGUSR1 로 알린다). 다른 프로그램을 쓰는 사람의 입력을 빼앗지 않는다.
그 폴더에 사람이 띄운 프로그램도 아이콘도 없이 GRACE 초가 지나면 끝난다: tray.exe 가 끝나야 wineserver 도 끝난다. 할 일이 없을 때는 쉰다.
"""
import fcntl
import json
import os
import signal
import struct
import subprocess
import sys
import tempfile
import time

import gi
gi.require_version("Gio", "2.0")
from gi.repository import Gio, GLib, GLibUnix  # noqa: E402

HERE = os.path.dirname(os.path.realpath(__file__))
sys.path.insert(0, HERE)
import programs  # noqa: E402

WINE = os.environ.get("POCKETOP_WINE_REAL", "/usr/bin/wine")   # 진짜 Wine. 감싸개를 다시 지나지 않는다
GRACE = int(os.environ.get("POCKETOP_WINE_TRAY_GRACE", "60"))   # 초. 프로그램도 아이콘도 없을 때 기다리는 동안: 스스로 업데이트하고 다시 뜨는 사이
LOOK = int(os.environ.get("POCKETOP_WINE_TRAY_LOOK", "5"))   # 초. 폴더에 프로그램이 남았나 보는 간격
QUIT_WAIT = int(os.environ.get("POCKETOP_WINE_TRAY_QUIT", "10"))   # 초. '끝내기' 뒤 이만큼 지나도 그 프로그램이 남아 있으면 끝내 버린다
RAISE_AFTER = int(os.environ.get("POCKETOP_WINE_TRAY_RAISE", "15"))   # 초. 프로그램을 띄우거나 아이콘을 누른 뒤 이 동안은 그 창을 앞으로 부른다
KO = next((v for v in map(os.environ.get, ("POCKETOP_LANG", "LC_ALL", "LC_MESSAGES", "LANG")) if v), "").startswith("ko")
NIM_ADD, NIM_MODIFY, NIM_DELETE, NIM_SETVERSION = 0, 1, 2, 4
NIF_MESSAGE, NIF_ICON, NIF_TIP, NIF_STATE, NIF_INFO = 1, 2, 4, 8, 16
NIS_HIDDEN = 1
FALLBACK = "application-x-executable"   # 그림을 읽지 못했을 때
WM_LBUTTONDOWN, WM_LBUTTONUP, WM_LBUTTONDBLCLK, NIN_SELECT = 0x201, 0x202, 0x203, 0x400
# Wine 의 struct notify_data (dlls/shell32/systray.c): 창·번호·무엇이 있나·받을 메시지, 그림의 크기, 툴팁, 상태와 가림, 알림, 시간/판, 알림 제목, 깃발, GUID, 알림 그림
DATA = struct.Struct("<iIII4I256sII512sI128sI16s4I")
ITEM = """<node><interface name='org.kde.StatusNotifierItem'>
<property name='Category' type='s' access='read'/><property name='Id' type='s' access='read'/><property name='Title' type='s' access='read'/>
<property name='Status' type='s' access='read'/><property name='WindowId' type='i' access='read'/><property name='IconName' type='s' access='read'/>
<property name='IconPixmap' type='a(iiay)' access='read'/><property name='OverlayIconName' type='s' access='read'/>
<property name='AttentionIconName' type='s' access='read'/><property name='ToolTip' type='(sa(iiay)ss)' access='read'/>
<property name='ItemIsMenu' type='b' access='read'/><property name='Menu' type='o' access='read'/>
<method name='Activate'><arg type='i' direction='in'/><arg type='i' direction='in'/></method>
<method name='SecondaryActivate'><arg type='i' direction='in'/><arg type='i' direction='in'/></method>
<method name='ContextMenu'><arg type='i' direction='in'/><arg type='i' direction='in'/></method>
<method name='Scroll'><arg type='i' direction='in'/><arg type='s' direction='in'/></method>
<signal name='NewTitle'/><signal name='NewIcon'/><signal name='NewToolTip'/><signal name='NewStatus'><arg type='s'/></signal>
</interface></node>"""
MENU = """<node><interface name='com.canonical.dbusmenu'>
<property name='Version' type='u' access='read'/><property name='Status' type='s' access='read'/>
<property name='TextDirection' type='s' access='read'/><property name='IconThemePath' type='as' access='read'/>
<method name='GetLayout'><arg type='i' direction='in'/><arg type='i' direction='in'/><arg type='as' direction='in'/>
<arg type='u' direction='out'/><arg type='(ia{sv}av)' direction='out'/></method>
<method name='GetGroupProperties'><arg type='ai' direction='in'/><arg type='as' direction='in'/><arg type='a(ia{sv})' direction='out'/></method>
<method name='GetProperty'><arg type='i' direction='in'/><arg type='s' direction='in'/><arg type='v' direction='out'/></method>
<method name='Event'><arg type='i' direction='in'/><arg type='s' direction='in'/><arg type='v' direction='in'/><arg type='u' direction='in'/></method>
<method name='EventGroup'><arg type='a(isvu)' direction='in'/><arg type='ai' direction='out'/></method>
<method name='AboutToShow'><arg type='i' direction='in'/><arg type='b' direction='out'/></method>
<method name='AboutToShowGroup'><arg type='ai' direction='in'/><arg type='ai' direction='out'/><arg type='ai' direction='out'/></method>
</interface></node>"""
# 창이 이미 떠 있으면 프로그램은 아무것도 하지 않는다 (Wayland 에서는 제 창을 앞으로 부르지 못한다): KWin 에 시킨다.
# name 은 아이콘을 둔 프로그램의 실행 파일 이름(소문자) = Wine 창의 클래스
FRONT = """(function () {
    const ws = workspace.stackingOrder.filter((w) => w.normalWindow && w.resourceClass.toLowerCase() === name);
    if (ws.length) { const w = ws[ws.length - 1]; w.minimized = false; workspace.activeWindow = w; }
})();"""
# 프로그램이 앞으로 부른 창(제목 title)을 KWin 에서도 앞으로. name 은 그 프로그램의 클래스이고 모르면 빈 글(윈도우 프로그램이면 어느 것이든).
# 지금 앞인 창이 그 프로그램의 것일 때만 (anyway 면 늘: 사람이 막 띄웠거나 아이콘을 눌렀다). 제목이 같은 창이 여럿이면 KWin 은 뒤에 " <2>" 를 붙인다
RAISE = """(function () {
    const ours = (w) => name ? w.resourceClass.toLowerCase() === name : w.resourceClass.toLowerCase().endsWith(".exe");
    const now = workspace.activeWindow;
    if (!anyway && (!now || !ours(now))) return;
    const ws = workspace.stackingOrder.filter((w) => w.normalWindow && ours(w) && (w.caption === title || w.caption.startsWith(title + " <")));
    if (ws.length && !ws.includes(now)) { const w = ws[ws.length - 1]; w.minimized = false; workspace.activeWindow = w; }
})();"""


def t(ko, en):
    return ko if KO else en


def text(raw):
    return raw.decode("utf-16-le", "replace").split("\0")[0]


def pixmap(width, height, planes, bpp, bits):
    """윈도우 아이콘의 (가림 1비트, 색 BGRA) → KDE 가 읽는 ARGB. Wine 의 아이콘은 늘 32비트다. 아니면 None"""
    area = width * height
    mask = (area + 15) // 16 * 2
    if not area or planes != 1 or bpp != 32 or len(bits) < mask + area * 4:
        return None
    color = bits[mask:mask + area * 4]
    out = bytearray(area * 4)
    out[0::4], out[1::4], out[2::4], out[3::4] = color[3::4], color[2::4], color[1::4], color[0::4]
    if not any(out[0::4]):   # 투명도가 없는 옛 아이콘: 가림에서 0 인 점이 보이는 점이다
        row = (width + 15) // 16 * 2
        if row * height > mask:
            return None
        for y in range(height):
            for x in range(width):
                if not bits[y * row + x // 8] << x % 8 & 0x80:
                    out[(y * width + x) * 4] = 255
    return width, height, bytes(out)


class Icon:
    """프로그램이 둔 아이콘 하나 = KDE 트레이의 항목 하나. 항목마다 D-Bus 연결을 따로 쓴다 (항목의 자리가 연결마다 하나다)"""
    def __init__(self, tray, hwnd, number, pid):
        self.tray, self.hwnd, self.number, self.pid = tray, hwnd, number, pid
        self.message = self.version = 0
        self.tip, self.image, self.hidden = "", None, False
        self.bus = Gio.DBusConnection.new_for_address_sync(
            Gio.dbus_address_get_for_bus_sync(Gio.BusType.SESSION), Gio.DBusConnectionFlags.AUTHENTICATION_CLIENT | Gio.DBusConnectionFlags.MESSAGE_BUS_CONNECTION)
        for path, xml in (("/StatusNotifierItem", ITEM), ("/MenuBar", MENU)):
            self.bus.register_object_with_closures2(path, Gio.DBusNodeInfo.new_for_xml(xml).interfaces[0], self.call, self.read, None)
        # 트레이가 다시 뜨면(데스크탑 재시작) 다시 알린다
        self.seen = Gio.bus_watch_name_on_connection(self.bus, "org.kde.StatusNotifierWatcher", 0, self.register, None)

    def register(self, *_):
        self.bus.call("org.kde.StatusNotifierWatcher", "/StatusNotifierWatcher", "org.kde.StatusNotifierWatcher", "RegisterStatusNotifierItem",
                      GLib.Variant("(s)", (self.bus.get_unique_name(),)), None, 0, -1, None, self.registered)

    def registered(self, bus, result):
        try:
            bus.call_finish(result)
        except GLib.Error:   # kded 는 이름을 먼저 쥐고 자리는 조금 뒤에 만든다
            if not bus.is_closed():
                GLib.timeout_add_seconds(5, lambda: self.register())

    def close(self):
        Gio.bus_unwatch_name(self.seen)
        self.bus.close_sync()

    def update(self, data, bits):
        flags = data[2]
        if flags & NIF_MESSAGE:
            self.message = data[3]
        if flags & NIF_ICON:
            self.image = pixmap(*data[4:8], bits)
            self.signal("NewIcon")
        if flags & NIF_TIP:
            self.tip = text(data[8])
            self.signal("NewTitle")
            self.signal("NewToolTip")
        if flags & NIF_STATE and data[10] & NIS_HIDDEN:
            self.hidden = bool(data[9] & NIS_HIDDEN)
            self.signal("NewStatus", GLib.Variant("(s)", (self.status(),)))
        if flags & NIF_INFO and text(data[11]):
            self.bus.call("org.freedesktop.Notifications", "/org/freedesktop/Notifications", "org.freedesktop.Notifications", "Notify",
                          GLib.Variant("(susssasa{sv}i)", (self.title(), 0, FALLBACK, text(data[13]) or self.title(), GLib.markup_escape_text(text(data[11])), [], {}, -1)),
                          None, 0, -1, None, None)

    def signal(self, name, value=None):
        self.bus.emit_signal(None, "/StatusNotifierItem", "org.kde.StatusNotifierItem", name, value)

    def status(self):
        return "Passive" if self.hidden else "Active"

    def name(self):
        """프로그램의 이름: 실행 파일 이름에서 .exe 를 뗀 것. 모르면 Wine"""
        return os.path.splitext(self.tray.names.get(self.pid, ""))[0] or "Wine"

    def title(self):
        return self.tip.split("\n")[0].strip() or self.name()

    def press(self):
        # 두 번 눌러야 여는 프로그램도 있으므로 두 번 누름까지 보낸다
        for m in (WM_LBUTTONDOWN, WM_LBUTTONUP) + ((NIN_SELECT,) if self.version >= 3 else ()) + (WM_LBUTTONDBLCLK, WM_LBUTTONUP):
            w, l = (0, m | self.number << 16) if self.version >= 4 else (self.number, m)
            self.tray.say("%d %d %d %d\n" % (self.hwnd, self.message, w, l))
        self.tray.pressed()
        GLib.timeout_add(400, lambda: self.tray.front(self.pid))

    def read(self, _bus, _who, _path, interface, name):
        if interface == "com.canonical.dbusmenu":
            return {"Version": GLib.Variant("u", 3), "Status": GLib.Variant("s", "normal"), "TextDirection": GLib.Variant("s", "ltr"),
                    "IconThemePath": GLib.Variant("as", [])}[name]
        return {"Category": lambda: GLib.Variant("s", "ApplicationStatus"), "Id": lambda: GLib.Variant("s", self.name()), "Title": lambda: GLib.Variant("s", self.title()),
                "Status": lambda: GLib.Variant("s", self.status()), "WindowId": lambda: GLib.Variant("i", 0),
                "IconName": lambda: GLib.Variant("s", "" if self.image else FALLBACK), "IconPixmap": lambda: GLib.Variant("a(iiay)", [self.image] if self.image else []),
                "OverlayIconName": lambda: GLib.Variant("s", ""), "AttentionIconName": lambda: GLib.Variant("s", ""),
                "ToolTip": lambda: GLib.Variant("(sa(iiay)ss)", ("", [], self.title(), "")),
                "ItemIsMenu": lambda: GLib.Variant("b", False), "Menu": lambda: GLib.Variant("o", "/MenuBar")}[name]()

    def items(self):
        return {1: {"label": GLib.Variant("s", t("열기", "Open"))}, 2: {"type": GLib.Variant("s", "separator")}, 3: {"label": GLib.Variant("s", t("끝내기", "Quit"))}}

    def choose(self, item, event):
        if event == "clicked" and item == 1:
            self.press()
        elif event == "clicked" and item == 3:
            self.tray.end(self.pid)

    def call(self, _bus, _who, _path, _interface, method, args, invocation):
        args, answer = args.unpack(), None
        items = self.items()
        if method in ("Activate", "SecondaryActivate"):
            self.press()
        elif method == "GetLayout":
            children = [GLib.Variant("(ia{sv}av)", (i, p, [])) for i, p in items.items()] if args[0] == 0 and args[1] != 0 else []
            own = {"children-display": GLib.Variant("s", "submenu")} if args[0] == 0 else items.get(args[0], {})
            answer = GLib.Variant("(u(ia{sv}av))", (1, (args[0], own, children)))
        elif method == "GetGroupProperties":
            answer = GLib.Variant("(a(ia{sv}))", ([(i, p) for i, p in items.items() if not args[0] or i in args[0]],))
        elif method == "GetProperty":
            answer = GLib.Variant("(v)", (items.get(args[0], {}).get(args[1], GLib.Variant("s", "")),))
        elif method == "Event":
            self.choose(args[0], args[1])
        elif method == "EventGroup":
            for e in args[0]:
                self.choose(e[0], e[1])
            answer = GLib.Variant("(ai)", ([],))
        elif method == "AboutToShow":
            answer = GLib.Variant("(b)", (False,))
        elif method == "AboutToShowGroup":
            answer = GLib.Variant("(aiai)", ([], []))
        invocation.return_value(answer)


class Tray:
    def __init__(self, prefix):
        self.prefix = prefix
        self.icons, self.names, self.ending, self.rest = {}, {}, {}, b""
        self.idle = 0   # 프로그램도 아이콘도 없이 지난 초
        self.raise_until = time.monotonic() + RAISE_AFTER   # 띄운 프로그램과 함께 뜬다
        self.loop = GLib.MainLoop()
        self.helper = subprocess.Popen([WINE, os.path.join(HERE, "tray.exe")], stdin=subprocess.PIPE, stdout=subprocess.PIPE, bufsize=0)
        os.set_blocking(self.helper.stdout.fileno(), False)
        GLib.io_add_watch(self.helper.stdout.fileno(), GLib.PRIORITY_DEFAULT, GLib.IO_IN | GLib.IO_HUP | GLib.IO_ERR, self.heard)
        GLib.timeout_add_seconds(LOOK, self.look)

    def say(self, line):
        try:
            self.helper.stdin.write(line.encode())
        except OSError:
            pass

    def heard(self, fd, _condition):
        try:
            got = os.read(fd, 1 << 20)
        except BlockingIOError:
            return True
        if not got:   # Wine 이 끝났다 (wineserver -k, Wine 끄기) 또는 도우미가 죽었다: 아이콘을 거둔다
            self.loop.quit()
            return False
        *lines, self.rest = (self.rest + got).split(b"\n")
        for line in lines:
            word, *more = line.split(b" ")
            if word == b"ready":
                continue
            if word == b"front":
                title = bytes.fromhex(more[2].decode()).decode("utf-16-le", "replace") if len(more) > 2 else ""
                if title:
                    self.kwin(RAISE, name=self.names.get(int(more[0]), "").lower(), title=title, anyway=time.monotonic() < self.raise_until)
            elif word == b"name":
                self.names[int(more[0])] = bytes.fromhex(more[1].decode()).decode("utf-16-le", "replace")
            elif word == b"gone":
                pid = int(more[0])
                for key in [k for k, i in self.icons.items() if i.pid == pid]:
                    self.icons.pop(key).close()
                self.names.pop(pid, None)
                if pid in self.ending:
                    GLib.source_remove(self.ending.pop(pid))
            else:
                self.notify(int(word), int(more[0]), bytes.fromhex(more[1].decode()))
        return True

    def notify(self, what, pid, raw):
        if len(raw) < DATA.size:
            return
        data = DATA.unpack_from(raw)
        key = data[0], data[1]
        icon = self.icons.get(key)
        if what == NIM_DELETE:
            if icon:
                self.icons.pop(key).close()
        elif what in (NIM_ADD, NIM_MODIFY):
            if not icon:
                icon = self.icons[key] = Icon(self, *key, pid)
            icon.update(data, raw[DATA.size:])
        elif what == NIM_SETVERSION and icon:
            icon.version = data[12]

    def look(self):
        """폴더에 사람이 띄운 프로그램도 아이콘도 없이 GRACE 초가 지나면 끝낸다"""
        self.idle = 0 if self.icons or programs.programs(self.prefix) else self.idle + LOOK
        if self.idle >= GRACE:
            self.loop.quit()
            return False
        return True

    def pressed(self):
        """사람이 아이콘을 눌렀거나 프로그램을 띄웠다: 잠깐 동안은 그 프로그램이 부른 창을 앞으로 부른다"""
        self.raise_until = time.monotonic() + RAISE_AFTER
        return True

    def front(self, pid):
        name = self.names.get(pid)
        if name:
            self.kwin(FRONT, name=name.lower())
        return False

    def kwin(self, script, **values):
        """KWin 안에서 script 를 돌린다. values 를 상수로 준다"""
        bus = Gio.bus_get_sync(Gio.BusType.SESSION)

        def call(path, interface, method, args=None):
            return bus.call_sync("org.kde.KWin", path, interface, method, args, None, 0, 5000, None).unpack()
        with tempfile.NamedTemporaryFile("w", suffix=".js") as f:
            for key, value in values.items():
                f.write("const %s = %s;\n" % (key, json.dumps(value)))
            f.write(script)
            f.flush()
            name = "pocketop-wine-%d" % os.getpid()
            try:
                number = call("/Scripting", "org.kde.kwin.Scripting", "loadScript", GLib.Variant("(ss)", (f.name, name)))[0]
                call("/Scripting/Script%d" % number, "org.kde.kwin.Script", "run")
                call("/Scripting", "org.kde.kwin.Scripting", "unloadScript", GLib.Variant("(s)", (name,)))
            except GLib.Error as e:
                print("tray: 창을 앞으로 부르지 못함: " + e.message, file=sys.stderr)

    def end(self, pid):
        """윈도우를 끌 때처럼 그 프로그램에 끝낸다고 알린다 (tray.exe). QUIT_WAIT 초 뒤에도 남았으면 끝내 버린다"""
        if pid in self.ending:
            return
        self.say("%d\n" % pid)
        self.ending[pid] = GLib.timeout_add_seconds(QUIT_WAIT, self.force, pid)

    def force(self, pid):
        self.ending.pop(pid, None)
        print("tray: 프로그램 %d 이 끝내라는 말에 끝나지 않아 끝냄" % pid, file=sys.stderr)
        subprocess.Popen([WINE, "taskkill", "/f", "/pid", str(pid)], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        return False


def main(prefix):
    lock = open(os.path.join(prefix, ".pocketop-tray"), "a+")
    try:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:   # 이미 맡은 것이 있다
        return
    signal.signal(signal.SIGUSR1, signal.SIG_IGN)   # 준비되기 전에 온 것은 흘린다: 어차피 막 띄운 참이다
    # 번호는 다 쓴 뒤 이름을 바꿔 둔다: 감싸개가 빈 파일이나 반쯤 쓴 번호를 읽지 않게
    number = os.path.join(prefix, ".pocketop-tray.pid")
    with open(number + ".new", "w", encoding="ascii") as f:
        f.write("%d\n" % os.getpid())
    os.replace(number + ".new", number)
    tray = Tray(prefix)
    GLibUnix.signal_add(GLib.PRIORITY_DEFAULT, signal.SIGUSR1, tray.pressed)
    tray.loop.run()
    for icon in tray.icons.values():
        icon.close()
    tray.helper.stdin.close()
    # 잠금을 쥔 채 번호를 거둔다. 잠금은 프로세스가 끝날 때 풀린다
    try:
        os.unlink(number)
    except OSError:
        pass


if __name__ == "__main__":
    main(*sys.argv[1:])
