#!/bin/bash
# 윈도우 프로그램이 제 창을 앞으로 부를 때 KWin 에서도 앞으로 오는지 (#141 카카오톡: 열린 채팅방을 다시 열어도 뒤에 남음).
# 진짜 Hangover 와 KWin 으로 본다 (wine-test.sh). 처음 한 번은 몇 분 걸린다.
# usage: tools/rootfs/wine-raise-test.sh [확장 wine 의 폴더]
exec "$(dirname "$0")/wine-test.sh" wine-raise "$@"
