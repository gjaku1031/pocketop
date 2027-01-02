#!/usr/bin/python3
"""프로세스 경계 검사 (#345): 메인이 아닌 프로세스에서 도는 구성 요소가 프로세스마다 하나인 객체를 부르지 않는다.

매니페스트에서 android:process 가 붙은 구성 요소(:vm 의 VmService, :gpu 의 GuiService, :files 의 FilesService …)는 메인과 다른 프로세스다.
거기서 Session.get(this)·MonitorPacesetter.of(this) 같은 '프로세스마다 하나' 접근자를 부르면 메인의 객체가 아니라
그 프로세스에 새로 만든 빈 객체를 받는다: 컴파일·단위 시험은 통과하고 폰에서만 아무 일도 안 한다
(12-05 #342: GuiService 의 MonitorPacesetter 는 start() 되지 않아 늘 APPLIED 가 아니었다).
메인의 상태가 필요하면 메인이 바인더(GuiClient → GuiLink → GuiService.T_*)로 넘긴다.

'프로세스마다 하나' 접근자: 앱 코드에서 'static … get(Context' 또는 'static … of(Context' 로 선언된 메서드, 그리고 PocketopApp.
보는 파일: 두 매니페스트(main, avf)에서 android:process 가 붙은 구성 요소의 .java 와, 그 일을 나눠 맡는 패키지(PLACES)의 .java 전부.
메인에서만 도는 파일은 까닭과 함께 MAIN 에 적는다. 적지 않은 파일은 다른 프로세스에서 돈다고 본다: 새 파일이 저절로 검사에 든다.
패키지가 PLACES 에 없는 구성 요소는 ALONE 에 적는다. 둘 다 아니면 실패다: 새 프로세스를 더할 때 그 일이 어디 있는지 적게 한다.
그 밖의 패키지에서 불러 쓰는 클래스까지 따라가지는 않는다.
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

sys.dont_write_bytecode = True
from java_source import SOURCES, SRC, java_files, strip  # noqa: E402

# 뒤의 것이 앞의 것을 덮는다 (avf 는 GuiService 의 프로세스를 바꾼다)
MANIFESTS = ("android/app/src/main/AndroidManifest.xml", "android/app/src/avf/AndroidManifest.xml")
PKG = "io.github.gjaku1031.pocketop"
# 메인이 아닌 프로세스의 일이 든 패키지 → 그 프로세스
PLACES = {"vm": ":vm", "gui": ":gpu·:video", "phonefiles": ":files", "ninep": ":files", "relay": ":vm·:gpu·:files"}
# 그 패키지에 있지만 메인에서만 돌고, '프로세스마다 하나' 객체를 부르는 파일
MAIN = {"gui/GuiClient.java": "메인이 :gpu 에 붙는 쪽"}
# 제 파일 하나로 일이 끝나는 구성 요소
ALONE = {"RestartActivity": "앱을 다시 띄우고 끝난다"}

COMPONENT = re.compile(r"<(?:service|activity|receiver|provider)\b[^>]*>", re.S)
NAME = re.compile(r'android:name="([^"]+)"')
PROCESS = re.compile(r'android:process="([^"]+)"')
ACCESSOR = re.compile(r"\b(?:class|interface)\s+(\w+)|\bstatic\s+(?:synchronized\s+)?[\w.<>]+\s+(get|of)\s*\(\s*(?:android\.content\.)?Context\b")


def accessors(root):
    """'프로세스마다 하나' 접근자의 호출 꼴: {'Session.get', 'MonitorPacesetter.of', …} 와 PocketopApp"""
    found = set()
    for p in java_files(root):
        text = strip(open(p, encoding="utf-8").read())
        cls = None
        for m in ACCESSOR.finditer(text):
            if m.group(1):
                cls = cls or m.group(1)   # 파일의 첫 class·interface = 바깥 것
            elif cls:
                found.add(cls + "." + m.group(2))
    return found


def components(root):
    """다른 프로세스의 구성 요소: {클래스: 프로세스}"""
    out = {}
    for manifest in MANIFESTS:
        xml = re.sub(r"<!--.*?-->", "", open(os.path.join(root, manifest), encoding="utf-8").read(), flags=re.S)
        for tag in COMPONENT.findall(xml):
            name, proc = NAME.search(tag), PROCESS.search(tag)
            if name and proc:
                cls = name.group(1)
                out[PKG + cls if cls.startswith(".") else cls] = proc.group(1)
    return out


def other_process_files(root):
    """({파일: 프로세스}, 표와 어긋난 것)"""
    files, bad = {}, []
    top = PKG.replace(".", "/") + "/"
    for path in java_files(root):
        rel = os.path.relpath(path, root)
        inner = rel.split(top, 1)[-1]
        if inner.split("/")[0] in PLACES and inner not in MAIN:
            files[rel] = PLACES[inner.split("/")[0]]
    for cls, proc in components(root).items():
        inner = cls[len(PKG) + 1:] if cls.startswith(PKG + ".") else cls
        at = [f for f in (os.path.join(src, cls.replace(".", "/") + ".java") for src in SOURCES) if os.path.exists(os.path.join(root, f))]
        if not at:
            bad.append("  %s: 매니페스트의 %s 구성 요소인데 파일이 없다" % (cls, proc))
        elif inner.split(".")[0] not in PLACES and inner not in ALONE:
            bad.append("  %s (%s): 이 프로세스의 일이 어느 패키지에 있는지 process-check.py 의 PLACES 나 ALONE 에 적는다" % (cls, proc))
        files.update((f, proc) for f in at)
    return files, bad


def check(root):
    names = accessors(root)
    call = re.compile(r"(?<![\w$])(?:[\w.]*\.)?(" + "|".join(re.escape(n) for n in sorted(names)) + r")\s*\(|\bPocketopApp\b")
    files, bad = other_process_files(root)
    for f, proc in files.items():
        path = os.path.join(root, f)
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
    print("프로세스 경계 검사 통과 (%d개 구성 요소, 파일 %d개, 접근자 %d개)" % (len(components(root)), len(files), len(names)))
    return 0


def quiet(f, *a):
    with contextlib.redirect_stdout(io.StringIO()):
        return f(*a)


def selftest():
    with tempfile.TemporaryDirectory() as t:
        d = os.path.join(t, SRC, "io/github/gjaku1031/pocketop")
        os.makedirs(os.path.join(d, "gui"))
        for m in MANIFESTS:
            os.makedirs(os.path.join(t, os.path.dirname(m)), exist_ok=True)
        open(os.path.join(t, MANIFESTS[0]), "w").write(
            '<manifest><application>\n<activity android:name=".Main" />\n'
            '<service android:name=".gui.Far"\n    android:process=":wayland" android:exported="false" />\n</application></manifest>\n')
        avf = os.path.join(t, MANIFESTS[1])
        empty = "<manifest><application>\n</application></manifest>\n"
        open(avf, "w").write(empty)
        open(os.path.join(d, "Pace.java"), "w").write(
            "package io.github.gjaku1031.pocketop;\npublic class Pace {\n    public static synchronized Pace of(Context c) { return null; }\n"
            "    static class Inner { static Inner get(android.content.Context c) { return null; } }\n}\n")
        open(os.path.join(d, "Setup.java"), "w").write("public interface Setup {\n    static Setup get(Context c) { return null; }\n}\n")
        open(os.path.join(d, "Main.java"), "w").write("class Main { void a() { Pace.of(this); } }\n")
        far = os.path.join(d, "gui/Far.java")
        ok = ("class Far {\n    // Pace.of(this) 는 주석이라 보지 않는다\n    String s = \"Pace.of(x)\";\n"
              "    String block = \"\"\"\n        Pace.of(this) 는 글 블록 안이다\n        \"\"\";\n"
              "    void a() { Space.of(1); pace.of(this); }\n}\n")
        open(far, "w").write(ok)
        if quiet(check, t) != 0:
            sys.exit("selftest: 위반 없는 Far.java 가 실패함")
        open(far, "w").write(ok.replace("void a() {", "void a() { io.github.gjaku1031.pocketop.Pace.of(this);\n        PocketopApp app = null;"))
        if quiet(check, t) != 1:
            sys.exit("selftest: 다른 프로세스의 Pace.of·PocketopApp 가 통과함")
        open(far, "w").write(ok.replace("void a() {", "void a() { Setup.get(this);"))
        if quiet(check, t) != 1:
            sys.exit("selftest: 다른 프로세스의 인터페이스 접근자가 통과함")
        open(far, "w").write(ok)
        helper, client = os.path.join(d, "gui/Helper.java"), os.path.join(d, "gui/GuiClient.java")
        open(client, "w").write("class GuiClient { void a() { Pace.of(this); } }\n")
        if quiet(check, t) != 0:
            sys.exit("selftest: 메인에서만 도는 파일(MAIN)이 실패함")
        open(helper, "w").write("class Helper { void a() { Pace.of(this); } }\n")
        if quiet(check, t) != 1:
            sys.exit("selftest: 구성 요소의 일을 나눠 맡은 파일의 Pace.of 가 통과함")
        os.remove(helper)
        os.makedirs(os.path.join(d, "fresh"))
        new = os.path.join(d, "fresh/New.java")
        open(new, "w").write("class New { }\n")
        open(avf, "w").write(empty.replace("\n</app", '\n<service android:name=".fresh.New" android:process=":new" />\n</app'))
        if quiet(check, t) != 1:
            sys.exit("selftest: avf 매니페스트의, 표에 없는 새 프로세스가 통과함")
        open(avf, "w").write(empty.replace("\n</app", '\n<!-- <service android:name=".fresh.New" android:process=":new" /> -->\n</app'))
        if quiet(check, t) != 0:
            sys.exit("selftest: 매니페스트의 주석이 걸림")
    print("process-check.py selftest 통과")


if __name__ == "__main__":
    if sys.argv[1:] == ["--selftest"]:
        selftest()
    elif len(sys.argv) > 1:
        sys.exit(check(sys.argv[1]))
    else:
        sys.exit(check(os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "../.."))))
