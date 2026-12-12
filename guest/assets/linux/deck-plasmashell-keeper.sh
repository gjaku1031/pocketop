#!/bin/bash
# plasmashell 지킴이. 원본: 저장소 guest/assets/linux/deck-plasmashell-keeper.sh (앱이 켤 때마다 덮어씀)
sleep 6
while true; do pidof plasmashell >/dev/null || { echo "[deck] plasmashell 다시 띄움"; setsid plasmashell >/dev/null 2>&1 < /dev/null & }; sleep 5; done
