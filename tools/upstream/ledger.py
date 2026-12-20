"""docs/UPSTREAM.md 의 표를 읽는다. tools/ci/upstream-ledger-check.py 와 tools/upstream/watch.py 가 같이 쓴다."""
import os
import re

DOC = "docs/UPSTREAM.md"
HOOK = "tools/hook-build"
COLUMNS = ["id", "자리", "무엇을", "왜", "상류 상태", "없앨 조건", "지울 때 돌릴 시험", "지켜볼 것"]
ROW = re.compile(r"^\|\s*(U-\d+)\s*\|")
TICK = re.compile(r"`([^`]+)`")
WATCH = re.compile(r"^(dd|cortex|말|꾸러미):(.+)$")


def repo_path(name):
    """표에 적힌 자리 → 저장소 뿌리부터의 경로. `pocketop/…`·`patches/…`·`test/…` 는 tools/hook-build 아래다"""
    if name.startswith(("pocketop/", "patches/", "test/")):
        return HOOK + "/" + name
    return name


def rows(root):
    """표의 줄들. 줄마다 dict: id, 칸 이름 → 글, files(자리의 경로들), tests(시험 칸의 파일 경로들), watch([(종류, 값)])

    칸 수가 다르면 ValueError (줄 번호와 함께)."""
    out = []
    with open(os.path.join(root, DOC), encoding="utf-8") as f:
        for no, line in enumerate(f, 1):
            if not ROW.match(line):
                continue
            cells = [c.strip() for c in line.strip().strip("|").split("|")]
            if len(cells) != len(COLUMNS):
                raise ValueError(f"{DOC}:{no}: 칸이 {len(cells)}개 (바라는 수 {len(COLUMNS)}: 글 안에 | 를 쓰지 않는다)")
            row = dict(zip(COLUMNS, cells))
            row["line"] = no
            row["files"] = [repo_path(t) for t in TICK.findall(row["자리"])]
            row["tests"] = [repo_path(t) for t in TICK.findall(row["지울 때 돌릴 시험"]) if "/" in t and " " not in t]
            row["watch"] = []
            row["bad_watch"] = []
            for t in TICK.findall(row["지켜볼 것"]):
                m = WATCH.match(t)
                if m:
                    row["watch"].append((m.group(1), m.group(2)))
                else:
                    row["bad_watch"].append(t)
            out.append(row)
    return out
