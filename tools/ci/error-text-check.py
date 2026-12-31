#!/usr/bin/python3
"""실패 문구 검사 (#288): 앱 코드에서 예외를 글로 바꿔 사용자에게 보이는 곳으로 내보내지 않는다.

예외 원문(클래스 이름·영어 메시지, 예: 'java.lang.IllegalArgumentException: unexpected host: zㅋ? ?')은 로그(앱 로그 타일)에만
남기고, 사용자에게는 FailureText(io.github.gjaku1031.pocketop.failure)가 만든 원인별 한국어 한 줄을 보인다.

보는 파일: 앱의 .java (두 판이 쓰는 것과 한쪽 판의 것, java_source.py). 실패 문구 분류기(FailureText·문라이트 StreamFailure)는 뺀다:
예외 글을 까닭을 고르는 데만 읽는 곳이고, 사슬·일반 표는 FailureText 한 벌이다.
예외 변수: catch 매개변수(타입 상관없이), 그리고 타입이 *Exception·*Error·*Throwable·*Failure 인 매개변수·지역 변수.
그 범위 안에서 다음을 쓰면 위반이다 (Log.v/d/i/w/e/wtf(...) 안은 괜찮다, 주석·문자열 안은 보지 않는다):
  로그 도우미 — 같은 파일에서 'void 이름(String …) { Log.x(' 로 시작하는 메서드(예: 문라이트 info·warn·error) — 의 호출 안도 괜찮다.
  e.getMessage()  e.getLocalizedMessage()  e.toString()  e.getClass()  (e.getCause().getMessage() 같은 사슬도)
  "…" + e   e + "…"   s += e   String.valueOf(e)   sb.append(e)   Objects.toString(e)
사용자에게 가지 않는 곳(디버그 인텐트의 답, 로그 파일에만 쓰는 줄)은 허용 목록 tools/ci/error-text-allow.txt 에
'<파일>: <줄(앞뒤 공백 뺀 그대로)>' 과 바로 위 주석 줄에 까닭을 더한다.

화면 길 (#31, ADR-0035): 문자열 리터럴(주석은 보지 않는다)이 사용자에게 Claude 에게 시키라거나 adb 로 하라고 안내하면 위반이다
("Claude 에게 '…' 라고 하세요", "adb 로 설치", "tell Claude …"). 앱만 쓰는 사람은 할 수 없는 길이다. 할 일이 있는 화면을 가리킨다
("설정 > 우분투에서 …"). 화면이 아직 없으면 화면부터 만든다. 허용 목록은 없다.
보는 곳: 위의 .java, 두 언어의 strings.xml, 게스트에 까는 파일(guest/, '#' 이나 '//' 로 시작하는 줄은 뺀다).

usage: tools/ci/error-text-check.py [저장소 폴더 (기본 이 저장소)]   위반이면 1
       tools/ci/error-text-check.py --selftest                      위반 예시 파일에서 실패하는지 (임시 폴더)
"""
import contextlib
import glob
import io
import os
import re
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
sys.dont_write_bytecode = True
from java_source import SRC, java_files  # noqa: E402

ALLOW = "tools/ci/error-text-allow.txt"
TEXTS = ("android/app/src/main/res/values/strings.xml", "android/app/src/main/res/values-ko/strings.xml")
GUEST = "guest"
HELPERS = {SRC + "/io/github/gjaku1031/pocketop/failure/FailureText.java", SRC + "/io/github/gjaku1031/pocketop/moonlight/StreamFailure.java"}
HELPER = SRC + "/io/github/gjaku1031/pocketop/failure/FailureText.java"

