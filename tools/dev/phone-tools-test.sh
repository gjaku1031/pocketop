#!/bin/bash
# 폰에 붙는 도구(tools/dev·tools/debug)의 시험: 가짜 adb·gh 로 폰 없이, 몇 초. usage: tools/dev/phone-tools-test.sh
# shellcheck disable=SC2001,SC2016  # 여러 줄 들여쓰기는 sed 로, 작은따옴표 안은 뒤의 bash 가 푼다
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
export F=$T/f HOME=$T/home
export POCKETOP_ADB_SERIAL=USB1 DEPLOY_POLL=0.05 DEPLOY_WAIT=1 GUI_POLL=0.05
unset POCKETOP_LOCK_OWNER POCKETOP_LOCK_DIR POCKETOP_ADB_SERIAL_FILE
mkdir -p "$T/bin" "$HOME"
fail=0; out=; rc=0
run() { rc=0; out=$("$@" 2>&1) || rc=$?; }
# is <이름> <종료 코드> [출력에 있어야 할 글…]
is() {
  local n=$1 c=$2 w bad=; shift 2
  [ "$rc" = "$c" ] || bad="종료 $rc, 기대 $c"
  for w in "$@"; do grep -qF -- "$w" <<< "$out" || bad="$bad 없음:'$w'"; done
  if [ -z "$bad" ]; then echo "ok   $n"; else echo "FAIL $n ($bad)"; sed 's/^/     /' <<< "$out"; fail=1; fi
}
yes_() { local n=$1; shift; if "$@"; then echo "ok   $n"; else echo "FAIL $n"; fail=1; fi; }
sent() { [ -e "$F/sent" ]; }          # 폰에 무언가 보냈나
silent() { ! sent; }
fresh() { rm -rf "$F"; mkdir -p "$F/app"; printf 'USB1\n' > "$F/devices"; echo HW1 > "$F/hw"; echo 100 > "$F/pid"; echo aaaaaaa > "$F/ver"; echo old > "$F/time"; : > "$F/log"; }

# 가짜 adb. $F: devices(붙은 이름), refuse(connect 를 거절), hw(제조사 시리얼), ver·time(깔린 판. time 이 없으면 안 깔림),
#   install(설치의 답. ok 면 깔림, drop 이면 깔렸는데 끊긴 것처럼 답함), reply(명령을 받으면 로그에 붙일 줄), die(명령을 받으면 앱이 죽음), ps, displays, app/(앱의 파일),
#   window(dumpsys window 의 답), keys(가상 키보드로 넣으면 부를 프로그램: 넣은 순서 파일을 받는다)
cat > "$T/bin/adb" <<'A'
#!/bin/bash
echo "$*" >> "$F/calls"
case $1 in
  devices) echo "List of devices attached"; sed 's/$/\tdevice/' "$F/devices"; echo; exit ;;
  connect) [ -e "$F/refuse" ] || echo "$2" >> "$F/devices"; exit ;;
  disconnect) exit ;;
esac
[ "$1" = -s ] || exit 9
grep -qxF "$2" "$F/devices" || { echo "error: device '$2' not found" >&2; exit 1; }
shift 2
case $1 in
  get-state) echo device; exit ;;
  install)
    echo install >> "$F/sent"
    case $(cat "$F/install") in
      ok) echo new > "$F/time"; cp "$F/newver" "$F/ver"; echo Success ;;
      drop) echo new > "$F/time"; cp "$F/newver" "$F/ver"; echo "adb: failed to install: closed" >&2; exit 1 ;;
      *) cat "$F/install" >&2; exit 1 ;;
    esac; exit ;;
  push) echo push >> "$F/sent"; echo "$2" > "$F/pushed"; exit ;;
  logcat) if [[ $* == *crash* ]]; then cat "$F/crash" 2>/dev/null; else cat "$F/log"; fi; exit ;;
