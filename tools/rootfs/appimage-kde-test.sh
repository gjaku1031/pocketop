#!/bin/bash
# AppImage 열기(ADR-0077)를 진짜 KDE 로 본다: xdg-open 이 실행 권한과 상관없이 우리 창 하나로 가는지, kdialog 의 단추와 진행 창, 메뉴 항목. docker 로, 처음 5분·다음부터 1분. 손으로.
# 가짜 AppImage 는 여기서 만든다. 창의 답은 xdotool 이 누른다. 사진은 --shots <폴더> 에.
# usage: tools/rootfs/appimage-kde-test.sh [--shots <폴더>]
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
if [ "${1:-}" != inside ]; then
  shots=(); [ "${1:-}" = --shots ] && shots=(-v "$(realpath "$2"):/shots")
  docker build -q -t pocketop-appimage-kde - <<'D' >/dev/null
FROM ubuntu:26.04
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends kde-cli-tools kdialog kio xdg-utils shared-mime-info squashfs-tools desktop-file-utils libkf6service-bin dbus-bin dbus-daemon libglib2.0-bin python3 xvfb xdotool imagemagick breeze-icon-theme breeze fonts-noto-cjk locales && localedef -i ko_KR -f UTF-8 ko_KR.UTF-8
D
  exec docker run --rm -v "$root:/repo:ro" "${shots[@]}" pocketop-appimage-kde bash /repo/tools/rootfs/appimage-kde-test.sh inside
fi

export HOME=/tmp/home XDG_RUNTIME_DIR=/tmp/run XDG_CURRENT_DESKTOP=KDE KDE_SESSION_VERSION=6 KDE_FULL_SESSION=true QT_QPA_PLATFORM=xcb LANG=ko_KR.UTF-8 DISPLAY=:9 POCKETOP_APPIMAGE_QUICK=1
if [ "${2:-}" != session ]; then
  mkdir -p "$HOME" "$XDG_RUNTIME_DIR"; chmod 700 "$XDG_RUNTIME_DIR"
  A=/repo/guest/assets/linux
  install -D -m 755 $A/pocketop-appimage /usr/local/bin/pocketop-appimage
  install -D -m 755 $A/pocketop-appimage.desktop /usr/local/share/applications/pocketop-appimage.desktop
  install -D -m 755 $A/pocketop-appimage.xml /usr/local/share/mime/packages/pocketop-appimage.xml
  update-mime-database /usr/local/share/mime
  # 메뉴 정의는 plasma-workspace 에 있다. 없으면 KDE 가 프로그램을 하나도 모른다
  mkdir -p /etc/xdg/menus
  echo '<!DOCTYPE Menu PUBLIC "-//freedesktop//DTD Menu 1.0//EN" "http://www.freedesktop.org/standards/menu-spec/1.0/menu.dtd"><Menu><Name>Applications</Name><DefaultAppDirs/><DefaultDirectoryDirs/><Include><All/></Include></Menu>' > /etc/xdg/menus/applications.menu
  Xvfb :9 -screen 0 1000x600x24 >/dev/null 2>&1 & sleep 1
  dbus-run-session -- bash "$0" inside session 2>/tmp/err || { tail -20 /tmp/err; exit 1; }
  exit
fi

