#!/usr/bin/env python3
"""확장 목록 도구 (#37, docs/adr/0042, 규격은 docs/extension-spec.md 2장 "목록").

남의 저장소를 읽는 명령. 쓰기 권한도 비밀값도 없는 자리에서 돌린다:
  check      사람이 고친 extensions/index.json 을 본다 (PR). 꼴, 목록 안의 모순, 바탕(--base)에서 달라진 것이 규칙에 맞는지,
             그리고 달라진 항목마다 그 커밋을 받아 묶음 해시·manifest·라이선스가 맞는지. 바탕이 없으면 모든 항목을 본다.
  fetch      공식 목록을 만들 재료를 적는다: 항목마다 그 커밋에서 묶음의 파일 목록과 extension.json 의 글.
             이미 올라가 있는 목록(--previous, 서명을 확인한 것만 준다)에 같은 고정값이 있으면 받지 않는다.
  community  GitHub 토픽 pocketop-extension 의 공개 저장소를 색인해 커뮤니티 목록을 만든다 (결정 85).
그 결과만 받아 다시 보는 명령. 올리는 자리에서 돌리고, 망에도 남의 저장소에도 닿지 않는다:
  build      앱이 받을 공식 목록을 만든다. fetch 가 적은 것 가운데 사람이 고정한 묶음 해시로 확인되는 manifest 만 끼운다.
             서명은 ext-publish.sh 가 한다.
  recheck    community 가 만든 목록의 항목을 규칙대로 다시 본다. 하나라도 틀리면 만들지 않는다.

남의 저장소는 git 으로 내용만 읽고 아무것도 실행하지 않는다. 풀어 놓은 묶음 폴더에서는 git 도 다른 도구도 부르지 않는다:
남의 파일을 설정으로 읽을 수 있다. 묶음은 git 이 커밋에 담은 바이트로 보고, GitHub 이 주는 압축 파일이
그것과 달라질 속성(.gitattributes)이 걸려 있으면 거절한다: 앱은 압축 파일로 받으므로 해시가 어긋난다.

usage: tools/ci/ext-index.py check [--base <git ref>]                 틀린 것이 있으면 1
       tools/ci/ext-index.py fetch --out <재료> [--previous <목록>]
       tools/ci/ext-index.py build --fetched <재료> --out <목록> [--previous <목록>]
       tools/ci/ext-index.py community --out <목록> [--previous <목록>]   env GH_TOKEN 이 있으면 검색에 쓴다
       tools/ci/ext-index.py recheck --made <목록> --out <목록>
시험: tools/ci/ext-index-test.py
"""
import argparse
import contextlib
import hashlib
import importlib.util
import io
import json
import os
import re
import resource
import signal
import subprocess
import sys
import tarfile
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
SOURCE = "extensions/index.json"
SCHEMA = ROOT / "extensions/schema/index-v1.schema.json"
LICENSES = HERE / "osi-licenses.txt"


def sibling(name):
    """이름에 '-' 가 든 옆 도구를 모듈로"""
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location(name.replace("-", "_"), HERE / f"{name}.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


manifest_check = sibling("ext-manifest-check")

MADE = "my."   # 폰에서 만든 확장의 id 앞부분 (ADR-0064). 어느 목록에도 오르지 않는다. 앱의 catalog/Repository.MADE 와 같다
HOME = "https://github.com/gjaku1031/pocketop"   # 메인테이너 확장은 이 저장소의 extensions/ 에 있다 (결정 46)
MAIN = "origin/main"
TOPIC = "pocketop-extension"
REPOSITORY = re.compile(r"https://github\.com/([A-Za-z0-9][A-Za-z0-9-]{0,38})/(?!\.\.?\Z)([A-Za-z0-9._-]{1,100})\Z")   # 앱의 catalog/Repository 와 같다
VERSION_TAG = re.compile(r"refs/tags/v?((?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*))\Z")
PINS = ("id", "repository", "path", "version", "commit", "sha256")
COMMUNITY_KEYS = {*PINS, "tag", "manifest"}
OFFICIAL_BUILTINS = {"search-box"}   # 앱의 AppFeatures.Feature.official 과 같은 것

MAX_SOURCE = 4 << 20
MAX_LIST = 8 << 20          # 올리는 목록 하나. 앱은 16 MiB 까지 받는다 (catalog/GitHubCatalog)
MAX_FETCHED = 64 << 20      # fetch 가 적은 재료
MAX_ARCHIVE = 1 << 30       # 저장소 하나를 푼 크기. 앱이 여기서 멈춘다 (extension/BundleArchive)
MAX_PACK = 512 << 20        # 받는 저장소 하나
MAX_OUTPUT = 32 << 20       # git 이 답하는 글 (파일 목록, 태그 목록)
MAX_BUNDLES = 20            # 커뮤니티 저장소 하나에서 올리는 확장
FETCH_SECONDS = 300
COMMUNITY_FETCH_SECONDS = 60
COMMUNITY_SECONDS = 20 * 60   # 색인 한 번. 워크플로의 시간 한도보다 짧아야 만든 것이라도 올라간다
PAGES = 10                  # 검색 API 는 1000개까지만 준다


class Wrong(Exception):
    """내용이 규칙에 맞지 않는다"""


class Unreachable(Exception):
    """받지 못했다. 내용이 틀린 것인지는 모른다"""


def clean(text):
    """남이 정한 글을 로그에: 줄을 바꾸거나 '::' 로 runner 에 명령하지 못하게"""
    return re.sub(r"[\x00-\x1f\x7f\ud800-\udfff]", "?", str(text)).replace("::", ": :").replace("##[", "## [")


def say(text):
    print(clean(text), flush=True)


# ---------- git ----------
def isolated():
    """돌리는 사람의 git 설정·훅·자격 증명이 끼어들지 않는 환경. 시험은 protocol 만 바꾼다"""
    env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_") and k != "GH_TOKEN"}
    env.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull, GIT_TERMINAL_PROMPT="0", GIT_NO_LAZY_FETCH="1", LC_ALL="C")
    return env


