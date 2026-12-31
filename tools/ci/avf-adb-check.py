#!/usr/bin/env python3
"""avf 판의 APK 에 앱에 담을 adb 가 지은 그대로 들어 있는지 본다 (ADR-0086).

usage: tools/ci/avf-adb-check.py <apk> <tools/adb-build/build.sh 의 출력 폴더>
       tools/ci/avf-adb-check.py --selftest

- APK 의 lib/arm64-v8a/libpocketop_adb.so 가 지은 것과 바이트까지 같다. 빠져도 앱은 지어지고 폰에서야 무선 디버깅에 붙지 못한다.
- 지은 소스에서 꺼낸 라이선스 글(LICENSES/)이 저장소의 licenses/ 에 다 있다. adb 의 판을 올리고 글을 고치지 않으면 여기서 걸린다.
"""
import hashlib
import os
import re
import sys
import tempfile
import zipfile

SO = "arm64-v8a/libpocketop_adb.so"
ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
# 이 둘은 Apache-2.0 이고 앞뒤에 저작권 줄이 붙어 있다: 라이선스의 본문이 들어 있는지 본다
APACHE = {"adb.txt", "boringssl.txt"}


def words(path):
    """줄바꿈과 들여쓰기를 뺀 글"""
    with open(path, encoding="utf-8", errors="replace") as f:
        return re.sub(r"\s+", " ", f.read()).strip()


def check(apk, built, licenses):
    """틀린 것의 글 목록"""
    bad = []
    with open(os.path.join(built, SO), "rb") as f:
        want = f.read()
    with zipfile.ZipFile(apk) as z:
        if "lib/" + SO not in z.namelist():
            bad.append("APK 에 없음: lib/" + SO)
        elif z.read("lib/" + SO) != want:
            bad.append("지은 것과 다름: lib/%s (지은 것 %s)" % (SO, hashlib.sha256(want).hexdigest()))
    texts = sorted(os.listdir(os.path.join(built, "LICENSES")))
    if not texts:
        bad.append("지은 것에 라이선스 글이 없음")
    ours = words(os.path.join(licenses, "adb.txt"))
    for t in texts:
        text = words(os.path.join(built, "LICENSES", t))
        if not text:
            bad.append("라이선스 글이 비어 있음: " + t)
        elif t in APACHE:
            if "Apache License Version 2.0, January 2004" not in text:
                bad.append("Apache-2.0 이 아니게 됨: " + t)
        elif text not in ours:
            bad.append("licenses/adb.txt 에 없는 글: " + t)
    return bad


def selftest():
    with tempfile.TemporaryDirectory() as d:
        def put(path, data):
            path = os.path.join(d, path)
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, "wb") as f:
                f.write(data)

        def apk(files):
            path = os.path.join(d, "t.apk")
            with zipfile.ZipFile(path, "w") as z:
                for name, data in files.items():
                    z.writestr(name, data)
            return path

        built, ours = os.path.join(d, "built"), os.path.join(d, "licenses")
        put("built/" + SO, b"adb")
        put("built/LICENSES/adb.txt", b"Copyright\n Apache License\n Version 2.0, January 2004\n")
        put("built/LICENSES/lz4.txt", b"LZ4\n  text\n")
        put("licenses/adb.txt", b"==== LZ4 ====\nLZ4 text\n")
        good = {"lib/" + SO: b"adb"}
        assert check(apk(good), built, ours) == []
        assert len(check(apk({}), built, ours)) == 1, "빠진 것"
        assert len(check(apk({"lib/" + SO: b"adc"}), built, ours)) == 1, "다른 것"
        put("built/LICENSES/lz4.txt", b"LZ4 new text\n")
        assert len(check(apk(good), built, ours)) == 1, "바뀐 라이선스 글"
        put("built/LICENSES/lz4.txt", b"LZ4 text")
        put("built/LICENSES/adb.txt", b"other")
        assert len(check(apk(good), built, ours)) == 1, "바뀐 라이선스"
    print("avf-adb-check.py selftest 통과")


if __name__ == "__main__":
    if sys.argv[1:] == ["--selftest"]:
        selftest()
    elif len(sys.argv) != 3:
        sys.exit(__doc__)
    elif wrong := check(sys.argv[1], sys.argv[2], os.path.join(ROOT, "licenses")):
        sys.exit("\n".join("::error::" + w for w in wrong))
    else:
        print("avf-adb-check: APK 의 adb 가 지은 것과 같고 라이선스 글이 다 있음")
