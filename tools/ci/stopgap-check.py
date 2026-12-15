#!/usr/bin/python3
"""임시방편 검사 (#156): 증상만 막는 덧댐이 소리 없이 쌓이지 않게. 기준은 CODING_STANDARDS.md "임시방편".

1) 이슈 번호 없는 할 일 표시 — 실패 (CI). Pocketop 의 코드에서 주석의 TODO·FIXME·HACK·XXX 는 같은 줄에 이슈 번호(`#N`)가
   있어야 한다: `// TODO(#156): …`. 임시방편을 남기고 머지하려면 까닭 + 이슈가 있어야 한다는 머지 조건의 기계 쪽이다.
   보는 곳: android/app/src (com.droiddeck 포함), guest (상류 사본 guest/desktop 은 뺌), tools, .github.
   상류 코드는 보지 않는다: android/moonlight (Artemis), android/app/src/main/cpp/adrenotools.
2) --diff <기준>: 기준(예: origin/main)과 merge-base 이후 더한 줄에서 임시방편 후보를 경고한다 (종료 코드는 1) 의 것만).
   리뷰어가 '임시방편 표'를 채울 때 출발점으로 쓴다 — 후보일 뿐, 정당한 경계 처리도 걸린다.
     기다림   sleep·Thread.sleep·SystemClock.sleep·usleep·postDelayed·…Delayed·setTimeout·timeout 숫자 (재시도·지연으로 때우기)
     매직 수  상수 선언(static final·const·constexpr·#define·대문자 이름 =)이 아닌 줄의 세 자리 넘는 수·소수
     예외 덧댐 조건에 `&& !` 를 덧붙인 줄 (일반 규칙에 끼운 예외)
     플래그   새 boolean 필드·변수 (상태를 기억해 증상을 막는 플래그)
   할 일 표시(1) 는 diff 에서도 실패로 센다. 시험 파일(이름에 test, src/test, testdata)과 파이썬 docstring 은 할 일 표시만 본다.
   확장자 없는 파일은 셸·파이썬 shebang 이면 코드로 본다 (guest/rootfs/usr/local/sbin/*, tools/git-hooks/*).

usage: tools/ci/stopgap-check.py [저장소 폴더]          1) 만, 위반이면 1
       tools/ci/stopgap-check.py --diff <기준> [폴더]   1) + 2), 1) 이 있으면 1
       tools/ci/stopgap-check.py --selftest             예시 파일·diff 로 스스로 시험
"""
import ast
import os
import re
import subprocess
import sys
import tempfile

ROOTS = ["android/app/src", "guest", "tools", ".github"]
SKIP = ["android/moonlight/", "android/app/src/main/cpp/adrenotools/", "guest/desktop/", "tools/ci/stopgap-check.py"]
EXT = (".java", ".kt", ".c", ".cc", ".cpp", ".h", ".hpp", ".inc", ".sh", ".py", ".yml", ".yaml", ".ps1", ".kts", ".gradle")
MARK = re.compile(r"(?://|#(?!\d)|/\*|^\s*\*)\s.*?\b(TODO|FIXME|HACK|XXX)\b(?!\.md)|(?://|#(?!\d)|/\*)(TODO|FIXME|HACK|XXX)\b(?!\.md)")
ISSUE = re.compile(r"#\d+")

WAIT = re.compile(r"\b(?:Thread\.sleep|SystemClock\.sleep|usleep|nanosleep|sleep)\s*\(?\s*[\d\"'$]"
                  r"|\b(?:postDelayed|setTimeout|sendEmptyMessageDelayed|sendMessageDelayed)\s*\(|\btimeout\s+\d")
CONST = re.compile(r"\b(?:static\s+final|final\s+static|const|constexpr|#define)\b|^\s*(?:readonly\s+)?[A-Z][A-Z0-9_]+=|"
                   r"^\s*[A-Z][A-Z0-9_]+\s*=")
