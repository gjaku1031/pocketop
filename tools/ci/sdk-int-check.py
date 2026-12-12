#!/usr/bin/python3
"""안드로이드 판 검사의 자리 (#20, 결정 55): SDK_INT 를 능력표 패키지(capability/) 밖에서 보지 않는다.

판을 여기저기서 보면 '이 폰에서 왜 안 되나' 를 한 곳에서 답할 수 없다. 기능이 되는지는 Capabilities 에, 공개 API 가 있는지는
Api.android13() 처럼 capability/Api.java 에 묻는다 (@ChecksSdkIntAtLeast 라 lint 의 NewApi 도 알아본다).

보는 파일: android/app/src 의 .java·.kt. 주석과 문자열은 보지 않는다.
보지 않는 곳:
  android/moonlight  상류(Artemis)에서 가져온 코드다. 바꾼 줄만 바꾼다는 규칙(CODING_STANDARDS.md) 때문에 판 검사도 상류 것을 그대로 둔다.

usage: tools/ci/sdk-int-check.py [저장소 폴더 (기본 이 저장소)]   위반이면 1
       tools/ci/sdk-int-check.py --selftest                      위반 예시에서 실패하는지 (임시 폴더)
"""
import contextlib
import importlib.util
import io
import os
import re
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("process_check", os.path.join(HERE, "process-check.py"))
pc = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pc)

SRC = "android/app/src"
TABLE = "/io/github/gjaku1031/pocketop/capability/"
SDK = re.compile(r"\bSDK_INT(?:_FULL)?\b")


def check(root):
    bad, n = [], 0
    for dp, _, fn in os.walk(os.path.join(root, SRC)):
        for f in sorted(fn):
            path = os.path.join(dp, f)
            if not f.endswith((".java", ".kt")) or TABLE in path:
                continue
            n += 1
            raw = open(path, encoding="utf-8").read()
            lines = raw.split("\n")
            for i, line in enumerate(pc.strip(raw).split("\n")):
                if SDK.search(line):
                    bad.append("  %s:%d: %s" % (os.path.relpath(path, root), i + 1, lines[i].strip()))
    if bad:
        print("SDK_INT 를 능력표 밖에서 봄 — capability/Api 나 Capabilities 에 묻는다 (tools/ci/sdk-int-check.py 머리말):")
        print("\n".join(bad))
        return 1
    if n == 0:
        print("볼 파일이 없다: %s (폴더가 바뀌었으면 검사 갱신)" % SRC)
        return 1
    print("SDK_INT 검사 통과 (%d개 파일)" % n)
    return 0


def selftest():
    with tempfile.TemporaryDirectory() as t:
        d = os.path.join(t, SRC, "main/java/io/github/gjaku1031/pocketop")
        os.makedirs(os.path.join(d, "capability"))

        def run():
            with contextlib.redirect_stdout(io.StringIO()):
                return check(t)

        def put(name, text):
            with open(os.path.join(d, name), "w", encoding="utf-8") as f:
                f.write(text)

        if run() != 1:
            sys.exit("selftest: 볼 파일이 없는데 통과함")
        put("capability/Api.java", "class Api { boolean a = Build.VERSION.SDK_INT >= 33; }\n")
        put("A.java", "class A { // SDK_INT 는 주석\n  String s = \"SDK_INT\"; boolean b = Api.android13(); }\n")
        if run() != 0:
            sys.exit("selftest: 위반 없는 파일이 실패함")
        for text in ("class A { boolean b = android.os.Build.VERSION.SDK_INT < 33; }\n", "import static android.os.Build.VERSION.SDK_INT;\n"):
            put("A.java", text)
            if run() != 1:
                sys.exit("selftest: 통과하면 안 되는 것이 통과함: " + text)
    print("sdk-int-check.py selftest 통과")


if __name__ == "__main__":
    if sys.argv[1:] == ["--selftest"]:
        selftest()
    else:
        sys.exit(check(sys.argv[1] if len(sys.argv) > 1 else os.path.dirname(os.path.dirname(HERE))))
