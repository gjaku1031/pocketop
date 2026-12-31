#!/usr/bin/python3
"""Javadoc 검사: 공부하며 읽는 코드. 기준은 CODING_STANDARDS.md "주석".

1) 빠진 Javadoc — 실패. android/app/src/{main,hook,avf}/java 의 .java 에서 public·protected (인터페이스 안의 것은 적지 않아도 public) 인
   메서드·생성자·클래스·인터페이스·enum·record 에 Javadoc(/** */)이 있어야 한다. 메서드·생성자의 Javadoc 에는
   설명 한 줄, 인자마다 같은 이름의 @param (모자라도 남아도 실패), void 가 아니면 @return (void 에 @return 이 있어도 실패).
   지나가는 것:
     @Override 가 붙은 것 (위의 것을 물려받는다), {@inheritDoc} 만 있는 Javadoc
     메서드 몸 안(익명 클래스·람다·지역 클래스), 필드 초기값 안의 익명 클래스, enum 상수의 몸, private 타입 안
     인자의 애너테이션(@NotShown("…") 등)과 final 은 이름이 아니다. Javadoc 안의 /* 글은 주석을 열지 않는다.
   @throws 와 타입 인자(@param <T>)는 보지 않는다 (사람이 리뷰에서 본다).
2) 옛 이슈 번호 — 실패. 같은 파일의 주석에 `#숫자` 가 있으면 실패.
   이전 비공개 저장소의 이슈 번호라 이 저장소에서 찾을 수 없다: 까닭을 문장으로 쓴다 (AGENTS.md).
   지나가는 것: `TODO(#N)`·`FIXME(#N)` (stopgap-check.py 가 요구한다), 상류 이름이 바로 앞에 붙은 번호
   (`DroidDeck #4013`, `Nightjar PR #291`, `owner/repo#12`), 어셈블리 즉값 (`#0x2a`, `mov x8,#99`, `lsl #16`).

허용 목록 tools/ci/javadoc-allow.txt: 상류에서 가져온 파일의 경로만 (android/app/src/ 아래, 한 줄에 하나, # 은 주석).
상류 파일은 상류 모양을 지키려 고치지 않는다 (docs/third-party.md). com/droiddeck/ 아래도 상류다.

usage: tools/ci/javadoc-check.py [저장소 폴더 (기본 이 저장소)]   위반이면 1
       tools/ci/javadoc-check.py --count [저장소 폴더]          패키지별 빠진 수만 (종료 코드 0)
       tools/ci/javadoc-check.py --selftest                     예시 소스로 스스로 시험
"""
import os
import re
import sys
import tempfile
from collections import Counter

MAIN = "android/app/src/main/java"
SOURCES = (MAIN, "android/app/src/hook/java", "android/app/src/avf/java")   # 두 판이 쓰는 것과 한쪽 판의 것
ALLOW = "tools/ci/javadoc-allow.txt"
UPSTREAM_DIRS = ("android/app/src/hook/java/com/droiddeck/",)

TYPE_WORDS = {"class", "interface", "enum", "record"}
MODIFIERS = {"public", "protected", "private", "static", "final", "abstract", "synchronized", "native", "transient",
             "volatile", "strictfp", "default", "sealed", "non-sealed"}

# 2) 옛 이슈 번호
ISSUE = re.compile(r"(?<![\w&/#])#(\d+)\b")
TODO_REF = re.compile(r"\b(?:TODO|FIXME|HACK|XXX)\s*\(\s*#\d+\s*\)")
UPSTREAM_NAMES = ("DroidDeck", "Nightjar", "Artemis", "Moonlight", "moonlight-android", "moonlight-common-c", "Sunshine",
                  "Apollo", "Cortex", "Ghostty", "Winlator", "Bannerlator", "Mesa", "KWin", "Termux", "wlroots", "AOSP",
                  "libadrenotools", "scrcpy", "Wayland", "Android", "Chromium", "Firefox", "Zig")
ASM_IMM = re.compile(r"(?:\b[xwXW](?:\d+|zr|sp)\s*,\s*|\b(?:lsl|lsr|asr|ror)\s+)$")   # 어셈블리 즉값 (mov x8,#99, lsl #16)
UPSTREAM_REF = re.compile(r"\b(?:%s)\s+(?:(?:PR|pull|issue|이슈)\s*)?$" % "|".join(re.escape(n) for n in UPSTREAM_NAMES),
                          re.I)


