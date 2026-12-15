"""확장 엔진의 업데이트, 여럿을 한 번에 깔고 지우기의 시험 (#36, 규격 5.2·5.3, ADR-0046). ext_engine_test.py 와 같은 컨테이너에서 이어 돈다.

견주는 것은 셋이다: 업데이트가 실패하면 하기 전과 (파일, 패키지, 엔진의 장부까지) 같은가, 되면 새 판을 처음부터 깐 것과 같은가, 지우면 처음과 같은가.
"""
import json
import os
import shutil
import signal
import subprocess
import sys

from ext_engine_test import CONFIG, ENGINE, HOME, REPO, STATE, EngineBase, block, bundle, codes, engine, load, read, remove, sh, snapshot

LOG = "/tmp/pkt-log"
BASHRC, PLASMA, MARKER = HOME + "/.bashrc", HOME + "/.config/plasmarc", "/usr/share/pkt-user/marker"
BASHRC_TEXT, PLASMA_TEXT = "# bashrc\nalias ll='ls -l'\n", "[Theme]\nname=default\n"
SAY = 'echo "%s $POCKETOP_EXT_VERSION $POCKETOP_ACTION ${POCKETOP_PREV_VERSION:--} ${POCKETOP_ROLLBACK:-0}" >> ' + LOG + "\n"
# 줄 묶음을 바꿔 넣는 셸 함수: put_block <파일> <id> <줄>. 규격 3.10 대로 여러 번 돌아도 묶음은 하나다
PUT_BLOCK = ('put_block() { mkdir -p "$(dirname "$1")"; touch "$1"; sed -i "/^# >>> pocketop:$2 >>>$/,/^# <<< pocketop:$2 <<<$/d" "$1"\n'
             '  printf "# >>> pocketop:%s >>>\\n%s\\n# <<< pocketop:%s <<<\\n" "$2" "$3" "$2" >> "$1"; }\n')


def put(path, text, mode="w"):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, mode) as f:
        f.write(text)


def said():
    """스크립트들이 적은 줄을 꺼내고 비운다: "<스크립트> <판> <action> <옛 판> <되돌린 뒤인가>" """
    out = read(LOG).splitlines() if os.path.exists(LOG) else []
    if out:
        os.unlink(LOG)
    return out


def ledger():
    """엔진의 장부: 기록, 패키지의 주인, 남긴 파일, 사본 폴더의 이름"""
    eng = STATE + "/engine"
    out = {f: load("%s/records/%s" % (eng, f)) for f in sorted(os.listdir(eng + "/records"))}
    for name in ("packages.json", "leftovers.json", "commit.json", "removal.json"):
        out[name] = load(eng + "/" + name) if os.path.exists(eng + "/" + name) else None
    out["backup"] = {top[len(eng):]: sorted(names) for top, _, names in os.walk(eng + "/backup") if names}
    return out


def world(books=True):
    """견줄 모든 것을 한 표로: 패키지의 상태, 파일의 지문 (확장의 로그는 스크립트가 돌 때마다 늘어 뺀다), 엔진의 장부"""
    pkgs, files = snapshot()
    out = {"package " + line: True for line in pkgs}
    out.update({p: h for p, h in files.items() if not (p.startswith(STATE + "/ext/") and p.endswith(".log"))})
    if books:
        out.update({"ledger " + k: v for k, v in ledger().items()})
    return out


def listed():
    return {e["id"]: e["version"] for e in engine("list", check=0)[1]["result"]["extensions"]}


def digest(b):
    return sh([sys.executable, os.path.join(REPO, "tools/ci/ext-manifest-check.py"), "--digest", b]).strip()


def die_in_script(b, which="install"):
    """그 스크립트가 다 돈 뒤 엔진을 죽인다 (스크립트의 부모가 엔진이다)"""
    put("%s/%s.sh" % (b, which), "kill -KILL $PPID\n", "a")
    return b


def killed(*args):
    """엔진이 스크립트에게 죽을 명령을 돌린다"""
    rc = engine(*args)[0]
    assert rc == -signal.SIGKILL, rc


