#!/usr/bin/env python3
"""tools/privacy-check 의 시험. 쓰는 법: python3 tools/privacy-check-test.py

도구를 명령으로 돌려 출력과 종료 코드만 본다. 심는 값은 문서용 예시 주소와 지어낸 값뿐이다.
허용 목록에 없는 모양은 이 파일이 검사에 걸리지 않게 조각을 이어 만든다.
"""
import hashlib
import os
import subprocess
import sys
import tempfile
import unicodedata
import unittest
from pathlib import Path

TOOL = Path(__file__).resolve().with_name("privacy-check")
IP = "192.0.2.17"
TAILNET = "100." + "101.102.103"
TS_HOST = "devbox.tail0000" + ".ts.net"
EMAIL = "someone" + "@mail.test"
HOME_DIR = "/home/" + "somebody"
MAC = ":".join(["02", "00", "5e", "10", "20", "30"])
IPV6 = "2001:db8:" + ":17"
HOST = "zebra-lamp"  # 지어낸 호스트 이름
LOGIN = "zebra77"  # 지어낸 GitHub 계정


class Case(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name).resolve()
        self.dir = self.base / "work"
        self.dir.mkdir()
        self.home = self.base / "home"
        self.home.mkdir()
        self.allow = self.base / "allow.txt"
        self.allow.write_text("")
        self.put("README.md", "글\n")  # 빈 폴더는 검사한 것이 아니라서 실패한다
        self.env = {
            "PATH": os.environ["PATH"], "HOME": str(self.home), "LC_ALL": "C.UTF-8",
            "GIT_CONFIG_GLOBAL": "/dev/null", "GIT_CONFIG_SYSTEM": "/dev/null",
            "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t", "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t",
        }

    def put(self, name, content):
        p = self.dir / name
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(content if isinstance(content, bytes) else content.encode())
        return p

    def values(self, text):
        p = self.home / ".config/pocketop/privacy-values.txt"
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(text)
        p.chmod(0o600)
        return p

    def git(self, *args):
        return subprocess.run(["git", "-C", str(self.dir), *args], env=self.env, check=True,
                              capture_output=True, text=True).stdout.strip()

    def commit(self, msg="글"):
        self.git("add", "-A")
        self.git("commit", "-q", "--allow-empty", "-m", msg)
        return self.git("rev-parse", "--short=10", "HEAD")

    def run_tool(self, *args, stdin=None, allow=True):
        cmd = [sys.executable, str(TOOL), *(["--allow", str(self.allow)] if allow else []), *args]
        give = {"stdin": subprocess.DEVNULL} if stdin is None else {"input": stdin}
        r = subprocess.run(cmd, cwd=self.dir, env=self.env, capture_output=True, text=True, **give)
        return r.returncode, r.stdout + r.stderr


