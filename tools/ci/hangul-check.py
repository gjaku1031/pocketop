#!/usr/bin/python3
"""한글 리터럴 검사 (#10, 결정 4): 앱 코드에 새 한글 글을 박지 않는다.

사용자에게 보이는 글은 android/app/src/main/res/values/strings.xml(영어)과 values-ko/strings.xml(한국어)에 두고
Java 에서는 Texts.get(R.string.이름) 으로 꺼낸다. 화면을 Canvas·Java 로 그려서 lint 의 HardcodedText 는 이것을 못 잡는다.

보는 파일: android/app/src/main/java 의 .java. 한글(자모 포함)이 든 문자열·글자 리터럴과 텍스트 블록(\"\"\")이 위반이다.
지나가는 것: 주석, 로그. 로그 = Log.x(...) 안과 같은 파일의 로그 도우미(첫 문장이 Log.x( 인 String 줄을 받는 void 메서드) 호출 안.
  error-text-check.py 와 같은 규칙이다 (그 파일의 함수를 쓴다).
  예외의 글 = new 이름Exception·Error·Failure(...) 안. 예외 원문은 로그에만 나간다 (error-text-check.py 가 지킨다).
    사용자에게 그대로 보이는 ShownFailure·BadArgs 는 지나가지 않는다.
  @NotShown("까닭") (text/NotShown) 을 붙인 선언 안, 그리고 그것을 붙인 매개변수에 같은 파일에서 넘기는 글.

옮기는 동안(#11) 남은 것은 허용 목록 tools/ci/hangul-allow.txt 에 '<SRC 아래 경로><탭><리터럴>' 한 줄씩. 같은 리터럴이 둘이면 두 줄이다.
목록은 줄기만 한다: 코드에서 없어진 줄이 목록에 남아 있어도 실패한다. 옮긴 뒤 --update 로 지운다 (--update 는 줄을 더하지 않는다).

게스트(guest/)의 글은 guest-hangul-check.py 가 본다.

usage: tools/ci/hangul-check.py [저장소 폴더 (기본 이 저장소)]   위반이면 1
       tools/ci/hangul-check.py --update [저장소 폴더]           코드에서 없어진 줄을 허용 목록에서 지운다
       tools/ci/hangul-check.py --selftest                      위반 예시 파일에서 실패하는지 (임시 폴더)
"""
import contextlib
import importlib.util
import io
import os
import re
import sys
import tempfile
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))
sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("error_text_check", os.path.join(HERE, "error-text-check.py"))
etc = importlib.util.module_from_spec(spec)
spec.loader.exec_module(etc)

SRC = etc.SRC
ALLOW = "tools/ci/hangul-allow.txt"
HANGUL = re.compile("[\u1100-\u11ff\u3130-\u318f\ua960-\ua97f\uac00-\ud7ff]")
ESCAPE = re.compile(r"(?<!\\)((?:\\\\)*)\\u+([0-9a-fA-F]{4})")
TOKEN = re.compile(r'//[^\n]*|/\*.*?(?:\*/|\Z)|"""(?:\\.|[^\\])*?(?:"""|\Z)|"(?:\\.|[^"\\\n])*"?|\'(?:\\.|[^\'\\\n])*\'?', re.S)


def tokens(src):
    """주석을 뺀 리터럴의 (자리, 글). 줄바꿈은 \\n 두 글자로"""
    for m in TOKEN.finditer(src):
        t = m.group()
        if t.startswith(("//", "/*")):
            continue
        q = 3 if t.startswith('"""') else 1
        yield m.start(), t[q:-q].replace("\n", "\\n").replace("\t", "\\t")


def has_hangul(text):
    return HANGUL.search(ESCAPE.sub(lambda m: m.group(1) + chr(int(m.group(2), 16)), text)) is not None


EXCEPTION = re.compile(r"\bnew\s+(?!ShownFailure\b|(?:Call\.)?BadArgs\b)[\w.]*(?:Exception|Error|Failure)\s*\(")
NOT_SHOWN = re.compile(r"@NotShown\s*\(")
OPEN, CLOSE = "([{", ")]}"


