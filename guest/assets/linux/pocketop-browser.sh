#!/bin/bash
# 데스크탑의 기본 브라우저로 주소 열기 (#25). 원본: 저장소 guest/assets/linux/pocketop-browser.sh (가상 머신을 켤 때마다 새로 놓는다)
# usage: pocketop-browser [주소]   주소가 없으면 브라우저만 띄운다
# 무엇이 기본인지는 KDE 설정을 따른다 (xdg-open). 기본 브라우저가 없으면 띄우지 못한다.
# 앱이 데스크탑 밖에서 부르면 세션의 환경이 없다: 지킴이가 남긴 것을 읽는다 (D-Bus 주소, GPU, KDE 설정 자리). 막 뜬 데스크탑이면 남길 때까지 기다린다
if [ -z "$DBUS_SESSION_BUS_ADDRESS" ]; then
  E=${XDG_RUNTIME_DIR:-/run/pocketop}/pocketop-session-env
  for _ in $(seq 80); do [ -r "$E" ] && break; sleep 0.25; done
  # shellcheck source=/dev/null
  [ -r "$E" ] || { echo "pocketop-browser: no desktop session" >&2; exit 1; }
  # shellcheck source=/dev/null
  . "$E"
fi
# 데스크탑이 뜬 뒤 폰의 시간대가 바뀌었을 수 있다 (#61)
# shellcheck source=/dev/null
[ -r /usr/local/lib/pocketop/timezone.sh ] && . /usr/local/lib/pocketop/timezone.sh
unset BROWSER   # xdg-open 이 이 스크립트를 다시 부르지 않게
[ $# -gt 0 ] && exec xdg-open "$1"
D=$(xdg-mime query default x-scheme-handler/https 2>/dev/null)
D=${D%.desktop}
[ -n "$D" ] || { echo "pocketop-browser: no default browser" >&2; exit 1; }
# kstart 는 이름에 .desktop 이 붙거나 그런 프로그램이 없으면 아무것도 띄우지 않고 끝나지도 않는다 (Plasma 6.6, F-156, UPSTREAM.md U-75). 되면 1초 안에 끝난다.
# 끝나지 않으면 kstart 만 치운다: --foreground 가 없으면 막 뜬 브라우저까지 죽고, 앱이 부르면 TERM 이 막혀 있다 (F-61)
exec timeout --foreground -s KILL 30 kstart --application "$D"