NUMBER = re.compile(r"(?<![\w.:#-])(?:\d{4,}|\d+\.\d+)(?:[fFdDlL]|ms|s)?\b(?![.:]\d)")   # 주소·시각·판 번호(1.2.3)는 뺌
EXCEPT = re.compile(r"&&\s*!")
FLAG = re.compile(r"^\s*(?:(?:private|protected|public|static|volatile|final)\s+)*boolean\s+\w+\s*[;=]|^\s*bool\s+\w+\s*[;=]")
TEST = re.compile(r"(^|/)(src/test|testdata)/|(^|/)[^/]*test[^/]*$", re.I)
COMMENT = re.compile(r"^\s*(?://|#|\*|/\*)")


SHEBANG = re.compile(rb"^#!\S*(?:/|\s)(?:ba|da|z)?sh\b|^#!\S*(?:/|env\s+)python")


def owned(path, root=None):
    """Pocketop 코드인가: 보는 폴더 안, 상류가 아님, 확장자가 코드이거나 확장자 없이 셸·파이썬 shebang (root 가 있을 때 첫 줄을 본다:
    guest/rootfs/usr/local/sbin/*, tools/git-hooks/*)"""
    path = path.replace(os.sep, "/")
    if not any(path.startswith(r + "/") or path == r for r in ROOTS) or any(path.startswith(s) for s in SKIP):
        return False
    if path.endswith(EXT):
        return True
    if root is None or "." in os.path.basename(path):
        return False
    try:
        with open(os.path.join(root, path), "rb") as f:
            return bool(SHEBANG.match(f.readline(200)))
    except OSError:
        return False


def doc_lines(root, path):
    """파이썬 파일의 docstring(모듈·클래스·함수 첫 문자열, 그 밖의 맨 문자열 문)이 차지하는 줄 번호. 못 읽으면 빈 집합"""
    if not path.endswith(".py"):
        try:
            with open(os.path.join(root, path), "rb") as f:
                if not re.match(rb"^#!\S*(?:/|env\s+)python", f.readline(200)):
                    return set()
        except OSError:
            return set()
    try:
        with open(os.path.join(root, path), encoding="utf-8", errors="replace") as f:
            tree_ = ast.parse(f.read())
    except (OSError, SyntaxError, ValueError):
        return set()
    lines = set()
    for node in ast.walk(tree_):
        if isinstance(node, ast.Expr) and isinstance(node.value, ast.Constant) and isinstance(node.value.value, str):
            lines.update(range(node.lineno, (node.end_lineno or node.lineno) + 1))
    return lines


def todo_bad(line):
    m = MARK.search(line)
    return bool(m) and not ISSUE.search(line[m.start(1) if m.group(1) else m.start(2):])


def tree(root):
    """1) 저장소의 Pocketop 코드에서 번호 없는 할 일 표시: [(경로, 줄 번호, 줄)]"""
    out = subprocess.run(["git", "-C", root, "ls-files"] + ROOTS, capture_output=True, text=True, check=True).stdout.split("\n")
    bad = []
    for rel in filter(None, out):
        if not owned(rel, root):
            continue
        try:
            with open(os.path.join(root, rel), encoding="utf-8", errors="replace") as f:
                for n, line in enumerate(f, 1):
                    if todo_bad(line):
                        bad.append((rel, n, line.strip()))
        except OSError:
            continue
    return bad


def added(root, base):
    """기준과 merge-base 이후 더한 줄: [(경로, 줄 번호, 줄)]"""
    mb = subprocess.run(["git", "-C", root, "merge-base", base, "HEAD"], capture_output=True, text=True, check=True).stdout.strip()
    diff = subprocess.run(["git", "-C", root, "diff", "-U0", "--no-color", mb, "--"] + ROOTS,
                          capture_output=True, text=True, check=True).stdout
    rows, path, n, docs = [], None, 0, set()
    for line in diff.split("\n"):
        if line.startswith("+++ "):
            path = line[6:] if line.startswith("+++ b/") else None
            path = path if path and owned(path, root) else None
            docs = doc_lines(root, path) if path else set()
        elif line.startswith("@@"):
            n = int(re.search(r"\+(\d+)", line).group(1))
        elif line.startswith("+") and path:
            rows.append((path, n, line[1:], n in docs))
            n += 1
    return rows


