#!/usr/bin/python3
"""컨테이너 안에서 도는 부분 (theme-plasma-test.sh 가 부른다). /repo 저장소, /ext 테마 확장의 묶음."""
import hashlib
import json
import os
import shutil
import subprocess
import sys
import time

HOME, RUN = "/root", "/tmp/xdg"
ENGINE = "/repo/guest/rootfs/usr/local/lib/pocketop/ext_engine.py"
CONFIG = HOME + "/.config"
BREEZE = "BreezeDark"   # 시험을 시작하는 색 구성. 입히면 눈에 띄게 테마와 반대로 둔다 (main)
# 떠 있는 plasmashell 이 제 때에 쓰는 것. 테마의 것이 아니다
NOISE = ("plasmashellrc", "plasma-org.kde.plasma.desktop-appletsrc", "kactivitymanagerd", "kded5rc", "kded6rc", "session/", "pulse/", "KDE/UserFeedback.conf")
fail = 0


def eq(name, want, got):
    global fail
    if want == got:
        print("ok   " + name)
    else:
        print("FAIL %s\n  기대: %r\n  실제: %r" % (name, want, got))
        fail = 1


def until(seconds, what):
    """what() 이 참이 될 때까지. 마지막 값"""
    end = time.time() + seconds
    while not (got := what()) and time.time() < end:
        time.sleep(0.5)
    return got


SHARE = HOME + "/.local/share"


def files():
    """~/.config 의 파일과 KDE 의 색 구성·창틀을 두는 자리의 것 → 내용의 지문. 링크는 가리키는 글"""
    out = {}
    for kind in ("color-schemes", "aurorae"):
        for d, dirs, names in os.walk(os.path.join(SHARE, kind)):
            for p in [os.path.join(d, n) for n in names + [n for n in dirs if os.path.islink(os.path.join(d, n))]]:
                out["~" + p[len(HOME):]] = os.readlink(p) if os.path.islink(p) else hashlib.sha256(open(p, "rb").read()).hexdigest()
    for d, _, names in os.walk(CONFIG):
        for n in names:
            p = os.path.join(d, n)
            rel = os.path.relpath(p, CONFIG)
            if not rel.startswith(NOISE) and not n.endswith(".lock"):
                with open(p, "rb") as f:
                    out["~/.config/" + rel] = hashlib.sha256(f.read()).hexdigest()
    return out


def panel():
    """아래 패널의 빈 자리 색의 밝기 0~255"""
    subprocess.run(["import", "-window", "root", "/tmp/shot.png"], check=True, stderr=subprocess.DEVNULL)
    w = subprocess.run(["convert", "/tmp/shot.png", "-crop", "400x16+300+766", "-colorspace", "Gray", "-resize", "1x1!", "-depth", "8", "gray:-"], check=True, stdout=subprocess.PIPE)
    return w.stdout[0]


def shown():
    """plasmashell 이 패널을 그렸다. 뜨기 전의 화면은 새까맣다"""
    return panel() > 10


def environment(up):
    """앱이 부르는 그대로 (AndroidExtensionPort.engine): 세션 밖이라 화면도 D-Bus 주소도 없다. 주소는 엔진이 /run/pocketop/pocketop-session-bus 에서 읽는다"""
    return dict(HOME=HOME, PATH=os.environ["PATH"], LANG="C.UTF-8", POCKETOP_APP_VERSION="1.0.0", POCKETOP_UBUNTU="desktop", POCKETOP_DESKTOP_UP="1" if up else "0")


