#!/bin/bash
# Pocketop 우분투 데스크탑. 원본: 저장소 guest/assets/linux/pocketop-desktop.sh (앱이 켤 때마다 덮어씀) — usage: pocketop-desktop WIDTH HEIGHT
W=${1:-1920} H=${2:-1080}
export XDG_SESSION_TYPE=wayland XDG_CURRENT_DESKTOP=KDE XDG_SESSION_DESKTOP=KDE DESKTOP_SESSION=plasma
export KDE_FULL_SESSION=true KDE_SESSION_VERSION=6 KDE_APPLICATIONS_AS_SCOPE=0
export QT_QPA_PLATFORM='wayland;xcb' GDK_BACKEND=wayland,x11 SDL_VIDEODRIVER=wayland,x11 SHELL=/bin/bash
export KWIN_USE_OVERLAYS=0 DD_DESKTOP=1 DD_WIDTH=$W DD_HEIGHT=$H
# 데스크탑은 root 로 돈다: Qt WebEngine 은 root 에서 샌드박스가 켜져 있으면 바로 끝나 KDE 도움말 등이 안 열린다 (DroidDeck#3371, #170)
export QTWEBENGINE_DISABLE_SANDBOX=1
# GPU: KWin·KDE 프로그램·KDE 안 Chrome 모두 zink(OpenGL) → DD-Turnip (DroidDeck 의 opengl 데스크탑과 같음).
# (예전 '큰 버퍼 할당 실패'는 컴포지터가 버퍼 반납을 미루던 것 — GuiService nativeSetFpsLimit(-1) 로 해결)
# 안전 모드: ~/.config/pocketop/desktop-software — KDE 프로그램·KDE 안 Chrome 은 소프트웨어, KWin 만 GPU
ICD=/usr/local/share/vulkan/icd.d/ddturnip1_icd.json; [ -f $ICD ] || ICD=/usr/share/vulkan/icd.d/freedreno_icd.json
export VK_ICD_FILENAMES=$ICD MESA_DISK_CACHE_DATABASE=1
# PipeWire 실시간 모듈 끄기 (DroidDeck 과 같음): 켜 두면 plasmashell 의 RLIMIT_RTTIME 이 0 이 되고
# 패널에서 띄운 프로그램(Chrome 등)까지 물려받아, 실시간 스레드가 생기는 순간 커널이 죽인다
for c in client client-rt; do mkdir -p /etc/pipewire/$c.conf.d && printf 'context.properties = {\n    module.rt = false\n}\n' > /etc/pipewire/$c.conf.d/droiddeck-rt.conf; done 2>/dev/null
KWIN_GPU='export KWIN_COMPOSE=O2 MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink LIBGL_KOPPER_DRI2=true KWIN_RENDER_NODES=/dev/dri/renderD128; unset LIBGL_ALWAYS_SOFTWARE QT_QUICK_BACKEND'
if [ ! -e ~/.config/pocketop/desktop-software ]; then
  export MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink LIBGL_KOPPER_DRI2=true
else
  export QT_QUICK_BACKEND=software LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe
