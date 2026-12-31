#!/usr/bin/env python3
"""놓친 박자가 어디서 났는지 KWin 이 적은 장마다의 때로 가른다.

    python3 -I vm/venus/test/kwin-beats.py "kwin perf statistics <출력>.csv" [처음_ms 끝_ms]

KWin 을 KWIN_LOG_PERFORMANCE_DATA=1 로 띄우면 일하는 폴더(~pocketop)에 이 파일을 쓴다. 처음과 끝은 게스트의 CLOCK_MONOTONIC.
두 장 사이의 빈 박자 하나하나를 넷으로 나눈다.
  늦게 그림   겨눈 박자의 마감까지 다 그리지 못했고, 그리기가 유난히 길었다(중앙값의 한 배 반 넘게)
  늦게 넘김   제때 다 그렸는데 겨눈 박자에 끝나지 않았다: 커밋, 통로, 앱
  늦게 시작   마감까지 다 그리지 못했지만 그리기는 여느 때만큼 걸렸다: KWin 이 밀림
  안 겨눔     그 박자를 겨눈 장이 없다: 새 그림(입력, 프로그램의 장)이 없었다
"""
import csv
import sys

NS = 1e6


def main(path, first=0.0, last=float("inf")):
    rows = []
    with open(path, newline="") as f:
        for r in csv.DictReader(f):
            try:
                v = [int(r[k]) for k in ("target pageflip timestamp", "pageflip timestamp", "render start", "render end",
                                         "safety margin", "refresh duration")]
            except (KeyError, TypeError, ValueError):
                continue  # 쓰다 만 마지막 줄
            if first <= v[1] / NS < last:
                rows.append(v)
    if len(rows) < 3:
        sys.exit("장이 모자람")
    beat = rows[-1][5]
    usual = sorted(r[3] - r[2] for r in rows)[len(rows) // 2]
    why = {"늦게 그림": 0, "늦게 넘김": 0, "늦게 시작": 0, "안 겨눔": 0}
    idle = 0
    for before, (target, flip, start, end, margin, _) in zip(rows, rows[1:]):
        empty = round((flip - before[1]) / beat) - 1
        if empty > 11:  # 가만히 있던 화면
            idle += empty
            continue
        late = min(max(round((flip - target) / beat), 0), max(empty, 0))
        if end <= target - margin:
            why["늦게 넘김"] += late
        else:
            why["늦게 그림" if end - start > 1.5 * usual else "늦게 시작"] += late
        why["안 겨눔"] += max(empty - late, 0)
    beats = round((rows[-1][1] - rows[0][1]) / beat) - idle
    middle = lambda v: sorted(v)[len(v) // 2] / NS
    print(f"박자 {beats}개({beat / NS:.2f}ms), 장 {len(rows) - 1}개, 놓친 박자 {sum(why.values())}개"
          f" ({100 * sum(why.values()) / max(beats, 1):.1f}%), 쉰 박자 {idle}개")
    print(", ".join(f"{k} {n}" for k, n in why.items()))
    print(f"그리기 {middle([r[3] - r[2] for r in rows]):.2f}ms, 그리기 시작→겨눈 vblank {middle([r[0] - r[2] for r in rows]):.2f}ms,"
          f" 안전 여유 {middle([r[4] for r in rows]):.2f}ms (중앙값)")


if __name__ == "__main__":
    if len(sys.argv) not in (2, 4):
        sys.exit(__doc__)
    main(sys.argv[1], *map(float, sys.argv[2:]))