# ---------------------------------------------------------------- 낱말 쪼개기

class Tok:
    __slots__ = ("kind", "text", "line")

    def __init__(self, kind, text, line):
        self.kind, self.text, self.line = kind, text, line   # kind: id 낱말, sym 기호 한 글자, doc /** */, cmt 그 밖의 주석, lit 글·수

    def __repr__(self):
        return "%s:%r@%d" % (self.kind, self.text, self.line)


def lex(src):
    """Java 소스를 낱말로. 글·글자 리터럴과 텍스트 블록은 lit 하나로, 주석은 doc·cmt 로 (안의 /* 나 // 는 주석을 열지 않는다)"""
    out, i, n, line = [], 0, len(src), 1
    while i < n:
        c = src[i]
        if c == "\n":
            line += 1
            i += 1
        elif c.isspace():
            i += 1
        elif src.startswith("//", i):
            j = src.find("\n", i)
            j = n if j < 0 else j
            out.append(Tok("cmt", src[i:j], line))
            i = j
        elif src.startswith("/*", i):
            j = src.find("*/", i + 2)
            j = n if j < 0 else j + 2
            text = src[i:j]
            out.append(Tok("doc" if text.startswith("/**") and text != "/**/" else "cmt", text, line))
            line += text.count("\n")
            i = j
        elif src.startswith('"""', i):
            j = i + 3
            while j < n and not src.startswith('"""', j):
                j += 2 if src[j] == "\\" else 1
            j = min(n, j + 3)
            out.append(Tok("lit", src[i:j], line))
            line += src.count("\n", i, j)
            i = j
        elif c in "\"'":
            j = i + 1
            while j < n and src[j] != c and src[j] != "\n":
                j += 2 if src[j] == "\\" else 1
            out.append(Tok("lit", src[i:j + 1], line))
            i = j + 1
        elif c.isalpha() or c == "_" or c == "$":
            j = i + 1
            while j < n and (src[j].isalnum() or src[j] in "_$"):
                j += 1
            out.append(Tok("id", src[i:j], line))
            i = j
        elif c.isdigit():
            j = i + 1
            while j < n and (src[j].isalnum() or src[j] in "._"):
                j += 1
            out.append(Tok("lit", src[i:j], line))
            i = j
        else:
            out.append(Tok("sym", c, line))
            i += 1
    return out


# ---------------------------------------------------------------- 선언 찾기

class Decl:
    def __init__(self, kind, name, line, doc, params=None, returns=False):
        self.kind, self.name, self.line, self.doc = kind, name, line, doc   # kind: type·method·ctor
        self.params, self.returns = params or [], returns


def skip_group(toks, i, open_, close):
    """toks[i] 가 여는 기호일 때 짝이 닫힌 다음 자리"""
    depth = 0
    while i < len(toks):
        t = toks[i]
        if t.kind == "sym":
            if t.text == open_:
                depth += 1
            elif t.text == close:
                depth -= 1
                if depth == 0:
                    return i + 1
        i += 1
    return i


def strip_annotations(code):
    """주석을 뺀 낱말에서 애너테이션(@이름, @a.b.이름(…))을 걷어 낸 낱말과 애너테이션 이름들. @interface 는 남긴다"""
    out, names, i = [], [], 0
    while i < len(code):
        t = code[i]
        if t.kind == "sym" and t.text == "@" and i + 1 < len(code) and code[i + 1].kind == "id" and code[i + 1].text != "interface":
            j = i + 1
            name = code[j].text
            j += 1
            while j + 1 < len(code) and code[j].text == "." and code[j + 1].kind == "id":
                name = code[j + 1].text
                j += 2
            if j < len(code) and code[j].text == "(":
                j = skip_group(code, j, "(", ")")
            names.append(name)
            i = j
            continue
        out.append(t)
        i += 1
    return out, names


def split_params(toks):
    """괄호 안 낱말을 인자 이름 목록으로: 맨 바깥 쉼표로 가르고(<> 안의 쉼표는 아님) 애너테이션을 뺀 마지막 낱말"""
    toks, _ = strip_annotations(toks)
    parts, cur, angle, paren = [], [], 0, 0
    for t in toks:
        if t.kind == "sym" and t.text == "<":
            angle += 1
        elif t.kind == "sym" and t.text == ">":
            angle -= 1
        elif t.kind == "sym" and t.text in "([":
            paren += 1
        elif t.kind == "sym" and t.text in ")]":
            paren -= 1
        if t.kind == "sym" and t.text == "," and angle == 0 and paren == 0:
            parts.append(cur)
            cur = []
        else:
            cur.append(t)
    if cur:
        parts.append(cur)
    names = []
    for p in parts:
        ids = [t.text for t in p if t.kind == "id"]
        if ids and ids[-1] != "this":
            names.append(ids[-1])
    return names


