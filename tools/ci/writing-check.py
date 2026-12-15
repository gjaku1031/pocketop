#!/usr/bin/python3
"""화면 글 검사 (docs/WRITING.md): 해요체, 영문 뒤 띄운 조사, 금지 표현, 라벨의 문장, 영어의 Title Case·수다를 막는다.

보는 글:
  android/app/src/main/res/values*/strings.xml   (translatable="false" 는 빼고)
  extensions/*/extension.json                    ({ko, en} 쌍 전부. examples·schema 는 개발 예시라 뺀다)
  guest/·extensions/ 의 스크립트                 (t "한국어" "English" 의 두 글, pocketop-ext notify 의 글)
에이전트(Claude)가 읽는 MCP 도구 설명은 해라체로 둔다: 해라체 글은 해요체 검사에 걸리지 않는다.

오류(실패): 해요체, 조사 띄어쓰기, 금지 표현(tools/ci/writing-banned.txt), 라벨에 문장, Title Case, 영어 수다, 두 언어의 키·자리표시자가 다름.
경고(알리기만): 길이, 빈 상태, 마켓 설명의 꼴.
예외: strings.xml 은 글 바로 앞 줄의 <!-- writing: allow 규칙[, 규칙] (까닭) -->, extension.json 은 "writingAllow": ["규칙"].

usage: tools/ci/writing-check.py [--warn] [저장소 폴더]   오류가 있으면 1 (--warn: 경고도 찍는다)
       tools/ci/writing-check.py --selftest
"""
import glob
import json
import os
import re
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
BANNED = "tools/ci/writing-banned.txt"

# ---------- 규칙 ----------
YO_OK = ("필요", "중요", "주요", "수요", "개요", "강요", "소요", "동요", "요요", "월요", "화요", "금요", "토요", "일요", "목요")
YO = re.compile(r"([가-힣]+요)(?=[.!?…)\]\"'」』]*(?:\s|$|[—–·,:;/]))")
PARTS = ["이라는", "라는", "이라도", "라도", "이라", "이란", "에서", "에게", "한테", "까지", "부터", "처럼", "보다", "으로", "로",
         "이나", "와", "과", "은", "는", "이", "가", "을", "를", "의", "에", "도", "만", "랑", "이랑"]
SUF = ["", "는", "도", "만", "의", "서", "서는", "서도", "나", "라도"]
ALL_PARTS = sorted({p + s for p in PARTS for s in SUF}, key=len, reverse=True)
# 영문·숫자·자리표시자·닫는 따옴표/괄호 + 빈칸 + 조사 (+ 조사 뒤가 한글이 아님). "%1$s 을(를)" 의 괄호 꼴도
PARTICLE = re.compile(r"(?:[A-Za-z0-9][A-Za-z0-9.+_\-]*|%\d\$[sd]|%[sd]|\$\{?\w+\}?|[’”」』\]'\"]|(?<![가를는와과로])\)) (?:" + "|".join(ALL_PARTS)
                      + r"|이\(가\)|을\(를\)|은\(는\)|와\(과\)|과\(와\)|\(으\)로)(?![가-힣])")
HAP = re.compile(r"[가-힣](니다|니까)[.!]?$")   # 확인창 제목의 '~하시겠습니까?' 는 된다
LABEL_KEY = re.compile(r"(_title|_label|_button|_tab|_chip|_name)$|^home_")
SENTENCE_OK_KEY = re.compile(r"(error|fail|confirm|ask|warn|wrong|denied|_q$|_question)", re.I)
PROPER = {"Pocketop", "Ubuntu", "Claude", "Code", "Moonlight", "Apollo", "Wi-Fi", "VPN", "PC", "Chrome", "Ghostty", "KWin", "Android",
          "Google", "Samsung", "DeX", "Mac", "Linux", "GPU", "USB", "SSH", "MCP", "KakaoTalk", "LibreOffice", "Wine", "Termux", "Hz",
          "CPU", "HDMI", "ADB", "OK", "ID", "URL", "API", "KDE", "Plasma", "GitHub", "Windows", "Bluetooth", "Kakao", "Steam",
          "Sunshine", "Firefox", "Play", "Store", "One", "UI", "Codex", "Tailscale", "Hangover", "Breeze", "Office", "Herdr",
          "Pretendard", "D2Coding", "Nerd", "Font", "OpenMono", "Noto", "Sans", "Mono", "Galaxy", "Note", "Ultra", "Apple", "I",
          "Wayland", "Xwayland", "Konsole", "Dolphin", "Discord", "Slack", "Zoom", "Telegram", "Spotify", "Mesa", "Turnip", "DD-Turnip"}