esac
[ "$1" = shell ] || [ "$1" = exec-out ] || exit 9
shift; c="$*"
case $c in
  'getprop ro.serialno') cat "$F/hw" ;;
  'getprop ro.build.version.sdk') cat "$F/sdk" ;;
  'dumpsys audio') cat "$F/audio" ;;
  'dumpsys window') cat "$F/window" ;;
  *'uinput - <'*) echo uinput >> "$F/sent"; "$F/keys" "$(cat "$F/pushed")" ;;
  'ls /data/local/tmp/'*) echo done ;;
  'mkdir -p'*|pkill*) echo "$c" >> "$F/sent" ;;
  CLASSPATH=*) echo "$c" >> "$F/sent"; cat "$F/rec" ;;
  'pm list packages -U'*) echo "package:io.github.gjaku1031.pocketop uid:10123" ;;
  'input keyevent'*) echo "$c" >> "$F/sent" ;;
  *lastUpdateTime*) if [ -e "$F/time" ]; then echo "lastUpdateTime=$(cat "$F/time")"; else echo none; fi ;;
  *versionName*) echo "versionName=$(cat "$F/ver")" ;;
  *versionCode*) echo "versionCode=7 minSdk=30" ;;
  date*) echo "12-01 10:00:00.000000001" ;;
  pidof*) cat "$F/pid" ;;
  'am start'*) echo "$c" >> "$F/sent"
    sh -c "set -- $c; while [ \$# -gt 1 ]; do shift; done; printf '%s\n' \"\$1\"" > "$F/value"   # 폰의 sh 가 쪼갠 뒤의 값
    case $c in *'pocketop debug files'*|*"pocketop 'debug files'"*) if [ -e "$F/developer" ]; then touch "$F/copied"; echo '12-01 10:00:01.000 I/Pocketop    (  100): pocketop debug → 복사함 2개' >> "$F/log"
      else echo '12-01 10:00:01.000 I/Pocketop    (  100): pocketop debug → 실패: 디버그 인텐트는 설정의 개발자 옵션을 켜야 받음 (무시)' >> "$F/log"; fi ;; esac
    cat "$F/reply" >> "$F/log" 2>/dev/null; [ ! -e "$F/die" ] || echo 200 > "$F/pid"
    case $c in *' guicmd '*pocketop-key-count.*) : > "$F/app/files/.wayland-rt/pocketop-key-count.bin" ;; esac ;;   # 기록하는 쪽이 떴다
  'logcat -d'*) cat "$F/log" ;;
  ps*) cat "$F/ps" ;;
  *--display-id) cat "$F/displays" ;;
  'screencap -p -d 22') printf '\211PNG모니터' ;;
  'dumpsys dropbox'*) cat "$F/tomb" 2>/dev/null ;;
  cat\ /sdcard/*|'cd /sdcard/'*) [ -e "$F/copied" ] || exit 1; c=${c//\/sdcard\/Android\/data\/io.github.gjaku1031.pocketop\/files\/debug/$F/app/files}; eval "$c" ;;
  run-as*) [ ! -e "$F/release" ] || { echo "run-as: package not debuggable" >&2; exit 1; }
    shift 2; [ $# -gt 0 ] || set -- $c
    cd "$F/app"; if [ "$1" = sh ]; then mkdir -p files; eval "$*"; else "$@"; fi ;;
  *) exit 9 ;;
esac
A
# 가짜 gh: runs("번호 커밋"), artifacts(아티팩트가 있는 실행), tags("커밋 태그"). 답은 진짜 JSON 으로 만들어 도구의 -q 식을 jq 로 돌린다
cat > "$T/bin/gh" <<'G'
#!/bin/bash
echo "gh $*" >> "$F/gh"
[ ! -e "$F/gh-off" ] || { echo "gh: not logged in" >&2; exit 4; }
case "$1 $2" in
  *workflows/build.yml/runs*)
    jq -Rn '{workflow_runs: [inputs | split(" ") | {id: .[0], head_sha: .[1], repository: {full_name: "a/b"}, head_repository: {full_name: (.[2] // "a/b")}}]}' "$F/runs" | jq -r "$4" ;;
  *artifacts) r=${2%/artifacts}; r=${r##*/}; if grep -qx "$r" "$F/artifacts"; then x=false; else x=true; fi
    jq -rn "{artifacts: [{id: 1, name: \"app-debug\", expired: $x}]} | $4" ;;
  *releases*) jq -Rn '[inputs | split(" ") | {draft: false, target_commitish: .[0], tag_name: .[1]}]' "$F/tags" | jq -r "$4" ;;
  'run download') echo "apk $3" > "$7/app-debug.apk" ;;
  'release download') echo "apk $3" > "$7/pocketop-9.apk" ;;
  *) exit 9 ;;
esac
G
chmod +x "$T/bin/"*
PATH=$T/bin:$PATH
# 가짜 빌드 커밋이 도는 작은 저장소: 도구는 제 자리의 저장소를 본다
repo=$T/repo; mkdir -p "$repo/tools"; cp -r "$root/tools/dev" "$root/tools/debug" "$repo/tools/"
git init -q -b main "$repo"
commit() { git -C "$repo" -c user.name=t -c user.email=t@example.com commit -q --allow-empty --no-verify -m "$1"; git -C "$repo" rev-parse HEAD; }
c1=$(commit 하나); c2=$(commit 둘)
git -C "$repo" update-ref refs/remotes/origin/main "$c2"
dev=$repo/tools/dev dbg=$repo/tools/debug

