#!/usr/bin/python3
"""상류가 바뀌었는지 보고, 무엇을 다시 볼지 짚어 준다. 손으로 돌린다 (판을 내기 전마다).

상류마다 (tools/upstream/upstreams.py) 지금 고정한 판에서
  - 새 판이나 새 커밋이 있는지,
  - 그 사이에 우리 패치가 만지는 파일이나 우리가 옮겨 둔 파일이 바뀌었는지, 패치가 새 판에 그대로 얹히는지,
  - 보안 고침이 있는지 (커밋 제목의 낱말과, 공개된 취약점 목록 OSV),
막아 둔 것마다 (docs/UPSTREAM.md 의 표) "지켜볼 것" 이 움직였는지를 적는다.

맨 앞에 사람이 읽을 것만 모은다: 지울 수 있게 된 것, 볼 것. 그 아래는 하나씩의 자세한 글이다.
표시는 다섯이다. `지울 것` 은 상류가 고쳤다(지켜보던 이슈가 고쳐져 닫혔거나, 새 판에 우리 패치의 내용이 이미 있다). 지우기 전에 없앨 조건을 본다.
`볼 것` 은 사람이 읽고 정할 것이 있다, `받지 못함` 은 다시 돌려 본다, `알림` 은 새 것이 있지만 급한 까닭은 찾지 못했다, `그대로` 는 바뀐 것이 없다.
보안 고침을 낱말로 찾으므로 빠뜨릴 수 있다. 새 판이 있으면 그 판의 글도 읽는다.

아무것도 고치지 않고 상류에 글을 남기지 않는다. 받기만 하고, OSV 에는 상류의 이름과 판(커밋)만 묻는다. CI 는 돌리지 않는다: 밖으로 나가기 때문이다.

usage: tools/upstream/watch.py                     모두 본다 (받은 것은 ~/.cache/pocketop/upstream/watch 에 둔다. 모두 200MB 남짓, 처음에는 몇 분)
       tools/upstream/watch.py --only <이름>       상류 하나(upstreams.py 의 key)나 우리 고침 하나(U-번호)만. 여러 번 줄 수 있다
       tools/upstream/watch.py --from <key>=<판>   고정한 판이나 본 판 대신 이 판에서부터 본다 (도구가 보는지 옛 판으로 확인할 때)
       tools/upstream/watch.py --no-fetch          git 이력은 이미 받아 둔 것으로 본다
       tools/upstream/watch.py --cache <폴더>      받아 둘 폴더를 바꾼다
       tools/upstream/watch.py --selftest          밖으로 나가지 않고 목록과 읽는 법만 본다 (CI)
종료 코드: 지울 것이나 볼 것이 있으면 2, 없으면 0, 받지 못한 것이 있으면 1.
"""
import fnmatch
import json
import lzma
import os
import re
import subprocess
import sys
import tempfile
import urllib.error
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "..", ".."))
sys.path.insert(0, HERE)
import ledger  # noqa: E402
from upstreams import JNI, UPSTREAMS  # noqa: E402

MISS, GONE, LOOK, NOTE, SAME = "받지 못함", "지울 것", "볼 것", "알림", "그대로"
WEIGHT = [SAME, NOTE, MISS, LOOK, GONE]
SECURITY = re.compile(r"CVE-\d{4}-\d+|\bsecurity\b|vulnerab|overflow|underflow|out[- ]of[- ]bounds?|\boob\b|use[- ]after[- ]free|\buaf\b|double[- ]free"
                      r"|memory corruption|path traversal|malformed|\bharden|info(rmation)? leak|privilege|\bdisallow\b|bounds check", re.I)
KERNEL = "https://cdn.kernel.org/pub/linux/kernel"
UBUNTU, SNAPSHOT, RELEASE = "https://archive.ubuntu.com/ubuntu", "https://snapshot.ubuntu.com/ubuntu", "resolute"
SHOW = 5


class Unreachable(Exception):
    """상류를 받지 못했다"""


class Report:
    """상류나 고침 하나의 결과. 적은 줄 가운데 가장 무거운 표시가 전체의 표시다"""

    def __init__(self, title):
        self.title, self.mark, self.lines = title, SAME, []
        self.heads = {}     # 표시 → 그 표시로 적은 줄들. 첫 부분이 쓴다

    def say(self, mark, text, details=(), total=None):
        """한 줄과 그 아래 들여 쓰는 줄들. 줄이 많으면 앞의 몇만 적고 나머지는 센다"""
        if WEIGHT.index(mark) > WEIGHT.index(self.mark):
            self.mark = mark
        self.heads.setdefault(mark, []).append(text)
        self.lines.append(("! " if mark in (LOOK, GONE, MISS) else "  ") + text)
        details = list(details)
        self.lines += [f"      {d[:170]}" for d in details[:SHOW]]
        rest = (total or len(details)) - min(len(details), SHOW)
        if rest > 0:
            self.lines.append(f"      … 그 밖에 {rest}개")

    def show(self):
        print(f"[{self.mark}] {self.title}")
        for line in self.lines:
            print(f"  {line}")


def digest(reports):
    """사람이 먼저 읽을 부분의 줄들: 지울 수 있게 된 것, 볼 것, 있으면 받지 못한 것. reports 는 [(이름, Report)]"""
    out = []
    for mark, head in ((GONE, "지울 수 있게 된 것"), (LOOK, "볼 것"), (MISS, "받지 못해 보지 않은 것")):
        # 받지 못한 것은 다른 볼 것이 있어도 적는다
        picked = [(name, report) for name, report in reports if report.mark == mark or mark == MISS in report.heads]
        if mark == MISS and not picked:
            continue
        out.append(f"{head} {len(picked)}개" + ("" if picked else ": 없음"))
        for name, report in picked:
            what = report.title.removeprefix(name).strip()
            heads = report.heads[mark]
            more = f" (그 밖에 {len(heads) - 1}줄)" if len(heads) > 1 else ""
            out.append(f"  {name}  {what[:70]}{'…' if len(what) > 70 else ''}\n      {heads[0][:170]}{more}")
    return out


