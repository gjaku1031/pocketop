#!/bin/bash
# 컨테이너 안 (tools/rootfs/wine-app-test.sh 가 부른다): 앱의 Wine 을 진짜 Hangover·FEX 와 KWin 으로 본다 (ADR-0071). 줄마다 ok 나 FAIL
#  - wine 감싸개: 처음 부를 때 ~/.wine 을 맞추고 (Wayland, 파일 연결 끔), 설정이 붙는다
#  - 설치 프로그램이 시작 메뉴에 둔 바로가기로 Wine 이 메뉴 항목·창 짝짓기를 만든다 (파일 연결은 없음)
#  - 메뉴 항목으로 열면 폴더의 도우미가 뜨고, 창이 늦게 뜨는 동안만 '여는 중' 파일이 있다
#  - tray.exe 의 '끝내기' 는 그 프로그램에만 윈도우를 끌 때의 말을 보낸다. 프로그램이 다 끝나면 도우미와 wineserver 도 끝난다
#  - x64 프로그램은 FEX 2612.1 로 돌고, 번역 캐시가 남으며, FEX 의 판이 바뀌면 비운다
set -u
export HOME=/root XDG_RUNTIME_DIR=/tmp/xdg LANG=C.UTF-8 WAYLAND_DISPLAY=wayland-5
unset XDG_CURRENT_DESKTOP   # 감싸개가 넣는지 본다 (폰 터미널에는 없다)
if [ "${1:-}" != in ]; then mkdir -p "$XDG_RUNTIME_DIR"; chmod 700 "$XDG_RUNTIME_DIR"; exec dbus-run-session -- bash "$0" in; fi
# shellcheck source=tools/rootfs/plasma-container/desktop-lib.sh
. /pocketop/desktop-lib.sh
trap 'chmod -R a+rwX /out' EXIT
(unset WAYLAND_DISPLAY; KWIN_WAYLAND_NO_PERMISSION_CHECKS=1 KWIN_COMPOSE=Q exec kwin_wayland --virtual --socket wayland-5 --no-lockscreen) >> /out/kwin.log 2>&1 &
until_ 20 test -S "$XDG_RUNTIME_DIR/wayland-5" || { echo "FAIL KWin 이 뜨지 않음"; exit 1; }

# 시험 프로그램: guest/wine-tray/build.sh 와 같은 길로 빌드한다. slow 는 arm64, x64 는 x86-64 (FEX 로 돈다)
w=$(mktemp -d)
lib() { printf 'LIBRARY %s.dll\nEXPORTS\n' "$2" > "$w/$1-$2.def"; printf '%s\n' "${@:3}" >> "$w/$1-$2.def"; llvm-dlltool -m "$1" -d "$w/$1-$2.def" -l "$w/$1-$2.lib"; }
lib arm64 kernel32 ExitProcess GetStdHandle Sleep WriteFile
lib arm64 user32 CreateWindowExW DefWindowProcW DispatchMessageW GetMessageW RegisterClassExW
lib i386:x86-64 kernel32 ExitProcess GetStdHandle WriteFile
cc_() { clang --target="$1" -std=c11 -fshort-wchar -ffreestanding -fno-stack-protector -fno-builtin -O1 -Wall -Werror -c "$2" -o "$w/o.obj" && lld-link /nologo /entry:start /subsystem:"$3" /nodefaultlib /out:"$4" "$w/o.obj" "${@:5}"; }
if ! cc_ aarch64-pc-windows-msvc /pocketop/wine-slow.c windows /tmp/slow.exe "$w/arm64-kernel32.lib" "$w/arm64-user32.lib" ||
  ! cc_ x86_64-pc-windows-msvc /pocketop/wine-x64.c console /tmp/x64.exe "$w/i386:x86-64-kernel32.lib"; then echo "FAIL 시험 프로그램 빌드"; exit 1; fi

# 앱이 까는 꼴 그대로: /usr/local/bin/wine 이 감싸개. 앱이 보는 '여는 중' 폴더는 /run/pocketop/wine-opening 대신
ln -sfn /wine/wine /usr/local/bin/wine
export POCKETOP_WINE_OPENING=/tmp/opening POCKETOP_WINE_TRAY_GRACE=5
mkdir -p /tmp/opening
P=$HOME/.wine
ms() { date +%s%3N; }
noserver() { ! pgrep -x wineserver > /dev/null; }

eq "FEX 는 공식 PPA 의 2612.1, Hangover 의 FEX 꾸러미는 없음" "ii 2612.1-1~r / 0" \
  "$(dpkg-query -W -f '${db:Status-Abbrev}${Version}' fex-emu-wine) / $(dpkg -l 'hangover-lib*fex' 2>/dev/null | grep -c '^ii')"
