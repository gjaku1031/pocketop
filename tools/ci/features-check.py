#!/usr/bin/python3
"""기능 목록과 명령 목록 견주기 (ADR-0070 결정 2, 기획서 결정 110): "모든 기능은 명령으로".

docs/FEATURES.md 는 사람이 쓰는 기능 목록, docs/COMMANDS.md 는 명령의 선언에서 만드는 명령 목록(tools/dev/commands-doc.sh)이다.
이 검사는 둘이 어긋나지 않게 한다.

FEATURES.md 의 표 줄(첫 칸이 '기능' 인 머리줄을 가진 표) 하나가 기능 하나다. 칸은 차례대로
  | 기능 | 하는 일 | 화면의 자리 | 명령 | 등급 |
- 명령 칸: 명령줄 이름을 `…` 로 하나 이상 (인자 없이, 예: `settings set`), 또는 '없음: <이유>'.
  이유는 아래 REASONS 중 하나로 시작해야 한다 (명령 없음 넷과 '화면에서만 뜻이 있음'). 그 뒤에 '—' 로 말을 덧붙여도 된다.
- 등급 칸: 명령이 있으면 그 명령들의 등급(COMMANDS.md 의 이름: 늘 / 개발자 옵션 / 개발자 옵션 + 폰에서 허용)을 ' · ' 로 모두.
  없음이면 '명령 없음'.

보는 것
1. FEATURES 의 명령 이름이 모두 COMMANDS.md 에 있다.
2. COMMANDS.md 의 명령이 모두 FEATURES 의 어느 기능에 달려 있다 (help 도).
3. '없음' 에는 정해진 이유가 있다.
4. 등급 칸이 그 줄 명령들의 등급과 같다 (빠진 것도 남는 것도 없이).
5. 같은 기능 이름이 두 번 나오지 않는다.
한계: 문서끼리만 견준다. 화면에 있는데 FEATURES.md 에 없는 기능은 잡지 못한다 (기능을 더할 때 사람이 줄을 더한다).

6. '서버에서 되는 명령:' 줄의 명령들이 COMMANDS.md 의 '서버' 칸이 '됨' 인 명령과 같다 (원격 통로의 허용 목록, docs/REMOTE.md).
7. 번호와 링크가 닿는다 (refs): `ADR-NNNN` 은 docs/adr/README.md 의 표에, `F-N` 은 docs/FINDINGS.md 의 자리(또는 '빠진 번호')에,
   "PRD 결정 N"·"기획서 결정 N" 은 docs/PRD.md 의 목록이나 docs/history/README.md 의 표에 있고, .md 의 상대 링크는 있는 파일과 제목을 가리킨다.
   번호 목록이 번호를 건너뛰면 GitHub 는 이어지는 번호로 바꿔 보인다. 물러난 결정의 자리에는 `<!-- 번호 유지 -->` 줄을 두어 목록을 끊는다.

usage: tools/ci/features-check.py [저장소 폴더 (기본 이 저장소)]   어긋나면 1
       tools/ci/features-check.py --selftest                      어긋난 예시에서 실패하는지 (임시 폴더)
"""
import os
import re
import subprocess
import sys
import tempfile
import unicodedata

REASONS = ("화면에서만 뜻이 있음", "개발자 옵션 켜기", "무선 디버깅 켜기", "비밀값", "마이크 소리 꺼내기")
NONE_GRADE = "명령 없음"
CMD_ROW = re.compile(r"^\|\s*`([^`]+)`\s*\|\s*([^|]+?)\s*\|")
FROM_SERVER = "서버에서 되는 명령:"
NAME = re.compile(r"`([^`]+)`")


def cells(line):
    """표 줄의 칸들. 줄이 표가 아니면 None"""
    s = line.strip()
    if not s.startswith("|") or not s.endswith("|"):
        return None
    return [c.strip() for c in s[1:-1].split("|")]


def commands(text):
    """COMMANDS.md 의 '## 명령' 표: {명령줄 이름: 등급}. 이름은 인자(<…>·[…])를 뗀 앞 낱말들"""
    return {name: grade for name, grade, _ in command_rows(text)}


