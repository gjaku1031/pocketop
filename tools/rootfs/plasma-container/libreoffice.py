#!/usr/bin/python3
"""컨테이너 안에서 도는 부분 (tools/rootfs/libreoffice-ext-test.sh 가 부른다). Xvfb 위의 KWin 에 앱의 입력기(pocketop-ime)를 붙여 한글을 친다."""
import glob
import hashlib
import json
import os
import re
import shutil
import socket
import subprocess
import sys
import time
import unicodedata
import zipfile

HOME, RUN, DOCS = "/root", "/tmp/xdg", "/root/문서"
FIX = "/out/qt-focus.so"   # 폰에서는 게스트 훅에 들어 있다 (pocketop#147)
ENGINE = "/repo/guest/rootfs/usr/local/lib/pocketop/ext_engine.py"
PROFILE = HOME + "/.config/libreoffice"
OOXML = "application/vnd.openxmlformats-officedocument."
TYPES = (OOXML + "wordprocessingml.document", OOXML + "spreadsheetml.sheet", OOXML + "presentationml.presentation", "application/pdf", "text/plain", "application/zip")
# apt·dpkg·글꼴의 장부와 캐시, 도는 세션이 쓰는 것. 확장의 것이 아니다
NOISE = re.compile(r"/var/lib/(apt|dpkg)/|/usr/local/lib/python|__pycache__|/root/\.cache/|/root/\.local/state/pocketop/engine/"
                   r"|/root/\.config/(session|kwin|kglobalshortcutsrc|kde[0-9a-z.-]*|dconf|QtProject)|kactivitymanagerd|/var/lib/ucf/(hashfile|registry)\.\d"
                   r"|/root/\.local/share/(recently-used|user-places)\.xbel")


def eq(name, want, got):
    print("ok   " + name if want == got else "FAIL %s\n  기대: %r\n  실제: %r" % (name, want, got), flush=True)


def sh(*cmd, **kw):
    return subprocess.run(cmd, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, **kw).stdout


def until(seconds, what):
    end = time.time() + seconds
    while not (got := what()) and time.time() < end:
        time.sleep(0.5)
    return got


def snapshot():
    """(패키지, {경로: 내용의 지문})"""
    files = {}
    for top in ("/etc", "/usr", "/opt", "/var/lib", HOME):
        for d, dirs, names in os.walk(top):
            for n in names + dirs:
                p = os.path.join(d, n)
                if NOISE.search(p + "/"):
                    continue
                if os.path.islink(p):
                    files[p] = "link:" + os.readlink(p)
                elif os.path.isfile(p):
                    with open(p, "rb") as f:
                        files[p] = hashlib.sha256(f.read()).hexdigest()
    return sorted(sh("dpkg-query", "-W", "-f", "${Package} ${db:Status-Abbrev} ${Version}\n").split("\n")), files


def sizes():
    """패키지 → 깔린 크기 (KB)"""
    return {k: int(v or 0) for k, v in (x.split("\t") for x in sh("dpkg-query", "-W", "-f", "${Package}\t${Installed-Size}\n").split("\n") if x)}


def changed(before, after):
    return sorted(p for p in set(before) | set(after) if before.get(p) != after.get(p))


