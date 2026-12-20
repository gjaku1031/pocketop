#!/usr/bin/python3
"""물러난 게스트 파일 목록의 해시 검사 (#191, ADR-0065): guest/assets/retired-files.list 에 빠진 판이 없는지.

목록의 경로마다 저장소에서 그 파일이 있던 자리(guest/rootfs/<경로>)의 모든 판을 git log --all --follow 로 모아
(이름을 바꾸기 앞의 판도 guest/rootfs 아래에 있던 것만: 그 밖의 자리, 예를 들어 옛 확장 폴더의 판은 게스트에 그대로 놓인 적이 없다)
sha256 을 셈하고, 목록에 없는 해시가 있으면 실패한다. 빠진 판이 깔린 폰에서는 '사람이 고친 것' 으로 보여 남는다.
목록에만 있는 해시(스크립트가 printf 로 쓰던 것, 이전 앱의 판)는 이력으로 셀 수 없으니 실패로 치지 않고 센다.
~/ 경로(게스트 홈)는 저장소에 자리가 없어 이력을 보지 않는다.

이력이 있어야 한다: 얕은 clone(CI 의 기본)에서는 아무것도 보지 않고 2 로 끝난다. 목록에 줄을 더할 때 손으로 돌린다.

usage: tools/ci/retired-files-check.py [저장소 폴더]   빠진 해시가 있으면 1, 이력이 없으면 2
"""
import hashlib
import os
import subprocess
import sys

LIST = "guest/assets/retired-files.list"
ROOTFS = "guest/rootfs/"


def git(repo, *args, binary=False):
    r = subprocess.run(["git", "-C", repo] + list(args), capture_output=True)
    if r.returncode != 0:
        return None
    return r.stdout if binary else r.stdout.decode("utf-8", "replace")


def read_list(repo):
    files = {}
    with open(os.path.join(repo, LIST), encoding="utf-8") as f:
        for raw in f:
            line = raw.strip()
            if not line or line.startswith("#") or (" " not in line and line.endswith("/")):
                continue
            h, _, path = line.partition(" ")
            files.setdefault(path.strip(), set()).add(h)
    return files


def history(repo, rel):
    """rel 의 모든 판의 sha256 (지운 커밋처럼 파일이 없는 판은 뺀다)"""
    out = set()
    log = git(repo, "log", "--all", "--follow", "--name-only", "--format=@%H", "--", rel) or ""
    commit = None
    for line in log.splitlines():
        if line.startswith("@"):
            commit = line[1:]
        elif line.strip() and commit:
            if not line.strip().startswith(ROOTFS):
                continue   # --follow 가 이름 바꾸기 앞의 다른 자리(옛 확장 폴더 등)까지 간 판: 게스트의 이 자리에 놓인 적이 없다
            data = git(repo, "show", "%s:%s" % (commit, line.strip()), binary=True)
            if data is not None:
                out.add(hashlib.sha256(data).hexdigest())
    return out


def main():
    repo = sys.argv[1] if len(sys.argv) > 1 else "."
    if (git(repo, "rev-parse", "--is-shallow-repository") or "").strip() == "true":
        print("retired-files-check: 얕은 clone 이라 이력이 없음 (git fetch --unshallow 뒤에 돌린다)")
        return 2
    missing = 0
    for path, listed in read_list(repo).items():
        if path.startswith("~/"):
            print("retired-files-check: %s: 게스트 홈이라 이력을 보지 않음 (해시 %d)" % (path, len(listed)))
            continue
        seen = history(repo, ROOTFS + path)
        for h in sorted(seen - listed):
            print("retired-files-check: 빠짐 %s %s" % (h, path))
            missing += 1
        print("retired-files-check: %s: 이력 %d, 목록 %d, 목록에만 %d" % (path, len(seen), len(listed), len(listed - seen)))
    print("retired-files-check: 빠진 해시 %d" % missing)
    return 1 if missing else 0


if __name__ == "__main__":
    sys.exit(main())
