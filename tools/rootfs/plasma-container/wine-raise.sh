#!/bin/bash
# 컨테이너 안 (tools/rootfs/wine-raise-test.sh 가 부른다): 진짜 Wine(Hangover)과 KWin 에서, 윈도우 프로그램이 제 창을 앞으로 부르면
# KWin 에서도 앞으로 오는지 본다 (카카오톡: 열린 채팅방을 다시 열어도 앞으로 안 나옴). 줄마다 ok 나 FAIL
set -u
export HOME=/root XDG_RUNTIME_DIR=/tmp/xdg LANG=C.UTF-8 XDG_CURRENT_DESKTOP=KDE WAYLAND_DISPLAY=wayland-5
if [ "${1:-}" != in ]; then mkdir -p "$XDG_RUNTIME_DIR"; chmod 700 "$XDG_RUNTIME_DIR"; exec dbus-run-session -- bash "$0" in; fi
# shellcheck source=tools/rootfs/plasma-container/desktop-lib.sh
. /pocketop/desktop-lib.sh
trap 'chmod -R a+rwX /out' EXIT
(unset WAYLAND_DISPLAY; KWIN_WAYLAND_NO_PERMISSION_CHECKS=1 KWIN_COMPOSE=Q exec kwin_wayland --virtual --socket wayland-5 --no-lockscreen) >> /out/kwin.log 2>&1 &
until_ 20 test -S "$XDG_RUNTIME_DIR/wayland-5" || { echo "FAIL KWin 이 뜨지 않음"; exit 1; }

# 시험 프로그램: guest/wine-tray/build.sh 와 같은 길로 빌드한다
w=$(mktemp -d)
lib() { printf 'LIBRARY %s.dll\nEXPORTS\n' "$1" > "$w/$1.def"; printf '%s\n' "${@:2}" >> "$w/$1.def"; llvm-dlltool -m arm64 -d "$w/$1.def" -l "$w/$1.lib"; }
lib kernel32 CreateFileW CreateThread ExitProcess GetStdHandle ReadFile WriteFile
lib user32 CreateWindowExW DefWindowProcW DispatchMessageW GetForegroundWindow GetMessageW PostMessageW RegisterClassExW SetForegroundWindow ShowWindow
if ! clang --target=aarch64-pc-windows-msvc -std=c11 -fshort-wchar -ffreestanding -fno-stack-protector -fno-builtin -Os -Wall -Werror -c /pocketop/wine-raise.c -o "$w/raise.obj" ||
  ! lld-link /nologo /entry:start /subsystem:windows /nodefaultlib /out:/tmp/raise.exe "$w/raise.obj" "$w/kernel32.lib" "$w/user32.lib"; then
  echo "FAIL 시험 프로그램 빌드"; exit 1
fi

# 앱의 Wine 감싸개(/usr/local/bin/wine 이 될 것)로: 처음 부를 때 폴더를 맞춘다. 폴더의 도우미(tray.py·tray.exe)는 감싸개가 띄운다
export WINEPREFIX=/root/prefix POCKETOP_WINE_TRAY_RAISE=0
W=/wine/wine
$W wineboot < /dev/null > /out/prepare.log 2>&1 || { echo "FAIL prepare"; exit 1; }
mkfifo /tmp/in; exec 7<> /tmp/in
$W /tmp/raise.exe < /dev/null > /out/raise.log 2>&1 &
until_ 120 grep -q ready /out/raise.log || { echo "FAIL 시험 프로그램이 뜨지 않음"; exit 1; }
until_ 30 has_win raise.exe; sleep 3
front() { kjs 'print("OUT", workspace.activeWindow ? workspace.activeWindow.caption : "-");'; }
call() { local n; n=$(grep -c '^set' /out/raise.log); echo "$1" >&7; until_ 10 test "$(grep -c '^set' /out/raise.log)" -gt "$n"; sleep 2; tail -2 /out/raise.log | paste -sd' '; }

kjs 'workspace.activeWindow = workspace.stackingOrder.find(w => w.caption === "raise-A");'; sleep 1
eq "처음: A 가 앞" raise-A "$(front)"
eq "프로그램이 B 를 부름: Wine 은 받아들임" "set ok fg yes" "$(call b)"
eq "KWin 에서도 B 가 앞" raise-B "$(front)"
call a > /dev/null
eq "다시 A 를 부르면 A 가 앞" raise-A "$(front)"
# 사람이 Wine 밖의 것을 쓰는 중이면 빼앗지 않는다: KWin 의 앞 창을 비워도 Wine 은 그대로 A 를 앞으로 친다
kjs 'workspace.stackingOrder.filter(w => w.resourceClass === "raise.exe").forEach(w => { w.minimized = true; });'; sleep 1
eq "다 내리면 앞 창 없음" - "$(front)"
eq "그때 프로그램이 B 를 부름: Wine 은 받아들임" "set ok fg yes" "$(call b)"
eq "KWin 에서는 앞으로 부르지 않음" "- raise.exe:down raise.exe:down" "$(front) $(wins)"
echo "끝까지 돌았음"
