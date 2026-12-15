"""확장 엔진: 홈을 남기고 우분투만 새로 깐 뒤의 시험 (#35, #167, 규격 5.4, ADR-0052). ext_engine_test.py 와 같은 컨테이너에서 이어 돈다.

기록은 홈에 있어 남고, 설치 폴더·패키지·홈 밖의 파일은 없다. 다시 깔면 처음부터 깐 것과 같고, 지우면 새 우분투와 홈의 처음 모습으로 돌아가야 한다.
"""
import json
import os
import shutil

from ext_engine_test import HOME, STATE, EngineBase, block, bundle, codes, engine, load, read, sh
from ext_engine_update_test import BASHRC, BASHRC_TEXT, PLASMA, PLASMA_TEXT, PUT_BLOCK, die_in_script, digest, killed, listed, put

SETTLED = "/var/lib/pocketop/ext-engine"
ETC, OWN, MINE = "/etc/pkt-fresh.conf", "/usr/local/share/pkt-fresh", HOME + "/.config/t-fresh.conf"


def ext(ext_id="t-fresh", more="", **manifest):
    """홈의 줄 묶음·통째 바꿈·제 파일, 홈 밖의 통째 바꿈·제 폴더, 패키지, 명령"""
    files = [dict(path="~/.bashrc", mode="block"), dict(path="~/.config/plasmarc", mode="restore"), dict(path="~/.config/t-fresh.conf"),
             dict(path=ETC, mode="restore"), dict(path=OWN + "/")]
    script = PUT_BLOCK + ("put_block ~/.bashrc %s new\necho ours > ~/.config/plasmarc\n[ -e ~/.config/t-fresh.conf ] || echo first > ~/.config/t-fresh.conf\n"
                          "echo ours > %s\nmkdir -p %s\necho x > %s/x\n" % (ext_id, ETC, OWN, OWN)) + more
    return bundle(ext_id, files=files, scripts={"install": script}, cmds=["t-fresh-cmd"],
                  permissions=dict(apt=["pkt-solo"]), **manifest)


