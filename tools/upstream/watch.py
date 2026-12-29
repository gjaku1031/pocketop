#!/usr/bin/python3
"""상류가 바뀌었는지 보고, docs/UPSTREAM.md 의 어느 항목을 다시 볼지 짚어 준다. 손으로 돌린다 (판을 내기 전마다).

하는 일: 상류 둘을 받아 (DroidDeck 은 tools/guest-bin/droiddeck-commit, Cortex 는 tools/upstream/cortex-seen 부터 최신까지)
  - 표의 항목마다 "지켜볼 것"의 파일(dd:·cortex:)이 그 사이에 바뀌었는지와 바꾼 커밋,
  - 낱말(말:)이 그 사이의 커밋 글이나 Cortex 의 CHANGELOG.md 에 더해진 줄에 나오는지,
  - 꾸러미(꾸러미:)는 우분투에서 볼 명령
을 적는다. 하나라도 걸린 항목에 `볼 것` 을 붙인다: "없앨 조건"이 채워졌는지는 사람이 그 바뀐 점을 읽고 정한다.
아무것도 고치지 않고 상류에 아무것도 보내지 않는다 (받기만 한다). CI 는 돌리지 않는다: 밖으로 나가기 때문이다.

usage: tools/upstream/watch.py                 받아서 본다 (받은 것은 ~/.cache/pocketop/upstream/ 에 둔다)
       tools/upstream/watch.py --cache <폴더>  받아 둘 폴더를 바꾼다 (그 안의 DroidDeck, cortex)
       tools/upstream/watch.py --no-fetch      이미 받아 둔 것으로만 본다
       tools/upstream/watch.py --only U-04     한 항목만
종료 코드: 볼 것이 있으면 2, 없으면 0, 받지 못했으면 1.
"""
import os
import re
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "..", ".."))
sys.path.insert(0, HERE)
import ledger  # noqa: E402



def droiddeck_url():
    """DroidDeck 저장소의 첫째 주소 (tools/guest-bin/droiddeck-urls)"""
    with open(os.path.join(ROOT, "tools/guest-bin/droiddeck-urls"), encoding="utf-8") as f:
        return next(l.strip() for l in f if l.strip() and not l.startswith("#"))


UPSTREAMS = {
    "dd": {"name": "DroidDeck", "dir": "DroidDeck", "url": droiddeck_url(),
           "pin": "tools/guest-bin/droiddeck-commit", "prefix": "tools/nativeguest/",
           "scope": ["tools/nativeguest", "tools/linuxfs/preload/guest_dns.h", "tools/linuxfs/preload/named_semaphores.h"], "notes": None},
    "cortex": {"name": "Cortex", "dir": "cortex", "url": "https://github.com/ssfuisu/cortex.git",
               "pin": "tools/upstream/cortex-seen", "prefix": "app/src/main/cpp/",
               "scope": ["app/src/main/cpp"], "notes": "CHANGELOG.md"},
}


def git(repo, *args, check=True):
    """repo 에서 git 을 돌려 출력(글)을 돌려준다. check 면 실패할 때 CalledProcessError"""
    r = subprocess.run(["git", "-C", repo, *args], capture_output=True, text=True, errors="replace")
    if check and r.returncode != 0:
        raise subprocess.CalledProcessError(r.returncode, r.args, r.stdout, r.stderr)
    return r.stdout


def prepare(up, cache, fetch):
    """상류 하나를 받아 (기준 commit, 최신 commit, 저장소 폴더)를 돌려준다. 파일 내용은 필요할 때만 받는다 (blob:none)"""
    repo = os.path.join(cache, up["dir"])
    with open(os.path.join(ROOT, up["pin"]), encoding="utf-8") as f:
        base = f.read().strip()
    if not os.path.isdir(repo):
        if not fetch:
            raise SystemExit(f"{repo} 가 없음 (--no-fetch 를 빼고 돌린다)")
        os.makedirs(cache, exist_ok=True)
        subprocess.run(["git", "clone", "-q", "--filter=blob:none", "--no-checkout", up["url"], repo], check=True)
    elif fetch:
        git(repo, "remote", "set-url", "origin", up["url"])   # 상류가 옮겨 갔으면 받아 둔 것의 주소도
        git(repo, "fetch", "-q", "origin")
    if git(repo, "cat-file", "-t", base, check=False).strip() != "commit":
        if fetch:
            git(repo, "fetch", "-q", "origin", base, check=False)
        if git(repo, "cat-file", "-t", base, check=False).strip() != "commit":
            raise SystemExit(f"{up['name']}: 기준 commit {base[:8]} 이 받은 것에 없음 ({up['pin']})")
    head = git(repo, "rev-parse", "origin/HEAD", check=False).strip()
    if not re.fullmatch(r"[0-9a-f]{40}", head):
        head = git(repo, "rev-parse", "HEAD").strip()
    return base, head, repo


