#!/bin/bash
# 화면 공유용 PipeWire. 원본: 저장소 guest/assets/linux/pocketop-screen-share.sh (앱이 켤 때마다 덮어씀). 지킴이(pocketop-plasmashell-keeper)가 띄운다.
# Wayland 의 화면 공유는 KWin → PipeWire → 브라우저로 흐른다. 소리는 맡지 않는다 (ADR-0007): 소켓 이름을 기본(pipewire-0)과 달리해
# KWin 과 포털만 붙게 하고(/etc/pipewire/client.conf.d/pocketop-share.conf), 장치도 보지 않는다(policy). 공유하지 않을 때는 둘 다 자고 있다.
command -v pipewire > /dev/null && command -v wireplumber > /dev/null || exit 0
export PIPEWIRE_CORE=pocketop-share PIPEWIRE_REMOTE=pocketop-share PIPEWIRE_DEBUG=1 WIREPLUMBER_DEBUG=1
R=${XDG_RUNTIME_DIR:-/run/pocketop}
S=$R/$PIPEWIRE_REMOTE
rm -f "$S"
# 하나가 끝나면 둘 다 끝난다: wireplumber 는 PipeWire 가 끊기면 스스로 끝나고, pipewire 는 부모(아래에서 wireplumber 가 되는 이 셸)를 따라간다.
# module.rt: F-04
setpriv --pdeathsig KILL pipewire -P "{ module.rt = false, module.jackdbus-detect = false, module.x11.bell = false }" &
for _ in $(seq 50); do [ -S "$S" ] && break; sleep 0.1; done
XDG_STATE_HOME=$R exec wireplumber -p policy
