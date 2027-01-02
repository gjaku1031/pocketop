#!/usr/bin/python3
"""가상 머신의 우분투에 까는 꾸러미의 권장(Recommends) 가운데 깔리지도, 까닭이 적히지도 않은 것을 알린다.

우리는 권장 꾸러미를 깔지 않는다. 그래서 KDE 가 당연히 있다고 여기는 것이 말없이 빠진다: 한글이 안 들어가고(F-212), RAR 과 WebP 를 못 연다(F-213).
vm/system/packages/*.list 와 vm/session/*/packages/desktop.list 로 깔릴 것을 apt 로 셈하고(아무것도 깔지 않는다), 그 모두의 권장을 본다.
깔지 않기로 한 것은 vm/system/packages/recommends-skipped.txt 에 까닭과 함께 있다.

조용하게 둔 것: 우분투의 꾸러미는 vm/Dockerfile 에 고정한 날짜의 것을 본다. 그래서 결과는 우리가 목록이나 그 날짜를 고칠 때만 바뀐다.
이름만 보고 판의 조건은 보지 않는다. 적어 두었는데 필요 없어진 이름은 말만 하고 실패하지 않는다.

usage: tools/ci/recommends-check.py [--selftest]   새로 빠진 것이 있으면 1. 필요한 것: apt, 네트워크(22MB). 30초. root 는 아니어도 된다
"""
import os
import re
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SKIPPED = ROOT / "vm/system/packages/recommends-skipped.txt"


def names(text):
    """목록 파일의 이름들. # 뒤는 설명이다"""
    return {word for line in text.splitlines() for word in line.split("#")[0].split()}


def skipped(text):
    """(까닭과 함께 적힌 이름들, 까닭이 없는 이름들). 까닭은 같은 묶음에서 이름보다 먼저 온 # 줄이다"""
    good, bad = set(), set()
    for block in re.split(r"\n\s*\n", text):
        reason = False
        for line in block.splitlines():
            if line.startswith("#"):
                reason = reason or bool(line.strip("# "))
            else:
                (good if reason else bad).update(line.split())
    return good, bad


def alternatives(field):
    """'a (>= 1) | b:any, c' → [['a', 'b'], ['c']]"""
    return [[re.split(r"[\s(:\[]", one.strip())[0] for one in group.split("|")] for group in field.split(",") if group.strip()]


def missing(records):
    """apt-cache show 의 글 → {(고를 수 있는 이름들): [권하는 꾸러미…]}. 깔린 것이 대신 주는 이름(Provides)도 깔린 것으로 친다"""
    packages = [dict(re.findall(r"^(Package|Recommends|Provides): (.*)$", record, re.M)) for record in records.split("\n\n")]
    packages = [p for p in packages if "Package" in p]
    have = {p["Package"] for p in packages} | {one[0] for p in packages for one in alternatives(p.get("Provides", ""))}
    out = {}
    for p in packages:
        for group in alternatives(p.get("Recommends", "")):
            if not have & set(group):
                out.setdefault(tuple(group), []).append(p["Package"])
    return out


def compare(gaps, known):
    """(까닭 없이 빠진 것, 적어 두었는데 빠지지 않은 이름)"""
    return {group: by for group, by in gaps.items() if not known & set(group)}, known - {name for group in gaps for name in group}