echo "== 기기 정하기"
fresh; run env -u POCKETOP_ADB_SERIAL "$dbg/shot.sh" phone
is "정하지 않았으면 하나만 붙어 있어도 고르지 않는다" 2 "어느 기기인지 모름" USB1
run env POCKETOP_ADB_SERIAL=USB2 "$dev/phone-lock.sh" who; is "정한 기기가 없으면 다른 것으로 가지 않는다" 1 "USB2 이 붙어 있지 않음"
mkdir -p "$HOME/.config/pocketop"; printf '# 내 폰\nUSB1\n' > "$HOME/.config/pocketop/adb-serial"
run env -u POCKETOP_ADB_SERIAL "$dev/phone-lock.sh" who; is "설정 파일의 첫 줄" 1 "없음"
run env POCKETOP_ADB_SERIAL=USB2 "$dev/phone-lock.sh" who; is "환경 변수가 설정 파일을 이긴다" 1 "USB2"
rm "$HOME/.config/pocketop/adb-serial"
export POCKETOP_ADB_SERIAL=192.0.2.10:5555
run "$dev/phone-lock.sh" who; is "주소와 포트면 붙는다" 1 "없음"; yes_ "adb connect 를 불렀다" grep -qx 'connect 192.0.2.10:5555' "$F/calls"
fresh; touch "$F/refuse"; run "$dev/phone-lock.sh" who; is "붙지 못하면 까닭" 1 "192.0.2.10:5555 에 붙지 못함"
export POCKETOP_ADB_SERIAL=192.0.2.10
fresh; echo 192.0.2.10:4001 >> "$F/devices"; run "$dev/phone-lock.sh" who; is "주소만 주면 이미 붙은 것을 쓴다" 1 "없음"
yes_ "그때는 새로 붙지 않는다" bash -c '! grep -q ^connect "$F/calls"'
# 진짜 adb-probe.py 를 이 컴퓨터의 가짜 adbd 에: 인사에 답하는 포트만 낸다
run python3 - "$dev/adb-probe.py" <<'P'
import socket, subprocess, sys, threading
def serve(answer):
    s = socket.create_server(("127.0.0.1", 0))
    def loop():
        while True:
            c, _ = s.accept()
            c.recv(64)
            c.sendall(answer)
            c.close()
    threading.Thread(target=loop, daemon=True).start()
    return s.getsockname()[1]
adbd, web = serve(b"STLS" + b"\0" * 20), serve(b"HTTP/1.1 400 Bad Request\r\n\r\n")
got = subprocess.run([sys.argv[1], "127.0.0.1", str(min(adbd, web)), str(max(adbd, web))], capture_output=True, text=True).stdout.split()
print("맞음" if got == [str(adbd)] else f"틀림 {got} adbd={adbd} web={web}")
P
is "포트 찾기: adbd 만 고른다" 0 맞음
printf '#!/bin/bash\necho 4002\n' > "$dev/adb-probe.py"
fresh; run "$dev/phone-lock.sh" who; is "안 붙어 있으면 포트를 찾아 붙는다" 1 "포트를 찾는 중" "없음"
fresh; touch "$F/refuse"; run "$dev/phone-lock.sh" who; is "adbd 가 거절하면 페어링 안내" 1 "adb pair 192.0.2.10:"
cp "$root/tools/dev/adb-probe.py" "$dev/"
export POCKETOP_ADB_SERIAL=USB1

echo "== 잠금"
fresh; run "$dev/phone-lock.sh" take kim "설치 시험"; is "잡는다" 0 "잡음: kim 설치 시험"
run "$dev/phone-lock.sh" take lee x; is "남이 쥐었으면 1" 1 "이미 잠김: kim 설치 시험"
run "$dev/phone-lock.sh" take kim x; is "내 것을 다시 잡으면 0" 0 "이미 내 잠금"
run "$dev/phone-lock.sh" release lee; is "남의 것은 못 푼다" 1 "내 잠금이 아님"
for t in "$dbg/gui.sh status" "$dbg/moon-frames.sh 1" "$dbg/monitor-jank.sh 10 --mouse" "$dev/deploy.sh install --apk $T/bin/adb"; do
  # shellcheck disable=SC2086  # 낱말로 나눠 넘긴다
  for who in '' lee; do run env POCKETOP_LOCK_OWNER=$who $t; is "${t##*/repo/} (이름 '$who'): 남의 잠금이면 5" 5 "kim 설치 시험"; done
done
yes_ "아무것도 보내지 않았다" silent
echo USB9 >> "$F/devices"; run env POCKETOP_ADB_SERIAL=USB9 "$dev/phone-lock.sh" who; is "같은 폰이 다른 이름으로 보여도 같은 잠금" 0 kim
echo HW2 > "$F/hw"; run env POCKETOP_ADB_SERIAL=USB9 "$dev/phone-lock.sh" who; is "다른 폰은 따로" 1 "없음"
echo HW1 > "$F/hw"; run "$dev/phone-lock.sh" release kim; is "푼다" 0 "풀음"