def declaration(text, i):
    """@NotShown 뒤(i)에서 시작하는 선언의 (끝, 매개변수인가). 몸통이 있으면 몸통 끝, 값을 넣는 선언이면 ; 까지"""
    depth, value = 0, False
    for j in range(i, len(text)):
        c = text[j]
        if c == "{" and depth == 0 and not value:
            return etc.close(text, j), False
        if c in OPEN:
            depth += 1
        elif c in CLOSE:
            if depth == 0:
                return j, True
            depth -= 1
        elif depth == 0:
            if c == ";":
                return j, False
            # 값을 넣은 뒤의 쉼표는 같은 선언의 다음 변수, 클래스 선언의 쉼표는 다음 인터페이스다
            if c == "," and not value and not re.search(r"\b(?:class|interface|record|enum)\s", text[i:j]):
                return j, True
            value = value or c == "="
    return len(text), False


def arguments(text, i):
    """여는 괄호 i 안을 맨 바깥 쉼표로 나눈 (처음, 끝) 들"""
    end, depth, start, out = etc.close(text, i, "(", ")"), 0, i + 1, []
    for j in range(i + 1, end):
        if text[j] in OPEN:
            depth += 1
        elif text[j] in CLOSE:
            depth -= 1
        elif text[j] == "," and depth == 0:
            out.append((start, j))
            start = j + 1
    return out + [(start, end)]


def passed_spans(src):
    """지나가는 자리 (처음, 끝): 로그, 보이지 않는 예외, @NotShown"""
    text = list(src)   # 괄호 짝을 찾을 수 있게 주석·리터럴을 지운다 (자리와 줄바꿈은 그대로)
    for m in TOKEN.finditer(src):
        for i in range(m.start(), m.end()):
            if text[i] != "\n":
                text[i] = " "
    text = "".join(text)
    calls = list(etc.LOG.finditer(text)) + list(EXCEPTION.finditer(text))
    helpers = sorted({m.group(1) for m in etc.LOG_HELPER.finditer(text)})
    if helpers:
        calls += re.finditer(r"(?<![\w.])(?:" + "|".join(helpers) + r")\s*\(", text)
    out = [(m.start(), etc.close(text, m.end() - 1, "(", ")")) for m in calls]
    for m in NOT_SHOWN.finditer(text):
        end, param = declaration(text, etc.close(text, m.end() - 1, "(", ")") + 1)
        out.append((m.start(), end))
        if not param:
            continue
        # 매개변수: 감싼 괄호와 메서드 이름을 찾아, 같은 이름을 부르는 곳의 같은 자리
        depth, i = 0, m.start() - 1
        while i >= 0 and (depth or text[i] != "("):
            depth += (text[i] == ")") - (text[i] == "(")
            i -= 1
        name = re.search(r"(\w+)\s*$", text[:max(i, 0)])
        if not name:
            continue
        at = next(n for n, (a, b) in enumerate(arguments(text, i)) if a <= m.start() <= b)
        for c in re.finditer(r"(?<!\w)" + name.group(1) + r"\s*\(", text):
            args = arguments(text, c.end() - 1)
            if at < len(args):
                out.append(args[at])
    return out


def scan(src):
    """위반 (줄 번호, 리터럴) 목록"""
    spans = passed_spans(src)
    return [(src.count("\n", 0, p) + 1, t) for p, t in tokens(src)
            if has_hangul(t) and not any(a <= p <= b for a, b in spans)]


def collect(root):
    """{(경로, 리터럴): [줄 번호…]} 과 파일 수"""
    found, files = {}, 0
    base = os.path.join(root, SRC)
    for dp, _, fn in os.walk(base):
        for f in sorted(fn):
            if f.endswith(".java"):
                files += 1
                path = os.path.join(dp, f)
                with open(path, encoding="utf-8") as h:
                    for n, t in scan(h.read()):
                        found.setdefault((os.path.relpath(path, base), t), []).append(n)
    return found, files


