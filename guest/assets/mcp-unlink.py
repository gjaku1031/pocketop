#!/usr/bin/python3
"""옛 판이 우분투의 Claude Code 설정에 넣은 MCP 서버 항목을 뺀다 (ADR-0070: MCP 서버를 없애고 명령줄 pocketop 하나로).
원본: 저장소 guest/assets/mcp-unlink.py — 우분투에 놓지 않는다. 앱이 python3 -I 의 표준 입력으로 넘겨 돌린다 (android 의 guest/OldMcpEntries).

옛 판(0.6.0 앞)은 개발자 옵션을 켜면 ~/.claude.json 의 mcpServers 에 다리 /usr/local/bin/pocketop-mcp 를 넣었다. 그보다 앞의 안내는
`claude mcp add --scope user deck -- /usr/local/bin/deck-mcp` 이었고, 이름을 바꾼 판이 그 경로를 pocketop-mcp 로 고쳤다.
다리는 이제 없어 그 항목은 Claude Code 를 켤 때마다 실패로 보인다.

빼는 것: 맨 위 mcpServers 와 projects.<폴더>.mcpServers 의 "pocketop"·"deck" 가운데 값이 옛 판이 쓴 꼴 그대로인 것만.
  {"type": "stdio", "command": <다리>, "args": []}   다리 = /usr/local/bin/pocketop-mcp 또는 /usr/local/bin/deck-mcp.
  type 과 args 는 없어도 되고, env 는 비었을 때만 받는다. 다른 열쇠가 있으면 사람이 고친 것으로 본다.
두는 것: 사람이 고친 것(다른 인자·환경 변수·경로·열쇠), 다른 이름의 MCP 서버, 파일의 다른 모든 것.

쓰는 법 (사용자의 설정을 잃지 않게):
  - 뺄 것이 없으면 아무것도 쓰지 않는다 (사본도 만들지 않는다).
  - 고치기 전의 파일을 그대로 홈의 BACKUP 에 한 번 남긴다. 권한은 원본과 같고, 이미 있으면 덮지 않는다.
  - 새 내용은 같은 폴더의 임시 파일에 쓰고 디스크에 내려 쓴(fsync) 뒤 이름을 바꾸고, 폴더도 내려 쓴다: 그 사이 전원이 나가도 옛 파일이나 새 파일이 온전히 남는다.
  - 바꿔 끼우기 바로 앞에 원본이 읽은 뒤로 바뀌었으면(크기·mtime·inode) 그만둔다: Claude Code 가 그새 쓴 것을 덮지 않는다. 앱이 다음 실행에 다시 한다.
  - ~/.claude.json 이 링크면 링크가 가리키는 파일을 바꾸고 링크는 둔다.

usage: python3 -I - < mcp-unlink.py   (HOME 의 .claude.json)
끝 코드: 0 = 뺐거나 뺄 것이 없음, 1 = 쓰지 못했거나 그새 바뀜 (다음에 앱이 뜰 때 다시), 2 = 모르는 꼴이라 손대지 않음
글은 앱 로그로만 간다 (문제 보고에 들 수 있어 폴더 경로·파일 이름은 적지 않는다). 언어는 앱이 넘기는 POCKETOP_LANG 을 따른다.
"""
import json
import os
import sys
import tempfile

HOME = os.path.expanduser("~")
PATH = os.path.join(HOME, ".claude.json")
BACKUP = os.path.join(HOME, "claude.json.before-pocketop-0.6.0")
NAMES = ("pocketop", "deck")
BRIDGES = ("/usr/local/bin/pocketop-mcp", "/usr/local/bin/deck-mcp")
KO = next((v for v in map(os.environ.get, ("POCKETOP_LANG", "LC_ALL", "LC_MESSAGES", "LANG")) if v), "").startswith("ko")


def t(ko, en):
    return ko if KO else en


def say(text):
    print("mcp-unlink: " + text, flush=True)


def why(e):
    """예외의 종류와 errno 만: 글에는 경로가 든다"""
    return type(e).__name__ + ("" if getattr(e, "errno", None) is None else " errno=%d" % e.errno)


def ours(entry):
    """옛 판이 쓴 꼴 그대로인가"""
    if not isinstance(entry, dict) or entry.get("command") not in BRIDGES:
        return False
    if set(entry) - {"type", "command", "args", "env"}:
        return False
    return entry.get("type", "stdio") == "stdio" and entry.get("args", []) == [] and entry.get("env", {}) == {}


