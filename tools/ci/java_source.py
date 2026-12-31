"""tools/ci 의 검사가 함께 쓰는 자바 소스 읽기: 앱의 파일 찾기와 주석·글 벗기기 (검사가 아니다. 불러 쓴다)

글을 남겨야 하는 검사(error-text-check 의 mask, hangul-check·javadoc-check)는 돌려주는 것이 달라 저마다의 것을 쓴다."""
import os
import re

# 두 판이 쓰는 것과 한쪽 판의 것 (docs/avf/DESIGN.md). SRC 는 검사의 자체 시험이 예시를 놓는 자리로도 쓴다
SRC = "android/app/src/main/java"
SOURCES = (SRC, "android/app/src/hook/java", "android/app/src/avf/java")


def strip(src):
    """주석과 문자열·글자 리터럴을 공백으로 (글자 자리와 줄 수는 지킨다). 글 블록(\"\"\")도 문자열로 본다"""
    out, i, n = [], 0, len(src)
    while i < n:
        if src.startswith("//", i):
            j = src.find("\n", i); j = n if j < 0 else j
        elif src.startswith("/*", i):
            j = src.find("*/", i + 2); j = n if j < 0 else j + 2
        elif src.startswith('"""', i):
            j = src.find('"""', i + 3); j = n if j < 0 else j + 3
        elif src[i] in "\"'":
            q, j = src[i], i + 1
            while j < n and src[j] != q and src[j] != "\n":
                j += 2 if src[j] == "\\" else 1
            j += 1
        else:
            out.append(src[i]); i += 1; continue
        out.append(re.sub(r"[^\n]", " ", src[i:j])); i = j
    return "".join(out)


def java_files(root):
    """저장소 root 의 앱 자바 파일 (시험은 빼고, 갈래마다 이름 차례)"""
    for src in SOURCES:
        for dp, dn, fn in os.walk(os.path.join(root, src)):
            dn.sort()
            for f in sorted(fn):
                if f.endswith(".java"):
                    yield os.path.join(dp, f)
