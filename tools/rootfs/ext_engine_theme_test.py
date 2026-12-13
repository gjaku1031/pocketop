#!/usr/bin/python3
"""확장 엔진의 테마 시험 (#43, 규격 3.7). 부르는 법과 틀은 ext_engine_test.py 와 같다.
모든 시험의 끝은 같다: 벗기고 확장을 지우면 파일(경로·내용)이 시험 전과 같은가."""
import os
import shutil

from ext_engine_test import CONFIG, HOME, STATE, EngineBase, bundle, codes, engine, read

PLASMA = HOME + "/.config/plasmarc"     # 시험 전부터 있다
GLOBALS = HOME + "/.config/kdeglobals"  # 없다
DEEP = HOME + "/.config/deep/er/look.conf"
BASE = "[Theme]\nname=default\n"


def painter(text, files=(PLASMA, GLOBALS, DEEP)):
    return "\n".join("mkdir -p \"$(dirname '%s')\"; echo '%s' > '%s'" % (p, text, p) for p in files)


def themed(ext_id="example.look", themes=None, **more):
    """테마를 담은 묶음. themes: {테마 id: (apply, revert, files)}"""
    themes = themes or {"light": (painter("light"), 'echo "$POCKETOP_THEME $POCKETOP_DESKTOP_UP $(head -n1 %s)" >> /tmp/reverted' % PLASMA, [PLASMA, GLOBALS, DEEP])}
    decls = []
    for name, (apply, revert, files) in themes.items():
        desktop = dict(apply="theme/%s-apply.sh" % name, files=[f.replace(HOME, "~", 1) for f in files])
        if revert:
            desktop["revert"] = "theme/%s-revert.sh" % name
        decls.append(dict(id=name, name=dict(en=name), desktop=desktop))
    b = bundle(ext_id, themes=decls, **more)
    os.makedirs(b + "/theme")
    for name, (apply, revert, _) in themes.items():
        for which, body in (("apply", apply), ("revert", revert)):
            if body:
                path = "%s/theme/%s-%s.sh" % (b, name, which)
                with open(path, "w") as f:
                    f.write("#!/bin/bash\nset -eu\n" + body + "\n")
                os.chmod(path, 0o755)
    return b


def write(path, text):
    with open(path, "w") as f:
        f.write(text)


