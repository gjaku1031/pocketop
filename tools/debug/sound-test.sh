#!/bin/bash
# 소리가 나는지, 언제 얼마나 끊겼는지 잰다 (#96). 기기를 정하는 법은 tools/dev/adb-env.sh.
# usage: sound-test.sh app|mic [초] [--play '<게스트 명령>' | --no-play | --any] [--wait <초>] [--gap <시각>:<길이 초>]
#        sound-test.sh tone <파일.wav> [초=60]
#   app  폰 안 녹음 (기본 8초, 60초까지). 앱이 내보내는 소리를 디지털로 잡는다. 듣는 쪽 소리는 끊지 않는다. 실기마다 쓴다
#   mic  폰 마이크 녹음 (기본 6초, 9초까지). 스피커에서 실제로 나는지 본다. 시험용 폰에서, 소리 쪽을 고쳤을 때와 배포 전에 쓴다
#   tone 시험음을 이 컴퓨터에 만든다. 다른 곳(스트림 PC, 브라우저)에서 틀 때
# 무엇을 틀지:
#   (그냥)      우분투에서 시험음을 paplay 로 튼다
#   --play      우분투에서 다른 프로그램으로 튼다. 명령 끝에 시험음 파일이 붙는다. 뜨는 데 걸리면 --wait 를 늘린다 (기본 2초)
#   --no-play   시험음을 이미 다른 데서 틀어 두었다 (`tone` 으로 만든 파일을 되풀이하지 말고 재는 것보다 길게)
#   --any       시험음이 아닌 소리(유튜브 등)가 이미 나고 있다. 소리가 나오는지만 본다 (app 만). 폰의 다른 앱 소리는 세지 않는다
#   --gap       일부러 끊긴 시험음을 튼다 (이 도구가 끊김을 찾는지 볼 때)
# 우분투에 시험음을 넣는 것은 run-as 라 debug 종류에서만 된다. release 종류에서는 --no-play 나 --any 로 잰다 (ADR-0039).
# 예: sound-test.sh app                                                         데스크탑 소리
#     sound-test.sh app --any                                                   Firefox 에서 영상을 틀어 놓고
#     sound-test.sh app 20 --no-play                                            스트림 PC 에서 시험음을 틀어 놓고
# 종료: 0 통과, 1 소리 문제, 2 쓰는 법, 3 잴 수 없음(녹음이 막힘·스피커 없음·너무 작음), 5 남이 폰을 쓰는 중.
#   mic 에서 안 들리는 것은 3 이다: 스피커가 없는 모니터일 수 있다. 폰 음소거는 1 이고, 그때는 녹음하지 않는다.
# 녹음은 이 컴퓨터의 메모리에만 있다가 사라진다. 폰에도 파일로 남지 않는다. 폰의 음량과 설정은 바꾸지 않는다.
# 폰 안 녹음은 안드로이드 13 부터 된다. 왼쪽·오른쪽은 합쳐져서 한쪽만 나오는 것은 모른다.
# 녹음은 SoundCapture.java 가 한다. 처음 한 번 이 컴퓨터에서 빌드한다: JDK 가 있어야 하고, scrcpy 서버(Apache-2.0)와
# R8(BSD-3-Clause)을 공식 배포처에서 받아 해시를 본다 (~/.cache/pocketop/sound, 19MB). 폰에는 재는 동안만 둔다.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
# shellcheck source=tools/dev/adb-env.sh
. "$here/../dev/adb-env.sh"
die() { echo "sound-test.sh: $* → 잴 수 없음" >&2; exit 3; }   # 폰에 못 붙은 것이 '소리 문제'(1)로 보이지 않게
usage() { sed -n '3,4s/^# //p' "$0" >&2; exit 2; }
as_app() { a shell run-as "$PKG" "$@"; }   # 앱의 uid 로 (debug 종류만)
judge() { python3 "$here/sound-judge.py" "$@"; }

kind=${1:-}; [ $# -eq 0 ] || shift
case $kind in
  tone) judge tone "$@"; exit ;;
  app) secs=8 most=60 ;;
  mic) secs=6 most=9 ;;
  *) usage ;;
esac
play=paplay wait=2 gap=() how=$kind
if [[ ${1:-} =~ ^[0-9] ]]; then secs=$1; shift; fi
while [ $# -gt 0 ]; do
  case $1 in
    --no-play) play=; shift; continue ;;
    --any) [ "$kind" = app ] || usage; play='' how=any; shift; continue ;;
  esac
  [ $# -ge 2 ] || usage
  case $1 in --play) play=$2 ;; --wait) wait=$2 ;; --gap) gap+=(--gap "$2") ;; *) usage ;; esac
  shift 2
done
if ! [[ $secs =~ ^[1-9][0-9]?$ && $wait =~ ^[1-9][0-9]?$ && $secs -le $most && $secs -ge 3 ]]; then usage; fi
pick_device; need_free
[ -z "$play" ] || has_run_as || die "release 종류에는 시험음을 넣을 수 없다. 소리를 다른 데서 틀고 --no-play 나 --any 로 잰다"

