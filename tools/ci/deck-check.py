#!/usr/bin/python3
"""옛 이름 검사 (#201): 이전 이름 deck 이 저장소에 다시 들어오지 않게 막는다.

이 앱의 이름은 Pocketop 이다. 글과 파일 이름에 deck(대소문자 가리지 않음)이나 '폰 덱' 이 있으면 실패한다.
새 이름은 pocketop-*, /run/pocketop, POCKETOP_*, 그리고 화면 글의 '폰 화면' 을 쓴다 (GLOSSARY.md).

어디서나 지나가는 것 (남의 이름):
  droiddeck·Droid-Deck  상류 DroidDeck 의 이름 (com.droiddeck, libdroiddeckwayland, 그 저장소)
  Steam Deck·steamdeck  Valve 의 제품·패키지 이름
  Stream Deck           Elgato 의 제품 이름 (ADR-0002 의 비유)
그 밖에 남겨야 하는 것은 허용 목록 tools/ci/deck-allow.txt 에 '경로 glob<탭>정규식<탭>까닭' 한 줄씩.
정규식이 맞는 범위 안의 deck 만 지나간다. 까닭이 빈 줄은 받지 않는다. 쓰이지 않는 줄이 남아도 실패한다 (목록은 줄기만 한다).

보지 않는 것: personal/ (이 저장소가 아니다), 이 검사기와 허용 목록, 읽을 수 없는(UTF-8 이 아닌) 파일의 속.

usage: tools/ci/deck-check.py [저장소 폴더]   걸리면 1
       tools/ci/deck-check.py --selftest     예시 글에서 걸리고 지나가는지
"""
import fnmatch
import os
import re
import subprocess
import sys

ALLOW_FILE = "tools/ci/deck-allow.txt"
SELF = "tools/ci/deck-check.py"
OTHERS = [
    ("droiddeck", re.compile(r"droid[ -]?deck", re.I)),
    ("steam deck", re.compile(r"steam ?deck", re.I)),
    ("stream deck", re.compile(r"stream[ -]?deck", re.I)),
]
WORD = re.compile(r"deck", re.I)
KOREAN = re.compile(r"폰 ?덱")


def load_allow(root):
    rules = []
    path = os.path.join(root, ALLOW_FILE)
    if not os.path.exists(path):
        return rules
    with open(path, encoding="utf-8") as f:
        for n, raw in enumerate(f, 1):
            line = raw.rstrip("\n")
            if not line.strip() or line.startswith("#"):
                continue
            parts = line.split("\t")
            if len(parts) != 3 or not parts[2].strip():
                sys.exit(f"{ALLOW_FILE}:{n}: '경로 glob<탭>정규식<탭>까닭' 세 칸이 필요하다")
            rules.append({"line": n, "glob": parts[0], "rx": re.compile(parts[1], re.I), "used": False})
    return rules


def bad(path, text, rules):
    """text 에서 지나가지 못하는 자리의 수"""
    hidden = text
    for _, rx in OTHERS:
        hidden = rx.sub(lambda m: "_" * len(m.group(0)), hidden)
    for r in rules:
        if r["glob"] != "*" and not fnmatch.fnmatch(path, r["glob"]):
            continue
        def hide(m, r=r):
            if WORD.search(m.group(0)) or KOREAN.search(m.group(0)):
                r["used"] = True
            return "_" * len(m.group(0))
        hidden = r["rx"].sub(hide, hidden)
    return len(WORD.findall(hidden)) + len(KOREAN.findall(hidden))


def check(root, paths, rules):
    found = []
    for p in paths:
        if p.startswith("personal/") or p in (ALLOW_FILE, SELF):
            continue
        if bad(p, p, rules):
            found.append(f"{p}: 파일 이름")
        try:
            with open(os.path.join(root, p), encoding="utf-8") as f:
                text = f.read()
        except (UnicodeDecodeError, FileNotFoundError, IsADirectoryError):
            continue
        if not WORD.search(text) and not KOREAN.search(text):
            continue
        for n, line in enumerate(text.split("\n"), 1):
            if bad(p, line, rules):
                found.append(f"{p}:{n}: {line.strip()[:140]}")
    return found


def selftest():
    rules = [{"line": 1, "glob": "a/Backup.java", "rx": re.compile(r"DECKBK01", re.I), "used": False}]
    cases = [
        ("a.java", "class DeckActivity", True), ("a.c", "libdroiddeckwayland", False), ("x.sh", "/run/deck/ext.sock", True),
        ("x.md", "Steam Deck 아이콘", False), ("x.md", "Droid-Deck/Drivers", False), ("x.md", "phone as stream-deck", False),
        ("s.xml", "폰 덱 상태", True), ("s.xml", "코덱 설정", False), ("s.xml", "인덱스", False), ("x.sh", "pocketop-open", False),
        ("a/Backup.java", "\"DECKBK01\"", False), ("b/Other.java", "\"DECKBK01\"", True), ("x/deck-open", "", True),
    ]
    wrong = []
    for p, t, want in cases:
        if (bad(p, t, rules) > 0 or bad(p, p, rules) > 0) != want:
            wrong.append((p, t))
    if not rules[0]["used"]:
        wrong.append("허용 줄이 쓰였다고 적히지 않음")
    print("deck-check 자체 시험:", "통과" if not wrong else f"틀림 {wrong}")
    return 1 if wrong else 0


def main():
    if "--selftest" in sys.argv:
        sys.exit(selftest())
    root = sys.argv[1] if len(sys.argv) > 1 else os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    paths = subprocess.run(["git", "-C", root, "ls-files"], capture_output=True, text=True, check=True).stdout.split("\n")
    rules = load_allow(root)
    found = check(root, [p for p in paths if p], rules)
    unused = [r["line"] for r in rules if not r["used"]]
    for f in found[:300]:
        print(f)
    if len(found) > 300:
        print(f"… 그리고 {len(found) - 300}곳 더")
    if unused:
        print(f"{ALLOW_FILE}: 쓰이지 않는 줄 {unused}. 지운다")
    if found:
        print(f"\n옛 이름 deck {len(found)}곳. 새 이름(pocketop, 폰 화면)을 쓰거나, 남겨야 하면 {ALLOW_FILE} 에 까닭과 함께 적는다.")
    if found or unused:
        sys.exit(1)
    print("deck-check: 옛 이름 없음")


if __name__ == "__main__":
    main()
