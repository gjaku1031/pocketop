#!/bin/sh
# 사람이 고른 기본 터미널을 find-app.py 가 찾을 이름으로 찍는다 (런처의 terminal, 독의 터미널 아이콘).
# KDE 의 시스템 설정 › 기본 앱 › 터미널이 kdeglobals 의 [General] TerminalService(실행 항목)와 TerminalApplication(명령)에 적는다.
# 둘 다 없으면 데비안의 x-terminal-emulator 가 가리키는 프로그램, 그것도 없으면 KDE 의 Konsole 이다.
# 어느 터미널인지 이 확장은 모른다: 터미널을 주는 확장은 KDE 의 기본 터미널로 저를 적으면 된다.
service=$(kreadconfig6 --file kdeglobals --group General --key TerminalService 2> /dev/null)
if [ -n "$service" ]; then echo "${service%.desktop}"; exit 0; fi
command=$(kreadconfig6 --file kdeglobals --group General --key TerminalApplication 2> /dev/null)
if [ -z "$command" ] && emulator=$(command -v x-terminal-emulator); then command=$(readlink -f "$emulator"); fi
command=${command%% *} command=${command##*/}
case $command in
  '' | konsole) echo org.kde.konsole ;;
  *) echo "$command" ;;
esac
