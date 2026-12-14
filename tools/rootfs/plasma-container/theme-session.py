#!/usr/bin/python3
"""컨테이너 안에서 도는 부분 (theme-plasma-test.sh --session 이 부른다). 폰의 게스트처럼 startplasma 로 온 세션을 띄운다: theme.py 는 plasmashell 만 띄워
KDE 가 켜지며 하는 일(색 구성의 지문 보기, 기본값 층 쓰기, GTK 로 옮기기)이 없다. /repo 저장소, /ext 테마 확장, /out 화면과 로그"""
import configparser
import glob
import hashlib
import json
import os
import shutil
import subprocess
import sys
import time

HOME, RUN, CONFIG = "/root", "/tmp/xdg", "/root/.config"
ENGINE = "/repo/guest/rootfs/usr/local/lib/deck/ext_engine.py"
OFFSCREEN = dict(QT_QPA_PLATFORM="offscreen")
LANGUAGES = {"영어": dict(LANG="C.UTF-8", LANGUAGE="en_US"), "한국어": dict(LANG="ko_KR.UTF-8", LANGUAGE="ko:en")}   # 앱이 넘기는 꼴 (GuestLanguage)
spoken = "영어"
DECORATION = "[org.kde.kdecoration2]"
session = {}
fail = 0


def eq(name, want, got):
    global fail
    print("ok   " + name if want == got else "FAIL %s\n  기대: %r\n  실제: %r" % (name, want, got), flush=True)
    fail |= want != got


