#!/bin/bash
# plasmashell 지킴이. 원본: 저장소 guest/assets/linux/deck-plasmashell-keeper.sh (앱이 켤 때마다 덮어씀)
# 세션 안의 환경을 남긴다 (#25): 앱이 세션 밖에서 부르는 deck-browser 가 읽는다. startplasma 가 채운 XDG_CONFIG_DIRS 가 없으면
# KDE 가 기본 브라우저를 바로 찾지 못하고 '앱 고르기' 창을 띄운다
E=${XDG_RUNTIME_DIR:-/run/deck}/deck-session-env
(umask 077; export -p > "$E.new" && mv "$E.new" "$E")
sleep 6
while true; do pidof plasmashell >/dev/null || { echo "[deck] plasmashell 다시 띄움"; setsid plasmashell >/dev/null 2>&1 < /dev/null & }; sleep 5; done
