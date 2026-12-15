"""herdr 의 에이전트 알림 → 어느 패인인지, 그 패인의 알림을 껐는지.

herdr 의 알림에는 패인 이름도 id 도 없다: 제목 "<에이전트> finished"·"<에이전트> needs attention",
본문 "<스페이스> · <번호>[ · <탭>]". 그래서 그 머신의 목록(probe.sh 의 deck_agents)에서 찾는다.
끈 이름은 머신의 ~/.config/deck/alert-mute 에 있다: 한 줄에 하나, * 는 아무 글자나, # 은 메모.
"""
import json
import re

from words import t

FINISHED, ATTENTION = " finished", " needs attention"
BODY = re.compile(r"(.+?) · (\d{1,9})(?: · (.*))?")
PANE = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_:.-]{0,63}")


def split(title, body):
    """OSC 9 는 제목 자리가 없어 "제목: 본문" 한 줄로 온다"""
    head, sep, rest = body.partition(": ")
    return (head, rest) if not title and head and sep and rest else (title, body)


def is_agent(title, body):
    return title.endswith((FINISHED, ATTENTION)) and title.find(" ") > 0 and BODY.fullmatch(body) is not None


def _list(line, name):
    try:
        got = json.loads(line or "").get("result", {}).get(name)
    except (ValueError, AttributeError):
        return None
    return [o for o in got if isinstance(o, dict)] if isinstance(got, list) else None


def _text(o, key):
    return str(o[key]).strip() if o.get(key) is not None else ""


def pane_name(label, cwd):
    """붙인 이름, 없으면 worktree 폴더(…-wt/<이름>/…), 그것도 아니면 마지막 폴더"""
    parts = cwd.split("/")
    tree = next((b for a, b in zip(parts, parts[1:]) if a.endswith("-wt") and b), "")
    return label or tree or next((p for p in reversed(parts) if p), "")


def agents(text):
    """deck_agents 의 출력 → (에이전트들, 끈 이름들). herdr 를 읽지 못했으면 에이전트들은 None"""
    part, sec, mutes = {}, "", []
    for line in text.splitlines():
        line = line.strip()
        if line.startswith("@"):
            sec = line
        elif line and sec == "@mute":
            if not line.startswith("#"):
                mutes.append(line)
        elif line:
            part.setdefault(sec, line)
    found = _list(part.get("@agents"), "agents")
    if found is None:
        return None, mutes
    spaces = {_text(o, "workspace_id"): o for o in _list(part.get("@workspaces"), "workspaces") or ()}
    panes = {_text(o, "pane_id"): _text(o, "label") for o in _list(part.get("@panes"), "panes") or ()}
    tabs = {_text(o, "tab_id"): _text(o, "label") for o in _list(part.get("@tabs"), "tabs") or ()}
    out = []
    for o in found:
        pane = _text(o, "pane_id")
        if not PANE.fullmatch(pane):
            continue
        space = spaces.get(_text(o, "workspace_id"), {})
        name = pane_name(panes.get(pane) or _text(o, "name"), _text(o, "cwd"))
        seq = o.get("state_change_seq")
        out.append({"pane": pane, "status": _text(o, "agent_status"), "space": _text(space, "label"), "number": _text(space, "number"),
                    "tab": tabs.get(_text(o, "tab_id"), ""), "name": name, "seq": seq if isinstance(seq, int) else -1,
                    "agent": kind(_text(o, "agent")), "focused": o.get("focused") is True,
                    "muted": any(matches(m, name) for m in mutes)})
    return out, mutes


def kind(agent):
    """앱의 notify --agent 가 받는 것: 줄의 마크 (#195)"""
    return agent if agent in ("claude", "codex") else "other"


def matches(mute, name):
    return bool(name) and re.fullmatch(".*".join(map(re.escape, mute.split("*"))), name) is not None


def find(title, body, listed, told):
    """알림이 가리키는 패인 → {"title", "body", "pane", "event", "muted"}. 확실하지 않으면 None (herdr 의 글 그대로 알린다).

    확인 필요면 그 스페이스의 blocked, 끝남이면 idle·done 가운데 가장 나중에 바뀐 패인이다. told 에 든 것은 이미 알린 것이라 건너뛴다.
    끝난 직후 다시 일을 시작한 패인은 목록에서 이미 idle 이 아니다: 고른 패인보다 나중에 바뀐 패인이 있으면 그것의 알림일 수 있다.
    muted 는 알림을 냈을 수 있는 패인이 모두 끈 패인일 때만 참이다: 하나라도 안 껐으면 그 패인의 알림을 잃지 않게 알린다."""
    m = BODY.fullmatch(body) if listed is not None and is_agent(title, body) else None
    if not m:
        return None
    space, number, tab = m.group(1), m.group(2), (m.group(3) or "").strip()
    blocked = title.endswith(ATTENTION)

    def event(a):
        return "%s#%d" % (a["pane"], a["seq"])

    def in_state(a):
        return a["status"] in (("blocked",) if blocked else ("idle", "done"))
    scope = [a for a in listed if a["space"] == space and a["number"] in ("", "0", number) and (not tab or a["tab"] in ("", tab)) and event(a) not in told]
    best = max(filter(in_state, scope), key=lambda a: a["seq"], default=None)
    if best is None:
        return {"title": "", "body": "", "pane": None, "event": None, "muted": True} if scope and all(a["muted"] for a in scope) else None

    def maybe(a):
        # 같은 상태로 남은 패인은 둘 다 알릴 것이면 차례가 바뀌어도 잃는 것이 없다. 확인 필요는 사람이 답해야 풀린다
        return best["muted"] and not a["muted"] if in_state(a) else not blocked and a["seq"] > best["seq"]
    others = [a for a in scope if a is not best and maybe(a)]
    muted = best["muted"] and all(a["muted"] for a in others)
    if others:
        return {"title": "", "body": "", "pane": None, "event": None, "muted": True} if muted else None
    word = t("확인 필요", "Needs you") if blocked else t("끝남", "Done")
    return {"title": best["name"] or best["pane"], "body": best["space"] + " · " + word if best["space"] else word, "pane": best["pane"], "event": event(best), "muted": muted,
            "agent": best["agent"]}


def target(machine, name):
    """앱에 적는 알림의 대상: 폰에서 이것만 끄고 켠다. 패인은 새로 열리면 id 가 바뀌므로 이름이다. 앱이 받는 꼴(한 줄, 80자)로"""
    return re.sub("[\x00-\x1f\x7f-\x9f]", " ", machine + " " + name)[:80]


def mute_command(add, name):
    """머신의 셸에 보낼 한 줄 (probe.sh 의 deck_mute). 못 쓰는 이름이면 ValueError 에 까닭"""
    name = name.strip()
    if not name or len(name) > 200 or any(ord(c) < 32 or 127 <= ord(c) < 160 for c in name) or name[0] in "#@":
        raise ValueError(t("패인 이름은 200자까지, # 과 @ 로 시작할 수 없어요", "A pane name is up to 200 characters and cannot start with # or @"))
    return "deck_mute %s '%s'" % ("add" if add else "del", name.replace("'", "'\\''"))