def changes(up, base, head, repo):
    """그 사이에 바뀐 것: (바뀐 파일 집합, {파일: [커밋 한 줄]}, 커밋 글과 바뀐 점에 더해진 줄을 이은 글)"""
    files = set(git(repo, "diff", "--name-only", base, head, "--", *up["scope"]).split())
    by_file = {}
    for f in files:
        by_file[f] = git(repo, "log", "--format=%h %s", f"{base}..{head}", "--", f).strip().splitlines()
    text = git(repo, "log", "--format=%h %s%n%b", f"{base}..{head}", "--", *up["scope"])
    if up["notes"]:
        added = [l[1:] for l in git(repo, "diff", base, head, "--", up["notes"]).splitlines()
                 if l.startswith("+") and not l.startswith("+++")]
        text += "\n" + "\n".join(added)
    return files, by_file, text


def main(argv):
    cache = os.path.expanduser("~/.cache/pocketop/upstream")
    fetch, only = True, None
    args = argv[1:]
    while args:
        a = args.pop(0)
        if a == "--cache" and args:
            cache = args.pop(0)
        elif a == "--no-fetch":
            fetch = False
        elif a == "--only" and args:
            only = args.pop(0)
        else:
            print(__doc__)
            return 1
    state = {}
    for key, up in UPSTREAMS.items():
        try:
            base, head, repo = prepare(up, cache, fetch)
            files, by_file, text = changes(up, base, head, repo)
        except subprocess.CalledProcessError as e:
            print(f"{up['name']}: git 실패: {(e.stderr or '').strip()[:300]}")
            return 1
        state[key] = (base, head, files, by_file, text)
        n = len(git(repo, "rev-list", f"{base}..{head}", "--", *up["scope"]).split())
        print(f"{up['name']}: {base[:8]} → {head[:8]}  훅 쪽 커밋 {n}개, 바뀐 파일 {len(files)}개  ({up['pin']})")
    print()
    look = 0
    for r in ledger.rows(ROOT):
        if only and r["id"] != only:
            continue
        hits, packages = [], []
        for kind, value in r["watch"]:
            if kind in UPSTREAMS:
                up = UPSTREAMS[kind]
                path = up["prefix"] + value
                _, _, files, by_file, _ = state[kind]
                if path in files:
                    hits.append(f"{up['name']} 의 {path} 가 바뀜:")
                    hits += [f"    {c}" for c in by_file[path][:6]]
                    if len(by_file[path]) > 6:
                        hits.append(f"    … 그 밖에 {len(by_file[path]) - 6}개")
            elif kind == "말":
                for key, up in UPSTREAMS.items():
                    found = [l.strip() for l in state[key][4].splitlines() if value.lower() in l.lower()]
                    if found:
                        hits.append(f"{up['name']} 의 커밋 글·바뀐 점에 '{value}' ({len(found)}줄):")
                        hits += [f"    {l[:150]}" for l in found[:3]]
            else:
                packages.append(value)
        mark = "볼 것" if hits else "그대로"
        look += bool(hits)
        print(f"{r['id']} [{mark}] {r['자리']}")
        if hits:
            print(f"  없앨 조건: {r['없앨 조건']}")
            for h in hits:
                print(f"  {h}")
        for p in packages:
            print(f"  꾸러미: 우분투에서 `apt-cache policy {p}` 로 판을 본다 (없앨 조건: {r['없앨 조건']})")
    print()
    print(f"볼 것 {look}개. 다 봤으면 tools/upstream/cortex-seen 을 {state['cortex'][1]} 로 올린다"
          " (DroidDeck 은 tools/guest-bin/droiddeck-commit 을 올릴 때). 차례는 docs/UPSTREAM.md 맨 위.")
    return 2 if look else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
