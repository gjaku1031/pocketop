#!/usr/bin/python3
"""프로세스 경계 검사 (#345): 메인이 아닌 프로세스에서 도는 구성 요소가 프로세스마다 하나인 객체를 부르지 않는다.

AndroidManifest 에서 android:process 가 붙은 구성 요소(지금은 :wayland 의 GuiService)는 메인과 다른 프로세스다.
거기서 Session.get(this)·MonitorPacesetter.of(this) 같은 '프로세스마다 하나' 접근자를 부르면 메인의 객체가 아니라
그 프로세스에 새로 만든 빈 객체를 받는다: 컴파일·단위 시험은 통과하고 폰에서만 아무 일도 안 한다
(12-05 #342: GuiService 의 MonitorPacesetter 는 start() 되지 않아 늘 APPLIED 가 아니었다).
메인의 상태가 필요하면 메인이 바인더(GuiClient → GuiLink → GuiService.T_*)로 넘긴다.

'프로세스마다 하나' 접근자: 앱 코드에서 'static … get(Context' 또는 'static … of(Context' 로 선언된 메서드, 그리고 PocketopApp.
보는 파일: 매니페스트에서 android:process 가 붙은 구성 요소의 .java 하나씩 (그 파일이 부르는 다른 클래스까지 따라가지는 않는다).
주석·문자열 안은 보지 않는다. 못 보는 꼴: 정적 import 뒤 짧은 이름(get(this)), 메서드 참조(Session::get), 중첩 클래스의 접근자.

usage: tools/ci/process-check.py [저장소 폴더 (기본 이 저장소)]   위반이면 1
       tools/ci/process-check.py --selftest                      위반 예시에서 실패하는지 (임시 폴더)
"""
import contextlib
import io
import os
import re
import sys
import tempfile

MANIFEST = "android/app/src/main/AndroidManifest.xml"
SRC = "android/app/src/main/java"
PKG = "io.github.gjaku1031.pocketop"

COMPONENT = re.compile(r"<(?:service|activity|receiver|provider)\b[^>]*>", re.S)
NAME = re.compile(r'android:name="([^"]+)"')
PROCESS = re.compile(r'android:process="([^"]+)"')
ACCESSOR = re.compile(r"\bclass\s+(\w+)|\bstatic\s+(?:synchronized\s+)?[\w.<>]+\s+(get|of)\s*\(\s*(?:android\.content\.)?Context\b")


def strip(src):
    """주석과 문자열·글자 리터럴을 공백으로 (줄 수는 지킨다)"""
    out, i, n = [], 0, len(src)
    while i < n:
        if src.startswith("//", i):
            j = src.find("\n", i); j = n if j < 0 else j
        elif src.startswith("/*", i):
            j = src.find("*/", i + 2); j = n if j < 0 else j + 2
        elif src[i] in "\"'":
            q, j = src[i], i + 1
            while j < n and src[j] != q and src[j] != "\n":
                j += 2 if src[j] == "\\" else 1
            j += 1
        else:
            out.append(src[i]); i += 1; continue
        out.append(re.sub(r"[^\n]", " ", src[i:j])); i = j
    return "".join(out)


def java_files(root):
    for dp, _, fn in os.walk(os.path.join(root, SRC)):
        for f in fn:
            if f.endswith(".java"):
                yield os.path.join(dp, f)


def accessors(root):
    """'프로세스마다 하나' 접근자의 호출 꼴: {'Session.get', 'MonitorPacesetter.of', …} 와 PocketopApp"""
    found = set()
    for p in java_files(root):
        text = strip(open(p, encoding="utf-8").read())
        cls = None
        for m in ACCESSOR.finditer(text):
            if m.group(1):
                cls = cls or m.group(1)   # 파일의 첫 class = 바깥 클래스
            elif cls:
                found.add(cls + "." + m.group(2))
    return found


def other_process_files(root):
    xml = open(os.path.join(root, MANIFEST), encoding="utf-8").read()
    out = []
    for tag in COMPONENT.findall(xml):
        name, proc = NAME.search(tag), PROCESS.search(tag)
        if not name or not proc:
            continue
        cls = name.group(1)
        if cls.startswith("."):
            cls = PKG + cls
        out.append((proc.group(1), os.path.join(SRC, cls.replace(".", "/") + ".java")))
    return out


def check(root):
    names = accessors(root)
    call = re.compile(r"(?<![\w$])(?:[\w.]*\.)?(" + "|".join(re.escape(n) for n in sorted(names)) + r")\s*\(|\bPocketopApp\b")
    bad = []
    files = other_process_files(root)
    for proc, f in files:
        path = os.path.join(root, f)
        if not os.path.exists(path):
            bad.append("  %s: 매니페스트의 %s 구성 요소인데 파일이 없다 (검사 갱신)" % (f, proc))
            continue
        raw = open(path, encoding="utf-8").read().split("\n")
        for n, line in enumerate(strip("\n".join(raw)).split("\n"), 1):
            for m in call.finditer(line):
                bad.append("  %s:%d (%s): %s" % (f, n, proc, raw[n - 1].strip()))
                break
    if bad:
        print("프로세스 경계: 메인이 아닌 프로세스에서 '프로세스마다 하나' 객체를 부름 — 그 프로세스의 빈 객체를 받는다."
              " 메인이 바인더로 넘긴다 (tools/ci/process-check.py 머리말):")
        print("\n".join(bad))
        return 1
    print("프로세스 경계 검사 통과 (%d개 구성 요소, 접근자 %d개)" % (len(files), len(names)))
    return 0


def quiet(f, *a):
    with contextlib.redirect_stdout(io.StringIO()):
        return f(*a)


def selftest():
    with tempfile.TemporaryDirectory() as t:
        d = os.path.join(t, SRC, "io/github/gjaku1031/pocketop")
        os.makedirs(os.path.join(d, "gui"))
        os.makedirs(os.path.join(t, os.path.dirname(MANIFEST)), exist_ok=True)
        open(os.path.join(t, MANIFEST), "w").write(
            '<manifest><application>\n<activity android:name=".Main" />\n'
            '<service android:name=".gui.Far"\n    android:process=":wayland" android:exported="false" />\n</application></manifest>\n')
        open(os.path.join(d, "Pace.java"), "w").write(
            "package io.github.gjaku1031.pocketop;\npublic class Pace {\n    public static synchronized Pace of(Context c) { return null; }\n"
            "    static class Inner { static Inner get(android.content.Context c) { return null; } }\n}\n")
        open(os.path.join(d, "Main.java"), "w").write("class Main { void a() { Pace.of(this); } }\n")
        far = os.path.join(d, "gui/Far.java")
        ok = ("class Far {\n    // Pace.of(this) 는 주석이라 보지 않는다\n    String s = \"Pace.of(x)\";\n"
              "    void a() { Space.of(1); pace.of(this); }\n}\n")
        open(far, "w").write(ok)
        if quiet(check, t) != 0:
            sys.exit("selftest: 위반 없는 Far.java 가 실패함")
        open(far, "w").write(ok.replace("void a() {", "void a() { io.github.gjaku1031.pocketop.Pace.of(this);\n        PocketopApp app = null;"))
        if quiet(check, t) != 1:
            sys.exit("selftest: 다른 프로세스의 Pace.of·PocketopApp 가 통과함")
    print("process-check.py selftest 통과")


if __name__ == "__main__":
    if sys.argv[1:] == ["--selftest"]:
        selftest()
    elif len(sys.argv) > 1:
        sys.exit(check(sys.argv[1]))
    else:
        sys.exit(check(os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "../.."))))