# ---- 저장소에서 읽기 ----

def read(path):
    with open(os.path.join(ROOT, path), encoding="utf-8", errors="replace") as f:
        return f.read()


def pinned(up, field="pin"):
    """짓는 파일에서 고정한 판을 꺼낸다"""
    path, pattern = up[field]
    m = re.search(pattern, read(path))
    if not m:
        raise ValueError(f"{up['key']}: {path} 에서 고정한 판을 찾지 못함 (upstreams.py 의 {field})")
    return m.group(1)


def our_files():
    """저장소에 든 파일의 경로들"""
    return subprocess.run(["git", "-C", ROOT, "ls-files"], capture_output=True, text=True, check=True).stdout.splitlines()


def patches_of(up, files):
    """이 상류에 얹는 우리 패치를 얹는 차례로"""
    return [f for pattern in up.get("patches", []) for f in sorted(fnmatch.filter(files, pattern))]


def touched(*texts):
    """패치들이 고치는 상류의 파일들. 패치가 새로 만든 파일은 상류에 없으니 뺀다"""
    out, made, old = [], set(), None
    for line in "\n".join(texts).splitlines():
        if line.startswith("--- "):
            old = line[4:].split("\t")[0].strip()
        elif line.startswith("+++ ") and old:
            new = line[4:].split("\t")[0].strip()
            if old == "/dev/null":
                made.add(new.split("/", 1)[1])
            elif new != "/dev/null":
                out.append(new.split("/", 1)[1])
            old = None
    return [f for f in dict.fromkeys(out) if f not in made]


# ---- 판 ----

def numbers(version):
    return tuple(int(n) for n in version.split("."))


def newest(versions, pin, series):
    """(같은 줄기에서 pin 보다 새 판, 줄기를 가리지 않은 가장 새 판). 없으면 None. 숫자와 점만으로 된 판만 본다(후보판은 뺀다)"""
    plain = sorted({v for v in versions if re.fullmatch(r"\d+(\.\d+)*", v)}, key=numbers)
    newer = [v for v in plain if numbers(v) > numbers(pin)]
    same = [v for v in newer if numbers(v)[:series] == numbers(pin)[:series]] if series else newer
    return (same[-1] if same else None), (newer[-1] if newer else None)


def say_versions(report, pin, same, top):
    if same:
        report.say(LOOK, f"새 판 {same} (고정: {pin})")
    if top and top != same:
        report.say(NOTE, f"다른 줄기의 새 판 {top}")


def line_ended(calendar, pin, series):
    """앞으로 낼 판의 일정(CSV)에 이 줄기가 없으면 참. Mesa 는 줄기의 마지막 판을 내면 일정에서 지운다"""
    mine = numbers(pin)[:series]
    planned = {numbers(v)[:series] for v in re.findall(r"\b(\d+(?:\.\d+)+)(?:-rc\d+)?,", calendar)}
    return bool(planned) and mine not in planned


# ---- 밖에서 받기 ----

def fetch(url, data=None):
    request = urllib.request.Request(url, data=data, headers={"User-Agent": "upstream-watch"})
    try:
        with urllib.request.urlopen(request, timeout=90) as r:
            return r.read()
    except (urllib.error.URLError, OSError) as e:
        raise Unreachable(f"{url}: {e}") from e


def osv(query):
    """공개된 취약점 목록에서 {번호: 제목}. 같은 취약점의 다른 이름은 하나로 친다"""
    found, page = {}, None
    while True:
        body = dict(query, page_token=page) if page else query
        answer = json.loads(fetch("https://api.osv.dev/v1/query", json.dumps(body).encode()))
        for v in answer.get("vulns", []):
            names = [v["id"], *v.get("aliases", [])]
            cve = next((n for n in names if n.startswith("CVE-")), v["id"])
            found[cve] = (v.get("summary") or v.get("details", "")).strip().split("\n")[0]
        page = answer.get("next_page_token")
        if not page:
            return found


def say_osv(report, up, query):
    found, judged = osv(query), up.get("judged", {})
    fresh = {k: t for k, t in found.items() if k not in judged}
    if fresh:
        report.say(LOOK, f"고정한 판에 알려진 취약점 {len(fresh)}개 (osv.dev)", [f"{k} {t}" for k, t in sorted(fresh.items(), reverse=True)])
    seen = [k for k in found if k in judged]
    if seen:
        report.say(SAME, f"이미 살핀 취약점 {len(seen)}개 (upstreams.py 의 judged)", [f"{k}: {judged[k]}" for k in seen])


# ---- git ----

class Repo:
    """상류 하나의 이력. 커밋과 폴더만 받고 파일 내용은 볼 때 받는다 (blob:none)"""

    def __init__(self, up, cache):
        self.key, self.url = up["key"], up["url"]
        self.dir = os.path.join(cache, up.get("repo", up["key"]) + ".git")
        if not os.path.isdir(self.dir):
            os.makedirs(self.dir)
            self.git("init", "-q", "--bare", ".")
        for name, value in (("url", self.url), ("promisor", "true"), ("partialclonefilter", "blob:none")):
            self.git("config", f"remote.{self.key}.{name}", value)

    def git(self, *args):
        r = subprocess.run(["git", "-C", self.dir, *args], capture_output=True, text=True, errors="replace")
        if r.returncode:
            raise Unreachable(f"git {' '.join(args)[:120]}: {r.stderr.strip()[:300]}")
        return r.stdout

    def take(self, tags, commits, branch):
        """판의 태그, 커밋, 가지의 끝을 받는다. 커밋은 번호로 찾으므로 이름을 붙이지 않는다"""
        refs = [f"+refs/tags/{t}:{self.tag(t)}" for t in tags] + [f"+{branch}:{self.tip}"]
        self.git("fetch", "-q", "--no-tags", "--filter=blob:none", self.key, *refs, *commits)

    @property
    def tip(self):
        return f"refs/watch/{self.key}/tip"

    def tag(self, name):
        return f"refs/watch/{self.key}/tags/{name}"

    def commit(self, name):
        return self.git("rev-parse", "--verify", name + "^{commit}").strip()

    def versions(self, tag):
        """이미 받아 둔 판의 태그들"""
        prefix = self.tag("")
        names = self.git("for-each-ref", "--format=%(refname)", prefix).split()
        return parse_tags("".join(f"-\trefs/tags/{n[len(prefix):]}\n" for n in names), tag)

    def fork(self, a, b):
        """a 와 b 가 갈라진 커밋. a 가 b 의 조상이면 a 다"""
        return self.git("merge-base", a, b).strip()

    def log(self, a, b, paths=()):
        return self.git("log", "--format=%h %cs %s", "--no-merges", f"{a}..{b}", "--", *paths).strip().splitlines()

    def changed(self, a, b, paths=()):
        return set(self.git("diff", "--name-only", "--no-renames", a, b, "--", *paths).split())


