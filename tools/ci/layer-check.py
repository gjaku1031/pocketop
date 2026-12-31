#!/usr/bin/python3
"""층 검사 (ADR-0072): 앱 Java 의 부름이 정한 방향(조립 → 화면 → 명령 → 기능 → 기반)을 거스르는 곳을 찾는다.

규칙은 docs/layers.md 의 표 넷이다: 층마다 부를 수 있는 층, 패키지마다의 층, 패키지와 다른 층에 있는 클래스,
그리고 까닭을 적고 남겨 둔 어긋남(허용).
그 파일만 고치면 검사가 따라간다. 이 스크립트에는 패키지 이름이 없다.

무엇을 '부름' 으로 보나 (파일 하나 → 클래스 하나를 한 번만 센다, 줄은 처음 나온 곳):
- import (static 포함)
- 코드 안에 바로 쓴 전체 이름 (io.github.gjaku1031.pocketop.pacesetter.MonitorFeed.of(c)). 위로 가는 부름은 거의 이 꼴이다
- 같은 패키지 안의 짧은 이름 (맨 위 패키지처럼 한 패키지에 층이 섞인 동안 필요하다)
주석·문자열 안은 보지 않는다. 상류 코드(com.limelight, com.droiddeck)는 보지도, 대상으로 세지도 않는다.

어긋남은 셋이다.
- 방향: 부르는 클래스의 층이 받는 클래스의 층을 부를 수 없다 (기능 → 조립, 명령 → 화면 …).
- 서로 물림: 기능 층의 두 패키지가 서로를 부른다. 기능끼리는 부를 수 있으나 한쪽으로만.
- 고리: 기능 층의 셋 이상이 돌아가며 부른다 (a → b → c → a). 하나를 읽으려면 모두 읽어야 하는 것은 서로 물림과 같다.
허용 표의 줄(부르는 곳 → 받는 것)에 맞는 부름은 어디에도 세지 않는다. 이름이 대문자로 끝나면 클래스, 아니면 패키지(그 아래 패키지 포함)다.
아무 부름에도 맞지 않는 허용 줄은 낡은 줄로 알린다: 고쳤으면 줄을 지운다.

지금은 세어 보고만 한다 (끝 코드 0). --strict 를 주면 어긋남이 하나라도 있거나 층을 모르는 패키지가 있으면 1.
보고의 숫자는 구조를 옮길 때마다 줄어야 한다: 옮긴 뒤에는 docs/layers.md 의 클래스 표에서 그 줄을 지운다.

usage: tools/ci/layer-check.py [--strict] [-q] [저장소 폴더 (기본 이 저장소)]
         -q        어긋남 목록 없이 셈만
       tools/ci/layer-check.py --selftest     어긋남 예시를 찾아내는지 (임시 폴더)
"""
import collections
import contextlib
import io
import os
import re
import sys
import tempfile

sys.dont_write_bytecode = True
from java_source import SOURCES, SRC, java_files, strip  # noqa: E402

RULES = "docs/layers.md"
PKG = "io.github.gjaku1031.pocketop"
ROOT = "(맨 위)"   # 표에서 맨 위 패키지(io.github.gjaku1031.pocketop 자신)를 적는 이름
FEATURE = "기능"   # 서로 물림을 보는 층 (docs/layers.md 의 층 이름)
GENERATED = {"R", "BuildConfig"}   # 빌드가 맨 위 패키지에 만드는 클래스: 소스가 없어도 클래스 표에 둘 수 있다

FQN = re.compile(r"\b" + re.escape(PKG) + r"((?:\.[a-z_][a-z0-9_]*)*)\.([A-Z]\w*)")
IMPORT = re.compile(r"^\s*import\s+(?:static\s+)?" + re.escape(PKG) + r"[\w.]*\s*;", re.M)
PACKAGE = re.compile(r"^\s*package\s+([\w.]+)\s*;", re.M)
WORD = re.compile(r"(?<![\w.$])[A-Z]\w*\b")   # 앞에 점이 있으면 다른 클래스의 중첩 타입이다
CELL = re.compile(r"`([^`]+)`")


# ---------------------------------------------------------------- 규칙 (docs/layers.md)

