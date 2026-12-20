#!/usr/bin/env python3
"""문라이트 프레임 흐름 분석 (#135): 끊김이 스트림 PC·망·디코더(와 박자를 기다리는 줄) 가운데 어디서 생겼는지 가른다.

입력: 앱이 `pocketop "debug moon frames"` 로 남기는 files/moonlight/frames.csv (프레임마다 한 줄, 시각은 CLOCK_MONOTONIC):
  frame,pc_ms,received_ms,queued_ns,released_ns,latch_ns,present_ns,host_us,assembled_ns
  pc_ms        스트림 PC 가 그 프레임에 찍은 시각 (PC 시계). 간격이 벌어지면 PC 가 프레임을 건너뛴 것
  received_ms  첫 패킷을 받은 시각. PC 간격은 고른데 이것만 벌어졌다 몰리면 망
  queued_ns    디코더에 넣은 시각
  released_ns  디코더가 내놓아 화면으로 보낸 시각 (0 = 보내지 않음)
  latch_ns     자체 페이서가 정한 박자: SurfaceFlinger 가 그 프레임을 집는 시각 (0 = 시각표 없이 보냄)
  present_ns   그 박자의 표시 시각. 기준 화면이 모니터면(ADR-0025) 모니터에 나오는 시각이다 (#217)
  host_us      스트림 PC 가 찍고 나서 보내기까지 쓴 시간 (0 = 모름)
  assembled_ns 패킷을 다 모은 시각. queued_ns 까지가 디코더의 자리를 기다린 시간
옛 기록도 읽는다: #173~#217 사이의 `…,latch_ns,monitor_ns,shown_ns` (shown_ns = 시계 레이어가 알려 준 실제 모니터 표시 시각,
monitor_ns = 내다본 모니터 vsync)와 그 앞의 다섯 칸짜리.

"긴 것" 은 앞 프레임과의 간격이 스트림 한 프레임의 1.5배 이상, "몰림" 은 절반 이하.
화면으로 보낸 뒤의 일(SurfaceFlinger 가 버린 프레임, 두 박자 간격, 한 박자 늦은 표시)은 이 기록에 없다 — `--timestats` 로 본다.
모니터에 보인 간격([모니터] 줄)은 present_ns 로 센다: 페이서가 정한 박자다. 그 박자에 실제로 표시됐는지는 `--timestats` 의
`시각표→표시` 가 말한다 (기준 화면이 모니터인 동안은 SurfaceFlinger 의 표시 시각이 곧 모니터의 것이다). 옛 기록은 shown_ns 로 센다.

usage: tools/debug/moon-frames.py frames.csv [--fps 60] [--last 초 [--ago 초]]
           --last N: 기록의 끝에서 N초만 본다. --ago M: 끝의 M초는 빼고 그 앞 N초 (moon-frames.sh 가 SurfaceFlinger 통계와 같은 구간을 고른다)
       tools/debug/moon-frames.py --timestats timestats.txt   (dumpsys SurfaceFlinger --timestats -dump: 영상 레이어와 SurfaceFlinger 전역)
       tools/debug/moon-frames.py --selftest
"""
import csv
import random
import re
import statistics
import sys

MS = 1e6


def load(path):
    rows = []
    with open(path, newline="") as f:
        for r in csv.DictReader(f):
            rows.append({k: int(v) for k, v in r.items()})
    return rows


def window(rows, last_s, ago_s=0.0):
    """기록의 끝에서 ago_s 초를 빼고 그 앞 last_s 초 동안 디코더에 넣은 프레임만. last_s 가 없으면 모두"""
    if not rows or not last_s:
        return rows
    end = rows[-1]["queued_ns"] - ago_s * 1e9
    return [r for r in rows if end - last_s * 1e9 <= r["queued_ns"] <= end]


def frame_ns(rows, fps):
    """스트림 한 프레임의 길이 (ns). fps 를 주지 않으면 디코더에 넣은 간격의 가운데 값에서 읽는다"""
    if fps:
        return 1e9 / fps
    gaps = [b["queued_ns"] - a["queued_ns"] for a, b in zip(rows, rows[1:])]
    med = statistics.median(gaps) if gaps else 1e9 / 60
    return 1e9 / max(1, round(1e9 / med))


def beat_ns(gaps, hint_ns):
    """표시 간격들에서 박자 길이를 읽는다. 60fps 로 오면 가운데 간격이 곧 한 박자지만, 스트림 PC 에서 30·24fps 영상이 돌면
    PC 는 화면이 바뀔 때만 보내 가운데 간격이 두세 박자다 (#285). 그때는 hint_ns(스트림 한 프레임 = 한 박자쯤)로 몇 박자인지 가른다"""
    med = statistics.median(gaps)
    near = [g for g in gaps if abs(g - med) <= 0.2 * med]
    one = statistics.fmean(near) if near else med
    return one / max(1, round(one / hint_ns)) if hint_ns else one


def stage(name, times_ns, period):
    """한 단계의 간격 통계 한 줄"""
    g = [b - a for a, b in zip(times_ns, times_ns[1:])]
    if not g:
        return f"       {name:6s} (프레임이 모자람)"
    long_n = sum(1 for x in g if x >= 1.5 * period)
    bunched = sum(1 for x in g if 0 <= x <= 0.5 * period)
    return (f"       {name:6s} 평균 {statistics.fmean(g) / MS:6.2f}  흔들림 {statistics.pstdev(g) / MS:5.2f}"
            f"  최대 {max(g) / MS:6.1f} ms  긴 것 {long_n:4d}  몰림 {bunched:4d}")