class UpdateTest(EngineBase):
    def setUp(self):
        said()

    def unchanged(self, before, why=""):
        after = world()
        self.assertEqual({}, {k: (before.get(k), after.get(k)) for k in set(before) | set(after) if before.get(k) != after.get(k)}, "(전, 후) " + why)

    # ----- 두 판: 옛 판에만, 새 판에만, 둘 다에 있는 것을 방식마다 하나씩 -----
    @staticmethod
    def old(**kw):
        files = [{"path": "/etc/pkt-u.conf"}, {"path": "/usr/share/pkt-u/"}, {"path": "~/.bashrc", "mode": "block"},
                 {"path": "~/.config/plasmarc", "mode": "restore"}, {"path": MARKER, "mode": "restore"},   # 둘째는 패키지의 파일이다
                 {"path": "/etc/pkt-u-old.conf"}, {"path": "/usr/share/pkt-u-old/"}, {"path": "~/.config/pkt-u-asked", "mode": "restore", "ifChanged": "restore"},
                 {"path": "~/.config/pkt-u-old/rc", "mode": "block"}, {"path": "~/.config/pkt-u-kept", "mode": "restore"}]
        body = (SAY % "install" + PUT_BLOCK + "echo 1 > /etc/pkt-u.conf; mkdir -p /usr/share/pkt-u/sub; echo 1 > /usr/share/pkt-u/a; echo 1 > /usr/share/pkt-u/sub/only-old\n"
                "put_block ~/.bashrc t-u one; echo 1 > ~/.config/plasmarc; echo 1 > %s\n"
                "echo 1 > /etc/pkt-u-old.conf; mkdir -p /usr/share/pkt-u-old/deep; echo 1 > /usr/share/pkt-u-old/deep/f\n"
                "echo 1 > ~/.config/pkt-u-asked; put_block ~/.config/pkt-u-old/rc t-u one; echo 1 > ~/.config/pkt-u-kept" % MARKER)
        b = bundle("t-u", version="1.0.0", files=files, permissions={"apt": ["pkt-app"]}, cmds=["pkt-u", "pkt-u-old"],
                   services=[{"id": "loop", "cmd": ["pkt-u", "x"], "when": "base"}],
                   scripts={"install": body, "uninstall": SAY % "uninstall", "reload": SAY % "reload"}, **kw)
        return b

    @staticmethod
    def new(tail="", apt=("pkt-other",), **kw):
        files = [{"path": "/etc/pkt-u.conf"}, {"path": "/usr/share/pkt-u/"}, {"path": "~/.bashrc", "mode": "block"},
                 {"path": "~/.config/plasmarc", "mode": "restore"}, {"path": MARKER, "mode": "restore"},
                 {"path": "/usr/share/pkt-u-new/"}, {"path": "~/.config/pkt-u-new/rc", "mode": "restore"}]
        body = (SAY % "install" + PUT_BLOCK + "echo 2 > /etc/pkt-u.conf; mkdir -p /usr/share/pkt-u; echo 2 > /usr/share/pkt-u/a; rm -rf /usr/share/pkt-u/sub; echo 2 > /usr/share/pkt-u/b\n"
                "put_block ~/.bashrc t-u two; echo 2 > ~/.config/plasmarc; echo 2 > %s\n"
                "mkdir -p /usr/share/pkt-u-new/deep ~/.config/pkt-u-new; echo 2 > /usr/share/pkt-u-new/deep/f; echo 2 > ~/.config/pkt-u-new/rc\n"
                "apt-get install -y pkt-solo >/dev/null\n" % MARKER)
        return bundle("t-u", version="1.1.0", files=files, permissions={"apt": list(apt), "scriptPackages": ["pkt-solo"]}, cmds=["pkt-u", "pkt-u-new"],
                      scripts={"install": body + tail, "uninstall": SAY % "uninstall", "reload": SAY % "reload"}, **kw)

    def originals(self):
        """옛 판이 고칠, 전부터 있던 파일 둘"""
        for name in ("asked", "kept"):
            put(HOME + "/.config/pkt-u-" + name, "original\n")

    def clean(self, why=""):
        for name in ("asked", "kept"):
            self.assertEqual("original\n", read(HOME + "/.config/pkt-u-" + name), why)
            os.unlink(HOME + "/.config/pkt-u-" + name)
        self.same(why)

    def fresh(self):
        """새 판을 처음부터 깐 모습: world 에서 장부는 패키지의 주인만 (기록은 업데이트의 것과 차례가 다르다)"""
        self.originals()
        engine("install", self.new(), check=0)
        out = dict(world(books=False), **{"ledger packages.json": load(STATE + "/engine/packages.json")})
        engine("uninstall", "t-u", "--purge", check=0)
        self.clean("새 판을 깔고 지움")
        said()
        return out

    def check_updated(self, fresh, why=""):
        books = ledger()
        after = dict(world(books=False), **{"ledger packages.json": books["packages.json"]})
        self.assertEqual({}, {k: (fresh.get(k), after.get(k)) for k in set(fresh) | set(after) if fresh.get(k) != after.get(k)}, "(새로 깐 것, 올린 것) " + why)
        # 남긴 파일의 장부에는 같은 컨테이너에서 먼저 돈 시험의 확장이 남아 있을 수 있다
        self.assertEqual((None, None), (books["commit.json"], (books["leftovers.json"] or {}).get("t-u")), why)
        self.assertEqual(["/backup/t-u+1.1.0"], list(books["backup"]), why)
        rec = books["t-u.json"]
        self.assertEqual(("installed", "1.1.0"), (rec["state"], rec["version"]), why)
        self.assertEqual([], sorted({"old", "gone", "done", "hold", "left", "before", "scan", "notes"} & set(rec)), why)

    # ----- 된 업데이트는 새 판을 처음부터 깐 것과 같다. 치우다 끊겨도 -----
    def test_update(self):
        fresh = self.fresh()
        with self.subTest("끊기지 않음"):
            self.originals()
            engine("install", self.old(), check=0)
            self.assertEqual(["install 1.0.0 install - 0", "reload 1.0.0 install - 0"], said())
            b = self.new()
            self.assertEqual([{"id": "t-u", "version": "1.1.0", "prev": "1.0.0"}], engine("check", b, check=0)[1]["result"]["extensions"])
            res = engine("install", b, "--digest", digest(b), "--origin", "official", check=0)[1]["result"]
            self.assertEqual(("1.1.0", "1.0.0", [], [], [], []), tuple(res[k] for k in ("version", "prev", "kept", "restored", "notes", "undeclaredFiles")))
            self.assertEqual(["install 1.1.0 update 1.0.0 0", "reload 1.1.0 update 1.0.0 0"], said())   # 옛 판의 uninstall 은 돌지 않는다
            self.check_updated(fresh)
            self.assertEqual("t-u /opt/pocketop/ext/t-u/1.1.0", sh(["/opt/pocketop/bin/pkt-u"]).strip())
            engine("uninstall", "t-u", "--purge", check=0)
            self.clean()
        for point in ("committed", "flipped", "switch-hand-over", "switch-files", "switch-packages", "switch-commands", "switch-edits", "switch-reload"):
            with self.subTest(killed_at=point):
                self.originals()
                engine("install", self.old(), check=0)
                engine("install", self.new(), env={"POCKETOP_ENGINE_DIE_AT": point}, check=137)
                done = engine("recover", check=0)[1]["result"]["recovered"]
                self.assertEqual([("t-u", "1.1.0", "updated", "1.0.0")], [(r["id"], r["version"], r["now"], r["prev"]) for r in done])
                self.check_updated(fresh, point)
                self.assertEqual([], engine("recover", check=0)[1]["result"]["recovered"])
                engine("uninstall", "t-u", "--purge", check=0)
                self.clean(point)

    # ----- 완료 조건: 중간에 실패하거나 끊기면 옛 판 그대로이고, 그 서비스를 다시 띄울 수 있다 -----
    def test_a_failed_update_leaves_the_old_version(self):
        self.originals()
        engine("install", self.old(), check=0)
        # 사람이 그 사이에 손본 것도 그대로여야 한다
        for p in ("/etc/pkt-u.conf", "/usr/share/pkt-u/mine", BASHRC, PLASMA, "/etc/pkt-u-old.conf"):
            put(p, "user\n", "a")
        before = world()
        said()

        def unchanged(why, log):
            self.unchanged(before, why)
            self.assertEqual(log, said(), why)

        asked, back = "install 1.1.0 update 1.0.0 0", "reload 1.0.0 update 1.0.0 1"
        sneaky = ("echo s > /usr/local/share/pkt-u-sneaky; rm -rf /usr/share/pkt-u-old /etc/pkt-u-old.conf ~/.config/pkt-u-old; echo 2 > ~/.config/pkt-u-asked\n")
        for why, b, code, log in (("스크립트", self.new(sneaky + "exit 3"), "script-failed", [asked, back]),
                                  ("apt", self.new(apt=("pkt-other", "pkt-bad")), "apt-failed", [back]),
                                  ("패키지를 지움", self.new("apt-get purge -y pkt-app >/dev/null"), "package-removed", [asked, back])):
            with self.subTest(failed=why):
                out = engine("install", b, check=1)[1]
                self.assertEqual((code, "t-u"), (out["error"]["code"], out["error"]["ext"]))
                unchanged(why, log)
        with self.subTest(failed="허용한 묶음이 아님"):   # 확인하기 전의 실패: 새 판의 것은 하나도, 옛 판의 reload 도 돌지 않는다
            b = self.new()
            want = digest(b)
            put(b + "/reload.sh", "true\n", "a")
            self.assertEqual("bundle-changed", engine("install", b, "--digest", want, check=1)[1]["error"]["code"])
            unchanged("해시", [])
        for point, log in (("recorded", []), ("copied", []), ("checked", [back]), ("apt", [back]), ("script", [asked, back]), ("commands", [asked, back])):
            with self.subTest(killed_at=point):
                engine("install", self.new(), env={"POCKETOP_ENGINE_DIE_AT": point}, check=137)
                done = engine("recover", check=0)[1]["result"]["recovered"]
                self.assertEqual([("t-u", "1.0.0", "updating", "kept")], [(r["id"], r["version"], r["was"], r["now"]) for r in done])
                unchanged(point, log)
        with self.subTest("그만두기"):
            p = subprocess.Popen([sys.executable, ENGINE, "install", self.new("touch /tmp/pkt-u-started; sleep 120")], env=dict(os.environ, HOME=HOME),
                                 stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, text=True, start_new_session=True)
            self.appears("/tmp/pkt-u-started")
            p.send_signal(signal.SIGTERM)
            self.cancelled(p)
            os.unlink("/tmp/pkt-u-started")
            unchanged("그만두기", [asked, back])
        with self.subTest("옛 판의 서비스가 다시 뜬다"):
            self.assertEqual({"t-u": "1.0.0"}, listed())
            subprocess.run([sys.executable, ENGINE, "run", "t-u", "service", "loop"], env=dict(os.environ, HOME=HOME), timeout=20, check=True)
            self.assertEqual("t-u /opt/pocketop/ext/t-u/1.0.0", read(STATE + "/ext/t-u/log/service-loop.log").splitlines()[-1])
        engine("uninstall", "t-u", "--purge", check=0)
        for p in ("/etc/pkt-u.conf", "/usr/share/pkt-u/mine", "/etc/pkt-u-old.conf"):
            os.unlink(p)
        os.rmdir("/usr/share/pkt-u")
        put(BASHRC, BASHRC_TEXT)
        put(PLASMA, PLASMA_TEXT)
        self.clean()

    # ----- 사람이 고친 것: 새 판이 이어 쓰는 파일과, 옛 판에만 있던 파일 -----
    def test_update_and_what_the_user_changed(self):
        self.originals()
        engine("install", self.old(), check=0)
        put("/usr/share/pkt-u/mine", "user\n")
        for p in ("/etc/pkt-u.conf", BASHRC, PLASMA, "/etc/pkt-u-old.conf", HOME + "/.config/pkt-u-asked", HOME + "/.config/pkt-u-kept"):
            put(p, "user\n", "a")
        res = engine("install", self.new(), check=0)[1]["result"]
        # 새 판이 덮어쓴 것: 고친 판을 치워 두고 알린다
        aside = {(n["code"], n["path"]): read(n["replaced"]) for n in res["notes"]}
        self.assertEqual({("leftover-replaced", "/etc/pkt-u.conf"): "1\nuser\n", ("edited-copy-aside", "~/.config/plasmarc"): "1\nuser\n"}, aside)
        self.assertEqual(("2\n", "2\n"), (read("/etc/pkt-u.conf"), read(PLASMA)))
        # 옛 판에만 있던 것: 제거의 규칙대로. 물어야 하는 파일은 묻지 않고 되돌리고 바뀐 판을 치워 둔다 (규격 5.2)
        self.assertEqual({"/etc/pkt-u-old.conf": "changed", "~/.config/pkt-u-kept": "changed"}, {k["path"]: k["why"] for k in res["kept"]})
        self.assertEqual(["1\nuser\n"], [read(r["replaced"]) for r in res["restored"]])
        self.assertEqual("original\n", read(HOME + "/.config/pkt-u-asked"))
        self.assertEqual("1\nuser\n", read("/etc/pkt-u-old.conf"))
        self.assertEqual("user\n", read("/usr/share/pkt-u/mine"))
        # 남긴 파일을 더 새 판이 다시 선언해도 된다: 여전히 이 확장의 것이다. 실패하면 사람이 고친 판이 돌아온다
        for tail, rc in (("exit 1", 1), ("", 0)):
            with self.subTest(taken_back=rc):
                b = bundle("t-u", version="1.2.0", files=[{"path": "/etc/pkt-u-old.conf"}, {"path": "/usr/share/pkt-u/"}, {"path": "~/.bashrc", "mode": "block"}],
                           scripts={"install": "echo 3 > /etc/pkt-u-old.conf\n" + tail})
                out = engine("install", b, check=rc)[1]
                self.assertEqual("3\n" if rc == 0 else "1\nuser\n", read("/etc/pkt-u-old.conf"))
        self.assertEqual([("/etc/pkt-u-old.conf", "1\nuser\n")], [(n["path"], read(n["replaced"])) for n in out["result"]["notes"]])
        self.assertEqual(PLASMA_TEXT, read(PLASMA))   # 이제 선언하지 않는다: 두 판을 거슬러 처음 것으로
        res = engine("uninstall", "t-u", "--purge", check=0)[1]["result"]
        self.assertEqual([("/usr/share/pkt-u/mine", "changed")], [(k["path"], k["why"]) for k in res["kept"]])   # 사람이 둔 파일은 판이 몇 번 바뀌어도 사람의 것이다
        self.assertEqual(BASHRC_TEXT + "user\n", read(BASHRC))   # 줄 묶음만 빠진다
        shutil.rmtree("/usr/share/pkt-u")
        put(BASHRC, BASHRC_TEXT)
        put(HOME + "/.config/pkt-u-kept", "original\n")
        self.clean()

    # ----- 선언 밖에 쓴 것, 선언이 넓어지고 좁아지는 것 -----
    def test_update_when_declarations_move(self):
        spot = "/usr/share/pkt-m"
        one = bundle("t-m", files=[{"path": spot + "/"}], permissions={"apt": ["pkt-app"]},
                     scripts={"install": "mkdir -p %s; echo 1 > %s/conf; echo 1 > %s/other; echo s > /usr/local/share/pkt-m-stray; echo s > /usr/local/share/pkt-m-again\n"
                                         "apt-get install -y pkt-solo >/dev/null" % ((spot,) * 3)})
        two = bundle("t-m", version="2.0.0", files=[{"path": spot + "/conf"}], scripts={"install": "echo 2 > %s/conf; echo 22 > /usr/local/share/pkt-m-again" % spot})
        three = bundle("t-m", version="3.0.0", files=[{"path": spot + "/"}, {"path": "/usr/local/share/pkt-m-stray"}],
                       scripts={"install": "echo 3 > %s/conf; echo 3 > /usr/local/share/pkt-m-stray" % spot})
        engine("install", one, check=0)
        res = engine("install", two, check=0)[1]["result"]   # 폴더 → 그 안의 파일 하나
        self.assertEqual(([], []), (res["kept"], codes(dict(result=res))))
        self.assertEqual(["conf"], os.listdir(spot))
        self.assertFalse(self.installed("pkt-app") or self.installed("pkt-lib"))
        # 옛 판이 선언 밖에 쓴 파일과 밝히지 않고 깐 패키지는 새 판도 쓰는지 알 수 없다: 이어받아 지울 때 치운다
        self.assertEqual((["/usr/local/share/pkt-m-again", "/usr/local/share/pkt-m-stray"], ["pkt-solo"], []),
                         (res["undeclaredFiles"], res["undeclaredPackages"], res["touched"]))
        self.assertTrue(self.installed("pkt-solo"))
        res = engine("install", three, check=0)[1]["result"]   # 파일 하나 → 폴더, 선언 밖이던 것을 선언
        self.assertEqual((["/usr/local/share/pkt-m-again"], []), (res["undeclaredFiles"], res["kept"]))
        self.assertEqual([], engine("uninstall", "t-m", "--purge", check=0)[1]["result"]["kept"])
        self.same()

    # ----- 같은 파일에 쌓인 확장들: 무엇을 어느 차례로 올리고 지워도 마지막에는 처음으로 -----
    def test_update_to_and_from_keep(self):
        """방식이 keep 으로 바뀌면 그때부터 사용자의 것이다: 옛 방식의 사본도 지울 권리도 새 판에 넘어오지 않는다 (ADR-0057). 실패하면 옛 판 그대로다"""
        path = HOME + "/.config/pkt-keep"
        ledger_file = STATE + "/engine/leftovers.json"

        def ext(version, mode, text, tail=""):
            files = [dict(path="~/.config/pkt-keep", mode=mode)] if mode else []
            return bundle("t-k", version=version, files=files, scripts={"install": "echo %s > ~/.config/pkt-keep\n%s" % (text, tail)})

        def over(text):
            """지운 뒤에도 남아 있고, 엔진은 손을 뗐다"""
            res = engine("uninstall", "t-k", "--purge", check=0)[1]["result"]
            self.assertEqual(([], [], [], []), (res["kept"], res["restored"], res["touched"], res["notes"]))
            self.assertEqual(text, read(path))
            self.assertNotIn("t-k", load(ledger_file) if os.path.exists(ledger_file) else {})
            os.unlink(path)
            self.same()
        for mode in ("own", "restore", "block", None):
            with self.subTest(before=mode):
                if mode == "restore":
                    put(path, "mine\n")
                engine("install", ext("1.0.0", mode, "old"), check=0)
                before = world()
                self.assertEqual("script-failed", engine("install", ext("1.1.0", "keep", "new", "exit 1"), check=1)[1]["error"]["code"])
                if mode:
                    self.unchanged(before)
                engine("install", ext("1.1.0", "keep", "new"), check=0)
                self.assertEqual([], self.copies("mine\n", "old\n", "new\n"))
                over("new\n")
        with self.subTest("지난 제거가 남긴 own 파일"):
            engine("install", ext("1.0.0", "own", "old"), check=0)
            put(path, "edited\n")
            self.assertEqual(["changed"], [k["why"] for k in engine("uninstall", "t-k", check=0)[1]["result"]["kept"]])
            engine("install", ext("1.1.0", "keep", "new"), check=0)
            self.assertEqual([], self.copies("edited\n", "new\n"))
            over("new\n")
        with self.subTest("선언이 빠진 판"):
            engine("install", ext("1.0.0", "keep", "old"), check=0)
            engine("install", bundle("t-k", version="1.1.0"), check=0)
            over("old\n")
        with self.subTest("keep 이던 파일은 own 이 될 수 없고, restore 면 그때의 것이 설치 전이다"):
            engine("install", ext("1.0.0", "keep", "old"), check=0)
            self.assertEqual("own-exists", engine("check", ext("1.1.0", "own", "new"), check=2)[1]["error"]["code"])
            engine("install", ext("1.1.0", "restore", "new"), check=0)
            over("old\n")

    def test_update_in_a_stack(self):
        blk = HOME + "/.config/pkt-s-blk/rc"
        ids = {"a": "t-sa", "b": "t-sb"}

        def ext(who, version, tail=""):
            i = ids[who]
            return bundle(i, version=version, files=[{"path": "~/.config/plasmarc", "mode": "restore"}, {"path": "~/.config/pkt-s-new", "mode": "restore"},
                                                     {"path": "~/.config/pkt-s-blk/rc", "mode": "block"}],
                          scripts={"install": PUT_BLOCK + "echo %s%s > ~/.config/plasmarc; echo %s%s > ~/.config/pkt-s-new; put_block ~/.config/pkt-s-blk/rc %s %s\n%s"
                                              % (who, version, who, version, i, version, tail)})
        # (깔려 있는 것, 한 번에 올리거나 까는 것)
        for there, asked in (("ab", "a"), ("ab", "b"), ("ab", "ab"), ("ab", "ba"), ("a", "ab"), ("a", "ba")):
            for first in "ab":
                with self.subTest(there=there, asked=asked, removed_first=first):
                    for who in there:
                        engine("install", ext(who, "1.0.0"), check=0)
                    before = world()
                    engine("install", *[ext(w, "1.1.0", "exit 1" if w == asked[-1] else "") for w in asked], check=1)
                    self.unchanged(before, "되돌린 뒤")
                    engine("install", *[ext(w, "1.1.0") for w in asked], check=0)
                    now = listed()
                    self.assertEqual(asked[-1] + "1.1.0\n", read(PLASMA))
                    engine("uninstall", ids[first], "--purge", check=0)
                    other = "b" if first == "a" else "a"
                    self.assertEqual([other + now[ids[other]] + "\n"] * 2 + [block(ids[other], now[ids[other]])], [read(PLASMA), read(HOME + "/.config/pkt-s-new"), read(blk)])
                    self.assertEqual([], codes(engine("uninstall", ids[other], "--purge", check=0)[1]))
                    self.same()

    def test_update_rejects(self):
        engine("install", bundle("t-r", version="1.2.0", files=[{"path": "/etc/pkt-r.conf"}], cmds=["pkt-r"], scripts={"install": "echo 1 > /etc/pkt-r.conf"}), check=0)
        before = world()
        for code, kw in (("already-installed", dict(version="1.2.0")), ("older-version", dict(version="1.1.9")),
                         ("own-exists", dict(version="1.10.0", files=[{"path": "/etc/hostname"}])), ("command-exists", dict(version="1.10.0", cmds=["pkt-r", "ls"])),
                         ("path-forbidden", dict(version="1.10.0", data=["/opt/pocketop/x"]))):
            with self.subTest(code=code, kw=kw):
                for cmd in ("check", "install"):
                    err = engine(cmd, bundle("t-r", scripts={"install": "true"}, **kw), check=2)[1]["error"]
                    self.assertEqual((code, "t-r"), (err["code"], err["ext"]))
        self.unchanged(before)
        engine("uninstall", "t-r", "--purge", check=0)
        self.same()

    # ----- 고장난 확장을 같은 판으로 다시 깐다 (규격 5.5): 업데이트와 같은 길이고, 옛 설치 폴더·사본과 이름이 겹치지 않아야 되돌릴 수 있다 -----
    def test_install_again(self):
        self.originals()
        engine("install", self.old(), check=0)
        first = world(books=False)
        said()
        low = bundle("t-u", version="0.9.0", scripts={"install": "true"})
        for cmd in ("check", "install"):
            self.assertEqual("already-installed", engine(cmd, self.old(), check=2)[1]["error"]["code"])
            self.assertEqual("older-version", engine(cmd, low, "--again", check=2)[1]["error"]["code"])
        for k, folder in ((1, "1.0.0+"), (2, "1.0.0")):   # 두 번이면 설치 폴더의 이름까지 처음과 같다
            with self.subTest(again=k):
                before = world()
                for tail, code in (("exit 3", "script-failed"), ("apt-get purge -y pkt-app >/dev/null", "package-removed")):
                    b = self.old()
                    put(b + "/install.sh", "echo s > /etc/pkt-u.conf; rm -rf /usr/share/pkt-u-old\n" + tail + "\n", "a")
                    self.assertEqual(code, engine("install", b, "--again", check=1)[1]["error"]["code"])
                    self.unchanged(before, code)
                for point in ("recorded", "copied", "script", "commands"):
                    engine("install", self.old(), "--again", env={"POCKETOP_ENGINE_DIE_AT": point}, check=137)
                    self.assertEqual([("1.0.0", "kept")], [(r["version"], r["now"]) for r in engine("recover", check=0)[1]["result"]["recovered"]])
                    self.unchanged(before, point)
                said()
                # 고장: 확장의 파일이 사라지고 설치 폴더가 상했다
                os.unlink("/etc/pkt-u.conf")
                shutil.rmtree(load(STATE + "/engine/records/t-u.json")["dir"] + "/bin")
                b = self.old()
                self.assertEqual([{"id": "t-u", "version": "1.0.0", "prev": "1.0.0"}], engine("check", b, "--again", check=0)[1]["result"]["extensions"])
                if k == 1:
                    res = engine("install", b, "--digest", digest(b), "--origin", "official", "--again", check=0)[1]["result"]
                else:   # 다 놓인 뒤에 끊기면 새로 깐 것으로 끝낸다
                    engine("install", b, "--digest", digest(b), "--origin", "official", "--again", env={"POCKETOP_ENGINE_DIE_AT": "switch-packages"}, check=137)
                    res = engine("recover", check=0)[1]["result"]["recovered"][0]
                    self.assertEqual("updated", res["now"])
                self.assertEqual(("1.0.0", "1.0.0", [], []), tuple(res[x] for x in ("version", "prev", "kept", "restored")))
                self.assertEqual(["install 1.0.0 update 1.0.0 0", "reload 1.0.0 update 1.0.0 0"], said())
                self.assertEqual("t-u /opt/pocketop/ext/t-u/" + folder, sh(["/opt/pocketop/bin/pkt-u"]).strip())
                self.assertEqual([folder], os.listdir("/opt/pocketop/ext/t-u"))
                self.assertEqual(1, len(os.listdir(STATE + "/engine/backup")))
        after = world(books=False)
        self.assertEqual({}, {k: (first.get(k), after.get(k)) for k in set(first) | set(after) if first.get(k) != after.get(k)}, "(처음 깐 것, 두 번 다시 깐 것)")
        engine("uninstall", "t-u", "--purge", check=0)
        self.clean()

    # ----- 여럿을 한 번에 -----
    @staticmethod
    def pair(version="1.0.0", tail="", **dep):
        """(의존, 그것에 기대는 것). 패키지도 pkt-lib 를 같이 쓴다"""
        return (bundle("t-dep", version=version, files=[{"path": "/etc/pkt-dep.conf"}], permissions={"apt": ["pkt-lib"]}, cmds=["pkt-dep"],
                       scripts={"install": "echo %s > /etc/pkt-dep.conf" % version}),
                bundle("t-main", version=version, depends=[dict(id="t-dep", version=">=1.0.0", **dep)], files=[{"path": "/etc/pkt-main.conf"}],
                       permissions={"apt": ["pkt-app"]}, scripts={"install": "cat /etc/pkt-dep.conf > /etc/pkt-main.conf\n" + tail}))

    def test_several_at_once(self):
        dep, main = self.pair()
        res = engine("install", dep, "--auto", main, check=0)[1]["result"]
        self.assertEqual(("t-main", ["t-dep"]), (res["id"], [r["id"] for r in res["with"]]))
        self.assertEqual({"t-dep": True, "t-main": False}, {e["id"]: e["auto"] for e in engine("list", check=0)[1]["result"]["extensions"]})
        before = world()
        dep2, main2 = self.pair("1.1.0", "exit 1")
        out = engine("install", dep2, main2, check=1)[1]   # 둘째가 안 되면 첫째도 옛 판이다
        self.assertEqual(("script-failed", "t-main"), (out["error"]["code"], out["error"]["ext"]))
        self.unchanged(before)
        engine("install", *self.pair("1.1.0"), check=0)
        self.assertEqual("1.1.0\n", read("/etc/pkt-main.conf"))
        self.assertTrue(load(STATE + "/engine/records/t-dep.json")["auto"])   # 의존으로 왔다는 것은 올려도 그대로다
        # 둘째의 자리가 첫째와 겹치면 깔기 전에 안다
        thief = bundle("t-thief", files=[{"path": "/etc/pkt-x"}], scripts={"install": "true"})
        err = engine("check", bundle("t-x", files=[{"path": "/etc/pkt-x"}], scripts={"install": "true"}), thief, check=2)[1]["error"]
        self.assertEqual(("path-overlap", "t-thief", "t-x"), (err["code"], err["ext"], err["other"]))
        engine("uninstall", "t-main", "--purge", check=0)
        self.same()

        with self.subTest("둘째가 실패하거나 끊기면 첫째도 없다"):
            engine("install", dep, "--auto", self.pair(tail="exit 1")[1], check=1)
            self.same()
            killed("install", dep, "--auto", die_in_script(self.pair()[1]))
            done = engine("recover", check=0)[1]["result"]["recovered"]
            self.assertEqual([("t-main", "rolled-back"), ("t-dep", "rolled-back")], [(r["id"], r["now"]) for r in done])
            self.same()
        for point in ("committed", "flipped"):
            with self.subTest(killed_at=point):   # 다 놓였다: 앞으로 끝낸다
                engine("install", dep, "--auto", main, env={"POCKETOP_ENGINE_DIE_AT": point}, check=137)
                done = engine("recover", check=0)[1]["result"]["recovered"]
                self.assertEqual([("t-dep", "installed"), ("t-main", "installed")], [(r["id"], r["now"]) for r in done])
                engine("uninstall", "t-main", "--purge", check=0)
                self.same(point)
        with self.subTest("둘을 올리다 하나를 치운 뒤에 끊김"):
            engine("install", dep, "--auto", main, check=0)
            dep2, main2 = self.pair("1.1.0")
            m = load(main2 + "/extension.json")
            put(main2 + "/reload.sh", "#!/bin/bash\n[ -e /tmp/pkt-once ] || { touch /tmp/pkt-once; kill -KILL $PPID; }\n")
            os.chmod(main2 + "/reload.sh", 0o755)
            put(main2 + "/extension.json", json.dumps(dict(m, reload="reload.sh")))
            killed("install", dep2, main2)
            done = engine("recover", check=0)[1]["result"]["recovered"]
            self.assertEqual([("t-dep", "updated", "1.0.0"), ("t-main", "updated", "1.0.0")], [(r["id"], r["now"], r["prev"]) for r in done])
            self.assertEqual({"t-dep": "1.1.0", "t-main": "1.1.0"}, listed())
            engine("uninstall", "t-main", "--purge", check=0)
            os.unlink("/tmp/pkt-once")
            self.same()

    def test_removing_what_others_need(self):
        dep, main = self.pair()
        top = bundle("t-top", depends=[{"id": "t-main", "version": "*"}])
        with self.subTest("기대는 것이 있으면 물어야 안다"):
            engine("install", dep, "--auto", main, top, check=0)
            err = engine("uninstall", "t-dep", check=2)[1]["error"]
            self.assertEqual(("needed-by", ["t-main", "t-top"]), (err["code"], err["ids"]))
            plan = engine("plan-uninstall", "t-dep", check=0)[1]["result"]
            self.assertEqual((["t-main", "t-top"], []), (plan["dependents"], plan["orphans"]))
            res = engine("uninstall", "t-dep", "--with-dependents", "--purge", check=0)[1]["result"]
            self.assertEqual(("t-dep", ["t-top", "t-main"]), (res["id"], [r["id"] for r in res["with"]]))   # 기대는 것이 먼저
            self.same()
        with self.subTest("의존으로 온 것은 마지막으로 기대던 것과 함께 간다"):
            engine("install", dep, "--auto", main, check=0)
            engine("install", top, check=0)
            self.assertEqual(["t-dep"], engine("plan-uninstall", "t-main", check=0)[1]["result"]["orphans"])
            engine("uninstall", "t-top", "--purge", check=0)
            self.assertEqual({"t-dep", "t-main"}, set(listed()))
            engine("uninstall", "t-main", "--purge", check=0)
            self.same()
        with self.subTest("사람이 직접 깐 것은 남는다"):
            engine("install", dep, check=0)
            engine("install", main, check=0)
            engine("uninstall", "t-main", "--purge", check=0)
            self.assertEqual({"t-dep": "1.0.0"}, listed())
            engine("uninstall", "t-dep", "--purge", check=0)
            self.same()
        with self.subTest("권할 뿐인 의존은 하나씩 지울 수 있다"):
            soft = self.pair(optional=True)[1]
            other = bundle("t-soft", scripts={"install": "true"})
            put(soft + "/extension.json", json.dumps(dict(load(soft + "/extension.json"), depends=[{"id": i, "version": "*", "optional": True} for i in ("t-dep", "t-soft")])))
            put(soft + "/install.sh", "#!/bin/bash\necho x > /etc/pkt-main.conf\n")
            engine("install", dep, "--auto", other, "--auto", soft, check=0)
            engine("uninstall", "t-dep", "--purge", check=0)
            self.assertEqual({"t-soft", "t-main"}, set(listed()))
            engine("uninstall", "t-main", "--purge", check=0)   # 남은 하나는 스타터와 함께
            self.same()
        for which in ("t-main", "t-dep"):   # 여럿을 지우다 끊기면 남은 것까지 같은 답으로 끝낸다
            with self.subTest(killed_while_removing=which):
                a, b = self.pair()
                m = {"t-dep": a, "t-main": b}[which]
                put(m + "/uninstall.sh", "#!/bin/bash\nkill -KILL $PPID\n")
                os.chmod(m + "/uninstall.sh", 0o755)
                put(m + "/extension.json", json.dumps(dict(load(m + "/extension.json"), uninstall="uninstall.sh")))
                engine("install", a, "--auto", b, check=0)
                put(CONFIG + "/ext/t-dep/settings.json", "{}")
                killed("uninstall", "t-main", "--purge")
                put("/opt/pocketop/ext/%s/1.0.0/uninstall.sh" % which, "#!/bin/bash\ntrue\n")
                res = engine("uninstall", "t-main", check=0)[1]   # 다시 청하면 마저 지운 결과가 답이다
                self.assertEqual(("t-main", "removed"), (res["result"]["id"], res["result"]["now"]))
                self.assertEqual(["t-dep"], [r["id"] for r in res["recovered"]])
                self.same(which)
        with self.subTest("모르는 일의 한가운데인 것이 끼어 있으면 건드리지 않는다"):
            engine("install", dep, main, check=0)
            path = STATE + "/engine/records/t-main.json"
            rec = load(path)
            put(path, json.dumps(dict(rec, state="hatching")))
            before = world()
            self.assertEqual("unknown-state", engine("uninstall", "t-dep", "--with-dependents", check=2)[1]["error"]["code"])
            self.unchanged(before)
            put(path, json.dumps(rec))
            engine("uninstall", "t-dep", "--with-dependents", "--purge", check=0)
            self.same()