echo "== 디버그 명령"
ans() { echo "12-01 10:00:01.000 I/Pocketop    (  100): $1"; }
fresh; ans "pocketop desktop → Opening the desktop" > "$F/reply"; run "$dbg/gui.sh" "desktop open"; is "답 줄을 낸다" 0 "Opening the desktop"
yes_ "pocketop 키로 보낸다" grep -q -- "--es pocketop" "$F/sent"
fresh; ans "pocketop notify → 됨" > "$F/reply"; run "$dbg/gui.sh" "notify it's  \$HOME; 둘"; is "까다로운 값" 0
yes_ "값이 글자 그대로 간다" [ "$(cat "$F/value")" = "notify it's  \$HOME; 둘" ]
fresh; ans "pocketop debug → 실패: 모르는 명령: zz" > "$F/reply"; run "$dbg/gui.sh" "debug zz"; is "못 한다는 답은 1" 1 "모르는 명령"
fresh; ans "gui monitor → 옛 키의 답" > "$F/reply"; run "$dbg/gui.sh" "debug monitor" --wait 1; is "다른 키의 답은 내 답이 아니다" 4 "답이 없음"
fresh; { ans "pocketop ubuntu → 시작"; ans "설치 끝"; } > "$F/reply"; run "$dbg/gui.sh" "ubuntu replace yes" --until "설치 (끝|실패)"; is "--until 의 줄까지" 0 "시작" "설치 끝"
fresh; ans "pocketop ubuntu → 시작" > "$F/reply"; touch "$F/die"; run "$dbg/gui.sh" "ubuntu replace yes" --until "설치 끝"; is "기다리는 동안 앱이 죽으면 3" 3 "앱이 죽음 (pid 100 → 200)"
fresh; run "$dbg/gui.sh" "'desktop open'"; is "겹 따옴표는 거절" 1 "따옴표는 뺀다"; yes_ "보내지 않았다" silent

echo "== 설치"
apk=$T/x.apk; echo apk > "$apk"
fresh; echo ok > "$F/install"; echo bbbbbbb > "$F/newver"; run "$dev/deploy.sh" install --apk "$apk"; is "받아 둔 것을 깐다" 0 "깔림: versionName=bbbbbbb"
yes_ "지우는 명령은 없다" bash -c '! grep -qE "uninstall|pm clear" "$F/calls"'
fresh; rm "$F/time"; echo ok > "$F/install"; echo b > "$F/newver"; run "$dev/deploy.sh" install --apk "$apk"; is "처음 까는 폰" 0 "깔림"
fresh; echo drop > "$F/install"; echo b > "$F/newver"; run "$dev/deploy.sh" install --apk "$apk"; is "끊겨 실패로 보여도 깔렸으면 0" 0 "깔림"
fresh; echo "adb: closed" > "$F/install"; run "$dev/deploy.sh" install --apk "$apk"; is "깔린 시각이 그대로면 1" 1 "깔리지 않음"
fresh; echo "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match]" > "$F/install"; run "$dev/deploy.sh" install --apk "$apk"
is "서명이 다르면 무엇을 할지 알린다" 1 "서명이 다르다" "폰은 그대로다" "백업을 먼저" "adb -s USB1 uninstall io.github.gjaku1031.pocketop"
yes_ "스스로 지우지 않는다" bash -c '! grep -qE "uninstall|pm clear" "$F/calls"'
fresh; echo "Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]" > "$F/install"; run "$dev/deploy.sh" install --apk "$apk"; is "그 밖의 실패는 원문" 1 "INSUFFICIENT_STORAGE"
fresh; echo "Failure [INSTALL_FAILED_VERSION_DOWNGRADE: 1 < 2]" > "$F/install"; run "$dev/deploy.sh" install --apk "$apk"; is "번호가 낮으면 다시 빌드하라고 한다" 1 "다시 빌드하면"

