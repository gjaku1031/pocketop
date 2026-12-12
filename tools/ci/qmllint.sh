#!/bin/bash
# qmllint 를 찾거나 갖춘다 (#422): 경로를 한 줄로 낸다. 못 갖추면 1.
# 이 VM·CI runner 에는 Qt 개발 도구가 없어, #429 의 위젯 qmllint 시험은 늘 건너뛰어졌다 (12-07 hoverRow 를 지우고
# onHoverRowChanged 를 남겨 위 막대 위젯이 통째로 안 읽혔는데 놓쳤다). 그래서 PySide6-Essentials 휠 안의 qmllint 를 쓴다:
# 휠(zip)을 PyPI 에서 받아 사용자 캐시에 한 번 풀고 다음부터는 그대로 쓴다 (self-hosted runner 에서 쌓인다, 약 250MB).
# pip·venv 를 쓰지 않는다: runner 에 python3-venv 가 없다 (12-07 CI).
# usage: tools/ci/qmllint.sh [--install]   (--install 이 없으면 있는 것만 찾는다)
set -u
VER=6.12.1
DIR=${XDG_CACHE_HOME:-$HOME/.cache}/pocketop/qmllint-$VER
find_lint() {
  local q
  for q in "${QMLLINT:-}" "$(command -v qmllint 2>/dev/null)" /usr/lib/qt6/bin/qmllint "$DIR/PySide6/qmllint"; do
    [ -n "$q" ] && [ -x "$q" ] && { echo "$q"; return 0; }
  done
  return 1
}
find_lint && exit 0
[ "${1:-}" = --install ] || exit 1
rm -rf "$DIR.part"
if ! python3 - "$VER" "$DIR.part" >&2 <<'PY'
import json, os, platform, stat, sys, urllib.request, zipfile, io
ver, out = sys.argv[1], sys.argv[2]
arch = {"x86_64": "x86_64", "aarch64": "aarch64", "arm64": "aarch64"}[platform.machine()]
files = json.load(urllib.request.urlopen("https://pypi.org/pypi/PySide6-Essentials/%s/json" % ver, timeout=60))["urls"]
whl = [f for f in files if f["filename"].endswith(".whl") and "manylinux" in f["filename"] and arch in f["filename"]][0]
print("qmllint: " + whl["filename"] + " 받는 중")
data = urllib.request.urlopen(whl["url"], timeout=600).read()
with zipfile.ZipFile(io.BytesIO(data)) as z:
    for i in z.infolist():
        if not i.filename.startswith("PySide6/"): continue
        p = z.extract(i, out)
        mode = i.external_attr >> 16
        if mode & 0o111: os.chmod(p, os.stat(p).st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)
os.chmod(os.path.join(out, "PySide6", "qmllint"), 0o755)
PY
then rm -rf "$DIR.part"; exit 1; fi
mv "$DIR.part" "$DIR"
find_lint