def git(where, *args, seconds=60, limit=None, config=()):
    """git 의 표준 출력. limit 은 git 이 쓰는 파일 하나(받는 저장소, 표준 출력)의 상한이다.

    출력도 파일로 받아 같은 상한에 건다: 같은 폴더를 겹겹이 가리켜 몇 KB 로 수십억 줄의 목록을 내는 저장소를 만들 수 있다
    """
    limit = limit or MAX_OUTPUT
    command = ["git", "-C", str(where)]
    for c in ("core.hooksPath=" + os.devnull, "core.attributesFile=" + os.devnull, *config):
        command += ["-c", c]

    def child():
        resource.setrlimit(resource.RLIMIT_FSIZE, (limit, limit))

    with tempfile.TemporaryFile() as out:
        p = subprocess.Popen(command + list(args), stdout=out, stderr=subprocess.PIPE, stdin=subprocess.DEVNULL,
                             env=isolated(), start_new_session=True, preexec_fn=child)
        try:
            _, error = p.communicate(timeout=seconds)
        except subprocess.TimeoutExpired:
            os.killpg(p.pid, signal.SIGKILL)   # git 이 띄운 받기·풀기 프로세스까지
            p.communicate()
            raise Unreachable(f"git {args[0]}: {seconds}초 안에 끝나지 않음") from None
        if p.returncode == -signal.SIGXFSZ:
            raise Unreachable(f"git {args[0]}: {limit} 바이트보다 큼")
        if p.returncode:
            last = (error.decode("utf-8", "replace").strip().splitlines() or [str(p.returncode)])[-1]
            if "could not read Username" in last:
                last = "그 주소에 공개 저장소가 없음"
            raise Unreachable(f"git {args[0]}: {last}")
        out.seek(0)
        return out.read()


def name_and_owner(repository):
    m = REPOSITORY.match(repository)
    return m.groups() if m else None


