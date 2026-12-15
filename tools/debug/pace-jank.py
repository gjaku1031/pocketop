#!/usr/bin/env python3
"""모니터 기준 끊김: wayland.log 의 pace 줄(10초마다 여섯 줄, #13 ADR-0019)을 읽어 합친다. 폰 없이 돈다 (받아 오기는 monitor-jank.sh).

usage: pace-jank.py [--since HH:MM:SS] [--skip N] [--last N] [--period-ms P] [wayland.log]   (파일이 없으면 표준 입력)

`dumpsys SurfaceFlinger --latency` 는 기준 화면의 표시 시각이라, 기준이 폰이면 모니터에서 같은 장이 두 번 보인 것을 못 본다 (F-24).
여기서 세는 것은 화면 레이어의 release fence 로 본 "모니터 vsync 마다 새 장이 몇 장 올라왔나":
  끊김 = 새 장이 보통 장 수만큼 올라오지 않은 vsync (0장 = 앞 장이 한 vsync 더 보임, 더 많음 = 그만큼 건너뜀).
그 10초의 release fence 가 모니터 vsync 격자에 놓였을 때만 믿는다 (줄의 `근거 release fence: 믿을 수 있음`).
못 믿는 10초는 합계에서 빼고, 시계 없이 센 수(신호 시각 수)로 낸 추정을 따로 적는다 — 추정은 판정에 쓰지 않는다.
`모니터 기준 끊김` 줄이 없는 옛 로그(c58b811 까지)는 `모니터 표시` 줄의 수로 같은 조건을 다시 따져 센다 (줄 끝에 `옛 줄`).

게스트가 화면보다 빨리 그리는지도 같이 본다 (#181, F-26): 끊김 수는 vsync 마다 새 장이 왔는지만 보므로, 게스트가 모니터의
두 배로 그려 절반이 버려져도 0 이다. `게스트가 보낸 장` 줄(없는 옛 로그는 그 묶음 바로 앞의 `stats` 줄)에서 읽는다.
  guest-rate: windows <게스트 수가 있는 10초 줄 수> screen <화면에 올린 장> guest <게스트가 보낸 장> ratio <배> double <박자 사이에 두 장 이상 온 수, 모르면 ?> verdict <ok|fast>
  verdict fast = 게스트가 화면의 1.1배 넘게 보냄.

마지막 줄 (스크립트가 읽기 좋은 꼴):
  monitor-jank: windows <10초 줄 수> trusted <믿는 줄 수> jank <끊김 합> seconds <본 시간> per_min <분당>
믿는 줄이 하나도 없으면(pace 줄이 없음 포함) `못 잼` 을 적고 종료 코드 3 — 그때 마지막 줄의 0 은 끊김 없음이 아니다 (#157).
"""
import argparse
import re
import sys

TIME = re.compile(r"^(\d\d:\d\d:\d\d\.\d+)\s+pace\s+최근 10초: (.*)$")
# 같은 10초의 stats 줄은 그 묶음의 `모드` 줄 바로 앞에, `게스트가 보낸 장` 줄은 묶음 끝에 찍힌다 (compositor.c on_stats_timer).
# 한 번에 찍지만 줄마다 시각을 따로 읽어 1 ms 씩 다르고 초가 넘어가기도 한다: 시각이 같은지가 아니라 `모드` 줄에서 이만큼 안인지로 묶는다
STATS = re.compile(r"^(\d\d:\d\d:\d\d\.\d+)\s+stats\s+last 10 s: (\d+) frames on screen .*?\| (\d+) GPU frames from games")
SAME_BATCH_MS = 5000
GUEST = re.compile(r"^게스트가 보낸 장 (\d+) \(화면에 올린 장 (\d+)\) \| 박자 사이에 0장 (\d+) · 1장 (\d+) · 2장 (\d+) · 3장\+ (\d+) \| "
                   r"게스트에 알린 주기 ([\d.]+) ms")
