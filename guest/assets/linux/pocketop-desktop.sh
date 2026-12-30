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
  # norp: Mesa 의 렌더 패스 추적이 어긋나 Chrome 의 아이콘이 흰 네모가 된다 (F-191, docs/UPSTREAM.md U-26). desktop-env 에 적은 값이 이긴다
  export MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink LIBGL_KOPPER_DRI2=true ZINK_DEBUG=norp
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
# 폰 출력 (폰 화면을 둘째 출력으로): 앱이 POCKETOP_PHONE_OUTPUT=1 을 넘기면 KWin 을 출력 둘(WL-0 모니터, WL-1 폰)로 띄운다.
# 둘째 출력의 크기는 컴포지터가 창을 configure 해서 정한다. 켜고 끄기와 배치는 pocketop-phone-output
OUTPUTS=1; [ "${POCKETOP_PHONE_OUTPUT:-0}" = 1 ] && OUTPUTS=2
printf '#!/bin/sh\nexec /usr/bin/kwin_wayland_wrapper --wayland-display wayland-0 --socket wayland-1 --width %s --height %s --output-count %s --no-lockscreen "$@"\n' "$W" "$H" "$OUTPUTS" > $B/kwin_wayland_wrapper
# KWin 이 죽으면 데스크탑째 끝낸다 (pocketop-kwin, #114). $$ 는 아래 exec 로 dbus-run-session 이 되는, 앱이 지켜보는 pid 다
rm -f "$XDG_RUNTIME_DIR/pocketop-kwin-started"
printf '#!/bin/sh\n%s\nGALLIUM_THREAD=0 exec /usr/local/bin/pocketop-kwin %s "$@"\n' "$KWIN_GPU" $$ > $B/kwin_wayland
chmod 755 $B/*; export PATH=$B:$PATH
A=~/.local/share/applications; mkdir -p $A
# 앱 0.5.0 까지의 바탕 터미널(늘 바탕을 덮던 ghostty)이 남긴 설정을 치운다 (#188). KWin 이 뜨기 전에, 우리가 쓴 이름만. 떠 있는 것은 닫지 않는다.
# 지킴이·KWin 스크립트·자동 시작 파일은 앱이 이 앞에 치운다 (guest/assets/retired-files.list, #191). 여기는 설정 글 속의 줄과 끄는 표시만
drop_desktop_term() {
  local c=~/.config rest k
  rm -f $c/pocketop/desktop-term-off
  ! grep -qs '^pocketop-desktop-termEnabled=' $c/kwinrc || kwriteconfig6 --file kwinrc --group Plugins --key pocketop-desktop-termEnabled --delete
  # 단축키 PocketopDesktopTerm 은 옛 터미널 확장도 같은 이름으로 썼다: 우리 설명이 붙은 줄만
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
# Chrome 의 실행 항목: 앱 0.5.4 까지 앱이 앱의 pocketop-chrome 을 가리키게 쓰던 것을 치운다. Pocketop 은 Chrome 을 깔지 않는다 (결정 105)
grep -qs '^Exec=/usr/local/bin/pocketop-chrome' $A/google-chrome.desktop && rm -f $A/google-chrome.desktop
# AppImage 의 파일 형식 (ADR-0077): 앱이 켤 때마다 놓는 pocketop-appimage.xml 을 형식 목록에 넣는다
update-mime-database /usr/local/share/mime >/dev/null 2>&1
# 데스크탑 안 프로그램이 BROWSER 로 여는 주소는 바로 기본 브라우저로 (데스크탑 밖 게스트의 BROWSER 는 pocketop-open: 앱이 받아 모니터를 데스크탑으로 바꾼다, #355)
export BROWSER=/usr/local/bin/pocketop-browser
kwriteconfig6 --file plasma-localerc --group Formats --key LANG "${LANG:-C.UTF-8}"
# LANG·LANGUAGE 는 앱이 기기 언어로 넘긴다 (GuiService.guestEnv)
kwriteconfig6 --file plasma-localerc --group Translations --key LANGUAGE "${LANGUAGE:-en_US}"
# 파일 관리자 옆 목록의 폰 폴더: 앱이 이름을 넘기면 넣고, 비었으면(폰 파일 쓰기가 꺼짐) 우리가 넣은 줄만 뺀다
if [ -n "${POCKETOP_PHONE_PLACE:-}" ] || [ -e ~/.config/pocketop/phone-place ]; then
  /usr/bin/python3 /usr/local/lib/pocketop/pocketop-phone-place.py
fi
# 키보드 배열 (#30): 앱이 고른 XKB 배열을 KWin 설정에 옮긴다 (중첩 KWin 은 컴포지터의 키맵을 쓰지 않는다).
# 고른 것이 그대로면 건드리지 않는다: /usr/local/bin/pocketop-keyboard-layout (assets/linux/pocketop-keyboard-layout.sh)
[ -n "${POCKETOP_KEYBOARD_LAYOUT:-}" ] && /usr/local/bin/pocketop-keyboard-layout "$POCKETOP_KEYBOARD_LAYOUT"
# 한글: Pocketop 이 조합하고(Ctrl+Space, 터미널과 같음) KWin 입력기 자리의 pocketop-ime 가 입력란에 넣는다.
# (중첩 KWin 은 입력기에 키를 넘기지 않아 fcitx5 로는 Chrome 등 Wayland 입력란에 한글이 안 들어갔다)
printf '[Desktop Entry]\nType=Application\nName=Pocketop input method\nName[ko]=Pocketop 입력기\nExec=/usr/local/bin/pocketop-ime\nNoDisplay=true\nX-KDE-Wayland-VirtualKeyboard=true\n' > /usr/local/share/applications/pocketop-ime.desktop
kwriteconfig6 --file kwinrc --group Wayland --key InputMethod /usr/local/share/applications/pocketop-ime.desktop
unset QT_IM_MODULE GTK_IM_MODULE XMODIFIERS
# 예전 손질(맥 배치·상단바·ghostty, 앱 0.5.5 에서 뺐다, #187)이 Plasma 갱신 폴더에 넣던 스크립트를 치운다
rm -f /usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/pocketop-*.js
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
# KDE 에서 로그아웃하면 떠 있던 프로그램을 적어 두었다가 다음에 연다 (메뉴에 숨긴 항목은 빼고). 옛 터미널 확장의 항목은 뺀다:
# 데스크탑을 켤 때 저절로 뜨지 않는다
sed -i '/^appId=pocketop-terminal\.desktop$/d' ~/.local/state/plasmasessionrestorestaterc 2>/dev/null
# SIGTERM 막힘 풀기 (F-61): 앱이 띄운 프로세스는 SIGTERM 이 막힌 채 뜨고 자식도 물려받는다. 그대로 두면 pocketop-kwin 의 kill 과 앱의 끄기가
# 듣지 않고, 세션이 서로를 끝낼 때마다 5초씩 기다린다. bash 로는 풀 수 없어 perl 을 거친다 (perl-base 는 우분투에 늘 있다). pid 는 그대로다
# shellcheck disable=SC2016  # 안쪽 perl·bash 가 펼친다
exec perl -MPOSIX=:signal_h -e 'sigprocmask(SIG_UNBLOCK, POSIX::SigSet->new(SIGTERM)); exec @ARGV or die "$ARGV[0]: $!\n"' \
  dbus-run-session -- bash -c 'printf "%s\n" "$DBUS_SESSION_BUS_ADDRESS" > "$XDG_RUNTIME_DIR/pocketop-session-bus"; exec startplasma-wayland'