class Commit:
    """받아 둔 커밋 하나의 내용"""

    def __init__(self, where, commit):
        self.where, self.commit = where, commit
        self.files = {}   # 경로 → (git 권한, 종류, blob, 크기)
        for line in git(where, "ls-tree", "-r", "-l", "-z", "--full-tree", commit).decode("utf-8", "surrogateescape").split("\0"):
            if line:
                meta, path = line.split("\t", 1)
                mode, kind, blob, size = meta.split()
                self.files[path] = (mode, kind, blob, int(size) if size != "-" else 0)
        unpacked = sum(512 + (size + 511) // 512 * 512 for _, _, _, size in self.files.values())
        if unpacked > MAX_ARCHIVE:
            raise Wrong(f"저장소를 풀면 {unpacked} 바이트: 앱은 {MAX_ARCHIVE} 바이트에서 멈춘다")

    def bundles(self):
        """묶음 폴더들: 맨 위 또는 세 단계 안. 묶음 안에 든 것은 보지 않는다 (규격 2장)"""
        found = sorted((p[:-len(manifest_check.MANIFEST)].rstrip("/") for p in self.files if p.split("/")[-1] == manifest_check.MANIFEST and p.count("/") <= 3),
                       key=lambda p: (p.count("/") + 1 if p else 0, p))
        out = []
        for p in found:
            if not any(o == "" or p.startswith(o + "/") for o in out):
                out.append(p)
        return out

    def unpack(self, path, to):
        """묶음을 폴더에 푼다. git 이 커밋에 담은 바이트와, 압축 파일로 만들었을 때의 바이트가 같은지 함께 본다"""
        prefix = path + "/" if path else ""
        inside = {p[len(prefix):]: f for p, f in self.files.items() if p.startswith(prefix)}
        if not inside:
            raise Wrong(f"그 커밋에 폴더가 없음: {path}")
        bad = []
        for rel, (mode, _, _, _) in inside.items():
            if mode not in ("100644", "100755"):
                bad.append(f"{rel}: 보통 파일이 아님 (git 권한 {mode}: 링크·하위 모듈은 넣을 수 없다)")
            if not all(manifest_check.BUNDLE_NAME.match(part) and part not in (".", "..") for part in rel.split("/")):
                bad.append(f"{rel}: 이름에 쓸 수 있는 글자는 영문·숫자·_ . -")
        size = sum(f[3] for f in inside.values())
        if size > manifest_check.MAX_BUNDLE:
            bad.append(f"{size} 바이트: 묶음은 {manifest_check.MAX_BUNDLE} 바이트까지 (큰 파일은 assets 로)")
        if len(inside) > manifest_check.MAX_FILES:
            bad.append(f"파일 {len(inside)} 개: {manifest_check.MAX_FILES} 개까지")
        if bad:
            raise Wrong("\n".join(bad))

        got = {}
        with tarfile.open(fileobj=io.BytesIO(git(self.where, "archive", "--format=tar", self.commit, "--", path or "."))) as t:
            for member in t:
                if member.isreg() and member.name.startswith(prefix):
                    got[member.name[len(prefix):]] = t.extractfile(member).read()
        for rel, (mode, _, blob, _) in inside.items():
            data = got.get(rel)
            if data is None or hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest() != blob:
                bad.append(f"{rel}: 압축 파일로 받으면 " + ("빠진다" if data is None else "내용이 달라진다") + " (.gitattributes 의 export-ignore·export-subst·text·eol)")
                continue
            if data.startswith(b"version https://git-lfs.github.com/spec/"):
                bad.append(f"{rel}: Git LFS 로 올린 파일은 넣을 수 없다 (큰 파일은 assets 로)")
            file = Path(to) / rel
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_bytes(data)
            file.chmod(0o755 if mode == "100755" else 0o644)
        if bad:
            raise Wrong("\n".join(bad))


def sha256(text):
    return hashlib.sha256(text.encode()).hexdigest()


def inspect(commit, path, schema):
    """(묶음의 파일 목록, extension.json 의 글). 파일 목록의 sha256 이 묶음 해시다. 묶음이 규격에 맞지 않으면 Wrong"""
    with tempfile.TemporaryDirectory() as tmp:
        commit.unpack(path, tmp)
        _, errors = manifest_check.check_bundle(schema, tmp)
        if errors:
            raise Wrong("\n".join(f"{at}: {msg} [{rule}]" for at, rule, msg in errors))
        files, _ = manifest_check.bundle_files(tmp)
        return manifest_check.listing(tmp, files), (Path(tmp) / manifest_check.MANIFEST).read_bytes().decode()


class Forge:
    """확장이 있는 곳. 시험은 임시 폴더의 저장소와 가짜 검색을 준다"""

    def __init__(self, web="https://github.com/", protocol="https", api="https://api.github.com/", home=ROOT):
        self.web, self.api, self.home = web, api, home
        self.config = ("protocol.allow=never", f"protocol.{protocol}.allow=always", "credential.helper=",
                       "http.followRedirects=false")   # 이름이 바뀐 저장소는 새 이름으로 적게 한다: 옛 이름은 남이 가져갈 수 있다

    def address(self, repository):
        return self.web + "/".join(name_and_owner(repository))

    @contextlib.contextmanager
    def fetched(self, repository, commit, seconds=FETCH_SECONDS):
        with tempfile.TemporaryDirectory() as tmp:
            git(tmp, "init", "-q", "--bare")
            git(tmp, "fetch", "-q", "--depth=1", "--no-tags", "--no-recurse-submodules", self.address(repository), commit,
                seconds=seconds, limit=MAX_PACK, config=(*self.config, "fetch.fsckObjects=true"))
            yield Commit(tmp, commit)

    def refs(self, repository, seconds=COMMUNITY_FETCH_SECONDS):
        """{브랜치·태그: 커밋}. 글이 달린 태그는 가리키는 커밋으로"""
        out = {}
        with tempfile.TemporaryDirectory() as tmp:
            listed = git(tmp, "ls-remote", "--heads", "--tags", self.address(repository), seconds=seconds, config=self.config)
        for line in listed.decode("utf-8", "replace").splitlines():
            sha, ref = line.split("\t", 1)
            if ref.endswith("^{}"):
                out[ref[:-3]] = sha   # 태그 자신의 줄 뒤에 온다
            else:
                out[ref] = sha
        return out

    def belongs(self, repository, commit):
        """그 저장소의 브랜치나 태그에서 닿는 커밋인지. GitHub 은 포크에만 있는 커밋도 원래 저장소의 주소로 내준다"""
        if commit in self.refs(repository).values():
            return True
        with tempfile.TemporaryDirectory() as tmp:
            git(tmp, "init", "-q", "--bare")
            # 이력만 받는다 (파일은 빼고)
            git(tmp, "fetch", "-q", "--filter=tree:0", "--no-tags", "--no-recurse-submodules", self.address(repository),
                "+refs/heads/*:refs/heads/*", "+refs/tags/*:refs/tags/*", seconds=FETCH_SECONDS, limit=MAX_PACK, config=self.config)
            try:
                return bool(git(tmp, "for-each-ref", "--count=1", "--contains", commit))
            except Unreachable:   # 이력에 없는 커밋이면 오류다
                return False

    @contextlib.contextmanager
    def official(self, entry):
        """공식 목록의 항목이 가리키는 커밋"""
        repository, commit = entry["repository"], entry["commit"]
        if repository.lower() == HOME.lower():
            try:
                git(self.home, "merge-base", "--is-ancestor", commit, MAIN)
            except Unreachable:
                raise Wrong(f"{commit[:12]} 이(가) {MAIN} 에 없음: 이 저장소의 확장은 main 에 머지된 커밋만 적는다") from None
            yield Commit(self.home, commit)
            return
        if not self.belongs(repository, commit):
            raise Wrong(f"{commit[:12]} 이(가) 그 저장소의 브랜치나 태그에 없음 (포크나 지운 브랜치의 커밋)")
        with self.fetched(repository, commit) as c:
            yield c

    def json(self, url):
        headers = {"Accept": "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28", "User-Agent": "pocketop"}
        if os.environ.get("GH_TOKEN"):
            headers["Authorization"] = "Bearer " + os.environ["GH_TOKEN"]
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=30) as r:
                return json.load(r)
        except (urllib.error.URLError, OSError, ValueError) as e:
            raise Unreachable(f"GitHub 검색: {type(e).__name__} {getattr(e, 'code', '')}".rstrip()) from None

    def topic(self):
        """토픽을 단 공개 저장소의 주소, 별이 많은 차례로"""
        out, total = [], 0
        for page in range(1, PAGES + 1):
            answer = self.json(self.api + "search/repositories?" + urllib.parse.urlencode(
                {"q": f"topic:{TOPIC} is:public", "sort": "stars", "order": "desc", "per_page": 100, "page": page}))
            if answer["incomplete_results"]:
                raise Unreachable("GitHub 검색이 끝까지 찾지 못했다고 답함")   # 빠진 저장소를 목록에서 내리지 않게 이번은 그만둔다
            total = answer["total_count"]
            # 토큰이 이 저장소의 것이라 비공개인 이 저장소가 보일 수 있다
            out += [r["html_url"] for r in answer["items"] if not r["private"]]
            if len(answer["items"]) < 100:
                return out
        say(f"토픽의 저장소 {total} 개 가운데 앞의 {PAGES * 100} 개만 본다")
        return out


