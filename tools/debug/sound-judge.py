#!/usr/bin/env python3
"""시험음을 만들고, 녹음한 것이 그 시험음인지·언제 얼마나 끊겼는지 판정한다 (#96). 폰에 붙는 일은 sound-test.sh 가 한다.

usage: sound-judge.py tone <파일.wav> [초=60] [--gap <시각>:<길이 초>]…
       sound-judge.py record <포트> <초> app|mic|any     scrcpy 서버(adb forward 된 포트)에서 받아 판정
       sound-judge.py volume                             표준 입력의 `dumpsys audio` 에서 미디어 음량
종료: 0 통과, 1 소리 문제, 2 쓰는 법, 3 잴 수 없음

시험음은 0.1초마다 높이가 바뀌는 사인파다. 여덟 높이를 이어진 두 개의 짝이 한 바퀴(5.6초) 안에서 한 번만 나오게 늘어놓아,
0.2초만 들어도 시험음의 어디인지 안다. 그래서 무음뿐 아니라 무음 없이 건너뛴 것도 찾는다. 크기와 위상은 이어져서
정상일 때 크기가 일정하다.
녹음은 메모리에만 두고 파일로 쓰지 않는다. 라이브러리 없이 돈다.
"""
import array
import math
import operator
import socket
import struct
import sys
import time
import wave
from statistics import median

