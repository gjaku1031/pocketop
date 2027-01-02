#!/bin/bash
# 데스크탑으로 친 키가 빠지거나 더 들어가는지 폰에서 잰다 (#98). 기기를 정하는 법은 tools/dev/adb-env.sh.
# usage: key-count.sh [--qt|--chrome] <latin|hangul|mixed|stuck> [몇 번=10000] [key-count.py gen 의 옵션…]
#   예: key-count.sh latin 100 --plain --gap 250-350 --hold 40-80   재는 길이 맞는지 먼저 (겹쳐 누름 없이 느리게)
#       key-count.sh hangul                                          한글 1만 번 (약 18분)
#       key-count.sh stuck                                           뗌이 게스트에 가지 않던 두 순서
#       key-count.sh --qt mixed 2000                                 터미널 대신 Qt 입력란에 (Kate 같은 KDE 앱의 길)
#       key-count.sh --chrome mixed 2000                             Chrome 의 입력란에
# 하는 일: 데스크탑에 터미널(ghostty)을 하나 띄워 받은 바이트를 그대로 파일에 적게 하고, 폰에 가상 USB 키보드를 만들어
#   사람이 치는 순서를 넣은 뒤, 앱의 규칙대로 만든 기대 글과 기록을 견준다 (만들기와 견주기는 key-count.py).
#   진짜 키보드와 같은 길이다: 안드로이드 입력 → 키 갈래 → 한글 조합 → :gpu 프로세스 → KWin·pocketop-ime → 터미널.
#   단계마다 센 수를 같이 낸다: 넣은 누름, 앱이 데스크탑 갈래로 받은 누름(`키 갈래` 로그), 터미널이 받은 글자.
#   --qt 이면 터미널 대신 Qt 입력란 하나를 띄운다 (key-count-qt.py, 우분투의 python3-pyqt6).
#   --chrome 이면 우분투 안에 입력란 하나짜리 페이지를 띄우고 Chrome 으로 연다 (key-count-page.py). 그 탭은 남는다.
# 앞서 있어야 할 것: Pocketop 이 앞에 있고, 모니터 앱이 데스크탑이며 떠 있고, 키보드를 잡고 있다 (pocketop "capture keyboard").
#   재는 동안 폰과 모니터의 키보드·마우스를 건드리지 않는다: 포커스가 옮겨 가면 글이 다른 창으로 간다.
# 한/영 상태는 시험 글자(r)로 알아보고 맞춘다: latin·mixed 는 영문에서, hangul·stuck 은 한글에서 시작한다.
# ESC·Ctrl+C·⌘ 조합은 넣지 않는다. 넣은 순서·기대 글·기록·로그는 이 컴퓨터의 ~/.cache/pocketop/key-count/<시각>-<종류>/ 에 남는다
#   (시험 글자뿐이다. 로그는 `키 갈래` 와 `데스크탑:` 줄만 받는다).
# 종료: 0 빠짐·더 들어감 없음, 1 있음, 2 쓰는 법, 3 잴 수 없음, 5 남이 폰을 쓰는 중.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
# shellcheck source=tools/dev/adb-env.sh
. "$here/../dev/adb-env.sh"
die() { echo "key-count.sh: $* → 잴 수 없음" >&2; exit 3; }   # 폰에 못 붙은 것이 '키 문제'(1)로 보이지 않게
usage() { sed -n '3,8s/^# //p' "$0" >&2; exit 2; }
py() { python3 "$here/key-count.py" "$@"; }
pause() { [ "${KEY_COUNT_NO_WAIT:-}" = 1 ] || sleep "$1"; }   # 시험(가짜 폰)에서는 기다리지 않는다

app=term; case ${1:-} in --qt|--chrome) app=${1#--}; shift ;; esac
mode=${1:-}; [ $# -eq 0 ] || shift
case $mode in latin|hangul|mixed|stuck) ;; *) usage ;; esac
n=10000; if [[ ${1:-} =~ ^[0-9]+$ ]]; then n=$1; shift; fi
[ "$mode" != stuck ] || n=0
# Chrome: 페이지가 막을 수 없는 Ctrl+N·T·W 와, 주소창·찾기로 포커스를 옮길 수 있는 조합은 넣지 않는다
[ "$app" != chrome ] || set -- --chords axz "$@"
pick_device; need_free