tmp=$(mktemp -d) sent='' far=/data/local/tmp/pocketop-sound
GUEST=files/.wayland-rt/pocketop-sound.wav   # 게스트의 /run/deck
# shellcheck disable=SC2317,SC2329  # trap 이 부른다 (번호는 shellcheck 판마다 다르다)
cleanup() {
  set +e
  # 녹음이 먼저다: 이 컴퓨터가 어떻게 끝나도 마이크가 켜진 채 남지 않는다 (폰에서도 정한 초에 스스로 끝난다)
  [ -z "$sent" ] || a shell "pkill -f '[S]oundCapture'; rm -rf $far" >/dev/null 2>&1
  [ -z "$play" ] || as_app rm -f "$GUEST" >/dev/null 2>&1
  rm -rf "$tmp"
}
trap cleanup EXIT
trap 'exit 3' INT TERM HUP

sdk=$(a shell getprop ro.build.version.sdk | tr -cd '0-9')
[ "$kind" = mic ] || [ "${sdk:-0}" -ge 33 ] || die "폰 안 녹음은 안드로이드 13 부터 된다 (이 폰은 API ${sdk:-?})"

a shell dumpsys audio > "$tmp/audio"
rc=0; judge volume < "$tmp/audio" || rc=$?
case $rc in 0) ;; 1) echo "sound-test: 소리 문제"; exit 1 ;; *) die "음소거인지 모르면 들린다고 할 수 없다" ;; esac

cache=$HOME/.cache/pocketop/sound
good() { [ -f "$2" ] && echo "$1  $2" | sha256sum -c --status; }
get() { # <이름> <sha256> <주소>
  if good "$2" "$cache/$1"; then return 0; fi
  curl -fsSL --retry 2 -o "$tmp/$1" "$3" || die "$1 을 받지 못함: $3"
  good "$2" "$tmp/$1" || die "받은 $1 의 해시가 다름"
  mv "$tmp/$1" "$cache/$1"
}
mkdir -p "$cache"
get scrcpy.jar 7adb82c9634e015df3b34d7eef44a2a0fde4cd2a5d302a886e438e47f15c1739 https://github.com/Genymobile/scrcpy/releases/download/v5.1/scrcpy-server-v5.1
dex=$cache/capture-$(sha256sum "$here/SoundCapture.java" | cut -c1-16).jar
if [ ! -f "$dex" ]; then
  command -v javac >/dev/null || die "javac 가 없음 (JDK 를 깐다)"
  get r8.jar 0d4f2f68c4fcbc9434eff122f41feb6fb1d98efd2faa530cec1abacab1cea03d https://dl.google.com/android/maven2/com/android/tools/r8/8.13.25/r8-8.13.25.jar
  mkdir "$tmp/classes"
  { javac --release 8 -nowarn -d "$tmp/classes" "$here/SoundCapture.java" &&
    java -cp "$cache/r8.jar" com.android.tools.r8.D8 --min-api 30 --output "$tmp/capture.jar" "$tmp"/classes/*.class; } > "$tmp/build.log" 2>&1 ||
    { tail -5 "$tmp/build.log" >&2; die "녹음 프로그램을 빌드하지 못함"; }
  mv "$tmp/capture.jar" "$dex"
fi
uid=$(a shell pm list packages -U "$PKG" | tr -d '\r' | sed -n "s/^package:$PKG uid:\([0-9]*\).*/\1/p")
[ -n "$uid" ] || die "폰에 $PKG 가 없음"

if [ -n "$play" ]; then
  total=$((wait + secs + 10))
  judge tone "$tmp/tone.wav" "$total" "${gap[@]}" || usage
  as_app sh -c "'cat > $GUEST'" < "$tmp/tone.wav" || die "시험음을 우분투에 넣지 못함 (데스크탑이 떠 있나)"
  intent guicmd "timeout $total $play /run/deck/${GUEST##*/}"
  sleep "$wait"
fi

sent=1
{ a shell mkdir -p "$far" && a push "$dex" "$far/capture.jar" && a push "$cache/scrcpy.jar" "$far/scrcpy.jar"; } >/dev/null 2>&1 || die "녹음 프로그램을 폰에 넣지 못함"
[ "$kind" = app ] || echo "   폰 마이크를 $((secs + 1))초 켠다"
# 앞 1초는 버린다: 녹음을 켤 때 안드로이드가 소리 길을 다시 이으며 0.5초쯤 흔들린다
rc=0
a exec-out "CLASSPATH=$far/capture.jar:$far/scrcpy.jar timeout $((secs + 8)) app_process / SoundCapture $kind $uid $secs 1000" < /dev/null |
  judge record "$how" "$secs" || rc=${PIPESTATUS[1]}
if [ "$rc" != 0 ]; then
  [ -z "$play" ] || as_app tail -n 5 files/gui/cmd.log 2>/dev/null | sed 's/^/   우분투: /' || true
fi
exit "$rc"
