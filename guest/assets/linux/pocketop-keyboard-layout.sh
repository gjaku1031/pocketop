#!/bin/bash
# 게스트 데스크탑(KWin)의 키보드 배열을 Pocketop 이 고른 것으로 맞춘다 (#30). 원본: 저장소 guest/assets/linux/pocketop-keyboard-layout.sh
# usage: pocketop-keyboard-layout [--live] <XKB 배열>[:<변형>]      예: de · ch:fr · us:dvorak
#   --live   떠 있는 데스크탑에도 알린다 (세션 D-Bus 주소는 $XDG_RUNTIME_DIR/pocketop-session-bus). 없으면 다음에 KWin 이 뜰 때부터다.
# 중첩 KWin 은 컴포지터의 키맵을 쓰지 않고 제 설정(kxkbrc 의 Layout)으로 키를 푼다. 그래서 여기에 쓴다.
# Pocketop 이 마지막에 넣은 값(~/.config/pocketop/keyboard-layout)과 같으면 아무것도 하지 않는다: KDE 설정에서 사용자가 바꾼 배열을
# 데스크탑을 켤 때마다 덮지 않는다. 넣은 적이 없고 미국 배열이면 그대로 둔다 (이 기능 전과 같다).
set -u
live=
[ "${1:-}" = --live ] && { live=1; shift; }
want=${1:-}
case $want in
  ''|*[!a-z0-9:_-]*|*:*:*|:*) echo "usage: pocketop-keyboard-layout [--live] <layout>[:<variant>]" >&2; exit 2 ;;
esac
layout=${want%%:*} variant=
[ "$want" != "$layout" ] && variant=${want#*:}
mark=~/.config/pocketop/keyboard-layout
last=$(cat "$mark" 2>/dev/null)
[ "$last" = "$want" ] && exit 0
[ -z "$last" ] && [ "$want" = us ] && exit 0
notify=()
if [ -n "$live" ]; then
  bus=${XDG_RUNTIME_DIR:-/run/pocketop}/pocketop-session-bus
  [ -z "${DBUS_SESSION_BUS_ADDRESS:-}" ] && [ -s "$bus" ] && DBUS_SESSION_BUS_ADDRESS=$(cat "$bus") && export DBUS_SESSION_BUS_ADDRESS
  # 세션이 없으면 알릴 곳이 없다: 파일만 쓰면 다음에 뜨는 KWin 이 읽는다
  [ -n "${DBUS_SESSION_BUS_ADDRESS:-}" ] && notify=(--notify)
fi
# Use 는 KDE 설정 화면이 "배열을 직접 정함" 으로 보이게 하는 값이다. KWin 은 LayoutList·VariantList 만 읽는다
kwriteconfig6 --file kxkbrc --group Layout --key Use true || exit 1
kwriteconfig6 --file kxkbrc --group Layout --key VariantList "$variant" || exit 1
# LayoutList 를 맨 끝에: 알림은 키마다 가므로 KWin 이 마지막으로 다시 읽을 때 변형까지 들어 있게
kwriteconfig6 --file kxkbrc --group Layout --key LayoutList "${notify[@]}" "$layout" || exit 1
# --notify 의 알림은 kwriteconfig6 이 다 보내기 전에 끝나 가끔 사라진다 (F-195, UPSTREAM.md U-74). 같은 알림을 한 번 더: busctl 은 다 보내고 끝난다. 뒤는 "LayoutList" 의 바이트다
[ -n "${notify[*]}" ] && busctl --user emit /kxkbrc org.kde.kconfig.notify ConfigChanged 'a{saay}' 1 Layout 1 10 76 97 121 111 117 116 76 105 115 116
mkdir -p "${mark%/*}" && printf '%s\n' "$want" > "$mark"
