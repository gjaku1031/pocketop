#!/usr/bin/env python3
"""우분투에 담기는 파일(guest/, vm/system, vm/session. 고르는 곳은 guest_source.py)에 한국어로만 보이는 글이 남지 않았는지 본다 (#12). 앱의 Java 는 hangul-check.py 가 본다.

지나가는 것:
  - 주석, 파이썬 docstring
  - 두 언어를 같이 준 것: t "한국어" "English" · say "한국어" "English" · t("한국어", "English"[, 끼울 값]),
    데스크탑 항목·metadata.json 의 Name[ko]·Description[ko] (같은 파일에 [ko] 없는 것이 있을 때)
  - tools/ci/guest-hangul-allow.txt 에 적은 것: 로그, 앱과 주고받는 표식
허용 목록은 줄기만 한다: 목록에 있는데 파일에 없으면 실패다. 새 글은 t 로 두 언어를 준다.

usage: tools/ci/guest-hangul-check.py             허용 목록에 없는 글이 있으면 목록을 찍고 1
       tools/ci/guest-hangul-check.py --update    허용 목록에서 이제 없는 줄을 지운다 (더하지는 않는다)
       tools/ci/guest-hangul-check.py --selftest
"""
import ast
import collections
import os
import re
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
sys.dont_write_bytecode = True
from guest_source import PARTS, guest_files  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
ALLOW = "tools/ci/guest-hangul-allow.txt"
HANGUL = re.compile("[\u1100-\u11ff\u3130-\u318f\uac00-\ud7ff]")
DQ, SQ = r'"(?:\\.|[^"\\])*"', r"'[^']*'"
# 셸·펄·설정 파일의 # 주석: 줄 처음이나 빈칸 뒤 (${x#y}·$# 은 아니다)
HASH = re.compile(r"(?P<note>(?:(?<=[\s;])|^)#[^\n]*)|(?P<text>%s|%s)" % (DQ, SQ), re.M)
SLASH = re.compile(r"(?P<note>//[^\n]*|/\*.*?\*/)|(?P<text>%s|'(?:\\.|[^'\\\n])*'|`(?:\\.|[^`\\])*`)" % DQ, re.S)
MARKUP = re.compile(r"(?P<note><!--.*?-->)|(?P<text>%s)" % DQ, re.S)
PAIR = re.compile(r"(?:\bt\b|\bsay\b)\s*\(?\s*$")


def kind(path, text):
    first = text.split("\n", 1)[0]
    if path.endswith(".py") or re.match(r"#!.*python", first):
        return "python"
    if path.endswith((".js", ".qml", ".json")) or "/apt.conf.d/" in path or "/polkit-1/" in path:
        return SLASH
    if path.endswith((".svg", ".xml")) or first.startswith("<?xml"):
        return MARKUP
    return HASH


def python(text):
    """파이썬: docstring 과 t(한국어, 영어) 를 뺀 글 (줄, 글)"""
    tree, skip, out = ast.parse(text), set(), []
    for n in ast.walk(tree):
        if isinstance(n, ast.Expr) and isinstance(n.value, ast.Constant):
            skip.add(id(n.value))
        if isinstance(n, ast.Call) and isinstance(n.func, ast.Name) and n.func.id == "t" and len(n.args) in (2, 3):   # 셋째는 끼울 값 (desktop_pack.t)
            en = [c.value for c in ast.walk(n.args[1]) if isinstance(c, ast.Constant)]
            if en and not any(HANGUL.search(str(v)) for v in en):
                skip.update(id(c) for c in ast.walk(n.args[0]))
    for n in ast.walk(tree):
        if isinstance(n, ast.Constant) and isinstance(n.value, str) and id(n) not in skip and HANGUL.search(n.value):
            out.append((n.lineno, n.value))
        # 함수 안에서 t 를 변수로도 쓰면 그 함수의 t(…) 는 돌다가 죽는다 (UnboundLocalError)
        if isinstance(n, ast.FunctionDef):
            names = [c for c in ast.walk(n) if isinstance(c, ast.Name) and c.id == "t"]
            if any(isinstance(c.ctx, ast.Store) for c in names) and any(isinstance(c, ast.Call) and c.func in names for c in ast.walk(n)):
                out.append((n.lineno, "%s: 변수 t 가 함수 t 를 가림" % n.name))
    return sorted(out)


def keyed(value, whole):
    """Name[ko]=… 을 지운 글. 짝인 Name= 이 없으면 그대로"""
    return re.sub(r"(?:(?<=\\n)|\b)(Name|Comment|GenericName|Description)\[ko\]=(?:(?!\\n|\n).)*", lambda m: "" if re.search(r"(?:^|[\"'\n]|\\n)%s=" % m.group(1), whole) else m.group(), value)