class Folder(Case):
    def test_planted_ip_is_found_with_value_hidden(self):
        self.put("a/b.txt", f"첫 줄\n서버 {IP}\n")
        code, out = self.run_tool()
        self.assertEqual(code, 1, out)
        self.assertIn("a/b.txt:2: ipv4", out)
        self.assertNotIn(IP, out)

    def test_each_shape_is_found(self):
        for kind, text in {
            "tailnet": TAILNET, "ts.net": TS_HOST, "email": EMAIL, "home": HOME_DIR + "/x", "mac": MAC,
            "ipv6": IPV6,
        }.items():
            with self.subTest(kind):
                code, out = self.run_tool("--stdin", stdin=f"앞 {text} 뒤\n")
                self.assertEqual(code, 1, out)
                self.assertIn(f"(표준 입력):1: {kind}", out)
                self.assertNotIn(text, out)

    def test_shape_is_found_next_to_korean_colon_or_escape(self):
        """한국어 글은 값에 조사를 붙여 쓰고, 로그는 ':' 을, 소스는 \\n 을 붙여 쓴다."""
        shapes = {"ipv4": IP, "tailnet": TAILNET, "ts.net": TS_HOST, "email": EMAIL, "home": HOME_DIR, "mac": MAC,
                  "ipv6": IPV6}
        for kind, v in shapes.items():
            for text in (f"{v}으로 보낸다", f"주소는{v}", f"64 bytes from {v}: icmp_seq=1", f"addr:{v}", f"iface:{v}",
                         f'"줄\\n{v}\\n"', f"접속...{v}", f"{v}.", f"({v})", f"_{v}_" if kind != "email" else v):
                if text.startswith("_") and kind in ("ipv6", "mac"):
                    continue  # 낱말 속
                with self.subTest(text.replace(v, kind)):
                    code, out = self.run_tool("--stdin", stdin=text)
                    self.assertEqual(code, 1, out)
                    self.assertIn(f": {kind}\n", out)

    def test_escaped_home_paths_are_found(self):
        name = "somebody"
        for text in (f"\\/home\\/{name}\\/x", f"%2Fhome%2F{name}%2Fx", f"%2fUsers%2f{name}", f"projects/-home-{name}-src",
                     f"-Users-{name}-src", "/home/" + "홍길동/x"):
            with self.subTest(text):
                self.assertIn(": home", self.run_tool("--stdin", stdin=text)[1])

    def test_windows_and_mac_home_paths_are_found(self):
        for text in ("C:\\Users" + "\\somebody", "/Users" + "/somebody", "C:\\\\Users" + "\\\\somebody"):
            with self.subTest(text):
                self.assertEqual(self.run_tool("--stdin", stdin=text)[0], 1)

    def test_lookalikes_pass(self):
        fingerprint = ":".join(["ab"] * 20)
        self.put("a.txt", "판 1.2.3 · 300.1.1.1 · 1.2.3.4.5 · icon@2x.png · mapper@4.0.so · api/users/o · std::vector · "
                 f"12:30:45 · go-home-screen · --home-dir · fd00:zz · {fingerprint} · /home/$USER · /home/<계정>\n")
        code, out = self.run_tool()
        self.assertEqual(code, 0, out)

    def test_long_single_line_is_checked_quickly(self):
        """압축된 JS·base64 같은 한 줄. 정규식이 제곱으로 돌면 몇 분이 걸린다."""
        self.put("min.js", "a" * 300_000 + " " + "a.b-" * 100_000 + " " + "ab:" * 100_000 + " " + IP)
        r = subprocess.run([sys.executable, str(TOOL), "--allow", str(self.allow)], cwd=self.dir, env=self.env,
                           stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=10)
        self.assertEqual(r.returncode, 1, r.stderr)

    def test_show_prints_the_value(self):
        self.assertIn(IP, self.run_tool("--stdin", "--show", stdin=IP)[1])

    def test_hit_in_file_name_is_found_and_hidden(self):
        self.put(f"log-{IP}/x.txt", "없음")
        code, out = self.run_tool()
        self.assertEqual(code, 1, out)
        self.assertNotIn(IP, out)

    def test_utf16_and_binary_contents_are_checked(self):
        self.put("win.txt", f"주소 {IP}\r\n".encode("utf-16"))
        self.put("blob.bin", b"\0\1\2" + HOME_DIR.encode() + b"/src\0\xff")
        code, out = self.run_tool()
        self.assertEqual(code, 1, out)
        self.assertIn("win.txt:1: ipv4", out)
        self.assertIn("blob.bin: home", out)

    def test_symlink_target_is_checked(self):
        (self.dir / "link").symlink_to(HOME_DIR + "/x")
        self.assertIn("link:1: home", self.run_tool()[1])

    def test_files_it_cannot_see_into_are_announced(self):
        self.put("shot.png", b"\x89PNG\r\n\x1a\n\0\0")
        code, out = self.run_tool()
        self.assertEqual(code, 0, out)
        self.assertIn("속을 보지 못한 파일 1개", out)
        self.assertIn("shot.png", out)

    def test_names_of_files_it_cannot_see_into_are_masked(self):
        self.put(f"{IP}/shot.png", b"\x89PNG\r\n\x1a\n\0\0")
        self.assertNotIn(IP, self.run_tool()[1])

    def test_nothing_checked_is_not_a_pass(self):
        empty = self.base / "empty"
        empty.mkdir()
        self.assertEqual(self.run_tool(str(empty))[0], 2)
        self.assertEqual(self.run_tool(".", str(empty))[0], 2)
        for text in ("", "\n \n"):  # 앞 명령(gh)이 실패한 파이프
            self.assertEqual(self.run_tool("--stdin", stdin=text)[0], 2)

    def test_input_that_would_be_ignored_is_refused(self):
        self.assertEqual(self.run_tool(stdin=IP)[0], 2)  # --stdin 을 빠뜨림
        self.assertEqual(self.run_tool("--stdin", "README.md", stdin="글")[0], 2)
        self.assertEqual(self.run_tool(".", stdin="")[0], 0)  # 볼 곳을 적으면 파이프가 이어져 있어도 된다

    @unittest.skipIf(os.geteuid() == 0, "root 는 다 읽는다")
    def test_unreadable_folder_is_an_error_not_a_pass(self):
        locked = self.dir / "locked"
        locked.mkdir()
        locked.chmod(0)
        self.addCleanup(locked.chmod, 0o700)
        self.assertEqual(self.run_tool()[0], 2)

    def test_missing_path_is_an_error_not_a_pass(self):
        self.assertEqual(self.run_tool("no-such")[0], 2)


