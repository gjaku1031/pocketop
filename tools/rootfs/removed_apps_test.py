#!/usr/bin/python3
"""guest/rootfs/usr/local/lib/pocketop/removed_apps.py 의 시험 (결정 104): 기본 데스크탑에 넣었는데 지금 없는 앱을 적고 apt 규칙을 쓰는지,
사람이 apt install 로 이름을 주면 푸는지, 팩에서 다시 풀린 파일을 걷는지. 임시 폴더의 작은 rootfs 로, 1초.
apt 가 규칙(Pin-Priority -1)을 어떻게 따르는지는 removed-apps-apt-test.sh (컨테이너).
사용법: python3 tools/rootfs/removed_apps_test.py"""
import importlib.util
import io
import os
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout

sys.dont_write_bytecode = True
HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("removed_apps", os.path.join(HERE, "../../guest/rootfs/usr/local/lib/pocketop/removed_apps.py"))
ra = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ra)


def pkg(name, status="install ok installed"):
    return "Package: %s\nStatus: %s\nArchitecture: arm64\nVersion: 1\n" % (name, status)


class RemovedAppsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = self.tmp.name
        self.put(ra.MARK, "pack=x\nlook=ubuntu\n")
        self.put(ra.APPS, "# ubuntu-r1-rc7-desktop\nkate\nfirefox\nelisa\nkmines\n")
        self.put(ra.PACK_NAMES, "kate\nfirefox\nelisa\nplasma-workspace\nkwin-wayland\nsnapd\nbluedevil\nlibfoo\n")
        # elisa 는 사람이 apt 로 지웠고(설정만 남음), kmines 는 이 팩에 없던 앱, libfoo 는 앱이 아니다
        self.status(pkg("plasma-workspace"), pkg("kwin-wayland"), pkg("kate"), pkg("firefox"),
                    pkg("elisa", "deinstall ok config-files"))
        self.lists(kate=["/usr", "/usr/bin", "/usr/bin/kate", "/usr/share/applications/org.kde.kate.desktop"],
                   firefox=["/usr/bin/firefox", "/usr/lib/firefox/firefox", "/usr/share/applications/firefox.desktop"])
        for p in ("usr/bin/kate", "usr/share/applications/org.kde.kate.desktop", "usr/bin/firefox",
                  "usr/lib/firefox/firefox", "usr/share/applications/firefox.desktop"):
            self.put(p, "x")

    def tearDown(self):
        self.tmp.cleanup()

    def put(self, rel, text):
        p = os.path.join(self.root, rel)
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "w", encoding="utf-8") as f:
            f.write(text)

    def get(self, rel):
        with open(os.path.join(self.root, rel), encoding="utf-8") as f:
            return f.read()

    def has(self, rel):
        return os.path.lexists(os.path.join(self.root, rel))

    def status(self, *blocks):
        self.put("var/lib/dpkg/status", "\n".join(blocks))

    def lists(self, info=ra.INFO, **files):
        for name, paths in files.items():
            self.put("%s/%s.list" % (info, name), "".join(p + "\n" for p in paths))

    def sync(self):
        with redirect_stdout(io.StringIO()):
            ra.sync(self.root)
        return ra.recorded(self.root)

    def test_없는_기본_앱과_돌지_않아_뺀_것을_적는다(self):
        self.assertEqual({"elisa", "snapd", "bluedevil"}, self.sync(), "kmines 는 팩에 없었고 libfoo 는 앱이 아니다")
        pin = self.get(ra.PIN)
        self.assertIn("Package: bluedevil elisa snapd\nPin: version *\nPin-Priority: -1\n", pin)

    def test_깔린_채_파일을_지운_앱도_적는다(self):
        # S24U 에서 사람이 /usr/lib/firefox·/usr/bin/firefox·firefox.desktop 을 지운 것
        for p in ("usr/bin/firefox", "usr/lib/firefox/firefox", "usr/share/applications/firefox.desktop"):
            os.remove(os.path.join(self.root, p))
        self.assertIn("firefox", self.sync())

    def test_실행_항목만_지운_앱은_지운_것이_아니다(self):
        os.remove(os.path.join(self.root, "usr/share/applications/firefox.desktop"))
        self.assertNotIn("firefox", self.sync(), "/usr/bin/firefox 가 남아 있다")

    def test_다시_깐_앱은_목록에서_뺀다(self):
        self.sync()
        self.status(pkg("plasma-workspace"), pkg("kwin-wayland"), pkg("kate"), pkg("firefox"), pkg("elisa"))
        self.lists(elisa=["/usr/bin/elisa"])
        self.put("usr/bin/elisa", "x")
        self.assertEqual({"snapd", "bluedevil"}, self.sync())
        self.assertIn("Package: bluedevil snapd\n", self.get(ra.PIN))

    def test_목록이_비면_규칙_파일을_지운다(self):
        self.put(ra.PACK_NAMES, "kate\nplasma-workspace\nkwin-wayland\n")
        self.put(ra.PIN, "old")
        self.assertEqual(set(), self.sync())
        self.assertFalse(self.has(ra.PIN))

    def test_데스크탑이_없거나_세션이_빠졌으면_아무것도_하지_않는다(self):
        os.remove(os.path.join(self.root, ra.MARK))
        self.assertEqual(set(), self.sync())
        self.put(ra.MARK, "pack=x\n")
        self.status(pkg("kwin-wayland"), pkg("kate"))   # 데스크탑째 지우다 끊긴 것: 지운 것을 가리지 않는다
        self.assertEqual(set(), self.sync())
        self.assertFalse(self.has(ra.PIN))

    def test_팩_이름을_적지_않던_예전_데스크탑은_싣고_온_목록을_쓴다(self):
        os.remove(os.path.join(self.root, ra.PACK_NAMES))
        self.put(ra.PACK_LIST, "# ubuntu-r1-rc7-desktop\nkate\nelisa\nplasma-workspace\n")
        self.assertEqual({"elisa"}, self.sync())

    def test_apt_install_로_이름을_주면_푼다(self):
        self.sync()
        with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
            ra.want(self.root, ["install", "-y", "-o", "snapd", "elisa=25.12", "bluedevil:arm64"])
        self.assertEqual({"snapd"}, ra.recorded(self.root), "-o 의 값은 이름이 아니다")
        self.assertIn("Package: snapd\n", self.get(ra.PIN))

    def test_install_이_아니면_풀지_않는다(self):
        self.sync()
        for argv in (["upgrade"], ["remove", "elisa"], ["-s", "purge", "snapd"], ["install", "elisa-", "./snapd.deb"]):
            with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
                ra.want(self.root, argv)
            self.assertEqual({"elisa", "snapd", "bluedevil"}, ra.recorded(self.root), argv)

    def test_이름_가르기(self):
        self.assertEqual({"a", "b", "c", "d"}, ra.asked(["-q", "reinstall", "a/noble", "b=1:2", "c:arm64", "d+", "-t", "x"]))
        self.assertEqual(set(), ra.asked(["-t", "install", "list"]), "-t 의 값은 명령이 아니다")

    def test_걷기는_다른_패키지의_것과_폴더를_남긴다(self):
        self.lists(info="var/lib/pocketop/pack/lists",
                   snapd=["/usr", "/usr/bin", "/usr/bin/snap", "/usr/lib/snapd", "/usr/lib/snapd/snapd", "/usr/bin/kate", "/etc/snap.conf"])
        for p in ("usr/bin/snap", "usr/lib/snapd/snapd", "etc/snap.conf"):
            self.put(p, "x")
        os.symlink("snapd", os.path.join(self.root, "usr/lib/snapd/link"))
        with open(os.path.join(self.root, "var/lib/pocketop/pack/lists/snapd.list"), "a") as f:
            f.write("/usr/lib/snapd/link\n")
        self.assertEqual(4, ra.drop(self.root, {"snapd"}, "var/lib/pocketop/pack/lists"))
        self.assertFalse(self.has("usr/lib/snapd"), "빈 폴더는 지운다")
        self.assertTrue(self.has("usr/bin/kate"), "kate 도 가진 파일")
        self.assertTrue(self.has("usr/bin"))

    def test_dpkg_가_아는_앱은_설정을_남긴다(self):
        self.lists(info="var/lib/pocketop/pack/lists", elisa=["/usr/bin/elisa", "/etc/xdg/elisarc"])
        self.put("usr/bin/elisa", "x")
        self.put("etc/xdg/elisarc", "x")
        ra.drop(self.root, {"elisa"}, "var/lib/pocketop/pack/lists", keep_etc=True)
        self.assertFalse(self.has("usr/bin/elisa"))
        self.assertTrue(self.has("etc/xdg/elisarc"))

    def test_관리_파일은_그_패키지_것만_지운다(self):
        for f in ("snapd.md5sums", "snapd:arm64.postinst", "snapd-glib.list", "python3.list", "python3.12.list"):
            self.put("%s/%s" % (ra.INFO, f), "")
        ra.drop_info(self.root, {"snapd", "python3"})
        self.assertEqual(["kate.list", "firefox.list", "python3.12.list", "snapd-glib.list"],
                         [f for f in ("kate.list", "firefox.list", "python3.12.list", "snapd-glib.list", "snapd.md5sums",
                                      "snapd:arm64.postinst", "python3.list") if self.has("%s/%s" % (ra.INFO, f))])


if __name__ == "__main__":
    unittest.main()