def classify(header, parent_kind, parent_private, parent_visible=True):
    """한 멤버 머리(주석 포함 낱말)를 Decl 로. 볼 것이 아니면 None. (Decl, 타입이면 그 종류와 private 여부)"""
    first = next((k for k, t in enumerate(header) if t.kind not in ("doc", "cmt")), None)
    if first is None:
        return None, None
    code_all = [t for t in header if t.kind not in ("doc", "cmt")]
    code, annos = strip_annotations(code_all)
    if not code:
        return None, None
    # Javadoc: 첫 낱말 앞의 마지막 /** */, 또는 애너테이션 사이에 끼운 것
    doc = None
    real_start = code[0]
    for t in header:
        if t is real_start:
            break
        if t.kind == "doc":
            doc = t
    words = [t.text for t in code]
    private = "private" in words
    implicit = parent_kind in ("interface", "@interface") and parent_visible and not private
    visible = ("public" in words or "protected" in words or implicit) and not parent_private
    line = (doc.line + doc.text.count("\n") + 1) if doc else code[0].line
    # 타입 선언
    for k, t in enumerate(code):
        if t.kind == "sym" and t.text == "(":
            break
        if t.kind == "id" and t.text in TYPE_WORDS and not (k > 0 and code[k - 1].text == "."):
            kind = t.text
            if k > 0 and code[k - 1].text == "@":
                kind = "@interface"
            name = code[k + 1].text if k + 1 < len(code) else "?"
            return (Decl("type", name, code[k].line, doc) if visible else None), (kind, private or parent_private, visible)
        if t.kind == "sym" and t.text == "=":
            return None, None
    # 메서드·생성자
    paren = next((k for k, t in enumerate(code) if t.kind == "sym" and t.text == "("), None)
    if paren is None or paren == 0 or code[paren - 1].kind != "id":
        return None, None
    if any(t.kind == "sym" and t.text == "=" for t in code[:paren]):
        return None, None
    if "Override" in annos or not visible:
        return None, None
    name = code[paren - 1].text
    before = code[:paren - 1]
    k, rest = 0, []
    while k < len(before):
        t = before[k]
        if t.kind == "sym" and t.text == "<" and not rest:
            k = skip_group(before, k, "<", ">")
            continue
        if not (t.kind == "id" and t.text in MODIFIERS):
            rest.append(t)
        k += 1
    close = skip_group(code, paren, "(", ")")
    params = split_params(code[paren + 1:close - 1])
    if not rest:
        return Decl("ctor", name, code[paren - 1].line, doc, params, False), None
    returns = not (len(rest) == 1 and rest[0].text == "void")
    return Decl("method", name, code[paren - 1].line, doc, params, returns), None


