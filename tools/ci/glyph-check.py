#!/usr/bin/python3
"""글리프 검사 (#508): android/ 의 Java·Kotlin 에 날 사용자 영역 글리프·빈 아이콘 상수를 두지 않는다.

Nerd Font 아이콘은 사용자 영역 글자라 편집기·셸에서 안 보이거나 깨진다. #482 에서 셸 편집(sed·heredoc)이
글리프 5개를 빈 문자열 "" 로 바꿔 커밋했는데 단위 시험·글 비교는 못 잡았다. 그래서 소스에는 이스케이프만 둔다.

보는 파일: android/ 아래 *.java·*.kt (build·.gradle·.cxx 폴더는 뺀다). 주석·문자열 가리지 않고 파일 전체.
  moonlight/(상류 코드)도 본다: 가져온 코드도 이 저장소에서 셸로 고치니 같은 사고가 난다.
  - 날 사용자 영역 글자(U+E000–U+F8FF, U+F0000 이상)가 있으면 위반 → "\\uXXXX" 이스케이프로
    (U+10000 이상은 대리 쌍 "\\udbxx\\udcxx").
  - 이름이 아이콘 상수(I_[A-Z0-9_]+)인데 빈 문자열("")이면 위반. 대입이 여러 줄에 걸쳐도,
    Kotlin 의 'val I_X: String = ""' 꼴도 잡는다.
못 보는 꼴: 아이콘 상수 이름이 아닌 빈 값(enum 생성자 BOLT("") 같은 것 — NONE("") 처럼 원래 빈 값과 가를 수 없다),
  이스케이프로 쓴 짝 없는 대리 쌍("\\udb85" 하나만).
허용 목록은 없다.

usage: tools/ci/glyph-check.py [저장소 폴더 (기본 이 저장소)]   위반이면 1
       tools/ci/glyph-check.py --selftest                      위반 예시 파일에서 실패하는지 (임시 폴더)
"""
import contextlib
import io
import os
import re
import sys
import tempfile

SRC = "android"
SKIP_DIRS = {"build", ".gradle", ".cxx"}
EMPTY_ICON = re.compile(r"\b(I_[A-Z0-9_]+)\s*(?::\s*String\??\s*)?=\s*\"\"(?!\")")


def private_use(cp):
    return 0xE000 <= cp <= 0xF8FF or cp >= 0xF0000


def java_escape(cp):
    """소스에 쓸 이스케이프 ("\\uf31b", U+10000 이상은 대리 쌍)"""
    if cp < 0x10000:
        return "\\u%04x" % cp
    v = cp - 0x10000
    return "\\u%04x\\u%04x" % (0xD800 + (v >> 10), 0xDC00 + (v & 0x3FF))


def scan(text):
    """위반 (줄 번호, 설명) 목록"""
    out = []
    for n, line in enumerate(text.split("\n"), 1):
        for c in line:
            if private_use(ord(c)):
                out.append((n, "U+%04X 날 글리프 → \"%s\"" % (ord(c), java_escape(ord(c)))))
    for m in EMPTY_ICON.finditer(text):
        n = text.count("\n", 0, m.start(1)) + 1
        out.append((n, "%s 빈 아이콘 상수 → 글리프를 \"\\uXXXX\" 로 (지워진 글리프인지 git log -p 로)" % m.group(1)))
    return sorted(out, key=lambda x: x[0])


def check(root):
    files = []
    for dp, dirs, fn in os.walk(os.path.join(root, SRC)):
        dirs[:] = sorted(d for d in dirs if d not in SKIP_DIRS)
        for f in fn:
            if f.endswith((".java", ".kt")):
                files.append(os.path.relpath(os.path.join(dp, f), root))
    files.sort()
    bad = []
    for f in files:
        text = open(os.path.join(root, f), encoding="utf-8").read()
        for n, why in scan(text):
            bad.append("  %s:%d: %s" % (f, n, why))
    if bad:
        print("글리프 검사 (#508): 날 사용자 영역 글리프·빈 아이콘 상수:")
        print("\n".join(bad))
        print("아이콘 글리프는 \"\\uXXXX\" 이스케이프로 쓴다. 바꿀 땐 python 으로 코드포인트를 읽어서 (셸 sed·heredoc 금지, #482).")
        return 1
    print("글리프 검사 통과 (%d개 파일)" % len(files))
    return 0