EXC_TYPE = r"(?:[\w.]*(?:Exception|Error|Throwable|Failure))"
CATCH = re.compile(r"\bcatch\s*\(\s*(?:final\s+)?[\w.$|\s]+?\s+(\w+)\s*\)\s*\{")
TYPED = re.compile(r"(?<![\w.])(?:final\s+)?" + EXC_TYPE + r"\s+(\w+)\s*(?=[,)=;:])")
LOG = re.compile(r"\bLog\s*\.\s*(?:v|d|i|w|e|wtf|println)\s*\(")
# 로그 도우미: 첫 문장이 Log.x( 인 String 줄을 받는 void 메서드. 그 이름의 호출도 로그로 본다
LOG_HELPER = re.compile(r"\bvoid\s+(\w+)\s*\(\s*String\s+\w+[^)]*\)\s*\{\s*(?:android\.util\.)?Log\s*\.\s*(?:v|d|i|w|e|wtf)\s*\(")
# 화면이 아닌 길을 가리키는 글 (#31). 조사 앞의 빈칸은 있어도 없어도 잡는다. "adb 로 붙은 컴퓨터" 는 시키는 것이 아니라 알리는 글이다 (개발자 옵션)
NO_SCREEN = re.compile(r"(?:Claude|클로드)\s*(?:에게|한테|더러)|\badb\s*로(?![가-힣]|\s*(?:붙은|연결된))|(?i:\b(?:tell|ask)\s+Claude\b|(?<!connected )\b(?:with|over|via|using|through)\s+adb\b)")


def mask(src):
    """주석·문자열·글자 리터럴의 속을 공백으로 (줄바꿈과 따옴표는 남겨 위치와 '"…" + e' 꼴을 지킨다)"""
    out = list(src)
    i, n = 0, len(src)
    while i < n:
        c = src[i]
        if src.startswith("//", i):
            j = src.find("\n", i)
            j = n if j < 0 else j
            for k in range(i, j):
                out[k] = " "
            i = j
        elif src.startswith("/*", i):
            j = src.find("*/", i + 2)
            j = n if j < 0 else j + 2
            for k in range(i, j):
                if src[k] != "\n":
                    out[k] = " "
            i = j
        elif c in "\"'":
            j = i + 1
            while j < n and src[j] != c and src[j] != "\n":
                j += 2 if src[j] == "\\" else 1
            for k in range(i + 1, min(j, n)):
                out[k] = " "
            i = j + 1
        else:
            i += 1
    return "".join(out)


def literals(src):
    """주석 밖의 문자열 리터럴 (줄 번호, 속) 목록"""
    out = []
    i, n = 0, len(src)
    while i < n:
        if src.startswith("//", i):
            j = src.find("\n", i)
            i = n if j < 0 else j
        elif src.startswith("/*", i):
            j = src.find("*/", i + 2)
            i = n if j < 0 else j + 2
        elif src[i] == "'":
            j = i + 1
            while j < n and src[j] != "'" and src[j] != "\n":
                j += 2 if src[j] == "\\" else 1
            i = j + 1
        elif src[i] == '"':
            j = i + 1
            while j < n and src[j] != '"' and src[j] != "\n":
                j += 2 if src[j] == "\\" else 1
            out.append((src.count("\n", 0, i) + 1, src[i + 1:j]))
            i = j + 1
        else:
            i += 1
    return out


def no_screens(src):
    """화면이 아닌 길을 가리키는 문자열 리터럴의 (줄 번호, 속)"""
    return [(n, t) for n, t in literals(src) if NO_SCREEN.search(t)]


def no_screens_xml(xml):
    out = []
    for m in re.finditer(r"<!--.*?-->|<string\b[^>]*>(.*?)</string>", xml, re.S):
        if m.group(1) and NO_SCREEN.search(m.group(1)):
            out.append((xml.count("\n", 0, m.start()) + 1, m.group(1)))
    return out


def no_screens_guest(root):
    """게스트에 까는 글 파일의 (파일, 줄 번호, 줄)"""
    out = []
    for dp, _, fn in os.walk(os.path.join(root, GUEST)):
        for f in sorted(fn):
            path = os.path.join(dp, f)
            if os.path.islink(path):
                continue
            with open(path, "rb") as h:
                data = h.read()
            if b"\0" in data:
                continue
            for n, line in enumerate(data.decode("utf-8", "replace").split("\n"), 1):
                if NO_SCREEN.search(line) and not line.lstrip().startswith(("#", "//")):
                    out.append((os.path.relpath(path, root), n, line.strip()))
    return out


def close(text, i, open_ch="{", close_ch="}"):
    """text[i] 가 여는 괄호일 때 짝이 되는 닫는 괄호의 자리 (없으면 끝)"""
    depth = 0
    for j in range(i, len(text)):
        if text[j] == open_ch:
            depth += 1
        elif text[j] == close_ch:
            depth -= 1
            if depth == 0:
                return j
    return len(text)