def declarations(src):
    """소스에서 볼 선언들 [Decl]. 메서드 몸·필드 초기값·enum 상수 몸 안은 들어가지 않는다"""
    toks = lex(src)
    out = []

    def body(i, kind, private, visible):
        """타입 몸: toks[i] 는 { 다음. 닫는 } 다음 자리를 돌려준다"""
        if kind == "enum":
            i = enum_constants(i)
        header = []
        while i < len(toks):
            t = toks[i]
            if t.kind == "sym" and t.text == "}":
                return i + 1
            if t.kind == "sym" and t.text == ";":
                if header:
                    decl, _ = classify(header, kind, private, visible)
                    if decl:
                        out.append(decl)
                header = []
                i += 1
                continue
            if t.kind == "sym" and t.text == "(":
                j = skip_group(toks, i, "(", ")")
                header.extend(toks[i:j])
                i = j
                continue
            if t.kind == "sym" and t.text == "=":
                code = [x for x in header if x.kind not in ("doc", "cmt")]
                if not (len(code) >= 1 and code[-1].text == "default"):
                    i = skip_initializer(i)
                    header = []
                    continue
            if t.kind == "sym" and t.text == "{":
                decl, sub = classify(header, kind, private, visible) if header else (None, None)
                if decl:
                    out.append(decl)
                if sub:
                    i = body(i + 1, *sub)
                else:
                    i = skip_group(toks, i, "{", "}")
                header = []
                continue
            header.append(t)
            i += 1
        return i

    def skip_initializer(i):
        """필드 초기값: = 부터 맨 바깥 ; 다음 자리까지 (안의 익명 클래스·람다·배열은 건너뜀)"""
        while i < len(toks):
            t = toks[i]
            if t.kind == "sym" and t.text in "({[":
                i = skip_group(toks, i, t.text, {"(": ")", "{": "}", "[": "]"}[t.text])
                continue
            if t.kind == "sym" and t.text == ";":
                return i + 1
            if t.kind == "sym" and t.text == "}":
                return i
            i += 1
        return i

    def enum_constants(i):
        """enum 상수 목록을 건너뜀: 맨 바깥 ; 다음, 또는 enum 을 닫는 } 자리"""
        while i < len(toks):
            t = toks[i]
            if t.kind == "sym" and t.text in "({":
                i = skip_group(toks, i, t.text, ")" if t.text == "(" else "}")
                continue
            if t.kind == "sym" and t.text == ";":
                return i + 1
            if t.kind == "sym" and t.text == "}":
                return i
            i += 1
        return i

    # 맨 위: package·import 다음의 타입들
    header, i = [], 0
    while i < len(toks):
        t = toks[i]
        if t.kind == "sym" and t.text == ";":
            header = []
            i += 1
            continue
        if t.kind == "sym" and t.text == "(":
            j = skip_group(toks, i, "(", ")")
            header.extend(toks[i:j])
            i = j
            continue
        if t.kind == "sym" and t.text == "{":
            decl, sub = classify(header, "top", False)
            if decl:
                out.append(decl)
            i = body(i + 1, *sub) if sub else skip_group(toks, i, "{", "}")
            header = []
            continue
        header.append(t)
        i += 1
    return out


# ---------------------------------------------------------------- Javadoc 읽기

TAG = re.compile(r"^\s*@(\w+)\s*(\S*)")


def doc_parts(text):
    """Javadoc 글을 (설명, [(태그, 첫 낱말)]) 로. 블록 태그는 줄 첫머리의 @이름 만 (글 속 {@code @x} 는 아니다)"""
    body = text[3:-2] if text.endswith("*/") else text[3:]
    lines = [re.sub(r"^\s*\*(?!/)", "", l) for l in body.split("\n")]
    desc, tags, in_desc = [], [], True
    for l in lines:
        m = TAG.match(l)
        if m:
            in_desc = False
            tags.append((m.group(1), m.group(2)))
        elif in_desc:
            desc.append(l)
    return " ".join(desc).strip(), tags


def problems(decl):
    """선언 하나의 빠짐: [글]"""
    if decl.doc is None:
        return ["Javadoc 없음"]
    desc, tags = doc_parts(decl.doc.text)
    if "{@inheritDoc}" in decl.doc.text:
        return []
    out = []
    returns_text = any(t == "return" and w for t, w in tags)
    if not desc and not (decl.kind == "method" and returns_text):
        out.append("설명 한 줄 없음")
    if decl.kind == "type":
        return out
    given = [w for t, w in tags if t == "param" and not w.startswith("<")]
    want = decl.params
    missing = [p for p in want if p not in given]
    extra = [p for p in given if p not in want]
    if missing:
        out.append("@param 빠짐: " + ", ".join(missing))
    if extra:
        out.append("없는 인자의 @param: " + ", ".join(extra))
    has_return = any(t == "return" for t, _ in tags)
    if decl.returns and not has_return:
        out.append("@return 없음")
    if not decl.returns and has_return:
        out.append("void·생성자에 @return")
    return out


def comment_issues(src):
    """주석 속 옛 이슈 번호: [(줄 번호, 번호, 줄 글)]"""
    out = []
    for t in lex(src):
        if t.kind not in ("doc", "cmt"):
            continue
        for k, l in enumerate(t.text.split("\n")):
            l2 = TODO_REF.sub("", l)
            for m in ISSUE.finditer(l2):
                if UPSTREAM_REF.search(l2[:m.start()]) or ASM_IMM.search(l2[:m.start()]):
                    continue
                out.append((t.line + k, m.group(0), l.strip()))
    return out


# ---------------------------------------------------------------- 저장소

