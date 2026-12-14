#!/bin/sh
# 입힌다 (규격 3.7). 엔진이 desktop.files 의 사본을 뜬 뒤에 돈다. 그 파일만 고쳐야 한다: 다른 파일은 테마를 해제해도 되돌아가지 않는다.
# 이 명령은 kdeglobals 에 색을 적고, 같은 색을 옛 GTK·Qt 앱이 읽는 세 파일에도 적는다. 그래서 files 가 넷이다
set -eu
# KDE 의 도구는 화면에 붙지 못하면 죽는다. 데스크탑이 꺼져 있을 때도 도는 스크립트라 화면 없이 부른다. 떠 있는 데스크탑에는 D-Bus 로 알린다
export QT_QPA_PLATFORM=offscreen
# 지금의 색 구성은 KDE 의 기본값 층에 적혀 있을 때가 있다 (F-160). 보지 못하면 이미 그 색이라며 아무것도 바꾸지 않는다
export XDG_CONFIG_DIRS="$HOME/.config/kdedefaults:${XDG_CONFIG_DIRS:-/etc/xdg}"
plasma-apply-colorscheme BreezeLight
# 색 구성 파일의 지문. 위의 명령은 앞 색 구성의 것을 남기고, 어긋나면 KDE 가 켜질 때 색 구성의 이름을 다른 파일로 옮겨 해제해도 남는다 (F-160)
kwriteconfig6 --file kdeglobals --group General --key ColorSchemeHash "$(sha1sum < /usr/share/color-schemes/BreezeLight.colors | cut -d' ' -f1)"