def enclosing_end(text, i):
    """i 를 품은 가장 안쪽 { } 블록의 끝"""
    depth = 0
    for j in range(i, len(text)):
        if text[j] == "{":
            depth += 1
        elif text[j] == "}":
            if depth == 0:
                return j
            depth -= 1
    return len(text)


def param_scope(text, after_name):
    """매개변수 이름 뒤: 매개변수 목록의 ')' 를 찾고, 그 뒤 메서드 몸통 { } 이나 람다 몸통의 범위. 매개변수가 아니면 None"""
    depth = 0
    j = after_name
    while j < len(text):
        ch = text[j]
        if ch == "(":
            depth += 1
        elif ch == ")":
            if depth == 0:
                break
            depth -= 1
        elif ch in ";{}" and depth == 0:
            return None
        j += 1
    rest = text[j + 1:]
    m = re.match(r"\s*(?:throws\s+[\w.,\s]+?)?\s*(\{|->)", rest)
    if not m:
        return None
    k = j + 1 + m.start(1)
    if m.group(1) == "{":
        return k, close(text, k)
    body = k + 2
    m2 = re.match(r"\s*\{", text[body:])
    if m2:
        b = body + m2.end() - 1
        return b, close(text, b)
    depth = 0   # 식 람다: 바깥 깊이의 , ) ; 까지
    for e in range(body, len(text)):
        ch = text[e]
        if ch in "([{":
            depth += 1
        elif ch in ")]}":
            if depth == 0:
                return body, e
            depth -= 1
        elif ch in ",;" and depth == 0:
            return body, e
    return body, len(text)


def uses(var):
    v = r"(?<![\w.])" + re.escape(var) + r"\b"
    return re.compile("|".join([
        v + r"(?:\s*\.\s*\w+\s*\(\s*\))*\s*\.\s*(?:getMessage|getLocalizedMessage|toString|getClass)\s*\(",
        r"(?:\bString\s*\.\s*valueOf|\bObjects\s*\.\s*toString|\.\s*append)\s*\(\s*" + re.escape(var) + r"\s*[,)]",
        r"\+\s*=?\s*" + v + r"(?!\s*[.(\[])",
        v + r"\s*\+(?!\+)",
    ]))


def scan(text):
    """(줄 번호, 위반 자리) 목록. text 는 mask 를 거친 글"""
    scopes = []
    for m in CATCH.finditer(text):
        b = m.end() - 1
        scopes.append((m.group(1), b, close(text, b)))
    for m in TYPED.finditer(text):
        nxt = text[m.end():].lstrip()[:1]
        if nxt in ",)":
            s = param_scope(text, m.end())
            if s:
                scopes.append((m.group(1), s[0], s[1]))
        elif nxt in "=;":
            scopes.append((m.group(1), m.end(), enclosing_end(text, m.end())))
    logs = [(m.start(), close(text, m.end() - 1, "(", ")")) for m in LOG.finditer(text)]
    helpers = sorted({m.group(1) for m in LOG_HELPER.finditer(text)})
    if helpers:
        call = re.compile(r"(?<![\w.])(?:" + "|".join(helpers) + r")\s*\(")
        logs += [(m.start(), close(text, m.end() - 1, "(", ")")) for m in call.finditer(text)]
    hits = set()
    for var, a, b in scopes:
        for u in uses(var).finditer(text, a, b):
            p = u.start()
            if any(s <= p <= e for s, e in logs):
                continue
            hits.add(text.count("\n", 0, p) + 1)
    return sorted(hits)


def read_allow(path):
    allowed = []
    if os.path.exists(path):
        for line in open(path, encoding="utf-8"):
            line = line.strip()
            if line and not line.startswith("#"):
                allowed.append(line)
    return allowed


