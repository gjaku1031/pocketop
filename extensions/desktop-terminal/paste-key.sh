#!/bin/sh
# KDE 의 클립보드 목록이 쥔 ⌘V 를 푼다(off), 되돌린다(on). on 은 빈 채로 있을 때만 한다: 사람이 다른 키로 정했으면 그대로 둔다.
# 떠 있는 데스크탑의 단축키는 KDE 에 청한다: 파일을 고치면 KDE 가 기억하던 것을 도로 쓴다. 꺼져 있으면 파일의 그 항목을 지운다 (다음에 뜰 때 기본값).
META_V=268435542   # Qt 의 Meta + V
ACTION="['plasmashell', 'show-on-mouse-pos', '', '']"
accel() { method=$1; shift; timeout 10 gdbus call --session --dest org.kde.kglobalaccel --object-path /kglobalaccel --method "org.kde.KGlobalAccel.$method" "$ACTION" "$@"; }
case $1 in
  off)
    # 클립보드 목록이 아직 등록되지 않았거나 사람이 이미 비워 두었으면(기본값도 비어 온다) 실패로 끝난다: 우리가 푼 것이 아니다. bin/desktop-terminal 의 paste-wait 가 뒤에서 다시 해 본다
    case $(accel defaultShortcut) in *$META_V*) ;; *) exit 1 ;; esac
    case $(accel shortcut) in *$META_V*) accel setForeignShortcut '@ai []' > /dev/null ;; esac ;;
  on)
    if [ "${POCKETOP_DESKTOP_UP:-0}" = 1 ]; then
      now=$(accel shortcut) || exit 1
      case $now in *'[]'*) accel setForeignShortcut "[$META_V]" > /dev/null ;; esac
    else
      case $(kreadconfig6 --file kglobalshortcutsrc --group plasmashell --key show-on-mouse-pos) in
        none,*) kwriteconfig6 --file kglobalshortcutsrc --group plasmashell --key show-on-mouse-pos --delete ;;
      esac
    fi ;;
esac