def read_allow(root):
    """(머리 설명 줄들, {(경로, 리터럴): 개수})"""
    head, allowed = [], Counter()
    path = os.path.join(root, ALLOW)
    if os.path.exists(path):
        with open(path, encoding="utf-8") as h:
            for line in h.read().split("\n"):
                if line.startswith("#"):
                    head.append(line)
                elif line:
                    allowed[tuple(line.split("\t", 1))] += 1
    return head, allowed


def check(root):
    found, files = collect(root)
    if not files:
        print("한글 리터럴 검사: 볼 파일이 없음: " + os.path.join(root, SRC))
        return 1
    _, allowed = read_allow(root)
    bad = [(f, n, t) for (f, t), ns in found.items() for n in ns[allowed[(f, t)]:]]
    stale = [(k, c - len(found.get(k, []))) for k, c in allowed.items() if c > len(found.get(k, []))]
    if bad:
        print("한글 리터럴 검사 (#10): 코드에 박은 한글 글:")
        for f, n, t in sorted(bad):
            print('  %s/%s:%d: "%s"' % (SRC, f, n, t))
        print("사용자에게 보이는 글은 res/values/strings.xml(영어)과 res/values-ko/strings.xml(한국어)에 두고 Texts.get(R.string.이름) 으로 꺼낸다.")
        print("같은 글이 파일에 여럿이면 뒤의 것을 가리킨다.")
    if stale:
        print("한글 리터럴 검사 (#10): 코드에서 없어진 줄이 허용 목록에 남음 — tools/ci/hangul-check.py --update 로 지운다:")
        for (f, t), c in sorted(stale):
            print('  %s: "%s"%s' % (f, t, " (%d개)" % c if c > 1 else ""))
    if bad or stale:
        return 1
    print("한글 리터럴 검사 통과 (%d개 파일, 남은 것 %d개 · 파일 %d개)" % (files, sum(allowed.values()), len({f for f, _ in allowed})))
    return 0


def update(root):
    found, _ = collect(root)
    head, allowed = read_allow(root)
    keep = sorted(k for k, c in allowed.items() for _ in range(min(c, len(found.get(k, [])))))
    with open(os.path.join(root, ALLOW), "w", encoding="utf-8") as h:
        h.write("\n".join(head + ["\t".join(k) for k in keep]) + "\n")
    print("허용 목록: %d줄 → %d줄" % (sum(allowed.values()), len(keep)))
    return 0


# (이름, 코드, 걸려야 하는 리터럴)
CASES = [
    ("글", 'class A { String s = "모니터"; }', ["모니터"]),
    ("글자 리터럴", "class A { char c = '월'; }", ["월"]),
    ("유니코드 이스케이프", r'class A { String s = "\uac00", t = "\\uac00"; }', [r"\uac00"]),
    ("텍스트 블록", 'class A { String s = """\n  안녕 "하세요"\n  """; }', ['\\n  안녕 "하세요"\\n  ']),
    ("따옴표 뒤의 글", r"""class A { char q = '"', r = '\''; String s = "a\"b", t = "한"; }""", ["한"]),
    ("주석 꼴이 든 글", 'class A { String u = "https://example.com/글"; /* "주석" */ }', ["https://example.com/글"]),
    ("주석", 'class A { // "주석"\n /** "주석" */ }', []),
    ("로그", 'class A { void a() { Log.i(TAG, "로그 (" + f(1) + ") 끝"); android.util.Log.w(TAG,\n "둘째 줄", e); } }', []),
    ("로그 뒤의 글", 'class A { void a() { Log.i(TAG, "로그 )"); say("화면"); } }', ["화면"]),
    ("로그 도우미", 'class A { void note(String s) { Log.i(TAG, s); } void a() { note("로그"); act.note("화면"); } }', ["화면"]),
    ("보이지 않는 예외", 'class A { void a() { throw new IOException("끊김 (" + f(1) + ")", e); } }', []),
    ("보이는 예외", 'class A { void a() { throw new ShownFailure("화면"); } void b() { throw new Call.BadArgs("인자"); } }', ["화면", "인자"]),
    ("NotShown 메서드", 'class A { @NotShown("디버그") String a(int x) { if (x > 0) { return "가"; } return "나"; } String b() { return "화면"; } }', ["화면"]),
    ("NotShown 클래스", '@NotShown("디버그") final class A { String a() { return "가"; } } class B { String s = "화면"; }', ["화면"]),
    ("NotShown 클래스, 인터페이스 여럿", '@NotShown("디버그") final class A implements B, C.D { String a() { return "가"; } } class E { String s = "화면"; }', ["화면"]),
    ("NotShown 필드·지역 변수", 'class A { @NotShown("표") static final String[] T = {"가", "나"}; void a() { @NotShown("로그") String s = b ? "다" : "라"; say("화면"); } }', ["화면"]),
    ("NotShown 필드 여럿", 'class A { @NotShown("표") static final String A = "가", B = "나"; String s = "화면"; }', ["화면"]),
    ("NotShown 람다", 'class A { @NotShown("로그") Runnable r = () -> { f("가"); g("나"); }; String s = "화면"; }', ["화면"]),
    ("NotShown 매개변수", 'class A { void a(int n, @NotShown("로그") String why, String shown) { } void b() { a(f(1, 2), "까닭 " + x, "화면"); } }', ["화면"]),
    ("한글 아닌 것", 'class A { String s = "None — 120Hz · “x”"; }', []),
]


