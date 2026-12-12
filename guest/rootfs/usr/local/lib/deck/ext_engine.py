#!/usr/bin/python3
"""Pocketop: 확장 엔진의 게스트 쪽 (#33, docs/extension-spec.md 5장, ADR-0036). 앱이 부른다.

받기·검사·확인(규격 5.1 의 1~3)과 타일·서비스 붙이기(10)는 앱의 일이다. 여기는 우분투 안에서 하는 일이다:
깔기 전 상태 적어 두기, 설치 폴더, apt, 스크립트, 기록, 지우기, 실패하거나 끊긴 뒤의 되돌리기.

  ext_engine.py install <묶음 폴더>          규격 5.1 의 5~9 와 명령 내놓기. 실패하면 깔기 전으로 되돌린다
  ext_engine.py plan-uninstall <id>          지우기 전에 사람에게 물을 것 (바뀐 파일, 데이터)
  ext_engine.py uninstall <id> [--purge] [--changed restore|keep]    규격 5.3 의 3~7
  ext_engine.py recover                      끊긴 설치는 되돌리고 끊긴 제거는 끝낸다 (앱이 우분투를 쓰기 전에)
  ext_engine.py list                         깔린 확장의 기록
  ext_engine.py protect <이름>               지금 깔린 패키지를 보호 목록 <이름> 으로 적는다 (엔진이 깐 것은 뺀다)

답은 표준 출력의 JSON 한 줄이다: {"ok": 참·거짓, "error": {"code": …}, "result": {…}, "recovered": […]}. 사람에게 보일 글은 여기 없다:
앱이 code 를 두 언어의 글로 바꾼다 (#10). 끝 코드: 0 됨 · 1 실패(되돌림) · 2 거절(바꾼 것 없음) · 3 다른 일이 도는 중.
recovered 는 이 일을 하기 전에 끊긴 일을 되돌리거나 끝낸 것이 있을 때만 붙는다 (recover 의 답과 같은 꼴).
그만두기는 설치에만 있다: SIGTERM 을 받으면 깔기 전으로 되돌리고 code cancelled 로 답한다. 되돌리기와 제거는 SIGTERM 에 멈추지 않는다 (규격 5.3).

기록은 홈에 둔다 (~/.local/state/pocketop/engine/): records/<id>.json, backup/<id>/, replaced/, packages.json.
어떤 일이든 하기 전에 하려는 것을 기록에 먼저 쓰고(state installing·removing), 끝나면 고친다. 그래서 어디서 죽어도 recover 가 안다.
"""
import fcntl
import hashlib
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import time

HOME = os.environ.get("HOME") or "/home/ubuntu"
STATE = os.path.join(HOME, ".local/state/pocketop")
CONFIG = os.path.join(HOME, ".config/pocketop")
ENG = os.path.join(STATE, "engine")
OPT = "/opt/pocketop"
BIN = OPT + "/bin"
PROTECT_DIR = "/var/lib/deck/protected.d"
GUEST_FILES = "/usr/local/share/deck/guest-files.list"
APT_KEEP = "/etc/apt/apt.conf.d/72pocketop-ext"
PSEUDO = ("/proc", "/sys", "/dev", "/run", "/tmp", "/sdcard", "/storage", "/data", "/mnt")
ENGINE_PLACES = (OPT, CONFIG, STATE)
# 훑지 않는 곳: apt·dpkg 가 스스로 쓰는 자리와 캐시 (규격 5.1 "세지 않는 것")
SCAN_SKIP = PSEUDO + ("/var/lib/dpkg", "/var/lib/apt", "/var/cache", "/var/log", os.path.join(HOME, ".cache")) + ENGINE_PLACES
# 스크립트가 dpkg 를 불렀을 때만 거르는 자리: 패키지의 설치 스크립트와 트리거가 쓰는 곳
DPKG_NOISE = re.compile(r"^(/etc/ld\.so\.cache|/etc/alternatives/.*|/var/lib/.*|/etc/(passwd|group|shadow|gshadow|subuid|subgid)-?"
                        r"|.*/__pycache__(/.*)?|.*\.pyc|/usr/share/mime/.*|.*/icon-theme\.cache|.*/mimeinfo\.cache"
                        r"|/usr/share/glib-2\.0/schemas/gschemas\.compiled|/usr/lib/locale/.*|/usr/share/info/dir(\.old)?)$")
TIMEOUT = {"install": 3600, "uninstall": 600, "reload": 60}
REPLACED_DAYS = 30
API = "1"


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