def tables(root):
    """(맨 위인가, mcpServers 표) 들: 맨 위와 폴더마다"""
    yield True, root.get("mcpServers")
    projects = root.get("projects")
    if isinstance(projects, dict):
        for p in projects.values():
            if isinstance(p, dict):
                yield False, p.get("mcpServers")


def cut(root):
    """우리 항목을 뺀다 → (뺀 수, 사람이 고쳐 둔 수), 각각 [맨 위, 폴더]"""
    removed, kept = [0, 0], [0, 0]
    for top, servers in tables(root):
        if not isinstance(servers, dict):
            continue
        for name in NAMES:
            if name not in servers:
                continue
            if ours(servers[name]):
                del servers[name]
                removed[0 if top else 1] += 1
            elif isinstance(servers[name], dict) and servers[name].get("command") in BRIDGES:
                kept[0 if top else 1] += 1
    return removed, kept


def stamp(st):
    return st.st_mtime_ns, st.st_size, st.st_ino


def read(real):
    """(원본 바이트, JSON, 읽은 때의 표시). 파일이 없으면 None"""
    try:
        with open(real, "rb") as f:
            st, data = os.fstat(f.fileno()), f.read()
    except FileNotFoundError:
        return None
    return data, json.loads(data.decode("utf-8")), stamp(st)


def dump(root):
    """원래처럼 들여 쓴 글. 외짝 서로게이트("\\ud83d", 잘린 이모지)가 있으면 UTF-8 로 쓸 수 없어 \\u 꼴로 (뜻은 같다)"""
    text = json.dumps(root, ensure_ascii=False, indent=2) + "\n"
    try:
        return text.encode("utf-8")
    except UnicodeEncodeError:
        return (json.dumps(root, ensure_ascii=True, indent=2) + "\n").encode("ascii")


def sync_dir(path):
    fd = os.open(path, os.O_RDONLY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def backup(data, mode):
    """고치기 전의 파일을 한 번 남긴다. 이미 있으면 그대로 (첫 사본이 가장 오래된 것이다)"""
    try:
        fd = os.open(BACKUP, os.O_WRONLY | os.O_CREAT | os.O_EXCL, mode)
    except FileExistsError:
        return
    with os.fdopen(fd, "wb") as f:
        f.write(data)
        f.flush()
        os.fsync(f.fileno())
    os.chmod(BACKUP, mode)
    sync_dir(HOME)


def write(real, data, root, seen):
    """사본 → 임시 파일(fsync) → 그새 바뀌지 않았으면 바꿔 끼우고 폴더 fsync → 썼나"""
    mode = os.stat(real).st_mode & 0o777
    new = dump(root)
    backup(data, mode)
    folder = os.path.dirname(real)
    fd, tmp = tempfile.mkstemp(dir=folder, prefix=".claude.json.")
    try:
        with os.fdopen(fd, "wb") as f:
            f.write(new)
            f.flush()
            os.fsync(f.fileno())
        os.chmod(tmp, mode)
        if stamp(os.stat(real)) != seen:
            return False
        os.replace(tmp, real)
        sync_dir(folder)
        return True
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)


def main():
    real = os.path.realpath(PATH)
    try:
        got = read(real)
    except (OSError, ValueError, RecursionError) as e:   # 빈 파일·깨진 JSON·UTF-8 아님
        say(t("읽지 못해 두었음: ", "could not read, left as is: ") + why(e))
        return 2
    if got is None:
        return 0
    data, root, seen = got
    if not isinstance(root, dict):
        say(t("모르는 꼴이라 두었음", "unknown shape, left as is"))
        return 2
    removed, kept = cut(root)
    if sum(kept):
        say(t("사람이 고친 것이라 둔 항목: 맨 위 %d, 폴더 %d", "left entries changed by hand: top %d, folders %d") % tuple(kept))
    if not sum(removed):
        return 0
    try:
        if not write(real, data, root, seen):
            say(t("읽은 뒤에 파일이 바뀌어 쓰지 않음 (다음에 다시)", "the file changed after reading, not written (will try next time)"))
            return 1
    except OSError as e:
        say(t("쓰지 못함: ", "could not write: ") + why(e))
        return 1
    say(t("뺀 항목: 맨 위 %d, 폴더 %d (고치기 전 사본: ~/%s)", "removed entries: top %d, folders %d (copy from before: ~/%s)")
        % (removed[0], removed[1], os.path.basename(BACKUP)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