def scan(path, text):
    """위반 (줄, 글) 목록"""
    how = kind(path, text)
    if how == "python":
        return python(text)
    out, rest, last, found = [], [], 0, list(how.finditer(text))
    for i, m in enumerate(found):
        rest.append(text[last:m.start()])
        last = m.end()
        if m.group("note") is not None:
            rest.append("\n" * m.group().count("\n"))
            continue
        before, value = text[:m.start()], m.group()
        rest.append("\n" * value.count("\n"))
        if not HANGUL.search(value):
            continue
        if PAIR.search(before[-40:]) and i + 1 < len(found):
            n = found[i + 1]
            if n.group("text") and re.fullmatch(r"[\s\\]*,?\s*", text[m.end():n.start()]) and len(n.group()) > 2 and not HANGUL.search(n.group()):
                continue
        key = re.search(r'"(\w+)\[ko\]"\s*:\s*$', before[-60:])
        if key and re.search(r'"%s"\s*:' % key.group(1), text):
            continue
        if HANGUL.search(keyed(value, value)):
            out.append((before.count("\n") + 1, value[1:-1]))
    rest.append(text[last:])
    # 데스크탑 항목 파일(.desktop)의 Name[ko]=… 과 XML 의 <comment xml:lang="ko">…</comment> (따옴표 글은 위에서 빠졌다)도 짝이 있으면 두 언어다
    pair = lambda m: "" if "<%s>" % m.group(1) in text else m.group()   # noqa: E731
    out += [(n, line.strip()) for n, line in enumerate("".join(rest).split("\n"), 1) if HANGUL.search(re.sub(r"<(\w+) xml:lang=>[^<]*</\1>", pair, keyed(line, text)))]
    return sorted(out)


def files():
    return [f for f in guest_files(ROOT) if not f.endswith((".c", ".h"))]


def flat(value):
    return value.replace("\n", "\\n").replace("\t", "\\t")


def collect():
    found, names = collections.defaultdict(list), files()
    for f in names:
        with open(os.path.join(ROOT, f), "rb") as h:
            data = h.read()
        if b"\0" in data:
            continue   # 빌드한 프로그램. 글은 그 소스에서 본다
        for line, value in scan(f, data.decode("utf-8")):
            found[f, flat(value)].append(line)
    return found, len(names)


def allowed():
    """(파일의 줄 그대로, 허용한 (파일, 글) 의 수)"""
    with open(os.path.join(ROOT, ALLOW), encoding="utf-8") as h:
        lines = h.read().rstrip("\n").split("\n")
    return lines, collections.Counter(tuple(v.split("\t", 1)) for v in lines if v and not v.startswith("#"))


def main():
    found, count = collect()
    rows, allow = allowed()
    if not count:
        print("게스트 한글 검사: 볼 파일이 없음")
        return 1
    if "--update" in sys.argv:
        left, keep = {k: len(v) for k, v in found.items()}, []
        for line in rows:
            k = tuple(line.split("\t", 1))
            if line and not line.startswith("#"):
                if left.get(k, 0) == 0:
                    continue
                left[k] -= 1
            keep.append(line)
        with open(os.path.join(ROOT, ALLOW), "w", encoding="utf-8") as h:
            h.write("\n".join(keep) + "\n")
        print("허용 목록: %d줄 → %d줄" % (sum(allow.values()), sum(allowed()[1].values())))
        return 0
    bad = [(f, line, v) for (f, v), lines in sorted(found.items()) for line in lines[allow[f, v]:]]
    stale = [k for k, n in sorted(allow.items()) if n > len(found.get(k, []))]
    for f, line, v in bad:
        print("%s:%d: %s" % (f, line, v[:200]))
    for f, v in stale:
        print("허용 목록에 남은 줄 (--update 로 지운다): %s\t%s" % (f, v[:200]))
    if bad:
        print("사람에게 보이는 글이면 t 로 한국어와 영어를 같이 준다 (tools/ci/guest-hangul-check.py 의 머리 설명)")
    if bad or stale:
        return 1
    print("게스트 한글 검사 통과 (%d개 파일, 허용 %d줄)" % (count, sum(allow.values())))
    return 0