# ---------- 라이선스 ----------
# 실행되지 않는 것으로 확인한 항목. 여기 없는 것은 실행되는 것으로 친다: 규격에 항목이 늘어도 말없이 지나가지 않는다
INERT = {"$schema", "apiVersion", "id", "name", "summary", "description", "icon", "author", "homepage", "version", "license", "minAppVersion",
         "platforms", "needs", "capabilities", "permissions", "depends", "conflicts", "widgetLayout", "themes", "settings", "assets", "data"}
INERT_IN = {"themes": {"id", "name", "pocketop"},
            "settings": {"id", "type", "label", "sub", "group", "choices", "default", "min", "max", "step", "maxLength", "pocketop", "desktop"}}


def running(manifest):
    """실행되는 것(스크립트·명령·앱 기능)을 선언한 자리들. 비어 있으면 그림만 든 확장이다. 규격에 맞는 manifest 만 준다"""
    at = [f"/{k}" for k, v in manifest.items() if v and k not in INERT and not k.startswith("x-")]
    # 권한은 실행되는 것이 있어야 쓸 데가 있고, 패키지는 그 자체가 실행되는 것이다
    at += [f"/permissions/{k}" for k, v in manifest["permissions"].items() if v]
    return at + [f"/{group}/{i}/{k}" for group, inert in INERT_IN.items() for i, part in enumerate(manifest.get(group, [])) for k in part if k not in inert]