def server_allowed(text):
    """COMMANDS.md 에서 '서버' 칸이 '됨' 인 명령 이름들 (원격 통로의 허용 목록). 그 칸이 없으면 None"""
    rows = list(command_rows(text))
    if not rows or rows[0][2] is None:
        return None
    return {name for name, _, server in rows if server == "됨"}


def command_rows(text):
    """COMMANDS.md 의 '## 명령' 표의 (이름, 등급, 서버 칸 또는 None)"""
    inside, server_col = False, None
    for line in text.splitlines():
        if line.startswith("## "):
            inside = line.strip() == "## 명령"
            continue
        c = cells(line) if inside else None
        if c and c[0] == "명령":
            server_col = c.index("서버") if "서버" in c else None
            continue
        m = CMD_ROW.match(line) if inside else None
        if not m:
            continue
        words = []
        for w in m.group(1).split():
            if w.startswith(("<", "[")):
                break
            words.append(w)
        yield " ".join(words), m.group(2).strip(), (c[server_col] if server_col is not None and server_col < len(c) else None)


def features(text):
    """FEATURES.md 의 기능 줄: (줄 번호, 기능, 명령 칸, 등급 칸)"""
    out, header = [], False
    for n, line in enumerate(text.splitlines(), 1):
        c = cells(line)
        if c is None:
            header = False
            continue
        if c and c[0] == "기능":
            header = len(c) == 5
            if not header:
                out.append((n, None, f"칸이 다섯이 아님: {line.strip()}", None))
            continue
        if not header or set("".join(c)) <= set("-: "):
            continue
        if len(c) != 5:
            out.append((n, None, f"칸이 다섯이 아님: {line.strip()}", None))
            continue
        out.append((n, c[0], c[3], c[4]))
    return out


def check(root):
    """어긋난 것들의 글 목록 (비면 됨)"""
    errors = []
    try:
        cmd_text = open(os.path.join(root, "docs/COMMANDS.md"), encoding="utf-8").read()
        feat_text = open(os.path.join(root, "docs/FEATURES.md"), encoding="utf-8").read()
    except OSError as e:
        return [f"읽지 못함: {e}"]
    known = commands(cmd_text)
    if not known:
        return ["docs/COMMANDS.md 에서 명령 표를 찾지 못함 (## 명령)"]
    used, names = set(), {}
    rows = features(feat_text)
    if not rows:
        return ["docs/FEATURES.md 에서 기능 표를 찾지 못함 (머리줄 | 기능 | 하는 일 | 화면의 자리 | 명령 | 등급 |)"]
    for n, name, cmd, grade in rows:
        where = f"docs/FEATURES.md:{n}"
        if name is None:
            errors.append(f"{where}: {cmd}")
            continue
        if name in names:
            errors.append(f"{where}: 기능 '{name}' 이 {names[name]}줄에도 있음")
        names.setdefault(name, n)
        if cmd.startswith("없음"):
            reason = cmd[len("없음"):].lstrip(":： ").strip()
            if not reason.startswith(REASONS):
                errors.append(f"{where}: '{name}' 의 명령 없음에 정해진 이유가 없음 ({' / '.join(REASONS)} 중 하나로 시작): {cmd}")
            if NAME.search(cmd):
                errors.append(f"{where}: '{name}' 은 없음인데 명령 이름을 적음: {cmd}")
            if grade != NONE_GRADE:
                errors.append(f"{where}: '{name}' 은 명령이 없으니 등급은 '{NONE_GRADE}': {grade}")
            continue
        listed = NAME.findall(cmd)
        if not listed:
            errors.append(f"{where}: '{name}' 의 명령 칸에 `명령` 도 '없음: 이유' 도 없음: {cmd}")
            continue
        want = []
        for c in listed:
            if c not in known:
                errors.append(f"{where}: '{name}' 의 명령 `{c}` 이 docs/COMMANDS.md 에 없음")
                continue
            used.add(c)
            if known[c] not in want:
                want.append(known[c])
        have = [g.strip() for g in grade.split("·")]
        if sorted(have) != sorted(want) and all(c in known for c in listed):
            errors.append(f"{where}: '{name}' 의 등급 칸은 '{' · '.join(want)}' 이어야 함: {grade}")
    allowed = server_allowed(cmd_text)
    lines = [l for l in feat_text.splitlines() if l.startswith(FROM_SERVER)]
    if allowed is not None:
        if len(lines) != 1:
            errors.append(f"docs/FEATURES.md: '{FROM_SERVER}' 줄이 하나 있어야 함 (지금 {len(lines)}개)")
        else:
            listed = set(NAME.findall(lines[0]))
            for c in sorted(allowed - listed):
                errors.append(f"docs/FEATURES.md: `{c}` 는 서버에서 되는 명령인데 '{FROM_SERVER}' 줄에 없음")
            for c in sorted(listed - allowed):
                errors.append(f"docs/FEATURES.md: `{c}` 는 '{FROM_SERVER}' 줄에 있지만 docs/COMMANDS.md 의 '서버' 칸이 '됨' 이 아님")
    for c in known:
        if c not in used:
            errors.append(f"docs/COMMANDS.md: 명령 `{c}` 이 docs/FEATURES.md 의 어느 기능에도 달려 있지 않음")
    return errors