def write_json(path, value):
    """끊겨도 옛것이나 새것 가운데 하나만 남게"""
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".new"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(value, f, ensure_ascii=False, indent=1, sort_keys=True)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, path)
    fd = os.open(os.path.dirname(path), os.O_RDONLY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def read_json(path, default=None):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except FileNotFoundError:
        return default


def remove_path(path):
    """파일·링크·폴더를 지운다. 없으면 그만"""
    try:
        if os.path.isdir(path) and not os.path.islink(path):
            shutil.rmtree(path)
        else:
            os.unlink(path)
    except FileNotFoundError:
        pass


def prune_dirs(dirs):
    """엔진이나 설치가 만든 폴더 가운데 빈 것을 깊은 것부터 지운다"""
    for d in sorted(set(dirs), key=len, reverse=True):
        try:
            os.rmdir(d)
        except OSError:
            pass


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
    """사본을 제자리에: 옆에 두고 바꿔치기"""
    tmp = path + ".pocketop-restore"
    copy_any(blob, tmp)
    if os.path.isdir(path) and not os.path.islink(path):
        shutil.rmtree(path)
    os.replace(tmp, path)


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


def quiet(*_):
    """SIGTERM 을 흘려보낸다. SIG_IGN 을 쓰지 않는 까닭: 무시는 자식(스크립트·apt)에게 물려져 그것들을 TERM 으로 세울 수 없게 된다"""


def stop(*_):
    """그만두기는 한 번만: 그 뒤의 되돌리기는 끊기지 않는다"""
    cancellable(False)
    raise KeyboardInterrupt


def cancellable(on):
    for sig in (signal.SIGTERM, signal.SIGINT):
        signal.signal(sig, stop if on else quiet)


def die_at(point):
    """시험용: POCKETOP_ENGINE_DIE_AT 에 적힌 자리에서 전원이 나간 것처럼 죽는다"""
    if os.environ.get("POCKETOP_ENGINE_DIE_AT") == point:
        os._exit(137)


# ---------- apt·dpkg ----------

def run(argv, **kw):
    return subprocess.run(argv, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                          env=dict(os.environ, DEBIAN_FRONTEND="noninteractive", LC_ALL="C.UTF-8"), **kw)


def packages():
    """{이름: 판}: 파일이 깔려 있는 패키지 (설정만 남은 것은 뺀다)"""
    out = run(["dpkg-query", "-W", "-f", "${Package}\t${Version}\t${db:Status-Abbrev}\n"]).stdout
    found = {}
    for line in out.splitlines():
        cell = line.split("\t")
        if len(cell) == 3 and len(cell[2]) > 1 and cell[2][1] not in "nc":
            found[cell[0]] = cell[1]
    return found


def manual():
    return set(run(["apt-mark", "showmanual"]).stdout.split())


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
    p = subprocess.Popen(["apt-get", "-y", "--no-install-recommends", "-o", "Dpkg::Options::=--force-confold", "-o", "DPkg::Lock::Timeout=60", *args],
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
    """끊긴 dpkg 가 풀다 만 패키지를 마저 설정한다 (그러지 않으면 apt 가 아무 일도 하지 않는다). 다른 apt·dpkg 가 잠금을 쥐고 있으면 1분까지 기다린다"""
    for _ in range(30):
        r = run(["dpkg", "--configure", "-a"])
        if r.returncode == 0 or "lock" not in r.stdout:
            return
        time.sleep(2)


def would_remove(names):
    """apt 가 names 를 지울 때 함께 지워지는 것까지의 이름 집합. 미리 돌려 보기만 한다"""
    r = run(["apt-get", "-s", "purge", *sorted(names)])
    if r.returncode != 0:
        return None
    return {line.split()[1] for line in r.stdout.splitlines() if line.startswith(("Purg ", "Remv ")) and len(line.split()) > 1}


def protected():
    """보호 목록: base·데스크탑 팩이 깐 것 (protect 가 적어 둔 목록) + 꼭 필요한 패키지"""
    names = set()
    try:
        for f in os.listdir(PROTECT_DIR):
            with open(os.path.join(PROTECT_DIR, f), encoding="utf-8") as fh:
                names.update(fh.read().split())
    except FileNotFoundError:
        pass
    out = run(["dpkg-query", "-W", "-f", "${Package}\t${Essential}\t${Priority}\n"]).stdout
    for line in out.splitlines():
        cell = line.split("\t")
        if len(cell) == 3 and (cell[1] == "yes" or cell[2] == "required"):
            names.add(cell[0])
    return names


class Pool:
    """엔진이 깐 패키지와 그것을 쓰는 확장 (ADR-0036). {이름: [확장 id…]}: 주인이 없어도 다른 것이 기대어 남은 패키지는 계속 적혀 있다"""
    path = os.path.join(ENG, "packages.json")

    def __init__(self):
        self.pkgs = read_json(self.path, {})

    def save(self):
        write_json(self.path, self.pkgs)
        # 엔진이 깐 것은 auto 로 표시해 두므로(사람이 따로 깔면 apt 가 manual 로 바꾼다) 남의 autoremove 에 쓸려 가지 않게 한다
        names = sorted(self.pkgs)
        try:
            if names:
                with open(APT_KEEP, "w", encoding="utf-8") as f:
                    f.write("// Pocketop 확장 엔진이 쓴다 (ext_engine.py). 확장이 깐 패키지를 autoremove 에서 지킨다\nAPT::NeverAutoRemove {\n")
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
    """path 아래(자신 포함)의 파일·링크와 폴더"""
    files, dirs = [], []
    if os.path.isdir(path) and not os.path.islink(path):
        dirs.append(path.rstrip("/"))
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

    def note(self, code, **args):
        self.notes.append(dict(code=code, **args))

    # 기록
    def rec_path(self, ext_id):
        return os.path.join(ENG, "records", ext_id + ".json")

    def records(self):
        out = {}
        d = os.path.join(ENG, "records")
        if os.path.isdir(d):
            for f in sorted(os.listdir(d)):
                if f.endswith(".json"):
                    out[f[:-5]] = read_json(os.path.join(d, f))
        return out

    def save(self, rec):
        write_json(self.rec_path(rec["id"]), rec)

    def blob(self, ext_id, n):
        return os.path.join(ENG, "backup", ext_id, str(n))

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

    # 스크립트
    def env(self, rec, action, **more):
        keep = ("HOME", "LANG", "POCKETOP_APP_VERSION", "POCKETOP_UBUNTU", "POCKETOP_DESKTOP_UP", "WAYLAND_DISPLAY", "XDG_RUNTIME_DIR",
                "DBUS_SESSION_BUS_ADDRESS", "DISPLAY", "XDG_CURRENT_DESKTOP", "XDG_SESSION_TYPE")
        env = {k: os.environ[k] for k in keep if k in os.environ}
        env.setdefault("HOME", HOME)
        env.setdefault("POCKETOP_DESKTOP_UP", "0")
        env.update(POCKETOP_EXT_ID=rec["id"], POCKETOP_EXT_VERSION=rec["version"], POCKETOP_EXT_DIR=rec["dir"],
                   POCKETOP_EXT_CONFIG=os.path.join(CONFIG, "ext", rec["id"]), POCKETOP_EXT_STATE=os.path.join(STATE, "ext", rec["id"]),
                   POCKETOP_API=API, POCKETOP_ACTION=action, DEBIAN_FRONTEND="noninteractive",
                   PATH="%s/bin:%s:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" % (rec["dir"], BIN))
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
        limit = TIMEOUT[which]
        for item in os.environ.get("POCKETOP_ENGINE_TIMEOUTS", "").split(","):   # 시험용: install=2
            if item.startswith(which + "="):
                limit = float(item.split("=")[1])
        env = self.env(rec, action, **more)
        for d in (env["POCKETOP_EXT_CONFIG"], env["POCKETOP_EXT_STATE"] + "/log"):
            os.makedirs(d, exist_ok=True)
        with open(os.path.join(env["POCKETOP_EXT_STATE"], "log", which + ".log"), "ab") as log:
            log.write(("== %s %s %s\n" % (time.strftime("%Y-%m-%dT%H:%M:%S%z"), which, action)).encode())
            log.flush()
            try:
                p = subprocess.Popen([path], cwd=rec["dir"], env=env, stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                                     start_new_session=True)
            except OSError as e:
                log.write(("실행하지 못함: %s\n" % e).encode())
                return 126
            self.child = p
            try:
                return p.wait(limit)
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

    def reload(self, rec, action, rollback=False, purge=None):
        rc = self.script(rec, "reload", action, POCKETOP_ROLLBACK="1" if rollback else None, POCKETOP_PURGE=purge)
        if rc not in (None, 0):
            self.note("reload-failed", exit=rc)

    # ----- 설치 -----
    def check(self, m, bundle, others):
        """바꾸기 전에 보는 것 (규격 5.1 의 2 가운데 게스트에서만 알 수 있는 것) → 선언 [{path, real, mode, ifChanged, folder}]"""
        ext_id = m["id"]
        if (not isinstance(ext_id, str) or not re.fullmatch(r"[a-z0-9]+(-[a-z0-9]+)*(\.[a-z0-9]+(-[a-z0-9]+)*)?", ext_id)
                or not re.fullmatch(r"\d+\.\d+\.\d+", str(m.get("version", "")))):
            raise Reject("bad-manifest")
        if ext_id in others:
            raise Reject("already-installed", version=others[ext_id]["version"])
        # 앱이 스키마로 이미 본 것이지만, 엔진이 이 이름으로 파일을 쓰고 돌리므로 여기서도 본다
        if [n for n in m.get("commands") or [] if not isinstance(n, str) or not re.fullmatch(r"[a-z0-9][a-z0-9._-]{0,63}", n)]:
            raise Reject("bad-manifest")
        for which in ("install", "uninstall", "reload"):
            name = m.get(which)
            if name is not None and (not isinstance(name, str) or name.startswith("/") or ".." in name.split("/")):
                raise Reject("bad-manifest")
        perms = m.get("permissions") or {}
        leftovers = leftover(ext_id)[0]
        guest_files = set()
        if os.path.exists(GUEST_FILES):
            with open(GUEST_FILES, encoding="utf-8") as f:
                guest_files = set(f.read().split("\n"))
        decls = []
        for f in perms.get("files") or []:
            path = expand(f["path"])
            mode = f.get("mode", "own")
            folder = path.endswith("/")
            real = resolved(path)
            if forbidden(path) or forbidden(real):
                raise Reject("path-forbidden", path=f["path"])
            if folder and mode != "own":
                raise Reject("mode-needs-file", path=f["path"])
            if real.rstrip("/") in guest_files:
                raise Reject("path-is-guest-file", path=f["path"])
            if mode == "own":
                have, _ = tree(real)
                if folder and os.path.isdir(real) and not have:
                    pass   # 빈 폴더는 남의 것이라 할 것이 없다
                elif [p for p in have if p not in leftovers] or (not folder and os.path.isdir(real)):
                    raise Reject("own-exists", path=f["path"])
            elif os.path.isdir(real) and not os.path.islink(real.rstrip("/")):
                raise Reject("mode-needs-file", path=f["path"])
            decls.append(dict(path=f["path"], real=real, mode=mode, folder=folder, ifChanged=f.get("ifChanged", "keep")))
        for other_id, rec in others.items():   # 규격 6장 "같은 파일"
            for a in decls:
                for b in rec.get("decls", []):
                    same = a["real"].rstrip("/") == b["real"].rstrip("/")
                    nested = (a["folder"] and under(b["real"], a["real"])) or (b["folder"] and under(a["real"], b["real"]))
                    if (same and not (a["mode"] == b["mode"] and a["mode"] in ("block", "restore"))) or (nested and not same):
                        raise Reject("path-overlap", path=a["path"], other=other_id)
        for d in m.get("data") or []:
            if forbidden(expand(d)) or forbidden(resolved(expand(d))):
                raise Reject("path-forbidden", path=d)
        for name in m.get("commands") or []:
            if not os.path.isfile(os.path.join(bundle, "bin", name)):
                raise Reject("command-missing", name=name)
            if os.path.lexists(os.path.join(BIN, name)) or shutil.which(name, path="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"):
                raise Reject("command-exists", name=name)
        for which in ("install", "uninstall", "reload"):
            if m.get(which) and not os.access(os.path.join(bundle, m[which]), os.X_OK):
                raise Reject("script-missing", name=m[which])
        return decls

    def install(self, bundle):
        bundle = os.path.abspath(bundle)
        try:
            m = read_json(os.path.join(bundle, "extension.json"))
        except ValueError:
            m = None
        if not isinstance(m, dict) or "id" not in m:
            raise Reject("bad-manifest")
        rec, ready = None, False
        try:
            cancellable(True)   # 여기서부터 다 깔릴 때까지(do_install 의 끝) 그만둘 수 있다
            others = self.records()
            decls = self.check(m, bundle, others)
            perms = m.get("permissions") or {}
            ext_id = m["id"]
            rec = dict(id=ext_id, version=m["version"], state="installing", seq=1 + max([r.get("seq", 0) for r in others.values()] + [0]),
                       dir="%s/ext/%s/%s" % (OPT, ext_id, m["version"]), decls=decls, files={}, dirs=[], touched=[],
                       scripts={k: m[k] for k in ("install", "uninstall", "reload") if m.get(k)}, commands=list(m.get("commands") or []),
                       data=[expand(d) for d in m.get("data") or []], apt=list(perms.get("apt") or []),
                       scriptPackages=list(perms.get("scriptPackages") or []), before={}, packages=[], undeclaredPackages=[])
            # 5 적어 두기: 사본을 먼저 뜨고, 그다음에 기록을 쓴다 (기록이 있으면 사본도 있다)
            left_files, left_dirs = leftover(ext_id)
            left_dirs = [p for p in left_dirs if os.path.isdir(p) and not os.path.islink(p)]
            remove_path(os.path.dirname(self.blob(ext_id, 0)))
            for n, d in enumerate(decls):
                real = d["real"].rstrip("/")
                d["pre"] = None
                d["made"] = missing_parents(real)
                if d["mode"] != "own" and os.path.lexists(real):
                    copy_any(real, self.blob(ext_id, n))
                    d["pre"] = dict(blob=n, sha=digest(real))
                # own 으로 선언한 폴더가 이미 (비어) 있었으면 그 폴더는 남의 것이다: 지울 때 치우지 않는다. 지난 제거가 남긴 이 확장의 폴더는 뺀다
                d["hadDirs"] = [p for p in tree(real)[1] if p not in left_dirs] if d["mode"] == "own" else []
            # 지난 제거가 남긴 이 확장의 파일(사람이 고친 것)은 이번 설치가 덮어쓸 수 있다: 되돌릴 수 있게 사본을 뜬다
            rec["left"] = {}
            for k, p in enumerate(sorted(left_files)):
                if os.path.lexists(p) and (os.path.islink(p) or not os.path.isdir(p)):
                    copy_any(p, self.blob(ext_id, "left-%d" % k))
                    rec["left"][p] = dict(blob="left-%d" % k, sha=digest(p))
            rec["had"] = [p for p in self.homes(ext_id) if os.path.lexists(p)]   # 지난 설정·상태가 남아 있었는가: 되돌릴 때 지우지 않는다
            rec["before"] = packages()
            # 엔진이 깐 패키지 가운데 사람이 이미 제 것으로 한 것 (manual). 이번 설치가 같은 이름을 또 청하면 apt 가 manual 로 바꾸는데, 그것과 가른다
            rec["hand"] = sorted(manual() & set(Pool().pkgs))
            # 이 확장 때문에 생길 폴더: 데이터의 윗폴더와, 지난 제거 때 비지 않아 남은 것
            rec["dataMade"] = sorted({p for d in rec["data"] for p in missing_parents(d)} | set(left_dirs))
            rec["madeDirs"] = [p for p in (OPT, OPT + "/ext", OPT + "/ext/" + ext_id, BIN, CONFIG, CONFIG + "/ext", STATE + "/ext")
                               if not os.path.lexists(p)]
            ready = True   # 적어 둘 것을 다 모았다: 이제부터의 실패는 이 기록으로 되돌린다 (다 모으기 전의 기록으로 되돌리면 사본 없는 파일을 지운다)
            self.save(rec)
            die_at("recorded")
            self.do_install(rec, bundle)   # 끝에서 그만두기를 막고 state 를 installed 로 쓴다: 그 뒤로는 되돌리지 않는다
        except BaseException as e:
            cancellable(False)
            self.kill_child()
            if isinstance(e, Reject):
                raise
            code = e.code if isinstance(e, Failed) else "cancelled" if isinstance(e, (KeyboardInterrupt, SystemExit)) else "engine-error"
            args = e.args_ if isinstance(e, Failed) else {} if code == "cancelled" else {"detail": repr(e)}
            if ready:
                self.rollback(rec, crashed=False)
            elif rec is not None:   # 기록을 쓰기 전: 바꾼 것은 뜨다 만 사본뿐이다
                remove_path(os.path.dirname(self.blob(rec["id"], 0)))
            raise Failed(code, **args) from None
        ext_id = rec["id"]
        # 깔린 뒤의 뒷정리: 되돌리는 데만 쓰던 것을 버린다. 여기서 끊겨도 깔린 것은 깔린 것이다
        try:
            blobs = [self.blob(ext_id, pre["blob"]) for pre in rec.pop("left", {}).values()]
            for k in ("before", "hand", "had", "ran"):
                rec.pop(k, None)
            self.save(rec)
            for b in blobs:
                remove_path(b)
            left = read_json(os.path.join(ENG, "leftovers.json"), {})
            if left.pop(ext_id, None) is not None:
                write_json(os.path.join(ENG, "leftovers.json"), left)
        except OSError as e:
            self.note("cleanup-failed", detail=repr(e))
        return self.result(rec)

    def do_install(self, rec, bundle):
        ext_id = rec["id"]
        # 6 설치 폴더
        remove_path(rec["dir"])
        shutil.copytree(bundle, rec["dir"], symlinks=True)
        die_at("copied")
        # 7 apt: 엔진이 깐다. 아무것도 지우지 않게 --no-remove
        if rec["apt"]:
            rc, out = apt("install", "--no-remove", *rec["apt"])
            die_at("apt")
            if rc != 0:
                raise Failed("apt-failed", packages=rec["apt"], log=out[-2000:])
        # 8 스크립트: 앞뒤로 게스트를 훑어 선언 밖에 쓴 것을 찾는다
        if rec["scripts"].get("install"):
            skip = SCAN_SKIP + (rec["dir"],)
            pkgs1, files1 = packages(), scan(skip)
            rec["ran"] = True   # 이제부터는 선언 밖에 무엇이 쓰였을지 모른다
            self.save(rec)
            try:
                rc = self.script(rec, "install", "install")
            finally:   # 그만두기로 나갈 때도 훑어 둔다: 되돌릴 때 선언 밖에 생긴 것을 치울 수 있게
                die_at("script")
                files2, pkgs2 = scan(skip), packages()
                new_paths = sorted(p for p in files2 if p not in files1)
                touched = sorted(p for p in files2 if p in files1 and files2[p] != files1[p] and (os.path.islink(p) or not os.path.isdir(p)))
                rec["scan"] = dict(new=new_paths, touched=touched, dpkg=pkgs1 != pkgs2)
                self.save(rec)
            if rc != 0:
                raise Failed("script-timeout" if rc == "timeout" else "script-failed", script="install", exit=rc,
                             log=self.log_tail(ext_id, "install"))
            self.check_packages(pkgs1, pkgs2)
        self.reload(rec, "install")
        # 9 기록
        self.record_files(rec)
        self.record_packages(rec)
        # 명령 내놓기 (규격 4.1, 4.2: 사용자의 셸에서 쳐도 확장의 환경이 채워진다)
        for name in rec["commands"]:
            os.makedirs(BIN, exist_ok=True)
            with open(os.path.join(BIN, name), "w", encoding="utf-8") as f:
                f.write("#!/bin/sh\n# Pocketop 확장 엔진이 만든 파일: 확장 %s 의 명령\n" % ext_id)
                for k in ("POCKETOP_EXT_ID", "POCKETOP_EXT_VERSION", "POCKETOP_EXT_DIR", "POCKETOP_EXT_CONFIG", "POCKETOP_EXT_STATE", "POCKETOP_API"):
                    f.write("export %s='%s'\n" % (k, self.env(rec, "")[k]))
                f.write("exec '%s/bin/%s' \"$@\"\n" % (rec["dir"], name))
            os.chmod(os.path.join(BIN, name), 0o755)
        die_at("commands")
        cancellable(False)   # 여기까지 온 그만두기는 늦었다: 다 깔렸다
        rec["state"] = "installed"
        rec.pop("scan", None)
        self.save(rec)

    def check_packages(self, before, after):
        """스크립트가 하면 안 되는 것 (규격 3.10, 5.1): 패키지 지우기, 낮은 판으로 바꾸기, 보호 패키지 건드리기"""
        guard = protected()
        gone = sorted(n for n in before if n not in after)
        changed = sorted(n for n in before if n in after and before[n] != after[n])
        lowered = [n for n in changed if run(["dpkg", "--compare-versions", after[n], "lt", before[n]]).returncode == 0]
        guarded = [n for n in changed if n in guard and n not in lowered]
        if gone or lowered or guarded:
            want = ["%s=%s" % (n, before[n]) for n in gone + lowered + guarded]
            rc, _ = apt("install", "--allow-downgrades", "--no-remove", *want)
            now = packages()
            unrestored = [n for n in gone + lowered + guarded if now.get(n) != before[n]]
            if rc != 0 or unrestored:
                self.note("package-restore-failed", packages=unrestored or gone + lowered + guarded)
            if gone:
                raise Failed("package-removed", packages=gone)
            if lowered:
                raise Failed("package-downgraded", packages=lowered)
            raise Failed("protected-changed", packages=guarded)

    def record_files(self, rec):
        """선언한 경로에 생긴 파일과 지문, 선언 밖에 새로 생긴 파일"""
        files, dirs = {}, []
        for n, d in enumerate(rec["decls"]):
            real = d["real"].rstrip("/")
            if d["mode"] == "own":
                fs, ds = tree(real)
                dirs += [p for p in ds if p not in d.get("hadDirs", [])]
                for p in fs:
                    files[p] = dict(mode="own", sha=digest(p), decl=n)
            elif os.path.lexists(real):
                files[real] = dict(mode=d["mode"], sha=digest(real), decl=n)
            d["sha"] = digest(real)
            dirs += d.get("made", [])
        scanned = rec.get("scan") or {}
        declared = [d["real"] for d in rec["decls"]]
        quiet = [os.path.join(CONFIG, "ext", rec["id"]), os.path.join(STATE, "ext", rec["id"])] + rec["data"]
        owned = set()
        if scanned.get("dpkg"):   # 스크립트가 깐 패키지의 파일은 dpkg 의 것이다. 깐 뒤에 바꾼 것만 센다
            new = [n for n in packages() if n not in rec["before"]]
            if new:
                for line in run(["dpkg-query", "-L", *new]).stdout.splitlines():
                    owned.add(line.strip())
                for line in run(["dpkg", "--verify", *new]).stdout.splitlines():
                    cell = line.split()
                    if cell and cell[-1] in owned and "5" in cell[0]:
                        owned.discard(cell[-1])
                        rec["touched"].append(cell[-1])

        def counted(p):
            if any(under(p, x) for x in declared + quiet) or p in owned:
                return False
            return not (scanned.get("dpkg") and DPKG_NOISE.match(p))

        for p in scanned.get("new", []):
            if counted(p) and p not in files and os.path.lexists(p):
                if os.path.isdir(p) and not os.path.islink(p):
                    dirs.append(p)
                else:
                    files[p] = dict(mode="undeclared", sha=digest(p))
        rec["touched"] = sorted(set(rec["touched"]) | {p for p in scanned.get("touched", []) if counted(p)})
        rec["files"], rec["dirs"] = files, sorted(set(dirs))

    def record_packages(self, rec):
        """이 설치로 생긴 패키지를 적고, 엔진이 깐 것으로 표시한다 (ADR-0036)"""
        now, before = packages(), rec["before"]
        new = sorted(n for n in now if n not in before)
        self.pool = self.pool or Pool()
        hand = manual()
        asked = set(rec["apt"]) | set(rec["scriptPackages"])
        rec["undeclaredPackages"] = sorted(n for n in new if n in hand and n not in asked)   # 따라온 것(auto)은 밝힐 것이 아니다
        for n in rec["undeclaredPackages"]:
            self.note("undeclared-package", name=n)
        flipped = self.flipped(rec, hand)
        if new or flipped:
            run(["apt-mark", "auto", *new, *flipped])
        for n in new:
            self.pool.pkgs.setdefault(n, [])
            if rec["id"] not in self.pool.pkgs[n]:
                self.pool.pkgs[n].append(rec["id"])
        for n in asked | set(flipped):   # 다른 확장이 먼저 깐 패키지를 이 확장도 청했다 (선언했거나, 스크립트가 apt 로): 둘 다의 것이다 (규격 5.3)
            if n in self.pool.pkgs and rec["id"] not in self.pool.pkgs[n]:
                self.pool.pkgs[n].append(rec["id"])
        rec["packages"] = sorted(n for n, owners in self.pool.pkgs.items() if rec["id"] in owners)
        self.pool.save()

    def flipped(self, rec, hand):
        """엔진이 깐 패키지인데 이번 설치 동안 manual 로 바뀐 것: 이 설치의 apt 가 바꾼 것이라 auto 로 되돌린다"""
        return sorted(n for n in self.pool.pkgs if n in hand and n not in rec.get("hand", []))

    def rollback(self, rec, crashed):
        """깔기 전으로 (규격 5.1 "실패하면", "끊기면"). 여러 번 해도 같은 결과다"""
        ext_id = rec["id"]
        scanned = rec.get("scan")
        for name in rec["commands"]:
            p = os.path.join(BIN, name)
            if os.path.isfile(p):   # 이 설치가 쓴 것만: 같은 이름의 남의 명령은 설치 전에 거절했지만, 끊긴 뒤에는 그 사이를 모른다
                with open(p, encoding="utf-8", errors="replace") as f:
                    if ("확장 %s 의 명령" % ext_id) in f.read(400):
                        os.unlink(p)
        made = list(rec.get("dirs", []))
        keep = leftover(ext_id)[0]

        def back_to(pre, path):
            if digest(path) == pre["sha"]:
                return
            blob = self.blob(ext_id, pre["blob"])
            if os.path.lexists(blob):
                put_back(blob, path)
            else:   # 지난 되돌리기가 사본을 버린 뒤에 끊겼고, 그 사이에 파일이 또 바뀌었다
                self.note("file-failed", path=path, detail="no-backup")

        for d in rec["decls"]:
            real = d["real"].rstrip("/")
            made += d.get("made", [])
            if d["mode"] == "own":
                fs, ds = tree(real)
                for p in fs:
                    if p not in keep:
                        remove_path(p)
                made += [p for p in ds if p not in d.get("hadDirs", [])]
            elif d.get("pre"):
                back_to(d["pre"], real)
            else:
                remove_path(real)
        for p, pre in (rec.get("left") or {}).items():   # 지난 제거가 남긴 파일을 이번 설치가 덮어썼으면 그때 것으로
            back_to(pre, p)
        # 선언 밖에 새로 생긴 파일: 방금 훑은 것이 있을 때만, 홈 밖의 것만 지운다 (홈은 사람과 데스크탑이 같이 쓴다, ADR-0036)
        if scanned and not crashed:
            for p in sorted(scanned.get("new", []), key=len, reverse=True):
                if any(under(p, d["real"]) for d in rec["decls"]):
                    continue
                if under(p, HOME):
                    if not under(p, os.path.join(CONFIG, "ext", ext_id)) and not under(p, os.path.join(STATE, "ext", ext_id)):
                        self.note("undeclared-left", path=p)
                elif os.path.isdir(p) and not os.path.islink(p):
                    made.append(p)
                else:
                    remove_path(p)
            for p in scanned.get("touched", []):
                self.note("undeclared-touched", path=p)
        elif rec.get("ran"):   # 스크립트는 돌았는데 훑은 것이 없거나(그 사이에 죽음), 끊긴 뒤라 사람이 한 일과 가를 수 없다
            self.note("undeclared-unknown")
        prune_dirs(made)
        # 패키지: 깔기 전에 없던 것 가운데, 선언했거나 따라온 것(auto). 끊긴 뒤에는 그 사이 사람이 깐 것일 수 있는 나머지를 남긴다
        dpkg_configure()
        before, now = rec.get("before"), packages()
        self.pool = self.pool or Pool()
        if before is None:   # 깔기 전 목록이 없으면 무엇이 새것인지 모른다: 하나도 지우지 않는다 (없는 목록과 견주면 모든 패키지가 새것이 된다)
            self.note("packages-unknown")
            before = now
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
        stuck = [n for n, why in self.purge(new, ours=new).items() if why in ("apt-failed", "needed")]
        if stuck:   # 지금 못 지운 것은 주인 없는 것으로 장부에 둔다: 다음 제거 때 다시 지워 본다
            run(["apt-mark", "auto", *stuck])
            for n in stuck:
                self.pool.pkgs.setdefault(n, [])
        now = packages()
        for n in list(self.pool.pkgs):
            self.pool.pkgs[n] = [o for o in self.pool.pkgs[n] if o != ext_id]
            if not self.pool.pkgs[n] and n not in now:
                del self.pool.pkgs[n]
        self.pool.save()
        if os.path.isdir(rec["dir"]):
            self.reload(rec, "install", rollback=True)
        remove_path(rec["dir"])
        remove_path(os.path.dirname(self.blob(ext_id, 0)))
        # 확장의 설정·상태 폴더: 이번 설치로 생긴 것이면 통째로, 지난 설치의 것이 남아 있었으면 그대로 둔다 (그 안에서 무엇이 바뀌었는지는 모른다)
        for d in self.homes(ext_id):
            if d not in rec.get("had", []):
                remove_path(d)
        prune_dirs(rec.get("madeDirs", []))
        remove_path(self.rec_path(ext_id))

    def purge(self, names, ours=()):
        """names 를 설정까지 지운다. 기록 밖의 패키지를 끌고 가는 것, 사람이 따로 깐 것, 보호 목록은 남긴다 → 남긴 것 {이름: 까닭}.
        ours: manual 표시가 있어도 엔진의 것으로 보는 이름 (되돌릴 때: 아직 auto 로 바꾸기 전이다)"""
        kept = {}
        now, hand, guard = packages(), manual(), protected()
        want = set()
        for n in names:
            if n not in now:
                continue
            if n in guard:
                kept[n] = "protected"
            elif n in hand and n not in ours:
                kept[n] = "user-installed"
            else:
                want.add(n)
        if want:
            dpkg_configure()   # 지난번에 지우다 끊겼으면 미리 돌려 보기부터 막힌다
        while want:
            gone = would_remove(want)
            if gone is None:
                for n in want:
                    kept[n] = "apt-failed"
                want = set()
                break
            if gone <= want:
                break
            # 하나씩 돌려 보아 밖의 것을 끌고 가는 패키지를 뺀다. 뺀 것에 기대던 것은 다음 바퀴에서 빠진다
            drop = {n for n in want if not ((would_remove({n}) or {""}) <= want)}
            if not drop:
                drop = set(want)
            for n in drop:
                kept[n] = "needed"
            want -= drop
        if want:
            rc, out = apt("purge", *sorted(want))
            if rc != 0:
                left = [n for n in want if n in packages()]
                for n in left:
                    kept[n] = "apt-failed"
                self.note("package-remove-failed", packages=left, log=out[-2000:])
        for n, why in sorted(kept.items()):
            self.note("package-left", name=n, why=why)
        return kept

    # ----- 제거 -----
    def changed(self, rec):
        """설치 뒤에 바뀐 restore 파일 가운데 물어야 하는 것 (ifChanged: restore)"""
        later = self.later(rec)
        return sorted(d["path"] for d in rec["decls"] if d["mode"] == "restore" and d["ifChanged"] == "restore"
                      and d["real"] not in later and digest(d["real"]) != d.get("sha"))

    def later(self, rec):
        """이 확장이 선언한 파일(restore·block)을 같은 방식으로 나중에 선언한 확장 가운데 가장 먼저 깔린 것 {경로: 그 확장의 기록} (규격 6장 "쌓인 사본")"""
        out = {}
        mine = {d["real"]: d["mode"] for d in rec["decls"] if d["mode"] in ("restore", "block")}
        for other in sorted(self.records().values(), key=lambda r: r.get("seq", 0)):
            if other["id"] != rec["id"] and other.get("seq", 0) > rec.get("seq", 0) and other["state"] != "installing":
                for d in other["decls"]:
                    if mine.get(d["real"]) == d["mode"] and d["real"] not in out:
                        out[d["real"]] = other
        return out

    def plan(self, ext_id):
        rec = self.records().get(ext_id)
        if not rec:
            raise Reject("not-installed")
        return dict(id=ext_id, version=rec["version"], changed=self.changed(rec),
                    data=[p for p in rec["data"] + self.homes(ext_id) if os.path.lexists(p)])

    def uninstall(self, ext_id, purge=False, changed="restore"):
        rec = self.records().get(ext_id)
        if not rec:
            raise Reject("not-installed")
        if rec["state"] == "installing":
            self.rollback(rec, crashed=True)
            return dict(id=ext_id, version=rec["version"], notes=self.notes)
        if rec["state"] != "removing":   # 고른 것을 먼저 적는다: 끊겨도 같은 답으로 이어 간다
            rec.update(state="removing", purge=bool(purge), changedChoice=changed, done=[], report=dict(kept=[], restored=[], removed=[]))
            self.save(rec)
        report, done = rec["report"], rec["done"]

        def step(name, fn):
            if name in done:
                return
            die_at("un-" + name)
            try:
                fn()
            except Exception as e:   # 제거는 멈추지 않는다 (규격 5.3)
                self.note("step-failed", step=name, detail=repr(e))
            done.append(name)
            self.save(rec)

        flag = "1" if rec["purge"] else None

        def script():
            rc = self.script(rec, "uninstall", "uninstall", POCKETOP_PURGE=flag)
            if rc not in (None, 0):
                self.note("uninstall-script-failed", exit=rc)
        step("script", script)
        step("files", lambda: self.remove_files(rec, report))
        step("packages", lambda: self.remove_packages(rec))
        step("reload", lambda: self.reload(rec, "uninstall", purge=flag))

        def tidy():
            for name in rec["commands"]:
                remove_path(os.path.join(BIN, name))
            remove_path(rec["dir"])
            prune_dirs([os.path.dirname(rec["dir"]), OPT + "/ext", BIN, OPT])
            if rec["purge"]:
                for p in self.homes(ext_id) + [p for p in rec["data"] if not forbidden(p)]:
                    remove_path(p)
            # 이 확장 때문에 생긴 폴더 가운데 빈 것 (데이터를 남기면 그것을 품은 폴더는 비지 않아 남는다)
            prune_dirs(self.homes(ext_id) + [os.path.join(CONFIG, "ext"), CONFIG, os.path.join(STATE, "ext")] + rec.get("dataMade", [])
                       + rec.get("dirs", []) + [p for d in rec["decls"] for p in d.get("made", [])])
            remove_path(os.path.dirname(self.blob(ext_id, 0)))
        step("tidy", tidy)
        left = read_json(os.path.join(ENG, "leftovers.json"), {})
        mine = sorted(k["path"] for k in report["kept"] if k.get("mode") == "own")
        made = sorted(p for p in set(rec.get("dataMade", []) + rec.get("dirs", []) + [p for d in rec["decls"] for p in d.get("made", [])])
                      if os.path.isdir(p))
        if mine or made or ext_id in left:
            left[ext_id] = dict(files=mine, dirs=made)
            if not mine and not made:
                del left[ext_id]
            write_json(os.path.join(ENG, "leftovers.json"), left)
        remove_path(self.rec_path(ext_id))
        self.sweep()
        return dict(id=ext_id, version=rec["version"], kept=report["kept"], restored=report["restored"], touched=rec.get("touched", []),
                    replacedDays=REPLACED_DAYS, notes=self.notes)

    def aside(self, ext_id, path, src):
        """치워 두는 판 (규격 3.3): replaced/<날짜>-<id>/<경로> 에 두고 REPLACED_DAYS 뒤에 엔진이 지운다"""
        dst = os.path.join(ENG, "replaced", "%s-%s" % (time.strftime("%Y%m%d"), ext_id), path.lstrip("/"))
        copy_any(src, dst)
        return dst

    def sweep(self):
        d = os.path.join(ENG, "replaced")
        limit = time.strftime("%Y%m%d", time.localtime(time.time() - REPLACED_DAYS * 86400))
        for name in os.listdir(d) if os.path.isdir(d) else []:
            if name[:8] < limit:
                shutil.rmtree(os.path.join(d, name), ignore_errors=True)

    def remove_files(self, rec, report):
        """규격 5.3 의 4: 기록의 파일을 방식대로 치운다. 설치 뒤에 바뀐 파일은 남긴다 (결정 37)"""
        ext_id = rec["id"]
        later = self.later(rec)

        def tell(kind, entry):   # 끊긴 뒤 다시 돌아도 한 줄만
            report[kind][:] = [e for e in report[kind] if e["path"] != entry["path"]] + [entry]

        for d in rec["decls"]:
            real = d["real"].rstrip("/")
            if d["mode"] == "own":
                continue
            now, pre = digest(real), d.get("pre")
            blob = self.blob(ext_id, pre["blob"]) if pre else None
            heir = later.get(real)
            if heir:
                # 나중 확장이 이 파일을 또 바꿨다: 내 사본(처음 것)과 내가 만든 윗폴더를 그 확장에 물려준다. 그 확장을 지울 때 처음으로 돌아간다
                for k, od in enumerate(heir["decls"]):
                    if od["real"].rstrip("/") == real and od["mode"] == d["mode"]:
                        if pre:
                            copy_any(blob, self.blob(heir["id"], k))
                            od["pre"] = dict(blob=k, sha=pre["sha"])
                        else:
                            remove_path(self.blob(heir["id"], k))
                            od["pre"] = None
                        od["made"] = sorted(set(od.get("made", [])) | set(d.get("made", [])))
                self.save(heir)
                rec["dirs"] = [p for p in rec.get("dirs", []) if p not in d.get("made", [])]   # 이제 그 확장의 폴더다
                d["made"] = []
                if d["mode"] == "restore":
                    continue   # 파일은 건드리지 않는다
            if (now is None and (not pre or d["mode"] == "block")) or (pre and now == pre["sha"]):
                continue   # 없던 파일이 지금도 없다 · 줄 묶음을 넣은 파일을 사람이 지웠다 · 이미 처음 것이다
            if d["mode"] == "block":
                if now == d.get("sha") and not heir:   # 설치 뒤 그대로: 처음 것으로 통째
                    put_back(blob, real) if pre else remove_path(real)
                else:
                    try:
                        with open(real, encoding="utf-8", errors="surrogateescape", newline="") as f:
                            text = f.read()
                        rest = strip_block(text, ext_id)
                        if rest != text:
                            if not rest and not pre and not heir:
                                remove_path(real)
                            else:
                                with open(real, "w", encoding="utf-8", errors="surrogateescape", newline="") as f:
                                    f.write(rest)
                    except OSError as e:
                        self.note("file-failed", path=d["path"], detail=repr(e))
                continue
            # restore. 설치 뒤에 바뀐 것에는 사람이 지운 것도 든다 (now 가 None)
            if now == d.get("sha") or (d["ifChanged"] == "restore" and rec["changedChoice"] == "restore"):
                if now != d.get("sha"):   # 바뀌어 있던 판은 치워 둔다
                    entry = dict(path=d["path"])
                    if now is not None:
                        entry["replaced"] = self.aside(ext_id, real, real)
                    tell("restored", entry)
                    self.save(rec)   # 치워 둔 자리를 잃지 않게: 여기서 끊기면 다시 돌 때는 이미 처음 것이라 이 줄을 다시 만들지 못한다
                put_back(blob, real) if pre else remove_path(real)
            else:
                kept = dict(path=d["path"], mode="restore", why="changed" if now is not None else "deleted")
                if pre:
                    kept["original"] = self.aside(ext_id, real, blob)
                tell("kept", kept)
        for p, f in sorted(rec["files"].items(), key=lambda kv: len(kv[0]), reverse=True):
            if f["mode"] not in ("own", "undeclared"):
                continue
            now = digest(p)
            if now is None:
                continue
            if f["mode"] == "undeclared" and under(p, HOME):
                tell("kept", dict(path=p, mode="undeclared", why="home"))   # 사람·데스크탑의 것일 수 있다 (ADR-0036)
            elif now != f["sha"]:
                tell("kept", dict(path=p, mode=f["mode"], why="changed"))
            else:
                remove_path(p)
        for d in rec["decls"]:   # 설치 뒤에 사람이 선언한 폴더에 둔 파일
            if d["mode"] == "own" and d["folder"]:
                for p in tree(d["real"])[0]:
                    if p not in rec["files"]:
                        tell("kept", dict(path=p, mode="own", why="added"))
        prune_dirs(rec.get("dirs", []) + [p for d in rec["decls"] for p in d.get("made", [])])

    def remove_packages(self, rec):
        """규격 5.3 의 5: 이 확장 때문에 깔린 것 가운데 다른 확장이 쓰지 않고 사람이 따로 깔지 않은 것"""
        ext_id = rec["id"]
        self.pool = self.pool or Pool()
        for n in list(self.pool.pkgs):
            self.pool.pkgs[n] = [o for o in self.pool.pkgs[n] if o != ext_id]
        hand, now = manual(), packages()
        for n in list(self.pool.pkgs):
            if n not in now:
                del self.pool.pkgs[n]
            elif n in hand:   # 사람이 따로 깔았다: 이제 그 사람의 것이다
                if n in rec.get("packages", []) or not self.pool.pkgs[n]:
                    self.note("package-left", name=n, why="user-installed")
                del self.pool.pkgs[n]
        self.pool.save()
        self.purge([n for n, owners in self.pool.pkgs.items() if not owners])
        now = packages()
        for n in list(self.pool.pkgs):
            if n not in now:
                del self.pool.pkgs[n]
        self.pool.save()

    # ----- 끊긴 뒤 -----
    def recover(self):
        """끊긴 일마다 {id, version, was, now, notes, …}. 끊긴 제거는 제거의 결과(남긴 파일·되돌린 파일)를 그대로 싣는다: 처음 청한 쪽은 그것을 받지 못했다"""
        out = []
        for ext_id, rec in self.records().items():
            if rec["state"] == "installed":
                continue
            outer, self.notes = self.notes, []   # 알림은 그 확장의 것끼리
            try:
                if rec["state"] == "installing":
                    self.rollback(rec, crashed=True)
                    out.append(dict(id=ext_id, version=rec["version"], was="installing", now="rolled-back", notes=self.notes))
                else:
                    out.append(dict(self.uninstall(ext_id), was="removing", now="removed"))
            finally:
                self.notes = outer
        d = os.path.join(ENG, "backup")
        for name in os.listdir(d) if os.path.isdir(d) else []:   # 기록을 쓰기 전에 죽어 남은 사본
            if name not in self.records():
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

    def result(self, rec):
        return dict(id=rec["id"], version=rec["version"], dir=rec["dir"], packages=rec["packages"],
                    undeclaredPackages=rec["undeclaredPackages"], touched=rec["touched"],
                    undeclaredFiles=sorted(p for p, f in rec["files"].items() if f["mode"] == "undeclared"), notes=self.notes)


def protect(name):
    if not re.fullmatch(r"[a-z0-9-]+", name):
        raise Reject("bad-name")
    mine = set(Pool().pkgs)
    os.makedirs(PROTECT_DIR, exist_ok=True)
    names = sorted(n for n in packages() if n not in mine)
    with open(os.path.join(PROTECT_DIR, name + ".list"), "w", encoding="utf-8") as f:
        f.write("\n".join(names) + "\n")
    return dict(name=name, count=len(names))


def main(argv):
    if not argv or argv[0] not in ("install", "plan-uninstall", "uninstall", "recover", "list", "protect"):
        sys.stderr.write(__doc__)
        return 2
    cmd, args = argv[0], argv[1:]
    os.makedirs(ENG, exist_ok=True)
    lock = open(os.path.join(ENG, "lock"), "w")
    try:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except OSError:
        print(json.dumps(dict(ok=False, error=dict(code="busy"))))
        return 3

    cancellable(False)   # 그만두기는 설치의 한가운데에서만 듣는다 (Engine.install)
    eng = Engine()
    recovered = []

    def answer(ok, code, **more):
        out = dict(ok=ok, **more)
        if recovered:
            out["recovered"] = recovered
        print(json.dumps(out, ensure_ascii=False))
        return code

    try:
        if cmd in ("install", "uninstall") and any(r["state"] != "installed" for r in eng.records().values()):
            recovered = eng.recover()["recovered"]   # 끊긴 일이 남아 있으면 그것부터
        if cmd == "install" and len(args) == 1:
            result = eng.install(args[0])
        elif cmd == "plan-uninstall" and len(args) == 1:
            result = eng.plan(args[0])
        elif cmd == "uninstall" and args:
            opts = args[1:]
            changed = opts[opts.index("--changed") + 1] if "--changed" in opts and opts.index("--changed") + 1 < len(opts) else "restore"
            if changed not in ("restore", "keep") or [o for o in opts if o not in ("--purge", "--changed", "restore", "keep")]:
                raise Reject("usage")
            mine = [r for r in recovered if r["id"] == args[0]]
            if mine:   # 지우려던 것이 끊긴 일이었다: 방금 되돌렸거나 (처음 고른 답으로) 마저 지웠다. 그 결과가 답이다
                result = mine[0]
                recovered = [r for r in recovered if r["id"] != args[0]]
            else:
                result = eng.uninstall(args[0], purge="--purge" in opts, changed=changed)
        elif cmd == "recover" and not args:
            result = eng.recover()
        elif cmd == "list" and not args:
            result = dict(extensions=[dict(id=r["id"], version=r["version"], state=r["state"], packages=r.get("packages", []))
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