class Licenses:
    """SPDX 식을 읽어 오픈소스인지 정한다. 셋 가운데 하나다: osi, content (그림·글), 못 씀(Wrong)"""

    def __init__(self, text):
        self.kinds, self.exceptions = {}, set()
        for line in text.splitlines():
            if line and not line.startswith("#"):
                kind, name = line.split()
                if kind == "exception":
                    self.exceptions.add(name)
                else:
                    self.kinds[name] = kind

    def check(self, expression, running):
        """running: 실행되는 것을 선언한 자리들. 없으면 그림·글의 라이선스만으로도 된다"""
        tokens = re.findall(r"[()]|[^\s()]+", expression)
        kind = self._or(tokens)
        if tokens:
            raise Wrong(f"라이선스 {expression}: 식이 아님 ({tokens[0]} 앞까지만 읽힌다)")
        if kind != "osi" and running:
            raise Wrong(f"라이선스 {expression}: 그림·글의 라이선스뿐인데 실행되는 것이 있다 ({', '.join(running[:5])}). "
                        "OSI 가 승인한 라이선스를 함께 적는다 (예: MIT AND CC0-1.0)")

    def _or(self, tokens):
        kinds = [self._and(tokens)]
        while tokens[:1] == ["OR"]:
            tokens.pop(0)
            kinds.append(self._and(tokens))
        return "osi" if "osi" in kinds else "content"   # 받는 사람이 고른다

    def _and(self, tokens):
        kinds = [self._one(tokens)]
        while tokens[:1] == ["AND"]:
            tokens.pop(0)
            kinds.append(self._one(tokens))
        return "osi" if "osi" in kinds else "content"   # 못 쓰는 것이 하나라도 있으면 _one 이 이미 거절했다

    def _one(self, tokens):
        if not tokens:
            raise Wrong("라이선스 식이 도중에 끝남")
        name = tokens.pop(0)
        if name == "(":
            kind = self._or(tokens)
            if tokens[:1] != [")"]:
                raise Wrong("라이선스 식의 괄호가 닫히지 않음")
            tokens.pop(0)
            return kind
        kind = self.kinds.get(name) or self.kinds.get(name.removesuffix("+"))
        if not kind:
            raise Wrong(f"라이선스 {name}: OSI 가 승인한 SPDX 이름이 아님 (GPL-3.0 같은 옛 이름은 GPL-3.0-only 나 GPL-3.0-or-later 로)")
        if tokens[:1] == ["WITH"]:
            tokens.pop(0)
            exception = tokens.pop(0) if tokens else ""
            if exception not in self.exceptions:
                raise Wrong(f"라이선스 예외 {exception}: SPDX 의 이름이 아님")
        return kind


# ---------- 목록 하나만 보고 아는 것 ----------
def key(e):
    return e["id"], e["repository"].lower()


def keys(index):
    """이 목록이 아는 (id, 저장소) 모두: 오른 것, 이어받은 것, 내린 것"""
    out = {key(e) for e in index["extensions"]} | {key(r) for r in index["removed"]}
    return out | {key(r) for e in index["extensions"] for r in e.get("replaces", [])}


def read(path, schema):
    index = manifest_check.load(path, MAX_SOURCE)
    errors = schema.check(index)
    if errors:
        raise Wrong("\n".join(f"{at}: {msg}" for at, msg in errors))
    return index


def contradictions(index):
    errors, listed, taken, gone = [], {}, {}, set()
    for i, e in enumerate(index["extensions"]):
        at = f"/extensions/{i}"
        if e["id"] in {k[0] for k in listed}:
            errors.append(f"{at}/id: {e['id']} 이(가) 두 번")
        owner = name_and_owner(e["repository"])[0].lower()
        if "." in e["id"] and e["id"].split(".")[0] != owner:
            errors.append(f"{at}/id: 점 앞은 저장소의 소유자여야 함 ({owner})")
        if e["id"].startswith(MADE):
            errors.append(f"{at}/id: {MADE} 은(는) 폰에서 만든 확장의 것")
        listed[key(e)] = at
    parts = {e["id"]: e.get("partOf") for e in index["extensions"]}
    shown = {e["id"] for e in index["extensions"] if "component" not in e}
    for i, e in enumerate(index["extensions"]):
        if "partOf" in e and (e["partOf"] not in shown or parts[e["partOf"]]):
            errors.append(f"/extensions/{i}/partOf: {e['partOf']} 은(는) 목록에 줄로 보이는 확장이 아님")
        if "component" in e and ("partOf" in e or "recommended" in e):
            errors.append(f"/extensions/{i}/component: 부품은 사람이 고르지 않으므로 partOf 나 recommended 와 함께 적을 수 없음")
    for i, e in enumerate(index["extensions"]):
        for n, r in enumerate(e.get("replaces", [])):
            at = f"/extensions/{i}/replaces/{n}"
            if key(r) in listed:
                errors.append(f"{at}: 지금 목록에 올라 있는 확장을 이어받을 수 없음")
            if key(r) in taken:
                errors.append(f"{at}: {taken[key(r)]} 도 같은 확장을 이어받음")
            taken[key(r)] = at
    for i, r in enumerate(index["removed"]):
        at = f"/removed/{i}"
        if key(r) in listed:
            errors.append(f"{at}: 목록에도 올라 있음. 앱은 내린 것으로 보인다")
        if key(r) in taken:
            errors.append(f"{at}: {taken[key(r)]} 이(가) 이어받는 확장임. 앱은 내린 것으로 보인다")
        if key(r) in gone:
            errors.append(f"{at}: 두 번 적음")
        gone.add(key(r))
    return errors


def regressions(index, base):
    """바탕에서 이렇게 바뀌면 이미 깐 사람에게 탈이 난다"""
    errors = []
    old = {e["id"]: e for e in base["extensions"]}
    for i, e in enumerate(index["extensions"]):
        o = old.get(e["id"])
        if o and e["sha256"] != o["sha256"] and manifest_check.parse_version(e["version"]) <= manifest_check.parse_version(o["version"]):
            errors.append(f"/extensions/{i}/version: 묶음이 바뀌었는데 판이 {o['version']} 보다 높지 않음. 깐 사람에게 가지 않는다")
    for k in sorted(keys(base) - keys(index)):
        errors.append(f"{k[0]} ({k[1]}) 이(가) 목록에서 사라짐. 깐 사람이 알 수 있게 removed 에 까닭을 적거나, 이어받는 항목의 replaces 에 적는다")
    return errors