TEXT = (".md", ".java", ".py", ".sh", ".c", ".h", ".cpp", ".xml", ".yml", ".txt", ".gradle", ".kts", ".list", ".patch", ".qml", ".js")
ADR = re.compile(r"(?:ADR-|docs/adr/)(\d{4}(?:·\d{4})*)(?!\d)")
FINDING = re.compile(r"(?<![\w-])F-(\d{2,3})(?![\w-])")
DECISION = re.compile(r"(?:PRD|기획서)(?:\]\([^)]*\))? 결정 ((?:\d+)(?:[·~]\d+)*)")
LINK = re.compile(r"\]\(([^)\s]+)\)")


def read(root, name):
    try:
        return open(os.path.join(root, name), encoding="utf-8").read()
    except (OSError, UnicodeDecodeError):
        return ""


def tracked(root):
    """git 이 아는 글 파일 (상류에서 그대로 온 third_party 는 뺀다). git 이 없으면 폴더를 훑는다"""
    r = subprocess.run(["git", "-C", root, "ls-files", "-z"], capture_output=True, text=True)
    names = r.stdout.split("\0") if r.returncode == 0 else [os.path.relpath(os.path.join(d, f), root) for d, _, fs in os.walk(root) for f in fs]
    return [n for n in names if n and (n.endswith(TEXT) or "." not in os.path.basename(n)) and "third_party/" not in n and os.path.isfile(os.path.join(root, n))]


def anchors(text):
    """GitHub 이 제목에 다는 자리와 <a id>"""
    out, seen, fence = set(re.findall(r'<a (?:id|name)="([^"]+)"', text)), {}, False
    for line in text.splitlines():
        fence ^= line.lstrip().startswith("```")
        m = None if fence else re.match(r"#{1,6}\s+(.*?)\s*#*$", line)
        if not m:
            continue
        head = re.sub(r"\[([^\]]*)\]\([^)]*\)", r"\1", m.group(1)).lower()
        slug = "".join("-" if c == " " else c for c in head if c in " -_" or unicodedata.category(c)[0] in "LNM")
        n = seen.get(slug, 0)
        seen[slug] = n + 1
        out.add(f"{slug}-{n}" if n else slug)
    return out


def skipped(text):
    """GitHub 에서 다른 번호로 보이는 목록 줄: (줄 번호, 앞 번호, 번호)"""
    out, last, fence, blank = [], None, False, False
    for n, line in enumerate(text.splitlines(), 1):
        fence ^= line.lstrip().startswith("```")
        m = None if fence else re.match(r"(\d+)\. ", line)
        if m:
            if last is not None and int(m.group(1)) != last + 1:
                out.append((n, last, int(m.group(1))))
            last = int(m.group(1))
        elif not fence and line and not line[0].isspace() and (blank or line[0] in "#|<-"):
            last = None
        blank = not line.strip()
    return out


