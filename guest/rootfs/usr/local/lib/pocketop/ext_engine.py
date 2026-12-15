#!/usr/bin/python3
"""Pocketop: 확장 엔진의 게스트 쪽 (#33, docs/extension-spec.md 5장, ADR-0036). 앱이 부른다.

받기·검사·확인(규격 5.1 의 1~3)과 타일·서비스 붙이기(10)는 앱의 일이다. 여기는 우분투 안에서 하는 일이다:
깔기 전 상태 적어 두기, 설치 폴더, apt, 스크립트, 기록, 지우기, 실패하거나 끊긴 뒤의 되돌리기.

  ext_engine.py check <묶음 폴더> [--again] [--adopt <id>]…  규격 5.1 의 2 가운데 게스트에서만 아는 것 (깔린 것·있는 파일과 겹치는지). 앱이 사람에게 묻기 전에 부른다
  ext_engine.py install <묶음 폴더> [--digest <묶음 해시>] [--origin <출처>] [--assets <폴더>] [--auto] [--again] [--adopt <id>]… [<묶음 폴더> …]
                                             규격 5.1 의 5~9 와 명령 내놓기. 같은 id 의 낮은 판이 깔려 있으면 업데이트다 (5.2). 여럿이면 적은 차례로 (의존이 먼저),
                                             통째로 되거나 안 된다: 하나라도 실패하면 모두 하기 전으로 되돌린다.
                                             해시를 주면 설치 폴더에 복사된 것이 그 묶음일 때만 깐다: 앱은 사람이 허용한 묶음의 해시를 늘 준다.
                                             --assets 는 앱이 받아 둔 자산의 폴더 (3.10): manifest 에 적힌 것만, 크기와 sha256 이 맞을 때만 설치 폴더의 assets/ 에 놓는다.
                                             --auto 는 의존으로 따라온 것: 아무도 기대지 않게 되면 같이 지운다.
                                             --again 은 고장난 확장을 다시 까는 것 (5.5): 깔려 있는 것과 같은 판이어도 업데이트처럼 올린다.
                                             --adopt 는 이 확장이 이어받는 깔린 옛 확장 (규격 3.1 "id", 목록의 replaces, #216): 새로 깔 때만 적는다.
                                             옛것의 파일과 겹쳐도 되고, 다 놓이면 옛것의 스크립트를 돌리지 않고 기록을 넘겨받는다 (Engine.hand_off)
  ext_engine.py plan-uninstall <id>          지우기 전에 사람에게 물을 것 (기대는 확장, 바뀐 파일, 데이터)과 같이 지워질 것
  ext_engine.py uninstall <id> [--purge] [--changed restore|keep] [--with-dependents]    규격 5.3 의 3~8
  ext_engine.py run <id> <service|startup> <이름>    그 확장의 프로그램을 규격 4.2 의 환경으로 띄운다: 이 프로세스가 그 프로그램이 된다 (exec).
  ext_engine.py run <id> <tile|widget|setting> <이름> <꼴>   누르거나 값을 바꾸면 도는 명령. 꼴은 guest·terminal·monitor·desktop, 설정은 apply·run.
  ext_engine.py run <id> open <명령> [인자…]          알림의 줄을 누르면 (#195): 그 확장이 commands 로 내놓은 명령만, 화면 없이.
                                             앱이 부르고, 앱이 지켜보고 내린다 (3.9). 잠그지 않는다
  ext_engine.py theme-on <id> <테마> [--again]    깔린 확장의 테마로 데스크탑을 바꾼다 (규격 3.7): files 의 사본을 뜨고 apply 를 돌리고 배경화면을 건다. 실패하면 입히기 전으로.
                                             입고 있던 것은 먼저 벗긴다. --again 은 벗겨 둔 테마를 다시 입히는 것: 사람이 그 위에 고른 배경화면은 그대로 둔다
  ext_engine.py theme-changed                입힌 뒤에 바뀐 파일: 벗기기 전에 사람에게 물을 것
  ext_engine.py theme-off [--changed restore|keep]    사본으로 되돌리고 revert 를 돌린다. 끊긴 것을 이어서 끝내는 길이기도 하다. 입은 것이 없으면 아무 일도 하지 않는다
  ext_engine.py theme-wallpaper              데스크탑이 처음 떴다: 바탕화면이 아직 없어 미뤄 둔 배경화면을 건다. 미룬 것이 없으면 아무 일도 하지 않는다
  ext_engine.py wallpaper <id> [<그림> [--latest]]    확장의 설정에서 고른 그림을 바탕화면에 건다 (규격 3.8). 그림이 없으면 거두고 앞의 것으로 돌아간다. 앱 설정의 배경 사진이면 id 가 _app 이다.
                                             --latest 는 사람이 지금 고른 것: 맨 위에 건다. 없으면 제 그림이 걸려 있는 자리에서만 바꾼다
  ext_engine.py recover                      끊긴 설치·업데이트는 되돌리고 끊긴 제거는 끝낸다 (앱이 우분투를 쓰기 전에)
  ext_engine.py list                         깔린 확장의 기록
  ext_engine.py protect <이름>               지금 깔린 패키지를 보호 목록 <이름> 으로 적는다 (엔진이 깐 것은 뺀다)

답은 표준 출력의 JSON 한 줄이다: {"ok": 참·거짓, "error": {"code": …}, "result": {…}, "recovered": […]}. 사람에게 보일 글은 여기 없다:
앱이 code 를 두 언어의 글로 바꾼다 (#10). 끝 코드: 0 됨 · 1 실패(되돌림) · 2 거절(바꾼 것 없음) · 3 다른 일이 도는 중.
recovered 는 이 일을 하기 전에 끊긴 일을 되돌리거나 끝낸 것이 있을 때만 붙는다 (recover 의 답과 같은 꼴).
그만두기는 설치에만 있다: SIGTERM 을 받으면 깔기 전으로 되돌리고 code cancelled 로 답한다. 되돌리기와 제거는 SIGTERM 에 멈추지 않는다 (규격 5.3).

기록은 홈에 둔다 (~/.local/state/pocketop/engine/): records/<id>.json, backup/<자리>/, replaced/, packages.json.
어떤 일이든 하기 전에 하려는 것을 기록에 먼저 쓰고, 끝나면 고친다. 그래서 어디서 죽어도 recover 가 안다. 기록의 state:
  installed   다 깔렸다
  installing  까는 중. 끊기면 되돌린다
  updating    올리는 중. 옛 기록이 old 에 통째로 있다. 끊기면 옛 판으로 되돌린다
  switching   새 판이 다 놓였고 옛 판에만 있던 것을 치우는 중 (commit.json 이 있다). 되돌리지 않고 끝낸다 (제거처럼 멈추지 않는다)
  removing    지우는 중. 끊기면 끝낸다
입힌 테마의 기록은 theme.json 하나다 (Engine.worn). 확장의 기록과 같은 꼴이라 사본·되돌리기·쌓인 사본을 같은 코드가 다루지만, 확장이 아니므로
records() 에도 recover 에도 들지 않는다: 끊긴 테마 일을 어떻게 할지는 폰 화면의 것과 함께 앱이 정한다 (ADR-0051).
요청 하나에 여럿이면 commit.json 을 쓰는 순간이 "됐다" 이고, 여럿 지우기는 removal.json 에 적고 시작한다 (ADR-0046).

keep 으로 선언한 파일은 기록의 keeps 에 자리만 적는다 (ADR-0057). 사본을 뜨지도, 되돌리지도, 지우지도 않는다.

홈을 남기고 우분투만 새로 깔았으면 기록에서 홈 밖의 것(패키지·파일)을 먼저 잊는다 (settle_in, ADR-0052).

지우는 기준은 하나다: 누구 것인지 확실하지 않으면 지우지 않고 알린다. 확장의 것이라 여긴 파일을 지우는 자리는 모두 erase() 를,
데이터는 data_whose() 를 지난다. 깔린 패키지의 파일(dpkg 의 목록)은 어디에 있든 엔진이 지우지 않는다: 그것은 apt 의 일이다.
되돌리지 못한 파일의 설치 전 사본은 버리지 않고 replaced/ 로 옮겨 그 자리를 알린다.
"""
import contextlib
import errno
import fcntl
import hashlib
import json
import os
import re
import shutil
import signal
import stat
import subprocess
import sys
import time

HOME = os.path.realpath(os.environ.get("HOME") or "/home/ubuntu")   # 기록하는 경로는 모두 링크를 푼 것이다
STATE = os.path.join(HOME, ".local/state/pocketop")
CONFIG = os.path.join(HOME, ".config/pocketop")
ENG = os.path.join(STATE, "engine")
# 여럿을 다루는 일의 장부. done 은 마친 확장의 결과다: 끊긴 뒤 이어서 끝내도 청한 쪽이 모두의 결과를 받는다
COMMIT = os.path.join(ENG, "commit.json")     # {"ids": […], "done": […]}: 이 요청의 확장이 모두 놓였다. 있으면 되돌리지 않고 앞으로 끝낸다
REMOVAL = os.path.join(ENG, "removal.json")   # {"ids": […], "done": […], "purge", "changed"}: 이 차례로 지우는 중
OPT = "/opt/pocketop"
BIN = OPT + "/bin"
PROTECT_DIR = "/var/lib/pocketop/protected.d"
GUEST_FILES = "/usr/local/share/pocketop/guest-files.list"
POCKETOP = "/var/lib/pocketop"
PACK_LIST = "/usr/local/share/pocketop/desktop-pack.list"
# 이 우분투에서 엔진이 일한 적이 있다는 표시. 홈 밖에 두므로 홈을 남긴 '다시 설치' 뒤에는 없다 (Engine.settle_in). 앱도 본다 (extension/Records)
SETTLED = "/var/lib/pocketop/ext-engine"
APT_KEEP = "/etc/apt/apt.conf.d/72pocketop-ext"
PSEUDO = ("/proc", "/sys", "/dev", "/run", "/tmp", "/sdcard", "/storage", "/data", "/mnt")
ENGINE_PLACES = (OPT, CONFIG, STATE)
# 훑지 않는 곳: apt·dpkg 가 스스로 쓰는 자리와 캐시 (규격 5.1 "세지 않는 것")
SCAN_SKIP = PSEUDO + ("/var/lib/dpkg", "/var/lib/apt", "/var/cache", "/var/log", os.path.join(HOME, ".cache")) + ENGINE_PLACES
# 스크립트가 dpkg 를 불렀을 때만 거르는 자리: 패키지의 설치 스크립트와 트리거가 쓰는 곳. dpkg 의 파일 목록에 없어 누가 썼는지 알 길이 없다.
# 그래서 확장의 것으로 세지 않는다 (기록에도, 되돌릴 때 지울 것에도)
DPKG_NOISE = re.compile(r"^(/etc/ld\.so\.cache|/etc/alternatives/.*|/var/lib/.*|/etc/(passwd|group|shadow|gshadow|subuid|subgid)-?"
                        r"|.*/__pycache__(/.*)?|.*\.pyc|/usr/share/mime/.*|.*/icon-theme\.cache|.*/mimeinfo\.cache"
                        r"|/usr/share/glib-2\.0/schemas/gschemas\.compiled|/usr/lib/locale/.*|/usr/share/info/dir(\.old)?)$")
# 떠 있는 데스크탑과 이 우분투의 바탕이 아무 때나 스스로 쓰는 자리 (#169): 설치와 때가 겹쳤을 뿐이라 확장의 것으로 세지 않는다.
#   KDE 프로그램이 창의 크기나 방금 깔린 앱을 적는 상태 파일(KConfig 의 <프로그램>staterc. 설정은 ~/.config 에 따로 있어 그대로 센다),
#   KDE 클립보드(klipper)의 기록. SQLite 라 옆의 -shm·-wal·-journal 이 아무 때나 생겼다 없어지고,
#   복사한 내용은 data/<해시>/<해시> 에 쌓인다,
#   하드 링크를 흉내 내는 훅의 장부(tools/hook-build)
SELF_WRITTEN = re.compile("^(" + re.escape(HOME) + r"/\.local/(state/[^/]+staterc(\.lock)?|share/klipper/(history\d*\.sqlite(-shm|-wal|-journal)?|data(/.*)?))|/var/lib/ddnatv(/.*)?)$")
# 기다리는 한도(초). lock: 다른 apt·dpkg 가 쥔 잠금 (사람이 다른 터미널에서 apt 를 돌리는 중일 수 있다)
# plasmashell: 떠 있는 데스크탑의 plasmashell 이 답하기를. 사라지면 지킴이가 5초 안에 다시 띄우고 바탕화면은 그 뒤에 생긴다
TIMEOUT = {"install": 3600, "uninstall": 600, "reload": 60, "lock": 60, "theme-apply": 300, "theme-revert": 60, "plasmashell": 20, "busy": 10}
THEME = "+theme"   # 입힌 테마의 기록이 확장의 id 자리에 쓰는 이름: 확장의 id 에는 + 가 없다
# 벗긴 테마의 배경화면 위에 다른 것이 있었다 {"ext", "theme"}: 그 테마를 다시 입힐 때(--again) 그것을 덮지 않는다. 확장이 건 것이면 under 가 그 확장이다
OWN_WALLPAPER = os.path.join(ENG, "theme-own-wallpaper.json")
REPLACED_DAYS = 30
LOG_MAX = 1 << 20   # 서비스의 로그가 이보다 크면 다음에 띄울 때 한 벌(.old)만 남기고 새로 쓴다
API = "1"
# 로그의 글은 앱의 언어로 (#12): 앱이 POCKETOP_LANG 을 넘기고, 없으면 LANG. 확장을 만드는 사람이 읽는다
KO = next((v for v in map(os.environ.get, ("POCKETOP_LANG", "LC_ALL", "LC_MESSAGES", "LANG")) if v), "").startswith("ko")


def t(ko, en):
    return ko if KO else en


class Reject(Exception):
    """바꾼 것 없이 거절"""
    def __init__(self, code, **args):
        super().__init__(code)
        self.code, self.args_ = code, args


class Failed(Exception):
    """하다가 실패: 되돌린다"""
    def __init__(self, code, **args):
        super().__init__(code)
        self.code, self.args_ = code, args


@contextlib.contextmanager
def about(ext_id):
    """이 안에서 난 거절과 실패에 어느 확장의 것인지를 붙인다 (ext): 청한 것이 여럿일 수 있다"""
    try:
        yield
    except (Reject, Failed) as e:
        e.args_.setdefault("ext", ext_id)
        raise


class Unsure(Exception):
    """확장의 것인지 확실하지 않아 건드리지 않았다. why 는 whose() 의 까닭"""
    def __init__(self, why):
        super().__init__(why)
        self.why = why


# ---------- 작은 도구 ----------

def expand(path):
    """게스트 경로(~/…, /…) → 절대 경로. 폴더 선언의 끝 / 는 지킨다"""
    if path == "~" or path.startswith("~/"):
        return HOME + path[1:]
    return path


def under(path, root):
    path, root = path.rstrip("/"), root.rstrip("/")
    return path == root or path.startswith(root + "/")


def forbidden(path):
    """선언할 수 없는 경로인가 (규격 3.3). path 는 절대 경로, 폴더면 / 로 끝난다"""
    p = path.rstrip("/")
    if not p.startswith("/") or "/../" in path + "/" or "/./" in path + "/":
        return True
    if any(under(p, x) for x in PSEUDO + ENGINE_PLACES):
        return True
    if path.endswith("/") or os.path.isdir(p):
        if p.count("/") <= 1 or any(under(x, p) for x in ENGINE_PLACES):   # 맨 위 폴더 통째, 엔진의 자리를 품는 폴더
            return True
    return False


def resolved(path):
    """링크를 풀어 본 경로 (마지막 칸은 풀지 않는다: 파일 자체가 링크여도 그 자리에 쓴다)"""
    p = path.rstrip("/")
    return os.path.join(os.path.realpath(os.path.dirname(p)), os.path.basename(p)) + ("/" if path.endswith("/") else "")


def beside(name, taken):
    """taken 과 겹치지 않는 이름. 같은 판을 다시 깔아도 옛 설치 폴더와 옛 사본이 제자리에 있어야 되돌릴 수 있다. + 는 id 와 판에 쓸 수 없는 글자다"""
    return name + "+" if name == taken else name


def clash(a, a_folder, b, b_folder):
    """두 자리가 같은 곳이거나('same') 하나가 폴더인 다른 것의 아래인가('nested'). 아니면 None"""
    a, b = a.rstrip("/"), b.rstrip("/")
    if a == b:
        return "same"
    if (a_folder and under(b, a)) or (b_folder and under(a, b)):
        return "nested"
    return None


def spots(decl):
    """파일 선언이 쓰는 자리: 선언한 경로와, 그것이 링크면 그 끝"""
    return [decl["real"].rstrip("/")] + ([decl["far"]] if decl.get("far") else [])


def declared(rec):
    """기록의 파일 선언 모두. keep 은 따로 있다 (keeps): 사본을 뜨고 되돌리고 지우는 코드는 decls 만 보므로 keep 의 파일에 닿을 길이 없다 (ADR-0057)"""
    return rec.get("decls", []) + rec.get("keeps", [])


def kept_files(rec):
    """keep 으로 선언한 파일의 경로"""
    return {d["real"] for d in rec.get("keeps", [])}


def digest(path):
    """파일의 지문. 없으면 None. 링크는 가리키는 글, 폴더는 'dir'"""
    try:
        st = os.lstat(path)
    except OSError:
        return None
    if os.path.islink(path):
        return "link:" + os.readlink(path)
    if not os.path.isfile(path):
        return "dir" if os.path.isdir(path) else "other:%o" % st.st_mode
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def bundle_digest(folder):
    """묶음 해시 (규격 2장): 앱의 Bundle.digest, 검사 도구의 digest 와 같은 값. 보통 파일이 아닌 것이 있으면 None (앱이 통과시킨 묶음에는 없다)"""
    files = {}
    for top, dirs, names in os.walk(folder):
        for p in [os.path.join(top, n) for n in dirs + names]:
            st = os.lstat(p)
            if stat.S_ISREG(st.st_mode):
                files[os.fsencode(os.path.relpath(p, folder))] = (p, "x" if st.st_mode & stat.S_IXUSR else "-")
            elif not stat.S_ISDIR(st.st_mode):
                return None
    out = hashlib.sha256()
    for rel, (p, flag) in sorted(files.items()):
        with open(p, "rb") as f:
            out.update(("%s %s " % (hashlib.sha256(f.read()).hexdigest(), flag)).encode() + rel + b"\n")
    return out.hexdigest()


def stamp(path):
    """restore·block 으로 선언한 파일의 지문. 링크면 가리키는 글에 더해 그 끝(링크를 다 푼 자리)의 내용까지: 스크립트가 링크에 쓰면 바뀌는 것은 끝이다"""
    sha = digest(path)
    return "%s>%s" % (sha, digest(os.path.realpath(path))) if os.path.islink(path) else sha


# KDE 가 데스크탑을 켤 때마다 사람과 상관없이 고치는 줄 (F-160) {~/.config 아래의 이름: 그 줄}: 새로 쓴 때, 색 구성의 이름과 지문, 처음 뜰 때 보태는 글꼴과 효과.
# 사람이 색 구성을 바꾸면 색의 값이 함께 바뀌므로 이 줄을 빼고 봐도 놓치지 않는다
# 옛 GTK 의 두 파일은 "누가 언제 썼다" 는 주석 두 줄로 시작하고, 그 글은 데스크탑의 언어로 번역된다: 글이 아니라 맨 앞의 주석이라는 자리로 알아본다
KDE_LINES = {"gtkrc": rb"\A(#.*\n){1,2}", "gtkrc-2.0": rb"\A(#.*\n){1,2}", "kdeglobals": rb"ColorScheme(Hash)?=.*\n",
             "Trolltech.conf": rb"(font|GUIEffects)=.*\n"}


def substance(path):
    """KDE 가 스스로 고치는 줄을 뺀 내용의 지문. 그런 줄이 있는 파일이 아니면 None"""
    line = KDE_LINES.get(os.path.relpath(path, os.path.join(HOME, ".config")))
    if not line or not os.path.isfile(path):
        return None
    with open(path, "rb") as f:
        return hashlib.sha256(re.sub(rb"(?m)^" + line, b"", f.read())).hexdigest()


def as_written(d):
    """restore 로 선언한 파일 d 가 설치가(테마면 apply 가) 쓴 그대로인가. KDE 만 고친 것은 그대로로 친다"""
    real = d["real"].rstrip("/")
    if stamp(real) == d.get("sha"):
        return True
    if "substance" not in d:
        return False   # 테마가 아니다
    if d["sha"] is None:   # 색이 이미 같으면 KDE 의 도구는 쓰지 않고 끝나고, 옛 앱의 파일은 KDE 가 켜질 때 만든다
        return os.path.relpath(real, os.path.join(HOME, ".config")) in KDE_LINES and os.path.basename(real) != "kdeglobals"
    return bool(d["substance"]) and substance(real) == d["substance"]


def copy_asset(src, dst, size, sha256):
    """자산 하나를 놓는다 → 적힌 그것이 맞나. 베끼며 센다: 먼저 보고 나중에 베끼면 그 사이에 바뀐 것을 놓친다"""
    h, left = hashlib.sha256(), size
    try:
        fd = os.open(src, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)   # 링크나 파이프가 놓여 있어도 따라가거나 멈추지 않는다
    except OSError:
        return False
    with open(fd, "rb") as f:
        if not stat.S_ISREG(os.fstat(fd).st_mode):
            return False
        with open(dst, "xb") as out:
            os.fchmod(out.fileno(), 0o644)
            while chunk := f.read(min(1 << 20, left + 1)):
                left -= len(chunk)
                if left < 0:
                    return False
                h.update(chunk)
                out.write(chunk)
    return left == 0 and h.hexdigest() == sha256


