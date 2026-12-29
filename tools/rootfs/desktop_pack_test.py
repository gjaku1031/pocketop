#!/usr/bin/python3
"""guest/rootfs/usr/local/lib/pocketop/desktop_pack.py 의 시험 (#230): 팩의 상태 파일을 공식 base 로 만든 rootfs 에 합치는 규칙.
임시 폴더에 작은 rootfs 를 지어 merge 를 돌린다. 네트워크·게스트 없이 1초 안. 사용법: python3 tools/rootfs/desktop_pack_test.py"""
import hashlib
import importlib.util
import io
import os
import shutil
import subprocess
import sys
import tarfile
import tempfile
import unittest

# guest/rootfs 아래에 __pycache__ 를 남기지 않는다 (그 폴더는 통째로 APK assets 가 된다)
sys.dont_write_bytecode = True
HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("desktop_pack", os.path.join(HERE, "../../guest/rootfs/usr/local/lib/pocketop/desktop_pack.py"))
dp = importlib.util.module_from_spec(spec)
spec.loader.exec_module(dp)


def pkg(name, ver, extra=""):
    return "Package: %s\nStatus: install ok installed\nArchitecture: arm64\nVersion: %s\n%s" % (name, ver, extra)


def status(*blocks):
    return "".join(b.rstrip("\n") + "\n\n" for b in blocks)