def refs(root):
    """닿지 않는 번호와 링크들의 글 목록 (비면 됨)"""
    adr = set()
    for first in re.findall(r"^\| ([^|]+)\|", read(root, "docs/adr/README.md"), re.M):
        adr |= set(re.findall(r"(?<!\d)(\d{4})(?!\d)", first.split("](")[0]))
    found = read(root, "docs/FINDINGS.md")
    finding = {int(n) for n in re.findall(r'<a id="f-(\d+)"', found)}
    for gone in re.findall(r"빠진 번호\(([\d·]+)\)", found):
        finding |= {int(n) for n in gone.split("·")}
    prd = read(root, "docs/PRD.md").partition("## 16.")[2].partition("\n## 17.")[0]
    decision = {int(n) for n in re.findall(r"^(\d+)\. ", prd, re.M)} | {int(n) for n in re.findall(r"^\| (\d+) \|", read(root, "docs/history/README.md"), re.M)}
    errors, heads = [], {}
    for name in tracked(root):
        if name == "tools/ci/features-check.py":
            continue
        if name.endswith(".md"):
            errors += [f"{name}:{n}: 번호 목록이 {a} 다음에 {b} 라 다르게 보임 (사이에 <!-- 번호 유지 --> 줄)" for n, a, b in skipped(read(root, name))]
        for n, line in enumerate(read(root, name).splitlines(), 1):
            where = f"{name}:{n}"
            errors += [f"{where}: ADR-{a} 가 docs/adr/README.md 의 표에 없음" for run in ADR.findall(line) for a in run.split("·") if a not in adr]
            errors += [f"{where}: F-{f} 가 docs/FINDINGS.md 에 없음" for f in FINDING.findall(line) if int(f) not in finding]
            for run in DECISION.findall(line):
                errors += [f"{where}: 결정 {d} 이 docs/PRD.md 에도 docs/history/README.md 에도 없음" for d in re.findall(r"\d+", run) if int(d) not in decision]
            if not name.endswith(".md"):
                continue
            for link in LINK.findall(re.sub(r"`[^`]*`", "", line)):
                if re.match(r"[a-z]+:", link):
                    continue
                path, _, anchor = link.partition("#")
                target = os.path.normpath(os.path.join(os.path.dirname(name), path)) if path else name
                if not os.path.exists(os.path.join(root, target)):
                    errors.append(f"{where}: 링크가 가리키는 파일이 없음: {link}")
                elif anchor and target.endswith(".md"):
                    if target not in heads:
                        heads[target] = anchors(read(root, target))
                    if anchor not in heads[target]:
                        errors.append(f"{where}: 링크가 가리키는 제목이 없음: {link}")
    return errors


def refs_selftest():
    """닿는 예시는 지나가고 닿지 않는 것은 하나씩 걸리는지"""
    good = {
        "docs/adr/README.md": "| 번호 | 무엇 |\n|---|---|\n| [0001](0001-a.md) | 가 |\n| 0010, 0019 | 나 |\n",
        "docs/adr/0001-a.md": "# 가\n[결정](../PRD.md#16-결정-목록)\n",
        "docs/FINDINGS.md": '빠진 번호(15·18)는 없다\n<a id="f-01"></a>\n## F-01 증상\n',
        "docs/PRD.md": "## 16. 결정 목록\n\n1. 하나\n\n## 17. 끝\n",
        "docs/history/README.md": "| 결정 | 무엇 |\n|---|---|\n| 2 | 둘 |\n",
    }
    fine = "ADR-0001·0010 docs/adr/0019 F-01 F-18 PRD 결정 1·2 [가](docs/FINDINGS.md#f-01) [나](docs/adr/0001-a.md)\n\n1. 가\n<!-- 번호 유지 -->\n3. 나\n"
    bad = ("ADR-0002", "ADR-0001·0003", "F-02", "기획서 결정 3", "PRD 결정 1·4", "[가](docs/none.md)", "[가](docs/PRD.md#없는-제목)", "1. 가\n3. 나\n")
    with tempfile.TemporaryDirectory() as d:
        for name, text in good.items():
            os.makedirs(os.path.dirname(os.path.join(d, name)), exist_ok=True)
            open(os.path.join(d, name), "w", encoding="utf-8").write(text)
        for text in (fine,) + bad:
            open(os.path.join(d, "a.md"), "w", encoding="utf-8").write(text)
            if bool(refs(d)) != (text in bad):
                print(f"selftest 실패: 번호·링크 예시 {text!r}:", *refs(d))
                return 1
    return 0