def write_json(path, value):
    """끊겨도 옛것이나 새것 가운데 하나만 남게"""
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".new"
    with open(tmp, "w", encoding="utf-8", errors="surrogateescape") as f:   # UTF-8 이 아닌 파일 이름도 그 바이트 그대로
        json.dump(value, f, ensure_ascii=False, indent=1, sort_keys=True)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, path)
    fd = os.open(os.path.dirname(path), os.O_RDONLY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def read_json(path, default=None, errors="surrogateescape"):
    try:
        with open(path, encoding="utf-8", errors=errors) as f:
            return json.load(f)
    except FileNotFoundError:
        return default


def remove_path(path):
    """파일·링크·폴더를 지운다. 없으면 그만. 엔진의 자리와, 확장의 것인지 따진 뒤의 데이터에만 쓴다 (나머지는 erase).
    링크는 따라가지 않는다: 끝의 / 를 떼고 본다 (…/ 로 물으면 폴더로 가는 링크도 폴더로 보여 링크 너머를 지운다)"""
    path = path.rstrip("/")
    if not path:
        return
    try:
        if os.path.isdir(path) and not os.path.islink(path):
            shutil.rmtree(path)
        else:
            os.unlink(path)
    except FileNotFoundError:
        pass


def prune_dirs(dirs, owned=()):
    """엔진이나 설치가 만든 폴더 가운데 빈 것을 깊은 것부터 지운다. 패키지의 폴더(owned: dpkg 의 목록)는 비어 있어도 둔다"""
    for d in sorted(set(dirs), key=len, reverse=True):
        if d not in owned:
            try:
                os.rmdir(d)
            except OSError:
                pass


def whose(path, owned):
    """엔진이 지우려는 경로가 정말 확장의 것인가: 맞으면 None, 아니면 남기는 까닭. owned 는 dpkg_files() 의 것.
      moved      기록한 뒤에 윗폴더가 링크로 바뀌었다: 같은 이름이 이제 다른 곳을 가리킨다
      package    깔려 있는 패키지의 파일이다. 그것을 지우는 일은 apt 의 것이다
      directory  파일이던 자리에 폴더가 있다: 그 안에 누구의 무엇이 있는지 모른다"""
    p = path.rstrip("/")
    if resolved(p) != p:
        return "moved"
    if p in owned:
        return "package"
    if os.path.isdir(p) and not os.path.islink(p):
        return "directory"
    return None


def erase(path, owned):
    """확장의 것이라 여긴 파일·링크를 지운다 → None(지웠거나 이미 없다) 또는 남긴 까닭 (whose 의 것, 지우다 실패하면 failed)"""
    why = whose(path, owned)
    if why is None:
        try:
            os.unlink(path.rstrip("/"))
        except FileNotFoundError:
            pass
        except OSError:
            why = "failed"
    return why


def missing_parents(path):
    """path 를 만들면 새로 생길 윗폴더들"""
    out, d = [], os.path.dirname(path.rstrip("/"))
    while d and d != "/" and not os.path.lexists(d):
        out.append(d)
        d = os.path.dirname(d)
    return out


def copy_any(src, dst):
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    remove_path(dst)
    if os.path.islink(src):
        os.symlink(os.readlink(src), dst)
    else:
        shutil.copy2(src, dst)


def put_back(blob, path):
    """사본을 제자리에: 옆에 두고 바꿔치기. 그 자리가 폴더가 되어 있으면 하지 않는다 (그 안에 누구의 무엇이 있는지 모른다)"""
    if os.path.isdir(path) and not os.path.islink(path):
        raise IsADirectoryError(path)
    if not os.path.lexists(blob):
        raise FileNotFoundError(blob)
    tmp = path + ".pocketop-restore"
    copy_any(blob, tmp)
    os.replace(tmp, path)


def rewrite(path, text):
    """글 파일의 내용을 바꾼다: 옆에 새로 쓰고 바꿔치기한다. 제자리에 쓰면 쓰는 도중에 끊기거나 자리가 모자랄 때 파일이 비거나 잘린다"""
    tmp = path + ".pocketop-new"
    try:
        with open(tmp, "w", encoding="utf-8", errors="surrogateescape", newline="") as f:
            f.write(text)
            f.flush()
            os.fsync(f.fileno())
        st = os.stat(path)
        os.chmod(tmp, stat.S_IMODE(st.st_mode))
        os.chown(tmp, st.st_uid, st.st_gid)
        os.replace(tmp, path)
    except BaseException:
        try:
            os.unlink(tmp)
        except OSError:
            pass
        raise


def block_re(ext_id):
    mark = r"[ \t]*\S{1,2} %s pocketop:" + re.escape(ext_id) + r" %s[ \t]*"
    return re.compile(r"(?ms)^" + mark % (">>>", ">>>") + r"\n.*?^" + mark % ("<<<", "<<<") + r"(\n|\Z)")


def strip_block(text, ext_id):
    """확장의 줄 묶음을 뺀 글 (규격 3.3 block). 묶음이 없으면 그대로"""
    return block_re(ext_id).sub("", text)


def leftover(ext_id):
    """지난 제거가 남긴 이 확장의 것 → (파일 집합, 확장이 만들었던 폴더들). 다시 깔 때 이어받는다 (규격 3.3 own)"""
    left = read_json(os.path.join(ENG, "leftovers.json"), {}).get(ext_id) or {}
    return set(left.get("files", [])), list(left.get("dirs", []))


def number(version):
    return tuple(int(n) for n in version.split("."))


def command_mark(ext_id):
    """내놓은 명령 파일의 둘째 줄: 어느 확장의 것인지. 지울 때 이 줄이 있는 파일만 지운다"""
    return "# pocketop-ext: %s\n" % ext_id


asked_to_stop = False


def quiet(*_):
    """지금은 멈추지 않고, 왔다는 것만 적어 둔다: 앱은 그만두기를 한 번만 보내므로 설치가 듣기 전에 온 것도 잃으면 안 된다 (cancellable).
    SIG_IGN 을 쓰지 않는 까닭: 무시는 자식(스크립트·apt)에게 물려져 그것들을 TERM 으로 세울 수 없게 된다"""
    global asked_to_stop
    asked_to_stop = True


def stop(*_):
    """그만두기는 한 번만: 그 뒤의 되돌리기는 끊기지 않는다"""
    cancellable(False)
    raise KeyboardInterrupt


def cancellable(on):
    for sig in (signal.SIGTERM, signal.SIGINT):
        signal.signal(sig, stop if on else quiet)
    if on and asked_to_stop:
        stop()


def unblock_signals():
    """앱이 띄운 프로세스는 SIGTERM 이 막힌 채 뜬다 (#114). 막힌 신호는 처리기를 달아도 오지 않고, 막힘은 스크립트와 apt 에게도 물려진다.
    처리기를 단 다음에 부른다: 먼저 풀면 그 앞에 온 그만두기가 답도 없이 엔진을 죽인다"""
    signal.pthread_sigmask(signal.SIG_SETMASK, [])


def limit(which):
    """기다리는 한도(초). 시험은 POCKETOP_ENGINE_TIMEOUTS=install=2,lock=3 처럼 줄인다"""
    for item in os.environ.get("POCKETOP_ENGINE_TIMEOUTS", "").split(","):
        if item.startswith(which + "="):
            return float(item.split("=")[1])
    return TIMEOUT[which]


def die_at(point):
    """시험용: POCKETOP_ENGINE_DIE_AT 에 적힌 자리에서 전원이 나간 것처럼 죽는다"""
    if os.environ.get("POCKETOP_ENGINE_DIE_AT") == point:
        os._exit(137)


# ---------- 떠 있는 데스크탑 ----------

def session():
    """떠 있는 데스크탑의 D-Bus 에 닿는 환경 변수. 떠 있지 않으면 비어 있다.
    앱은 엔진을 세션 밖에서 부르므로 주소를 모른다: 데스크탑을 띄우는 pocketop-desktop 이 뜰 때마다 적어 두는 파일에서 읽는다"""
    if os.environ.get("POCKETOP_DESKTOP_UP") != "1":
        return {}
    run_dir = os.environ.get("XDG_RUNTIME_DIR") or "/run/pocketop"
    bus = os.environ.get("DBUS_SESSION_BUS_ADDRESS")
    if not bus:
        try:
            with open(run_dir + "/pocketop-session-bus", encoding="utf-8") as f:
                bus = f.read().strip()
        except OSError:
            pass
    return dict(XDG_RUNTIME_DIR=run_dir, DBUS_SESSION_BUS_ADDRESS=bus) if bus else {}


# ---------- 배경화면 (규격 3.7) ----------
# KDE 는 배경화면을 막대 배치와 한 파일에 둔다. 그 파일의 사본으로 되돌리면 입힌 뒤에 사람이 막대에 더한 것까지 사라지고, 떠 있는 plasmashell 은 되돌린 것을
# 다시 읽지 않는다. 그래서 바탕화면마다 두 값만 바꾼다: 그리는 플러그인과, 그 플러그인의 그림(또는 색). 되돌릴 때는 그 값이 아직 테마의 것인 바탕화면만.
# 데스크탑이 떠 있으면 plasmashell 에 시키고, 꺼져 있으면 파일을 고친다. 두 길 모두 {바탕화면의 번호: [플러그인, 값]} 을 준다. 값이 없으면 빈 글이다.

LAYOUT = os.path.join(HOME, ".config/plasma-org.kde.plasma.desktop-appletsrc")
IMAGE, COLOR = "org.kde.image", "org.kde.color"
PICTURE = dict(plugin=IMAGE, key="Image")   # 확장이 거는 것은 늘 그림이다
WALLPAPERS = os.path.join(ENG, "wallpapers.json")
APP = "_app"   # 앱 설정의 배경 사진이 장부와 설정 폴더에서 쓰는 이름. 깔린 확장이 아니라 기록이 없다. 확장의 id 에는 밑줄이 없다 (ExtensionSetting.APP 와 같다)
# 앞에 var PICTURE(플러그인과 값의 이름), PUT(바꿀 바탕화면들) 을 붙인다
WALLPAPER_JS = """
var out = {};
desktops().forEach(function (d) {
    var put = PUT[d.id];
    d.currentConfigGroup = ["Wallpaper", PICTURE.plugin, "General"];
    if (put) {
        d.writeConfig(PICTURE.key, put[1]);
        d.wallpaperPlugin = put[0];
    }
    out[d.id] = [d.wallpaperPlugin, String(d.readConfig(PICTURE.key) || "")];
});
print(JSON.stringify(out));
"""
# 먼저 다른 플러그인으로 보내 둔다 (스크립트를 따로 돌려야 한다). 그 플러그인이 그리고 있는 채로 값을 쓰면 단색은 까맣게 되고, 값을 비워도 보던 그림이 남는다
WALLPAPER_AWAY_JS = """
desktops().forEach(function (d) {
    var put = PUT[d.id];
    if (put && d.wallpaperPlugin === PICTURE.plugin && (PICTURE.key === "Color" || !put[1]))
        d.wallpaperPlugin = PICTURE.key === "Color" ? "org.kde.image" : "org.kde.color";
});
"""


def live_desks(picture, put=None):
    """떠 있는 plasmashell 의 바탕화면들. put 에 든 것은 그 값으로 바꾼다. 데스크탑이 꺼져 있거나 plasmashell 이 끝내 답하지 않으면 None"""
    env = session()
    if not env:
        return None

    def evaluate(js):
        script = "var PICTURE = %s, PUT = %s;%s" % (json.dumps(picture), json.dumps(put or {}), js)
        return subprocess.run(["qdbus6", "org.kde.plasmashell", "/PlasmaShell", "org.kde.PlasmaShell.evaluateScript", script], env=dict(os.environ, **env),
                              stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, timeout=10).stdout
    end = time.monotonic() + limit("plasmashell")
    while True:
        try:
            if put:
                evaluate(WALLPAPER_AWAY_JS)
            out = json.loads(evaluate(WALLPAPER_JS))
            if out:   # 막 떠서 배치를 다 읽지 않았으면 바탕화면이 없다
                return out
        except FileNotFoundError:
            return None
        except (OSError, subprocess.TimeoutExpired, ValueError):
            pass
        if time.monotonic() > end:
            return None
        time.sleep(1)


def layout_text(path):
    try:
        with open(path, encoding="utf-8", errors="surrogateescape", newline="") as f:
            return f.read()
    except FileNotFoundError:
        return ""


def layout_groups(text):
    """{머리줄: 머리줄부터 다음 머리줄 앞까지}. 이어 붙이면 처음 글이다"""
    groups = {}
    for g in re.split(r"(?m)^(?=\[)", text if text.endswith("\n") else text + "\n"):
        head = g.partition("\n")[0]
        groups[head] = groups.get(head, "") + g
    return groups


def desk_heads(groups):
    """[(머리줄, 번호)]: 바탕화면들. 막대와 트레이는 뺀다"""
    found = [(head, re.fullmatch(r"\[Containments\]\[(\d+)\]", head)) for head in groups]
    return [(head, m[1]) for head, m in found if m and kconfig_get(groups[head], "formfactor") == "0" and "systemtray" not in kconfig_get(groups[head], "plugin")]


def desk_walls(text):
    """배치 파일의 글에서 바탕화면마다 배경화면에 관한 모든 것 {번호: {"": 플러그인, 묶음의 머리줄: 그 줄들}}. 그림과 색 말고도 슬라이드쇼의 폴더, 채우는 방식까지"""
    groups = layout_groups(text)
    out = {}
    for head, n in desk_heads(groups):
        out[n] = {"": kconfig_get(groups[head], "wallpaperplugin") or IMAGE}
        for h, g in groups.items():
            lines = g.partition("\n")[2].strip()
            if h.startswith(head + "[Wallpaper]") and lines:
                out[n][h] = lines
    return out


def put_walls(path, walls):
    """desk_walls 가 준 꼴대로 배치 파일에 적는다"""
    text = layout_text(path)
    groups = layout_groups(text)
    for head, n in desk_heads(groups):
        want, had = walls.get(n), desk_walls(text)[n]
        if not want or want == had:
            continue
        if want[""] != had[""]:
            groups[head] = kconfig_set(groups[head], "wallpaperplugin", want[""])
        for h in had.keys() - want.keys():
            del groups[h]
        new = {h: "%s\n%s\n\n" % (h, want[h]) for h in want if h and want[h] != had.get(h)}
        groups.update({h: g for h, g in new.items() if h in groups})
        new = {h: g for h, g in new.items() if h not in groups}
        groups = {k: v for h, g in groups.items() for k, v in [(h, g), *(new.items() if h == head else ())]}   # 바탕화면의 바로 뒤에
    if "".join(groups.values()) != text:
        rewrite(os.path.realpath(path), "".join(groups.values()))


def filed_desks(path, picture, put=None):
    """배치 파일(KConfig)의 바탕화면들. put 에 든 것은 파일에 적는다"""
    text = layout_text(path)
    groups = layout_groups(text)
    out = {}
    for head, n in desk_heads(groups):
        config = "%s[Wallpaper][%s][General]" % (head, picture["plugin"])
        want = (put or {}).get(n)
        if want:
            groups[head] = kconfig_set(groups[head], "wallpaperplugin", want[0])
            group = kconfig_set(groups.get(config) or config + "\n", picture["key"], want[1])
            if group.strip() != config:
                groups[config] = group
            else:
                groups.pop(config, None)
        out[n] = [kconfig_get(groups[head], "wallpaperplugin") or IMAGE, kconfig_get(groups.get(config, ""), picture["key"])]
    if put and "".join(groups.values()) != text:
        rewrite(os.path.realpath(path), "".join(groups.values()))
    return out


def without(now, picture, ours, was):
    """now 가운데 값이 ours 인 바탕화면과 거기에 돌려 놓을 것. 사람이 다른 플러그인을 골랐으면 그 플러그인은 두지만, 안 보이는 값도 ours 를 가리키게
    남기지 않는다: 곧 없어질 파일이다"""
    out = {}
    for n, (plugin, value) in now.items():
        if value in ours:
            first = was.get(n, [IMAGE, ""])
            out[n] = [first[0] if plugin == picture["plugin"] else plugin, first[1]]
    return out


def kconfig_get(group, key):
    m = re.search(r"(?m)^%s=(.*)$" % key, group)
    return re.sub(r"\\(.)", lambda e: {"s": " ", "t": "\t", "n": "\n", "r": "\r", "\\": "\\"}.get(e[1], e[0]), m[1]) if m else ""


def kconfig_set(group, key, value):
    """값이 비면 줄을 지운다"""
    for a, b in (("\\", "\\\\"), ("\n", "\\n"), ("\t", "\\t"), ("\r", "\\r")):
        value = value.replace(a, b)
    value = re.sub(r"^ | $", r"\\s", value)
    line = "%s=%s\n" % (key, value) if value else ""
    out, n = re.subn(r"(?m)^%s=.*\n?" % key, lambda _: line, group, count=1)
    if n:
        return out
    end = len(group.rstrip("\n")) + 1   # 묶음의 끝에 있는 빈 줄 앞
    return group[:end].rstrip("\n") + "\n" + line + group[end:]


# ---------- apt·dpkg ----------

def run(argv, **kw):
    return subprocess.run(argv, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                          env=dict(os.environ, DEBIAN_FRONTEND="noninteractive", LC_ALL="C.UTF-8"), **kw)


def ask(argv):
    """dpkg·apt 에 묻는다 → 출력. 끝 코드가 0 이 아니면 멈춘다: 중간에 죽은 명령의 잘린 목록을 믿으면 빠진 줄의 패키지를
    "깔기 전에 없던 것" 이나 "사람이 깔지 않은 것" 으로 잘못 알고 지운다 (폰은 자식 프로세스를 죽이는 일이 있다, docs/DEBUGGING.md)"""
    r = subprocess.run(argv, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, errors="surrogateescape",
                       env=dict(os.environ, DEBIAN_FRONTEND="noninteractive", LC_ALL="C.UTF-8"))
    if r.returncode != 0:
        raise Failed("package-query-failed", command=argv[0], exit=r.returncode, log=r.stderr[-500:])
    return r.stdout


def dpkg_status():
    """{이름: (판, 상태)}. 상태는 dpkg 의 상태 글자 가운데 둘째다: i 깔림 · c 설정만 남음 · n 없음 · 그 밖은 풀다 만 것"""
    found = {}
    for line in ask(["dpkg-query", "-W", "-f", "${Package}\t${Version}\t${db:Status-Abbrev}\n"]).splitlines():
        cell = line.split("\t")
        if len(cell) == 3 and len(cell[2]) > 1:
            found[cell[0]] = (cell[1], cell[2][1])
    return found


def packages(status=None):
    """{이름: 판}: 파일이 깔려 있는 패키지 (설정만 남은 것은 뺀다)"""
    return {n: v for n, (v, st) in (status or dpkg_status()).items() if st not in "nc"}


def manual():
    return set(ask(["apt-mark", "showmanual"]).split())


class Places:
    """윗폴더의 링크를 푼 경로 (마지막 칸은 그대로 둔다). dpkg 는 /lib/x 처럼 링크를 지나는 이름으로도 적는데, 엔진이 훑어 얻는 경로는
    /usr/lib/x 다. 폴더마다 한 번만 본다 (패키지의 파일은 수십만 개, 폴더는 그 십분의 일)"""
    def __init__(self):
        self.real = {"/": "/", "": "/"}

    def folder(self, d):
        if d not in self.real:
            p = os.path.join(self.folder(os.path.dirname(d)), os.path.basename(d))
            self.real[d] = os.path.realpath(p) if os.path.islink(p) else p
        return self.real[d]

    def of(self, path):
        return os.path.join(self.folder(os.path.dirname(path)), os.path.basename(path))


def dpkg_files():
    """{경로: 패키지}: dpkg 가 어느 패키지의 것으로 적어 둔 모든 경로. 설정만 남은 패키지의 설정 파일과, 다른 이름으로 비켜 둔 파일
    (dpkg-divert)도 든다. 엔진은 이 경로를 지우지 않고, 선언 밖에 생긴 파일로 세지도 않는다 (규격 5.1)"""
    place, owner, name = Places(), {}, ""
    for line in ask(["dpkg-query", "-W", "-f", "${binary:Package}\n${db-fsys:Files}"]).split("\n"):
        if line.startswith(" /"):
            if line != " /.":
                owner.setdefault(place.of(line[1:]), name)
        elif line:
            name = line
    for line in ask(["dpkg-divert", "--list"]).splitlines():   # "diversion of <원래 이름> to <비켜 둔 이름> by <패키지>" · "local diversion of … to …"
        m = re.match(r"(?:local )?diversion of (/.*) to (/.*?)(?: by \S+)?$", line)
        if m:
            owner.setdefault(place.of(m.group(2)), owner.get(place.of(m.group(1)), ""))
    return owner


def group_alive(pgid):
    """그 프로세스 묶음에 아직 도는 것이 있는가. 거두지 않은 좀비는 세지 않는다 (고아를 거둘 init 이 없을 수 있다)"""
    for name in os.listdir("/proc"):
        if name.isdigit():
            try:
                with open("/proc/%s/stat" % name, encoding="utf-8", errors="replace") as f:
                    cell = f.read().rsplit(")", 1)[1].split()
                if cell[0] != "Z" and int(cell[2]) == pgid:
                    return True
            except (OSError, IndexError, ValueError):
                continue
    return False


def apt(*args):
    """apt-get 을 돌린다 → (끝 코드, 출력). 다른 apt 가 잠금을 쥐고 있으면 1분까지 기다린다.
    그만두기로 끊기면 apt 와 그 아래 dpkg 를 함께 세우고, 묶음이 다 끝날 때까지 기다린다: apt-get 이 죽어도 dpkg 는 잠금을 쥔 채 잠깐 더 산다"""
    p = subprocess.Popen(["apt-get", "-y", "--no-install-recommends", "-o", "Dpkg::Options::=--force-confold",
                          "-o", "DPkg::Lock::Timeout=%d" % limit("lock"), *args],
                         stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, start_new_session=True,
                         env=dict(os.environ, DEBIAN_FRONTEND="noninteractive", LC_ALL="C.UTF-8"))
    try:
        out = p.communicate()[0]
    except BaseException:
        for sig, wait in ((signal.SIGTERM, 30), (signal.SIGKILL, 10)):
            try:
                os.killpg(p.pid, sig)
            except OSError:
                break
            end = time.monotonic() + wait
            while group_alive(p.pid) and time.monotonic() < end:
                time.sleep(0.1)
            if not group_alive(p.pid):
                break
        p.wait()
        raise
    return p.returncode, out


def dpkg_configure():
    """끊긴 dpkg 가 풀다 만 패키지를 마저 설정한다 (그러지 않으면 apt 가 아무 일도 하지 않는다). 다른 apt·dpkg 가 잠금을 쥐고 있으면 1분까지 기다린다.
    옛 앱에서는 패키지의 계정이 만들어지지 않아 설정이 실패한 채 남았다 (#167): 계정부터 만든다"""
    try:
        run(["systemd-sysusers"])
    except OSError:   # 그 프로그램이 없는 게스트에는 만들 계정도 없다
        pass
    end = time.monotonic() + limit("lock")
    while True:
        r = run(["dpkg", "--configure", "-a"])
        if r.returncode == 0 or "lock" not in r.stdout or time.monotonic() >= end:
            return
        time.sleep(2)


def would_remove(names):
    """apt 가 names 를 지울 때 함께 지워지는 것(과 대신 깔리는 것)까지의 이름 집합. 미리 돌려 보기만 한다.
    None: apt 가 할 수 없다고 한다. 묶어 둔(hold) 패키지가 names 가운데 하나에 기대기만 해도 통째로 이렇게 된다 (#167)"""
    r = run(["apt-get", "-s", "purge", *sorted(names)])
    if r.returncode != 0:
        return None
    return {line.split()[1] for line in r.stdout.splitlines() if line.startswith(("Purg ", "Remv ", "Inst ")) and len(line.split()) > 1}


class Needs:
    """깔린 패키지끼리의 의존 (Depends, Pre-Depends). needs {이름: [그 의존을 채우는 깔린 이름들의 집합…]}: "a | b" 와 가상 패키지(Provides)면
    집합에 여럿이 든다. 판은 보지 않는다. 그래서 지우기 전의 마지막 확인은 늘 apt 가 한다 (would_remove).
    likes: 추천(Recommends)으로 같은 꼴. apt 는 추천만 하는 것은 지워도 된다고 한다"""
    def __init__(self):
        who, rows = {}, []
        for line in ask(["dpkg-query", "-W", "-f", "${Package}\t${db:Status-Abbrev}\t${Provides}\t${Recommends}\t${Pre-Depends}\t${Depends}\n"]).splitlines():
            name, status, provides, likes, *needs = line.split("\t")
            if status[1:2] not in ("n", "c"):
                rows.append((name, likes, needs))
                for n in [name, *(x for alts in self.clauses(provides) for x in alts)]:
                    who.setdefault(n, set()).add(name)
        self.needs, self.likes = {}, {}
        for name, likes, needs in rows:
            for to, text in [(self.likes, likes), *((self.needs, n) for n in needs)]:
                for alts in self.clauses(text):
                    to.setdefault(name, []).append(set().union(*(who.get(x, ()) for x in alts)))

    @staticmethod
    def clauses(text):
        """"a (>= 1) | b:any, c" → [["a", "b"], ["c"]]"""
        return [[re.split(r"[\s(:\[]", alt.strip(), maxsplit=1)[0] for alt in part.split("|")] for part in text.split(",") if part.strip()]

    def held_up(self, want):
        """want 가운데 밖의 패키지가 기대는 것. 그것이 다시 기대는 것까지 든다"""
        stay, more = set(), True
        while more:
            more = False
            for name, needs in self.needs.items():
                if name not in want or name in stay:
                    for alts in needs:
                        if alts and alts <= want - stay:
                            stay |= alts
                            more = True
        return stay

    def under(self, names, but):
        """names 가 기대는 것 모두 (자신 포함). but 의 것과 그것을 거쳐야 닿는 것은 뺀다"""
        seen, stack = set(), list(names)
        while stack:
            n = stack.pop()
            if n not in seen and n not in but:
                seen.add(n)
                stack += [x for alts in self.needs.get(n, []) for x in alts]
        return seen

    def liked(self, names, want, but):
        """want 가운데 names 나 그것이 기대는 것이 추천하는 것. but 은 under 와 같다"""
        return {x for n in self.under(names, but) for alts in self.likes.get(n, []) if alts <= want for x in alts}


def desktop():
    """앱이 깐 데스크탑의 패키지 이름. 데스크탑이 없으면 빈 집합 (#167).
    팩은 깔 때 이미 있던 패키지를 제 것으로 적지 않는다 (desktop_pack.py): 확장이 먼저 들인 것(wl-clipboard)을 데스크탑이 이어 쓰는데, 기대는
    패키지가 없으면 apt 는 지워도 된다고 한다. 그래서 먼저 있던 것 가운데 팩에도 든 이름을 팩의 목록에서 찾는다: 합칠 때 푼 팩에서 적은 것
    (desktop_pack.py 의 write_pack_names)이고, 그것을 적지 않던 앱이 깐 데스크탑이면 앱이 싣는 rc7 의 목록(PACK_LIST)이다.
    목록을 못 읽거나 깔린 팩의 것인지 모르면 먼저 있던 것을 모두, 먼저 있던 것조차 모르면 깔린 것을 모두 데스크탑의 것으로 본다.
    표시가 있는데 읽지 못하면 멈춘다: 데스크탑이 없는 것으로 알면 안 된다"""
    def lines(path):
        try:
            with open(path, encoding="utf-8", errors="replace") as f:
                return f.read().splitlines()
        except FileNotFoundError:
            return []

    added, mark = lines(POCKETOP + "/desktop-packages"), lines(POCKETOP + "/desktop-installed")
    had = {line[9:] for line in lines(POCKETOP + "/status.before-desktop") if line.startswith("Package: ")}
    if not (added or mark or had):
        return set()
    if not added or not had:
        return set(packages())
    pack = lines(POCKETOP + "/desktop-pack-names")
    if not pack:
        head, *pack = lines(PACK_LIST) or [""]
        # pack 은 마지막에 푼 팩, kde 는 처음 푼 팩이다 (pocketop-desktop-install): 둘 다 이 목록의 것이어야 한다
        if not head.startswith("# ") or {head[2:]} != {line.split("=", 1)[1] for line in mark if line.startswith(("pack=", "kde="))}:
            pack = []
    return set(added) | (had & set(pack) if pack else had)


def protected():
    """보호 목록: base·데스크탑 팩이 깐 것 (protect 가 적어 둔 목록) + 꼭 필요한 패키지"""
    names = set()
    try:
        for f in os.listdir(PROTECT_DIR):
            with open(os.path.join(PROTECT_DIR, f), encoding="utf-8") as fh:
                names.update(fh.read().split())
    except FileNotFoundError:
        pass
    for line in ask(["dpkg-query", "-W", "-f", "${Package}\t${Essential}\t${Priority}\n"]).splitlines():
        cell = line.split("\t")
        if len(cell) == 3 and (cell[1] == "yes" or cell[2] == "required"):
            names.add(cell[0])
    return names


class Pool:
    """엔진이 깐 패키지와 그것을 쓰는 확장 (ADR-0036). pkgs {이름: [확장 id…]}: 주인이 없어도 다른 것이 기대어 남은 패키지는 계속 적혀 있다.
    conf: 그 가운데 엔진이 깔기 전에 설정만 남아 있던 것(dpkg 의 rc). 사람이 남겨 둔 설정이라 지울 때 설정은 남긴다"""
    path = os.path.join(ENG, "packages.json")

    def __init__(self):
        data = read_json(self.path, {})
        self.pkgs, self.conf = data.get("packages", {}), set(data.get("keepConfig", []))

    def save(self):
        self.conf &= set(self.pkgs)
        write_json(self.path, dict(packages=self.pkgs, keepConfig=sorted(self.conf)))
        # 엔진이 깐 것은 auto 로 표시해 두므로(사람이 따로 깔면 apt 가 manual 로 바꾼다) 남의 autoremove 에 쓸려 가지 않게 한다
        names = sorted(self.pkgs)
        try:
            if names:
                with open(APT_KEEP, "w", encoding="utf-8") as f:
                    f.write("// Written by the Pocketop extension engine (ext_engine.py): keeps packages installed for extensions out of autoremove\n"
                            "APT::NeverAutoRemove {\n")
                    f.writelines('  "^%s$";\n' % re.escape(n) for n in names)
                    f.write("};\n")
            else:
                remove_path(APT_KEEP)
        except OSError:
            pass


# ---------- 파일 훑기 ----------

def scan(skip):
    """{경로: ctime_ns}: 훑지 않는 곳을 뺀 게스트의 모든 파일·링크·폴더. 링크는 따라가지 않는다"""
    seen, stack = {}, ["/"]
    skip = tuple(s.rstrip("/") for s in skip)
    while stack:
        d = stack.pop()
        try:
            entries = list(os.scandir(d))
        except OSError:
            continue
        for e in entries:
            p = e.path
            if p in skip:
                continue
            try:
                st = e.stat(follow_symlinks=False)
            except OSError:
                continue
            seen[p] = st.st_ctime_ns
            if e.is_dir(follow_symlinks=False):
                stack.append(p)
    return seen


def tree(path):
    """path 아래(자신 포함)의 파일·링크와 폴더. 링크는 따라가지 않는다: path 가 폴더로 가는 링크여도 파일 하나로 센다"""
    files, dirs = [], []
    path = path.rstrip("/")
    if os.path.isdir(path) and not os.path.islink(path):
        dirs.append(path)
        for base, ds, fs in os.walk(path):
            for d in ds:
                p = os.path.join(base, d)
                (files if os.path.islink(p) else dirs).append(p)
            files.extend(os.path.join(base, f) for f in fs)
    elif os.path.lexists(path):
        files.append(path)
    return files, dirs


# ---------- 엔진 ----------

class Engine:
    def __init__(self):
        self.notes = []
        self.pool = None
        self.host = None   # 업데이트의 옛 판 치우기: 치우는 기록(host["gone"])은 새 판의 기록 안에 산다

    def note(self, code, **args):
        self.notes.append(dict(code=code, **args))

    @contextlib.contextmanager
    def notes_in(self, notes):
        """이 안의 알림은 notes 에 적힌다: 여럿을 다룰 때 알림은 그 확장의 것끼리"""
        outer, self.notes = self.notes, notes
        try:
            yield notes
        finally:
            self.notes = outer

    # 기록
    def rec_path(self, ext_id):
        return os.path.join(ENG, "theme.json" if ext_id == THEME else "records/%s.json" % ext_id)

    def worn(self):
        """입힌 테마의 기록. 없으면 None"""
        return read_json(self.rec_path(THEME))

    def records(self):
        out = {}
        d = os.path.join(ENG, "records")
        if os.path.isdir(d):
            for f in sorted(os.listdir(d)):
                if f.endswith(".json"):
                    out[f[:-5]] = read_json(os.path.join(d, f))
        return out

    def save(self, rec):
        if self.host is not None and rec is self.host.get("gone"):
            rec = self.host
        write_json(self.rec_path(rec["id"]), rec)

    def next_seq(self):
        """놓는 차례: 같은 파일을 여럿이 바꿨을 때 누가 위인가"""
        return 1 + max([r.get("seq", 0) for r in [*self.records().values(), self.worn() or {}, *self.hung().values()]] + [0])

    @staticmethod
    def slot(rec):
        """이 기록의 사본 폴더. 업데이트는 옛 판의 사본을 두고 새 폴더에 뜬다: 되돌리면 옛 기록이 제 사본을 그대로 쓴다"""
        return os.path.join(ENG, "backup", rec.get("slot") or rec["id"])

    def blob(self, rec, n):
        return os.path.join(self.slot(rec), str(n))

    @staticmethod
    def homes(ext_id):
        """확장의 설정 폴더와 상태 폴더 (규격 4.1)"""
        return [os.path.join(CONFIG, "ext", ext_id), os.path.join(STATE, "ext", ext_id)]

    def log_tail(self, ext_id, which):
        try:
            with open(os.path.join(STATE, "ext", ext_id, "log", which + ".log"), encoding="utf-8", errors="replace") as f:
                return f.read()[-2000:]
        except OSError:
            return ""

    # 우분투가 새것으로 바뀐 뒤 (규격 5.4, ADR-0052)
    def settle_in(self):
        """홈은 그대로인데 우분투가 새로 깔렸으면 기록에서 홈 밖의 것을 잊는다. 어떤 일이든 하기 전에 부른다.
        기록은 홈에 있어 남았지만 그것이 말하는 패키지와 홈 밖의 파일은 옛 우분투와 함께 없어졌다. 그대로 믿으면 새 우분투에 원래 든 패키지를
        확장이 깐 것으로 알고 지우고, 새 우분투의 파일을 옛 사본으로 덮는다. 확장은 설치 폴더가 없는 채로 남는다: 다시 깔거나 지우는 것은 사람이 고른다"""
        if os.path.exists(SETTLED):
            return
        recs = self.records()
        # 표시를 남기지 않던 엔진이 깐 우분투일 수 있다: 설치 폴더가 하나라도 있으면 그 우분투다
        # 확장이 하나도 없으면 어느 우분투의 장부인지 모른다: 주인 없이 남아 있던 이름이 새 우분투의 패키지일 수 있어 잊는다 (#167)
        if not [r for r in recs.values() if os.path.isdir(r["dir"])]:
            for rec in recs.values():
                for r in (rec, rec.get("old"), rec.get("gone")):
                    if r:
                        self.forget_outside(r)
                self.save(rec)
            pool = Pool()
            pool.pkgs, pool.conf = {}, set()
            pool.save()
            left = read_json(os.path.join(ENG, "leftovers.json"), {})
            for ext_id, x in list(left.items()):
                left[ext_id] = {k: [p for p in x.get(k, []) if under(p, HOME)] for k in ("files", "dirs")}
                if not any(left[ext_id].values()):
                    del left[ext_id]
            write_json(os.path.join(ENG, "leftovers.json"), left)
        write_json(SETTLED, {})   # 맨 뒤에: 그 전에 끊기면 처음부터 다시 한다 (여러 번 해도 같다)

    @staticmethod
    def forget_outside(rec):
        """기록 하나에서 홈 밖의 파일과 패키지를 뺀다. 홈 안의 것과 그 사본은 그대로다: 거기에는 아직 확장이 쓴 것이 있다"""
        def home(paths):
            return [p for p in paths if under(p, HOME)]
        stay = [n for n, d in enumerate(rec.get("decls", [])) if all(under(p, HOME) for p in spots(d))]
        at = {n: k for k, n in enumerate(stay)}
        rec["decls"] = [rec["decls"][n] for n in stay]   # 사본의 이름은 pre 에 있어 차례가 바뀌어도 된다
        for d in rec["decls"]:
            for k in ("made", "hadDirs"):
                if k in d:
                    d[k] = home(d[k])
        files = {p: f for p, f in rec.get("files", {}).items() if under(p, HOME) and ("decl" not in f or f["decl"] in at)}
        rec["files"] = {p: dict(f, decl=at[f["decl"]]) if "decl" in f else f for p, f in files.items()}
        for k in ("hold", "left"):
            if k in rec:
                rec[k] = {p: v for p, v in rec[k].items() if under(p, HOME)}
        for k in ("dirs", "touched", "dataMade", "heldDirs", "madeDirs"):
            if k in rec:
                rec[k] = home(rec[k])
        if "settled" in rec:
            rec["settled"] = [at[n] for n in rec["settled"] if n in at]
        rec.update(packages=[], undeclaredPackages=[])
        for k in ("before", "conf", "hand", "scan", "wanted"):   # 옛 우분투의 패키지 목록: 없으면 되돌리기가 패키지를 하나도 지우지 않는다
            rec.pop(k, None)

    # 스크립트
    def env(self, rec, action, **more):
        # POCKETOP_TZ: 확장이 연 터미널의 셸도 켜 둔 동안 바뀐 시간대를 따라가게 (guest/assets/linux/pocketop-timezone)
        keep = ("HOME", "LANG", "TZ", "POCKETOP_TZ", "POCKETOP_APP_VERSION", "POCKETOP_UBUNTU", "POCKETOP_DESKTOP_UP", "WAYLAND_DISPLAY", "XDG_RUNTIME_DIR",
                "DBUS_SESSION_BUS_ADDRESS", "DISPLAY", "XDG_CURRENT_DESKTOP", "XDG_SESSION_TYPE", "PULSE_SERVER", "TERM", "COLORTERM")
        env = {k: os.environ[k] for k in keep if k in os.environ}
        env.setdefault("HOME", HOME)
        env.setdefault("POCKETOP_DESKTOP_UP", "0")
        env.update(POCKETOP_EXT_ID=rec["id"], POCKETOP_EXT_VERSION=rec["version"], POCKETOP_EXT_DIR=rec["dir"],
                   POCKETOP_EXT_CONFIG=os.path.join(CONFIG, "ext", rec["id"]), POCKETOP_EXT_STATE=os.path.join(STATE, "ext", rec["id"]),
                   POCKETOP_API=API,
                   PATH="%s/bin:%s:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" % (rec["dir"], BIN))
        if action:   # 설치·제거·reload 스크립트에만 (규격 4.2)
            env.update(POCKETOP_ACTION=action, DEBIAN_FRONTEND="noninteractive")
        env.update({k: v for k, v in more.items() if v is not None})
        return env

    def script(self, rec, which, action, **more):
        """묶음의 스크립트를 돌린다 → None(없음) · 0 · 끝 코드 · 'timeout'"""
        name = rec["scripts"].get(which)
        if not name:
            return None
        path = os.path.join(rec["dir"], name)
        if not os.path.isfile(path):
            return None
        env = self.env(rec, action, **session(), **more)
        for d in (env["POCKETOP_EXT_CONFIG"], env["POCKETOP_EXT_STATE"] + "/log"):
            os.makedirs(d, exist_ok=True)
        with open(os.path.join(env["POCKETOP_EXT_STATE"], "log", which + ".log"), "ab") as log:
            log.write(("== %s %s %s\n" % (time.strftime("%Y-%m-%dT%H:%M:%S%z"), which, action or env.get("POCKETOP_THEME", ""))).encode())
            log.flush()
            try:
                p = subprocess.Popen([path], cwd=rec["dir"], env=env, stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                                     start_new_session=True)
            except OSError as e:
                log.write((t("실행하지 못함: %s\n", "could not run: %s\n") % e).encode())
                return 126
            self.child = p
            try:
                return p.wait(limit(which))
            except subprocess.TimeoutExpired:
                return "timeout"
            finally:
                self.kill_child()

    child = None

    def kill_child(self):
        """스크립트와 그것이 낳은 프로세스를 정리한다"""
        p, self.child = self.child, None
        if p is None:
            return
        for sig, wait in ((signal.SIGTERM, 3), (signal.SIGKILL, 3)):
            try:
                os.killpg(p.pid, sig)
            except OSError:
                break
            try:
                p.wait(wait)
            except subprocess.TimeoutExpired:
                pass
        try:
            p.wait(1)
        except subprocess.TimeoutExpired:
            pass

    def reload(self, rec, action, rollback=False, purge=None, prev=None):
        rc = self.script(rec, "reload", action, POCKETOP_ROLLBACK="1" if rollback else None, POCKETOP_PURGE=purge, POCKETOP_PREV_VERSION=prev)
        if rc not in (None, 0):
            self.note("reload-failed", exit=rc)

    # ----- 설치 -----
    def check(self, m, bundle, others, old=None, again=False, adopted=()):
        """바꾸기 전에 보는 것 (규격 5.1 의 2 가운데 게스트에서만 알 수 있는 것). old: 올리려는 확장의 지금 기록 (others 에는 없다). again: 같은 판이어도 된다.
        adopted: 이 확장이 이어받는 옛 확장들의 기록 (others 에는 없다): 그 파일은 이 확장의 것이 된다
        → (선언 [{path, real, far, mode, ifChanged, folder}], keep 인 선언 (같은 꼴), 데이터 [{path, real}])"""
        ext_id = m["id"]
        if (not isinstance(ext_id, str) or not re.fullmatch(r"[a-z0-9]+(-[a-z0-9]+)*(\.[a-z0-9]+(-[a-z0-9]+)*)?", ext_id)
                or not re.fullmatch(r"\d+\.\d+\.\d+", str(m.get("version", "")))):
            raise Reject("bad-manifest")
        if old and number(m["version"]) <= number(old["version"]) and not (again and m["version"] == old["version"]):   # 낮은 판으로는 가지 않는다 (규격 5.2)
            raise Reject("already-installed" if m["version"] == old["version"] else "older-version", version=old["version"])
        # 앱이 스키마로 이미 본 것이지만, 엔진이 이 이름으로 파일을 쓰고 돌리므로 여기서도 본다
        if [n for n in m.get("commands") or [] if not isinstance(n, str) or not re.fullmatch(r"[a-z0-9][a-z0-9._-]{0,63}", n)]:
            raise Reject("bad-manifest")
        for which in ("install", "uninstall", "reload"):
            name = m.get(which)
            if name is not None and (not isinstance(name, str) or name.startswith("/") or ".." in name.split("/")):
                raise Reject("bad-manifest")
        if [a for a in m.get("assets") or [] if not re.fullmatch(r"[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}", str(a.get("name"))) or not isinstance(a.get("size"), int)]:
            raise Reject("bad-manifest")
        perms = m.get("permissions") or {}
        # 있어도 되는 파일: 지난 제거가 남긴 이 확장의 것, 올리려는 옛 판과 이어받는 옛 확장의 것 (옛 판이 선언한 폴더 안의 것은 사람이 둔 것까지)
        leftovers = leftover(ext_id)[0] | set(self.own_files(old)).union(*(self.own_files(a) for a in adopted))
        if adopted and old:   # 이어받기는 새로 깔 때만: 옛 판의 사본과 이어받는 것의 사본 가운데 어느 것이 "설치 전" 인지 가를 수 없다
            raise Reject("usage")
        for a in adopted:
            if a["state"] != "installed":
                raise Reject("unknown-state", ext=a["id"], state=a["state"])
        gone = {a["id"] for a in adopted}
        needers = sorted(i for i, r in others.items() if self.leans(r, False) & gone)
        if needers:   # 이어받으면 옛것은 없어진다: 꼭 있어야 하는 확장이 남아 있으면 안 된다 (규격 3.4)
            raise Reject("needed-by", ids=needers)
        guest_files = set()
        if os.path.exists(GUEST_FILES):
            with open(GUEST_FILES, encoding="utf-8") as f:
                guest_files = set(f.read().split("\n"))
        decls = []
        for f in perms.get("files") or []:
            path = expand(f["path"])
            mode = f.get("mode", "own")
            if mode not in ("own", "block", "restore", "keep"):   # 모르는 방식을 아는 것처럼 다루면 남겨야 할 파일을 지운다
                raise Reject("bad-manifest")
            folder = path.endswith("/")
            real = resolved(path)
            spot = real.rstrip("/")
            # restore·block·keep 은 그 파일에 쓴다. 파일이 링크면 쓰이는 곳은 링크의 끝이다: 그 끝도 선언한 자리로 보고 같은 것을 본다
            far = os.path.realpath(spot) if mode != "own" and os.path.islink(spot) else None
            if forbidden(path) or forbidden(real) or (far and forbidden(far)):
                raise Reject("path-forbidden", path=f["path"])
            if mode == "keep" and not all(under(p, HOME) for p in (path, spot, far or spot)):   # 지워도 남는 것은 사용자의 홈에만 둘 수 있다
                raise Reject("path-forbidden", path=f["path"])
            if folder and mode != "own":
                raise Reject("mode-needs-file", path=f["path"])
            if spot in guest_files or far in guest_files:
                raise Reject("path-is-guest-file", path=f["path"])
            if mode == "own":
                # 폴더 선언이면 그 이름이 진짜 폴더여야 한다: 파일이나 링크면 남의 것이다
                strange = os.path.lexists(spot) and (os.path.islink(spot) or not os.path.isdir(spot)) if folder else os.path.isdir(spot)
                if strange or [p for p in tree(spot)[0] if p not in leftovers]:
                    raise Reject("own-exists", path=f["path"])
            elif os.path.isdir(far or spot):
                raise Reject("mode-needs-file", path=f["path"])
            decls.append(dict(path=f["path"], real=real, far=far, mode=mode, folder=folder, ifChanged=f.get("ifChanged", "keep")))
        datas = []
        for d in m.get("data") or []:
            real = resolved(expand(d))
            if forbidden(expand(d)) or forbidden(real):
                raise Reject("path-forbidden", path=d)
            datas.append(dict(path=d, real=real))
        # 겹침 (규격 6장 "같은 파일", 3.10 "data 는 files 와 겹칠 수 없다"). 데이터는 폴더일 수 있는 것으로 본다
        mine = [(s, a) for a in decls for s in spots(a)]
        for d in datas:
            if [1 for s, a in mine if clash(d["real"], True, s, a["folder"])]:
                raise Reject("path-overlap", path=d["path"], other=ext_id)
        for other_id, rec in others.items():
            for b in declared(rec):
                for sb in spots(b):
                    for s, a in mine:
                        hit = clash(s, a["folder"], sb, b["folder"])
                        stacks = (hit == "same" and a["real"].rstrip("/") == b["real"].rstrip("/")
                                  and a["mode"] == b["mode"] and a["mode"] in ("block", "restore", "keep"))
                        if hit and not stacks:
                            raise Reject("path-overlap", path=a["path"], other=other_id)
                    for d in datas:   # 남의 선언을 제 데이터라 하면 '같이 지우기' 가 남의 파일을 지운다
                        if clash(d["real"], True, sb, b["folder"]):
                            raise Reject("path-overlap", path=d["path"], other=other_id)
            for od in rec.get("data", []):
                for s, a in mine:
                    if clash(s, a["folder"], od["real"], True):
                        raise Reject("path-overlap", path=a["path"], other=other_id)
        for name in m.get("commands") or []:
            if not os.path.isfile(os.path.join(bundle, "bin", name)):
                raise Reject("command-missing", name=name)
            if [1 for o in others.values() if name in o.get("commands", [])] or name not in (old or {}).get("commands", []) and os.path.lexists(os.path.join(BIN, name)):
                raise Reject("command-exists", name=name)
            if shutil.which(name, path="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"):
                raise Reject("command-exists", name=name)
        for which in ("install", "uninstall", "reload"):
            if m.get(which) and not os.access(os.path.join(bundle, m[which]), os.X_OK):
                raise Reject("script-missing", name=m[which])
        return [d for d in decls if d["mode"] != "keep"], [d for d in decls if d["mode"] == "keep"], datas

    @staticmethod
    def manifest(bundle):
        try:
            m = read_json(os.path.join(bundle, "extension.json"), errors="strict")
        except ValueError:
            m = None
        if not isinstance(m, dict) or "id" not in m:
            raise Reject("bad-manifest")
        return m

    @staticmethod
    def own_files(old):
        """올리려는 옛 판이 만든 것으로 치는 파일 → {경로: 깔았을 때의 지문 (모르면 None)}. 선언한 폴더 안의 것은 사람이 나중에 둔 것까지"""
        out = {}
        for d in (old or {}).get("decls", []):
            if d["mode"] == "own":
                out.update(dict.fromkeys(tree(d["real"])[0]))
            elif not d.get("pre"):   # 없던 파일을 확장이 만들었다: 새 판이 own 으로 선언해도 된다
                out[d["real"]] = d.get("sha")
        for p, f in (old or {}).get("files", {}).items():
            if f["mode"] in ("own", "undeclared"):
                out[p] = None if f.get("kept") else f["sha"]
        return out

    def fits(self, items):
        """깔아 보지 않고 거절할 것만 본다: 이 차례로 깔 묶음들 (install 의 items). 묻는 동안 달라질 수 있어 install 이 다시 본다"""
        recs, out = self.records(), []
        for bundle, opts in items:
            bundle = os.path.abspath(bundle)
            m = self.manifest(bundle)
            old = recs.pop(m["id"], None)
            adopted = [recs.pop(a) for a in opts.get("adopt", []) if a in recs and a != m["id"]]
            with about(m["id"]):
                decls, keeps, datas = self.check(m, bundle, recs, old, opts.get("again"), adopted)
            recs[m["id"]] = dict(id=m["id"], version=m["version"], decls=decls, keeps=keeps, data=datas, commands=list(m.get("commands") or []))   # 뒤의 것이 이것과 겹치는지
            out.append(dict(id=m["id"], version=m["version"], **({"prev": old["version"]} if old else {})))
        return dict(extensions=out)

    # ----- 설치와 업데이트 -----
    def install(self, items):
        """items: [(묶음 폴더, {"digest": 사람이 허용한 묶음의 해시, "origin": 출처, "assets": 받아 둔 자산의 폴더, "auto": 의존으로 따라왔는가, "again": 같은 판이어도 되는가})…] 의존이 먼저다.
        요청 하나가 통째로 되거나 안 된다 (규격 5.1, 5.2): 확장마다 되돌릴 수 있는 채로 놓고(place), 다 놓이면 commit 이 한 번에 된 것으로 적는다"""
        placed = []
        self.bare([self.manifest(b)["id"] for b, _ in items] + [a for _, o in items for a in o.get("adopt", [])], "restore")
        try:
            cancellable(True)   # 여기서부터 다 놓일 때까지 그만둘 수 있다
            for bundle, opts in items:
                m = self.manifest(bundle)
                with about(m["id"]):
                    self.place(os.path.abspath(bundle), m, opts, placed)
            cancellable(False)   # 여기까지 온 그만두기는 늦었다
            # 이 줄이 끝나면 된 것이다: 그 뒤로는 되돌리지 않는다. 이어받은 옛것을 치우는 것도 이 요청의 일이다 (hand_off)
            write_json(COMMIT, dict(ids=[r["id"] for r in placed], done=[], adopt={r["id"]: r["adopt"] for r in placed if r.get("adopt")}))
        except BaseException as e:
            cancellable(False)
            self.kill_child()
            for rec in reversed(placed):
                self.rollback(rec, crashed=False)
            if isinstance(e, Reject):
                raise
            code = e.code if isinstance(e, Failed) else "cancelled" if isinstance(e, (KeyboardInterrupt, SystemExit)) else "engine-error"
            args = e.args_ if isinstance(e, Failed) else {} if code == "cancelled" else {"detail": repr(e)}
            if isinstance(e, OSError) and e.errno == errno.ENOSPC:
                code = "no-space"
            raise Failed(code, **args) from None
        die_at("committed")
        done = self.commit()
        return dict(done[-1], **({"with": done[:-1]} if done[1:] else {}))

    def place(self, bundle, m, opts, placed):
        """묶음 하나를 되돌릴 수 있는 채로 놓는다. 적어 둘 것을 다 모으면 기록을 placed 에 넣는다: 그때부터 되돌리기는 부른 쪽의 일이다"""
        others = self.records()
        seq = self.next_seq()
        old = others.pop(m["id"], None)
        adopted = [others.pop(a) for a in opts.get("adopt", []) if a in others and a != m["id"]]
        decls, keeps, datas = self.check(m, bundle, others, old, opts.get("again"), adopted)
        perms = m.get("permissions") or {}
        ext_id = m["id"]
        rec = dict(id=ext_id, version=m["version"], state="updating" if old else "installing", seq=seq,
                   dir=beside("%s/ext/%s/%s" % (OPT, ext_id, m["version"]), (old or {}).get("dir")), decls=decls, keeps=keeps, files={}, dirs=[], touched=[],
                   scripts={k: m[k] for k in ("install", "uninstall", "reload") if m.get(k)}, commands=list(m.get("commands") or []),
                   data=datas, apt=list(perms.get("apt") or []),
                   scriptPackages=list(perms.get("scriptPackages") or []), before={}, packages=[], undeclaredPackages=[],
                   # 앱이 읽는 것: 의존 풀기(규격 3.4), 출처(3.1), 자동 실행(3.9)
                   depends=list(m.get("depends") or []), conflicts=list(m.get("conflicts") or []), auto=bool((old or opts).get("auto")),
                   origin=opts.get("origin"), digest=opts.get("digest"), ubuntu=(m.get("needs") or {}).get("ubuntu", "base"),
                   services=list(m.get("services") or []), startup=list(m.get("startup") or []), actions=actions(m), notes=[])
        if adopted:   # 사람이 고른 확장을 잇는다: 의존으로 따라온 것이 아니다
            rec.update(adopt=[a["id"] for a in adopted], auto=False)
        if old:
            rec.update(old=old, slot=beside("%s+%s" % (ext_id, m["version"]), old.get("slot")))
        try:
            self.prepare(rec, old, adopted)
        except BaseException:   # 기록을 쓰기 전: 바꾼 것은 뜨다 만 사본뿐이다
            cancellable(False)
            remove_path(self.slot(rec))
            raise
        placed.append(rec)   # 적어 둘 것을 다 모았다: 이제부터의 실패는 이 기록으로 되돌린다 (다 모으기 전의 기록으로 되돌리면 사본 없는 파일을 지운다)
        self.save(rec)
        die_at("recorded")
        with self.notes_in(rec["notes"]):   # 실패하면 버려진다: 되돌린 설치의 "밝히지 않은 패키지" 는 알릴 것이 아니다
            self.do_install(rec, bundle, m, opts.get("digest"), opts.get("assets"))

    def prepare(self, rec, old, adopted=()):
        """5 적어 두기: 사본을 먼저 뜨고, 그다음에 (부른 쪽이) 기록을 쓴다 (기록이 있으면 사본도 있다)"""
        ext_id = rec["id"]
        left_files, left_dirs = leftover(ext_id)
        left_files -= kept_files(rec)
        left_dirs = [p for p in left_dirs if os.path.isdir(p) and not os.path.islink(p)]
        remove_path(self.slot(rec))
        if old:
            self.hold(rec, old)
            left_dirs += [p for p in old.get("dirs", []) if os.path.isdir(p)]
        if adopted:
            self.hold_adopted(rec, adopted)
            left_dirs += [p for a in adopted for p in a.get("dirs", []) if os.path.isdir(p)]
        was = {d["real"].rstrip("/"): d for d in (old or {}).get("decls", [])}
        heirs = self.later(old) if old else {}
        for n, d in enumerate(rec["decls"]):
            real = d["real"].rstrip("/")
            before = was.get(real)
            d["pre"] = None
            d["made"] = sorted(set(missing_parents(real)) | set(before.get("made", []) if before else [])
                               | {p for a in adopted for x in a["decls"] if x["real"].rstrip("/") == real for p in x.get("made", [])})
            if before and d["mode"] != "own":
                self.inherit(rec, n, old, before, d["real"] in heirs)
            elif d["mode"] != "own" and os.path.lexists(real) and real not in self.own_files(old):
                d["pre"] = self.keep(rec, n, real)
            # own 으로 선언한 폴더가 이미 (비어) 있었으면 그 폴더는 남의 것이다: 지울 때 치우지 않는다. 지난 제거가 남긴 이 확장의 폴더와 옛 판의 폴더는 뺀다
            d["hadDirs"] = [p for p in tree(real)[1] if p not in left_dirs] if d["mode"] == "own" else []
        if not old:
            # 지난 제거가 남긴 이 확장의 파일(사람이 고친 것)은 이번 설치가 덮어쓸 수 있다: 되돌릴 수 있게 사본을 뜬다
            rec["left"] = {}
            for k, p in enumerate(sorted(left_files)):
                if os.path.lexists(p) and (os.path.islink(p) or not os.path.isdir(p)):
                    copy_any(p, self.blob(rec, "left-%d" % k))
                    rec["left"][p] = dict(blob="left-%d" % k, sha=digest(p))
        rec["had"] = [p for p in self.homes(ext_id) if os.path.lexists(p)]   # 지난 설정·상태가 남아 있었는가: 되돌릴 때 지우지 않는다
        status = dpkg_status()
        rec["before"] = packages(status)
        rec["conf"] = sorted(n for n, (_, st) in status.items() if st == "c")   # 설정만 남아 있던 패키지: 지울 때 그 설정은 남긴다
        # 엔진이 깐 패키지 가운데 사람이 이미 제 것으로 한 것 (manual). 이번 설치가 같은 이름을 또 청하면 apt 가 manual 로 바꾸는데, 그것과 가른다
        rec["hand"] = sorted(manual() & set(Pool().pkgs))
        # 이 확장 때문에 생길 폴더: 데이터와 keep 파일의 윗폴더와, 지난 제거 때 비지 않아 남은 것
        rec["dataMade"] = sorted({p for d in rec["data"] + rec["keeps"] for p in missing_parents(d["real"])} | set(left_dirs) | set((old or {}).get("dataMade", [])))
        rec["madeDirs"] = [p for p in (OPT, OPT + "/ext", OPT + "/ext/" + ext_id, BIN, CONFIG, CONFIG + "/ext", STATE + "/ext")
                           if not os.path.lexists(p)]

    def hold(self, rec, old):
        """업데이트가 바꿀 수 있는 파일의 지금 모습을 사본으로 뜬다 → rec["hold"] {경로: keep 의 것}, rec["heldDirs"].
        새 판의 스크립트는 옛 판이 놓은 파일을 덮어쓴다. 옛 판 그대로 돌아가려면 옛 판이 설치 폴더 밖에 놓은 것이 다 있어야 한다.
        선언한 폴더 안에 있는 패키지의 파일은 뺀다: 판이 올라간 패키지의 파일을 옛것으로 덮으면 안 된다"""
        owned = dpkg_files()
        shared = {d["real"].rstrip("/") for d in rec["decls"] + old["decls"] if d["mode"] != "own"}
        mine = {p: sha for p, sha in self.own_files(old).items()
                if not (old["files"].get(p, {}).get("mode") == "undeclared" and under(p, HOME))}   # 홈에 저절로 생긴 것은 누구 것인지 모른다
        mine.update(dict.fromkeys(leftover(rec["id"])[0] - kept_files(rec)))   # 지난 판들이 남긴, 사람이 고친 파일
        rec["hold"], rec["left"] = {}, {}
        for k, p in enumerate(sorted(shared | set(mine))):
            if p in owned and p not in shared or not os.path.lexists(p) or (os.path.isdir(p) and not os.path.islink(p)):
                continue
            rec["hold"][p] = self.keep(rec, "hold-%d" % k, p)
            if p not in shared and digest(p) != mine[p]:
                rec["left"][p] = dict(blob="hold-%d" % k, sha=digest(p))   # 사람이 고쳤거나 둔 것: 새 판이 건드리지 않으면 여전히 사람의 것이다
        rec["heldDirs"] = sorted({p for d in old["decls"] if d["mode"] == "own" for p in tree(d["real"])[1]}
                                 | {p for p in old.get("dirs", []) if os.path.isdir(p)})

    def hold_adopted(self, rec, adopted):
        """이어받는 옛 확장이 놓은 파일 가운데 이 확장도 선언한 것의 지금 모습을 사본으로 뜬다 → rec["hold"] (hold 와 같은 꼴).
        새 확장의 스크립트가 덮어쓴다: 깔기가 실패하면 옛것이 놓아 둔 그대로 돌아가야 옛것이 계속 돈다.
        restore·block 의 파일은 사본을 뜨지 않는다: 옛것 위에 쌓인 것이라 설치 전 사본(pre)이 곧 지금 모습이다 (규격 6장)"""
        owned = dpkg_files()
        mine = [d for d in rec["decls"] if d["mode"] == "own"]
        rec.setdefault("hold", {})
        for a in adopted:
            for k, p in enumerate(sorted(self.own_files(a))):
                covered = [1 for d in mine if (under(p, d["real"]) if d["folder"] else p == d["real"].rstrip("/"))]
                if not covered or p in owned or p in rec["hold"] or not os.path.lexists(p) or (os.path.isdir(p) and not os.path.islink(p)):
                    continue
                rec["hold"][p] = self.keep(rec, "adopt-%s-%d" % (a["id"], k), p)
        # 새 확장의 스크립트가 지운 옛것의 폴더는 되돌릴 때 다시 만든다 (hold 의 heldDirs 와 같다)
        rec["heldDirs"] = sorted(set(rec.get("heldDirs", [])) | {p for a in adopted for d in a["decls"] if d["mode"] == "own" for p in tree(d["real"])[1]}
                                 | {p for a in adopted for p in a.get("dirs", []) if os.path.isdir(p)})

    def merge_homes(self, rec):
        """이어받는 옛 확장들의 설정·상태 폴더를 이 확장의 것에 합친다 (규격 3.1 "id"): 이미 있는 파일은 두고 없는 것만 베낀다.
        설정값(settings.json)은 항목마다 합친다. 앞에 적은 옛것이 이긴다. 앱이 새 확장의 항목에 없는 것을 버린다 (규격 3.8).
        옛 폴더는 건드리지 않는다: 깔기가 실패하면 옛것이 그대로 쓴다. 다 놓인 뒤 hand_off 가 지운다"""
        mine = self.homes(rec["id"])
        for old_id in rec.get("adopt", []):
            for src, dst in zip(self.homes(old_id), mine):
                if not os.path.isdir(src) or os.path.islink(src):
                    continue
                for top, dirs, names in os.walk(src):
                    rel = os.path.relpath(top, src)
                    if rel == "log" or rel.startswith("log/"):   # 옛것이 돈 기록이다
                        dirs[:] = []
                        continue
                    os.makedirs(os.path.join(dst, rel), exist_ok=True)
                    for name in names:
                        a, b = os.path.join(top, name), os.path.normpath(os.path.join(dst, rel, name))
                        if dst == mine[0] and rel == "." and name == "settings.json":
                            values = read_json(b, {}) if os.path.exists(b) else {}
                            theirs = read_json(a, {})
                            if isinstance(values, dict) and isinstance(theirs, dict):
                                write_json(b, dict(theirs, **values))
                        elif not os.path.lexists(b):
                            copy_any(a, b)

    def inherit(self, rec, n, old, before, stacked):
        """옛 판도 선언했던 파일의 "설치 전" (decls[n].pre): 옛 판이 깔리기 전의 것을 물려받는다. 그래야 새 판을 지울 때 처음으로 돌아간다.
        stacked: 그 위에 다른 확장이 쌓여 있다. 올린 확장이 맨 위로 가므로 지금 것이 "설치 전" 이고, 처음 것은 그 확장에 물려준다 (retire)"""
        d = rec["decls"][n]
        real, pre = d["real"].rstrip("/"), before.get("pre")
        if before["mode"] == "block" and (stacked or stamp(real) != before.get("sha")):
            # 줄 묶음 밖의 줄이 그 사이에 바뀌었다 (사람, 다른 확장): 지금 것에서 제 묶음만 뺀 것이 "설치 전" 이다
            if not os.path.lexists(real):
                return
            d["pre"] = self.keep(rec, n, real)
            end = self.blob(rec, "%s.far" % n if os.path.islink(real) else n)
            if not os.path.isfile(end):
                return
            with open(end, encoding="utf-8", errors="surrogateescape", newline="") as f:
                rest = strip_block(f.read(), rec["id"])
            if not rest and not pre and not stacked:
                d["pre"] = None   # 확장이 만든 파일이고 줄 묶음뿐이다
                return
            rewrite(end, rest)
            d["pre"]["sha"] = ("%s>%s" % (digest(self.blob(rec, n)), digest(end))) if os.path.islink(real) else digest(end)
        elif stacked:
            if os.path.lexists(real):
                d["pre"] = self.keep(rec, n, real)
        elif before["mode"] != "own" and pre:
            copy_any(self.blob(old, pre["blob"]), self.blob(rec, n))
            if os.path.lexists(self.blob(old, pre["blob"]) + ".far"):
                copy_any(self.blob(old, pre["blob"]) + ".far", self.blob(rec, n) + ".far")
            d["pre"] = dict(pre, blob=n)

    def commit(self):
        """다 놓인 확장들을 된 것으로 (commit.json). 어디서 끊겨도 다시 부르면 이어진다 → 확장마다의 결과"""
        todo = read_json(COMMIT)
        if todo is None:
            return []
        recs = self.records()
        for rec in [recs[i] for i in todo["ids"] if i in recs]:
            now = {"installing": "installed", "updating": "switching"}.get(rec["state"])
            if now:
                rec["state"] = now
                rec.pop("scan", None)
                self.save(rec)
        die_at("flipped")
        # 놓은 차례대로: 함께 올린 확장이 한 파일에 쌓여 있으면 처음 사본이 앞의 것에서 뒤의 것으로 건네진다 (hand_over)
        for i in todo["ids"][len(todo["done"]):]:
            todo["done"].append(self.finish(i))
            write_json(COMMIT, todo)
        for heir, olds in todo.get("adopt", {}).items():
            for old_id in olds:
                if old_id in self.records():   # 끊긴 뒤 다시 돌면 이미 넘긴 것은 없다
                    with self.notes_in([]):
                        done = self.remove_one(old_id, False, "restore", heir=heir)
                    todo.setdefault("adopted", []).append(done)
                    write_json(COMMIT, todo)
        for d in todo["done"]:
            mine = [a for a in todo.get("adopted", []) if a["id"] in todo.get("adopt", {}).get(d["id"], [])]
            if mine:
                d["adopted"] = mine
        remove_path(COMMIT)
        return todo["done"]

    def finish(self, ext_id):
        """놓인 확장 하나의 뒷정리 → 결과. 업데이트면 옛 판에만 있던 것을 치운다"""
        rec = self.records()[ext_id]   # 함께 깐 다른 확장의 뒷정리가 이 기록을 고쳤을 수 있다 (물려준 사본): 새로 읽는다
        touched = rec.get("touchedNow", rec["touched"])   # 이미 버린 뒤에 끊겼으면 무엇이 이번 것인지 모른다: 모두 알린다
        with self.notes_in(rec.setdefault("notes", [])):
            report = self.switch(rec) if rec["state"] == "switching" else {}
            # 되돌리는 데만 쓰던 것을 버린다. 여기서 끊겨도 깔린 것은 깔린 것이다
            try:
                for p, pre in rec.get("left", {}).items():
                    if digest(p) != pre["sha"]:   # 사람이 고쳐 남겨 둔 판을 이번 설치가 덮어썼다: 버리지 않고 치워 둔다
                        self.note("leftover-replaced", path=p, replaced=self.aside(ext_id, p, self.blob(rec, pre["blob"])))
                spare = [*rec.get("left", {}).values(), *rec.get("hold", {}).values()]
                for k in ("before", "conf", "hand", "had", "ran", "left", "hold", "heldDirs", "wanted", "notes", "touchedNow"):
                    rec.pop(k, None)
                self.save(rec)
                for pre in spare:
                    remove_path(self.blob(rec, pre["blob"]))
                    remove_path(self.blob(rec, pre["blob"]) + ".far")
                # 남긴 파일의 장부: 이 판이 선언한 것은 빠지고, 옛 판에만 있던 것 가운데 사람이 고쳐 남긴 것이 든다 (더 새 판이 다시 선언할 수 있다)
                gone = read_json(os.path.join(ENG, "leftovers.json"), {})
                stray = sorted(p for p in leftover(ext_id)[0] | {k["path"] for k in report.get("kept", []) if k["mode"] == "own" and k["why"] != "package"}
                               if p not in rec["files"] and p not in kept_files(rec) and os.path.lexists(p))
                if stray or ext_id in gone:
                    gone[ext_id] = dict(files=stray, dirs=[])
                    if not stray:
                        del gone[ext_id]
                    write_json(os.path.join(ENG, "leftovers.json"), gone)
            except OSError as e:
                self.note("cleanup-failed", detail=repr(e))
            return dict(self.result(rec, touched), **report)

    def do_install(self, rec, bundle, m, want, assets=None):
        ext_id = rec["id"]
        old = rec.get("old")
        action, prev = ("update", old["version"]) if old else ("install", None)
        # 6 설치 폴더
        remove_path(rec["dir"])
        shutil.copytree(bundle, rec["dir"], symlinks=True)
        die_at("copied")
        # 허용한 것과 깔리는 것이 같은지는 다 복사한 뒤에 본다: 앞에서 보면 그 사이에 바뀐 것을 놓친다.
        # manifest 는 복사하기 전에 읽은 것(m)으로 기록을 만들었으므로 그것도 복사된 것과 같아야 한다
        if want is not None and (bundle_digest(rec["dir"]) != want or read_json(os.path.join(rec["dir"], "extension.json")) != m):
            raise Failed("bundle-changed")
        # 자산도 같다: manifest 는 허용한 묶음의 것이니 거기 적힌 sha256 과 같은 파일이 곧 허용한 파일이다. 스크립트는 다 놓인 뒤에만 돈다
        if m.get("assets"):
            if os.path.lexists(rec["dir"] + "/assets"):   # 묶음에 둘 수 없는 이름이다 (규격 2장)
                raise Failed("bad-manifest")
            os.mkdir(rec["dir"] + "/assets")
            for a in m["assets"]:
                if not copy_asset(os.path.join(assets or "", a["name"]), os.path.join(rec["dir"], "assets", a["name"]), a["size"], a["sha256"]):
                    raise Failed("asset-changed", name=a["name"])
            die_at("assets")
        rec["checked"] = True   # 이제부터 이 폴더의 스크립트를 돌려도 된다 (rollback 의 reload 도 이것을 본다)
        self.save(rec)
        die_at("checked")
        self.merge_homes(rec)   # 스크립트가 옛것의 설정을 읽게. 되돌리면 이번에 생긴 폴더라 통째로 지운다 (rec["had"])
        # 7 apt: 엔진이 깐다. 아무것도 지우지 않게 --no-remove
        if rec["apt"]:
            if [n for n, (_, st) in dpkg_status().items() if st not in "inc"]:
                dpkg_configure()   # 앞의 일이 반쯤 깔아 둔 것이 있으면 이 확장의 apt 까지 실패한다
            rc, out = apt("install", "--no-remove", *rec["apt"])
            die_at("apt")
            if rc != 0:
                raise Failed("apt-failed", packages=rec["apt"], log=out[-2000:])
        # 8 스크립트: 앞뒤로 게스트를 훑어 선언 밖에 쓴 것을 찾는다
        if rec["scripts"].get("install"):
            skip = SCAN_SKIP + (rec["dir"],)
            pkgs1, files1, walls = packages(), scan(skip), desk_walls(layout_text(LAYOUT))
            rec["ran"] = True   # 이제부터는 선언 밖에 무엇이 쓰였을지 모른다
            self.save(rec)
            try:
                rc = self.script(rec, "install", action, POCKETOP_PREV_VERSION=prev)
            finally:   # 그만두기로 나갈 때도 훑어 둔다: 되돌릴 때 선언 밖에 생긴 것을 치울 수 있게
                die_at("script")
                files2 = scan(skip)
                new_paths = sorted(p for p in files2 if p not in files1)
                touched = sorted(p for p in files2 if p in files1 and files2[p] != files1[p] and (os.path.islink(p) or not os.path.isdir(p)))
                # dpkg: 스크립트가 패키지를 건드렸는가. 아직 모르는 동안은 건드린 것으로 둔다 (패키지의 스크립트가 쓰는 자리를 지우지 않는 쪽)
                rec["scan"] = dict(new=new_paths, touched=touched, dpkg=True)
                self.save(rec)
                pkgs2 = packages()
                rec["scan"]["dpkg"] = pkgs1 != pkgs2
                self.save(rec)
            if rc != 0:   # 스크립트가 패키지를 지우고 실패했으면 되돌리기가 그 패키지를 다시 깐다 (rollback_packages)
                raise Failed("script-timeout" if rc == "timeout" else "script-failed", script="install", exit=rc,
                             log=self.log_tail(ext_id, "install"))
            self.check_packages(pkgs1, pkgs2)
            mine = {n: {h: v for h, v in w.items() if not h or v != walls.get(n, {}).get(h)} for n, w in desk_walls(layout_text(LAYOUT)).items() if w != walls.get(n)}
            for d in rec["decls"]:
                if d["real"] == LAYOUT and mine:
                    d["walls"] = [mine]   # 이 확장이 건 배경화면: 지울 때 이것만 되돌린다 (carry_wallpaper)
        if not old:
            self.reload(rec, "install")   # 업데이트는 옛 판의 것을 치운 뒤다 (switch)
        # 9 기록
        self.record_files(rec)
        self.record_packages(rec)
        if not old:
            self.offer_commands(rec)   # 업데이트는 새 판으로 바꿀 때다: 그 전까지 명령은 옛 판의 것이다 (switch)
        self.save(rec)
        die_at("commands")

    def offer_commands(self, rec):
        """명령 내놓기 (규격 4.1, 4.2: 사용자의 셸에서 쳐도 확장의 환경이 채워진다)"""
        for name in rec["commands"]:
            os.makedirs(BIN, exist_ok=True)
            with open(os.path.join(BIN, name), "w", encoding="utf-8") as f:
                f.write("#!/bin/sh\n# Written by the Pocketop extension engine: a command of the extension named below\n%s" % command_mark(rec["id"]))
                # 부른 확장을 남긴다: 아래에서 id 를 제 것으로 바꾸고 exec 하면 앱이 조상에서 찾지 못한다 (guest/GuestCaller)
                f.write("""case " %s ${POCKETOP_EXT_BY:-} " in *" ${POCKETOP_EXT_ID:-%s} "*) ;; *) export POCKETOP_EXT_BY="${POCKETOP_EXT_BY:+$POCKETOP_EXT_BY }$POCKETOP_EXT_ID" ;; esac\n""" % (rec["id"], rec["id"]))
                for k in ("POCKETOP_EXT_ID", "POCKETOP_EXT_VERSION", "POCKETOP_EXT_DIR", "POCKETOP_EXT_CONFIG", "POCKETOP_EXT_STATE", "POCKETOP_API"):
                    f.write("export %s='%s'\n" % (k, self.env(rec, "")[k]))
                f.write("exec '%s/bin/%s' \"$@\"\n" % (rec["dir"], name))
            os.chmod(os.path.join(BIN, name), 0o755)

    @staticmethod
    def harmed(before, after):
        """스크립트가 하면 안 되는 것 (규격 3.10, 5.1) → (사라진 패키지, 낮은 판이 된 패키지, 판이 바뀐 보호 패키지)"""
        guard = protected()
        gone = sorted(n for n in before if n not in after)
        changed = sorted(n for n in before if n in after and before[n] != after[n])
        lowered = [n for n in changed if run(["dpkg", "--compare-versions", after[n], "lt", before[n]]).returncode == 0]
        return gone, lowered, [n for n in changed if n in guard and n not in lowered]

    def check_packages(self, before, after):
        """스크립트가 패키지를 지웠거나 낮췄거나 보호 패키지를 바꿨으면 설치는 실패다. 그 패키지는 되돌리기가 다시 깐다 (rollback_packages)"""
        gone, lowered, guarded = self.harmed(before, after)
        if gone:
            raise Failed("package-removed", packages=gone)
        if lowered:
            raise Failed("package-downgraded", packages=lowered)
        if guarded:
            raise Failed("protected-changed", packages=guarded)

    def keep(self, rec, n, path):
        """설치 전 사본을 뜬다 → 기록에 적을 것 {blob, sha, far}. 링크면 링크와, 그 끝에 파일이 있으면 그 내용까지 (<n>.far)"""
        blob = self.blob(rec, n)
        copy_any(path, blob)
        remove_path(blob + ".far")
        pre = dict(blob=n, sha=stamp(path))
        if os.path.islink(path):
            pre["far"] = os.path.realpath(path)
            if os.path.isfile(pre["far"]):
                shutil.copy2(pre["far"], blob + ".far")
        return pre

    def restore(self, blob, pre, path, owned):
        """설치 전 사본을 제자리에. 링크였으면 그 끝의 내용까지: 끝이 없던 링크면 설치가 그 끝에 만든 파일을 지운다"""
        if digest(path) != digest(blob) or not os.path.lexists(blob):
            put_back(blob, path)
        far = pre.get("far")
        if far and os.path.lexists(blob + ".far"):
            if digest(far) != digest(blob + ".far"):
                put_back(blob + ".far", far)
        elif far:
            why = erase(far, owned)
            if why:
                raise Unsure(why)

    def counts(self, rec):
        """선언 밖에 쓴 것으로 세는 경로인가를 답하는 함수 (규격 5.1 "세지 않는 것"). 패키지의 파일인지는 따로 본다 (dpkg_files)"""
        mine = [s for d in declared(rec) for s in [d["real"]] + spots(d)[1:]] + self.homes(rec["id"]) + [d["real"] for d in rec["data"]]
        noisy = (rec.get("scan") or {}).get("dpkg")
        return lambda p: not any(under(p, x) for x in mine) and not SELF_WRITTEN.match(p) and not (noisy and DPKG_NOISE.match(p))

    def strays(self, rec, owned):
        """스크립트 동안 선언 밖에 새로 생긴 경로 가운데 확장의 것으로 치는 것 → [(경로, 홈 아래인가, 폴더인가)].
        기록(제거 때 지울 것)과 되돌리기(바로 지울 것)가 같은 눈으로 가른다. 패키지의 파일은 치지 않는다"""
        counts = self.counts(rec)
        return [(p, under(p, HOME), os.path.isdir(p) and not os.path.islink(p))
                for p in (rec.get("scan") or {}).get("new", []) if counts(p) and p not in owned and os.path.lexists(p)]

    def touched(self, rec, owned):
        """스크립트가 선언 밖에서 고친, 이미 있던 파일 (규격 5.1: 사본이 없어 되돌리지 못하고 알리기만 한다). 패키지의 파일은 이렇게 가른다:
        이 설치로 깔리거나 판이 바뀐 패키지의 것이면 dpkg 가 쓴 것이다 → 내용이 패키지의 것과 다를 때만 센다. 그대로인 패키지의 것이면 스크립트가 고친 것이다"""
        scanned = rec.get("scan") or {}
        counts, now, before = self.counts(rec), packages(), rec.get("before") or {}
        moved = {n for n in now if before.get(n) != now[n]}
        mine = [p for p in scanned.get("new", []) + scanned.get("touched", []) if p in owned and counts(p)]
        altered, pkgs = set(), sorted({owned[p] for p in mine if owned[p].split(":")[0] in moved})
        if pkgs:
            place = Places()
            for line in run(["dpkg", "--verify", *pkgs]).stdout.splitlines():   # "??5?????? c /경로": 5 는 내용이 패키지의 것과 다르다
                if "5" in line.split(" ", 1)[0] and " /" in line:
                    altered.add(place.of(line[line.index(" /") + 1:]))
        out = {p for p in scanned.get("touched", []) if p not in owned and counts(p)}
        return out | {p for p in mine if owned[p].split(":")[0] not in moved or p in altered}

    @staticmethod
    def told_touched(rec):
        """설치 때 적어 둔 touched. 앞 판의 엔진이 저절로 쓰이는 자리까지 적어 둔 기록이 있다 (#169)"""
        return [p for p in rec.get("touched", []) if not SELF_WRITTEN.match(p)]

    def record_files(self, rec):
        """선언한 경로에 생긴 파일과 지문, 선언 밖에 새로 생긴 파일. 패키지의 파일은 어디에 있든 적지 않는다"""
        owned = dpkg_files()
        left, held, old = rec.get("left") or {}, rec.get("hold") or {}, rec.get("old") or {}
        was = {d["real"].rstrip("/"): d.get("sha") for d in old.get("decls", []) if d["mode"] != "own"}
        files, dirs = {}, []
        for n, d in enumerate(rec["decls"]):
            real = d["real"].rstrip("/")
            if d["mode"] == "own":
                fs, ds = tree(real)
                dirs += [p for p in ds if p not in d.get("hadDirs", [])]
                for p in fs:
                    if p not in owned:
                        files[p] = dict(mode="own", sha=digest(p), decl=n)
                        if p in left and left[p]["sha"] == files[p]["sha"]:
                            files[p]["kept"] = True   # 지난 제거가 남긴 파일을 이번 설치가 건드리지 않았다: 여전히 사람이 고친 판이라 지울 때 남긴다
            elif os.path.lexists(real):
                files[real] = dict(mode=d["mode"], sha=stamp(real), decl=n)
            if real == LAYOUT:   # 옛 판이 건 배경화면도 이 확장의 것이다
                d["walls"] = [w for o in old.get("decls", []) if o["real"] == LAYOUT for w in o.get("walls", [])] + d.get("walls", [])
            d["sha"] = stamp(real)
            if real in was and real in held and held[real]["sha"] == d["sha"]:
                d["sha"] = was[real]   # 새 판이 건드리지 않았다: 사람이 고쳐 둔 것이면 여전히 "설치 뒤에 바뀐 것" 이다
            dirs += d.get("made", [])
        for p, _, folder in self.strays(rec, owned):
            if folder:
                dirs.append(p)
            elif p not in files:
                files[p] = dict(mode="undeclared", sha=digest(p))
        # 옛 판이 선언 밖에 쓴 것은 새 판이 다시 썼는지 쓰지 않았는지 알 수 없다: 이어받아 이 확장을 지울 때 치운다
        carried = {p: f for p, f in old.get("files", {}).items() if f["mode"] == "undeclared" and not SELF_WRITTEN.match(p) and p not in files and p not in owned
                   and p not in kept_files(rec) and os.path.lexists(p)}
        again = set((rec.get("scan") or {}).get("touched", []))
        for p, f in carried.items():
            files[p] = dict(f, sha=digest(p)) if p in again else f
        # touched 는 지울 때 알릴 것 전부라 옛 판의 것을 이어받는다. 설치의 결과에는 이번에 고친 것만 싣는다 (touchedNow):
        # 기록은 홈에 있어, 우분투를 다시 깐 뒤에 그대로인 파일까지 방금 바꾼 것으로 알렸다 (#167)
        now = self.touched(rec, owned) - set(carried) - kept_files(rec)
        rec["touchedNow"] = sorted(now)
        rec["touched"] = sorted(now | set(self.told_touched(old)) - set(carried) - kept_files(rec))
        rec["files"], rec["dirs"] = files, sorted(p for p in set(dirs) if p not in owned)

    def record_packages(self, rec):
        """이 설치로 생긴 패키지를 적고, 엔진이 깐 것으로 표시한다 (ADR-0036)"""
        now, before = packages(), rec["before"]
        new = sorted(n for n in now if n not in before)
        self.pool = self.pool or Pool()
        hand = manual()
        asked = set(rec["apt"]) | set(rec["scriptPackages"])
        fresh = [n for n in new if n in hand and n not in asked]   # 따라온 것(auto)은 밝힐 것이 아니다
        # 옛 판이 밝히지 않고 깐 것을 새 판의 스크립트가 있는 것을 보고 다시 깔지 않았을 수 있다: 이어받는다
        rec["undeclaredPackages"] = sorted(set(fresh) | {n for n in (rec.get("old") or {}).get("undeclaredPackages", []) if n in now and n not in asked})
        for n in fresh:
            self.note("undeclared-package", name=n)
        flipped = self.flipped(rec, hand)
        if new or flipped:
            run(["apt-mark", "auto", *new, *flipped])
        rec["wanted"] = sorted(asked | set(new) | set(flipped))   # 이 판이 쓰는 것이 확실한 이름. 업데이트가 옛 판만 쓰던 것을 가릴 때 본다
        for n in new:
            self.pool.pkgs.setdefault(n, [])
            if rec["id"] not in self.pool.pkgs[n]:
                self.pool.pkgs[n].append(rec["id"])
        self.pool.conf |= set(new) & set(rec.get("conf", []))
        for n in asked | set(flipped):   # 다른 확장이 먼저 깐 패키지를 이 확장도 청했다 (선언했거나, 스크립트가 apt 로): 둘 다의 것이다 (규격 5.3)
            if n in self.pool.pkgs and rec["id"] not in self.pool.pkgs[n]:
                self.pool.pkgs[n].append(rec["id"])
        # 이 확장이 기대는 것 가운데 주인이 비어 있던 것의 주인이 된다 (#167): 지우지 못해 남았던 것은 다시 깔 때 새것이 아니다.
        # 사람의 것(manual)과 데스크탑의 것은 그대로 둔다. 바로 위에서 auto 로 바꾼 것은 이 설치의 apt 가 바꿔 놓았던 것이다
        lost = {n for n, owners in self.pool.pkgs.items() if not owners and (n not in hand or n in flipped)}
        for n in lost & Needs().under(asked | set(new), desktop()) if lost else ():
            self.pool.pkgs[n].append(rec["id"])
        rec["packages"] = sorted(n for n, owners in self.pool.pkgs.items() if rec["id"] in owners)
        self.pool.save()

    def flipped(self, rec, hand):
        """엔진이 깐 패키지인데 이번 설치 동안 manual 로 바뀐 것: 이 설치의 apt 가 바꾼 것이라 auto 로 되돌린다"""
        return sorted(n for n in self.pool.pkgs if n in hand and n not in rec.get("hand", []))

    def drop_commands(self, rec):
        """내놓은 명령을 지운다. 엔진이 이 확장의 것이라고 써 둔 파일만: 같은 이름의 남의 명령은 설치 전에 거절했지만 그 뒤는 모른다"""
        for name in rec["commands"]:
            p = os.path.join(BIN, name)
            if os.path.isfile(p) and not os.path.islink(p):
                with open(p, encoding="utf-8", errors="replace") as f:
                    ours = command_mark(rec["id"]) in f.read(400)
                if ours:
                    os.unlink(p)

    def rollback(self, rec, crashed):
        """깔기 전으로 (규격 5.1 "실패하면", "끊기면"), 업데이트면 옛 판 그대로 (5.2). 여러 번 해도 같은 결과다"""
        ext_id, old = rec["id"], rec.get("old")
        held = rec.get("hold") or {}
        if not old:
            self.drop_commands(rec)
        # 패키지부터: 지우지 못한 패키지와 판만 올라간 패키지의 파일은 그 뒤에도 dpkg 의 목록에 있어, 아래에서 건드리지 않는다
        self.rollback_packages(rec, crashed)
        owned = dpkg_files()
        made = list(rec.get("dirs", []))
        keep = leftover(ext_id)[0]

        def drop(path):   # 패키지의 파일이라 남긴 것은 알리지 않는다: 남은 패키지는 rollback_packages 가 이름으로 알렸다
            why = erase(path, owned)
            if why not in (None, "package"):
                self.note("file-left", path=path, why=why)

        def back_to(pre, path, mark):
            blob = self.blob(rec, pre["blob"])
            try:
                if mark(path) != pre["sha"]:
                    self.restore(blob, pre, path, owned)
            except (OSError, Unsure) as e:   # 되돌리지 못했다: 설치 전 사본을 버리지 않고 치워 둔다. 사본이 없으면(지난 되돌리기가 버린 뒤 끊김) 알리기만
                self.note("file-failed", path=path, detail=repr(e), **({"original": self.aside_blob(ext_id, path, blob, pre)} if os.path.lexists(blob) else {}))

        for d in rec["decls"]:
            real = d["real"].rstrip("/")
            made += d.get("made", [])
            if d["mode"] == "own":
                fs, ds = tree(real)
                for p in fs:
                    if p not in keep and p not in held:
                        drop(p)
                made += [p for p in ds if p not in d.get("hadDirs", [])]
            elif real in held:
                pass   # 아래에서
            elif d.get("pre") and not old:
                back_to(d["pre"], real, stamp)
            else:   # 없던 파일이다. 올리는 중이면 pre 는 옛 판이 깔리기 전의 것이라 여기서 쓰지 않는다
                drop(real)
        for p, pre in held.items():   # 옛 판이 놓아 둔 그대로 (사람이 고친 것도 그대로)
            back_to(pre, p, stamp)
        for p, pre in ({} if old else rec.get("left") or {}).items():   # 지난 제거가 남긴 파일을 이번 설치가 덮어썼으면 그때 것으로
            back_to(pre, p, digest)
        # 선언 밖에 새로 생긴 파일: 방금 훑은 것이 있을 때만, 홈 밖의 것만 지운다 (홈은 사람과 데스크탑이 같이 쓴다, ADR-0036)
        if rec.get("scan") and not crashed:
            for p, home, folder in sorted(self.strays(rec, owned), key=lambda x: len(x[0]), reverse=True):
                if home and p not in rec.get("dataMade", []):   # 데이터나 keep 파일의 윗폴더는 선언을 따라 생긴 것이다
                    self.note("undeclared-left", path=p)
                elif folder:
                    made.append(p)
                else:
                    drop(p)
            for p in sorted(self.touched(rec, owned)):
                self.note("undeclared-touched", path=p)
        elif rec.get("ran"):   # 스크립트는 돌았는데 훑은 것이 없거나(그 사이에 죽음), 끊긴 뒤라 사람이 한 일과 가를 수 없다
            self.note("undeclared-unknown")
        stay = rec.get("heldDirs", [])
        for p in stay:   # 새 판의 스크립트가 지운 폴더
            if not os.path.lexists(p):
                os.makedirs(p, exist_ok=True)
        prune_dirs([p for p in made if p not in stay], owned)
        # 허용한 묶음인지 확인하기 전에 실패했거나 끊겼으면 그 폴더에 무엇이 있는지 모른다: 하나도 돌리지 않고 지우기만 한다 (ADR-0041 결정 5)
        if not old and rec.get("checked") and os.path.isdir(rec["dir"]):
            self.reload(rec, "install", rollback=True)
        remove_path(rec["dir"])
        if old:   # 옛 판은 허용받아 깔려 있던 것이고 그 폴더는 건드리지 않았다: 그 reload 로 떠 있는 프로그램에 되돌린 설정을 다시 읽힌다
            if rec.get("checked"):
                self.reload(old, "update", rollback=True, prev=old["version"])
            self.save(old)   # 옛 기록이 다시 이 확장의 기록이다. 여기까지 왔으면 되돌리기는 끝났다
            remove_path(self.slot(rec))
            prune_dirs(rec.get("madeDirs", []))   # 우분투가 새로 깔려 옛 판의 설치 폴더도 없던 때
            return
        remove_path(self.slot(rec))
        # 확장의 설정·상태 폴더: 이번 설치로 생긴 것이면 통째로, 지난 설치의 것이 남아 있었으면 그대로 둔다 (그 안에서 무엇이 바뀌었는지는 모른다)
        for d in self.homes(ext_id):
            if d not in rec.get("had", []):
                remove_path(d)
        prune_dirs(rec.get("madeDirs", []))
        remove_path(self.rec_path(ext_id))

    def rollback_packages(self, rec, crashed):
        """되돌리기의 패키지 쪽: 깔기 전에 없던 것 가운데 선언했거나 따라온 것(auto)을 지운다. 끊긴 뒤에는 그 사이 사람이 깐 것일 수 있는 나머지를 남긴다"""
        ext_id = rec["id"]
        dpkg_configure()
        before, now = rec.get("before"), packages()
        self.pool = self.pool or Pool()
        if before is None:   # 깔기 전 목록이 없으면 무엇이 새것인지 모른다: 하나도 지우지 않는다 (없는 목록과 견주면 모든 패키지가 새것이 된다)
            self.note("packages-unknown")
            before = now
        elif not crashed:
            # 이 설치의 스크립트가 지웠거나 판을 낮춘 패키지를 다시 깐다 (스크립트가 실패했거나 그만둔 때에도). 끊긴 뒤에는 사람이 지운 것과 가를 수 없어 하지 않는다
            gone, lowered, guarded = self.harmed(before, now)
            if gone or lowered or guarded:
                names = gone + lowered + guarded
                rc, _ = apt("install", "--allow-downgrades", "--no-remove", *["%s=%s" % (n, before[n]) for n in names])
                now = packages()
                bad = [n for n in names if now.get(n) != before[n]]
                if [n for n in names if n not in bad]:
                    self.note("package-restored", packages=[n for n in names if n not in bad])
                if rc != 0 or bad:
                    self.note("package-restore-failed", packages=bad or names)
        new = [n for n in now if n not in before and not [o for o in self.pool.pkgs.get(n, []) if o != ext_id]]
        hand = manual()
        back = [n for n in self.flipped(rec, hand) if n in before]
        if back:
            run(["apt-mark", "auto", *back])
        if crashed:
            asked = set(rec["apt"]) | set(rec["scriptPackages"])
            for n in [n for n in new if n in hand and n not in asked]:
                self.note("package-left", name=n, why="maybe-user")
            new = [n for n in new if n not in hand or n in asked]
        # 끊기지 않았으면 그 사이에 깔 수 있는 것은 이 설치뿐이다. 끊긴 뒤에 데스크탑이 깔렸으면 청한 이름도 누가 깔았는지 모른다: 하나도 지우지 않는다
        # new 만 보면 놓친다: 팩의 것은 manual 이라 위에서 이미 빠졌고, pocketop-desktop-install 이 따로 까는 것(pulseaudio)은 desktop() 에 없다
        theirs = desktop() if crashed else set()
        if theirs & (set(now) - set(before)):
            theirs = set(new)
        # 사람이 전부터 쓰던 프로그램은 이 확장의 것 없이도 돌던 것이다. 끊긴 사이에 깐 것이 추천하는 것만 남긴다
        people = {n for n in hand if crashed and n not in before and n not in asked}
        stuck = [n for n, why in self.purge(new, ours=new, conf=rec.get("conf", []), theirs=theirs, people=people).items() if why in ("apt-failed", "needed", "recommended")]
        if stuck:   # 지금 못 지운 것은 주인 없는 것으로 장부에 둔다: 다음 제거 때 다시 지워 본다
            run(["apt-mark", "auto", *stuck])
            for n in stuck:
                self.pool.pkgs.setdefault(n, [])
            self.pool.conf |= set(stuck) & set(rec.get("conf", []))
        now = packages()
        for n in list(self.pool.pkgs):
            self.pool.pkgs[n] = [o for o in self.pool.pkgs[n] if o != ext_id]
            if not self.pool.pkgs[n] and n not in now:
                del self.pool.pkgs[n]
        for n in (rec.get("old") or {}).get("packages", []):   # 옛 판의 것은 다시 옛 판의 것이다
            if n in now:
                self.pool.pkgs.setdefault(n, []).append(ext_id)
        self.pool.save()

    def purge(self, names, ours=(), conf=(), theirs=(), people=None, tell=lambda name, why: True):
        """names 를 설정까지 지운다. 기록 밖의 패키지를 끌고 가는 것, 사람이 따로 깐 것, 묶어 둔 것(hold), 보호 목록은 남긴다 → 남긴 것 {이름: 까닭}.
        ours: manual 표시가 있어도 엔진의 것으로 보는 이름 (되돌릴 때: 아직 auto 로 바꾸기 전이다). theirs: 데스크탑의 것 (desktop).
        people: 사람이 깐 프로그램. 이것이 추천하는 것도 남긴다: 확장이 먼저 들여 둔 것이라 apt 가 따로 깔지 않았을 뿐이다 (없으면 manual 가운데 데스크탑의 것이 아닌 것).
        tell: 남긴 것을 알릴 것인가. conf (와 장부의 conf): 엔진이 깔기 전에 설정만 남아 있던 이름. 그 설정은 사람이 남겨 둔 것이라 다시 설정만 남은 상태로 돌린다"""
        kept = {}
        now, hand, guard = packages(), manual(), protected()
        held = set(ask(["apt-mark", "showhold"]).split())   # 하나만 섞여도 apt 가 모두 거절한다
        want = set()
        for n in names:
            if n not in now:
                continue
            if n in guard:
                kept[n] = "protected"
            elif n in hand and n not in ours:
                kept[n] = "user-installed"
            elif n in theirs:
                kept[n] = "desktop"
            elif n in held:
                kept[n] = "held"
            else:
                want.add(n)
        if want:
            dpkg_configure()   # 지난번에 지우다 끊겼으면 미리 돌려 보기부터 막힌다
            # 밖의 것이 기대는 것을 먼저 뺀다: 그런 것이 하나라도 섞이면 상관없는 것까지 apt 가 거절할 수 있다 (#167). 수백 개를 하나씩 돌려 보지 않아도 된다
            needs, more = Needs(), True
            while more:
                needed = needs.held_up(want)
                kept.update(dict.fromkeys(needed, "needed"))
                want -= needed
                more = needs.liked(hand - set(theirs) if people is None else people, want, {*theirs, *want, *self.pool.pkgs})
                kept.update(dict.fromkeys(more, "recommended"))
                want -= more
        while want:
            gone = would_remove(want)
            if gone is not None and gone <= want:
                break
            # 하나씩 돌려 보아 밖의 것을 끌고 가는 패키지를 뺀다. 뺀 것에 기대던 것은 다음 바퀴에서 빠진다
            drop = {n for n in want if not ((would_remove({n}) or {""}) <= want)} or set(want)
            for n in drop:
                kept[n] = "needed" if gone is not None else "apt-failed"
            want -= drop
        if want:
            soft = {n for n in want if n in conf or n in self.pool.conf}
            # apt 는 Protected 표시가 있는 것(systemd-sysv)이 하나만 섞여도 모두 거절한다 (#167). 깔기 전부터 있던 것은 위에서 다 뺐다
            rc, out = apt("remove" if soft else "purge", "--allow-remove-essential", *sorted(want))
            if rc == 0 and want - soft and soft:
                rc, out = apt("purge", "--allow-remove-essential", *sorted(want - soft))
            if rc != 0:
                left = [n for n in want if n in packages()]
                for n in left:
                    kept[n] = "apt-failed"
                if [n for n in left if tell(n, "apt-failed")]:
                    self.note("package-remove-failed", packages=[n for n in left if tell(n, "apt-failed")], log=out[-2000:])
        for n, why in sorted(kept.items()):
            if tell(n, why):
                self.note("package-left", name=n, why=why)
        return kept

    # ----- 새 판으로 바꾸기 -----
    def switch(self, rec):
        """업데이트의 뒤 토막 (규격 5.2 의 5): 옛 판에만 있던 것을 제거 규칙대로 치우고 새 판으로 바꾼다 → 결과에 더할 {kept, restored, prev}.
        새 판은 이미 다 놓였다. 제거처럼 멈추지 않고, 끊기면 recover 가 이어서 끝낸다"""
        old, done = rec["old"], rec.setdefault("done", [])
        self.host = rec
        try:
            if "gone" not in rec:
                rec["gone"] = self.retired(rec, old)
                self.save(rec)
            gone = rec["gone"]
            report = gone["report"]
            step = self.stepper(rec, done, "switch-")
            step("hand-over", lambda: self.hand_over(rec, old))
            step("files", lambda: self.remove_files(gone, report))
            step("packages", lambda: self.retire_packages(rec, old))

            def commands():
                self.drop_commands(dict(old, commands=[n for n in old["commands"] if n not in rec["commands"]]))
                self.offer_commands(rec)
            step("commands", commands)
            step("edits", lambda: self.put_edits_aside(rec, old))
            step("reload", lambda: self.reload(rec, "update", prev=old["version"]))
            self.account(gone, report)   # 되돌리지 못한 선언의 사본을 치워 두고 옛 사본 폴더를 지운다
            remove_path(old["dir"])
            rec["dirs"] = sorted(set(rec["dirs"]) | {p for p in old.get("dirs", []) if os.path.isdir(p)})
            for k in ("old", "gone", "done", "checked"):
                rec.pop(k, None)
            rec["state"] = "installed"
            self.save(rec)
        finally:
            self.host = None
        return dict(kept=report["kept"], restored=report["restored"], replacedDays=REPLACED_DAYS, prev=old["version"])

    @staticmethod
    def retired(rec, old):
        """옛 기록에서 새 판이 이어 쓰지 않는 것만 남긴 기록: 제거의 단계가 이것을 치운다. 선언의 차례는 그대로다 (사본의 이름이 차례다).
        taken: 새 판의 파일. 옛 판이 선언한 폴더 안에 있어도 남긴 파일이 아니다"""
        now = {d["real"].rstrip("/") for d in declared(rec)}

        def covered(path):   # 새 판이 선언한 자리인가
            return [1 for d in rec["decls"] if d["mode"] == "own" and d["folder"] and under(path, d["real"])] or path.rstrip("/") in now
        decls, settled = [], []
        for n, d in enumerate(old["decls"]):
            if covered(d["real"]):
                d = dict(d, folder=False, made=[])
                settled.append(n)
            decls.append(d)
        files = {p: f for p, f in old["files"].items() if f["mode"] == "own" and p not in rec["files"] and not covered(p)}
        dirs = [p for p in old.get("dirs", []) if p not in rec["dirs"] and not covered(p)]
        # 물어야 하는 파일(ifChanged: restore)도 묻지 않고 되돌리고, 바뀌어 있던 판은 치워 둔다 (규격 5.2)
        return dict(id=old["id"], version=old["version"], seq=old.get("seq", 0), slot=old.get("slot"), dir=old["dir"], decls=decls, files=files, dirs=dirs,
                    settled=settled, taken=sorted(kept_files(rec) | set(rec["files"])), changedChoice="restore", report=dict(kept=[], restored=[], removed=[]))

    def hand_over(self, rec, old):
        """두 판이 모두 선언한 파일 위에 다른 확장이 쌓여 있으면 그 확장에 처음 사본을 물려준다 (규격 6장). 올린 확장은 맨 위로 갔다 (inherit).
        그 확장도 같은 요청에서 이 확장보다 나중에 올라갔으면 물려받을 것은 그 옛 판이다: 제 차례에 그것을 다시 건넨다"""
        now = {d["real"].rstrip("/") for d in rec["decls"] if d["mode"] != "own"}
        hosts = {r["id"]: r for r in [*self.records().values(), *filter(None, [self.worn()])] if r["id"] != rec["id"]}
        stack = sorted((h["old"] if h.get("old") and h["seq"] > rec["seq"] else h for h in hosts.values()), key=lambda h: h.get("seq", 0))
        for n, d in enumerate(old["decls"]):
            if d["mode"] != "own" and d["real"].rstrip("/") in now:
                above = [h for h in stack if old.get("seq", 0) < h.get("seq", 0) < rec["seq"] and [1 for x in h["decls"] if (x["real"], x["mode"]) == (d["real"], d["mode"])]]
                if above:
                    self.bequeath(old, n, above[0], hosts[above[0]["id"]])

    def retire_packages(self, rec, old):
        """옛 판만 쓰던 패키지에서 손을 떼고, 다른 확장도 쓰지 않으면 지운다. 새 판이 쓰는 패키지가 기대는 것은 계속 이 확장의 것이다"""
        ext_id = rec["id"]
        self.pool = Pool()
        sure = set(rec.get("wanted", [])) | set(rec["undeclaredPackages"])
        now, hand = packages(), manual()
        alone = []
        for n in old["packages"]:
            owners = self.pool.pkgs.get(n, [])
            if ext_id not in owners or n in sure:
                continue
            if n not in now:
                del self.pool.pkgs[n]
            elif n in hand:   # 사람이 따로 깔았다: 이제 그 사람의 것이다
                self.note("package-left", name=n, why="user-installed")
                del self.pool.pkgs[n]
            elif len(owners) == 1:
                alone.append(n)
            elif not (would_remove({n}) or sure) & sure:
                owners.remove(ext_id)
        self.pool.save()
        kept = self.purge(alone, theirs=desktop(), tell=lambda n, why: why not in ("needed", "recommended", "desktop"))
        now = packages()
        for n in alone:
            if n not in now:
                del self.pool.pkgs[n]
            elif kept.get(n) not in ("needed", "recommended", "desktop"):
                self.pool.pkgs[n] = []   # 못 지웠다: 주인 없이 두어 다음 제거 때 다시 지워 본다
        self.pool.save()
        rec["packages"] = sorted(n for n, owners in self.pool.pkgs.items() if ext_id in owners)
        self.save(rec)

    def put_edits_aside(self, rec, old):
        """사람이 고쳐 둔 restore 파일을 새 판이 덮어썼으면 고친 판을 치워 두고 알린다 (own 파일은 finish 가 left 로 한다)"""
        was = {d["real"].rstrip("/"): d for d in old["decls"] if d["mode"] == "restore"}
        for d in rec["decls"]:
            real = d["real"].rstrip("/")
            pre = (rec.get("hold") or {}).get(real)
            if d["mode"] == "restore" and real in was and pre and pre["sha"] != was[real].get("sha") and stamp(real) != pre["sha"] and d["real"] not in self.later(old):
                self.note("edited-copy-aside", path=d["path"], replaced=self.aside_blob(rec["id"], real, self.blob(rec, pre["blob"]), pre))

    # ----- 제거 -----
    def changed(self, rec):
        """설치 뒤에 바뀐 restore 파일 가운데 물어야 하는 것 (ifChanged: restore)"""
        later = self.later(rec)
        return sorted(d["path"] for d in rec["decls"] if d["mode"] == "restore" and d["ifChanged"] == "restore"
                      and d["real"] not in later and not as_written(d))

    def later(self, rec):
        """이 확장이 선언한 파일(restore·block)을 같은 방식으로 나중에 선언한 확장 가운데 가장 먼저 깔린 것 {경로: 그 확장의 기록} (규격 6장 "쌓인 사본").
        입힌 테마도 그 가운데 하나다"""
        out = {}
        mine = {d["real"]: d["mode"] for d in rec["decls"] if d["mode"] in ("restore", "block")}
        for other in sorted([*self.records().values(), *filter(None, [self.worn()])], key=lambda r: r.get("seq", 0)):
            if other["id"] != rec["id"] and other.get("seq", 0) > rec.get("seq", 0):
                for d in other["decls"]:
                    if mine.get(d["real"]) == d["mode"] and d["real"] not in out:
                        out[d["real"]] = other
        return out

    def plan(self, ext_id):
        needers, ids = self.group(ext_id, True)
        recs = self.records()
        out = dict(id=ext_id, version=recs[ext_id]["version"], dependents=needers, orphans=[i for i in ids if i != ext_id and i not in needers], changed=[], data=[])
        for i in ids:
            out["changed"] += self.changed(recs[i])
            out["data"] += [p for p in [d["real"] for d in recs[i]["data"]] + self.homes(i) if os.path.lexists(p.rstrip("/"))]
        return out

    def stepper(self, rec, done, prefix):
        """멈추지 않는 일의 단계 (규격 5.3): 마친 것은 done 에 적어 다시 돌지 않고, 예외는 알리고 넘어간다. 그 단계가 못 한 것은 끝셈(account)이 남긴 것으로 알린다"""
        def step(name, fn):
            if name in done:
                return
            die_at(prefix + name)
            try:
                fn()
            except Exception as e:
                self.note("step-failed", step=name, detail=repr(e))
            done.append(name)
            self.save(rec)
        return step

    @staticmethod
    def leans(rec, optional):
        """이 확장이 기대는 확장들의 id. optional: 권할 뿐인 것까지"""
        return {d["id"] for d in rec.get("depends", []) if optional or not d.get("optional")}

    def group(self, ext_id, with_dependents):
        """함께 지울 확장을 지울 차례로 → (기대는 것들, [모두]). 의존으로 같이 깔렸고 이제 아무도 기대지 않는 것도 든다 (결정 21)"""
        recs = self.records()
        if ext_id not in recs:
            raise Reject("not-installed")
        going, grew = {ext_id}, True
        while grew:   # 꼭 있어야 하는 의존으로 기대는 것들, 끝까지
            more = {i for i, r in recs.items() if i not in going and self.leans(r, False) & going}
            going |= more
            grew = bool(more)
        needers = sorted(going - {ext_id})
        if needers and not with_dependents:
            raise Reject("needed-by", ids=needers)
        grew = True
        while grew:   # 권할 뿐인 의존도 기대는 것으로 친다: 스타터가 남아 있으면 같이 깔린 것도 남는다
            more = {i for i, r in recs.items() if i not in going and r.get("auto") and r["state"] == "installed"
                    and not [1 for j, o in recs.items() if j not in going and j != i and i in self.leans(o, True)]}
            going |= more
            grew = bool(more)
        strange = sorted(i for i in going if recs[i]["state"] != "installed")
        if strange:   # 이 엔진이 모르는 일(더 새 엔진의 것)의 한가운데다: 무엇을 지워도 되는지 모른다
            raise Reject("unknown-state", ext=strange[0], state=recs[strange[0]]["state"])
        order = []
        while going:   # 기대는 것이 먼저. 도는 고리는 깔 때 거절하지만, 있더라도 멈추지 않게
            free = sorted(i for i in going if not [1 for j in going if j != i and i in self.leans(recs[j], True)])
            order += free or sorted(going)
            going -= set(order)
        return needers, order

    def uninstall(self, ext_id, purge=False, changed="restore", with_dependents=False):
        """확장 하나와 함께 지울 것들. 하려는 것을 먼저 적으므로 (removal.json) 끊겨도 남은 것까지 같은 답으로 지운다"""
        _, ids = self.group(ext_id, with_dependents)
        self.bare(ids, changed)
        write_json(REMOVAL, dict(ids=ids, done=[], purge=bool(purge), changed=changed))
        done = {r["id"]: r for r in self.removal()}
        return dict(done.pop(ext_id), **({"with": [done[i] for i in ids if i in done]} if done else {}))

    def removal(self):
        """removal.json 에 적힌 것을 끝까지 지운다 → 확장마다의 결과"""
        todo = read_json(REMOVAL)
        if todo is None:
            return []
        for i in todo["ids"]:
            if i in self.records():
                with self.notes_in([]):
                    todo["done"].append(self.remove_one(i, todo["purge"], todo["changed"]))
                write_json(REMOVAL, todo)
        remove_path(REMOVAL)
        return todo["done"]

    def remove_one(self, ext_id, purge, changed, heir=None):
        """heir: 이 확장을 이어받은 확장 (#216, install 의 --adopt). 그 확장이 다 놓인 뒤에 부른다. 이 확장의 스크립트는 돌리지 않는다:
        떠 있는 데스크탑에 한 일(단축키, 배치)을 이어받은 확장이 그대로 쓴다. 그 확장이 선언한 파일은 건드리지 않고 넘겨준다.
        설정·상태 폴더는 이미 합쳤으므로 지우고, 데이터는 남긴다 (사람의 것이다)"""
        rec = self.records()[ext_id]
        if rec["state"] != "removing":   # 고른 것을 먼저 적는다: 끊겨도 같은 답으로 이어 간다
            # 앞 판의 엔진은 데스크탑이 스스로 쓴 것도 선언 밖에 쓴 파일로 적었다
            rec["files"] = {p: f for p, f in rec["files"].items() if f["mode"] != "undeclared" or not SELF_WRITTEN.match(p)}
            rec.update(state="removing", purge=bool(purge), changedChoice=changed, done=[], settled=[],
                       report=dict(kept=[], restored=[], removed=[]))
            if heir:
                new = self.records()[heir]
                rec.update(heir=heir, taken=sorted(kept_files(new) | set(new["files"]) | {d["real"].rstrip("/") for d in declared(new)}))
                rec["takenDirs"] = [d["real"] for d in new["decls"] if d["mode"] == "own" and d["folder"]]
            self.save(rec)
        report, done = rec["report"], rec["done"]
        heir = rec.get("heir")

        step = self.stepper(rec, done, "un-")
        flag = "1" if rec["purge"] else None
        self.take_down(ext_id)   # 그림이 설정 폴더에 있는 동안. 두 번 해도 같다

        def script():
            rc = self.script(rec, "uninstall", "uninstall", POCKETOP_PURGE=flag)
            if rc not in (None, 0):
                self.note("uninstall-script-failed", exit=rc)
        if not heir:
            step("script", script)
        step("files", lambda: self.remove_files(rec, report))
        step("packages", lambda: self.remove_packages(rec))
        if not heir:
            step("reload", lambda: self.reload(rec, "uninstall", purge=flag))

        def tidy():
            self.drop_commands(rec)
            remove_path(rec["dir"])
            prune_dirs([os.path.dirname(rec["dir"]), OPT + "/ext", BIN, OPT])
            if rec["purge"] or heir:
                for p in self.homes(ext_id):
                    remove_path(p)
            owned = dpkg_files()
            if rec["purge"]:
                self.purge_data(rec, owned)
            # 이 확장 때문에 생긴 폴더 가운데 빈 것 (데이터를 남기면 그것을 품은 폴더는 비지 않아 남는다)
            prune_dirs(self.homes(ext_id) + [os.path.join(CONFIG, "ext"), CONFIG, os.path.join(STATE, "ext")] + rec.get("dataMade", [])
                       + rec.get("dirs", []) + [p for d in rec["decls"] for p in d.get("made", [])], owned)
        step("tidy", tidy)
        self.account(rec, report)
        left = read_json(os.path.join(ENG, "leftovers.json"), {})
        # 다시 깔 때 이어받을 것: 남긴 own 파일. 패키지의 것이 된 파일은 뺀다 (이제 확장이 제 것이라 할 수 없다)
        mine = sorted(k["path"] for k in report["kept"] if k.get("mode") == "own" and k.get("why") != "package")
        made = sorted(p for p in set(rec.get("dataMade", []) + rec.get("dirs", []) + [p for d in rec["decls"] for p in d.get("made", [])])
                      if os.path.isdir(p))
        mine = sorted(set(mine) | {p for p in leftover(ext_id)[0] if os.path.lexists(p)})   # 지난 판들이 남겼고 이 판은 선언하지 않던 것까지
        if mine or made or ext_id in left:
            left[ext_id] = dict(files=mine, dirs=made)
            if not mine and not made:
                del left[ext_id]
            write_json(os.path.join(ENG, "leftovers.json"), left)
        remove_path(self.rec_path(ext_id))
        if heir:
            self.orphaned(rec)
        self.sweep()
        return dict(id=ext_id, version=rec["version"], kept=report["kept"], restored=report["restored"], touched=self.told_touched(rec),
                    replacedDays=REPLACED_DAYS, notes=self.notes)

    def orphaned(self, gone):
        """이어받혀 없어진 확장(그 기록 gone)이 데려온(의존으로 같이 깔린) 확장 가운데 이제 아무도 기대지 않는 것은 사람의 것으로 한다.
        아니면 다음에 아무 확장이나 지울 때 '같이 지워질 것' 으로 딸려 간다 (group). 사람이 쓰던 것을 이어받기가 지우게 하지 않는다"""
        recs = self.records()
        for i in self.leans(gone, True):
            r = recs.get(i)
            if r and r.get("auto") and not [1 for o in recs.values() if o["id"] != i and i in self.leans(o, True)]:
                r["auto"] = False
                self.save(r)

    def aside(self, ext_id, path, src, far=None):
        """치워 두는 판 (규격 3.3): replaced/<날짜>-<id>/<경로> 에 두고 REPLACED_DAYS 뒤에 엔진이 지운다 → 그 자리.
        far (끝의 경로, 끝의 내용이 든 파일): src 가 링크일 때. 링크와 함께 끝의 내용도 끝의 경로 아래에 두고, 내용이 있는 그 자리를 준다"""
        root = os.path.join(ENG, "replaced", "%s-%s" % (time.strftime("%Y%m%d"), ext_id))
        dst = os.path.join(root, path.lstrip("/"))
        copy_any(src, dst)
        if far and os.path.isfile(far[1]):
            dst = os.path.join(root, far[0].lstrip("/"))
            copy_any(far[1], dst)
        return dst

    def aside_blob(self, ext_id, path, blob, pre):
        """설치 전 사본을 치워 둔다"""
        return self.aside(ext_id, path, blob, (pre["far"], blob + ".far") if pre.get("far") else None)

    def aside_now(self, ext_id, path):
        """지금 그 자리에 있는 판을 치워 둔다"""
        return self.aside(ext_id, path, path, (os.path.realpath(path),) * 2 if os.path.islink(path) else None)

    def sweep(self):
        d = os.path.join(ENG, "replaced")
        oldest = time.strftime("%Y%m%d", time.localtime(time.time() - REPLACED_DAYS * 86400))
        for name in os.listdir(d) if os.path.isdir(d) else []:
            if name[:8] < oldest:
                shutil.rmtree(os.path.join(d, name), ignore_errors=True)

    @staticmethod
    def tell(report, kind, entry):
        """결과의 '남긴 파일'(kept)·'되돌린 파일'(restored)에 한 줄. 끊긴 뒤 다시 돌아도 경로마다 한 줄만"""
        report[kind][:] = [e for e in report[kind] if e["path"] != entry["path"]] + [entry]

    def remove_files(self, rec, report):
        """규격 5.3 의 4: 기록의 파일을 방식대로 치운다. 설치 뒤에 바뀐 파일은 남긴다 (결정 37).
        선언 하나, 파일 하나가 안 되어도 나머지는 한다: 안 된 것은 그대로 두고 '남긴 파일' 로 알린다"""
        ext_id = rec["id"]
        later = self.later(rec)
        owned = dpkg_files()
        settled = rec.setdefault("settled", [])
        for n, d in enumerate(rec["decls"]):
            if d["mode"] == "own" or n in settled:
                continue
            try:
                self.remove_decl(rec, n, later.get(d["real"]), report, owned)
            except Exception as e:
                why = e.why if isinstance(e, Unsure) else "failed"
                if why == "failed":
                    self.note("file-failed", path=d["path"], detail=repr(e))
                self.give_up(rec, n, why, report)
            settled.append(n)
            self.save(rec)
        for p, f in sorted(rec["files"].items(), key=lambda kv: len(kv[0]), reverse=True):
            if f["mode"] not in ("own", "undeclared"):
                continue
            if self.inherited(rec, p):
                continue
            now = digest(p)
            if now is None:
                continue
            if f["mode"] == "undeclared" and under(p, HOME):
                why = "home"   # 사람·데스크탑의 것일 수 있다 (ADR-0036)
            elif now != f["sha"] or f.get("kept"):
                why = "changed"   # 설치 뒤에 고쳐졌거나, 지난 제거 때부터 사람이 고친 판이다
            else:
                why = erase(p, owned)
            if why:
                self.tell(report, "kept", dict(path=p, mode=f["mode"], why=why))
        for d in rec["decls"]:   # 설치 뒤에 사람이 선언한 폴더에 둔 파일
            if d["mode"] == "own" and d["folder"]:
                for p in tree(d["real"])[0]:
                    if p not in rec["files"] and p not in owned and p not in rec.get("taken", ()):
                        self.tell(report, "kept", dict(path=p, mode="own", why="added"))
        prune_dirs(rec.get("dirs", []) + [p for d in rec["decls"] for p in d.get("made", [])], owned)

    @staticmethod
    def inherited(rec, path):
        """이 확장을 이어받은 확장의 파일이 되었는가 (remove_one 의 heir)"""
        return bool(rec.get("heir")) and (path in rec.get("taken", ()) or bool([1 for d in rec.get("takenDirs", ()) if under(path, d)]))

    def remove_decl(self, rec, n, heir, report, owned):
        """restore·block 선언 하나를 치운다. 확실하지 않으면 Unsure, 안 되면 그 예외: 부른 쪽이 설치 전 사본을 치워 두고 알린다"""
        ext_id, d = rec["id"], rec["decls"][n]
        real = d["real"].rstrip("/")
        if resolved(real) != real:
            raise Unsure("moved")
        now, pre = stamp(real), d.get("pre")
        blob = self.blob(rec, pre["blob"]) if pre else None
        if heir:
            self.bequeath(rec, n, heir)
            if d["mode"] == "restore":
                return   # 파일은 건드리지 않는다
        if (now is None and (not pre or d["mode"] == "block")) or (pre and now == pre["sha"]):
            return   # 없던 파일이 지금도 없다 · 줄 묶음을 넣은 파일을 사람이 지웠다 · 이미 처음 것이다

        def original():   # 설치 전으로: 사본을 제자리에, 없던 파일이면 지운다
            if pre:
                if real == LAYOUT:
                    self.carry_wallpaper(rec, d, blob)
                self.restore(blob, pre, real, owned)
                die_at("file-restored")
            else:
                why = erase(real, owned)
                if why:
                    raise Unsure(why)

        if d["mode"] == "block":
            if now == d.get("sha") and not heir:   # 설치 뒤 그대로: 처음 것으로 통째
                original()
                return
            end = os.path.realpath(real)   # 링크면 줄 묶음이 든 곳은 그 끝이다
            with open(end, encoding="utf-8", errors="surrogateescape", newline="") as f:
                text = f.read()
            rest = strip_block(text, ext_id)
            if rest != text:
                if not rest and not pre and not heir:
                    original()
                else:
                    rewrite(end, rest)
            return
        # restore. 설치 뒤에 바뀐 것에는 사람이 지운 것도 든다 (now 가 None). 폴더가 되어 있으면 되돌리기를 골랐어도 남긴다: 폴더를 치워 둘 수 없다
        folder = os.path.isdir(real) and not os.path.islink(real)
        same = as_written(d)
        if same or (d["ifChanged"] == "restore" and rec["changedChoice"] == "restore" and not folder):
            if not same:   # 바뀌어 있던 판은 치워 둔다
                entry = dict(path=d["path"])
                if now is not None:
                    entry["replaced"] = self.aside_now(ext_id, real)
                self.tell(report, "restored", entry)
                self.save(rec)   # 치워 둔 자리를 잃지 않게: 여기서 끊기면 다시 돌 때는 이미 처음 것이라 이 줄을 다시 만들지 못한다
            original()
        else:
            kept = dict(path=d["path"], mode="restore", why="changed" if now is not None else "deleted")
            if pre:
                kept["original"] = self.aside_blob(ext_id, real, blob, pre)
            self.tell(report, "kept", kept)

    def bequeath(self, rec, n, heir, host=None):
        """나중 확장(heir)이 이 파일을 또 바꿨다: 내 사본(처음 것)과 내가 만든 윗폴더를 그 확장에 물려준다. 그 확장을 지울 때 처음으로 돌아간다.
        host: heir 가 올라가는 중인 확장의 옛 기록이면 그것을 품은 기록"""
        ext_id, d = rec["id"], rec["decls"][n]
        real, pre = d["real"].rstrip("/"), d.get("pre")
        blob = self.blob(rec, pre["blob"]) if pre else None
        for k, od in enumerate(heir["decls"]):
            if od["real"].rstrip("/") == real and od["mode"] == d["mode"]:
                theirs, there = od.get("pre"), self.blob(heir, k)
                # 그 확장의 사본은 "내가 깐 뒤, 그 확장이 깔리기 전" 의 판이다. 내가 쓴 그대로가 아니면 그 사이에 사람이 고친 것이다:
                # 갈아 끼우기 전에 치워 두고 알린다 (이미 물려준 뒤 다시 도는 때는 내 사본과 같다)
                # 이어받은 확장에 넘길 때는 아니다: 그 사이에 고친 것은 지금 그 파일에 그대로 있다 (hand_off)
                if d["mode"] == "restore" and theirs and theirs["sha"] not in (d.get("sha"), pre["sha"] if pre else None) and heir["id"] != rec.get("heir"):
                    self.note("edited-copy-aside", path=d["path"], replaced=self.aside_blob(ext_id, real, there, theirs))
                remove_path(there)
                remove_path(there + ".far")
                if pre:
                    copy_any(blob, there)
                    if os.path.lexists(blob + ".far"):
                        copy_any(blob + ".far", there + ".far")
                od["pre"] = dict(pre, blob=k) if pre else None
                if heir["id"] == rec.get("heir") and d.get("sha"):
                    # 이어받은 확장: 옛것이 쓴 뒤에 사람이 고친 것은 지울 때도 "설치 뒤에 바뀐 것" 으로 묻는다 (옛것을 지울 때와 같다)
                    od["sha"] = d["sha"]
                if d.get("walls"):
                    od["walls"] = d["walls"] + od.get("walls", [])
                od["made"] = sorted(set(od.get("made", [])) | set(d.get("made", [])))
        self.save(host or heir)
        rec["dirs"] = [p for p in rec.get("dirs", []) if p not in d.get("made", [])]   # 이제 그 확장의 폴더다
        d["made"] = []

    def give_up(self, rec, n, why, report):
        """되돌리지 못한 선언: 지금 있는 것은 그대로 두고, 설치 전 사본을 버리지 않고 치워 둔 자리와 함께 '남긴 파일' 로 알린다"""
        d = rec["decls"][n]
        pre = d.get("pre")
        blob = self.blob(rec, pre["blob"]) if pre else None
        kept = dict(path=d["path"], mode=d["mode"], why=why)
        if pre and os.path.lexists(blob):
            kept["original"] = self.aside_blob(rec["id"], d["real"].rstrip("/"), blob, pre)
        report["restored"][:] = [e for e in report["restored"] if e["path"] != d["path"]]   # 되돌리려다 못 했다
        self.tell(report, "kept", kept)

    def account(self, rec, report):
        """제거의 끝셈. 단계가 통째로 실패했어도 (제거는 멈추지 않는다) 되돌리지 못한 선언의 설치 전 사본을 버리지 않고,
        지우지 못한 파일을 '남긴 파일' 에 넣는다. 그래야 다시 깔 때 이 확장의 것으로 이어받는다"""
        ext_id = rec["id"]
        backup = self.slot(rec)
        loose = [n for n, d in enumerate(rec["decls"]) if d["mode"] != "own" and n not in rec.get("settled", [])]
        try:
            for n in loose:
                self.give_up(rec, n, "failed", report)
            remove_path(backup)
        except OSError as e:   # 치워 두지도 못했다 (자리가 없다): 사본 폴더를 통째로 옮겨 둔다. 이름만 바꾸는 일이라 자리가 들지 않는다
            dst = os.path.join(ENG, "replaced", "%s-%s" % (time.strftime("%Y%m%d"), ext_id), ".backup")
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            remove_path(dst)
            os.replace(backup, dst)
            self.note("backup-kept", path=dst, detail=repr(e))
            for n in loose:
                d = rec["decls"][n]
                kept = dict(path=d["path"], mode=d["mode"], why="failed")
                if d.get("pre"):
                    kept["original"] = os.path.join(dst, str(d["pre"]["blob"]))
                self.tell(report, "kept", kept)
        told = {k["path"] for k in report["kept"]}
        for p, f in sorted(rec["files"].items()):
            if f["mode"] in ("own", "undeclared") and p not in told and os.path.lexists(p) and not self.inherited(rec, p):
                self.tell(report, "kept", dict(path=p, mode=f["mode"], why="failed"))

    def data_whose(self, real, others, owned):
        """'같이 지우기' 로 지우려는 데이터가 정말 이 확장만의 것인가: 맞으면 None, 아니면 남기는 까닭.
          forbidden·moved  선언할 수 없는 자리다 · 설치 뒤에 윗폴더가 링크로 바뀌어 선언한 그 자리가 아니다
          shared           깔려 있는 다른 확장의 데이터나 선언과 겹친다
          package          패키지의 파일이거나 그것을 품은 폴더다"""
        p = real.rstrip("/")
        if forbidden(real):
            return "forbidden"
        if resolved(p) != p:
            return "moved"
        for r in others:
            if [1 for s in [x["real"] for x in r.get("data", [])] + [s for x in declared(r) for s in spots(x)] if clash(p, True, s, True)]:
                return "shared"
        if p in owned or (os.path.isdir(p) and not os.path.islink(p) and [1 for q in owned if under(q, p)]):
            return "package"
        return None

    def purge_data(self, rec, owned):
        """규격 5.3 의 7: 선언한 데이터를 지운다. 그 자리가 링크가 되어 있으면 링크만 지운다 (remove_path 는 따라가지 않는다)"""
        others = [r for r in self.records().values() if r["id"] != rec["id"]]
        for d in rec["data"]:
            why = self.data_whose(d["real"], others, owned)
            if why is None:
                try:
                    remove_path(d["real"])
                except OSError:
                    why = "failed"
            if why:
                self.note("data-left", path=d["path"], why=why)

    def remove_packages(self, rec):
        """규격 5.3 의 5: 이 확장 때문에 깔린 것 가운데 다른 확장이 쓰지 않고 사람이 따로 깔지 않은 것. 앞서 지운 확장이 남긴 주인 없는 것도
        함께 지워 보지만, 알리는 것은 이 확장의 것뿐이다. 데스크탑의 것으로 남은 것은 이 확장이 이름을 적어 청한 것만 알린다: 딸려 온 것은 백 개가 넘는다 (#167)"""
        ext_id = rec["id"]
        mine, asked = set(rec.get("packages", [])), {*rec.get("apt", []), *rec.get("scriptPackages", [])}
        self.pool = self.pool or Pool()
        for n in list(self.pool.pkgs):
            self.pool.pkgs[n] = [o for o in self.pool.pkgs[n] if o != ext_id]
        self.pool.save()   # 먼저 손을 뗀다: 아래에서 멈춰도 그 패키지는 주인 없는 것으로 남아 다음 제거 때 다시 지울 후보가 된다
        hand, now = manual(), packages()
        for n in list(self.pool.pkgs):
            if n not in now:
                del self.pool.pkgs[n]
            elif n in hand:   # 사람이 따로 깔았다: 이제 그 사람의 것이다
                if n in mine:
                    self.note("package-left", name=n, why="user-installed")
                del self.pool.pkgs[n]
        self.pool.save()
        self.purge([n for n, owners in self.pool.pkgs.items() if not owners], theirs=desktop(),
                   tell=lambda n, why: n in mine and (why != "desktop" or n in asked))
        now = packages()
        for n in list(self.pool.pkgs):
            if n not in now:
                del self.pool.pkgs[n]
        self.pool.save()

    # ----- 끊긴 뒤 -----
    # ----- 테마 (규격 3.7, ADR-0051) -----
    def theme_script(self, rec, which):
        """apply 나 revert 를 그 확장의 환경으로. 확장이 이미 없으면 돌릴 것도 없다"""
        ext = self.records().get(rec["ext"])
        if not ext or not rec["scripts"].get(which):
            return None
        return self.script(dict(ext, scripts={"theme-" + which: rec["scripts"][which]}), "theme-" + which, None, POCKETOP_THEME=rec["theme"])

    def theme_on(self, ext_id, theme_id, again=False):
        ext = self.records().get(ext_id)
        if not ext or ext["state"] != "installed":
            raise Reject("not-installed")
        desktop = [x.get("desktop") for x in self.manifest(ext["dir"]).get("themes") or [] if x.get("id") == theme_id]
        if not desktop or not desktop[0]:
            raise Reject("bad-manifest")
        scripts = {k: desktop[0][k] for k in ("apply", "revert") if desktop[0].get(k)}
        for name in scripts.values():
            if name.startswith("/") or ".." in name.split("/") or not os.access(os.path.join(ext["dir"], name), os.X_OK):
                raise Reject("script-missing", name=name)
        picture = desktop[0].get("wallpaper")
        if picture and picture.startswith("#"):
            picture = dict(plugin=COLOR, key="Color", value="%d,%d,%d" % tuple(bytes.fromhex(picture[1:])))
        elif picture:
            if ".." in picture.split("/") or not os.path.isfile(os.path.join(ext["dir"], picture)):
                raise Reject("bad-manifest", name=picture)
            picture = dict(plugin=IMAGE, key="Image", value="file://" + os.path.join(ext["dir"], picture))
        self.theme_off("restore")
        # 확장이 restore 로 선언한 파일과 같은 규칙이다: 자리를 보고, 남의 것과 겹치는지 보고, 같은 파일은 쌓는다
        files = [dict(path=p, mode="restore", ifChanged="restore") for p in desktop[0].get("files") or []]
        decls, _, _ = self.check(dict(id=ext_id, version=ext["version"], permissions=dict(files=files)), ext["dir"], self.records())
        rec = dict(id=THEME, ext=ext_id, theme=theme_id, version=ext["version"], state="installing", seq=self.next_seq(), dir=ext["dir"], decls=decls,
                   files={}, dirs=[], data=[], scripts=scripts)
        remove_path(self.slot(rec))
        for n, d in enumerate(decls):
            real = d["real"].rstrip("/")
            d["made"] = missing_parents(real)
            d["pre"] = self.keep(rec, n, real) if os.path.lexists(real) else None
        self.save(rec)
        die_at("theme-recorded")
        rc = self.theme_script(rec, "apply") or 0   # 배경화면만 바꾸는 테마에는 apply 가 없다
        die_at("theme-applied")
        if rc != 0:
            log = self.log_tail(ext_id, "theme-apply")
            self.theme_off("restore")
            raise Failed("script-timeout" if rc == "timeout" else "script-failed", script="apply", exit=rc, log=log)
        for d in decls:
            d.update(sha=stamp(d["real"]), substance=substance(d["real"]))
        if picture:
            # 다시 입히는데 사람이 이 테마 위에 다른 배경화면을 골라 두었다: 확장을 올렸다고 그것을 바꾸지 않는다
            own = read_json(OWN_WALLPAPER, {}) if again else {}
            same = (own.get("ext"), own.get("theme")) == (ext_id, theme_id)
            rec["wallpaper"] = dict(picture=picture, was={}, own=same and "under" not in own)
            if same and "under" in own:
                self.slip_under(rec, own["under"])
            elif not rec["wallpaper"]["own"]:
                self.hang(rec)
        rec["state"] = "installed"
        self.save(rec)
        remove_path(OWN_WALLPAPER)
        return dict(id=ext_id, theme=theme_id, notes=self.notes)

    def hang(self, rec):
        """테마의 배경화면을 건다. 한 번도 뜨지 않은 데스크탑에는 바탕화면이 아직 없다: waiting 으로 적어 두고 처음 뜬 뒤에 건다 (theme-wallpaper)"""
        w = rec["wallpaper"]
        live = live_desks(w["picture"])
        w["was"] = filed_desks(LAYOUT, w["picture"]) if live is None else live
        w["waiting"] = not w["was"]
        self.save(rec)   # 바꾸기 전에: 여기서 끊기면 무엇으로 되돌릴지 알아야 한다
        die_at("theme-wallpaper")
        self.paint(w["picture"], live, {n: [w["picture"]["plugin"], w["picture"]["value"]] for n in w["was"]})

    def unhang(self, rec):
        """걸었던 배경화면을 앞의 것으로. 사람이 그 사이에 바꾼 바탕화면은 그대로 둔다"""
        w = rec.get("wallpaper")
        if not w:
            return
        picture, ours = w["picture"], [w["picture"]["value"]]
        live = live_desks(picture) if w["was"] else None
        now = filed_desks(LAYOUT, picture) if live is None else live
        shown = [pair for n, pair in now.items() if n in w["was"] and pair != [picture["plugin"], picture["value"]]]
        over = [ext for ext, x in self.hung().items() if any(without(x["was"], picture, ours, {}))] if picture["plugin"] == IMAGE else []
        if shown and over and all(value in self.hung()[over[0]]["ours"] for _, value in shown):
            write_json(OWN_WALLPAPER, dict(ext=rec["ext"], theme=rec["theme"], under=over[0]))
        elif w["own"] or shown:
            write_json(OWN_WALLPAPER, dict(ext=rec["ext"], theme=rec["theme"]))
        self.pull_out(picture, ours, w["was"], now)
        self.paint(picture, live, without(now, picture, ours, w["was"]))

    def slip_under(self, rec, ext_id):
        """다시 입히는 테마의 배경화면을, 그 위에 걸려 있는 확장의 것 바로 밑에 넣는다"""
        w, hung = rec["wallpaper"], self.hung()
        if w["picture"]["plugin"] == IMAGE and ext_id in hung:
            w["was"] = hung[ext_id]["was"]
            self.save(rec)
            hung[ext_id]["was"] = {n: [IMAGE, w["picture"]["value"]] for n in w["was"]}
            self.save_hung(hung)

    def paint(self, picture, live, put):
        """바탕화면을 put 대로. live 는 방금 live_desks 가 준 것이다"""
        if put and (live is None or live_desks(picture, put) is None):
            filed_desks(LAYOUT, picture, put)
            if session():
                self.note("theme-wallpaper-later")

    def pull_out(self, picture, ours, was, now):
        """없어질 배경화면(값이 ours 에 있는 것)을, 그것을 앞의 것으로 적어 둔 모든 곳에서 was 로 바꾼다: 그 위에 걸린 테마와 확장의 것, 그리고
        배치 파일의 사본. 그것이 걸린 동안 깐 확장이 배치 파일의 사본을 떴으면 거기에도 들어 있어, 그 확장을 지울 때 되살아난다"""
        def above(w, key):
            """그 위에 걸린 것이 적어 둔 앞의 것에서"""
            if key == picture["key"]:
                put = without(w["was"], picture, ours, was)
            else:   # 그림 위에 건 색 (또는 거꾸로): 값은 저마다 제 자리에 있어, 무엇이 그리고 있었는지만 고친다
                put = {n: [was.get(n, [IMAGE, ""])[0], v] for n, (plugin, v) in w["was"].items()
                       if plugin == picture["plugin"] and now.get(n, ["", ""])[1] in ours and now[n][0] != plugin}
            w["was"].update(put)
            return put
        theme = self.worn()
        w = theme and theme.get("wallpaper")
        if w and w["picture"]["value"] not in ours and above(w, w["picture"]["key"]):
            self.save(theme)
        hung = self.hung()
        if any([above(x, PICTURE["key"]) for x in hung.values() if not set(ours) & set(x["ours"])]):
            self.save_hung(hung)
        for ext in self.records().values():
            for d in ext["decls"]:
                copy = self.blob(ext, d["pre"]["blob"]) if d.get("pre") and d["real"] == LAYOUT else None
                put = without(filed_desks(copy, picture), picture, ours, was) if copy and os.path.isfile(copy) and not os.path.islink(copy) else None
                if put:
                    filed_desks(copy, picture, put)
                    d["pre"]["sha"] = stamp(copy)
                    self.save(ext)

    def carry_wallpaper(self, rec, d, copy):
        """확장을 지우며 배치 파일을 선언 d 의 사본으로 되돌리려 한다. 이 확장이 건 배경화면만 되돌아가고, 깐 뒤에 사람이 고른 것과 입고 있는 테마·다른 확장이
        건 것은 남아야 하므로 (#145) 지금의 배경화면을 사본에 옮겨 둔다. 테마와 다른 확장의 것 밑에 이 확장의 것이 있었으면, 거둘 때 돌아갈 것은 사본에 있던 것이다"""
        if not os.path.isfile(copy) or os.path.islink(copy):
            return
        own = [p.rstrip("/") + "/" for p in [os.path.dirname(rec["dir"]), *(x["real"] for x in rec["decls"] if x["mode"] == "own")]]
        walls = lambda n: [w[n] for w in d.get("walls", []) if n in w]
        wrote = lambda n, h, value: any(w.get(h) == value for w in walls(n)) or any(p in value for p in own)
        active = lambda w: next((h for h in w if h.endswith("[Wallpaper][%s][General]" % w[""])), None)
        first, put = desk_walls(layout_text(copy)), {}
        for n, now in desk_walls(layout_text(LAYOUT)).items():
            if n in first:
                # 묶음마다 본다: 확장이 쓴 그대로인 것은 사본의 것으로
                put[n] = {h: v for h, v in now.items() if h and not wrote(n, h, v)}
                put[n].update({h: v for h, v in first[n].items() if h and h in now and wrote(n, h, now[h])})
                # 무엇이 그리는가: 확장이 고른 플러그인이 확장이 쓴 값을 그리고 있으면 사본의 것으로
                shown = active(now)
                back = wrote(n, shown, now[shown]) if shown else any(w[""] == now[""] and not active(w) for w in walls(n))
                put[n][""] = first[n][""] if back else now[""]
        theme, hung = self.worn(), self.hung()
        layers = [(x["was"], PICTURE, x["ours"]) for x in hung.values()]
        if theme and theme["state"] == "installed" and theme.get("wallpaper"):
            layers.append((theme["wallpaper"]["was"], theme["wallpaper"]["picture"], [theme["wallpaper"]["picture"]["value"]]))
        puts, up = [], True
        for picture in (PICTURE, dict(plugin=COLOR, key="Color")):
            def layer(pair):
                return next((x for x in layers if x[1]["key"] == picture["key"] and pair and pair[0] == x[1]["plugin"] and pair[1] in x[2]), None)

            def ours(n, pair):
                """이 확장이 건 것인가"""
                return any(p in pair[1] for p in own) or any(
                    list(pair) == [w[""], kconfig_get("\n".join(v for h, v in w.items() if h.endswith("[Wallpaper][%s][General]" % picture["plugin"])), picture["key"])] for w in walls(n))
            filed, live = filed_desks(LAYOUT, picture), live_desks(picture) if up else None
            up = live is not None
            now, more = filed if live is None else live, {}
            for n, before in filed_desks(copy, picture).items():
                at = layer(now.get(n))
                if not at:
                    if n in now and now[n] != filed.get(n) and now[n][0] == picture["plugin"] and not ours(n, now[n]):
                        more[n] = now[n]   # 방금 고른 것: plasmashell 이 아직 파일에 쓰지 않았다
                    continue
                more[n] = now[n]
                passed = []
                while at and at not in passed and before[1] not in at[2]:
                    passed.append(at)
                    under = at[0].get(n)
                    at = layer(under)
                if passed and not at and (not under or ours(n, under)):
                    passed[-1][0][n] = before
            puts.append((picture, more))
        if theme:
            self.save(theme)   # 사본을 바꾸기 전에 (hang 과 같은 까닭)
        if hung:
            self.save_hung(hung)
        put_walls(copy, put)
        for picture, more in puts:
            filed_desks(copy, picture, more)
        die_at("theme-carried")
        d["pre"]["sha"] = stamp(copy)
        self.save(rec)

    def desktop_came_up(self):
        """한 번도 뜨지 않아 걸지 못한 배경화면을, 고른 차례대로 건다"""
        if session():
            theme, waiting = self.worn(), []
            if theme and theme["state"] == "installed" and theme.get("wallpaper", {}).get("waiting"):
                waiting.append((theme.get("seq", 0), lambda: self.hang(theme)))
            for ext_id, w in self.hung().items():
                if w["waiting"]:
                    waiting.append((w["seq"], lambda ext_id=ext_id, w=w: self.hang_up(ext_id, w["value"], w["seq"])))
            for _, put in sorted(waiting, key=lambda x: x[0]):
                put()
        return dict(notes=self.notes)

    # ----- 확장이 거는 배경화면 (규격 3.8 의 desktop, ADR-0060) -----
    # {확장: {value 걸린 그림, ours 걸려 있을 수 있는 제 그림들 (바꾸다 끊기면 둘이다), was {바탕화면: [플러그인, 값]}, seq, waiting}}
    @staticmethod
    def hung():
        return read_json(WALLPAPERS, {})

    @staticmethod
    def save_hung(hung):
        if hung:
            write_json(WALLPAPERS, hung)
        else:
            remove_path(WALLPAPERS)

    def wallpaper(self, ext_id, path, latest):
        """확장의 설정에서 고른 그림을 바탕화면에 건다. path 가 없으면 거두고 앞의 것으로 돌아간다.
        latest: 사람이 지금 골랐다: 맨 위에 건다. 아니면 확장이 제 것을 바꾼 것이라, 그 그림이 걸린 자리에서만 바뀐다. 사람이나 테마가 그 위에 건 것은 그대로다"""
        if ext_id != APP and self.records().get(ext_id, {}).get("state") != "installed":
            raise Reject("not-installed")
        if path is None:
            self.take_down(ext_id)
            return dict(id=ext_id, notes=self.notes)
        # 앱이 확장의 설정 폴더로 옮긴 그림만 (규격 3.8)
        if ".." in path.split("/") or not under(path, os.path.join(self.homes(ext_id)[0], "images")) or not os.path.isfile(path):
            raise Reject("bad-name", name=path)
        hung, value = self.hung(), "file://" + path
        w = hung.get(ext_id)
        if latest or not w or w["waiting"]:
            self.hang_up(ext_id, value, self.next_seq())
        elif value != w["value"]:
            old = [v for v in w["ours"] if v != value]
            w["ours"] = [value, *old]
            self.save_hung(hung)
            live = live_desks(PICTURE)
            now = filed_desks(LAYOUT, PICTURE) if live is None else live
            swap = {n: [IMAGE, value] for n in {*now, *w["was"]}}
            self.pull_out(PICTURE, old, swap, now)
            die_at("wallpaper-swap")
            self.paint(PICTURE, live, without(now, PICTURE, old, swap))
            self.settle_hung(ext_id, value)
        return dict(id=ext_id, notes=self.notes)

    def hang_up(self, ext_id, value, seq):
        """맨 위에 건다. 이미 어딘가에 걸려 있으면 거기서 빼낸 것으로 친다"""
        w = self.hung().get(ext_id) or dict(value="", ours=[], was={})
        live = live_desks(PICTURE)
        now = filed_desks(LAYOUT, PICTURE) if live is None else live
        self.pull_out(PICTURE, w["ours"], w["was"], now)
        hung = self.hung()
        hung[ext_id] = dict(value=w["value"], ours=[value, *[v for v in w["ours"] if v != value]], was=dict(now, **without(now, PICTURE, w["ours"], w["was"])),
                            seq=seq, waiting=not now)
        self.save_hung(hung)   # 바꾸기 전에 (hang 과 같은 까닭)
        die_at("wallpaper")
        self.paint(PICTURE, live, dict.fromkeys(now, [IMAGE, value]))
        self.settle_hung(ext_id, value)

    def settle_hung(self, ext_id, value):
        """다 걸었다. 앱은 value 가 고른 것과 다르면 다시 건다"""
        hung = self.hung()
        hung[ext_id].update(value=value, ours=[value])
        self.save_hung(hung)

    def take_down(self, ext_id):
        w = self.hung().get(ext_id)
        if not w:
            return
        live = live_desks(PICTURE) if w["was"] else None
        now = filed_desks(LAYOUT, PICTURE) if live is None else live
        self.pull_out(PICTURE, w["ours"], w["was"], now)
        self.paint(PICTURE, live, without(now, PICTURE, w["ours"], w["was"]))
        die_at("wallpaper-down")
        hung = self.hung()
        del hung[ext_id]
        self.save_hung(hung)

    def theme_off(self, changed):
        """벗긴다. 고른 답을 먼저 적으므로 끊긴 뒤에 다시 부르면 같은 답으로 이어 간다"""
        rec = self.worn()
        if rec is None:
            return dict(notes=self.notes)
        if rec["state"] != "removing":
            if rec["state"] == "installing":   # 입히다 말았다: 지금 있는 것은 apply 가 쓰다 만 것이다. 사람이 고친 판으로 치워 두지 않는다
                for d in rec["decls"]:
                    d["sha"] = stamp(d["real"])
            rec.update(state="removing", changedChoice=changed, settled=[], report=dict(kept=[], restored=[], removed=[]))
            self.save(rec)
        report = rec["report"]
        self.remove_files(rec, report)
        die_at("theme-restored")
        self.unhang(rec)
        rc = self.theme_script(rec, "revert")
        if rc not in (None, 0):
            self.note("theme-revert-failed", exit=rc)
        remove_path(self.slot(rec))
        remove_path(self.rec_path(THEME))
        self.sweep()
        return dict(id=rec["ext"], theme=rec["theme"], kept=report["kept"], restored=report["restored"], replacedDays=REPLACED_DAYS, notes=self.notes)

    def bare(self, ids, changed):
        """이 확장들을 만지기 전에 그 테마를 벗긴다. 앱이 먼저 벗기므로 (규격 5.2, 5.3) 보통은 할 일이 없다: 앱의 기록과 어긋났을 때를 위한 것이다"""
        rec = self.worn()
        if rec and rec["ext"] in ids:
            self.theme_off(changed)

    def recover(self):
        """끊긴 일마다 {id, version, was, now, notes, …}. now:
          rolled-back   끊긴 설치를 깔기 전으로 · kept 끊긴 업데이트를 옛 판 그대로 (version 이 옛 판이다)
          installed     다 놓인 뒤에 끊긴 설치를 된 것으로 · updated 그런 업데이트를 새 판으로
          removed       끊긴 제거를 끝냄. 제거의 결과(남긴 파일·되돌린 파일)를 그대로 싣는다: 처음 청한 쪽은 그것을 받지 못했다
          unknown       모르는 state: 건드리지 않았다"""
        out = []
        for done in self.commit():   # 여럿을 놓은 요청이 "됐다" 를 쓴 뒤에 끊겼다
            out.append(dict(done, was="updating", now="updated") if "prev" in done else dict(done, was="installing", now="installed"))
        for done in self.removal():
            out.append(dict(done, was="removing", now="removed"))
        # 나중에 놓은 것부터: 함께 깔던 것이면 앞의 것 위에 쌓였다
        for rec in sorted(self.records().values(), key=lambda r: r.get("seq", 0), reverse=True):
            ext_id, state = rec["id"], rec["state"]
            if state == "installed":
                continue
            with self.notes_in([]) as notes:
                if state in ("installing", "updating"):
                    self.rollback(rec, crashed=True)
                    version, now = (rec["old"]["version"], "kept") if state == "updating" else (rec["version"], "rolled-back")
                    out.append(dict(id=ext_id, version=version, was=state, now=now, notes=notes))
                elif state == "removing":
                    out.append(dict(self.remove_one(ext_id, rec["purge"], rec["changedChoice"]), was="removing", now="removed"))
                else:   # 이 엔진이 모르는 일의 한가운데다 (더 새 엔진이 쓴 기록): 되돌릴지 끝낼지 모르니 건드리지 않고 알린다
                    out.append(dict(id=ext_id, version=rec["version"], was=state, now="unknown", notes=[]))
        d = os.path.join(ENG, "backup")
        recs = self.records()
        mine = {os.path.basename(self.slot(r)) for r in [*recs.values(), *filter(None, [self.worn()])]}
        for name in os.listdir(d) if os.path.isdir(d) else []:   # 기록을 쓰기 전에 죽어 남은 사본. 모르는 state 의 확장의 것은 무엇이 쓰이는지 모른다
            ext_id = name.split("+")[0]
            if name not in mine and (ext_id not in recs or recs[ext_id]["state"] == "installed"):
                shutil.rmtree(os.path.join(d, name), ignore_errors=True)
        self.sweep()
        # 사람이 그 사이에 손으로 지운 패키지는 장부에서 뺀다
        self.pool = self.pool or Pool()
        now = packages()
        gone = [n for n in self.pool.pkgs if n not in now]
        if gone:
            for n in gone:
                del self.pool.pkgs[n]
            self.pool.save()
        return dict(recovered=out)

    def result(self, rec, touched):
        return dict(id=rec["id"], version=rec["version"], dir=rec["dir"], packages=rec["packages"],
                    undeclaredPackages=rec["undeclaredPackages"], touched=touched,
                    undeclaredFiles=sorted(p for p, f in rec["files"].items() if f["mode"] == "undeclared"), notes=self.notes)


def actions(m):
    """누르거나 값을 바꾸면 도는 명령 (규격 3.5·3.6·3.8): 종류 → 이름 → 꼴 → argv. 사람이 허락한 것이 이것이다: 나중에 설치 폴더의 manifest 를
    고쳐도 도는 명령은 바뀌지 않는다"""
    got = {"tile": {}, "widget": {}, "setting": {}}
    for kind, items, key in (("tile", "tiles", "action"), ("widget", "widgets", "tap")):
        for x in m.get(items) or []:
            act = x.get(key) or {}
            argvs = {how: act[how] for how in ("guest", "terminal") if how in act}
            argvs.update({how: act["monitor"][k] for how, k in (("monitor", "cmd"), ("desktop", "desktop")) if k in act.get("monitor", {})})
            if argvs:
                got[kind][x["id"]] = argvs
    for x in m.get("settings") or []:
        argvs = {how: x[how] for how in ("apply", "run") if how in x}
        if argvs:
            got["setting"][x["id"]] = argvs
    return got


def launch(ext_id, kind, name, how=None, given=None):
    """확장의 프로그램 하나를 그 환경으로 (규격 3.9, 4.2). 이 프로세스가 그 프로그램이 된다: 앱이 쥔 프로세스가 곧 그것이라 끝난 코드를 그대로 안다.
    스스로 새 세션이 되고 POCKETOP_RUN 을 물려준다: 앱이 내릴 때 그것이 낳은 것까지 이 표시로 찾는다.
    terminal 은 폰 터미널이 준 화면과 세션을 그대로 쓴다: 까닭도 로그가 아니라 그 화면에 적는다.
    kind 가 open 이면 알림의 줄을 누른 것이다 (규격 4.3 의 notify --open, #195): given 은 확장이 알릴 때 적은 명령과 인자이고,
    그 확장이 commands 로 내놓은 제 명령일 때만 화면 없이 돌린다"""
    eng = Engine()
    rec = eng.records().get(ext_id)
    if not rec or rec["state"] != "installed":
        raise Reject("not-installed")
    if kind == "open":
        argv = given if given and given[0] in rec.get("commands", []) else None
    elif how:
        argv = rec.get("actions", {}).get(kind, {}).get(name, {}).get(how)
    else:
        argv = next((x["cmd"] for x in rec.get({"service": "services", "startup": "startup"}.get(kind, ""), []) if x["id"] == name), None)
    if not argv:
        raise Reject("usage")
    env = eng.env(rec, None, POCKETOP_RUN="%s:%s/%s" % ("%s-%s" % (kind, how) if how else kind, ext_id, name))
    if how == "apply":
        env.update(POCKETOP_SETTING=name, POCKETOP_VALUE=os.environ.get("POCKETOP_VALUE", ""))
    for d in (env["POCKETOP_EXT_CONFIG"], env["POCKETOP_EXT_STATE"] + "/log"):
        os.makedirs(d, exist_ok=True)
    program = shutil.which(argv[0], path=env["PATH"])   # 이 프로세스의 PATH 가 아니라 확장의 것에서
    missing = t("명령을 찾지 못함: %s\n", "command not found: %s\n") % argv[0]
    os.chdir(rec["dir"])
    if how == "terminal":
        if not program:
            sys.stderr.write(missing)
            return 127
        become(program, argv, env)
    path = os.path.join(env["POCKETOP_EXT_STATE"], "log", "%s-%s.log" % (kind, name))
    if os.path.exists(path) and os.path.getsize(path) > LOG_MAX:
        os.replace(path, path + ".old")
    log = os.open(path, os.O_WRONLY | os.O_APPEND | os.O_CREAT | os.O_CLOEXEC, 0o644)
    os.write(log, ("== %s %s\n" % (time.strftime("%Y-%m-%dT%H:%M:%S%z"), rec["version"])).encode())
    if not program:
        os.write(log, missing.encode())
        return 127
    if os.getpid() != os.getsid(0):
        os.setsid()
    null = os.open(os.devnull, os.O_RDONLY)
    for fd, to in ((null, 0), (log, 1), (log, 2)):
        os.dup2(fd, to)
    become(program, argv, env)


def become(program, argv, env):
    # exec 는 막힘과 무시를 그대로 물려준다: 막힌 SIGTERM 이면 앱이 내릴 수 없고, 파이썬이 무시로 바꿔 둔 SIGPIPE 면 파이프가 끊겨도 끝나지 않는다
    for sig in (signal.SIGPIPE, signal.SIGXFSZ):
        signal.signal(sig, signal.SIG_DFL)
    unblock_signals()
    os.execve(program, argv, env)


def protect(name):
    if not re.fullmatch(r"[a-z0-9-]+", name):
        raise Reject("bad-name")
    mine = set(Pool().pkgs)
    os.makedirs(PROTECT_DIR, exist_ok=True)
    names = sorted(n for n in packages() if n not in mine)
    with open(os.path.join(PROTECT_DIR, name + ".list"), "w", encoding="utf-8") as f:
        f.write("\n".join(names) + "\n")
    return dict(name=name, count=len(names))


def install_args(args):
    """install 과 check 의 인자 → [(묶음 폴더, 옵션)…]"""
    items, rest = [], list(args)
    while rest:
        a = rest.pop(0)
        if not a.startswith("--"):
            items.append((a, {}))
        elif items and a in ("--auto", "--again"):
            items[-1][1][a[2:]] = True
        elif items and a in ("--digest", "--origin", "--assets") and rest and a[2:] not in items[-1][1]:
            items[-1][1][a[2:]] = rest.pop(0)
        elif items and a == "--adopt" and rest:
            items[-1][1].setdefault("adopt", []).append(rest.pop(0))
        else:
            raise Reject("usage")
    return items


def main(argv):
    if not argv or argv[0] not in ("check", "install", "plan-uninstall", "uninstall", "run", "theme-on", "theme-changed", "theme-off", "theme-wallpaper", "wallpaper", "recover", "list", "protect"):
        sys.stderr.write(__doc__)
        return 2
    cmd, args = argv[0], argv[1:]
    if cmd == "run":   # 잠그지 않는다: 서비스는 다른 확장을 까는 동안에도 돈다
        try:
            if args[1:2] == ["open"]:
                return launch(args[0], "open", args[2], given=args[2:]) if len(args) >= 3 else 2
            return launch(*args) if len(args) == (4 if args[1:2] and args[1] in ("tile", "widget", "setting") else 3) else 2
        except Reject as e:
            print(json.dumps(dict(ok=False, error=dict(code=e.code, **e.args_))))
            return 2
    os.makedirs(ENG, exist_ok=True)
    lock = open(os.path.join(ENG, "lock"), "w")
    end = time.monotonic() + (limit("busy") if cmd == "wallpaper" else 0)   # 배경화면은 앱이 차례를 세우지 않고 부른다: 짧은 일이면 끝나기를 기다린다
    while True:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            break
        except OSError:
            if time.monotonic() < end:
                time.sleep(0.2)
                continue
            print(json.dumps(dict(ok=False, error=dict(code="busy"))))
            return 3

    cancellable(False)   # 그만두기는 설치의 한가운데에서만 듣는다 (Engine.install)
    unblock_signals()
    eng = Engine()
    recovered = []

    def answer(ok, code, **more):
        out = dict(ok=ok, **more)
        if recovered:
            out["recovered"] = recovered
        print(json.dumps(out))   # ASCII 로: UTF-8 이 아닌 파일 이름이 들어 있어도 답은 나간다
        return code

    try:
        if cmd not in ("list", "protect"):
            eng.settle_in()
        if cmd in ("check", "install", "uninstall") and (
                os.path.exists(COMMIT) or os.path.exists(REMOVAL) or any(r["state"] != "installed" for r in eng.records().values())):
            recovered = eng.recover()["recovered"]   # 끊긴 일이 남아 있으면 그것부터
        if cmd == "check" and args:
            result = eng.fits(install_args(args))
        elif cmd == "install" and args:
            result = eng.install(install_args(args))
        elif cmd == "plan-uninstall" and len(args) == 1:
            result = eng.plan(args[0])
        elif cmd == "uninstall" and args:
            opts = args[1:]
            changed = opts[opts.index("--changed") + 1] if "--changed" in opts and opts.index("--changed") + 1 < len(opts) else "restore"
            if changed not in ("restore", "keep") or [o for o in opts if o not in ("--purge", "--changed", "restore", "keep", "--with-dependents")]:
                raise Reject("usage")
            mine = [r for r in recovered if r["id"] == args[0] and r["now"] in ("rolled-back", "removed")]
            if mine:   # 지우려던 것이 끊긴 일이었다: 방금 되돌렸거나 (처음 고른 답으로) 마저 지웠다. 그 결과가 답이다
                result = mine[0]
                recovered = [r for r in recovered if r["id"] != args[0]]
            else:
                result = eng.uninstall(args[0], purge="--purge" in opts, changed=changed, with_dependents="--with-dependents" in opts)
        elif cmd == "theme-on" and (len(args) == 2 or args[2:] == ["--again"]):
            result = eng.theme_on(args[0], args[1], again=len(args) == 3)
        elif cmd == "theme-changed" and not args:
            worn = eng.worn()
            result = dict(changed=eng.changed(worn) if worn and worn["state"] == "installed" else [])
        elif cmd == "theme-off" and (not args or args[0] == "--changed" and args[1:] in (["restore"], ["keep"])):
            result = eng.theme_off(args[1] if args else "restore")
        elif cmd == "theme-wallpaper" and not args:
            result = eng.desktop_came_up()
        elif cmd == "wallpaper" and args and [a for a in args[2:] if a != "--latest"] == []:
            result = eng.wallpaper(args[0], args[1] if len(args) > 1 else None, "--latest" in args[2:])
        elif cmd == "recover" and not args:
            result = eng.recover()
        elif cmd == "list" and not args:
            result = dict(extensions=[{k: r.get(k) for k in ("id", "version", "state", "packages", "origin", "digest", "auto", "depends", "conflicts")}
                                      for r in eng.records().values()])
        elif cmd == "protect" and len(args) == 1:
            result = protect(args[0])
        else:
            raise Reject("usage")
    except Reject as e:
        return answer(False, 2, error=dict(code=e.code, **e.args_), notes=eng.notes)
    except Failed as e:
        return answer(False, 1, error=dict(code=e.code, **e.args_), notes=eng.notes)
    except Exception as e:   # 엔진의 잘못이나 파일 시스템 오류. 끊긴 일의 기록은 남아 있어 다음에 recover 가 잇는다
        return answer(False, 1, error=dict(code="engine-error", detail=repr(e)), notes=eng.notes)
    return answer(True, 0, result=result)


if __name__ == "__main__":
    sys.dont_write_bytecode = True
    sys.exit(main(sys.argv[1:]))