def load_allow(root):
    p = os.path.join(root, ALLOW)
    if not os.path.exists(p):
        return set()
    with open(p, encoding="utf-8") as f:
        return {l.strip() for l in f if l.strip() and not l.lstrip().startswith("#")}


def java_files(root, base):
    top = os.path.join(root, base)
    for d, _, files in os.walk(top):
        for f in sorted(files):
            if f.endswith(".java"):
                yield os.path.relpath(os.path.join(d, f), root).replace(os.sep, "/")


def scan(root):
    """(빠진 Javadoc [(경로, 줄, 이름, 글)], 옛 번호 [(경로, 줄, 번호, 줄 글)], 허용 목록에서 없는 파일)"""
    allow = load_allow(root)
    missing, issues = [], []

    def upstream(rel):
        return rel in allow or rel.startswith(UPSTREAM_DIRS)

    for rel in (f for base in SOURCES for f in java_files(root, base)):
        if upstream(rel):
            continue
        with open(os.path.join(root, rel), encoding="utf-8", errors="replace") as f:
            src = f.read()
        for d in declarations(src):
            for p in problems(d):
                missing.append((rel, d.line, d.name, p))
        for n, num, l in comment_issues(src):
            issues.append((rel, n, num, l))
    gone = sorted(a for a in allow if not os.path.exists(os.path.join(root, a)))
    return missing, issues, gone


def main(argv):
    if argv[:1] == ["--selftest"]:
        return selftest()
    count = argv[:1] == ["--count"]
    if count:
        argv = argv[1:]
    root = argv[0] if argv else os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
    missing, issues, gone = scan(root)
    if count:
        c = Counter(os.path.dirname(p)[len("android/app/src/"):] for p, *_ in missing)
        ci = Counter(os.path.dirname(p) for p, *_ in issues)
        for k, v in sorted(c.items()):
            print("%5d  %s" % (v, k))
        for k, v in sorted(ci.items()):
            print("%5d #  %s" % (v, k))
        print("javadoc-check: 빠짐 %d, 옛 번호 %d" % (len(missing), len(issues)))
        return 0
    for p, n, name, msg in missing:
        print("javadoc-check: %s:%d: %s — %s" % (p, n, name, msg))
    for p, n, num, l in issues:
        print("javadoc-check: %s:%d: 주석의 옛 이슈 번호 %s — 까닭을 문장으로 (상류 번호면 상류 이름을 앞에): %s" % (p, n, num, l[:140]))
    for a in gone:
        print("javadoc-check: %s: 허용 목록에 있는데 파일이 없음 — %s 에서 지운다" % (a, ALLOW))
    bad = len(missing) + len(issues) + len(gone)
    if bad == 0:
        print("javadoc-check: 공개 선언의 Javadoc 이 다 있고 주석에 옛 이슈 번호가 없음")
    return 1 if bad else 0


# ---------------------------------------------------------------- 스스로 시험

SAMPLE = r'''
package a.b;

import java.util.Map;

/** 보기 클래스: 시험용. */
public final class Sample {
    /** 상수 */
    public static final Runnable R = new Runnable() {
        public void run() { }
    };

    public static final int[] T = {1, 2};

    /**
     * 받은 글을 로그에만 남긴다. shared_prefs/*.xml 처럼 Javadoc 안에 별표 글이 있어도 주석은 닫히지 않는다.
     * @param why 까닭, 화면에 내지 않음
     * @param n 몇 번, 0 이상
     */
    public static void annotated(@NotShown("로그") String why, final int n) { }

    /**
     * 짝을 센다.
     * @param m 이름 → 수, null 아님
     * @return 짝 수
     */
    public int generic(Map<String, Integer> m) { return 0; }

    @Override
    public String toString() { return ""; }

    public void undocumented(int a) {
        Runnable r = new Runnable() {
            public void inAnonymous() { }
        };
        Runnable l = () -> { };
        class Local { public void inLocal() { } }
    }

    /** 설명만 있음 */
    public int noTags(int count) { return count; }

    /**
     * 남는 이름.
     * @param x 없는 인자
     * @return 아무것
     */
    public void extra() { }

    /** 만든다. */
    public Sample() { }

    protected Sample(int x) { }

    private void hidden(int z) { }

    void packagePrivate(int z) { }

    /** {@inheritDoc} */
    public int inherited(int a) { return a; }

    public interface Port {
        void implicitPublic(String s);

        /**
         * 문서가 있는 것.
         * @param s 글
         * @return 길이
         */
        int documented(String s);
    }

    interface Hidden {
        void packageInterface(int v);
    }

    /** @return 이름만 있는 게터도 된다 */
    public String getter() { return ""; }

    /** @param at 몇 번째 */
    public record OnlyParam(int at) { }

    private static final class Inner {
        public void insidePrivate(int q) { }
    }

    /** 종류. */
    public enum Kind {
        A { public void constBody() { } },
        B(2);

        Kind() { }
        Kind(int v) { }

        public int value() { return 1; }
    }

    /** 레코드. */
    public record Press(String name, int count) {
        /**
         * 이름.
         * @return 이름
         */
        public String label() { return name; }
    }

    // TODO(#490): 할 일 번호는 지나감. DroidDeck #4013 상류 번호도. #0x542a 즉값도.
    // 옛 번호 #232 는 실패
    /** 리뷰 (#411) */
    static final int X = 1;
}
'''


