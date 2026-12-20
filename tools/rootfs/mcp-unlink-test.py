#!/usr/bin/python3
"""옛 MCP 항목 치우기(guest/assets/mcp-unlink.py)의 시험 (ADR-0070). 몇 초, 네트워크 없음.

가짜 HOME 에 ~/.claude.json 을 두고 앱처럼 표준 입력으로 넘겨 돌린다. 본다:
옛 판이 쓴 꼴 그대로인 pocketop·deck 만 빠진다(맨 위와 폴더마다), 사람이 고친 것·다른 서버·다른 값과 열쇠 차례는 그대로다,
파일이 없거나 뺄 것이 없으면 건드리지 않고 사본도 만들지 않는다, 깨진·빈 파일은 두고 2, 권한을 지킨다,
고치면 고치기 전의 사본을 한 번 남기고(있으면 덮지 않음) 임시 파일을 남기지 않는다, 외짝 서로게이트, 링크,
읽은 뒤 바뀌면 쓰지 않는다(경쟁), 로그에 폴더 경로를 적지 않는다.
usage: python3 tools/rootfs/mcp-unlink-test.py
"""
import json
import os
import subprocess
import sys
import importlib.util
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "..", "..", "guest", "assets", "mcp-unlink.py")
BRIDGE = {"type": "stdio", "command": "/usr/local/bin/pocketop-mcp", "args": []}
failed = []


def run(home):
    with open(SCRIPT, "rb") as f:
        p = subprocess.run([sys.executable, "-I", "-"], input=f.read(), stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                           env={"HOME": home, "POCKETOP_LANG": "ko"}, timeout=30, check=False)
    return p.returncode, p.stdout.decode()


def check(name, ok, said=""):
    print(("ok   " if ok else "FAIL ") + name)
    if not ok:
        failed.append(name)
        if said:
            print("     " + said.replace("\n", "\n     "))


BACKUP = "claude.json.before-pocketop-0.6.0"


def leftovers(home):
    """임시 파일 (.claude.json.XXXX) 이 남았나"""
    return [n for n in os.listdir(home) if n.startswith(".claude.json.")]


def case(name, before, want, code=0, mode=0o600):
    with tempfile.TemporaryDirectory() as home:
        path = os.path.join(home, ".claude.json")
        text = before if isinstance(before, str) else json.dumps(before, indent=2)
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)
        os.chmod(path, mode)
        got, said = run(home)
        with open(path, encoding="utf-8") as f:
            after = f.read()
        backup = os.path.join(home, BACKUP)
        if want is None:   # 그대로, 사본도 없음
            check(name, got == code and after == text and not os.path.exists(backup) and not leftovers(home),
                  "끝 %d, 글:\n%s\n%s" % (got, said, after))
            return
        with open(backup, encoding="utf-8") as f:
            kept = f.read()
        check(name + " — 고치기 전 사본", kept == text and os.stat(backup).st_mode & 0o777 == mode and not leftovers(home))
        check(name + " — 로그에 폴더 경로 없음", "/home/" not in said and home not in said, said)
        try:
            parsed = json.loads(after)
        except ValueError:
            parsed = None
        same_order = parsed is not None and list(parsed) == list(want)
        check(name, got == code and parsed == want and same_order and os.stat(path).st_mode & 0o777 == mode,
              "끝 %d, 글:\n%s\n%s" % (got, said, after))


# 앱(0.5.x~0.6.0 앞)이 넣은 것: 빠지고 다른 서버·값·차례는 그대로
case("앱이 넣은 pocketop 만 뺀다",
     {"numStartups": 3, "mcpServers": {"mine": {"command": "mine"}, "pocketop": BRIDGE}, "theme": "dark"},
     {"numStartups": 3, "mcpServers": {"mine": {"command": "mine"}}, "theme": "dark"})
# 옛 안내(claude mcp add --scope user deck -- /usr/local/bin/deck-mcp)와 이름을 바꾼 판이 고친 경로
case("옛 deck 항목 (deck-mcp, 경로를 고친 pocketop-mcp, 빈 env)",
     {"mcpServers": {"deck": {"type": "stdio", "command": "/usr/local/bin/deck-mcp", "args": [], "env": {}}},
      "projects": {"/home/ubuntu": {"mcpServers": {"deck": {"command": "/usr/local/bin/pocketop-mcp"}, "other": {"command": "x"}}, "allowedTools": []}}},
     {"mcpServers": {},
      "projects": {"/home/ubuntu": {"mcpServers": {"other": {"command": "x"}}, "allowedTools": []}}})