def engine(up, *args):
    env = dict(HOME=HOME, PATH=os.environ["PATH"], LANG="C.UTF-8", POCKETOP_APP_VERSION="1.0.0", POCKETOP_UBUNTU="desktop", POCKETOP_DESKTOP_UP="1" if up else "0")
    r = subprocess.run([sys.executable, ENGINE, *args], env=env, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    if r.returncode:
        sys.exit("FAIL 엔진 %s → %d\n%s\n%s" % (" ".join(args), r.returncode, r.stdout[-2000:], r.stderr[-2000:]))
    return json.loads(r.stdout.strip().split("\n")[-1])["result"]


def running(name):
    return subprocess.run(["pgrep", "-x", name], stdout=subprocess.PIPE, text=True).stdout.split()


def start():
    """deck-desktop 이 하는 일. 떠 있는 plasmashell 의 환경을 session 에 둔다"""
    log = open("/out/session.log", "a")
    env = dict(os.environ, HOME=HOME, XDG_RUNTIME_DIR=RUN, DISPLAY=":1", PATH="/tmp/bin:" + os.environ["PATH"], KWIN_COMPOSE="Q", XDG_SESSION_TYPE="wayland", **LANGUAGES[spoken])
    # KDE 는 첫 세션의 LANG 을 여기 적어 두고 다음부터 그것을 쓴다
    for group, key in (("Translations", "LANGUAGE"), ("Formats", "LANG")):
        subprocess.run(["kwriteconfig6", "--file", "plasma-localerc", "--group", group, "--key", key, env[key]], env=env, check=True)
    subprocess.Popen(["dbus-run-session", "startplasma-wayland"], env=env, stdout=log, stderr=log, start_new_session=True)
    for _ in range(120):
        if running("plasmashell"):
            break
        time.sleep(1)
    time.sleep(12)   # kded 와 막대까지 다 뜨도록
    if not (pid := running("plasmashell")):
        sys.exit("FAIL plasmashell 이 뜨지 않음 (/out/session.log)")
    with open("/proc/%s/environ" % pid[0]) as f:
        session.clear()
        session.update(x.split("=", 1) for x in f.read().split("\0") if "=" in x)
    with open("/run/deck/deck-session-bus", "w") as f:
        f.write(session["DBUS_SESSION_BUS_ADDRESS"] + "\n")


def stop():
    old = ("startplasma-way", "plasmashell", "kded6", "kwin_wayland_wr", "kwin_wayland", "dbus-run-sessio")
    for sig in ("-TERM", "-KILL"):
        for name in old:
            subprocess.run(["pkill", sig, "-x", name])
        for _ in range(10):
            if not any(map(running, old)):
                break
            time.sleep(1)
    time.sleep(2)


def restart():
    stop()
    start()


def values(path):
    c = configparser.RawConfigParser(strict=False, delimiters=("=",))
    c.optionxform = str
    with open(path) as f:
        c.read_string("[맨 위]\n" + f.read())
    return {"%s/%s" % (s, k): v for s in c.sections() for k, v in c[s].items()}


def own_frame():
    """사람의 kwinrc 에 적힌 창틀. 그 파일의 다른 것은 KWin 이 아무 때나 고친다 (타일 나누기)"""
    with open(CONFIG + "/kwinrc") as f:
        lines = f.read().split("\n")
    if DECORATION not in lines:
        return []
    group = lines[lines.index(DECORATION) + 1:]
    return sorted(x for x in group[:next((i for i, x in enumerate(group) if x.startswith("[")), None)] if x)


def frame():
    """떠 있는 KWin 이 그리는 창틀. 파일이 맞아도 이것이 이름 없는 그림 창틀이면 제목줄이 없다 (F-160)"""
    r = subprocess.run(["qdbus6", "org.kde.KWin", "/KWin", "org.kde.KWin.supportInformation"], env=session, stdout=subprocess.PIPE, text=True)
    plugin, theme = (next((x.split(": ", 1)[1] for x in r.stdout.split("\n") if x.startswith(k)), "") for k in ("Plugin: ", "Theme: "))
    # KDE 의 창틀에는 이름이 뜻이 없다: 켜진 뒤에는 비어 있고 설정을 다시 읽으면 Breeze 다
    return plugin + (" " + theme if theme.startswith("__aurorae__") else "")


def state():
    """해제하면 입히기 전과 같아야 하는 것. GTK 쪽은 kded 가 KDE 의 설정에서 만든다"""
    out = {"kwinrc 의 창틀": own_frame(), "KWin 의 창틀": frame()}
    for p in [CONFIG + "/kdeglobals"] + glob.glob(CONFIG + "/Trolltech.conf") + glob.glob(CONFIG + "/kdedefaults/*") + glob.glob(CONFIG + "/gtk-*/settings.ini"):
        name = p[len(CONFIG) + 1:]
        out.update({name + ": " + k: v for k, v in values(p).items()} if not name.endswith("package") else {name: open(p).read()})
    for kind in ("color-schemes", "aurorae"):
        out.update({p: "" for p in glob.glob(HOME + "/.local/share/%s/**" % kind, recursive=True)})
    return out


def changes(a, b):
    return {k: (a.get(k), b.get(k)) for k in a.keys() | b.keys() if a.get(k) != b.get(k)}


def shot(name):
    window = subprocess.Popen(["dolphin", "/usr/share"], env=dict(session, QT_QPA_PLATFORM="wayland"), stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(6)
    subprocess.run(["import", "-display", ":1", "-window", "root", "/out/session-%s.png" % name], stderr=subprocess.DEVNULL)
    window.terminate()
    window.wait()


def choose(scheme):
    subprocess.run(["plasma-apply-colorscheme", scheme], env=dict(session, **OFFSCREEN), check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    restart()


def write_frame(*lines):
    """사람의 kwinrc 에 창틀의 줄을 이것만 남긴다"""
    with open(CONFIG + "/kwinrc") as f:
        groups = ("\n" + f.read()).split("\n[")
    groups = [g for g in groups if not g.startswith(DECORATION[1:])] + ([DECORATION[1:] + "\n" + "\n".join(lines) + "\n"] if lines else [])
    with open(CONFIG + "/kwinrc", "w") as f:
        f.write("\n[".join(groups).lstrip("\n"))
    subprocess.run(["qdbus6", "org.kde.KWin", "/KWin", "org.kde.KWin.reconfigure"], env=session, stdout=subprocess.DEVNULL)
    time.sleep(2)


def pick_frame(name):
    """시스템 설정의 창 장식에서 고르는 것과 같은 코드(KWinDecorationSettings)로 적는 KDE 의 도구"""
    tool = glob.glob("/usr/lib/*/libexec/kwin-applywindowdecoration")[0]
    subprocess.run([tool, name], env=dict(session, **OFFSCREEN), check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(2)


def frames(t):
    """창틀을 바꾸는 테마: 사람이 고른 창틀은 남고, KWin 이 옮겨 적은 줄은 남지 않는다 (F-160). 창틀을 고르지 않은 데스크탑이 떠 있을 때 부른다"""
    plain = frame()

    def on():
        engine(True, "theme-on", ext, t)
        time.sleep(3)

    def off(up=True):
        engine(up, "theme-off")
        time.sleep(3)

    for what, *lines in (("이름 없는 그림 창틀", "library=org.kde.kwin.aurorae.v2"), ("지웠다는 표시", "library[$d]"), ("지웠다는 표시와 빈 이름", "library[$d]", "theme=")):
        write_frame(*lines)
        on()
        eq("테마 %s: 앞서 남은 줄(%s)이 있어도 창틀이 테마의 것" % (t, what), True, "__aurorae__svg__" in frame())
        mine = frame().split("__aurorae__svg__")[-1]
        shutil.rmtree(HOME + "/.local/share/aurorae/themes/Mine", ignore_errors=True)
        shutil.copytree(HOME + "/.local/share/aurorae/themes/" + mine, HOME + "/.local/share/aurorae/themes/Mine")
        os.rename(HOME + "/.local/share/aurorae/themes/Mine/%src" % mine, HOME + "/.local/share/aurorae/themes/Mine/Minerc")
        off()
        eq("테마 %s: 앞서 남은 줄(%s)이 해제하면 사라진다" % (t, what), ([], plain), (own_frame(), frame()))
    for up in (True, False):
        on()
        write_frame("library=org.kde.kwin.aurorae.v3")   # 다음 판의 KWin 이 또 이름을 바꿔 적었다
        if not up:
            stop()
        off(up)
        if not up:
            start()
        eq("테마 %s: KWin 이 다른 이름으로 옮겨 적어도 해제하면 처음 것 (데스크탑 %s)" % (t, "켜짐" if up else "꺼짐"), ([], plain), (own_frame(), frame()))
    for what, name, shown in (("그림으로 된 것", "__aurorae__svg__Mine", "__aurorae__svg__Mine"), ("KDE 의 것", "Breeze", "org.kde.breeze")):
        on()
        pick_frame(name)
        eq("테마 %s: 입은 채 고른 창틀(%s)이 바로 보인다" % (t, what), True, shown in frame())
        off()
        eq("테마 %s: 입은 채 고른 창틀(%s)은 해제해도 남는다" % (t, what), True, shown in frame())
        restart()
        eq("테마 %s: 입은 채 고른 창틀(%s)은 껐다 켜도 남는다" % (t, what), True, shown in frame())
        write_frame()
    pick_frame("__aurorae__svg__Mine")
    before = own_frame(), frame()
    eq("테마 %s: 입히기 전에 창틀을 골라 두었다" % t, True, "Mine" in before[1])
    on()
    restart()
    eq("테마 %s: 입히기 전에 고른 창틀이 테마를 이긴다" % t, before, (own_frame(), frame()))
    off()
    eq("테마 %s: 입히기 전에 고른 창틀은 껐다 켜고 해제해도 그대로" % t, before, (own_frame(), frame()))
    restart()
    eq("테마 %s: 입히기 전에 고른 창틀은 다시 켜도 그대로" % t, before, (own_frame(), frame()))
    write_frame()


for d in (CONFIG, "/run/deck", "/tmp/bin"):
    os.makedirs(d, exist_ok=True)
os.makedirs(RUN, mode=0o700, exist_ok=True)
shutil.copytree("/repo/guest/rootfs/usr/local/share/deck/desktop-overlay/etc/xdg", "/etc/xdg", dirs_exist_ok=True)
with open("/tmp/bin/kwin_wayland_wrapper", "w") as f:
    f.write('#!/bin/sh\nexec /usr/bin/kwin_wayland_wrapper --x11-display :1 --socket wayland-1 --width 1600 --height 1000 --no-lockscreen "$@"\n')
os.chmod("/tmp/bin/kwin_wayland_wrapper", 0o755)
subprocess.Popen(["Xvfb", ":1", "-screen", "0", "1600x1000x24"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
time.sleep(2)
with open("/ext/extension.json") as f:
    m = json.load(f)
ext, themes = m["id"], [t["id"] for t in m["themes"] if t.get("desktop")]
framed = [t["id"] for t in m["themes"] if "~/.config/kdedefaults/kwinrc" in t.get("desktop", {}).get("files", [])]
looks = {t["id"]: t["deck"]["colors"]["background"] for t in m["themes"] if t.get("desktop")}
shutil.copytree("/ext", "/tmp/ext")
engine(False, "install", "/tmp/ext")
NEXT = {"BreezeDark": ("theme-dark", "dark"), "BreezeLight": ("example.paper", "paper")}   # {KDE 의 색: 같은 색으로 바꾸는 테마}
for other, folder in (("theme-dark", "theme-dark"), ("example.paper", "examples/paper")):
    if other != ext:
        shutil.copytree("/repo/extensions/" + folder, "/tmp/" + other)
        engine(False, "install", "/tmp/" + other)

engine(False, "theme-on", ext, themes[0])
start()
engine(True, "theme-wallpaper")
eq("한 번도 뜨지 않은 데스크탑에 입히고 켜도 테마의 파일이 그대로", [], engine(True, "theme-changed")["changed"])
shot("first")
engine(True, "theme-off")
restart()
eq("해제하고 켜면 KDE 가 기본값 층을 채운다", "org.kde.breezedark.desktop", state().get("kdedefaults/package"))
eq("해제하고 켜면 창틀은 고른 적 없는 KDE 의 것", ([], "org.kde.breeze"), (own_frame(), frame()))
write_frame()   # 앞에서 남긴 것이 있으면 아래의 "입히기 전" 이 되어 흠을 가린다
for scheme, spoken in (("BreezeDark", "영어"), ("BreezeLight", "한국어")):   # KDE 가 스스로 쓰는 파일에는 번역된 글이 든다
    choose(scheme)
    with open(CONFIG + "/gtkrc") as f:
        eq("KDE 가 %s로 쓴다" % spoken, spoken == "한국어", "생성함" in f.readline())
    before = state()
    for t in themes:
        name = "%s 에서 테마 %s: " % (scheme, t)
        engine(True, "theme-on", ext, t)
        time.sleep(3)
        worn = state()
        sums = [sum(bytes.fromhex(looks[t][1:])), sum(map(int, worn.get("kdeglobals: Colors:Window/BackgroundNormal", "0,0,0").split(",")))]
        eq(name + "KDE 의 색이 폰 덱의 색처럼 밝거나 어둡다", *(x > 3 * 128 for x in sums))
        if t in framed:
            eq(name + "창틀이 테마의 것", True, "__aurorae__svg__" in frame())
        shot("%s-%s" % (scheme, t))
        restart()
        eq(name + "껐다 켜도 테마의 파일이 그대로", [], engine(True, "theme-changed")["changed"])
        eq(name + "껐다 켜도 모습이 그대로", {}, changes(worn, state()))
        eq(name + "알릴 것 없이 해제된다", [], engine(True, "theme-off")["notes"])
        time.sleep(3)
        eq(name + "해제하면 바로 입히기 전과 같다", {}, changes(before, state()))
        after = NEXT[scheme]
        if after[0] != ext:   # 다시 켜지 않고 이미 그 색인 테마를 입는다: KDE 의 도구가 아무것도 쓰지 않아, 앞 테마가 남긴 것이 이 테마의 것으로 적힌다
            engine(True, "theme-on", *after)
            restart()
            eq(name + "해제하고 바로 입은 %s 는 껐다 켜도 그대로" % after[0], [], engine(True, "theme-changed")["changed"])
            engine(True, "theme-off")
        restart()
        eq(name + "다시 켜도 입히기 전과 같다", {}, changes(before, state()))
        shot("%s-after-%s" % (scheme, t))
for t in framed:
    frames(t)
sys.exit(fail)