def check(root):
    allowed = set(read_allow(os.path.join(root, ALLOW)))
    used = set()
    bad = []
    lost = []
    files = [os.path.relpath(f, root) for f in java_files(root)]
    for f in files:
        src = open(os.path.join(root, f), encoding="utf-8").read()
        for n, t in no_screens(src):
            lost.append("  %s:%d: \"%s\"" % (f, n, t))
        if f in HELPERS:
            continue
        lines = src.split("\n")
        for n in scan(mask(src)):
            t = lines[n - 1].strip()
            key = f + ": " + t
            if key in allowed:
                used.add(key)
            else:
                bad.append("  %s:%d: %s" % (f, n, t))
    engines = [os.path.relpath(f, root) for f in sorted(glob.glob(os.path.join(root, "android/app/src/*/res/values*/strings_*.xml")))]   # 한쪽 판의 글
    for texts in (*TEXTS, *engines):
        if os.path.exists(os.path.join(root, texts)):
            xml = open(os.path.join(root, texts), encoding="utf-8").read()
            lost += ["  %s:%d: \"%s\"" % (texts, n, t) for n, t in no_screens_xml(xml)]
    lost += ["  %s:%d: %s" % x for x in no_screens_guest(root)]
    for key in sorted(allowed - used):
        print("error-text-check.py: 경고: 허용 목록의 줄이 코드에 없음 (지워도 됨): " + key, file=sys.stderr)
    if lost:
        print("화면 길 검사 (#31): Claude 에게 시키라거나 adb 로 하라고 안내하는 글:")
        print("\n".join(lost))
        print("그 일을 하는 화면을 가리킨다 (예: \"설정 > 우분투에서 설치하세요\"). 화면이 없으면 화면부터 만든다 (ADR-0035).")
    if bad:
        print("실패 문구 검사 (#288): 예외(클래스 이름·메시지)를 글로 바꿔 내보냄:")
        print("\n".join(bad))
        print("사용자에게 보이는 글이면 FailureText.of(TAG, \"<무엇이 안 됐는지>\", e) 로 (예외는 로그로, 화면엔 원인별 한국어).")
        print("사용자 말로 쓴 실패를 던질 땐 ShownFailure. 사용자에게 가지 않는 글(디버그 답·로그 파일)이면")
        print(ALLOW + " 에 '<파일>: <줄(앞뒤 공백 뺀 그대로)>' 과 바로 위 주석 줄에 까닭을 더한다.")
    if bad or lost:
        return 1
    print("실패 문구 검사 통과 (%d개 파일, 허용 %d줄)" % (len(files), len(used)))
    return 0


BAD = '''package x;
class Bad {
    /** 주석의 "실패: " + e 는 보지 않는다 */
    void a(Act act) {
        try { run(); } catch (IllegalArgumentException e) { act.toast("페어링 실패: " + e.getMessage()); }
        try { run(); }
        catch (java.io.IOException | RuntimeException ex) {
            status = "실패: " + ex;
        }
        try { run(); } catch (Exception err) { sb.append("x").append(err); done.accept(err.toString()); }
        try { run(); } catch (Exception t) { say(String.valueOf(t)); say(t.getCause().getMessage()); }
        try { run(); } catch (Exception q) { msg += q; }
    }
    private static String text(Exception e) { return e.getMessage() != null ? e.getMessage() : "?"; }
    void b() { Throwable th = boom(); show(th + " 때문"); }
    java.util.function.Consumer<Exception> c = (Exception z) -> show("x " + z);
}
'''
OK = '''package x;
class Ok {
    void a(Act act) {
        try { run(); } catch (Exception e) {
            Log.w(TAG, "실패: " + e.getMessage(), e);
            android.util.Log.e(TAG, "여러 줄 "
                    + e, e);
            act.toast(FailureText.of(TAG, "백업을 내보내지 못했어요", e));
            throw new java.io.IOException("받지 못함", e);
        }
        // 주석: "실패: " + e.getMessage()
        String s = "글 속의 + e 와 e.getMessage() 는 보지 않는다";
        for (Entry e : list) show("x" + e.path + e.name());
    }
    static String msg(org.json.JSONObject e) { return e.optString("message", e.toString()); }
    private void warn(String line) { Log.w(TAG, line); file.add('W', line); }
    void b() { try { run(); } catch (Exception ex) { warn("PC 가 끊음 (" + ex.getClass().getSimpleName() + ")"); } }
}
'''
LOST = '''package x;
class Lost {
    // 주석의 Claude 에게 는 보지 않는다
    String a = "자세한 것은 Claude 에게 '앱 로그 봐 줘' 라고 하세요";
    String b = "우분투가 없어요. 개발 VM 에서 adb 로 설치해 주세요";
    String c = "설정 > 우분투에서 설치하세요";
    String d = "For details, tell Claude to check the log";
    String e = "우분투의 adb 를 실행하지 못했어요. Claude 가 입력을 기다려요";
    String f = "adb 로그";
    char q = '"';
}
'''


