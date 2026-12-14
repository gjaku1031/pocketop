#!/usr/bin/python3
"""확장 엔진(guest/rootfs/usr/local/lib/deck/ext_engine.py)의 시험 (#33): 진짜 apt·dpkg 가 있는 우분투 컨테이너 안에서 돈다.
직접 부르지 않는다: tools/rootfs/ext-engine-test.sh 가 버리는 컨테이너를 만들어 이 파일을 root 로 돌린다 (게스트처럼 계정 하나).

네트워크는 쓰지 않는다. 시험용 패키지를 dpkg-deb 로 지어 file: 저장소에 두고 apt 가 그것만 보게 한다:
  pkt-app → pkt-lib ← pkt-other   같이 쓰는 의존
  pkt-term → pkt-lib ← pkt-kwin, pkt-clip   데스크탑보다 먼저 깐 확장의 것과 데스크탑의 것 (ext_engine_fresh_test.py)
  pkt-either → pkt-clip | pkt-solo, pkt-pre → pkt-virtual (pkt-gives 가 Provides)   고르는 의존, 가상 패키지와 Pre-Depends
  pkt-fan → pkt-fan-lib ⇢ pkt-app, pkt-kwin ⇢ pkt-other, pkt-term ⇢ pkt-other   추천(Recommends, ⇢)만 하는 것
  pkt-bad                          설치 스크립트가 실패하는 패키지 (apt 실패)
  pkt-slow                         설치 스크립트가 5초 걸리는 패키지 (apt 도중에 그만두기)
  pkt-solo, pkt-user               혼자인 패키지, 사람이 먼저 깔아 둔 패키지
  pkt-up 1.0 → 2.0 ← pkt-need      깔려 있던 패키지(1.0)를 올리게 만드는 패키지. 판마다 파일 이름이 다르다
  pkt-conf                         설정 파일이 든 패키지. 시험 전부터 설정만 남은 상태(rc)다
  그리고 extensions/schema/examples, extensions/examples, extensions 의 manifest 가 적은 이름마다 빈 패키지 하나

모든 시험의 끝은 같다: 패키지 집합과 파일(경로·내용)이 시험 전과 같은가.
떨어진 시험이 남긴 것은 치우고 다음 시험으로 간다 (EngineBase.clean): 하나가 떨어져 뒤의 시험이 줄줄이 떨어지면 까닭을 찾기 어렵다.
"""
import contextlib
import glob
import hashlib
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import traceback
import unittest

sys.dont_write_bytecode = True
REPO = os.environ.get("POCKETOP_REPO", "/repo")
ENGINE = os.path.join(REPO, "guest/rootfs/usr/local/lib/deck/ext_engine.py")
EXAMPLES = os.path.join(REPO, "extensions/schema/examples")
INSTALLABLE = os.path.join(REPO, "extensions/examples")
HOME = "/home/ubuntu"
DEBS = "/srv/pkt-repo"
STATE = HOME + "/.local/state/pocketop"
CONFIG = HOME + "/.config/pocketop"
# 견주지 않는 곳: 가짜 파일 시스템, apt·dpkg 의 장부와 캐시, 시험 자료, 엔진의 장부
SKIP = ("/proc", "/sys", "/dev", "/run", "/tmp", "/var/cache", "/var/log", "/var/lib/apt", "/var/lib/dpkg", "/etc/ld.so.cache",
        REPO, DEBS, STATE + "/engine", HOME + "/.cache")
# 떨어진 시험을 치울 때 내용까지 되돌리는 곳. 그 밖의 파일은 패키지의 것이라 apt 가 되돌린다
KEPT = (HOME, "/etc", "/opt", "/usr/local", "/var/lib/deck")
SHELLS = (CONFIG, CONFIG + "/ext", STATE, STATE + "/ext", HOME + "/.config", HOME + "/.local", HOME + "/.local/state")