def analyze(rows, fps=None):
    """분석 결과를 사전으로 (출력은 report)"""
    period = frame_ns(rows, fps)
    n = len(rows)
    rel = [i for i, r in enumerate(rows) if r["released_ns"]]
    last_rel = rel[-1] if rel else -1
    not_released = [i for i in range(n) if not rows[i]["released_ns"] and i < last_rel]

    def is_long(x):
        return x >= 1.5 * period

    # 화면으로 보낸 간격이 긴 자리마다: 앞 단계(PC·망)에서 이미 벌어졌나, 디코더나 박자를 기다리는 줄에서 벌어졌나
    late_causes = {"스트림 PC 가 건너뜀": 0, "망에서 늦음": 0, "디코더·줄에서 늦음": 0}
    late_at, bunched_at = [], []
    for x, y in zip(rel, rel[1:]):
        gap = rows[y]["released_ns"] - rows[x]["released_ns"]
        if 0 <= gap <= 0.5 * period:
            bunched_at.append(y)
        if not is_long(gap):
            continue
        late_at.append(y)
        span = range(x + 1, y + 1)
        if any(is_long((rows[i]["pc_ms"] - rows[i - 1]["pc_ms"]) * MS) for i in span):
            late_causes["스트림 PC 가 건너뜀"] += 1
        elif any(is_long((rows[i]["received_ms"] - rows[i - 1]["received_ms"]) * MS) for i in span):
            late_causes["망에서 늦음"] += 1
        else:
            late_causes["디코더·줄에서 늦음"] += 1

    return {"period": period, "n": n, "rel": rel, "not_released": not_released,
            "late_at": late_at, "bunched_at": bunched_at, "late_causes": late_causes}