# 게스트가 화면보다 이만큼 넘게 보내면 빨리 그리는 것으로 본다 (60Hz 에 120fps 는 2배, 정상은 1배 아래)
GUEST_FAST = 1.1
MODE = re.compile(r"^모드 (\S+?)\(오프셋 ([+-][\d.]+) ms\) \| 모니터 박자 (\d+) 번 .*?, 폰 박자 (\d+) 번")
SHOWN = re.compile(r"^모니터 표시 ([\d.]+) ms \(([\d.]+) Hz, ([^,)]+)")
SPANS = re.compile(r"표시 간격 1x (\d+) · 2x (\d+) · 3x\+ (\d+) · 쉼 (\d+), 한 vsync 에 겹침 (\d+)")
FIT = re.compile(r"표본 (\d+), 위상 오차 ([\d.]+)/[\d.]+ ms, 보정 (\d+) 번, 빗나감 (\d+), 다시 시작 (\d+)")
# 믿는 조건: android/app/src/main/cpp/pocketoppace/monitor_pace.c 의 monitor_trusted 와 같은 값
TRUST_MIN_SAMPLES, TRUST_ERR_MS, TRUST_SAME_GRID_MS = 30, 0.1, 0.005
PHONE = re.compile(r"^폰 박자 ([\d.]+) ms \(")
JANK = re.compile(r"^모니터 기준 끊김 (\S+) \| vsync 마다 새 장 0장 (\d+) · 1장 (\d+) · 2장 (\d+) · 3장\+ (\d+) \(보통 (\d)장\) \| 근거 release fence: (.*)$")
FREE = re.compile(r"^격자 없이 센 release fence: 신호 시각 (\d+) 개 \(쉼 빼고 ([\d.]+) s\), 한 시각에 1개 (\d+) · 2개 (\d+) · 3개\+ (\d+) \| "
                  r"앞 시각과 사이 8 ms 쯤 (\d+) · 17 ms 쯤 (\d+) · 25 ms 쯤 (\d+) · 33 ms 쯤 (\d+) · 더 긺 (\d+) · 쉼 (\d+) \| 신호한 곳 (.*)$")


def clock_ms(stamp):
    """줄 머리의 HH:MM:SS.mmm 을 그날의 ms 로"""
    hms, frac = stamp.split(".")
    h, m, s = (int(x) for x in hms.split(":"))
    return ((h * 60 + m) * 60 + s) * 1000 + int(frac[:3].ljust(3, "0"))


def same_batch(earlier_ms, later_ms):
    """두 줄이 on_stats_timer 한 번에 찍힌 것인가 (자정을 넘어가도)"""
    return (later_ms - earlier_ms) % 86400000 < SAME_BATCH_MS


def windows(lines):
    """pace 줄을 10초 묶음으로. 한 묶음은 `모드` 줄에서 시작한다"""
    out, cur, stats = [], None, None
    for line in lines:
        m = TIME.match(line.rstrip("\n"))
        if not m:
            hit = STATS.match(line)
            if hit:
                stats = (clock_ms(hit.group(1)), int(hit.group(2)), int(hit.group(3)))
            continue
        stamp, text = m.groups()
        at, now = stamp.split(".")[0], clock_ms(stamp)
        hit = MODE.match(text)
        if hit:
            cur = {"at": at, "ms": now, "mode": hit.group(1), "offset": hit.group(2), "monitor_ticks": int(hit.group(3)), "phone_ticks": int(hit.group(4))}
            # 바로 앞의 stats 줄만 이 묶음 것이다 (한 번 쓰면 버린다: 다음 묶음에 붙지 않게)
            if stats and same_batch(stats[0], now):
                cur["screen"], cur["guest"] = stats[1], stats[2]
            stats = None
            out.append(cur)
            continue
        if cur is None:
            continue
        hit = GUEST.match(text)
        if hit:
            # 이 묶음의 `모드` 줄 뒤 첫 줄만. pace 줄이 쉬는 10초(`모드` 줄 없음)의 게스트 줄이 앞 묶음에 붙지 않게
            if "per_tick" not in cur and same_batch(cur["ms"], now):
                g = hit.groups()
                cur["guest"], cur["screen"] = int(g[0]), int(g[1])
                cur["per_tick"] = [int(x) for x in g[2:6]]
                cur["told_ms"] = float(g[6])
            continue
        hit = SHOWN.match(text)
        if hit:
            cur["period_ms"], cur["locked"] = float(hit.group(1)), hit.group(3) == "맞음"
            cur["raised"] = "의 1/" in text
            spans, fit = SPANS.search(text), FIT.search(text)
            if spans:
                cur["spans"] = [int(x) for x in spans.groups()]
            if fit:
                cur["fit"] = [float(x) for x in fit.groups()]
            continue
        hit = PHONE.match(text)
        if hit:
            cur["phone_ms"] = float(hit.group(1))
            continue
        hit = JANK.match(text)
        if hit:
            cur["frames"] = [int(x) for x in hit.groups()[1:5]]
            cur["usual"] = int(hit.group(6))
            cur["basis"] = hit.group(7)
            cur["trusted"] = hit.group(7).startswith("믿을 수 있음")
            cur["jank"] = int(hit.group(1)) if hit.group(1).isdigit() else None
            continue
        hit = FREE.match(text)
        if hit:
            g = hit.groups()
            cur["instants"], cur["active_s"] = int(g[0]), float(g[1])
            cur["batch"] = [int(x) for x in g[2:5]]
            cur["gaps"] = [int(x) for x in g[5:11]]
            cur["from"] = g[11]
    return out