case("사람이 고친 것은 둔다 (인자·환경 변수·다른 열쇠·다른 경로)",
     {"mcpServers": {"pocketop": dict(BRIDGE, args=["--check"]), "deck": dict(BRIDGE, env={"A": "1"}),
                     "x": BRIDGE}},
     None)
case("다른 이름의 우리 다리도 둔다", {"mcpServers": {"phone": BRIDGE}}, None)
case("뺄 것이 없으면 쓰지 않는다", {"mcpServers": {"mine": {"command": "mine"}}, "a": 1}, None)
case("깨진 파일은 두고 2", "{이건 JSON 이 아님", None, code=2)
case("모르는 꼴(목록)은 두고 2", "[1, 2]", None, code=2)
case("권한을 지킨다", {"mcpServers": {"pocketop": BRIDGE}}, {"mcpServers": {}}, mode=0o640)
case("한글 값을 그대로 둔다", {"mcpServers": {"pocketop": BRIDGE}, "이름": "가나다"}, {"mcpServers": {}, "이름": "가나다"})

case("빈 파일은 두고 2", "", None, code=2)
# JS 는 잘린 이모지를 외짝 서로게이트로 쓴다: UTF-8 로는 쓸 수 없어 \u 꼴로 (뜻은 같다)
case("외짝 서로게이트가 있어도 뺀다", '{"mcpServers": {"pocketop": {"command": "/usr/local/bin/pocketop-mcp"}}, "t": "a\\ud83d"}',
     {"mcpServers": {}, "t": "a\ud83d"})

with tempfile.TemporaryDirectory() as home:
    got, said = run(home)
    check("파일이 없으면 0 이고 만들지 않는다", got == 0 and not os.path.exists(os.path.join(home, ".claude.json")), said)

with tempfile.TemporaryDirectory() as home:
    path = os.path.join(home, ".claude.json")
    with open(path, "w", encoding="utf-8") as f:
        json.dump({"mcpServers": {"pocketop": BRIDGE}}, f)
    with open(os.path.join(home, BACKUP), "w", encoding="utf-8") as f:
        f.write("첫 사본")
    got, said = run(home)
    with open(os.path.join(home, BACKUP), encoding="utf-8") as f:
        check("사본이 이미 있으면 덮지 않는다", got == 0 and f.read() == "첫 사본", said)

with tempfile.TemporaryDirectory() as home:
    os.mkdir(os.path.join(home, "real"))
    target = os.path.join(home, "real", "claude.json")
    with open(target, "w", encoding="utf-8") as f:
        json.dump({"mcpServers": {"pocketop": BRIDGE}, "a": 1}, f)
    os.symlink(target, os.path.join(home, ".claude.json"))
    got, said = run(home)
    with open(target, encoding="utf-8") as f:
        check("링크면 가리키는 파일을 바꾸고 링크는 둔다",
              got == 0 and os.path.islink(os.path.join(home, ".claude.json")) and json.load(f) == {"mcpServers": {}, "a": 1}, said)

# 경쟁: 읽은 뒤 바꿔 끼우기 전에 다른 프로그램(Claude Code)이 파일을 고친다 → 쓰지 않고 1, 그 프로그램이 쓴 것이 남는다
with tempfile.TemporaryDirectory() as home:
    path = os.path.join(home, ".claude.json")
    with open(path, "w", encoding="utf-8") as f:
        json.dump({"mcpServers": {"pocketop": BRIDGE}}, f)
    os.environ["HOME"] = home
    spec = importlib.util.spec_from_file_location("mcp_unlink", SCRIPT)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    dump = mod.dump

    def racing(root):
        with open(path, "w", encoding="utf-8") as g:
            g.write('{"mcpServers": {"pocketop": {"command": "/usr/local/bin/pocketop-mcp"}}, "new": true}')
        return dump(root)

    mod.dump = racing
    code = mod.main()
    with open(path, encoding="utf-8") as f:
        check("읽은 뒤 바뀌면 쓰지 않는다", code == 1 and json.load(f).get("new") is True and not leftovers(home))

print("mcp-unlink-test: 실패 %d" % len(failed))
sys.exit(1 if failed else 0)