CHATTY = re.compile(r"\b(please|just(?! now)|simply|easily|feel free|don[’']t worry|go ahead|let[’']s|awesome)\b|!(?!=)", re.I)
PLACEHOLDER = re.compile(r"%(?:\d+\$)?[sd]")
HANGUL = re.compile(r"[가-힣]")

LIMITS = {"label": (20, 30), "summary": (30, 50), "notice": (40, 60), "text": (80, 120), "description": (300, 500)}


def load_banned(root):
    out = []
    p = os.path.join(root, BANNED)
    if os.path.exists(p):
        for raw in open(p, encoding="utf-8"):
            line = raw.rstrip("\n")
            if line.strip() and not line.startswith("#"):
                word, _, why = line.partition("\t")
                out.append((word, why))
    return out


def ko_errors(text, kind, key, banned):
    out = []
    for m in YO.finditer(text):
        if not m.group(1).endswith(YO_OK):
            out.append("해요체: " + m.group(1))
            break
    m = PARTICLE.search(text)
    if m:
        out.append("조사 띄어쓰기: '" + m.group(0) + "'")
    for word, why in banned:
        if word in text:
            out.append("금지 표현: '" + word + "'" + (" (" + why + ")" if why else ""))
    if kind == "label" and HAP.search(text) and not SENTENCE_OK_KEY.search(key):
        out.append("라벨에 문장")
    return out


def en_errors(text, kind, key):
    out = []
    words = re.findall(r"[A-Za-z][A-Za-z’'\-]*", text)
    if kind == "label" and 2 <= len(words) <= 6 and not re.search(r"[.!?]\s", text):
        caps = [w for w in words[1:] if w[0].isupper() and w not in PROPER and not w.isupper() and not w.rstrip("’'s") in PROPER]
        if caps:
            out.append("Title Case: " + ", ".join(caps))
    m = CHATTY.search(text)
    if m:
        out.append("수다: '" + m.group(0) + "'")
    return out


def warnings(text, kind, lang):
    out = []
    lim = LIMITS.get(kind, LIMITS["text"])[0 if lang == "ko" else 1]
    first = text.split("\n")[0] if kind == "description" else text
    if len(first if kind != "description" else text) > lim:
        out.append(f"길이 {len(text)} > {lim}")
    if lang == "ko" and kind == "empty" and re.search(r"(비어 있|없어요|없습니다)", text):
        out.append("빈 상태: 무엇이 없는지만 (`~ 없음`)")
    if kind == "description":
        lines = [l for l in text.split("\n") if l.strip()]
        bullets = [l for l in lines[1:] if l.lstrip().startswith("•")]
        if len(lines) > 1 and not 3 <= len(bullets) <= 5:
            out.append("마켓 설명: 첫 줄 한 문장 + • 목록 3~5줄")
    return out


def kind_of_key(key):
    if re.search(r"(_empty|_none)$", key):
        return "empty"
    if LABEL_KEY.search(key):
        return "label"
    if re.search(r"(_sub|_summary)$", key):
        return "summary"
    return "text"


# ---------- 글 모으기 ----------
def xml_text(el):
    t = "".join(el.itertext())
    return t.replace("\\'", "'").replace('\\"', '"').replace("\\n", "\n").replace("\\@", "@").replace("\\?", "?")


