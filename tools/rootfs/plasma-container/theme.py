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
ENGINE = "/repo/guest/rootfs/usr/local/lib/deck/ext_engine.py"
CONFIG = HOME + "/.config"
# 떠 있는 plasmashell 이 제 때에 쓰는 것. 테마의 것이 아니다
NOISE = ("plasmashellrc", "plasma-org.kde.plasma.desktop-appletsrc", "kactivitymanagerd", "kded5rc", "kded6rc", "session/", "pulse/")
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


def files():
    """~/.config 의 파일 → 내용의 지문"""
    out = {}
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


def engine(up, *args):
    keep = ("DISPLAY", "DBUS_SESSION_BUS_ADDRESS", "XDG_RUNTIME_DIR", "XDG_CURRENT_DESKTOP") if up else ()
    env = dict({k: os.environ[k] for k in keep}, HOME=HOME, PATH=os.environ["PATH"], LANG="C.UTF-8", POCKETOP_APP_VERSION="1.0.0", POCKETOP_UBUNTU="desktop", POCKETOP_DESKTOP_UP="1" if up else "0")
    r = subprocess.run([sys.executable, ENGINE, *args], env=env, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    if r.returncode:
        sys.exit("FAIL 엔진 %s → %d\n%s\n%s" % (" ".join(args), r.returncode, r.stdout[-2000:], r.stderr[-2000:]))
    return json.loads(r.stdout.strip().split("\n")[-1])["result"]


def wear(up, ext, theme, fresh=False):
    when = "%s, 테마 %s: " % ("막 깐 홈" if fresh else "데스크탑이 떠 있을 때" if up else "데스크탑이 꺼져 있을 때", theme["id"])
    before = files()
    engine(up, "theme-on", ext, theme["id"])
    now = files()
    changed = sorted(p for p in set(before) | set(now) if before.get(p) != now.get(p))
    eq(when + "바뀐 파일은 모두 files 에 적혀 있다", [], [p for p in changed if p not in theme["desktop"]["files"]])
    if not fresh:   # 막 깐 KDE 는 처음부터 밝은 색이라 밝은 테마에는 할 일이 없을 수 있다
        eq(when + "바뀐 것이 있다", True, bool(changed))
    if up:
        eq(when + "패널이 바로 밝아진다", True, until(20, lambda: panel() > 180))
        time.sleep(5)   # KDE 가 뒤늦게 쓰는 것이 있으면 사람이 고친 것으로 보인다
    eq(when + "입힌 뒤에 바뀐 것이 없다", [], engine(up, "theme-changed")["changed"])
    eq(when + "알릴 것 없이 해제된다", [], engine(up, "theme-off")["notes"])
    if up:
        eq(when + "패널이 바로 어두워진다", True, until(20, lambda: panel() < 90))
        time.sleep(5)
    eq(when + "해제하면 파일이 전과 같다", before, files())


def main():
    with open("/ext/extension.json") as f:
        m = json.load(f)
    themes = [t for t in m["themes"] if t.get("desktop")]
    digest = subprocess.run([sys.executable, "/repo/tools/ci/ext-manifest-check.py", "--digest", "/ext"], check=True, stdout=subprocess.PIPE, text=True).stdout.strip()
    shutil.copytree("/ext", "/tmp/ext")
    engine(False, "install", "/tmp/ext", "--digest", digest)
    for t in themes:
        wear(False, m["id"], t, fresh=True)   # kdeglobals 도 없다
    subprocess.run(["plasma-apply-colorscheme", "BreezeDark"], env=dict(os.environ, QT_QPA_PLATFORM="offscreen"), check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    for t in themes:
        wear(False, m["id"], t)
    before = files()
    engine(False, "theme-on", m["id"], themes[0]["id"])
    subprocess.Popen(["plasmashell"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    eq("꺼진 채 입히고 켠 데스크탑은 밝은 색으로 뜬다", True, until(60, lambda: shown() and panel() > 180))
    time.sleep(5)
    eq("켜지면서 테마의 파일을 고치지 않는다", [], engine(True, "theme-changed")["changed"])
    eq("켜진 채 해제된다", [], engine(True, "theme-off")["notes"])
    eq("패널이 바로 어두워진다", True, until(20, lambda: panel() < 90))
    now = files()
    eq("입힐 때 꺼져 있었어도 파일이 전과 같다", before, {p: now.get(p) for p in before})
    for t in themes:
        wear(True, m["id"], t)
    engine(True, "uninstall", m["id"], "--purge")
    sys.exit(fail)


if "DBUS_SESSION_BUS_ADDRESS" in os.environ:
    main()
os.makedirs(CONFIG, exist_ok=True)
os.makedirs(RUN, mode=0o700, exist_ok=True)
subprocess.Popen(["Xvfb", ":1", "-screen", "0", "1280x800x24"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
if not until(10, lambda: os.path.exists("/tmp/.X11-unix/X1")):
    sys.exit("FAIL Xvfb 가 뜨지 않음")
os.environ.update(HOME=HOME, XDG_RUNTIME_DIR=RUN, DISPLAY=":1", QT_QPA_PLATFORM="xcb", LANG="C.UTF-8", XDG_CURRENT_DESKTOP="KDE", KDE_FULL_SESSION="true", KDE_SESSION_VERSION="6")
sys.exit(subprocess.run(["dbus-run-session", "--", sys.executable, os.path.abspath(__file__)], stderr=subprocess.DEVNULL).returncode)