def selftest():
    failed = []
    for name, src, want in CASES:
        got = [t for _, t in scan(src)]
        if got != want:
            failed.append("%s: %r (바란 것 %r)" % (name, got, want))
    with tempfile.TemporaryDirectory() as t:
        d = os.path.join(t, SRC, "x")
        os.makedirs(d)
        os.makedirs(os.path.join(t, "tools/ci"))

        def run(code, allow):
            with open(os.path.join(d, "A.java"), "w", encoding="utf-8") as h:
                h.write(code)
            with open(os.path.join(t, ALLOW), "w", encoding="utf-8") as h:
                h.write("# 머리\n" + allow)
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                return check(t), out.getvalue()
        one, two = 'class A { String s = "가"; }', 'class A { String s = "가";\n String t = "가"; }'
        for name, code, allow, want in [
                ("목록에 있으면 통과", one, "x/A.java\t가\n", 0),
                ("목록에 없으면 실패", one, "", 1),
                ("다른 파일의 허용은 소용없음", one, "x/B.java\t가\n", 1),
                ("같은 글이 하나 늘면 실패", two, "x/A.java\t가\n", 1),
                ("같은 글 둘이면 두 줄", two, "x/A.java\t가\n" * 2, 0),
                ("옮긴 줄이 목록에 남으면 실패", "class A { }", "x/A.java\t가\n", 1)]:
            code_, out = run(code, allow)
            if code_ != want:
                failed.append("%s: %d\n%s" % (name, code_, out))
        _, out = run(two, "x/A.java\t가\n")
        if "x/A.java:2:" not in out:
            failed.append("늘어난 것의 줄 번호가 없음:\n" + out)
        run(one, "x/A.java\t가\nx/A.java\t나\n")
        with contextlib.redirect_stdout(io.StringIO()):
            update(t)
        with open(os.path.join(t, ALLOW), encoding="utf-8") as h:
            if h.read() != "# 머리\nx/A.java\t가\n":
                failed.append("--update 가 없어진 줄만 지우지 않음")
        run(two, "")
        with contextlib.redirect_stdout(io.StringIO()):
            update(t)
            if check(t) != 1:
                failed.append("--update 가 새 글을 허용 목록에 더함")
    if failed:
        print("자체 시험 실패:\n" + "\n".join(failed))
        return 1
    print("자체 시험 통과")
    return 0


if __name__ == "__main__":
    args = sys.argv[1:]
    if args[:1] == ["--selftest"]:
        sys.exit(selftest())
    job = check
    if args[:1] == ["--update"]:
        job, args = update, args[1:]
    sys.exit(job(args[0] if args else os.path.dirname(os.path.dirname(HERE))))
