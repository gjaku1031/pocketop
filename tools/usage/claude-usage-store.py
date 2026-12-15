#!/usr/bin/env python3
"""Claude 사용량(5시간/7일 한도)을 조회해 저장하고 herdr 탭 바에 띄운다.

  tabbar       herdr ui.tab_bar_right 명령. 사용량 API를 2분마다 백그라운드 조회해
               "✻ 5h ▰▱▱▱▱▱▱▱ 11% ↻3h12m · 7d ▰▰▱▱▱▱▱▱ 26% ↻1d23h · 40s 전"
               한 줄을 출력한다(막대, 리셋까지 남은 시간, 마지막 동기화 후 경과).
  json         tabbar 와 같은 조회를 하고 구조 데이터를 JSON 한 줄로 출력한다 (Pocketop 사이드바용).
               {"now", "limits":[{"provider","key","label","pct","resets_at","resets_in"}...], "synced_ago", "status"}
               provider 는 claude, label 은 창 길이로 정한 5h·7d·Nd.
               Claude 의 모델별 주간 한도는 label "<모델 이름> 7d" (예 "Fable 7d", key "weekly_scoped:Fable").
               resets_at 은 이 기기 시계의 epoch 초 (now 와 빼서 쓰면 받는 쪽 시계와 어긋나지 않음).
               값이 없는 한도는 limits 에 넣지 않는다. 리셋이 지난 한도는 pct 0, resets_in null.
  merge FILE   다른 기기에서 가져온 usage.json을 합친다.

사용량은 Claude Code가 쓰는 OAuth 토큰(~/.claude/.credentials.json)으로
https://api.anthropic.com/api/oauth/usage 를 조회한다. 토큰이 만료됐거나 조회가
실패하면 마지막으로 저장한 값을 쓴다.
json 은 토큰이 만료됐으면 refreshToken 으로 갱신해 credentials 파일을 다시 쓴다 (Pocketop 게스트처럼 Claude Code 를
오래 안 써서 아무도 갱신하지 않는 곳, #332). 갱신이 거절되면 status "expired" (다시 로그인해야 함).
tabbar 는 갱신하지 않는다: Claude Code 가 함께 도는 머신에서 갱신 토큰을 두 곳이 돌려 쓰지 않게. 같은 한도 창(resets_at이 같음) 안에서는
사용률이 줄지 않으므로 더 큰 값만 받아들인다.
"""
import datetime
import fcntl
import json
import os
import sys
import time
import urllib.error
import urllib.request

STORE = os.path.expanduser("~/.cache/claude-usage/usage.json")
CREDENTIALS = os.path.expanduser("~/.claude/.credentials.json")
USAGE_URL = "https://api.anthropic.com/api/oauth/usage"
# 토큰 갱신: Claude Code 2.1.337 이 쓰는 값 그대로 (번들의 OAuth 설정 TOKEN_URL·CLIENT_ID, 갱신 함수가
# {grant_type: "refresh_token", refresh_token, client_id, scope} 를 JSON 으로 POST 하고 access_token·refresh_token·expires_in 을 받는다)
TOKEN_URL = "https://platform.claude.com/v1/oauth/token"
CLIENT_ID = "9d1c250a-e61b-44d9-88ed-5944d1962f5e"
# 파일에 scopes 가 없을 때 (Claude Code 의 기본 범위)
DEFAULT_SCOPES = ["user:profile", "user:inference", "user:sessions:claude_code", "user:mcp_servers", "user:file_upload"]
# 만료 이만큼 전부터 갱신한다 (초)
REFRESH_BEFORE_SEC = 60
REFRESH = False   # json 만 켠다 (위 설명)
WINDOWS = ("five_hour", "seven_day")
# 모델별 주간 한도 (API limits 의 kind "weekly_scoped", 예 Fable). 저장 키는 SCOPED + 모델 이름 (이슈 #96)
SCOPED = "weekly_scoped:"
SAME_WINDOW_SEC = 60
FETCH_EVERY_SEC = 120
ATTEMPT = STORE + ".attempt"
LOG = STORE + ".log"


def load(path):
    try:
        with open(path) as f:
            data = json.load(f)
        return data if isinstance(data, dict) else {}
    except Exception:
        return {}


