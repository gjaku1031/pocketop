#!/usr/bin/python3
"""확장 엔진(guest/rootfs/usr/local/lib/deck/ext_engine.py)의 시험 (#33): 진짜 apt·dpkg 가 있는 우분투 컨테이너 안에서 돈다.
직접 부르지 않는다: tools/rootfs/ext-engine-test.sh 가 버리는 컨테이너를 만들어 이 파일을 root 로 돌린다 (게스트처럼 계정 하나).

네트워크는 쓰지 않는다. 시험용 패키지를 dpkg-deb 로 지어 file: 저장소에 두고 apt 가 그것만 보게 한다:
  pkt-app → pkt-lib ← pkt-other   같이 쓰는 의존
  pkt-bad                          설치 스크립트가 실패하는 패키지 (apt 실패)
  pkt-slow                         설치 스크립트가 5초 걸리는 패키지 (apt 도중에 그만두기)
  pkt-solo, pkt-user               혼자인 패키지, 사람이 먼저 깔아 둔 패키지
  그리고 extensions/schema/examples 의 manifest 가 적은 이름마다 빈 패키지 하나

모든 시험의 끝은 같다: 패키지 집합과 파일(경로·내용)이 시험 전과 같은가.
"""
import glob
import hashlib
import json
import os
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import unittest

sys.dont_write_bytecode = True
REPO = os.environ.get("POCKETOP_REPO", "/repo")
ENGINE = os.path.join(REPO, "guest/rootfs/usr/local/lib/deck/ext_engine.py")
EXAMPLES = os.path.join(REPO, "extensions/schema/examples")
HOME = "/home/ubuntu"
DEBS = "/srv/pkt-repo"
STATE = HOME + "/.local/state/pocketop"
CONFIG = HOME + "/.config/pocketop"
# 견주지 않는 곳: 가짜 파일 시스템, apt·dpkg 의 장부와 캐시, 시험 자료, 엔진의 장부
SKIP = ("/proc", "/sys", "/dev", "/run", "/tmp", "/var/cache", "/var/log", "/var/lib/apt", "/var/lib/dpkg", "/etc/ld.so.cache",
        REPO, DEBS, STATE + "/engine", HOME + "/.cache")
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


def deb(name, depends="", postinst=None, version="9999:1.0"):   # 진짜 패키지의 Breaks(< 판)에 걸리지 않게 높은 판
    d = tempfile.mkdtemp()
    os.makedirs(d + "/DEBIAN")
    os.makedirs(d + "/usr/share/" + name)
    with open(d + "/usr/share/%s/marker" % name, "w") as f:
        f.write(name + "\n")
    with open(d + "/DEBIAN/control", "w") as f:
        f.write("Package: %s\nVersion: %s\nArchitecture: all\nMaintainer: Test <test@example.com>\nDescription: test package\n" % (name, version))
        if depends:
            f.write("Depends: %s\n" % depends)
    if postinst:
        with open(d + "/DEBIAN/postinst", "w") as f:
            f.write("#!/bin/sh\n" + postinst + "\n")
        os.chmod(d + "/DEBIAN/postinst", 0o755)
    out = "%s/%s.deb" % (DEBS, name)
    sh(["dpkg-deb", "--root-owner-group", "--build", d, out])
    shutil.rmtree(d)


def make_repo():
    os.makedirs(DEBS, exist_ok=True)
    names = {"pkt-solo", "pkt-user"}
    for f in glob.glob(EXAMPLES + "/*/extension.json"):
        p = load(f).get("permissions", {})
        names.update(p.get("apt", []) + p.get("scriptPackages", []))
    for n in sorted(names):
        deb(n)
    deb("pkt-lib")
    deb("pkt-app", depends="pkt-lib")
    deb("pkt-other", depends="pkt-lib")
    deb("pkt-bad", postinst="exit 1")
    deb("pkt-slow", postinst="touch /tmp/pkt-slow-started; sleep 5")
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


