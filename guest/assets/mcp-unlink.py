#!/usr/bin/python3
"""옛 판이 우분투의 Claude Code 설정에 넣은 MCP 서버 항목을 뺀다 (ADR-0070: MCP 서버를 없애고 명령줄 pocketop 하나로).
원본: 저장소 guest/assets/mcp-unlink.py — 우분투에 놓지 않는다. 앱이 python3 의 표준 입력으로 넘겨 돌린다 (android 의 guest/OldMcpEntries).

옛 판(0.6.0 앞)은 개발자 옵션을 켜면 ~/.claude.json 의 mcpServers 에 다리 /usr/local/bin/pocketop-mcp 를 넣었다. 그보다 앞의 안내는
`claude mcp add --scope user deck -- /usr/local/bin/deck-mcp` 이었고, 이름을 바꾼 판이 그 경로를 pocketop-mcp 로 고쳤다.
다리는 이제 없어 그 항목은 Claude Code 를 켤 때마다 실패로 보인다.

빼는 것: 맨 위 mcpServers 와 projects.<폴더>.mcpServers 의 "pocketop"·"deck" 가운데 값이 옛 판이 쓴 꼴 그대로인 것만.
  {"type": "stdio", "command": <다리>, "args": []}   다리 = /usr/local/bin/pocketop-mcp 또는 /usr/local/bin/deck-mcp.
  type 과 args 는 없어도 되고, env 는 비었을 때만 받는다. 다른 열쇠가 있으면 사람이 고친 것으로 본다.
두는 것: 사람이 고친 것(다른 인자·환경 변수·경로·열쇠), 다른 이름의 MCP 서버, 파일의 다른 모든 것.
Claude Code 도 이 파일을 고쳐 쓴다: 읽은 뒤에 바뀌었으면 쓰지 않고 다시 읽는다 (다섯 번까지).

usage: python3 - < mcp-unlink.py   (HOME 의 .claude.json)
끝 코드: 0 = 뺐거나 뺄 것이 없음, 1 = 쓰지 못함 (다음에 앱이 뜰 때 다시), 2 = 모르는 꼴이라 손대지 않음
글은 앱 로그로만 간다 (사람에게 보이지 않는다). 언어는 앱이 넘기는 POCKETOP_LANG 을 따른다.
"""
import json
import os
import sys
import tempfile

PATH = os.path.join(os.path.expanduser("~"), ".claude.json")
NAMES = ("pocketop", "deck")
BRIDGES = ("/usr/local/bin/pocketop-mcp", "/usr/local/bin/deck-mcp")
TRIES = 5
KO = next((v for v in map(os.environ.get, ("POCKETOP_LANG", "LC_ALL", "LC_MESSAGES", "LANG")) if v), "").startswith("ko")


def t(ko, en):
    return ko if KO else en


def say(text):
    print("mcp-unlink: " + text, flush=True)


def ours(entry):
    """옛 판이 쓴 꼴 그대로인가"""
    if not isinstance(entry, dict) or entry.get("command") not in BRIDGES:
        return False
    if set(entry) - {"type", "command", "args", "env"}:
        return False
    return entry.get("type", "stdio") == "stdio" and entry.get("args", []) == [] and entry.get("env", {}) == {}


def tables(root):
    """(어디, mcpServers 표) 들: 맨 위와 폴더마다"""
    yield "mcpServers", root.get("mcpServers")
    projects = root.get("projects")
    if isinstance(projects, dict):
        for folder, p in projects.items():
            if isinstance(p, dict):
                yield "projects[%s].mcpServers" % folder, p.get("mcpServers")


def cut(root):
    """우리 항목을 뺀다 → (뺀 것, 둔 것) 의 이름들"""
    removed, kept = [], []
    for where, servers in tables(root):
        if not isinstance(servers, dict):
            continue
        for name in NAMES:
            if name not in servers:
                continue
            if ours(servers[name]):
                del servers[name]
                removed.append("%s.%s" % (where, name))
            elif isinstance(servers[name], dict) and servers[name].get("command") in BRIDGES:
                kept.append("%s.%s" % (where, name))
    return removed, kept


def read():
    """(JSON, 읽은 때의 표시). 파일이 없으면 (None, None)"""
    try:
        with open(PATH, encoding="utf-8") as f:
            st, text = os.fstat(f.fileno()), f.read()
    except FileNotFoundError:
        return None, None
    return json.loads(text), (st.st_mtime_ns, st.st_size, st.st_ino)


def write(root, seen):
    """읽은 뒤에 다른 프로그램이 고쳤으면 쓰지 않는다 → 썼나. 권한은 원래 파일의 것"""
    real = os.path.realpath(PATH)
    mode = os.stat(real).st_mode & 0o777
    fd, tmp = tempfile.mkstemp(dir=os.path.dirname(real), prefix=".claude.json.")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(root, f, ensure_ascii=False, indent=2)
            f.write("\n")
        os.chmod(tmp, mode)
        st = os.stat(real)
        if (st.st_mtime_ns, st.st_size, st.st_ino) != seen:
            return False
        os.replace(tmp, real)
        return True
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)


def main():
    for _ in range(TRIES):
        try:
            root, seen = read()
        except (OSError, ValueError) as e:
            say(t("읽지 못해 두었음: %s", "could not read, left as is: %s") % e)
            return 2
        if root is None:
            return 0
        if not isinstance(root, dict):
            say(t("모르는 꼴이라 두었음", "unknown shape, left as is"))
            return 2
        removed, kept = cut(root)
        for k in kept:
            say(t("사람이 고친 것이라 두었음: ", "changed by hand, left as is: ") + k)
        if not removed:
            return 0
        try:
            if write(root, seen):
                for r in removed:
                    say(t("뺌: ", "removed: ") + r)
                return 0
        except OSError as e:
            say(t("쓰지 못함: %s", "could not write: %s") % e)
            return 1
    say(t("파일이 계속 바뀌어 쓰지 못함 (다음에 다시)", "the file keeps changing, not written (will try next time)"))
    return 1


if __name__ == "__main__":
    sys.exit(main())