def selftest():
    ok = True

    def check(name, got, want):
        nonlocal ok
        good = got == want
        ok = ok and good
        print("%s %s: %s" % ("ok  " if good else "FAIL", name, got if good else "%r != %r" % (got, want)))

    found = sorted((d.name, p) for d in declarations(SAMPLE) for p in problems(d))
    check("빠짐: 애너테이션 붙은 인자·Javadoc 속 /*·@Override·익명·람다·지역 클래스·private·enum 상수 몸은 지나감", found, sorted([
        ("undocumented", "Javadoc 없음"),
        ("noTags", "@param 빠짐: count"), ("noTags", "@return 없음"),
        ("extra", "없는 인자의 @param: x"), ("extra", "void·생성자에 @return"),
        ("Sample", "Javadoc 없음"),          # protected Sample(int)
        ("implicitPublic", "Javadoc 없음"), ("Port", "Javadoc 없음"),
        ("value", "Javadoc 없음"), ("OnlyParam", "설명 한 줄 없음"),
    ]))
    check("인자 이름: 애너테이션·final·제네릭 쉼표", split_params(lex('@NotShown("a, b") final Map<String, Integer> m, int... xs, @A @B(1) T t')),
          ["m", "xs", "t"])
    check("주석의 옛 번호: TODO(#N)·상류 이름 뒤·16진은 지나감", [(num) for _, num, _ in comment_issues(SAMPLE)], ["#232", "#411"])
    check("글 속 번호는 주석이 아님", [n for _, n, _ in comment_issues('class A { String s = "#12 // #13"; char c = \'"\'; } // #14')], ["#14"])
    check("어셈블리 즉값", comment_issues("// mov x8,#99 … movk, hw=1 (lsl #16), 옛 (#12, #13)"), [(1, "#12", "// mov x8,#99 … movk, hw=1 (lsl #16), 옛 (#12, #13)"), (1, "#13", "// mov x8,#99 … movk, hw=1 (lsl #16), 옛 (#12, #13)")])
    check("Nightjar PR 번호와 repo#N 은 상류", comment_issues("// Nightjar #291, Nightjar PR #3, foo/bar#12, (#7)"),
          [(1, "#7", "// Nightjar #291, Nightjar PR #3, foo/bar#12, (#7)")])
    with tempfile.TemporaryDirectory() as d:
        os.makedirs(os.path.join(d, MAIN, "x"))
        os.makedirs(os.path.join(d, SOURCES[1], "com/droiddeck"))
        os.makedirs(os.path.join(d, "tools/ci"))
        with open(os.path.join(d, MAIN, "x/A.java"), "w") as f:
            f.write("package x;\npublic class A { public void f() { } }\n")
        with open(os.path.join(d, MAIN, "x/Up.java"), "w") as f:
            f.write("package x;\npublic class Up { public void f() { } } // #5\n")
        with open(os.path.join(d, SOURCES[1], "com/droiddeck/W.java"), "w") as f:
            f.write("package com.droiddeck;\npublic class W { public void f() { } }\n")
        with open(os.path.join(d, ALLOW), "w") as f:
            f.write("# 상류\n%s/x/Up.java\n%s/x/Gone.java\n" % (MAIN, MAIN))
        missing, issues, gone = scan(d)
        check("저장소: 허용 목록·com/droiddeck 은 안 보고, 없는 파일은 알림",
              (sorted((os.path.basename(p), n) for p, _, n, _ in missing), issues, gone),
              ([("A.java", "A"), ("A.java", "f")], [], [MAIN + "/x/Gone.java"]))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