def records(wanted):
    """고정한 날짜의 저장소에서 wanted 를 깔면 깔릴 꾸러미들의 apt-cache show"""
    dockerfile = (ROOT / "vm/Dockerfile").read_text()
    source = re.search(r"'Types: deb' '(URIs: \S+)' \\\s+'(Suites: [^']+)' '(Components: [^']+)' \\\s+'(Signed-By: [^']+)'", dockerfile)
    if not source:
        sys.exit("recommends-check.py: vm/Dockerfile 에서 우분투의 저장소를 읽지 못했다")
    with tempfile.TemporaryDirectory() as tmp:
        for part in ("state/lists/partial", "cache/archives/partial", "etc/apt.conf.d", "etc/preferences.d", "etc/sources.list.d"):
            os.makedirs(f"{tmp}/{part}")
        Path(tmp, "status").touch()   # 빈 장부: 아무것도 깔리지 않은 우분투
        Path(tmp, "etc/sources.list.d/ubuntu.sources").write_text("\n".join(["Types: deb", *source.groups(), "Architectures: arm64", ""]))
        options = [f"Dir::State={tmp}/state", f"Dir::State::status={tmp}/status", f"Dir::Cache={tmp}/cache", f"Dir::Etc={tmp}/etc",
                   "APT::Architecture=arm64", "APT::Architectures::=arm64", "Acquire::Languages=none", "Acquire::Retries=3", "APT::Update::Error-Mode=any"]

        def apt(program, *argv):
            done = subprocess.run([program, *[x for o in options for x in ("-o", o)], *argv], capture_output=True, text=True, env={**os.environ, "LC_ALL": "C.UTF-8"})
            if done.returncode:
                sys.exit(f"recommends-check.py: {program} {argv[0]} 실패\n{done.stderr[-2000:]}")
            return done.stdout

        apt("apt-get", "-q", "update")
        plan = apt("apt-get", "install", "-s", "--no-install-recommends", "?priority(required)", "apt", *sorted(wanted))
        return apt("apt-cache", "show", "--no-all-versions", *sorted(set(re.findall(r"^Inst (\S+)", plan, re.M))))


def selftest():
    assert names("# a\nb c  # d\n\n") == {"b", "c"}
    assert skipped("# 머리\n\n# 까닭\na b\nc\n\nd\n") == ({"a", "b", "c"}, {"d"})
    assert skipped("a\n# 늦은 까닭\nb\n") == ({"b"}, {"a"})
    assert alternatives("a (>= 1) | b:any, c [arm64]") == [["a", "b"], ["c"]]
    text = ("Package: ark\nRecommends: unzip, unrar | unrar-free, gone (>= 2)\n\nPackage: unrar-free\nProvides: x\n\n"
            "Package: kio\nRecommends: x, gone\n")
    gaps = missing(text)
    assert gaps == {("unzip",): ["ark"], ("gone",): ["ark", "kio"]}, gaps
    assert compare(gaps, {"gone", "old"}) == ({("unzip",): ["ark"]}, {"old"})
    assert compare({("a", "b"): ["c"]}, {"b"}) == ({}, set())
    print("selftest ok")


def main():
    if "--selftest" in sys.argv:
        return selftest()
    lists = [*ROOT.glob("vm/system/packages/*.list"), *ROOT.glob("vm/session/*/packages/desktop.list")]
    wanted = set().union(*(names(path.read_text()) for path in lists))
    known, bare = skipped(SKIPPED.read_text())
    gaps = missing(records(wanted))
    new, stale = compare(gaps, known)
    where = SKIPPED.relative_to(ROOT)
    for name in sorted(bare):
        print(f"{where}: {name} 에 까닭이 없다")
    for name in sorted(known & wanted):
        print(f"{where}: {name} 은 깔기로 한 목록에도 있다")
    for group, by in sorted(new.items()):
        print(f"깔리지 않는 권장 꾸러미: {' | '.join(group)}  (권하는 것: {', '.join(by)})")
    if new:
        print(f"→ 하는 일을 보고 vm/system/packages/desktop.list 에 넣거나, 까닭과 함께 {where} 에 적는다")
    if stale:
        print(f"참고: 이제 권하는 것이 없거나 깔리는 이름. {where} 에서 지워도 된다: {' '.join(sorted(stale))}")
    print(f"목록 {len(wanted)}개, 깔지 않는 권장 {len(gaps)}개, 새것 {len(new)}개")
    sys.exit(bool(new or bare or known & wanted))


if __name__ == "__main__":
    main()
