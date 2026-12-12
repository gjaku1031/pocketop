#!/usr/bin/env python3
"""APK 안에 저장소의 라이선스와 고지 파일이 모두 있는지 본다 (#15). 앱의 설정 → 라이선스와 고지 가 이것을 보인다.

빌드(app/build.gradle 의 legalAssets)가 이름으로 골라 담으므로, 새로 들인 코드의 라이선스 파일 이름이 그 꼴에서 벗어나면 조용히 빠진다.
여기서는 git 이 아는 파일에서 더 넓은 꼴로 찾아 견준다.

usage: tools/ci/legal-check.py <apk>       빠지거나 다르면 1
       tools/ci/legal-check.py --selftest  빠진 APK 에서 실패하는지 (임시 폴더)
"""
import os
import re
import subprocess
import sys
import tempfile
import zipfile

NAME = re.compile(r"(^|/)(licen[cs]e|copying|copyright|ofl|notice|third[_-]party[_-]notices)([._-][^/]*)?$", re.I)
CODE = re.compile(r"\.(java|kt|py|sh|xml|c|cc|cpp|h|gradle)$", re.I)


def legal_files(paths):
    """APK 에 있어야 하는 것: 맨 위의 LICENSE·NOTICE, licenses/ 전부, 앱에 들어가는 코드(android/)의 라이선스 파일"""
    out = []
    for p in paths:
        named = NAME.search(p) and not CODE.search(p)
        if p.startswith("licenses/") or (named and ("/" not in p or p.startswith("android/"))):
            out.append(p)
    return sorted(out)


def check(root, paths, apk):
    """틀린 것의 글 목록"""
    bad = []
    want = legal_files(paths)
    with zipfile.ZipFile(apk) as z:
        names = set(z.namelist())
        index = z.read("assets/legal.index").decode("utf-8").split("\n") if "assets/legal.index" in names else []
        for p in want:
            if "assets/legal/" + p not in names:
                bad.append("APK 에 없음: " + p)
            elif p not in index:
                bad.append("목록(legal.index)에 없음: " + p)
            else:
                with open(os.path.join(root, p), "rb") as f:
                    if f.read() != z.read("assets/legal/" + p):
                        bad.append("저장소의 것과 다름: " + p)
    if not want:
        bad.append("저장소에서 라이선스 파일을 하나도 찾지 못함")
    return bad


def selftest():
    paths = ["LICENSE", "NOTICE", "licenses/a.txt", "android/x/COPYING", "android/x/LICENSE-MIT.md", "android/y/Notice.java", "docs/LICENSE"]
    want = ["LICENSE", "NOTICE", "android/x/COPYING", "android/x/LICENSE-MIT.md", "licenses/a.txt"]
    if legal_files(paths) != want:
        sys.exit("selftest: 고른 것이 다름: %s" % legal_files(paths))
    with tempfile.TemporaryDirectory() as d:
        for p in paths:
            os.makedirs(os.path.dirname(os.path.join(d, p)), exist_ok=True)
            with open(os.path.join(d, p), "w") as f:
                f.write(p)

        def apk(files, index):
            path = os.path.join(d, "t.apk")
            with zipfile.ZipFile(path, "w") as z:
                for p, text in files.items():
                    z.writestr("assets/legal/" + p, text)
                z.writestr("assets/legal.index", "".join(p + "\n" for p in index))
            return path

        full = {p: p for p in want}
        if check(d, paths, apk(full, want)):
            sys.exit("selftest: 다 있는데 실패함")
        for name, files, index in (
                ("빠진 파일", {p: p for p in want[1:]}, want),
                ("목록에 없음", full, want[1:]),
                ("다른 내용", dict(full, NOTICE="옛 글"), want)):
            if len(check(d, paths, apk(files, index))) != 1:
                sys.exit("selftest: 통과하면 안 되는데 통과함: " + name)
    print("selftest 통과")


def main():
    if sys.argv[1:] == ["--selftest"]:
        return selftest()
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
    paths = subprocess.run(["git", "-C", root, "ls-files", "-z"], check=True, stdout=subprocess.PIPE).stdout.decode("utf-8").split("\0")
    bad = check(root, [p for p in paths if p], sys.argv[1])
    if bad:
        print("라이선스 검사 (#15):\n  " + "\n  ".join(bad))
        print("담는 꼴은 android/app/build.gradle 의 legalAssets 에 있다.")
        sys.exit(1)
    print("라이선스 검사 통과 (%d개)" % len(legal_files(paths)))


if __name__ == "__main__":
    main()
