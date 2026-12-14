#!/bin/sh
# 입힌다 (규격 3.7). 색 구성, 아이콘, 창틀을 바꾼다. 배경화면은 엔진이 걸고, 막대의 모양과 배치는 스타터의 일이라 건드리지 않는다
set -eu
export QT_QPA_PLATFORM=offscreen   # KDE 의 도구는 화면에 붙지 못하면 죽는다. 떠 있는 데스크탑에는 D-Bus 로 알린다
case $POCKETOP_THEME in
  light) name=PocketopPebbleLight icons=breeze ;;
  dark) name=PocketopPebbleDark icons=breeze-dark ;;
  *) exit 2 ;;
esac
share=$HOME/.local/share defaults=$HOME/.config/kdedefaults
mkdir -p "$share/color-schemes" "$share/aurorae/themes" "$defaults"
cp "theme/$name.colors" "$share/color-schemes/"
ln -sfn "$POCKETOP_EXT_DIR/theme/$POCKETOP_THEME" "$share/aurorae/themes/$name"

# 이 도구는 옛 GTK 앱이 읽는 두 파일도 새로 쓴다. 색은 없고 쓴 때만 적히는데 데스크탑이 켜질 때마다 KDE 가 다시 써서, files 에 적으면 껐다 켠 뒤로는
# 해제할 때마다 "바뀌었다" 고 묻는 앱이 있다 (F-160): 쓰기 전의 것을 도로 놓고 KDE 에 맡긴다.
# 옛 Qt 앱의 Trolltech.conf 는 색이 든 파일이라 그대로 두고 files 에 적는다: KDE 는 켜질 때 여기 테마의 색을 쓰고, 해제해도 다음에 켜질 때까지 고치지 않는다
old="gtkrc gtkrc-2.0"
kept=$(mktemp -d); trap 'rm -rf "$kept"' EXIT
for f in $old; do [ ! -e "$HOME/.config/$f" ] || cp -p "$HOME/.config/$f" "$kept/"; done
plasma-apply-colorscheme "$name"
for f in $old; do if [ -e "$kept/$f" ]; then cp -p "$kept/$f" "$HOME/.config/"; else rm -f "$HOME/.config/$f"; fi; done
# 색 구성 파일의 지문. 이 도구는 앞 색 구성의 것을 남기고, 어긋나면 KDE 가 켜질 때 색을 다시 입히며 이름을 아래의 기본값 층으로 옮긴다 (해제해도 돌아오지 않는다)
kwriteconfig6 --file kdeglobals --group General --key ColorSchemeHash "$(sha1sum < "theme/$name.colors" | cut -d' ' -f1)"
kwriteconfig6 --file kdeglobals --group Icons --key Theme "$icons"

# 창틀은 사람의 kwinrc 가 아니라 KDE 가 기본값을 두는 층에 적는다. kwinrc 는 KWin 이 쓰는 동안 스스로 고쳐, 통째로 되돌리면 그 사이의 것이 사라진다.
# 시스템 설정에서 고른 창틀은 kwinrc 에 있어 이 값을 이긴다
if [ ! -e "$defaults/package" ]; then
  # 한 번도 뜨지 않은 데스크탑: KDE 는 처음 뜰 때 이 층을 제 값으로 다시 쓰고 무엇으로 했는지 package 에 적는다. 이미 했다고 적어 테마의 것을 지킨다.
  # 해제하면 엔진이 package 를 지워, 다음에 뜰 때 KDE 가 제 값을 쓴다
  kreadconfig6 --file kdeglobals --group KDE --key LookAndFeelPackage --default org.kde.breeze.desktop | tr -d '\n' > "$defaults/package"
  kwriteconfig6 --file "$defaults/plasmarc" --group Theme --key name default   # 색 구성을 따르는 막대 (KDE 가 적었을 값)
fi
decoration() { kwriteconfig6 --file "$defaults/kwinrc" --group org.kde.kdecoration2 --key "$1" "$2"; }
# 사람의 kwinrc 에 고르지 않은 줄이 남아 있으면 이 층을 가린다. 층을 쓰기 전에 치운다
theme/frame.sh settle "$(kreadconfig6 --file "$defaults/kwinrc" --group org.kde.kdecoration2 --key library)"
part=$(theme/frame.sh part)
if [ "$part" ]; then
  decoration library "$part"
  decoration theme "__aurorae__svg__$name"
fi   # 그림으로 된 창틀을 그리는 부품(kwin-style-aurorae)이 없으면 KDE 의 창틀에 단추만 왼쪽으로
decoration ButtonsOnLeft XIA
decoration ButtonsOnRight ''
decoration BorderSize None   # 옆과 아래의 테두리 없이
decoration BorderSizeAuto false
if [ "$POCKETOP_DESKTOP_UP" = 1 ]; then theme/tell.sh; fi
