#!/usr/bin/env python3
"""확장 manifest 검사. 규칙의 뜻은 docs/extension-spec.md, 기계가 읽는 꼴은 extensions/schema/extension-v1.schema.json.

세 겹으로 본다.
  1) 파일: UTF-8, 256 KiB 까지, 같은 키가 두 번 나오거나 다시 JSON 으로 쓸 수 없는 값이 있으면 틀림, 32겹까지
  2) 스키마: 이 파일 안의 작은 검사기로 (파이썬 표준 라이브러리만 쓴다 — runner 에 jsonschema 가 없어도 돈다)
  3) 스키마가 못 잡는 규칙 (아래 RULES): 이름·경로가 겹침, 우분투 없이 깔리는 확장의 제한, 설정 기본값 등
묶음 폴더를 주면 manifest 가 가리키는 파일이 있는지·링크가 없는지·크기까지 보고 묶음 해시를 찍는다.
폴더에 있는 파일을 모두 세므로, 커밋의 해시를 내려면 추적하지 않는 파일이 없는 작업 폴더에서 돌린다.
테마의 색 가운데 앱이 바꿔 쓸 것과 잘 안 보이는 것은 "참고" 로 알린다. 틀린 것은 아니다.

여러 확장이 있어야 알 수 있는 것(의존을 풀 수 있는지·순환·두 확장이 같은 파일을 씀)과
기기가 있어야 알 수 있는 것(게스트 파일과 겹침·이미 있는 폴더)은 여기서 보지 않는다: 앱의 확장 엔진이 설치 전에 본다.

usage: tools/ci/ext-manifest-check.py <extension.json | 묶음 폴더> ...   틀린 것이 있으면 1
       tools/ci/ext-manifest-check.py --digest <묶음 폴더>            묶음 해시만 찍는다
       tools/ci/ext-manifest-check.py --selftest                      예제는 통과하고 일부러 틀린 것은 걸리는지
"""
import hashlib
import json
import math
import os
import re
import shutil
import stat
import sys
import tempfile
import unicodedata
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCHEMA = ROOT / "extensions/schema/extension-v1.schema.json"
EXAMPLES = ROOT / "extensions/schema/examples"
INSTALLABLE = ROOT / "extensions/examples"   # 깔 수 있는 예제 확장
SPEC = ROOT / "docs/extension-spec.md"
MANIFEST = "extension.json"

MAX_MANIFEST = 256 * 1024
MAX_DEPTH = 32     # 값이 겹친 깊이. 앱의 JSON 파서는 재귀라 깊으면 앱이 죽는다
MAX_NUMBER = 64    # 수 하나의 글자 수
MAX_BUNDLE = 8 * 1024 * 1024
MAX_FILES = 2000
MAX_ICON = 512     # 아이콘 PNG 의 가로세로 (px)
MAX_IMAGE = 8192   # 그 밖의 그림
BUNDLE_NAME = re.compile(r"[A-Za-z0-9_.-]+\Z")
ASSETS = "assets"

# 스키마가 못 잡는 규칙. 이름은 틀린 예제(invalid.json)의 "rule" 과 오류 글에 쓴다
RULES = {
    "file": "파일을 읽지 못함 (UTF-8·크기·같은 키 두 번·깊이·JSON 으로 쓸 수 없는 값)",
    "schema": "스키마에 맞지 않음",
    "unique-id": "한 목록 안에서 id(자산은 name)가 겹침",
    "self-reference": "depends·conflicts 에 자기 id, 또는 같은 확장이 둘에 다 있음",
    "reserved-id": "pocketop 은 앱의 이름이라 확장 id 로 쓸 수 없음",
    "reserved-name": "확장의 이름은 앱의 이름 Pocketop 으로 시작할 수 없음",
    "no-ubuntu": "needs.ubuntu 가 none 이면 install·uninstall·reload·permissions.apt·permissions.scriptPackages·permissions.files 를 쓸 수 없음",
    "script-packages": "permissions.scriptPackages 는 install 이 있어야 하고 permissions.apt 와 겹칠 수 없음",
    "path-overlap": "선언한 경로가 서로 겹침",
    "reserved-path": "확장이 선언할 수 없는 경로",
    "keep-in-home": "지워도 남는 파일(keep)은 홈(~/) 아래에만 선언할 수 있음",
    "keep-place": "지워도 남는 파일(keep)은 저절로 도는 자리나 남으면 위험한 자리(~/.bashrc, ~/.config/autostart, ~/.ssh 등)에 둘 수 없음",
    "keep-app-version": "keep 을 쓰면 minAppVersion 이 0.4.0 이상이어야 함: 그 앞의 앱은 이 방식을 모른다",
    "setting-default": "설정 항목의 기본값·범위가 맞지 않음",
    "widget-every": "앱 내장 원천(builtin)의 위젯에는 every 를 쓸 수 없음",
    "layout-reference": "테마나 위젯 묶음의 배치가 없는 위젯이나 의존하지 않는 확장을 가리킴",
    "theme-layout": "테마는 막대 배치가 든 파일을 files 에 적을 수 없음: 되돌리면 입힌 뒤에 고친 막대까지 사라진다 (배경화면은 desktop.wallpaper)",
    "desktop-app-version": "설정 항목에 desktop 을 쓰면 minAppVersion 이 0.5.0 이상이어야 함: 그 앞의 앱은 이 항목을 모른다",
    "widgets-app-version": "데스크탑 바탕의 위젯(slot desktop)이나 widgetLayout 을 쓰면 minAppVersion 이 0.5.0 이상이어야 함: 그 앞의 앱은 이것을 모른다",
    "keys-app-version": "설정 종류 keys 를 쓰면 minAppVersion 이 0.5.0 이상이어야 함: 그 앞의 앱은 이 종류를 모른다",
    "mcp-servers-app-version": "permissions.mcp 가 servers 이면 minAppVersion 이 0.5.4 이상이어야 함: 그 앞의 앱은 이 값을 모른다",
    "single-wallpaper": "폰 화면 배경에 묶인 설정 항목은 하나만",
    "script-in-bundle": "스크립트와 아이콘은 받은 자산(assets/)이 아니라 묶음 안의 파일이어야 함",
    "bundle": "묶음 폴더가 규격에 맞지 않음",
}

# 엔진과 앱의 자리, 게스트에 없는 것처럼 다뤄야 하는 자리. 홈은 '~' 로만 쓴다 (/home·/root 로 쓰면 같은 파일이 두 이름을 가진다)
RESERVED = ["/opt/pocketop", "~/.config/pocketop", "~/.local/state/pocketop",
            "/proc", "/sys", "/dev", "/run", "/tmp", "/sdcard", "/storage", "/data", "/mnt", "/home", "/root"]

# KDE 가 막대 배치와 배경화면을 함께 두는 파일
LAYOUT = "~/.config/plasma-org.kde.plasma.desktop-appletsrc"