def engine(*args):
    env = dict(os.environ, POCKETOP_APP_VERSION="1.0.0", POCKETOP_UBUNTU="desktop", POCKETOP_DESKTOP_UP="1")
    r = subprocess.run([sys.executable, ENGINE, *args], env=env, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    if r.returncode:
        sys.exit("FAIL 엔진 %s → %d\n%s\n%s" % (" ".join(args), r.returncode, r.stdout[-3000:], r.stderr[-3000:]))
    return json.loads(r.stdout.strip().split("\n")[-1])["result"]


def defaults():
    return {t: sh("xdg-mime", "query", "default", t).strip() for t in TYPES}


def key(*keys):
    for k in keys:
        sh("xdotool", "key", k)
        time.sleep(1)


def hangul(text):
    """앱이 하듯 조합 중인 글자와 완성된 글자를 입력기에 넣는다"""
    with socket.socket(socket.AF_UNIX) as s:
        s.connect(RUN + "/pocketop-ime.sock")
        s.settimeout(10)
        for c in text:
            if "가" <= c <= "힣":
                jamo = unicodedata.normalize("NFD", c)
                for n in range(1, len(jamo) + 1):
                    s.sendall(("P" + unicodedata.normalize("NFC", jamo[:n]) + "\n").encode())
                    time.sleep(0.03)
            s.sendall(("C" + c + "\n").encode())
            s.recv(9)
    time.sleep(0.6)


def shot(name):
    sh("import", "-window", "root", "/out/%s.png" % name)


def cpu():
    """LibreOffice 가 지금까지 쓴 CPU (1/100초)"""
    pid = sh("pgrep", "-x", "soffice.bin").split()
    try:
        with open("/proc/%s/stat" % pid[0]) as f:
            return sum(map(int, f.read().rsplit(")", 1)[1].split()[11:13]))
    except (IndexError, OSError):
        return -1


def opened(path):
    """문서를 읽고(옆에 잠금 파일이 생긴다) 하던 일이 끝날 때까지. 첫 실행은 창이 나온 뒤에도 한참 바쁘고, 그때 친 한글은 버려진다"""
    lock = "%s/.~lock.%s#" % os.path.split(path)
    if not until(120, lambda: os.path.exists(lock)):
        return
    quiet, last = 0, cpu()
    for _ in range(180):
        time.sleep(1)
        now = cpu()
        quiet, last = quiet + 1 if now - last <= 5 else 0, now
        if quiet >= 5:
            return


def text_of(path, to):
    """저장한 파일을 다른 프로필로 다시 열어 글로"""
    shutil.rmtree("/tmp/read", ignore_errors=True)
    sh("soffice", "-env:UserInstallation=file:///tmp/reader", "--headless", "--convert-to", to, "--outdir", "/tmp/read", path)
    out = ""
    for f in glob.glob("/tmp/read/*"):
        with open(f, encoding="utf-8-sig") as h:
            out += h.read()
    return out


def make_docs():
    """빈 프로필을 남기려고 다른 프로필로 만든다"""
    os.makedirs(DOCS, exist_ok=True)
    os.makedirs("/tmp/src", exist_ok=True)
    with open("/tmp/src/보고서.txt", "w") as f:
        f.write("첫 줄\n")
    with open("/tmp/src/매출.csv", "w") as f:
        f.write("부서,금액\n영업,10\n")
    with open("/tmp/src/소개.fodp", "w") as f:
        f.write('<?xml version="1.0" encoding="UTF-8"?><office:document xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"'
                ' xmlns:draw="urn:oasis:names:tc:opendocument:xmlns:drawing:1.0" xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"'
                ' xmlns:svg="urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0" office:version="1.3"'
                ' office:mimetype="application/vnd.oasis.opendocument.presentation"><office:body><office:presentation><draw:page draw:name="p1">'
                '<draw:frame svg:x="2cm" svg:y="2cm" svg:width="20cm" svg:height="5cm"><draw:text-box><text:p>제목</text:p></draw:text-box></draw:frame>'
                '</draw:page></office:presentation></office:body></office:document>')
    for src, to in (("보고서.txt", "docx"), ("매출.csv", "xlsx"), ("소개.fodp", "pptx")):
        args = ["--infilter=CSV:44,34,76,1"] if src.endswith(".csv") else ["--infilter=Text (encoded):UTF8,LF,,,"] if src.endswith(".txt") else []
        sh("soffice", "-env:UserInstallation=file:///tmp/maker", "--headless", *args, "--convert-to", to, "--outdir", DOCS, "/tmp/src/" + src)
    shutil.copy(DOCS + "/매출.xlsx", "/tmp/src/빈표.xlsx")


def first_run(name, file, program, write):
    """프로필이 없는 첫 실행: 파일 관리자가 하듯 파일만 주고 열어, 친 뒤 저장하고 끝낸다"""
    path = DOCS + "/" + file
    shutil.rmtree(PROFILE, ignore_errors=True)
    before = os.stat(path).st_mtime_ns
    env = dict(os.environ, LD_PRELOAD=FIX)
    subprocess.Popen(["kde-open", path], env=env, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    opened(path)
    shot(name + "-1-연-뒤")
    eq(name + ": 파일만 열어도 " + program, True, "--" + program in sh("pgrep", "-af", "soffice.bin"))
    write()
    shot(name + "-2-친-뒤")
    key("ctrl+s")
    eq(name + ": 묻지 않고 저장된다", True, until(30, lambda: os.stat(path).st_mtime_ns != before))
    time.sleep(2)
    shot(name + "-3-저장-뒤")
    key("ctrl+q")
    if until(20, lambda: not sh("pgrep", "-x", "soffice.bin")) is False:
        shot(name + "-4-안-끝남")
        eq(name + ": 끝난다", True, False)
        sh("pkill", "-9", "soffice.bin")
        time.sleep(2)


WORDS = ["가나다", "값진 닭을 읽다", "한글", "분기", "쪽", "뷁"]


def writer():
    key("ctrl+End", "Return")
    for w in WORDS:
        hangul(w)
        key("Return")


def calc():
    sh("xdotool", "mousemove", "890", "420", "click", "1")
    time.sleep(1.5)
    for w in WORDS:   # 안내창이 떴던 실행에서는 Return 뒤부터 한글이 빠졌다
        hangul(w)
        key("Return")


def second_file():
    """문서가 하나 열린 채 다른 것을 열면 포커스가 먼저 연 창을 거쳐 온다 (F-159)"""
    one, two = DOCS + "/첫째.xlsx", DOCS + "/둘째.xlsx"
    for path in (one, two):
        shutil.copy("/tmp/src/빈표.xlsx", path)
    env = dict(os.environ, LD_PRELOAD=FIX)
    for path in (one, two):
        subprocess.Popen(["kde-open", path], env=env, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        opened(path)
    before = os.stat(two).st_mtime_ns
    calc()
    shot("둘째-파일에-친-뒤")
    key("ctrl+s")
    until(30, lambda: os.stat(two).st_mtime_ns != before)
    time.sleep(2)
    sh("pkill", "-9", "soffice.bin")
    time.sleep(2)
    words = [[c for row in text_of(path, "csv").split("\n") for c in row.split(",") if c in WORDS] for path in (two, one)]
    for path in (one, two):
        os.remove(path)
        lock = "%s/.~lock.%s#" % os.path.split(path)
        if os.path.exists(lock):
            os.remove(lock)
    return words


def impress():
    sh("xdotool", "mousemove", "614", "386", "click", "--repeat", "2", "--delay", "120", "1")   # F2 는 여기서 KRunner 를 부른다
    time.sleep(2)
    key("ctrl+End", "Return")
    for w in WORDS:
        hangul(w)
        key("Return")
    key("Escape")


def main():
    with open(RUN + "/pocketop-session-bus", "w") as f:
        f.write(os.environ["DBUS_SESSION_BUS_ADDRESS"] + "\n")
    subprocess.run("export -p > %s/pocketop-session-env" % RUN, shell=True, executable="/bin/bash", check=True)
    sh("kwriteconfig6", "--file", "kwinrc", "--group", "Wayland", "--key", "InputMethod", "/usr/local/share/applications/pocketop-ime.desktop")
    env = {k: v for k, v in os.environ.items() if k not in ("WAYLAND_DISPLAY", "QT_QPA_PLATFORM")}
    with open("/out/kwin.log", "w") as log:
        kwin = subprocess.Popen(["kwin_wayland", "--x11-display", ":1", "--width", "1600", "--height", "900", "--socket", "wayland-5", "--no-lockscreen"],
                                env=dict(env, KWIN_COMPOSE="Q"), stdout=log, stderr=log)
    eq("KWin 과 입력기가 떴다", True, until(40, lambda: os.path.exists(RUN + "/pocketop-ime.sock")) and True)
    sh("kbuildsycoca6")
    engine("recover")
    packages, files = snapshot()
    old = sizes()
    apps = defaults()

    digest = sh("python3", "/repo/tools/ci/ext-manifest-check.py", "--digest", "/repo/extensions/libreoffice").strip()
    shutil.copytree("/repo/extensions/libreoffice", "/tmp/ext")
    start = time.time()
    res = engine("install", "/tmp/ext", "--digest", digest)
    print("(깔기 %d초, 패키지 %d개에 %d MB)" % (time.time() - start, len(set(sizes()) - set(old)), sum(v for k, v in sizes().items() if k not in old) / 1000), flush=True)
    eq("선언하지 않은 파일·패키지 없음", [[], [], []], [res[k] for k in ("undeclaredFiles", "undeclaredPackages", "touched")])
    now = defaults()
    eq("docx·xlsx·pptx 의 기본 앱", ["libreoffice-writer.desktop", "libreoffice-calc.desktop", "libreoffice-impress.desktop"], [now[t] for t in TYPES[:3]])
    eq("다른 파일의 기본 앱은 그대로", [apps[t] for t in TYPES[3:]], [now[t] for t in TYPES[3:]])

    make_docs()
    eq("시험 문서", ["매출.xlsx", "보고서.docx", "소개.pptx"], sorted(unicodedata.normalize("NFC", n) for n in os.listdir(DOCS)))
    eq("다른 프로필만 썼다", False, os.path.exists(PROFILE))
    first_run("Writer", "보고서.docx", "writer", writer)
    eq("Writer: 다시 열면 친 것이 남아 있다", ["첫 줄"] + WORDS, [x for x in text_of(DOCS + "/보고서.docx", "txt:Text (encoded):UTF8").split("\n") if x])
    first_run("Calc", "매출.xlsx", "calc", calc)
    eq("Calc: 다시 열면 친 것이 남아 있다", WORDS, [c for row in text_of(DOCS + "/매출.xlsx", "csv").split("\n") for c in row.split(",") if c in WORDS])
    eq("Calc: 문서가 열린 채 연 둘째 파일에만 친 것이 들어간다", [WORDS, []], second_file())
    first_run("Impress", "소개.pptx", "impress", impress)
    paras = re.findall(r"<text:p[^>]*>(.*?)</text:p>", text_of(DOCS + "/소개.pptx", "fodp"))
    said = [re.sub("<[^>]*>", "", p) for p in paras]
    eq("Impress: 다시 열면 친 것이 남아 있다", WORDS, [p for p in said if p in WORDS])
    with zipfile.ZipFile(DOCS + "/보고서.docx") as z:
        eq("docx 그대로 저장했다 (ODF 가 아니다)", True, "word/document.xml" in z.namelist())
    docs = {p: h for p, h in snapshot()[1].items() if p.startswith(DOCS)}

    res = engine("uninstall", "libreoffice")
    after = snapshot()
    eq("지우면 패키지가 깔기 전과 같다", [], sorted(set(packages) ^ set(after[0])))
    left = changed(files, after[1])
    eq("남은 것은 문서와 LibreOffice 의 설정뿐", [], [p for p in left if not p.startswith((DOCS, PROFILE, HOME + "/.config/pocketop", HOME + "/.local/state/pocketop"))])
    eq("문서는 그대로", docs, {p: h for p, h in after[1].items() if p.startswith(DOCS)})
    eq("기본 앱이 깔기 전과 같다", apps, defaults())
    eq("남긴 파일 없음", [], res["kept"])

    engine("install", "/tmp/ext", "--digest", digest)
    engine("uninstall", "libreoffice", "--purge")
    after = snapshot()
    eq("설정도 같이 지우기: 패키지", [], sorted(set(packages) ^ set(after[0])))
    eq("설정도 같이 지우기: 문서 말고는 남은 것 없음", [], [p for p in changed(files, after[1]) if not p.startswith(DOCS)])
    print("끝까지 돌았음", flush=True)
    kwin.kill()


if "DBUS_SESSION_BUS_ADDRESS" in os.environ:
    main()
    sys.exit()
os.makedirs(HOME + "/.config", exist_ok=True)
os.makedirs(RUN, mode=0o700, exist_ok=True)
# 확장의 패키지가 이미 깔린 것의 판을 올리면 지워도 올라간 채다 (규격 5.1). 견주기 쉽게 먼저 다 올린다
with open("/out/apt.log", "w") as f:
    subprocess.run("apt-get update && DEBIAN_FRONTEND=noninteractive apt-get -y upgrade", shell=True, stdout=f, stderr=f, check=True)
shutil.copy("/repo/guest/assets/linux/pocketop-ime", "/usr/local/bin/pocketop-ime")
os.chmod("/usr/local/bin/pocketop-ime", 0o755)
shutil.copytree("/repo/guest/rootfs/usr/local/share/pocketop/desktop-overlay/etc/xdg", "/etc/xdg", dirs_exist_ok=True)
os.makedirs("/usr/local/share/applications", exist_ok=True)
with open("/usr/local/share/applications/pocketop-ime.desktop", "w") as f:   # pocketop-desktop.sh 가 쓰는 것과 같다
    f.write("[Desktop Entry]\nType=Application\nName=ime\nExec=/usr/local/bin/pocketop-ime\nNoDisplay=true\nX-KDE-Wayland-VirtualKeyboard=true\n")
subprocess.Popen(["Xvfb", ":1", "-screen", "0", "1600x900x24"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
if not until(10, lambda: os.path.exists("/tmp/.X11-unix/X1")):
    sys.exit("FAIL Xvfb 가 뜨지 않음")
os.environ.update(HOME=HOME, XDG_RUNTIME_DIR=RUN, DISPLAY=":1", WAYLAND_DISPLAY="wayland-5", QT_QPA_PLATFORM="wayland", LANG="ko_KR.UTF-8", LANGUAGE="ko",
                  XDG_CURRENT_DESKTOP="KDE", KDE_FULL_SESSION="true", KDE_SESSION_VERSION="6", XDG_MENU_PREFIX="plasma-")
code = subprocess.run(["dbus-run-session", "--", sys.executable, os.path.abspath(__file__)]).returncode
subprocess.run(["chmod", "-R", "a+rwX", "/out"])
sys.exit(code)
