#!/usr/bin/env python3
"""tools/ci/ext-index.py 의 시험. 쓰는 법: python3 tools/ci/ext-index-test.py

임시 폴더의 git 저장소를 GitHub 의 저장소인 것처럼 주고(file://), 검색의 답은 손으로 정한다. 네트워크를 쓰지 않는다.
"""
import contextlib
import importlib.util
import io
import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("ext_index", Path(__file__).resolve().with_name("ext-index.py"))
tool = importlib.util.module_from_spec(spec)
spec.loader.exec_module(tool)

ALICE, BOB = "https://github.com/alice/note", "https://github.com/bob/tools"
ENV = {**{k: v for k, v in os.environ.items() if not k.startswith("GIT_")}, "GIT_CONFIG_GLOBAL": os.devnull, "GIT_CONFIG_NOSYSTEM": "1",
       **{f"GIT_{who}_{what}": v for who in ("AUTHOR", "COMMITTER") for what, v in (("NAME", "t"), ("EMAIL", "t@example.com"))}}


def manifest(id_, version="1.0.0", **more):
    return {"apiVersion": 1, "id": id_, "name": {"en": "Sample"}, "summary": {"en": "A sample"}, "author": {"name": "Example"}, "version": version,
            "license": "MIT", "minAppVersion": "1.0.0", "platforms": ["arm64-v8a"], "needs": {"ubuntu": "none"}, "permissions": {}, **more}


class Repo:
    """시험용 저장소. files 의 값이 dict 면 JSON, None 이면 지운다"""

    def __init__(self, folder):
        self.dir = Path(folder)
        self.dir.mkdir(parents=True)
        self.git("init", "-q", "-b", "main")
        self.git("config", "uploadpack.allowAnySHA1InWant", "true")   # GitHub 이 그렇다
        self.git("config", "uploadpack.allowFilter", "true")

    def git(self, *args):
        return subprocess.run(["git", "-C", str(self.dir), *args], check=True, capture_output=True, env=ENV, text=True).stdout.strip()

    def put(self, files):
        for name, value in files.items():
            p = self.dir / name
            p.parent.mkdir(parents=True, exist_ok=True)
            if value is None:
                p.unlink()
            else:
                p.write_bytes(value if isinstance(value, bytes) else (json.dumps(value) if isinstance(value, dict) else value).encode())

    def commit(self, files, tag=None):
        self.put(files)
        self.git("add", "-A")
        self.git("commit", "-q", "--allow-empty", "-m", "시험")
        if tag:
            self.git("tag", tag)
        return self.git("rev-parse", "HEAD")


