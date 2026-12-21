#!/usr/bin/python3
"""상류 위에 얹은 고침 목록(docs/UPSTREAM.md)과 코드가 어긋나지 않는지 본다.

목록은 "상류가 바뀌면 무엇을 지우는가"를 적은 것이라, 코드에만 있고 목록에 없는 고침이 생기면 쓸모가 없다.
  1. tools/hook-build/pocketop/*.c 와 tools/hook-build/patches/*.patch 는 파일마다 표의 어느 줄에 있어야 한다.
  2. 표의 줄이 가리키는 파일(자리, 시험)은 있어야 한다.
  3. 자리의 파일에는 그 줄의 id 가 `UPSTREAM.md U-번호` 로 적혀 있어야 한다 (코드에서 목록으로 가는 길).
  4. id 는 겹치지 않고, 칸은 비지 않고, "지켜볼 것"은 dd:·cortex:·말:·꾸러미: 꼴이다 (tools/upstream/watch.py 가 읽는다).
  5. tools/upstream/cortex-seen 은 40자 commit 이다.
밖으로 나가지 않는다 (상류를 받아 견주는 것은 tools/upstream/watch.py, 손으로).

usage: tools/ci/upstream-ledger-check.py [저장소 폴더]
       tools/ci/upstream-ledger-check.py --selftest
"""
import glob
import os
import re
import sys
import tempfile

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "upstream"))
import ledger  # noqa: E402

SEEN = "tools/upstream/cortex-seen"


def check(root):
    """어긋난 것들의 글 목록 (없으면 빈 목록)"""
    bad = []
    try:
        rows = ledger.rows(root)
    except (OSError, ValueError) as e:
        return [str(e)]
    if not rows:
        return [f"{ledger.DOC}: 표의 줄(| U-번호 |)이 하나도 없음"]
    listed = {}
    seen_ids = set()
    for r in rows:
        at = f"{ledger.DOC}:{r['line']}: {r['id']}"
        if r["id"] in seen_ids:
            bad.append(f"{at}: id 가 겹침")
        seen_ids.add(r["id"])
        for col in ledger.COLUMNS:
            if not r[col]:
                bad.append(f"{at}: '{col}' 칸이 비어 있음")
        if not r["files"]:
            bad.append(f"{at}: 자리에 파일이 없음 (`경로` 로 적는다)")
        for t in r["bad_watch"]:
            bad.append(f"{at}: 지켜볼 것 `{t}` 가 dd:·cortex:·말:·꾸러미: 꼴이 아님")
        if not r["watch"]:
            bad.append(f"{at}: 지켜볼 것이 없음")
        for f in r["files"]:
            listed.setdefault(f, []).append(r["id"])
            path = os.path.join(root, f)
            if not os.path.isfile(path):
                bad.append(f"{at}: 자리의 파일이 없음: {f} (지웠으면 표의 줄도 지운다)")
                continue
            with open(path, encoding="utf-8", errors="replace") as fh:
                text = fh.read()
            if not re.search(r"UPSTREAM\.md[^\n]*\b" + re.escape(r["id"]) + r"\b", text):
                bad.append(f"{f}: 'UPSTREAM.md {r['id']}' 가 적혀 있지 않음 (머리말에 단다)")
        for t in r["tests"]:
            if not os.path.isfile(os.path.join(root, t)):
                bad.append(f"{at}: 시험 파일이 없음: {t}")
    hook = os.path.join(root, ledger.HOOK)
    for pat in ("pocketop/*.c", "patches/*.patch"):
        for path in sorted(glob.glob(os.path.join(hook, pat))):
            rel = os.path.relpath(path, root).replace(os.sep, "/")
            if rel not in listed:
                bad.append(f"{rel}: {ledger.DOC} 의 표에 없음 (고침을 얹으면 한 줄을 적는다: 왜, 없앨 조건)")
    try:
        with open(os.path.join(root, SEEN), encoding="utf-8") as f:
            if not re.fullmatch(r"[0-9a-f]{40}\n?", f.read()):
                bad.append(f"{SEEN}: 40자 commit 한 줄이 아님")
    except OSError:
        bad.append(f"{SEEN}: 없음")
    return bad


def selftest():
    head = "| " + " | ".join(ledger.COLUMNS) + " |\n|" + "---|" * len(ledger.COLUMNS) + "\n"

    def make(root, table, files):
        for name, text in files.items():
            path = os.path.join(root, name)
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, "w", encoding="utf-8") as f:
                f.write(text)
        os.makedirs(os.path.join(root, "docs"), exist_ok=True)
        with open(os.path.join(root, ledger.DOC), "w", encoding="utf-8") as f:
            f.write(head + table)

    good_row = ("| U-01 | `pocketop/a.c`, `patches/pocketop-a.patch` | 무엇 | 왜 | 없음 | 상류가 하면 | `test/a-test.sh` |"
                " `dd:hook/files.c` `말:a` |\n")
    good_files = {
        "tools/hook-build/pocketop/a.c": "// UPSTREAM.md U-01\n",
        "tools/hook-build/patches/pocketop-a.patch": "목록: docs/UPSTREAM.md U-01\n",
        "tools/hook-build/test/a-test.sh": "",
        SEEN: "0" * 40 + "\n",
    }
    cases = [
        ("맞는 것", good_row, good_files, None),
        ("표에 없는 파일", good_row, {**good_files, "tools/hook-build/pocketop/b.c": "// UPSTREAM.md U-02\n"}, "표에 없음"),
        ("없는 파일을 가리킴", good_row, {k: v for k, v in good_files.items() if not k.endswith("a.patch")}, "자리의 파일이 없음"),
        ("id 가 코드에 없음", good_row, {**good_files, "tools/hook-build/pocketop/a.c": "// 아무 글\n"}, "적혀 있지 않음"),
        ("다른 id 만 있음", good_row, {**good_files, "tools/hook-build/pocketop/a.c": "// UPSTREAM.md U-011\n"}, "적혀 있지 않음"),
        ("시험이 없음", good_row, {k: v for k, v in good_files.items() if "test" not in k}, "시험 파일이 없음"),
        ("없앨 조건이 빔", good_row.replace("상류가 하면", ""), good_files, "'없앨 조건' 칸이 비어"),
        ("지켜볼 것의 꼴", good_row.replace("`말:a`", "`a`"), good_files, "꼴이 아님"),
        ("겹친 id", good_row + good_row, good_files, "id 가 겹침"),
        ("칸 수", good_row.replace("| 왜 |", "| 왜 | 더 |"), good_files, "칸이"),
        ("고정값", good_row, {**good_files, SEEN: "main\n"}, "40자 commit"),
    ]
    failed = 0
    for name, table, files, want in cases:
        with tempfile.TemporaryDirectory() as root:
            make(root, table, files)
            got = check(root)
        ok = (not got) if want is None else any(want in g for g in got)
        if not ok:
            failed += 1
            print(f"selftest 실패: {name}: {got}")
    print(f"upstream-ledger-check selftest: {len(cases) - failed}/{len(cases)}")
    return 1 if failed else 0


def main(argv):
    if "--selftest" in argv:
        return selftest()
    root = argv[1] if len(argv) > 1 else os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
    bad = check(root)
    for b in bad:
        print(b)
    if bad:
        print(f"upstream-ledger-check: 어긋난 것 {len(bad)}건 ({ledger.DOC} 의 '쓰는 법' 5)")
        return 1
    print("upstream-ledger-check: 표와 코드가 맞음")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