pub() { fresh; echo ok > "$F/install"; echo "0.1.0-dev.9+${1:0:7}" > "$F/newver"; : > "$F/artifacts"; : > "$F/tags"; printf '12 %s\n11 %s\n' "$c2" "$c1" > "$F/runs"; }
pub "$c2"; echo 12 > "$F/artifacts"; run "$dev/deploy.sh" install main; is "main 의 새 아티팩트" 0 "아티팩트 (실행 12), 커밋 ${c2:0:7}" "깔림: versionName=0.1.0-dev.9+${c2:0:7}"
yes_ "새 빌드에는 주의가 없다" bash -c '! grep -q 주의 <<< "$1"' _ "$out"
pub "$c2"; echo 11 > "$F/artifacts"; echo "$c2 build-9" > "$F/tags"; run "$dev/deploy.sh" install main; is "아티팩트가 없으면 같은 커밋의 Release 가 옛 아티팩트보다 먼저" 0 "Release build-9"
pub "$c1"; echo 11 > "$F/artifacts"; run "$dev/deploy.sh" install main; is "옛 빌드면 빠진 커밋 수를 알린다" 0 "origin/main 의 커밋 1개가 없음"
pub "$c2"; echo 13 > "$F/artifacts"; printf '13 %s fork/b\n' "$c1" > "$F/runs"; run "$dev/deploy.sh" install main; is "포크의 실행은 받지 않는다" 1 "받을 빌드가 없음"; yes_ "설치하지 않았다" silent
pub "$c2"; run "$dev/deploy.sh" install main; is "성공했는데 APK 가 없으면 시험 Release 안내" 1 "release_tag=test-1"
pub "$c1"; echo 12 > "$F/artifacts"; run "$dev/deploy.sh" install main; is "깔린 판이 받은 것과 다르면 1" 1 "받은 것과 다름"
pub "$c2"; echo 12 > "$F/artifacts"; run env -u POCKETOP_ADB_SERIAL "$dev/deploy.sh" download main; is "받기만 할 때는 폰이 필요 없다" 0 "받음"; yes_ "폰을 부르지 않았다" [ ! -e "$F/calls" ]
pub "$c2"; touch "$F/gh-off"; run "$dev/deploy.sh" install main; is "GitHub 를 못 읽으면 다른 길을 알린다" 1 "--apk"
pub "$c2"; echo 12 > "$F/artifacts"; run "$dev/deploy.sh" download "a/b c"; yes_ "브랜치 이름을 주소에 맞게 싼다" grep -q 'branch=a%2Fb%20c' "$F/gh"

echo "== 화면·두 벌 세기·로그"
fresh; printf 'Display 11 (HWC display 0): port=0 displayName=""\nDisplay 22 (HWC display 2): port=1 displayName="M"\n' > "$F/displays"
run "$dbg/shot.sh" monitor "$T/m.png"; is "모니터 화면을 뜬다" 0 "$T/m.png"; yes_ "모니터의 번호로 떴다" grep -q 모니터 "$T/m.png"
sed -i 2d "$F/displays"; run "$dbg/shot.sh" monitor "$T/none.png"; is "모니터가 없으면 1" 1 "monitor 화면이 없음"; yes_ "빈 파일을 남기지 않는다" [ ! -e "$T/none.png" ]
fresh; printf '  PID  PPID ARGS\n 5 4 startplasma-wayland\n 6 5 /usr/bin/kwin_wayland_wrapper --xwayland\n 7 6 /usr/bin/kwin_wayland --x\n 8 5 /usr/bin/plasmashell\n 9 3 /usr/bin/pulseaudio -n\n 10 3 sh -c plasmashell\n' > "$F/ps"
run "$dbg/desktop-count.sh"; is "한 벌" 0 "한 벌"
echo " 18 5 plasmashell" >> "$F/ps"; run "$dbg/desktop-count.sh"; is "plasmashell 이 둘" 1 "두 벌" "8 18"
sed -i -e '/ 18 /d' -e 's/ 5 4 / 5 1 /' "$F/ps"; run "$dbg/desktop-count.sh"; is "부모 없이 남은 세션" 1 "남긴 것: 5"
sed -i '/plasma/d' "$F/ps"; run "$dbg/desktop-count.sh"; is "안 떠 있으면 3" 3 "덜 떴음"
fresh; mkdir -p "$F/app/files/gui"; echo w > "$F/app/files/gui/wayland.log"; echo g > "$F/app/files/guest-install.log"
echo "12-01 I ActivityManager: Killing PhantomProcessRecord {1}" > "$F/log"; echo "E AndroidRuntime: Process: io.github.gjaku1031.pocketop, PID: 1" > "$F/crash"
run "$dbg/logs.sh" "$T/logs"; is "로그를 받아 센다" 0 "자바로 죽음: 1 · 네이티브로 죽음: 0" "자식 프로세스: 1"
yes_ "앱의 파일도 받는다" [ "$(cat "$T/logs/gui/wayland.log" "$T/logs/guest-install.log")" = $'w\ng' ]
touch "$F/release"; run "$dbg/logs.sh" "$T/logs2"; is "release 종류에서 개발자 옵션이 꺼졌으면 3 으로 끝나되 나머지는 받는다" 3 "개발자 옵션" "앱의 파일은 못 받음" "자바로 죽음: 1" "앱의 파일이 빠진 채 받음"
yes_ "나머지는 받아 두었다" [ -s "$T/logs2/crash.txt" ]
touch "$F/developer"; : > "$F/log"; run "$dbg/logs.sh" "$T/logs3"; is "켜져 있으면 앱이 복사해 준 것을 받는다" 0 "받음"
yes_ "내용이 같다" [ "$(cat "$T/logs3/gui/wayland.log" "$T/logs3/guest-install.log")" = $'w\ng' ]
rm "$F/release"; ln -s 없음 "$F/app/files/gui/a.log"; run "$dbg/logs.sh" "$T/logs4"; is "하나를 못 받아도 나머지를 받고 3 으로 끝난다" 3 "gui/a.log 을 다 받지 못함" "앱의 파일이 빠진 채 받음"
yes_ "그 뒤의 파일도 받았다" [ "$(cat "$T/logs4/gui/wayland.log" "$T/logs4/guest-install.log")" = $'w\ng' ]

