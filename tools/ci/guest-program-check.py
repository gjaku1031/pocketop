#!/usr/bin/python3
"""게스트 프로그램 검사 (#30): GuestCommand 와 LinuxRuntime.process·argv 로 바로 띄우는 것은 실행 파일(ELF)만.

지금 판에서 이들은 게스트의 ld.so 에 프로그램을 인자로 준다. ld.so 는 스크립트의 #! 를 읽지 않아 "invalid ELF header", 종료 값 127 로 끝난다.
컴파일·단위 시험·셸 시험은 모두 통과하고 폰에서만 안 된다 (12-13: 떠 있는 데스크탑의 키보드 배열이 바뀌지 않았다).
스크립트는 process("/usr/bin/bash", 스크립트, …) 나 process("/usr/bin/python3", …) 로 부른다.

규칙: 첫 인자가 아래 ELF 목록의 글 그대로여야 한다. 변수면 무엇을 띄우는지 여기서 볼 수 없으므로 안 된다.
새 프로그램을 띄우려면 우분투에서 `file -L <경로>` 가 ELF 인 것을 보고 목록에 더한다 (/usr/bin 에도 스크립트가 많다).
보는 파일: 앱의 .java 모두. 주석과 문자열 안은 보지 않는다. 받은 것을 그대로 넘기는 LinuxRuntime.java 도 보지 않는다.

usage: tools/ci/guest-program-check.py [저장소 폴더 (기본 이 저장소)]   위반이면 1
       tools/ci/guest-program-check.py --selftest                      위반 예시에서 실패하는지 (임시 폴더)
"""
import contextlib
import io
import os
import re
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.dont_write_bytecode = True
from java_source import SRC, java_files, strip  # noqa: E402

ELF = {"/usr/bin/bash", "/usr/bin/env", "/usr/bin/python3", "/usr/bin/ssh", "/usr/bin/systemd-run", "/usr/bin/tar", "/usr/bin/zstd"}
# 메서드 참조(LinuxRuntime::process)와 정적 import 도 잡는다: 무엇을 띄우는지 안 보인다
CALL = re.compile(r"\bnew\s+GuestCommand\s*(\()|\bGuestCommand\s*::\s*new\b|\bLinuxRuntime\s*(?:\.\s*(?:process|argv)\s*(\()|::\s*(?:process|argv)\b|\.\s*(?:process|argv|\*)\s*;)")
FIRST = re.compile(r'\s*"([^"\\]*)"\s*[,)]')


def check(root):
    bad, calls = [], 0
    for path in sorted(java_files(root)):
        if os.path.basename(path) == "LinuxRuntime.java":
            continue
        raw = open(path, encoding="utf-8").read()
        for m in CALL.finditer(strip(raw)):   # strip 은 자리를 지킨다: 찾은 자리로 원문의 인자를 읽는다
            calls += 1
            first = (m.group(1) or m.group(2)) and FIRST.match(raw, m.end())
            if not first or first.group(1) not in ELF:
                n = raw.count("\n", 0, m.start())
                bad.append("  %s:%d: %s" % (os.path.relpath(path, root), n + 1, raw.split("\n")[n].strip()))
    if bad:
        print("게스트 프로그램을 ld.so 로 바로 띄우는데 ELF 목록에 없음 — 스크립트면 \"/usr/bin/bash\" 로 부른다 (tools/ci/guest-program-check.py 머리말):")
        print("\n".join(bad))
        return 1
    if calls == 0:
        print("볼 자리가 없다: GuestCommand, LinuxRuntime.process·argv (이름이 바뀌었으면 검사 갱신)")
        return 1
    print("게스트 프로그램 검사 통과 (%d곳)" % calls)
    return 0


def selftest():
    with tempfile.TemporaryDirectory() as t:
        d = os.path.join(t, SRC, "io/github/gjaku1031/pocketop")
        os.makedirs(d)

        def run(body):
            with open(os.path.join(d, "A.java"), "w", encoding="utf-8") as f:
                f.write("class A { void a() {\n" + body + "\n} }\n")
            with contextlib.redirect_stdout(io.StringIO()):
                return check(t)

        for body in ('LinuxRuntime.process("/usr/bin/bash", "/usr/local/bin/pocketop-x", "--live");',
                     'Guest.get().start(new GuestCommand("/usr/bin/bash", "/usr/local/bin/pocketop-x").mergeError());',
                     'io.github.gjaku1031.pocketop.guest.LinuxRuntime.argv("/usr/bin/bash", "-bash");',
                     'LinuxRuntime.process(\n    "/usr/bin/tar");   // LinuxRuntime.process("/usr/local/bin/pocketop-x")'):
            if run(body) != 0:
                sys.exit("selftest: 맞는 것이 실패함: " + body)
        for body in ('LinuxRuntime.process("/usr/local/bin/pocketop-x", "--live");',
                     'new GuestCommand("/usr/local/bin/pocketop-x").noInput();',
                     "new io.github.gjaku1031.pocketop.guest.GuestCommand(program, args);",
                     "run(GuestCommand::new);",
                     'LinuxRuntime.process("/usr/bin/bash", "a"); LinuxRuntime.process("/usr/bin/ldd", "a");',
                     "LinuxRuntime.process(argv[0], rest);",
                     'LinuxRuntime.process("/usr/bin/" + name);',
                     'LinuxRuntime.argv("/usr/local/bin/pocketop-x", "pocketop-x");',
                     "run(LinuxRuntime::process);",
                     "import static io.github.gjaku1031.pocketop.guest.LinuxRuntime.process;",
                     "import static io.github.gjaku1031.pocketop.guest.LinuxRuntime.*;",
                     "int nothing;"):
            if run(body) != 1:
                sys.exit("selftest: 통과하면 안 되는 것이 통과함: " + body)
    print("guest-program-check.py selftest 통과")


if __name__ == "__main__":
    if sys.argv[1:] == ["--selftest"]:
        selftest()
    elif len(sys.argv) > 1:
        sys.exit(check(sys.argv[1]))
    else:
        sys.exit(check(os.path.abspath(os.path.join(HERE, "../.."))))