def remote_versions(url, tag):
    """상류의 태그에서 {판: 커밋}"""
    r = subprocess.run(["git", "ls-remote", "--tags", url], capture_output=True, text=True)
    if r.returncode:
        raise Unreachable(f"{url}: {r.stderr.strip()[:300]}")
    return parse_tags(r.stdout, tag)


def parse_tags(text, tag):
    """ls-remote 의 답에서 {판: 커밋}. 이름표가 붙은 태그는 그것이 가리키는 커밋(^{})을 쓴다"""
    pattern = re.compile(re.escape(tag).replace(r"\{\}", r"(\d+(?:\.\d+)*)"))
    out = {}
    for line in text.splitlines():
        sha, ref = line.split("\t")
        name = ref[len("refs/tags/"):]
        m = pattern.fullmatch(name.removesuffix("^{}"))
        if m and (name.endswith("^{}") or m.group(1) not in out):
            out[m.group(1)] = sha
    return out


def applies(repo, commit, patches, back=False):
    """우리 패치를 차례로 얹어(back 이면 걷어) 본다: 안 되는 첫 패치와 까닭, 모두 되면 None"""
    with tempfile.TemporaryDirectory() as tree:
        for f in touched(*map(read, patches)):
            path = os.path.join(tree, f)
            os.makedirs(os.path.dirname(path), exist_ok=True)
            try:
                text = repo.git("show", f"{commit}:{f}")
            except Unreachable:
                return f"{f} 가 새 판에 없음"
            with open(path, "w", encoding="utf-8", errors="replace") as out:
                out.write(text)
        for p in patches:
            with open(os.path.join(ROOT, p), "rb") as body:
                r = subprocess.run(["patch", "-d", tree, "-p1", "-s", "-f", "--no-backup-if-mismatch"] + ["-R"] * back, stdin=body, capture_output=True, text=True)
            if r.returncode:
                return f"{os.path.basename(p)}: {r.stdout.strip().splitlines()[0] if r.stdout.strip() else '얹히지 않음'}"
    return None


def landed(repo, commit, patches):
    """새 판에 내용이 이미 들어 있는 우리 패치들: 거꾸로 걷어 낼 수 있는 것"""
    return [p for p in patches if touched(read(p)) and not applies(repo, commit, [p], back=True)]


def look_git(up, pin, report, run):
    repo, tag, branch = Repo(up, run.cache), up.get("tag"), up.get("branch")
    remote = f"refs/heads/{branch}" if branch else "HEAD"
    same = top = None
    if tag:
        versions = remote_versions(up["url"], tag) if run.online else repo.versions(tag)
        same, top = newest(versions, pin, up.get("series"))
        say_versions(report, pin, same, top)
    new = tag.format(same or top) if top else None
    if run.online:
        repo.take([tag.format(pin)] + ([new] if new else []) if tag else [], [] if tag else [pin], remote)
    fixed, tip = repo.commit(repo.tag(tag.format(pin)) if tag else pin), repo.commit(repo.tip)
    a, b, label = fixed, repo.commit(repo.tag(new)) if new else tip, new or branch or "새 커밋"
    if not tag:
        a = repo.fork(fixed, tip)
        if a != fixed:
            report.say(NOTE, f"고정한 커밋이 {branch or '기본 가지'}에 없음: 갈라진 {a[:8]} 부터 본다")
    scope, patches = up.get("scope", []), patches_of(up, run.files)
    log = repo.log(a, b, scope)
    every = repo.log(a, b) if scope else log
    run.words[up["key"]] = list(dict.fromkeys(repo.log(a, tip, scope) + (log if new else [])))
    if not tag and every:
        report.say(NOTE, f"새 커밋 {len(every)}개" + (f", 우리가 쓰는 폴더에는 {len(log)}개" if scope else "") + f" ({a[:8]} → {b[:8]})", log)
    # 태그가 그대로면 아직 내지 않은 가지의 것이다: 미리 알리기만 한다
    weight = LOOK if new or not tag else NOTE
    changed = repo.changed(a, b)
    for p in patches:
        hit = [f for f in touched(read(p)) if f in changed]
        if hit:
            commits = repo.log(a, b, hit)
            report.say(weight, f"{os.path.basename(p)} 가 만지는 파일이 바뀜 ({label}): {', '.join(hit)}", commits)
    for ours, theirs in up.get("copies", []):
        mine = {theirs + f[len(ours):]: f for f in run.files if f.startswith(ours)}
        hit = sorted(f for f in changed if f in mine)
        if hit:
            edited = [f for f in hit if "Pocketop 이 고친 파일" in read(mine[f])[:600]]
            report.say(LOOK, f"옮겨 둔 파일 {len(hit)}개가 바뀜 (그 가운데 우리가 고친 것 {len(edited)}개)",
                       [("고침  " if f in edited else "그대로 ") + f for f in edited + [f for f in hit if f not in edited]])
    if up.get("apply") and a != b:
        why = applies(repo, b, patches)
        report.say(SAME, f"우리 패치는 {label} 에 " + (f"그대로 얹히지 않음: {why}" if why else "그대로 얹힘"))
        run.landed |= {p: f"{up['key']} 의 {label}" for p in landed(repo, b, patches)}
    security = [c for c in log if SECURITY.search(c)]
    if security:
        report.say(weight, f"보안 낱말이 든 커밋 {len(security)}개 ({label})", security)
    if up.get("osv") is not False:
        say_osv(report, up, {"commit": fixed})
    if up.get("calendar") and run.online and line_ended(fetch(up["calendar"]).decode(), pin, up["series"]):
        report.say(LOOK, f"{'.'.join(map(str, numbers(pin)[:up['series']]))} 줄기가 끝남: 고침은 다음 줄기에만 온다")


