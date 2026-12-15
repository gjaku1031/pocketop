#!/bin/bash
# dbus-run-session 안 (start.sh 가 부른다). 홈 둘을 차례로:
#  empty = 빈 홈: 갱신 스크립트 넷이 Plasma 가 고른 차례로 돈다
#  old   = 알림만이 아니던 홈 (#449 까지 거친 홈): empty 의 트레이를 KDE 기본 항목으로 되돌리고 pocketop-tray-notify.js 만 다시 돌린다
# 홈마다 /out/<홈>.txt 에 열쇠=값 줄, /out/<홈>.png·<홈>-top.png 스크린샷, /out/<홈>.log plasmashell 로그
set -u
U=/usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates
rc=~/.config/plasma-org.kde.plasma.desktop-appletsrc

# until_ <초> <명령…>: 명령이 될 때까지 0.2초마다 (시간이 지나면 1)
until_() {
  local end=$((SECONDS + $1)); shift
  until "$@"; do (( SECONDS < end )) || return 1; sleep 0.2; done
}
owned() { local r; r=$(qdbus6 org.freedesktop.DBus / org.freedesktop.DBus.NameHasOwner "$1" 2>/dev/null); [ "$r" = true ]; }
clip_is() { local r; r=$(timeout 3 qdbus6 org.kde.klipper /klipper getClipboardContents 2>/dev/null); [ "$r" = "$1" ]; }
no_xclip() { ! pgrep -x xclip > /dev/null; }
paste_is() { local r; r=$(timeout 3 xclip -selection clipboard -o 2>/dev/null); [ "$r" = "$1" ]; }
# 위 막대가 자리 잡았나: bar.py 가 종·칩을 찾고, 그 값이 바로 앞 스크린샷과 같으면 (트레이가 처음 뜰 때 칸 폭이 바뀌는 중에 재지 않게)
bar_steady() {
  import -window root "/out/$1.png" && python3 /pocketop/bar.py "/out/$1.png" > "/out/$1.bar.new" 2>/dev/null || return 1
  if cmp -s "/out/$1.bar.new" "/out/$1.bar"; then return 0; fi
  mv "/out/$1.bar.new" "/out/$1.bar"; return 1
}

one() {
  local home=$1 o=/out/$1.txt s e
  plasmashell --no-respawn > "/out/$home.log" 2>&1 & local p=$!
  # 갱신 스크립트가 다 돌면 plasmashellrc 에 적힌다. 알림 서버·Klipper 는 트레이·Pocketop 위젯이 뜰 때 이름을 잡는다
  until_ 60 grep -qs pocketop-tray-notify.js ~/.config/plasmashellrc
  echo "notify_owner=$(until_ 30 owned org.freedesktop.Notifications && echo yes || echo no)" > "$o"
  echo "klipper_owner=$(until_ 10 owned org.kde.klipper && echo yes || echo no)" >> "$o"
  # 위 막대: Pocketop 칩이 그려지고 자리가 그대로일 때까지. 그 뒤에 알림을 보낸다 (막 뜬 plasmashell 이 바쁜 동안은 재지 않는다)
  until_ 20 bar_steady "$home"
  cat "/out/$home.bar" >> "$o"
  convert "/out/$home.png" -crop 1280x40+0+0 "/out/$home-top.png"
  s=$(date +%s.%N); timeout 30 notify-send -a pocketop-test 제목 본문; e=$(date +%s.%N)
  echo "notify_secs=$(python3 -c "print('%.2f' % ($e - $s))")" >> "$o"
  # 클립보드 (#486): 복사한 프로그램(xclip)이 끝난 뒤에도 붙여넣기 되는지 (Klipper 가 이어 맡는다)
  printf 'pocketop-clip-%s' "$home" | xclip -selection clipboard -i
  until_ 5 clip_is "pocketop-clip-$home"
  # Klipper 가 글을 받은 것(D-Bus)과 주인이 사라졌을 때 다시 내줄 준비가 된 것 사이에 틈이 있다: 받자마자 xclip 을 끝내면 Klipper 는
  # 빈 표지(application/x-kde-onlyReplaceEmpty)만 내놓았다 (12-09 컨테이너, 1초 뒤면 글). 밖에서 볼 수 있는 신호가 없어 1초 둔다
  # — 사람이 복사하고 창을 닫는 사이는 이보다 길다
  sleep 1
  pkill -x xclip; until_ 5 no_xclip
  until_ 5 paste_is "pocketop-clip-$home"
  echo "paste=$(timeout 3 xclip -selection clipboard -o 2>/dev/null || echo -)" >> "$o"
  echo "klipper=$(timeout 3 qdbus6 org.kde.klipper /klipper getClipboardContents 2>/dev/null || echo -)" >> "$o"
  kill "$p"; wait "$p"
  echo "trays=$(python3 /pocketop/trays.py "$rc" | paste -sd'|')" >> "$o"
}

one empty
python3 /pocketop/trays.py "$rc" --reset
kwriteconfig6 --file plasmashellrc --group Updates --key performed \
  "$(kreadconfig6 --file plasmashellrc --group Updates --key performed | sed "s#,*$U/pocketop-tray-notify.js##")"
one old