KEEP_SINCE = (0, 4, 0)   # 파일 방식 keep 을 아는 첫 앱
DESKTOP_SINCE = (0, 5, 0)   # 설정 항목의 desktop 을 아는 첫 앱
WIDGETS_SINCE = (0, 5, 0)   # 바탕의 위젯을 그리고 widgetLayout 을 아는 첫 앱
KEYS_SINCE = (0, 5, 0)      # 설정 종류 keys 를 아는 첫 앱
MCP_SERVERS_SINCE = (0, 5, 4)   # permissions.mcp 의 servers 를 아는 첫 앱 (#210)
# keep 으로 둘 수 없는 자리. 첫 묶음은 앱의 Consent.LOGIN(확인창에 "로그인할 때 자동으로 실행" 으로 보이는 자리)의 홈 안의 것, 둘째는 ManifestRules.KEEP_NEVER 다.
# 한쪽만 고치면 이 도구의 --selftest 나 ManifestReaderTest 가 걸린다 (둘 다 examples/keep-never.json 을 읽는다)
KEEP_NEVER = ["~/.bashrc", "~/.bash_aliases", "~/.bash_profile", "~/.bash_login", "~/.bash_logout", "~/.profile", "~/.zshrc", "~/.zshenv",
              "~/.zprofile", "~/.zlogin", "~/.config/fish", "~/.xprofile", "~/.xsessionrc", "~/.xinitrc", "~/.pam_environment",
              "~/.config/autostart", "~/.config/autostart-scripts", "~/.config/environment.d", "~/.config/plasma-workspace/env",
              "~/.config/plasma-workspace/shutdown", "~/.config/ghostty/config", "~/.config/ghostty/config.ghostty",
              "~/.ssh", "~/.gnupg", "~/.gitconfig", "~/.config/git", "~/.claude", "~/.claude.json", "~/.tmux.conf", "~/.config/tmux",
              "~/.config/systemd", "~/.local/share/dbus-1", "~/.local/share/kwin", "~/.local/share/plasma", "~/.local/lib"]


class Problem(Exception):
    pass


# ---------- 1) 파일 ----------
def load(path, limit=MAX_MANIFEST, depth=MAX_DEPTH):
    return parse(Path(path).read_bytes(), limit, depth)


def parse(raw, limit=MAX_MANIFEST, depth=MAX_DEPTH):
    if len(raw) > limit:
        raise Problem(f"{len(raw)} 바이트: {limit} 바이트까지")
    if raw.startswith(b"\xef\xbb\xbf"):
        raise Problem("BOM 이 있음")
    try:
        text = raw.decode("utf-8")
    except UnicodeDecodeError as e:
        raise Problem(f"UTF-8 이 아님 ({e.start} 번째 바이트)") from None

    def pairs(items):
        seen = {}
        for k, v in items:
            if k in seen:
                raise Problem(f"같은 키가 두 번: {k!r}")
            seen[k] = v
        return seen

    def no_constant(name):
        raise Problem(f"JSON 에 없는 값: {name}")

    def number(kind):
        def read(digits):
            if len(digits) > MAX_NUMBER:
                raise Problem(f"너무 긴 수: {MAX_NUMBER} 글자까지")
            value = kind(digits)
            if math.isinf(value):
                raise Problem(f"너무 큰 수: {digits}")
            return value
        return read

    try:
        value = json.loads(text, object_pairs_hook=pairs, parse_constant=no_constant, parse_int=number(int), parse_float=number(float))
        if deeper(value, depth):
            raise Problem(f"너무 깊게 겹친 값: {depth} 겹까지")
        # 목록이 이 값을 다시 싣는다. 짝이 없는 surrogate("\ud800")와 무한대가 되는 수(1e999)는 읽히지만 쓰면 JSON 이 아니다
        json.dumps(value, ensure_ascii=False, allow_nan=False).encode()
        return value
    except json.JSONDecodeError as e:
        raise Problem(f"JSON 이 아님: {e.msg} ({e.lineno}줄 {e.colno}칸)") from None
    except RecursionError:
        raise Problem("너무 깊게 겹친 값") from None
    except ValueError as e:   # 자릿수가 너무 많은 수도 여기로 온다
        raise Problem(f"JSON 으로 쓸 수 없는 값: {type(e).__name__}") from None


def deeper(value, limit):
    level = [value]
    for _ in range(limit):
        level = [child for v in level if isinstance(v, (dict, list)) for child in (v.values() if isinstance(v, dict) else v)]
        if not level:
            return False
    return any(isinstance(v, (dict, list)) for v in level)


# ---------- 2) 스키마 ----------
# 스키마가 쓰는 키워드는 이것뿐이어야 한다: 앱 쪽 검사기를 손으로 짜도 같은 답이 나오게
KEYWORDS = {"type", "const", "enum", "required", "properties", "patternProperties", "additionalProperties", "propertyNames",
            "minProperties", "maxProperties", "items", "minItems", "maxItems", "uniqueItems", "minLength", "maxLength", "pattern",
            "minimum", "maximum", "oneOf", "anyOf", "$ref"}
ANNOTATIONS = {"$schema", "$id", "$defs", "title", "description"}


def strict_end(pattern):
    """'$' 를 글의 맨 끝으로만: 파이썬(과 Java)의 '$' 는 끝의 줄바꿈 앞에서도 맞는다. 규격은 맨 끝만 뜻한다"""
    out, i, in_class = [], 0, False
    while i < len(pattern):
        c = pattern[i]
        if c == "\\":
            out.append(pattern[i:i + 2])
            i += 2
            continue
        if c == "[":
            in_class = True
        elif c == "]":
            in_class = False
        out.append(r"\Z" if c == "$" and not in_class else c)
        i += 1
    return "".join(out)


