#!/usr/bin/python3
"""확장 엔진의 테마 시험 (#43, 규격 3.7). 부르는 법과 틀은 ext_engine_test.py 와 같다.
모든 시험의 끝은 같다: 벗기고 확장을 지우면 파일(경로·내용)이 시험 전과 같은가.
여기에는 KDE 가 없다: 배경화면은 데스크탑이 꺼져 있을 때의 길(파일)만 본다. 떠 있는 plasmashell 의 것은 theme-plasma-test.sh 가 본다."""
import os
import shutil

from ext_engine_test import CONFIG, HOME, STATE, EngineBase, bundle, codes, engine, read

PLASMA = HOME + "/.config/plasmarc"     # 시험 전부터 있다
GLOBALS = HOME + "/.config/kdeglobals"  # 없다
DEEP = HOME + "/.config/deep/er/look.conf"
BASE = "[Theme]\nname=default\n"


def painter(text, files=(PLASMA, GLOBALS, DEEP)):
    return "\n".join("mkdir -p \"$(dirname '%s')\"; echo '%s' > '%s'" % (p, text, p) for p in files)


def themed(ext_id="example.look", themes=None, wallpapers=None, **more):
    """테마를 담은 묶음. themes: {테마 id: (apply, revert, files)}, wallpapers: {배경화면만 바꾸는 테마의 id: 그림이나 색}"""
    themes = {} if wallpapers and not themes else themes or {"light": (painter("light"), 'echo "$POCKETOP_THEME $POCKETOP_DESKTOP_UP $(head -n1 %s)" >> /tmp/reverted' % PLASMA, [PLASMA, GLOBALS, DEEP])}
    decls = []
    for name, (apply, revert, files) in themes.items():
        desktop = dict(apply="theme/%s-apply.sh" % name, files=[f.replace(HOME, "~", 1) for f in files])
        if revert:
            desktop["revert"] = "theme/%s-revert.sh" % name
        decls.append(dict(id=name, name=dict(en=name), desktop=desktop))
    decls += [dict(id=name, name=dict(en=name), desktop=dict(wallpaper=w)) for name, w in (wallpapers or {}).items()]
    b = bundle(ext_id, themes=decls, **more)
    os.makedirs(b + "/theme")
    for w in (wallpapers or {}).values():
        if not w.startswith("#"):
            write(b + "/" + w, "picture")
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

    def test_what_kde_rewrites_is_not_the_person(self):
        """데스크탑을 껐다 켜면 KDE 가 고치는 줄 (F-160): 묻지도 알리지도 않고 되돌린다. 색의 값이 바뀌었으면 사람이 한 것이다"""
        gtkrc, qt = HOME + "/.config/gtkrc", HOME + "/.config/Trolltech.conf"
        files = (gtkrc, GLOBALS, qt)
        kde = lambda day, scheme, color, more="": ("# created by KDE Plasma, %s\n#\nstyle\n" % day, "[General]\n%s[WM]\nactiveBackground=%s\n" % (scheme, color), "[qt]\n%sPalette=1\n" % more)
        worn = kde("Mon", "ColorScheme=Look\nColorSchemeHash=old\n", "1,1,1")
        apply = "\n".join("cat > '%s' <<'X'\n%sX" % f for f in zip(files, worn))
        engine("install", themed(themes={"light": (apply, None, list(files)), "none": ("true", None, list(files))}), check=0)
        for color, asked in (("1,1,1", []), ("9,9,9", ["~/.config/kdeglobals"])):
            with self.subTest(color=color):
                engine("theme-on", "example.look", "light", check=0)
                for path, text in zip(files, kde("Tue", "ColorSchemeHash=new\n", color, "GUIEffects=none\nfont=\"Noto Sans\"\n")):
                    write(path, text)
                self.assertEqual(asked, engine("theme-changed", check=0)[1]["result"]["changed"])
                res = engine("theme-off", check=0)[1]["result"]
                self.assertEqual((asked, []), ([x["path"] for x in res["restored"]], res["kept"]))
                self.assertEqual([False, False], [os.path.exists(p) for p in (gtkrc, qt)])
                self.same_files()
        engine("theme-on", "example.look", "none", check=0)   # 아무것도 쓰지 않은 테마
        for path, text, asked in ((gtkrc, kde("Tue", "", "1")[0], []), (qt, "[qt]\n", []), (GLOBALS, "[WM]\n", ["~/.config/kdeglobals"])):
            write(path, text)
            self.assertEqual(asked, engine("theme-changed", check=0)[1]["result"]["changed"])
        engine("theme-off", check=0)
        self.same_files()
        engine("theme-on", "example.look", "light", check=0)
        os.unlink(gtkrc)
        self.assertEqual(["~/.config/gtkrc"], engine("theme-changed", check=0)[1]["result"]["changed"], "지운 것은 사람이 한 것이다")
        engine("theme-off", check=0)
        self.gone("example.look")

    def test_kde_signs_old_gtk_files_in_the_language_of_the_desktop(self):
        """gtkrc 의 첫머리는 번역된다 (F-160). apply 는 영어로 쓰고 켜진 데스크탑은 제 언어로 쓴다. 글은 plasma-workspace-data 6.6.7 의 krdb.mo 그대로"""
        old, new = HOME + "/.config/gtkrc", HOME + "/.config/gtkrc-2.0"
        body = 'gtk-alternative-button-order = 1\ngtk-font-name="Noto Sans 10"\n'
        english = "# created by KDE Plasma, Mon Dec 14 13:30:00 2026\n#\n"
        apply = "\n".join("cat > '%s' <<'X'\n%sX" % (p, english + body) for p in (old, new))
        engine("install", themed(themes={"light": (apply, None, [old, new])}), check=0)
        both = ["~/.config/gtkrc", "~/.config/gtkrc-2.0"]
        for head, text, asked in (("# created by KDE Plasma, Tue Dec 15 09:00:00 2026\n#\n", body, []),
                                  ("# KDE Plasma, Mon Dec 14 13:36:22 2026이(가) 생성함\n#\n", body, []),
                                  ("# 由 KDE Plasma 建立，週一 12月 14 13:36:22 2026\n#\n", body, []),
                                  ("# KDE Plasma द्वारा निर्मितम्, 2026\n# # .\n", body, []),   # 둘째 줄까지 번역된 하나뿐인 언어
                                  ("# KDE Plasma, Mon Dec 14 13:36:22 2026이(가) 생성함\n#\n", body.replace("10", "12"), both),
                                  ("# created by KDE Plasma, Tue Dec 15 09:00:00 2026\n#\n", body + 'bg[NORMAL] = "#ffffff"\n', both),
                                  ("# 내가 적은 줄\n# KDE Plasma, Mon Dec 14 13:36:22 2026이(가) 생성함\n#\n", body, both),
                                  ("", "# 내가 적은 줄\n", both)):
            with self.subTest(head=head, text=text):
                engine("theme-on", "example.look", "light", check=0)
                for path in (old, new):
                    write(path, head + text)
                self.assertEqual(asked, engine("theme-changed", check=0)[1]["result"]["changed"])
                engine("theme-off", check=0)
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


