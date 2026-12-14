#!/bin/sh
# 창틀의 두 가지 일. 입힐 때와 해제할 때 부른다 (F-160)
#  frame.sh part              그림으로 된 창틀을 그리는 부품의 이름. 없으면 빈 글
#  frame.sh settle <부품>     사람의 kwinrc 에서 창틀을 고른 줄만 남긴다. <부품> 은 그 줄들이 덮던 기본값 층의 library
set -eu
group=org.kde.kdecoration2 file=$HOME/.config/kwinrc
case $1 in
part)
  # .v2 가 먼저다: 앞의 이름으로 적으면 KWin 이 켜지며 사람의 kwinrc 에 library=….v2 를 적고, 해제해도 남는다
  for name in org.kde.kwin.aurorae.v2 org.kde.kwin.aurorae; do
    if ls /usr/lib/*/qt6/plugins/org.kde.kdecoration3/$name.so > /dev/null 2>&1; then echo $name; break; fi
  done ;;
settle)
  [ -e "$file" ] || exit 0
  own() { XDG_CONFIG_DIRS=/nonexistent kreadconfig6 --file kwinrc --group $group --key "$1"; }   # 기본값 층을 빼고 읽는다
  library=$(own library) theme=$(own theme)
  case $theme in *PocketopPebbleLight | *PocketopPebbleDark) theme='' ;; esac   # 이 테마의 것은 사람이 고른 것으로 치지 않는다
  case $library in
    '')
      # KDE 는 고른 것이 기본값 층과 같으면 적지 않는다. 테마를 입은 채 그림으로 된 다른 창틀을 고르면 theme 만 적힌다: 층이 바뀌기 전에 library 를 채운다
      case ${2:-} in '' | org.kde.breeze) ;; *) if [ "$theme" ]; then kwriteconfig6 --file kwinrc --group $group --key library "$2"; exit 0; fi ;; esac ;;
    org.kde.kwin.aurorae*) [ -z "$theme" ] || exit 0 ;;   # 이름 없는 그림 창틀은 고를 수 없다: KWin 이 옮겨 적은 것이다
    *) exit 0 ;;
  esac
  # kwriteconfig6 --delete 는 기본값 층에 값이 있으면 library[$d] 를 남긴다. 그것은 "기본값도 쓰지 않는다" 는 뜻이라 다음에 입힐 때 테마의 창틀을 막는다
  lines='^\(library\|theme\)\([=[]\|$\)'
  sed -i --follow-symlinks "/^\[$group\]/,/^\[/{/$lines/d;}" "$file" ;;
*) exit 2 ;;
esac