BAD = ('package x;\n'
       'class Bad {\n'
       '    static final String I_UBUNTU = "\uf31b", I_MOON = "\\uf11b";\n'
       '    // 주석의 \ue0b0 도 본다\n'
       '    static final String I_GONE = "", I_OK = "\\uf015";\n'
       '    static final String I_BOLT = "\U000f140b";\n'
       '    static final String I_A = "\\uf015",\n'
       '            I_WRAPPED =\n'
       '                    "";\n'
       '    val I_KT: String = ""\n'
       '}\n')
OK = ('package x;\n'
      'class Ok {\n'
      '    static final String I_UBUNTU = "\\uf31b", I_BOLT = "\\udb85\\udc0b";\n'
      '    String empty = "", ko = "한글·→ 은 괜찮다";\n'
      '    enum Glyph { NONE(""), BOLT("\\udb85\\udc0b") }\n'
      '    String doc = """\n'
      '            I_X = 는 글 속\n'
      '            """;\n'
      '}\n')


def quiet(fn, *args):
    """fn(*args) 를 출력을 가로채 부르고 (돌려준 값, 출력 글)"""
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        code = fn(*args)
    return code, buf.getvalue()


def selftest():
    got = scan(BAD)
    want = [
        (3, "U+F31B 날 글리프 → \"\\uf31b\""),
        (4, "U+E0B0 날 글리프 → \"\\ue0b0\""),
        (5, "I_GONE 빈 아이콘 상수 → 글리프를 \"\\uXXXX\" 로 (지워진 글리프인지 git log -p 로)"),
        (6, "U+F140B 날 글리프 → \"\\udb85\\udc0b\""),
        (8, "I_WRAPPED 빈 아이콘 상수 → 글리프를 \"\\uXXXX\" 로 (지워진 글리프인지 git log -p 로)"),
        (10, "I_KT 빈 아이콘 상수 → 글리프를 \"\\uXXXX\" 로 (지워진 글리프인지 git log -p 로)"),
    ]
    if got != want:
        sys.exit("selftest: Bad.java 의 위반이\n  %s\n이어야 하는데\n  %s" % (want, got))
    if scan(OK):
        sys.exit("selftest: Ok.java 에서 위반을 찾음: %s" % scan(OK))
    # 이스케이프가 가리키는 코드포인트가 원래 글자와 같은지 (대리 쌍 계산)
    for cp in (0xE000, 0xF8FF, 0xF0000, 0xF140B, 0x10FFFD):
        e = java_escape(cp)
        units = [int(h, 16) for h in re.findall(r"\\u([0-9a-f]{4})", e)]
        back = "".join(map(chr, units)).encode("utf-16-le", "surrogatepass").decode("utf-16-le")
        if back != chr(cp):
            sys.exit("selftest: U+%04X 의 이스케이프 %s 가 다른 글자를 가리킴" % (cp, e))
    with tempfile.TemporaryDirectory() as t:
        d = os.path.join(t, SRC, "app/src/main/java/x")
        os.makedirs(d)
        open(os.path.join(d, "Ok.java"), "w", encoding="utf-8").write(OK)
        b = os.path.join(t, SRC, "app/build/generated")
        os.makedirs(b)
        open(os.path.join(b, "Gen.java"), "w", encoding="utf-8").write(BAD)
        code, out = quiet(check, t)
        if code != 0:
            sys.exit("selftest: 위반 없는 소스(build 폴더는 뺌)가 실패함\n" + out)
        open(os.path.join(d, "Bad.kt"), "w", encoding="utf-8").write(BAD)
        code, out = quiet(check, t)
        if code != 1 or "android/app/src/main/java/x/Bad.kt:3: U+F31B 날 글리프 → \"\\uf31b\"" not in out:
            sys.exit("selftest: 위반 예시가 통과함\n" + out)
    print("glyph-check.py selftest 통과")


if __name__ == "__main__":
    if sys.argv[1:] == ["--selftest"]:
        selftest()
    elif len(sys.argv) > 1:
        sys.exit(check(sys.argv[1]))
    else:
        sys.exit(check(os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "../.."))))
