#!/usr/bin/env python3
"""데스크탑의 "내용" 이 화면에 나오기까지를 단계로 나눈다: 박자 원시 기록(pace-raw.tsv)을 읽는다. 폰 없이 돈다.

usage: content-lag.py <pace-raw.tsv>
       content-lag.py --selftest

커서 화살표는 따로 잰다 (`pocketop "debug mouse lag"`: 커서는 제 레이어라 게스트를 거치지 않는다). 여기서 보는 것은 창 끌기·호버·글자처럼
게스트가 그려 보내는 화면이다:
  포인터 이동을 게스트에 보냄 (I) → 게스트(중첩 KWin)가 새 장을 보냄 (G) → 컴포지터가 그 장을 SurfaceFlinger 로 보냄 (S)
  → SurfaceFlinger 가 집음 (C) → 모니터 표시 (P)
기록은 `pocketop "debug pace raw [초] [기다림초]"` 가 만든다 (열의 뜻: android/app/src/main/cpp/pocketoppace/pace_record.h).
재는 동안 게스트 화면이 계속 바뀌어야 한다 (움직이는 화면, 끌리는 창). 포인터 줄은 포인터가 움직일 때만 나온다:
`pocketop "debug pace raw 20 8; mouse circle 30"` 처럼 같이 건다. 화면이 포인터를 따라 바뀌는 때(끌기, 포인터를 따라 그리는 창)에만
"이동 → 게스트 장" 이 뜻이 있다 — 아니면 그 줄은 우연히 가까운 장과의 사이일 뿐이다.

읽는 법:
  위상은 그 장이 표시된 vsync 에서 거꾸로 센 시간을 박자로 나눈 나머지다 ("vsync 의 몇 ms 앞").
  보냄 → 집음이 한 박자에 가까우면 게스트의 장이 집는 때를 막 지나서 온다: 한 박자를 통째로 기다린다.
  쉰 뒤 첫 이동 = 앞 0.1초에 이동이 없고 앞 0.05초에 게스트 장이 없던 이동. 그 뒤 첫 게스트 장까지가 게스트의 반응 시간이다.

마지막 줄 (기계가 읽는다): content-lag: frames <묶은 장> period_ms <주기> guest_to_shown_ms <가운데> sent_to_latch_ms <가운데> latch_to_shown_ms <가운데>
  p95_ms <도착 → 표시 p95> waited <박자까지 기다린 장> holes <표시가 빈 자리>
묶은 장이 없으면 종료 코드 3.
"""
import bisect
import statistics as st
import sys

QUIET_MOVE_NS = 100_000_000    # 앞에 이만큼 이동이 없었으면 "쉰 뒤 첫 이동"
QUIET_FRAME_NS = 50_000_000    # 그리고 이만큼 게스트 장이 없었어야 한다
MATCH_MAX_PERIODS = 6          # 보냄 → 집음, 집음 → 표시가 이보다 길면 짝이 아니다
MIN_SEND_NS = 1_200_000        # 그리기 시작에서 SurfaceFlinger 에 닿기까지의 바닥. "보낸 뒤" 시각으로 짝지으면 그 시각을 적기 전에
                               # 집힌 장(S24U 에서 13%)을 다음 장의 집음과 짝지어 한 박자 길게 센다 (S24U 실측 바닥 1.6~1.8ms)
ON_ARRIVAL_NS = 300_000        # 도착하고 이 안에 그리기 시작했으면 "받자마자". 아니면 다음 박자까지 기다린 장이다


def read(path):
    """사건을 종류별로: I·G 는 시각 목록, S 는 (시작, 보낸 뒤, aux), C 는 {seq: (콜백, 집음, 보낸 때 또는 0)}, P 는 {seq: 표시 시각}"""
    moves, guest, scenes, done, shown = [], [], [], {}, {}
    with open(path, encoding="utf-8", errors="replace") as f:
        for line in f:
            if line.startswith("#"):
                continue
            p = line.rstrip("\n").split("\t")
            if len(p) < 5:
                continue
            kind, seq, t, u, aux = p[0], int(p[1]), int(p[2]), int(p[3]), int(p[4])
            if kind == "I":
                moves.append(t)
            elif kind == "G":
                guest.append(t)
            elif kind == "S":
                scenes.append((t, u, aux))
            elif kind == "C":
                done[seq] = (t, u, int(p[5][5:]) if len(p) > 5 and p[5].startswith("sent:") else 0)
            elif kind == "P":
                shown[seq] = max(shown.get(seq, 0), t)   # 합쳐진 fence 는 가장 늦은 낱개가 그 fence 의 시각이다
    moves.sort()
    guest.sort()
    scenes.sort()
    return moves, guest, scenes, done, shown


