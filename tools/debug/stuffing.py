#!/usr/bin/env python3
"""한 장 밀린 화면 보기 (F-80): SurfaceFlinger 가 집은 뒤 표시까지 한 박자인가 두 박자인가, 보낸 장이 줄을 섰나.

usage: stuffing.py <pace-raw.tsv | mouse-lag.tsv>...
       stuffing.py --selftest

  pace-raw.tsv   데스크탑 화면 레이어 (pocketop "debug pace raw 40 12")
  mouse-lag.tsv  커서 레이어 (pocketop "debug mouse lag 40 12", 안드로이드 15 부터 집은 때가 있다)
  문라이트 영상은 tools/debug/moon-frames.sh 의 "집힌 뒤 표시까지" 줄이 같은 것을 센다 (코덱의 표시 소식은 쓸 수 없다, F-22)

읽는 법
  밀린 장 %      집음→표시가 1.5 박자를 넘는 것. 이 장들은 한 박자(120Hz 8.3 ms) 늦게 보인다
  밀린 시간 %    화면이 움직인 시간 가운데 밀린 채였던 몫. 사람이 겪는 것은 이쪽이다 (쉰 시간은 빼고 센다)
  줄에 선 장 %   보낸 뒤 한 박자 안에 못 집힌 장. 밀림과 따로 한 박자를 더 늦춘다. 장마다 보낸 때를 적은 기록에만 나온다
  멈춤           앞 장이 보통 간격보다 한 박자 넘게 더 보인 자리. 보통 간격은 가장 흔한 것이다 (120fps 는 1 박자, 120Hz 의 60fps 영상은 2 박자)
  건너뛴 장      게스트가 보냈는데 화면에 안 나간 장
  밀림은 아무것도 안 바꿔도 몇십 초씩 있다 없다 한다. 두 가지를 견줄 때는 번갈아 여러 번 잰다

마지막 줄마다 (기계가 읽는다): stuffing: kind <desktop|cursor> frames <장> period_ms <박자> stuffed_pct <%> stuffed_time_pct <%> moving_s <초> queued_pct <%, 모르면 -1> onsets <새로 밀림> holes <멈춤> lost <건너뛴 장> seconds <길이>
쓸 장이 없으면 종료 코드 3.
"""
import statistics as st
import sys

PAUSE_BEATS = 6      # 이보다 길게 비면 멈춤이 아니라 화면이 쉰 것
QUEUE_NS = 600_000   # 보냄→집음이 한 박자보다 이만큼 넘게 길면 줄을 선 것 (cpp/pocketoppace/monitor_pace.c 의 QUEUED_NS 와 같은 값)


def read(path):
    """(종류, [(집은 때, 표시된 때)], 게스트 장, 박자 ns, {집은 때: 보낸 때})"""
    with open(path, encoding="utf-8", errors="replace") as f:
        lines = [l.rstrip("\n") for l in f]
    head = next((l for l in lines if l and not l.startswith("#")), "")
    if head.startswith("seq\t"):
        col = {n: i for i, n in enumerate(head.split("\t"))}
        hz = next((float(l.split("모니터 ")[2].split("Hz")[0]) for l in lines if l.startswith("# 조건") and l.count("모니터 ") >= 2), 0)
        got = {}
        for l in lines:
            c = l.split("\t")
            if l.startswith("#") or len(c) < len(col) or c[0] == "seq" or c[col["how"]] not in "DS":
                continue
            latch, shown = int(c[col["latch_ns"]]), int(c[col["shown_ns"]])
            if latch > 0 and shown > latch:
                got[latch] = shown
        return "cursor", sorted(got.items()), [], 1e9 / hz if hz else 0, {}
    latch, shown, guest, ticks, sent = {}, {}, [], [], {}
    for l in lines:
        c = l.split("\t")
        if l.startswith("#") or len(c) < 5:
            continue
        kind, seq, t, u = c[0], int(c[1]), int(c[2]), int(c[3])
        if kind == "C" and u > 0:
            latch[seq] = u
            if len(c) > 5 and c[5].startswith("sent:"):
                sent[u] = int(c[5][5:])
        elif kind == "P":
            shown[seq] = max(t, shown.get(seq, 0))
        elif kind == "G":
            guest.append(t)
        elif kind == "T":
            ticks.append(t)
    gaps = [b - a for a, b in zip(ticks, ticks[1:]) if 0 < b - a < 40_000_000]
    pairs = sorted((latch[s], shown[s]) for s in latch if s in shown and shown[s] > latch[s])
    return "desktop", pairs, guest, st.median(gaps) if gaps else 0, sent


def holes(shown, period):
    """(보통 간격보다 오래 보인 자리, 보통 간격 박자)"""
    gaps = [(b, round((b - a) / period)) for a, b in zip(shown, shown[1:]) if b - a < PAUSE_BEATS * period]
    usual = st.mode([n for _, n in gaps]) if gaps else 1
    return [b for b, n in gaps if n > usual], usual