def merge(old, new, updated, fresh=False):
    """fresh: 이 기기가 방금 API 에서 받은 값 — 같은 창이어도 그대로 믿는다 (API 값이 줄어드는 경우가 있음, 11-27 7d 99% 고착).
    다른 기기에서 가져온 값(merge FILE)만 같은 창 안에서 큰 값을 받는다."""
    out = dict(old)
    if fresh and new:
        # 방금 받은 응답에 없는 모델별 한도는 사라진 것 (예전 값이 남아 계속 보이지 않게)
        for k in [k for k in out if k.startswith(SCOPED) and k not in new]:
            del out[k]
    for w in windows_of(new):
        n = (new or {}).get(w)
        if not isinstance(n, dict):
            continue
        try:
            pct = float(n["used_percentage"])
            rst = int(n["resets_at"])
        except (KeyError, TypeError, ValueError):
            continue
        o = old.get(w) or {}
        o_rst = int(o.get("resets_at", 0) or 0)
        o_pct = float(o.get("used_percentage", -1) if o.get("used_percentage") is not None else -1)
        newer_window = rst > o_rst + SAME_WINDOW_SEC
        same_window = abs(rst - o_rst) <= SAME_WINDOW_SEC
        if fresh or newer_window or (same_window and pct >= o_pct):
            out[w] = {"used_percentage": pct, "resets_at": rst}
            if n.get("name"):
                out[w]["name"] = n["name"]
            out["updated"] = max(int(out.get("updated", 0) or 0), int(updated))
    return out


def windows_of(data):
    """저장 형식의 한도 키들: 5h·7d 다음에 모델별 주간 한도 (받은 순서)."""
    return list(WINDOWS) + [k for k in (data or {}) if k.startswith(SCOPED)]


def store(new, updated, fetched=None, fresh=False):
    os.makedirs(os.path.dirname(STORE), exist_ok=True)
    with open(STORE + ".lock", "w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        old = load(STORE)
        out = merge(old, new, updated, fresh)
        if fetched:
            out["fetched"] = fetched
        if out != old:
            tmp = STORE + ".tmp"
            with open(tmp, "w") as f:
                json.dump(out, f)
            os.replace(tmp, STORE)
        return out


class NeedLogin(Exception):
    """갱신 토큰이 없거나 거절됨: 사람이 Claude Code 로 다시 로그인해야 한다"""


def write_credentials(creds):
    """credentials 파일을 통째로 다시 쓴다: 같은 폴더 임시 파일(0600) → rename (반쯤 쓴 파일·남이 읽을 수 있는 순간이 없게)"""
    d = os.path.dirname(CREDENTIALS) or "."
    tmp = os.path.join(d, ".credentials.json.pocketop-%d" % os.getpid())
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    try:
        with os.fdopen(fd, "w") as f:
            os.fchmod(f.fileno(), 0o600)
            json.dump(creds, f)
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp, CREDENTIALS)
    except BaseException:
        try:
            os.unlink(tmp)
        except OSError:
            pass
        raise


def refresh(oauth, now):
    """refreshToken 으로 새 토큰을 받아 credentials 를 고쳐 쓰고 새 claudeAiOauth 를 돌려준다. 토큰 값은 어디에도 남기지 않는다"""
    rt = oauth.get("refreshToken")
    if not rt:
        raise NeedLogin()
    scopes = oauth.get("scopes") if isinstance(oauth.get("scopes"), list) and oauth.get("scopes") else DEFAULT_SCOPES
    body = json.dumps({"grant_type": "refresh_token", "refresh_token": rt, "client_id": CLIENT_ID,
                       "scope": " ".join(scopes)}).encode()
    req = urllib.request.Request(TOKEN_URL, data=body, method="POST", headers={
        "Content-Type": "application/json", "User-Agent": "claude-code"})
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            d = json.load(r)
    except urllib.error.HTTPError as e:
        if e.code in (400, 401, 403):   # invalid_grant 등: 갱신 토큰이 죽음
            raise NeedLogin() from None
        raise
    if not isinstance(d, dict) or not d.get("access_token") or not d.get("expires_in"):
        raise ValueError("갱신 응답 꼴이 다름")
    new = dict(oauth)
    new["accessToken"] = d["access_token"]
    new["refreshToken"] = d.get("refresh_token") or rt
    new["expiresAt"] = int(now * 1000 + float(d["expires_in"]) * 1000)
    if isinstance(d.get("scope"), str) and d["scope"].strip():
        new["scopes"] = d["scope"].split()
    creds = load(CREDENTIALS)
    creds["claudeAiOauth"] = new
    write_credentials(creds)
    return new