def period_of(times):
    """표시 시각들의 주기 (ns): 이웃 간격 가운데 가장 짧은 무리의 가운데 값. 모르면 0"""
    times = sorted(times)
    gaps = [b - a for a, b in zip(times, times[1:]) if 1_000_000 < b - a < 50_000_000]
    if not gaps:
        return 0
    low = min(gaps)
    return st.median([g for g in gaps if g < low * 1.5])


def chains(guest, scenes, done, shown, period):
    """게스트 장마다 (도착, 그리기 시작, 보낸 뒤, 집음, 표시). 묶지 못한 장은 뺀다. 돌려주는 값: (묶음들, 그려지기 전에 갈린 장 수)"""
    sent = [s for s in scenes if s[2] >= 1]
    starts = [s[0] for s in sent]
    latched = sorted((u, seq) for seq, (_, u, _) in done.items() if u > 0 and seq in shown)
    # 트랜잭션마다 보낸 때를 적은 기록이면 그것으로 짝짓는다. 옛 기록은 보낸 뒤 처음 집힌 것과 짝지으므로 줄에 선 장(F-80)을 한 박자 짧게 센다
    by_sent = sorted((b, u, seq) for seq, (_, u, b) in done.items() if b and u > 0 and seq in shown)
    sent_times = [b for b, _, _ in by_sent]
    latch_times = [u for u, _ in latched]
    out, replaced = [], 0
    for n, g in enumerate(guest):
        i = bisect.bisect_left(starts, g)
        if i >= len(sent):
            continue
        if n + 1 < len(guest) and guest[n + 1] <= sent[i][0]:
            replaced += 1          # 다음 장이 먼저 왔다: 이 장은 화면에 나가지 않았다
            continue
        start, after, _ = sent[i]
        if by_sent:
            j = bisect.bisect_left(sent_times, start)
            if j >= len(by_sent) or sent_times[j] > after:
                continue
            _, latch, seq = by_sent[j]
        else:
            j = bisect.bisect_left(latch_times, start + MIN_SEND_NS)
            if j >= len(latched):
                continue
            latch, seq = latched[j]
        present = shown[seq]
        if latch - start > MATCH_MAX_PERIODS * period or not 0 < present - latch < MATCH_MAX_PERIODS * period:
            continue
        out.append((g, start, after, latch, present))
    return out, replaced


def pct(values, p):
    values = sorted(values)
    return values[min(len(values) - 1, int(len(values) * p))]


def line(name, values_ns, period):
    ms = [v / 1e6 for v in values_ns]
    return (f"  {name:<34} 평균 {st.mean(ms):6.2f} · 가운데 {st.median(ms):6.2f} · p95 {pct(ms, 0.95):6.2f} ms"
            f"  ({st.median(ms) / (period / 1e6):.2f} 박자)")


def phase(name, before_ns, period):
    """표시된 vsync 에서 거꾸로 센 시간의, 박자로 나눈 나머지 (ms): vsync 의 얼마 앞인가"""
    ms = [(b % period) / 1e6 for b in before_ns]
    return f"  {name:<34} vsync 의 {st.median(ms):5.2f} ms 앞 (p5 {pct(ms, 0.05):5.2f} · p95 {pct(ms, 0.95):5.2f})"