def selftest():
    good_cmd = "# 명령 목록\n\n## 명령\n\n| 명령 | 등급 | 서버 | 오래·예약 | 하는 일 |\n|---|---|---|---|---|\n" \
               "| `help [topic]` | 늘 | 됨 |  | 명령 목록 |\n| `settings set <key> <value>` | 개발자 옵션 |  |  | 설정 바꾸기 |\n" \
               "| `ubuntu replace <keep_home>` | 개발자 옵션 + 폰에서 허용 |  | 예약 | 다시 설치 |\n\n## 끝 코드\n\n| `x` | 늘 | | |\n"
    good_feat = "# 기능\n\n서버에서 되는 명령: `help`\n\n| 기능 | 하는 일 | 화면의 자리 | 명령 | 등급 |\n|---|---|---|---|---|\n" \
                "| 도움말 | 명령 목록 | (명령줄) | `help` | 늘 |\n" \
                "| 설정 | 바꾼다 | 설정 | `settings set` | 개발자 옵션 |\n" \
                "| 다시 설치 | 지운다 | 설정 › 우분투 | `ubuntu replace` · `settings set` | 개발자 옵션 + 폰에서 허용 · 개발자 옵션 |\n" \
                "| 개발자 옵션 켜기 | 켠다 | 설정 | 없음: 개발자 옵션 켜기 — 관문 | 명령 없음 |\n" \
                "| 라이선스 | 읽는다 | 설정 | 없음: 화면에서만 뜻이 있음 | 명령 없음 |\n"
    bad = {
        "없는 명령": good_feat.replace("`help`", "`help me`"),
        "달리지 않은 명령": good_feat.replace("| 도움말 | 명령 목록 | (명령줄) | `help` | 늘 |\n", ""),
        "이유 없는 없음": good_feat.replace("없음: 화면에서만 뜻이 있음", "없음: 귀찮음"),
        "등급이 다름": good_feat.replace("| `settings set` | 개발자 옵션 |", "| `settings set` | 늘 |"),
        "등급이 빠짐": good_feat.replace("개발자 옵션 + 폰에서 허용 · 개발자 옵션 |", "개발자 옵션 + 폰에서 허용 |"),
        "없음의 등급": good_feat.replace("관문 | 명령 없음", "관문 | 늘"),
        "빈 명령 칸": good_feat.replace("| `help` |", "| 도움말 |"),
        "같은 기능 둘": good_feat + "| 설정 | 또 | 설정 | `settings set` | 개발자 옵션 |\n",
        "칸 수": good_feat + "| 넷 | 칸 | `help` | 늘 |\n",
        "서버 줄 빠짐": good_feat.replace("서버에서 되는 명령: `help`\n", ""),
        "서버 줄에 남는 것": good_feat.replace("서버에서 되는 명령: `help`\n", "서버에서 되는 명령: `help` · `ubuntu replace`\n"),
        "서버 줄에 빠진 것": good_feat.replace("서버에서 되는 명령: `help`", "서버에서 되는 명령: 없음"),
    }
    with tempfile.TemporaryDirectory() as d:
        os.makedirs(os.path.join(d, "docs"))

        def write(cmd, feat):
            open(os.path.join(d, "docs/COMMANDS.md"), "w", encoding="utf-8").write(cmd)
            open(os.path.join(d, "docs/FEATURES.md"), "w", encoding="utf-8").write(feat)

        write(good_cmd, good_feat)
        e = check(d)
        if e:
            print("selftest 실패: 맞는 예시가 걸림:", *e, sep="\n  ")
            return 1
        for what, feat in bad.items():
            write(good_cmd, feat)
            if not check(d):
                print(f"selftest 실패: '{what}' 를 잡지 못함")
                return 1
    if refs_selftest():
        return 1
    print("features-check: selftest ok")
    return 0


def main(argv):
    if argv[1:2] == ["--selftest"]:
        return selftest()
    root = argv[1] if len(argv) > 1 else os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    errors = check(root) + refs(root)
    for e in errors:
        print(e)
    if errors:
        print(f"features-check: 어긋남 {len(errors)}개 (docs/FEATURES.md 와 docs/COMMANDS.md, 번호와 링크)")
        return 1
    print(f"features-check: 기능 {len(features(open(os.path.join(root, 'docs/FEATURES.md'), encoding='utf-8').read()))}개, 명령 {len(commands(open(os.path.join(root, 'docs/COMMANDS.md'), encoding='utf-8').read()))}개 맞음")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