class Schema:
    def __init__(self, schema):
        self.root = schema
        self.regex = {}
        self._walk(schema)

    def _walk(self, node):
        """스키마 전체에서 모르는 키워드를 찾는다"""
        if isinstance(node, dict):
            for k, v in node.items():
                if k in ("properties", "patternProperties", "$defs"):
                    for sub in v.values():
                        self._walk(sub)
                elif k in ("const", "enum", "required"):
                    continue
                elif k in KEYWORDS or k in ANNOTATIONS:
                    self._walk(v)
                else:
                    raise Problem(f"스키마에 검사기가 모르는 키워드: {k!r}")
        elif isinstance(node, list):
            for sub in node:
                self._walk(sub)

    def _re(self, pattern):
        if pattern not in self.regex:
            self.regex[pattern] = re.compile(strict_end(pattern))
        return self.regex[pattern]

    def _ref(self, ref):
        if not ref.startswith("#/"):
            raise Problem(f"스키마 밖을 가리키는 $ref: {ref}")
        node = self.root
        for part in ref[2:].split("/"):
            node = node[part]
        return node

    def check(self, value, node=None, at=""):
        """[(자리, 글)] — 비어 있으면 맞음"""
        node = self.root if node is None else node
        if node is True or node == {}:
            return []
        errors = []
        add = lambda msg, where=at: errors.append((where or "/", msg))
        if "$ref" in node:
            errors += self.check(value, self._ref(node["$ref"]), at)
        if "type" in node and not is_type(value, node["type"]):
            add(f"{node['type']} 이어야 함")
            return errors
        if "const" in node and not same(value, node["const"]):
            add(f"{json.dumps(node['const'], ensure_ascii=False)} 이어야 함")
        if "enum" in node and not any(same(value, e) for e in node["enum"]):
            add("고를 수 있는 값: " + ", ".join(json.dumps(e, ensure_ascii=False) for e in node["enum"]))
        if isinstance(value, str):
            if len(value) < node.get("minLength", 0):
                add(f"{node['minLength']} 글자 이상")
            if "maxLength" in node and len(value) > node["maxLength"]:
                add(f"{node['maxLength']} 글자까지 ({len(value)} 글자)")
            if "pattern" in node and not self._re(node["pattern"]).search(value):
                add("꼴이 맞지 않음: " + node.get("description", node["pattern"]))
        if is_type(value, "number"):
            if "minimum" in node and value < node["minimum"]:
                add(f"{node['minimum']} 이상")
            if "maximum" in node and value > node["maximum"]:
                add(f"{node['maximum']} 이하")
        if isinstance(value, list):
            if len(value) < node.get("minItems", 0):
                add(f"{node['minItems']} 개 이상")
            if "maxItems" in node and len(value) > node["maxItems"]:
                add(f"{node['maxItems']} 개까지")
            if node.get("uniqueItems") and any(same(a, b) for i, a in enumerate(value) for b in value[:i]):
                add("같은 값이 두 번")
            if "items" in node:
                for i, item in enumerate(value):
                    errors += self.check(item, node["items"], f"{at}/{i}")
        if isinstance(value, dict):
            for k in node.get("required", []):
                if k not in value:
                    add(f"{k} 이(가) 없음")
            if len(value) < node.get("minProperties", 0):
                add(f"{node['minProperties']} 개 이상의 항목")
            if "maxProperties" in node and len(value) > node["maxProperties"]:
                add(f"{node['maxProperties']} 개까지")
            props, patterns = node.get("properties", {}), node.get("patternProperties", {})
            for k, v in value.items():
                where = f"{at}/{pointer_part(k)}"
                if "propertyNames" in node:
                    errors += [(where, "이름의 " + m) for _, m in self.check(k, node["propertyNames"], where)]
                known = False
                if k in props:
                    known = True
                    errors += self.check(v, props[k], where)
                for pat, sub in patterns.items():
                    if self._re(pat).search(k):
                        known = True
                        errors += self.check(v, sub, where)
                if not known and "additionalProperties" in node:
                    extra = node["additionalProperties"]
                    if extra is False:
                        add("모르는 항목", where)
                    else:
                        errors += self.check(v, extra, where)
        if "anyOf" in node and not any(not self.check(value, sub, at) for sub in node["anyOf"]):
            add("어느 꼴에도 맞지 않음: " + " 또는 ".join("·".join(sub.get("required", ["?"])) + " 이(가) 있어야 함" for sub in node["anyOf"]))
        if "oneOf" in node:
            results = [self.check(value, sub, at) for sub in node["oneOf"]]
            passed = sum(1 for r in results if not r)
            if passed > 1:
                add("여러 꼴에 한꺼번에 맞음")
            elif passed == 0:
                # 가장 가까운 꼴의 오류를 보인다: 무슨 꼴인지 정하는 값(type·mode 등 const)이 맞는 것, 그다음 오류가 적은 것
                best = min(results, key=lambda r: (sum(1 for _, m in r if "이어야 함" in m and '"' in m), len(r)))
                errors += best
        return errors


def is_type(value, name):
    if name == "object":
        return isinstance(value, dict)
    if name == "array":
        return isinstance(value, list)
    if name == "string":
        return isinstance(value, str)
    if name == "boolean":
        return isinstance(value, bool)
    if name == "integer":
        return isinstance(value, int) and not isinstance(value, bool)
    if name == "number":
        return isinstance(value, (int, float)) and not isinstance(value, bool)
    raise Problem(f"스키마에 검사기가 모르는 type: {name}")


def same(a, b):
    """JSON 값이 같은지. 파이썬은 True == 1 이라 종류부터 본다"""
    if isinstance(a, bool) != isinstance(b, bool):
        return False
    if isinstance(a, list) and isinstance(b, list):
        return len(a) == len(b) and all(same(x, y) for x, y in zip(a, b))
    if isinstance(a, dict) and isinstance(b, dict):
        return a.keys() == b.keys() and all(same(a[k], b[k]) for k in a)
    return type(a) is type(b) and a == b


def pointer_part(key):
    return key.replace("~", "~0").replace("/", "~1")


# ---------- 3) 스키마가 못 잡는 규칙 ----------
def covers(a, b):
    """경로 a 가 b 와 같거나 b 를 품는가 (끝의 '/' 는 폴더 표시일 뿐)"""
    a, b = a.rstrip("/"), b.rstrip("/")
    return a == b or b.startswith(a + "/")


def overlap(a, b):
    return covers(a, b) or covers(b, a)


def reserved(path):
    """선언할 수 없는 까닭, 없으면 None"""
    for r in RESERVED:
        if covers(r, path):
            return f"{r} 아래는 선언할 수 없음" + (" (홈은 ~ 로 쓴다)" if r in ("/home", "/root") else "")
        if path.endswith("/") and covers(path, r):
            return f"{r} 을(를) 품는 폴더는 통째로 선언할 수 없음"
    if path.endswith("/") and path.rstrip("/").count("/") < 2 and not path.startswith("~/"):
        return "맨 위 폴더는 통째로 선언할 수 없음"
    return None


def invisible(c):
    """화면에 보이지 않는 글자. 앱의 UntrustedText.invisible 과 같은 모음"""
    n = ord(c)
    return (unicodedata.category(c) in ("Cc", "Cf") or n in (0x034F, 0x115F, 0x1160, 0x17B4, 0x17B5, 0x3164, 0xFFA0)
            or 0x180B <= n <= 0x180D or 0xFE00 <= n <= 0xFE0F or 0xE0000 <= n <= 0xE0FFF)


def starts_with_app_name(text):
    """사람 눈에 앱의 이름으로 시작하는가: 보이지 않는 글자와 앞의 빈칸은 없는 것으로 친다"""
    return "".join(c for c in text if not invisible(c)).lstrip().casefold().startswith("pocketop")