def pins(e):
    return tuple(e.get(p, "") for p in PINS)


# ---------- 고정한 커밋을 받아 보기 ----------
class Checker:
    def __init__(self, forge):
        self.forge = forge
        self.schema = manifest_check.Schema(manifest_check.load(manifest_check.SCHEMA))
        self.index_schema = manifest_check.Schema(manifest_check.load(SCHEMA))
        self.licenses = Licenses(LICENSES.read_text(encoding="utf-8"))

    def fetch(self, entry):
        """공식 항목이 가리키는 묶음에서 읽은 것. proven 이 받는 꼴"""
        with self.forge.official(entry) as commit:
            files, manifest = inspect(commit, entry.get("path", ""), self.schema)
        return {"files": files, "manifest": manifest}

    def proven(self, entry, fetched):
        """읽어 온 것에서 manifest 를 꺼낸다. 읽은 쪽을 믿지 않는다: 사람이 고정한 묶음 해시가 파일 목록을,
        파일 목록이 extension.json 의 글을 정하므로 그 둘로 확인한다. 항목과 다른 것이 있으면 Wrong"""
        if not isinstance(fetched, dict) or not all(isinstance(fetched.get(k), str) for k in ("files", "manifest")):
            raise Wrong("받아 둔 묶음이 없음. 그 사이에 목록이 바뀌었으면 그 커밋의 실행이 올린다")
        errors = [] if sha256(fetched["files"]) == entry["sha256"] else [f"묶음의 해시 은(는) {sha256(fetched['files'])}, 목록은 {entry['sha256']}"]
        if not any(f"{sha256(fetched['manifest'])} {x} {manifest_check.MANIFEST}" in fetched["files"].split("\n") for x in "x-"):
            raise Wrong(f"{manifest_check.MANIFEST} 의 글이 묶음의 파일 목록과 다름")
        manifest = manifest_check.parse(fetched["manifest"].encode())
        wrong = manifest_check.check_value(self.schema, manifest)
        if wrong:
            raise Wrong("\n".join(f"{at}: {msg} [{rule}]" for at, rule, msg in wrong))
        errors += [f"묶음의 {what} 은(는) {manifest[what]}, 목록은 {entry[what]}" for what in ("id", "version") if manifest[what] != entry[what]]
        try:
            self.licenses.check(manifest["license"], running(manifest))
        except Wrong as e:
            errors.append(str(e))
        if errors:
            raise Wrong("\n".join(errors))
        return manifest

    def manifest(self, entry):
        return self.proven(entry, self.fetch(entry))

    def community_errors(self, e):
        """커뮤니티 목록의 항목이 틀린 까닭들. 색인하는 쪽과 올리는 쪽이 같이 쓴다"""
        if not isinstance(e, dict) or set(e) | {"path"} != COMMUNITY_KEYS:
            return ["항목의 꼴이 다름"]
        errors = [f"{at}: {msg}" for at, msg in self.index_schema.check(
            {"format": 1, "extensions": [{k: v for k, v in e.items() if k in PINS}], "removed": []})]
        errors += [f"manifest{at}: {msg} [{rule}]" for at, rule, msg in manifest_check.check_value(self.schema, e["manifest"])]
        if errors:
            return errors
        owner = name_and_owner(e["repository"])
        if not owner or e["repository"].lower() == HOME.lower():
            return [f"목록 밖 확장의 저장소가 아님: {e['repository']}"]
        owner = owner[0].lower()
        if "." not in e["id"] or e["id"].split(".")[0] != owner:
            errors.append(f"id 가 {e['id']}: 목록 밖 확장은 {owner}.<이름> 이어야 함")
        if e["id"].startswith(MADE):
            errors.append(f"id 가 {e['id']}: {MADE} 은(는) 폰에서 만든 확장의 것")
        if e["manifest"]["permissions"].get("mcp"):   # 앱도 깔 때 거절한다 (extension/Fit)
            errors.append("permissions/mcp 는 공식 목록의 확장만 적을 수 있음")
        errors += [f"앱의 기능 {b} 은(는) 공식 목록의 확장만 켤 수 있음" for b in sorted(builtins(e["manifest"]) & OFFICIAL_BUILTINS)]
        errors += [f"manifest 의 {k} 이(가) 항목과 다름" for k in ("id", "version") if e["manifest"][k] != e[k]]
        if not isinstance(e["tag"], str) or len(e["tag"]) > 33 or not VERSION_TAG.match("refs/tags/" + e["tag"]):
            errors.append("판 번호 꼴의 태그가 아님")
        return errors