def selftest():
    with tempfile.TemporaryDirectory() as t:
        d = os.path.join(t, SRC, "x")
        os.makedirs(d)
        os.makedirs(os.path.join(t, "tools/ci"))
        os.makedirs(os.path.join(t, os.path.dirname(HELPER)))
        open(os.path.join(d, "Bad.java"), "w", encoding="utf-8").write(BAD)
        open(os.path.join(d, "Ok.java"), "w", encoding="utf-8").write(OK)
        open(os.path.join(t, HELPER), "w", encoding="utf-8").write("class FailureText { String c(Throwable e) { return \"x\" + e.getMessage(); } }\n")
        open(os.path.join(t, ALLOW), "w", encoding="utf-8").write("")
        got = scan(mask(BAD))
        want = [5, 8, 10, 11, 12, 14, 15, 16]
        if got != want:
            sys.exit("selftest: Bad.java 의 위반 줄이 %s 이어야 하는데 %s" % (want, got))
        if scan(mask(OK)):
            sys.exit("selftest: Ok.java 에서 위반을 찾음: %s" % scan(mask(OK)))
        got = [n for n, _ in no_screens(LOST)]
        if no_screens('"adb 로 붙은 컴퓨터가" "adb로 연결된 컴퓨터가" "a computer connected with adb can"') or len(no_screens('"adb 로 붙이세요" "install with adb"')) != 2:
            sys.exit("selftest: adb 로 붙은 컴퓨터를 알리는 글과 시키는 글을 못 가름")
        if got != [4, 5, 7]:
            sys.exit("selftest: Lost.java 의 위반 줄이 [4, 5, 7] 이어야 하는데 %s" % got)

        # Bad.java 의 위반과 섞이지 않게 잠깐 치우고 본다: 이것만으로도 실패해야 한다
        os.rename(os.path.join(d, "Bad.java"), os.path.join(t, "Bad.java"))
        texts = os.path.join(t, TEXTS[1])
        guest = os.path.join(t, GUEST, "tool")
        os.makedirs(os.path.dirname(texts))
        os.makedirs(os.path.dirname(guest))
        for path, body, want_line, spare in (
                (os.path.join(d, "Lost.java"), LOST, "Lost.java:4:", "Lost.java:3:"),
                (texts, '<resources>\n<!-- Claude 에게 -->\n<string name="a">모니터</string>\n<string name="b">Claude 에게 말하세요</string>\n</resources>\n',
                 "strings.xml:4:", "strings.xml:2:"),
                (guest, '#!/bin/sh\n# Claude 에게\nt "adb 로 하세요" "Use the phone"\n', "tool:3:", "tool:2:")):
            open(path, "w", encoding="utf-8").write(body)
            out = io.StringIO()
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
                code = check(t)
            os.remove(path)
            if code != 1 or want_line not in out.getvalue() or spare in out.getvalue():
                sys.exit("selftest: %s 의 안내 글을 제대로 못 잡음\n%s" % (os.path.basename(path), out.getvalue()))
        os.rename(os.path.join(t, "Bad.java"), os.path.join(d, "Bad.java"))
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
            code = check(t)
        if code != 1 or "Bad.java:5:" not in out.getvalue():
            sys.exit("selftest: 위반 예시가 통과함\n" + out.getvalue())
        bad_lines = BAD.split("\n")
        allow = "# 시험\n" + "\n".join("%s/x/Bad.java: %s" % (SRC, bad_lines[n - 1].strip()) for n in want) + "\n"
        open(os.path.join(t, ALLOW), "w", encoding="utf-8").write(allow + SRC + "/x/Lost.java: x.getMessage();\n")
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
            code = check(t)
        if code != 0:
            sys.exit("selftest: 허용 목록에 넣어도 실패함\n" + out.getvalue())
        if "경고: 허용 목록의 줄이 코드에 없음" not in out.getvalue():
            sys.exit("selftest: 코드에 없는 허용 줄을 경고하지 않음")
    print("error-text-check.py selftest 통과")


if __name__ == "__main__":
    if sys.argv[1:] == ["--selftest"]:
        selftest()
    elif len(sys.argv) > 1:
        sys.exit(check(sys.argv[1]))
    else:
        sys.exit(check(os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "../.."))))
