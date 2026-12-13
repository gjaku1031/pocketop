#!/bin/sh
# 입힌다 (규격 3.7). 색만 바꾼다: 배경화면은 엔진이 걸고, 막대의 모양과 배치는 스타터의 일이다.
# 이 명령은 kdeglobals 와, 옛 GTK·Qt 앱이 읽는 세 파일에 적는다. 그래서 files 가 넷이다
set -eu
export QT_QPA_PLATFORM=offscreen   # KDE 의 도구는 화면에 붙지 못하면 죽는다. 떠 있는 데스크탑에는 D-Bus 로 알린다
plasma-apply-colorscheme BreezeDark
