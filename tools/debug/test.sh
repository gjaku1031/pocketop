#!/bin/bash
# 폰 없이 도는 분석 스크립트(pace-jank.py, moon-frames.py, content-lag.py, stuffing.py)의 시험. usage: tools/debug/test.sh
# testdata/pace-old.log 는 `모니터 기준 끊김` 줄이 없던 때의 실측, pace-new.log 는 새 줄 모양(믿는 10초 둘, 못 믿는 10초 둘),
# pace-guest-*.log 는 게스트가 보낸 장 수.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
fail=0
ok() { printf 'ok   %s\n' "$1"; }
bad() { printf 'FAIL %s\n' "$1"; printf '%s\n' "$out" | sed 's/^/     /'; fail=1; }
# has <이름> <들어 있어야 할 글>: 방금 돌린 출력($out)에 그 글이 있는가
has() { if grep -qF -- "$2" <<<"$out"; then ok "$1"; else bad "$1"; fi; }
# code <이름> <기대 종료 코드>
code() { if [ "$rc" = "$2" ]; then ok "$1"; else bad "$1 (종료 코드 $rc)"; fi; }
jank() { rc=0; out=$(python3 "$here/pace-jank.py" "$@" 2>&1) || rc=$?; }

echo "== pace-jank.py: 새 줄"
jank "$here/testdata/pace-new.log"
has "믿는 줄만 합친다" "monitor-jank: windows 4 trusted 2 jank 5 seconds 20.0 per_min 15.0"
has "보통 2장(60Hz 모니터에 120fps)에서 3장이 풀린 vsync 가 끊김" "끊김 3  | 0장 0 · 1장 0 · 2장 596 · 3장+ 3 (보통 2장)"
has "못 믿는 줄은 이유와 함께 모름" "끊김 모름 — 못 믿음 — 시계 다시 시작 2 번"
has "못 믿는 줄의 추정은 따로, 판정에 안 씀" "못 믿는 줄 2 개의 추정 합 7 (모니터 주기 16.6804 ms 로 셈"
code "믿는 줄이 있으면 종료 코드 0" 0
jank --last 1 "$here/testdata/pace-new.log"
has "--last 1: 마지막 묶음만" "monitor-jank: windows 1 trusted 0 jank 0"
code "믿는 줄이 없으면 종료 코드 3" 3
jank --since 01:00:40 "$here/testdata/pace-new.log"
has "--since: 그 시각부터" "monitor-jank: windows 3 trusted 1 jank 3 seconds 10.0 per_min 18.0"
jank --skip 1 "$here/testdata/pace-new.log"
has "--skip 1: 첫 묶음을 뺀다" "monitor-jank: windows 3 trusted 1 jank 3 seconds 10.0 per_min 18.0"

echo "== pace-jank.py: 옛 줄 (11-29 실측)을 같은 조건으로 다시 센다"
jank "$here/testdata/pace-old.log"
has "폰 60Hz 는 믿고 센다" "01:00:12  모드 off 폰 60Hz  끊김 3  | 0장 3 · 1장 597 · 2장 0 · 3장+ 0 (보통 1장)  (옛 줄)"
has "주기를 올린 첫 10초는 뺀다" "01:00:02  모드 off 폰 60Hz  끊김 모름 — 못 믿음 — 이 10초에 주기를 올림"
has "폰 120Hz 는 못 믿는다 (2x 119 · 겹침 599 를 끊김으로 세지 않는다)" "01:12:52  모드 off 폰 120Hz  끊김 모름 — 못 믿음 — 시계 다시 시작 6 번, 격자 밖 표본 42, 위상 오차 0.615 ms, 폰 박자와 같은 격자"
has "release fence 가 하나도 없던 10초는 못 잼" "01:16:52  모드 off 폰 120Hz  끊김 모름 — 못 잼 — 표본 0"
has "합계" "monitor-jank: windows 5 trusted 2 jank 5 seconds 20.0 per_min 15.0"