def look_packaged(up, pin, report, run):
    """우분투의 꾸러미가 같은 줄기의 가장 새 판보다 얼마나 뒤졌는지. 꾸러미의 판이 그대로여도 상류에는 고침이 쌓인다"""
    package = up["package"]
    u = run.ubuntu()
    shipped = u.now.get(package) or u.then.get(package)
    if not shipped:
        raise Unreachable(f"우분투의 목록에 {package} 가 없음")
    have = run.starts.get(up["key"]) or upstream_version(shipped)
    repo, tag = Repo(up, run.cache), up["tag"]
    versions = remote_versions(up["url"], tag) if run.online else repo.versions(tag)
    same, top = newest(versions, have, up["series"])
    report.say(SAME, f"우분투의 {package} 는 {shipped}")
    if top and top != same:
        report.say(SAME, f"다른 줄기의 새 판 {top}")
    if run.online:
        repo.take([tag.format(v) for v in (have, same) if v], [], f"refs/heads/{up['branch']}")
    a = repo.commit(repo.tag(tag.format(have)))
    # 표의 낱말은 아직 내지 않은 것까지 찾는다: 상류가 고쳤는지를 본다
    run.words[up["key"]] = repo.log(a, repo.commit(repo.tip), up["scope"])
    if same:
        b = repo.commit(repo.tag(tag.format(same)))
        counts = [f"{len(repo.log(a, b, [path]))}개  {path}" for path in up["scope"]]
        report.say(NOTE, f"{same} 까지 우분투에 없는 커밋 {len(repo.log(a, b, up['scope']))}개", counts)
        report.say(SAME, f"제목은: git -C {repo.dir} log --oneline {a[:12]}..{b[:12]} -- {' '.join(up['scope'])}")


def upstream_version(package_version):
    """데비안의 판에서 상류의 판: 26.2.4-1ubuntu1~26.04.1 → 26.2.4"""
    return re.match(r"(?:\d+:)?(\d+(?:\.\d+)*)", package_version).group(1)


# ---- 참고하는 저장소 ----

def reference_news(up, releases, license_id, issues):
    """참고하는 저장소에서 본 데 뒤로 바뀐 것: [(표시, 글, 줄들)]"""
    out, names = [], [r["tag_name"] for r in releases]
    fresh = names[:names.index(up["seen"])] if up["seen"] in names else names
    if fresh:
        out.append((NOTE, f"본 판({up['seen']}) 뒤로 낸 판 {len(fresh)}개", fresh))
    if license_id != up["license"]:
        out.append((LOOK, f"라이선스가 바뀜: {up['license']} → {license_id}", []))
    fresh = [f"#{i['number']} {i['title']}" for i in issues if "pull_request" not in i and i["number"] > up.get("issue", 1 << 30)]
    if fresh:
        out.append((NOTE, f"본 이슈(#{up['issue']}) 뒤로 열린 이슈 {len(fresh)}개", fresh))
    return out


def project_api(url):
    """저장소의 주소에서 (소개의 API, 낸 판의 API, 소개에서 라이선스의 이름을 꺼내는 함수). GitHub 와 GitLab 을 안다"""
    host, path = re.fullmatch(r"https://(github\.com|gitlab\.[^/]+)/(.+)\.git", url).groups()
    if host == "github.com":
        api = f"https://api.github.com/repos/{path}"
        return api, api + "/releases?per_page=30", lambda about: (about["license"] or {}).get("spdx_id")
    api = f"https://{host}/api/v4/projects/{urllib.parse.quote(path, safe='')}"
    return api + "?license=true", api + "/releases?per_page=30", lambda about: (about["license"] or {}).get("key")


def look_reference(up, pin, report, run):
    up = dict(up, seen=pin or up["seen"])
    about, releases, license_of = project_api(up["url"])
    repo = Repo(up, run.cache)
    if run.online:
        repo.take([up["seen"]], [], "HEAD")
    issues = json.loads(fetch(about + "/issues?state=open&per_page=50")) if "issue" in up else []
    run.references[up["key"]] = repo.log(repo.commit(repo.tag(up["seen"])), repo.commit(repo.tip)) + [
        f"#{i['number']} {i['title']}" for i in issues if i["number"] > up.get("issue", 0)]
    for news in reference_news(up, json.loads(fetch(releases)), license_of(json.loads(fetch(about))), issues):
        report.say(*news)


# ---- 태그만, Maven, 안드로이드 SDK ----

def look_tags(up, pin, report, run):
    versions = {v: c for v, c in remote_versions(up["url"], up["tag"]).items() if not re.fullmatch(up.get("skip", ""), v)}
    say_versions(report, pin, *newest(versions, pin, up.get("series")))
    if "branch" in up:
        repo = Repo(up, run.cache)
        if run.online:
            repo.take([up["tag"].format(pin)], [], f"refs/heads/{up['branch']}")
        run.words[up["key"]] = repo.log(repo.commit(repo.tag(up["tag"].format(pin))), repo.commit(repo.tip), up["scope"])
    if "osv" in up:
        say_osv(report, up, {"version": pin, "package": up["osv"]})
    elif pin in versions:
        say_osv(report, up, {"commit": versions[pin]})
    else:
        report.say(NOTE, f"태그 {up['tag'].format(pin)} 가 없어 취약점을 묻지 못함")


def look_maven(up, pin, report, run):
    group, name = up["maven"].split(":")
    meta = fetch(f"https://repo1.maven.org/maven2/{group.replace('.', '/')}/{name}/maven-metadata.xml").decode()
    say_versions(report, pin, *newest(re.findall(r"<version>([^<]+)</version>", meta), pin, up.get("series")))
    say_osv(report, up, {"version": pin, "package": {"ecosystem": "Maven", "name": up["maven"]}})