def tables(text):
    """'## 제목' 아래의 첫 표를 {제목: [[칸, …], …]} 로 (머리줄과 --- 줄은 뺀다)"""
    out, title = {}, None
    for line in text.split("\n"):
        if line.startswith("## "):
            title = line[3:].strip()
            continue
        if title and line.startswith("|"):
            cells = [c.strip() for c in line.strip().strip("|").split("|")]
            if set("".join(cells)) <= set("-: "):
                continue
            out.setdefault(title, []).append(cells)
    return {k: v[1:] for k, v in out.items()}   # 첫 줄은 머리줄


def names(cell):
    """칸 안의 `이름` 들. 없으면 칸의 글 그대로 (층 이름처럼 backtick 없이 쓴 것)"""
    found = CELL.findall(cell)
    return found or [w.strip() for w in cell.split(",") if w.strip()]


class Rules:
    def __init__(self, text):
        t = tables(text)
        for need in ("층", "패키지", "클래스"):   # 허용 표는 없어도 된다
            if need not in t:
                raise SystemExit("%s: '## %s' 표가 없다" % (RULES, need))
        self.order, self.allowed = [], {}
        for row in t["층"]:
            layer = names(row[0])[0]
            self.order.append(layer)
            self.allowed[layer] = set(names(row[-1]))
        self.packages = {}
        for row in t["패키지"]:
            for p in names(row[0]):
                self.packages["" if p == ROOT else p] = self.layer_name(row[1], row[0])
        self.classes = {}
        for row in t["클래스"]:
            for c in names(row[0]):
                self.classes[c] = self.layer_name(row[1], row[0])
        self.allows = []   # [(부르는 곳 이름들, 받는 것 이름들)]
        for row in t.get("허용", []):
            self.allows.append((names(row[0]), names(row[1])))
        for layer, ok in self.allowed.items():
            for o in ok:
                if o not in self.allowed:
                    raise SystemExit("%s: 층 '%s' 이 부를 수 있다는 '%s' 는 층 표에 없다" % (RULES, layer, o))

    def layer_name(self, cell, row):
        layer = names(cell)[0]
        if layer not in self.allowed:
            raise SystemExit("%s: %s 의 층 '%s' 은 층 표에 없다" % (RULES, row, layer))
        return layer

    def of_package(self, pkg):
        """패키지의 층. 표에 없으면 가장 가까운 윗 패키지의 것 (맨 위는 물려주지 않는다), 그것도 없으면 None"""
        p = pkg
        while p:
            if p in self.packages:
                return self.packages[p]
            p = p.rpartition(".")[0]
        return self.packages.get("") if pkg == "" else None

    def allowance(self, src, dst):
        """(패키지, 클래스) → (패키지, 클래스) 부름에 맞는 허용 줄의 번호, 없으면 None"""
        for i, (callers, callees) in enumerate(self.allows):
            if any(matches(n, *src) for n in callers) and any(matches(n, *dst) for n in callees):
                return i
        return None

    def of_class(self, pkg, cls):
        key = (pkg + "." + cls) if pkg else cls
        return self.classes.get(key) or self.of_package(pkg)


def matches(name, pkg, cls):
    """허용 표의 이름이 그 클래스를 가리키나: 대문자로 끝나면 클래스(맨 위는 클래스 이름만), 아니면 패키지와 그 아래"""
    last = name.rpartition(".")[2]
    if last[:1].isupper():
        return name == ((pkg + "." + cls) if pkg else cls)
    return pkg == name or pkg.startswith(name + ".")


# ---------------------------------------------------------------- 코드 읽기

def relpkg(full):
    """io.github.gjaku1031.pocketop.a.b → 'a.b', 맨 위는 '', 우리 것이 아니면 None"""
    if full == PKG:
        return ""
    if full.startswith(PKG + "."):
        return full[len(PKG) + 1:]
    return None


def read(root):
    """[(경로, 패키지, 클래스, 지운 글)] 우리 패키지의 파일만"""
    out = []
    for path in java_files(root):
        raw = open(path, encoding="utf-8").read()
        m = PACKAGE.search(raw)
        pkg = relpkg(m.group(1)) if m else None
        if pkg is None:
            continue
        out.append((path, pkg, os.path.basename(path)[:-5], strip(raw)))
    return out


