#!/bin/bash
# usage: moon-frames.sh [초=30] [폴더]  — 문라이트 끊김이 어느 단계에서 생기는지 한 번에 잰다 (#135).
#   문라이트 스트림이 붙어 있고 영상이 계속 움직이는 동안(스트림 PC 에서 testufo) 돌린다. 기기를 정하는 법은 tools/dev/adb-env.sh.
#   1) SurfaceFlinger 의 레이어 통계(--timestats)를 지우고 켠 뒤 <초> 동안 기다린다 (60 이하: 앱은 최근 68초만 간직한다 — 칸 수가 요청 fps 에 비례, #270)
#   2) 앱에 `moon frames` 를 보내 프레임마다의 기록(files/moonlight/frames.csv)을 받아 moon-frames.py 로 분석한다
#      (기록은 최근 68초라, 1) 과 같은 <초> 구간만 골라 본다)
#   3) 같은 시간의 SurfaceFlinger 통계(문라이트 SurfaceView 레이어의 버린 프레임·표시 간격, 놓친 프레임, 같은 앱의 다른 레이어),
#      화면 모드, PocketopMoonlight 로그를 모은다
#   모니터 기준 끊김(#217): 2) 의 `[모니터]` 줄(페이서가 정한 박자의 표시 시각)과 3) 의 SurfaceFlinger 통계, 둘을 합친 6) 의 판정.
#      기준 화면이 모니터일 때만 모니터 기준이다 (4 의 Pacesetter Display, ADR-0025). 자체 페이서(기본)에서만 나온다.
#   마우스 끊김(F-23)을 볼 때는 재는 동안 사람이 마우스를 계속 움직인다 (adb 로는 잡힌 마우스 입력을 흉내 낼 수 없다).
# 받은 원본은 <폴더>(기본 ~/.cache/pocketop/moon-frames/<시각>)에 남는다.
# 폰 설정은 바꾸지 않는다: SurfaceFlinger 통계는 끝나면 끄고 지운다. `moon frames` 가 없는 빌드면 2) 만 건너뛴다.
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)
# shellcheck source=tools/dev/adb-env.sh
. "$here/../dev/adb-env.sh"
secs=${1:-30}
[[ $secs =~ ^[1-9][0-9]*$ && $secs -le 60 ]] || { sed -n '2s/^# //p' "$0" >&2; exit 2; }
out=${2:-$HOME/.cache/pocketop/moon-frames/$(date +%m%d-%H%M%S)}
pick_device; need_free
mkdir -p "$out"
# 이 아래는 하나가 실패해도 나머지를 모은다
set +e

echo "== 1. SurfaceFlinger 통계를 ${secs}초 모으는 중 (영상이 움직이고 있어야 한다) =="
a shell dumpsys SurfaceFlinger --timestats -disable -clear -enable >/dev/null
t0=$(date +%H:%M:%S)
sleep "$secs"
a shell dumpsys SurfaceFlinger --timestats -dump > "$out/timestats.txt"
ended=$(date +%s.%N)   # 통계 구간의 끝. 아래에서 프레임 기록을 받을 때까지 지난 시간만큼 기록의 끝을 뺀다
a shell dumpsys SurfaceFlinger --timestats -disable -clear >/dev/null
echo "   $t0 ~ $(date +%H:%M:%S) (이 컴퓨터 시계)"

echo "== 2. 앱의 프레임 흐름 (moon frames) =="
intent "debug moon frames"
ago=$(python3 -c "import sys, time; print(f'{max(0.0, time.time() - float(sys.argv[1])):.2f}')" "$ended")
sleep 1
a logcat -d -s Pocketop:I PocketopMoonlight:I PocketopPresentation:I com.limelight.LimeLog:I > "$out/logcat.txt" 2>/dev/null
grep -a "moon frames" "$out/logcat.txt" | tail -1 | cut -c1-400
app_files_ready && app_cat moonlight/frames.csv > "$out/frames.csv" 2>/dev/null
if head -1 "$out/frames.csv" 2>/dev/null | grep -q '^frame,'; then
  # 1) 의 SurfaceFlinger 통계와 같은 구간: 기록의 끝(= moon frames 를 보낸 때)에서 그사이 지난 시간을 빼고 그 앞 <초>
  # 스트림 주사율은 연결 설정에서 읽어 넘긴다 (`… 2560x1440@59.947(…`): 스트림 PC 에서 30·24fps 영상이 돌면 프레임이 두세 칸마다 와서,
  # 기록의 간격만으로는 한 프레임의 길이를 알 수 없다 (#285)
  fps=$(grep -a -o -E 'PocketopMoonlight.*[0-9]+x[0-9]+@[0-9.]+' "$out/logcat.txt" | tail -1 | grep -o -E '@[0-9.]+$' | tr -d '@' || true)
  python3 "$here/moon-frames.py" "$out/frames.csv" --last "$secs" --ago "$ago" ${fps:+--fps "$fps"} | tee "$out/frames.txt"
else
  echo "   프레임 기록이 없다: 이 빌드에 moon frames 가 없거나 스트림이 붙어 있지 않다 (위 답 줄 확인)"
fi