def load(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


def sh(cmd, check=True, **kw):
    r = subprocess.run(cmd, shell=isinstance(cmd, str), stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                       env=dict(os.environ, DEBIAN_FRONTEND="noninteractive", HOME=HOME), **kw)
    if check and r.returncode != 0:
        raise AssertionError("실패: %s\n%s" % (cmd, r.stdout[-3000:]))
    return r.stdout


def deb(name, depends="", postinst=None, version="9999:1.0", files=None, conffiles=(), fname=None, control=""):
    """시험용 패키지를 짓는다. 판이 높은 까닭: 진짜 패키지의 Breaks(< 판)에 걸리지 않게. files: {경로: 내용} (없으면 marker 하나)"""
    d = tempfile.mkdtemp()
    os.makedirs(d + "/DEBIAN")
    for path, text in (files or {"/usr/share/%s/marker" % name: name + "\n"}).items():
        os.makedirs(os.path.dirname(d + path), exist_ok=True)
        with open(d + path, "w") as f:
            f.write(text)
    with open(d + "/DEBIAN/control", "w") as f:
        f.write("Package: %s\nVersion: %s\nArchitecture: all\nMaintainer: Test <test@example.com>\nDescription: test package\n%s" % (name, version, control))
        if depends:
            f.write("Depends: %s\n" % depends)
    if conffiles:
        with open(d + "/DEBIAN/conffiles", "w") as f:
            f.write("".join(c + "\n" for c in conffiles))
    if postinst:
        with open(d + "/DEBIAN/postinst", "w") as f:
            f.write("#!/bin/sh\n" + postinst + "\n")
        os.chmod(d + "/DEBIAN/postinst", 0o755)
    out = "%s/%s.deb" % (DEBS, fname or name)
    sh(["dpkg-deb", "--root-owner-group", "--build", d, out])
    shutil.rmtree(d)


def make_repo():
    os.makedirs(DEBS, exist_ok=True)
    names = {"pkt-solo", "pkt-user"}
    for f in glob.glob(EXAMPLES + "/*/extension.json") + glob.glob(INSTALLABLE + "/*/extension.json") + glob.glob(os.path.dirname(INSTALLABLE) + "/*/extension.json"):
        p = load(f).get("permissions", {})
        names.update(p.get("apt", []) + p.get("scriptPackages", []))
    for n in sorted(names):
        deb(n)
    deb("pkt-lib")
    deb("pkt-app", depends="pkt-lib")
    deb("pkt-other", depends="pkt-lib")
    deb("pkt-term", depends="pkt-lib", control="Recommends: pkt-other\n")
    deb("pkt-kwin", depends="pkt-lib", control="Recommends: pkt-other\n")
    deb("pkt-fan", depends="pkt-fan-lib")
    deb("pkt-fan-lib", control="Recommends: pkt-app\n")
    deb("pkt-clip")
    deb("pkt-either", depends="pkt-clip | pkt-solo")
    deb("pkt-gives", control="Provides: pkt-virtual\n")
    deb("pkt-pre", control="Pre-Depends: pkt-virtual\n")
    deb("pkt-bad", postinst="exit 1")
    deb("pkt-protected", depends="pkt-lib", control="Protected: yes\n")   # systemd-sysv 처럼
    deb("pkt-brings", depends="pkt-protected")
    deb("pkt-account", postinst="test -e /tmp/pkt-account")   # dbus 처럼 계정이 있어야 설정되는 것
    deb("pkt-slow", postinst="touch /tmp/pkt-slow-started; sleep 5")
    for v in ("1", "2"):   # 판이 든 이름의 파일(libfoo.so.1.2 처럼)과, 판마다 내용만 다른 파일
        deb("pkt-up", version="9999:%s.0" % v, fname="pkt-up_" + v,
            files={"/usr/lib/pkt-up/libpktup.so.%s.0" % v: "v%s\n" % v, "/usr/share/pkt-up/data": "data %s\n" % v})
    deb("pkt-need", depends="pkt-up (>= 9999:2.0)")
    deb("pkt-conf", files={"/etc/pkt-conf.conf": "default\n"}, conffiles=["/etc/pkt-conf.conf"])
    with open(DEBS + "/Packages", "w") as idx:
        for f in sorted(glob.glob(DEBS + "/*.deb")):
            idx.write(sh(["dpkg-deb", "-f", f]).strip() + "\n")
            with open(f, "rb") as fh:
                data = fh.read()
            idx.write("Filename: ./%s\nSize: %d\nSHA256: %s\n\n" % (os.path.basename(f), len(data), hashlib.sha256(data).hexdigest()))
    for f in glob.glob("/etc/apt/sources.list.d/*") + ["/etc/apt/sources.list"]:
        if os.path.exists(f):
            os.rename(f, f + ".off")
    with open("/etc/apt/sources.list.d/pkt.list", "w") as f:
        f.write("deb [trusted=yes] file:%s ./\n" % DEBS)
    with open("/etc/apt/apt.conf.d/00pkt-test", "w") as f:
        f.write('APT::Sandbox::User "root";\n')
    sh("apt-get update")


def snapshot():
    """(패키지와 상태, {경로: 내용의 지문})"""
    pkgs = sorted(sh(["dpkg-query", "-W", "-f", "${Package} ${db:Status-Abbrev}\n"]).split("\n"))
    files, stack = {}, ["/"]
    while stack:
        d = stack.pop()
        for e in os.scandir(d):
            p = e.path
            if p in SKIP:
                continue
            if e.is_symlink():
                files[p] = "link:" + os.readlink(p)
            elif e.is_dir():
                if p not in SHELLS:
                    files[p] = "dir"
                stack.append(p)
            elif e.is_file():
                with open(p, "rb") as fh:
                    files[p] = hashlib.sha256(fh.read()).hexdigest()
    return pkgs, files


def descendants():
    """이 시험이 띄운 프로세스와 그 자손"""
    kids = {}
    for stat in glob.glob("/proc/[0-9]*/stat"):
        with contextlib.suppress(OSError):   # 그 사이 끝난 것
            pid, rest = read(stat).split(" ", 1)
            kids.setdefault(int(rest.rsplit(")", 1)[1].split()[1]), []).append(int(pid))
    found, stack = [], [os.getpid()]
    while stack:
        new = kids.get(stack.pop(), [])
        found += new
        stack += new
    return found


def remove(path):
    if os.path.isdir(path) and not os.path.islink(path):
        shutil.rmtree(path)
    elif os.path.lexists(path):
        os.unlink(path)


def like_the_phone():
    """앱이 띄운 프로세스는 이 넷이 막힌 채 뜨고 자식도 그것을 물려받는다 (#114, 폰에서 잰 SigBlk 5204). 막힌 신호는 처리기를 달아도 오지 않는다"""
    signal.pthread_sigmask(signal.SIG_BLOCK, {signal.SIGTERM, signal.SIGPIPE, signal.SIGUSR1, signal.SIGQUIT})


def start_install(b, phone=True):
    """그만두거나 죽일 설치를 띄운다"""
    return subprocess.Popen([sys.executable, ENGINE, "install", b], env=dict(os.environ, HOME=HOME), stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                            text=True, start_new_session=True, preexec_fn=like_the_phone if phone else None)


def engine(*args, env=None, check=None):
    r = subprocess.run([sys.executable, ENGINE, *args], stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, preexec_fn=like_the_phone,
                       env=dict(os.environ, HOME=HOME, POCKETOP_APP_VERSION="1.0.0", POCKETOP_UBUNTU="base", **(env or {})))
    try:
        out = json.loads(r.stdout.strip().split("\n")[-1]) if r.stdout.strip() else {}
    except ValueError:
        out = {"raw": r.stdout}
    if check is not None and r.returncode != check:
        raise AssertionError("엔진 %s → %d (바란 것 %d)\n%s\n%s" % (" ".join(args), r.returncode, check, r.stdout[-3000:], r.stderr[-3000:]))
    return r.returncode, out


def bundle(ext_id, files=None, scripts=None, cmds=(), **manifest):
    """묶음 폴더를 짓는다. scripts: {install|uninstall|reload: 셸 글}"""
    d = tempfile.mkdtemp(prefix="bundle-")
    m = dict(apiVersion=1, id=ext_id, version="1.0.0", permissions={})
    m.update(manifest)
    if files is not None:
        m["permissions"] = dict(m["permissions"], files=files)
    for which, body in (scripts or {}).items():
        m[which] = which + ".sh"
        with open(os.path.join(d, which + ".sh"), "w") as f:
            f.write("#!/bin/bash\nset -eu\n" + body + "\n")
        os.chmod(os.path.join(d, which + ".sh"), 0o755)
    if cmds:
        m["commands"] = list(cmds)
        os.makedirs(d + "/bin")
        for c in cmds:
            with open("%s/bin/%s" % (d, c), "w") as f:
                f.write("#!/bin/sh\necho \"$POCKETOP_EXT_ID $POCKETOP_EXT_DIR\"\n")
            os.chmod("%s/bin/%s" % (d, c), 0o755)
    with open(d + "/extension.json", "w") as f:
        json.dump(m, f)
    return d


def block(ext_id, body="line"):
    return "# >>> pocketop:%s >>>\n%s\n# <<< pocketop:%s <<<\n" % (ext_id, body, ext_id)


def codes(out):
    return sorted(n["code"] + (":" + n["why"] if "why" in n else "") for n in (out.get("result") or out).get("notes", []))


class EngineBase(unittest.TestCase):
    maxDiff = None

    @classmethod
    def setUpClass(cls):
        if os.geteuid() != 0 or not os.path.exists(ENGINE):   # apt 저장소와 홈을 갈아엎는다: 사람의 기계에서 돌면 안 된다
            sys.exit("버리는 컨테이너 안에서 root 로만 돈다. tools/rootfs/ext-engine-test.sh 로 부른다")
        make_repo()
        os.makedirs(HOME + "/.config", exist_ok=True)
        cls.first_packages()
        for path, text in ((HOME + "/.bashrc", "# bashrc\nalias ll='ls -l'\n"), (HOME + "/.config/plasmarc", "[Theme]\nname=default\n")):
            with open(path, "w") as f:
                f.write(text)
        engine("recover", check=0)   # 엔진이 이 우분투에 남기는 표시까지 처음 모습에 든다
        cls.base = snapshot()
        cls.kept = {}
        for p, was in cls.base[1].items():
            if was != "dir" and not was.startswith("link:") and p.startswith(tuple(d + "/" for d in KEPT)):
                with open(p, "rb") as f:
                    cls.kept[p] = (os.stat(p).st_mode & 0o7777, f.read())
        cls.books = tempfile.mkdtemp(prefix="books-") + "/engine"   # 엔진의 장부. snapshot 이 견주지 않는 곳이라 따로 둔다
        shutil.copytree(STATE + "/engine", cls.books, symlinks=True)

    @staticmethod
    def first_packages():
        """사람이 깐 패키지 둘과, 설정만 남은 것 하나 (rc)"""
        # ca-certificates 는 앱이 확장보다 먼저 까는 것이다 (deck-guest-setup). 바탕의 apt 가 추천하므로, 없는 채로 확장이 들이면 지워도 남는다 (#167)
        sh("apt-get install -y --allow-downgrades --reinstall ca-certificates pkt-user pkt-up=9999:1.0 pkt-conf")
        with open("/etc/pkt-conf.conf", "w") as f:
            f.write("mine\n")
        sh("apt-get remove -y pkt-conf")

    # ----- 떨어진 시험 치우기 -----
    def run(self, result=None):
        tmp, bad = set(os.listdir("/tmp")), len(result.failures) + len(result.errors)
        super().run(result)
        if len(result.failures) + len(result.errors) > bad:
            self.clean(tmp)
        return result

    @contextlib.contextmanager
    def cleaned(self):
        """저마다 처음 모습에서 시작하는 subTest 들: 하나가 떨어져도 다음 것은 제 까닭으로만 떨어진다"""
        tmp = set(os.listdir("/tmp"))
        try:
            yield
        except Exception:
            self.clean(tmp)
            raise

    def clean(self, tmp):
        """처음 모습으로 되돌린다. 떨어진 까닭이 엔진일 수 있어 엔진을 부르지 않는다. tmp: 시험 전에 /tmp 에 있던 이름"""
        try:
            for pid in descendants():
                with contextlib.suppress(ProcessLookupError):
                    os.kill(pid, signal.SIGKILL)
            sh("dpkg --configure -a", check=False)
            new = sorted({line.split()[0] for line in snapshot()[0] if line} - {line.split()[0] for line in self.base[0] if line})
            if new:
                sh(["dpkg", "--purge", "--force-all", *new], check=False)
            self.first_files()   # apt 의 설정이 먼저 제 모습이어야 한다
            self.first_packages()
            self.first_files()
            remove(STATE + "/engine")
            shutil.copytree(self.books, STATE + "/engine", symlinks=True)
            for name in set(os.listdir("/tmp")) - tmp:
                remove("/tmp/" + name)
            self.same("(떨어진 시험을 치운 뒤)")
        except Exception:   # 치우지 못해도 시험은 잇는다. 뒤의 시험이 이것 때문에 떨어질 수 있음을 남긴다
            print("\n떨어진 시험을 다 치우지 못함. 아래의 실패는 이것 때문일 수 있다:\n" + traceback.format_exc(), file=sys.stderr)

    def first_files(self):
        base, now = self.base[1], snapshot()[1]
        for p in sorted(now):
            if now[p] != base.get(p) and (p not in base or p in self.kept or "dir" in (now[p], base[p]) or now[p].startswith("link:")):
                remove(p)
        for p in sorted(base):   # 폴더가 그 안의 것보다 먼저다
            if os.path.lexists(p):
                continue
            if base[p] == "dir":
                os.makedirs(p)
            elif base[p].startswith("link:"):
                os.symlink(base[p][5:], p)
            elif p in self.kept:
                os.makedirs(os.path.dirname(p), exist_ok=True)   # SHELLS 의 폴더는 base 에 없다
                with open(p, "wb") as f:
                    f.write(self.kept[p][1])
                os.chmod(p, self.kept[p][0])

    def same(self, why=""):
        pkgs, files = snapshot()
        self.assertEqual(self.base[0], pkgs, "패키지가 시험 전과 다름 " + why)
        diff = {p: (self.base[1].get(p), files.get(p)) for p in set(files) | set(self.base[1]) if self.base[1].get(p) != files.get(p)}
        self.assertEqual({}, diff, "파일이 시험 전과 다름 (전, 후) " + why)
        self.assertEqual([], engine("list", check=0)[1]["result"]["extensions"])

    @staticmethod
    def copies(*texts):
        """엔진의 자리에 있는 사본 가운데 이 내용인 것"""
        out = []
        for d, _, names in os.walk(STATE + "/engine"):
            for p in [os.path.join(d, n) for n in names]:
                if os.path.islink(p):   # 링크의 끝은 사본이 아니다. 끝의 사본은 따로 있다
                    continue
                with open(p, "rb") as f:
                    if f.read().decode("utf-8", "replace") in texts:
                        out.append(p)
        return out

    def installed(self, name):
        return self.status(name).startswith("ii")

    @staticmethod
    def status(name):
        """'ii 9999:1.0' 꼴. 모르는 패키지면 빈 글"""
        return sh(["dpkg-query", "-W", "-f", "${db:Status-Abbrev}${Version}", name], check=False).strip() if name else ""

    def appears(self, marker):
        for _ in range(600):
            if os.path.exists(marker):
                return
            time.sleep(0.1)
        self.fail(marker + " 이 생기지 않음")

    def cancelled(self, p):
        """그만둔 설치가 되돌리고 답하기를 기다린다 → 그 답"""
        try:
            out = p.communicate(timeout=60)[0]
        except subprocess.TimeoutExpired:
            sh("pkill -KILL -f '[s]leep 120' || true")
            p.kill()
            p.communicate()
            self.fail("그만두기가 듣지 않음")
        out = json.loads(out.strip().split("\n")[-1])
        self.assertEqual((1, "cancelled"), (p.returncode, (out.get("error") or {}).get("code")))
        return out


class EngineTest(EngineBase):
    # ----- 완료 조건: 예제 확장을 깔고 지우면 깔기 전과 같다 -----
    def test_examples(self):
        for path in sorted(glob.glob(EXAMPLES + "/*/extension.json")):
            m = load(path)
            with self.subTest(example=m["id"]), self.cleaned():
                perms = m.get("permissions", {})
                lines = ["apt-get install -y %s >/dev/null" % n for n in perms.get("scriptPackages", [])]
                for f in perms.get("files", []):
                    p = f["path"].replace("~", HOME, 1)
                    mode = f.get("mode", "own")
                    if p.endswith("/"):
                        lines.append("mkdir -p '%sdeep' && echo theme > '%sdeep/file'" % (p, p))
                    elif mode == "block":
                        lines.append("mkdir -p \"$(dirname '%s')\" && printf '%%s' '%s' >> '%s'" % (p, block(m["id"]), p))
                    else:
                        lines.append("mkdir -p \"$(dirname '%s')\" && echo 'by %s' > '%s'" % (p, m["id"], p))
                for d in m.get("data", []):
                    p = d.replace("~", HOME, 1)
                    lines.append("mkdir -p \"$(dirname '%s')\" && echo data > '%s'" % (p, p))
                scripts = {w: "true" for w in ("uninstall", "reload") if m.get(w)}
                if m.get("install") or (lines and m.get("needs", {}).get("ubuntu") != "none"):
                    scripts["install"] = "\n".join(lines) or "true"
                extra = {k: v for k, v in m.items() if k in ("version", "permissions", "data", "needs")}
                b = bundle(m["id"], scripts=scripts, cmds=m.get("commands", ()), **extra)
                rc, out = engine("install", b, check=0)
                res = out["result"]
                self.assertEqual([], res["undeclaredFiles"], res)
                self.assertEqual([], res["undeclaredPackages"], res)
                self.assertEqual([], res["touched"], res)
                for n in perms.get("apt", []) + perms.get("scriptPackages", []):
                    self.assertTrue(self.installed(n), n)
                for c in m.get("commands", []):
                    self.assertEqual("%s /opt/pocketop/ext/%s/%s" % (m["id"], m["id"], m["version"]), sh(["/opt/pocketop/bin/" + c]).strip())
                self.assertEqual("", sh("apt-get -s autoremove | grep '^Remv' || true"), "확장의 패키지가 autoremove 에 걸림")
                # 데이터는 '같이 지우기' 를 골라야 지워진다
                engine("uninstall", m["id"], check=0)
                for d in m.get("data", []):
                    self.assertTrue(os.path.exists(d.replace("~", HOME, 1)), d)
                if m.get("data"):
                    engine("install", b, check=0)
                    engine("uninstall", m["id"], "--purge", check=0)
                else:
                    shutil.rmtree(STATE + "/ext/" + m["id"], ignore_errors=True)
                    shutil.rmtree(CONFIG + "/ext/" + m["id"], ignore_errors=True)
                self.same(m["id"])

    def test_clean_after_a_failure(self):
        """떨어진 시험이 남길 만한 것을 한꺼번에 남기고 치운다: 깔다 만 패키지, 올라간 판, 깨진 장부, 바뀌고 지워진 파일, 잠금을 쥔 프로세스"""
        tmp = set(os.listdir("/tmp"))
        engine("install", bundle("t-left", files=[{"path": "/etc/pkt-left.conf"}], scripts={"install": "echo x > /etc/pkt-left.conf"},
                                 permissions={"apt": ["pkt-app"]}, cmds=["pkt-left"]), check=0)
        sh("apt-get install -y pkt-need pkt-bad", check=False)
        self.assertEqual((False, "9999:2.0"), (self.installed("pkt-bad"), self.status("pkt-up").split()[-1]))
        sh("apt-get purge -y pkt-conf; echo '{' > %s/engine/commit.json; echo x > %s/.bashrc; rm -r %s/.config /usr/share/pkt-user/marker" % (STATE, HOME, HOME))
        os.rename("/opt/pocketop/bin", "/opt/pocketop/moved")
        os.symlink("/nowhere", "/opt/pocketop/bin")
        lock = subprocess.Popen([sys.executable, "-c", "import fcntl, time\nf = open('/var/lib/dpkg/lock-frontend', 'w'); fcntl.lockf(f, fcntl.LOCK_EX); print(flush=True); time.sleep(600)"],
                                stdout=subprocess.PIPE, start_new_session=True)
        lock.stdout.readline()
        self.clean(tmp)
        self.same()
        self.assertEqual((-signal.SIGKILL, "9999:1.0"), (lock.wait(), self.status("pkt-up").split()[-1]))
        lock.stdout.close()
        self.assertEqual(tmp, set(os.listdir("/tmp")))

    def test_installable_examples(self):
        """깔 수 있는 예제 확장과 우리 확장: 제 스크립트 그대로 깔고, 내놓은 명령을 사람의 셸에서 부르고, 지운다"""
        paths = sorted(glob.glob(INSTALLABLE + "/*/extension.json") + glob.glob(os.path.dirname(INSTALLABLE) + "/*/extension.json"))
        self.assertTrue(paths)
        for path in paths:
            m, b = load(path), os.path.dirname(path)
            if m["permissions"].get("scriptPackages"):
                continue   # 스크립트가 우분투 저장소 밖에서 받는다: 네트워크가 없는 여기서는 깔 수 없다 (wine 은 ext_wine_test.py)
            with self.subTest(example=m["id"]), self.cleaned():
                want = sh([sys.executable, os.path.join(REPO, "tools/ci/ext-manifest-check.py"), "--digest", b]).strip()
                engine("check", b, check=0)
                if m["id"] == "ssh":
                    self.before_ssh()
                res = engine("install", b, "--digest", want, check=0)[1]["result"]
                if m["id"] == "ssh":
                    sh(["/opt/pocketop/bin/pocketop-ssh", "add", "dev", "192.0.2.2", "me"])   # 머신을 더해야 ~/.ssh/config 에 블록이 생긴다
                self.assertEqual([[], [], []], [res[k] for k in ("undeclaredFiles", "undeclaredPackages", "touched")], res)
                for f in m["permissions"].get("files", []):
                    if f.get("mode") == "restore" or f["path"].startswith("~") and "herdr" in f["path"]:
                        continue   # 데스크탑이 떠 있을 때만 바뀌는 파일 (starter-mac), herdr 를 쓰겠다고 할 때만 생기는 파일 (ssh)
                    self.assertTrue(os.path.lexists(f["path"].replace("~", HOME, 1)), f)
                for c in m.get("commands", []):
                    self.assertTrue(os.access("/opt/pocketop/bin/" + c, os.X_OK), c)
                if m["id"] == "example.hello":
                    self.check_hello()
                if m["id"] == "example.water":
                    self.check_water()
                if m["id"] == "example.notes":
                    self.check_notes()
                for t in m.get("themes", []):
                    self.check_theme(m["id"], t)
                engine("uninstall", m["id"], "--purge", check=0)
                if m["id"] == "ssh":
                    self.after_ssh()
                self.same(m["id"])

    def test_starter_pack(self):
        """의존만 있는 확장 (#181): 여섯을 한 번에 깔고 하나로 지운다. 먼저 깔아 둔 것은 다시 깔지 않고, 지운 뒤에도 설정까지 남는다"""
        ours = os.path.dirname(INSTALLABLE)
        parts = [d["id"] for d in load(ours + "/starter-pack/extension.json")["depends"]]
        parts.sort(key=lambda i: i == "starter-mac")   # 앱이 주는 차례: 의존(topbar-chips)이 먼저
        listed = lambda: {r["id"]: r for r in engine("list", check=0)[1]["result"]["extensions"]}
        for mine in ([], ["ssh", "topbar-chips"]):
            with self.subTest(mine=mine), self.cleaned():
                self.before_ssh()
                os.makedirs(HOME + "/.local/share/applications")   # 데스크탑이 있는 홈에는 늘 있다. 없으면 여럿이 함께 쓰다 빈 채 남는다: 만든 확장이 먼저 지워지면 그때는 비어 있지 않다
                for i in mine:
                    engine("install", ours + "/" + i, check=0)
                if mine:
                    sh(["/opt/pocketop/bin/pocketop-ssh", "add", "dev", "192.0.2.2", "me"])
                    kept, config = listed(), read(HOME + "/.ssh/config")
                args = []
                for i in parts:
                    if i not in mine:
                        args += [ours + "/" + i, "--auto"]
                engine("install", *args, ours + "/starter-pack", check=0)
                self.assertEqual({*parts, "starter-pack"}, set(listed()))
                plan = engine("plan-uninstall", "starter-pack", check=0)[1]["result"]
                self.assertEqual(([], sorted(set(parts) - set(mine))), (plan["dependents"], sorted(plan["orphans"])))
                engine("uninstall", "starter-pack", "--purge", check=0)
                self.assertEqual(set(mine), set(listed()))
                if mine:
                    self.assertEqual((kept, config), (listed(), read(HOME + "/.ssh/config")))
                for i in mine:
                    engine("uninstall", i, "--purge", check=0)
                self.after_ssh()
                os.removedirs(HOME + "/.local/share/applications")
                self.same("starter-pack")

    OWN_SSH = "Host mine\n  HostName 192.0.2.9\n"

    def before_ssh(self):
        """사람의 ssh 설정과 Claude 의 스킬 폴더가 이미 있는 홈"""
        os.makedirs(HOME + "/.claude/skills")
        os.makedirs(HOME + "/.ssh", mode=0o700)
        with open(HOME + "/.ssh/config", "w") as f:
            f.write(self.OWN_SSH)

    def after_ssh(self):
        """사람의 줄은 그대로이고, 우리 것은 남지 않는다 (rmdir 은 빈 폴더만 지운다)"""
        self.assertEqual(self.OWN_SSH, read(HOME + "/.ssh/config"))
        os.unlink(HOME + "/.ssh/config")
        for d in ("/.ssh", "/.claude/skills", "/.claude"):
            os.rmdir(HOME + d)

    def test_ssh_leaves_herdr_to_the_user(self):
        """확장 ssh 가 사람이 그러자고 할 때 놓는 herdr 와 그 설정: 선언했어도 깔기를 막지 않고, 업데이트와 제거를 지나도 사람의 것으로 남는다"""
        config, binary = HOME + "/.config/herdr/config.toml", HOME + "/.local/bin/herdr"
        toast = '[ui.toast]\ndelivery = "terminal"\n'

        def write(path, text, mode="w"):
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, mode) as f:
                f.write(text)

        def ssh(version, declared=True):
            b = tempfile.mkdtemp(prefix="bundle-") + "/ssh"
            shutil.copytree(REPO + "/extensions/ssh", b)
            m = load(b + "/extension.json")
            self.assertEqual(["~/.config/herdr/config.toml", "~/.local/bin/herdr"], [f["path"] for f in m["permissions"]["files"] if f["path"].startswith("~") and "herdr" in f["path"]])
            if not declared:
                m["permissions"]["files"] = [f for f in m["permissions"]["files"] if not f["path"].startswith("~") or "herdr" not in f["path"]]
            write(b + "/extension.json", json.dumps(dict(m, version=version)))
            return b

        def take_herdr():   # 받는 것만 빼고 확장이 하는 그대로
            write(binary, "herdr\n")
            sh([sys.executable, "-B", "-c", "import sys; sys.path.insert(0, sys.argv[1]); import herdr; herdr.terminal_toast()", REPO + "/extensions/ssh/py"])

        remove(STATE + "/engine/replaced")   # 앞의 시험이 치워 둔 판
        for first, declared in (("1.0.1", True), ("1.0.0", False)):
            for edit in ("", "\n[theme]\nname = 1\n"):
                for purge in ([], ["--purge"]):
                    with self.subTest(first=first, edit=edit, purge=purge), self.cleaned():
                        engine("install", ssh(first, declared), check=0)
                        take_herdr()
                        self.assertEqual(toast, read(config))
                        b = ssh("1.0.2")
                        engine("install", b, check=0)
                        self.assertEqual([], self.copies("herdr\n", toast))   # 28 MB 의 사본을 뜨지 않는다
                        write(config, edit, "a")
                        engine("install", b, "--digest", sh([sys.executable, os.path.join(REPO, "tools/ci/ext-manifest-check.py"), "--digest", b]).strip(), "--again", check=0)
                        res = engine("uninstall", "ssh", *purge, check=0)[1]["result"]
                        self.assertEqual(([], []), (res["kept"], res["restored"]))
                        self.assertEqual((toast + edit, "herdr\n"), (read(config), read(binary)))
                        engine("install", ssh("1.0.2"), check=0)   # 이미 있는 채로 다시 깐다
                        engine("uninstall", "ssh", "--purge", check=0)
                        self.assertEqual((toast + edit, "herdr\n"), (read(config), read(binary)))
                        b = ssh("1.0.2")   # 이 확장이 받은 그대로의 herdr 면 '같이 지우기' 때만 지운다
                        with open(b + "/py/herdr.py") as f:
                            code = re.sub('(?m)^SHA256 = ".*"', 'SHA256 = "%s"' % hashlib.sha256(b"herdr\n").hexdigest(), f.read())
                        write(b + "/py/herdr.py", code)
                        engine("install", b, check=0)
                        engine("uninstall", "ssh", check=0)
                        self.assertTrue(os.path.exists(binary))
                        engine("install", b, check=0)
                        engine("uninstall", "ssh", "--purge", check=0)
                        self.assertFalse(os.path.exists(binary))
                        self.assertEqual(toast + edit, read(config))
                        self.assertFalse(os.path.exists(STATE + "/engine/replaced"))
                        shutil.rmtree(os.path.dirname(config))
                        for d in (os.path.dirname(binary), HOME + "/.local"):
                            if os.path.isdir(d) and not os.listdir(d):
                                os.rmdir(d)
                        self.same()

    def test_ssh_leaves_the_names_to_the_user(self):
        """셸에 이름만 쳐서 붙던 홈 (확장 ssh 1.0.2 까지, 또는 앱): 이름들이 사람의 alias 로 ~/.bashrc 에 남는다. 선언하지 않은 파일이라 바꾼 것으로 알리고,
        지울 때 그 줄을 건드리지 않는다. 남길 이름이 없으면 알릴 것도 없다"""
        rc, conf, old_rc = HOME + "/.bashrc", HOME + "/.ssh/config", "# >>> pocketop:ssh >>>\n:\n# <<< pocketop:ssh <<<\n"

        goto = "# 적어 두었어요 [pocketop-ssh]\nif command -v goto >/dev/null; then\n  alias dev='goto dev'\nfi\n"   # 1.1 이 남긴 것

        def old(version="1.0.2"):
            b = tempfile.mkdtemp(prefix="bundle-") + "/ssh"
            shutil.copytree(REPO + "/extensions/ssh", b)
            m = load(b + "/extension.json")
            files = [f for f in m["permissions"]["files"] if not f["path"].startswith("/usr/local/") or f["path"].endswith("/")]
            with open(b + "/extension.json", "w") as f:
                more = {"path": "~/.bashrc", "mode": "block"} if version == "1.0.2" else {"path": "/usr/local/bin/goto"}
                json.dump(dict(m, version=version, permissions=dict(m["permissions"], files=files + [more])), f)
            with open(b + "/install.sh", "w") as f:
                if version != "1.0.2":
                    f.write("#!/bin/sh\nset -e\nmkdir -p /usr/local/lib/pocketop-ssh/bin\n: > /usr/local/lib/pocketop-ssh/bin/goto\n: > /usr/local/bin/goto\n")
                    return b
                f.write("#!/bin/sh\nset -e\nmkdir -p /usr/local/lib/pocketop-ssh\n: > /usr/local/lib/pocketop-ssh/aliases.sh\n"
                        "grep -q pocketop:ssh ~/.bashrc || printf '%s' '" + old_rc + "' >> ~/.bashrc\n")
            return b

        def write(path, text):
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, "w") as f:
                f.write(text)

        with open(rc) as f:   # 게스트의 홈에 처음부터 있는 것
            before = f.read()
        app = "# >>> Deck: herdr alias (Deck 이 고쳐 씀) >>>\n:\n# <<< Deck: herdr alias <<<\n"
        for name, first, hosts in (("1.0.2", "a=1\n", "Host dev\n"), ("1.0.2 이름 없음", "a=1\n", ""), ("앱", "a=1\n" + app, "Host dev\n"), ("1.1.1", "a=1\n" + goto, "Host dev\n")):
            with self.subTest(name), self.cleaned():
                write(rc, first)
                write(conf, hosts)
                if name == "1.1.1":
                    engine("install", old(name), check=0)
                elif name != "앱":
                    engine("install", old(), check=0)
                    self.assertEqual(first + old_rc, read(rc))
                res = engine("install", REPO + "/extensions/ssh", check=0)[1]["result"]
                now = read(rc)
                self.assertEqual([rc] if hosts else [], res["touched"])
                self.assertEqual([], res["undeclaredFiles"])
                self.assertNotIn("pocketop:ssh", now)
                for gone in ("lib/pocketop-ssh/aliases.sh", "lib/pocketop-ssh/bin/goto", "bin/goto"):
                    self.assertFalse(os.path.exists("/usr/local/" + gone), gone)
                if hosts:
                    self.assertTrue(now.startswith(first.replace(goto, "")) and "\n  alias dev='/opt/pocketop/bin/pocketop-ssh connect dev'\n" in now and "goto" not in now, now)
                else:
                    self.assertEqual(first, now)
                said = engine("uninstall", "ssh", "--purge", check=0)[1]["result"]
                self.assertEqual(([], []), (said["kept"], said["restored"]))
                self.assertEqual((now, hosts), (read(rc), read(conf)))
                write(rc, before)
                shutil.rmtree(HOME + "/.ssh")
                self.same()

    def test_kept_files_are_never_touched(self):
        """지워도 남는 파일 (keep, ADR-0057): 이미 있던 것도 새로 생긴 것도 사본을 뜨지 않고, 실패해도 지워도 그대로 두고, 남긴 것을 따로 알리지도 않는다"""
        old, new = HOME + "/.config/pkt-old", HOME + "/.config/pkt-dir/new"
        files = [{"path": "~/.config/pkt-old", "mode": "keep"}, {"path": "~/.config/pkt-dir/new", "mode": "keep"}]
        write = "echo changed > ~/.config/pkt-old; mkdir -p ~/.config/pkt-dir; "

        def first():
            with open(old, "w") as f:
                f.write("mine\n")
        try:
            for ends, code in (("", 0), ("exit 1", 1)):
                for purge in ([], ["--purge"]):
                    with self.subTest(ends=ends, purge=purge), self.cleaned():
                        first()
                        b = bundle("t-keep", files=files, scripts={"install": write + "echo made > ~/.config/pkt-dir/new; " + ends})
                        out = engine("install", b, check=code)[1]
                        self.assertEqual([], self.copies("mine\n", "changed\n", "made\n"))
                        if code == 0:
                            res = out["result"]
                            self.assertEqual(([], [], []), (res["undeclaredFiles"], res["touched"], res["notes"]))
                            res = engine("uninstall", "t-keep", *purge, check=0)[1]["result"]
                            self.assertEqual(([], [], [], []), (res["kept"], res["restored"], res["touched"], res["notes"]))
                        else:
                            self.assertEqual([], [n for n in out["error"].get("notes", []) + out.get("notes", []) if "path" in n])
                        self.assertEqual(("changed\n", "made\n"), (read(old), read(new)))
                        os.unlink(old)
                        shutil.rmtree(os.path.dirname(new))
                        remove(STATE + "/ext/t-keep")   # '같이 지우기' 없이 지우면 남는 로그
                        self.same()
            with self.cleaned():   # 파일이 생기지 않았거나 사람이 지웠으면 이 확장이 만든 빈 폴더는 남기지 않는다
                first()
                engine("install", bundle("t-keep", files=files, scripts={"install": write}), check=0)
                engine("uninstall", "t-keep", "--purge", check=0)
                os.unlink(old)
                self.same()
        finally:
            remove(old)
            remove(os.path.dirname(new))

    def test_kept_files_of_two_extensions(self):
        """같은 파일을 둘 다 keep 으로 선언하는 것은 된다. 되돌리거나 지우는 방식, 데이터와는 겹칠 수 없다: 남는다던 파일이 사라진다"""
        keep = [{"path": "~/.config/pkt-k", "mode": "keep"}]
        engine("install", bundle("t-keep", files=keep), check=0)
        for kw in (dict(files=[{"path": "~/.config/pkt-k", "mode": "restore"}]), dict(files=[{"path": "~/.config/pkt-k", "mode": "block"}]),
                   dict(files=[{"path": "~/.config/pkt-k"}]), dict(data=["~/.config/pkt-k"])):
            with self.subTest(kw=kw):
                err = engine("check", bundle("t-other", **kw), check=2)[1]["error"]
                self.assertEqual(("path-overlap", "t-keep"), (err["code"], err["other"]))
        engine("install", bundle("t-other", files=keep), check=0)
        for i in ("t-other", "t-keep"):
            engine("uninstall", i, "--purge", check=0)
        for kw in (dict(files=[{"path": "~/.config/pkt-k", "mode": "restore"}]), dict(data=["~/.config/pkt-k"])):   # 반대 차례
            engine("install", bundle("t-other", **kw), check=0)
            self.assertEqual("path-overlap", engine("check", bundle("t-keep", files=keep), check=2)[1]["error"]["code"])
            engine("uninstall", "t-other", "--purge", check=0)
        self.same()

    def check_theme(self, ext, theme):
        """입혔다 해제하면 설정 파일이 입히기 전과 같다. KDE 의 도구는 여기 없어 진짜가 쓰는 파일을 대신 쓴다. 진짜로는 theme-plasma-test.sh 가 본다"""
        tools = {
            "plasma-apply-colorscheme": '[ "$QT_QPA_PLATFORM" = offscreen ]\ncd ~/.config; for f in kdeglobals gtkrc gtkrc-2.0 Trolltech.conf; do echo "$1" > $f; done\n',
            # 파일 이름만 주면 ~/.config 의 것이다. 값은 덧붙이기만 한다
            "kwriteconfig6": '[ "$1 $3 $5" = "--file --group --key" ]\ncd ~/.config; echo "[$4] $6=$7" >> "$2"\n',
        }
        for name, body in tools.items():
            self.assertFalse(os.path.lexists("/usr/local/bin/" + name))
            with open("/usr/local/bin/" + name, "w") as f:
                f.write("#!/bin/sh\nset -eu\n" + body)
            os.chmod("/usr/local/bin/" + name, 0o755)
        schemes = "/usr/share/color-schemes"   # KDE 의 색 구성. 테마가 지문을 잰다
        os.mkdir(schemes)
        for name in ("BreezeLight", "BreezeDark"):
            with open("%s/%s.colors" % (schemes, name), "w") as f:
                f.write(name)
        try:
            before = snapshot()[1]
            engine("theme-on", ext, theme["id"], check=0)
            self.assertRegex(read(HOME + "/.config/kdeglobals"), r"^Breeze(Light|Dark)\n\[General\] ColorSchemeHash=[0-9a-f]{40}\n")
            self.assertEqual([], engine("theme-changed", check=0)[1]["result"]["changed"])
            self.assertEqual([], engine("theme-off", check=0)[1]["result"]["notes"])
            after = snapshot()[1]
            # 확장의 설정 폴더는 엔진이 스크립트를 돌릴 때 만든다 (규격 4.2). --purge 가 지우고 same() 이 그것까지 본다
            self.assertEqual([], [p for p in set(before) | set(after) if p.startswith(HOME + "/.config/") and not p.startswith(CONFIG) and before.get(p) != after.get(p)])
        finally:
            for name in tools:
                os.unlink("/usr/local/bin/" + name)
            shutil.rmtree(schemes)

    def check_hello(self):
        """위젯의 값은 켜질 때 도는 명령이 적은 때이고, 인사말은 기기의 언어를 따른다"""
        hello = "/opt/pocketop/bin/hello-example"
        self.assertEqual("—", sh([hello, "since"]).strip())
        sh([hello, "started"])
        self.assertRegex(sh([hello, "since"]).strip(), r"^\d\d:\d\d$")
        with open("/usr/local/bin/figlet", "w") as f:   # 시험의 apt 저장소에 있는 figlet 은 빈 꾸러미다
            f.write("#!/bin/sh\necho \"$1\"\n")
        os.chmod("/usr/local/bin/figlet", 0o755)
        spins = []
        for step in (lambda: None, lambda: shown.stdout.readline(), lambda: shown.communicate("\n")):   # 띄우기 전, 인사가 보이는 동안, ⏎ 를 누른 뒤
            if len(spins) == 1:
                shown = subprocess.Popen([hello, "show"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
            step()
            spins.append(json.loads(sh([hello, "greeting"]))["spin"])
        os.remove("/usr/local/bin/figlet")
        self.assertEqual([False, True, False], spins)
        self.assertEqual("Hello from Pocketop", sh("LANG=en_US.UTF-8 %s line" % hello).strip())
        self.assertEqual("Pocketop 에서 인사드려요", sh("LANG=ko_KR.UTF-8 %s line" % hello).strip())
        self.assertEqual("", sh("sh -c '. /etc/profile.d/hello-example.sh; echo -n' || true"), "터미널이 아니면 로그인이 조용하다")

    def check_notes(self):
        """설정이 적는 꼴을 바꾸고, apply 와 단추의 명령이 듣는다. 앱에 닿지 못하면 manifest 의 기본값으로 적는다"""
        notes, kept = "/opt/pocketop/bin/notes-example", STATE + "/ext/example.notes/notes"
        sh("LANG=ko_KR.UTF-8 %s mark" % notes)
        self.assertRegex(read(kept), r"^\d\d:\d\d 시각을 적음\n$")
        app = "/usr/local/bin/pocketop-ext"   # 앱 대신 설정값을 답한다
        self.assertFalse(os.path.lexists(app))
        with open(app, "w") as f:
            f.write('#!/bin/sh\n[ "$1" = get ] || exit 5\ncase $2 in stamp) echo none ;; prefix) echo "*" ;; tell) echo false ;; keep) echo 5 ;; esac\n')
        os.chmod(app, 0o755)
        try:
            out = sh("printf '%%s\\n' a 'b  c' d e f '' | LANG=en_US.UTF-8 setsid %s write" % notes)
        finally:
            os.remove(app)
        self.assertEqual("* a|* b  c|* d|* e|* f", read(kept).strip().replace("\n", "|"), "keep 를 넘은 첫 줄은 지워졌다")
        self.assertIn("Enter to close", out)
        for _ in range(2):
            sh("POCKETOP_SETTING=keep POCKETOP_VALUE=2 %s trim" % notes)
            self.assertEqual("* e\n* f\n", read(kept))
        for value in ("/x/dawn.png", ""):
            sh("POCKETOP_SETTING=picture POCKETOP_VALUE=%s %s picture" % (value, notes))
            self.assertEqual(value + "\n", read(STATE + "/ext/example.notes/picture"))
        sh([notes, "clear"])
        self.assertFalse(os.path.exists(kept))
        sh([notes, "trim"])   # 지운 뒤에도 실패가 아니다

    def check_water(self):
        """타일의 명령이 적은 것을 위젯의 명령이 막대의 값으로 낸다 (규격 3.6). 앱이 없어 refresh 가 안 되어도 잔은 적힌다"""
        water = "/opt/pocketop/bin/water-example"

        def today():
            v = json.loads(sh([water, "today"]))
            return v["text"], v["value"], v["tone"]
        self.assertEqual(("0/8", 0, "normal"), today())
        for _ in range(3):
            sh([water, "add"])
        self.assertEqual(("3/8", 0.375, "normal"), today())
        for _ in range(6):
            sh([water, "add"])
        self.assertEqual(("9/8", 1, "ok"), today())

    # ----- 사용자가 고친 파일 -----
    def test_user_changed_files(self):
        own, kept, asked = "/etc/profile.d/pkt-own.sh", HOME + "/.config/plasmarc", HOME + "/.config/pkt-asked"
        with open(asked, "w") as f:
            f.write("original\n")
        b = bundle("t-changed", files=[{"path": own}, {"path": "/usr/share/pkt-own/"}, {"path": "~/.bashrc", "mode": "block"},
                                       {"path": "~/.config/plasmarc", "mode": "restore"},
                                       {"path": "~/.config/pkt-asked", "mode": "restore", "ifChanged": "restore"}],
                   scripts={"install": "echo own > %s; mkdir -p /usr/share/pkt-own; echo a > /usr/share/pkt-own/a; echo b > /usr/share/pkt-own/b\n"
                                       "printf '%%s' '%s' >> ~/.bashrc; echo ext > %s; echo ext > %s" % (own, block("t-changed"), kept, asked)})
        for choice in ("restore", "keep"):
            with self.subTest(choice=choice):
                engine("install", b, check=0)
                for p in (own, "/usr/share/pkt-own/a", kept, asked):
                    with open(p, "a") as f:
                        f.write("user edit\n")
                with open("/usr/share/pkt-own/mine", "w") as f:
                    f.write("user file\n")
                with open(HOME + "/.bashrc", "a") as f:
                    f.write("alias gs='git status'\n")
                self.assertEqual(["~/.config/pkt-asked"], engine("plan-uninstall", "t-changed", check=0)[1]["result"]["changed"])
                res = engine("uninstall", "t-changed", "--changed", choice, check=0)[1]["result"]
                left = {k["path"]: k["why"] for k in res["kept"]}
                want = {own: "changed", "/usr/share/pkt-own/a": "changed", "/usr/share/pkt-own/mine": "added", "~/.config/plasmarc": "changed"}
                if choice == "keep":
                    want["~/.config/pkt-asked"] = "changed"
                self.assertEqual(want, left)
                self.assertFalse(os.path.exists("/usr/share/pkt-own/b"))   # 고치지 않은 것은 지워진다
                self.assertEqual("# bashrc\nalias ll='ls -l'\nalias gs='git status'\n", read(HOME + "/.bashrc"))   # 줄 묶음만 빠진다
                self.assertEqual("ext\nuser edit\n", read(kept))
                self.assertEqual("original\n" if choice == "restore" else "ext\nuser edit\n", read(asked))
                aside = res["restored"][0]["replaced"] if choice == "restore" else [k for k in res["kept"] if k["path"] == "~/.config/pkt-asked"][0]["original"]
                self.assertEqual("ext\nuser edit\n" if choice == "restore" else "original\n", read(aside))
                # 남긴 파일이 있어도 다시 깔 수 있고(own 인데 이미 있음), 손대지 않으면 깨끗이 지워진다
                for p in (own, "/usr/share/pkt-own/a", "/usr/share/pkt-own/mine"):
                    os.unlink(p)
                os.rmdir("/usr/share/pkt-own")
                for p, text in ((HOME + "/.bashrc", "# bashrc\nalias ll='ls -l'\n"), (kept, "[Theme]\nname=default\n"), (asked, "original\n")):
                    with open(p, "w") as f:
                        f.write(text)
                engine("install", b, check=0)
                engine("uninstall", "t-changed", "--purge", check=0)
        os.unlink(asked)
        self.same()

    def test_leftover_allows_reinstall(self):
        b = bundle("t-left", files=[{"path": "/etc/pkt-left.conf"}], scripts={"install": "echo v1 > /etc/pkt-left.conf"})
        engine("install", b, check=0)
        with open("/etc/pkt-left.conf", "a") as f:
            f.write("mine\n")
        engine("uninstall", "t-left", "--purge", check=0)
        self.assertTrue(os.path.exists("/etc/pkt-left.conf"))
        other = bundle("t-thief", files=[{"path": "/etc/pkt-left.conf"}], scripts={"install": "true"})
        self.assertEqual("own-exists", engine("install", other, check=2)[1]["error"]["code"])   # 남의 것은 제 것이라 못 한다
        engine("install", b, check=0)
        engine("uninstall", "t-left", "--purge", check=0)
        self.same()

    def test_failed_reinstall_keeps_leftover(self):
        conf = "/etc/pkt-left2.conf"
        good = bundle("t-left2", files=[{"path": conf}], scripts={"install": "echo v1 > " + conf})
        bad = bundle("t-left2", files=[{"path": conf}], scripts={"install": "echo v2 > %s; echo boom; exit 3" % conf})
        engine("install", good, check=0)
        with open(conf, "a") as f:
            f.write("mine\n")
        engine("uninstall", "t-left2", "--purge", check=0)
        out = engine("install", bad, check=1)[1]
        self.assertEqual("script-failed", out["error"]["code"])
        self.assertIn("boom", out["error"]["log"])
        self.assertEqual("v1\nmine\n", read(conf))   # 사람이 고쳐 남겨 둔 파일은 실패한 설치가 덮어써도 돌아온다
        engine("install", good, check=0)
        engine("uninstall", "t-left2", "--purge", check=0)
        self.same()

    def test_existing_empty_folder_is_not_ours(self):
        os.makedirs("/usr/share/pkt-pre/sub")
        body = "echo f > /usr/share/pkt-pre/sub/f; mkdir /usr/share/pkt-pre/new; echo g > /usr/share/pkt-pre/new/g"
        for tail, rc in (("", 0), ("; exit 1", 1)):
            with self.subTest(install_exit=rc):
                engine("install", bundle("t-predir", files=[{"path": "/usr/share/pkt-pre/"}], scripts={"install": body + tail}), check=rc)
                if rc == 0:
                    engine("uninstall", "t-predir", "--purge", check=0)
                self.assertEqual(["sub"], os.listdir("/usr/share/pkt-pre"))
                self.assertEqual([], os.listdir("/usr/share/pkt-pre/sub"))
        shutil.rmtree("/usr/share/pkt-pre")
        self.same()

    def test_user_deleted_restore_file(self):
        kept, asked = HOME + "/.config/plasmarc", HOME + "/.config/pkt-asked3"
        with open(asked, "w") as f:
            f.write("original\n")
        b = bundle("t-gone", files=[{"path": "~/.config/plasmarc", "mode": "restore"},
                                    {"path": "~/.config/pkt-asked3", "mode": "restore", "ifChanged": "restore"}],
                   scripts={"install": "echo ext > %s; echo ext > %s" % (kept, asked)})
        engine("install", b, check=0)
        os.unlink(kept)
        os.unlink(asked)
        self.assertEqual(["~/.config/pkt-asked3"], engine("plan-uninstall", "t-gone", check=0)[1]["result"]["changed"])
        res = engine("uninstall", "t-gone", "--purge", "--changed", "restore", check=0)[1]["result"]
        # 묻지 않는 파일(keep)은 지운 채로 두고 설치 전 사본을 치워 둔다. 물어서 되돌리기로 한 파일은 되살린다
        self.assertEqual([("~/.config/plasmarc", "deleted")], [(k["path"], k["why"]) for k in res["kept"]])
        self.assertEqual("[Theme]\nname=default\n", read(res["kept"][0]["original"]))
        self.assertEqual([{"path": "~/.config/pkt-asked3"}], res["restored"])
        self.assertFalse(os.path.exists(kept))
        self.assertEqual("original\n", read(asked))
        with open(kept, "w") as f:
            f.write("[Theme]\nname=default\n")
        os.unlink(asked)
        self.same()

    # ----- 실패하면 깐 만큼 되돌린다 -----
    def test_apt_failure(self):
        b = bundle("t-aptfail", files=[{"path": "~/.bashrc", "mode": "block"}], permissions={"apt": ["pkt-app", "pkt-bad"]},
                   scripts={"install": "exit 0"})
        rc, out = engine("install", b, check=1)
        self.assertEqual("apt-failed", out["error"]["code"])
        self.same()

    # 딸려 온 것에 Protected 표시가 있어도 치운다 (#167): apt 는 하나만 섞여도 purge 전체를 거절한다
    def test_protected_package(self):
        rc, out = engine("install", bundle("t-prot", permissions={"apt": ["pkt-brings", "pkt-bad"]}), check=1)
        self.assertEqual(("apt-failed", []), (out["error"]["code"], codes(out)))
        self.same()
        engine("install", bundle("t-prot", permissions={"apt": ["pkt-brings"]}), check=0)
        rc, out = engine("uninstall", "t-prot", "--purge", check=0)
        self.assertEqual([], codes(out))
        self.same()

    # 옛 앱이 계정을 만들지 못해 반쯤 깔아 둔 패키지 (#167): 계정을 만들고 마저 설정한 뒤에 깐다
    def test_half_installed_package_does_not_stop_the_next(self):
        sysusers = "/usr/local/bin/systemd-sysusers"
        try:
            sh("apt-get install -y pkt-account", check=False)
            self.assertIn("install ok half-configured", sh(["dpkg-query", "-W", "-f", "${Status}", "pkt-account"]))
            with open(sysusers, "w") as f:
                f.write("#!/bin/sh\ntouch /tmp/pkt-account\n")
            os.chmod(sysusers, 0o755)
            engine("install", bundle("t-next", permissions={"apt": ["pkt-solo"]}), check=0)
            self.assertTrue(self.installed("pkt-account"))
            engine("uninstall", "t-next", "--purge", check=0)
            self.assertTrue(self.installed("pkt-account"))   # 확장이 깐 것이 아니다
        finally:
            for p in (sysusers, "/tmp/pkt-account"):
                if os.path.exists(p):
                    os.unlink(p)
            sh("apt-get purge -y pkt-account")
        self.same()

    def test_script_failure_and_timeout(self):
        body = ("echo x > /etc/pkt-fail.conf; printf '%%s' '%s' >> ~/.bashrc; echo ext > ~/.config/plasmarc\n"
                "echo sneaky > /usr/local/share/pkt-sneaky; apt-get install -y pkt-solo >/dev/null\n" % block("t-fail"))
        decl = [{"path": "/etc/pkt-fail.conf"}, {"path": "~/.bashrc", "mode": "block"}, {"path": "~/.config/plasmarc", "mode": "restore"}]
        for tail, code, env in (("exit 7", "script-failed", {}), ("sleep 60", "script-timeout", {"POCKETOP_ENGINE_TIMEOUTS": "install=2"})):
            with self.subTest(code=code):
                b = bundle("t-fail", files=decl, permissions={"apt": ["pkt-app"]}, cmds=["pkt-cmd"],
                           scripts={"install": body + tail, "reload": "echo \"$POCKETOP_ACTION ${POCKETOP_ROLLBACK:-0}\" >> /tmp/pkt-reload"})
                if os.path.exists("/tmp/pkt-reload"):
                    os.unlink("/tmp/pkt-reload")
                rc, out = engine("install", b, env=env, check=1)
                self.assertEqual(code, out["error"]["code"])
                self.assertEqual("install 1\n", read("/tmp/pkt-reload"))   # 되돌린 뒤의 reload
                self.same(code)

    def test_script_must_not_remove_packages(self):
        b = bundle("t-remover", scripts={"install": "apt-get purge -y pkt-user >/dev/null"})
        rc, out = engine("install", b, check=1)
        self.assertEqual("package-removed", out["error"]["code"])
        self.assertTrue(self.installed("pkt-user"))
        sh("apt-mark manual pkt-user")
        self.same()

    # ----- 중간에 죽음 -----
    def test_killed_at_every_step(self):
        decl = [{"path": "/etc/pkt-die.conf"}, {"path": "~/.bashrc", "mode": "block"}, {"path": "~/.config/plasmarc", "mode": "restore"}]
        b = bundle("t-die", files=decl, permissions={"apt": ["pkt-app"]}, cmds=["pkt-die"],
                   scripts={"install": "echo x > /etc/pkt-die.conf; printf '%%s' '%s' >> ~/.bashrc; echo ext > ~/.config/plasmarc" % block("t-die"),
                            "uninstall": "true", "reload": "true"})
        for point in ("recorded", "copied", "apt", "script", "commands"):
            with self.subTest(install=point):
                engine("install", b, env={"POCKETOP_ENGINE_DIE_AT": point}, check=137)
                res = engine("recover", check=0)[1]["result"]
                self.assertEqual([("t-die", "installing", "rolled-back")], [(r["id"], r["was"], r["now"]) for r in res["recovered"]])
                self.same(point)
        for point in ("un-script", "un-files", "un-packages", "un-reload", "un-tidy"):
            with self.subTest(uninstall=point):
                engine("install", b, check=0)
                engine("uninstall", "t-die", "--purge", env={"POCKETOP_ENGINE_DIE_AT": point}, check=137)
                res = engine("recover", check=0)[1]["result"]
                self.assertEqual([("t-die", "removing", "removed")], [(r["id"], r["was"], r["now"]) for r in res["recovered"]])
                self.same(point)

    def test_killed_for_real_during_script(self):
        b = bundle("t-kill", files=[{"path": "/etc/pkt-kill.conf"}], permissions={"apt": ["pkt-app"]},
                   scripts={"install": "echo x > /etc/pkt-kill.conf; touch /tmp/pkt-kill-started; sleep 120"})
        p = start_install(b)
        self.appears("/tmp/pkt-kill-started")
        os.kill(p.pid, signal.SIGKILL)
        p.wait()
        p.stdout.close()
        sh("pkill -KILL -f '[s]leep 120' || true")   # 엔진이 죽어 남은 스크립트 ([s]: 이 셸 자신은 빼고)
        os.unlink("/tmp/pkt-kill-started")
        self.assertTrue(self.installed("pkt-app"))
        # 다음 일을 청하면 끊긴 것부터 되돌린다
        self.assertEqual("not-installed", engine("uninstall", "nothing", check=2)[1]["error"]["code"])
        self.same()

    def test_cancel_rolls_back(self):
        script = bundle("t-cancel", files=[{"path": "/etc/pkt-cancel.conf"}], permissions={"apt": ["pkt-app"]},
                        scripts={"install": "echo x > /etc/pkt-cancel.conf; echo s > /usr/local/share/pkt-cancel-sneaky\n"
                                            "touch /tmp/pkt-cancel-started; sleep 120"})
        slow_apt = bundle("t-cancel", permissions={"apt": ["pkt-app", "pkt-slow"]})   # dpkg 가 패키지를 설정하는 도중에
        for name, b, marker in (("script", script, "/tmp/pkt-cancel-started"), ("apt", slow_apt, "/tmp/pkt-slow-started")):
            for phone in (True, False):
                with self.subTest(during=name, phone=phone):
                    p = start_install(b, phone)
                    self.appears(marker)
                    p.send_signal(signal.SIGTERM)
                    p.send_signal(signal.SIGTERM)   # 거듭 눌러도 되돌리기는 끊기지 않는다
                    self.cancelled(p)
                    os.unlink(marker)
                    self.same(name)

    def test_cancel_before_it_begins(self):
        """설치가 듣기 전에 온 그만두기도 잃지 않는다: 앱은 한 번만 보낸다"""
        ran = "/tmp/pkt-early-ran"
        b = bundle("t-early", scripts={"install": "touch " + ran})
        with self.subTest("엔진이 뜨는 동안"):   # 폰처럼 막힌 채 떠야 남아 있다. 막히지 않은 채면 파이썬이 뜨다 죽는다 (앱은 LOST 로 읽고 recover 한다)
            p = start_install(b)
            p.send_signal(signal.SIGTERM)
            self.cancelled(p)
            self.assertFalse(os.path.exists(ran))
            self.same()
        with self.subTest("끊긴 일을 먼저 되돌리는 동안"):
            undoing = "/tmp/pkt-early-undoing"
            engine("install", bundle("t-broken", scripts={"reload": "touch %s; sleep 2" % undoing}), env={"POCKETOP_ENGINE_DIE_AT": "checked"}, check=137)
            p = start_install(b)
            self.appears(undoing)
            p.send_signal(signal.SIGTERM)
            out = self.cancelled(p)
            self.assertEqual([("t-broken", "rolled-back")], [(r["id"], r["now"]) for r in out["recovered"]])   # 되돌리기는 끝까지 한다
            self.assertFalse(os.path.exists(ran))
            os.unlink(undoing)
            self.same()

    def test_scripts_start_with_no_signal_blocked(self):
        """막힘은 자식에게 물려진다: 막힌 채 뜬 스크립트는 한도를 넘겨 세울 때 trap 으로 정리할 틈이 없다"""
        masks = "/tmp/pkt-masks"
        line = "grep SigBlk /proc/self/status >> %s\n" % masks
        b = bundle("t-mask", scripts={w: line for w in ("install", "uninstall", "reload")})
        engine("install", b, check=0)
        engine("uninstall", "t-mask", "--purge", check=0)
        blocked = [x.split()[1] for x in read(masks).splitlines()]
        os.unlink(masks)
        self.assertEqual(["0" * 16] * 4, blocked)   # 설치, 그 reload, 제거, 그 reload
        self.same()

    def test_command_keeps_who_called_it(self):
        """내놓은 명령은 확장의 id 를 제 것으로 바꾸지만 부른 확장은 POCKETOP_EXT_BY 에 남는다: 앱이 그것으로 가린다 (guest/GuestCaller, ADR-0048)"""
        for n in ("t-one", "t-two"):
            b = bundle(n, cmds=["pkt-" + n])
            with open("%s/bin/pkt-%s" % (b, n), "w") as f:
                f.write('#!/bin/sh\nif [ $# = 0 ]; then echo "$POCKETOP_EXT_ID by $POCKETOP_EXT_BY"; else exec "$@"; fi\n')
            engine("install", b, check=0)
        one, two = "/opt/pocketop/bin/pkt-t-one", "/opt/pocketop/bin/pkt-t-two"
        env = {k: v for k, v in os.environ.items() if not k.startswith("POCKETOP_")}

        def said(*argv, **more):
            return subprocess.run(argv, env=dict(env, **more), capture_output=True, text=True, check=True).stdout.strip()
        self.assertEqual("t-one by", said(one))   # 사람의 셸
        self.assertEqual("t-one by", said(one, POCKETOP_EXT_ID="t-one"))   # 제 프로그램
        self.assertEqual("t-one by example.b", said(one, POCKETOP_EXT_ID="example.b"))
        self.assertEqual("t-two by t-one", said(one, two))
        self.assertEqual("t-one by example.b t-one t-two", said(one, two, one, POCKETOP_EXT_ID="example.b"))
        self.assertEqual("t-one by a*b $(x)", said(one, POCKETOP_EXT_ID="$(x)", POCKETOP_EXT_BY="a*b"))   # 글로만 다룬다
        for n in ("t-one", "t-two"):
            engine("uninstall", n, "--purge", check=0)
        self.same()

    def test_run_a_service(self):
        """서비스는 확장의 환경으로 뜨고 (규격 4.2), 앱이 띄운 그 프로세스가 곧 서비스라 SIGTERM 하나로 내려간다"""
        seen = "/tmp/pkt-service"
        b = bundle("t-service", cmds=["pkt-service"], services=[{"id": "loop", "cmd": ["pkt-service", "a b"], "when": "base"}])
        with open(b + "/bin/pkt-service", "w") as f:
            # grep 으로 읽으면 셸이 그것을 띄우느라 신호를 잠깐 다 막아 둔 때를 볼 수 있다 (셋에 한 번): 셸이 스스로 읽는다
            f.write("#!/bin/sh\n{ echo \"arg=$1\"; env; while read -r k v; do case $k in SigBlk:|SigIgn:) echo \"$k$v\";; esac; done < /proc/$$/status; } > %s.new\n"
                    "mv %s.new %s\nexec sleep 120\n" % (seen, seen, seen))
        engine("install", b, check=0)
        p = subprocess.Popen([sys.executable, ENGINE, "run", "t-service", "service", "loop"], env=dict(os.environ, HOME=HOME, SECRET="x", TZ="Asia/Seoul", DECK_TZ="Asia/Seoul"),
                             preexec_fn=like_the_phone)
        self.appears(seen)
        got = dict(re.split("[=:]", x, maxsplit=1) for x in read(seen).splitlines())
        self.assertEqual(("t-service", "1.0.0", "a b", "service:t-service/loop"), tuple(got[k] for k in ("POCKETOP_EXT_ID", "POCKETOP_EXT_VERSION", "arg", "POCKETOP_RUN")))
        self.assertNotIn("POCKETOP_ACTION", got)   # 스크립트에만
        self.assertNotIn("SECRET", got)
        self.assertEqual(("Asia/Seoul", "Asia/Seoul"), (got["TZ"], got["DECK_TZ"]))
        self.assertEqual([0, 0], [int(got[k].strip(), 16) for k in ("SigBlk", "SigIgn")])
        p.send_signal(signal.SIGTERM)
        self.assertEqual(-signal.SIGTERM, p.wait(10))
        for wrong in (("t-service", "service", "none"), ("t-service", "what", "loop"), ("t-none", "service", "loop")):
            self.assertEqual(2, engine("run", *wrong)[0])
        os.unlink(seen)
        engine("uninstall", "t-service", "--purge", check=0)
        self.same()

    def test_run_what_the_user_presses(self):
        """타일·위젯·설정의 명령은 허락받은 때의 기록에서 나온다: 깔린 뒤 설치 폴더의 manifest 를 고쳐도 바뀌지 않는다 (규격 3.5·3.6·3.8)"""
        seen = "/tmp/pkt-action"
        label = {"en": "x", "ko": "x"}
        b = bundle("t-action", cmds=["pkt-action"], tiles=[
            {"id": "note", "icon": "nf:f249", "label": label, "action": {"guest": ["pkt-action", "note"]}},
            {"id": "top", "icon": "nf:f249", "label": label, "action": {"terminal": ["pkt-action", "top"]}},
            {"id": "view", "icon": "nf:f249", "label": label, "action": {"monitor": {"cmd": ["pkt-action", "view"], "desktop": ["pkt-action", "window"]}}},
            {"id": "gone", "icon": "nf:f249", "label": label, "action": {"terminal": ["pkt-no-such"]}}],
            widgets=[{"id": "disk", "type": "value", "label": label, "source": {"cmd": ["true"]}, "every": 60, "tap": {"guest": ["pkt-action", "tap"]}}],
            settings=[{"id": "size", "type": "number", "label": label, "min": 1, "max": 9, "default": 2, "apply": ["pkt-action", "apply"]},
                      {"id": "clear", "type": "action", "label": label, "run": ["pkt-action", "run"]}])
        with open(b + "/bin/pkt-action", "w") as f:
            f.write("#!/bin/sh\n{ echo \"arg=$1\"; echo \"sid=$(ps -o sid= -p $$ 2>/dev/null || cut -d' ' -f6 /proc/$$/stat)\"; env; } > %s\necho to-the-screen\n" % seen)
        engine("install", b, check=0)

        def press(*args, **more):
            p = subprocess.run([sys.executable, ENGINE, "run", "t-action", *args], env=dict(os.environ, HOME=HOME, **more), capture_output=True, text=True, timeout=20)
            got = dict(x.split("=", 1) for x in read(seen).splitlines() if "=" in x) if os.path.exists(seen) else {}
            if got:
                os.unlink(seen)
            return p, got

        with open("/opt/pocketop/ext/t-action/1.0.0/extension.json", "w") as f:
            f.write("{}")
        for args, arg in ((("tile", "note", "guest"), "note"), (("tile", "top", "terminal"), "top"), (("tile", "view", "monitor"), "view"),
                          (("tile", "view", "desktop"), "window"), (("widget", "disk", "guest"), "tap"), (("setting", "clear", "run"), "run")):
            p, got = press(*args, TERM="xterm-256color")
            self.assertEqual((0, arg, "%s-%s:t-action/%s" % (args[0], args[2], args[1])), (p.returncode, got["arg"], got["POCKETOP_RUN"]))
            self.assertNotIn("POCKETOP_SETTING", got)
            mine = args[2] == "terminal"   # 폰 터미널의 화면과 세션을 그대로 쓴다. 나머지는 로그로, 새 세션에서
            self.assertEqual("to-the-screen\n" if mine else "", p.stdout)
            self.assertEqual(mine, got["sid"].strip() == str(os.getsid(0)))
        self.assertIn("to-the-screen", read(HOME + "/.local/state/pocketop/ext/t-action/log/tile-note.log"))

        for zone in ("Asia/Seoul", "America/New_York"):   # 폰의 시간대를 바꾸면 다음에 뜨는 것부터 새 값이다
            self.assertEqual(zone, press("tile", "note", "guest", TZ=zone)[1]["TZ"])
        p, got = press("setting", "size", "apply", POCKETOP_VALUE="7")
        self.assertEqual(("size", "7", "apply"), tuple(got[k] for k in ("POCKETOP_SETTING", "POCKETOP_VALUE", "arg")))
        p, got = press("tile", "gone", "terminal")
        self.assertEqual((127, True), (p.returncode, "pkt-no-such" in p.stderr))
        for wrong in (("tile", "note"), ("tile", "note", "terminal"), ("tile", "none", "guest"), ("setting", "size", "run"), ("service", "note", "guest")):
            self.assertEqual(2, press(*wrong)[0].returncode, wrong)
        engine("uninstall", "t-action", "--purge", check=0)
        self.same()

    def test_interrupted_uninstall_keeps_its_report(self):
        asked = HOME + "/.config/pkt-asked2"
        with open(asked, "w") as f:
            f.write("original\n")
        b = bundle("t-resume", files=[{"path": "~/.config/pkt-asked2", "mode": "restore", "ifChanged": "restore"}],
                   scripts={"install": "echo ext > " + asked})
        engine("install", b, check=0)
        with open(asked, "a") as f:
            f.write("user edit\n")
        engine("uninstall", "t-resume", "--purge", env={"POCKETOP_ENGINE_DIE_AT": "un-packages"}, check=137)
        # 다시 청하면 마저 지우고, 처음 청한 쪽이 받지 못한 결과(치워 둔 판의 자리)를 준다
        res = engine("uninstall", "t-resume", check=0)[1]["result"]
        self.assertEqual(("removing", "removed"), (res["was"], res["now"]))
        self.assertEqual("ext\nuser edit\n", read(res["restored"][0]["replaced"]))
        self.assertEqual("original\n", read(asked))
        os.unlink(asked)
        self.same()

    # ----- 패키지: 같이 쓰는 것, 사람이 따로 깐 것 -----
    def test_shared_packages(self):
        a = bundle("t-a", permissions={"apt": ["pkt-app"]})
        both = bundle("t-b", permissions={"apt": ["pkt-other", "pkt-app"]})
        dep = bundle("t-c", permissions={"apt": ["pkt-other"]})
        for first, second in (("t-a", "t-b"), ("t-b", "t-a")):   # 둘 다 pkt-app 을 적었다: 마지막 하나가 지워질 때 지운다
            with self.subTest(declared_by_both=first):
                engine("install", a, check=0)
                engine("install", both, check=0)
                engine("uninstall", first, "--purge", check=0)
                self.assertTrue(self.installed("pkt-app") and self.installed("pkt-lib"))
                engine("uninstall", second, "--purge", check=0)
                self.same(first)
        for first, second in (("t-a", "t-c"), ("t-c", "t-a")):   # 의존(pkt-lib)만 같이 쓴다
            with self.subTest(shared_dependency=first):
                engine("install", a, check=0)
                engine("install", dep, check=0)
                rc, out = engine("uninstall", first, "--purge", check=0)
                # pkt-lib 는 t-a 가 깔 때 따라온 것이다: t-a 를 먼저 지우면 pkt-other 가 기대고 있어 남고, 나중에 t-c 를 지울 때 함께 지워진다
                self.assertEqual(["package-left:needed"] if first == "t-a" else [], codes(out))
                self.assertTrue(self.installed("pkt-lib"))
                self.assertFalse(self.installed("pkt-app" if first == "t-a" else "pkt-other"))
                engine("uninstall", second, "--purge", check=0)
                self.same(first)

    def test_user_installed_package_stays(self):
        engine("install", bundle("t-user", permissions={"apt": ["pkt-app"]}), check=0)
        self.assertIn("pkt-app", sh("apt-mark showauto"))
        sh("apt-get install -y pkt-app")   # 사람이 스스로 깐다: apt 가 manual 로 바꾼다
        rc, out = engine("uninstall", "t-user", "--purge", check=0)
        self.assertEqual(["package-left:needed", "package-left:user-installed"], codes(out))
        self.assertTrue(self.installed("pkt-app") and self.installed("pkt-lib"))
        sh("apt-get purge -y pkt-app pkt-lib")
        engine("recover", check=0)   # 사람이 손으로 지운 것을 엔진의 장부에서도 뺀다
        self.same()

    def test_script_asks_for_another_extensions_package(self):
        engine("install", bundle("t-first", permissions={"apt": ["pkt-app"]}), check=0)
        engine("install", bundle("t-asker", scripts={"install": "apt-get install -y pkt-app >/dev/null"}), check=0)   # apt 가 manual 로 바꾼다
        self.assertIn("pkt-app", sh("apt-mark showauto"))   # 사람이 깐 것이 아니다
        engine("uninstall", "t-first", "--purge", check=0)
        self.assertTrue(self.installed("pkt-app"))   # 나중 확장도 쓴다
        engine("uninstall", "t-asker", "--purge", check=0)
        self.same()

    def test_preinstalled_package_is_not_ours(self):
        engine("install", bundle("t-pre", permissions={"apt": ["pkt-user"]}), check=0)
        engine("uninstall", "t-pre", "--purge", check=0)
        self.assertTrue(self.installed("pkt-user"))
        self.same()

    # ----- 적지 않은 것 -----
    def test_undeclared(self):
        b = bundle("t-sneaky", permissions={"apt": ["pkt-app"]}, scripts={
            "install": "echo s > /usr/local/share/pkt-sneaky; mkdir -p /usr/local/share/pkt-dir; echo s > /usr/local/share/pkt-dir/f\n"
                       "echo s > ~/pkt-home-file; echo '# touched' >> ~/.bashrc; apt-get install -y pkt-solo >/dev/null"})
        res = engine("install", b, check=0)[1]["result"]
        self.assertEqual(["/home/ubuntu/pkt-home-file", "/usr/local/share/pkt-dir/f", "/usr/local/share/pkt-sneaky"], res["undeclaredFiles"])
        self.assertEqual(["/home/ubuntu/.bashrc"], res["touched"])
        self.assertEqual(["pkt-solo"], res["undeclaredPackages"])
        self.assertEqual([{"code": "undeclared-package", "name": "pkt-solo"}], res["notes"])
        res = engine("uninstall", "t-sneaky", "--purge", check=0)[1]["result"]
        self.assertEqual([{"path": "/home/ubuntu/pkt-home-file", "mode": "undeclared", "why": "home"}], res["kept"])   # 홈의 것은 지우지 않는다
        self.assertEqual(["/home/ubuntu/.bashrc"], res["touched"])   # 사본이 없어 되돌리지 못한다: 다시 알린다
        self.assertFalse(os.path.exists("/usr/local/share/pkt-dir") or self.installed("pkt-solo"))
        os.unlink(HOME + "/pkt-home-file")
        with open(HOME + "/.bashrc", "w") as f:
            f.write("# bashrc\nalias ll='ls -l'\n")
        self.same()

    # 설치하는 사이에 데스크탑과 훅이 스스로 쓴 것은 확장이 한 일이 아니다 (#169). 바로 옆의 것은 그대로 센다
    def test_files_the_desktop_writes_by_itself(self):
        state, hook, clips = HOME + "/.local/state", "/var/lib/ddnatv", HOME + "/.local/share/klipper"
        os.makedirs(hook)
        os.makedirs(clips)
        for p in (state + "/kickerstaterc", state + "/my-tool", hook + "/hardlinks", clips + "/history3.sqlite"):
            sh("echo before > " + p)
        try:
            write = "echo x >> ~/.local/state/kickerstaterc; echo x > ~/.local/state/dolphinstaterc; echo x >> /var/lib/ddnatv/hardlinks\n"
            write += "for f in '' -shm -wal -journal; do echo x >> ~/.local/share/klipper/history3.sqlite$f; done; echo x > ~/.local/share/klipper/mine.sqlite\n"
            write += "mkdir -p ~/.local/share/klipper/data/1a2b ~/.local/share/klipper/database; echo x > ~/.local/share/klipper/data/1a2b/3c4d; echo x > ~/.local/share/klipper/database/mine\n"
            res = engine("install", bundle("t-kde", scripts={"install": write + "echo x >> ~/.local/state/my-tool"}), check=0)[1]["result"]
            self.assertEqual(([clips + "/database/mine", clips + "/mine.sqlite"], [state + "/my-tool"]), (res["undeclaredFiles"], res["touched"]))
            # 앞 판의 엔진이 적어 둔 기록
            at = STATE + "/engine/records/t-kde.json"
            with open(at) as f:
                rec = json.load(f)
            rec["touched"] += [state + "/kickerstaterc", hook + "/hardlinks"]
            rec["files"][clips + "/history3.sqlite-wal"] = rec["files"][clips + "/data/1a2b/3c4d"] = rec["files"][clips + "/mine.sqlite"]
            with open(at, "w") as f:
                json.dump(rec, f)
            res = engine("uninstall", "t-kde", "--purge", check=0)[1]["result"]
            self.assertEqual(([clips + "/database/mine", clips + "/mine.sqlite"], [state + "/my-tool"]), (sorted(k["path"] for k in res["kept"]), res["touched"]))
            self.assertEqual([True, True], [os.path.exists(clips + p) for p in ("/history3.sqlite-wal", "/data/1a2b/3c4d")])
        finally:
            for n in ("kickerstaterc", "dolphinstaterc", "my-tool"):
                remove(state + "/" + n)
            remove(hook)
            remove(clips)
            if not os.listdir(os.path.dirname(clips)):
                os.rmdir(os.path.dirname(clips))
        self.same()

    # ----- 거절: 바꾼 것 없이 -----
    def test_rejects(self):
        engine("install", bundle("t-owner", files=[{"path": "/usr/share/pkt-owner/"}, {"path": "~/.bashrc", "mode": "block"}],
                                 scripts={"install": "mkdir -p /usr/share/pkt-owner"}, cmds=["pkt-owner"]), check=0)
        mid = snapshot()
        cases = [("own-exists", dict(files=[{"path": "/etc/hostname"}])),
                 ("own-exists", dict(files=[{"path": "/etc/apt/"}])),
                 ("path-forbidden", dict(files=[{"path": "/opt/pocketop/ext/x"}])),
                 ("path-forbidden", dict(files=[{"path": "~/.config/"}])),
                 ("path-forbidden", dict(files=[{"path": "/etc/"}])),
                 ("path-forbidden", dict(files=[{"path": "/tmp/x"}])),
                 ("path-forbidden", dict(files=[{"path": "/usr/share/pkt-link/x"}])),
                 ("path-forbidden", dict(files=[{"path": "/etc/pkt-keep.conf", "mode": "keep"}])),   # 지워도 남는 파일은 홈에만
                 ("path-forbidden", dict(files=[{"path": "~/pkt-out/x", "mode": "keep"}])),
                 ("path-forbidden", dict(files=[{"path": "~/pkt-host", "mode": "keep"}])),
                 ("mode-needs-file", dict(files=[{"path": "~/.pkt-keep/", "mode": "keep"}])),
                 ("bad-manifest", dict(files=[{"path": "~/.pkt-keep", "mode": "forever"}])),
                 ("path-overlap", dict(files=[{"path": "/usr/share/pkt-owner/inner"}])),
                 ("path-overlap", dict(files=[{"path": "~/.bashrc", "mode": "restore"}])),
                 ("command-exists", dict(cmds=["ls"])),
                 ("command-exists", dict(cmds=["pkt-owner"])),
                 ("already-installed", dict(ext_id="t-owner"))]
        os.symlink("/etc", HOME + "/pkt-out")   # 링크를 지나 홈 밖에 닿는 keep: 윗폴더가 링크, 파일 자체가 링크
        os.symlink("/etc/hostname", HOME + "/pkt-host")
        os.symlink(STATE, "/usr/share/pkt-link")   # 링크를 지나 엔진의 자리에 닿는 경로
        try:
            for code, kw in cases:
                with self.subTest(code=code, kw=kw):
                    b = bundle(kw.pop("ext_id", "t-reject"), scripts={"install": "true"}, **kw)
                    self.assertEqual(code, engine("install", b, check=2)[1]["error"]["code"])
                    self.assertEqual(code, engine("check", b, check=2)[1]["error"]["code"])   # 앱은 사람에게 묻기 전에 이것으로 본다
        finally:
            os.unlink("/usr/share/pkt-link")
            os.unlink(HOME + "/pkt-out")
            os.unlink(HOME + "/pkt-host")
        fine = bundle("t-fine", files=[{"path": "/usr/share/pkt-fine/"}], scripts={"install": "exit 1"}, cmds=["pkt-fine"])
        self.assertEqual({"extensions": [{"id": "t-fine", "version": "1.0.0"}]}, engine("check", fine, check=0)[1]["result"])
        self.assertEqual(mid, snapshot())
        engine("install", bundle("t-block", files=[{"path": "~/.bashrc", "mode": "block"}]), check=0)   # block 끼리는 된다
        engine("uninstall", "t-block", "--purge", check=0)
        engine("uninstall", "t-owner", "--purge", check=0)
        self.same()

    # 앱의 파일은 선언하지 못한다 (규격 6장). 목록은 앱이 설치 전에 쓴다 (guest/GuestFiles.java)
    def test_guest_files_belong_to_the_app(self):
        names = "/usr/local/share/deck/guest-files.list"
        made = [d for d in ("/usr/local/share/deck",) if not os.path.isdir(d)]
        os.makedirs(os.path.dirname(names), exist_ok=True)
        with open(names, "w") as f:
            f.write("/usr/local/bin/deck-open\n/usr/local/lib/deck/ext_engine.py\n")
        os.symlink("/usr/local/bin/deck-open", "/etc/pkt-to-app")   # 링크를 지나 앱의 파일에 쓰는 선언
        try:
            for path in ("/usr/local/bin/deck-open", "/usr/local/lib/deck/ext_engine.py", "/etc/pkt-to-app"):
                for mode in ("own", "restore") if path != "/etc/pkt-to-app" else ("restore",):
                    with self.subTest(path=path, mode=mode):
                        b = bundle("t-app", files=[{"path": path, "mode": mode}], scripts={"install": "true"})
                        self.assertEqual("path-is-guest-file", engine("install", b, check=2)[1]["error"]["code"])
        finally:
            os.unlink("/etc/pkt-to-app")
            os.unlink(names)
            for d in made:
                os.rmdir(d)
        self.same()

    # UTF-8 이 아닌 파일 이름 (F-30): 기록도 답도 되고, 지우면 처음과 같다
    def test_file_names_that_are_not_utf8(self):
        b = bundle("t-bytes", files=[{"path": "/usr/share/pkt-bytes/"}],
                   scripts={"install": "mkdir -p /usr/share/pkt-bytes; echo x > /usr/share/pkt-bytes/$'a\\xff'; echo y > /usr/local/share/$'pkt-\\xfe'"})
        out = engine("install", b, check=0)[1]["result"]
        self.assertEqual([os.fsdecode(b"/usr/local/share/pkt-\xfe")], out["undeclaredFiles"])
        self.assertTrue(os.path.exists(b"/usr/share/pkt-bytes/a\xff"))
        engine("uninstall", "t-bytes", "--purge", check=0)
        self.same()

    # ----- 사람이 허용한 묶음만 깐다: 해시는 규격의 것(검사 도구)이고, 복사한 뒤에 본다 -----
    def test_digest_of_what_was_allowed(self):
        marker = "/tmp/pkt-digest-ran"
        b = bundle("t-digest", files=[{"path": "/usr/share/pkt-digest"}], cmds=["pkt-digest"],
                   scripts={"install": "touch %s; echo x > /usr/share/pkt-digest" % marker})
        os.makedirs(b + "/icons/a-b")
        for name in ("icons/a-b/x", "icons/a.txt", "icons/a"):   # 경로의 바이트 차례: 폴더를 따라간 차례와 다르다
            with open("%s/%s" % (b, name), "w") as f:
                f.write(name)
        want = sh([sys.executable, os.path.join(REPO, "tools/ci/ext-manifest-check.py"), "--digest", b]).strip()
        self.assertRegex(want, "^[0-9a-f]{64}$")
        engine("install", b, "--digest", want, check=0)
        self.assertTrue(os.path.exists(marker))
        os.unlink(marker)
        engine("uninstall", "t-digest", "--purge", check=0)

        def refused(why):
            with self.subTest(changed=why):
                self.assertEqual("bundle-changed", engine("install", b, "--digest", want, check=1)[1]["error"]["code"])
                self.assertFalse(os.path.exists(marker), "바뀐 묶음의 스크립트가 돌았다")
                self.same(why)
        with open(b + "/icons/a", "w") as f:
            f.write("other")
        refused("내용")
        with open(b + "/icons/a", "w") as f:
            f.write("icons/a")
        os.chmod(b + "/icons/a", 0o755)
        refused("권한")
        os.chmod(b + "/icons/a", 0o644)
        with open(b + "/more", "w") as f:
            f.write("x")
        refused("더한 파일")
        os.unlink(b + "/more")
        os.symlink("/etc/passwd", b + "/link")
        refused("링크")
        os.unlink(b + "/link")
        os.makedirs(b + "/empty")   # 빈 폴더는 해시에 들지 않는다 (git 이 담지 않는다)
        engine("install", b, "--digest", want, check=0)
        os.unlink(marker)
        engine("uninstall", "t-digest", "--purge", check=0)
        for bad in (["--digest"], ["--sha", want], ["--digest", want, "--digest", want]):
            self.assertEqual("usage", engine("install", b, *bad, check=2)[1]["error"]["code"])
        self.same()

    def test_assets(self):
        """앱이 받아 둔 자산 (규격 3.10): manifest 에 적힌 것만, 적힌 그것일 때만 놓이고, 아니면 스크립트가 돌기 전에 깔기 전으로 돌아간다"""
        marker, got = "/tmp/pkt-asset-ran", tempfile.mkdtemp(prefix="assets-")
        data = {"a.bin": os.urandom(3 << 20), "a.bin.part": b"small\n"}

        def put():
            remove(got)
            os.mkdir(got)
            for name, body in data.items():
                with open(os.path.join(got, name), "wb") as f:
                    f.write(body)
        put()
        decl = [{"name": n, "url": "https://example.com/" + n, "size": len(d), "sha256": hashlib.sha256(d).hexdigest()} for n, d in data.items()]
        b = bundle("t-asset", assets=decl, scripts={"install": "cat \"$POCKETOP_EXT_DIR/assets/a.bin.part\" > %s" % marker})
        want = sh([sys.executable, os.path.join(REPO, "tools/ci/ext-manifest-check.py"), "--digest", b]).strip()
        with open(got + "/not-declared", "w") as f:
            f.write("x")
        engine("install", b, "--digest", want, "--assets", got, check=0)
        self.assertEqual("small\n", read(marker))
        os.unlink(marker)
        self.assertEqual(sorted(data), sorted(os.listdir("/opt/pocketop/ext/t-asset/1.0.0/assets")))
        engine("uninstall", "t-asset", "--purge", check=0)
        self.same("깔았다 지움")

        def swap(body=None, link=None, pipe=False):
            os.unlink(got + "/a.bin")
            if body is not None:
                with open(got + "/a.bin", "wb") as f:
                    f.write(body)
            elif link:
                os.symlink(link, got + "/a.bin")
            elif pipe:
                os.mkfifo(got + "/a.bin")
        whole = data["a.bin"]
        with open(b + "/../same.bin", "wb") as f:   # 내용은 맞지만 링크로만 닿는다
            f.write(whole)
        for why, change in (("한 바이트 다름", {"body": whole[:-1] + bytes([whole[-1] ^ 1])}), ("받다 끊김", {"body": whole[:1 << 20]}), ("더 큼", {"body": whole + b"x"}),
                            ("없음", {}), ("링크", {"link": os.path.realpath(b + "/../same.bin")}), ("파이프", {"pipe": True})):
            with self.subTest(asset=why):
                put()
                swap(**change)
                self.assertEqual("asset-changed", engine("install", b, "--digest", want, "--assets", got, check=1)[1]["error"]["code"])
                self.assertFalse(os.path.exists(marker), "자산이 다른데 스크립트가 돌았다")
                self.same(why)
        os.unlink(os.path.realpath(b + "/../same.bin"))
        self.assertEqual("asset-changed", engine("install", b, "--digest", want, check=1)[1]["error"]["code"])   # 앱이 자산을 주지 않았다
        put()
        engine("install", b, "--digest", want, "--assets", got, env={"POCKETOP_ENGINE_DIE_AT": "assets"}, check=137)
        engine("recover", check=0)
        self.assertFalse(os.path.exists(marker))
        self.same("놓다 끊김")
        for name in ("../evil", "a/b", "..", ".hid", "/etc/evil"):   # 앱이 거르지만 엔진도 믿지 않는다
            with self.subTest(name=name):
                bad = bundle("t-asset", assets=[dict(decl[0], name=name)])
                self.assertEqual("bad-manifest", engine("install", bad, "--assets", got, check=2)[1]["error"]["code"])
        self.same()

    def test_no_script_runs_before_the_digest_is_checked(self):
        """허용한 것과 다른 묶음은 되돌릴 때의 reload 도 돌지 않는다. 확인하기 전에 끊겼을 때도 같다 (PR #118 리뷰)"""
        marker = "/tmp/pkt-unchecked-ran"
        line = "touch %s\n" % marker
        b = bundle("t-unchecked", scripts={w: line for w in ("install", "uninstall", "reload")})
        want = sh([sys.executable, os.path.join(REPO, "tools/ci/ext-manifest-check.py"), "--digest", b]).strip()
        with open(b + "/reload.sh", "a") as f:
            f.write("echo changed\n")

        def quiet(why):
            self.assertFalse(os.path.exists(marker), "확인하지 않은 묶음의 스크립트가 돌았다: " + why)
            self.same(why)
        self.assertEqual("bundle-changed", engine("install", b, "--digest", want, check=1)[1]["error"]["code"])
        quiet("해시가 다름")
        for point in ("recorded", "copied"):
            engine("install", b, "--digest", want, env={"POCKETOP_ENGINE_DIE_AT": point}, check=137)
            self.assertEqual("rolled-back", engine("recover", check=0)[1]["result"]["recovered"][0]["now"])
            quiet(point + " 에서 끊김")
            # 되돌리기를 하다 또 끊긴 것을 제거가 이어받아도
            engine("install", b, "--digest", want, env={"POCKETOP_ENGINE_DIE_AT": point}, check=137)
            engine("uninstall", "t-unchecked", check=0)
            quiet(point + " 에서 끊기고 제거")
        # 확인한 뒤면 허용한 그 묶음이다: 되돌린 뒤의 reload 는 약속대로 돈다 (규격 3.10)
        engine("install", b, env={"POCKETOP_ENGINE_DIE_AT": "checked"}, check=137)
        engine("recover", check=0)
        self.assertTrue(os.path.exists(marker))
        os.unlink(marker)
        self.same()

    # ----- 같은 파일을 두 확장이 통째로 바꿈: 어느 차례로 지워도 처음으로 -----
    def test_stacked_restore(self):
        decl = [{"path": "~/.config/plasmarc", "mode": "restore"}, {"path": "~/.config/pkt-new", "mode": "restore"}]
        a = bundle("t-s1", files=decl, scripts={"install": "echo s1 > ~/.config/plasmarc; echo s1 > ~/.config/pkt-new"})
        b = bundle("t-s2", files=decl, scripts={"install": "echo s2 > ~/.config/plasmarc; echo s2 > ~/.config/pkt-new"})
        for first, second in (("t-s2", "t-s1"), ("t-s1", "t-s2")):
            with self.subTest(first=first):
                engine("install", a, check=0)
                engine("install", b, check=0)
                engine("uninstall", first, "--purge", check=0)
                self.assertEqual("s1\n" if first == "t-s2" else "s2\n", read(HOME + "/.config/plasmarc"))
                engine("uninstall", second, "--purge", check=0)
                self.same(first)


    # ----- 없던 파일에 두 확장이 줄 묶음을 넣음: 어느 차례로 지워도 파일과 폴더가 사라진다 -----
    def test_stacked_block(self):
        rc_file = HOME + "/.config/pkt-blk/rc"
        decl = [{"path": "~/.config/pkt-blk/rc", "mode": "block"}]
        a = bundle("t-b1", files=decl, scripts={"install": "mkdir -p ~/.config/pkt-blk; printf '%%s' '%s' >> %s" % (block("t-b1"), rc_file)})
        b = bundle("t-b2", files=decl, scripts={"install": "mkdir -p ~/.config/pkt-blk; printf '%%s' '%s' >> %s" % (block("t-b2"), rc_file)})
        for first, second in (("t-b2", "t-b1"), ("t-b1", "t-b2")):
            with self.subTest(first=first):
                engine("install", a, check=0)
                engine("install", b, check=0)
                engine("uninstall", first, "--purge", check=0)
                self.assertEqual(block(second), read(rc_file))
                engine("uninstall", second, "--purge", check=0)
                self.same(first)

    # ===== 리뷰(PR #92)에서 나온 것: 누구 것인지 확실하지 않으면 지우지 않고 알린다 =====

    # ----- 막는 지적 1: 스크립트의 apt 가 깔려 있던 패키지를 올린다. 그 패키지의 파일은 dpkg 의 것이다 -----
    def test_script_apt_upgrades_an_installed_package(self):
        for tail, rc in (("", 0), ("; exit 1", 1)):
            with self.subTest(install_exit=rc):
                b = bundle("t-up", permissions={"scriptPackages": ["pkt-need"]}, scripts={"install": "apt-get install -y pkt-need >/dev/null" + tail})
                out = engine("install", b, check=rc)[1]
                self.assertEqual("ii 9999:2.0", self.status("pkt-up"))
                if rc == 0:
                    self.assertEqual(([], []), (out["result"]["undeclaredFiles"], out["result"]["touched"]))   # 판만 올라간 패키지의 파일은 세지 않는다
                    engine("uninstall", "t-up", "--purge", check=0)
                self.assertFalse(self.installed("pkt-need"))
                self.assertEqual(["libpktup.so.2.0"], os.listdir("/usr/lib/pkt-up"))
                self.assertEqual("", sh("dpkg --verify pkt-up"))
                sh("apt-get install -y --allow-downgrades pkt-up=9999:1.0")
                self.same()

    # 패키지의 파일을 스크립트가 고친 것은 선언 밖에 쓴 것으로 센다 (규격 5.1). 스크립트가 방금 깐 패키지의 것이든, 전부터 있던 패키지의 것이든
    def test_script_changes_a_package_file(self):
        b = bundle("t-pkgedit", permissions={"scriptPackages": ["pkt-solo"]},
                   scripts={"install": "apt-get install -y pkt-solo >/dev/null; echo changed > /usr/share/pkt-solo/marker; echo changed >> /usr/share/pkt-user/marker"})
        res = engine("install", b, check=0)[1]["result"]
        self.assertEqual((["/usr/share/pkt-solo/marker", "/usr/share/pkt-user/marker"], []), (res["touched"], res["undeclaredFiles"]))
        engine("uninstall", "t-pkgedit", "--purge", check=0)
        with open("/usr/share/pkt-user/marker", "w") as f:
            f.write("pkt-user\n")
        self.same()

    # 같은 뿌리: 확장이 제 폴더라고 선언한 곳에 패키지가 파일을 둔다. 그 패키지를 사람이 제 것으로 하면 파일도 남아야 한다
    def test_package_file_in_a_declared_folder(self):
        b = bundle("t-pkgdir", files=[{"path": "/usr/share/pkt-solo/"}], permissions={"scriptPackages": ["pkt-solo"]},
                   scripts={"install": "apt-get install -y pkt-solo >/dev/null; echo mine > /usr/share/pkt-solo/extra"})
        engine("install", b, check=0)
        sh("apt-get install -y pkt-solo")   # 사람이 스스로 깐다
        engine("uninstall", "t-pkgdir", "--purge", check=0)
        self.assertEqual(["marker"], os.listdir("/usr/share/pkt-solo"))
        self.assertEqual("", sh("dpkg --verify pkt-solo"))
        sh("apt-get purge -y pkt-solo")
        engine("recover", check=0)
        self.same()

    # 같은 뿌리의 둘째 길: 되돌릴 때 다른 프로세스가 dpkg 잠금을 쥐고 있어 패키지를 못 지운다. 그 패키지의 파일은 건드리지 않는다
    def test_rollback_while_dpkg_is_locked(self):
        with open("/tmp/pkt-hold.py", "w") as f:
            f.write("import fcntl, os, time\nfs = [open(p, 'w') for p in ('/var/lib/dpkg/lock-frontend', '/var/lib/dpkg/lock')]\n"
                    "[fcntl.lockf(x, fcntl.LOCK_EX) for x in fs]\nopen('/tmp/pkt-hold.pid', 'w').write(str(os.getpid()))\ntime.sleep(600)\n")
        b = bundle("t-lock", permissions={"scriptPackages": ["pkt-solo"]},
                   scripts={"install": "apt-get install -y pkt-solo >/dev/null; setsid python3 /tmp/pkt-hold.py >/dev/null 2>&1 &\n"
                                       "while [ ! -s /tmp/pkt-hold.pid ]; do sleep 0.1; done; exit 1"})
        try:
            out = engine("install", b, env={"POCKETOP_ENGINE_TIMEOUTS": "lock=3"}, check=1)[1]
        finally:
            os.kill(int(read("/tmp/pkt-hold.pid")), signal.SIGKILL)
            os.unlink("/tmp/pkt-hold.pid")
        self.assertEqual("script-failed", out["error"]["code"])
        self.assertIn("package-left:apt-failed", codes(out))
        self.assertTrue(self.installed("pkt-solo"))
        self.assertEqual("", sh("dpkg --verify pkt-solo"))   # 못 지운 패키지는 온전하다
        # 그 뒤 다른 확장이 그 패키지를 청하면 그 확장의 것이 되고, 그 확장을 지울 때 지워진다
        engine("install", bundle("t-lock2", permissions={"apt": ["pkt-solo"]}), check=0)
        self.assertTrue(os.path.exists("/usr/share/pkt-solo/marker"))
        engine("uninstall", "t-lock2", "--purge", check=0)
        self.same()

    # ----- 막는 지적 2: 한 선언을 되돌리지 못해도 나머지는 되돌리고, 되돌리지 못한 것의 설치 전 사본은 버리지 않는다 -----
    def test_one_failing_declaration_does_not_stop_the_rest(self):
        first, lost, rc_file = HOME + "/.config/pkt-first", HOME + "/.config/pkt-lost", HOME + "/.config/plasmarc"
        for p in (first, lost):
            with open(p, "w") as f:
                f.write("original\n")
        b = bundle("t-step", files=[{"path": "~/.config/pkt-first", "mode": "restore", "ifChanged": "restore"},
                                    {"path": "~/.config/pkt-lost", "mode": "restore", "ifChanged": "restore"},
                                    {"path": "~/.config/plasmarc", "mode": "restore"}, {"path": "/etc/pkt-step.conf"}],
                   scripts={"install": "echo ext > %s; echo ext > %s; echo ext > %s; echo own > /etc/pkt-step.conf" % (first, lost, rc_file)})
        engine("install", b, check=0)
        os.unlink(first)
        os.makedirs(first + "/sub")   # 사람이 그 이름을 폴더로 바꿨다
        with open(first + "/sub/mine", "w") as f:
            f.write("mine\n")
        os.unlink(STATE + "/engine/backup/t-step/1")   # 장부가 깨졌다: 둘째 선언의 사본이 없고 파일은 바뀌었다
        with open(lost, "a") as f:
            f.write("user edit\n")
        out = engine("uninstall", "t-step", "--purge", check=0)[1]
        kept = {k["path"]: k for k in out["result"]["kept"]}
        self.assertEqual("[Theme]\nname=default\n", read(rc_file))   # 나머지 선언은 되돌려진다
        self.assertFalse(os.path.exists("/etc/pkt-step.conf"))
        self.assertEqual("mine\n", read(first + "/sub/mine"))   # 폴더가 된 자리는 건드리지 않고, 설치 전 사본의 자리를 알린다
        self.assertEqual("original\n", read(kept["~/.config/pkt-first"]["original"]))
        self.assertEqual("ext\nuser edit\n", read(lost))   # 사본이 없어 되돌리지 못한 파일도 그대로 두고 알린다
        self.assertEqual("failed", kept["~/.config/pkt-lost"]["why"])
        self.assertIn("file-failed", codes(out))
        shutil.rmtree(first)
        os.unlink(lost)
        self.same()

    # ----- 막는 지적 3: '같이 지우기' 는 링크를 따라가지 않는다 -----
    def test_purge_does_not_follow_links(self):
        os.makedirs("/mnt/pkt-phone/DCIM")
        with open("/mnt/pkt-phone/DCIM/photo.jpg", "w") as f:
            f.write("photo\n")
        try:
            # 데이터 폴더가 링크로 바뀌었다: 링크만 지운다
            engine("install", bundle("t-data", data=["~/pkt-data/"], scripts={"install": "mkdir -p ~/pkt-data; echo save > ~/pkt-data/save"}), check=0)
            shutil.rmtree(HOME + "/pkt-data")
            os.symlink("/mnt/pkt-phone/DCIM", HOME + "/pkt-data")
            out = engine("uninstall", "t-data", "--purge", check=0)[1]
            self.assertEqual(["photo.jpg"], os.listdir("/mnt/pkt-phone/DCIM"))
            self.assertFalse(os.path.lexists(HOME + "/pkt-data"))
            self.assertEqual([], codes(out))
            # 데이터의 윗폴더가 링크로 바뀌었다: 선언한 그 자리가 아니다. 지우지 않고 알린다
            engine("install", bundle("t-data", data=["~/pkt-top/inner/"],
                                     scripts={"install": "mkdir -p ~/pkt-top/inner; echo save > ~/pkt-top/inner/save"}), check=0)
            shutil.move(HOME + "/pkt-top", "/mnt/pkt-phone/top")
            os.symlink("/mnt/pkt-phone/top", HOME + "/pkt-top")
            out = engine("uninstall", "t-data", "--purge", check=0)[1]
            self.assertEqual("save\n", read("/mnt/pkt-phone/top/inner/save"))
            self.assertEqual(["data-left:moved"], codes(out))
            os.unlink(HOME + "/pkt-top")
        finally:
            shutil.rmtree("/mnt/pkt-phone")
        self.same()

    # ----- 막는 지적 4: 사람이 고쳐서 남겨 둔 파일은 다시 깔았다 지워도 사람의 것이다 -----
    def test_leftover_stays_the_users_after_reinstall(self):
        conf = "/etc/pkt-left3.conf"
        b = bundle("t-left3", files=[{"path": conf}], scripts={"install": "[ -e %s ] || echo default > %s" % (conf, conf)})   # 규격 3.10: 여러 번 돌아도 되게
        engine("install", b, check=0)
        with open(conf, "a") as f:
            f.write("mine\n")
        engine("uninstall", "t-left3", check=0)
        for _ in range(2):   # 몇 번을 다시 깔았다 지워도
            engine("install", b, check=0)
            res = engine("uninstall", "t-left3", check=0)[1]["result"]
            self.assertEqual([(conf, "changed")], [(k["path"], k["why"]) for k in res["kept"]])
            self.assertEqual("default\nmine\n", read(conf))
        # 새 설치가 그 파일을 덮어쓰면 사람이 고친 판을 치워 두고 알린다. 덮어쓴 파일은 다시 확장의 것이다
        out = engine("install", bundle("t-left3", files=[{"path": conf}], scripts={"install": "echo v2 > " + conf}), check=0)[1]
        aside = [n for n in out["result"]["notes"] if n["code"] == "leftover-replaced"]
        self.assertEqual([conf], [n["path"] for n in aside])
        self.assertEqual("default\nmine\n", read(aside[0]["replaced"]))
        engine("uninstall", "t-left3", "--purge", check=0)
        self.same()

    # ----- 막는 지적 5: restore·block 으로 선언한 파일이 링크면 링크 너머의 내용까지 사본을 뜨고 되돌린다 -----
    def test_restore_and_block_through_a_link(self):
        dot, conf = HOME + "/dotfiles", HOME + "/.config"
        os.makedirs(dot)
        for name, text in (("pkt-rc", "original\n"), ("pkt-blockrc", "# mine\n")):
            with open("%s/%s" % (dot, name), "w") as f:
                f.write(text)
            os.symlink("%s/%s" % (dot, name), "%s/%s" % (conf, name))   # dotfile 을 링크로 관리한다
        os.symlink(dot + "/pkt-none", conf + "/pkt-dangling")   # 끝이 없는 링크
        decl = [{"path": "~/.config/pkt-rc", "mode": "restore"}, {"path": "~/.config/pkt-blockrc", "mode": "block"},
                {"path": "~/.config/pkt-dangling", "mode": "restore"}]
        body = "echo ext > ~/.config/pkt-rc; printf '%%s' '%s' >> ~/.config/pkt-blockrc; echo ext > ~/.config/pkt-dangling" % block("t-link")

        def original():
            self.assertEqual(("original\n", "# mine\n"), (read(dot + "/pkt-rc"), read(dot + "/pkt-blockrc")))
            self.assertEqual(["pkt-blockrc", "pkt-rc"], sorted(os.listdir(dot)))   # 링크를 지나 생긴 pkt-none 도 사라진다
            self.assertEqual([dot + "/pkt-rc", dot + "/pkt-blockrc", dot + "/pkt-none"],
                             [os.readlink("%s/%s" % (conf, n)) for n in ("pkt-rc", "pkt-blockrc", "pkt-dangling")])

        for tail, rc in (("", 0), ("; exit 1", 1)):
            with self.subTest(install_exit=rc):
                engine("install", bundle("t-link", files=decl, scripts={"install": body + tail}), check=rc)
                if rc == 0:
                    self.assertEqual("ext\n", read(dot + "/pkt-rc"))
                    engine("uninstall", "t-link", "--purge", check=0)
                original()
        # 설치 뒤에 사람이 링크 너머의 내용을 고쳤으면 바뀐 것이다: 남기고, 설치 전 내용의 자리를 알린다
        engine("install", bundle("t-link", files=decl, scripts={"install": body}), check=0)
        with open(dot + "/pkt-rc", "a") as f:
            f.write("user edit\n")
        res = engine("uninstall", "t-link", "--purge", check=0)[1]["result"]
        self.assertEqual([("~/.config/pkt-rc", "changed")], [(k["path"], k["why"]) for k in res["kept"]])
        self.assertEqual("ext\nuser edit\n", read(dot + "/pkt-rc"))
        self.assertEqual("original\n", read(res["kept"][0]["original"]))
        with open(dot + "/pkt-rc", "w") as f:
            f.write("original\n")
        original()
        # 링크 너머가 선언할 수 없는 자리면 설치를 거절한다
        os.symlink("/mnt/pkt-out", conf + "/pkt-far")
        out = engine("install", bundle("t-link", files=[{"path": "~/.config/pkt-far", "mode": "restore"}], scripts={"install": "true"}), check=2)[1]
        self.assertEqual("path-forbidden", out["error"]["code"])
        for n in ("pkt-rc", "pkt-blockrc", "pkt-dangling", "pkt-far"):
            os.unlink("%s/%s" % (conf, n))
        shutil.rmtree(dot)
        self.same()

    # ----- 막는 지적 6: 폴더로 선언한 자리에 사람의 파일이나 링크가 있으면 거절한다 -----
    def test_folder_declared_where_something_else_is(self):
        spot = HOME + "/.config/pkt-appdir"
        b = bundle("t-overfile", files=[{"path": "~/.config/pkt-appdir/"}],
                   scripts={"install": "mkdir -p ~/.config/pkt-appdir && echo x > ~/.config/pkt-appdir/conf && exit 1"})
        os.makedirs("/usr/share/pkt-empty")

        def a_file():
            with open(spot, "w") as f:
                f.write("old-style config\n")

        for name, make in (("file", a_file), ("dangling-link", lambda: os.symlink("/usr/share/pkt-nowhere", spot)),
                           ("link-to-empty-folder", lambda: os.symlink("/usr/share/pkt-empty", spot))):
            with self.subTest(there=name):
                make()
                try:
                    self.assertEqual("own-exists", engine("install", b, check=2)[1]["error"]["code"])
                    self.assertTrue(os.path.lexists(spot))
                    self.assertEqual([], os.listdir("/usr/share/pkt-empty"))
                finally:
                    if os.path.lexists(spot):
                        os.unlink(spot)
        os.rmdir("/usr/share/pkt-empty")
        self.same()

    # ----- 권고 1: 패키지 목록을 묻는 명령이 중간에 죽으면(출력이 잘린다) 그 목록을 믿지 않고 멈춘다 -----
    def test_broken_package_query_stops_the_engine(self):
        shim = "/tmp/pkt-shim"
        os.makedirs(shim, exist_ok=True)
        with open(shim + "/dpkg-query", "w") as f:   # PKT_FAIL_AT 번째로 불릴 때 40줄만 내고 죽는다
            f.write("#!/bin/sh\nn=$(($(cat %s/count 2>/dev/null || echo 0) + 1)); echo $n > %s/count\n"
                    "if [ \"$n\" = \"$PKT_FAIL_AT\" ]; then /usr/bin/dpkg-query \"$@\" | head -40; kill -9 $$; fi\nexec /usr/bin/dpkg-query \"$@\"\n" % (shim, shim))
        os.chmod(shim + "/dpkg-query", 0o755)
        hand = sh("apt-mark showmanual")
        for name, tail in (("failing", "; exit 1"), ("working", "")):
            b = bundle("t-trunc", permissions={"apt": ["pkt-app"], "scriptPackages": ["pkt-solo"]},
                       scripts={"install": "apt-get install -y pkt-solo >/dev/null" + tail})
            for n in range(1, 40):   # 엔진이 목록을 묻는 자리마다 한 번씩
                with self.subTest(install=name, fail_at=n):
                    if os.path.exists(shim + "/count"):
                        os.unlink(shim + "/count")
                    rc, out = engine("install", b, env={"PATH": shim + ":" + os.environ["PATH"], "PKT_FAIL_AT": str(n)})
                    reached = int(read(shim + "/count")) >= n
                    if rc == 0:
                        engine("uninstall", "t-trunc", "--purge", check=0)
                    else:
                        self.assertEqual(1, rc, out)
                        engine("recover", check=0)   # 되돌리다 멈췄으면 여기서 마저 되돌린다
                    self.assertEqual(hand, sh("apt-mark showmanual"), "사람이 깐 패키지의 표시가 바뀜")
                    if os.path.exists(STATE + "/engine/packages.json"):
                        self.assertEqual({}, load(STATE + "/engine/packages.json")["packages"])
                    self.same("%s %d" % (name, n))
                if not reached:
                    break
            self.assertFalse(reached, "묻는 자리가 40번을 넘는다: 범위를 늘릴 것")
        shutil.rmtree(shim)

    # ----- 권고 2: 모르는 state 의 기록은 건드리지 않는다 (새 엔진이 쓴 기록을 옛 엔진이 만났을 때) -----
    def test_unknown_state_is_left_alone(self):
        engine("install", bundle("t-state", files=[{"path": "/etc/pkt-state.conf"}], scripts={"install": "echo own > /etc/pkt-state.conf"}), check=0)
        path = STATE + "/engine/records/t-state.json"
        rec = load(path)
        with open(path, "w") as f:
            json.dump(dict(rec, state="hatching"), f)
        res = engine("recover", check=0)[1]["result"]
        self.assertEqual([("t-state", "hatching", "unknown")], [(r["id"], r["was"], r["now"]) for r in res["recovered"]])
        self.assertEqual("unknown-state", engine("uninstall", "t-state", check=2)[1]["error"]["code"])
        self.assertTrue(os.path.exists("/etc/pkt-state.conf"))
        self.assertEqual(["hatching"], [e["state"] for e in engine("list", check=0)[1]["result"]["extensions"]])
        with open(path, "w") as f:
            json.dump(rec, f)
        engine("uninstall", "t-state", "--purge", check=0)
        self.same()

    # ----- 권고 3: 스크립트가 패키지를 지우고 실패해도 그 패키지를 되돌려 놓는다 -----
    def test_failed_script_still_gets_removed_packages_back(self):
        b = bundle("t-remover2", scripts={"install": "apt-get purge -y pkt-user >/dev/null; exit 1"})
        out = engine("install", b, check=1)[1]
        self.assertEqual("script-failed", out["error"]["code"])
        self.assertIn("package-restored", codes(out))
        self.assertTrue(self.installed("pkt-user"))
        sh("apt-mark manual pkt-user")
        self.same()

    # ----- 리뷰가 확인하지 않고 넘긴 넷 -----
    # 쌓인 사본: A 와 B 사이에 사람이 고친 판이 B 의 사본에만 있다. A 를 먼저 지워 그 사본을 갈아 끼울 때 버리지 않는다
    def test_stacked_restore_keeps_what_the_user_edited_in_between(self):
        rc_file = HOME + "/.config/plasmarc"
        decl = [{"path": "~/.config/plasmarc", "mode": "restore"}]
        engine("install", bundle("t-m1", files=decl, scripts={"install": "echo m1 > " + rc_file}), check=0)
        with open(rc_file, "a") as f:
            f.write("user edit\n")
        engine("install", bundle("t-m2", files=decl, scripts={"install": "echo m2 > " + rc_file}), check=0)
        out = engine("uninstall", "t-m1", "--purge", check=0)[1]
        aside = [n for n in out["result"]["notes"] if n["code"] == "edited-copy-aside"]
        self.assertEqual(["~/.config/plasmarc"], [n["path"] for n in aside])
        self.assertEqual("m1\nuser edit\n", read(aside[0]["replaced"]))
        engine("uninstall", "t-m2", "--purge", check=0)
        self.same()

    # 설정만 남아 있던 패키지(rc)를 확장이 깔았다 지우면 다시 설정만 남은 상태다: 사람이 남겨 둔 설정을 지우지 않는다
    def test_config_only_package_goes_back_to_config_only(self):
        for tail, rc in (("", 0), ("; exit 1", 1)):
            with self.subTest(install_exit=rc):
                engine("install", bundle("t-conf", permissions={"apt": ["pkt-conf"]}, scripts={"install": "true" + tail}), check=rc)
                if rc == 0:
                    self.assertTrue(self.installed("pkt-conf"))
                    engine("uninstall", "t-conf", "--purge", check=0)
                self.assertEqual("rc 9999:1.0", self.status("pkt-conf"))
                self.assertEqual("mine\n", read("/etc/pkt-conf.conf"))
                self.same()

    # 한 확장의 데이터 폴더와 다른 확장의 선언: 겹치면 거절하고, 데이터 폴더를 같이 쓰는 확장이 남아 있으면 지우지 않는다
    def test_data_shared_with_another_extension(self):
        engine("install", bundle("t-d1", data=["~/pkt-shared/"], scripts={"install": "mkdir -p ~/pkt-shared; echo a > ~/pkt-shared/a"}), check=0)
        engine("install", bundle("t-d2", files=[{"path": "/usr/share/pkt-d/"}],
                                 scripts={"install": "mkdir -p /usr/share/pkt-d; echo x > /usr/share/pkt-d/x"}), check=0)
        for kw in (dict(files=[{"path": "~/pkt-shared/x"}]), dict(data=["/usr/share/pkt-d/sub/"]),
                   dict(files=[{"path": "/etc/pkt-d3/"}], data=["/etc/pkt-d3/state"])):
            with self.subTest(kw=kw):
                self.assertEqual("path-overlap", engine("install", bundle("t-d3", scripts={"install": "true"}, **kw), check=2)[1]["error"]["code"])
        engine("install", bundle("t-d4", data=["~/pkt-shared/"]), check=0)
        out = engine("uninstall", "t-d1", "--purge", check=0)[1]
        self.assertEqual(["data-left:shared"], codes(out))
        self.assertEqual("a\n", read(HOME + "/pkt-shared/a"))
        engine("uninstall", "t-d4", "--purge", check=0)   # 마지막으로 쓰는 확장과 함께 지워진다
        self.assertFalse(os.path.exists(HOME + "/pkt-shared"))
        engine("uninstall", "t-d2", "--purge", check=0)
        self.same()

    # 줄 묶음을 빼다 쓰기가 실패해도(용량, 끊김) 파일이 비거나 잘리지 않는다
    def test_block_removal_never_cuts_the_file(self):
        rc_file = HOME + "/.config/pkt-bigrc"
        big = ("# " + "x" * 97 + "\n") * 3000   # 300 KB
        with open(rc_file, "w") as f:
            f.write(big)
        b = bundle("t-big", files=[{"path": "~/.config/pkt-bigrc", "mode": "block"}],
                   scripts={"install": "printf '%%s' '%s' >> %s" % (block("t-big"), rc_file)})
        engine("install", b, check=0)
        with open(rc_file, "a") as f:
            f.write("user line\n")
        # 32 KB 넘는 파일은 쓰지 못하는 채로 지운다 (sh 의 ulimit -f 는 512 바이트 단위)
        out = sh("ulimit -f 64; exec %s %s uninstall t-big --purge 2>/dev/null" % (sys.executable, ENGINE), check=False)
        text = read(rc_file)
        self.assertTrue(text.startswith(big) and text.endswith("user line\n"), "파일이 잘림: %d 바이트 남음" % len(text))
        # 줄 묶음을 빼지 못한 파일은 '남긴 파일' 이고, 설치 전 사본은 (치워 둘 자리도 없었지만) 버려지지 않는다
        kept = json.loads(out.strip().split("\n")[-1])["result"]["kept"]
        self.assertEqual([("~/.config/pkt-bigrc", "failed")], [(k["path"], k["why"]) for k in kept])
        self.assertEqual(big, read(kept[0]["original"]))
        os.unlink(rc_file)
        self.same()