def look_sdk(up, pin, report, run):
    listed = fetch("https://dl.google.com/android/repository/repository2-3.xml").decode()
    say_versions(report, pin, *newest(re.findall(rf'path="{up["package"]};([0-9.]+)"', listed), pin, up.get("series")))


# ---- 리눅스 커널 ----

def parse_changelog(text):
    """kernel.org 의 ChangeLog 에서 커밋 제목들"""
    return [m.group(1) for m in re.finditer(r"(?ms)^commit [0-9a-f]{40}\n.*?\n\n    ([^\n]+)", text)]


def look_linux(up, pin, report, run):
    releases = json.loads(fetch("https://www.kernel.org/releases.json"))["releases"]
    line = numbers(pin)[:up["series"]]
    mine = [r for r in releases if re.fullmatch(r"[\d.]+", r["version"]) and numbers(r["version"])[:len(line)] == line]
    if not mine or mine[0]["iseol"]:
        report.say(LOOK, f"{'.'.join(map(str, line))} 의 지원이 끝남: 다음 장기 지원판으로 옮긴다")
    longterm = [r["version"] for r in releases if r["moniker"] == "longterm" and numbers(r["version"])[:len(line)] > line]
    if longterm:
        report.say(SAME, f"더 새 장기 지원판: {', '.join(longterm)}")
    new = mine[0]["version"] if mine else pin
    if numbers(new) <= numbers(pin):
        return
    titles, changed, major = [], set(), line[0]
    last = numbers(new)[-1]
    for n in range(numbers(pin)[-1], last):
        stem = ".".join(map(str, line))
        titles += parse_changelog(fetch(f"{KERNEL}/v{major}.x/ChangeLog-{stem}.{n + 1}").decode(errors="replace"))
        diff = lzma.decompress(fetch(f"{KERNEL}/v{major}.x/incr/patch-{stem}.{n}-{n + 1}.xz")).decode(errors="replace")
        changed |= set(re.findall(r"(?m)^diff --git a/(\S+) b/", diff))
    run.words[up["key"]] = titles
    ours = [t for t in titles if re.search(up["subjects"], t)]
    report.say(LOOK, f"새 판 {new} (고정: {pin}). 커밋 {len(titles)}개, 우리 커널에 든 것으로 보이는 것 {len(ours)}개")
    for p in patches_of(up, run.files):
        hit = [f for f in touched(read(p)) if f in changed]
        if hit:
            report.say(LOOK, f"{os.path.basename(p)} 가 만지는 파일이 바뀜: {', '.join(hit)}")
    near = sorted(f for f in changed if f.startswith(tuple(up["scope"])))
    if near:
        report.say(SAME, f"우리가 기대는 폴더에서 바뀐 파일 {len(near)}개", near)
    kernel = {"ecosystem": "Linux", "name": "Kernel"}
    old, left = osv({"version": pin, "package": kernel}), osv({"version": new, "package": kernel})
    fixed = {k: t for k, t in old.items() if k not in left}
    if fixed:
        near = [f"{k} {t}" for k, t in sorted(fixed.items()) if re.search(up["subjects"], t)]
        report.say(LOOK, f"{new} 에서 고쳐지는 취약점 {len(fixed)}개, 우리 커널에 든 것으로 보이는 것 {len(near)}개 (osv.dev)", near)


# ---- 우분투 ----

def newer(a, b):
    """데비안의 판 a 가 b 보다 새것인가"""
    return subprocess.run(["dpkg", "--compare-versions", a, "gt", b]).returncode == 0


def parse_index(text, key, wanted):
    """저장소의 목록에서 {이름: 가장 새 판}. key 는 그 줄기의 이름 칸 (Package)"""
    out = {}
    for block in text.split("\n\n"):
        name = re.search(rf"(?m)^{key}: (\S+)", block)
        if name and name.group(1) in wanted:
            version = re.search(r"(?m)^Version: (\S+)", block).group(1)
            if name.group(1) not in out or newer(version, out[name.group(1)]):
                out[name.group(1)] = version
    return out


class Ubuntu:
    """우분투의 저장소에서 꾸러미의 판을 찾는다. 시험하는 이미지의 날짜(snapshot)와 지금"""

    def __init__(self, date, names, sources):
        then, now, self.fixes = {}, {}, set()
        for pocket in ("", "-updates", "-security"):
            for component in ("main", "universe"):
                for base, into in ((f"{SNAPSHOT}/{date}", then), (UBUNTU, now)):
                    if not pocket and into is now:
                        continue    # 처음 낸 것은 바뀌지 않는다
                    found = self.index(f"{base}/dists/{RELEASE}{pocket}/{component}/binary-arm64/Packages.xz", names)
                    if into is now:
                        found |= {"src:" + n: v for n, v in self.index(f"{base}/dists/{RELEASE}{pocket}/{component}/source/Sources.xz", sources).items()}
                    for name, version in found.items():
                        if name not in into or newer(version, into[name]):
                            into[name] = version
                            if into is now and pocket == "-security":
                                self.fixes.add((name, version))
                        elif into is now and pocket == "-security" and into[name] == version:
                            self.fixes.add((name, version))
        self.then, self.now = then, now

    @staticmethod
    def index(url, names):
        return parse_index(lzma.decompress(fetch(url)).decode(errors="replace"), "Package", names) if names else {}

    def moved(self, name):
        """(그때의 판, 지금의 판, 보안 고침인가). 그대로면 None"""
        then, now = self.then.get(name), self.now.get(name)
        return (then, now, (name, now) in self.fixes) if then and now and newer(now, then) else None


def initrd_sources(text):
    """sources.txt 의 `# 꾸러미 판` 줄들"""
    return dict(re.findall(r"(?m)^# ([a-z0-9][a-z0-9.+-]+) (\S*\d\S*)$", text))


