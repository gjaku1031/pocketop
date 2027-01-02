#!/usr/bin/python3
"""즐겨찾기 타일(#157, ADR-0058)이 우분투에서 하는 일. 원본: 저장소 guest/assets/linux/pocketop-favourite.py (가상 머신을 켤 때마다 새로 놓는다)

usage: pocketop-favourite.py apps               메뉴에 나오는 앱: 한 줄에 '실행 항목의 id<탭>이름<탭>아이콘 그림(PNG)의 경로나 빈 글'
       pocketop-favourite.py open <id> [front]  앱을 연다. 떠 있으면 앞으로, 앞에 있으면 내린다 (front: 내리지 않는다)
       pocketop-favourite.py command <명령>     명령을 로그인 셸로 돌린다. 끝 코드는 그 명령의 것
open 의 끝 코드: 0 됐다, 3 그 앱이 없다, 4 띄우지 못했다, 5 띄웠지만 창이 뜨지 않았다, 6 데스크탑 세션이 없다

앱은 데스크탑 세션 밖에서 부른다: 세션의 환경은 지킴이가 남긴 파일(pocketop-session-env)에서 읽는다.
가상 머신의 우분투(avf 판)에서는 systemd 가 세션을 맡으므로 거기에 묻고, 띄우는 앱도 세션의 것으로 만든다.
창을 찾고 앞뒤를 바꾸는 법은 옛 런처 확장(0.6.0 에서 없앰)과 같다.
"""
import json
import os
import re
import signal
import struct
import subprocess
import sys
import tempfile
import time

RUN = os.environ.get("XDG_RUNTIME_DIR") or "/run/pocketop"
SESSION = os.path.join(RUN, "pocketop-session-env")
NOT_FOUND, NOT_STARTED, NO_WINDOW, NO_SESSION = 3, 4, 5, 6
# 세션이 환경을 남길 때까지, 띄운 앱의 창이 뜰 때까지 기다리는 상한 (초)
SESSION_WAIT = float(os.environ.get("POCKETOP_SESSION_WAIT", "20"))
WINDOW_WAIT = float(os.environ.get("POCKETOP_WINDOW_WAIT", "30"))
MAX_ICON = 512   # 앱이 그려 주는 크기 (GuestPictures)
# 가상 머신의 우분투인가. 우분투가 앱의 프로세스로 도는 판에는 systemd 가 없다
VM = os.path.exists(os.environ.get("POCKETOP_RELAY", "/run/pocketop/bin/pocketop-relay"))

PRESS = """(function () {
    const is = (w) => names.indexOf((w.desktopFileName || "").toLowerCase()) >= 0 || names.indexOf((w.resourceClass || "").toLowerCase()) >= 0;
    const ws = workspace.stackingOrder.filter((w) => w.normalWindow && !w.skipTaskbar && is(w));
    if (!ws.length) return;
    const active = workspace.activeWindow;
    if (!front && active && ws.indexOf(active) >= 0 && !active.minimized) { ws.forEach((w) => { w.minimized = true; }); return; }
    ws.forEach((w) => { w.minimized = false; });
    workspace.activeWindow = ws[ws.length - 1];
})();
"""


# ---- 실행 항목 ----
def data_dirs():
    home = os.environ.get("XDG_DATA_HOME") or os.path.expanduser("~/.local/share")
    return [home] + (os.environ.get("XDG_DATA_DIRS") or "/usr/local/share:/usr/share").split(":")


def read(path):
    """[Desktop Entry] 의 값"""
    got, inside = {}, False
    try:
        with open(path, encoding="utf-8", errors="replace") as f:
            for line in f:
                line = line.strip()
                if line.startswith("["):
                    inside = line == "[Desktop Entry]"
                elif inside and "=" in line and not line.startswith("#"):
                    k, v = line.split("=", 1)
                    got.setdefault(k.strip(), v.strip())
    except OSError:
        return {}
    return got


def entries():
    """(id, 경로, 값). 앞 폴더의 것이 이긴다: 가린 것(Hidden)도 뒤의 것을 가린다"""
    seen = set()
    for d in data_dirs():
        top = os.path.join(d, "applications")
        for root, _, names in os.walk(top):
            for n in sorted(names):
                path = os.path.join(root, n)
                key = os.path.relpath(path, top).replace("/", "-")
                if not n.endswith(".desktop") or key in seen:
                    continue
                seen.add(key)
                e = read(path)
                if e.get("Type") == "Application" and e.get("Hidden") != "true":
                    yield key[:-len(".desktop")], path, e