def candidates(rows):
    """2) 임시방편 후보: [(종류, 경로, 줄 번호, 줄)]"""
    out = []
    for path, n, line, *doc in rows:
        code = line.strip()
        if todo_bad(line):
            out.append(("할 일 표시에 이슈 번호 없음", path, n, code))
        if COMMENT.match(line) or TEST.search(path) or (doc and doc[0]):
            continue   # 시험 파일·파이썬 docstring 은 할 일 표시만 본다 (수·기다림은 시험 자료·설명이다)
        if WAIT.search(line):
            out.append(("기다림", path, n, code))
        if NUMBER.search(line) and not CONST.search(line):
            out.append(("매직 수", path, n, code))
        if EXCEPT.search(line):
            out.append(("예외 덧댐", path, n, code))
        if FLAG.search(line):
            out.append(("플래그", path, n, code))
    return out


def report_tree(bad):
    for path, n, line in bad:
        print("stopgap-check: %s:%d: 할 일 표시에 이슈 번호가 없음 — `TODO(#N): …` 로 (임시방편이면 까닭과 이슈를 남긴다): %s"
              % (path, n, line[:160]))
    return 1 if bad else 0


def main(argv):
    if argv[:1] == ["--selftest"]:
        return selftest()
    base = None
    if argv[:1] == ["--diff"]:
        if len(argv) < 2:
            print(__doc__.split("\n\n")[-1], file=sys.stderr)
            return 2
        base, argv = argv[1], argv[2:]
    root = argv[0] if argv else os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
    rc = report_tree(tree(root))
    if base:
        found = candidates(added(root, base))
        warn = [c for c in found if c[0] != "할 일 표시에 이슈 번호 없음"]
        for kind, path, n, code in warn:
            print("stopgap-check: 후보 [%s] %s:%d: %s" % (kind, path, n, code[:160]))
        print("stopgap-check: %s 이후 더한 줄의 임시방편 후보 %d (리뷰어가 ①임시방편 ②정당한 경계 처리 ③보류 로 가른다)" % (base, len(warn)))
    if rc == 0:
        print("stopgap-check: 이슈 번호 없는 할 일 표시 없음")
    return rc