def from_strings(root):
    """(파일, 줄, 키, 언어, 종류, 글, 허용)"""
    out = []
    for lang, d in (("en", "values"), ("ko", "values-ko")):
        rel = f"android/app/src/main/res/{d}/strings.xml"
        path = os.path.join(root, rel)
        if not os.path.exists(path):
            continue
        lines = open(path, encoding="utf-8").read().split("\n")
        allow_at = {}
        for i, line in enumerate(lines):
            m = re.search(r"<!--\s*writing: allow ([^(>]*?)\s*(\(|-->)", line)
            if m:
                allow_at[i + 2] = {a.strip() for a in m.group(1).split(",")}
        where = {}
        for i, line in enumerate(lines, 1):
            m = re.search(r'<(?:string|string-array|plurals) name="([^"]+)"', line)
            if m:
                where[m.group(1)] = i
        for el in ET.parse(path).getroot():
            name = el.get("name")
            if el.get("translatable") == "false" or name == "language_tag":
                continue
            ln = where.get(name, 0)
            allow = allow_at.get(ln, set())
            items = [(name, el)] if el.tag == "string" else [(f"{name}[{it.get('quantity', i)}]", it) for i, it in enumerate(el)]
            for k, it in items:
                out.append((rel, ln, k, lang, kind_of_key(name), xml_text(it), allow))
    return out


def from_extensions(root):
    out = []
    for f in sorted(glob.glob(os.path.join(root, "extensions/*/extension.json"))):
        rel = os.path.relpath(f, root)
        data = json.load(open(f, encoding="utf-8"))
        allow = set(data.get("writingAllow", []))

        def walk(o, path):
            if isinstance(o, dict):
                if o and set(o) <= {"ko", "en"} and all(isinstance(v, str) for v in o.values()):
                    last = re.sub(r"\[.*", "", path.split(".")[-1])
                    kind = {"description": "description", "summary": "summary", "sub": "summary"}.get(last, "label" if last in ("name", "label", "title") else "text")
                    for lg in ("ko", "en"):
                        if lg in o:
                            out.append((rel, 0, path, lg, kind, o[lg], allow))
                    return
                for k, v in o.items():
                    walk(v, f"{path}.{k}" if path else k)
            elif isinstance(o, list):
                for i, v in enumerate(o):
                    walk(v, f"{path}[{v.get('id', i) if isinstance(v, dict) else i}]")
        walk(data, "")
    return out


T_PAIR = re.compile(r'''\bt\s+"((?:[^"\\]|\\.)*)"\s+"((?:[^"\\]|\\.)*)"''')
NOTIFY = re.compile(r'''pocketop-ext notify\b[^\n]*?"((?:[^"\\]|\\.)*[가-힣](?:[^"\\]|\\.)*)"''')


def from_scripts(root):
    out = []
    for d in ("guest", "extensions"):
        for f in glob.glob(os.path.join(root, d, "**", "*"), recursive=True):
            if not os.path.isfile(f) or "/examples/" in f or "/schema/" in f or f.endswith((".json", ".md", ".png", ".svg", ".jpg", ".otf", ".ttf")):
                continue
            try:
                text = open(f, encoding="utf-8").read()
            except (UnicodeDecodeError, OSError):
                continue
            rel = os.path.relpath(f, root)
            for n, line in enumerate(text.split("\n"), 1):
                if line.lstrip().startswith("#"):
                    continue
                for m in T_PAIR.finditer(line):
                    if HANGUL.search(m.group(1)):
                        out.append((rel, n, "t", "ko", "notice", m.group(1), set()))
                        out.append((rel, n, "t", "en", "notice", m.group(2), set()))
                for m in NOTIFY.finditer(line):
                    out.append((rel, n, "notify", "ko", "notice", m.group(1), set()))
    return out


