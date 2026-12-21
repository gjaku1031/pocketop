#!/bin/bash
# 앱의 Wine 을 진짜 Hangover·FEX 와 KWin 으로 본다 (ADR-0071): 감싸개가 폴더를 맞추고, Wine 이 메뉴 항목을 만들고, 창이 늦는 동안만 '여는 중',
# '끝내기' 는 그 프로그램만, 다 끝나면 도우미와 wineserver 도 끝남, x64 의 번역 캐시 (plasma-container/wine-app.sh). 처음 한 번은 몇 분 걸린다.
# usage: tools/rootfs/wine-app-test.sh [Wine 폴더, 기본은 이 저장소의 guest/rootfs/usr/local/lib/pocketop/wine]
exec "$(dirname "$0")/wine-test.sh" wine-app "$@"