def look_ubuntu(up, pin, report, run):
    base = pinned(up, "base")
    sums = fetch(pinned(up, "base_dir") + "/SHA256SUMS").decode()
    pattern = re.sub(r"26\\\.04(\\\.\d+)?", r"26\\.04(?:\\.\\d+)?", re.escape(base))
    found = sorted(re.findall(pattern, sums), key=lambda f: numbers(re.search(r"26\.04(?:\.\d+)?", f).group()))
    if found and found[-1] != base:
        report.say(LOOK, f"새 바탕 {found[-1]} (고정: {base})")
    u = run.ubuntu(pin)
    for name in up["packages"]:
        moved = u.moved(name)
        if moved:
            report.say(LOOK if moved[2] else NOTE, f"{name}: 시험한 {moved[0]} → {moved[1]}" + (" (보안 고침)" if moved[2] else ""))
        else:
            report.say(SAME, f"{name}: {u.then.get(name, '찾지 못함')} 그대로")
    for name, have in initrd_sources(read(up["sources"])).items():
        now = u.now.get("src:" + name)
        if now and newer(now, have):
            fix = ("src:" + name, now) in u.fixes
            report.say(LOOK if fix else NOTE, f"initrd 의 {name}: {have} → {now}" + (" (보안 고침)" if fix else ""))


# ---- 우리 고침마다 ----

def issue_ended(url):
    """이슈, PR, 병합 요청이 끝났는가: 끝났으면 (어떻게, 상류가 고쳤는가), 열려 있으면 None"""
    api, ended = issue_api(url)
    return ended(json.loads(fetch(api)))


def issue_api(url):
    """주소에서 (물어볼 곳, 그 답에서 issue_ended 의 답을 꺼내는 함수)"""
    m = re.fullmatch(r"https://(gitlab\.[^/]+)/(.+?)/-/(issues|merge_requests)/(\d+)", url)
    if m:
        # GitLab 의 이슈는 왜 닫혔는지 말하지 않는다
        words = {"merged": ("합쳐짐", True), "closed": ("닫힘", False)}
        return f"https://{m[1]}/api/v4/projects/{urllib.parse.quote(m[2], safe='')}/{m[3]}/{m[4]}", lambda got: words.get(got["state"])
    m = re.fullmatch(r"https://bugs\.kde\.org/show_bug\.cgi\?id=(\d+)", url)
    if m:
        def kde(got):
            bug = got["bugs"][0]
            return (f"{bug['status']} {bug['resolution']}", bug["resolution"] == "FIXED") if bug["resolution"] else None
        return f"https://bugs.kde.org/rest/bug/{m[1]}?include_fields=status,resolution", kde
    m = re.fullmatch(r"https://github\.com/([^/]+/[^/]+)/(?:issues|pull)/(\d+)", url)
    if not m:
        raise ValueError(f"이슈의 주소를 읽지 못함: {url}")

    def github(got):
        if got["state"] == "open":
            return None
        if "pull_request" in got:
            return ("합쳐짐", True) if got["pull_request"].get("merged_at") else ("합쳐지지 않고 닫힘", False)
        return "닫힘", got.get("state_reason") == "completed"
    return f"https://api.github.com/repos/{m[1]}/issues/{m[2]}", github


def owners(paths, files):
    """이 파일들이 고친 상류의 key 들: 얹는 패치이거나, 옮겨 둔 폴더 가운데 가장 안쪽의 것"""
    out = []
    for path in paths:
        out += [up["key"] for up in UPSTREAMS if path in patches_of(up, files)]
        inside = [(len(ours), up["key"]) for up in UPSTREAMS for ours, _ in up.get("copies", []) if path.startswith(ours)]
        out += [key for size, key in inside if size == max(inside)[0]]
    return list(dict.fromkeys(out))


def scoped(value):
    """`말:` 과 `참고:` 의 값에서 (찾을 상류의 key, 낱말). 앞에 `key:` 를 적지 않았으면 key 는 None"""
    key, colon, word = value.partition(":")
    return (key, word) if colon and key in {u["key"] for u in UPSTREAMS} else (None, value)


def look_row(row, run):
    """표의 한 줄. `말:` 은 적힌 상류에서, 적지 않았으면 그 고침의 상류에서, 그것도 모르면 모두에서 찾는다. `참고:` 는 참고 저장소에서 찾는다"""
    report = Report(f"{row['id']} {row['무엇을']}"[:150])
    mine = owners(row["files"], run.files)
    for path in row["files"]:
        if path in run.landed:
            report.say(GONE, f"{os.path.basename(path)} 의 내용이 {run.landed[path]} 에 이미 있음")
    for kind, value in row["watch"]:
        if kind in ("말", "참고"):
            names = run.words if kind == "말" else run.references
            one, word = scoped(value)
            if one and one not in names:
                report.say(MISS, f"{one} 을 받지 못해 '{word}' 를 찾지 못함")
            for key in [one] if one else mine if mine and kind == "말" else names:
                found = [line for line in names.get(key, []) if word.lower() in line.lower()]
                if found:
                    report.say(LOOK, f"{key} 의 새 커밋{'이나 이슈' if kind == '참고' else ''}에 '{word}'", found)
        elif kind == "이슈":
            ended = issue_ended(value)
            if ended:
                report.say(GONE if ended[1] else LOOK, f"{ended[0]}: {value}")
        elif kind == "폰":
            report.say(SAME, f"폰의 펌웨어가 바뀌었으면 손으로 본다: {value}")
        else:
            if value not in run.ubuntu().then:
                report.say(LOOK, f"우분투의 목록에 {value} 가 없음: 이름이 바뀌었는지 본다")
            moved = run.ubuntu().moved(value)
            if moved:
                report.say(LOOK, f"꾸러미 {value}: 시험한 {moved[0]} → {moved[1]}")
    if report.mark in (LOOK, GONE):
        report.say(SAME, f"없앨 조건: {row['없앨 조건']}")
    return report


# ---- 돌리기 ----

