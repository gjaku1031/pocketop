#!/usr/bin/env python3
"""JUnit XML 폴더에서 실패한 시험의 이름·메시지·스택을 찍는다 (unit-test.sh 가 빌드 PC 에서 부른다).
usage: junit-failures.py <test-results 폴더>   스택은 시험마다 앞 25줄, 시험은 30개까지"""
import pathlib
import sys
import xml.etree.ElementTree as ET

ran, failed = 0, []
for f in sorted(pathlib.Path(sys.argv[1]).glob("*.xml")):
    for case in ET.parse(f).getroot().iter("testcase"):
        ran += 1
        for bad in case.findall("failure") + case.findall("error"):
            failed.append((case, bad))
if not ran:
    sys.exit("시험 결과가 없음 — 시험 전에(컴파일 등) 실패했다. 까닭은 위 gradle 출력에")
print(f"\n=== 시험 {ran}개 가운데 실패 {len(failed)}개")
for case, bad in failed[:30]:
    print(f"\n--- {case.get('classname')} > {case.get('name')}")
    lines = (bad.text or bad.get("message") or "").strip().splitlines()
    print("\n".join(lines[:25]))
if len(failed) > 30:
    print(f"\n… 나머지 {len(failed) - 30}개는 이름만: " + ", ".join(f"{c.get('classname')}.{c.get('name')}" for c, _ in failed[30:]))
