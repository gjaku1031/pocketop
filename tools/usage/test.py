#!/usr/bin/env python3
"""claude-usage-store.py 의 토큰 갱신 시험 (#332): 가짜 토큰 서버(로컬 HTTP)와 임시 credentials 로, 1초 안.
python3 tools/usage/test.py — CI build.yml 의 shellcheck job 에서도 돈다. 진짜 토큰·네트워크는 쓰지 않는다."""
import http.server
import importlib.util
import json
import os
import stat
import sys
import tempfile
import threading

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("store", os.path.join(HERE, "claude-usage-store.py"))
store = importlib.util.module_from_spec(spec)
spec.loader.exec_module(store)

calls = []
answer = {"code": 200, "body": {}}


class Fake(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        calls.append(json.loads(self.rfile.read(int(self.headers["Content-Length"]))))
        self.send_response(answer["code"])
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(json.dumps(answer["body"]).encode())

    def log_message(self, *a):
        pass


srv = http.server.HTTPServer(("127.0.0.1", 0), Fake)
threading.Thread(target=srv.serve_forever, daemon=True).start()
tmp = tempfile.mkdtemp()
store.TOKEN_URL = "http://127.0.0.1:%d/v1/oauth/token" % srv.server_port
store.CREDENTIALS = os.path.join(tmp, ".credentials.json")
store.STORE = os.path.join(tmp, "cache", "usage.json")
NOW = 1_800_000_000
fails = 0


def check(name, ok):
    global fails
    print(("ok   " if ok else "FAIL ") + name)
    fails += 0 if ok else 1


def creds(expires_at, refresh="rt-old", scopes=("user:inference", "user:profile")):
    c = {"claudeAiOauth": {"accessToken": "at-old", "refreshToken": refresh, "expiresAt": expires_at,
                           "scopes": list(scopes), "subscriptionType": "max", "rateLimitTier": "x"},
         "other": {"keep": 1}}
    if refresh is None:
        del c["claudeAiOauth"]["refreshToken"]
    with open(store.CREDENTIALS, "w") as f:
        json.dump(c, f)
    os.chmod(store.CREDENTIALS, 0o600)
    calls.clear()


def saved():
    with open(store.CREDENTIALS) as f:
        return json.load(f)


# 1. 아직 살아 있으면 갱신하지 않는다
store.REFRESH = True
creds((NOW + 3600) * 1000)
check("살아 있는 토큰은 그대로", store.access_token(NOW) == "at-old" and calls == [])

# 2. 만료면 갱신하고 파일을 Claude Code 꼴 그대로 고쳐 쓴다 (다른 칸 유지, 0600)
creds((NOW - 10) * 1000)
answer.update(code=200, body={"access_token": "at-new", "refresh_token": "rt-new", "expires_in": 28800,
                              "scope": "user:inference user:profile"})
tok = store.access_token(NOW)
c = saved()
o = c["claudeAiOauth"]
check("만료면 갱신한 토큰", tok == "at-new")
check("보낸 몸: Claude Code 와 같은 칸", calls == [{"grant_type": "refresh_token", "refresh_token": "rt-old",
                                            "client_id": store.CLIENT_ID, "scope": "user:inference user:profile"}])
check("새 토큰·갱신 토큰·만료 시각", o["accessToken"] == "at-new" and o["refreshToken"] == "rt-new"
      and o["expiresAt"] == (NOW + 28800) * 1000)
check("다른 칸은 그대로", o["subscriptionType"] == "max" and o["rateLimitTier"] == "x" and c["other"] == {"keep": 1})
check("권한 600", stat.S_IMODE(os.stat(store.CREDENTIALS).st_mode) == 0o600)
check("임시 파일 안 남음", sorted(os.listdir(tmp)) == [".credentials.json", "cache"])

# 3. 갱신 토큰을 안 돌려주면 옛것을 둔다
creds((NOW - 10) * 1000)
answer.update(code=200, body={"access_token": "at-2", "expires_in": 100})
store.access_token(NOW)
check("갱신 토큰을 안 주면 옛것", saved()["claudeAiOauth"]["refreshToken"] == "rt-old")

# 4. 거절(400 invalid_grant)이면 NeedLogin, 파일은 그대로
creds((NOW - 10) * 1000)
before = open(store.CREDENTIALS).read()
answer.update(code=400, body={"error": "invalid_grant"})
try:
    store.access_token(NOW)
    check("거절이면 NeedLogin", False)
except store.NeedLogin:
    check("거절이면 NeedLogin", True)
check("거절이면 파일 그대로", open(store.CREDENTIALS).read() == before)

# 5. 갱신 토큰이 없으면 서버에 묻지 않고 NeedLogin
creds((NOW - 10) * 1000, refresh=None)
try:
    store.access_token(NOW)
    check("갱신 토큰 없음 → NeedLogin", False)
except store.NeedLogin:
    check("갱신 토큰 없음 → NeedLogin", calls == [])

# 6. tabbar(REFRESH 꺼짐)는 갱신하지 않는다
store.REFRESH = False
creds((NOW - 10) * 1000)
check("REFRESH 꺼짐: 만료면 None, 묻지 않음", store.access_token(NOW) is None and calls == [])

# 7. credentials 가 없으면 None (status no-token)
store.REFRESH = True
os.unlink(store.CREDENTIALS)
check("credentials 없음 → None", store.access_token(NOW) is None and calls == [])

srv.shutdown()
print("모두 통과" if not fails else "%d개 실패" % fails)
sys.exit(1 if fails else 0)