class AdoptTest(EngineBase):
    """이어받기 (#216, 규격 3.1 "id", install --adopt): 공식 목록이 여럿을 하나로 합친 새 확장이 깔린 옛것들을 이어받는다.
    옛것의 스크립트는 돌지 않고, 새 확장도 선언한 파일은 새 확장의 것이 되고, 설정·상태 폴더는 합쳐진다. 지우면 옛것을 깔기 전으로 돌아간다"""
    KEY, DIR, ONLY = HOME + "/.local/share/pkt-ad-key", HOME + "/.local/share/pkt-ad", HOME + "/.config/pkt-ad-a"
    ADOPT = ("--adopt", "t-ad-pack", "--adopt", "t-ad-a", "--adopt", "t-ad-b")

    def setUp(self):
        said()

    @staticmethod
    def scripts(install):
        return {"install": SAY % "install" + install, "uninstall": SAY % "uninstall", "reload": SAY % "reload"}

    def olds(self):
        """옛것 넷: 꾸러미 하나가 셋에 기댄다. 하나는 이어받는 것이 아니다"""
        a = bundle("t-ad-a", files=[{"path": "~/.local/share/pkt-ad/"}, {"path": "~/.config/plasmarc", "mode": "restore", "ifChanged": "restore"},
                                    {"path": "~/.config/pkt-ad-a"}], cmds=["pkt-ad-a"],
                   scripts=self.scripts("mkdir -p ~/.local/share/pkt-ad/sub; echo a > ~/.local/share/pkt-ad/sub/f; echo a > ~/.config/plasmarc; echo a > ~/.config/pkt-ad-a"))
        # 런처처럼: 지울 때 제 파일을 스스로 지운다. 이어받으면 이것이 돌면 안 된다
        b = bundle("t-ad-b", files=[{"path": "~/.local/share/pkt-ad-key"}],
                   scripts=dict(self.scripts("echo b > ~/.local/share/pkt-ad-key"), uninstall=SAY % "uninstall" + "rm -f ~/.local/share/pkt-ad-key"))
        other = bundle("t-ad-other")
        pack = bundle("t-ad-pack", depends=[{"id": i, "version": "*", "optional": True} for i in ("t-ad-a", "t-ad-b", "t-ad-other")])
        engine("install", other, "--auto", a, "--auto", b, "--auto", pack, check=0)
        for i, values in (("t-ad-a", '{"x": 1, "both": "a"}'), ("t-ad-b", '{"y": 2, "both": "b"}')):
            put("%s/ext/%s/settings.json" % (CONFIG, i), values)
        put(STATE + "/ext/t-ad-a/mark", "a\n")
        put(STATE + "/ext/t-ad-a/log/install.log", "old\n")
        put(PLASMA, "user\n")   # 사람이 그 뒤에 고쳤다
        said()

    def new(self, tail=""):
        return bundle("t-ad-new", version="2.0.0", files=[{"path": "~/.local/share/pkt-ad/"}, {"path": "~/.config/plasmarc", "mode": "restore", "ifChanged": "restore"},
                                                       {"path": "~/.local/share/pkt-ad-key"}], cmds=["pkt-ad-new"],
                      scripts=self.scripts("cp ~/.config/pocketop/ext/t-ad-new/settings.json /tmp/pkt-ad-seen; rm -rf ~/.local/share/pkt-ad; mkdir -p ~/.local/share/pkt-ad\n"
                                           "echo new > ~/.local/share/pkt-ad/f; echo new > ~/.local/share/pkt-ad-key\n" + tail))

    def adopted(self, why=""):
        """다 이어받은 모습"""
        self.assertEqual({"t-ad-new": "2.0.0", "t-ad-other": "1.0.0"}, listed(), why)
        recs = {e["id"]: e for e in engine("list", check=0)[1]["result"]["extensions"]}
        self.assertEqual((False, False), (recs["t-ad-new"]["auto"], recs["t-ad-other"]["auto"]), "꾸러미가 데려온 것은 사람의 것이 된다 " + why)
        self.assertEqual(("user\n", "new\n", "new\n"), (read(PLASMA), read(self.KEY), read(self.DIR + "/f")), why)
        self.assertFalse(os.path.exists(self.DIR + "/sub") or os.path.exists(self.ONLY), why)
        self.assertEqual({"x": 1, "y": 2, "both": "a"}, load(CONFIG + "/ext/t-ad-new/settings.json"), "앞에 적은 옛것의 값이 이긴다 " + why)
        self.assertEqual("a\n", read(STATE + "/ext/t-ad-new/mark"), why)
        self.assertFalse(os.path.exists(STATE + "/ext/t-ad-new/log/install.log") and read(STATE + "/ext/t-ad-new/log/install.log") == "old\n", "옛것의 로그는 베끼지 않는다 " + why)
        for i in ("t-ad-a", "t-ad-b", "t-ad-pack"):
            self.assertFalse([p for p in self.homes(i) if os.path.exists(p)], why)
        self.assertEqual((False, True), (os.path.exists("/opt/pocketop/bin/pkt-ad-a"), os.path.exists("/opt/pocketop/bin/pkt-ad-new")), why)
        self.assertEqual([], [n for n in ("commit.json", "removal.json") if os.path.exists(STATE + "/engine/" + n)], why)

    @staticmethod
    def homes(ext_id):
        return [CONFIG + "/ext/" + ext_id, STATE + "/ext/" + ext_id]

    def gone(self, why=""):
        """새 확장과 남은 하나를 지우면 옛것들을 깔기 전 그대로 (사람이 고친 배치 파일은 묻고 되돌린다)"""
        res = engine("uninstall", "t-ad-new", "--purge", check=0)[1]["result"]
        self.assertEqual(PLASMA_TEXT, read(PLASMA), why)
        self.assertEqual([PLASMA], [r["path"].replace("~", HOME, 1) for r in res["restored"]], why)
        engine("uninstall", "t-ad-other", "--purge", check=0)
        remove(STATE + "/engine/replaced")
        remove("/tmp/pkt-ad-seen")
        self.same(why)

    def test_adopt(self):
        with self.subTest("끊기지 않음"), self.cleaned():
            self.olds()
            b = self.new()
            self.assertEqual([{"id": "t-ad-new", "version": "2.0.0"}], engine("check", b, *self.ADOPT, check=0)[1]["result"]["extensions"])
            self.assertEqual("own-exists", engine("check", b, check=2)[1]["error"]["code"], "이어받지 않으면 남의 파일이다")
            res = engine("install", b, *self.ADOPT, check=0)[1]["result"]
            self.assertEqual(["t-ad-pack", "t-ad-a", "t-ad-b"], [a["id"] for a in res["adopted"]])
            self.assertEqual(([], [], []), (res["undeclaredFiles"], [k for a in res["adopted"] for k in a["kept"]], [n for a in res["adopted"] for n in a["notes"]]))
            self.assertEqual(["install 2.0.0 install - 0", "reload 2.0.0 install - 0"], said(), "옛것의 uninstall·reload 는 돌지 않는다")
            self.assertEqual({"x": 1, "y": 2, "both": "a"}, load("/tmp/pkt-ad-seen"), "새 확장의 install 이 합친 설정을 읽는다")
            self.adopted()
            self.gone()
        for point in ("committed", "flipped", "un-files", "un-packages", "un-tidy"):
            with self.subTest(killed_at=point), self.cleaned():
                self.olds()
                engine("install", self.new(), *self.ADOPT, env={"POCKETOP_ENGINE_DIE_AT": point}, check=137)
                engine("recover", check=0)
                self.adopted(point)
                said()
                self.gone(point)

    def test_a_failed_adoption_leaves_the_old_ones(self):
        with self.cleaned():
            self.olds()
            before = world()
            for why, b, code in (("스크립트", self.new("exit 3"), 1), ("끊김", die_in_script(self.new()), None)):
                with self.subTest(why):
                    if code:
                        self.assertEqual("script-failed", engine("install", b, *self.ADOPT, check=code)[1]["error"]["code"])
                    else:
                        killed("install", b, *self.ADOPT)
                        engine("recover", check=0)
                    remove("/tmp/pkt-ad-seen")
                    after = world()
                    self.assertEqual({}, {k: (before.get(k), after.get(k)) for k in set(before) | set(after) if before.get(k) != after.get(k)}, why)
                    self.assertEqual(["install 2.0.0 install - 0", "reload 2.0.0 install - 1"], said(), why)
            engine("uninstall", "t-ad-b", "--purge", check=0)   # 키 파일이 a 가 만든 폴더에 있다: 먼저 지워야 그 폴더가 빈다
            engine("uninstall", "t-ad-pack", "--purge", check=0)   # 데려온 둘도 같이 간다
            self.assertEqual(PLASMA_TEXT, read(PLASMA))
            remove(STATE + "/engine/replaced")
            said()
            self.same()

    def test_adopt_refuses(self):
        with self.cleaned():
            hard = bundle("t-ad-a")
            needs = bundle("t-ad-needs", depends=[{"id": "t-ad-a", "version": "*"}])
            engine("install", hard, needs, check=0)
            out = engine("install", self.new(), "--adopt", "t-ad-a", check=2)[1]
            self.assertEqual(("needed-by", ["t-ad-needs"]), (out["error"]["code"], out["error"]["ids"]), "꼭 기대는 확장이 남으면 안 된다")
            engine("install", bundle("t-ad-new"), check=0)
            self.assertEqual("usage", engine("install", self.new(), "--adopt", "t-ad-needs", check=2)[1]["error"]["code"], "이어받기는 새로 깔 때만")
            for i in ("t-ad-needs", "t-ad-new", "t-ad-a"):
                engine("uninstall", i, "--purge", check=0)
            said()
            self.same()