eq "어느 FEX 인지 적는다 (감싸개가 번역 캐시를 건다)" "fex-emu-wine 2612.1-1~r" "$(cat /var/lib/pocketop/wine-fex)"
eq "상태 출력에 어느 FEX 인지" 1 "$(LANG=C /wine-install/pocketop-wine-install --status | grep -c '^x86 translator: official FEX 2612.1-1~r')"

t0=$(ms)
wine wineboot < /dev/null > /out/first.log 2>&1 || { echo "FAIL 처음 부름"; tail /out/first.log; exit 1; }
echo "알림: 처음 부름(폴더 만들기) $(( $(ms) - t0 ))ms"
eq "처음 부르면 ~/.wine 을 맞춘다" yes "$([ -s "$P/.pocketop-wine" ] && [ -e "$P/system.reg" ] && echo yes)"
eq "Wayland 로 그린다" 1 "$(grep -c '"Graphics"="wayland"' "$P/user.reg")"
eq "파일 연결은 만들지 않는다" 1 "$(grep -A2 -F '[Software\\Wine\\FileOpenAssociations]' "$P/user.reg" | grep -c '"Enable"="N"')"
eq "바탕화면은 폴더 안" no "$(if [ -L "$P/drive_c/users/root/Desktop" ]; then echo yes; else echo no; fi)"
t0=$(ms); wine cmd /c ver < /dev/null > /dev/null 2>&1
echo "알림: 둘째 부름(맞춘 폴더, 따뜻함) $(( $(ms) - t0 ))ms"
until_ 30 noserver

# 설치 프로그램이 하는 일: 시작 메뉴에 바로가기를 둔다 (shell32 의 IShellLink). Wine 이 그것으로 메뉴 항목을 만든다
printf 'Set s = CreateObject("WScript.Shell")\r\nSet f = CreateObject("Scripting.FileSystemObject")\r\np = "C:\\ProgramData\\Microsoft\\Windows\\Start Menu\\Programs\\TestApp"\r\nIf Not f.FolderExists(p) Then f.CreateFolder(p)\r\nSet l = s.CreateShortcut(p & "\\TestApp.lnk")\r\nl.TargetPath = "Z:\\tmp\\slow.exe"\r\nl.Save\r\n' > /tmp/mk.vbs
wine cscript 'Z:\tmp\mk.vbs' < /dev/null > /out/lnk.log 2>&1
entry=$HOME/.local/share/applications/wine/Programs/TestApp/TestApp.desktop
until_ 30 test -s "$entry" || { echo "FAIL 메뉴 항목이 생기지 않음"; find "$HOME/.local/share/applications" > /out/apps.txt; }
eq "메뉴 항목의 창 짝짓기 = 실행 파일 이름" StartupWMClass=slow.exe "$(grep '^StartupWMClass=' "$entry")"
eq "메뉴 항목은 wine 명령(감싸개)으로 연다" 1 "$(grep -c '^Exec=env "WINEPREFIX=/root/.wine" wine ' "$entry")"
eq "'다음으로 열기' 파일 연결은 없다" 0 "$(find "$HOME/.local/share/applications" -name 'wine-extension-*' | wc -l)"
until_ 30 noserver

# 메뉴 항목으로 연다 (데스크탑처럼 표준 입력이 터미널이 아니다)
t0=$(ms)
python3 -c 'import sys; from gi.repository import Gio; Gio.DesktopAppInfo.new_from_filename(sys.argv[1]).launch([], None)' "$entry" > /out/launch.log 2>&1
opening() { find /tmp/opening -maxdepth 1 -regex '.*/[0-9]+' -printf '%f\n' -quit; }
has_opening() { [ -n "$(opening)" ]; }
seen=''; if until_ 10 has_opening; then seen=$(ms); fi
f=$(opening)
eq "창이 늦으면 '여는 중' 을 둔다 (이름은 메뉴 항목의 것)" TestApp "$(cat "/tmp/opening/$f" 2>/dev/null)"
[ -z "$seen" ] || echo "알림: '여는 중' 이 생기기까지 $((seen - t0))ms (기다림 1.5초)"
until_ 60 has_win slow.exe; win=$(ms)
empty() { [ -z "$(ls -A /tmp/opening)" ]; }
gone=''; if until_ 10 empty; then gone=$(ms); fi
eq "창이 뜨면 거둔다" yes "$([ -n "$gone" ] && echo yes)"
echo "알림: 창까지 $((win - t0))ms, 거두기까지 $(( ${gone:-0} - win ))ms (창 뒤)"
until_ 20 pgrep -f "tray[.]py $P" > /dev/null; eq "폴더의 도우미가 떴다" yes "$(pgrep -f "tray[.]py $P" > /dev/null && echo yes)"
eq "도우미의 번호 파일" "$(pgrep -f "tray[.]py $P")" "$(cat "$P/.pocketop-tray.pid")"