echo "== 모니터·문라이트 재기"
fresh; mkdir -p "$F/app/files/gui"; cp "$dbg/testdata/pace-new.log" "$F/app/files/gui/wayland.log"
run "$dbg/monitor-jank.sh" --last 9; is "쌓인 줄로 끊김을 센다" 0 "monitor-jank: windows 4 trusted 2 jank 5"
run "$dbg/monitor-jank.sh" --last 1; is "믿는 줄이 없으면 3" 3 "못 잼"
yes_ "읽기만 했다" silent
touch "$F/release" "$F/developer"; run "$dbg/monitor-jank.sh" --last 9; is "release 종류에서도 센다" 0 "monitor-jank: windows 4 trusted 2 jank 5"
run bash "$dbg/test.sh"; is "분석 스크립트의 시험" 0 "모두 통과"
fresh; run "$dbg/moon-frames.sh" 1 "$T/moon"; is "스트림이 없으면 없다고 적는다" 0 "프레임 기록이 없다" "모을 수 없다"
run "$dbg/moon-frames.sh" 61; is "앱이 간직하는 것보다 길게는 못 잰다" 2 usage

echo "== 소리"
run python3 "$dbg/sound-judge-test.py"; is "판정의 시험" 0 OK
# 가짜 폰: 정해 둔 녹음($F/rec)을 SoundCapture 의 모양으로 준다. 받기·빌드는 가짜 curl·javac·java 로
cat > "$T/rec.py" <<'P'
import sys, wave
with wave.open(sys.argv[1]) as w:
    x = memoryview(w.readframes(w.getnframes())).cast("h")[::3]   # 48kHz → 16kHz
sys.stdout.buffer.write(b"snd1\0\0\0\0" + x.tobytes())
P
vol() { printf -- '- STREAM_MUSIC:\n   Muted: %s\n   Max: 15\n   streamVolume:7\n   Devices: hdmi(400)\n- STREAM_ALARM:\n' "$1" > "$F/audio"; }
phone() { fresh; mkdir -p "$F/app/files/.wayland-rt"; vol false; echo 33 > "$F/sdk"; python3 "$T/rec.py" "$1" > "$F/rec"; }
snd=$dbg/sound-test.sh cache=$HOME/.cache/pocketop/sound
printf '#!/bin/bash\nwhile [ "$1" != -o ]; do shift; done; echo fake > "$2"\n' > "$T/bin/curl"
printf '#!/bin/bash\nwhile [ "$1" != -d ]; do shift; done; : > "$2/A.class"\n' > "$T/bin/javac"
printf '#!/bin/bash\nwhile [ "$1" != --output ]; do shift; done; echo dex > "$2"\n' > "$T/bin/java"
chmod +x "$T/bin/"*
run "$snd" tone "$T/good.wav" 6; is "시험음을 만든다" 0
run "$snd" tone "$T/gap.wav" 6 --gap 2.5:0.2; is "끊긴 시험음" 0
run "$snd" tone "$T/x.wav" 6 --gap x; is "틀린 --gap" 2 usage
phone "$T/good.wav"; run "$snd" app 3 --wait 1; is "해시가 다른 것은 폰에 넣지 않는다" 3 "해시가 다름" "잴 수 없음"
yes_ "보낸 것도 남긴 것도 없다" bash -c '[ ! -e "$F/sent" ] && [ -z "$(ls "$1")" ]' _ "$cache"
sed -i -E "s/ [0-9a-f]{64} / $(echo fake | sha256sum | cut -d' ' -f1) /" "$snd"
phone "$T/good.wav"; run "$snd" app 3 --wait 1; is "우분투에서 틀고 통과" 0 "나가는 곳 hdmi(400)" "끊긴 곳 없음" "sound-test: 통과"
yes_ "시험음을 우분투에서 틀었다" grep -qx 'debug guicmd timeout 14 paplay /run/pocketop/pocketop-sound.wav' "$F/value"
yes_ "Pocketop 의 소리만 녹음한다" grep -q 'SoundCapture app 10123 3 1000' "$F/sent"
yes_ "시험음과 녹음 프로그램을 치운다" bash -c '[ -z "$(ls "$F/app/files/.wayland-rt")" ] && tail -1 "$F/sent" | grep -q "pkill.*rm -rf /data/local/tmp/pocketop-sound"'
phone "$T/gap.wav"; run "$snd" app 4 --no-play; is "끊김을 시각과 길이로 찾는다" 1 "2.50초: 무음 " "sound-test: 소리 문제"
yes_ "우분투에는 보내지 않았다" [ ! -e "$F/value" ]
phone "$T/good.wav"; vol true; run "$snd" mic 3 --no-play; is "음소거면 마이크를 켜지 않고 1" 1 "꺼져 있음" "소리 문제"; yes_ "보내지 않았다" silent
phone "$T/good.wav"; : > "$F/audio"; run "$snd" app 3; is "음량을 모르면 통과가 아니다" 3 "읽지 못함"
phone "$T/good.wav"; echo 30 > "$F/sdk"; run "$snd" app 3; is "안드로이드 13 전의 폰" 3 "API 30"
phone "$T/good.wav"; echo 30 > "$F/sdk"; run "$snd" mic 3 --no-play; is "마이크는 그 폰에서도 된다" 0 "마이크를 4초 켠다" "통과"
phone "$T/good.wav"; touch "$F/release"; run "$snd" app 3 --wait 1; is "release 종류에는 시험음을 못 넣는다고 알린다" 3 "release 종류" "--no-play"; yes_ "폰에 보낸 것이 없다" [ ! -e "$F/sent" ]
run "$snd" app 3 --no-play; is "release 종류에서도 다른 데서 튼 시험음은 잰다" 0 "sound-test: 통과"
phone "$T/good.wav"; run "$snd" app 3 --any; is "시험음이 아닌 소리" 0 "소리가 나오는지만"
phone "$T/good.wav"; echo "SecurityException: no" > "$F/rec"; run "$snd" app 3 --no-play; is "폰이 녹음을 막으면 까닭과 함께 3" 3 "SecurityException" "잴 수 없음"
run "$snd" mic 10; is "마이크는 9초까지" 2 usage
run "$snd" mic --any; is "--any 는 폰 안 녹음만" 2 usage
run env POCKETOP_ADB_SERIAL=USB2 "$snd" app; is "폰에 못 붙은 것은 소리 문제가 아니다" 3 "잴 수 없음"

