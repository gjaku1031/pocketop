"""서버 쪽의 일 (#210, ADR-0066): 개발자 옵션이 켜지면 다리를 놓고 서버의 Claude Code 에 넣고, 끄면 뺀다.
원본: Pocketop 저장소 guest/assets/linux/pocketop-mcp-server-setup.py. 게스트의 /usr/local/lib/pocketop/mcp-server-setup.py 에 놓인다.

폰의 우분투에서 pocketop-mcp-link 가 `ssh <서버> python3 -` 의 표준 입력으로 보낸다 (끝에 main(할 일, 다리의 글)을 붙인다).
서버에는 python3 만 있으면 된다 (3.5 부터). 마지막 줄 "@pocketop-mcp <결과> <홈>" 을 낸다.
~/.claude.json 은 Claude Code 의 상태 파일이기도 하다: 읽은 뒤 바뀌었으면 쓰지 않고, 우리가 넣은 항목(command 가 우리 다리)만 빼고, 같은 이름으로 사람이 넣은 것은 그대로 둔다."""
import json
import os
import stat
import sys
import tempfile

HOME = os.path.expanduser("~")
DIR = os.path.join(HOME, ".pocketop")
BRIDGE = os.path.join(DIR, "mcp-bridge")
SOCK = os.path.join(DIR, "mcp.sock")
CLAUDE = os.path.join(HOME, ".claude.json")
NAME = "pocketop"


def answer(word):
    sys.stdout.write("@pocketop-mcp %s %s\n" % (word, HOME))


def own_dir():
    """0700 폴더. 링크나 남의 폴더면 쓰지 않는다"""
    try:
        os.mkdir(DIR, 0o700)
    except FileExistsError:
        pass
    st = os.lstat(DIR)
    if not stat.S_ISDIR(st.st_mode) or st.st_uid != os.getuid():
        raise OSError("~/.pocketop is not our directory")
    os.chmod(DIR, 0o700)


def drop_socket():
    """지난 연결이 남긴 소켓: 있으면 새 포워딩이 자리를 얻지 못한다 (서버의 StreamLocalBindUnlink 에 기대지 않는다)"""
    try:
        if stat.S_ISSOCK(os.lstat(SOCK).st_mode):
            os.unlink(SOCK)
    except FileNotFoundError:
        pass


def load():
    try:
        with open(CLAUDE, encoding="utf-8") as f:
            st, text = os.fstat(f.fileno()), f.read()
    except FileNotFoundError:
        return {}, None
    root = json.loads(text) if text.strip() else {}
    if not isinstance(root, dict) or not isinstance(root.get("mcpServers") or {}, dict):
        raise ValueError("unknown shape")
    return root, (st.st_mtime_ns, st.st_size, st.st_ino)


def save(root, seen):
    real = os.path.realpath(CLAUDE)
    fd, tmp = tempfile.mkstemp(dir=os.path.dirname(real), prefix=".claude.json.")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(root, f, ensure_ascii=False, indent=2)
            f.write("\n")
        try:
            st = os.stat(real)
            now = (st.st_mtime_ns, st.st_size, st.st_ino)
        except FileNotFoundError:
            now = None
        if now != seen:
            return False
        os.replace(tmp, real)
        return True
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)


def change(edit):
    """→ 바꿨나. Claude Code 가 계속 고치고 있으면 OSError"""
    for _ in range(5):
        root, seen = load()
        if not edit(root):
            return False
        if save(root, seen):
            return True
    raise OSError("busy")


def has_claude():
    return os.path.exists(CLAUDE) or os.path.isdir(os.path.join(HOME, ".claude"))


def add(bridge):
    own_dir()
    fd, tmp = tempfile.mkstemp(dir=DIR, prefix=".mcp-bridge.")
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        f.write(bridge)
    os.chmod(tmp, 0o700)
    os.replace(tmp, BRIDGE)
    drop_socket()
    if not has_claude():
        return "no-claude"
    state = []

    def put(root):
        servers = root.get("mcpServers") or {}
        now = servers.get(NAME)
        if now is not None:
            state.append("linked" if isinstance(now, dict) and now.get("command") == BRIDGE else "theirs")
            return False
        root["mcpServers"] = dict(servers, **{NAME: {"type": "stdio", "command": BRIDGE, "args": []}})
        return True
    try:
        change(put)
    except (OSError, ValueError):
        return "busy"
    return state[0] if state else "linked"


def remove():
    def cut(root):
        servers = root.get("mcpServers") or {}
        now = servers.get(NAME)
        if not (isinstance(now, dict) and now.get("command") == BRIDGE):
            return False
        del servers[NAME]
        return True
    try:
        change(cut)
    except (OSError, ValueError):
        return "busy"
    drop_socket()
    for f in (BRIDGE,):
        try:
            os.unlink(f)
        except FileNotFoundError:
            pass
    try:
        os.rmdir(DIR)
    except OSError:
        pass   # 사람이 둔 것이 있다
    return "removed"


def main(action, bridge=""):
    try:
        answer(add(bridge) if action == "add" else remove())
    except OSError:
        answer("unwritable")