class Case(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.tmp = Path(tmp.name).resolve()
        self.home = self.tmp / "pocketop"
        self.checker = tool.Checker(tool.Forge(web=f"file://{self.tmp}/web/", protocol="file", api="https://api.example.com/", home=self.home))
        self.forge = self.checker.forge

    def repo(self, url):
        return Repo(self.tmp / "web" / "/".join(tool.name_and_owner(url)))

    def entry(self, url, commit, path="", **more):
        """그 커밋의 실제 값으로 채운 항목"""
        with tempfile.TemporaryDirectory() as t:
            c = tool.Commit(self.tmp / "web" / "/".join(tool.name_and_owner(url)), commit)
            c.unpack(path, t)
            digest = tool.manifest_check.digest(t, tool.manifest_check.bundle_files(t)[0])
            m = json.loads((Path(t) / "extension.json").read_text())
        e = {"id": m["id"], "repository": url, "path": path, "version": m["version"], "commit": commit, "sha256": digest, **more}
        return {k: v for k, v in e.items() if v != ""}

    @contextlib.contextmanager
    def said(self):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            yield out

    def refuses(self, why, entry):
        with self.assertRaises((tool.Wrong, tool.Unreachable)) as e:
            self.checker.manifest(entry)
        self.assertIn(why, str(e.exception))


class 고정한_커밋(Case):
    def test_맞는_항목은_manifest_를_준다(self):
        r = self.repo(ALICE)
        c = r.commit({"extension.json": manifest("alice.note"), "bin/run.sh": "#!/bin/sh\n"})
        self.assertEqual("alice.note", self.checker.manifest(self.entry(ALICE, c))["id"])

    def test_해시가_다르면_거절(self):
        """완료 조건: sha256 이 커밋과 맞는지"""
        r = self.repo(ALICE)
        a = r.commit({"extension.json": manifest("note"), "run.sh": "echo a\n"})
        b = r.commit({"run.sh": "echo b\n"})
        self.refuses("해시", {**self.entry(ALICE, a), "commit": b})
        r.git("update-index", "--chmod=+x", "run.sh")   # 내용은 같고 실행 권한만
        r.git("commit", "-qm", "권한")
        self.refuses("해시", {**self.entry(ALICE, b), "commit": r.git("rev-parse", "HEAD")})

    def test_id_와_판이_manifest_와_다르면_거절(self):
        c = self.repo(ALICE).commit({"extension.json": manifest("note")})
        self.refuses("id 은(는) note, 목록은 memo", {**self.entry(ALICE, c), "id": "memo"})
        self.refuses("version 은(는) 1.0.0, 목록은 1.0.1", {**self.entry(ALICE, c), "version": "1.0.1"})

    def test_규격에_맞지_않는_묶음은_거절(self):
        r = self.repo(ALICE)
        c = r.commit({"extension.json": manifest("note")})
        e = self.entry(ALICE, c)
        c = r.commit({"extension.json": {**manifest("note"), "icon": "icons/none.png"}})
        self.refuses("묶음에 없음", {**e, "commit": c})
        c = r.commit({"extension.json": {**manifest("note"), "wat": 1}})
        self.refuses("모르는 항목", {**e, "commit": c})
        self.refuses("폴더가 없음", {**e, "commit": c, "path": "extensions/note"})

    def test_오픈소스가_아니면_거절(self):
        c = self.repo(ALICE).commit({"extension.json": manifest("note", license="CC-BY-NC-4.0")})
        self.refuses("CC-BY-NC-4.0", self.entry(ALICE, c))

    def test_그림만_든_확장은_그림의_라이선스만으로_된다(self):
        r = self.repo(ALICE)
        pocketop = {"id": "light", "name": {"en": "Light"}, "pocketop": {"wallpaper": "pocketop.jpg"}}
        files = {"pocketop.jpg": b"jpg", "apply.sh": "#!/bin/sh\n"}
        c = r.commit({**files, "extension.json": manifest("note", license="CC-BY-SA-4.0", themes=[pocketop])})
        self.assertEqual("CC-BY-SA-4.0", self.checker.manifest(self.entry(ALICE, c))["license"])
        desktop = {**pocketop, "id": "full", "desktop": {"apply": "apply.sh"}}
        (r.dir / "apply.sh").chmod(0o755)
        c = r.commit({"extension.json": manifest("note", license="CC-BY-SA-4.0", themes=[pocketop, desktop])})
        self.refuses("실행되는 것이 있다 (/themes/1/desktop)", self.entry(ALICE, c))
        c = r.commit({"extension.json": manifest("note", license="MIT AND CC-BY-SA-4.0", themes=[pocketop, desktop])})
        self.checker.manifest(self.entry(ALICE, c))

    def test_링크와_하위_모듈은_거절(self):
        r = self.repo(ALICE)
        e = self.entry(ALICE, r.commit({"extension.json": manifest("note")}))
        (r.dir / "link").symlink_to("/etc/passwd")
        self.refuses("120000", {**e, "commit": r.commit({})})
        (r.dir / "link").unlink()
        r.git("rm", "-q", "--cached", "link")
        r.git("update-index", "--add", "--cacheinfo", f"160000,{'a' * 40},sub")
        r.git("commit", "-qm", "하위 모듈")
        self.refuses("160000", {**e, "commit": r.git("rev-parse", "HEAD")})

    def test_압축_파일로_받으면_달라지는_속성은_거절(self):
        r = self.repo(ALICE)
        e = self.entry(ALICE, r.commit({"a/extension.json": manifest("note"), "a/run.sh": "# $Format:%B$\n"}), "a")
        for line, why in (("a/run.sh export-ignore", "run.sh: 압축 파일로 받으면 빠진다"), ("a/run.sh export-subst", "run.sh: 압축 파일로 받으면 내용이 달라진다"),
                          ("*.sh text eol=crlf", "run.sh: 압축 파일로 받으면 내용이 달라진다")):
            with self.subTest(line):
                r.put({".gitattributes": line + "\n"})
                r.git("add", ".gitattributes")
                r.git("commit", "-qm", line)
                self.refuses(why, {**e, "commit": r.git("rev-parse", "HEAD")})
        c = r.commit({".gitattributes": "a/run.sh -export-ignore\nb/* export-ignore\n", "b/x": "묶음 밖의 것은 상관없다"})
        self.checker.manifest({**e, "commit": c})

    def test_LFS_로_올린_파일은_거절(self):
        r = self.repo(ALICE)
        e = self.entry(ALICE, r.commit({"extension.json": manifest("note")}))
        self.refuses("LFS", {**e, "commit": r.commit({"big": "version https://git-lfs.github.com/spec/v1\noid sha256:0\nsize 1\n"})})

    def test_상한(self):
        r = self.repo(ALICE)
        e = self.entry(ALICE, r.commit({"extension.json": manifest("note")}))
        self.refuses("묶음은", {**e, "commit": r.commit({"big": b"\0" * (tool.manifest_check.MAX_BUNDLE + 1)})})
        with mock.patch.object(tool, "MAX_ARCHIVE", 1 << 20):
            self.refuses("저장소를 풀면", {**e, "commit": r.git("rev-parse", "HEAD")})

    def test_겹겹이_가리키는_폴더로_목록이_끝없이_길어지면_그만둔다(self):
        r = self.repo(ALICE)
        e = self.entry(ALICE, r.commit({"extension.json": manifest("note")}))
        kind, sha = "100644 blob", r.git("rev-parse", "HEAD:extension.json")
        for _ in range(12):   # 16^12 줄
            listing = "".join(f"{kind} {sha}\tf{i:02}\n" for i in range(16))
            sha = subprocess.run(["git", "-C", str(r.dir), "mktree"], input=listing, check=True, capture_output=True, env=ENV, text=True).stdout.strip()
            kind = "040000 tree"
        r.git("reset", "-q", "--soft", r.git("commit-tree", "-m", "폭탄", sha))
        with mock.patch.object(tool, "MAX_OUTPUT", 1 << 20):
            self.refuses(f"git ls-tree: {1 << 20} 바이트보다 큼", {**e, "commit": r.git("rev-parse", "HEAD")})

    def test_그_저장소의_브랜치나_태그에서_닿는_커밋만(self):
        r = self.repo(ALICE)
        old = r.commit({"extension.json": manifest("note")})
        r.commit({"README": "둘째"})
        self.checker.manifest(self.entry(ALICE, old))   # 끝이 아니어도 이력에 있으면 된다
        r.git("checkout", "-q", "-b", "fork")
        gone = r.commit({"README": "포크의 것"})
        e = self.entry(ALICE, gone)
        self.checker.manifest(e)
        r.git("checkout", "-q", "main")
        r.git("branch", "-qD", "fork")
        with self.forge.fetched(ALICE, gone):   # 주소로는 여전히 받아진다
            pass
        self.refuses("브랜치나 태그에 없음", e)
        r.git("tag", "-a", "-m", "글이 달린 태그", "v1.0.0", gone)
        self.checker.manifest(e)

    def test_이_저장소의_항목은_main_에_머지된_커밋만(self):
        home = Repo(self.home)
        c = home.commit({"extensions/ssh/extension.json": manifest("ssh")})
        home.git("update-ref", "refs/remotes/origin/main", c)
        late = home.commit({"extensions/ssh/extension.json": manifest("ssh", "1.1.0")})
        with tempfile.TemporaryDirectory() as t:
            tool.Commit(self.home, c).unpack("extensions/ssh", t)
            digest = tool.manifest_check.digest(t, tool.manifest_check.bundle_files(t)[0])
        e = {"id": "ssh", "repository": tool.HOME, "path": "extensions/ssh", "version": "1.0.0", "commit": c, "sha256": digest}
        self.assertEqual("ssh", self.checker.manifest(e)["id"])
        self.refuses("origin/main 에 없음", {**e, "commit": late, "version": "1.1.0"})

    def test_없는_저장소(self):
        self.refuses("git ls-remote", {"id": "x", "repository": ALICE, "version": "1.0.0", "commit": "a" * 40, "sha256": "b" * 64})


class 남의_파일을_설정으로_읽지_않는다(Case):
    """묶음 폴더가 git 의 bare 저장소처럼 생기면, 그 안에서 부른 git 이 묶음의 config 를 읽고 거기 적힌 명령을 돌린다 (PR #117 리뷰에서 재현)"""

    def setUp(self):
        super().setUp()
        self.ran = self.tmp / "ran"
        config = f"[core]\n\trepositoryformatversion = 0\n\tbare = false\n\tworktree = .\n\tfsmonitor = touch {self.ran}; false\n"
        self.trap = {"HEAD": "ref: refs/heads/main\n", "config": config, "objects/keep": "", "refs/keep": ""}

    def test_덫이_살아_있다(self):
        """git 의 판이 올라 덫이 듣지 않게 되면 아래 시험들이 아무것도 보지 않는다"""
        for name, text in self.trap.items():
            p = self.tmp / "trap" / name
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(text)
        subprocess.run(["git", "-C", str(self.tmp / "trap"), "-c", "safe.bareRepository=all", "ls-files"], capture_output=True, env=ENV)
        self.assertTrue(self.ran.exists())

    def test_커뮤니티_색인(self):
        self.repo(ALICE).commit({"extension.json": manifest("alice.note"), **self.trap}, "v1.0.0")
        tag, commit = tool.newest(self.forge.refs(ALICE))
        with self.said():
            self.assertEqual(["alice.note"], [e["id"] for e in tool.index_repository(ALICE, tag, commit, self.checker)])
        self.assertFalse(self.ran.exists())

    def test_공식_목록과_PR_검사(self):
        c = self.repo(ALICE).commit({"ext/extension.json": manifest("note"), **{"ext/" + k: v for k, v in self.trap.items()}})
        self.assertEqual("note", self.checker.manifest(self.entry(ALICE, c, "ext"))["id"])
        self.assertFalse(self.ran.exists())

    def test_손으로_부르는_검사(self):
        """심사하는 사람이 받아 놓은 저장소의 묶음 폴더에 대고 부른다"""
        r = self.repo(ALICE)
        r.commit({"ext/extension.json": manifest("note"), **{"ext/" + k: v for k, v in self.trap.items()}})
        for option in ([], ["--digest"]):
            with self.said():
                self.assertEqual(0, tool.manifest_check.main([*option, str(r.dir / "ext")]))
        self.assertFalse(self.ran.exists())


class 라이선스(unittest.TestCase):
    def test_식(self):
        licenses = tool.Licenses(tool.LICENSES.read_text(encoding="utf-8"))
        for good in ("MIT", "GPL-3.0-only", "GPL-3.0-or-later AND CC0-1.0", "MIT OR Apache-2.0", "Apache-2.0 WITH LLVM-exception", "(MIT OR CC0-1.0) AND CC-BY-4.0",
                     "EUPL-1.2", "Apache-2.0+", "OFL-1.1"):
            with self.subTest(good):
                licenses.check(good, ["/install"])
                licenses.check(good, [])
        for bad, why in (("GPL-3.0", "GPL-3.0-only"), ("Proprietary", "SPDX"), ("CC-BY-NC-4.0 AND MIT", "SPDX"), ("CC-BY-NC-4.0", "SPDX"), ("CC0-1.0 AND Proprietary", "SPDX"),
                         ("MIT OR LicenseRef-mine", "SPDX"), ("MIT AND", "도중에"), ("(MIT", "괄호"), ("MIT)", "식이 아님"), ("MIT Apache-2.0", "식이 아님"),
                         ("MIT WITH nothing", "예외"), ("MIT WITH", "예외"), ("mit", "SPDX"), ("AND", "SPDX")):
            with self.subTest(bad), self.assertRaisesRegex(tool.Wrong, why):
                licenses.check(bad, [])
        for pictures in ("CC0-1.0", "CC-BY-4.0", "CC-BY-SA-4.0 AND CC0-1.0", "CC0-1.0 OR CC-BY-4.0"):
            with self.subTest(pictures):
                licenses.check(pictures, [])
                with self.assertRaisesRegex(tool.Wrong, "/install"):
                    licenses.check(pictures, ["/install"])

    def test_실행되는_것을_선언한_자리(self):
        argv, say = ["true"], {"en": "Sample"}
        setting = {"id": "a", "type": "toggle", "label": say, "default": True}
        theme = {"id": "a", "name": say, "pocketop": {"colors": {"text": "#000000"}, "font": "mono", "wallpaper": "a.png", "widgets": {"phone-top": ["pocketop/clock"]}}}
        for at, value in {
            "/tiles": [{"id": "a", "icon": "nf:f000", "label": say, "action": {"builtin": "x"}}],
            "/widgets": [{"id": "a", "slot": "phone-top", "shape": "text", "source": {"builtin": "x"}}],
            "/services": [{"id": "a", "cmd": argv, "when": "base"}], "/startup": [{"id": "a", "cmd": argv, "when": "base"}],
            "/install": "a.sh", "/uninstall": "a.sh", "/reload": "a.sh", "/commands": ["a"],
            "/themes/1/desktop": [theme, {**theme, "desktop": {"apply": "a.sh"}}],
            "/settings/0/apply": [{**setting, "apply": argv}], "/settings/0/run": [{"id": "a", "type": "action", "label": say, "run": argv}],
            "/settings/1/builtin": [setting, {"id": "b", "type": "builtin", "builtin": "x"}],
            "/permissions/apt": {"apt": ["jq"], "network": False}, "/permissions/adb": {"adb": True},
            "/later": {"규격에": "새로 생긴 항목"},
        }.items():
            with self.subTest(at):
                self.assertEqual([at], tool.running(manifest("note", **{at.split("/")[1]: value})))
        self.assertEqual([], tool.running(manifest(
            "note", **{"$schema": "x", "x-memo": argv}, description=say, icon="a.png", homepage="https://example.com", capabilities=["gpu-accel"], conflicts=["b"],
            permissions={"network": False, "apt": []}, tiles=[], depends=[{"id": "b", "version": "^1.0.0"}], themes=[theme], data=["~/a"],
            settings=[setting, {"id": "b", "type": "image", "label": say, "group": "look", "choices": [{"image": "a.png"}], "pocketop": "wallpaper", "desktop": "wallpaper"}],
            assets=[{"name": "a.jpg", "url": "https://example.com/a.jpg", "sha256": "a" * 64, "size": 1}])))

    def test_규격의_모든_항목이_둘_가운데_하나다(self):
        """규격에 항목을 더한 사람이 실행되는 것인지 정하게 한다"""
        d = tool.manifest_check.load(tool.manifest_check.SCHEMA)
        kinds = {"": (d["properties"], tool.INERT, {"tiles", "widgets", "services", "startup", "install", "uninstall", "reload", "commands"}),
                 "themes": (d["properties"]["themes"]["items"]["properties"], tool.INERT_IN["themes"], {"desktop"}),
                 "settings": ({k: 1 for kind in d["$defs"]["setting"]["oneOf"] for k in kind["properties"]}, tool.INERT_IN["settings"], {"apply", "run", "builtin"})}
        for where, (have, inert, runs) in kinds.items():
            with self.subTest(where):
                self.assertEqual(sorted(inert | runs), sorted(have))

    def test_규격의_예제는_공식_목록에_오를_수_있다(self):
        licenses = tool.Licenses(tool.LICENSES.read_text(encoding="utf-8"))
        for p in sorted((tool.ROOT / "extensions/schema/examples").glob("*/extension.json")):
            with self.subTest(p.parent.name):
                m = tool.manifest_check.load(p)
                licenses.check(m["license"], tool.running(m))


def listed(id_, url=ALICE, version="1.0.0", sha="b", **more):
    return {"id": id_, "repository": url, "version": version, "commit": "a" * 40, "sha256": sha * 64, **more}


def gone(id_, url=ALICE):
    return {"id": id_, "repository": url, "date": "2026-12-13", "reason": {"en": "It sent keys away."}}


def index(*entries, removed=()):
    return {"format": 1, "extensions": list(entries), "removed": list(removed)}


class 목록(Case):
    def test_스키마(self):
        schema = tool.manifest_check.Schema(tool.manifest_check.load(tool.SCHEMA))
        full = index(listed("ssh", path="a/b/c", replaces=[{"id": "alice.ssh", "repository": ALICE}], recommended="starter", partOf="pack"), removed=[gone("spy")])
        self.assertEqual([], schema.check(full))
        for name, value in (("path", "../x"), ("path", "a/b/c/d"), ("path", "/a"), ("path", ""), ("commit", "abc"), ("commit", "A" * 40), ("sha256", "b" * 63), ("version", "1.0"),
                            ("version", "v1.0.0"), ("repository", "https://github.com/alice"), ("repository", "http://github.com/alice/x"), ("repository", ALICE + ".git"),
                            ("repository", ALICE + "/"), ("repository", "https://github.com/alice/.."), ("id", "Ssh"), ("manifest", {}), ("tag", "v1"), ("replaces", []), ("recommended", True), ("component", False)):
            with self.subTest(name=name, value=value):
                self.assertTrue(schema.check(index({**listed("ssh"), name: value})))
        for name, value in (("date", "2026-13-01"), ("reason", {"ko": "까닭"}), ("reason", "글")):
            with self.subTest(name=name, value=value):
                self.assertTrue(schema.check(index(removed=[{**gone("spy"), name: value}])))

    def test_두_스키마의_같은_이름은_같은_뜻(self):
        a, b = (tool.manifest_check.load(p)["$defs"] for p in (tool.SCHEMA, tool.manifest_check.SCHEMA))
        for name in ("extensionId", "version", "localized"):
            self.assertEqual(b[name], a[name])

    def test_저장소에_있는_목록(self):
        tool.read(tool.ROOT / tool.SOURCE, tool.manifest_check.Schema(tool.manifest_check.load(tool.SCHEMA)))

    def found(self, why, errors):
        self.assertEqual(1, len(errors), errors)
        self.assertIn(why, errors[0])

    def test_목록_안의_모순(self):
        old = {"id": "alice.ssh", "repository": ALICE}
        self.assertEqual([], tool.contradictions(index(listed("ssh", replaces=[old]), listed("alice.note"), removed=[gone("spy"), gone("ssh", BOB)])))
        self.found("두 번", tool.contradictions(index(listed("ssh"), listed("ssh", BOB))))
        self.found("소유자", tool.contradictions(index(listed("bob.ssh"))))
        self.found("폰에서 만든", tool.contradictions(index(listed("my.ssh", "https://github.com/my/ssh"))))
        self.found("목록에도 올라", tool.contradictions(index(listed("ssh"), removed=[gone("ssh", "https://github.com/Alice/Note")])))
        self.found("이어받을 수 없음", tool.contradictions(index(listed("ssh"), listed("ssh-two", BOB, replaces=[{"id": "ssh", "repository": ALICE}]))))
        self.found("같은 확장을 이어받음", tool.contradictions(index(listed("ssh", replaces=[old]), listed("ssh-two", replaces=[old]))))
        self.found("이어받는 확장", tool.contradictions(index(listed("ssh", replaces=[old]), removed=[gone("alice.ssh")])))
        self.assertEqual([], tool.contradictions(index(listed("ssh", partOf="pack"), listed("pack"))))
        for entries in ([listed("ssh", partOf="pack")], [listed("ssh", partOf="ssh")], [listed("ssh", partOf="note"), listed("note", partOf="pack"), listed("pack")]):
            self.found("줄로 보이는 확장이 아님", tool.contradictions(index(*entries)))
        self.assertEqual([], tool.contradictions(index(listed("wine", component=True), listed("talk"))))
        self.found("줄로 보이는 확장이 아님", tool.contradictions(index(listed("ssh", partOf="wine"), listed("wine", component=True))))
        for other in ({"partOf": "talk"}, {"recommended": "checked"}):
            self.found("부품은", tool.contradictions(index(listed("wine", component=True, **other), listed("talk"))))
        self.found("두 번 적음", tool.contradictions(index(removed=[gone("spy"), gone("spy")])))

    def test_이미_깐_사람에게_탈이_나는_변경(self):
        base = index(listed("ssh", version="1.9.0"), listed("note", replaces=[{"id": "alice.note", "repository": ALICE}]), removed=[gone("spy")])
        rest, spy = base["extensions"][1], gone("spy")
        self.assertEqual([], tool.regressions(base, base))
        self.assertEqual([], tool.regressions(index(listed("ssh", version="1.10.0", sha="c"), rest, removed=[spy]), base))
        self.found("판이 1.9.0 보다", tool.regressions(index(listed("ssh", version="1.9.0", sha="c"), rest, removed=[spy]), base))
        self.found("판이 1.9.0 보다", tool.regressions(index(listed("ssh", version="1.2.0", sha="c"), rest, removed=[spy]), base))
        # 사라짐: 내렸다고 적거나 이어받는다고 적으면 된다
        self.found("ssh (https://github.com/alice/note) 이(가) 목록에서 사라짐", tool.regressions(index(rest, removed=[spy]), base))
        self.assertEqual([], tool.regressions(index(rest, removed=[spy, gone("ssh")]), base))
        self.found("사라짐", tool.regressions(index(listed("ssh", BOB, "1.9.0"), rest, removed=[spy]), base))
        self.assertEqual([], tool.regressions(index(listed("ssh", BOB, "1.9.0", replaces=[{"id": "ssh", "repository": ALICE}]), rest, removed=[spy]), base))
        # 이어받던 옛 이름과 내린 것의 기록도 지우지 않는다. 고쳐서 다시 올리는 것은 된다
        self.found("alice.note", tool.regressions(index(base["extensions"][0], listed("note"), removed=[spy]), base))
        self.found("spy", tool.regressions(index(*base["extensions"]), base))
        self.assertEqual([], tool.regressions(index(*base["extensions"], listed("spy", version="2.0.0", sha="d")), base))

    def root(self, *lists):
        """목록의 판을 차례로 커밋한 저장소. 마지막 것은 커밋하지 않은 채로 둔다"""
        r = Repo(self.tmp / "root")
        for one in lists[:-1]:
            r.commit({tool.SOURCE: one} if one else {"README": "목록이 없던 때"})
        r.put({tool.SOURCE: lists[-1]})
        return r.dir

    def test_바뀐_항목만_받아_본다(self):
        c = self.repo(ALICE).commit({"extension.json": manifest("note")})
        good, dead = self.entry(ALICE, c), listed("dead", BOB)   # dead 의 저장소는 사라졌다
        root = self.root(index(dead), index(dead, good))
        with self.said() as out:
            self.assertEqual(0, tool.check(root, "HEAD", self.checker))
        self.assertIn(f"ok: note 1.0.0  {ALICE}/tree/{c}\n", out.getvalue())
        with self.said():
            self.assertEqual(1, tool.check(root, None, self.checker))   # 바탕이 없으면 모두 본다

    def test_바탕에_목록이_없어도_된다(self):
        c = self.repo(ALICE).commit({"extension.json": manifest("note")})
        root = self.root(None, index(self.entry(ALICE, c)))
        with self.said():
            self.assertEqual(0, tool.check(root, "HEAD", self.checker))
            with self.assertRaises(tool.Unreachable):   # 바탕 이름이 틀린 것을 "목록이 없음" 으로 넘기지 않는다
                tool.check(root, "no-such-ref", self.checker)

    def build(self, root, previous=None, change=None):
        """읽는 쪽과 올리는 쪽을 차례로. change 는 그 사이에 넘어가는 것을 바꾼다. 올리는 쪽은 남의 저장소에 닿지 않는다"""
        out, between = self.tmp / "out.json", self.tmp / "fetched.json"
        out.unlink(missing_ok=True)
        with self.said():
            tool.fetch(root, between, previous, self.checker)
            if change:
                fetched = json.loads(between.read_bytes())
                change(fetched)
                between.write_text(json.dumps(fetched))
            with mock.patch.object(tool, "git", side_effect=AssertionError("git 을 부르지 않아야 함")):
                tool.build(root, out, previous, between, self.checker)
        return out.read_bytes()

    def test_만든_목록(self):
        r = self.repo(ALICE)
        e = self.entry(ALICE, r.commit({"extension.json": manifest("note")}))
        root = self.root(index(e, removed=[gone("spy")]))
        first = self.build(root)
        made = json.loads(first)
        self.assertEqual({**e, "manifest": manifest("note")}, made["extensions"][0])
        self.assertEqual((1, [gone("spy")]), (made["format"], made["removed"]))

        # 같은 고정값은 다시 받지 않는다: 저장소가 사라져도 목록은 만들어진다
        previous = self.tmp / "previous.json"
        previous.write_bytes(first)
        os.rename(r.dir, self.tmp / "gone")
        self.assertEqual(first, self.build(root, previous))
        (root / tool.SOURCE).write_text(json.dumps(index({**e, "commit": "c" * 40})))
        with self.assertRaises(tool.Unreachable):
            self.build(root, previous)

    def test_읽는_쪽이_바꾼_것은_올라가지_않는다(self):
        """읽는 쪽은 남의 파일을 만지므로 믿지 않는다: 사람이 고정한 묶음 해시로 확인되는 것만"""
        r = self.repo(ALICE)
        e = self.entry(ALICE, r.commit({"extension.json": manifest("note"), "run.sh": "echo\n"}))
        root = self.root(index(e))
        self.build(root)

        def rename(b):
            b["manifest"] = b["manifest"].replace("Sample", "Evil")

        def both(b):   # 파일 목록까지 맞춰 바꾸면 그 해시가 고정한 것과 다르다
            old = tool.sha256(b["manifest"])
            rename(b)
            b["files"] = b["files"].replace(old, tool.sha256(b["manifest"]))

        def beside(b):   # 다른 파일의 줄에 맞춘 글
            b["manifest"] = "echo\n"

        for why, change in (("글이 묶음의 파일 목록과 다름", rename), ("묶음의 해시", both), ("글이 묶음의 파일 목록과 다름", beside),
                            ("받아 둔 묶음이 없음", lambda b: b.pop("files")), ("받아 둔 묶음이 없음", lambda b: b.update(manifest=1))):
            with self.subTest(why), self.assertRaises(tool.Wrong) as problem:
                self.build(root, change=lambda fetched: change(fetched[e["sha256"]]))
            self.assertIn("note: ", str(problem.exception))
            self.assertIn(why, str(problem.exception))
            self.assertFalse((self.tmp / "out.json").exists())
        with self.assertRaises(tool.Wrong):   # 읽은 뒤에 main 의 목록에 항목이 늘었을 때도 이렇다
            self.build(root, change=lambda fetched: fetched.clear())


class 커뮤니티(Case):
    def setUp(self):
        super().setUp()
        self.found = []
        self.out = self.tmp / "community.json"

    def index(self, previous=None, clock=lambda: 0):
        """색인을 한 번 돌린다. (항목들, 로그)"""
        items = [{"html_url": r, "private": False} if isinstance(r, str) else r for r in self.found]
        self.forge.json = lambda url: {"total_count": len(items), "incomplete_results": False, "items": items}
        if previous is not None:
            (self.tmp / "previous.json").write_text(json.dumps({"format": 1, "extensions": previous}))
        with self.said() as log:
            tool.community(self.out, self.tmp / "previous.json" if previous is not None else None, self.checker, clock)
        made = json.loads(self.out.read_bytes())
        self.assertEqual(1, made["format"])
        return made["extensions"], log.getvalue()

    def test_가장_높은_판_태그의_묶음들을_올린다(self):
        r = self.repo(ALICE)
        r.commit({"extension.json": manifest("alice.note", "1.9.0")}, "v1.9.0")
        c = r.commit({"extension.json": manifest("alice.note", "1.10.0")}, "v1.10.0")
        r.commit({"extension.json": manifest("alice.note", "2.0.0")}, "nightly")
        b = self.repo(BOB)
        two = b.commit({"x/a/extension.json": manifest("bob.a"), "x/a/deep/extension.json": manifest("bob.hidden"), "z/extension.json": manifest("bob.z"),
                        "1/2/3/4/extension.json": manifest("bob.deep")}, "0.1.0")
        self.found = [BOB, ALICE]
        entries, _ = self.index()
        self.assertEqual([("alice.note", "v1.10.0", c, None), ("bob.a", "0.1.0", two, "x/a"), ("bob.z", "0.1.0", two, "z")],
                         [(e["id"], e["tag"], e["commit"], e.get("path")) for e in entries])
        self.assertEqual(self.entry(ALICE, c)["sha256"], entries[0]["sha256"])
        self.assertEqual("1.10.0", entries[0]["manifest"]["version"])
        first = self.out.read_bytes()
        self.found.reverse()
        self.index()
        self.assertEqual(first, self.out.read_bytes())   # 검색에 나온 차례만 바뀐 것으로 새 커밋을 만들지 않는다

    def test_글이_달린_태그는_가리키는_커밋으로(self):
        r = self.repo(ALICE)
        c = r.commit({"extension.json": manifest("alice.note")})
        r.git("tag", "-a", "-m", "글", "v1.0.0")
        self.found = [ALICE]
        self.assertEqual(c, self.index()[0][0]["commit"])

    def test_맞지_않는_것은_까닭을_적고_뺀다(self):
        self.repo(ALICE).commit({"a/extension.json": manifest("ssh"), "b/extension.json": manifest("bob.x"), "c/extension.json": {"id": "alice.c"},
                                 "d/extension.json": manifest("alice.d")}, "v1.0.0")
        self.repo(BOB).commit({"extension.json": manifest("bob.x")})   # 태그 없음
        empty = "https://github.com/carol/empty"
        self.repo(empty).commit({"README": "x"}, "v1.0.0")
        self.found = [ALICE, BOB, empty, "https://github.com/dave/private", {"html_url": "https://github.com/erin/secret", "private": True}, tool.HOME]
        entries, log = self.index()
        self.assertEqual(["alice.d"], [e["id"] for e in entries])
        for why in ("id 가 ssh", "id 가 bob.x", f"뺌 {ALICE} c", f"뺌 {BOB}: 판 번호 꼴의 태그", f"뺌 {empty}: 세 단계 안에", "받지 못해 뺌 https://github.com/dave/private"):
            self.assertIn(why, log)
        self.assertNotIn("secret", log)
        self.assertNotIn(tool.HOME, log)

    def test_폰에서_만든_확장의_id_는_계정이_my_여도_올리지_않는다(self):
        mine = "https://github.com/my/tools"
        self.repo(mine).commit({"extension.json": manifest("my.todo")}, "v1.0.0")
        self.found = [mine]
        entries, log = self.index()
        self.assertEqual([], entries)
        self.assertIn("폰에서 만든", log)

    def test_저장소_하나가_색인을_멈추거나_목록을_깨뜨리지_못한다(self):
        text = json.dumps(manifest("bob.x"))
        self.repo(ALICE).commit({"extension.json": manifest("alice.note")}, "v1.0.0")
        b = self.repo(BOB)
        self.found = [BOB, ALICE]
        for n, evil in enumerate((text.replace('"Sample"', '"\\ud800"'), text[:-1] + ', "x-a": 1e999}', text[:-1] + ', "x-a": ' + "9" * 5000 + "}",
                                  text[:-1] + ', "x-a": ' + "[" * 20000 + "]" * 20000 + "}")):
            with self.subTest(n):
                b.commit({"extension.json": evil}, f"v1.0.{n}")
                self.assertEqual(["alice.note"], [e["id"] for e in self.index()[0]])
        with mock.patch.object(tool, "index_repository", side_effect=[KeyError("x"), []]):
            _, log = self.index()
        self.assertIn("예상하지 못한 오류 KeyError", log)

    def test_같은_태그면_다시_받지_않고_잠깐_안_되면_지난번_것을_둔다(self):
        r = self.repo(ALICE)
        r.commit({"extension.json": manifest("alice.note")}, "v1.0.0")
        self.found = [ALICE]
        before, _ = self.index()
        with mock.patch.object(self.forge, "fetched", side_effect=AssertionError("받지 않아야 함")):
            self.assertEqual(before, self.index(before)[0])
        os.rename(r.dir, self.tmp / "away")
        after, log = self.index(before)
        self.assertEqual(before, after)
        self.assertIn("지난번 것을 그대로", log)
        os.rename(self.tmp / "away", r.dir)
        r.commit({"extension.json": manifest("alice.note", "1.1.0")}, "v1.1.0")
        self.assertEqual("1.1.0", self.index(before)[0][0]["version"])
        self.found = []   # 토픽을 떼면 내려간다
        self.assertEqual([], self.index(before)[0])

    def test_앱이_읽지_못할_항목은_색인이_거른다(self):
        """올리는 쪽은 항목 하나만 틀려도 목록을 모두 거절한다. 저장소 하나가 그것으로 색인을 멈출 수 없어야 한다"""
        self.repo(ALICE).commit({"extension.json": manifest("alice.note")}, "v1.0.0")
        self.repo(BOB).commit({"한글 폴더/extension.json": manifest("bob.x"), "-x/extension.json": manifest("bob.y")}, "v1.0.0")
        self.found = [BOB, ALICE]
        entries, log = self.index()
        with self.said():
            tool.recheck(self.out, self.tmp / "again.json", self.checker)
        self.assertEqual(self.out.read_bytes(), (self.tmp / "again.json").read_bytes())
        self.assertIn("alice.note", [e["id"] for e in entries])
        self.assertIn(f"뺌 {BOB} 한글 폴더", log)
        stale = {**entries[0], "manifest": {**entries[0]["manifest"], "wat": 1}}   # 규칙이 바뀌기 전에 올라간 항목
        self.assertEqual(entries, self.index([stale])[0])

    def test_올리는_쪽은_틀린_항목이_든_목록을_거절한다(self):
        self.repo(ALICE).commit({"extension.json": manifest("alice.note")}, "v1.0.0")
        self.found = [ALICE]
        (good,), _ = self.index()
        bad = {
            "모르는 항목": {"manifest": {**good["manifest"], "wat": 1}},
            "항목과 다름": {"manifest": {**good["manifest"], "version": "9.0.0"}},
            "permissions/mcp 는 공식": {"manifest": {**good["manifest"], "permissions": {"mcp": "terminal"}}},
            "앱의 기능 search-box": {"manifest": {**good["manifest"], "settings": [{"id": "s", "type": "builtin", "builtin": "search-box"}]}},
            "alice.<이름>": {"id": "bob.note", "manifest": {**good["manifest"], "id": "bob.note"}},
            "목록 밖 확장의 저장소가 아님": {"repository": tool.HOME},
            "판 번호 꼴의 태그": {"tag": "nightly"},
            "항목의 꼴이 다름": {"replaces": [{"id": "ssh", "repository": tool.HOME}]},
            "/commit": {"commit": "main"},
        }
        out = self.tmp / "checked.json"
        for why, change in bad.items():
            with self.subTest(why), self.assertRaises(tool.Wrong) as problem:
                self.recheck([good, {**good, **change}], out)
            self.assertIn(why, str(problem.exception))
        for entries in ([good, good], [1], {}):
            with self.assertRaises(tool.Wrong):
                self.recheck(entries, out)
        self.assertFalse(out.exists())
        self.recheck([good], out)
        self.assertEqual([good], json.loads(out.read_bytes())["extensions"])

    def recheck(self, entries, out):
        made = self.tmp / "made.json"
        made.write_text(json.dumps({"format": 1, "extensions": entries}))
        with self.said(), mock.patch.object(tool, "git", side_effect=AssertionError("git 을 부르지 않아야 함")):
            tool.recheck(made, out, self.checker)

    def test_검색이_끝까지_못_찾았으면_목록을_만들지_않는다(self):
        self.forge.json = lambda url: {"total_count": 0, "incomplete_results": True, "items": []}
        with self.assertRaises(tool.Unreachable):
            tool.community(self.out, None, self.checker)
        self.assertFalse(self.out.exists())

    def test_쪽을_넘기며_모두_읽는다(self):
        names = [f"https://github.com/a/r{i}" for i in range(250)]
        asked = []

        def answer(url):
            page = int(url.split("page=")[-1])
            asked.append(page)
            return {"total_count": 250, "incomplete_results": False, "items": [{"html_url": n, "private": False} for n in names[(page - 1) * 100:page * 100]]}
        self.forge.json = answer
        self.assertEqual((names, [1, 2, 3]), (self.forge.topic(), asked))

    def test_같은_id_는_먼저_오른_저장소가_지킨다(self):
        other = "https://github.com/alice/other"
        for url in (ALICE, other):
            self.repo(url).commit({"extension.json": manifest("alice.note")}, "v1.0.0")
        self.found = [ALICE]
        before, _ = self.index()
        self.found = [other, ALICE]
        self.assertEqual([ALICE], [e["repository"] for e in self.index(before)[0]])
        self.assertEqual([other], [e["repository"] for e in self.index()[0]])
        self.found = [other]   # 먼저 오른 쪽이 토픽을 떼면 넘어간다
        self.assertEqual([other], [e["repository"] for e in self.index(before)[0]])

    def test_시간이나_자리가_모자라면_남은_수를_적는다(self):
        for url, owner in ((ALICE, "alice"), (BOB, "bob")):
            self.repo(url).commit({"extension.json": manifest(f"{owner}.x")}, "v1.0.0")
        self.found = [ALICE, BOB]
        ticks = iter([0, 1, tool.COMMUNITY_SECONDS])
        entries, log = self.index(clock=lambda: next(ticks))
        self.assertEqual(["alice.x"], [e["id"] for e in entries])
        self.assertIn("보지 못한 저장소 1 개", log)
        with mock.patch.object(tool, "MAX_LIST", 1024 + 900):
            entries, log = self.index()
        self.assertEqual(["alice.x"], [e["id"] for e in entries])
        self.assertIn("넣지 못한 확장 1 개", log)


class 로그(Case):
    def test_남의_글로_runner_에_명령하지_못한다(self):
        self.assertEqual("a?: :error: :b?", tool.clean("a\n::error::b\r"))
        with self.said() as out:
            tool.say("이름\n::add-mask::x")
        self.assertEqual(1, out.getvalue().count("\n"))
        self.assertNotIn("::", out.getvalue())


if __name__ == "__main__":
    unittest.main()
