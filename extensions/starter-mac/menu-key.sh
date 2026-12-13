#!/bin/sh
# ⌘ 만 눌렀다 떼면 시작 메뉴가 열리는 것을 끈다(off), 되돌린다(on). usage: menu-key.sh off|on   D-Bus 주소는 부르는 쪽이 준다
# Plasma 6.6 에서 이것은 KWin 의 설정(kwinrc 의 ModifierOnlyShortcuts, 이제 아무도 읽지 않는다)이 아니라 plasmashell 의 전역 단축키다:
# 동작 'activate application launcher' 의 기본값이 Meta 와 Alt+F1 이다 (plasma-workspace shell/shellcorona.cpp). 거기서 Meta 만 뺀다.
# 떠 있는 데스크탑의 단축키는 KDE 에 청한다: 파일을 고치면 KDE 가 기억하던 것을 도로 쓴다.
# $POCKETOP_EXT_STATE/menu-key 에 우리가 남긴 키를 적는다 (뺀 것이 없으면 none): 한 번만 빼고, on 은 그 뒤에 사람이 바꾸지 않았을 때만 되돌린다.
META=16777250 ALT_F1=150994992   # Qt 의 키 번호
ACTION="['plasmashell', 'activate application launcher', '', '']"
left=$POCKETOP_EXT_STATE/menu-key
accel() { method=$1; shift; timeout 10 gdbus call --session --dest org.kde.kglobalaccel --object-path /kglobalaccel --method "org.kde.KGlobalAccel.$method" "$ACTION" "$@"; }
keys() { accel "$1" | tr -cs '0-9\n' ' ' | xargs; }   # 번호들을 빈칸으로
set_keys() { accel setForeignShortcut "@ai [$(echo "$1" | xargs | sed 's/ /, /g')]" > /dev/null; }
case $1 in
  off)
    [ ! -e "$left" ] || exit 0
    # 동작이 아직 등록되지 않았으면 기본값이 비어 온다: 다음에 데스크탑이 뜰 때 다시 한다
    case " $(keys defaultShortcut) " in *" $META "*) ;; *) exit 1 ;; esac
    now=$(keys shortcut) rest='' had=''
    for k in $now; do if [ "$k" = $META ]; then had=1; else rest="$rest${rest:+ }$k"; fi; done
    mkdir -p "$POCKETOP_EXT_STATE"
    if [ -z "$had" ]; then echo none > "$left"; else echo "$rest" > "$left"; set_keys "$rest" || { rm -f "$left"; exit 1; }; fi ;;
  on)
    [ -e "$left" ] || exit 0
    was=$(cat "$left"); rm -f "$left"
    [ "$was" != none ] || exit 0
    if [ "${POCKETOP_DESKTOP_UP:-0}" = 1 ]; then
      [ "$(keys shortcut)" != "$was" ] || set_keys "$META $was"
    elif [ "$was" = $ALT_F1 ]; then   # 꺼져 있으면 파일의 그 항목을 지운다 (다음에 뜰 때 기본값)
      case $(kreadconfig6 --file kglobalshortcutsrc --group plasmashell --key 'activate application launcher') in
        Alt+F1,*) kwriteconfig6 --file kglobalshortcutsrc --group plasmashell --key 'activate application launcher' --delete ;;
      esac
    fi ;;
esac