echo "== 3. SurfaceFlinger 가 본 문라이트 레이어 (같은 ${secs}초) =="
python3 "$here/moon-frames.py" --timestats "$out/timestats.txt" | tee "$out/sf.txt"
a shell dumpsys SurfaceFlinger --list > "$out/layers.txt"
echo "   SurfaceView 레이어: $(grep -c "SurfaceView" "$out/layers.txt")개"

echo "== 4. 화면 모드와 박자 (기준 화면 = Pacesetter, 종속 화면 = Follower) =="
a shell dumpsys SurfaceFlinger > "$out/surfaceflinger.txt" 2>&1
grep -a -E -A3 "^(Pacesetter|Follower) Display" "$out/surfaceflinger.txt" | cut -c1-220
grep -a -i -E "frame ?rate ?override" "$out/surfaceflinger.txt" | head -5 | cut -c1-220

echo "== 5. PocketopMoonlight 로그 (최근) =="
grep -a -E "PocketopMoonlight.*(연결 시작|디코더 준비|Surface 생김|연결됨)" "$out/logcat.txt" | tail -4 | cut -c1-400
grep -a -E "PocketopMoonlight.*(stats |프레임 흐름|자체 페이서)" "$out/logcat.txt" | tail -12 | cut -c1-600
grep -a -E "LimeLog.*(Applied Surface frame rate|Decoder name|Pocketop 저지연 키)" "$out/logcat.txt" | tail -3 | cut -c1-300
# 커서 레이어(F-23): 만들었으면 `커서 레이어 만듦`, 못 만들어 오버레이가 그리면 `커서 레이어를 만들지 못함`
grep -a -E "PocketopPresentation.*커서 레이어" "$out/logcat.txt" | tail -2 | cut -c1-300

echo "== 6. 판정 (#217): 끊김 + 안 보낸 프레임 — 페이서의 기록과 SurfaceFlinger 가 본 것을 합친다 =="
# 페이서가 본 것: 박자가 빈 자리(끊김)와 버린 프레임. SurfaceFlinger 가 본 것: 영상 레이어의 표시 간격이 두 박자 이상인 것과,
# 표시 전에 다음 것이 덮은 프레임(페이서가 정한 박자에 닿지 못한 프레임). 박자가 빈 자리는 양쪽에 다 보이므로 큰 쪽을 쓴다
num() { grep -a -o -E "$2" "$1" 2>/dev/null | head -1 | grep -o -E '[0-9]+' | tail -1; }
janks=$(num "$out/frames.txt" '모니터 기준 끊김 [0-9]+'); unsent=$(num "$out/frames.txt" '화면으로 안 보낸 프레임 [0-9]+')
flood=$(num "$out/frames.txt" '몰려 온 것 [0-9]+'); pcskip=$(num "$out/frames.txt" '건너뛴 자리 [0-9]+')
two=$(num "$out/sf.txt" '두 박자\([^)]*\) [0-9]+'); more=$(num "$out/sf.txt" '더 김\([^)]*\) [0-9]+'); sfdrop=$(num "$out/sf.txt" '버린 프레임\([^)]*\) [0-9]+')
if [ -n "$janks" ] && [ -n "$unsent" ] && [ -n "$two" ] && [ -n "$more" ] && [ -n "$sfdrop" ]; then
  gaps=$((two + more)); [ "$janks" -gt "$gaps" ] && gaps=$janks
  echo "   끊김 $gaps (페이서 기록 $janks · SurfaceFlinger 두 박자 이상 $((two + more))) + 페이서가 안 보낸 프레임 $unsent + SurfaceFlinger 가 버린 프레임 $sfdrop = $((gaps + unsent + sfdrop))"
  echo "   그 가운데 망·PC 가 멈췄다 몰려 와 버린 것 ${flood:-0} · 스트림 PC 가 프레임을 건너뛴 자리 ${pcskip:-0} (페이서가 고를 수 없는 것)"
else
  echo "   모을 수 없다 (자체 페이서가 아니거나 프레임 기록·SurfaceFlinger 통계가 없다)"
fi
# 스트림 PC 에서 영상이 돌 때(#285): 30·24fps 는 프레임이 두세 박자마다라 위 합이 뜻이 없다. 영상 박자 줄로 본다
grep -a -A2 '^\[영상 박자\]' "$out/frames.txt" 2>/dev/null | sed 's/^ */   /' | cut -c1-400
grep -a -E "PocketopMoonlight.*(기준 화면이 모니터가 아니다|스트림 PC 가 요청한)" "$out/logcat.txt" | tail -2 | cut -c1-400
# 모니터에 올라간 레이어의 합성 방식 (DEVICE = HWC, CLIENT = GPU): 영상 + 커서 레이어, 모두 DEVICE 여야 한다 (F-23)
grep -a -E "pocketop-cursor|SurfaceView\[\]@0\(BLAST\)" "$out/surfaceflinger.txt" | grep -a -E "DEVICE|CLIENT" | head -6 | cut -c1-220

echo "원본: $out (frames.csv, frames.txt, timestats.txt, sf.txt, surfaceflinger.txt, layers.txt, logcat.txt)"