echo "== 키 세기"
run python3 "$dbg/key-count-test.py"; is "순서 만들기와 견주기의 시험" 0 OK
# 가짜 폰의 키보드와 기록 창: 넣은 순서 파일의 이름으로 무엇인지 안다.
#   $F: lang(지금 한/영), lang-key(한/영 키로만 바뀐다), deaf(안 바뀐다), blur(기록 창에 글이 안 간다), wrong(글자 하나가 빠지고 백스페이스 둘이 더 들어간다)
cat > "$T/keys" <<'K'
#!/bin/bash
rec=$F/app/files/.wayland-rt/pocketop-key-count.bin
case $1 in
  */probe.jsonl) [ -e "$F/blur" ] || { if [ "$(cat "$F/lang")" = hangul ]; then printf 'ㄱ '; else printf 'r '; fi >> "$rec"; } ;;
  */toggle.jsonl)
    [ ! -e "$F/deaf" ] || exit 0
    if [ -e "$F/lang-key" ] && ! grep -q '\[1, 122, 1,' "$1"; then exit 0; fi
    if [ "$(cat "$F/lang")" = hangul ]; then echo latin; else echo hangul; fi > "$F/lang.new"; mv "$F/lang.new" "$F/lang" ;;
  */events.jsonl)
    python3 - "${1%events.jsonl}expect.txt" "$([ -e "$F/wrong" ] && echo wrong)" >> "$rec" <<'P'
import sys
t = open(sys.argv[1], encoding="utf-8", newline="").read()
if sys.argv[2]:
    i = next(i for i, c in enumerate(t) if ord(c) > 127)
    t = t[:i] + t[i + 1:] + "\x7f\x7f"
sys.stdout.buffer.write(t.encode())
P
    echo "12-01 10:00:09.000 I/Pocketop    (  100): 키 갈래 10.0초: GUI $(grep -c ', 1, 0, 0, 0\]' "$1") (키보드 잡기 on, 마우스 잡기 on, 모니터 앱 ubuntu)" >> "$F/log" ;;