CASES = [
    ("셸 주석", "a.sh", "# 가\nx=1 # 나\n", []),
    ("셸 글", "a.sh", 'echo "가"\n', ["가"]),
    ("빈칸 없는 # 은 주석이 아니다", "a.sh", 'n=${x#가}\n', ["n=${x#가}"]),
    ("두 언어", "a.sh", 't "가" "a"\nsay "나 $x" "b $x"\n', []),
    ("두 언어, 줄을 이음", "a.sh", 't "가" \\\n  "a" >&2\n', []),
    ("영어가 없음", "a.sh", 'say "가"\necho "b"\n', ["가"]),
    ("영어 자리도 한국어", "a.sh", 't "가" "나"\n', ["가", "나"]),
    ("영어가 빈 글", "a.sh", 't "가" ""\n', ["가"]),
    ("이름이 t 로 끝나는 다른 명령", "a.sh", 'print "가" "a"\n', ["가"]),
    ("여러 줄", "a.sh", 't "가\n나" "a\nb"\n', []),
    ("heredoc", "a.sh", "cat <<T\n가\nT\n", ["가"]),
    ("데스크탑 항목", "a.sh", "printf 'Name=a\\nName[ko]=가\\nExec=x\\n'\n", []),
    ("짝이 없는 데스크탑 항목", "a.sh", "printf 'Name[ko]=가\\n'\n", ["Name[ko]=가\\n"]),
    ("데스크탑 항목 파일", "a.desktop", "[Desktop Entry]\nName=a\nName[ko]=가\n", []),
    ("짝이 없는 데스크탑 항목 파일", "a.desktop", "[Desktop Entry]\nName[ko]=가\n", ["Name[ko]=가"]),
    ("XML 의 언어 짝", "a.xml", '<c>a</c>\n<c xml:lang="ko">가</c>\n', []),
    ("짝이 없는 XML", "a.xml", '<c xml:lang="ko">가</c>\n', ["<c xml:lang=>가</c>"]),
    ("펄", "a", '#!/usr/bin/perl\nprint t("가", "a"); # 나\nprint "다";\n', ["다"]),
    ("파이썬", "a.py", '"""가"""\ndef f():\n    """나"""\n    print(t("다 %s", "c %s") % 1)  # 라\n    print("마")\n', ["마"]),
    ("파이썬 f-글", "a.py", 'print(f"가{1}")\n', ["가"]),
    ("파이썬 변수가 t 를 가림", "a.py", 'def f():\n    print(t("가", "a"))\n    for t, b in []:\n        pass\n', ["f: 변수 t 가 함수 t 를 가림"]),
    ("QML", "a.qml", '// 가\n/* 나 */\nText { text: "다" }\n', ["다"]),
    ("JSON", "a.json", '{"Name": "a", "Name[ko]": "가", "B[ko]": "나"}', ["나"]),
    ("확장자가 다른 XML", "a.conf", '<?xml version="1.0"?>\n<!-- 가 "나"\n다 -->\n<t x="라"/>', ["라"]),
    ("polkit 규칙", "usr/share/polkit-1/rules.d/a.rules", '// 가\nx("나");\n', ["나"]),
    ("SVG", "a.svg", '<!-- 가 --><t x="나"/>', ["나"]),
]


def selftest():
    bad = 0
    for name, path, text, want in CASES:
        got = [v for _, v in scan(path, text)]
        if got != want:
            print("실패 %s: %r (바란 것 %r)" % (name, got, want))
            bad = 1
    with tempfile.TemporaryDirectory() as d:
        inside = ["guest/a", "vm/session/net/payload/bin/b", "vm/session/net/units/c.service", "vm/system/disk/etc/d", "vm/system/init"]
        for f in inside + ["vm/session/net/test/e.py", "vm/session/net/README.md", "vm/system/build.sh", "vm/relay/f.sh"]:
            os.makedirs(os.path.dirname(os.path.join(d, f)), exist_ok=True)
            open(os.path.join(d, f), "w").close()
        os.symlink("../../../../../guest/a", os.path.join(d, "vm/session/net/payload/bin/link"))
        if sorted(guest_files(d)) != inside:
            print("실패 우분투에 담기는 파일 고르기: %r" % sorted(guest_files(d)))
            bad = 1
    with open(os.path.join(ROOT, "vm/system/build.sh"), encoding="utf-8") as h:
        packed = re.search(r"for part in ([a-z -]+); do", h.read())
    if not packed or not set(packed.group(1).split()) <= set(PARTS):
        print("실패 vm/system/build.sh 가 담는 폴더가 guest_source.py 의 PARTS 에 없음: %s" % (packed and packed.group(1)))
        bad = 1
    print("자체 시험 실패" if bad else "자체 시험 통과")
    return bad


if __name__ == "__main__":
    sys.exit(selftest() if "--selftest" in sys.argv else main())
