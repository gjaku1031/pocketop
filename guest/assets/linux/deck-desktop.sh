#!/bin/bash
# Deck 우분투 데스크탑. 원본: 저장소 guest/assets/linux/deck-desktop.sh (앱이 켤 때마다 덮어씀) — usage: deck-desktop WIDTH HEIGHT
W=${1:-1920} H=${2:-1080}
export XDG_SESSION_TYPE=wayland XDG_CURRENT_DESKTOP=KDE XDG_SESSION_DESKTOP=KDE DESKTOP_SESSION=plasma
export KDE_FULL_SESSION=true KDE_SESSION_VERSION=6 KDE_APPLICATIONS_AS_SCOPE=0
export QT_QPA_PLATFORM='wayland;xcb' GDK_BACKEND=wayland,x11 SDL_VIDEODRIVER=wayland,x11 SHELL=/bin/bash
export KWIN_USE_OVERLAYS=0 DD_DESKTOP=1 DD_WIDTH=$W DD_HEIGHT=$H
# 데스크탑은 root 로 돈다: Qt WebEngine 은 root 에서 샌드박스가 켜져 있으면 바로 끝나 KDE 도움말 등이 안 열린다 (DroidDeck#3371, #170)
export QTWEBENGINE_DISABLE_SANDBOX=1
# GPU: KWin·KDE 프로그램·KDE 안 Chrome 모두 zink(OpenGL) → DD-Turnip (DroidDeck 의 opengl 데스크탑과 같음).
# (예전 '큰 버퍼 할당 실패'는 컴포지터가 버퍼 반납을 미루던 것 — GuiService nativeSetFpsLimit(-1) 로 해결)
# 안전 모드: ~/.config/deck/desktop-software — KDE 프로그램·KDE 안 Chrome 은 소프트웨어, KWin 만 GPU
ICD=/usr/local/share/vulkan/icd.d/ddturnip1_icd.json; [ -f $ICD ] || ICD=/usr/share/vulkan/icd.d/freedreno_icd.json
export VK_ICD_FILENAMES=$ICD MESA_DISK_CACHE_DATABASE=1
# PipeWire 실시간 모듈 끄기 (DroidDeck 과 같음): 켜 두면 plasmashell 의 RLIMIT_RTTIME 이 0 이 되고
# 패널에서 띄운 프로그램(Chrome 등)까지 물려받아, 실시간 스레드가 생기는 순간 커널이 죽인다
for c in client client-rt; do mkdir -p /etc/pipewire/$c.conf.d && printf 'context.properties = {\n    module.rt = false\n}\n' > /etc/pipewire/$c.conf.d/droiddeck-rt.conf; done 2>/dev/null
KWIN_GPU='export KWIN_COMPOSE=O2 MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink LIBGL_KOPPER_DRI2=true KWIN_RENDER_NODES=/dev/dri/renderD128; unset LIBGL_ALWAYS_SOFTWARE QT_QUICK_BACKEND'
if [ ! -e ~/.config/deck/desktop-software ]; then
  export MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink LIBGL_KOPPER_DRI2=true
else
  export QT_QUICK_BACKEND=software LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe
