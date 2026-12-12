#!/usr/bin/env python3
"""git 훅(tools/git-hooks)·tools/gh·tools/claude-gh-guard 의 시험. 쓰는 법: python3 tools/guards-test.py

임시 저장소에 훅을 켜고 지어낸 값을 심어, 정말 막는지 본다.
"""
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

TOOLS = Path(__file__).resolve().parent
HOST = "zebra-lamp"  # 지어낸 호스트 이름
LAN = "192." + "168.7.9"


class Case(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        base = Path(tmp.name).resolve()
        self.repo, self.remote, self.home, self.bin = (base / n for n in ("repo", "remote.git", "home", "bin"))
        for d in (self.repo, self.home, self.bin):
            d.mkdir()
        self.values = self.home / ".config/pocketop/privacy-values.txt"
        self.values.parent.mkdir(parents=True)
        self.values.write_text(HOST + "\n")
        self.values.chmod(0o600)
        self.sent = base / "sent.txt"
        fake = self.bin / "gh"
        fake.write_text(f'#!/bin/sh\nprintf "%s\\n" "$@" > "{self.sent}"\ncase " $* " in *" - "*) cat >> "{self.sent}";; esac\n')
        fake.chmod(0o755)
        self.env = {
            "PATH": f"{self.bin}:{os.environ['PATH']}", "HOME": str(self.home), "LC_ALL": "C.UTF-8", "PYTHONDONTWRITEBYTECODE": "1",
            "GIT_CONFIG_GLOBAL": "/dev/null", "GIT_CONFIG_SYSTEM": "/dev/null",
            "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t", "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t",
        }

    def run_in_repo(self, *cmd, stdin=""):
        r = subprocess.run(cmd, cwd=self.repo, env=self.env, input=stdin, capture_output=True, text=True)
        return r.returncode, r.stdout + r.stderr


class GitHooks(Case):
    def setUp(self):
        super().setUp()
        (self.repo / "tools").mkdir()
        for name in ("privacy-check", "privacy-check-allow.txt"):
            shutil.copy2(TOOLS / name, self.repo / "tools")
        shutil.copytree(TOOLS / "git-hooks", self.repo / "tools/git-hooks")
        self.ok("git", "init", "-q", "-b", "main")
        self.ok("git", "init", "-q", "--bare", str(self.remote))
        self.ok("git", "remote", "add", "origin", str(self.remote))
        self.ok("git", "config", "core.hooksPath", "tools/git-hooks")
        self.ok("git", "add", "-A")
        self.ok("git", "commit", "-qm", "처음")
        self.ok("git", "push", "-q", "origin", "main")

    def ok(self, *cmd):
        code, out = self.run_in_repo(*cmd)
        self.assertEqual(code, 0, out)

    def refused(self, by, *cmd):
        code, out = self.run_in_repo(*cmd)
        self.assertNotEqual(code, 0, out)
        self.assertIn(by, out)
        self.assertNotIn(HOST, out)

    def test_pre_commit_refuses_value_in_file_or_only_in_index(self):
        for text in (HOST, LAN):
            with self.subTest(text):
                (self.repo / "a.txt").write_text(text)
                self.ok("git", "add", "a.txt")
                self.refused("pre-commit: 커밋 거부", "git", "commit", "-qm", "글")
                (self.repo / "a.txt").write_text("고침\n")  # 인덱스에는 남아 있다
                self.refused("pre-commit: 커밋 거부", "git", "commit", "-qm", "글")
        self.ok("git", "commit", "-qam", "글")

    def test_pre_commit_refuses_without_value_list(self):
        self.values.unlink()
        self.refused("개인 값 목록이 없다", "git", "commit", "-q", "--allow-empty", "-m", "글")

    def test_commit_msg_refuses_value_and_tool_trailer(self):
        self.refused("commit-msg: 커밋 거부", "git", "commit", "-q", "--allow-empty", "-m", f"{HOST} 에서 고침")
        self.refused("도구 꼬리말", "git", "commit", "-q", "--allow-empty", "-m", "글\n\nCo-Authored-By: 누구")
        self.ok("git", "commit", "-q", "--allow-empty", "-sm", "글")

    def test_pre_push_refuses_value_already_removed_by_a_later_commit(self):
        self.ok("git", "checkout", "-q", "-b", "side")
        (self.repo / "a.txt").write_text(HOST)
        self.ok("git", "add", "-A")
        self.ok("git", "commit", "-q", "--no-verify", "-m", "글")
        (self.repo / "a.txt").write_text("지움\n")
        self.ok("git", "commit", "-qam", "지움")
        self.refused("pre-push: push 거부", "git", "push", "-q", "origin", "side")
        self.assertEqual(self.run_in_repo("git", "ls-remote", "--heads", "origin", "side")[1], "")

    def test_pre_push_refuses_branch_without_changes_but_lets_deletion_pass(self):
        self.refused("origin/main 과 같음", "git", "push", "-q", "origin", "main:side")
        self.ok("git", "commit", "-q", "--allow-empty", "-m", "글")
        self.ok("git", "push", "-q", "--no-verify", "origin", "main:side")
        self.ok("git", "push", "-q", "origin", ":side")


class Gh(Case):
    def gh(self, *args, stdin=""):
        code, out = self.run_in_repo(sys.executable, str(TOOLS / "gh"), *args, stdin=stdin)
        sent = self.sent.read_text() if self.sent.exists() else None
        self.sent.unlink(missing_ok=True)
        return code, out, sent

    def test_value_anywhere_in_the_text_is_not_sent(self):
        (self.repo / "body.md").write_text(f"첫 줄\n{HOST}\n")
        for args in (
            ("issue", "create", "--title", HOST, "--body", "글"), ("issue", "create", f"--title={HOST}", "--body", "글"),
            ("pr", "create", "-t", "글", "-b", LAN), ("pr", "create", "-t", "글", f"-b{LAN}"),
            ("issue", "comment", "5", "--body-file", "body.md"), ("issue", "comment", "5", "--body-file=body.md"),
            ("issue", "comment", "5", "-F", "body.md"), ("issue", "comment", "5", "-Fbody.md"),
            ("pr", "edit", "5", "--title", HOST), ("release", "create", "v1", "--notes-file", "body.md"),
            ("api", "repos/o/r/issues/1", "-f", f"body={HOST}"), ("api", "repos/o/r/issues/1", "-F", "body=@body.md"),
            ("api", "repos/o/r/issues/1", "--input", "body.md"),
        ):
            with self.subTest(args[:2] + args[-2:]):
                code, out, sent = self.gh(*args)
                self.assertEqual((code, sent), (1, None), out)
                self.assertNotIn(HOST, out)
        code, out, sent = self.gh("issue", "comment", "5", "--body-file", "-", stdin=HOST)
        self.assertEqual((code, sent), (1, None), out)

    def test_clean_text_is_sent_unchanged(self):
        args = ["issue", "comment", "5", "-R", f"{HOST}/pocketop", "--body", "글 하나"]  # 저장소 이름은 올리는 글이 아니다
        code, out, sent = self.gh(*args)
        self.assertEqual((code, sent), (0, "\n".join(args) + "\n"), out)
        code, out, sent = self.gh("issue", "comment", "5", "--body-file", "-", stdin="표준 입력 글")
        self.assertTrue(code == 0 and sent.endswith("표준 입력 글"), out)

    def test_text_it_cannot_see_is_refused(self):
        for args in (("pr", "create", "--fill"), ("issue", "create"), ("issue", "create", "--web", "--body", "글"),
                     ("issue", "comment", "5", "--body-file", "none.md")):
            with self.subTest(args):
                self.assertEqual(self.gh(*args)[::2], (1, None))

    def test_without_value_list_nothing_is_sent(self):
        self.values.unlink()
        self.assertEqual(self.gh("issue", "comment", "5", "--body", "글")[::2], (1, None))

    def test_reading_passes(self):
        self.assertEqual(self.gh("issue", "view", "5", "--web")[0], 0)


class ClaudeGuard(Case):
    def guard(self, command):
        return self.run_in_repo(sys.executable, str(TOOLS / "claude-gh-guard"), stdin=json.dumps({"tool_input": {"command": command}}))[0]

    def test_posting_with_bare_gh_is_blocked(self):
        for c in ("gh issue create -t x -b y", "cd x && gh pr comment 5 -b y", "GH_REPO=o/r gh pr edit 5", "/usr/bin/gh release create v1",
                  "gh api repos/o/r/issues/1 -f body=x", "for i in 1 2; do gh issue close $i; done", "x=$(gh pr create -t x)",
                  "gh -R o/r issue comment 5 -b y"):
            with self.subTest(c):
                self.assertEqual(self.guard(c), 2)

    def test_reading_and_wrapper_pass(self):
        for c in ("gh issue view 5", "gh pr list", "gh api repos/o/r/issues", "tools/gh issue create -t x -b y", "grep 'gh pr create' a.md",
                  "ls"):
            with self.subTest(c):
                self.assertEqual(self.guard(c), 0)


if __name__ == "__main__":
    unittest.main()
