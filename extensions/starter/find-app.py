#!/usr/bin/python3
"""사람이 적은 앱 이름에 맞는 실행 항목을 찾는다. usage: find-app.py <이름>
첫 줄에 실행 항목의 경로, 다음 줄부터 그 앱의 창이 쓸 수 있는 이름(소문자)을 찍는다. 없으면 1.
항목의 id(org.kde.kate), 이름(Kate, 케이트), 명령(code) 차례로 꼭 같은 것을, 없으면 이름에 그 글이 든 것을 고른다. 대소문자는 보지 않는다."""
import os
import sys

DIRS = [os.path.expanduser("~/.local/share")] + os.environ.get("XDG_DATA_DIRS", "/usr/local/share:/usr/share").split(":")


def read(path):
    """[Desktop Entry] 의 값. 메뉴에 나오지 않는 것은 빈 것으로"""
    got, inside = {}, False
    try:
        with open(path, encoding="utf-8", errors="replace") as f:
            for line in f:
                line = line.strip()
                if line.startswith("["):
                    inside = line == "[Desktop Entry]"
                elif inside and "=" in line:
                    k, v = line.split("=", 1)
                    got.setdefault(k.strip(), v.strip())
    except OSError:
        return {}
    return got if got.get("Type") == "Application" and got.get("Hidden") != "true" else {}


def entries():
    seen = set()
    for d in DIRS:
        top = os.path.join(d, "applications")
        for root, _, names in os.walk(top):
            for n in sorted(names):
                key = os.path.relpath(os.path.join(root, n), top).replace("/", "-")
                if n.endswith(".desktop") and key not in seen:
                    seen.add(key)   # 앞 폴더의 것이 이긴다
                    e = read(os.path.join(root, n))
                    if e:
                        yield key[:-len(".desktop")], os.path.join(root, n), e


def program(e):
    return os.path.basename((e.get("Exec", "").split() or [""])[0].strip('"')).lower()


def rank(want, key, e):
    names = [v.lower() for k, v in e.items() if k == "Name" or k.startswith("Name[")]
    command = program(e)
    if key.lower() == want:
        return 0
    if e.get("NoDisplay") == "true":
        return None
    if want in names:
        return 1
    if want in (command, key.lower().rsplit(".", 1)[-1]):
        return 2
    return 3 if any(want in n for n in names) else None


want = sys.argv[1].strip().lower()
every = list(entries())
found = [(r, len(key), key, path, e) for key, path, e in every for r in [rank(want, key, e)] if r is not None] if want else []
if not found:
    sys.exit(1)
_, _, key, path, e = min(found, key=lambda x: x[:3])
print(path)
# 시스템 설정은 systemsettings.desktop 으로 띄워도 창은 kdesystemsettings 라고 한다: 같은 프로그램을 띄우는 항목의 id 가운데 그 id 를 품은 것도 센다
same = [k for k, _, x in every if program(x) == program(e) and key.lower() in k.lower()]
for n in sorted({n.lower() for n in [key, e.get("StartupWMClass") or key, *same]}):
    if '"' not in n and "\\" not in n:   # KWin 스크립트의 글로 들어간다
        print(n)
