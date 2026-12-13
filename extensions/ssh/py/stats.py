"""probe.sh 의 deck_probe 가 낸 글 → 칩과 창의 값"""
import re

from words import t


def sections(text):
    out, phase, cur = {}, "", None
    for line in text.splitlines():
        if line.startswith("@"):
            name = line[1:].strip()
            if name in ("t0", "t1"):
                phase, cur = name, None
                continue
            if name not in ("stat", "net", "uptime"):
                phase = ""
            cur = out.setdefault(phase + "/" + name if phase else name, [])
        elif cur is not None and line.strip():
            cur.append(line.strip())
    return out


def _numbers(words):
    return [float(w) if re.fullmatch(r"\d+(\.\d+)?", w) else -1.0 for w in words]


def _busy(a, b):
    """두 /proc/stat 줄 사이의 바쁜 비율: idle(4째)·iowait(5째) 말고 전부. guest 칸은 user 에 이미 들어 있어 여덟째까지만"""
    d = [y - x for x, y in zip(a[:8], b[:8])]
    total = sum(d)
    return min(1.0, max(0.0, (total - sum(d[3:5])) / total)) if total > 0 else 0.0


def _net(lines):
    rx = tx = 0
    for line in lines:
        name, sep, rest = line.partition(":")
        f = _numbers(rest.split())
        if sep and "|" not in name and name.strip() != "lo" and len(f) >= 9:
            rx, tx = rx + f[0], tx + f[8]
    return rx, tx


def parse(text):
    """모르는 값은 빠져 있다"""
    s, out = sections(text), {}

    def cpu(phase):
        return {l.split()[0]: _numbers(l.split()[1:]) for l in s.get(phase + "/stat", ()) if len(l.split()) >= 5}
    a, b = cpu("t0"), cpu("t1")
    if "cpu" in a and "cpu" in b:
        out["cpu"] = _busy(a["cpu"], b["cpu"])
        out["cores"] = len(b) - 1
    up = [_numbers(s[k][0].split()[:1])[0] if s.get(k) else -1 for k in ("t0/uptime", "t1/uptime")]
    if up[1] >= 0:
        out["uptime"] = up[1]
    if up[1] > up[0] >= 0 and s.get("t0/net") and s.get("t1/net"):
        n0, n1 = _net(s["t0/net"]), _net(s["t1/net"])
        out["rx"], out["tx"] = (max(0, y - x) / (up[1] - up[0]) for x, y in zip(n0, n1))
    mem = {}
    for line in s.get("mem", ()):
        f = re.split(r"[:\s]+", line)
        if len(f) > 1 and f[1].isdigit():
            mem[f[0]] = int(f[1])
    for key, total, free in (("mem", "MemTotal", "MemAvailable"), ("swap", "SwapTotal", "SwapFree")):
        if mem.get(total) and free in mem:
            out[key] = (mem[total] - mem[free], mem[total])
    if s.get("disk"):
        f = _numbers(s["disk"][0].split())
        if len(f) > 2 and f[1] > 0 and f[2] >= 0:
            out["disk"] = (f[2], f[1])
    if s.get("load"):
        out["load"] = " ".join(s["load"][0].split()[:3])
    if s.get("os"):
        out["os"] = s["os"][0]
    if s.get("herdr") and s["herdr"][0].isdigit():
        out["herdr"] = int(s["herdr"][0])
    if s.get("ts-peer"):
        m = re.search(r"; (direct|relay)[ ,]", s["ts-peer"][0])
        if m:
            out["path"] = m.group(1)
    return out


def size(kb):
    for unit in "MGT":
        kb /= 1024
        if kb < 1000 or unit == "T":
            return ("%.0f%s" if kb >= 10 or unit == "M" else "%.1f%s") % (kb, unit)
    return ""


def rate(bps):
    return "%.0fB/s" % bps if bps < 1000 else size(bps / 1024) + "/s" if bps >= 1024000 else "%.0fK/s" % (bps / 1024)


def span(seconds):
    m = int(seconds) // 60
    if m >= 1440:
        return t("%d일 %d시간", "%dd %dh") % (m // 1440, m % 1440 // 60)
    return t("%d시간 %d분", "%dh %dm") % (m // 60, m % 60)


def tone(part):
    return "bad" if part >= 0.95 else "warn" if part >= 0.85 else "normal"


def path(v):
    return {"direct": t("직결", "direct"), "relay": t("릴레이", "relayed")}.get(v.get("path"), "")


def rows(v, latency):
    """창의 줄들 (여덟까지)"""
    out = []
    if "cpu" in v:
        out.append({"label": "CPU", "value": v["cpu"], "text": t("%d%% · 코어 %d", "%d%% · %d cores") % (round(v["cpu"] * 100), v["cores"])})
    for key, label in (("mem", t("메모리", "Memory")), ("swap", t("스왑", "Swap")), ("disk", t("디스크", "Disk"))):
        if key in v:
            part = v[key][0] / v[key][1]
            out.append({"label": label, "value": part, "text": "%s / %s" % (size(v[key][0]), size(v[key][1])), "tone": tone(part)})
    if "rx" in v:
        out.append({"label": t("네트워크", "Network"), "text": "↓ %s  ↑ %s" % (rate(v["rx"]), rate(v["tx"]))})
    if "load" in v:
        out.append({"label": t("부하", "Load"), "text": v["load"]})
    link = " · ".join(x for x in ("%dms" % latency if latency is not None else "", path(v)) if x)
    if link:
        out.append({"label": t("연결", "Link"), "text": link})
    if "os" in v:
        up = t("켜진 지 %s", "Up %s") % span(v["uptime"]) if "uptime" in v else ""
        sessions = t("herdr 세션 %d", "herdr sessions: %d") % v["herdr"] if v.get("herdr") else ""
        out.append({"label": v["os"], "tone": "muted", "note": " · ".join(x for x in (up, sessions) if x)})
    return out
