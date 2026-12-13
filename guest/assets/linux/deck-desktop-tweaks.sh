# shellcheck shell=bash
# Deck 우분투 데스크탑의 손질 (#25): 맥 배치·상단바·패널 테마·ghostty·바탕 터미널·앱 토글 단축키. 원본: 저장소 guest/assets/linux/deck-desktop-tweaks.sh
# 기본 데스크탑에는 없다 (결정 60). 예전 데스크탑을 쓰던 홈에서만 deck-desktop 이 읽어 들인다 (tweaks_wanted). ④ 에서 확장으로 옮길 묶음이다.
# deck-desktop 이 KWin·plasmashell 을 띄우기 전에 `.` 으로 읽는다: A(사용자 실행 항목 폴더)는 거기서 온다
A=${A:-$HOME/.local/share/applications}
# 기본 브라우저는 Chrome (깔았을 때)
[ -x /opt/google/chrome/google-chrome ] && xdg-settings set default-web-browser google-chrome.desktop 2>/dev/null
# 기본 터미널: ghostty (Konsole 은 지움, #209). 패널·시작 메뉴에 고정된 Konsole 아이콘도 ghostty 로
GT=com.mitchellh.ghostty.desktop
if [ -f /usr/share/applications/$GT ]; then
  kwriteconfig6 --file kdeglobals --group General --key TerminalApplication ghostty
  kwriteconfig6 --file kdeglobals --group General --key TerminalService $GT
  sed -i "s#applications:org\.kde\.konsole\.desktop#applications:$GT#g" ~/.config/plasma-org.kde.plasma.desktop-appletsrc 2>/dev/null
fi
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
# 바탕에 깔지 않고 보통 창으로 쓰려면 ~/.config/deck/desktop-term-off 를 만든다 (pocketop #151): 떠 있는 것을 닫은 뒤부터 deck-toggle 이 연다
DT=/usr/local/lib/deck/deck-desktop-term
if [ -x $DT ] && command -v ghostty >/dev/null; then
  $DT rules
  kwriteconfig6 --file kwinrc --group Plugins --key deck-desktop-termEnabled true
  mkdir -p ~/.config/autostart
  printf '[Desktop Entry]\nType=Application\nName=Pocketop 바탕 터미널\nExec=%s\nNoDisplay=true\n' $DT > ~/.config/autostart/deck-desktop-term.desktop
  # 독의 터미널 아이콘: ghostty 를 새로 띄우지 않고(새 창이 생긴다) 바탕 터미널을 보인다 = Alt+T 와 같은 deck-toggle terminal.
  # StartupWMClass 는 보통 창의 이름이다 (deck-toggle 의 TERM_CLASS): 창이 독의 이 아이콘에 붙는다.
  # 위 항목을 이름·아이콘이 있는 것으로 다시 쓰고, 독(작업 표시줄)에 고정된 ghostty 를 이 항목으로 바꾼다
  printf '[Desktop Entry]\nType=Application\nName=터미널\nIcon=com.mitchellh.ghostty\nExec=/usr/local/bin/deck-toggle terminal\nStartupWMClass=pocketop.ghostty\nNoDisplay=true\n' > "$A/deck-toggle-terminal.desktop"
  sed -i "s#applications:$GT#applications:deck-toggle-terminal.desktop#g" ~/.config/plasma-org.kde.plasma.desktop-appletsrc 2>/dev/null
fi
# 맥 배치(#418): 위 메뉴 막대·왼쪽 독은 Plasma 갱신 스크립트 deck-mac-layout.js 가 사용자마다 한 번 만든다 (guest/rootfs, APK 가 맞춤).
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