def builtins(m):
    """가리키는 앱 기능의 이름 (앱의 Fit.builtins 와 같은 것)"""
    uses = [t["action"] for t in m.get("tiles", [])] + m.get("settings", [])
    for w in m.get("widgets", []):
        uses += [w["source"], w.get("tap", {})]
    return {u["builtin"] for u in uses if "builtin" in u}


def check(root, base_ref, checker):
    """틀린 것의 수"""
    index = read(root / SOURCE, checker.index_schema)
    empty = {"extensions": [], "removed": []}
    base = empty
    if base_ref:
        if git(root, "ls-tree", base_ref, "--", SOURCE):
            base = json.loads(git(root, "show", f"{base_ref}:{SOURCE}"))
    errors = contradictions(index) + regressions(index, base)
    for e in errors:
        say(f"{SOURCE}: {e}")
    known = {pins(e) for e in base["extensions"]}
    wanted = [e for e in index["extensions"] if pins(e) not in known]
    for e in wanted:
        try:
            checker.manifest(e)
            say(f"ok: {e['id']} {e['version']}  {e['repository']}/tree/{e['commit']}/{e.get('path', '')}".rstrip("/"))
        except (Wrong, Unreachable) as problem:
            errors.append(e["id"])
            for line in str(problem).split("\n"):
                say(f"{e['id']}: {line}")
    say(f"확장 {len(index['extensions'])}, 내린 것 {len(index['removed'])}, 받아 본 것 {len(wanted)}, 틀린 것 {len(errors)}")
    return len(errors)


def write(path, value, limit=None):
    limit = limit or MAX_LIST
    data = json.dumps(value, ensure_ascii=False, separators=(",", ":")).encode() + b"\n"
    if len(data) > limit:
        raise Wrong(f"만든 것이 {len(data)} 바이트: {limit} 바이트까지")
    Path(path).write_bytes(data)


def previous_entries(path):
    return json.loads(Path(path).read_bytes())["extensions"] if path else []


def official(root, previous, checker):
    """(main 의 공식 목록, {이미 올라가 있는 고정값: manifest})"""
    index = read(root / SOURCE, checker.index_schema)
    errors = contradictions(index)
    if errors:
        raise Wrong("\n".join(errors))
    return index, {pins(e): e["manifest"] for e in previous_entries(previous)}


def fetch(root, out, previous, checker):
    index, have = official(root, previous, checker)
    fetched = {}
    for e in index["extensions"]:
        if pins(e) not in have:
            say(f"받음: {e['id']} {e['version']}")
            fetched[e["sha256"]] = checker.fetch(e)
            checker.proven(e, fetched[e["sha256"]])   # 틀린 것은 여기서 멈춘다. 올리는 쪽이 또 본다
    write(out, fetched, MAX_FETCHED)


def build(root, out, previous, source, checker):
    index, have = official(root, previous, checker)
    fetched = manifest_check.load(source, MAX_FETCHED)
    if not isinstance(fetched, dict):
        raise Wrong("fetch 가 적은 것이 아님")
    entries = []
    for e in index["extensions"]:
        try:
            entries.append({**e, "manifest": have.get(pins(e)) or checker.proven(e, fetched.get(e["sha256"]))})
        except (Wrong, manifest_check.Problem) as problem:
            raise Wrong("\n".join(f"{e['id']}: {line}" for line in str(problem).split("\n"))) from None
    write(out, {"format": index["format"], "extensions": entries, "removed": index["removed"]})
    say(f"공식 목록: 확장 {len(entries)}, 내린 것 {len(index['removed'])}")


# ---------- 커뮤니티 색인 ----------
def newest(refs):
    """판 번호 꼴의 태그 가운데 가장 높은 것 (태그 이름, 커밋)"""
    tags = [(manifest_check.parse_version(m.group(1)), ref, sha) for ref, sha in refs.items() for m in [VERSION_TAG.match(ref)] if m and len(m.group(1)) <= 32]
    if not tags:
        raise Wrong("판 번호 꼴의 태그(v1.2.0)가 없음")
    _, ref, commit = max(tags)   # v1.2.0 과 1.2.0 이 다 있으면 v 붙은 것
    return ref[len("refs/tags/"):], commit


def index_repository(repository, tag, commit, checker):
    """저장소 하나의 항목들. 규격에 맞지 않는 묶음은 까닭을 적고 뺀다"""
    out = []
    with checker.forge.fetched(repository, commit, COMMUNITY_FETCH_SECONDS) as c:
        folders = c.bundles()
        if not folders:
            raise Wrong("세 단계 안에 extension.json 이 없음")
        if len(folders) > MAX_BUNDLES:
            say(f"{repository}: 묶음 {len(folders)} 개 가운데 앞의 {MAX_BUNDLES} 개만 본다")
        for path in folders[:MAX_BUNDLES]:
            try:
                files, text = inspect(c, path, checker.schema)
                manifest = manifest_check.parse(text.encode())
                entry = {"id": manifest["id"], "repository": repository, "path": path, "version": manifest["version"],
                         "commit": commit, "sha256": sha256(files), "tag": tag, "manifest": manifest}
                if not path:
                    del entry["path"]
                errors = checker.community_errors(entry)
                if errors:
                    raise Wrong("\n".join(errors))
            except Wrong as e:
                say(f"뺌 {repository} {path or '/'}: " + " / ".join(str(e).split("\n")[:5]))
                continue
            out.append(entry)
    return out