def legacy(w, first_raised):
    """`모니터 기준 끊김` 줄이 없는 옛 묶음을 `모니터 표시` 줄의 수로 다시 센다 (monitor_trusted 와 같은 조건).
    옛 줄에는 3x+ 가 몇 vsync 였는지와 주기를 올린 때가 없다: 3x+ 는 2 vsync 로(적게 잡음), 주기를 올린 표시가 처음 나온
    묶음은 그 10초에 올린 것으로 본다"""
    if "spans" not in w or "fit" not in w:
        return False
    one, two, more, _pause, dup = w["spans"]
    samples, rms, corrected, missed, restarted = w["fit"]
    why = []
    if corrected < TRUST_MIN_SAMPLES:
        w["frames"], w["usual"], w["trusted"], w["jank"], w["basis"] = [0, 0, 0, 0], 1, False, None, "못 잼 — 표본 %d" % corrected
        return True
    if not w["locked"]:
        why.append("시계 못 맞춤")
    if restarted:
        why.append("시계 다시 시작 %d 번" % restarted)
    if first_raised:
        why.append("이 10초에 주기를 올림")
    if missed > 2 and missed > samples / 50:
        why.append("격자 밖 표본 %d" % missed)
    if rms > TRUST_ERR_MS:
        why.append("위상 오차 %.3f ms" % rms)
    if not one and two + more >= TRUST_MIN_SAMPLES:
        why.append("1x 간격이 없음")
    if w.get("phone_ms") and w["period_ms"] > 0:
        slow, fast = max(w["period_ms"], w["phone_ms"]), min(w["period_ms"], w["phone_ms"])
        k = round(slow / fast)
        apart = abs(slow - k * fast) / k
        if apart < TRUST_SAME_GRID_MS:
            why.append("폰 박자와 같은 격자 (주기 차 %.1f us)" % (apart * 1000))
    # 겹침은 한 vsync 에 더 온 장 수다. 옛 줄로는 vsync 별로 못 나누니 겹친 만큼을 2장짜리 vsync 로 본다
    two_up = min(dup, one + two + more)
    w["frames"] = [int(two + 2 * more), int(one + two + more - two_up), int(two_up), 0]
    w["usual"] = 2 if w["frames"][2] > w["frames"][1] else 1
    w["trusted"] = not why
    w["jank"] = sum(w["frames"]) - w["frames"][w["usual"]] if not why else None
    w["basis"] = ("믿을 수 있음" if not why else "못 믿음 — " + ", ".join(why)) + " (옛 줄)"
    return True


def estimate(w, period_ms):
    """시계 없이 낸 추정: 신호 시각 하나 = 모니터 vsync 하나로 보고, 쉼을 뺀 시간에 있었을 vsync 수에서 신호 시각 수를 뺀다
    (새 장 없는 vsync). 여기에 보통과 다른 수가 풀린 시각을 더한다. 주기를 모르거나 격자 없는 줄이 없으면 None"""
    if not period_ms or "gaps" not in w:
        return None
    steps = sum(w["gaps"][:5])   # 쉼이 아닌 사이의 수
    if steps < 30:
        return None
    empty = max(0, round(w["active_s"] * 1000.0 / period_ms - steps))
    usual = max(range(3), key=lambda i: w["batch"][i])
    return empty + sum(w["batch"]) - w["batch"][usual]