class ThemeTest(EngineBase):
    def setUp(self):
        if os.path.exists("/tmp/reverted"):
            os.unlink("/tmp/reverted")

    def gone(self, *ids):
        """확장을 지우면 처음과 같다"""
        self.assertFalse(os.path.exists(STATE + "/engine/theme.json"))
        self.assertFalse(os.path.exists(STATE + "/engine/backup/+theme"))
        for i in ids:
            engine("uninstall", i, "--purge", check=0)
        shutil.rmtree(STATE + "/engine/replaced", ignore_errors=True)
        self.same()

    def test_on_and_off(self):
        engine("install", themed(), check=0)
        self.same_files()
        res = engine("theme-on", "example.look", "light", check=0)[1]["result"]
        self.assertEqual([], res["notes"])
        self.assertEqual(["light\n"] * 3, [read(p) for p in (PLASMA, GLOBALS, DEEP)])
        self.assertEqual([], engine("theme-changed", check=0)[1]["result"]["changed"])
        self.assertFalse(os.path.exists("/tmp/reverted"))
        res = engine("theme-off", check=0)[1]["result"]
        self.assertEqual(([], [], []), (res["kept"], res["restored"], res["notes"]))
        self.assertEqual("light 0 [Theme]\n", read("/tmp/reverted"), "revert 는 되돌린 뒤에 돈다")
        self.same_files()
        engine("theme-off", check=0)   # 입은 것이 없어도 된다
        self.gone("example.look")

    def same_files(self):
        self.assertEqual((BASE, False, False), (read(PLASMA), os.path.exists(GLOBALS), os.path.exists(HOME + "/.config/deep")))

    def test_failed_apply_leaves_nothing(self):
        engine("install", themed(themes={"bad": (painter("half") + "\nexit 7", None, [PLASMA, GLOBALS, DEEP]), "slow": (painter("half") + "\nsleep 60", None, [PLASMA, GLOBALS, DEEP]),
                                         "phone": ("true", None, [])}), check=0)
        out = engine("theme-on", "example.look", "bad", check=1)[1]
        self.assertEqual(("script-failed", 7), (out["error"]["code"], out["error"]["exit"]))
        self.same_files()
        out = engine("theme-on", "example.look", "slow", env=dict(POCKETOP_ENGINE_TIMEOUTS="theme-apply=1"), check=1)[1]
        self.assertEqual("script-timeout", out["error"]["code"])
        self.same_files()
        self.assertFalse(os.path.exists(STATE + "/engine/replaced"), "쓰다 만 것은 사람의 판이 아니다")
        self.assertEqual("bad-manifest", engine("theme-on", "example.look", "nothing", check=2)[1]["error"]["code"])
        self.assertEqual("not-installed", engine("theme-on", "example.other", "light", check=2)[1]["error"]["code"])
        self.gone("example.look")

    def test_revert_that_fails_is_told(self):
        engine("install", themed(themes={"light": (painter("light"), "sleep 60", [PLASMA, GLOBALS, DEEP])}), check=0)
        engine("theme-on", "example.look", "light", check=0)
        out = engine("theme-off", env=dict(POCKETOP_ENGINE_TIMEOUTS="theme-revert=1"), check=0)[1]
        self.assertEqual(["theme-revert-failed"], codes(out))
        self.same_files()
        self.gone("example.look")

    def test_what_the_person_changed(self):
        engine("install", themed(), check=0)
        for keep in (False, True):
            with self.subTest(keep=keep):
                engine("theme-on", "example.look", "light", check=0)
                write(PLASMA, "mine\n")
                self.assertEqual(["~/.config/plasmarc"], engine("theme-changed", check=0)[1]["result"]["changed"])
                res = engine("theme-off", "--changed", "keep" if keep else "restore", check=0)[1]["result"]
                self.assertFalse(os.path.exists(GLOBALS), "바뀌지 않은 것은 늘 되돌린다")
                if keep:
                    self.assertEqual("mine\n", read(PLASMA))
                    self.assertEqual(BASE, read(res["kept"][0]["original"]))
                    write(PLASMA, BASE)
                else:
                    self.same_files()
                    self.assertEqual("mine\n", read(res["restored"][0]["replaced"]))
        self.gone("example.look")

    def test_one_at_a_time(self):
        engine("install", themed(themes={"a": (painter("a"), None, [PLASMA, GLOBALS, DEEP]), "b": (painter("b", [PLASMA]), None, [PLASMA])}), check=0)
        engine("theme-on", "example.look", "a", check=0)
        engine("theme-on", "example.look", "b", check=0)
        self.assertEqual(("b\n", False), (read(PLASMA), os.path.exists(GLOBALS)))
        engine("theme-off", check=0)
        self.same_files()
        self.gone("example.look")

    def test_killed_anywhere(self):
        engine("install", themed(), check=0)
        for point in ("theme-recorded", "theme-applied", "theme-restored"):
            with self.subTest(point=point):
                die = dict(POCKETOP_ENGINE_DIE_AT=point)
                if point == "theme-restored":
                    engine("theme-on", "example.look", "light", check=0)
                    engine("theme-off", env=die, check=137)
                else:
                    engine("theme-on", "example.look", "light", env=die, check=137)
                engine("recover", check=0)   # 테마의 사본을 쓰레기로 알고 치우지 않는다
                res = engine("theme-off", check=0)[1]["result"]
                self.assertEqual(([], []), (res["kept"], res["restored"]))
                self.same_files()
        self.gone("example.look")

    def test_stacked_with_an_extension(self):
        ext = dict(files=[dict(path="~/.config/plasmarc", mode="restore", ifChanged="restore")], scripts=dict(install=painter("ext", [PLASMA])))
        look = themed(themes={"light": (painter("light", [PLASMA]), None, [PLASMA])})
        engine("install", look, check=0)
        with self.subTest("확장 위에 테마"):
            engine("install", bundle("example.ext", **ext), check=0)
            engine("theme-on", "example.look", "light", check=0)
            self.assertEqual([], engine("plan-uninstall", "example.ext", check=0)[1]["result"]["changed"])
            engine("uninstall", "example.ext", "--purge", check=0)
            self.assertEqual("light\n", read(PLASMA))
            engine("theme-off", check=0)
            self.same_files()
        with self.subTest("테마 위에 확장"):
            engine("theme-on", "example.look", "light", check=0)
            engine("install", bundle("example.ext", **ext), check=0)
            engine("theme-off", check=0)
            self.assertEqual("ext\n", read(PLASMA))
            engine("uninstall", "example.ext", "--purge", check=0)
            self.same_files()
        with self.subTest("테마가 위에 있는 확장을 올린다"):
            engine("install", bundle("example.ext", **ext), check=0)
            engine("theme-on", "example.look", "light", check=0)
            engine("install", bundle("example.ext", **dict(ext, version="1.1.0", scripts=dict(install=painter("ext2", [PLASMA])))), check=0)
            engine("theme-off", check=0)
            self.assertEqual("ext2\n", read(PLASMA))
            engine("uninstall", "example.ext", "--purge", check=0)
            self.same_files()
        self.gone("example.look")

    def test_extension_goes_away_dressed(self):
        """앱이 먼저 벗기지 않았어도 확장을 지우거나 올리면 벗는다"""
        engine("install", themed(), check=0)
        engine("theme-on", "example.look", "light", check=0)
        engine("install", themed(version="1.1.0"), check=0)
        self.same_files()
        engine("theme-on", "example.look", "light", check=0)
        self.gone_dressed()

    def gone_dressed(self):
        engine("uninstall", "example.look", "--purge", check=0)
        self.assertFalse(os.path.exists(CONFIG + "/ext/example.look"))
        self.gone()
