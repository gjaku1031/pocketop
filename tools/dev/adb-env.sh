# shellcheck shell=bash
# 폰에 붙는 도구(tools/dev·tools/debug)가 source 하는 공통: 어느 기기인지 정하고, 잠금을 보고, adb 를 부른다.
# 기기: 환경 변수 POCKETOP_ADB_SERIAL, 없으면 저장소 밖 ~/.config/pocketop/adb-serial 의 첫 줄. 값은 셋 중 하나다:
#   USB 시리얼이나 `adb devices` 에 보이는 이름 · <주소>:<포트> · <주소> (무선 디버깅. 포트는 켤 때마다 바뀌어, 없으면 찾는다)
# 둘 다 없으면 멈춘다: 기기가 하나만 붙어 있어도 대신 고르지 않는다. 처음 쓰는 컴퓨터는 먼저 `adb pair <주소>:<페어링 포트> <코드>`.
export PKG=io.github.gjaku1031.pocketop
dev_here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
die() { echo "${0##*/}: $*" >&2; exit 1; }
online() { [ "$(adb -s "$1" get-state 2>/dev/null)" = device ]; }

connect() { # <주소:포트>: 붙으면 serial 에
  adb connect "$1" >/dev/null 2>&1 || true
  if online "$1"; then serial=$1; return 0; fi
  adb disconnect "$1" >/dev/null 2>&1 || true
  return 1
}

# 기기를 정하고 붙는다 → serial
pick_device() {
  local want=${POCKETOP_ADB_SERIAL:-} conf=${POCKETOP_ADB_SERIAL_FILE:-$HOME/.config/pocketop/adb-serial} s ports p
  if [ -z "$want" ] && [ -f "$conf" ]; then want=$(grep -vE '^[[:space:]]*(#|$)' "$conf" | head -1 | tr -d '[:space:]' || true); fi
  if [ -z "$want" ]; then
    { echo "${0##*/}: 어느 기기인지 모름. POCKETOP_ADB_SERIAL=<시리얼이나 주소> 를 주거나 $conf 에 한 줄로 적는다. 지금 붙어 있는 것:"
      adb devices | sed '1d; /^$/d; s/^/  /'; } >&2
    exit 2
  fi
  if online "$want"; then serial=$want; return 0; fi
  case $want in
    *:*) connect "$want" || die "$want 에 붙지 못함 (무선 디버깅이 켜져 있나, 포트가 바뀌었나. 포트를 빼고 주면 찾는다)" ;;
    *.*)
      while read -r s; do if online "$s"; then serial=$s; return 0; fi; done < <(adb devices | awk -v h="$want:" 'index($1, h) == 1 { print $1 }')
      echo "${0##*/}: $want 의 무선 디버깅 포트를 찾는 중" >&2
      ports=$("$dev_here/adb-probe.py" "$want") || true
      for p in $ports; do if connect "$want:$p"; then return 0; fi; done
      [ -z "$ports" ] || die "$want 이 이 컴퓨터를 거절함. 폰의 무선 디버깅 > 페어링 코드로 기기 페어링 을 띄우고: adb pair $want:<페어링 포트> <코드>"
      die "$want 에서 무선 디버깅 포트를 못 찾음 (켜져 있나, 같은 망인가)" ;;
    *) die "$want 이 붙어 있지 않음 (adb devices 확인)" ;;
  esac
}

a() { adb -s "$serial" "$@"; }
as() { a shell run-as "$PKG" "$@"; }   # 앱의 uid 로 (debuggable 빌드만)
# 폰의 sh 가 다시 쪼개지 않게 작은따옴표 한 겹으로
quote() { printf "'%s'" "${1//\'/\'\\\'\'}"; }

# 잠금 파일은 기기마다 하나. 같은 폰이 USB 와 무선에서 다른 이름으로 보여 제조사 시리얼로 가른다
lock_path() {
  local id; id=$(a shell getprop ro.serialno | tr -cd 'A-Za-z0-9._-')
  [ -n "$id" ] || die "기기 번호를 읽지 못함 ($serial)"
  lock=${POCKETOP_LOCK_DIR:-$HOME/.cache/pocketop/lock}/$id
}
# 폰에 무언가를 보내는 도구가 먼저 부른다. 남이 쥐었으면 종료 5. 잠금이 없으면 지나간다 (혼자 쓰는 폰)
need_free() {
  local owner='' rest=''
  lock_path
  [ -e "$lock" ] || return 0
  read -r owner rest < "$lock" || true
  [ "$owner" = "${POCKETOP_LOCK_OWNER:-}" ] && [ -n "$owner" ] && return 0
  echo "${0##*/}: 폰을 '$owner $rest' 가 쓰는 중. 내 잠금이면 POCKETOP_LOCK_OWNER=<내 이름> 을 준다 (안 보냄)" >&2
  exit 5
}
# 디버그 명령 하나: intent <키> <값>
intent() { a shell "am start -n $PKG/.DeckActivity --es $1 $(quote "$2")" 2>&1 | grep -vE '^(Starting: |Warning: Activity not started)' >&2 || true; }