def monitor(rows, hint_ns=None):
    """모니터 표시 시각으로 본 모니터 기준 끊김. 표시 시각이 모자라면 None. hint_ns = 스트림 한 프레임의 길이를 알 때 (beat_ns).
    표시 시각은 페이서가 정한 박자의 것(present_ns, #217: 기준 화면이 모니터일 때 모니터 표시 시각)이고, 옛 기록은 시계 레이어가
    알려 준 것(shown_ns, #173)이다. 간격은 시각표를 달아 보낸 프레임을 보낸 순서대로 이웃끼리 잰다. 둘 중 하나라도 표시 시각이
    없으면 그 간격은 모름으로 둔다 (그 사이를 건너 재면 표시 시각을 못 받은 것이 끊김으로 세어진다)"""
    by_plan = bool(rows) and "present_ns" in rows[0]
    if by_plan:
        rows = [dict(r, shown_ns=r["present_ns"], monitor_ns=0) for r in rows]
    sent = [r for r in rows if r.get("released_ns") and r.get("latch_ns")]
    shown = [r for r in sent if r.get("shown_ns")]
    if len(shown) < 8:
        return None
    pairs = [(a, b) for a, b in zip(sent, sent[1:]) if a.get("shown_ns") and b.get("shown_ns")]
    gaps = [b["shown_ns"] - a["shown_ns"] for a, b in pairs]
    if len(gaps) < 4:
        return None
    period = beat_ns(gaps, hint_ns)
    m = {"period": period, "shown": len(shown), "unknown": len(sent) - len(shown), "by_plan": by_plan,
         "same": 0, "one": 0, "two": 0, "more": 0, "pause": 0, "off_grid": 0, "jank_ns": [], "pc_skips": 0}
    for (a, b), g in zip(pairs, gaps):
        steps = round(g / period)
        if abs(g - steps * period) > period / 8:
            m["off_grid"] += 1          # vsync 격자에 놓이지 않는 간격: release fence 가 모니터 것이 아닐 수 있다 (F-24)
        elif steps == 1:
            m["one"] += 1
        elif steps > 6:
            m["pause"] += 1             # 0.1초 넘게: 영상이 쉰 것 (끊김으로 세지 않는다)
        else:
            # 겹침 = 앞 프레임과 같은 모니터 vsync (앞 장은 모니터에 나오지 못했다), 2x = 모니터 vsync 하나에 새 장이 없었다
            m["same" if steps <= 0 else "two" if steps == 2 else "more"] += 1
            m["jank_ns"].append(b["queued_ns"])
            # 스트림 PC 가 프레임을 건너뛴 자리: 표시할 프레임이 없었다 (페이서가 고를 수 있는 일이 아니다)
            if steps >= 2 and (b["pc_ms"] - a["pc_ms"]) * MS >= 1.5 * period:
                m["pc_skips"] += 1
    m["janks"] = m["same"] + m["two"] + m["more"]
    # 끊김이 몰린 구간 (#217): 가장 나쁜 1초. 폰 박자마다 모니터가 다시 합성되면 8초마다 몇 초씩 몰아서 끊긴다 (F-28)
    by_sec = {}
    for t in m["jank_ns"]:
        by_sec[t // 1_000_000_000] = by_sec.get(t // 1_000_000_000, 0) + 1
    m["worst_sec"] = max(by_sec.values(), default=0)
    m["seconds"] = (shown[-1]["shown_ns"] - shown[0]["shown_ns"]) / 1e9
    planned = [r for r in shown if r.get("monitor_ns")]
    m["planned"] = len(planned)
    m["surprised"] = sum(1 for r in planned if abs(r["shown_ns"] - r["monitor_ns"]) > period / 2)
    delays = [(r["shown_ns"] - r["latch_ns"]) / MS for r in shown]
    m["delay"] = (min(delays), max(delays))
    # 디코더에 넣은 때부터 모니터에 표시될 때까지: 페이싱끼리 견줄 지연은 이것이다. SurfaceFlinger 통계의 표시 시각(post2present)은
    # 폰 박자의 것이라, 모니터 vsync 에 맞추느라 폰 박자를 늦게 고른 만큼 길게 나오지만 모니터에 보이는 때는 그만큼 늦지 않다
    waits = [(r["shown_ns"] - r["queued_ns"]) / MS for r in shown]
    m["wait"] = (statistics.fmean(waits), max(waits))
    # 화면으로 보내지 않은 프레임 (페이서가 버렸다): 표시 간격에는 드러나지 않지만 장면 하나가 빠진 끊김이다
    last = max((i for i, r in enumerate(rows) if r.get("released_ns")), default=-1)
    unsent = [i for i in range(max(last, 0)) if not rows[i].get("released_ns")]
    m["unsent"] = len(unsent)
    m["unsent_flood"] = len(flooded(rows, unsent))
    return m


def cadence(rows, frame, beat):
    """스트림 PC 에서 영상이 돌 때의 박자 (#285). PC 는 화면이 바뀔 때만 프레임을 보내므로 30fps 영상은 두 프레임마다, 24fps 는
    2·3 프레임을 번갈아 온다. 두 가지를 센다:
      PC 쪽 — PC 가 찍은 간격(프레임 수)이 그 영상의 꼴에서 벗어난 자리. 브라우저가 가상 디스플레이의 vsync 에 영상을 못 맞춘 것이라
              폰이 고칠 수 없다 (60fps 영상이면 한 장 건너뜀, 30fps 면 1·3)
      폰 쪽 — 화면에 놓인 간격(박자 수)이 PC 간격과 다른 자리. 페이서가 박자를 달리 고른 것이다 (2·2 로 온 것을 3·1 로 보임)
    frame = 스트림 한 프레임(ns), beat = 박자(ns, 표시 시각이 없으면 None). 프레임이 모자라면 None"""
    if len(rows) < 8:
        return None
    seconds = (rows[-1]["pc_ms"] - rows[0]["pc_ms"]) / 1e3
    steps = []      # 이웃한 프레임의 PC 간격 (프레임 수). 번호가 이어진 것만
    for a, b in zip(rows, rows[1:]):
        if b["frame"] == a["frame"] + 1:
            steps.append(round((b["pc_ms"] - a["pc_ms"]) * MS / frame))
    live = [k for k in steps if 1 <= k <= 6]
    if len(live) < 8 or seconds <= 0:
        return None
    hist = {k: live.count(k) for k in sorted(set(live))}
    share = lambda ks: sum(hist.get(k, 0) for k in ks) / len(live)  # noqa: E731
    # 꼴의 fps 는 스트림 fps 에서 (#389: 144fps 스트림의 '프레임마다' 는 144fps 다. 60fps 스트림이면 60·30·24)
    fps = 1e9 / frame
    if share((1,)) >= 0.8:
        kind, want = f"{fps:.0f}fps 꼴 (프레임마다)", (1,)
    elif share((2,)) >= 0.8:
        kind, want = f"{fps / 2:.0f}fps 꼴 (두 프레임마다)", (2,)
    elif share((2, 3)) >= 0.8:
        kind, want = f"{fps / 2.5:.0f}fps 꼴 (2·3 프레임)", (2, 3)
    else:
        kind, want = "섞임 (꼴을 못 정함)", None
    c = {"seconds": seconds, "fps": len(rows) / seconds, "hist": hist, "pause": sum(1 for k in steps if k > 6), "kind": kind,
         "pc_off": sum(v for k, v in hist.items() if k not in want) if want else None,
         "longer": 0, "shorter": 0, "compared": 0, "off_ns": []}
    if beat:
        sent = [r for r in rows if r.get("released_ns") and r.get("latch_ns") and r.get("present_ns")]
        for a, b in zip(sent, sent[1:]):
            k = round((b["pc_ms"] - a["pc_ms"]) * MS / frame)
            d = round((b["present_ns"] - a["present_ns"]) / beat)
            if not 1 <= k <= 6:
                continue
            c["compared"] += 1
            if d != k:
                c["longer" if d > k else "shorter"] += 1
                c["off_ns"].append(b["queued_ns"])
    return c


def report_cadence(rows, frame, beat, out=sys.stdout):
    c = cadence(rows, frame, beat)
    if c is None:
        return None
    p = lambda *x: print(*x, file=out)  # noqa: E731
    per_min = lambda n: n * 60 / c["seconds"]  # noqa: E731
    p(f"[영상 박자] 스트림 PC 가 보낸 프레임 초당 {c['fps']:.2f} — {c['kind']}. PC 간격(프레임 수): "
      + " · ".join(f"{k}칸 {v}" for k, v in c["hist"].items()) + f" · 쉼(6칸 넘게) {c['pause']}")
    if c["pc_off"] is not None:
        p(f"         PC 쪽: 꼴에서 벗어난 간격 {c['pc_off']} (분당 {per_min(c['pc_off']):.1f}) — 브라우저·캡처가 가상 디스플레이에 못 맞춘 자리 (폰이 고칠 수 없다)")
    if c["compared"]:
        off = c["longer"] + c["shorter"]
        p(f"         폰 쪽: 화면에 놓인 간격이 PC 간격과 다른 자리 {off} (늘어남 {c['longer']} · 줄어듦 {c['shorter']}, 분당 {per_min(off):.1f})"
          f" / 견준 간격 {c['compared']} — 페이서가 박자를 달리 고른 자리. 영상(30·24fps)의 끊김은 `모니터 기준 끊김` 이 아니라 이 값으로 본다")
    return c


def flooded(rows, unsent):
    """안 보낸 프레임 가운데 몰려 온 것 (#217): 그 프레임까지 0.3초 안에, 받은 간격이나 PC 가 찍은 간격이 한 프레임 반을
    넘게 벌어진 자리가 있다 (망이 멈췄다가 한꺼번에 왔거나 PC 가 쉬었다). 그 뒤에 쏟아진 프레임은 표시할 vsync 가 없어 버린다:
    페이서가 고를 수 있는 일이 아니다. 나머지가 페이서의 몫이다 (스트림이 모니터보다 빠르다, 줄이 깊어졌다)"""
    period = frame_ns(rows, None)
    out = []
    for i in unsent:
        j = i
        while j > 0 and (rows[i]["received_ms"] - rows[j]["received_ms"]) * MS <= 300 * MS:
            if (rows[j]["received_ms"] - rows[j - 1]["received_ms"]) * MS >= 1.5 * period \
                    or (rows[j]["pc_ms"] - rows[j - 1]["pc_ms"]) * MS >= 1.5 * period:
                out.append(i)
                break
            j -= 1
    return out


def report_monitor(rows, out=sys.stdout, hint_ns=None):
    p = lambda *x: print(*x, file=out)  # noqa: E731
    m = monitor(rows, hint_ns)
    if m is None:
        p("[모니터] 표시 시각이 없다 — 자체 페이서가 아니거나(`moon \"set pacing\"` 을 비워 기본으로) 박자를 정한 프레임이 모자란다")
        return m
    per_min = m["janks"] * 60 / m["seconds"] if m["seconds"] > 0 else 0.0
    who = "페이서가 정한 박자로 본" if m["by_plan"] else "시계 레이어가 본"
    p(f"[모니터] {who} 표시 {m['shown']}장 (모니터 주기 {m['period'] / MS:.4f} ms = {1e9 / m['period']:.3f} Hz):"
      f" 표시 간격 1x {m['one']} · 2x {m['two']} · 3x+ {m['more']} · 겹침 {m['same']} · 쉼 {m['pause']} · 격자 밖 {m['off_grid']}")
    p(f"         모니터 기준 끊김 {m['janks']} (분당 {per_min:.1f}) + 화면으로 안 보낸 프레임 {m['unsent']} = {m['janks'] + m['unsent']}"
      f" | 표시 시각을 못 받은 프레임 {m['unknown']} | 집힘→표시 {m['delay'][0]:.2f}~{m['delay'][1]:.2f} ms")
    p(f"         안 보낸 프레임 가운데 망·PC 가 멈췄다가 몰려 온 것 {m['unsent_flood']} · 그 밖(페이서가 고른 것) {m['unsent'] - m['unsent_flood']}"
      f" → 몰려 온 것을 뺀 합 {m['janks'] + m['unsent'] - m['unsent_flood']} | 끊김 가운데 스트림 PC 가 프레임을 건너뛴 자리 {m['pc_skips']}"
      f" | 끊김이 가장 몰린 1초에 {m['worst_sec']}")
    p(f"         넣음→모니터 표시 평균 {m['wait'][0]:.1f} ms (최대 {m['wait'][1]:.1f}) — 페이싱끼리의 지연은 이 값으로 견준다")
    if m["by_plan"]:
        p("         기준 화면이 모니터일 때만 모니터 기준이다 (4 의 Pacesetter Display 가 모니터인지). 그 박자에 실제로 표시됐는지는 3 의"
          " SurfaceFlinger 통계로: `시각표→표시` 가 5~12ms 에 모이고 `버린 프레임` 이 0 이어야 한다 — 아니면 그 수를 끊김에 더한다")
    elif m["planned"]:
        p(f"         페이서가 모니터 vsync 를 내다본 {m['planned']}장 가운데 다른 vsync 에 표시 {m['surprised']}")
    else:
        p("         페이서는 폰 박자만으로 정했다 (옛 기록: set clock measure, 또는 모니터 시계가 잠기지 않음)")
    return m


def rate(values, unit_per_s):
    """고른 간격으로 본 초당 프레임 수: (끝 - 처음) / (개수 - 1)"""
    if len(values) < 2 or values[-1] == values[0]:
        return 0.0
    return (len(values) - 1) * unit_per_s / (values[-1] - values[0])


def steady_rate(rows):
    """스트림 PC 가 프레임을 찍는 주사율: 이어진 프레임(번호가 하나 늘고 간격이 한 프레임 반 안)의 PC 간격만으로 잰다.
    PC 가 쉬거나 망에서 잃은 자리를 빼야 맞다 — 전체 시간을 장수로 나누면 그만큼 느리게 나온다
    (11-30 실기의 "59.884fps" 는 60.000fps 에 PC 가 133ms 쉰 것이었다, F-28). 앱의 FrameTrace.streamCadence 와 같은 잣대다
    (앱은 그 간격의 80% 가 한 값에 모였을 때만 주사율로 본다, #270)"""
    period = frame_ns(rows, None)
    gaps = [b["pc_ms"] - a["pc_ms"] for a, b in zip(rows, rows[1:])
            if b["frame"] == a["frame"] + 1 and 0 < (b["pc_ms"] - a["pc_ms"]) * MS < 1.5 * period]
    return len(gaps) * 1e3 / sum(gaps) if gaps else 0.0


def report(rows, fps=None, out=sys.stdout):
    a = analyze(rows, fps)
    period, n, rel = a["period"], a["n"], a["rel"]
    p = lambda *x: print(*x, file=out)  # noqa: E731
    if n < 2:
        p("프레임이 모자람 (스트림이 붙어 영상이 오는 중에 moon frames 를 보냈는지 확인)")
        return a
    seconds = (rows[-1]["queued_ns"] - rows[0]["queued_ns"]) / 1e9
    p(f"프레임 흐름 분석: {n}장, {seconds:.1f}초, 스트림 한 프레임 {period / MS:.3f} ms")
    p(f"[박자] 스트림 PC {rate([r['pc_ms'] for r in rows], 1e3):.3f} fps (PC 가 찍은 시각)"
      f" · 받음 {rate([r['received_ms'] for r in rows], 1e3):.3f} fps · 쉰 자리를 뺀 스트림 {steady_rate(rows):.3f} fps")

    p("[간격] 단계 (ms)")
    p(stage("PC", [r["pc_ms"] * MS for r in rows], period))
    p(stage("받음", [r["received_ms"] * MS for r in rows], period))
    p(stage("내보냄", [rows[i]["released_ns"] for i in rel], period))
    held = {i: (rows[i]["released_ns"] - rows[i]["queued_ns"]) / MS for i in rel}
    if rel:
        t = list(held.values())
        p(f"       넣음→내보냄(디코드 + 박자를 기다린 시간) 평균 {statistics.fmean(t):.1f}  흔들림 {statistics.pstdev(t):.2f}  최대 {max(t):.1f} ms")

    p(f"[빠짐] 디코더에 넣고 화면으로 안 보냄 {len(a['not_released'])}")
    p(f"[내보냄이 늦은 원인] 긴 것 {len(a['late_at'])}번: " + " · ".join(f"{k} {v}" for k, v in a["late_causes"].items()))
    p("[표시] 화면으로 보낸 뒤(버린 프레임·두 박자 간격·한 박자 늦은 표시)는 이 기록에 없다: SurfaceFlinger 통계로 본다 (moon-frames.sh 의 3)")
    a["monitor"] = report_monitor(rows, out, period if fps else None)
    a["cadence"] = report_cadence(rows, period, (a["monitor"] or {}).get("period"), out)

    t0 = rows[0]["queued_ns"]
    sec_of = lambda i: int((rows[i]["queued_ns"] - t0) // 1_000_000_000)  # noqa: E731
    last = sec_of(n - 1)
    cols = [[0] * 8 for _ in range(last + 1)]
    held_by = [[] for _ in range(last + 1)]
    for i in range(n):
        s = sec_of(i)
        cols[s][0] += 1
        if i:
            if (rows[i]["pc_ms"] - rows[i - 1]["pc_ms"]) * MS >= 1.5 * period:
                cols[s][1] += 1
            g = (rows[i]["received_ms"] - rows[i - 1]["received_ms"]) * MS
            if g >= 1.5 * period:
                cols[s][2] += 1
            elif 0 <= g <= 0.5 * period:
                cols[s][3] += 1
        if i in held:
            held_by[s].append(held[i])
    for col, where in ((4, a["not_released"]), (5, a["late_at"]), (6, a["bunched_at"])):
        for i in where:
            cols[sec_of(i)][col] += 1
    for t in (a["monitor"] or {}).get("jank_ns", ()):
        cols[min(last, max(0, int((t - t0) // 1_000_000_000)))][7] += 1
    p("[1초마다] 넣음→내보냄 이 천천히 줄다가 한 박자만큼 뛰면 박자를 기다리는 줄의 맥놀이다 (균형 페이싱)."
      " 모니터끊김이 8초마다 몇 초씩 몰리면 폰 박자마다 모니터가 다시 합성되는 것이다 (F-28)")
    p("        초  장수   PC긴 받음긴 받음몰림 안보냄 내보냄긴 내보냄몰림 모니터끊김  넣음→내보냄 ms")
    for s in range(last + 1):
        c, h = cols[s], held_by[s]
        span = f"{min(h):5.1f}~{max(h):5.1f}" if h else "    -"
        p(f"       {s:3d} {c[0]:5d} {c[1]:6d} {c[2]:6d} {c[3]:8d} {c[4]:6d} {c[5]:8d} {c[6]:10d} {c[7]:10d}  {span}")
    return a


# ================= SurfaceFlinger --timestats =================
def timestats_parse(text):
    """`dumpsys SurfaceFlinger --timestats -dump` 를 (전역, 레이어 목록) 으로.
    빈 줄로 나뉜 덩어리마다 `키 = 값` 줄과 `<이름> histogram is as below:` 아래의 `<N>ms=<수>` 들을 읽는다.
    `layerName = ` 이 있는 덩어리가 레이어 하나, 그 앞의 덩어리들이 전역 통계다"""
    globals_, layers = {"hist": {}}, []
    for chunk in re.split(r"\n\s*\n", text):
        block, hist = {"hist": {}}, None
        for line in chunk.splitlines():
            line = line.strip()
            m = re.match(r"(\w+) = (.*)$", line)
            if m:
                block[m.group(1)] = m.group(2)
                hist = None
                continue
            m = re.match(r"(\w+) histogram is as below", line)
            if m:
                hist = block["hist"].setdefault(m.group(1), {})
                continue
            if hist is not None:
                for ms, count in re.findall(r"(\d+)ms=(\d+)", line):
                    hist[int(ms)] = hist.get(int(ms), 0) + int(count)
        if "layerName" in block:
            layers.append(block)
        elif not layers:
            hists = globals_["hist"]
            globals_.update(block)
            hists.update(block["hist"])
            globals_["hist"] = hists
    return globals_, layers


def count(hist, low, high=10**9):
    return sum(c for ms, c in hist.items() if low <= ms <= high)


def mean(hist):
    """표(ms → 수)의 평균. 34ms 위는 칸이 2ms 넘게 벌어져 대강의 값이다"""
    n = sum(hist.values())
    return sum(ms * c for ms, c in hist.items()) / n if n else 0.0


def low(hist):
    return min((ms for ms, c in hist.items() if c), default=0)


def high(hist):
    return max((ms for ms, c in hist.items() if c), default=0)


def report_timestats(text, out=sys.stdout):
    """문라이트 영상 레이어(SurfaceView)의 버린 프레임 수·표시 간격과, 같은 시간의 SurfaceFlinger 전역·같은 앱의 다른 레이어.
    돌려주는 값은 (전역, 영상 레이어들)"""
    p = lambda *x: print(*x, file=out)  # noqa: E731
    g, layers = timestats_parse(text)
    video = [x for x in layers if "SurfaceView" in x["layerName"] and x.get("totalFrames", "0") != "0"]
    if "missedFrames" in g:
        took = g["hist"].get("frameDuration", {})
        p(f"SF 전역: 프레임 {g.get('totalFrames', '?')} · 놓친 프레임 {g['missedFrames']} · GPU 합성 {g.get('clientCompositionFrames', '?')}"
          f" · 한 프레임에 쓴 시간 평균 {g.get('averageFrameDuration', '?')}, 6ms 이상 {count(took, 6)}"
          f" · 주사율 바뀜 {g.get('refreshRateSwitches', '?')}")
    if not video:
        p("SurfaceFlinger 통계에 SurfaceView 레이어가 없다 (통계를 켠 동안 영상이 움직였는지, 원본 timestats.txt 확인)")
        return g, video
    for x in video:
        p2p = x["hist"].get("present2present", {})
        p(f"SF 레이어 {x['layerName']} (화면 {x.get('displayRefreshRate', '?')}·그리기 {x.get('renderRate', '?')})")
        p(f"  표시한 프레임 {x.get('totalFrames', '?')} · 버린 프레임(표시 전에 다음 것이 덮음) {x.get('droppedFrames', '?')}"
          f" · 평균 {x.get('averageFPS', '?')} fps")
        if p2p:
            p(f"  표시 간격 {sum(p2p.values())}개: 한 박자(≤24ms) {count(p2p, 0, 24)} · 두 박자(25~41ms) {count(p2p, 25, 41)} · 더 김(≥42ms) {count(p2p, 42)}")
        else:
            p("  표시 간격 표가 없다 (원본 timestats.txt 확인)")
        sent = x["hist"].get("post2present", {})
        if sum(sent.values()):
            p(f"  보낸 뒤 표시까지(post2present) 평균 {mean(sent):.1f} ms ({low(sent)}~{high(sent)})"
              " — 페이싱끼리의 지연은 `넣음→내보냄` + 이 값으로 견준다")
        d2p = x["hist"].get("desired2present", {})
        if sum(d2p.values()):
            early = int(x.get("totalFrames", "0") or 0) - sum(d2p.values())
            p(f"  시각표→표시(desired2present) 평균 {mean(d2p):.1f} ms: 0~4ms {count(d2p, 0, 4)} · 5~12ms {count(d2p, 5, 12)}"
              f" · 13~20ms {count(d2p, 13, 20)} · 21~29ms {count(d2p, 21, 29)} · 30ms 넘게 {count(d2p, 30)}"
              f" · 시각표보다 먼저 {max(0, early)}")
            p("    (자체 페이서는 표시될 박자의 반 박자 앞을 시각표로 단다: 제 박자에 표시되면 8ms, 한 박자 늦으면 25ms,"
              " 먼저 표시되면 시각표가 듣지 않은 것. 다른 페이싱의 시각표는 보낸 시각이나 디코더에 넣은 시각이다)")
        l2p = x["hist"].get("latch2present", {})
        if l2p:
            # 문턱은 1.5 박자 (60Hz 25ms, 120Hz 12.5ms). 칸은 내림한 ms 라 60Hz 의 24ms 까지가 한 박자다
            try:
                edge = int(1500 / float(x.get("displayRefreshRate", "60").split()[0]))
            except (ValueError, ZeroDivisionError, IndexError):
                edge = 25
            late, all_ = count(l2p, edge), sum(l2p.values())
            p(f"  집힌 뒤 표시까지: 한 박자 {all_ - late} · 두 박자 넘게 {late} ({100 * late / max(1, all_):.1f}%, 문턱 {edge}ms)"
              " (두 박자는 SurfaceFlinger·HWC 가 그 프레임을 한 박자 늦게 내보낸 것 — 같은 화면의 다른 레이어를 본다)")
    # 같은 앱의 다른 레이어: 영상과 같은 화면에 함께 올라가 표시를 늦출 수 있다 (모니터 창을 다시 그리는 커서, F-23)
    uids = {x.get("uid") for x in video}
    for x in layers:
        if x in video or x.get("uid") not in uids or int(x.get("totalFrames", "0") or 0) < 30:
            continue
        gpu = x["hist"].get("post2acquire", {})
        p(f"같은 앱의 다른 레이어 {x['layerName']}: {x['totalFrames']}프레임 · 올린 뒤 GPU 가 2ms 넘게 걸려 끝난 것 {count(gpu, 3)}"
          f" (가장 늦은 것 {max([ms for ms, c in gpu.items() if c] or [0])}ms) · 줄이 밀린 것 {x.get('appBufferStuffingJankyFrames', '?')}")
    return g, video


# ================= 자체 시험 =================
def synth(secs=30, fps=60.0, jitter_ms=1.5, seed=1, pc_skip=(), late=(), slow=()):
    """가짜 기록. pc_skip 의 프레임 앞에서 PC 가 한 장을 건너뛰고, late 의 프레임은 망에서 14ms 늦고,
    slow 의 프레임은 디코더가 20ms 늦게 내놓는다"""
    random.seed(seed)
    period = 1e9 / fps
    rows, slot = [], 0
    for k in range(int(secs * fps)):
        if k in pc_skip:
            slot += 1
        made = slot * period
        got = made + 5 * MS + (14 * MS if k in late else 0)
        queued = got + 0.3 * MS
        released = queued + 10 * MS + random.gauss(0, jitter_ms) * MS + (20 * MS if k in slow else 0)
        rows.append({"frame": k, "pc_ms": int(made / MS), "received_ms": int(got / MS), "queued_ns": int(queued),
                     "released_ns": int(released), "latch_ns": 0, "monitor_ns": 0, "shown_ns": 0})
        slot += 1
    # 디코더는 순서대로 내놓는다
    for a, b in zip(rows, rows[1:]):
        b["released_ns"] = max(b["released_ns"], a["released_ns"] + 100_000)
    return rows


def selftest():
    import io
    quiet = io.StringIO()

    # 고르게 온 기록: 어느 단계에도 긴 것이 없다
    a = report(synth(jitter_ms=0.5), out=quiet)
    assert not a["late_at"] and not a["not_released"], a
    assert "SurfaceFlinger 통계로 본다" in quiet.getvalue()

    # 영상 꼴의 fps 는 스트림 fps 에서 (#389): 144fps 스트림의 프레임마다는 144fps 꼴, 두 프레임마다는 72fps 꼴
    every2 = lambda rows: [dict(r, frame=i) for i, r in enumerate(rows[::2])]  # noqa: E731  PC 가 두 박자마다 보낸 기록
    at144 = synth(secs=5, fps=144.0)
    assert cadence(at144, 1e9 / 144, None)["kind"] == "144fps 꼴 (프레임마다)"
    assert cadence(every2(at144), 1e9 / 144, None)["kind"] == "72fps 꼴 (두 프레임마다)"
    assert cadence(every2(synth(secs=5)), 1e9 / 60, None)["kind"] == "30fps 꼴 (두 프레임마다)"

    # 화면으로 보낸 간격이 벌어진 자리마다 가장 앞 단계의 원인을 고른다
    a = report(synth(jitter_ms=0.0, pc_skip={600}, late={300, 900}, slow={1200}), out=quiet)
    assert a["late_causes"] == {"스트림 PC 가 건너뜀": 1, "망에서 늦음": 2, "디코더·줄에서 늦음": 1}, a["late_causes"]
    assert len(a["bunched_at"]) == 3, a["bunched_at"]   # 망·디코더에서 늦은 프레임 뒤의 것은 바짝 붙어 나간다

    # 모니터 기준 (#173): 표시 시각이 없는 기록은 없다고 적는다
    assert a["monitor"] is None and "[모니터] 표시 시각이 없다" in quiet.getvalue()
    # 표시 시각이 있는 기록: 모니터 vsync 16.6804ms 마다 한 장, 그 가운데 한 번은 한 vsync 가 비고(2x), 한 번은 두 장이 한 vsync 에(겹침),
    # 한 장은 표시 시각을 못 받았고(그 양옆 간격은 세지 않는다), 한 장은 내다본 것보다 한 vsync 뒤에 표시됐다
    rows = synth(secs=10, jitter_ms=0.0)
    vsync, slot = 16_680_400, 0
    for k, r in enumerate(rows):
        slot += 2 if k == 100 else 0 if k == 200 else 1
        r["latch_ns"] = r["released_ns"] + 5_000_000
        r["shown_ns"] = 0 if k == 300 else 1_000_000_000 + slot * vsync
        r["monitor_ns"] = r["shown_ns"] - (vsync if k == 400 else 0)
    quiet = io.StringIO()
    m = report_monitor(rows, out=quiet)
    assert abs(m["period"] - vsync) < 100 and m["two"] == 1 and m["same"] == 1 and m["janks"] == 2, m
    assert m["unknown"] == 1 and m["one"] == len(rows) - 1 - 2 - 2, m
    assert m["surprised"] == 1 and m["off_grid"] == 0, m
    assert "모니터 주기 16.6804 ms = 59.951 Hz" in quiet.getvalue() and "모니터 기준 끊김 2 (분당 12.0)" in quiet.getvalue(), quiet.getvalue()
    # 페이서가 버린 프레임은 표시 간격에 드러나지 않는다: 따로 세어 더한다. 지연은 디코더에 넣은 때부터 모니터 표시까지
    assert m["unsent"] == 0 and "+ 화면으로 안 보낸 프레임 0 = 2" in quiet.getvalue(), quiet.getvalue()
    assert abs(m["wait"][0] - statistics.fmean((r["shown_ns"] - r["queued_ns"]) / MS for r in rows if r["shown_ns"])) < 1e-6, m
    # 이 가짜 기록에서는 프레임을 하나 빼면 그 모니터 vsync 도 빈다 (진짜 페이서는 다음 프레임을 그 자리에 보낸다): 2x 하나 + 안 보낸 것 하나
    rows[150]["released_ns"] = rows[150]["shown_ns"] = 0
    m = monitor(rows)
    assert m["unsent"] == 1 and m["janks"] == 3, m
    # 안 보낸 프레임 가르기 (#217): 망이 멈췄다가 몰려 온 뒤 0.3초 안에 버린 것은 페이서가 고른 것이 아니다
    assert m["unsent_flood"] == 0 and m["worst_sec"] == 1, m
    for r in rows[500:520]:
        r["received_ms"] += 200            # 0.2초 멈췄다가 스무 장이 한꺼번에
    rows[503]["released_ns"] = rows[503]["shown_ns"] = rows[510]["released_ns"] = rows[510]["shown_ns"] = 0
    m = report_monitor(rows, out=quiet)
    assert m["unsent"] == 3 and m["unsent_flood"] == 2, m
    assert "몰려 온 것 2 · 그 밖(페이서가 고른 것) 1" in quiet.getvalue(), quiet.getvalue()
    # 스트림 주사율은 이어진 프레임만으로 잰다: PC 가 넉 장을 건너뛴 기록도 60.00 이다 (전체를 장수로 나누면 59.6)
    skipped = synth(secs=10, jitter_ms=0.0, pc_skip=(50, 51, 52, 53))
    assert abs(steady_rate(skipped) - 60.0) < 0.05 and rate([r["pc_ms"] for r in skipped], 1e3) < 59.7
    # 옛 빌드의 기록(새 칸이 없다)도 읽는다
    old = [{k: v for k, v in r.items() if k not in ("latch_ns", "monitor_ns", "shown_ns")} for r in rows]
    assert monitor(old) is None
    # 지금 빌드의 기록 (#217): 페이서가 정한 박자의 표시 시각(present_ns)으로 센다. 박자 하나가 빈 자리(2x)와, 스트림 PC 가
    # 한 장을 건너뛰어 빈 자리(이것도 2x 지만 페이서의 몫이 아니다)
    rows = synth(secs=10, jitter_ms=0.0, pc_skip={300})
    slot = 0
    for k, r in enumerate(rows):
        slot += 2 if k in (100, 300) else 1
        r["latch_ns"] = 1_000_000_000 + (slot - 1) * vsync
        r["present_ns"] = r["latch_ns"] + vsync
        del r["monitor_ns"], r["shown_ns"]
    quiet = io.StringIO()
    m = report_monitor(rows, out=quiet)
    assert m["by_plan"] and m["two"] == 2 and m["janks"] == 2 and m["pc_skips"] == 1 and m["unknown"] == 0, m
    assert abs(m["delay"][0] - vsync / MS) < 1e-6 and abs(m["delay"][1] - vsync / MS) < 1e-6, m
    assert "페이서가 정한 박자로 본 표시 600장" in quiet.getvalue() and "스트림 PC 가 프레임을 건너뛴 자리 1" in quiet.getvalue(), quiet.getvalue()
    assert "기준 화면이 모니터일 때만" in quiet.getvalue(), quiet.getvalue()

    # 화면으로 보내지 않은 프레임 (끝쪽의 아직 디코더 안에 있는 것은 세지 않는다)
    rows = synth(secs=5, jitter_ms=0.0)
    rows[100]["released_ns"] = 0
    rows[-1]["released_ns"] = 0
    assert analyze(rows)["not_released"] == [100]

    # 구간 고르기: 끝의 1초를 빼고 그 앞 2초
    rows = synth(secs=10, jitter_ms=0.0)
    part = window(rows, 2, 1)
    assert 119 <= len(part) <= 122, len(part)
    assert abs((rows[-1]["queued_ns"] - part[-1]["queued_ns"]) / 1e9 - 1) < 0.02
    assert window(rows, None) is rows

    # 옛 기록(표시 시각 열이 더 있는 것)도 읽는다
    assert analyze([dict(r, presented_ns=0) for r in synth(secs=2)])["n"] == 120

    # SurfaceFlinger --timestats (11-29 S24U 실측의 모양: 빈 줄로 나뉜 덩어리, 표는 한 줄에 `<N>ms=<수>` 들)
    sample = """SurfaceFlinger TimeStats:
Legacy stats are as follows:
statsStart = 100
totalFrames = 1807
missedFrames = 15
clientCompositionFrames = 0
refreshRateSwitches = 0
presentToPresent histogram is as below:
16ms=1801 33ms=6
averageFrameDuration = 4.603 ms
frameDuration histogram is as below:
1ms=92 2ms=541 3ms=618 5ms=47 6ms=33 15ms=69 16ms=50

Global aggregated jank payload (Timeline stats):
displayRefreshRate = 60 fps
renderRate = 60 fps
totalTimelineFrames = 1728

displayRefreshRate = 60 fps
renderRate = 60 fps
uid = 10051
layerName = 2507699 SurfaceView[]@0(BLAST)#35776
packageName = 
totalFrames = 1795
droppedFrames = 10
averageFPS = 61.986
present2present histogram is as below:
0ms=0 16ms=1781 33ms=14
latch2present histogram is as below:
15ms=1046 16ms=526 30ms=28 32ms=195
desired2present histogram is as below:
0ms=0 7ms=20 8ms=1700 9ms=30 24ms=3 25ms=40
post2present histogram is as below:
17ms=95 25ms=700 33ms=1000
post2acquire histogram is as below:
0ms=1795

displayRefreshRate = 60 fps
renderRate = 60 fps
uid = 10051
layerName = VRI-$_11747#35773
packageName = 
totalFrames = 1723
droppedFrames = 0
appBufferStuffingJankyFrames = 231
post2acquire histogram is as below:
0ms=767 1ms=70 2ms=26 3ms=35 29ms=30 30ms=8

displayRefreshRate = 60 fps
renderRate = 60 fps
uid = 10099
layerName = com.other.app/Main#1
totalFrames = 500

displayRefreshRate = 60 fps
renderRate = 60 fps
uid = 10051
layerName = none
totalFrames = 0
"""
    g, video = report_timestats(sample, out=quiet)
    text = quiet.getvalue()
    assert g["missedFrames"] == "15" and len(video) == 1 and video[0]["droppedFrames"] == "10", (g, video)
    assert video[0]["hist"]["present2present"] == {0: 0, 16: 1781, 33: 14}, video[0]["hist"]
    assert "놓친 프레임 15 · GPU 합성 0" in text and "6ms 이상 152" in text, text
    assert "한 박자(≤24ms) 1781 · 두 박자(25~41ms) 14 · 더 김(≥42ms) 0" in text, text
    assert "집힌 뒤 표시까지: 한 박자 1572 · 두 박자 넘게 223" in text, text
    assert "보낸 뒤 표시까지(post2present) 평균 29.0 ms (17~33)" in text, text
    assert "0~4ms 0 · 5~12ms 1750 · 13~20ms 0 · 21~29ms 43 · 30ms 넘게 0 · 시각표보다 먼저 2" in text, text
    assert "VRI-$_11747#35773: 1723프레임 · 올린 뒤 GPU 가 2ms 넘게 걸려 끝난 것 73 (가장 늦은 것 30ms) · 줄이 밀린 것 231" in text, text
    assert "com.other.app" not in text, "다른 앱의 레이어는 보이지 않는다"
    assert report_timestats("SurfaceFlinger TimeStats:\n", out=quiet)[1] == []

    # 프레임 길이는 기록에서 읽는다
    assert abs(frame_ns(synth(secs=5, fps=30.0), None) - 1e9 / 30) < 1
    print("moon-frames.py 자체 시험 통과")


def main(argv):
    if len(argv) >= 2 and argv[1] == "--selftest":
        selftest()
        return 0
    if len(argv) >= 3 and argv[1] == "--timestats":
        with open(argv[2], errors="replace") as f:
            report_timestats(f.read())
        return 0
    if len(argv) < 2 or argv[1].startswith("-"):
        print(__doc__, file=sys.stderr)
        return 2
    opt = lambda name: float(argv[argv.index(name) + 1]) if name in argv else None  # noqa: E731
    report(window(load(argv[1]), opt("--last"), opt("--ago") or 0.0), opt("--fps"))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