def refs(files):
    """파일마다 부르는 클래스: {경로: {(패키지, 클래스): 줄}}"""
    by_pkg = collections.defaultdict(set)
    for _, pkg, cls, _ in files:
        by_pkg[pkg].add(cls)
    out = {}
    for path, pkg, cls, text in files:
        seen = {}
        lines = text.split("\n")
        for n, line in enumerate(lines, 1):
            if PACKAGE.match(line):
                continue
            for m in FQN.finditer(line):
                p = m.group(1)[1:]
                seen.setdefault((p, m.group(2)), n)
            if IMPORT.match(line):
                continue
            mates = by_pkg[pkg]
            for w in WORD.findall(line):
                if w in mates and w != cls:
                    seen.setdefault((pkg, w), n)
        seen.pop((pkg, cls), None)
        out[path] = seen
    return out


# ---------------------------------------------------------------- 검사

def rings(edges):
    """돌아가며 부르는 패키지의 묶음 [[이름, …], …]: 서로 닿을 수 있는 것끼리 셋 이상 (둘은 서로 물림이 알린다)"""
    calls = collections.defaultdict(set)
    for a, b in edges:
        calls[a].add(b)

    def reach(start):
        seen, todo = set(), [start]
        while todo:
            for b in calls[todo.pop()] - seen:
                seen.add(b)
                todo.append(b)
        return seen

    far = {a: reach(a) for a in list(calls)}
    groups = {frozenset(b for b in far[a] if a in far.get(b, ())) for a in far}
    return sorted(sorted(g) for g in groups if len(g) > 2)


def short(root, path):
    """보고에 쓸 짧은 이름: 두 판이 쓰는 것은 우리 패키지부터, 한쪽 판의 것은 앞에 판 이름을 붙인다"""
    rel = os.path.relpath(path, root)
    for src in SOURCES:
        base = src + "/" + PKG.replace(".", "/") + "/"
        if rel.startswith(base):
            return ("" if src == SRC else src.split("/")[-2] + ":") + rel[len(base):]
    return rel


def check(root, strict=False, quiet=False):
    rules = Rules(open(os.path.join(root, RULES), encoding="utf-8").read())
    files = read(root)
    known = {(pkg, cls) for _, pkg, cls, _ in files}
    unknown = sorted({pkg or ROOT for _, pkg, cls, _ in files if rules.of_class(pkg, cls) is None})
    stale = sorted(c for c in rules.classes if tuple(c.rpartition(".")[::2]) not in known and c not in GENERATED)
    deps = refs(files)
    bad, tally = [], collections.Counter()
    edges = collections.Counter()   # (기능 패키지, 기능 패키지) → 부르는 수
    first = {}   # (기능 패키지, 기능 패키지) → 처음 나온 자리
    used = set()   # 맞는 부름이 있던 허용 줄
    for path, pkg, cls, _ in files:
        src = rules.of_class(pkg, cls)
        if src is None:
            continue
        for (tp, tc), line in sorted(deps[path].items(), key=lambda x: x[1]):
            dst = rules.of_class(tp, tc)
            if dst is None:
                continue
            allow = rules.allowance((pkg, cls), (tp, tc))
            if allow is not None:
                used.add(allow)
                continue
            if dst not in rules.allowed[src]:
                tally[(src, dst)] += 1
                bad.append("  %s:%d  %s → %s  %s" % (short(root, path), line, src, dst, (tp + "." + tc) if tp else tc))
            # 서로 물림은 패키지끼리 본다: 클래스 표로 층을 바꾼 클래스는 옮길 것이라 셈에서 뺀다
            if src == dst == FEATURE and tp != pkg and rules.of_package(pkg) == FEATURE == rules.of_package(tp):
                edges[(pkg or ROOT, tp or ROOT)] += 1
                first.setdefault((pkg or ROOT, tp or ROOT), "%s:%d" % (short(root, path), line))
    mutual = sorted((a, b) for (a, b) in edges if a < b and (b, a) in edges)
    circles = rings(edges)

    print("층 검사 (%s): 방향 어긋남 %d 곳 (파일 %d 개), 서로 물린 기능 패키지 %d 쌍, 셋 이상의 고리 %d 개" % (
        RULES, len(bad), len({b.split(":")[0] for b in bad}), len(mutual), len(circles)))
    rank = {l: i for i, l in enumerate(rules.order)}
    for (s, d), n in sorted(tally.items(), key=lambda x: (rank[x[0][0]], rank[x[0][1]])):
        print("  %s → %s: %d" % (s, d, n))
    if not quiet and bad:
        print("방향 어긋남 (파일:줄  부르는 층 → 받는 층  받는 클래스):")
        print("\n".join(bad))
    if mutual:
        print("서로 물린 기능 패키지 (한쪽으로만 부르게 한다):")
        for a, b in mutual:
            print("  %s ↔ %s  (%s → %s %d, %s → %s %d)" % (a, b, a, b, edges[(a, b)], b, a, edges[(b, a)]))
    for ring in circles:
        print("돌아가며 부르는 기능 패키지 %d 개 (이 가운데 하나를 끊는다): %s" % (len(ring), ", ".join(ring)))
        for (a, b), n in sorted(edges.items()):
            if a in ring and b in ring:
                print("  %s → %s %d  (%s)" % (a, b, n, first[(a, b)]))
    if unknown:
        print("층을 모르는 패키지 (%s 의 패키지 표에 적는다): %s" % (RULES, ", ".join(unknown)))
    if stale:
        print("클래스 표에 있는데 그 자리에 없는 클래스 (옮겼으면 줄을 지운다): %s" % ", ".join(stale))
    unused = [rules.allows[i] for i in range(len(rules.allows)) if i not in used]
    if unused:
        print("맞는 부름이 없는 허용 줄 (고쳤으면 %s 의 허용 표에서 지운다): %s" % (
            RULES, "; ".join("%s → %s" % (", ".join(a), ", ".join(b)) for a, b in unused)))
    failing = bool(bad or mutual or circles or unknown or stale or unused)
    if strict:
        return 1 if failing else 0
    if failing:
        print("보고만 한다 (--strict 면 실패).")
    return 0