def analyze(path, out=print):
    kind, pairs, guest, period, sent = read(path)
    if len(pairs) < 10 or not period:
        out(f"{path}: 집은 때와 표시된 때가 같이 있는 장이 {len(pairs)} (박자 {period / 1e6:.2f} ms): 볼 수 없다")
        return None
    late = [p - l > 1.5 * period for l, p in pairs]
    onsets = sum(1 for a, b in zip(late, late[1:]) if b and not a)
    secs = (pairs[-1][0] - pairs[0][0]) / 1e9
    shown = sorted({p for _, p in pairs})
    empty, usual = holes(shown, period)
    latches = [l for l, _ in pairs]
    lost = max(0, sum(1 for g in guest if latches[0] - period < g < latches[-1] - period) - (len(pairs) - 1)) if guest else 0
    out(f"{path}: {'데스크탑 화면' if kind == 'desktop' else '커서'} {len(pairs)}장, {secs:.1f}초, 박자 {period / 1e6:.3f} ms")
    for name, want in (("한 박자", False), ("두 박자 (밀림)", True)):
        v = [(p - l) / 1e6 for (l, p), x in zip(pairs, late) if x == want]
        if v:
            out(f"  집음→표시 {name}: {len(v)}장 ({100 * len(v) / len(pairs):.1f}%), 가운데 {st.median(v):.2f} ms")
    moving = stuffed = 0
    for (a, _), (b, _), x in zip(pairs, pairs[1:], late):
        if b - a < PAUSE_BEATS * period:
            moving += b - a
            stuffed += (b - a) * x
    time_pct = 100 * stuffed / moving if moving else 0
    out(f"  밀린 시간: 움직인 {moving / 1e9:.1f}초 가운데 {stuffed / 1e9:.1f}초 ({time_pct:.1f}%)")
    waits = [l - sent[l] for l, _ in pairs if l in sent]
    queued = 100 * sum(w > period + QUEUE_NS for w in waits) / len(waits) if waits else -1
    if waits:
        out(f"  줄에 선 장: {queued:.1f}%, 보냄→집음 가운데 {st.median(waits) / 1e6:.2f} ms")
    elif kind == "desktop":
        out("  줄에 선 장: 모름 (장마다 보낸 때가 없는 옛 기록)")
    runs, start = [], None
    for (l, _), x in zip(pairs, late):
        if x and start is None:
            start = l
        elif not x and start is not None:
            runs.append((start, l))
            start = None
    if start is not None:
        runs.append((start, latches[-1]))
    long = sorted(((b - a) / 1e9 for a, b in runs), reverse=True)
    if long:
        out(f"  이어진 밀림 {len(long)}번, 긴 것부터 " + " · ".join(f"{x:.2f}초" for x in long[:6]))
    out(f"  보통 간격 {usual} 박자, 멈춤 {len(empty)}" + (f" · 게스트가 보냈는데 안 나간 장 {lost}" if guest else ""))
    out(f"stuffing: kind {kind} frames {len(pairs)} period_ms {period / 1e6:.4f} stuffed_pct {100 * sum(late) / len(late):.1f}"
        f" stuffed_time_pct {time_pct:.1f} moving_s {moving / 1e9:.1f} queued_pct {queued:.1f} onsets {onsets} holes {len(empty)} lost {lost} seconds {secs:.1f}")
    return {"stuffed": sum(late), "onsets": onsets, "holes": len(empty), "lost": lost, "frames": len(pairs)}


def selftest():
    import os
    import tempfile
    P, T0 = 8_333_333, 1_000_000_000_000
    said = []
    with tempfile.TemporaryDirectory() as d:
        # 데스크탑: 100번째 장부터 밀리고, 200번째 장이 안 나가며 풀린다. 300번째부터 줄을 선다
        rows = [("T", 0, T0 + n * P, 0, 1, "") for n in range(400)]
        for n in range(1, 400):
            latch = T0 + n * P + 480_000
            rows.append(("G", 0, latch - 4_500_000, 0, 0, ""))
            if n == 200:
                continue
            beats = 2 if 100 <= n < 200 else 1
            rows.append(("C", n, latch + beats * P, latch, 2, f"sent:{latch - 3_000_000 - (P if n >= 300 else 0)}"))
            rows.append(("P", n, latch + beats * P - 480_000, latch + beats * P, 1, "display/x"))
        path = os.path.join(d, "pace-raw.tsv")
        with open(path, "w", encoding="utf-8") as f:
            f.write("# pocketop pace raw v1\n" + "".join("\t".join(map(str, r)) + "\n" for r in rows))
        r = analyze(path, said.append)
        # 새로 밀릴 때 한 번 멈춘다(100번째). 풀릴 때는 밀려 있던 앞 장이 그 박자를 메운다
        assert r == {"stuffed": 100, "onsets": 1, "holes": 1, "lost": 1, "frames": 398}, r
        assert holes([0, 2 * P, 4 * P, 7 * P, 8 * P, 10 * P], P) == ([7 * P], 2)  # 60fps 영상: 세 박자만 멈춤이다
        assert any(" stuffed_time_pct 25.4 moving_s 3.3 queued_pct 25.1 " in l for l in said), said
        # 커서: 절반이 밀림
        path = os.path.join(d, "mouse-lag.tsv")
        with open(path, "w", encoding="utf-8") as f:
            f.write("# 조건: 모니터 앱 ubuntu | 폰 화면 60.00Hz | 모니터 120.00Hz 2560x1440\nseq\thow\tlatch_ns\tshown_ns\n")
            for n in range(100):
                latch = T0 + n * P
                f.write(f"{n}\tD\t{latch}\t{latch + (2 if n >= 50 else 1) * P - 900_000}\n{n}\t-\t0\t0\n")
        r = analyze(path, said.append)
        assert r["stuffed"] == 50 and r["onsets"] == 1 and r["frames"] == 100, r
        path = os.path.join(d, "empty.tsv")
        open(path, "w").close()
        assert analyze(path, said.append) is None
    print("stuffing selftest 통과")


def main(argv):
    if argv == ["--selftest"]:
        selftest()
        return 0
    if not argv or argv[0].startswith("-"):
        print(__doc__.strip(), file=sys.stderr)
        return 2
    return 0 if all([analyze(p) for p in argv]) else 3


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