def report(path, out=print):
    moves, guest, scenes, done, shown = read(path)
    period = period_of(shown.values())
    out(f"기록: 포인터 이동 {len(moves)} · 게스트 장 {len(guest)} · 보낸 화면 {len(scenes)} · 집힘 {len(done)} · 표시 {len(shown)}"
        + (f" | 표시 주기 {period / 1e6:.4f} ms ({1e9 / period:.2f} Hz)" if period else ""))
    if not guest or not scenes:
        out("게스트 장(G)·보낸 화면(S) 줄이 없다 — 이 줄을 적는 판(#99 뒤)으로 기록했는지, 재는 동안 게스트 화면이 바뀌었는지 본다")
    if not period:
        out("표시 시각(P)이 모자라 주기를 모른다")
    got, replaced = chains(guest, scenes, done, shown, period) if period else ([], 0)
    if not got:
        out("content-lag: frames 0 — 못 잼")
        return 3
    out(f"묶은 장 {len(got)} (그려지기 전에 다음 장에 갈린 것 {replaced})")
    if not any(b for _, _, b in done.values()):
        out("주의: 장마다 보낸 때가 없는 옛 기록이다. 줄에 선 장이 있으면 아래 지연이 한 박자까지 짧다 (F-80)")
    out("단계")
    out(line("게스트 장 도착 → 그리기 시작", [s - g for g, s, a, l, p in got], period))
    out(line("그리기 → SurfaceFlinger 로 보냄", [a - s for g, s, a, l, p in got], period))
    out(line("보냄 → SurfaceFlinger 가 집음", [l - a for g, s, a, l, p in got], period))
    out(line("집음 → 모니터 표시", [p - l for g, s, a, l, p in got], period))
    out(line("게스트 장 도착 → 모니터 표시", [p - g for g, s, a, l, p in got], period))
    direct = [p - g for g, s, a, l, p in got if s - g <= ON_ARRIVAL_NS]
    waited = [p - g for g, s, a, l, p in got if s - g > ON_ARRIVAL_NS]
    out("받자마자 그린 장과 박자까지 기다린 장 (게스트 장 도착 → 모니터 표시)")
    for name, v in (("받자마자", direct), ("기다림", waited)):
        if v:
            out(line(f"{name} ({len(v)})", v, period))
    times = sorted(set(shown.values()))
    holes = sum(1 for x, y in zip(times, times[1:]) if 1.5 * period < y - x < 30 * period)
    out(f"  표시가 한 박자 넘게 빈 자리 {holes} (게스트가 박자마다 새 장을 낼 때만 끊김이다)")
    out("위상")
    out(phase("게스트 장 도착", [p - g for g, s, a, l, p in got], period))
    out(phase("SurfaceFlinger 로 보냄", [p - a for g, s, a, l, p in got], period))
    out(phase("SurfaceFlinger 가 집음", [p - l for g, s, a, l, p in got], period))
    if moves:
        arrive = [c[0] for c in got]
        every, quiet = [], []
        for n, m in enumerate(moves):
            i = bisect.bisect_right(arrive, m)
            if i >= len(got) or arrive[i] - m > 10 * period:
                continue
            every.append((arrive[i] - m, got[i][4] - m))
            k = bisect.bisect_left(guest, m)
            rested = (n == 0 or m - moves[n - 1] >= QUIET_MOVE_NS) and (k == 0 or m - guest[k - 1] >= QUIET_FRAME_NS)
            if rested:
                quiet.append((arrive[i] - m, got[i][4] - m))
        out("포인터 (화면이 포인터를 따라 바뀔 때만 뜻이 있다)")
        if every:
            out(line(f"이동 → 그 뒤 첫 게스트 장 ({len(every)})", [a for a, _ in every], period))
            out(line("이동 → 그 장의 모니터 표시", [b for _, b in every], period))
        if quiet:
            out(line(f"쉰 뒤 첫 이동 → 게스트 장 ({len(quiet)})", [a for a, _ in quiet], period))
            out(line("쉰 뒤 첫 이동 → 모니터 표시", [b for _, b in quiet], period))
        else:
            out("  쉰 뒤 첫 이동이 없다 (게스트의 반응 시간은 못 가른다: 포인터를 멈췄다 움직이기를 되풀이해 잰다)")

    def mid(i, j):
        return st.median([(c[j] - c[i]) / 1e6 for c in got])

    out(f"content-lag: frames {len(got)} period_ms {period / 1e6:.4f} guest_to_shown_ms {mid(0, 4):.2f}"
        f" sent_to_latch_ms {mid(2, 3):.2f} latch_to_shown_ms {mid(3, 4):.2f}"
        f" p95_ms {pct([(c[4] - c[0]) / 1e6 for c in got], 0.95):.2f} waited {len(waited)} holes {holes}")
    return 0