out=${POCKETOP_KEY_COUNT_DIR:-$HOME/.cache/pocketop/key-count}/$(date +%m%d-%H%M%S)-$mode
mkdir -p "$out"
REC=files/.wayland-rt/pocketop-key-count          # 게스트의 /run/pocketop
FAR=/data/local/tmp/pocketop-key-count.jsonl

# 화면마다 한 줄씩 나온다 (모니터의 줄은 null): 그 가운데 Pocketop 이 있어야 한다
focus=$(a shell dumpsys window | tr -d '\r' | grep mCurrentFocus || true)
[[ $focus == *"$PKG/"* ]] || die "Pocketop 이 앞에 없음 ($(grep -v '=null' <<< "$focus" | head -1 | sed 's/^ *//'))"

# shellcheck disable=SC2317,SC2329  # trap 이 부른다 (번호는 shellcheck 판마다 다르다)
cleanup() {
  # KILL 로: guicmd 가 띄운 것은 SIGTERM 이 막혀 있어(/proc/<pid>/status 의 SigBlk) 그냥 pkill 로는 기록 창이 남는다
  intent "debug guicmd pkill -KILL -f [p]ocketop-key-count[.]" 2>/dev/null || true
  a shell "pkill -f '[p]ocketop-key-count.jsonl'; pkill -f '[c]ommands.uinput.Uinput'; rm -f $FAR $FAR.done" >/dev/null 2>&1 || true
  as_app rm -f "$REC.sh" "$REC.py" "$REC.bin" "$REC.log" >/dev/null 2>&1 || true
}
trap cleanup EXIT

# 가상 키보드로 넣는다. adb 가 잠깐 끊겨도 이어지게 폰에 두고 돌린 뒤 끝나기를 기다린다
type_keys() { # <uinput 명령 파일> <걸리는 초>
  local end=$((SECONDS + $2 + 60))
  a push "$1" "$FAR" >/dev/null 2>&1 || die "순서를 폰에 넣지 못함"
  a shell "rm -f $FAR.done; nohup sh -c 'uinput - < $FAR; echo > $FAR.done' >/dev/null 2>&1 &"
  until [ -n "$(a shell "ls $FAR.done 2>/dev/null" | tr -d '\r')" ]; do
    [ "$SECONDS" -lt "$end" ] || die "가상 키보드가 끝나지 않음"
    pause 2
  done
}
# 짧은 순서 하나: short <probe|toggle> [gen 옵션]
short() {
  local kind=$1; shift
  py gen "$kind" 0 --events "$out/$kind.jsonl" --expect "$out/$kind.txt" "$@" >/dev/null
  type_keys "$out/$kind.jsonl" 8
}
record() { a exec-out run-as "$PKG" cat "$REC.bin" 2>/dev/null; }
# 지금 한/영: 시험 글자 r 이 기록에 어떻게 왔나 → latin | hangul
state() {
  local tail
  short probe
  pause 1
  tail=$(record | tail -c 4 | od -An -tx1 | tr -d ' \n')
  case $tail in
    *7220) echo latin ;;           # r + 스페이스
    e384b120) echo hangul ;;       # ㄱ + 스페이스
    *) die "기록에 시험 글자가 없음 (끝 4바이트 ${tail:-없음}): 기록하는 창이 포커스를 받지 못했거나 키보드를 잡고 있지 않다" ;;
  esac
}

as_app rm -f "$REC.bin" 2>/dev/null || die "앱의 파일에 닿지 못함 (debug 종류인가)"
if [ "$app" = chrome ]; then
  as_app sh -c "'cat > $REC.py'" < "$here/key-count-page.py" || die "기록 페이지를 우분투에 넣지 못함 (debug 종류인가, 데스크탑이 떠 있나)"
  intent "debug guicmd python3 /run/pocketop/pocketop-key-count.py /run/pocketop/pocketop-key-count.bin >/dev/null 2>&1"
elif [ "$app" = qt ]; then
  as_app sh -c "'cat > $REC.py'" < "$here/key-count-qt.py" || die "기록 프로그램을 우분투에 넣지 못함 (debug 종류인가, 데스크탑이 떠 있나)"
  intent "debug guicmd WAYLAND_DISPLAY=wayland-1 QT_QPA_PLATFORM=wayland python3 /run/pocketop/pocketop-key-count.py /run/pocketop/pocketop-key-count.bin >/run/pocketop/pocketop-key-count.log 2>&1"
