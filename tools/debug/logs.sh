#!/bin/bash
# 폰의 로그를 폴더 하나로 받고, 죽은 기록과 안드로이드가 끝낸 자식 프로세스를 한눈에 보인다.
# 읽기만 한다. 다만 release 종류에서는 앱에 로그를 복사해 달라고 명령 하나를 보낸다 (개발자 옵션이 켜져 있어야 한다).
# usage: tools/debug/logs.sh [폴더]   (기본 ~/.cache/pocketop/logs/<시각>)
# 받는 것: logcat.txt (모든 앱), crash.txt, tombstone.txt, 앱의 files/gui/*.log·guest-install.log·moonlight/log/*.log·moonlight/log/bad/*.csv.
# 끝나는 값: 0 다 받음 · 1 폰에 붙지 못함 · 2 쓰는 법 · 3 앱의 파일을 못 받았거나 덜 받음 (나머지는 받고 요약도 찍는다) · 5 남이 폰을 쥠.
# 다른 앱의 로그와 주소·계정 이름이 들어 있다. 이슈에 붙일 때는 필요한 줄만 골라 가린다.
set -euo pipefail
# shellcheck source=tools/dev/adb-env.sh
. "$(dirname "$0")/../dev/adb-env.sh"
[ $# -le 1 ] || { sed -n '4s/^# //p' "$0" >&2; exit 2; }
pick_device
out=${1:-$HOME/.cache/pocketop/logs/$(date +%y%m%d-%H%M%S)}
(umask 077; mkdir -p "$out")
a logcat -d -v threadtime > "$out/logcat.txt"
a logcat -d -b crash -v threadtime > "$out/crash.txt"
# 네이티브로 죽은 기록은 crash 버퍼가 비어 있고 여기에만 남는 폰이 있다
a shell dumpsys dropbox --print SYSTEM_TOMBSTONE > "$out/tombstone.txt" 2>&1 || true
rc=0
if app_files_ready && { app_sh "ls gui/*.log guest-install.log moonlight/log/*.log moonlight/log/bad/*.csv 2>/dev/null" > "$out/.list" 2>/dev/null || [ -s "$out/.list" ]; }; then
  while read -r f; do
    mkdir -p "$out/$(dirname "$f")"
    app_cat "$f" > "$out/$f" || { echo "logs.sh: $f 을 다 받지 못함" >&2; rc=3; }
  done < <(tr -d '\r' < "$out/.list")
else
  echo "logs.sh: 앱의 파일은 못 받음 (안 깔렸거나, 파일이 없거나, 위의 까닭)" >&2; rc=3
fi
rm -f "$out/.list"
count() { grep -cE "$1" "$2" || true; }
echo "자바로 죽음: $(count "Process: ${PKG//./\\.}" "$out/crash.txt") · 네이티브로 죽음: $(count ">>> .*${PKG//./\\.}" "$out/tombstone.txt")"
echo "안드로이드가 끝낸 자식 프로세스: $(count 'Killing .*PhantomProcessRecord' "$out/logcat.txt")"
[ $rc = 0 ] && got=받음 || got="앱의 파일이 빠진 채 받음"
echo "$got: $out ($(find "$out" -type f | wc -l)개 파일, $(du -sh "$out" | cut -f1))"
exit $rc