def in_menu(e):
    """KDE 의 메뉴에 나오고 창이 뜨는 것. 터미널에서 도는 것은 gio 가 띄울 터미널을 모른다"""
    only, never = e.get("OnlyShowIn", ""), e.get("NotShowIn", "")
    return (e.get("NoDisplay") != "true" and e.get("Terminal") != "true" and (not only or "KDE" in only.split(";")) and "KDE" not in never.split(";"))


def shown_name(key, e):
    lang = (os.environ.get("LANG") or "").split(".")[0]
    for k in ("Name[%s]" % lang, "Name[%s]" % lang.split("_")[0], "Name"):
        if e.get(k):
            return re.sub(r"\s+", " ", e[k])
    return key


def program(e):
    return os.path.basename((e.get("Exec", "").split() or [""])[0].strip('"')).lower()


def window_names(key, e, every):
    """그 앱의 창이 쓸 수 있는 이름(소문자). 시스템 설정의 창은 kdesystemsettings 라고 한다: 같은 프로그램을 띄우는 항목 가운데 그 id 를 품은 것도 센다"""
    same = [k for k, _, x in every if program(x) == program(e) and key.lower() in k.lower()]
    return sorted({n.lower() for n in [key, e.get("StartupWMClass") or key, *same] if '"' not in n and "\\" not in n})


# ---- 아이콘 ----
def png_side(path):
    """PNG 의 긴 변. PNG 가 아니면 0"""
    try:
        with open(path, "rb") as f:
            head = f.read(24)
    except OSError:
        return 0
    return max(struct.unpack(">II", head[16:24])) if len(head) == 24 and head[:8] == b"\x89PNG\r\n\x1a\n" else 0


def icon(name):
    """앱이 그릴 수 있는 그림: PNG 만. KDE 의 앱은 SVG 뿐인 것이 많다: 그때는 빈 글이고 앱이 글자 아이콘을 그린다"""
    if not name:
        return ""
    found = [name] if name.startswith("/") else []
    if not found:
        name = re.sub(r"\.(png|svg|xpm)$", "", name)
        for d in data_dirs():
            for size in (256, 192, 128, 96, 512, 64, 48):
                found.append(os.path.join(d, "icons/hicolor/%dx%d/apps/%s.png" % (size, size, name)))
            found.append(os.path.join(d, "pixmaps/%s.png" % name))
    for path in found:
        if 0 < png_side(path) <= MAX_ICON:
            return os.path.realpath(path)   # 앱은 링크를 따라가지 않는다
    return ""


def apps():
    rows = {}
    for key, _, e in entries():
        if in_menu(e) and not re.search(r"[\t\n]", key):
            rows[key] = (shown_name(key, e), icon(e.get("Icon", "")))
    for key, (name, picture) in sorted(rows.items(), key=lambda r: (r[1][0].lower(), r[0])):
        print("%s\t%s\t%s" % (key, name, "" if re.search(r"[\t\n]", picture) else picture))
    return 0


# ---- 창 ----
def kwin(path, method, *args):
    r = subprocess.run(["gdbus", "call", "--session", "--dest", "org.kde.KWin", "--object-path", path, "--method", method, *args],
                       stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=10, check=False)
    return r.stdout.decode("utf-8", "replace")


def has_window(query, names):
    """KWin 의 창 검색으로 후보를 받고(제목과 클래스의 일부가 맞는 것) 이름이 꼭 같은 창이 있는지 본다. 프로세스로 보지 않는 까닭: 크롬은 창을 다 닫아도 남는다"""
    for uuid in re.findall(r"'0_(\{[^}]*\})'", kwin("/WindowsRunner", "org.kde.krunner1.Match", query)):
        info = kwin("/KWin", "org.kde.KWin.getWindowInfo", uuid).lower()
        if any("'%s': <'%s'>" % (k, n) in info for k in ("desktopfile", "resourceclass") for n in names):
            return True
    return False


def press(names, front):
    run_in_kwin("const names = [%s], front = %s;\n%s" % (", ".join('"%s"' % n for n in names), "true" if front else "false", PRESS))


def run_in_kwin(text):
    plugin = "pocketop-favourite-%d" % os.getpid()
    with tempfile.NamedTemporaryFile("w", prefix="pocketop-favourite.", suffix=".js") as f:
        f.write(text)
        f.flush()
        script = re.sub(r"\D", "", kwin("/Scripting", "org.kde.kwin.Scripting.loadScript", f.name, plugin))
        kwin("/Scripting/Script" + script, "org.kde.kwin.Script.run")
        kwin("/Scripting", "org.kde.kwin.Scripting.unloadScript", plugin)


