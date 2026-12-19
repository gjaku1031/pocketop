#!/usr/bin/python3
"""옛 MCP 항목 치우기(guest/assets/mcp-unlink.py)의 시험 (ADR-0070). 몇 초, 네트워크 없음.

가짜 HOME 에 ~/.claude.json 을 두고 앱처럼 표준 입력으로 넘겨 돌린다. 본다:
옛 판이 쓴 꼴 그대로인 pocketop·deck 만 빠진다(맨 위와 폴더마다), 사람이 고친 것·다른 서버·다른 값과 열쇠 차례는 그대로다,
파일이 없거나 뺄 것이 없으면 건드리지 않는다, 깨진 파일은 두고 2, 권한을 지킨다.
usage: python3 tools/rootfs/mcp-unlink-test.py
"""
import json
import os
import subprocess
import sys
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
        if want is None:   # 그대로
            check(name, got == code and after == text, "끝 %d, 글:\n%s\n%s" % (got, said, after))
            return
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

with tempfile.TemporaryDirectory() as home:
    got, said = run(home)
    check("파일이 없으면 0 이고 만들지 않는다", got == 0 and not os.path.exists(os.path.join(home, ".claude.json")), said)

print("mcp-unlink-test: 실패 %d" % len(failed))
sys.exit(1 if failed else 0)