fi
[ -e ~/.config/deck/desktop-no-gpu ] && KWIN_GPU='export KWIN_COMPOSE=Q'
# 실험용 환경 변수 (예: TU_DEBUG=noubwc). KWin 래퍼에도 넘긴다
# 사용자 홈의 파일이라 저장소에 없다: shellcheck 가 따라가지 않게 한다
# shellcheck source=/dev/null
[ -f ~/.config/deck/desktop-env ] && { set -a; . ~/.config/deck/desktop-env; set +a; KWIN_GPU="$KWIN_GPU; set -a; . ~/.config/deck/desktop-env; set +a"; }
[ -e /usr/local/lib/libdeckgpu.so ] && export LD_PRELOAD="$LD_PRELOAD:/usr/local/lib/libdeckgpu.so"
mkdir -p /tmp/.X11-unix /tmp/.ICE-unix && chmod 1777 /tmp/.X11-unix /tmp/.ICE-unix
# machine-id: 비어 있으면 D-Bus 를 쓰는 KDE 프로그램(Konsole 등)이 실행 방식에 따라 abort 한다
[ "$(wc -c < /etc/machine-id 2>/dev/null)" -ge 32 ] 2>/dev/null || sed 's/-//g' /proc/sys/kernel/random/uuid > /etc/machine-id
mkdir -p /var/lib/dbus && ln -sf /etc/machine-id /var/lib/dbus/machine-id
# startplasma-wayland 이 부르는 kwin_wayland_wrapper 를 가로채 중첩 옵션을 붙인다
B=/usr/local/lib/deck/bin; mkdir -p $B
printf '#!/bin/sh\nexec /usr/bin/kwin_wayland_wrapper --wayland-display wayland-0 --socket wayland-1 --width %s --height %s --no-lockscreen "$@"\n' "$W" "$H" > $B/kwin_wayland_wrapper
printf '#!/bin/sh\n%s\nGALLIUM_THREAD=0 exec /usr/bin/kwin_wayland "$@"\n' "$KWIN_GPU" > $B/kwin_wayland
chmod 755 $B/*; export PATH=$B:$PATH
# 기본 브라우저: Chrome (Deck 설정이 들어간 deck-chrome 으로)
A=~/.local/share/applications; mkdir -p $A
sed 's#^Exec=/usr/bin/google-chrome-stable#Exec=/usr/local/bin/deck-chrome#' /usr/share/applications/google-chrome.desktop > $A/google-chrome.desktop 2>/dev/null
xdg-settings set default-web-browser google-chrome.desktop 2>/dev/null
# 데스크탑 안 프로그램이 BROWSER 로 여는 주소는 바로 Chrome 으로 (데스크탑 밖 게스트 BROWSER 는 deck-open: Deck 이 받아 모니터를 Chrome 으로 바꾼다, #355)
export BROWSER=/usr/local/bin/deck-chrome
kwriteconfig6 --file plasma-localerc --group Formats --key LANG "${LANG:-C.UTF-8}"
# LANG·LANGUAGE 는 앱이 기기 언어로 넘긴다 (GuiService.guestEnv)
kwriteconfig6 --file plasma-localerc --group Translations --key LANGUAGE "${LANGUAGE:-en_US}"
# 키보드 배열 (#30): 앱이 고른 XKB 배열을 KWin 설정에 옮긴다 (중첩 KWin 은 바깥 컴포지터의 키맵을 쓰지 않는다).
# 고른 것이 그대로면 건드리지 않는다: /usr/local/bin/deck-keyboard-layout (assets/linux/deck-keyboard-layout.sh)
[ -n "${DECK_KEYBOARD_LAYOUT:-}" ] && /usr/local/bin/deck-keyboard-layout "$DECK_KEYBOARD_LAYOUT"
# 기본 터미널: ghostty (Konsole 은 지움, #209). 패널·시작 메뉴에 고정된 Konsole 아이콘도 ghostty 로
GT=com.mitchellh.ghostty.desktop
if [ -f /usr/share/applications/$GT ]; then
  kwriteconfig6 --file kdeglobals --group General --key TerminalApplication ghostty
  kwriteconfig6 --file kdeglobals --group General --key TerminalService $GT
  sed -i "s#applications:org\.kde\.konsole\.desktop#applications:$GT#g" ~/.config/plasma-org.kde.plasma.desktop-appletsrc 2>/dev/null
fi
# 데스크탑 안 셸의 표시 (#412): deck-herdr 가 붙은 herdr 표시(/run/deck/herdr-target)에 desktop 으로 적는다.
# Deck 의 머신 값·알림 패인 찾기가 데스크탑 ghostty 에서 붙은 머신도 본다 (마지막으로 붙은 것이 이긴다)
export DECK_TERM=desktop
# ghostty 기본값 (#412, /usr/local/share/deck/ghostty.conf: 알림은 폰으로만, ⌘C·⌘V): 사용자 설정 파일은 다시 쓰지 않고 그 파일을 읽는
# `config-file` 한 줄만 더한다. ghostty 는 config-file 로 읽는 파일을 그 설정을 다 읽은 뒤 적용하므로 기본값이 사용자 설정의 같은 키를 이긴다:
# 바꾸려면 그 줄을 지우고 직접 쓴다. 설정 파일이 없으면 만들고, 있으면 한 번만 덧붙인다
# (사용자가 그 줄을 지우면 다시 넣지 않는다: ~/.config/deck/ghostty-included)
GD=/usr/local/share/deck/ghostty.conf GC=~/.config/ghostty
if [ -f $GD ] && [ ! -e ~/.config/deck/ghostty-included ]; then
  mkdir -p $GC ~/.config/deck
  grep -qsF "$GD" $GC/config $GC/config.ghostty || printf '\n# Pocketop 기본값 (#412): 알림은 폰으로만, ⌘C·⌘V. 이 줄이 읽는 값이 이 파일의 같은 키를 이깁니다: 빼거나 바꾸려면 이 줄을 지우세요\nconfig-file = ?%s\n' "$GD" >> $GC/config
  : > ~/.config/deck/ghostty-included
fi
# ⌘V(Meta+V)는 KDE 클립보드 창(Klipper show-on-mouse-pos)이 쥔다: ghostty·다른 프로그램의 붙여넣기로 가게 끈다 (#412).
# 사용자 결정 (12-06, #412 '① 리뷰 뒤 결정'): 늘 끈다. 데스크탑을 띄울 때마다 다시 끄므로 시스템 설정에서 다시 정해도 다음 시작 때 꺼진다
kwriteconfig6 --file kglobalshortcutsrc --group plasmashell --key show-on-mouse-pos "none,Meta+V,Show Clipboard Items at Mouse Position"
# Super(⌘) 하나만 눌렀다 떼면 여는 시작 메뉴 끄기 (#355): 모니터 ⌘E 로 Chrome 을 떠나면 ⌘ 의 누름은 게스트에 가고 E 는 Deck 이 먹어
# 게스트에는 ⌘ 만 눌렸다 떼진 것으로 보인다. 다른 Super 조합 단축키는 그대로
kwriteconfig6 --file kwinrc --group ModifierOnlyShortcuts --key Meta ""
# 마우스 흔들면 커서가 커지는 효과, 핫코너(모서리·가장자리에 대면 개요 화면 등) 끄기 (#209).
# 창을 끌어 가장자리에 놓으면 붙는 창 타일링은 남긴다
kwriteconfig6 --file kwinrc --group Plugins --key shakecursorEnabled false
for e in Top TopRight Right BottomRight Bottom BottomLeft Left TopLeft; do kwriteconfig6 --file kwinrc --group ElectricBorders --key $e None; done
for g in Effect-overview Effect-windowview; do for k in BorderActivate BorderActivateAll BorderActivateClass; do
  kwriteconfig6 --file kwinrc --group $g --key $k 9   # 9 = ElectricNone
done; done
# 앱 토글 단축키 (Raycast 식, #209): Alt+1 브라우저, Alt+T 터미널, Alt+F 파일 관리자, Alt+, 설정. ⌘⌥D 독 자동 숨김 켜기·끄기 (맥처럼, #427).
# 없으면 띄우고, 뒤에 있으면 앞으로, 앞에 있으면 최소화: /usr/local/bin/deck-toggle (assets/linux/deck-toggle.sh)
for t in browser:Alt+1 terminal:Alt+T files:Alt+F 'settings:Alt+,' dock:Meta+Alt+D; do
  n=${t%%:*}
  printf '[Desktop Entry]\nType=Application\nName=Pocketop 토글: %s\nExec=/usr/local/bin/deck-toggle %s\nNoDisplay=true\n' "$n" "$n" > "$A/deck-toggle-$n.desktop"
  kwriteconfig6 --file kglobalshortcutsrc --group services --group "deck-toggle-$n.desktop" --key _launch "${t#*:}"
done
# 바탕 터미널 (#422, 사용자 12-07: ghostty 는 바탕의 창 하나, 탭·분할만): 지킴이 /usr/local/lib/deck/deck-desktop-term 이 띄우고 다시 띄운다.
# 창 모양은 KWin 창 규칙(KWin 이 뜨기 전에 쓴다), 보이기·되돌리기는 KWin 에 늘 떠 있는 스크립트 deck-desktop-term (guest/rootfs/usr/share/kwin/scripts).
# 끄려면 ~/.config/deck/desktop-term-off
DT=/usr/local/lib/deck/deck-desktop-term
if [ -x $DT ]; then
  $DT rules
  kwriteconfig6 --file kwinrc --group Plugins --key deck-desktop-termEnabled true
  mkdir -p ~/.config/autostart
  printf '[Desktop Entry]\nType=Application\nName=Pocketop 바탕 터미널\nExec=%s\nNoDisplay=true\n' $DT > ~/.config/autostart/deck-desktop-term.desktop
  # 독의 터미널 아이콘: ghostty 를 새로 띄우지 않고(새 창이 생긴다) 바탕 터미널을 보인다 = Alt+T 와 같은 deck-toggle terminal.
  # 위 항목을 이름·아이콘이 있는 것으로 다시 쓰고, 독(작업 표시줄)에 고정된 ghostty 를 이 항목으로 바꾼다
  printf '[Desktop Entry]\nType=Application\nName=터미널\nIcon=com.mitchellh.ghostty\nExec=/usr/local/bin/deck-toggle terminal\nNoDisplay=true\n' > "$A/deck-toggle-terminal.desktop"
  sed -i "s#applications:$GT#applications:deck-toggle-terminal.desktop#g" ~/.config/plasma-org.kde.plasma.desktop-appletsrc 2>/dev/null
fi
# 한글: Deck 이 조합하고(Ctrl+Space, 터미널과 같음) KWin 입력기 자리의 deck-ime 가 입력란에 넣는다.
# (중첩 KWin 은 입력기에 키를 넘기지 않아 fcitx5 로는 Chrome 등 Wayland 입력란에 한글이 안 들어갔다)
printf '[Desktop Entry]\nType=Application\nName=Pocketop input method\nName[ko]=Pocketop 입력기\nExec=/usr/local/bin/deck-ime\nNoDisplay=true\nX-KDE-Wayland-VirtualKeyboard=true\n' > /usr/local/share/applications/deck-ime.desktop
kwriteconfig6 --file kwinrc --group Wayland --key InputMethod /usr/local/share/applications/deck-ime.desktop
unset QT_IM_MODULE GTK_IM_MODULE XMODIFIERS
# 맥 배치(#418): 위 메뉴 막대·왼쪽 독은 Plasma 갱신 스크립트 deck-mac-layout.js 가 사용자마다 한 번 만든다 (guest/rootfs, APK 가 맞춤).
# 그 막대의 Deck 상태 위젯(io.github.gjaku1031.pocketop.bar)은 Deck 이 쓴 /run/deck/deck-bar.json 을 QML XMLHttpRequest 로 읽는다: Qt 6 은 이 값이 있어야 file:// 를 읽는다
export QML_XHR_ALLOW_FILE_READ=1
# 막대 바탕은 모니터 상단 바 색 (#421): Plasma 테마 deck (guest/rootfs/usr/share/plasma/desktoptheme/deck) — 위 막대 바탕만 바꾸고
# 독·팝업은 기본(Breeze) 모양, 색은 테마에 둔 Breeze Dark (시스템 색 구성이 밝아도 어둡게).
# 한 번만 바꾼다: 기본(breeze-dark)일 때만, 사용자가 나중에 다른 테마를 고르면 그대로 둔다 (~/.config/deck/panel-theme)
if [ -d /usr/share/plasma/desktoptheme/deck ] && [ ! -e ~/.config/deck/panel-theme ]; then
  case $(kreadconfig6 --file plasmarc --group Theme --key name) in ''|breeze-dark) kwriteconfig6 --file plasmarc --group Theme --key name deck ;; esac
  mkdir -p ~/.config/deck && : > ~/.config/deck/panel-theme
fi
# 배치 스크립트는 패널을 지우고 새로 만든다 (그 패널에 사용자가 넣은 위젯 설정이 다 옮겨지지 않을 수 있다):
# 스크립트마다 아직 돌지 않았으면 지금 패널 설정을 한 번 남겨 둔다 (있으면 덮지 않음). deck-mac-layout.js(#418) → .before-mac-layout,
# deck-mac-layout-2.js(#421) → .before-mac-layout-2, deck-tray-notify.js(#486, 트레이 항목을 알림만으로 덮어씀) → .before-tray-notify
AP=~/.config/plasma-org.kde.plasma.desktop-appletsrc
if [ -f "$AP" ]; then
  done_=$(kreadconfig6 --file plasmashellrc --group Updates --key performed 2>/dev/null)
  case ",$done_," in *'/deck-mac-layout.js,'*) ;; *) cp -n "$AP" "$AP.before-mac-layout" ;; esac
  case ",$done_," in *'/deck-mac-layout-2.js,'*) ;; *) cp -n "$AP" "$AP.before-mac-layout-2" ;; esac
  case ",$done_," in *'/deck-tray-notify.js,'*) ;; *) cp -n "$AP" "$AP.before-tray-notify" ;; esac
fi
# 예전에 데스크탑이 둘 떠서 두 벌로 저장된 독·상단바 칩을 하나로 (pocketop #47). 기기마다 한 번, plasmashell 이 뜨기 전에
/usr/local/bin/deck-layout-dedupe || true
# plasmashell 지킴이(/usr/local/bin/deck-plasmashell-keeper): 세션이 처음 띄운 것이 사라지는 경우가 있어, 없으면 다시 띄운다
mkdir -p ~/.config/autostart
printf '[Desktop Entry]\nType=Application\nName=Pocketop plasmashell keeper\nExec=/usr/local/bin/deck-plasmashell-keeper\nNoDisplay=true\n' > ~/.config/autostart/deck-plasmashell-keeper.desktop
# 클립보드 다리(/usr/local/bin/deck-clip-bridge, #87): 중첩 KWin 은 바깥 Deck 합성기와 클립보드를 잇지 않는다.
# 세션이 뜬 뒤 두 합성기에 data-control 로 붙어 글을 서로 옮기고, KWin 이 끝나면 함께 끝난다
printf '[Desktop Entry]\nType=Application\nName=Pocketop clipboard bridge\nName[ko]=Pocketop 클립보드 다리\nExec=/usr/local/bin/deck-clip-bridge\nNoDisplay=true\n' > ~/.config/autostart/deck-clip-bridge.desktop
# 쓰지 않는 KDE 상주 프로그램 자동 시작·화면 효과 끄기 (#312, 폰 메모리를 Deck 에): guest/rootfs 의 deck-desktop-light
[ -x /usr/local/sbin/deck-desktop-light ] && /usr/local/sbin/deck-desktop-light
# 세션 D-Bus 주소를 $XDG_RUNTIME_DIR/deck-session-bus 에 남긴다: 세션 밖에서 부르는 deck-toggle(⌘E 의 Chrome 앞으로, #355)이
# 이것으로 KWin 에 닿는다. dbus-run-session 이 만든 주소라 그 안에서만 알 수 있다
# shellcheck disable=SC2016  # 안쪽 bash 가 펼친다
exec dbus-run-session -- bash -c 'printf "%s\n" "$DBUS_SESSION_BUS_ADDRESS" > "$XDG_RUNTIME_DIR/deck-session-bus"; exec startplasma-wayland'
