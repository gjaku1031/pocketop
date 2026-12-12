#!/usr/bin/env python3
"""DCO 검사 (#7): 커밋마다 글쓴이의 `Signed-off-by: 이름 <메일>` 줄이 있는지 본다. 하나라도 없으면 실패.

DCO(https://developercertificate.org/)는 "이 코드를 낼 권리가 있다" 는 서명이고, `git commit -s` 가 그 줄을 붙인다.
- 서명의 메일이 글쓴이나 커밋한 사람의 메일과 같아야 한다 (대소문자는 보지 않는다). 남의 이름으로 된 서명만 있으면 실패다.
- 부모가 둘 이상인 머지 커밋은 보지 않는다 (GitHub 이 만드는 것에는 서명이 없다).
- 실패 글에 메일은 적지 않는다 (CI 로그는 공개된다). 커밋과 제목만 적는다.

usage: tools/ci/dco-check.py <기준> <끝>   기준에는 없고 끝에는 있는 커밋 (git rev-list 기준..끝)
       tools/ci/dco-check.py --selftest    임시 저장소로 스스로 시험
"""
import os
import re
import subprocess
import sys
import tempfile

SIGN = re.compile(r"^Signed-off-by:[ \t]*\S.*<([^<>\s]+)>[ \t]*$", re.M | re.I)


def git(repo, *args, env=None):
    return subprocess.run(["git", "-C", repo, *args], check=True, capture_output=True, text=True, env=env).stdout


def check(repo, base, head):
    """(본 커밋 수, 서명이 없는 커밋 [(해시, 제목, 까닭)])"""
    bad = []
    commits = git(repo, "rev-list", "--reverse", "--no-merges", f"{base}..{head}", "--").split()
    for c in commits:
        author, committer, subject, body = git(repo, "show", "-s", "--format=%ae%x00%ce%x00%s%x00%B", c).split("\0", 3)
        signed = {m.lower() for m in SIGN.findall(body)}
        if not signed:
            bad.append((c[:10], subject, "Signed-off-by 줄이 없음"))
        elif not signed & {author.lower(), committer.lower()}:
            bad.append((c[:10], subject, "Signed-off-by 의 메일이 글쓴이와 다름"))
    return len(commits), bad


def main(repo, base, head):
    try:
        n, bad = check(repo, base, head)
    except subprocess.CalledProcessError as e:
        print("DCO 검사: git 이 실패함: " + e.stderr.strip(), file=sys.stderr)
        return 2
    for c, subject, why in bad:
        print(f"  {c} {subject}: {why}")
    if bad:
        print(f"DCO 검사 실패: 커밋 {n}개 가운데 {len(bad)}개. `git rebase --signoff {base[:10]}` 로 서명을 붙여 다시 올린다.")
        return 1
    print(f"DCO 검사 통과 (커밋 {n}개)")
    return 0


def selftest():
    with tempfile.TemporaryDirectory() as t:
        env = {**os.environ, "GIT_CONFIG_GLOBAL": "/dev/null", "GIT_CONFIG_SYSTEM": "/dev/null",
               "GIT_AUTHOR_NAME": "가", "GIT_AUTHOR_EMAIL": "a@example.com", "GIT_COMMITTER_NAME": "가", "GIT_COMMITTER_EMAIL": "a@example.com"}

        def commit(msg, *opt):
            git(t, "commit", "-q", "--allow-empty", "-m", msg, *opt, env=env)
            return git(t, "rev-parse", "HEAD").strip()

        def expect(what, base, head, want):
            got = [why for _, _, why in check(t, base, head)[1]]
            if len(got) != want:
                sys.exit(f"selftest: {what}: 걸린 것 {len(got)}개 (바라는 것 {want}): {got}")

        git(t, "init", "-q", "-b", "main", env=env)
        base = commit("시작 (서명 없음, 기준이라 보지 않는다)")
        signed = commit("서명함", "-s")
        expect("서명한 커밋", base, signed, 0)
        upper = commit("대소문자\n\nsigned-off-by: 가 <A@example.com>")
        expect("메일의 대소문자", signed, upper, 0)
        missing = commit("서명 없음")
        expect("서명 없는 커밋", upper, missing, 1)
        expect("앞의 커밋이 서명했어도", base, missing, 1)
        other = commit("남의 서명\n\nSigned-off-by: 나 <b@example.com>")
        expect("남의 서명만", missing, other, 1)
        inline = commit("글 속에 적기만 함\n\n이 커밋에는 Signed-off-by: 가 <a@example.com> 가 없다")
        expect("글 속의 말", other, inline, 1)
        git(t, "checkout", "-q", "-b", "side", signed, env=env)
        side = commit("곁가지", "-s")
        git(t, "checkout", "-q", "main", env=env)
        git(t, "reset", "-q", "--hard", upper, env=env)
        git(t, "merge", "-q", "--no-ff", "-m", "머지 (서명 없음)", side, env=env)
        expect("머지 커밋", base, "HEAD", 0)
    print("dco-check.py selftest 통과")


if __name__ == "__main__":
    if sys.argv[1:] == ["--selftest"]:
        selftest()
    elif len(sys.argv) == 3:
        sys.exit(main(os.getcwd(), sys.argv[1], sys.argv[2]))
    else:
        sys.exit(__doc__)