def engine(*args, env=None, check=None):
    r = subprocess.run([sys.executable, ENGINE, *args], stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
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


class EngineTest(unittest.TestCase):
    maxDiff = None

    @classmethod
    def setUpClass(cls):
        make_repo()
        os.makedirs(HOME + "/.config", exist_ok=True)
        sh("apt-get install -y pkt-user")
        for path, text in ((HOME + "/.bashrc", "# bashrc\nalias ll='ls -l'\n"), (HOME + "/.config/plasmarc", "[Theme]\nname=default\n")):
            with open(path, "w") as f:
                f.write(text)
        engine("list", check=0)
        cls.base = snapshot()

    def same(self, why=""):
        pkgs, files = snapshot()
        self.assertEqual(self.base[0], pkgs, "패키지가 시험 전과 다름 " + why)
        diff = {p: (self.base[1].get(p), files.get(p)) for p in set(files) | set(self.base[1]) if self.base[1].get(p) != files.get(p)}
        self.assertEqual({}, diff, "파일이 시험 전과 다름 (전, 후) " + why)
        self.assertEqual([], engine("list", check=0)[1]["result"]["extensions"])

    def installed(self, name):
        return sh(["dpkg-query", "-W", "-f", "${db:Status-Abbrev}", name], check=False).startswith("ii")

    # ----- 완료 조건: 예제 확장을 깔고 지우면 깔기 전과 같다 -----
    def test_examples(self):
        for path in sorted(glob.glob(EXAMPLES + "/*/extension.json")):
            m = load(path)
            with self.subTest(example=m["id"]):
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
        p = subprocess.Popen([sys.executable, ENGINE, "install", b], env=dict(os.environ, HOME=HOME), stdout=subprocess.DEVNULL, start_new_session=True)
        for _ in range(600):
            if os.path.exists("/tmp/pkt-kill-started"):
                break
            time.sleep(0.1)
        self.assertTrue(os.path.exists("/tmp/pkt-kill-started"))
        os.kill(p.pid, signal.SIGKILL)
        p.wait()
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
            with self.subTest(during=name):
                p = subprocess.Popen([sys.executable, ENGINE, "install", b], env=dict(os.environ, HOME=HOME), stdout=subprocess.PIPE, text=True)
                for _ in range(600):
                    if os.path.exists(marker):
                        break
                    time.sleep(0.1)
                self.assertTrue(os.path.exists(marker))
                p.send_signal(signal.SIGTERM)
                p.send_signal(signal.SIGTERM)   # 거듭 눌러도 되돌리기는 끊기지 않는다
                out = json.loads(p.communicate(timeout=120)[0].strip().split("\n")[-1])
                os.unlink(marker)
                self.assertEqual((1, "cancelled"), (p.returncode, out["error"]["code"]))
                self.same(name)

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
        res = engine("uninstall", "t-sneaky", "--purge", check=0)[1]["result"]
        self.assertEqual([{"path": "/home/ubuntu/pkt-home-file", "mode": "undeclared", "why": "home"}], res["kept"])   # 홈의 것은 지우지 않는다
        self.assertEqual(["/home/ubuntu/.bashrc"], res["touched"])   # 사본이 없어 되돌리지 못한다: 다시 알린다
        self.assertFalse(os.path.exists("/usr/local/share/pkt-dir") or self.installed("pkt-solo"))
        os.unlink(HOME + "/pkt-home-file")
        with open(HOME + "/.bashrc", "w") as f:
            f.write("# bashrc\nalias ll='ls -l'\n")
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
                 ("path-overlap", dict(files=[{"path": "/usr/share/pkt-owner/inner"}])),
                 ("path-overlap", dict(files=[{"path": "~/.bashrc", "mode": "restore"}])),
                 ("command-exists", dict(cmds=["ls"])),
                 ("command-exists", dict(cmds=["pkt-owner"])),
                 ("already-installed", dict(ext_id="t-owner"))]
        os.symlink(STATE, "/usr/share/pkt-link")   # 링크를 지나 엔진의 자리에 닿는 경로
        try:
            for code, kw in cases:
                with self.subTest(code=code, kw=kw):
                    b = bundle(kw.pop("ext_id", "t-reject"), scripts={"install": "true"}, **kw)
                    self.assertEqual(code, engine("install", b, check=2)[1]["error"]["code"])
        finally:
            os.unlink("/usr/share/pkt-link")
        self.assertEqual(mid, snapshot())
        engine("install", bundle("t-block", files=[{"path": "~/.bashrc", "mode": "block"}]), check=0)   # block 끼리는 된다
        engine("uninstall", "t-block", "--purge", check=0)
        engine("uninstall", "t-owner", "--purge", check=0)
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


if __name__ == "__main__":
    if os.geteuid() != 0 or not os.path.exists(ENGINE):
        sys.exit("ext_engine_test.py: 컨테이너 안에서 root 로 돈다. tools/rootfs/ext-engine-test.sh 로 부른다")
    unittest.main(verbosity=2)