RATE = 48000
# 50Hz 의 배수라 20ms 창에서 서로 새지 않는다. 폰 스피커와 마이크가 잘 다루는 자리
TONES = (900, 1150, 1400, 1650, 1950, 2250, 2550, 2900)
STEP = 10          # 한 높이의 길이 (칸)
HOP_MS = 10        # 판정의 한 칸
LEVEL = 0.25       # 시험음의 크기 (-12 dBFS)
WARMUP = 0.5       # 녹음을 켤 때 안드로이드가 소리 길을 다시 잇는다. 그동안은 버린다
OK, BAD, USAGE, UNSURE = 0, 1, 2, 3
WORD = {OK: "통과", BAD: "소리 문제", UNSURE: "잴 수 없음"}
# (앞, 뒤) 짝 56개가 한 번씩만 나오고, 같은 높이는 다섯 자리 안에 되풀이되지 않는다 (한 높이로 이어지는 소리와 방의 울림에 덜 헷갈리게)
ORDER = [int(c) for c in "04125631074530627503267135246172340165470215736420514376"]
CYCLE = len(ORDER) * STEP
AT = [ORDER[i // STEP] for i in range(CYCLE)]   # 시험음의 칸 → 높이


def tone(seconds, gaps=()):
    """시험음 (48kHz 모노 s16). gaps: (시각, 길이) 마다 소리를 멈췄다 이어서 낸다"""
    out, phase, per = array.array("h"), 0.0, RATE * STEP * HOP_MS // 1000
    for i in range(math.ceil(seconds * RATE / per)):
        w = 2 * math.pi * TONES[ORDER[i % len(ORDER)]] / RATE
        out.extend(round(32767 * LEVEL * math.sin(phase + w * n)) for n in range(per))
        phase = (phase + w * per) % (2 * math.pi)
    for at, length in sorted(gaps):
        p = round(at * RATE)
        out[p:p] = array.array("h", bytes(2 * round(length * RATE)))
    return out[:round(seconds * RATE)]


def write_wav(path, samples):
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(samples.tobytes())


# ---------------------------------------------------------------- 분석

def rms(xs):
    return math.sqrt(sum(map(operator.mul, xs, xs)) / len(xs)) if len(xs) else 0.0


def db(level):
    return 20 * math.log10(max(level, 1e-3) / 32768)


def powers(x):
    """칸마다 (여덟 높이의 세기, 창 전체의 세기). 16kHz 로 줄이고, 방의 낮은 소음을 덜려고 앞 표본을 뺀다"""
    y = [a + b + c for a, b, c in zip(x[0::3], x[1::3], x[2::3])]
    y = list(map(operator.sub, y[1:], y))
    hop = 16 * HOP_MS
    win = 2 * hop
    table = [([math.cos(2 * math.pi * f * n / 16000) for n in range(win)],
              [math.sin(2 * math.pi * f * n / 16000) for n in range(win)]) for f in TONES]
    out = []
    for i in range(0, len(y) - win + 1, hop):
        s = y[i:i + win]
        out.append(([(sum(map(operator.mul, s, c)) ** 2 + sum(map(operator.mul, s, d)) ** 2) * 2 / win for c, d in table],
                    sum(map(operator.mul, s, s))))
    return out


def follow(heard):
    """칸마다 들린 높이(모르면 None) → 칸마다 시험음의 몇 번째 칸인지. 자리를 옮기려면 0.25초어치는 더 맞아야 한다 (한 높이로 이어지는 소리를 좇지 않게)"""
    stay, back = [0] * CYCLE, []
    for t, h in enumerate(heard):
        top = max(range(CYCLE), key=stay.__getitem__)
        jump = stay[top] - 25
        back.append((top, [s < jump for s in stay]))
        stay = [max(s, jump) for s in stay]
        if h is not None:
            turn = t % CYCLE
            stay = [s + (1 if tone_ == h else -1) for s, tone_ in zip(stay, AT[turn:] + AT[:turn])]
    o, path = max(range(CYCLE), key=stay.__getitem__), []
    for top, moved in reversed(back):
        path.append(o)
        if moved[o]:
            o = top
    path.reverse()
    return path   # 자리 = (칸 + path[칸]) % CYCLE


def runs(flags, least):
    """참이 least 개 넘게 이어진 곳 [(처음, 끝)]"""
    out, start = [], None
    for i, f in enumerate([*flags, False]):
        if f and start is None:
            start = i
        elif not f and start is not None:
            if i - start >= least:
                out.append((start, i))
            start = None
    return out


def moved(a, b):
    return (b - a + CYCLE // 2) % CYCLE - CYCLE // 2


def lost_note(path, hit, a, b):
    """칸 a~b 의 무음 앞뒤로 시험음이 이어졌는지, 그동안 지나갔는지"""
    before = next((i for i in range(min(a, len(hit)) - 1, -1, -1) if hit[i]), None)
    after = next((i for i in range(max(b, 0), len(hit)) if hit[i]), None)
    if before is None or after is None:
        return ""
    gone = (b - a) + moved(path[before], path[after])
    return " · 멈췄다 이어서 남" if abs(gone) <= 2 else f" · 그사이 소리 {gone * HOP_MS}ms 가 빠짐"


def jumps(path, hit, gaps, least, near=3):
    """무음 없이 자리가 바뀐 곳 [(칸, ms)]. 무음에서 near 칸 안의 것은 그 무음의 일로 본다"""
    out, last = [], None
    for i, h in enumerate(hit):
        if not h:
            continue
        if last is not None:
            d = moved(path[last], path[i])
            if abs(d) >= least and not any(a - near <= i and last <= b + near for a, b in gaps):
                out.append((i, d * HOP_MS))
        last = i
    return out


def judge_app(x, sides=None):
    """폰 안 녹음. x 는 48kHz 모노"""
    block = RATE // 500   # 2ms
    env = [rms(x[i:i + block]) for i in range(0, len(x) - block + 1, block)]
    if not env:
        return UNSURE, ["녹음이 비어 있음"]
    loud = sorted(env)[len(env) * 9 // 10]
    if db(loud) < -70:
        return BAD, ["소리가 없음 (녹음이 모두 무음)"]
    lines = [f"크기 {db(loud):.0f} dBFS"]
    silent = runs([e < loud / 10 for e in env], 3)
    ps = powers(x)
    quiet = (loud / 10) ** 2 * 320 * 9 / 8   # powers 는 표본 셋을 더하고 차이를 낸 값이라 어림이다
    heard = []
    for p, total in ps:
        k = max(range(len(p)), key=p.__getitem__)
        heard.append(k if total > quiet and p[k] >= total / 2 else None)
    path = follow(heard)
    hit = [h is not None and h == AT[(t + path[t]) % CYCLE] for t, h in enumerate(heard)]
    share = sum(hit) / max(1, len(hit))
    lines.append(f"시험음이 순서대로 들린 시간 {share:.0%}")
    if sum(hit) < sum(total > quiet for _, total in ps) / 2:
        return BAD, [*lines, "시험음이 아님 (다른 소리나 잡음만 있음)"]
    faults = []
    cells = [(a * 2 / HOP_MS, b * 2 / HOP_MS) for a, b in silent]
    for (a, b), (ca, cb) in zip(silent, cells):
        faults.append((a * 2, f"무음 {(b - a) * 2}ms" + lost_note(path, hit, round(ca), round(cb))))
    for i, ms in jumps(path, hit, cells, 2):
        faults.append((i * HOP_MS, f"무음 없이 소리 {abs(ms)}ms " + ("건너뜀" if ms > 0 else "되돌아감")))
    covered = [any(a - 2 <= t <= b + 1 for a, b in cells) for t in range(len(hit))]
    for a, b in runs([not h and not c for h, c in zip(hit, covered)], 4):
        faults.append((a * HOP_MS, f"{(b - a) * HOP_MS}ms 동안 시험음이 뭉개지거나 다른 소리에 덮임"))
    if sides:
        left, right = map(rms, sides)
        if min(left, right) < max(left, right) / 10:
            faults.append((0, ("오른쪽" if right < left else "왼쪽") + " 소리가 없음"))
    return verdict(lines, faults, share, 0.85)


def judge_mic(x):
    """마이크 녹음. 방 소리가 섞이므로 크기가 아니라 그때 나야 할 높이의 세기가 떨어졌는지로 본다"""
    if rms(x) < 0.5:
        return UNSURE, ["마이크 녹음이 모두 0 (마이크가 막혀 있거나 다른 앱이 씀)"]
    ps = [p for p, _ in powers(x)]
    # 스피커와 방은 높이마다 크기를 다르게 들려준다: 저마다 가장 클 때(한 높이는 시간의 1/8 동안 난다)로 나눈다
    peak = [sorted(p[k] for p in ps)[len(ps) * 15 // 16] or 1 for k in range(len(TONES))]
    ps = [[v / m for v, m in zip(p, peak)] for p in ps]
    heard = []
    for p in ps:
        k = max(range(len(p)), key=p.__getitem__)
        heard.append(k if p[k] >= 0.4 * sum(p) else None)
    path = follow(heard)
    want = [AT[(t + path[t]) % CYCLE] for t in range(len(ps))]
    hit = [h == w for h, w in zip(heard, want)]
    share = sum(hit) / max(1, len(hit))
    lines = [f"크기 {db(rms(x)):.0f} dBFS", f"시험음이 순서대로 들린 시간 {share:.0%}"]
    if share < 0.4:
        return UNSURE, [*lines, "마이크로 시험음이 들리지 않음 (스피커가 없거나 너무 작거나 시끄러움)"]
    ref, clear = {}, set()
    for k in range(len(TONES)):
        on = [p[k] for p, w, h in zip(ps, want, hit) if h and w == k]
        off = [p[k] for t, p in enumerate(ps) if k not in want[max(0, t - STEP):t + 2]]
        if len(on) >= STEP and off:
            ref[k] = median(on)
            if ref[k] >= 20 * median(off):
                clear.add(k)
    lines.append(f"방 소리와 가려지는 높이 {len(clear)}/{len(TONES)}")
    if len(clear) < 5:
        return UNSURE, [*lines, "소리가 작거나 주변이 시끄러워 끊김을 가릴 수 없음"]
    # 잘 안 들리는 높이는 앞 칸을 따른다
    drop, now = [], False
    for p, w in zip(ps, want):
        if w in clear:
            now = p[w] < ref[w] / 10
        drop.append(now)
    # 한 높이(0.1초)만 약한 것은 방의 울림이 지운 것과 가릴 수 없어, 그보다 길게 이어진 것만 센다
    gaps = runs(drop, STEP + 2)
    faults = [(a * HOP_MS, f"소리가 약 {(b - a) * HOP_MS}ms 사라짐") for a, b in gaps]
    for i, ms in jumps(path, hit, gaps, STEP, 2 * STEP):
        faults.append((i * HOP_MS, f"무음 없이 소리 약 {abs(ms)}ms " + ("건너뜀" if ms > 0 else "되돌아감")))
    return verdict(lines, faults, 1.0, 0)


def judge_any(x):
    """시험음이 아닌 소리(영상 등): 나오는지만"""
    block = RATE // 10
    env = [db(rms(x[i:i + block])) for i in range(0, len(x) - block + 1, block)]
    if not env:
        return UNSURE, ["녹음이 비어 있음"]
    on = [e > -60 for e in env]
    quiet = max((b - a for a, b in runs([not o for o in on], 1)), default=0)
    lines = [f"가장 클 때 {max(env):.0f} dBFS", f"소리가 있던 시간 {sum(on) / len(on):.0%}, 가장 긴 무음 {quiet / 10:.1f}초 (원래 조용한 곳일 수 있다)"]
    if sum(on) < len(on) / 5:
        return BAD, [*lines, "소리가 거의 없음"]
    return OK, [*lines, "소리가 나오는지만 봤다. 끊김은 시험음으로 잰다"]


def verdict(lines, faults, share, need):
    for at, what in sorted(faults)[:20]:
        lines.append(f"{at / 1000:.2f}초: {what}")
    if len(faults) > 20:
        lines.append(f"… 모두 {len(faults)}곳")
    if faults:
        return BAD, lines
    if share < need:
        return BAD, [*lines, "시험음이 고르게 들리지 않음"]
    return OK, [*lines, "끊긴 곳 없음"]


# ---------------------------------------------------------------- 녹음 받기 (scrcpy 서버 v5.1 의 소켓: 1바이트, 코덱 4바이트, 덩이마다 시각 8 + 크기 4)

class Blocked(Exception):
    pass


def take(sock, n):
    out = bytearray()
    while len(out) < n:
        got = sock.recv(n - len(out))
        if not got:
            raise EOFError
        out += got
    return bytes(out)


def receive(port, seconds, wait=10):
    """→ (표본 s16 스테레오, 녹음이 놓친 ms). 앞 WARMUP 은 버린다"""
    end = time.monotonic() + wait
    while True:   # 서버가 듣기 전에도 adb 가 받아 주고 바로 끊는다
        sock = socket.create_connection(("127.0.0.1", port), 5)
        try:
            take(sock, 1)
            break
        except (EOFError, OSError):
            sock.close()
            if time.monotonic() > end:
                raise Blocked("폰의 녹음 프로그램이 뜨지 않음") from None
            time.sleep(0.2)
    with sock:
        sock.settimeout(8)
        try:
            codec = take(sock, 4)
            if codec != b"\0raw":
                raise Blocked("안드로이드가 녹음을 막음")
            data, skip, want = bytearray(), round(WARMUP * RATE) * 4, round((WARMUP + seconds) * RATE) * 4
            first, worst = None, 0
            while len(data) < want:
                pts, size = struct.unpack(">QI", take(sock, 12))
                pts &= (1 << 61) - 1
                if len(data) >= skip:
                    late = pts / 1000 - len(data) / 4 / RATE * 1000
                    first = late if first is None else first
                    worst = max(worst, late - first)
                data += take(sock, size)
        except (EOFError, OSError) as e:
            raise Blocked(f"녹음이 중간에 끝남 ({type(e).__name__})") from None
    out = array.array("h", bytes(data[skip:want]))
    return out, worst


def record(port, seconds, kind):
    try:
        x, late = receive(port, seconds)
    except (Blocked, OSError) as e:
        return UNSURE, [str(e)]
    if late > 50:   # 폰이 바빠 녹음이 놓친 것을 소리가 끊긴 것으로 세지 않는다
        return UNSURE, [f"녹음 쪽이 {late:.0f}ms 를 놓침"]
    left, right = x[0::2], x[1::2]
    mono = [(a + b) / 2 for a, b in zip(left, right)]
    if kind == "mic":
        return judge_mic(mono)
    return judge_any(mono) if kind == "any" else judge_app(mono, (left, right))


# ---------------------------------------------------------------- 폰 음량

def volume(dump):
    """폰 안 녹음은 음량을 거치기 전 소리라, 음소거는 여기서만 보인다"""
    part, inside = {}, False
    for line in dump.splitlines():
        s = line.strip()
        if s.startswith("- STREAM_"):
            if inside:
                break
            inside = s.startswith("- STREAM_MUSIC")
        elif inside and ":" in s:
            key, value = s.split(":", 1)
            part.setdefault(key.strip(), value.strip())
    level = part.get("streamVolume", "")
    if "Muted" not in part or not level.isdigit():
        return UNSURE, ["폰의 미디어 음량을 읽지 못함"]
    where = part.get("Devices", "?")
    if part["Muted"] == "true" or part.get("Muted Internally") == "true" or int(level) == 0:
        return BAD, [f"폰의 미디어 소리가 꺼져 있음 (음소거이거나 음량 0, 나가는 곳 {where})"]
    return OK, [f"폰 미디어 음량 {level}/{part.get('Max', '?')} (나가는 곳 {where})"]


def main(argv):
    try:
        cmd, *rest = argv
        if cmd == "tone":
            gaps = []
            while "--gap" in rest:
                i = rest.index("--gap")
                at, length = map(float, rest[i + 1].split(":"))
                gaps.append((at, length))
                del rest[i:i + 2]
            path, seconds = rest[0], float(rest[1]) if len(rest) > 1 else 60
            if len(rest) > 2 or not 0 < seconds <= 3600:
                raise ValueError
            write_wav(path, tone(seconds, gaps))
            return OK
        if cmd == "record":
            port, seconds, kind = int(rest[0]), float(rest[1]), rest[2]
            if kind not in ("app", "mic", "any") or len(rest) != 3:
                raise ValueError
            code, lines = record(port, seconds, kind)
        elif cmd == "volume" and not rest:
            code, lines = volume(sys.stdin.read())
            print(f"   {lines[0]}")
            return code
        else:
            raise ValueError
    except (ValueError, IndexError):
        print("\n".join(__doc__.splitlines()[2:6]), file=sys.stderr)
        return USAGE
    for line in lines:
        print(f"   {line}")
    print(f"sound-test: {WORD[code]}")
    return code


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