def access_token(now):
    """쓸 수 있는 accessToken (없으면 None). REFRESH 면 만료(임박)한 토큰을 갱신한다 — 같은 기기의 다른 실행과는 잠금으로 줄 세운다"""
    oauth = load(CREDENTIALS).get("claudeAiOauth") or {}
    fresh = lambda o: o.get("accessToken") and int(o.get("expiresAt", 0) or 0) / 1000 > now + REFRESH_BEFORE_SEC
    if fresh(oauth):
        return oauth["accessToken"]
    if not REFRESH:
        live = oauth.get("accessToken") and int(oauth.get("expiresAt", 0) or 0) / 1000 > now
        return oauth["accessToken"] if live else None
    if not oauth:
        return None
    os.makedirs(os.path.dirname(STORE), exist_ok=True)
    with open(STORE + ".refresh-lock", "w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        oauth = load(CREDENTIALS).get("claudeAiOauth") or {}   # 기다리는 사이 다른 실행(또는 Claude Code)이 갱신했을 수 있다
        if fresh(oauth):
            return oauth["accessToken"]
        return refresh(oauth, now)["accessToken"]


def fetch(now):
    """API 응답을 저장 형식({w: {used_percentage, resets_at}})으로 바꿔 돌려준다."""
    token = access_token(now)
    if not token:
        return None
    req = urllib.request.Request(USAGE_URL, headers={
        "Authorization": f"Bearer {token}",
        "anthropic-beta": "oauth-2025-04-20",
        "User-Agent": "claude-code",
    })
    with urllib.request.urlopen(req, timeout=4) as r:
        d = json.load(r)
    out = {}
    for w in WINDOWS:
        win = d.get(w) or {}
        if win.get("utilization") is None or not win.get("resets_at"):
            continue
        rst = datetime.datetime.fromisoformat(win["resets_at"]).timestamp()
        out[w] = {"used_percentage": win["utilization"], "resets_at": int(rst)}
    # 모델별 주간 한도: 모델 이름은 응답의 display_name 그대로 (여러 개면 모두)
    # 항목 하나가 이상하면 그것만 건너뛴다 (5h·7d 저장까지 멈추지 않게)
    limits = d.get("limits")
    for lim in limits if isinstance(limits, list) else []:
        try:
            if not isinstance(lim, dict) or lim.get("kind") != "weekly_scoped":
                continue
            name = str((((lim.get("scope") or {}).get("model")) or {}).get("display_name") or "").strip()
            if not name or lim.get("percent") is None or not lim.get("resets_at"):
                continue
            rst = datetime.datetime.fromisoformat(lim["resets_at"]).timestamp()
            out[SCOPED + name] = {"used_percentage": float(lim["percent"]), "resets_at": int(rst), "name": name}
        except (AttributeError, TypeError, ValueError):
            continue
    return out




def dur_text(sec):
    """남은/지난 시간을 초 단위까지: 45s, 12m05s, 3h12m07s, 1d23h04m."""
    sec = max(0, int(sec))
    if sec < 60:
        return f"{sec}s"
    m, s = divmod(sec, 60)
    if m < 60:
        return f"{m}m{s:02d}s"
    h, m = divmod(m, 60)
    if h < 24:
        return f"{h}h{m:02d}m{s:02d}s"
    d, h = divmod(h, 24)
    return f"{d}d{h}h{m:02d}m"


def min_text(sec):
    """초기화까지 남은 시간: 12m, 3h12m, 1일 이상이면 분은 빼고 6d23h."""
    m = max(0, int(sec)) // 60
    if m < 60:
        return f"{m}m"
    h, m = divmod(m, 60)
    if h < 24:
        return f"{h}h{m}m"
    d, h = divmod(h, 24)
    return f"{d}d{h}h"


def window_text(label, data, w, now):
    """'5h - 62%(↻1h28m)'. 리셋이 지났으면 0%로 본다."""
    win = data.get(w)
    if not win:
        return f"{label} --"
    rst = int(win.get("resets_at", 0))
    if now >= rst:
        return f"{label} - 0%"
    return f"{label} - {round(float(win['used_percentage']))}%(↻{min_text(rst - now)})"


# json 하위 명령(Pocketop 이 ssh 로 30초마다 부름)은 조회를 그 자리에서 한다.
# ssh 세션이 끝나면 fork 한 백그라운드 자식이 함께 죽어 조회가 멈췄다 (11-28, herdr TUI 가 tabbar 를 안 부를 때).
SYNC = False


def run_bg(fn):
    """fn 을 백그라운드 자식에서 돌린다. SYNC 면 그 자리에서 돌린다 (예외는 삼킨다)."""
    if SYNC:
        try:
            fn()
        except Exception:
            pass
        return
    sys.stdout.flush()
    if os.fork() == 0:
        try:
            os.setsid()
            devnull = os.open(os.devnull, os.O_RDWR)
            for fd in (0, 1, 2):
                os.dup2(devnull, fd)
            fn()
        except Exception:
            pass
        os._exit(0)


def claude_data(now):
    """저장된 Claude 사용량. API 조회는 FETCH_EVERY_SEC마다 백그라운드."""
    data = load(STORE)
    # 화면은 1초마다 그리고, API 조회는 FETCH_EVERY_SEC마다 백그라운드에서 한다.
    # 실패(429 등)해도 시도 시각을 남겨 매초 재시도하지 않게 한다.
    try:
        last_try = os.path.getmtime(ATTEMPT)
    except OSError:
        last_try = 0
    if now - last_try >= FETCH_EVERY_SEC:
        os.makedirs(os.path.dirname(ATTEMPT), exist_ok=True)
        with open(ATTEMPT, "w"):
            pass
        def job():
            result = "ok"
            try:
                new = fetch(now)
                if new:
                    store(new, now, fetched=now, fresh=True)
                else:
                    result = "no-token"  # 토큰 만료 등으로 조회를 못 함 (예전엔 ok 로 남아 원인이 안 보였음)
            except NeedLogin:
                result = "expired"   # 갱신 토큰이 없거나 거절됨: 다시 로그인해야 함 (Pocketop 상단 바 'Claude 로그인 필요')
            except urllib.error.HTTPError as e:
                result = str(e.code)
            except Exception as e:
                result = type(e).__name__
            with open(ATTEMPT, "w") as f:
                f.write(result)
            with open(LOG, "a") as f:
                f.write(f"{now} {result}\n")
        run_bg(job)
        if SYNC:
            data = load(STORE)
    return data


def last_attempt():
    try:
        with open(ATTEMPT) as f:
            return f.read().strip()
    except OSError:
        return ""


def tabbar():
    now = int(time.time())
    data = claude_data(now)
    parts = []
    synced = int(data.get("fetched") or data.get("updated") or 0)
    if data.get("five_hour") or data.get("seven_day"):
        parts = [
            "✻",
            window_text("5h", data, "five_hour", now),
            "·",
            window_text("7d", data, "seven_day", now),
        ]
    if parts and synced:
        last = last_attempt()
        mark = " (429 대기)" if last == "429" else (f" ({last})" if last not in ("", "ok") else "")
        parts += ["·", f"{dur_text(now - synced)} 전{mark}"]
    print(" ".join(parts))


def limit_json(provider, key, label, win, now):
    """한도 하나. 값이 없으면 None. 남은 시간은 이 기기 시계 기준 초 (받는 쪽 시계와 어긋나지 않게)."""
    if not isinstance(win, dict) or win.get("used_percentage") is None:
        return None
    rst = int(win.get("resets_at", 0) or 0)
    if now >= rst:
        return {"provider": provider, "key": key, "label": label, "pct": 0.0, "resets_at": None, "resets_in": None}
    return {"provider": provider, "key": key, "label": label, "pct": float(win["used_percentage"]),
            "resets_at": rst, "resets_in": rst - now}


def json_out():
    global SYNC, REFRESH
    SYNC = True
    REFRESH = True
    now = int(time.time())
    data = claude_data(now)
    limits = [
        limit_json("claude", "five_hour", "5h", data.get("five_hour"), now),
        limit_json("claude", "seven_day", "7d", data.get("seven_day"), now),
    ] + [
        limit_json("claude", k, f"{data[k].get('name') or k[len(SCOPED):]} 7d", data[k], now)
        for k in windows_of(data)[len(WINDOWS):] if isinstance(data.get(k), dict)
    ]
    synced = int(data.get("fetched") or data.get("updated") or 0)
    print(json.dumps({
        "now": now,
        "limits": [x for x in limits if x],
        "synced_ago": now - synced if synced else None,
        "status": last_attempt() or None,
    }, ensure_ascii=False))


def merge_file(path):
    other = load(path)
    if other:
        store(other, int(other.get("updated", 0) or 0))


if __name__ == "__main__":
    try:
        if len(sys.argv) >= 2 and sys.argv[1] == "tabbar":
            tabbar()
        elif len(sys.argv) >= 2 and sys.argv[1] == "json":
            json_out()
        elif len(sys.argv) >= 3 and sys.argv[1] == "merge":
            merge_file(sys.argv[2])
        else:
            print(__doc__)
            sys.exit(2)
    except Exception:
        print("")