fi
[ -e ~/.config/pocketop/desktop-no-gpu ] && KWIN_GPU='export KWIN_COMPOSE=Q'
# 실험용 환경 변수 (예: TU_DEBUG=noubwc). KWin 래퍼에도 넘긴다
# 사용자 홈의 파일이라 저장소에 없다: shellcheck 가 따라가지 않게 한다
# shellcheck source=/dev/null
[ -f ~/.config/pocketop/desktop-env ] && { set -a; . ~/.config/pocketop/desktop-env; set +a; KWIN_GPU="$KWIN_GPU; set -a; . ~/.config/pocketop/desktop-env; set +a"; }
[ -e /usr/local/lib/libpocketopgpu.so ] && export LD_PRELOAD="$LD_PRELOAD:/usr/local/lib/libpocketopgpu.so"
mkdir -p /tmp/.X11-unix /tmp/.ICE-unix && chmod 1777 /tmp/.X11-unix /tmp/.ICE-unix
# machine-id: 비어 있으면 D-Bus 를 쓰는 KDE 프로그램(Konsole 등)이 실행 방식에 따라 abort 한다
[ "$(wc -c < /etc/machine-id 2>/dev/null)" -ge 32 ] 2>/dev/null || sed 's/-//g' /proc/sys/kernel/random/uuid > /etc/machine-id
mkdir -p /var/lib/dbus && ln -sf /etc/machine-id /var/lib/dbus/machine-id
# startplasma-wayland 이 부르는 kwin_wayland_wrapper 를 가로채 중첩 옵션을 붙인다
B=/usr/local/lib/pocketop/bin; mkdir -p $B
printf '#!/bin/sh\nexec /usr/bin/kwin_wayland_wrapper --wayland-display wayland-0 --socket wayland-1 --width %s --height %s --no-lockscreen "$@"\n' "$W" "$H" > $B/kwin_wayland_wrapper
# KWin 이 죽으면 데스크탑째 끝낸다 (pocketop-kwin, #114). $$ 는 아래 exec 로 dbus-run-session 이 되는, 앱이 지켜보는 pid 다
rm -f "$XDG_RUNTIME_DIR/pocketop-kwin-started"
printf '#!/bin/sh\n%s\nGALLIUM_THREAD=0 exec /usr/local/bin/pocketop-kwin %s "$@"\n' "$KWIN_GPU" $$ > $B/kwin_wayland
chmod 755 $B/*; export PATH=$B:$PATH
# 손질(맥 배치·상단바·ghostty)은 예전 데스크탑을 쓰던 홈에만 (#25, 결정 60). 새로 깐 데스크탑은 KDE 기본 그대로다.
# 켜짐: 켜 둔 표시가 있다 · 예전 pocketop-desktop 이 만든 토글 항목이 있다 (표시가 생기기 전의 홈. 손질이 그 항목을 지운 뒤에는 표시가 있다, #199) · 손질 시절에 깐 데스크탑이다 (표시에 look=ubuntu 가 없다).
# 같은 함수가 pocketop-desktop-install 에도 있다: 앱이 파일을 맞추는 중이면 나눠 둔 파일이 아직 없을 수 있다. 같은지는 desktop-default-test 가 본다
tweaks_wanted() {
  [ -e ~/.config/pocketop/desktop-tweaks ] || [ -e ~/.local/share/applications/pocketop-toggle-browser.desktop ] ||
    { [ -s /var/lib/pocketop/desktop-installed ] && ! grep -q '^look=ubuntu$' /var/lib/pocketop/desktop-installed; }
}
A=~/.local/share/applications; mkdir -p $A
# 앱 0.5.0 까지의 바탕 터미널(늘 바탕을 덮던 ghostty)이 남긴 설정을 치운다 (#188). KWin 이 뜨기 전에, 우리가 쓴 이름만. 떠 있는 것은 닫지 않는다.
# 지킴이·KWin 스크립트·자동 시작 파일은 앱이 이 앞에 치운다 (guest/assets/retired-files.list, #191). 여기는 설정 글 속의 줄과 끄는 표시만
drop_desktop_term() {
  local c=~/.config rest k
  rm -f $c/pocketop/desktop-term-off
  ! grep -qs '^pocketop-desktop-termEnabled=' $c/kwinrc || kwriteconfig6 --file kwinrc --group Plugins --key pocketop-desktop-termEnabled --delete
  # 단축키 PocketopDesktopTerm 은 터미널 확장도 같은 이름으로 쓴다: 우리 설명이 붙은 줄만
  ! grep -qs '^PocketopDesktopTerm.*바탕 터미널' $c/kglobalshortcutsrc || sed -i --follow-symlinks '/^PocketopDesktopTerm\(Front\)\{0,1\}=.*바탕 터미널/d' $c/kglobalshortcutsrc
  grep -qs 'pocketop-desktop-term' $c/kwinrulesrc || return 0
  sed -i --follow-symlinks '/^\[pocketop-desktop-term\]$/,/^\[/{/^\[pocketop-desktop-term\]$/d;/^\[/!d}' $c/kwinrulesrc
  rest=$(kreadconfig6 --file kwinrulesrc --group General --key rules | tr ',' '\n' | grep -vx pocketop-desktop-term | paste -sd,)
  if [ -n "$rest" ]; then
    kwriteconfig6 --file kwinrulesrc --group General --key rules "$rest"
    kwriteconfig6 --file kwinrulesrc --group General --key count "$(tr ',' '\n' <<< "$rest" | grep -c .)"
  else for k in rules count; do kwriteconfig6 --file kwinrulesrc --group General --key $k --delete; done; fi
}
drop_desktop_term
# Chrome 을 깐 사람에게만: 실행 항목을 Pocketop 설정이 들어간 pocketop-chrome 으로 바꾼다 (깔지 않았으면 예전 앱이 남긴 빈 항목과 정책 파일을 치운다)
if [ -x /opt/google/chrome/google-chrome ]; then
  sed 's#^Exec=/usr/bin/google-chrome-stable#Exec=/usr/local/bin/pocketop-chrome#' /usr/share/applications/google-chrome.desktop > $A/google-chrome.desktop 2>/dev/null
else
  rm -f $A/google-chrome.desktop /etc/opt/chrome/policies/managed/pocketop-memory.json
fi
# 데스크탑 안 프로그램이 BROWSER 로 여는 주소는 바로 기본 브라우저로 (데스크탑 밖 게스트의 BROWSER 는 pocketop-open: 앱이 받아 모니터를 데스크탑으로 바꾼다, #355)
export BROWSER=/usr/local/bin/pocketop-browser
kwriteconfig6 --file plasma-localerc --group Formats --key LANG "${LANG:-C.UTF-8}"
# LANG·LANGUAGE 는 앱이 기기 언어로 넘긴다 (GuiService.guestEnv)
kwriteconfig6 --file plasma-localerc --group Translations --key LANGUAGE "${LANGUAGE:-en_US}"
# 키보드 배열 (#30): 앱이 고른 XKB 배열을 KWin 설정에 옮긴다 (중첩 KWin 은 컴포지터의 키맵을 쓰지 않는다).
# 고른 것이 그대로면 건드리지 않는다: /usr/local/bin/pocketop-keyboard-layout (assets/linux/pocketop-keyboard-layout.sh)
[ -n "${POCKETOP_KEYBOARD_LAYOUT:-}" ] && /usr/local/bin/pocketop-keyboard-layout "$POCKETOP_KEYBOARD_LAYOUT"
# 데스크탑 안 셸의 표시 (#412): pocketop-herdr 가 붙은 herdr 표시(/run/pocketop/herdr-target)에 desktop 으로 적는다.
# Pocketop 의 머신 값·알림 패인 찾기가 데스크탑 ghostty 에서 붙은 머신도 본다 (마지막으로 붙은 것이 이긴다)
export POCKETOP_TERM=desktop
# 한글: Pocketop 이 조합하고(Ctrl+Space, 터미널과 같음) KWin 입력기 자리의 pocketop-ime 가 입력란에 넣는다.
# (중첩 KWin 은 입력기에 키를 넘기지 않아 fcitx5 로는 Chrome 등 Wayland 입력란에 한글이 안 들어갔다)
printf '[Desktop Entry]\nType=Application\nName=Pocketop input method\nName[ko]=Pocketop 입력기\nExec=/usr/local/bin/pocketop-ime\nNoDisplay=true\nX-KDE-Wayland-VirtualKeyboard=true\n' > /usr/local/share/applications/pocketop-ime.desktop
kwriteconfig6 --file kwinrc --group Wayland --key InputMethod /usr/local/share/applications/pocketop-ime.desktop
unset QT_IM_MODULE GTK_IM_MODULE XMODIFIERS
# 위 막대의 칩 위젯(확장 topbar-chips, 예전 손질)은 앱이 쓴 /run/pocketop/pocketop-bar.json 을 QML XMLHttpRequest 로 읽는다: Qt 6 은 이 값이 있어야
# file:// 를 읽는다. 떠 있는 데스크탑에 확장을 깔아도 값이 보이게 늘 켠다
export QML_XHR_ALLOW_FILE_READ=1
# Plasma 갱신 스크립트 (배치·트레이·바탕화면): 여기 있는 것은 plasmashell 이 사용자마다 한 번씩 돌린다. 손질을 켠 데스크탑에만 둔다
UPD=/usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates
if tweaks_wanted; then
  mkdir -p $UPD ~/.config/pocketop && : > ~/.config/pocketop/desktop-tweaks
  cp /usr/local/share/pocketop/desktop-tweaks/updates/pocketop-*.js $UPD/ 2>/dev/null
  # shellcheck source=guest/assets/linux/pocketop-desktop-tweaks.sh
  . /usr/local/bin/pocketop-desktop-tweaks
else
  rm -f $UPD/pocketop-*.js
fi
# plasmashell 지킴이(/usr/local/bin/pocketop-plasmashell-keeper): 세션이 처음 띄운 것이 사라지는 경우가 있어, 없으면 다시 띄운다
mkdir -p ~/.config/autostart
printf '[Desktop Entry]\nType=Application\nName=Pocketop plasmashell keeper\nExec=/usr/local/bin/pocketop-plasmashell-keeper\nNoDisplay=true\n' > ~/.config/autostart/pocketop-plasmashell-keeper.desktop
# 클립보드 다리(/usr/local/bin/pocketop-clip-bridge, #87): 중첩 KWin 은 바깥 Pocketop 합성기와 클립보드를 잇지 않는다.
# 두 합성기에 data-control 로 붙어 글을 서로 옮기고, KWin 이 끝나면 함께 끝난다. 위의 지킴이가 띄우고 되살린다 (예전 앱이 만든 자동 시작은 앱이 치운다, #191)
# 쓰지 않는 KDE 상주 프로그램 자동 시작·화면 효과 끄기 (#312, 폰 메모리를 Pocketop 에): guest/rootfs 의 pocketop-desktop-light
[ -x /usr/local/sbin/pocketop-desktop-light ] && /usr/local/sbin/pocketop-desktop-light
# 세션 D-Bus 주소를 $XDG_RUNTIME_DIR/pocketop-session-bus 에 남긴다: 앱이 세션 밖에서 부르는 pocketop-toggle 이 이것으로 KWin 에 닿는다 (#355).
# dbus-run-session 이 만든 주소라 그 안에서만 알 수 있다. 세션의 환경 전체(pocketop-session-env)는 지킴이가 세션 안에서 남긴다 (#25): 앞 세션의 것을 치워 둔다
rm -f "$XDG_RUNTIME_DIR/pocketop-session-env"
# KDE 에서 로그아웃하면 떠 있던 프로그램을 적어 두었다가 다음에 연다 (메뉴에 숨긴 항목은 빼고). 확장의 터미널은 뺀다:
# 데스크탑을 켤 때 저절로 뜨지 않는다 (pocketop #151)
sed -i '/^appId=pocketop-terminal\.desktop$/d' ~/.local/state/plasmasessionrestorestaterc 2>/dev/null
# SIGTERM 막힘 풀기 (F-61): 앱이 띄운 프로세스는 SIGTERM 이 막힌 채 뜨고 자식도 물려받는다. 그대로 두면 pocketop-kwin 의 kill 과 앱의 끄기가
# 듣지 않고, 세션이 서로를 끝낼 때마다 5초씩 기다린다. bash 로는 풀 수 없어 perl 을 거친다 (perl-base 는 우분투에 늘 있다). pid 는 그대로다
# shellcheck disable=SC2016  # 안쪽 perl·bash 가 펼친다
exec perl -MPOSIX=:signal_h -e 'sigprocmask(SIG_UNBLOCK, POSIX::SigSet->new(SIGTERM)); exec @ARGV or die "$ARGV[0]: $!\n"' \
  dbus-run-session -- bash -c 'printf "%s\n" "$DBUS_SESSION_BUS_ADDRESS" > "$XDG_RUNTIME_DIR/pocketop-session-bus"; exec startplasma-wayland'