def selftest():
    """만든 기록: 60Hz, 게스트가 vsync 2ms 앞에 장을 보내고, 0.2ms 뒤 그리기 시작, 1ms 그리고, vsync 1ms 뒤에 집혀 다음 vsync 에 표시"""
    import os
    import tempfile
    period, rows = 16_680_400, []
    for n in range(1, 121):
        vsync = 1_000_000_000 + n * period
        g = vsync - 2_000_000
        if n % 30 == 0:
            rows.append(("G", 0, g - 500_000, 0, 0))                         # 그려지기 전에 갈리는 장
        rows.append(("G", 0, g, 0, 0))
        if n == 60:
            rows.append(("S", 0, g + 2_500_000, g + 3_500_000, 1))           # 박자까지 기다렸다 그려 그 vsync 의 집음을 놓친 장: 빈 자리 하나
        else:
            # 90번은 "보낸 뒤" 시각이 집음보다 늦게 적힌 장: 그래도 제 집음과 짝지어야 한다
            rows.append(("S", 0, g + 200_000, g + (3_400_000 if n == 90 else 1_200_000), 1))
            rows.append(("C", n, vsync + 3_000_000, vsync + 1_000_000, 3))
            rows.append(("P", n, vsync + period, vsync + period + 100_000, 1))
        if n % 12 == 0:
            rows.append(("I", 0, g - 6_000_000, 0, 0))                        # 0.2초마다 한 번 = 쉰 뒤 첫 이동이 아니다 (게스트 장이 이어진다)
    rows.append(("S", 0, 5_000_000_000, 5_000_100_000, 0))                    # 내보낸 것 없는 화면은 세지 않는다
    with tempfile.NamedTemporaryFile("w", suffix=".tsv", delete=False, encoding="utf-8") as f:
        f.write("# pocketop pace raw v1\n")
        for r in sorted(rows, key=lambda r: r[2]):
            f.write("\t".join(str(x) for x in r) + "\t-\n")
        path = f.name
    lines = []
    try:
        code = report(path, lines.append)
    finally:
        os.unlink(path)
    text = "\n".join(lines)
    want = ["묶은 장 120 (그려지기 전에 다음 장에 갈린 것 4)",
            "content-lag: frames 120 period_ms 16.6804 guest_to_shown_ms 18.68 sent_to_latch_ms 1.80 latch_to_shown_ms 15.68",
            "기다림 (1)", " waited 1 holes 1", "p95_ms 18.68",
            "vsync 의  2.00 ms 앞", "vsync 의  0.80 ms 앞", "vsync 의 15.68 ms 앞",
            "이동 → 그 뒤 첫 게스트 장 (10)", "쉰 뒤 첫 이동이 없다"]
    bad = [w for w in want if w not in text]
    if code != 0 or bad:
        print(text)
        print("selftest 실패:", bad or f"종료 코드 {code}")
        return 1
    empty = []
    with tempfile.NamedTemporaryFile("w", suffix=".tsv", delete=False, encoding="utf-8") as f:
        f.write("# 빈 기록\nM\t0\t1\t2\t0\t-\n")
        path = f.name
    try:
        code = report(path, empty.append)
    finally:
        os.unlink(path)
    if code != 3 or "못 잼" not in empty[-1]:
        print("\n".join(empty))
        print("selftest 실패: 빈 기록이 종료 코드 3 이 아니다")
        return 1
    # 줄에 선 장: 보낸 다음다음 집는 때에 집힌다. 보낸 때를 적은 기록만 그 한 박자를 본다
    for with_sent, want_ms in ((True, "35.36"), (False, "18.68")):
        rows = []
        for n in range(1, 121):
            vsync = 1_000_000_000 + n * period
            rows += [f"G\t0\t{vsync - 2_000_000}\t0\t0\t-", f"S\t0\t{vsync - 1_800_000}\t{vsync - 800_000}\t1\t-",
                     f"C\t{n}\t{vsync + period + 3_000_000}\t{vsync + period + 1_000_000}\t3\t" + (f"sent:{vsync - 1_000_000}" if with_sent else "-"),
                     f"P\t{n}\t{vsync + 2 * period}\t{vsync + 2 * period}\t1\tx"]
        with tempfile.NamedTemporaryFile("w", suffix=".tsv", delete=False, encoding="utf-8") as f:
            f.write("\n".join(rows) + "\n")
            path = f.name
        queued = []
        try:
            report(path, queued.append)
        finally:
            os.unlink(path)
        text = "\n".join(queued)
        if f"guest_to_shown_ms {want_ms} " not in text or ("주의: 장마다" in text) == with_sent:
            print(text)
            print(f"selftest 실패: 줄에 선 장 (보낸 때 {'있음' if with_sent else '없음'})")
            return 1
    print("content-lag selftest 통과")
    return 0


if __name__ == "__main__":
    if len(sys.argv) == 2 and sys.argv[1] == "--selftest":
        sys.exit(selftest())
    if len(sys.argv) != 2 or sys.argv[1].startswith("-"):
        print(__doc__.strip().split("\n\n")[1])
        sys.exit(2)
    sys.exit(report(sys.argv[1]))