def selftest():
    ok = True

    def check(name, got, want):
        nonlocal ok
        good = got == want
        ok = ok and good
        print("%s %s: %s" % ("ok  " if good else "FAIL", name, got if good else "%r != %r" % (got, want)))

    check("번호 없는 TODO 는 위반", todo_bad("    // TODO: 나중에 고침"), True)
    check("TODO(#156) 는 통과", todo_bad("    // TODO(#156): 근본 해법은 상류"), False)
    check("셸 주석의 FIXME", todo_bad("  # FIXME 재시도 대신 원인을"), True)
    check("주석이 아닌 글의 TODO 는 안 봄", todo_bad('    String s = "TODO 목록";'), False)
    check("파일 이름 TODO.md 는 할 일 표시가 아님", todo_bad("# 안내는 TODO.md"), False)
    check("앞에 이슈만 있는 줄도 표시 뒤에 번호가 있어야", todo_bad("// #12 TODO 고침"), True)
    check("상류 코드는 안 봄", (owned("android/moonlight/src/main/java/A.java"), owned("android/app/src/main/cpp/adrenotools/x.c"),
                               owned("guest/desktop/x.sh"), owned("android/app/src/main/java/io/github/gjaku1031/pocketop/A.java"), owned("README.md")),
          (False, False, False, True, False))
    rows = [("android/app/src/main/java/io/github/gjaku1031/pocketop/A.java", 1, l) for l in (
        "        Thread.sleep(300);",
        "        handler.postDelayed(this::retry, 1500);",
        "    private static final long WAIT_MS = 2500;",
        "        if (x > 1000) mHz = true;",
        "        if (ok && !heldSinceStreamExit) send();",
        "    private boolean heldSinceStreamExit;",
        "        // 1500ms 뒤에 다시 (주석의 수는 안 봄)",
        "        int i = 0;",
        "        // TODO 고침",
    )] + [("tools/dev/x.sh", 2, "sleep 2"), ("tools/dev/x.sh", 3, "timeout 30 gh pr checks"), ("tools/dev/x.sh", 4, "MAX=5000"),
          ("tools/dev/x.sh", 5, "ip=192.0.2.9 t=10:00:00.002 v=1.2.3"), ("tools/dev/x-test.sh", 6, "sleep 5; n=12345  # TODO 시험도")]
    kinds = sorted((k, r) for k, _, r, _ in [(c[0], c[1], c[3], 0) for c in candidates(rows)])
    check("diff 후보: 기다림·매직 수·예외 덧댐·플래그·번호 없는 TODO, 상수 선언·주석은 뺌", kinds, sorted([
        ("기다림", "Thread.sleep(300);"), ("기다림", "handler.postDelayed(this::retry, 1500);"), ("매직 수", "handler.postDelayed(this::retry, 1500);"),
        ("매직 수", "if (x > 1000) mHz = true;"), ("예외 덧댐", "if (ok && !heldSinceStreamExit) send();"),
        ("플래그", "private boolean heldSinceStreamExit;"), ("할 일 표시에 이슈 번호 없음", "// TODO 고침"),
        ("기다림", "sleep 2"), ("기다림", "timeout 30 gh pr checks"), ("할 일 표시에 이슈 번호 없음", "sleep 5; n=12345  # TODO 시험도")]))
    # 저장소 전체 검사: 임시 git 저장소에서 위반 파일 하나
    with tempfile.TemporaryDirectory() as d:
        env = dict(os.environ, GIT_CONFIG_GLOBAL="/dev/null", GIT_CONFIG_NOSYSTEM="1")
        os.makedirs(os.path.join(d, "tools/dev"))
        os.makedirs(os.path.join(d, "android/moonlight"))
        open(os.path.join(d, "tools/dev/a.sh"), "w").write("# TODO(#1): 됨\necho hi  # HACK 임시\n")
        open(os.path.join(d, "android/moonlight/B.java"), "w").write("// FIXME: 상류\n")
        os.makedirs(os.path.join(d, "tools/git-hooks"))
        os.makedirs(os.path.join(d, "guest/rootfs/etc"))
        open(os.path.join(d, "tools/git-hooks/pre-x"), "w").write("#!/bin/bash\n# FIXME 훅도 본다\n")
        open(os.path.join(d, "guest/rootfs/etc/hosts"), "w").write("# TODO 설정 파일은 코드가 아님\n")
        subprocess.run(["git", "init", "-q", d], check=True, env=env)
        subprocess.run(["git", "-C", d, "add", "-A"], check=True, env=env)
        check("저장소 검사: Pocketop 코드의 번호 없는 HACK·확장자 없는 셸 스크립트의 FIXME (상류·설정 파일은 안 봄)",
              sorted((p, n) for p, n, _ in tree(d)), [("tools/dev/a.sh", 2), ("tools/git-hooks/pre-x", 2)])
        # --diff: 파이썬 docstring 안의 수는 후보가 아님, 코드 줄의 수는 후보
        git = ["git", "-C", d, "-c", "user.name=t", "-c", "user.email=t@t"]
        subprocess.run(git + ["commit", "-qm", "기준"], check=True, env=env)
        subprocess.run(git + ["branch", "-q", "base"], check=True, env=env)
        open(os.path.join(d, "tools/dev/b.py"), "w").write(
            '"""모듈 설명: 1500ms 마다 본다\n\n2.5 박자\n"""\n\n\ndef f():\n    """3000 바이트"""\n    return g(1500)\n')
        open(os.path.join(d, "tools/git-hooks/pre-y"), "w").write('#!/usr/bin/env python3\n"""9999 설명"""\nx = h(7777)\n')
        subprocess.run(["git", "-C", d, "add", "-A"], check=True, env=env)
        got = sorted((k, p, n) for k, p, n, _ in candidates(added(d, "base")))
        check("diff: 파이썬 docstring 의 수는 빼고 코드 줄만 (확장자 없는 파이썬 포함)", got,
              [("매직 수", "tools/dev/b.py", 9), ("매직 수", "tools/git-hooks/pre-y", 3)])
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