esac
K
chmod +x "$T/keys"
kphone() {
  fresh; rm -rf "$T/kc"; mkdir -p "$F/app/files/.wayland-rt"; echo "${1:-latin}" > "$F/lang"; cp "$T/keys" "$F/keys"
  printf '  mCurrentFocus=null\n  mCurrentFocus=Window{1 u0 io.github.gjaku1031.pocketop/io.github.gjaku1031.pocketop.PocketopActivity}\n' > "$F/window"
}
kc=$dbg/key-count.sh; export KEY_COUNT_NO_WAIT=1 POCKETOP_KEY_COUNT_DIR=$T/kc
kept() { find "$T/kc" -name "$1"; }   # 방금 잰 것이 남긴 파일: 앞의 것은 kphone 이 지웠다 (시각으로 고르면 CI 기계의 시계가 뒤로 맞춰질 때 못 찾는다)
kphone; run "$kc" latin 30; is "넣은 대로 받으면 통과" 0 "missing 0 extra 0 moved 0 통과"
yes_ "넣은 누름과 앱이 받은 누름을 같이 낸다" bash -c '[[ $1 =~ 넣은\ 누름\ ([0-9]+)\ →\ 앱이\ 데스크탑\ 갈래로\ 받은\ 누름\ ([0-9]+) ]] && [ "${BASH_REMATCH[1]}" = "${BASH_REMATCH[2]}" ]' _ "$out"
yes_ "기록 창을 데스크탑 안에 띄운다" grep -q "pocketop 'debug guicmd WAYLAND_DISPLAY=wayland-1 ghostty .*pocketop-key-count.sh" "$F/sent"
yes_ "기록 창을 KILL 로 닫고 우분투에 남기지 않는다" bash -c 'grep -q "pkill -KILL -f \[p\]ocketop-key-count" "$F/sent" && [ -z "$(ls "$F/app/files/.wayland-rt")" ]'
kphone; run "$kc" hangul 30; is "한글은 한글 상태로 바꾸고 잰다" 0 통과; yes_ "한/영을 한 번 바꿨다" [ "$(cat "$F/lang")" = hangul ]
kphone hangul; touch "$F/lang-key"; run "$kc" mixed 60; is "Ctrl+Space 가 안 들으면 한/영 키로" 0 통과
yes_ "잴 순서의 한/영도 그 키로" grep -q '\[1, 122, 1,' "$(kept events.jsonl)"
kphone hangul; touch "$F/deaf"; run "$kc" latin 30; is "한/영을 못 바꾸면 재지 않는다" 3 "한/영을 바꾸지 못함" "잴 수 없음"
kphone; touch "$F/blur"; run "$kc" latin 30; is "기록 창에 글이 안 가면 재지 않는다" 3 "시험 글자가 없음" "잴 수 없음"
kphone; touch "$F/wrong"; run "$kc" hangul 60; is "빠진 것과 더 들어간 것을 센다" 1 "빠짐 1: 글자 1" "더 들어감 2: 백스페이스 2" "다름"
kphone; run "$kc" stuck; is "뗌이 가지 않던 두 순서" 0 "누름 17 번" 통과
kphone; run "$kc" --qt mixed 60; is "Qt 입력란으로" 0 "(qt)" 통과
yes_ "Qt 입력란을 데스크탑 안에 띄운다" grep -q "pocketop 'debug guicmd WAYLAND_DISPLAY=wayland-1 QT_QPA_PLATFORM=wayland python3 /run/pocketop/pocketop-key-count.py " "$F/sent"
kphone; run "$kc" --chrome mixed 400; is "Chrome 의 입력란으로" 0 "(chrome)" 통과
yes_ "기록 페이지를 띄우고 Chrome 으로 연다" bash -c 'grep -q "debug guicmd python3 /run/pocketop/pocketop-key-count.py /run/pocketop/pocketop-key-count.bin" "$F/sent" && grep -q "pocketop .open http://127.0.0.1:18098/" "$F/sent"'
yes_ "페이지가 막을 수 없는 Ctrl 조합은 넣지 않는다" python3 -c 'import sys; t = open(sys.argv[1], encoding="utf-8", newline="").read(); c = {x for x in t if ord(x) < 32 and x != "\r"}; sys.exit(not (c and c <= set("\x01\x18\x1a")))' "$(kept expect.txt)"
kphone; echo "  mCurrentFocus=Window{2 u0 com.example.launcher/.Home}" > "$F/window"; run "$kc" latin 30; is "Pocketop 이 앞에 없으면 재지 않는다" 3 "앞에 없음" com.example.launcher; yes_ "보내지 않았다" silent
kphone; touch "$F/release"; run "$kc" latin 30; is "release 종류" 3 "debug 종류인가" "잴 수 없음"
run "$kc" bogus; is "모르는 종류" 2 usage
run env POCKETOP_ADB_SERIAL=USB2 "$kc" latin; is "폰에 못 붙은 것은 키 문제가 아니다" 3 "잴 수 없음"

if [ "$fail" = 0 ]; then echo "모두 통과"; else echo "실패 있음"; exit 1; fi