def cross(m):
    """[(자리, 규칙, 글)]. 스키마를 통과한 manifest 에만 부른다"""
    out = []
    add = lambda at, rule, msg: out.append((at, rule, msg))
    me = m["id"]

    for field, key in (("tiles", "id"), ("widgets", "id"), ("themes", "id"), ("settings", "id"),
                       ("services", "id"), ("startup", "id"), ("assets", "name")):
        seen = set()
        for i, item in enumerate(m.get(field, [])):
            if item[key] in seen:
                add(f"/{field}/{i}/{key}", "unique-id", f"{item[key]} 이(가) 두 번")
            seen.add(item[key])

    if me == "pocketop" or me.startswith("pocketop."):
        add("/id", "reserved-id", RULES["reserved-id"])
    for lang, text in m["name"].items():
        if starts_with_app_name(text):
            add(f"/name/{lang}", "reserved-name", RULES["reserved-name"])
    depends = [d["id"] for d in m.get("depends", [])]
    for i, d in enumerate(depends):
        if d == me:
            add(f"/depends/{i}/id", "self-reference", "자기 자신에 의존")
        if d in depends[:i]:
            add(f"/depends/{i}/id", "unique-id", f"{d} 이(가) 두 번")
        if d in m.get("conflicts", []):
            add(f"/depends/{i}/id", "self-reference", f"{d} 에 의존하면서 충돌한다고 적음")
    for i, c in enumerate(m.get("conflicts", [])):
        if c == me:
            add(f"/conflicts/{i}", "self-reference", "자기 자신과 충돌")

    perms = m["permissions"]
    if m["needs"]["ubuntu"] == "none":
        for at, present in (("/install", "install" in m), ("/uninstall", "uninstall" in m), ("/reload", "reload" in m),
                            ("/permissions/apt", bool(perms.get("apt"))), ("/permissions/scriptPackages", bool(perms.get("scriptPackages"))),
                            ("/permissions/files", bool(perms.get("files")))):
            if present:
                add(at, "no-ubuntu", RULES["no-ubuntu"])

    elif perms.get("scriptPackages") and "install" not in m:
        add("/permissions/scriptPackages", "script-packages", "install 스크립트가 없음")
    for i, name in enumerate(perms.get("scriptPackages", [])):
        if name in perms.get("apt", []):
            add(f"/permissions/scriptPackages/{i}", "script-packages", f"{name} 이(가) apt 에도 있음")

    declared = [(f"/permissions/files/{i}/path", f["path"]) for i, f in enumerate(perms.get("files", []))]
    declared += [(f"/data/{i}", p) for i, p in enumerate(m.get("data", []))]
    for t, theme in enumerate(m.get("themes", [])):
        declared += [(f"/themes/{t}/desktop/files/{i}", p) for i, p in enumerate(theme.get("desktop", {}).get("files", []))]
    for i, (at, path) in enumerate(declared):
        why = reserved(path)
        if why:
            add(at, "reserved-path", why)
        if path == LAYOUT and at.startswith("/themes/"):
            add(at, "theme-layout", RULES["theme-layout"])
        for other_at, other in declared[:i]:
            # 두 테마가 같은 파일을 적는 것은 된다: 한 번에 한 테마만 입는다
            if at.startswith("/themes/") and other_at.startswith("/themes/") and at.split("/")[2] != other_at.split("/")[2]:
                continue
            if overlap(path, other):
                add(at, "path-overlap", f"{other_at} 의 {other} 와(과) 겹침")

    for i, f in enumerate(perms.get("files", [])):
        if f.get("mode") == "keep":
            if not f["path"].startswith("~/"):
                add(f"/permissions/files/{i}/path", "keep-in-home", RULES["keep-in-home"])
            elif any(overlap(f["path"], p) for p in KEEP_NEVER):
                add(f"/permissions/files/{i}/path", "keep-place", RULES["keep-place"])
            if tuple(int(n) for n in m["minAppVersion"].split(".")) < KEEP_SINCE:
                add("/minAppVersion", "keep-app-version", RULES["keep-app-version"])

    if perms.get("mcp") == "servers" and tuple(int(n) for n in m["minAppVersion"].split(".")) < MCP_SERVERS_SINCE:
        add("/minAppVersion", "mcp-servers-app-version", RULES["mcp-servers-app-version"])

    wallpapers = 0
    for i, s in enumerate(m.get("settings", [])):
        at = f"/settings/{i}"
        if s["type"] == "choice":
            values = [c["value"] for c in s["choices"]]
            if len(set(values)) != len(values):
                add(f"{at}/choices", "setting-default", "같은 value 가 두 번")
            if s["default"] not in values:
                add(f"{at}/default", "setting-default", f"기본값 {s['default']} 이(가) choices 에 없음")
        elif s["type"] == "number":
            if s["min"] >= s["max"]:
                add(f"{at}/max", "setting-default", "max 는 min 보다 커야 함")
            elif not s["min"] <= s["default"] <= s["max"]:
                add(f"{at}/default", "setting-default", "기본값이 min·max 밖")
            elif (s["default"] - s["min"]) % s.get("step", 1):
                add(f"{at}/default", "setting-default", "기본값이 step 에 맞지 않음")
        elif s["type"] == "text":
            if len(s["default"]) > s.get("maxLength", 256):
                add(f"{at}/default", "setting-default", "기본값이 maxLength 보다 김")
        elif s["type"] == "keys":
            keys = [line.rpartition("=")[0] for line in s["default"].split("\n") if line]
            if len(set(keys)) != len(keys):
                add(f"{at}/default", "setting-default", "같은 키가 두 번")
            if any(not re.match(r"(Shift\+)?F\d|.*(Ctrl|Alt|Meta)\+", k) for k in keys):
                add(f"{at}/default", "setting-default", "Ctrl·Alt·Meta 가 없는 키는 F1~F12 만")
            if tuple(int(n) for n in m["minAppVersion"].split(".")) < KEYS_SINCE:
                add("/minAppVersion", "keys-app-version", RULES["keys-app-version"])
        elif s["type"] == "image":
            images = [c["image"] for c in s.get("choices", [])]
            if len(set(images)) != len(images):
                add(f"{at}/choices", "setting-default", "같은 image 가 두 번")
            if s.get("pocketop") == "wallpaper":
                wallpapers += 1
                if wallpapers > 1:
                    add(f"{at}/pocketop", "single-wallpaper", RULES["single-wallpaper"])
            if "desktop" in s and tuple(int(n) for n in m["minAppVersion"].split(".")) < DESKTOP_SINCE:
                add("/minAppVersion", "desktop-app-version", RULES["desktop-app-version"])

    widgets = {w["id"]: w for w in m.get("widgets", [])}
    for i, w in enumerate(m.get("widgets", [])):
        if "builtin" in w["source"] and "every" in w:
            add(f"/widgets/{i}/every", "widget-every", RULES["widget-every"])
    if ("widgetLayout" in m or any(w["slot"] == "desktop" for w in widgets.values())) and tuple(int(n) for n in m["minAppVersion"].split(".")) < WIDGETS_SINCE:
        add("/minAppVersion", "widgets-app-version", RULES["widgets-app-version"])
    layouts = [("/widgetLayout", m.get("widgetLayout", {}))]
    layouts += [(f"/themes/{t}/pocketop/widgets", theme.get("pocketop", {}).get("widgets", {})) for t, theme in enumerate(m.get("themes", []))]
    for where, places in layouts:
        for slot, order in places.items():
            for i, ref in enumerate(order):
                at = f"{where}/{slot}/{i}"
                owner, _, name = ref.partition("/")
                if owner == me:
                    if name not in widgets:
                        add(at, "layout-reference", f"위젯 {name} 이(가) 없음")
                    elif widgets[name]["slot"] != slot:
                        add(at, "layout-reference", f"위젯 {name} 의 자리는 {widgets[name]['slot']}")
                elif owner != "pocketop" and owner not in depends:
                    add(at, "layout-reference", f"{owner} 에 의존하지 않음 (depends 에 넣는다. optional 이어도 된다)")

    scripts = [("/install", m.get("install")), ("/uninstall", m.get("uninstall")), ("/reload", m.get("reload")), ("/icon", m.get("icon"))]
    scripts += [(f"/tiles/{i}/icon", t["icon"]) for i, t in enumerate(m.get("tiles", []))]
    for t, theme in enumerate(m.get("themes", [])):
        scripts += [(f"/themes/{t}/desktop/{k}", theme.get("desktop", {}).get(k)) for k in ("apply", "revert")]
    for at, path in scripts:
        if path and path.split("/")[0] == ASSETS:
            add(at, "script-in-bundle", RULES["script-in-bundle"])
    return out


