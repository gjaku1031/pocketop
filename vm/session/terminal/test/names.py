#!/usr/bin/python3
"""앱의 자바를 안드로이드 빌드 없이 짓게: 소스가 쓰는 이름만으로 R 과 BuildConfig 를 만든다.

usage: names.py <결과 폴더> <소스 폴더…>
"""
import collections
import pathlib
import re
import sys

out = pathlib.Path(sys.argv[1], "io/github/gjaku1031/pocketop")
out.mkdir(parents=True, exist_ok=True)
names = collections.defaultdict(set)
for root in sys.argv[2:]:
    for f in pathlib.Path(root).rglob("*.java"):
        for kind, name in re.findall(r"(?<![\w.])R\.(\w+)\.(\w+)", f.read_text(encoding="utf-8")):
            names[kind].add(name)
number = 0
with open(out / "R.java", "w", encoding="utf-8") as r:
    r.write("package io.github.gjaku1031.pocketop;\npublic final class R {\n")
    for kind in sorted(names):
        r.write("  public static final class %s {\n" % kind)
        for name in sorted(names[kind] - {"class"}):
            number += 1
            r.write("    public static final int %s = %d;\n" % (name, number))
        r.write("  }\n")
    r.write("}\n")
(out / "BuildConfig.java").write_text("""package io.github.gjaku1031.pocketop;
public final class BuildConfig {
  public static final boolean DEBUG = Boolean.parseBoolean("true");
  public static final String APPLICATION_ID = "io.github.gjaku1031.pocketop.avf", BUILD_TYPE = "debug", FLAVOR = "avf", SHELL_NAME = "pocketop-avf", VERSION_NAME = "0";
  public static final String POCKETOP_BRANCH = "";
  public static final int VERSION_CODE = 1;
}
""", encoding="utf-8")