class Values(Case):
    def test_private_value_is_found_by_number_only(self):
        self.values(f"# 설명\n\nother-thing\n{HOST}\n")
        self.put("a.txt", f"ssh {HOST.upper()}-2\n")
        code, out = self.run_tool()
        self.assertEqual(code, 1, out)
        self.assertIn("a.txt:1: 개인값#4", out)
        self.assertNotIn(HOST, out.lower())

    def test_short_value_is_found_only_as_a_word(self):
        self.values("zeb\n")
        self.assertEqual(self.run_tool("--stdin", stdin="zebra unzeb zeb1")[0], 0)
        for text in ("com.zeb.app", "com_zeb_app", "ssh zeb", "Zeb-pc", "zeb의 폰"):
            with self.subTest(text):
                self.assertEqual(self.run_tool("--stdin", stdin=text)[0], 1)

    def test_value_next_to_korean_or_escape_is_found(self):
        self.values(f"zeb\n{HOST}\n")
        for text in ("zeb로", "줄\\nzeb", f"{HOST}에서", f"\\n{HOST}"):
            with self.subTest(text):
                self.assertEqual(self.run_tool("--stdin", stdin=text)[0], 1)

    def test_short_value_inside_binary_is_found(self):
        self.values("zeb\n")
        self.put("a.bin", b"\0\1zeb\0\2")
        self.assertIn("a.bin: 개인값#1", self.run_tool()[1])

    def test_list_saved_with_bom_still_works(self):
        self.values("\ufeff" + HOST + "\n")
        self.assertEqual(self.run_tool("--stdin", "--require-values", stdin=HOST)[0], 1)

    def test_comment_after_value_is_refused(self):
        """'값  # 설명' 을 통째로 값으로 여기면 말없이 아무것도 못 찾는다."""
        self.values(f"other-thing\n{HOST}  # 거실\n")
        code, out = self.run_tool()
        self.assertEqual(code, 2, out)
        self.assertIn("2번째", out)
        self.assertNotIn(HOST, out)

    def test_value_in_decomposed_korean_file_name_is_hidden(self):
        self.values("얼룩말컴\n")
        self.put(unicodedata.normalize("NFD", "얼룩말컴.txt"), "얼룩말컴")
        code, out = self.run_tool()
        self.assertEqual(code, 1, out)
        self.assertNotIn("얼룩말컴", unicodedata.normalize("NFC", out))

    def test_git_error_does_not_show_the_value(self):
        self.values(HOST + "\n")
        code, out = self.run_tool("--history", str(self.base / HOST))
        self.assertEqual(code, 2, out)
        self.assertNotIn(HOST, out)

    def test_missing_values_file_is_announced(self):
        code, out = self.run_tool()
        self.assertEqual(code, 0, out)
        self.assertIn("개인 값 목록 없이 돌렸다", out)

    def test_require_values_refuses_missing_or_empty_list(self):
        self.assertEqual(self.run_tool("--require-values")[0], 2)
        self.values("# 글만\n")
        self.assertEqual(self.run_tool("--require-values")[0], 2)
        self.values(HOST + "\n")
        self.assertEqual(self.run_tool("--require-values")[0], 0)

    def test_too_short_value_is_refused_without_printing_it(self):
        self.values("zq\n")
        code, out = self.run_tool()
        self.assertEqual(code, 2, out)
        self.assertNotIn("zq", out)

    def test_values_file_readable_by_others_is_announced(self):
        self.values(HOST).chmod(0o644)
        self.assertIn("600", self.run_tool()[1])