class Run:
    """한 번 돌리는 동안 나눠 쓰는 것"""

    def __init__(self, cache, online, rows, starts):
        self.cache, self.online, self.starts, self.files = cache, online, starts, our_files()
        self.words = {}         # 상류 → 새 커밋의 제목들. 표의 `말:` 을 여기서 찾는다
        self.references = {}    # 참고 저장소 → 본 데 뒤의 커밋과 이슈의 제목들. `참고:` 를 여기서 찾는다
        self.landed = {}        # 우리 패치 → 그 내용이 이미 든 상류의 새 판
        self.packages = {v for r in rows for k, v in r["watch"] if k == "꾸러미"}
        self._ubuntu = None

    def ubuntu(self, date=None):
        if not self._ubuntu:
            up = next(u for u in UPSTREAMS if u["kind"] == "ubuntu")
            self._ubuntu = Ubuntu(date or pinned(up), self.packages | set(up["packages"]), set(initrd_sources(read(up["sources"]))))
        return self._ubuntu


LOOKS = {"git": look_git, "linux": look_linux, "ubuntu": look_ubuntu, "packaged": look_packaged, "tags": look_tags, "maven": look_maven,
         "sdk": look_sdk, "reference": look_reference}


def watch(cache, online, only, starts):
    rows = ledger.rows(ROOT)
    known = {u["key"] for u in UPSTREAMS} | {r["id"] for r in rows}
    if set(only) - known or set(starts) - known:
        print("모르는 이름:", ", ".join(sorted((set(only) | set(starts)) - known)))
        return 1
    run, reports, by_hand, failed = Run(cache, online, rows, starts), [], [], 0
    picked = [r for r in rows if not only or r["id"] in only]
    # 고침 하나만 볼 때도 그 패치의 상류에서 낱말을 찾아야 한다
    needed = {key for r in picked if only for key in owners(r["files"], run.files) + [scoped(v)[0] for k, v in r["watch"] if k in ("말", "참고")]}
    for up in UPSTREAMS:
        if only and up["key"] not in only and up["key"] not in needed:
            continue
        if up["kind"] == "hand":
            by_hand.append(f"[손으로] {up['name']}\n    받을 곳이 없다. {up['see']} 를 본다")
            continue
        pin = starts.get(up["key"]) or (pinned(up) if "pin" in up else "")
        report = Report(f"{up['name']}  {up['key']} {pin[:16]}".rstrip())
        try:
            LOOKS[up["kind"]](up, pin, report, run)
        except Unreachable as e:
            failed += 1
            report.say(MISS, str(e))
        reports.append((up["key"], report))
    for row in picked:
        try:
            report = look_row(row, run)
        except Unreachable as e:
            failed += 1
            report = Report(row["id"])
            report.say(MISS, str(e))
        reports.append((row["id"], report))
    print("\n".join(digest(reports)))
    print("차례는 docs/UPSTREAM.md 의 '쓰는 법'. 아래는 하나씩의 자세한 글이다.\n")
    print("\n".join(by_hand))
    for _, report in reports:
        report.show()
    return 1 if failed else 2 if any(report.mark in (LOOK, GONE) for _, report in reports) else 0