def check_manifest(schema, path):
    """(manifest 또는 None, [(자리, 규칙, 글)])"""
    try:
        m = load(path)
    except (Problem, OSError) as e:
        return None, [("/", "file", str(e))]
    errors = check_value(schema, m)
    return (None if any(rule == "schema" for _, rule, _ in errors) else m), errors


def check_value(schema, m):
    """[(자리, 규칙, 글)]. 읽어 둔 manifest 를 본다"""
    return [(at, "schema", msg) for at, msg in schema.check(m)] or cross(m)


# ---------- 테마의 색 (규격 3.7) ----------
# 규칙과 처음 색은 앱의 ui/PocketopColors 와 같다. 한쪽만 고치면 이 도구의 --selftest 나 PocketopColorsTest 가 걸린다 (둘 다 examples/colors.json 을 읽는다)
READABLE, READABLE_ON_BACKGROUND, VISIBLE = 3, 4.5, 2.5
POCKETOP = {"background": "#11111b", "text": "#cdd6f4", "card": "#1e1e2e"}


def rgb(color):
    return tuple(bytes.fromhex(color[1:]))


def contrast(a, b):
    """WCAG 2 의 명암비 1~21"""
    def luminance(c):
        r, g, b = (v / 255 / 12.92 if v / 255 <= 0.04045 else ((v / 255 + 0.055) / 1.055) ** 2.4 for v in c)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    x, y = luminance(a), luminance(b)
    return (max(x, y) + 0.05) / (min(x, y) + 0.05)


def color_notes(colors):
    """테마가 적은 색에서 (앱이 바꿔 쓰는 것, 그대로 쓰지만 잘 안 보이는 것). 둘 다 {이름: 글}"""
    get = lambda name: rgb(colors.get(name, POCKETOP[name]))
    fixed, faint = {}, {}
    back, text, card = get("background"), get("text"), get("card")
    if (c := contrast(text, back)) < READABLE_ON_BACKGROUND:
        fixed["text"] = f"바탕 위에서 읽히지 않아 앱이 흰색이나 검은색으로 바꾼다 (명암비 {c:.2f}, {READABLE_ON_BACKGROUND} 이상)"
        text = max((255, 255, 255), (0, 0, 0), key=lambda ink: contrast(ink, back))
    for name in ("card", "selected", "bar"):
        if name in colors and (c := contrast(text, rgb(colors[name]))) < READABLE:
            does = "칠하지 않는다" if name == "bar" else "다른 색으로 바꾼다"
            fixed[name] = f"그 위의 글이 읽히지 않아 앱이 {does} (명암비 {c:.2f}, {READABLE} 이상)"
    if contrast(text, card) < READABLE:
        card = tuple(round(b * 0.94 + t * 0.06) for b, t in zip(back, text))
    for name in ("warn", "bad", "subtext", "accent", "ok", "special"):
        if name in colors and (c := min(contrast(rgb(colors[name]), on) for on in (card, back))) < VISIBLE:
            if name in ("warn", "bad"):
                fixed[name] = f"알림이 묻혀 앱이 더 잘 보이는 색으로 바꾼다 (타일이나 바탕과의 명암비 {c:.2f}, {VISIBLE} 이상)"
            else:
                faint[name] = f"앱이 그대로 쓰지만 잘 안 보인다 (타일이나 바탕과의 명암비 {c:.2f}, {VISIBLE} 이상이 좋다)"
    return {k: v for k, v in fixed.items() if k in colors}, faint


def notes(m):
    """[(자리, 글)]. 틀린 것은 아니지만 만든 사람이 알아야 하는 것"""
    out = []
    for t, theme in enumerate(m.get("themes", [])):
        for found in color_notes(theme.get("pocketop", {}).get("colors", {})):
            out += [(f"/themes/{t}/pocketop/colors/{name}", text) for name, text in found.items()]
    return out


# ---------- 묶음 ----------
def bundle_files(folder):
    """[(상대 경로, 실행 파일인가)] 와 문제들. 폴더에 있는 그대로 센다: 맨 위의 .git 만 빼고, 추적하지 않는 파일도.

    여기서 git 을 부르지 않는다. 묶음은 남이 정한 파일이라, 그 폴더가 git 의 저장소처럼 생기면 git 이 묶음 안의 config 를
    읽고 거기 적힌 명령을 돌린다 (core.fsmonitor). 다른 도구를 이 폴더에서 부를 때도 같다.
    묶음의 파일에 .gitattributes 로 export-ignore·export-subst·줄 끝 바꾸기를 걸 수 없는 까닭은 규격 2장
    """
    folder = Path(folder)
    problems, files = [], []
    for base, dirs, names in os.walk(folder):
        dirs[:] = sorted(d for d in dirs if not (Path(base) == folder and d == ".git"))
        for d in list(dirs):
            if (Path(base) / d).is_symlink():
                problems.append(f"{(Path(base) / d).relative_to(folder)}: 링크는 넣을 수 없다")
                dirs.remove(d)
        for n in sorted(names):
            p = Path(base) / n
            st = p.lstat()
            rel = p.relative_to(folder).as_posix()
            if rel == ".git":   # worktree 와 하위 모듈에서는 파일이다
                continue
            if not stat.S_ISREG(st.st_mode):
                problems.append(f"{rel}: 보통 파일이 아님 (링크·장치는 넣을 수 없다)")
                continue
            files.append((rel, bool(st.st_mode & 0o100)))
    for rel, _ in files:
        if not all(BUNDLE_NAME.match(part) and part not in (".", "..") for part in rel.split("/")):
            problems.append(f"{rel}: 이름에 쓸 수 있는 글자는 영문·숫자·_ . -")
    return sorted(files, key=lambda f: f[0].encode()), problems