# ---- 세션 ----
def kept_env():
    """지킴이가 남긴 파일의 환경. 아직 없으면 빈 목록"""
    if not os.access(SESSION, os.R_OK):
        return []
    out = subprocess.run(["bash", "-c", '. "$1" && exec env -0', "sh", SESSION], stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, check=False).stdout
    return out.decode("utf-8", "surrogateescape").split("\0")


def manager_env():
    """사용자의 systemd 가 든 환경. Plasma 가 뜨며 제 것을 넘긴다. 데스크탑이 없으면 빈 목록"""
    os.environ["XDG_RUNTIME_DIR"] = run = "/run/user/%d" % os.getuid()   # 데스크탑이 뜨기 전에 불렸으면 없다
    os.environ["DBUS_SESSION_BUS_ADDRESS"] = "unix:path=%s/bus" % run
    out = subprocess.run(["busctl", "--user", "--json=short", "get-property", "org.freedesktop.systemd1", "/org/freedesktop/systemd1",
                          "org.freedesktop.systemd1.Manager", "Environment"],
                         stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, check=False).stdout
    pairs = json.loads(out)["data"] if out else []
    if not any(p.startswith("WAYLAND_DISPLAY=") for p in pairs):
        return []
    os.environ.pop("BROWSER", None)   # 세션 안에서는 주소를 앱에 보내지 않고 KDE 의 기본 브라우저로 연다
    return pairs


def session(wait):
    """데스크탑 세션의 환경을 입는다. 앱이 준 표시(POCKETOP_*)는 지킨다. 입었으면 참"""
    end = time.monotonic() + wait
    while not (pairs := manager_env() if VM else kept_env()):
        if time.monotonic() >= end:
            return False
        time.sleep(0.25)
    ours = {k: v for k, v in os.environ.items() if k.startswith("POCKETOP_")}
    for pair in pairs:
        k, eq, v = pair.partition("=")
        if eq:
            os.environ[k] = v
    os.environ.update(ours)
    return True


def open_app(want, front):
    if not session(SESSION_WAIT):
        return NO_SESSION
    every = list(entries())
    found = [(key, path, e) for key, path, e in every if key == want]
    if not found:
        return NOT_FOUND
    key, path, e = found[0]
    names = window_names(key, e, every)
    query = re.sub(r"^google-", "", key.rsplit(".", 1)[-1])
    if has_window(query, names):
        press(names, front)
        return 0
    # 세션의 프로그램으로 띄운다. gio 는 실행 항목의 Exec 과 DBusActivatable 을 풀어 준다
    # systemd 가 있으면 세션의 묶음(scope)에 넣는다: 앱과의 연결이 끊겨도 돌고, 데스크탑을 끄면 같이 끝난다
    scope = ["systemd-run", "--user", "--scope", "--quiet", "--collect", "--expand-environment=no", "--slice=app.slice"] if VM else []
    started = subprocess.run([*scope, "gio", "launch", path], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True, check=False)
    if started.returncode != 0:
        return NOT_STARTED
    end = time.monotonic() + WINDOW_WAIT
    while not has_window(query, names):
        if time.monotonic() >= end:
            return NO_WINDOW
        time.sleep(0.5)
    return 0


def command(text):
    if os.environ.get("POCKETOP_DESKTOP_UP") == "1":
        session(0)
    os.environ.pop("POCKETOP_DESKTOP_UP", None)
    run = ["bash", "-lc", text]
    if VM:
        return command_with_reader(run)
    os.execvp("bash", run)
    return 127


def command_with_reader(run):
    """relay 는 명령이 끝나면 출력을 닫는다. 명령이 뒤에 남긴 프로그램이 그 뒤에 글을 찍다가 죽지 않게, 따로 도는 것이 끝까지 읽어 준다"""
    rd, wr = os.pipe()
    if os.fork() == 0:
        os.setsid()
        os.close(wr)
        signal.signal(signal.SIGHUP, signal.SIG_IGN)
        listening = True
        while data := os.read(rd, 65536):
            try:
                if listening:
                    os.write(1, data)
            except OSError:
                listening = False
        os._exit(0)
    os.close(rd)
    code = subprocess.run(run, stdout=wr, stderr=wr, check=False).returncode
    return 128 - code if code < 0 else code


def main(args):
    # 안드로이드의 자바가 띄운 프로세스는 TERM 이 막혀 있고 자식이 물려받는다 (F-61): 풀지 않으면 종료 타일이 끝낼 수 없다
    signal.pthread_sigmask(signal.SIG_SETMASK, [])
    if args == ["apps"]:
        return apps()
    if args[:1] == ["open"] and len(args) in (2, 3):
        return open_app(args[1], args[2:] == ["front"])
    if args[:1] == ["command"] and len(args) == 2:
        return command(args[1])
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