class Allow(Case):
    def test_allowed_span_passes_but_rest_of_line_does_not(self):
        self.values("zebra\n")
        self.allow.write_text("# 패키지 이름\n* io\\.example\\.zebra\\.app\nipv4 192\\.0\\.2\\.\\d+\n")
        self.put("ok.txt", f"io.example.zebra.app {IP}\n")
        code, out = self.run_tool()
        self.assertEqual(code, 0, out)
        self.put("bad.txt", "io.example.zebra.app zebra\n")
        code, out = self.run_tool()
        self.assertEqual(code, 1, out)
        self.assertIn("bad.txt:1: 개인값#1", out)
        self.assertNotIn("ok.txt", out)

    def test_allow_rule_does_not_cover_a_longer_value(self):
        self.allow.write_text("ipv4 192\\.0\\.2\\.1\n")
        self.assertEqual(self.run_tool("--stdin", stdin=IP)[0], 1)

    def test_broken_rule_is_an_error(self):
        for rule in ("ipv4 (", "nokind x", "ipv4", "file 개인값 abc a.otf", f"file nokind {'0' * 64} a", f"file 개인값 {'0' * 64}"):
            with self.subTest(rule):
                self.allow.write_text(rule)
                self.assertEqual(self.run_tool("--stdin", stdin="")[0], 2)

    def test_file_rule_passes_one_kind_in_that_exact_content_only(self):
        """압축된 글꼴 바이트 속 우연한 일치: 경로와 내용이 모두 같을 때만, 적은 종류만."""
        self.values("zeb\n")
        font = b"\0\1zeb\0" + HOME_DIR.encode() + b"\0"
        self.put("fonts/a.otf", font)
        self.allow.write_text(f"file 개인값 {hashlib.sha256(font).hexdigest()} fonts/a.otf\n")
        code, out = self.run_tool()
        self.assertEqual(code, 1, out)
        self.assertNotIn("개인값", out)  # 적은 종류는 지나가고
        self.assertIn("fonts/a.otf: home", out)  # 다른 종류는 걸린다
        self.git("init", "-q", "-b", "main")
        self.commit()
        self.assertNotIn("개인값", self.run_tool("--history")[1])
        self.put("fonts/b.otf", font)  # 같은 내용, 다른 경로
        self.put("fonts/a.otf", font + b"\1")  # 같은 경로, 바뀐 내용
        out = self.run_tool()[1]
        self.assertIn("fonts/b.otf: 개인값#1", out)
        self.assertIn("\nfonts/a.otf: 개인값#1", "\n" + out)

    def test_repo_allow_list(self):
        """이 저장소의 허용 목록: 저장소 URL·패키지·문서용 주소는 지나가고 같은 계정의 다른 자리는 걸린다."""
        self.values(LOGIN + "\n")
        ok = (f"io.github.{LOGIN}.pocketop io/github/{LOGIN}/pocketop https://github.com/{LOGIN}/pocketop "
              f"{LOGIN} <1+{LOGIN}@users.noreply.github.com> "
              f"git@github.com 127.0.0.1 0.0.0.0 8.8.8.8 192.168.0.0/16 100.64.0.0/10 00:00:00:00:00:00 {IP} "
              "/home/ubuntu/x /home/ubuntu에 \\/home\\/ubuntu\\/x %2Fhome%2Fubuntu%2Fx /-home-ubuntu-src git@github.com에서")
        code, out = self.run_tool("--stdin", stdin=ok, allow=False)
        self.assertEqual(code, 0, out)
        # 종류마다 걸려야 하는 것: 허용 목록이 넓어지면 여기서 드러난다
        mail, ula = "someone" + "@mail.test", "fd12:3456:" + ":9"
        for bad in (mail, TS_HOST, HOME_DIR, "/home/" + "ubuntu2", "/home/" + "ubuntu-x", "/home/" + "ubuntu.old", MAC, ula,
                    LOGIN, f"https://github.com/{LOGIN}/other", LOGIN + "@mail.test", TAILNET, "192.168." + "0.10",
                    "203.0.114" + ".9"):
            with self.subTest(bad):
                self.assertEqual(self.run_tool("--stdin", stdin=bad, allow=False)[0], 1)

    def test_the_tool_and_its_allow_list_hold_no_private_shape(self):
        code, out = self.run_tool(str(TOOL.parent), allow=False)
        self.assertEqual(code, 0, out)