def listing(folder, files):
    """파일마다 '<sha256> <x|-> <경로>\\n' 을 경로의 바이트 순서로 이은 글. 이 글의 sha256 이 묶음 해시다"""
    return "".join(f"{hashlib.sha256((Path(folder) / rel).read_bytes()).hexdigest()} {'x' if executable else '-'} {rel}\n" for rel, executable in files)


def digest(folder, files):
    return hashlib.sha256(listing(folder, files).encode()).hexdigest()


def png_size(path):
    """PNG 머리에서 (가로, 세로). PNG 가 아니면 None. jpg·webp 의 크기는 여기서 보지 않는다 (엔진이 본다)"""
    head = Path(path).read_bytes()[:24]
    if len(head) < 24 or head[:8] != b"\x89PNG\r\n\x1a\n" or head[12:16] != b"IHDR":
        return None
    return int.from_bytes(head[16:20], "big"), int.from_bytes(head[20:24], "big")


def check_bundle(schema, folder):
    """(묶음 해시 또는 None, [(자리, 규칙, 글)])"""
    folder = Path(folder)
    m, errors = check_manifest(schema, folder / MANIFEST)
    files, problems = bundle_files(folder)
    errors += [("/", "bundle", p) for p in problems]
    if problems:
        return None, errors
    have = dict(files)
    if any(rel.split("/")[0] == ASSETS for rel in have):
        errors.append(("/", "bundle", f"{ASSETS}/ 는 받은 자산이 놓이는 자리라 묶음에 둘 수 없음"))
    size = sum((folder / rel).stat().st_size for rel in have)
    if size > MAX_BUNDLE:
        errors.append(("/", "bundle", f"{size} 바이트: 묶음은 {MAX_BUNDLE} 바이트까지 (큰 파일은 assets 로)"))
    if len(have) > MAX_FILES:
        errors.append(("/", "bundle", f"파일 {len(have)} 개: {MAX_FILES} 개까지"))
    if m:
        need = [(f"/{k}", m[k], True) for k in ("install", "uninstall", "reload") if k in m]
        need += [(f"/commands/{i}", f"bin/{c}", True) for i, c in enumerate(m.get("commands", []))]
        icons = [("/icon", m["icon"])] if "icon" in m else []
        icons += [(f"/tiles/{i}/icon", t["icon"]) for i, t in enumerate(m.get("tiles", []))]
        need += [(at, icon, False) for at, icon in icons if not icon.startswith("nf:")]
        for t, theme in enumerate(m.get("themes", [])):
            need += [(f"/themes/{t}/desktop/{k}", theme["desktop"][k], True) for k in ("apply", "revert") if k in theme.get("desktop", {})]
            for part in ("pocketop", "desktop"):
                picture = theme.get(part, {}).get("wallpaper")
                if picture and not picture.startswith("#"):
                    need.append((f"/themes/{t}/{part}/wallpaper", picture, False))
        for s, setting in enumerate(m.get("settings", [])):
            need += [(f"/settings/{s}/choices/{i}/image", c["image"], False) for i, c in enumerate(setting.get("choices", [])) if "image" in c]
        assets = {a["name"] for a in m.get("assets", [])}
        for at, rel, executable in need:
            if rel.split("/")[0] == ASSETS:
                if rel[len(ASSETS) + 1:] not in assets:
                    errors.append((at, "bundle", f"{rel}: assets 에 그 이름이 없음"))
            elif rel not in have:
                errors.append((at, "bundle", f"{rel}: 묶음에 없음"))
            elif executable and not have[rel]:
                errors.append((at, "bundle", f"{rel}: 실행 권한이 없음"))
            elif rel.endswith(".png"):
                limit = MAX_ICON if at.endswith("/icon") else MAX_IMAGE
                size = png_size(folder / rel)
                if size is None:
                    errors.append((at, "bundle", f"{rel}: PNG 가 아님"))
                elif max(size) > limit:
                    errors.append((at, "bundle", f"{rel}: {size[0]}x{size[1]} px, {limit} px 까지"))
    return (None if errors else digest(folder, files)), errors


# ---------- 판 범위 (규격 '의존' 절의 뜻 그대로. 엔진과 같은 표로 시험한다: examples/ranges.json) ----------
def parse_version(text):
    return tuple(int(n) for n in text.split("."))


def satisfies(version, range_):
    v = parse_version(version)
    if range_ == "*":
        return True
    if range_.startswith(">="):
        low, _, high = range_[2:].partition(" <")
        return v >= parse_version(low) and (not high or v < parse_version(high))
    if range_[0] in "^~":
        low = parse_version(range_[1:])
        if range_[0] == "~" or (low[0] == 0 and low[1] > 0):
            high = (low[0], low[1] + 1, 0)
        elif low[0] > 0:
            high = (low[0] + 1, 0, 0)
        else:
            high = (0, 0, low[2] + 1)
        return low <= v < high
    return v == parse_version(range_)


# ---------- 자체 시험 ----------
def resolve(doc, pointer, create=False):
    """JSON 포인터의 (부모, 마지막 칸)"""
    parts = [p.replace("~1", "/").replace("~0", "~") for p in pointer.split("/")[1:]]
    node = doc
    for p in parts[:-1]:
        node = node[int(p)] if isinstance(node, list) else node[p]
    return node, parts[-1]


def patched(base, case):
    doc = json.loads(json.dumps(base))
    for pointer, value in case.get("set", {}).items():
        parent, last = resolve(doc, pointer)
        if isinstance(parent, list):
            parent.append(value) if last == "-" else parent.__setitem__(int(last), value)
        else:
            parent[last] = value
    for pointer in case.get("remove", []):
        parent, last = resolve(doc, pointer)
        del parent[int(last) if isinstance(parent, list) else last]
    return doc


def spec_fields():
    """규격 글의 '최상위 필드' 표에 적힌 이름들. 글이 없으면 None"""
    if not SPEC.is_file():
        return None
    text = SPEC.read_text(encoding="utf-8")
    block = re.search(r"<!-- fields:start -->(.*?)<!-- fields:end -->", text, re.S)
    if not block:
        raise Problem(f"{SPEC.name} 에 최상위 필드 표의 표시(fields:start·end)가 없음")
    return set(re.findall(r"^\| `([A-Za-z_$]+)`", block.group(1), re.M))