else
  # 기록 터미널: raw 로 받아 그대로 적는다 (셸의 줄 편집이 없어 백스페이스도 0x7f 한 바이트로 남는다)
  printf 'stty raw -echo\nexec cat > /run/pocketop/pocketop-key-count.bin\n' | as_app sh -c "'cat > $REC.sh'" \
    || die "기록 스크립트를 우분투에 넣지 못함 (debug 종류인가, 데스크탑이 떠 있나)"
  intent "debug guicmd WAYLAND_DISPLAY=wayland-1 ghostty --class=pocketop.keycount -e sh /run/pocketop/pocketop-key-count.sh >/dev/null 2>&1"
fi
for _ in $(seq 40); do
  if as_app test -e "$REC.bin" 2>/dev/null; then break; fi
  pause 0.5
done
as_app test -e "$REC.bin" 2>/dev/null || die "기록하는 쪽이 뜨지 않음 (우분투의 files/gui/cmd.log): $(as_app cat "$REC.log" 2>/dev/null | tail -3)"
if [ "$app" = chrome ]; then
  intent "open http://127.0.0.1:18098/"
  pause 15   # Chrome 이 뜨고 입력란이 포커스를 받을 때까지
else
  pause 3    # 새 창이 포커스를 받을 때까지
fi

want=latin; case $mode in hangul|stuck) want=hangul ;; esac
how=ctrl-space
now=$(state)
if [ "$now" != "$want" ]; then
  short toggle
  now=$(state)
  if [ "$now" != "$want" ]; then
    how=lang   # Ctrl+Space 가 한/영이 아닌 설정이다: 키보드의 한/영 키로
    short toggle --toggle lang
    now=$(state)
  fi
  [ "$now" = "$want" ] || die "한/영을 바꾸지 못함 (지금 $now, 설정의 '한/영 바꾸기 키' 가 꺼져 있나)"
fi

# 앱은 받은 누름을 갈래마다 세어 10초마다(그 뒤 첫 키에서) `키 갈래` 줄로 적고, 잡기를 바꿀 때는 바로 적는다.
# 마우스 잡기를 껐다 켜서 재기 전의 것을 털어 내고, 잰 뒤의 남은 것도 내게 한다 (10초 안의 줄은 수를 뭉뚱그려 적으니 기다린 뒤에)
flush_tally() { pause 11; intent "capture mouse"; pause 1; intent "capture mouse"; pause 1; }
flush_tally
start=$(a shell "date +'%m-%d %H:%M:%S.%N'" | tr -d '\r'); start=${start:0:18}
skip=$(record | wc -c)

gen=$(py gen "$mode" "$n" --events "$out/events.jsonl" --expect "$out/expect.txt" --toggle "$how" "$@") || usage
downs=$(sed -n 's/.* downs \([0-9]*\) .*/\1/p' <<< "$gen"); secs=$(sed -n 's/.* seconds \([0-9]*\).*/\1/p' <<< "$gen")
echo "key-count.sh: $mode ($app), 누름 $downs 번(수식키 포함)을 ${secs}초 동안 넣는다 → $out"
type_keys "$out/events.jsonl" "$secs"
flush_tally
record | tail -c +$((skip + 1)) > "$out/record.bin"
a shell "logcat -d -T '$start' -v time" 2>/dev/null | tr -d '\r' | grep -E '/Pocketop *\(.*(키 갈래|데스크탑: )' > "$out/logcat.txt" || true

got=$(grep -o 'GUI [0-9+]*' "$out/logcat.txt" | awk '{ if ($2 ~ /\+/) rough = 1; n += $2 } END { print n + 0 (rough ? "+" : "") }')
echo "단계마다: 넣은 누름 $downs → 앱이 데스크탑 갈래로 받은 누름 $got → 받은 글자는 아래 (기대와 견줌)"
lost=$(grep -c '뗌을 받지 못한 키' "$out/logcat.txt" || true)
[ "$lost" = 0 ] || echo "앱 로그: 뗌을 받지 못한 키를 다시 누름 $lost 번"
rc=0; py judge "$out/expect.txt" "$out/record.bin" || rc=$?
exit "$rc"