def community(out, previous, checker, clock=time.monotonic):
    forge, end = checker.forge, clock() + COMMUNITY_SECONDS
    known = {}
    for e in previous_entries(previous):
        if not checker.community_errors(e):   # 그 뒤에 규칙이 바뀌어 이제는 맞지 않는 것은 새로 본다
            known.setdefault(e["repository"].lower(), []).append(e)
    repositories = [r for r in forge.topic() if name_and_owner(r) and r.lower() != HOME.lower()]
    # 한 사람이 두 저장소에 같은 id 를 달면 먼저 오른 쪽을 지킨다
    present = {r.lower() for r in repositories}
    holders = {e["id"]: r for r, entries in known.items() if r in present for e in entries}
    chosen, size, waiting, full = {}, 0, 0, 0
    for repository in repositories:
        entries = known.get(repository.lower(), [])
        if clock() >= end:
            waiting += not entries
        else:
            try:
                tag, commit = newest(forge.refs(repository))
                if not entries or (entries[0]["tag"], entries[0]["commit"]) != (tag, commit):
                    entries = index_repository(repository, tag, commit, checker)
            except Wrong as e:
                entries = []
                say(f"뺌 {repository}: {e}")
            except Exception as e:   # 저장소 하나가 무엇을 하든 나머지의 색인은 나간다
                if not isinstance(e, Unreachable):
                    e = f"예상하지 못한 오류 {type(e).__name__}"
                say(f"받지 못해 {'지난번 것을 그대로 둔다' if entries else '뺌'} {repository}: {e}")
        for e in entries:
            if e["id"] in chosen or holders.get(e["id"], repository.lower()) != repository.lower():
                say(f"뺌 {repository}: {e['id']} 은(는) 같은 소유자의 다른 저장소가 먼저 올렸다")
                continue
            length = len(json.dumps(e, ensure_ascii=False).encode()) + 1
            if size + length > MAX_LIST - 1024:
                full += 1
                continue
            size += length
            chosen[e["id"]] = e
    if waiting:
        say(f"시간이 다 되어 보지 못한 저장소 {waiting} 개")
    if full:
        say(f"목록이 가득 차 넣지 못한 확장 {full} 개")
    # 저장소가 검색에 나온 차례(별)는 바뀔 때마다 새 커밋을 만들어 쓰지 않는다
    write(out, {"format": 1, "extensions": [chosen[i] for i in sorted(chosen)]})
    say(f"커뮤니티 목록: 저장소 {len(repositories)}, 확장 {len(chosen)}")


def recheck(made, out, checker):
    """다른 자리에서 만든 커뮤니티 목록. 만든 쪽이 이미 본 규칙이라, 틀린 것이 있으면 고치지 않고 모두 거절한다"""
    # 목록의 겹 셋(목록, 항목들, 항목) 안에 manifest 가 있다
    index = manifest_check.load(made, MAX_LIST, manifest_check.MAX_DEPTH + 3)
    if not isinstance(index, dict) or set(index) != {"format", "extensions"} or index["format"] != 1 or not isinstance(index["extensions"], list):
        raise Wrong("커뮤니티 목록의 꼴이 다름")
    errors, seen = [], set()
    for i, e in enumerate(index["extensions"]):
        wrong = checker.community_errors(e)
        if not wrong and e["id"] in seen:
            wrong = [f"{e['id']} 이(가) 두 번"]
        if not wrong:
            seen.add(e["id"])
        errors += [f"/extensions/{i}: {line}" for line in wrong[:5]]
    if errors:
        raise Wrong("\n".join(errors[:50]))
    write(out, index)
    say(f"커뮤니티 목록을 다시 봄: 확장 {len(seen)}")


def main(argv):
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="command", required=True)
    sub.add_parser("check").add_argument("--base")
    for name, needs in (("fetch", ()), ("build", ("--fetched",)), ("community", ()), ("recheck", ("--made",))):
        s = sub.add_parser(name)
        for option in (*needs, "--out"):
            s.add_argument(option, required=True)
        if name != "recheck":
            s.add_argument("--previous")
    a = p.parse_args(argv)
    checker = Checker(Forge())
    if a.command == "check":
        return 1 if check(ROOT, a.base, checker) else 0
    if a.command == "fetch":
        fetch(ROOT, a.out, a.previous, checker)
    elif a.command == "build":
        build(ROOT, a.out, a.previous, a.fetched, checker)
    elif a.command == "community":
        community(a.out, a.previous, checker)
    else:
        recheck(a.made, a.out, checker)
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except (Wrong, Unreachable, manifest_check.Problem) as e:
        for line in str(e).split("\n"):
            say(f"ext-index: {line}")
        sys.exit(1)