LAYOUT = HOME + "/.config/plasma-org.kde.plasma.desktop-appletsrc"
PANEL = "[Containments][2]\nformfactor=2\nplugin=org.kde.panel\nwallpaperplugin=org.kde.image\n\n"
TRAY = "[Containments][8]\nformfactor=0\nplugin=org.kde.plasma.private.systemtray\nwallpaperplugin=org.kde.image\n\n"
END = "[ScreenMapping]\nscreenMapping=\n"


def layout(plugin="org.kde.image", image=None, color=None, panel=PANEL):
    """plasmashell 이 쓰는 배치 파일의 꼴: 바탕화면 하나, 막대, 트레이"""
    out = "[ActionPlugins][0]\nRightButton;NoModifier=org.kde.contextmenu\n\n[Containments][1]\nformfactor=0\nplugin=org.kde.plasma.folder\nwallpaperplugin=%s\n\n" % plugin
    if color is not None:
        out += "[Containments][1][Wallpaper][org.kde.color][General]\nColor=%s\n\n" % color
    if image is not None:
        out += "[Containments][1][Wallpaper][org.kde.image][General]\nFillMode=1\nImage=%s\n\n" % image
    return out + panel + TRAY + END


class WallpaperTest(EngineBase):
    def setUp(self):
        self.addCleanup(lambda: os.path.exists(LAYOUT) and os.unlink(LAYOUT))
        engine("install", themed(wallpapers={"sea": "theme/sea.jpg", "night": "#101418"}), check=0)
        self.sea = "file:///opt/pocketop/ext/example.look/1.0.0/theme/sea.jpg"

    def wear(self, theme="sea", *more, **kw):
        return engine("theme-on", "example.look", theme, *more, check=0, **kw)[1]["result"]

    def off(self, **kw):
        res = engine("theme-off", check=0, **kw)[1]["result"]
        self.assertEqual([], res["notes"])

    def tearDown(self):
        self.assertFalse(os.path.exists(STATE + "/engine/theme.json"))
        if os.path.exists(LAYOUT):
            os.unlink(LAYOUT)
        engine("uninstall", "example.look", "--purge", check=0)
        self.same()

    def test_goes_back(self):
        for name, before in {"기본 그림": layout(), "사람의 그림": layout(image="file:///home/ubuntu/내 사진/고양이 1.png"), "단색": layout("org.kde.color", color="1,2,3"),
                             "슬라이드쇼, 안 쓰는 그림과 색도 남아 있다": layout("org.kde.slideshow", image="/a/b.png", color="40,44,52"),
                             "KConfig 가 풀어 쓰는 글자": layout(image="\\\\sserver\\\\a\\tb\\s")}.items():
            with self.subTest(name):
                write(LAYOUT, before)
                self.assertEqual([], self.wear()["notes"])
                worn = read(LAYOUT)
                self.assertIn("wallpaperplugin=org.kde.image\n\n", worn.split("[Containments][1]\n")[1])
                self.assertEqual(1, worn.count("Image=" + self.sea + "\n"), "바탕화면에만 건다: 막대와 트레이에는 걸지 않는다")
                self.wear("night")   # 다른 테마로 바꿔도 처음 것을 기억한다
                self.assertNotIn(self.sea, read(LAYOUT))
                self.assertIn("[Wallpaper][org.kde.color][General]\nColor=16,20,24\n", read(LAYOUT))
                self.off()
                self.assertEqual(before, read(LAYOUT))

    def test_leaves_what_the_person_picked(self):
        for name, pick in {"다른 그림": lambda t: t.replace(self.sea, "file:///cat.png"), "단색": lambda t: t.replace("folder\nwallpaperplugin=org.kde.image", "folder\nwallpaperplugin=org.kde.color")}.items():
            with self.subTest(name):
                write(LAYOUT, layout(image="file:///old.png"))
                self.wear()
                picked = pick(read(LAYOUT))
                write(LAYOUT, picked)
                self.off()
                self.assertEqual(picked.replace(self.sea, "file:///old.png"), read(LAYOUT), "고른 것은 그대로, 안 보이는 값이라도 테마의 그림을 가리키지는 않는다")
                # 확장을 올리면 앱이 벗겼다가 다시 입힌다: 그 위에 골라 둔 것을 덮지 않는다. 몇 번을 올려도
                for _ in range(2):
                    self.wear("sea", "--again")
                    self.off()
                self.assertEqual(picked.replace(self.sea, "file:///old.png"), read(LAYOUT))
                self.wear()   # 사람이 테마를 다시 골랐다
                self.assertIn(self.sea, read(LAYOUT))
                self.off()
                self.wear("sea", "--again")   # 바꾼 것이 없었으면 다시 건다
                self.assertIn(self.sea, read(LAYOUT))
                self.off()

    def test_panels_changed_meanwhile_stay(self):
        write(LAYOUT, layout())
        self.wear()
        write(LAYOUT, read(LAYOUT).replace(PANEL, PANEL + "[Containments][2][Applets][9]\nplugin=org.kde.plasma.analogclock\n\n"))
        self.off()
        self.assertEqual(layout(panel=PANEL + "[Containments][2][Applets][9]\nplugin=org.kde.plasma.analogclock\n\n"), read(LAYOUT))

    def test_desktop_that_never_ran(self):
        up = dict(POCKETOP_DESKTOP_UP="1", XDG_RUNTIME_DIR="/tmp/session")
        os.makedirs("/tmp/session", exist_ok=True)
        write("/tmp/session/pocketop-session-bus", "unix:path=/tmp/session/none\n")
        self.assertEqual([], self.wear()["notes"])
        self.assertFalse(os.path.exists(LAYOUT), "배치 파일을 먼저 만들면 plasmashell 이 막대를 만들지 않는다")
        write(LAYOUT, layout())
        engine("theme-wallpaper", check=0)   # 데스크탑이 꺼져 있다
        self.assertEqual(layout(), read(LAYOUT))
        res = engine("theme-wallpaper", env=up, check=0)[1]["result"]
        self.assertIn(self.sea, read(LAYOUT))
        self.assertEqual(["theme-wallpaper-later"], codes(res), "떠 있는데 plasmashell 에 닿지 못해 파일에만 적었다")
        worn = read(LAYOUT)
        engine("theme-wallpaper", env=up, check=0)
        self.assertEqual(worn, read(LAYOUT))
        self.off()
        self.assertEqual(layout(), read(LAYOUT))
        self.wear()
        os.unlink(LAYOUT)
        self.off()
        self.assertFalse(os.path.exists(LAYOUT))

    def test_does_not_come_back_with_an_extension(self):
        """테마를 입은 채 깐 확장이 뜬 배치 파일의 사본에도 테마의 배경화면이 들어 있다"""
        write(LAYOUT, layout(image="file:///old.png"))
        self.wear()
        engine("install", bundle("example.ext", files=[dict(path="~/.config/plasma-org.kde.plasma.desktop-appletsrc", mode="restore", ifChanged="restore")],
                                 scripts=dict(install="sed -i s/org.kde.panel/example.dock/ '%s'" % LAYOUT)), check=0)
        self.off()
        self.assertEqual(layout(image="file:///old.png").replace("org.kde.panel", "example.dock"), read(LAYOUT))
        engine("uninstall", "example.ext", "--purge", check=0)
        self.assertEqual(layout(image="file:///old.png"), read(LAYOUT))

    def test_stays_when_an_extension_below_goes(self):
        """배치를 바꾼 확장(스타터) 위에 테마를 입고 그 확장을 지운다: 되돌아온 배치 파일에도 테마의 배경화면이 걸려 있고, 해제하면 사람이 고른 것으로"""
        picked = layout(image="file:///mine.png")
        first, dock = layout(image="file:///first.png"), bundle("example.ext", files=[dict(path="~/.config/plasma-org.kde.plasma.desktop-appletsrc", mode="restore", ifChanged="restore")],
                                                               scripts=dict(install="sed -i s/org.kde.panel/example.dock/ '%s'" % LAYOUT))
        mine = lambda: write(LAYOUT, read(LAYOUT).replace("file:///first.png", "file:///mine.png"))   # 확장을 깐 뒤 테마를 입기 전에 고른 것
        for die in (None, "theme-carried", "file-restored"):
            with self.subTest(die):
                write(LAYOUT, first)
                engine("install", dock, check=0)
                mine()
                self.wear()
                if die:
                    engine("uninstall", "example.ext", "--purge", env=dict(POCKETOP_ENGINE_DIE_AT=die), check=137)
                    engine("recover", check=0)
                else:
                    engine("uninstall", "example.ext", "--purge", check=0)
                self.assertEqual(layout(image=self.sea), read(LAYOUT))
                self.off()
                self.assertEqual(picked, read(LAYOUT))
        with self.subTest("테마 위에 사람이 고른 것이 있으면 그것이 남는다"):
            write(LAYOUT, first)
            engine("install", dock, check=0)
            self.wear()
            write(LAYOUT, read(LAYOUT).replace(self.sea, "file:///cat.png"))
            engine("uninstall", "example.ext", "--purge", check=0)
            self.assertEqual(layout(image="file:///cat.png"), read(LAYOUT))
            self.off()
            self.assertEqual(layout(image="file:///cat.png"), read(LAYOUT))
        shutil.rmtree(STATE + "/engine/replaced", ignore_errors=True)

    def test_picked_after_an_extension_stays(self):
        """배치 파일을 선언한 확장을 깐 뒤에 사람이 고른 배경화면은, 그 확장을 지워도 남는다. 확장이 건 것만 되돌아간다 (#145)"""
        slides = "[Containments][1][Wallpaper][org.kde.slideshow][General]\nSlidePaths=/srv/사진\n\n"
        first, dock = layout(image="file:///first.png"), "sed -i s/org.kde.panel/example.dock/ '%s'" % LAYOUT
        paints = dock + "; sed -i s,file:///first.png,file:///theirs.png, '%s'" % LAYOUT
        colors = dock + "; sed -i 's/^wallpaperplugin=org.kde.image/wallpaperplugin=org.kde.color/;s/^.Containments..2.$/[Containments][1][Wallpaper][org.kde.color][General]\\nColor=9,9,9\\n\\n&/' '%s'" % LAYOUT
        for name, script, pick, left in (
                ("손대지 않았다", dock, lambda t: t, first),
                ("다른 그림", dock, lambda t: t.replace("first.png", "mine.png"), layout(image="file:///mine.png")),
                ("단색", dock, lambda t: layout("org.kde.color", image="file:///first.png", color="7,7,7", panel=PANEL.replace("org.kde.panel", "example.dock")), layout("org.kde.color", image="file:///first.png", color="7,7,7")),
                ("기본 그림으로", dock, lambda t: layout(panel=PANEL.replace("org.kde.panel", "example.dock")), layout()),
                ("슬라이드쇼", dock, lambda t: t.replace("plugin=org.kde.plasma.folder\nwallpaperplugin=org.kde.image", "plugin=org.kde.plasma.folder\nwallpaperplugin=org.kde.slideshow").replace("[Containments][2]\n", slides + "[Containments][2]\n"),
                 ("wallpaperplugin=org.kde.slideshow\n", "SlidePaths=/srv/사진\n", "plugin=org.kde.panel\n", "Image=file:///first.png\n")),
                ("확장이 건 그림", paints, lambda t: t, first),
                ("확장이 건 그림 위에 고른 그림", paints, lambda t: t.replace("theirs.png", "mine.png"), layout(image="file:///mine.png")),
                ("확장이 건 색", colors, lambda t: t, ("plugin=org.kde.plasma.folder\nwallpaperplugin=org.kde.image\n", "Image=file:///first.png\n")),
                ("확장이 나중에 건 제 그림", dock, lambda t: t.replace("file:///first.png", "file:///opt/pocketop/ext/example.ext/1.0.0/a.png"), first)):
            for upgraded in (False, True):
                with self.subTest(name, upgraded=upgraded):
                    write(LAYOUT, first)
                    files = [dict(path="~/.config/plasma-org.kde.plasma.desktop-appletsrc", mode="restore", ifChanged="restore")]
                    engine("install", bundle("example.ext", files=files, scripts=dict(install=script)), check=0)
                    self.assertNotEqual(first, read(LAYOUT))
                    write(LAYOUT, pick(read(LAYOUT)))
                    if upgraded:
                        engine("install", bundle("example.ext", version="1.1.0", files=files, scripts=dict(install="true")), check=0)
                    engine("uninstall", "example.ext", "--purge", check=0)
                    if isinstance(left, str):
                        self.assertEqual(left, read(LAYOUT))
                    for line in () if isinstance(left, str) else left:
                        self.assertIn(line, read(LAYOUT))
        shutil.rmtree(STATE + "/engine/replaced", ignore_errors=True)

    def test_interrupted(self):
        write(LAYOUT, layout(image="file:///old.png"))
        self.wear(env=None)
        self.off()
        for point in ("theme-recorded", "theme-applied", "theme-wallpaper", "theme-restored"):
            with self.subTest(point):
                die = dict(POCKETOP_ENGINE_DIE_AT=point)
                if point == "theme-restored":
                    self.wear()
                    engine("theme-off", env=die, check=137)
                else:
                    engine("theme-on", "example.look", "sea", env=die, check=137)
                self.off()
                self.assertEqual(layout(image="file:///old.png"), read(LAYOUT))

    def test_picture_missing(self):
        os.unlink("/opt/pocketop/ext/example.look/1.0.0/theme/sea.jpg")
        write(LAYOUT, layout())
        self.assertEqual("bad-manifest", engine("theme-on", "example.look", "sea", check=2)[1]["error"]["code"])
        self.assertEqual(layout(), read(LAYOUT))