def pairs(root):
    """두 언어의 키와 자리표시자가 같은지 (strings.xml)"""
    out = []
    by = {"en": {}, "ko": {}}
    for rel, ln, key, lang, kind, text, allow in from_strings(root):
        by[lang][key] = (rel, ln, text)
    for key in sorted(set(by["en"]) | set(by["ko"])):
        if key not in by["en"] or key not in by["ko"]:
            r = by["en"].get(key) or by["ko"].get(key)
            out.append(f"{r[0]}:{r[1]}: {key}: 한쪽 언어에만 있다")
            continue
        a, b = sorted(PLACEHOLDER.findall(by["en"][key][2])), sorted(PLACEHOLDER.findall(by["ko"][key][2]))
        if a != b:
            out.append(f"{by['ko'][key][0]}:{by['ko'][key][1]}: {key}: 자리표시자가 다르다 en {a} ko {b}")
    return out


def check(root, warn=False):
    banned = load_banned(root)
    errors, warns = [], []
    for rel, ln, key, lang, kind, text, allow in from_strings(root) + from_extensions(root) + from_scripts(root):
        if lang == "ko" and not HANGUL.search(text):
            continue
        found = ko_errors(text, kind, key, banned) if lang == "ko" else en_errors(text, kind, key)
        found = [e for e in found if e.split(":")[0] not in allow]
        short = text.replace("\n", "⏎")[:100]
        errors += [f"{rel}:{ln}: {key} [{lang}] {e} — {short}" for e in found]
        if warn:
            warns += [f"{rel}:{ln}: {key} [{lang}] {w} — {short}" for w in warnings(text, kind, lang) if w.split(" ")[0] not in allow]
    errors += pairs(root)
    return errors, warns


def selftest():
    banned = [("골라 주세요", "화면을 보면 앎")]
    cases = [
        ("우분투가 필요해요", "text", "ko", True), ("우분투 필요", "text", "ko", False), ("중요", "label", "ko", False),
        ("Pocketop 에 포함", "text", "ko", True), ("Pocketop에 포함", "text", "ko", False), ("%1$s 을(를) 지웠다", "text", "ko", True),
        ("%1$s을(를) 지웠다", "text", "ko", False), ("'서버' 를 고른다", "text", "ko", True), ("목록에서 골라 주세요", "text", "ko", True),
        ("설치합니다", "label", "ko", True), ("확장을 설치할 수 없습니다.", "text", "ko", False), ("Wi-Fi 연결 끊김", "text", "ko", False),
        ("Ghostty Terminal", "label", "en", True), ("Ghostty terminal", "label", "en", False), ("Please wait!", "text", "en", True),
        ("Connected to Apollo", "label", "en", False), ("Couldn’t install the extension.", "text", "en", False),
        ("1 GB 를 받는다", "text", "ko", True), ("10초 뒤", "text", "ko", False), ("USB 연결", "label", "ko", False),
    ]
    wrong = []
    for text, kind, lang, want in cases:
        got = ko_errors(text, kind, "x", banned) if lang == "ko" else en_errors(text, kind, "x")
        if bool(got) != want:
            wrong.append((text, got))
    print("writing-check 자체 시험:", "통과" if not wrong else f"틀림 {wrong}")
    return 1 if wrong else 0


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    if "--selftest" in sys.argv:
        sys.exit(selftest())
    root = args[0] if args else ROOT
    errors, warns = check(root, "--warn" in sys.argv)
    for w in warns:
        print("경고:", w)
    for e in errors:
        print(e)
    if errors:
        print(f"\n화면 글 오류 {len(errors)}개. 기준은 docs/WRITING.md. 꼭 남겨야 하면 <!-- writing: allow 규칙 (까닭) --> 를 글 바로 앞 줄에.")
        sys.exit(1)
    print(f"writing-check: 오류 없음 (경고 {len(warns)})" if "--warn" in sys.argv else "writing-check: 오류 없음")


if __name__ == "__main__":
    main()