def selftest():
    failures = []
    fail = lambda msg: failures.append(msg)
    schema_json = load(SCHEMA)
    schema = Schema(schema_json)

    try:
        import jsonschema
        jsonschema.Draft202012Validator.check_schema(schema_json)
        reference = jsonschema.Draft202012Validator(schema_json)
    except ImportError:
        reference = None

    examples = {}
    for path in sorted(EXAMPLES.glob(f"*/{MANIFEST}")):
        m, errors = check_manifest(schema, path)
        if errors:
            fail(f"예제 {path.parent.name} 이(가) 걸림: {errors}")
            continue
        examples[path.parent.name] = m
        if reference and not reference.is_valid(m):
            fail(f"예제 {path.parent.name}: jsonschema 는 틀리다고 함 ({[e.message for e in reference.iter_errors(m)][:3]})")
    wanted = {"tiles", "widgets", "ssh", "starter-mac", "theme-mac", "game-streaming", "wallpaper"}
    if set(examples) != wanted:
        fail(f"예제가 다름: {sorted(set(examples) ^ wanted)}")

    # 예제가 규격의 갈래를 다 지나가는지: 동작 넷, 위젯 모양 다섯, 파일 방식 셋, 설정 종류 여덟, 우분투 단계 셋
    seen = {"action": set(), "shape": set(), "mode": set(), "setting": set(), "source": set(), "ubuntu": set()}
    for m in examples.values():
        seen["ubuntu"].add(m["needs"]["ubuntu"])
        actions = [t["action"] for t in m.get("tiles", [])] + [w["tap"] for w in m.get("widgets", []) if "tap" in w]
        seen["action"] |= {next(iter(a)) for a in actions}
        seen["shape"] |= {w["shape"] for w in m.get("widgets", [])}
        seen["source"] |= {next(iter(w["source"])) for w in m.get("widgets", [])}
        seen["mode"] |= {f.get("mode", "own") for f in m["permissions"].get("files", [])}
        seen["setting"] |= {s["type"] for s in m.get("settings", [])}
    want = {"action": {"guest", "terminal", "monitor", "builtin"}, "shape": {"text", "bar", "icon", "graph", "chip", "bars", "list"},
            "mode": {"own", "block", "restore"}, "setting": {"toggle", "choice", "number", "text", "image", "keys", "action", "builtin"},
            "source": {"cmd", "builtin"}, "ubuntu": {"none", "base", "desktop"}}
    for k in want:
        if not want[k] <= seen[k]:
            fail(f"예제가 {k} 의 {sorted(want[k] - seen[k])} 을(를) 쓰지 않음")

    cases = load(EXAMPLES / "invalid.json")
    names = [c["name"] for c in cases]
    if len(set(names)) != len(names):
        fail("invalid.json 에 같은 name 이 두 번")
    rules_hit = set()
    for case in cases:
        if case["base"] not in examples:
            fail(f"{case['name']}: 바탕 예제 {case['base']} 이(가) 없음")
            continue
        doc = patched(examples[case["base"]], case)
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / MANIFEST
            path.write_text(json.dumps(doc, ensure_ascii=False), encoding="utf-8")
            _, errors = check_manifest(schema, path)
        hits = [e for e in errors if e[1] == case["rule"] and (e[0] == case["at"] or e[0].startswith(case["at"].rstrip("/") + "/"))]
        if not hits:
            fail(f"{case['name']}: {case['rule']} 이(가) {case['at']} 에서 걸려야 하는데: {errors or '통과함'}")
        others = [e for e in errors if e not in hits and e[1] != case["rule"]]
        if others:
            fail(f"{case['name']}: 다른 규칙도 걸림 (틀린 것은 하나씩): {others}")
        rules_hit.add(case["rule"])
        if reference and not case.get("strictEnd"):
            valid = reference.is_valid(doc)
            if valid != (case["rule"] != "schema"):
                fail(f"{case['name']}: jsonschema 의 답이 다름 (맞다고 함: {valid})")
    missing = set(RULES) - rules_hit - {"file", "bundle"}
    if missing:
        fail(f"틀린 예제가 없는 규칙: {sorted(missing)}")

    never = load(EXAMPLES / "keep-never.json")
    if sorted(never) != sorted(KEEP_NEVER):
        fail(f"keep-never.json 과 KEEP_NEVER 가 다름: {sorted(set(never) ^ set(KEEP_NEVER))}")

    # 테마의 색: 앱과 같은 답인지, 그리고 우리가 내놓는 테마에는 알릴 것이 없는지
    colors = load(EXAMPLES / "colors.json")
    for row in colors:
        got = [sorted(found) for found in color_notes(row["colors"])]
        if got != [sorted(row["fixed"]), sorted(row["faint"])]:
            fail(f"색 '{row['name']}': 바꿀 색·흐린 색이 {row['fixed']}·{row['faint']} 이어야 하는데 {got}")
    for path in sorted(p for d in (EXAMPLES, INSTALLABLE, INSTALLABLE.parent) for p in d.glob(f"*/{MANIFEST}")):
        for at, text in notes(load(path)):
            fail(f"{path.relative_to(ROOT)}: {at}: {text}")

    # 파일 겹: BOM, 같은 키, UTF-8, NaN
    with tempfile.TemporaryDirectory() as tmp:
        good = json.dumps(examples.get("widgets", {}), ensure_ascii=False).encode()
        for name, raw in (("bom", b"\xef\xbb\xbf" + good), ("duplicate-key", b'{"id": "a", "id": "b"}'),
                          ("latin1", good.replace(b"Hello", b"H\xe9llo")), ("nan", b'{"size": NaN}'),
                          ("surrogate", good.replace(b"Hello", b"\\ud800")), ("surrogate-key", good[:-1] + b', "x-\\udc80": 1}'), ("infinite", good[:-1] + b', "x-a": 1e999}'),
                          ("long-number", good[:-1] + b', "x-a": ' + b"9" * (MAX_NUMBER + 1) + b"}"),
                          ("deep", good[:-1] + b', "x-a": ' + b"[" * MAX_DEPTH + b"]" * MAX_DEPTH + b"}"),
                          ("very-deep", good[:-1] + b', "x-a": ' + b"[" * 100000 + b"]" * 100000 + b"}"),
                          ("not-json", b"id: ssh\n"), ("too-big", b'{"x-pad": "' + b"a" * MAX_MANIFEST + b'"}')):
            path = Path(tmp) / f"{name}.json"
            path.write_bytes(raw)
            _, errors = check_manifest(schema, path)
            if [e[1] for e in errors] != ["file"]:
                fail(f"파일 겹 {name}: file 로 걸려야 하는데 {errors}")

        # 상한에 딱 맞는 깊이는 된다 (맨 바깥의 {} 가 한 겹이다)
        path.write_bytes(good[:-1] + b', "x-a": ' + b"[" * (MAX_DEPTH - 1) + b"]" * (MAX_DEPTH - 1) + b"}")
        if check_manifest(schema, path)[1]:
            fail("파일 겹: 상한에 딱 맞는 깊이는 통과해야 함")

    # 묶음: 가리키는 파일·실행 권한·링크·assets 자리, 그리고 해시가 파일 차례·권한에 따라 정해지는지
    with tempfile.TemporaryDirectory() as tmp:
        b = Path(tmp) / "bundle"
        (b / "bin").mkdir(parents=True)
        (b / "icons").mkdir()
        m = json.loads(json.dumps(examples["tiles"]))
        (b / MANIFEST).write_text(json.dumps(m), encoding="utf-8")
        (b / "install.sh").write_text("#!/bin/sh\n")
        (b / "bin/hello-note").write_text("#!/bin/sh\n")
        png = lambda w, h: b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR" + w.to_bytes(4, "big") + h.to_bytes(4, "big")
        (b / "icons/term.png").write_bytes(png(64, 64))
        _, errors = check_bundle(schema, b)
        if sorted(e[0] for e in errors) != ["/commands/0", "/install"] or any("실행 권한" not in e[2] for e in errors):
            fail(f"묶음: 실행 권한 없는 두 파일이 걸려야 하는데 {errors}")
        (b / "install.sh").chmod(0o755)
        (b / "bin/hello-note").chmod(0o755)
        first, errors = check_bundle(schema, b)
        if errors or not first:
            fail(f"묶음: 통과해야 하는데 {errors}")
        want = hashlib.sha256("".join(
            f"{hashlib.sha256((b / rel).read_bytes()).hexdigest()} {flag} {rel}\n"
            for rel, flag in (("bin/hello-note", "x"), (MANIFEST, "-"), ("icons/term.png", "-"), ("install.sh", "x"))).encode()).hexdigest()
        if first != want:
            fail("묶음 해시가 규격의 정의와 다름")
        (b / "install.sh").chmod(0o644)
        (b / "install.sh").chmod(0o755)
        if check_bundle(schema, b)[0] != first:
            fail("묶음 해시가 같은 내용에서 달라짐")
        (b / ".git").mkdir()   # 저장소 맨 위가 묶음인 작업 폴더
        (b / ".git/HEAD").write_text("ref: refs/heads/main\n")
        if check_bundle(schema, b)[0] != first:
            fail("묶음 해시: 맨 위의 .git 폴더는 세지 않아야 함")
        shutil.rmtree(b / ".git")
        (b / ".git").write_text("gitdir: ../elsewhere\n")
        if check_bundle(schema, b)[0] != first:
            fail("묶음 해시: 맨 위의 .git 파일은 세지 않아야 함")
        (b / ".git").unlink()
        (b / "icons/term.png").unlink()
        if [e[0] for e in check_bundle(schema, b)[1]] != ["/tiles/2/icon"]:
            fail("묶음: 없는 아이콘이 걸려야 함")
        (b / "icons/term.png").symlink_to("../install.sh")
        if not any("보통 파일이 아님" in e[2] for e in check_bundle(schema, b)[1]):
            fail("묶음: 링크가 걸려야 함")
        (b / "icons/term.png").unlink()
        (b / "icons/term.png").write_bytes(b"\x89PNG")
        if not any("PNG 가 아님" in e[2] for e in check_bundle(schema, b)[1]):
            fail("묶음: 머리가 잘린 PNG 가 걸려야 함")
        (b / "icons/term.png").write_bytes(png(MAX_ICON, MAX_ICON + 1))
        if not any(f"{MAX_ICON} px 까지" in e[2] for e in check_bundle(schema, b)[1]):
            fail("묶음: 큰 아이콘이 걸려야 함")
        (b / "icons/term.png").write_bytes(png(MAX_ICON, MAX_ICON))
        if check_bundle(schema, b)[1]:
            fail("묶음: 상한에 딱 맞는 아이콘은 통과해야 함")
        (b / ASSETS).mkdir()
        (b / ASSETS / "big.bin").write_bytes(b"0")
        if not any(ASSETS in e[2] for e in check_bundle(schema, b)[1]):
            fail("묶음: assets/ 폴더가 걸려야 함")

    # 깔 수 있는 예제 확장은 묶음째 통과해야 한다
    bundles = sorted(p.parent for p in INSTALLABLE.glob(f"*/{MANIFEST}"))
    if not bundles:
        fail(f"{INSTALLABLE.relative_to(ROOT)} 에 확장이 없음")
    for b in bundles:
        for at, rule, text in check_bundle(schema, b)[1]:
            fail(f"예제 확장 {b.name}: {at} [{rule}] {text}")

    ranges = load(EXAMPLES / "ranges.json")
    for row in ranges:
        if not schema.check(row["range"], schema_json["$defs"]["versionRange"]) == []:
            fail(f"범위 {row['range']} 이(가) 스키마에 안 맞음")
            continue
        for v in row["yes"]:
            if not satisfies(v, row["range"]):
                fail(f"{v} 은(는) {row['range']} 에 맞아야 함")
        for v in row["no"]:
            if satisfies(v, row["range"]):
                fail(f"{v} 은(는) {row['range']} 에 맞지 않아야 함")

    # 항목 이름은 낙타 표기 하나로. 자리 이름이 그대로 항목 이름이 되는 테마의 위젯 배치만 다르다
    slots = set(schema_json["properties"]["widgets"]["items"]["properties"]["slot"]["enum"])

    def names(node):
        if isinstance(node, dict):
            if isinstance(node.get("properties"), dict):
                yield from node["properties"]
            for child in node.values():
                yield from names(child)
        elif isinstance(node, list):
            for child in node:
                yield from names(child)

    odd = sorted({n for n in names(schema_json) if n != "$schema" and n not in slots and not re.fullmatch(r"[a-z][A-Za-z0-9]*", n)})
    if odd:
        fail(f"스키마의 항목 이름이 낙타 표기가 아님: {odd}")

    fields = spec_fields()
    in_schema = set(schema_json["properties"]) - {"$schema"}
    if fields is not None and fields != in_schema:
        fail(f"규격 글의 최상위 필드 표와 스키마가 다름: {sorted(fields ^ in_schema)}")

    for f in failures:
        print("FAIL", f)
    if failures:
        return 1
    print(f"ok: 예제 {len(examples)}, 틀린 예제 {len(cases)}, 판 범위 {len(ranges)} 줄, 색 {len(colors)}"
          + ("" if reference else " (jsonschema 가 없어 견주기는 건너뜀)")
          + ("" if fields is not None else f" ({SPEC.name} 가 없어 필드 표 견주기는 건너뜀)"))
    return 0


def main(argv):
    if argv == ["--selftest"]:
        return selftest()
    if len(argv) == 2 and argv[0] == "--digest":
        files, problems = bundle_files(argv[1])
        for p in problems:
            print(p, file=sys.stderr)
        if problems:
            return 1
        print(digest(argv[1], files))
        return 0
    if not argv or argv[0].startswith("-"):
        print(__doc__, file=sys.stderr)
        return 2
    schema = Schema(load(SCHEMA))
    bad = 0
    for target in argv:
        if os.path.isdir(target):
            value, errors = check_bundle(schema, target)
        else:
            value, errors = check_manifest(schema, target)
        for at, rule, msg in errors:
            print(f"{target}: {at}: {msg} [{rule}]")
        if errors:
            bad += 1
            continue
        for at, msg in notes(load(Path(target) / MANIFEST if os.path.isdir(target) else target)):
            print(f"{target}: {at}: 참고: {msg}")
        if os.path.isdir(target):
            print(f"{target}: ok, 묶음 해시 {value}")
        else:
            print(f"{target}: ok")
    return 1 if bad else 0


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except Problem as e:
        print(f"검사를 하지 못함: {e}", file=sys.stderr)
        sys.exit(2)