class ExtensionWallpaperTest(EngineBase):
    """확장의 설정에서 고른 그림 (규격 3.8 의 desktop, ADR-0060): 테마와 같은 규칙으로 걸고 되돌린다"""
    PICTURES = HOME + "/.config/pocketop/ext/%s/images/picture/"

    def setUp(self):
        self.addCleanup(lambda: os.path.exists(LAYOUT) and os.unlink(LAYOUT))
        self.first = layout(image="file:///old.png")
        write(LAYOUT, self.first)
        for e in ("example.wall", "example.other"):
            self.add(e)
        engine("install", themed(wallpapers={"sea": "theme/sea.jpg", "night": "#101418"}), check=0)
        self.sea = "file:///opt/pocketop/ext/example.look/1.0.0/theme/sea.jpg"

    def tearDown(self):
        self.gone()
        shutil.rmtree(HOME + "/.config/pocketop/ext/_app", ignore_errors=True)
        self.same()

    def gone(self):
        for e in ("example.wall", "example.other", "example.look"):
            if [x for x in engine("list", check=0)[1]["result"]["extensions"] if x["id"] == e]:
                engine("theme-off", check=0)
                engine("uninstall", e, "--purge", check=0)
        self.assertFalse(os.path.exists(STATE + "/engine/wallpapers.json"))
        if os.path.exists(LAYOUT):
            os.unlink(LAYOUT)

    def add(self, ext):
        """깔고, 앱이 하듯 고른 그림을 그 설정 폴더에 둔다"""
        engine("install", bundle(ext, needs={"ubuntu": "none"}), check=0)
        os.makedirs(self.PICTURES % ext, exist_ok=True)
        for n in "ab":
            write(self.PICTURES % ext + n + ".jpg", n)

    def put(self, name, *more, ext="example.wall", **kw):
        kw.setdefault("check", 0)
        return engine("wallpaper", ext, *([self.PICTURES % ext + name + ".jpg"] if name else []), *more, **kw)[1]

    def shows(self, name, ext="example.wall"):
        self.assertEqual(layout(image="file://" + self.PICTURES % ext + name + ".jpg"), read(LAYOUT))

    def test_goes_back(self):
        for before in (layout(), self.first, layout("org.kde.color", color="1,2,3"), layout("org.kde.slideshow", image="/a/b.png", color="40,44,52")):
            for how in ("거둠", "지움"):
                with self.subTest(how, before=before[:300]):
                    write(LAYOUT, before)
                    self.put("a", "--latest")
                    self.assertIn(self.PICTURES % "example.wall" + "a.jpg", read(LAYOUT))
                    self.put("b", "--latest")
                    self.put("a")
                    self.assertEqual(1, read(LAYOUT).count("Image="))
                    if how == "거둠":
                        self.put(None)
                    else:
                        engine("uninstall", "example.wall", "--purge", check=0)
                        self.add("example.wall")
                    self.assertEqual(before, read(LAYOUT))

    def test_the_person_and_the_turn(self):
        """확장이 스스로 넘기는 것은 제 그림이 걸린 자리에서만, 사람이 고른 것은 어디서든"""
        self.put("a", "--latest")
        mine = read(LAYOUT).replace("file://" + self.PICTURES % "example.wall" + "a.jpg", "file:///cat.png")
        write(LAYOUT, mine)
        self.put("b")
        self.assertEqual(mine, read(LAYOUT))
        self.put("b", "--latest")
        self.shows("b")
        self.put(None)
        self.assertEqual(mine, read(LAYOUT), "바로 앞에 사람이 고른 것으로")

    def test_with_a_theme(self):
        for theme, worn in (("sea", layout(image=self.sea)), ("night", None)):
            for first_off in ("wall", "theme"):
                for order in ("wall", "theme"):   # 먼저 건 것
                    with self.subTest(theme=theme, order=order, first_off=first_off):
                        write(LAYOUT, self.first)
                        for x in (order, "theme" if order == "wall" else "wall"):
                            if x == "wall":
                                self.put("a", "--latest")
                            else:
                                engine("theme-on", "example.look", theme, check=0)
                        if order == "theme":
                            self.put("b")   # 테마 위에서 넘긴다
                            self.assertIn("b.jpg", read(LAYOUT))
                        else:
                            seen = read(LAYOUT)
                            self.put("b")   # 테마 밑에서 넘긴다: 보이는 것은 그대로
                            self.assertEqual(seen if theme == "sea" else seen.replace("a.jpg", "b.jpg"), read(LAYOUT))
                        if first_off == "wall":
                            self.put(None)
                            if worn:
                                self.assertEqual(worn, read(LAYOUT))
                            else:
                                self.assertIn("folder\nwallpaperplugin=org.kde.color", read(LAYOUT))
                            engine("theme-off", check=0)
                        else:
                            engine("theme-off", check=0)
                            self.shows("b")
                            self.put(None)
                        self.assertEqual(self.first, read(LAYOUT))

    def test_theme_updated_below(self):
        """테마 위에 확장의 그림이 걸린 채 테마를 올린다: 그림은 그대로고, 거두면 테마의 것이 나온다"""
        engine("theme-on", "example.look", "sea", check=0)
        self.put("a", "--latest")
        for _ in range(2):
            engine("theme-off", check=0)
            self.shows("a")
            engine("theme-on", "example.look", "sea", "--again", check=0)
            self.shows("a")
        self.put(None)
        self.assertEqual(layout(image=self.sea), read(LAYOUT))
        engine("theme-off", check=0)
        self.assertEqual(self.first, read(LAYOUT))

    def test_two_extensions(self):
        for out in (("example.wall", "example.other"), ("example.other", "example.wall")):
            with self.subTest(out):
                self.put("a", "--latest")
                self.put("a", "--latest", ext="example.other")
                self.put(None, ext=out[0])
                self.shows("a", ext=out[1])
                self.put(None, ext=out[1])
                self.assertEqual(self.first, read(LAYOUT))
        self.put("a", "--latest")
        self.put("a", "--latest", ext="example.other")
        self.put("b", "--latest")   # 밑에 있던 것을 다시 골랐다
        self.shows("b")
        self.put(None)
        self.shows("a", ext="example.other")
        self.put(None, ext="example.other")
        self.assertEqual(self.first, read(LAYOUT))

    def test_the_setting_of_the_app(self):
        """앱 설정의 배경 사진 (_app): 깔린 확장이 아니어도 같은 차례에 든다"""
        for n in "ab":
            os.makedirs(self.PICTURES % "_app", exist_ok=True)
            write(self.PICTURES % "_app" + n + ".jpg", n)
        self.put("a", "--latest")
        engine("theme-on", "example.look", "sea", check=0)
        self.put("a", "--latest", ext="_app")
        self.shows("a", ext="_app")
        self.put("b", "--latest", ext="_app")
        self.shows("b", ext="_app")
        engine("uninstall", "example.wall", "--purge", check=0)
        self.add("example.wall")
        self.shows("b", ext="_app")
        self.put(None, ext="_app")
        self.assertEqual(layout(image=self.sea), read(LAYOUT))
        self.put("a", "--latest", ext="_app")
        engine("theme-off", check=0)
        self.shows("a", ext="_app")
        self.put(None, ext="_app")
        self.assertEqual(self.first, read(LAYOUT))
        self.assertEqual("bad-name", engine("wallpaper", "_app", self.PICTURES % "example.wall" + "a.jpg", "--latest", check=2)[1]["error"]["code"])

    def test_an_extension_that_changes_the_layout(self):
        dock = bundle("example.ext", files=[dict(path="~/.config/plasma-org.kde.plasma.desktop-appletsrc", mode="restore", ifChanged="restore")],
                      scripts=dict(install="sed -i s/org.kde.panel/example.dock/ '%s'" % LAYOUT))
        with self.subTest("그림이 걸린 채 깔았다: 거둔 뒤에 그 확장을 지워도 그림은 되살아나지 않는다"):
            self.put("a", "--latest")
            engine("install", dock, check=0)
            self.put("b")
            self.put(None)
            engine("uninstall", "example.ext", "--purge", check=0)
            self.assertEqual(self.first, read(LAYOUT))
        with self.subTest("그 확장 위에 테마와 그림을 걸었다: 지워도 그림은 남고, 밑의 것도 차례로 나온다"):
            engine("install", dock, check=0)
            write(LAYOUT, read(LAYOUT).replace("file:///old.png", "file:///mine.png"))
            engine("theme-on", "example.look", "sea", check=0)
            self.put("a", "--latest")
            engine("uninstall", "example.ext", "--purge", check=0)
            self.shows("a")
            self.put(None)
            self.assertEqual(layout(image=self.sea), read(LAYOUT))
            engine("theme-off", check=0)
            self.assertEqual(self.first.replace("old.png", "mine.png"), read(LAYOUT), "확장을 깐 뒤에 사람이 고른 것이 남는다")
        shutil.rmtree(STATE + "/engine/replaced", ignore_errors=True)

    def test_desktop_that_never_ran(self):
        up = dict(POCKETOP_DESKTOP_UP="1", XDG_RUNTIME_DIR="/tmp/session")
        os.makedirs("/tmp/session", exist_ok=True)
        write("/tmp/session/pocketop-session-bus", "unix:path=/tmp/session/none\n")
        for order in (("theme", "wall"), ("wall", "theme")):
            with self.subTest(order):
                os.unlink(LAYOUT)
                for x in order:
                    if x == "theme":
                        engine("theme-on", "example.look", "sea", check=0)
                    else:
                        self.put("a", "--latest")
                        self.put("b")
                self.assertFalse(os.path.exists(LAYOUT))
                write(LAYOUT, self.first)
                engine("theme-wallpaper", env=up, check=0)
                if order[-1] == "wall":
                    self.shows("b")
                    self.put(None)
                self.assertEqual(layout(image=self.sea), read(LAYOUT))
                engine("theme-off", check=0)
                self.put(None)
                self.assertEqual(self.first, read(LAYOUT))

    def test_interrupted(self):
        for point in ("wallpaper", "wallpaper-swap", "wallpaper-down"):
            for then in ("다시", "지움"):
                with self.subTest(point, then=then):
                    write(LAYOUT, self.first)
                    if point != "wallpaper":
                        self.put("a", "--latest")
                    args = {"wallpaper": ("a", "--latest"), "wallpaper-swap": ("b",), "wallpaper-down": (None,)}[point]
                    self.put(*args, env=dict(POCKETOP_ENGINE_DIE_AT=point), check=137)
                    if then == "다시":
                        self.put(*args)
                        if args[0]:
                            self.shows(args[0])
                        self.put(None)
                    else:
                        engine("uninstall", "example.wall", "--purge", check=0)
                        self.add("example.wall")
                    self.assertEqual(self.first, read(LAYOUT))

    def test_only_its_own_pictures(self):
        write("/tmp/x.jpg", "x")
        for path in ("/tmp/x.jpg", self.PICTURES % "example.other" + "a.jpg", self.PICTURES % "example.wall" + "../../../../example.other/images/picture/a.jpg", self.PICTURES % "example.wall" + "none.jpg"):
            with self.subTest(path):
                self.assertEqual("bad-name", engine("wallpaper", "example.wall", path, "--latest", check=2)[1]["error"]["code"])
        self.assertEqual("not-installed", engine("wallpaper", "example.none", "/tmp/x.jpg", check=2)[1]["error"]["code"])
        self.assertEqual("usage", engine("wallpaper", "example.wall", self.PICTURES % "example.wall" + "a.jpg", "--first", check=2)[1]["error"]["code"])
        self.assertEqual(self.first, read(LAYOUT))
        os.unlink("/tmp/x.jpg")


class SessionTest(EngineBase):
    def test_scripts_reach_the_desktop(self):
        """앱은 데스크탑 세션 밖에서 엔진을 부른다: 떠 있는 데스크탑의 D-Bus 주소는 엔진이 찾아 준다"""
        os.makedirs("/tmp/session", exist_ok=True)
        write("/tmp/session/pocketop-session-bus", "unix:path=/tmp/session/bus,guid=1\n")
        say = 'echo "${DBUS_SESSION_BUS_ADDRESS:-none}" >> /tmp/said'
        b = themed(themes={"light": (say, say, [])}, scripts=dict(install=say, reload=say, uninstall=say))
        for up, bus in (("1", "unix:path=/tmp/session/bus,guid=1"), ("0", "none")):
            with self.subTest(POCKETOP_DESKTOP_UP=up):
                write("/tmp/said", "")
                env = dict(POCKETOP_DESKTOP_UP=up, XDG_RUNTIME_DIR="/tmp/session")
                for args in (("install", b), ("theme-on", "example.look", "light"), ("theme-off",), ("uninstall", "example.look", "--purge")):
                    engine(*args, env=env, check=0)
                self.assertEqual([bus] * 6, read("/tmp/said").split())
        self.same()