# 창 없이 곧 끝나는 것은 알리지 않는다
wine Z:\\tmp\\no-such.exe < /dev/null > /dev/null 2>&1; sleep 3
eq "없는 프로그램: '여는 중' 없음" "" "$(ls /tmp/opening)"

# '끝내기': tray.exe 에 프로세스 번호(윈도우의 번호) 한 줄. 그 프로그램만 윈도우를 끌 때의 말을 받는다
winpid=$(wine tasklist < /dev/null 2>/dev/null | awk 'tolower($1) == "slow.exe" { print $2; exit }')
[ -n "$winpid" ] || echo "FAIL tasklist 에 slow.exe 가 없음"
{ echo "$winpid"; sleep 8; } | /usr/bin/wine /wine/tray.exe > /out/tray2.log 2>&1 & ender=$!
none() { ! pgrep -f "$1" > /dev/null; }
if until_ 15 none 'slow[.]exe'; then r=yes; else r=$(pgrep -fa 'slow[.]exe'); fi; eq "'끝내기' 로 그 프로그램이 끝난다" yes "$r"
wait "$ender"
if until_ 30 none "tray[.]py $P"; then r=yes; else r=no; fi; eq "프로그램이 다 끝나면 도우미도 끝난다" yes "$r"
if until_ 20 noserver; then r=yes; else r=no; fi; eq "그 뒤 wineserver 도 끝난다 (미리 데워 두지 않음)" yes "$r"

# x64 프로그램: FEX 2612.1 로 돌고 번역 캐시가 남는다
# 잴 때마다 wineserver 가 끝나기를 기다린다 (메뉴에서 처음 여는 것과 같게). 캐시 끔 둘, 켬(기본) 셋
x64() { # x64 <이름표> [환경…]
  local tag=$1 t0; shift
  until_ 20 noserver
  t0=$(ms); out=$(env "$@" wine Z:\\tmp\\x64.exe < /dev/null 2> /dev/null); echo "알림: x64 $tag $(( $(ms) - t0 ))ms ($out)"
}
x64 캐시끔-1 FEX_DISKCACHE=0; x64 캐시끔-2 FEX_DISKCACHE=0
for i in 1 2 3; do x64 "캐시-$i"; done
cache=$(find "$P/drive_c/users" -path '*AppData/Local/fex-emu/DiskCache' -type d | head -1)
eq "x64 프로그램이 돈다" "x64 " "${out:0:4}"
eq "번역 캐시가 남는다 (폴더 안의 AppData/Local/fex-emu/DiskCache)" yes "$([ -n "$cache" ] && [ -n "$(find "$cache" -type f)" ] && echo yes)"
echo "알림: 캐시 $(du -sh "$cache" 2>/dev/null | cut -f1), 파일 $(find "$cache" -type f | wc -l)개"
touch "$cache/pocketop-mark" /usr/lib/wine/aarch64-windows/libarm64ecfex.dll
wine Z:\\tmp\\x64.exe < /dev/null > /dev/null 2>&1
eq "FEX 의 판이 바뀌면 캐시를 비운다" no "$(if [ -e "$cache/pocketop-mark" ]; then echo yes; else echo no; fi)"

# 처음 준비(새 폴더)도 '여는 중' 이 덮는다: 폴더를 다 맞추기 전에 알림이 생긴다
until_ 20 noserver
F=/root/fresh; t0=$(ms)
WINEPREFIX=$F wine Z:\\tmp\\slow.exe < /dev/null > /dev/null 2>&1 &
fresh=$!
seen=''; if until_ 15 has_opening; then seen=$(ms); fi
eq "처음 준비 동안에도 '여는 중' 이 생긴다" "slow / 맞추는 중" "$(cat "/tmp/opening/$(opening)" 2>/dev/null) / $(if [ -s "$F/.pocketop-wine" ]; then echo 다 맞춤; else echo 맞추는 중; fi)"
[ -z "$seen" ] || echo "알림: 새 폴더에서 '여는 중' 까지 $((seen - t0))ms"
until_ 120 has_win slow.exe
if until_ 10 empty; then r=yes; else r=no; fi; eq "창이 뜨면 거둔다 (새 폴더)" yes "$r"
WINEPREFIX=$F wineserver -k 2> /dev/null || true
wait "$fresh" 2> /dev/null || true
echo "끝까지 돌았음"