def selftest():
    bad = []

    def same(name, got, want):
        if got != want:
            bad.append(f"{name}: {got!r} (바라는 것 {want!r})")

    same("같은 줄기와 다른 줄기", newest(["26.2.8", "26.2.10", "26.3.1", "26.3.0-rc1"], "26.2.8", 2), ("26.2.10", "26.3.1"))
    same("새 판 없음", newest(["1.0", "1.1"], "1.1", None), (None, None))
    same("패치가 만지는 파일", touched("글\n--- a/x/y.c\t2026\n+++ b/x/y.c\t2026\n@@\n--- /dev/null\n+++ b/new.c\n"), ["x/y.c"])
    same("패치가 만든 파일", touched("--- /dev/null\n+++ b/new.c\n", "--- a/new.c\n+++ b/new.c\n--- a/old.c\n+++ b/old.c\n"), ["old.c"])
    same("태그", parse_tags("a\trefs/tags/v1.0\nb\trefs/tags/v1.0^{}\nc\trefs/tags/v1.1-rc1\n", "v{}"), {"1.0": "b"})
    log = "commit " + "a" * 40 + "\nAuthor: x\nDate: y\n\n    9p: fix a thing\n    \n    body\n\ncommit " + "b" * 40 + "\nAuthor: x\n\n    mm: other\n"
    same("커널의 ChangeLog", parse_changelog(log), ["9p: fix a thing", "mm: other"])
    same("initrd 의 소스 목록", initrd_sources("# 머리 글\n# busybox 1:1.37.0-7ubuntu1\nabc https://example.com/x\n"), {"busybox": "1:1.37.0-7ubuntu1"})
    for title, hit in (("Fix heap buffer overflow in parser", True), ("venus: fix use-after-free", True), ("docs: update", False)):
        same(f"보안 낱말: {title}", bool(SECURITY.search(title)), hit)

    calendar = "branch,date,release\n26.3,2026-12-30,26.3.4,x,\n,2027-02-24,26.3.8,x,the last\n27.0,2027-01-27,27.0.0-rc1,y\n"
    same("끝난 줄기", [line_ended(calendar, v, 2) for v in ("26.2.8", "26.3.3", "27.0.0")], [True, False, False])
    same("우분투의 판에서 상류의 판", [upstream_version(v) for v in ("26.2.4-1ubuntu1~26.04.1", "4:6.6.7-0ubuntu0.1")], ["26.2.4", "6.6.7"])
    api, ended = issue_api("https://gitlab.freedesktop.org/virgl/virglrenderer/-/merge_requests/12")
    same("병합 요청의 주소", api, "https://gitlab.freedesktop.org/api/v4/projects/virgl%2Fvirglrenderer/merge_requests/12")
    same("병합 요청의 끝", [ended({"state": s}) for s in ("merged", "closed", "opened")], [("합쳐짐", True), ("닫힘", False), None])
    api, ended = issue_api("https://github.com/a/b/pull/3")
    same("PR 의 주소", api, "https://api.github.com/repos/a/b/issues/3")
    answers = [{"state": "open"}, {"state": "closed", "pull_request": {"merged_at": "2027"}}, {"state": "closed", "pull_request": {"merged_at": None}},
               {"state": "closed", "state_reason": "completed"}, {"state": "closed", "state_reason": "not_planned"}]
    same("PR 과 이슈의 끝", [ended(a) and ended(a)[1] for a in answers], [None, True, False, True, False])
    api, ended = issue_api("https://bugs.kde.org/show_bug.cgi?id=7")
    same("KDE 의 결함", [ended({"bugs": [{"status": s, "resolution": r}]}) for s, r in (("CONFIRMED", ""), ("RESOLVED", "FIXED"), ("RESOLVED", "WONTFIX"))],
         [None, ("RESOLVED FIXED", True), ("RESOLVED WONTFIX", False)])
    same("상류를 적은 낱말", [scoped(v) for v in ("mesa:dma-buf", "dma-buf", "없는 것:x")], [("mesa", "dma-buf"), (None, "dma-buf"), (None, "없는 것:x")])

    gone, look, quiet = Report("U-1 가"), Report("나  key 1.0"), Report("다")
    gone.say(LOOK, "낱말")
    gone.say(GONE, "합쳐짐")
    look.say(LOOK, "새 판")
    look.say(LOOK, "취약점")
    quiet.say(NOTE, "새 커밋")
    lost = Report("라")
    lost.say(MISS, "503")
    lost.say(LOOK, "새 판")
    same("첫 부분", digest([("key", look), ("U-1", gone), ("다", quiet)]),
         ["지울 수 있게 된 것 1개", "  U-1  가\n      합쳐짐", "볼 것 1개", "  key  나  key 1.0\n      새 판 (그 밖에 1줄)"])
    same("받지 못한 것", digest([("라", lost)])[1:], ["볼 것 1개", "  라  \n      새 판", "받지 못해 보지 않은 것 1개", "  라  \n      503"])
    same("첫 부분이 빔", digest([]), ["지울 수 있게 된 것 0개: 없음", "볼 것 0개: 없음"])
    seen = {"seen": "v2", "license": "MIT", "issue": 5}
    opened = [{"number": 7, "title": "깨짐"}, {"number": 6, "title": "PR", "pull_request": {}}, {"number": 5, "title": "본 것"}]
    same("참고 저장소의 새 것", reference_news(seen, [{"tag_name": "v3"}, {"tag_name": "v2"}], "GPL-3.0", opened),
         [(NOTE, "본 판(v2) 뒤로 낸 판 1개", ["v3"]), (LOOK, "라이선스가 바뀜: MIT → GPL-3.0", []), (NOTE, "본 이슈(#5) 뒤로 열린 이슈 1개", ["#7 깨짐"])])
    same("GitHub 의 참고 저장소", project_api("https://github.com/a/b.git")[:2], ("https://api.github.com/repos/a/b", "https://api.github.com/repos/a/b/releases?per_page=30"))
    about, releases, license_of = project_api("https://gitlab.com/a/b.git")
    same("GitLab 의 참고 저장소", (about, releases, license_of({"license": {"key": "mit"}})),
         ("https://gitlab.com/api/v4/projects/a%2Fb?license=true", "https://gitlab.com/api/v4/projects/a%2Fb/releases?per_page=30", "mit"))
    same("참고 저장소가 그대로", reference_news(seen, [{"tag_name": "v2"}], "MIT", opened[2:]), [])

    files = our_files()
    references = {u["key"] for u in UPSTREAMS if u["kind"] == "reference"}
    for row in ledger.rows(ROOT):
        for kind, value in row["watch"]:
            if kind == "이슈":
                try:
                    issue_api(value)
                except ValueError as e:
                    bad.append(f"{row['id']}: {e}")
            elif kind in ("말", "참고"):
                key = scoped(value)[0]
                if ":" in value and not key:
                    bad.append(f"{row['id']}: `{kind}:{value}` 의 앞이 upstreams.py 의 key 가 아님")
                elif key and (key in references) != (kind == "참고"):
                    bad.append(f"{row['id']}: `{kind}:{value}` 는 {'참고' if key in references else '말'}: 로 적는다")
    same("옮겨 둔 파일의 상류", owners([JNI + "moonlight-common-c/src/RtpAudioQueue.c"], files), ["moonlight-common-c"])
    keys = [u["key"] for u in UPSTREAMS]
    same("겹친 key", sorted(set(keys)), sorted(keys))
    for up in UPSTREAMS:
        if "pin" not in up:
            continue
        try:
            pinned(up)
        except (OSError, ValueError) as e:
            bad.append(str(e))
        for pattern in up.get("patches", []):
            if not fnmatch.filter(files, pattern):
                bad.append(f"{up['key']}: 맞는 패치가 없음: {pattern}")
        for ours, _ in up.get("copies", []):
            if not any(f.startswith(ours) for f in files):
                bad.append(f"{up['key']}: 옮겨 둔 폴더가 없음: {ours}")
    for p in (f for f in files if f.endswith(".patch")):
        holders = [u["key"] for u in UPSTREAMS if p in patches_of(u, files)]
        if len(holders) != 1:
            bad.append(f"{p}: 어느 상류의 패치인지 upstreams.py 에 하나로 정해져 있지 않음 {holders}")
    for b in bad:
        print(f"selftest 실패: {b}")
    print(f"watch selftest: 상류 {len(UPSTREAMS)}개, " + ("어긋난 것 " + str(len(bad)) + "개" if bad else "맞음"))
    return 1 if bad else 0


def main(argv):
    cache, online, only, starts = os.path.expanduser("~/.cache/pocketop/upstream/watch"), True, [], {}
    args = argv[1:]
    while args:
        a = args.pop(0)
        if a == "--selftest":
            return selftest()
        if a == "--no-fetch":
            online = False
        elif a == "--cache" and args:
            cache = args.pop(0)
        elif a == "--only" and args:
            only.append(args.pop(0))
        elif a == "--from" and args and "=" in args[0]:
            key, _, version = args.pop(0).partition("=")
            starts[key] = version
        else:
            print(__doc__)
            return 1
    return watch(cache, online, only, starts)


if __name__ == "__main__":
    sys.exit(main(sys.argv))
