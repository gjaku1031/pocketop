#!/bin/bash
# 데스크탑에서 복사한 그림을 윈도우 프로그램이 CF_DIB 로 붙여넣을 수 있는지 (카카오톡: 스크린샷을 채팅에 붙여넣지 못함). 글자 붙여넣기가 그대로인지도 본다.
# 진짜 Hangover 와 KWin 으로 본다 (wine-test.sh). 그림은 wl-copy 로 넣는다. 처음 한 번은 몇 분 걸린다.
# usage: tools/rootfs/wine-paste-test.sh [Wine 폴더, 기본은 이 저장소의 guest/rootfs/usr/local/lib/pocketop/wine]
exec "$(dirname "$0")/wine-test.sh" wine-paste "$@"