def guest_rate(ws):
    """게스트가 보낸 장 수를 화면에 올린 장 수와 견준다 (#181, F-26). 게스트 수가 없는 로그(게스트 프레임이 없던 10초뿐)는 아무것도 안 쓴다"""
    have = [w for w in ws if "guest" in w]
    if not have:
        return
    screen, guest = sum(w["screen"] for w in have), sum(w["guest"] for w in have)
    per = [w["per_tick"] for w in have if "per_tick" in w]
    double = sum(p[2] + p[3] for p in per) if len(per) == len(have) else None
    told = sorted({w["told_ms"] for w in have if "told_ms" in w})
    ratio = guest / screen if screen else 0.0
    fast = screen > 0 and ratio > GUEST_FAST
    text = "게스트가 보낸 장 %d / 화면에 올린 장 %d (%.2f배)" % (guest, screen, ratio)
    if double is not None:
        text += ", 박자 사이에 두 장 이상 %d 번" % double
    if told:
        text += ", 게스트에 알린 주기 %s ms" % "·".join("%.3f" % t for t in told)
    if fast:
        text += " — 게스트가 화면보다 빨리 그린다: 남는 장은 버려진다 (F-26, 알린 주기가 모니터 주기보다 짧은지 본다)"
    print(text)
    print("guest-rate: windows %d screen %d guest %d ratio %.2f double %s verdict %s"
          % (len(have), screen, guest, ratio, "?" if double is None else double, "fast" if fast else "ok"))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--since", help="이 시각(HH:MM:SS, 줄의 시각)부터의 줄만")
    ap.add_argument("--skip", type=int, default=0, help="앞의 N 묶음을 뺀다 (첫 10초 줄은 재기 시작하기 전의 시간을 담고 있다)")
    ap.add_argument("--last", type=int, help="마지막 N 묶음만")
    ap.add_argument("--period-ms", type=float, help="추정에 쓸 모니터 주기 (없으면 믿을 수 있는 줄에서 읽는다)")
    ap.add_argument("log", nargs="?")
    args = ap.parse_args()
    lines = open(args.log, encoding="utf-8", errors="replace") if args.log else sys.stdin
    ws, raised = [], False
    for w in windows(lines):
        # 옛 묶음의 폰 박자 줄은 모니터 표시 줄 뒤에 온다: 묶음을 다 읽은 뒤에 따진다
        if "frames" in w or legacy(w, w.get("raised", False) and not raised):
            ws.append(w)
        raised = raised or w.get("raised", False)
    if args.since:
        ws = [w for w in ws if w["at"] >= args.since]
    ws = ws[args.skip:]
    if args.last:
        ws = ws[-args.last:]
    if not ws:
        print("pace-jank: 못 잼 — pace 줄이 없다 (화면 레이어에 프레임이 있을 때만 10초마다 나온다: 모니터에 움직이는 화면이 있었나)")
        print("monitor-jank: windows 0 trusted 0 jank 0 seconds 0.0 per_min 0.0")
        return 3
    period = args.period_ms or next((w["period_ms"] for w in reversed(ws) if w["trusted"] and "period_ms" in w), None)
    jank = seconds = 0.0
    trusted = est_total = est_n = 0
    for w in ws:
        f = w["frames"]
        head = "%s  모드 %s%s 폰 %s" % (w["at"], w["mode"], "" if float(w["offset"]) == 0 else w["offset"],
                                     "%.0fHz" % (1000.0 / w["phone_ms"]) if w.get("phone_ms") else "?")
        hist = "0장 %d · 1장 %d · 2장 %d · 3장+ %d (보통 %d장)" % (f[0], f[1], f[2], f[3], w["usual"])
        if w["trusted"]:
            trusted += 1
            jank += w["jank"]
            seconds += sum(f) * w.get("period_ms", 0.0) / 1000.0
            print("%s  끊김 %d  | %s%s" % (head, w["jank"], hist, "  (옛 줄)" if w["basis"].endswith("(옛 줄)") else ""))
        else:
            e = estimate(w, period)
            note = ""
            if e is not None:
                est_total += e
                est_n += 1
                note = "  | 추정 %d (신호 시각 %d, 한 시각에 %d·%d·%d개, 사이 8·17·25·33ms·더 긺 %s)" % (
                    e, w["instants"], w["batch"][0], w["batch"][1], w["batch"][2], "·".join(str(x) for x in w["gaps"][:5]))
            print("%s  끊김 모름 — %s%s" % (head, w["basis"], note))
    per_min = jank * 60.0 / seconds if seconds > 0 else 0.0
    if trusted:
        print("합계: 믿을 수 있는 10초 줄 %d/%d, 모니터 기준 끊김 %d / %.1f 초 (분당 %.1f)" % (trusted, len(ws), jank, seconds, per_min))
    else:
        # 기계 줄의 0 은 "끊김 없음" 이 아니다 (#157: 못 잰 것을 per_min 0.0 성공으로 읽어 측정 하나를 버렸다). 종료 코드 3 으로도 알린다
        print("합계: 못 잼 — 믿을 수 있는 10초 줄 0/%d (아래 줄의 0 은 끊김 없음이 아니다)" % len(ws))
    if est_n:
        print("못 믿는 줄 %d 개의 추정 합 %d (모니터 주기 %.4f ms 로 셈; 신호 시각 하나가 모니터 vsync 하나라는 가정 — 판정에 쓰지 않는다)"
              % (est_n, est_total, period))
    elif not period and any(not w["trusted"] and "gaps" in w for w in ws):
        print("못 믿는 줄의 추정은 못 냄 (모니터 주기를 모름: 믿을 수 있는 줄이 하나도 없으면 --period-ms 로 준다)")
    guest_rate(ws)
    print("monitor-jank: windows %d trusted %d jank %d seconds %.1f per_min %.1f" % (len(ws), trusted, jank, seconds, per_min))
    return 0 if trusted else 3


if __name__ == "__main__":
    sys.exit(main())