class Rootfs(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = self.tmp.name
        for d in ("var/lib/dpkg/triggers", "var/lib/pocketop/pack", "usr/share/droiddeck/desktop/originals/var/lib/dpkg", "etc"):
            os.makedirs(os.path.join(self.root, d))
        # 지금 rootfs (공식 base + 1단계): libc6 는 팩보다 새 판, openssh-client 는 1단계에서 깐 것
        self.put("var/lib/dpkg/status", status(pkg("libc6", "2.43-2ubuntu2.7"), pkg("openssh-client", "1:10.2p1-2ubuntu3.8")))
        self.put("var/lib/dpkg/diversions", "/usr/lib/aarch64-linux-gnu/libc.so.6\n/usr/lib/aarch64-linux-gnu/libc.so.6.distrib\n:\n")
        self.put("var/lib/dpkg/triggers/File", "/usr/share/man man-db\n")
        self.put("etc/passwd", "root:x:0:0:root:/root:/bin/bash\n_apt:x:42:65534::/nonexistent:/usr/sbin/nologin\n")
        self.put("etc/group", "root:x:0:\n")
        # DroidDeck 런타임(팩의 바탕): libc6 옛 판, libx11-6, droiddeck-runtime
        runtime = [pkg("libc6", "2.43-2ubuntu2.5"), pkg("libx11-6", "2:1.8.12-1"), pkg("droiddeck-runtime", "1.0")]
        self.put("usr/share/droiddeck/desktop/originals/var/lib/dpkg/status", status(*runtime))
        # 팩: 런타임 것 + 데스크탑이 더한 것
        self.put("var/lib/pocketop/pack/status", status(*runtime, pkg("kwin-wayland", "4:6.6.6-0ubuntu0.1+droiddeck1", "Depends: libx11-6\n"),
                                                    pkg("openssh-client", "1:10.2p1-2ubuntu3.6"), pkg("droiddeck-desktop", "1.0"),
                                                    pkg("vim-runtime", "2:9.1")))
        self.put("var/lib/pocketop/pack/diversions",
                 "/usr/bin/pkexec\n/usr/bin/pkexec.distrib\ndroiddeck-desktop\n"
                 "/usr/share/vim/vim91/doc/tags\n/usr/share/vim/vim91/doc/tags.vim-tiny\nvim-runtime\n"
                 "/usr/lib/os-release\n/usr/lib/os-release.distrib\ndroiddeck-runtime\n"
                 "/usr/lib/aarch64-linux-gnu/libc.so.6\n/somewhere/else\nother\n")
        self.put("var/lib/pocketop/pack/triggers-File", "/usr/share/man man-db\n/usr/share/mime shared-mime-info\n")
        self.put("var/lib/pocketop/pack/passwd", "root:x:0:0:root:/root:/bin/sh\npolkitd:x:983:983::/:/usr/sbin/nologin\n")
        self.put("var/lib/pocketop/pack/group", "root:x:0:\npolkitd:x:983:\n")

    def tearDown(self):
        self.tmp.cleanup()

    def put(self, rel, text):
        with open(os.path.join(self.root, rel), "w", encoding="utf-8") as f:
            f.write(text)

    def get(self, rel):
        with open(os.path.join(self.root, rel), encoding="utf-8") as f:
            return f.read()

    def merge(self):
        out = sys.stdout
        sys.stdout = open(os.devnull, "w")
        try:
            return dp.merge(self.root)
        finally:
            sys.stdout.close()
            sys.stdout = out


class MergeTest(Rootfs):
    def test_status_는_팩이_새로_넣은_패키지만_더한다(self):
        self.assertEqual(0, self.merge())
        got = dp.parse_status(os.path.join(self.root, "var/lib/dpkg/status"))
        names = {k[0]: v[0] for k, v in got.items()}
        self.assertEqual("4:6.6.6-0ubuntu0.1+droiddeck1", names["kwin-wayland"])
        self.assertEqual("2:9.1", names["vim-runtime"])
        self.assertEqual("2.43-2ubuntu2.7", names["libc6"], "지금 있는 패키지는 지금 판이 이긴다")
        self.assertEqual("1:10.2p1-2ubuntu3.8", names["openssh-client"], "1단계에서 깐 것도 (파일을 덮지 않았다)")
        self.assertNotIn("libx11-6", names, "런타임에만 있던 패키지는 파일이 팩에 없다: apt 가 깔게 둔다")
        self.assertNotIn("droiddeck-desktop", names)
        self.assertNotIn("droiddeck-runtime", names)
        self.assertIn("Depends: libx11-6", got[("kwin-wayland", "arm64")][1], "문단은 원문 그대로")

    def test_합치기_전_status_를_한_번만_남긴다(self):
        self.merge()
        before = self.get("var/lib/pocketop/status.before-desktop")
        self.assertNotIn("kwin-wayland", before)
        self.merge()
        self.assertEqual(before, self.get("var/lib/pocketop/status.before-desktop"))

    def test_diversion_은_더한_패키지와_droiddeck_desktop_것만(self):
        self.merge()
        div = dp.parse_diversions(self.get("var/lib/dpkg/diversions"))
        self.assertIn(("/usr/bin/pkexec", "/usr/bin/pkexec.distrib", "droiddeck-desktop"), div)
        self.assertIn(("/usr/share/vim/vim91/doc/tags", "/usr/share/vim/vim91/doc/tags.vim-tiny", "vim-runtime"), div)
        self.assertNotIn("/usr/lib/os-release", [d[0] for d in div], "런타임 패키지의 것은 파일이 팩에 없다")
        libc = [d for d in div if d[0] == "/usr/lib/aarch64-linux-gnu/libc.so.6"]
        self.assertEqual([("/usr/lib/aarch64-linux-gnu/libc.so.6", "/usr/lib/aarch64-linux-gnu/libc.so.6.distrib", ":")], libc, "우리 것을 지킨다 (ADR-0004)")

    def test_계정과_트리거는_없는_것만_더한다(self):
        self.merge()
        self.assertEqual("root:x:0:0:root:/root:/bin/bash\n_apt:x:42:65534::/nonexistent:/usr/sbin/nologin\npolkitd:x:983:983::/:/usr/sbin/nologin\n",
                         self.get("etc/passwd"))
        self.assertEqual("root:x:0:\npolkitd:x:983:\n", self.get("etc/group"))
        self.assertEqual("/usr/share/man man-db\n/usr/share/mime shared-mime-info\n", self.get("var/lib/dpkg/triggers/File"))

    def test_트리거는_아키텍처_표기만_다른_줄을_더하지_않는다(self):
        # dpkg 는 한 아키텍처뿐이면 트리거 파일을 ':arm64' 없이 다시 쓴다. 팩은 ':arm64' 를 붙여 적어,
        # 데스크탑 설치를 다시 돌리면 같은 관심이 두 줄이 되어 dpkg 가 'duplicate file trigger interest' 로 멈췄다 (#17 실기)
        self.put("var/lib/dpkg/triggers/File", "/usr/lib/gtk-2.0/2.10.0/immodules libgtk2.0-0t64/noawait\n")
        self.put("var/lib/pocketop/pack/triggers-File",
                 "/usr/lib/gtk-2.0/2.10.0/immodules libgtk2.0-0t64:arm64/noawait\n/usr/share/mime shared-mime-info\n")
        self.merge()
        self.assertEqual("/usr/lib/gtk-2.0/2.10.0/immodules libgtk2.0-0t64/noawait\n/usr/share/mime shared-mime-info\n",
                         self.get("var/lib/dpkg/triggers/File"))

    def test_트리거는_noawait_가_한쪽에만_있어도_같은_줄이다(self):
        # dpkg 는 (경로, 패키지)마다 관심 하나만 받는다: /noawait 유무가 달라도 겹침이다. 지금 rootfs 것을 남긴다
        self.put("var/lib/dpkg/triggers/File", "/usr/share/icons/hicolor libgtk-3-0t64\n")
        self.put("var/lib/pocketop/pack/triggers-File", "/usr/share/icons/hicolor libgtk-3-0t64:arm64/noawait\n")
        self.merge()
        self.assertEqual("/usr/share/icons/hicolor libgtk-3-0t64\n", self.get("var/lib/dpkg/triggers/File"))

    def test_트리거_await_형도_아키텍처_표기만_다르면_같은_줄이다(self):
        self.put("var/lib/dpkg/triggers/File", "/usr/share/mime shared-mime-info\n")
        self.put("var/lib/pocketop/pack/triggers-File", "/usr/share/mime shared-mime-info:arm64\n/usr/share/glib-2.0/schemas libglib2.0-0t64:arm64\n")
        self.merge()
        self.assertEqual("/usr/share/mime shared-mime-info\n/usr/share/glib-2.0/schemas libglib2.0-0t64:arm64\n",
                         self.get("var/lib/dpkg/triggers/File"))

    def test_이미_겹친_트리거_줄은_하나만_남긴다(self):
        self.put("var/lib/dpkg/triggers/File", "/usr/lib/gtk-2.0/2.10.0/immodules libgtk2.0-0t64/noawait\n"
                 "/usr/lib/gtk-2.0/2.10.0/immodules libgtk2.0-0t64:arm64/noawait\n")
        self.put("var/lib/pocketop/pack/triggers-File", "")
        self.merge()
        self.assertEqual("/usr/lib/gtk-2.0/2.10.0/immodules libgtk2.0-0t64/noawait\n", self.get("var/lib/dpkg/triggers/File"))

    def test_런타임_상태는_이번_팩에서_꺼낸_것을_쓴다(self):
        # 옛 판 팩의 originals/ 가 rootfs 에 남아 있어도 (다시 풀 때 덮지 않는다) 이번 팩의 런타임 상태로 가린다.
        # 새 런타임에 생긴 ibus 는 팩이 더한 것이 아니라 런타임 패키지다 (파일은 팩에 없다)
        self.put("var/lib/pocketop/pack/orig-status", status(pkg("libx11-6", "2:1.8.12-1"), pkg("ibus", "1.5.34")))
        self.put("var/lib/pocketop/pack/status", status(pkg("libx11-6", "2:1.8.12-1"), pkg("ibus", "1.5.34"), pkg("kwin-wayland", "4:6.6.7")))
        self.merge()
        names = {k[0] for k in dp.parse_status(os.path.join(self.root, "var/lib/dpkg/status"))}
        self.assertIn("kwin-wayland", names)
        self.assertNotIn("ibus", names)

    def test_다시_돌려도_같다(self):
        self.merge()
        first = {p: self.get(p) for p in ("var/lib/dpkg/status", "var/lib/dpkg/diversions", "etc/passwd", "var/lib/dpkg/triggers/File")}
        self.merge()
        for p, text in first.items():
            self.assertEqual(text, self.get(p), p)

    def test_팩이_안_풀려_있으면_실패한다(self):
        os.remove(os.path.join(self.root, "var/lib/pocketop/pack/status"))
        err = sys.stderr
        sys.stderr = open(os.devnull, "w")
        try:
            self.assertEqual(1, self.merge())
        finally:
            sys.stderr.close()
            sys.stderr = err
        self.assertNotIn("kwin", self.get("var/lib/dpkg/status"))

    def quiet_merge(self):
        """오류 글을 함께 받는다: (끝 코드, 오류 글)"""
        err = sys.stderr
        sys.stderr = io.StringIO()
        try:
            return self.merge(), sys.stderr.getvalue()
        finally:
            sys.stderr = err

    def test_남이_dpkg_의_잠금을_쥐고_있으면_아무것도_바꾸지_않는다(self):
        for lock in ("lock-frontend", "lock"):
            before = self.tree()
            # 같은 프로세스의 fcntl 잠금은 서로 막지 않는다: 딴 프로세스가 쥔다
            holder = subprocess.Popen([sys.executable, "-c", "import fcntl, sys\nf = open(sys.argv[1], 'a')\nfcntl.lockf(f, fcntl.LOCK_EX)\nprint('held', flush=True)\nsys.stdin.read()",
                                       os.path.join(self.root, "var/lib/dpkg", lock)], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
            try:
                holder.stdout.readline()
                code, said = self.quiet_merge()
            finally:
                holder.communicate()
            self.assertEqual(1, code)
            self.assertIn("another apt or dpkg is running", said)
            self.assertEqual(before, self.tree(), lock)
        self.assertEqual((0, ""), self.quiet_merge())
        self.assertIn("kwin-wayland", self.get("var/lib/dpkg/status"))

    def test_합치는_동안_잠금_둘을_쥐고_끝나면_놓는다(self):
        probe = "import fcntl, sys\nfor p in sys.argv[1:]:\n  try: fcntl.lockf(open(p, 'a'), fcntl.LOCK_EX | fcntl.LOCK_NB); print('free')\n  except OSError: print('held')"
        locks = [os.path.join(self.root, "var/lib/dpkg", n) for n in ("lock-frontend", "lock")]

        def ask():
            return subprocess.run([sys.executable, "-c", probe, *locks], capture_output=True, text=True, check=True).stdout.split()
        during, write = [], dp.write_atomic
        dp.write_atomic = lambda path, text: (during.append(ask()), write(path, text))
        try:
            self.assertEqual(0, self.merge())
        finally:
            dp.write_atomic = write
        self.assertTrue(during)
        self.assertTrue(all(d == ["held", "held"] for d in during), during)
        self.assertEqual(["free", "free"], ask())

    def test_어느_파일을_쓰다_끊겨도_다시_돌리면_끊기지_않은_것과_같다(self):
        """쓰기마다 그 앞에서 한 번, 그 뒤에서 한 번 끊고 다시 돌린다"""
        class Cut(Exception):
            pass
        write, start = dp.write_atomic, self.tree()
        writes = []
        dp.write_atomic = lambda path, text: (writes.append(os.path.relpath(path, self.root)), write(path, text))
        try:
            self.merge()
            whole = self.tree()
            self.assertIn("var/lib/dpkg/diversions", writes)
            for at in range(len(writes)):
                for wrote in (False, True):
                    for rel in self.tree():
                        os.remove(os.path.join(self.root, rel))
                    for rel, text in start.items():
                        self.put(rel, text)
                    left = [at]

                    def cut(path, text):
                        if left[0] == 0:
                            if wrote:
                                write(path, text)
                            raise Cut
                        left[0] -= 1
                        write(path, text)
                    dp.write_atomic = cut
                    self.assertRaises(Cut, self.merge)
                    dp.write_atomic = write
                    self.assertEqual(0, self.merge())
                    self.assertEqual(whole, self.tree(), "%s %s 끊음" % (writes[at], "뒤에" if wrote else "앞에서"))
        finally:
            dp.write_atomic = write

    def test_쓴_것을_디스크에_내린_뒤에_이름을_바꾼다(self):
        did, sync, swap = [], os.fsync, os.replace
        os.fsync = lambda fd: (did.append(("내림", os.readlink("/proc/self/fd/%d" % fd), os.fstat(fd).st_size > 0)), sync(fd))
        os.replace = lambda a, b: (did.append(("바꿈", a)), swap(a, b))
        try:
            self.assertEqual(0, self.merge())
        finally:
            os.fsync, os.replace = sync, swap
        status = os.path.join(os.path.realpath(self.root), "var/lib/dpkg/status.pocketop-new")
        self.assertEqual(("내림", status, True), did[-2])
        self.assertEqual([("내림", a, True) for kind, a, *_ in did if kind == "바꿈"], [d for d in did if d[0] == "내림"])

    def test_설치_스크립트는_합치기_전에_다른_apt_를_기다린다(self):
        with open(os.path.join(HERE, "../../guest/rootfs/usr/local/sbin/pocketop-desktop-install"), encoding="utf-8") as f:
            lines = [l.strip() for l in f]
        self.assertLess(lines.index("wait_apt"), next(i for i, l in enumerate(lines) if l.endswith("desktop_pack.py merge")))

    def tree(self):
        """rootfs 의 파일과 내용 (잠금 파일은 빼고)"""
        out = {}
        for d, _, names in os.walk(self.root):
            for n in names:
                if not n.startswith("lock"):
                    out[os.path.relpath(os.path.join(d, n), self.root)] = self.get(os.path.join(d, n))
        return out

    def test_names_for_removal(self):
        """지울 때 쓰는 목록 (#17): 전부터 있던 것과 런타임 것은 없고, 다시 깔아도 같다"""
        def names():
            with open(os.path.join(self.root, "var/lib/pocketop/desktop-packages"), encoding="utf-8") as f:
                return f.read().split()
        self.assertEqual(dp.merge(self.root), 0)
        self.assertEqual(names(), ["kwin-wayland", "vim-runtime"])
        os.remove(os.path.join(self.root, "var/lib/pocketop/desktop-packages"))
        self.assertEqual(dp.merge(self.root), 0)
        self.assertEqual(names(), ["kwin-wayland", "vim-runtime"])

    def test_names_of_the_whole_pack(self):
        """확장 엔진이 보는 목록 (#167): 팩의 이름이 하나도 빠지지 않는다. 먼저 있던 것(openssh-client)과 런타임의 것도 든다"""
        def names():
            return self.get("var/lib/pocketop/desktop-pack-names").split()
        self.assertEqual(dp.merge(self.root), 0)
        self.assertEqual(names(), ["kwin-wayland", "libc6", "libx11-6", "openssh-client", "vim-runtime"])
        self.put("var/lib/pocketop/pack/status", status(pkg("kwin-wayland", "4:7.0"), pkg("new-one", "1.0")))   # 다른 판의 팩을 다시 푼다
        self.assertEqual(dp.merge(self.root), 0)
        self.assertEqual(names(), ["kwin-wayland", "libc6", "libx11-6", "new-one", "openssh-client", "vim-runtime"])

    def test_names_of_an_unknown_first_pack(self):
        """이 목록을 적지 않던 앱이 합친 게스트에는 적지 않는다: 마지막 팩만 보고 온전한 목록인 척하면 안 된다"""
        self.put("var/lib/pocketop/desktop-packages", "kwin-wayland\n")
        self.assertEqual(dp.merge(self.root), 0)
        self.assertFalse(os.path.exists(os.path.join(self.root, "var/lib/pocketop/desktop-pack-names")))


class LeftOutTest(Rootfs):
    """들이지 않는 것 (결정 104): 돌지 않아 기본에서 뺀 것과 사람이 지운 앱. 상태에 넣지 않고 앱이 푼 파일을 걷는다"""

    def setUp(self):
        super().setUp()
        lists, info = "var/lib/pocketop/pack/lists", "var/lib/dpkg/info"
        os.makedirs(os.path.join(self.root, lists))
        os.makedirs(os.path.join(self.root, info))
        self.put("var/lib/pocketop/pack/status", self.get("var/lib/pocketop/pack/status") + status(pkg("snapd", "2.78"), pkg("elisa", "25.12")))
        self.put("var/lib/pocketop/pack/triggers-File", "/usr/share/mime shared-mime-info\n/usr/lib/snapd snapd\n")
        # 앱이 따로 꺼내 둔 팩의 파일 목록과, 앱이 이미 푼 파일 (이미 있던 것은 덮지 않았다)
        for name, paths in (("snapd", "/usr\n/usr/lib/snapd\n/usr/lib/snapd/snapd\n/usr/share/vim/shared\n"),
                            ("elisa", "/usr/bin/elisa\n/etc/xdg/elisarc\n"),
                            ("vim-runtime", "/usr/share/vim/shared\n/usr/share/vim/vim91/doc/tags\n"),
                            ("kwin-wayland:arm64", "/usr/bin/kwin_wayland\n")):
            self.put("%s/%s.list" % (lists, name), paths)
        for p in ("usr/lib/snapd/snapd", "usr/share/vim/shared", "usr/bin/elisa", "etc/xdg/elisarc",
                  "%s/snapd.md5sums" % info, "%s/snapd.postinst" % info):
            os.makedirs(os.path.dirname(os.path.join(self.root, p)), exist_ok=True)
            self.put(p, "x")

    def has(self, rel):
        return os.path.lexists(os.path.join(self.root, rel))

    def test_돌지_않는_것은_상태에도_파일에도_없다(self):
        self.assertEqual(0, self.merge())
        names = {k[0] for k in dp.parse_status(os.path.join(self.root, "var/lib/dpkg/status"))}
        self.assertNotIn("snapd", names)
        self.assertIn("elisa", names, "사람이 지우지 않은 앱은 그대로")
        self.assertFalse(self.has("usr/lib/snapd"))
        self.assertTrue(self.has("usr/share/vim/shared"), "더한 패키지도 가진 파일은 남는다")
        self.assertFalse(self.has("var/lib/dpkg/info/snapd.md5sums") or self.has("var/lib/dpkg/info/snapd.postinst"))
        self.assertNotIn("snapd", self.get("var/lib/dpkg/triggers/File"))
        self.assertTrue(self.has("var/lib/dpkg/info/vim-runtime.list") and self.has("var/lib/dpkg/info/kwin-wayland:arm64.list"),
                        "더한 패키지의 목록은 dpkg 자리로")
        self.assertFalse(self.has("var/lib/dpkg/info/snapd.list"))

    def test_사람이_지우고_설정만_남은_앱은_다시_풀린_것을_걷는다(self):
        cur = self.get("var/lib/dpkg/status")
        self.put("var/lib/dpkg/status", cur + "\n" + pkg("elisa", "25.12").replace("install ok installed", "deinstall ok config-files")
                 + "Conffiles:\n /etc/xdg/elisarc 0\n")
        self.put("var/lib/dpkg/info/elisa.list", "/etc/xdg/elisarc\n")   # dpkg 는 지운 패키지의 목록에 설정만 남긴다
        os.makedirs(os.path.join(self.root, "var/lib/pocketop"), exist_ok=True)
        self.put("var/lib/pocketop/removed-apps", "elisa\n")
        self.assertEqual(0, self.merge())
        self.assertFalse(self.has("usr/bin/elisa"))
        self.assertTrue(self.has("etc/xdg/elisarc"), "설정은 dpkg 의 것이라 남긴다")
        self.assertEqual("/etc/xdg/elisarc\n", self.get("var/lib/dpkg/info/elisa.list"))
        self.assertIn("deinstall ok config-files", self.get("var/lib/dpkg/status"))


class TakeTest(unittest.TestCase):
    """런타임 묶음은 앞부분만 받는다: 필요한 deb 뒤는 잘려 있다"""
    APT = "./var/lib/droiddeck/apt/"

    def setUp(self):
        self.out = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.out)
        self.a, self.b, self.big = b"a" * 700, b"b" * 1500, b"c" * 50000
        raw = io.BytesIO()
        with tarfile.open(fileobj=raw, mode="w") as t:
            for name, body in ((self.APT + "a.deb", self.a), ("./other/a.deb", b"x"), (self.APT + "b.deb", self.b), (self.APT + "big.deb", self.big)):
                m = tarfile.TarInfo(name)
                m.size = len(body)
                t.addfile(m, io.BytesIO(body))
        self.cut = raw.getvalue()[:20000]   # big.deb 의 가운데

    def read(self, name):
        with open(os.path.join(self.out, name), "rb") as f:
            return f.read()

    def test_잘린_묶음에서_앞의_것을_꺼낸다(self):
        self.assertEqual([], dp.take(io.BytesIO(self.cut), self.out, ["a.deb", "b.deb"]))
        self.assertEqual((self.a, self.b), (self.read("a.deb"), self.read("b.deb")))
        self.assertEqual(["a.deb", "b.deb"], sorted(os.listdir(self.out)), "달라고 한 것만")

    def test_잘린_것과_없는_것은_없다고_한다(self):
        self.assertEqual(["big.deb", "none.deb"], dp.take(io.BytesIO(self.cut), self.out, ["none.deb", "big.deb", "a.deb"]))
        self.assertEqual(self.a, self.read("a.deb"))

    def test_묶음이_아니면_아무것도_꺼내지_않는다(self):
        self.assertEqual(["a.deb"], dp.take(io.BytesIO(b"<html>" * 500), self.out, ["a.deb"]))
        self.assertEqual(["a.deb"], dp.take(io.BytesIO(b""), self.out, ["a.deb"]))


class PackListTest(unittest.TestCase):
    def test_shipped_list_is_whole(self):
        """팩의 이름을 적지 않던 앱(0.5.0 앞)이 깐 데스크탑을 위한 rc7 의 목록. 받는 팩(sha256 9bdfdb31…)의 dpkg 상태에서 droiddeck-* 를 뺀 1980개와 같음을
        확인했다 (#167). 새 팩의 이름은 합칠 때 적으므로, 팩을 바꿔도 이 목록은 고치지 않는다. 이름이 하나라도 달라지면 떨어진다"""
        with open(os.path.join(HERE, "../../guest/rootfs/usr/local/share/pocketop/desktop-pack.list"), "rb") as f:
            head, _, names = f.read().partition(b"\n")
        self.assertEqual(b"# ubuntu-r1-rc7-desktop", head)
        self.assertEqual((1980, "c384c3c95f9658fda04aaa26cd3c483a858891a7318f090637d6554ed88eea07"), (names.count(b"\n"), hashlib.sha256(names).hexdigest()))


if __name__ == "__main__":
    unittest.main()
