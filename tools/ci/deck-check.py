#!/usr/bin/python3
"""옛 이름 검사 (#201): 이전 이름 deck 이 저장소에 다시 들어오지 않게 막는다.

이 앱의 이름은 Pocketop 이다. 글과 파일 이름에 deck(대소문자 가리지 않음)이나 한글 '덱' 이 있으면 실패한다.
바이너리 파일도 속의 ASCII deck 을 본다. 새 이름은 pocketop-*, /run/pocketop, POCKETOP_*, 그리고 화면 글의 '폰 화면' 을 쓴다 (GLOSSARY.md).

0.5.4 의 기계 치환이 남긴 흉터도 같이 막는다:
  pocketop#N·Pocketop #N   이전 비공개 저장소의 이슈 번호(deck#N)가 바뀐 것. 열어 볼 수 없어 이 저장소의 이슈처럼 읽힌다.
                           이전 저장소의 번호는 꾸밈 없이 #N 만 쓴다 (AGENTS.md)
  겹친 낱말                "pocketop pocketop", "폰 화면 화면", "pocketop 대신 pocketop" 처럼 두 낱말이 한 이름으로 바뀐 것
  이름 길이                pthread_setname_np·PR_SET_NAME 의 글자 상수가 15바이트를 넘음 (리눅스는 그 이름을 붙이지 않는다)

앱 이름 뒤에 붙인 AVF("Pocketop AVF")도 막는다: 사람이 보는 이름은 Pocketop 하나다. 앱 ID 와 파일 이름의 pocketop-avf 는 지나간다.

어디서나 지나가는 것 (남의 이름):
  droiddeck·Droid-Deck  상류 DroidDeck 의 이름 (com.droiddeck, libdroiddeckwayland, 그 저장소)
  Steam Deck·steamdeck  Valve 의 제품·패키지 이름
  Stream Deck·스트림덱   Elgato 의 제품 이름 (ADR-0002 의 비유)
  코덱·인덱스            '덱' 이 든 다른 낱말
그 밖에 남겨야 하는 것은 허용 목록 tools/ci/deck-allow.txt 에 '경로 glob<탭>정규식<탭>까닭' 한 줄씩.
정규식이 맞는 범위 안의 걸린 것(deck·덱·흉터·긴 이름)만 지나간다. 까닭이 빈 줄은 받지 않는다. 쓰이지 않는 줄이 남아도 실패한다 (목록은 줄기만 한다).

보지 않는 것: personal/ (이 저장소가 아니다), 이 검사기와 허용 목록.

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
    ("스트림덱·스팀덱", re.compile(r"(스트림|스팀) ?덱")),
    ("코덱·인덱스", re.compile(r"코덱|인덱")),
]
WORD = re.compile(r"deck", re.I)
KOREAN = re.compile(r"덱")
# 기계 치환의 흉터
OLD_ISSUE = re.compile(r"pocketop ?#\d+", re.I)
DOUBLED = re.compile(r"(?<![\w/.$-])(?P<a>pocketop|화면)\s+(?P=a)(?![\w/.-])|(?<![\w/.-])(?P<b>pocketop[\w-]*) 대신 (?P=b)(?![\w/.-])", re.I)
# 리눅스 스레드 이름: NUL 을 빼고 15바이트까지 (넘으면 pthread_setname_np 가 ERANGE 로 이름을 붙이지 않는다)
LONG_NAME = re.compile(r"(?:pthread_setname_np\s*\([^,;]*,|prctl\s*\(\s*PR_SET_NAME\s*,)\s*\"([^\"]{16,})\"")
AVF_NAME = re.compile(r"pocketop[ _]avf\b", re.I)
BINARY_WORD = re.compile(rb"deck", re.I)
FINDS = (WORD, KOREAN, OLD_ISSUE, DOUBLED, AVF_NAME, LONG_NAME)


def long_name(m):
    return len(m.group(1).encode("utf-8")) > 15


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
            if any(rx.search(m.group(0)) for rx in FINDS):
                r["used"] = True
            return "_" * len(m.group(0))
        hidden = r["rx"].sub(hide, hidden)
    return sum(sum(1 for _ in rx.finditer(hidden)) for rx in (WORD, KOREAN, OLD_ISSUE, DOUBLED, AVF_NAME)) + sum(1 for m in LONG_NAME.finditer(hidden) if long_name(m))


def check(root, paths, rules):
    found = []
    for p in paths:
        if p.startswith("personal/") or p in (ALLOW_FILE, SELF):
            continue
        if bad(p, p, rules):
            found.append(f"{p}: 파일 이름")
        try:
            with open(os.path.join(root, p), "rb") as f:
                raw = f.read()
        except (FileNotFoundError, IsADirectoryError):
            continue
        try:
            text = raw.decode("utf-8")
        except UnicodeDecodeError:
            # 바이너리: 속의 ASCII deck 만 본다 (빌드한 라이브러리에 박힌 판 글자 같은 것)
            if not BINARY_WORD.search(raw):
                continue
            n = bad(p, raw.decode("latin-1"), [r for r in rules if r["glob"] != "*"])
            if n:
                found.append(f"{p}: 바이너리 속에 {n}곳")
            continue
        if not any(rx.search(text) for rx in FINDS):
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
        ("x.md", "덱의 화면", True), ("x.md", "스트림덱 타일", False), ("x.md", "스팀 덱", False), ("x.md", "코덱을 만든다", False),
        ("tools/hook-build/patches/deck-59-pidfd.patch", "", True), ("x/덱.txt", "", True),
        ("m.xml", "android:label=\"Pocketop AVF\"", True), ("x.sh", "pocketop-avf-1.apk", False), ("x.md", "Pocketop 은 AVF 로 돈다", False),
        ("x.c", "// 고침 (pocketop#150)", True), ("x.java", "(Pocketop #99, F-80)", True), ("x.java", "(pocketop #162)", True),
        ("x.md", "옛 저장소의 #150, F-155", False), ("x.md", "pocketop/#150", False),
        ("x.md", "the control pocketop pocketop", True), ("x.java", "폰 화면 화면(#88)", True), ("x.sh", "pocketop 대신 pocketop 을 쓴다", True),
        ("x.sh", "/run/pocketop/pocketop-session-env", False), ("x.java", "this.pocketop = pocketop;", False), ("x.md", "pocketop-ime 대신 pocketop-ime2", False),
        ("x.c", "pthread_setname_np(pthread_self(), \"pocketop-pace-raw\");", True), ("x.c", "pthread_setname_np(pthread_self(), \"pocketop-pace\");", False),
        ("x.c", "prctl(PR_SET_NAME, \"pocketop-camera-feed\");", True), ("x.c", "prctl(PR_SET_NAME, \"renderer\");", False),
    ]
    wrong = []
    for p, t, want in cases:
        if (bad(p, t, rules) > 0 or bad(p, p, rules) > 0) != want:
            wrong.append((p, t))
    if not rules[0]["used"]:
        wrong.append("허용 줄이 쓰였다고 적히지 않음")
    import tempfile
    with tempfile.TemporaryDirectory() as d:
        with open(os.path.join(d, "lib.a"), "wb") as f:
            f.write(b"\x7fELF\xff\x001.0.2+deck.1\x00")
        with open(os.path.join(d, "clean.bin"), "wb") as f:
            f.write(b"\xff\xfe\x00codec\x00")
        got = check(d, ["lib.a", "clean.bin"], [])
        if got != ["lib.a: 바이너리 속에 1곳"]:
            wrong.append(("바이너리", got))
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
        print(f"\n옛 이름·치환 흉터 {len(found)}곳. 새 이름(pocketop, 폰 화면)을 쓰고, pocketop#N 은 번호를 지우고(이전 저장소의 것이면 #N),"
              f" 겹친 낱말은 문장을 고치고, 앱은 Pocketop 이라고만 부르고, 스레드 이름은 15바이트 안으로. 남겨야 하면 {ALLOW_FILE} 에 까닭과 함께 적는다.")
    if found or unused:
        sys.exit(1)
    print("deck-check: 옛 이름 없음")


if __name__ == "__main__":
    main()
