#!/usr/bin/python3
"""확장 엔진의 배경화면 시험 (규격 3.8 의 desktop, ADR-0060). 부르는 법과 틀은 ext_engine_test.py 와 같다.
모든 시험의 끝은 같다: 거두고 확장을 지우면 파일(경로·내용)이 시험 전과 같은가.
여기에는 KDE 가 없다: 배경화면은 데스크탑이 꺼져 있을 때의 길(파일)만 본다."""
import os
import shutil

from ext_engine_test import HOME, STATE, EngineBase, bundle, engine, read


def write(path, text):
    with open(path, "w") as f:
        f.write(text)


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


class ExtensionWallpaperTest(EngineBase):
    """확장의 설정에서 고른 그림 (규격 3.8 의 desktop, ADR-0060)"""
    PICTURES = HOME + "/.config/pocketop/ext/%s/images/picture/"

    def setUp(self):
        self.addCleanup(lambda: os.path.exists(LAYOUT) and os.unlink(LAYOUT))
        self.first = layout(image="file:///old.png")
        write(LAYOUT, self.first)
        for e in ("example.wall", "example.other"):
            self.add(e)

    def tearDown(self):
        self.gone()
        shutil.rmtree(HOME + "/.config/pocketop/ext/_app", ignore_errors=True)
        self.same()

    def gone(self):
        for e in ("example.wall", "example.other"):
            if [x for x in engine("list", check=0)[1]["result"]["extensions"] if x["id"] == e]:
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
        self.put("a", "--latest", ext="_app")
        self.shows("a", ext="_app")
        self.put("b", "--latest", ext="_app")
        self.shows("b", ext="_app")
        engine("uninstall", "example.wall", "--purge", check=0)
        self.add("example.wall")
        self.shows("b", ext="_app")
        self.put(None, ext="_app")
        self.assertEqual(self.first, read(LAYOUT), "지운 확장의 것은 함께 거둬졌다")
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
        with self.subTest("그 확장 위에 그림을 걸었다: 지워도 그림은 남고, 거두면 밑의 것이 나온다"):
            engine("install", dock, check=0)
            write(LAYOUT, read(LAYOUT).replace("file:///old.png", "file:///mine.png"))
            self.put("a", "--latest")
            engine("uninstall", "example.ext", "--purge", check=0)
            self.shows("a")
            self.put(None)
            self.assertEqual(self.first.replace("old.png", "mine.png"), read(LAYOUT), "확장을 깐 뒤에 사람이 고른 것이 남는다")
        shutil.rmtree(STATE + "/engine/replaced", ignore_errors=True)

    def test_desktop_that_never_ran(self):
        up = dict(POCKETOP_DESKTOP_UP="1", XDG_RUNTIME_DIR="/tmp/session")
        os.makedirs("/tmp/session", exist_ok=True)
        write("/tmp/session/pocketop-session-bus", "unix:path=/tmp/session/none\n")
        os.unlink(LAYOUT)
        self.put("a", "--latest")
        self.put("a", "--latest", ext="example.other")
        self.put("b")
        self.assertFalse(os.path.exists(LAYOUT))
        write(LAYOUT, self.first)
        engine("desktop-up", env=up, check=0)
        self.shows("b")   # 데스크탑이 없는 동안 바꾼 것은 다시 맨 위로 건다
        self.put(None)
        self.shows("a", ext="example.other")
        self.put(None, ext="example.other")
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
        b = bundle("example.look", scripts=dict(install=say, reload=say, uninstall=say))
        for up, bus in (("1", "unix:path=/tmp/session/bus,guid=1"), ("0", "none")):
            with self.subTest(POCKETOP_DESKTOP_UP=up):
                write("/tmp/said", "")
                env = dict(POCKETOP_DESKTOP_UP=up, XDG_RUNTIME_DIR="/tmp/session")
                for args in (("install", b), ("uninstall", "example.look", "--purge")):
                    engine(*args, env=env, check=0)
                self.assertEqual([bus] * 4, read("/tmp/said").split())
        self.same()
