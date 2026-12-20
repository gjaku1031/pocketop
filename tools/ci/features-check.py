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

6. '서버에서 안 되는 명령:' 줄의 명령들이 COMMANDS.md 의 '서버' 칸이 '안 됨' 인 명령과 같다 (원격 통로, docs/REMOTE.md).

usage: tools/ci/features-check.py [저장소 폴더 (기본 이 저장소)]   어긋나면 1
       tools/ci/features-check.py --selftest                      어긋난 예시에서 실패하는지 (임시 폴더)
"""
import os
import re
import sys
import tempfile

REASONS = ("화면에서만 뜻이 있음", "개발자 옵션 켜기", "무선 디버깅 켜기", "비밀값", "마이크 소리 꺼내기")
NONE_GRADE = "명령 없음"
CMD_ROW = re.compile(r"^\|\s*`([^`]+)`\s*\|\s*([^|]+?)\s*\|")
NOT_FROM_SERVER = "서버에서 안 되는 명령:"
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


def server_refused(text):
    """COMMANDS.md 에서 '서버' 칸이 '안 됨' 인 명령 이름들. 그 칸이 없으면 None"""
    rows = list(command_rows(text))
    if not rows or rows[0][2] is None:
        return None
    return {name for name, _, server in rows if server == "안 됨"}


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
    refused = server_refused(cmd_text)
    lines = [l for l in feat_text.splitlines() if l.startswith(NOT_FROM_SERVER)]
    if refused is not None:
        if len(lines) != 1:
            errors.append(f"docs/FEATURES.md: '{NOT_FROM_SERVER}' 줄이 하나 있어야 함 (지금 {len(lines)}개)")
        else:
            listed = set(NAME.findall(lines[0]))
            for c in sorted(refused - listed):
                errors.append(f"docs/FEATURES.md: `{c}` 는 서버에서 안 되는 명령인데 '{NOT_FROM_SERVER}' 줄에 없음")
            for c in sorted(listed - refused):
                errors.append(f"docs/FEATURES.md: `{c}` 는 '{NOT_FROM_SERVER}' 줄에 있지만 docs/COMMANDS.md 의 '서버' 칸이 '안 됨' 이 아님")
    for c in known:
        if c not in used:
            errors.append(f"docs/COMMANDS.md: 명령 `{c}` 이 docs/FEATURES.md 의 어느 기능에도 달려 있지 않음")
    return errors


def selftest():
    good_cmd = "# 명령 목록\n\n## 명령\n\n| 명령 | 등급 | 서버 | 오래·예약 | 하는 일 |\n|---|---|---|---|---|\n" \
               "| `help [topic]` | 늘 |  |  | 명령 목록 |\n| `settings set <key> <value>` | 개발자 옵션 |  |  | 설정 바꾸기 |\n" \
               "| `ubuntu replace <keep_home>` | 개발자 옵션 + 폰에서 허용 | 안 됨 | 예약 | 다시 설치 |\n\n## 끝 코드\n\n| `x` | 늘 | | |\n"
    good_feat = "# 기능\n\n서버에서 안 되는 명령: `ubuntu replace`\n\n| 기능 | 하는 일 | 화면의 자리 | 명령 | 등급 |\n|---|---|---|---|---|\n" \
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
        "서버 줄 빠짐": good_feat.replace("서버에서 안 되는 명령: `ubuntu replace`\n", ""),
        "서버 줄에 남는 것": good_feat.replace("`ubuntu replace`\n", "`ubuntu replace` · `help`\n"),
        "서버 줄에 빠진 것": good_feat.replace("서버에서 안 되는 명령: `ubuntu replace`", "서버에서 안 되는 명령: 없음"),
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
    print("features-check: selftest ok")
    return 0


def main(argv):
    if argv[1:2] == ["--selftest"]:
        return selftest()
    root = argv[1] if len(argv) > 1 else os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    errors = check(root)
    for e in errors:
        print(e)
    if errors:
        print(f"features-check: 어긋남 {len(errors)}개 (docs/FEATURES.md 와 docs/COMMANDS.md)")
        return 1
    print(f"features-check: 기능 {len(features(open(os.path.join(root, 'docs/FEATURES.md'), encoding='utf-8').read()))}개, 명령 {len(commands(open(os.path.join(root, 'docs/COMMANDS.md'), encoding='utf-8').read()))}개 맞음")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
