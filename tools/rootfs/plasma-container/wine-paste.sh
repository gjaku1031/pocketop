#!/bin/bash
# 컨테이너 안 (tools/rootfs/wine-paste-test.sh 가 부른다): 진짜 Wine(Hangover)과 KWin 에서, 데스크탑이 복사한 그림(image/png)을
# 윈도우 프로그램이 CF_DIB·CF_BITMAP 으로 읽을 수 있는지 본다 (카카오톡: 스크린샷을 채팅에 붙여넣지 못함). 줄마다 ok 나 FAIL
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
lib kernel32 CreateFileW CreateThread ExitProcess GetStdHandle GlobalLock GlobalSize GlobalUnlock ReadFile WriteFile
lib user32 CloseClipboard CreateWindowExW DefWindowProcW DispatchMessageW GetClipboardData GetMessageW IsClipboardFormatAvailable OpenClipboard \
  PostMessageW RegisterClassExW RegisterClipboardFormatW
lib gdi32 GetObjectW
if ! clang --target=aarch64-pc-windows-msvc -std=c11 -fshort-wchar -ffreestanding -fno-stack-protector -fno-builtin -Os -Wall -Werror -c /pocketop/wine-paste.c -o "$w/paste.obj" ||
  ! lld-link /nologo /entry:start /subsystem:windows /nodefaultlib /out:/tmp/paste.exe "$w/paste.obj" "$w/kernel32.lib" "$w/user32.lib" "$w/gdi32.lib"; then
  echo "FAIL 시험 프로그램 빌드"; exit 1
fi

# 그림: 작은 것은 픽셀마다 본다 (투명한 곳 포함), 큰 것은 스크린샷 크기
python3 - << 'END'
import struct, zlib
def png(path, width, height, kind, rows):
    chunk = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
    raw = b"".join(b"\0" + bytes(r) for r in rows)
    open(path, "wb").write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, kind, 0, 0, 0))
                           + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b""))
# 위 줄: 빨강·초록·파랑. 아래 줄: 하양, 반쯤 투명한 검정, 다 투명
png("/tmp/small.png", 3, 2, 6, [[255, 0, 0, 255, 0, 255, 0, 255, 0, 0, 255, 255], [255, 255, 255, 255, 0, 0, 0, 128, 0, 0, 0, 0]])
png("/tmp/big.png", 1920, 1080, 2, [[c for x in range(1920) for c in (x % 256, y % 256, 7)] for y in range(1080)])
END

# 앱의 Wine 감싸개(/usr/local/bin/wine 이 될 것)로: 처음 부를 때 폴더를 맞춘다. 폴더의 도우미(tray.py·tray.exe)는 감싸개가 띄운다
export WINEPREFIX=/root/prefix POCKETOP_WINE_TRAY_RAISE=0
W=/wine/wine
$W wineboot < /dev/null > /out/prepare.log 2>&1 || { echo "FAIL prepare"; exit 1; }
mkfifo /tmp/in; exec 7<> /tmp/in
$W /tmp/paste.exe < /dev/null > /out/paste.log 2>&1 &
until_ 120 grep -q ready /out/paste.log || { echo "FAIL 시험 프로그램이 뜨지 않음"; exit 1; }
until_ 60 pgrep -f 'tray[.]exe' > /dev/null || { echo "FAIL tray.exe 가 뜨지 않음"; exit 1; }
# Wine 은 키보드를 가진 프로세스만 Wayland 의 클립보드를 받는다 (wine-paste.c): 카카오톡 창에 붙여넣을 때처럼 시험 창을 앞에 둔다
until_ 30 has_win 'paste.exe:up*' || { echo "FAIL 시험 창이 앞에 오지 않음: $(wins)"; exit 1; }
sleep 3
# look <기다릴 무늬>: 그 무늬가 나올 때까지(10초) 프로그램에 클립보드를 보게 하고, 마지막 줄을 낸다
look() {
  local end=$((SECONDS + 10)) n last
  while :; do
    n=$(grep -c '^clip' /out/paste.log); echo c >&7
    until_ 5 test "$(grep -c '^clip' /out/paste.log)" -gt "$n"
    last=$(grep '^clip' /out/paste.log | tail -1)
    [[ $last == *$1* ]] || (( SECONDS >= end )) && break
    sleep 0.5
  done
  echo "${last#clip }"
}
tag() { wl-paste -l | grep -c x.winewayland.tag; }

wl-copy --type image/png < /tmp/small.png
eq "작은 그림: 글자 없음, CF_DIB·CF_BITMAP·CF_DIBV5·PNG 있음" 01111 "$(look 'dib=3' | cut -d' ' -f1)"
eq "작은 그림의 CF_DIB: 3x2 32bpp BI_RGB, 아래 줄부터, 투명한 곳은 흰 바탕" \
  "dib=3,2,32,0,ffffffff,7f7f7fff,ffffffff,0000ffff,00ff00ff,ff0000ff,ff0000ff" "$(look 'dib=3' | cut -d' ' -f2)"
eq "작은 그림의 CF_BITMAP" "bmp=3,2" "$(look 'dib=3' | cut -d' ' -f3)"
eq "Wine 이 그림을 Wayland 에 다시 내놓지 않음 (Klipper 에 두 번 남지 않음)" 0 "$(tag)"

wl-copy --type image/png < /tmp/big.png
eq "큰 그림(1920x1080)의 CF_DIB" "dib=1920,1080,32,0,073700ff,073701ff,073702ff,073703ff,073704ff,073705ff,07007fff" "$(look 'dib=1920' | cut -d' ' -f2)"

wl-copy '가나다 abc'
eq "글자: 그대로 들어오고 그림 형식은 없음" "10000 dib=- bmp=- text=$(printf '가나다 abc' | iconv -t UTF-16LE | od -An -tx1 | tr -d ' \n')" "$(look 'text=ac' | cut -d' ' -f1,2,3,4)"
eq "글자일 때도 Wine 이 다시 내놓지 않음" 0 "$(tag)"
echo "끝까지 돌았음"