class FreshUbuntuTest(EngineBase):
    def setUp(self):
        put(ETC, "old ubuntu\n")

    def tearDown(self):
        if os.path.exists(ETC):
            os.unlink(ETC)
        self.same()

    def fresh(self):
        """우분투 '다시 설치' (홈 유지): 엔진을 거치지 않고 홈 밖을 처음 모습으로. 패키지는 base 에 든 것만 남는다"""
        sh("DEBIAN_FRONTEND=noninteractive apt-get purge -y pkt-solo || true")
        for p in ("/opt/pocketop", OWN):
            shutil.rmtree(p, ignore_errors=True)
        for p in (SETTLED, "/etc/apt/apt.conf.d/72pocketop-ext"):
            if os.path.exists(p):
                os.unlink(p)
        put(ETC, "new ubuntu\n")

    def home_is_first(self):
        self.assertEqual((BASHRC_TEXT, PLASMA_TEXT), (read(BASHRC), read(PLASMA)))
        self.assertFalse(os.path.exists(MINE))

    def test_again_then_remove(self):
        b = ext()
        engine("install", b, check=0)
        self.fresh()
        self.assertEqual(["1.0.0"], list(listed().values()), "기록은 홈에 남아 있다")
        res = engine("install", b, "--digest", digest(b), "--again", check=0)[1]["result"]
        self.assertEqual(["pkt-solo"], [p for p in res["packages"] if p == "pkt-solo"])
        self.assertTrue(self.installed("pkt-solo"))
        self.assertEqual(("ours\n", "ours\n", BASHRC_TEXT + block("t-fresh", "new")), (read(ETC), read(PLASMA), read(BASHRC)))
        self.assertTrue(sh("/opt/pocketop/bin/t-fresh-cmd").startswith("t-fresh /opt/pocketop/ext/t-fresh/"))
        engine("uninstall", "t-fresh", "--purge", check=0)
        self.home_is_first()
        self.assertEqual("new ubuntu\n", read(ETC), "홈 밖은 새 우분투의 것이 '설치 전' 이다")
        self.assertFalse(self.installed("pkt-solo"))

    def test_remove_without_again(self):
        """다시 깔지 않고 지운다: 새 우분투의 것은 하나도 건드리지 않고 홈만 처음으로"""
        engine("install", ext(), check=0)
        self.fresh()
        put(OWN + "/x", "x\n")   # 새 우분투에 원래 든 같은 이름의 파일
        sh("apt-get install -y pkt-solo; apt-mark auto pkt-solo")   # 새 우분투에 원래 든 패키지
        engine("uninstall", "t-fresh", "--purge", check=0)
        self.home_is_first()
        self.assertEqual(("new ubuntu\n", "x\n"), (read(ETC), read(OWN + "/x")))
        self.assertTrue(self.installed("pkt-solo"))
        sh("apt-get purge -y pkt-solo")
        shutil.rmtree(OWN)

    def test_home_edits_stay(self):
        """홈의 파일을 그 사이에 사람이 고쳤으면 덮지 않는 규칙은 그대로다"""
        b = ext()
        engine("install", b, check=0)
        put(MINE, "edited\n")
        put(BASHRC, "alias mine=1\n", "a")
        self.fresh()
        engine("install", b, "--again", check=0)
        self.assertEqual("edited\n", read(MINE))
        out = engine("uninstall", "t-fresh", "--purge", check=0)[1]["result"]
        self.assertEqual([MINE], [k["path"] for k in out["kept"]])
        self.assertEqual(BASHRC_TEXT + "alias mine=1\n", read(BASHRC))
        put(BASHRC, BASHRC_TEXT)
        os.unlink(MINE)
        left = load(STATE + "/engine/leftovers.json")
        left.pop("t-fresh", None)
        put(STATE + "/engine/leftovers.json", json.dumps(left))

    def test_only_files_changed_now_are_told(self):
        """결과의 touched 는 이번 설치가 고친 것이다: 옛 우분투 때 고쳤고 이번에는 그대로인 홈의 파일을 또 알리지 않는다. 지울 때는 알린다"""
        once = "grep -q pkt-once ~/.profile || echo '# pkt-once' >> ~/.profile\n"
        profile, kept = HOME + "/.profile", HOME + "/.config/t-fresh-keep"
        had = read(profile) if os.path.exists(profile) else None
        put(profile, "# profile\n")
        put(kept, "mine\n")
        other = bundle("t-keeps", files=[dict(path="~/.config/t-fresh-keep", mode="keep")], scripts={"install": "echo theirs > ~/.config/t-fresh-keep"})

        def again(b):
            self.fresh()
            for x in (b, other):
                res = engine("install", x, "--again", check=0)[1]["result"]
                yield res["touched"], res["undeclaredFiles"]
        try:
            self.assertEqual([profile], engine("install", ext(more=once), check=0)[1]["result"]["touched"])
            engine("install", other, check=0)
            stamp = os.stat(profile).st_ctime_ns
            self.assertEqual([([], []), ([], [])], list(again(ext(more=once))))
            self.assertEqual(stamp, os.stat(profile).st_ctime_ns, "이 시험의 전제: 다시 깔 때 쓰지 않았다")
            # 새 판으로 올릴 때도 같다
            self.assertEqual([], engine("install", ext(more=once, version="1.1.0"), check=0)[1]["result"]["touched"])
            # 이번에 정말 고치면 전처럼 알린다. 된 것으로 적은 바로 뒤에 끊겨 recover 가 마무리해도 같다
            write = "echo '# more' >> ~/.profile\n"
            self.assertEqual([([profile], []), ([], [])], list(again(ext(more=write, version="1.1.0"))))
            engine("install", ext(more=write, version="1.2.0"), env=dict(POCKETOP_ENGINE_DIE_AT="flipped"))
            self.assertEqual([[profile]], [r["touched"] for r in engine("recover", check=0)[1]["result"]["recovered"]])
            engine("install", ext(more=once, version="1.3.0"), check=0)
            self.assertEqual([profile], engine("uninstall", "t-fresh", "--purge", check=0)[1]["result"]["touched"], "되돌리지 못한 것이라 지울 때는 알린다")
            engine("uninstall", "t-keeps", "--purge", check=0)
            self.home_is_first()
        finally:
            os.unlink(kept)
            os.unlink(profile)
            if had is not None:
                put(profile, had)

    def test_failed_again_keeps_the_record(self):
        good = ext()
        engine("install", good, check=0)
        self.fresh()
        bad = ext(more="exit 7\n")
        self.assertEqual("script-failed", engine("install", bad, "--again", check=1)[1]["error"]["code"])
        self.assertEqual({"t-fresh": "1.0.0"}, listed())
        self.assertEqual(("new ubuntu\n", False, False), (read(ETC), os.path.exists(OWN), os.path.exists("/opt/pocketop")))
        self.assertEqual("ours\n", read(PLASMA), "홈은 하기 전 그대로")
        engine("install", good, "--again", check=0)
        engine("uninstall", "t-fresh", "--purge", check=0)
        self.home_is_first()

    def test_interrupted_before_the_new_ubuntu(self):
        """까는 중에 끊긴 채로 우분투를 새로 깔았다: 옛 패키지 목록을 믿고 새 우분투의 패키지를 지우면 안 된다"""
        b = die_in_script(ext())
        killed("install", b)
        self.fresh()
        sh("apt-get install -y pkt-solo; apt-mark auto pkt-solo")
        out = engine("recover", check=0)[1]["result"]["recovered"]
        self.assertEqual(["rolled-back"], [r["now"] for r in out])
        self.assertTrue(self.installed("pkt-solo"))
        self.home_is_first()
        self.assertEqual("new ubuntu\n", read(ETC))
        sh("apt-get purge -y pkt-solo")

    def test_ubuntu_from_before_the_mark(self):
        """표시를 남기지 않던 엔진이 깐 우분투: 설치 폴더가 있으면 새 우분투가 아니다"""
        engine("install", ext(), check=0)
        before = load(STATE + "/engine/records/t-fresh.json")
        os.unlink(SETTLED)
        engine("recover", check=0)
        self.assertEqual(before, load(STATE + "/engine/records/t-fresh.json"))
        engine("uninstall", "t-fresh", "--purge", check=0)
        self.assertEqual("old ubuntu\n", read(ETC))

    def test_ledger_without_extensions_is_not_believed(self):
        """확장을 다 지웠지만 주인 없는 패키지가 장부에 남은 채로 우분투를 새로 깔았다: 새 우분투에 같은 이름으로 있는 것은 엔진의 것이 아니다"""
        self.fresh()
        put(BOOK, json.dumps(dict(packages={"pkt-solo": []}, keepConfig=[])))
        sh("apt-get install -y pkt-solo; apt-mark auto pkt-solo")   # 새 우분투에 원래 든 패키지
        engine("install", bundle("t-any"), check=0)
        engine("uninstall", "t-any", "--purge", check=0)
        self.assertTrue(self.installed("pkt-solo"))
        sh("apt-get purge -y pkt-solo")


