# shellcheck shell=sh
# 맥 스타일 스타터의 KWin 기본값을 KDE 의 설정 찾는 길에 넣는다. startplasma 가 KWin 을 띄우기 전에 읽는다
export XDG_CONFIG_DIRS="/usr/local/share/pocketop-starter-mac/xdg:${XDG_CONFIG_DIRS:-/etc/xdg}"