echo "== pace-jank.py: 게스트가 화면보다 빨리 그리는가 (#181, F-26)"
# pace-guest-old.log = 11-29 18:17 폰 실측의 실제 줄 (3401ad6: 60Hz 모니터에 게스트가 120fps, `게스트가 보낸 장` 줄이 없던 때),
# pace-guest-new.log = 고친 뒤 11-29 18:53 폰 실측의 실제 줄 두 묶음 (6754842: 게스트가 박자마다 한 장). 둘째 묶음은 시각만 고쳐
#   `모드` 줄(32.999)과 게스트 줄(33.000) 사이에 초가 넘어가게 했고, 끝에 pace 묶음 없이 게스트 줄만 있는 10초를 하나 붙였다
jank "$here/testdata/pace-guest-old.log"
has "옛 로그는 stats 줄로: 60Hz 모니터에 120fps 는 fast" "guest-rate: windows 2 screen 1199 guest 2356 ratio 1.96 double ? verdict fast"
has "끊김 수는 이것을 못 본다 (0)" "monitor-jank: windows 2 trusted 2 jank 0 seconds 20.0 per_min 0.0"
jank "$here/testdata/pace-guest-new.log"
has "새 줄: 박자마다 한 장이면 ok, 초가 넘어간 게스트 줄도 그 묶음에, 묶음 없는 게스트 줄은 안 셈" "guest-rate: windows 2 screen 1200 guest 1200 ratio 1.00 double 3 verdict ok"
has "알린 주기를 같이 적는다" "게스트가 보낸 장 1200 / 화면에 올린 장 1200 (1.00배), 박자 사이에 두 장 이상 3 번, 게스트에 알린 주기 16.667 ms"
# 옛 로그의 stats 줄도 `모드` 줄과 초가 달라질 수 있다 (09.999 → 10.000). 앞 묶음에 쓴 stats 줄은 다음 묶음에 다시 붙지 않는다
rc=0; out=$(printf '%s\n' \
  '01:00:09.999  stats     last 10 s: 600 frames on screen (60.0 fps) | 1200 GPU frames from games | 0 window redraws | 1 windows open' \
  '01:00:10.000  pace      최근 10초: 모드 commit(오프셋 +0.00 ms) | 모니터 박자 600 번 (0.20/1.00 ms 늦게 깸, 넘겨받음 0 번), 폰 박자 0 번' \
  '01:00:10.000  pace      최근 10초: 모니터 기준 끊김 0 | vsync 마다 새 장 0장 0 · 1장 600 · 2장 0 · 3장+ 0 (보통 1장) | 근거 release fence: 믿을 수 있음' \
  '01:00:20.000  pace      최근 10초: 모드 commit(오프셋 +0.00 ms) | 모니터 박자 600 번 (0.20/1.00 ms 늦게 깸, 넘겨받음 0 번), 폰 박자 0 번' \
  '01:00:20.000  pace      최근 10초: 모니터 기준 끊김 0 | vsync 마다 새 장 0장 0 · 1장 600 · 2장 0 · 3장+ 0 (보통 1장) | 근거 release fence: 믿을 수 있음' \
  | python3 "$here/pace-jank.py" 2>&1) || rc=$?
has "stats 줄은 바로 뒤 묶음 하나에만 (초가 넘어가도)" "guest-rate: windows 1 screen 600 guest 1200 ratio 2.00 double ? verdict fast"
jank "$here/testdata/pace-new.log"
if grep -q '^guest-rate:' <<<"$out"; then bad "게스트 수가 없는 로그에는 guest-rate 줄이 없다"; else ok "게스트 수가 없는 로그에는 guest-rate 줄이 없다"; fi

echo "== pace-jank.py: pace 줄이 없는 로그"
rc=0; out=$(printf '01:00:00.000  stats     last 10 s: 600 frames on screen\n' | python3 "$here/pace-jank.py" 2>&1) || rc=$?
has "0 묶음" "monitor-jank: windows 0 trusted 0 jank 0 seconds 0.0 per_min 0.0"
has "0 이 아니라 못 잼 (#157)" "pace-jank: 못 잼 — pace 줄이 없다"
code "종료 코드 3" 3
jank --last 1 "$here/testdata/pace-new.log"
has "믿는 줄 0 이면 합계도 못 잼 (#157)" "합계: 못 잼 — 믿을 수 있는 10초 줄 0/1"
if grep -qF "분당 0.0" <<<"$out"; then bad "믿는 줄 0 인데 분당 0.0 을 적지 않는다"; else ok "믿는 줄 0 인데 분당 0.0 을 적지 않는다"; fi

echo "== moon-frames.py: 만든 기록으로"
rc=0; out=$(python3 "$here/moon-frames.py" --selftest 2>&1) || rc=$?
has "자체 시험" "moon-frames.py 자체 시험 통과"
code "자체 시험의 종료 코드" 0

echo "== stuffing.py: 만든 기록으로"
rc=0; out=$(python3 "$here/stuffing.py" --selftest 2>&1) || rc=$?
has "자체 시험" "stuffing selftest 통과"
code "자체 시험의 종료 코드" 0

echo "== content-lag.py: 만든 기록으로"
rc=0; out=$(python3 "$here/content-lag.py" --selftest 2>&1) || rc=$?
has "자체 시험" "content-lag selftest 통과"
code "자체 시험의 종료 코드" 0

if [ "$fail" = 0 ]; then echo "모두 통과"; else echo "실패 있음"; exit 1; fi