BOOK, POCKETOP = STATE + "/engine/packages.json", "/var/lib/pocketop"
PACK_LIST = "/usr/local/share/pocketop/desktop-pack.list"
MARKS = tuple(POCKETOP + "/" + n for n in ("status.before-desktop", "desktop-packages", "desktop-installed"))
NAMES = POCKETOP + "/desktop-pack-names"


class DesktopAfterTest(EngineBase):
    """터미널 확장(t-term)을 먼저 깔고 데스크탑을 나중에 깐 우분투 (#167). 데스크탑 팩은 먼저 있던 pkt-lib 와 pkt-clip 을 제 것으로 적지 않고,
    pocketop-desktop-install 은 kwin 을 묶어(hold) 둔다. pkt-lib 는 kwin 이 기대고, pkt-clip 은 아무도 기대지 않는 데스크탑의 것이다"""
    def setUp(self):
        self.term = bundle("t-term", permissions=dict(apt=["pkt-term", "pkt-clip"]))
        self.office = bundle("t-office", permissions=dict(apt=["pkt-app"]))
        engine("install", self.term, check=0)
        self.desktop("pkt-kwin")

    def tearDown(self):
        for ext_id in listed():
            engine("uninstall", ext_id, "--purge", check=0)
        self.no_desktop()
        # 데스크탑이 없어졌으니 그것 때문에 남긴 것도 다음 제거 때 치워진다
        engine("install", bundle("t-any"), check=0)
        engine("uninstall", "t-any", "--purge", check=0)
        self.same()

    def desktop(self, *added):
        """pocketop-desktop-install 이 하는 일 가운데 엔진이 보는 것. added: 팩이 더한 이름"""
        put(MARKS[0], read("/var/lib/dpkg/status"))
        put(MARKS[1], "".join(n + "\n" for n in added))
        put(MARKS[2], "pack=test-desktop\nlook=ubuntu\nkde=test-desktop\n")
        put(PACK_LIST, "# test-desktop\npkt-clip\npkt-kwin\npkt-lib\n")
        sh(["apt-get", "install", "-y", "--no-install-recommends", *added])
        sh("apt-mark hold pkt-kwin")

    def no_desktop(self):
        """pocketop-desktop-remove 가 하는 일"""
        sh("apt-mark unhold pkt-kwin; apt-get purge -y pkt-kwin")
        for p in (*MARKS, NAMES, PACK_LIST):
            if os.path.exists(p):
                os.unlink(p)
        if os.path.isdir(os.path.dirname(PACK_LIST)) and not os.listdir(os.path.dirname(PACK_LIST)):
            os.rmdir(os.path.dirname(PACK_LIST))

    def here(self, *names):
        """깔려 있는 것 (묶어 둔 것은 dpkg 의 상태가 'ii' 가 아니라 'hi' 다)"""
        return [n for n in names if self.status(n)[1:2] == "i"]

    def test_the_desktop_keeps_its_packages(self):
        out = engine("uninstall", "t-term", "--purge", check=0)[1]["result"]
        self.assertEqual(["pkt-clip", "pkt-kwin", "pkt-lib"], self.here("pkt-clip", "pkt-kwin", "pkt-lib", "pkt-term"))
        # 청한 것이 남으면 까닭과 함께 알리고, 딸려 온 데스크탑의 것은 알리지 않는다
        self.assertEqual([dict(code="package-left", name="pkt-clip", why="desktop")], out["notes"])

    def test_another_extension_goes_whole(self):
        """노트20 에서 본 것: t-term 을 지웠다 다시 깔면 딸려 온 것의 주인이 비고, 그 뒤로는 다른 확장의 패키지가 지워지지 않았다"""
        engine("uninstall", "t-term", "--purge", check=0)
        engine("install", self.term, check=0)
        self.assertEqual({"pkt-clip": ["t-term"], "pkt-lib": [], "pkt-term": ["t-term"]}, load(BOOK)["packages"], "딸려 온 데스크탑의 것은 주인이 없다")
        engine("install", self.office, check=0)
        out = engine("uninstall", "t-office", "--purge", check=0)[1]["result"]
        self.assertEqual([], out["notes"])
        self.assertEqual(["pkt-clip", "pkt-lib", "pkt-term"], self.here("pkt-app", "pkt-clip", "pkt-lib", "pkt-term"))

    def test_update_keeps_the_owner(self):
        """옛 엔진은 확장을 올리면 딸려 온 것을 모두 주인 없는 것으로 만들었다"""
        new = bundle("t-term", version="1.1.0", permissions=dict(apt=["pkt-term"]))
        out = engine("install", new, check=0)[1]["result"]
        self.assertEqual([], codes(out))
        self.assertEqual({"pkt-clip": ["t-term"], "pkt-lib": ["t-term"], "pkt-term": ["t-term"]}, load(BOOK)["packages"])
        self.assertEqual(["pkt-clip", "pkt-lib", "pkt-term"], self.here("pkt-clip", "pkt-lib", "pkt-term"))

    def test_ledger_an_old_engine_left(self):
        """옛 앱이 이렇게 만들어 둔 장부: 주인이 빈 것이 많고, 지우다 만 확장의 것(pkt-solo)도 있다. 새 엔진은 우분투를 다시 깔지 않아도 제대로 지운다"""
        engine("install", self.office, check=0)
        sh("apt-get install -y pkt-solo; apt-mark auto pkt-solo")
        rec = load(STATE + "/engine/records/t-term.json")
        put(STATE + "/engine/records/t-term.json", json.dumps(dict(rec, packages=["pkt-term"])))
        put(BOOK, json.dumps(dict(packages={"pkt-app": ["t-office"], "pkt-clip": [], "pkt-lib": [], "pkt-solo": [], "pkt-term": ["t-term"]}, keepConfig=[])))
        out = engine("uninstall", "t-office", "--purge", check=0)[1]["result"]
        self.assertEqual([], out["notes"])
        self.assertEqual(["pkt-clip", "pkt-lib", "pkt-term"], self.here("pkt-app", "pkt-clip", "pkt-lib", "pkt-solo", "pkt-term"))

    def test_again_takes_back_what_was_left(self):
        """옛 엔진이 지우지 못해 주인 없이 남은 것은 다시 깔면 그 확장의 것이 된다. 데스크탑의 것과 그것이 끌고 온 것은 아니다"""
        more = bundle("t-more", permissions=dict(apt=["pkt-pre", "pkt-app"]))
        engine("install", more, check=0)
        engine("uninstall", "t-more", "--purge", check=0)
        sh("apt-get install -y pkt-gives; apt-mark auto pkt-gives")
        put(BOOK, json.dumps(dict(packages={"pkt-clip": ["t-term"], "pkt-gives": [], "pkt-lib": [], "pkt-term": ["t-term"]}, keepConfig=[])))
        engine("install", more, check=0)
        self.assertEqual({"pkt-app": ["t-more"], "pkt-clip": ["t-term"], "pkt-gives": ["t-more"], "pkt-lib": [], "pkt-pre": ["t-more"], "pkt-term": ["t-term"]},
                         load(BOOK)["packages"])
        out = engine("uninstall", "t-more", "--purge", check=0)[1]["result"]
        self.assertEqual([], out["notes"])
        self.assertEqual(["pkt-lib"], self.here("pkt-app", "pkt-gives", "pkt-lib", "pkt-pre"))

    def test_unknown_desktop_keeps_all(self):
        """팩의 목록이 없거나 깔린 팩의 것이 아니다: 데스크탑보다 먼저 있던 것은 모두 남긴다. 나중에 깐 확장의 것은 지운다"""
        for why, path, text in (("다른 팩", MARKS[2], "pack=test-desktop\nkde=older-desktop\n"), ("표시가 없음", MARKS[2], None), ("옛 꼴의 표시", MARKS[2], "test-desktop\n"),
                                ("빈 목록", PACK_LIST, "# test-desktop\n"), ("목록이 없음", PACK_LIST, None),
                                ("먼저 있던 것을 모름", MARKS[0], None), ("팩이 더한 것을 모름", MARKS[1], None)):
            with self.subTest(why):
                was = read(path)
                engine("install", self.office, check=0)
                if text is None:
                    os.unlink(path)
                else:
                    put(path, text)
                engine("uninstall", "t-term", "--purge", check=0)
                self.assertEqual(["pkt-clip", "pkt-lib", "pkt-term"], self.here("pkt-clip", "pkt-lib", "pkt-term"))
                engine("uninstall", "t-office", "--purge", check=0)
                self.assertEqual(path in MARKS[:2], self.installed("pkt-app"), "무엇이 데스크탑의 것인지 하나도 모르면 이것도 남긴다")
                put(path, was)
                engine("install", self.term, check=0)
                self.assertEqual(["t-term"], load(BOOK)["packages"]["pkt-term"])

    def test_names_from_the_pack_itself(self):
        """합칠 때 팩에서 적은 이름이 있으면 그것을 본다: 앱이 싣는 목록이 이 팩의 것이 아니거나 이름이 빠져 있어도 된다"""
        put(NAMES, "pkt-clip\npkt-kwin\npkt-lib\n")
        put(PACK_LIST, "# test-desktop\npkt-kwin\n")
        put(MARKS[2], "pack=newer-desktop\nkde=newer-desktop\n")
        engine("uninstall", "t-term", "--purge", check=0)
        self.assertEqual(["pkt-clip", "pkt-lib"], self.here("pkt-clip", "pkt-lib", "pkt-term"))

    def test_what_a_persons_program_recommends_stays(self):
        """사람이 나중에 깐 프로그램이 추천하는 것 (그 프로그램이 기대는 라이브러리의 추천도). 데스크탑(pkt-kwin)과 다른 확장(pkt-term)이 추천하는 것은 지운다"""
        more = bundle("t-more", permissions=dict(apt=["pkt-app", "pkt-other", "pkt-solo"]))
        engine("install", more, check=0)
        sh("apt-get install -y pkt-fan")
        out = engine("uninstall", "t-more", "--purge", check=0)[1]["result"]
        self.assertEqual([dict(code="package-left", name="pkt-app", why="recommended")], out["notes"])
        self.assertEqual(["pkt-app", "pkt-fan", "pkt-lib"], self.here("pkt-app", "pkt-fan", "pkt-lib", "pkt-other", "pkt-solo"))
        sh("apt-get purge -y pkt-fan pkt-fan-lib")
        engine("install", self.office, check=0)   # 그 프로그램이 없어지면 다음 제거가 치운다
        engine("uninstall", "t-office", "--purge", check=0)
        self.assertEqual([], self.here("pkt-app"))

    def test_rollback_and_recommended(self):
        """되돌리기: 전부터 있던 프로그램의 추천은 남길 까닭이 아니다 (깔기 전으로 돌아간다). 끊긴 사이에 깐 프로그램의 추천은 남긴다"""
        files = dict(permissions=dict(apt=["pkt-app"]))
        sh("apt-get install -y --no-install-recommends pkt-fan")
        engine("install", bundle("t-cut", scripts={"install": "exit 7"}, **files), check=1)
        self.assertEqual([], self.here("pkt-app"))
        killed("install", die_in_script(bundle("t-cut", scripts={"install": "true"}, **files)))
        engine("recover", check=0)
        self.assertEqual([], self.here("pkt-app"))
        sh("apt-get purge -y pkt-fan pkt-fan-lib")
        killed("install", die_in_script(bundle("t-cut", scripts={"install": "true"}, **files)))
        sh("apt-get install -y pkt-fan")
        engine("recover", check=0)
        self.assertEqual(["pkt-app", "pkt-fan"], self.here("pkt-app", "pkt-fan"))
        self.assertEqual([], load(BOOK)["packages"]["pkt-app"], "다음 제거 때 다시 볼 것으로 장부에 남는다")
        sh("apt-get purge -y pkt-fan pkt-fan-lib pkt-app")

    def test_unreadable_marks_keep_all(self):
        """표시나 목록이 있는데 읽지 못한다 (폴더가 되어 있음): 데스크탑이 없는 것으로 알고 지우지 않는다"""
        for path in (*MARKS, PACK_LIST):
            with self.subTest(path):
                was = read(path)
                os.unlink(path)
                os.mkdir(path)
                engine("uninstall", "t-term", "--purge", check=0)
                self.assertEqual(["pkt-clip", "pkt-lib", "pkt-term"], self.here("pkt-clip", "pkt-lib", "pkt-term"))
                os.rmdir(path)
                put(path, was)
                engine("install", self.term, check=0)

    def test_what_a_person_took_stays(self):
        """주인이 빈 것을 사람이 제 것으로 했다 (apt install, apt-mark manual): 다시 깔아도 확장의 것이 되지 않고, 지워도 남는다"""
        engine("uninstall", "t-term", "--purge", check=0)
        self.no_desktop()
        self.assertEqual({"pkt-clip": [], "pkt-lib": []}, load(BOOK)["packages"])
        sh("apt-mark manual pkt-lib; apt-get install -y pkt-clip")
        engine("install", self.term, check=0)
        self.assertEqual([], load(BOOK)["packages"]["pkt-lib"])
        self.assertIn("pkt-lib", sh("apt-mark showmanual").split())
        engine("uninstall", "t-term", "--purge", check=0)
        self.assertEqual(["pkt-clip", "pkt-lib"], self.here("pkt-clip", "pkt-lib", "pkt-term"))
        sh("apt-get purge -y pkt-clip pkt-lib")

    def test_what_a_person_uses_stays(self):
        """사람이 깐 것, 사람이 묶어 둔 것, 사람이 깐 프로그램이 기대는 것: 둘 가운데 하나면 되는 의존, 가상 패키지, Pre-Depends"""
        put("/tmp/pkt-account", "")
        engine("install", bundle("t-more", permissions=dict(apt=["pkt-solo", "pkt-app", "pkt-account", "pkt-gives"])), check=0)
        sh("apt-get install -y pkt-app pkt-pre; apt-mark hold pkt-account")
        sh("dpkg --purge pkt-clip; apt-get install -y pkt-either")
        out = engine("uninstall", "t-more", "--purge", check=0)[1]["result"]
        self.assertEqual({"pkt-account": "held", "pkt-app": "user-installed", "pkt-gives": "needed", "pkt-solo": "needed"}, {n["name"]: n["why"] for n in out["notes"]})
        names = ("pkt-account", "pkt-app", "pkt-either", "pkt-gives", "pkt-lib", "pkt-pre", "pkt-solo")
        self.assertEqual(list(names), self.here(*names))
        sh("apt-mark unhold pkt-account; apt-get purge -y pkt-either pkt-app pkt-pre")
        os.unlink("/tmp/pkt-account")

    def test_desktop_between_a_crash_and_the_recovery(self):
        """까는 중에 끊기고, 되돌리기 전에 데스크탑이 깔렸다: 청한 이름이어도 누가 깔았는지 모르니 남긴다"""
        engine("uninstall", "t-term", "--purge", check=0)
        self.no_desktop()
        sh("apt-get purge -y pkt-clip pkt-lib")
        b = die_in_script(bundle("t-cut", permissions=dict(apt=["pkt-solo"], scriptPackages=["pkt-clip"]), scripts={"install": "true"}))
        killed("install", b)
        self.desktop("pkt-clip", "pkt-kwin")
        engine("recover", check=0)
        self.assertEqual(["pkt-clip", "pkt-kwin", "pkt-lib", "pkt-solo"], self.here("pkt-clip", "pkt-kwin", "pkt-lib", "pkt-solo"))
        self.no_desktop()
        sh("apt-get purge -y pkt-clip pkt-lib pkt-solo")
        # 청한 이름이 팩에는 없고 pocketop-desktop-install 이 따로 까는 것이다. 이 설치는 apt 를 부르기도 전에 끊겼다
        engine("install", bundle("t-cut", permissions=dict(apt=["pkt-solo"])), env=dict(POCKETOP_ENGINE_DIE_AT="recorded"))
        self.desktop("pkt-kwin")
        sh("apt-get install -y pkt-solo")
        engine("recover", check=0)
        self.assertEqual(["pkt-kwin", "pkt-lib", "pkt-solo"], self.here("pkt-kwin", "pkt-lib", "pkt-solo"))
        self.no_desktop()
        sh("apt-get purge -y pkt-lib pkt-solo")