class Git(Case):
    def setUp(self):
        super().setUp()
        self.git("init", "-q", "-b", "main")

    def test_untracked_is_checked_and_ignored_is_not(self):
        self.put(".gitignore", "build/\n")
        self.put("build/x.txt", IP)
        self.assertEqual(self.run_tool()[0], 0)
        self.put("new.txt", IP)
        self.assertIn("new.txt:1: ipv4", self.run_tool()[1])

    def test_ignored_folder_named_on_purpose_is_checked(self):
        self.put(".gitignore", "build/\n")
        self.put("build/x.txt", IP)
        self.assertEqual(self.run_tool("build")[0], 1)

    def test_repo_inside_the_folder_is_checked(self):
        self.put("inner/x.txt", IP)
        self.git("init", "-q", "inner")
        self.assertIn("inner/x.txt:1: ipv4", self.run_tool()[1])

    def test_index_content_git_hides_from_diff_is_found(self):
        """skip-worktree(sparse checkout)·assume-unchanged 파일은 git diff 에 나오지 않는다."""
        for flag in ("--skip-worktree", "--assume-unchanged"):
            with self.subTest(flag):
                name = f"{flag[2:]}.txt"
                self.put(name, IP)
                self.git("add", name)
                self.git("update-index", flag, name)
                self.put(name, "고침")
                self.assertIn(f"(인덱스){name}:1: ipv4", self.run_tool()[1])

    def test_staged_content_hidden_by_later_edit_is_found(self):
        self.put("a.txt", IP)
        self.git("add", "a.txt")
        self.put("a.txt", "고침")
        code, out = self.run_tool()
        self.assertEqual(code, 1, out)
        self.assertIn("(인덱스)a.txt:1: ipv4", out)
        (self.dir / "a.txt").unlink()
        self.assertIn("(인덱스)a.txt:1: ipv4", self.run_tool()[1])

    def test_removed_value_is_found_in_history_with_its_commit(self):
        self.put("a.txt", f"x\n{IP}\n")
        first = self.commit()
        self.put("a.txt", "지움\n")
        self.commit()
        self.assertEqual(self.run_tool()[0], 0)
        code, out = self.run_tool("--history")
        self.assertEqual(code, 1, out)
        self.assertIn(f"{first}:a.txt:2: ipv4", out)
        self.assertNotIn(IP, out)

    def test_other_branch_binary_and_old_file_name_are_found_in_history(self):
        self.commit()
        self.git("checkout", "-q", "-b", "side")
        self.put("b.bin", b"\0\1" + HOME_DIR.encode() + b"\0")
        self.put(f"{IP}.txt", "x")
        self.commit()
        self.git("checkout", "-q", "main")
        out = self.run_tool("--history")[1]
        self.assertIn("b.bin: home", out)
        self.assertIn("(파일 이름)***.txt: ipv4", out)

    def test_tip_looks_only_at_what_it_reaches(self):
        self.commit()
        self.git("checkout", "-q", "-b", "side")
        self.put("a.txt", IP)
        self.commit()
        self.put("a.txt", "지움\n")
        self.commit()
        self.git("checkout", "-q", "main")
        self.assertEqual(self.run_tool("--history", "--tip", "HEAD")[0], 0)
        self.assertIn("a.txt:1: ipv4", self.run_tool("--history", "--tip", "side")[1])
        self.assertIn("a.txt:1: ipv4", self.run_tool("--history", "--tip", "main", "--tip", "side")[1])
        self.assertEqual(self.run_tool("--history", "--tip", "none")[0], 2)
        self.assertEqual(self.run_tool("--tip", "HEAD")[0], 2)

    def test_value_made_only_in_a_merge_is_found(self):
        self.put("a.txt", "1\n")
        self.commit()
        self.git("checkout", "-q", "-b", "side")
        self.put("b.txt", "2\n")
        self.commit()
        self.git("checkout", "-q", "main")
        self.put("c.txt", "3\n")
        self.commit()
        self.git("merge", "-q", "--no-commit", "side")
        self.put("a.txt", IP)
        self.commit()
        self.assertIn("a.txt:1: ipv4", self.run_tool("--history")[1])

    def test_messages_people_tags_and_branch_names_are_checked(self):
        self.env["GIT_AUTHOR_EMAIL"] = EMAIL
        c = self.commit(f"제목\n\n{IP} 고침")
        self.git("tag", "-a", "v1", "-m", TAILNET)
        self.git("branch", f"fix-{IP}")
        out = self.run_tool("--history")[1]
        self.assertIn(f"{c}:(커밋 글):3: ipv4", out)
        self.assertIn(f"{c}:(지은이): email", out)
        self.assertIn("(태그 글):1: tailnet", out)
        self.assertIn("(ref 이름): ipv4", out)
        self.assertNotIn(IP, out)

    def test_history_without_commits_is_an_error(self):
        self.assertEqual(self.run_tool("--history")[0], 2)

    def test_missing_object_in_history_is_an_error(self):
        self.commit()
        blob = self.git("rev-parse", "HEAD:README.md")
        obj = self.dir / ".git/objects" / blob[:2] / blob[2:]
        obj.chmod(0o600)
        obj.unlink()
        self.assertEqual(self.run_tool("--history")[0], 2)

    def test_replaced_object_does_not_hide_history(self):
        self.put("a.txt", IP)
        self.commit()
        old = self.git("rev-parse", "HEAD:a.txt")
        self.put("a.txt", "고침")
        self.commit()
        self.git("replace", old, self.git("rev-parse", "HEAD:a.txt"))
        self.assertIn("a.txt:1: ipv4", self.run_tool("--history")[1])

    def test_shallow_clone_and_non_repo_cannot_claim_history_is_clean(self):
        self.commit()
        self.commit()
        shallow = self.base / "shallow"
        self.git("clone", "-q", "--depth", "1", f"file://{self.dir}", str(shallow))
        self.assertEqual(self.run_tool("--history", str(shallow))[0], 2)
        self.assertEqual(self.run_tool("--history", str(self.home))[0], 2)


if __name__ == "__main__":
    unittest.main()