def engine(up, *args):
    r = subprocess.run([sys.executable, ENGINE, *args], env=environment(up), stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    if r.returncode:
        sys.exit("FAIL 엔진 %s → %d\n%s\n%s" % (" ".join(args), r.returncode, r.stdout[-2000:], r.stderr[-2000:]))
    return json.loads(r.stdout.strip().split("\n")[-1])["result"]


def spot(picture):
    """그림을 걸었을 때 background 가 보는 자리의 색 "r,g,b": KDE 처럼 화면에 맞춰 채우고 같은 자리를 자른다"""
    w = subprocess.run(["convert", picture, "-resize", "1280x800^", "-gravity", "center", "-extent", "1280x800", "+repage", "-gravity", "NorthWest", "-crop", "200x200+540+200", "-resize", "1x1!", "-depth", "8", "rgb:-"], check=True, stdout=subprocess.PIPE)
    return "%d,%d,%d" % tuple(w.stdout[:3])


def worn_color(theme):
    """테마의 배경화면이 걸렸을 때 그 자리의 색. 배경화면이 없으면 빈 글"""
    wallpaper = theme["desktop"].get("wallpaper", "")
    return "%d,%d,%d" % tuple(bytes.fromhex(wallpaper[1:])) if wallpaper.startswith("#") else wallpaper and spot("/ext/" + wallpaper)


def light(theme):
    """밝은 테마인가: 배경화면의 색으로 안다. 없으면 밝은 것으로 친다"""
    color = worn_color(theme)
    return not color or sum(map(int, color.split(","))) > 3 * 128


def start_from(theme):
    """KDE 의 색을 그 테마와 반대로 골라 둔다: 입히면 눈에 띈다"""
    global BREEZE
    BREEZE = "BreezeDark" if light(theme) else "BreezeLight"
    subprocess.run(["plasma-apply-colorscheme", BREEZE], env=dict(os.environ, QT_QPA_PLATFORM="offscreen"), check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def panel_is(bright):
    return until(20, lambda: panel() > 180 if bright else panel() < 90)


def wear(up, ext, theme, fresh=False):
    when = "%s, 테마 %s: " % ("막 깐 홈" if fresh else "데스크탑이 떠 있을 때" if up else "데스크탑이 꺼져 있을 때", theme["id"])
    before = files()
    engine(up, "theme-on", ext, theme["id"])
    now = files()
    changed = sorted(p for p in set(before) | set(now) if before.get(p) != now.get(p))
    eq(when + "바뀐 파일은 모두 files 에 적혀 있다", [], [p for p in changed if p not in theme["desktop"]["files"]])
    if not fresh or not light(theme):   # 막 깐 KDE 는 처음부터 밝은 색이라 밝은 테마에는 할 일이 없을 수 있다
        eq(when + "바뀐 것이 있다", True, bool(changed))
    if up:
        eq(when + "패널이 바로 테마의 밝기가 된다", True, panel_is(light(theme)))
        time.sleep(5)   # KDE 가 뒤늦게 쓰는 것이 있으면 사람이 고친 것으로 보인다
    eq(when + "입힌 뒤에 바뀐 것이 없다", [], engine(up, "theme-changed")["changed"])
    eq(when + "알릴 것 없이 해제된다", [], engine(up, "theme-off")["notes"])
    if up:
        eq(when + "패널이 바로 전의 밝기로 돌아온다", True, panel_is(not light(theme)))
        time.sleep(5)
    eq(when + "해제하면 파일이 전과 같다", before, files())


def titles(ext, themes):
    """창 제목줄: KWin 이 그리고, 색을 제가 쥐고 있다 (F-163). KWin 을 다른 Xvfb 안에 띄운다. 처음의 색이 파일에 있을 때와 없을 때(색을 고른 적 없는 KDE)를 본다"""
    subprocess.Popen(["Xvfb", ":2", "-screen", "0", "1280x800x24"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    until(10, lambda: os.path.exists("/tmp/.X11-unix/X2"))
    env = {k: v for k, v in os.environ.items() if k != "QT_QPA_PLATFORM"}
    kwin = subprocess.Popen(["kwin_wayland", "--x11-display", ":2", "--width", "1280", "--height", "800", "--socket", "wayland-5", "--no-lockscreen"],
                            env=dict(env, DISPLAY=":2", KWIN_COMPOSE="Q"), stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    until(20, lambda: os.path.exists(RUN + "/wayland-5"))
    window = subprocess.Popen(["konsole"], env=dict(env, WAYLAND_DISPLAY="wayland-5", QT_QPA_PLATFORM="wayland"), stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def title():
        """제목줄의 밝기 0~255. 창이 없으면 -1. 창은 까만 바탕의 가운데에 뜬다: 가운데 조금 왼쪽의 세로줄에서 처음으로 까맣지 않은 곳의 10픽셀 아래 (글과 단추를 비킨다)"""
        subprocess.run(["import", "-display", ":2", "-window", "root", "/tmp/title.png"], check=True, stderr=subprocess.DEVNULL)
        rows = subprocess.run(["convert", "/tmp/title.png", "-crop", "1x800+400+0", "-colorspace", "Gray", "-depth", "8", "gray:-"], check=True, stdout=subprocess.PIPE).stdout
        top = next((y for y, v in enumerate(rows) if v > 10), None)
        return -1 if top is None or top + 10 >= len(rows) else rows[top + 10]

    def title_is(bright):
        """그 밝기가 되어 그대로 있다"""
        ok = lambda: title() > 180 if bright else 10 < title() < 90
        return bool(until(20, ok)) and (time.sleep(2) or ok())

    def frame():
        """KWin 이 쓰는 창틀"""
        r = subprocess.run(["qdbus6", "org.kde.KWin", "/KWin", "org.kde.KWin.supportInformation"], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)
        return " ".join(x.split(": ", 1)[1] for x in r.stdout.split("\n") if x.startswith(("Plugin: ", "Theme: ")))

    eq("제목줄: 창이 떴다", True, until(30, lambda: title() > 10))
    plain = frame()
    for t in themes:
        for what in ["색을 고른 KDE"] + ([] if light(t) else ["색을 고른 적 없는 KDE"]):   # 고르지 않으면 밝다
            # 다른 것을 거친다: 막 깐 KDE 에 밝은 색을 고르면 이미 그 색이라며 파일에 적지 않는다
            subprocess.run(["plasma-apply-colorscheme", "BreezeClassic"], env=dict(os.environ, QT_QPA_PLATFORM="offscreen"), check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            start_from(t)
            if what != "색을 고른 KDE":
                os.unlink(CONFIG + "/kdeglobals")
            name = "제목줄, %s, 테마 %s: " % (what, t["id"])
            eq(name + "처음", True, title_is(not light(t)))
            engine(True, "theme-on", ext, t["id"])
            eq(name + "입히면 바로 테마의 밝기", True, title_is(light(t)))
            eq(name + "알릴 것 없이 해제된다", [], engine(True, "theme-off")["notes"])
            eq(name + "해제하면 바로 돌아온다", True, title_is(not light(t)))
            eq(name + "창틀도 처음 것", plain, until(10, lambda: frame() == plain) and plain or frame())
    for p in (window, kwin):
        p.terminate()
        p.wait()


def js(script):
    r = subprocess.run(["qdbus6", "org.kde.plasmashell", "/PlasmaShell", "org.kde.PlasmaShell.evaluateScript", script], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)
    return r.stdout.strip()


def background(want=""):
    """바탕화면 한가운데의 색 "r,g,b". want 와 거의 같으면 want 그대로: 그림이 서서히 바뀐 뒤에 한 채널이 1 어긋난 채 남을 때가 있다"""
    subprocess.run(["import", "-window", "root", "/tmp/shot.png"], check=True, stderr=subprocess.DEVNULL)
    w = subprocess.run(["convert", "/tmp/shot.png", "-crop", "200x200+540+200", "-resize", "1x1!", "-depth", "8", "rgb:-"], check=True, stdout=subprocess.PIPE)
    got = tuple(w.stdout[:3])
    if want and all(abs(a - int(b)) <= 2 for a, b in zip(got, want.split(","))):
        return want
    return "%d,%d,%d" % got


def becomes(color):
    """바탕이 그 색이 될 때까지. 마지막 색"""
    until(20, lambda: background(color) == color)
    return background(color)


def plasmashell(up):
    """앱의 지킴이처럼 띄우거나, 세션이 끝날 때처럼 끝낸다"""
    if up:
        subprocess.Popen(["plasmashell", "--no-respawn"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        until(60, lambda: js("print(desktops().length > 0)") == "true" and shown())
        time.sleep(3)
    else:
        subprocess.run(["pkill", "-x", "plasmashell"])
        until(20, lambda: subprocess.run(["pgrep", "-x", "plasmashell"], stdout=subprocess.DEVNULL).returncode)


PICK = 'desktops().forEach(function (d) { d.wallpaperPlugin = "%s"; d.currentConfigGroup = ["Wallpaper", "%s", "General"]; d.writeConfig("%s", "%s"); });'
IMAGE, COLOR = "org.kde.image", "org.kde.color"


def wallpapers():
    """배경화면 (규격 3.7): 그림과 색, 사람이 쓰던 것마다, 떠 있을 때와 꺼져 있을 때. 데스크탑은 떠 있는 채로 불린다"""
    for name, color in (("sea", "rgb(10,60,120)"), ("cat", "rgb(200,120,40)")):
        subprocess.run(["convert", "-size", "1280x800", "xc:" + color, "/tmp/%s.png" % name], check=True)
    os.makedirs("/tmp/walls/theme")
    shutil.copy("/tmp/sea.png", "/tmp/walls/theme/sea.png")
    m = dict(apiVersion=1, id="example.walls", name=dict(en="Walls"), summary=dict(en="Walls"), author=dict(name="Example Author"), version="1.0.0", license="CC0-1.0",
             minAppVersion="0.1.0", platforms=["arm64-v8a"], needs=dict(ubuntu="none"), permissions={},
             themes=[dict(id="sea", name=dict(en="Sea"), desktop=dict(wallpaper="theme/sea.png")), dict(id="night", name=dict(en="Night"), desktop=dict(wallpaper="#282c34"))])
    with open("/tmp/walls/extension.json", "w") as f:
        json.dump(m, f)
    engine(True, "install", "/tmp/walls")
    sea, night, plain = "10,60,120", "40,44,52", background()
    on, off = lambda t, *more: engine(True, "theme-on", "example.walls", t, *more), lambda: engine(True, "theme-off")

    for what, plugin, key, value, color in (("기본 그림", IMAGE, "Image", "", plain), ("고른 그림", IMAGE, "Image", "file:///tmp/cat.png", "200,120,40"), ("고른 단색", COLOR, "Color", "90,20,90", "90,20,90")):
        if value:
            js(PICK % (plugin, plugin, key, value))
        eq("바탕이 %s" % what, color, becomes(color))
        eq("%s: 테마의 그림을 건다" % what, ([], sea), (on("sea")["notes"], becomes(sea)))
        eq("%s: 다른 테마로 바꾸면 그 색" % what, ([], night), (on("night")["notes"], becomes(night)))
        eq("%s: 해제하면 바로 돌아온다" % what, ([], color), (off()["notes"], becomes(color)))
        on("sea")
        plasmashell(False)
        eq("%s: 꺼진 채 해제한다" % what, [], engine(False, "theme-off")["notes"])
        plasmashell(True)
        eq("%s: 켜면 돌아와 있다" % what, color, becomes(color))

    on("sea")
    js(PICK % (IMAGE, IMAGE, "Image", "file:///tmp/cat.png"))
    js('panels()[0].addWidget("org.kde.plasma.analogclock")')
    eq("테마 위에 고른 그림은 해제해도 그대로", ([], "200,120,40"), (off()["notes"], becomes("200,120,40")))
    on("sea", "--again")
    eq("확장을 올리고 다시 입혀도 그대로", "200,120,40", becomes("200,120,40"))
    off()
    eq("입은 동안 막대에 더한 위젯이 남아 있다", "true", js('print(panels()[0].widgets("org.kde.plasma.analogclock").length === 1)'))
    on("sea")
    engine(True, "uninstall", "example.walls", "--purge")
    eq("입은 채 확장을 지워도 돌아온다", "200,120,40", becomes("200,120,40"))
    app_wallpaper(on, off, sea, night)
    js(PICK % (IMAGE, IMAGE, "Image", ""))


def app_wallpaper(on, off, sea, night):
    """앱 설정의 배경 사진 (ADR-0060). 확장의 그림 설정(규격 3.8 의 desktop)과 같은 길이다. 고른 것을 설정 폴더에 옮기는 것은 앱이 한다"""
    engine(True, "install", "/tmp/walls")
    folder, cat = CONFIG + "/pocketop/ext/_app/images/picture/", "200,120,40"
    os.makedirs(folder)
    colors = {}
    for n, color in (("fog", "rgb(90,110,100)"), ("peaks", "rgb(150,60,90)")):
        subprocess.run(["convert", "-size", "1280x800", "xc:" + color, folder + "photo-%s.jpg" % n], check=True)
        colors[n] = spot(folder + "photo-%s.jpg" % n)
    pick = lambda n, *more, up=True: engine(up, "wallpaper", "_app", folder + "photo-%s.jpg" % n, *more)["notes"]

    eq("고른 사진을 건다", ([], colors["fog"]), (pick("fog", "--latest"), becomes(colors["fog"])))
    eq("걸린 자리에서 다른 사진으로 바꾼다", ([], colors["peaks"]), (pick("peaks"), becomes(colors["peaks"])))
    eq("그 위에 색 테마를 입힌다", night, (on("night"), becomes(night))[1])
    pick("fog")
    time.sleep(3)
    eq("테마 밑에서 바꾸면 보이는 것은 그대로", night, background(night))
    eq("테마를 해제하면 바꾼 사진", colors["fog"], (off(), becomes(colors["fog"]))[1])
    on("sea")
    engine(True, "wallpaper", "_app")
    eq("밑에 깔린 사진을 거두면 테마는 그대로", sea, becomes(sea))
    eq("테마까지 해제하면 처음", cat, (off(), becomes(cat))[1])
    pick("fog", "--latest")
    plasmashell(False)
    eq("꺼진 채 바꾼다", [], pick("peaks", "--latest", up=False))
    plasmashell(True)
    eq("켜면 바꾼 사진", colors["peaks"], becomes(colors["peaks"]))
    subprocess.run(["import", "-window", "root", "/out/wallpaper.png"], stderr=subprocess.DEVNULL)
    engine(True, "wallpaper", "_app")
    eq("거두면 바로 처음", cat, becomes(cat))
    engine(True, "uninstall", "example.walls", "--purge")


def look(color):
    """(막대들의 자리, 바탕의 색, KDE 의 색 구성, 막대의 테마)"""
    conf = lambda file, group, key: subprocess.run(["kreadconfig6", "--file", file, "--group", group, "--key", key], check=True, stdout=subprocess.PIPE, text=True).stdout.strip()
    # KDE 는 기본값과 같으면 적지 않는다
    return (js('print(panels().map(function (p) { return p.location; }).sort().join(" "))'), background(color), conf("kdeglobals", "General", "ColorScheme") or "BreezeLight", conf("plasmarc", "Theme", "name") or "default")


def looks(name, want):
    until(30, lambda: look(want[1]) == want)
    eq(name, want, look(want[1]))


def starter(on, source="/repo/extensions/", update=False):
    """스타터를 깔거나 지운다. source 가 /old/ 면 그때의 맥 스타일 스타터와 상단바 칩이다.
    update 면 지금의 스타터로 갈아탄다: 엔진이 옛 둘을 이어받는다 (앱이 주는 --adopt, #216)"""
    screen = {k: os.environ[k] for k in ("DISPLAY", "QT_QPA_PLATFORM", "XDG_RUNTIME_DIR", "DBUS_SESSION_BUS_ADDRESS")}   # 앱은 startup 을 데스크탑의 환경으로 띄운다
    listed = lambda: [e["id"] for e in engine(True, "list")["extensions"]]
    if on and source != "/repo/extensions/":
        for e in ("topbar-chips", "starter-mac"):
            shutil.rmtree("/tmp/" + e, ignore_errors=True)
            shutil.copytree(source + e, "/tmp/" + e)
        engine(True, "install", "/tmp/topbar-chips", "--auto", "/tmp/starter-mac")
        subprocess.run([sys.executable, ENGINE, "run", "starter-mac", "startup", "layout"], env=dict(environment(True), **screen), check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    elif on:
        shutil.rmtree("/tmp/starter", ignore_errors=True)
        shutil.copytree(source + "starter", "/tmp/starter")
        adopt = [a for e in ("starter-mac", "topbar-chips") if update and e in listed() for a in ("--adopt", e)]
        engine(True, "install", "/tmp/starter", *adopt)
        if subprocess.run(["pgrep", "-x", "plasmashell"], stdout=subprocess.DEVNULL).returncode:
            plasmashell(True)   # 막대에 칩이 있으면 reload 가 새 칩 위젯을 읽게 plasmashell 을 끝낸다. 띄우는 것은 앱의 지킴이다
        subprocess.run([sys.executable, ENGINE, "run", "starter", "startup", "layout"], env=dict(environment(True), **screen), check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    else:
        engine(True, "uninstall", "starter" if "starter" in listed() else "starter-mac", "--purge", "--with-dependents")   # 끝에 plasmashell 을 죽인다. 띄우는 것은 앱의 지킴이다
        plasmashell(True)


def light_desktop():
    """밝은 KDE 에 고른 그림을 건다. 데스크탑은 떠 있는 채로 불린다 → (처음 모습, 스타터를 놓은 모습, 그 위에 어두운 테마, 색의 파일을 보는 함수)"""
    for scheme in ("BreezeClassic", "BreezeLight"):   # 다른 것을 거친다: 막 깐 KDE 에 밝은 색을 고르면 이미 그 색이라며 파일에 적지 않는다
        subprocess.run(["plasma-apply-colorscheme", scheme], env=dict(os.environ, QT_QPA_PLATFORM="offscreen"), check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    subprocess.run(["convert", "-size", "1280x800", "xc:rgb(90,160,30)", "/tmp/mine.png"], check=True)
    js(PICK % (IMAGE, IMAGE, "Image", "file:///tmp/mine.png"))
    mine, night = "90,160,30", "40,44,52"
    plain = ("bottom", mine, "BreezeLight", look("")[3])
    looks("처음", plain)
    theme = ("kdeglobals", "gtkrc", "gtkrc-2.0", "Trolltech.conf", "kwinrc", "kdedefaults/")
    colors = lambda: {p: h for p, h in files().items() if p.startswith(tuple("~/.config/" + t for t in theme) + ("~/.local/",))}
    return plain, ("left top", mine, "BreezeLight", "pocketop"), ("left top", night, "BreezeDark", "pocketop"), colors


def in_starter():
    """스타터에 든 어두운 테마: 깐다고 입혀지지 않고, 입은 채 스타터를 지우면 막대와 색이 함께 돌아온다"""
    plain, placed, worn, colors = light_desktop()
    before = colors()
    starter(True)
    looks("스타터를 깔아도 색은 그대로 (저절로 입히지 않는다)", placed)
    engine(True, "theme-on", "starter", "dark")
    looks("스타터의 테마를 입힌다", worn)
    starter(False)
    looks("입은 채 스타터를 지우면 막대와 색이 처음으로", plain)
    eq("입은 채 스타터를 지우면 색의 파일도 처음 것", before, colors())


def moved():
    """따로 있던 테마 확장(theme-dark 1.0.2, theme-pebble 1.0.0)을 깔고 입은 사람이 넘어오는 길 (#175). /old 는 그때의 확장들이다"""
    dark = lambda: (shutil.rmtree("/tmp/old-dark", ignore_errors=True), shutil.copytree("/old/theme-dark", "/tmp/old-dark"), engine(True, "install", "/tmp/old-dark"))
    plain, placed, worn, colors = light_desktop()
    before = colors()
    version = lambda: [e["version"] for e in engine(True, "list")["extensions"] if e["id"] in ("starter", "starter-mac")]
    for what in ("벗지 않고 옛 테마를 지운다", "새 테마로 바꿔 입고 옛 테마를 지운다"):
        starter(True, "/old/")
        old = version()
        dark()
        engine(True, "theme-on", "theme-dark", "dark")
        looks("%s: 옛 스타터 %s 위에 theme-dark 를 입었다" % (what, old), worn)
        starter(True, update=True)
        eq("%s: 스타터로 갈아탔다 (옛 둘은 기록에서 빠진다)" % what, (True, ["starter"]), (version() != old, sorted(e["id"] for e in engine(True, "list")["extensions"] if e["id"] in ("starter", "starter-mac", "topbar-chips"))))
        looks("%s: 스타터를 올려도 입은 것은 그대로" % what, worn)
        eq("%s: 올린 것이 테마의 파일을 고치지 않는다" % what, [], engine(True, "theme-changed")["changed"])
        if what.startswith("새"):
            eq("%s: 알릴 것 없이 바꿔 입는다" % what, [], engine(True, "theme-on", "starter", "dark")["notes"])
            looks("%s: 바꿔 입어도 같은 모습" % what, worn)
        engine(True, "uninstall", "theme-dark", "--purge")
        if what.startswith("새"):
            looks("%s: 옛 확장을 지워도 새 테마는 그대로" % what, worn)
        else:
            looks("%s: 색과 바탕이 입히기 전으로" % what, placed)
            eq("%s: 색의 파일도 입히기 전 것" % what, before, colors())
        starter(False)
        looks("%s: 스타터까지 지우면 처음" % what, plain)
        eq("%s: 스타터까지 지우면 색의 파일도 처음 것" % what, before, colors())
    shutil.copytree("/old/theme-pebble", "/tmp/old-pebble")
    for t in ("light", "dark"):
        for how in ("해제하고 지운다", "입은 채 지운다"):
            engine(True, "install", "/tmp/old-pebble")
            engine(True, "theme-on", "theme-pebble", t)
            until(20, lambda: look("")[2] != plain[2])
            eq("theme-pebble %s, %s: 입었다" % (t, how), "PocketopPebble" + t.capitalize(), look("")[2])
            if how.startswith("해제"):
                eq("theme-pebble %s, %s: 알릴 것 없이 해제된다" % (t, how), [], engine(True, "theme-off")["notes"])
                looks("theme-pebble %s, %s: 해제하면 처음" % (t, how), plain)
            engine(True, "uninstall", "theme-pebble", "--purge")
            looks("theme-pebble %s, %s: 지우면 처음" % (t, how), plain)
            eq("theme-pebble %s, %s: 파일도 처음 것" % (t, how), before, colors())


def beside_starter(ext, theme):
    """맥 스타일 스타터와 함께. 스타터는 막대의 배치와 모양을, 테마는 색과 배경화면을 바꾸는데 배치와 배경화면은 한 파일에 있다.
    어느 것을 먼저 하고 어느 것을 먼저 그만두어도 남은 것은 그대로여야 한다. 데스크탑은 떠 있는 채로 불린다"""
    check = lambda name, want: looks("스타터와 함께: " + name, want)
    scheme, style = lambda: look("")[2], lambda: look("")[3]
    subprocess.run(["convert", "-size", "1280x800", "xc:rgb(90,160,30)", "/tmp/mine.png"], check=True)
    js(PICK % (IMAGE, IMAGE, "Image", "file:///tmp/mine.png"))
    engine(True, "theme-on", ext, theme["id"])
    mine, worn, ours = "90,160,30", worn_color(theme), scheme()
    engine(True, "theme-off")
    eq("스타터와 함께: 테마의 색 구성은 처음 것과 다르다", True, ours != BREEZE)
    plain = ("bottom", mine, BREEZE, style())
    check("처음", plain)
    starter(True)
    check("스타터만", ("left top", mine, BREEZE, "pocketop"))
    engine(True, "theme-on", ext, theme["id"])
    check("스타터 위에 테마", ("left top", worn, ours, "pocketop"))
    subprocess.run(["import", "-window", "root", "/out/both-%s.png" % theme["id"]], stderr=subprocess.DEVNULL)
    starter(False)
    check("스타터만 지워도 테마는 그대로", ("bottom", worn, ours, plain[3]))
    eq("스타터와 함께: 알릴 것 없이 해제된다", [], engine(True, "theme-off")["notes"])
    check("다 그만두면 처음", plain)
    engine(True, "theme-on", ext, theme["id"])
    starter(True)
    check("테마 위에 스타터", ("left top", worn, ours, "pocketop"))
    engine(True, "theme-off")
    check("테마만 해제해도 스타터는 그대로", ("left top", mine, BREEZE, "pocketop"))
    starter(False)
    check("스타터까지 지우면 처음", plain)
    # 스타터를 깐 뒤에 고른 배경화면은 남는다 (#145). 스타터만 있을 때와, 고른 뒤에 테마를 입었을 때
    later, kept = "160,40,120", ("bottom", "160,40,120", BREEZE, style())
    subprocess.run(["convert", "-size", "1280x800", "xc:rgb(%s)" % later, "/tmp/later.png"], check=True)
    for dressed in (False, True):
        starter(True)
        js(PICK % (IMAGE, IMAGE, "Image", "file:///tmp/later.png"))
        eq("스타터와 함께: 그 위에 배경화면을 고른다", later, becomes(later))
        if dressed:
            engine(True, "theme-on", ext, theme["id"])
        starter(False)
        if dressed:
            check("고른 뒤 테마를 입고 스타터를 지우면 테마", ("bottom", worn, ours, style()))
            engine(True, "theme-off")
        check("깐 뒤에 고른 배경화면은 스타터를 지워도 남는다" + (" (테마까지 해제)" if dressed else ""), kept)
        js(PICK % (IMAGE, IMAGE, "Image", "file:///tmp/mine.png"))
        becomes(mine)
    js(PICK % (IMAGE, IMAGE, "Image", ""))


def main():
    os.makedirs("/run/pocketop", exist_ok=True)
    with open("/run/pocketop/pocketop-session-bus", "w") as f:   # pocketop-desktop 이 하는 일
        f.write(os.environ["DBUS_SESSION_BUS_ADDRESS"] + "\n")
    if os.path.isdir("/old"):
        plasmashell(True)
        moved()
        sys.exit(fail)
    with open("/ext/extension.json") as f:
        m = json.load(f)
    themes = [t for t in m["themes"] if t.get("desktop")]
    mine = m["id"] == "starter"   # 스타터에 든 테마: 스타터와 따로 깔고 지울 수 없다
    digest = subprocess.run([sys.executable, "/repo/tools/ci/ext-manifest-check.py", "--digest", "/ext"], check=True, stdout=subprocess.PIPE, text=True).stdout.strip()
    shutil.copytree("/ext", "/tmp/ext")
    engine(False, "install", "/tmp/ext", "--digest", digest)
    for t in themes:
        wear(False, m["id"], t, fresh=True)   # kdeglobals 도 없다
    for t in themes:
        start_from(t)
        wear(False, m["id"], t)
    start_from(themes[0])
    before = files()
    engine(False, "theme-on", m["id"], themes[0]["id"])
    plasmashell(True)
    eq("꺼진 채 입히고 켠 데스크탑은 테마의 밝기로 뜬다", True, until(60, shown) and panel_is(light(themes[0])))
    engine(True, "theme-wallpaper")   # 앱이 데스크탑이 뜰 때 부른다. 처음 뜬 데스크탑이라 그 전에는 바탕화면이 없었다
    color = worn_color(themes[0])
    if color:
        eq("처음 뜬 데스크탑에 배경화면이 걸린다", color, becomes(color))
    time.sleep(5)
    eq("켜지면서 테마의 파일을 고치지 않는다", [], engine(True, "theme-changed")["changed"])
    eq("켜진 채 해제된다", [], engine(True, "theme-off")["notes"])
    eq("패널이 바로 전의 밝기로 돌아온다", True, panel_is(not light(themes[0])))
    eq("배경화면이 바로 돌아온다", True, until(20, lambda: background() != color))   # 기본 그림은 색 구성이 밝은지 어두운지에 따라 다르다
    now = files()
    eq("입힐 때 꺼져 있었어도 파일이 전과 같다", before, {p: now.get(p) for p in before})
    for t in themes:
        start_from(t)
        panel_is(not light(t))
        wear(True, m["id"], t)
        if color and not mine:
            beside_starter(m["id"], t)
    titles(m["id"], themes)
    engine(True, "uninstall", m["id"], "--purge")
    if mine:   # 배경화면은 예제의 테마로 본다
        plasmashell(True)
        in_starter()
    else:
        wallpapers()
    sys.exit(fail)


if "DBUS_SESSION_BUS_ADDRESS" in os.environ:
    main()
os.makedirs(CONFIG, exist_ok=True)
os.makedirs(RUN, mode=0o700, exist_ok=True)
subprocess.Popen(["Xvfb", ":1", "-screen", "0", "1280x800x24"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
if not until(10, lambda: os.path.exists("/tmp/.X11-unix/X1")):
    sys.exit("FAIL Xvfb 가 뜨지 않음")
os.environ.update(HOME=HOME, XDG_RUNTIME_DIR=RUN, DISPLAY=":1", QT_QPA_PLATFORM="xcb", LANG="C.UTF-8", XDG_CURRENT_DESKTOP="KDE",
                  XDG_CONFIG_DIRS=CONFIG + "/kdedefaults:/etc/xdg",   # startplasma 가 하는 일: KDE 의 기본값을 두는 층이 앞에 온다
                  KDE_FULL_SESSION="true", KDE_SESSION_VERSION="6")
sys.exit(subprocess.run(["dbus-run-session", "--", sys.executable, os.path.abspath(__file__)], stderr=open("/out/stderr.log", "w")).returncode)