def run(root, strict=False, quiet=False):
    return check(root, strict, quiet)


# ---------------------------------------------------------------- 자체 시험

SELF_RULES = """# 층
## 층
| 층 | 뜻 | 부를 수 있는 층 |
|---|---|---|
| 조립 | 진입점 | 조립, 화면, 기능 |
| 화면 | 보이기 | 화면, 기능 |
| 기능 | 일 | 기능 |

## 패키지
| 패키지 | 층 | 맡은 일 |
|---|---|---|
| `(맨 위)` | 조립 | 진입점 |
| `screen` | 화면 | 아래 패키지 모두 |
| `a`, `b`, `d` | 기능 | |

## 클래스
| 클래스 | 층 | 까닭 |
|---|---|---|
| `Page` | 화면 | 맨 위에 남은 화면 |
"""

SELF_ALLOW = """
## 허용
| 부르는 곳 | 받는 것 | 까닭 |
|---|---|---|
| `a.A` | `App` | 시험 |
| `b` | `a` | 시험 |
"""


def quietly(f, *a):
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        code = f(*a)
    return code, buf.getvalue()


def selftest():
    with tempfile.TemporaryDirectory() as t:
        d = os.path.join(t, SRC, *PKG.split("."))
        for sub in ("a", "b", "screen/phone", "c", "d"):
            os.makedirs(os.path.join(d, sub), exist_ok=True)
        os.makedirs(os.path.join(t, "docs"))
        open(os.path.join(t, RULES), "w").write(SELF_RULES)

        def put(rel, body):
            pkg = PKG + ("." + os.path.dirname(rel).replace("/", ".") if os.path.dirname(rel) else "")
            open(os.path.join(d, rel), "w").write("package %s;\n%s\n" % (pkg, body))

        put("App.java", "public class App { Page p; a.A x; }")
        put("Page.java", "class Page { App app; }")                      # 화면 → 조립 (같은 패키지, 짧은 이름)
        put("screen/phone/Home.java", "import %s.a.A;\nclass Home { A a; }" % PKG)
        put("a/A.java", "public class A {\n  // io.github.gjaku1031.pocketop.App 은 주석\n  String s = \"io.github.gjaku1031.pocketop.App\";\n}")
        put("b/B.java", "public class B { }")
        code, out = quietly(run, t, True)
        if code != 1 or "방향 어긋남 1 곳" not in out or "Page.java:2  화면 → 조립  App" not in out:
            sys.exit("selftest: 같은 패키지의 화면 → 조립 을 못 찾음\n" + out)
        put("Page.java", "class Page { }")
        code, out = quietly(run, t, True)
        if code != 0:
            sys.exit("selftest: 어긋남 없는 나무가 실패함 (주석·문자열을 셌나)\n" + out)
        put("a/A.java", "public class A { void f() { io.github.gjaku1031.pocketop.App.go(); b.B x; } }")
        put("b/B.java", "import %s.a.A;\nimport static %s.screen.phone.Home.go;\npublic class B { }" % (PKG, PKG))
        code, out = quietly(run, t, False)
        if code != 0:
            sys.exit("selftest: 보고만 하는데 실패함\n" + out)
        for want in ("a/A.java:2  기능 → 조립  App", "b/B.java:3  기능 → 화면  screen.phone.Home", "방향 어긋남 2 곳"):
            if want not in out:
                sys.exit("selftest: '%s' 가 보고에 없음\n%s" % (want, out))
        put("a/A.java", "public class A { %s.b.B x; }" % PKG)
        put("b/B.java", "import %s.a.A;\npublic class B { }" % PKG)
        code, out = quietly(run, t, True)
        if code != 1 or "a ↔ b" not in out:
            sys.exit("selftest: 서로 물린 기능 패키지를 못 찾음\n" + out)
        if "셋 이상의 고리 0 개" not in out:
            sys.exit("selftest: 둘끼리의 물림을 고리로도 셌음\n" + out)
        put("b/B.java", "import %s.d.D;\npublic class B { }" % PKG)   # a → b → d
        put("d/D.java", "public class D { }")
        code, out = quietly(run, t, True)
        if code != 0:
            sys.exit("selftest: 한 방향인 셋이 실패함\n" + out)
        put("d/D.java", "import %s.a.A;\npublic class D { }" % PKG)   # … → a: 둘끼리는 물리지 않는다
        code, out = quietly(run, t, True)
        if code != 1 or "물린 기능 패키지 0 쌍, 셋 이상의 고리 1 개" not in out or ": a, b, d" not in out or "d → a 1  (d/D.java:2)" not in out:
            sys.exit("selftest: 셋이 도는 고리를 못 찾음\n" + out)
        os.remove(os.path.join(d, "d/D.java"))
        put("b/B.java", "public class B { }")
        put("c/C.java", "public class C { }")
        code, out = quietly(run, t, True)
        if code != 1 or "층을 모르는 패키지" not in out or ": c" not in out:
            sys.exit("selftest: 표에 없는 패키지를 못 찾음\n" + out)
        # 허용 표: 맞는 부름은 세지 않고(방향·서로 물림 모두), 맞는 것이 없는 줄은 알린다
        os.remove(os.path.join(d, "c/C.java"))
        open(os.path.join(t, RULES), "w").write(SELF_RULES + SELF_ALLOW)
        put("a/A.java", "public class A { void f() { io.github.gjaku1031.pocketop.App.go(); %s.b.B x; } }" % PKG)
        put("b/B.java", "import %s.a.A;\npublic class B { }" % PKG)
        code, out = quietly(run, t, True)
        if code != 0:
            sys.exit("selftest: 허용 표의 부름을 셌음\n" + out)
        put("a/A.java", "public class A { }")
        put("b/B.java", "public class B { }")
        code, out = quietly(run, t, True)
        if code != 1 or "맞는 부름이 없는 허용 줄" not in out or "a.A → App" not in out:
            sys.exit("selftest: 맞는 것이 없는 허용 줄을 못 찾음\n" + out)
        open(os.path.join(t, RULES), "w").write(SELF_RULES)
        os.remove(os.path.join(d, "Page.java"))
        code, out = quietly(run, t, True)
        if code != 1 or "그 자리에 없는 클래스" not in out:
            sys.exit("selftest: 옮긴 뒤 남은 클래스 표의 줄을 못 찾음\n" + out)
    print("layer-check.py selftest 통과")


if __name__ == "__main__":
    args = sys.argv[1:]
    if args == ["--selftest"]:
        selftest()
        sys.exit(0)
    strict = "--strict" in args
    quiet = "-q" in args
    rest = [a for a in args if a not in ("--strict", "-q")]
    if any(a.startswith("-") for a in rest) or len(rest) > 1:
        sys.exit(__doc__)
    root = rest[0] if rest else os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "../.."))
    sys.exit(run(root, strict, quiet))
