#!/bin/bash
# plasmashell·클립보드 다리·화면 공유용 PipeWire 의 지킴이. 원본: 저장소 guest/assets/linux/pocketop-plasmashell-keeper.sh (앱이 켤 때마다 덮어씀)
# 세션 안의 환경을 남긴다 (#25): 앱이 세션 밖에서 부르는 pocketop-browser 가 읽는다. startplasma 가 채운 XDG_CONFIG_DIRS 가 없으면
# KDE 가 기본 브라우저를 바로 찾지 못하고 '앱 고르기' 창을 띄운다
E=${XDG_RUNTIME_DIR:-/run/pocketop}/pocketop-session-env
(umask 077; export -p > "$E.new" && mv "$E.new" "$E")
# 클립보드 다리(pocketop-clip-bridge.py)를 띄우고 죽으면 다시 띄운다 (F-170). 재는 단위는 아래의 5초 바퀴다: 벽시계는 맞춰지면 뒤로 간다.
# 오래(1분) 산 것은 바로, 잇달아 죽으면 10초·20초… 5분까지 늘려 쉰다. 8번은 다리가 어디까지 옮겼는지 적는 이름 없는 파일:
# 다리가 죽어도 남아, 옛 글을 새로 복사한 것으로 잘못 알지 않는다
clip='' lived=0 pause=1 rest=0
M=$(mktemp "${XDG_RUNTIME_DIR:-/run/pocketop}/pocketop-clip.XXXXXX") && exec 8<> "$M" && rm -f "$M"
keep_clip() {
  if [ -n "$clip" ] && kill -0 "$clip" 2>/dev/null; then
    (( ++lived < 12 )) || pause=1
    rest=$pause; return
  fi
  (( --rest <= 0 )) || return
  [ -z "$clip" ] || {
    pidof kwin_wayland >/dev/null || return   # 데스크탑이 꺼지는 중이다
    echo "[pocketop] 클립보드 다리 다시 띄움"
  }
  POCKETOP_CLIP_STATE_FD=8 /usr/local/bin/pocketop-clip-bridge < /dev/null &
  clip=$! lived=0 pause=$(( pause < 32 ? pause * 2 : 64 )); rest=$pause
}
# 화면 공유용 PipeWire(pocketop-screen-share). 없는 우분투면 바로 끝나고, 되풀이해 죽으면 그만둔다: 화면 공유만 안 된다.
# 지킴이가 끝나면 따라 끝난다: 앱이 앞 데스크탑이 남긴 것을 치울 때 지킴이만 찾으면 된다 (gui/DesktopLeftovers)
share='' shares=0
keep_share() {
  if [ -n "$share" ] && kill -0 "$share" 2>/dev/null; then return; fi
  (( shares++ < 5 )) || return
  setpriv --pdeathsig KILL /usr/local/bin/pocketop-screen-share < /dev/null 8>&- &
  share=$!
}
keep_clip
keep_share
sleep 6
while true; do
  pidof plasmashell >/dev/null || { echo "[pocketop] plasmashell 다시 띄움"; setsid plasmashell >/dev/null 2>&1 < /dev/null 8>&- & }
  keep_clip
  keep_share
  sleep 5
done