fail=0
eq() { if [ "$2" = "$3" ]; then echo "ok   $1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$2" "$3"; fail=1; fi; }
make() { # make <파일> <데이터 MB>
  rm -rf /tmp/d; mkdir -p /tmp/d
  printf '#!/bin/sh\necho "ran $*" >> /tmp/ran\n' > /tmp/d/AppRun; chmod +x /tmp/d/AppRun
  printf '[Desktop Entry]\nType=Application\nName=Tiny tool\nExec=tiny --opt %%U\nIcon=tiny\nCategories=Utility;\n' > /tmp/d/tiny.desktop
  convert -size 64x64 xc:orange /tmp/d/tiny.png
  head -c "$2M" /dev/urandom > /tmp/d/data
  mksquashfs /tmp/d /tmp/d.sq -quiet -no-progress -noappend >/dev/null
  python3 - "$1" <<'P'
import struct, sys
h = bytearray(64); h[:7] = b"\x7fELF\2\1\1"; h[8:11] = b"AI\2"
struct.pack_into("<H", h, 18, 183); struct.pack_into("<Q", h, 40, 64); struct.pack_into("<HH", h, 58, 64, 0)
open(sys.argv[1], "wb").write(bytes(h) + open("/tmp/d.sq", "rb").read())
P
}
window() { # 창 하나가 뜰 때까지. 그 번호
  local w; for _ in $(seq 100); do w=$(xdotool search --onlyvisible --class kdialog 2>/dev/null | tail -1) && [ -n "$w" ] && { sleep 0.7; echo "$w"; return; }; sleep 0.1; done
}
shot() { [ ! -d /shots ] || import -window root "/shots/$1.png"; }
press() { xdotool windowfocus --sync "$1" key --clearmodifiers "$2" || true; sleep 0.3; }
ran() { sleep 1; cat /tmp/ran 2>/dev/null || true; rm -f /tmp/ran; }
opened() { # opened <파일> <키> <사진>: xdg-open 으로 열고 답한다
  xdg-open "$1" & local w; w=$(window); shot "$3"
  eq "$3: 창이 하나" 1 "$(xdotool search --onlyvisible --class kdialog | wc -l)"
  press "$w" "$2"; wait $! || true; sleep 2
}
make "/tmp/a <b>굵게<i> \$(x).AppImage" 1; F="/tmp/a <b>굵게<i> \$(x).AppImage"
eq "우리 형식으로 알아본다" application/x-pocketop-appimage "$(xdg-mime query filetype "$F")"
opened "$F" Escape 1-취소; eq "Esc 는 취소" "" "$(ran)"
opened "$F" Alt+n 2-단추없음; press "$(xdotool search --onlyvisible --class kdialog | tail -1)" Escape; ran >/dev/null
opened "$F" Return 3-실행; eq "실행 권한 없이 돈다" "ran --opt" "$(ran)"
chmod +x "$F"; opened "$F" Return 4-권한; eq "실행 권한이 있어도 우리 창으로 간다" "ran --opt" "$(ran)"
xdg-open "$F" & w=$(window); xdotool windowfocus --sync "$w" key Tab; press "$w" space; shot 5-탭; wait $! || true; ran > /tmp/tab
M=$(echo "$HOME"/.local/share/applications/pocketop-appimage-*.desktop)
eq "둘째 단추는 메뉴에 넣고 실행" "yes ran --opt" "$([ -e "$M" ] && echo yes) $(cat /tmp/tab)"
desktop-file-validate "$M" && eq "메뉴 항목의 꼴" 0 $?
kbuildsycoca6 >/dev/null 2>&1; kstart --application "$(basename "$M" .desktop)" >/dev/null 2>&1 & sleep 4
eq "메뉴에서 묻지 않고 돈다" "ran --opt" "$(ran)"
opened "$F" Escape 6-메뉴에있음; ran >/dev/null
# 진행 창: 큰 것을 느리게 풀어 취소까지
make /tmp/big.AppImage 60
# shellcheck disable=SC2016  # 가짜 unsquashfs 가 펼친다
printf '#!/bin/bash\ncase "$*" in *-lln*) exec /usr/bin/unsquashfs "$@" ;; esac\nfor i in $(seq 5 5 100); do echo $i; sleep 0.5; done; exec /usr/bin/unsquashfs "$@"\n' > /usr/local/bin/unsquashfs; chmod +x /usr/local/bin/unsquashfs
xdg-open /tmp/big.AppImage & w=$(window); press "$w" Return; sleep 4; shot 7-진행
eq "진행 창이 하나" 1 "$(xdotool search --onlyvisible --class kdialog | wc -l)"
press "$(window)" Escape; sleep 3
eq "진행 창의 취소" "0 " "$(find "$HOME"/.local/share/pocketop/appimages/trees -name '.new-*' | wc -l) $(ran)"
eq "진행 창이 닫힌다" 0 "$(xdotool search --onlyvisible --class kdialog 2>/dev/null | wc -l)"
# 다 푼 바로 뒤의 취소: 가짜 unsquashfs 가 끝나기 직전에 Esc 를 누른다
# shellcheck disable=SC2016  # 가짜 unsquashfs 가 펼친다
printf '#!/bin/bash\n/usr/bin/unsquashfs "$@" || exit; case "$*" in *-lln*) exit ;; esac\nw=$(xdotool search --onlyvisible --class kdialog | tail -1); xdotool windowfocus --sync "$w" key Escape; sleep 0.2\n' > /usr/local/bin/unsquashfs
opened /tmp/big.AppImage Return 7-늦은취소; sleep 2
eq "다 푼 뒤의 취소도 돌지 않는다" "0 " "$(find "$HOME"/.local/share/pocketop/appimages/trees -maxdepth 1 -name "$(printf %s /tmp/big.AppImage | sha256sum | cut -c1-12)*" | wc -l) $(ran)"
rm /usr/local/bin/unsquashfs
# 메뉴에 든 것과 같은 자리에 다른 프로그램
before=$(cat "$M"); make "$F" 2
opened "$F" Return 9-다른프로그램; eq "'실행' 은 메뉴의 것을 두고 돈다" "ran --opt same" "$(ran) $([ "$(cat "$M")" = "$before" ] && echo same)"
eq "따로 푼다" 2 "$(find "$HOME"/.local/share/pocketop/appimages/trees -mindepth 1 -maxdepth 1 | wc -l)"
/usr/local/bin/pocketop-appimage remove-ask "$(basename "$M" .desktop | sed 's/.*-//')" & w=$(window); shot 9-유일한사본; press "$w" Escape; wait $! || true
eq "취소하면 메뉴 항목이 남는다" yes "$([ -e "$M" ] && echo yes)"
head -c 100 "$F" > /tmp/cut.AppImage
opened /tmp/cut.AppImage Return 8-손상; eq "못 여는 것은 돌리지 않는다" "" "$(ran)"
exit $fail
