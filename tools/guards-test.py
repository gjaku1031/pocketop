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

    def commit(self, text, *more):
        """훅을 거치지 않고 한 커밋. 값이 든 커밋이 이미 있는 꼴을 만든다."""
        (self.repo / "a.txt").write_text(text)
        self.ok("git", "add", "-A")
        self.ok("git", "commit", "-q", "--no-verify", "-m", "글", *more)

    def leaky_branch(self):
        self.ok("git", "checkout", "-q", "-b", "leaky")
        self.commit(HOST)

    def test_pre_push_ignores_what_is_not_being_pushed(self):
        self.leaky_branch()
        self.ok("git", "tag", "--no-sign", "-am", HOST, "leaky-tag")
        self.ok("git", "checkout", "-q", "-b", "side", "main")
        self.commit("깨끗함\n")
        self.ok("git", "push", "-q", "origin", "side")
        self.ok("git", "tag", "-am", "글", "v1")
        self.ok("git", "push", "-q", "origin", "v1")

    def test_pre_push_ignores_commits_the_remote_already_has(self):
        self.leaky_branch()
        self.commit("지움\n")
        self.ok("git", "push", "-q", "--no-verify", "origin", "leaky")
        self.commit("더함\n")
        self.ok("git", "push", "-q", "origin", "leaky")
        # 머지가 합친 브랜치의 값을 들여도, 그 부모가 이미 올라가 있으면 새로 새는 것이 아니다
        self.ok("git", "checkout", "-q", "-b", "side", "main")
        self.ok("git", "commit", "-q", "--allow-empty", "-m", "글")
        self.ok("git", "merge", "-q", "--no-verify", "--no-ff", "-m", "합침", "leaky~2")
        self.ok("git", "push", "-q", "origin", "side")

    def test_pre_push_refuses_value_however_it_is_pushed(self):
        self.leaky_branch()
        leaky = self.run_in_repo("git", "rev-parse", "HEAD")[1].strip()
        self.commit("지움\n")
        self.ok("git", "tag", "light")
        self.ok("git", "tag", "-am", "글", "heavy")
        self.ok("git", "checkout", "-q", "-b", "side", "main")
        self.commit("깨끗함\n")
        self.ok("git", "push", "-q", "origin", "side")
        self.ok("git", "branch", "clean")
        self.commit("깨끗함 둘\n")
        for refs in (["leaky"], ["leaky:refs/heads/new"], ["--force", "leaky:side"], [f"{leaky}:refs/heads/main"], ["light"], ["heavy"],
                     ["side", "leaky"], ["leaky", "side"], ["clean:other", "side", "heavy"], ["--all"], ["--mirror"],
                     [":side", "leaky"], ["leaky^{commit}:refs/heads/new"], ["leaky:refs/notes/x"]):
            with self.subTest(refs):
                before = self.run_in_repo("git", "ls-remote", "origin")
                self.refused("개인값#1", "git", "push", "-q", "origin", *refs)
                self.assertEqual(self.run_in_repo("git", "ls-remote", "origin"), before)

    def test_pre_push_refuses_value_in_message_author_file_name_tag_and_ref_name(self):
        def branch(name):
            self.ok("git", "checkout", "-q", "-B", name, "main")
        branch("m")
        self.commit("글", "-m", HOST)
        branch("a")
        self.commit("글", f"--author={HOST} <t>")
        branch("f")
        (self.repo / HOST).write_text("글")
        self.commit("글")
        branch("clean")
        self.commit("글")
        self.ok("git", "tag", "-am", HOST, "t")
        self.ok("git", "tag", "-am", "글", "tt", "t")  # 태그를 가리키는 태그
        self.ok("git", "push", "-q", "origin", "clean")
        for ref in ("m", "a", "f", "t", "tt", f"clean:refs/heads/{HOST}", f"clean:refs/tags/{HOST}"):
            with self.subTest(ref):
                self.refused("개인값#1", "git", "push", "-q", "origin", ref)

    def test_pre_push_refuses_value_made_only_in_the_merge(self):
        self.ok("git", "checkout", "-q", "-b", "other")
        (self.repo / "b.txt").write_text("글")
        self.ok("git", "add", "-A")
        self.ok("git", "commit", "-qm", "글")
        self.ok("git", "checkout", "-q", "-b", "side", "main")
        self.commit("글")
        self.ok("git", "merge", "-q", "--no-commit", "--no-ff", "other")
        self.commit(HOST)
        self.commit("지움\n")
        self.refused("개인값#1", "git", "push", "-q", "origin", "side")

    def test_pre_push_asks_the_remote_not_the_stale_tracking_ref(self):
        self.leaky_branch()
        self.ok("git", "push", "-q", "--no-verify", "origin", "leaky")
        leaky = self.run_in_repo("git", "rev-parse", "leaky")[1].strip()
        self.ok("git", "-C", str(self.remote), "branch", "-qD", "leaky")  # 값 때문에 GitHub 에서 지운 브랜치
        self.ok("git", "rev-parse", "origin/leaky")
        self.refused("개인값#1", "git", "push", "-q", "origin", "leaky")
        self.ok("git", "-C", str(self.remote), "update-ref", "refs/pull/1/head", leaky)  # PR 의 자리에는 남아 있다
        self.refused("개인값#1", "git", "push", "-q", "origin", "leaky")

    def test_pre_push_checks_the_whole_history_for_an_empty_remote(self):
        self.leaky_branch()
        self.commit("지움\n")
        empty = self.remote.with_name("empty.git")
        self.ok("git", "push", "-q", "--no-verify", "origin", "leaky")
        self.ok("git", "init", "-q", "--bare", str(empty))
        self.refused("개인값#1", "git", "push", "-q", str(empty), "leaky")
        self.ok("git", "push", "-q", str(empty), "main")

    def test_pre_push_refuses_when_it_cannot_tell_what_is_new(self):
        sha = self.run_in_repo("git", "rev-parse", "HEAD")[1].strip()
        line = f"HEAD {sha} refs/heads/main {'0' * 40}\n"
        for args, stdin in ((["origin", str(self.repo / "none")], line), (["origin", ""], line), ([], line),
                            (["origin", str(self.remote)], line + "이상한 줄 하나 더\n")):
            with self.subTest(args):
                code, out = self.run_in_repo("tools/git-hooks/pre-push", *args, stdin=stdin)
                self.assertEqual(code, 1, out)
        self.assertEqual(self.run_in_repo("tools/git-hooks/pre-push", "origin", str(self.remote), stdin=line)[0], 0)
        blob = self.run_in_repo("git", "rev-parse", "HEAD:tools/privacy-check")[1].strip()
        self.ok("git", "tag", "blob", blob)
        self.refused("커밋이 아닌 것", "git", "push", "-q", "origin", "blob")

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
        (self.repo / "clean.txt").write_text("글\n")
        for args in (
            ("issue", "create", "--title", HOST, "--body", "글"), ("issue", "create", f"--title={HOST}", "--body", "글"),
            ("pr", "create", "-t", "글", "-b", LAN), ("pr", "create", "-t", "글", f"-b{LAN}"),
            ("issue", "comment", "5", "--body-file", "body.md"), ("issue", "comment", "5", "--body-file=body.md"),
            ("issue", "comment", "5", "-F", "body.md"), ("issue", "comment", "5", "-Fbody.md"),
            ("pr", "edit", "5", "--title", HOST), ("release", "create", "v1", "--notes-file", "body.md"),
            ("api", "repos/o/r/issues/1", "-f", f"body={HOST}"), ("api", "repos/o/r/issues/1", "-F", "body=@body.md"),
            ("api", "repos/o/r/issues/1", "--input", "body.md"),
            # 묶은 짧은 깃발
            ("pr", "review", "5", "-cF", "body.md"), ("pr", "review", "5", "-aF", "body.md"), ("pr", "review", "-a", "-F", "body.md"),
            ("pr", "merge", "5", "-sdF", "body.md"), ("pr", "merge", "5", "-sdFbody.md"), ("pr", "merge", "5", "-sdF=body.md"),
            ("pr", "merge", "5", "-sb", HOST), ("pr", "create", "-t", "글", "-dF", "body.md"),
            ("release", "create", "v1", "-dF", "body.md"), ("release", "create", "v1", "-dpFbody.md"),
            ("api", "-iF", "body=@body.md", "repos/o/r/issues/1"), ("api", "repos/o/r/issues/1", f"-ifbody={HOST}"),
            # 모르는 깃발이 받은 파일
            ("some", "new", "-zF", "body.md"), ("some", "new", "--file", "body.md"), ("some", "new", "--file=body.md"),
            # 올리는 파일
            ("gist", "create", "body.md"), ("gist", "new", "-p", "body.md"), ("gist", "create", "-d", "글", "*.md"),
            ("gist", "edit", "1", "-a", "body.md"), ("release", "upload", "v1", "body.md"), ("release", "upload", "v1", "body.md#이름"),
            ("release", "upload", "v1", f"clean.txt#{HOST}"), ("release", "create", "v1", "-n", "글", "body.md"),
            # 깃발이 명령보다 앞에
            ("issue", f"--body={HOST}", "create", "-t", "글"), ("-R", "o/r", "issue", "comment", "5", "-F", "body.md"),
            # 저장소 주소와 --owner 의 자리 밖
            ("api", "-X", "PUT", f"repos/o/r/contents/{HOST}"), ("api", "-X", "POST", f"repos/o/r/issues?title={HOST}"),
            ("issue", "create", "-R", f"{HOST} 글", "-b", "글"), ("project", "item-create", "1", "--owner", "o", "--title", HOST),
            ("project", "item-create", "1", "--owner", f"{HOST}.local", "--title", "글"),
            ("project", "item-create", "1", "--title", f"--owner {HOST}"),
        ):
            with self.subTest(args[:2] + args[-2:]):
                code, out, sent = self.gh(*args)
                self.assertEqual((code, sent), (1, None), out)
                self.assertNotIn(HOST, out)
        for args in (("issue", "comment", "5", "--body-file", "-"), ("pr", "review", "5", "-cF", "-"), ("gist", "create", "-"),
                     ("api", "repos/o/r/issues/1", "-F", "body=@-")):
            with self.subTest(args):
                code, out, sent = self.gh(*args, stdin=HOST)
                self.assertEqual((code, sent), (1, None), out)

    def test_clean_text_is_sent_unchanged(self):
        args = ["issue", "comment", "5", "-R", f"{HOST}/pocketop", "--body", "글 하나"]  # 저장소 이름은 올리는 글이 아니다
        code, out, sent = self.gh(*args)
        self.assertEqual((code, sent), (0, "\n".join(args) + "\n"), out)
        code, out, sent = self.gh("issue", "comment", "5", "--body-file", "-", stdin="표준 입력 글")
        self.assertTrue(code == 0 and sent.endswith("표준 입력 글"), out)
        (self.repo / "clean.txt").write_text("글\n")
        for args in (
            ("pr", "review", "5", "-cF", "clean.txt"), ("pr", "merge", "5", "-sdF", "clean.txt"), ("release", "upload", "v1", "clean.txt#이름"),
            ("issue", "new", "-t", "글", "-b", "글"), ("gist", "create", "-p", "clean.txt"), ("api", "repos/o/r/issues/1", "-f", "body=@누구"),
            # 저장소 주인의 이름은 이 자리에서만
            ("project", "item-create", "1", "--owner", HOST, "--title", "글"), ("project", "item-add", "1", f"--owner={HOST}"),
            ("api", f"repos/{HOST}/pocketop/issues/1", "-f", "body=글"), ("issue", "create", "-t", "글", "-b", "글", "-a", HOST),
        ):
            with self.subTest(args):
                code, out, sent = self.gh(*args)
                self.assertEqual((code, sent), (0, "\n".join(args) + "\n"), out)

    def test_text_it_cannot_see_is_refused(self):
        for args in (("pr", "create", "--fill"), ("issue", "create"), ("issue", "create", "--web", "--body", "글"),
                     ("issue", "comment", "5", "--body-file", "none.md"), ("issue", "new"), ("pr", "new", "-t", "글"), ("-R", "o/r", "pr", "new"),
                     ("pr", "create", "-b", "글", "-df"), ("pr", "create", "-b", "글", "-dw"), ("gist", "create"), ("gist", "create", "-d", "글"),
                     ("gist", "edit", "1"), ("issue", "comment", "5", "--body-file", "/dev/null")):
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
                  "gh -R o/r issue comment 5 -b y",
                  "gh api repos/o/r/issues/1 \\\n  -f body=x", "gh \\\n issue create", "timeout 60 gh issue create", "timeout -s KILL 60 gh pr new",
                  "time gh pr create", "time -p gh pr create", "if ! gh issue create -t x; then :; fi", "! gh pr merge 5",
                  'bash -c "gh issue create -t x"', "bash -lc 'cd x && gh pr comment 5 -b y'", "timeout 9 sh -c 'gh issue create'",
                  "gh issue new -t x -b y", "gh pr new", "gh release new v1", "gh gist new a", "gh api 'repos/o/r/issues?a=1&b=2' -f body=x",
                  'gh api "repos/o/r/issues?a=1&b=2" --method POST', "gh api repos/o/r/issues -XPOST", "gh api repos/o/r/issues -iF body=@a",
                  "gh project item-create 1 --owner o --title x", "gh project item-edit --id 1", "gh release upload v1 a", "gh issue -R o/r close 5",
                  # 다른 글 사이에서 정말 도는 것
                  "cat > a.md <<'EOF'\n글\nEOF\ngh issue comment 5 -F a.md", "bash <<'EOF'\ngh issue create\nEOF",
                  "cat <<EOF | bash\ngh issue create\nEOF", "cat > a.md <<EOF\n$(gh issue create)\nEOF", "bash <<< 'gh issue create'",
                  "echo 'gh issue create' | sh", 'echo "$(gh issue create)"', 'echo "`gh issue create`"', "x=${y:-$(gh issue create)}",
                  "(gh issue create)", "{ gh issue create; }", "case x in a) gh issue create;; esac", "f() { gh issue create; }",
                  "> log gh issue create", "2>&1 gh issue create", "ls & gh issue create", "ls |& xargs gh issue close", "'gh' issue create",
                  "eval 'gh issue create'", "sudo -u x env A=b gh issue create", "echo $((1 << 2))\ngh issue create",
                  "ls # 설명 '\ngh issue create", "echo a#b; gh issue create", "find . -exec gh issue create -F {} \\;",
                  "tools/gh issue view 5; gh issue create",
                  # 나누지 못하는 글은 막는 쪽
                  "echo 'x ; gh issue create", "echo $(gh issue create"):
            with self.subTest(c):
                self.assertEqual(self.guard(c), 2)

    def test_reading_and_wrapper_pass(self):
        for c in ("gh issue view 5", "gh pr list", "gh api repos/o/r/issues", "tools/gh issue create -t x -b y", "grep 'gh pr create' a.md",
                  "ls", "", "/x/pocketop/tools/gh issue create -t x -b y", "timeout 60 /x/tools/gh issue create", '"$PWD"/tools/gh pr new',
                  "bash -c 'tools/gh issue create -b \"gh issue create\"'", "cat > a.md <<EOF\ngh issue create\nEOF",
                  "cat > a.md <<'EOF'\n`gh issue comment 5` 를 쓴다\ngh issue create\nEOF\nls",
                  "cat > a.md <<-'EOF'\n\tgh issue create\n\tEOF\ngh issue list", "# gh issue create\nls", "git commit -m 'x\ngh issue create'",
                  "git commit -m \"$(cat <<'EOF'\ngh issue create (it's)\nEOF\n)\"", "echo gh issue create",
                  "gh api repos/o/r/issues --paginate -q '.[] | .id'", "gh run watch 5", "gh repo clone o/r", "gh release download v1",
                  "gh auth status", "gh project item-list 1 --owner o", "gh search issues create", "gh issue list --search 'create -f'",
                  "gh label list | grep create", "timeout 60 gh run view 5 --log", "command -v gh", "gh pr view 5 2>&1 | grep create",
                  "echo 'it'; gh pr checks 5 && ls issue create"):
            with self.subTest(c):
                self.assertEqual(self.guard(c), 0)


if __name__ == "__main__":
    unittest.main()
