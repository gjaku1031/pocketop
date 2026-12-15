# shellcheck shell=bash
# Pocketop 우분투 데스크탑의 손질 (#25): 맥 배치·상단바·패널 테마·ghostty. 예전에 걸던 앱 토글 단축키는 치운다 (#199). 원본: 저장소 guest/assets/linux/pocketop-desktop-tweaks.sh
# 기본 데스크탑에는 없다 (결정 60). 예전 데스크탑을 쓰던 홈에서만 pocketop-desktop 이 읽어 들인다 (tweaks_wanted). ④ 에서 확장으로 옮길 묶음이다.
# pocketop-desktop 이 KWin·plasmashell 을 띄우기 전에 `.` 으로 읽는다: A(사용자 실행 항목 폴더)는 거기서 온다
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
# ghostty 기본값 (#412, /usr/local/share/pocketop/ghostty.conf: 알림은 폰으로만, ⌘C·⌘V): 사용자 설정 파일은 다시 쓰지 않고 그 파일을 읽는
# `config-file` 한 줄만 더한다. ghostty 는 config-file 로 읽는 파일을 그 설정을 다 읽은 뒤 적용하므로 기본값이 사용자 설정의 같은 키를 이긴다:
# 바꾸려면 그 줄을 지우고 직접 쓴다. 설정 파일이 없으면 만들고, 있으면 한 번만 덧붙인다
# (사용자가 그 줄을 지우면 다시 넣지 않는다: ~/.config/pocketop/ghostty-included)
GD=/usr/local/share/pocketop/ghostty.conf GC=~/.config/ghostty
if [ -f $GD ] && [ ! -e ~/.config/pocketop/ghostty-included ]; then
  mkdir -p $GC ~/.config/pocketop
  grep -qsF "$GD" $GC/config $GC/config.ghostty || printf '\n# Pocketop 기본값 (#412): 알림은 폰으로만, ⌘C·⌘V. 이 줄이 읽는 값이 이 파일의 같은 키를 이깁니다: 빼거나 바꾸려면 이 줄을 지우세요\nconfig-file = ?%s\n' "$GD" >> $GC/config
  : > ~/.config/pocketop/ghostty-included
fi
# ⌘V(Meta+V)는 KDE 클립보드 창(Klipper show-on-mouse-pos)이 쥔다: ghostty·다른 프로그램의 붙여넣기로 가게 끈다 (#412).
# 사용자 결정 (12-06, #412 '① 리뷰 뒤 결정'): 늘 끈다. 데스크탑을 띄울 때마다 다시 끄므로 시스템 설정에서 다시 정해도 다음 시작 때 꺼진다
kwriteconfig6 --file kglobalshortcutsrc --group plasmashell --key show-on-mouse-pos "none,Meta+V,Show Clipboard Items at Mouse Position"
# Super(⌘) 하나만 눌렀다 떼면 여는 시작 메뉴 끄기 (#355): 모니터 ⌘E 로 Chrome 을 떠나면 ⌘ 의 누름은 게스트에 가고 E 는 Pocketop 이 먹어
# 게스트에는 ⌘ 만 눌렸다 떼진 것으로 보인다. 다른 Super 조합 단축키는 그대로
kwriteconfig6 --file kwinrc --group ModifierOnlyShortcuts --key Meta ""
# 마우스 흔들면 커서가 커지는 효과, 핫코너(모서리·가장자리에 대면 개요 화면 등) 끄기 (#209).
# 창을 끌어 가장자리에 놓으면 붙는 창 타일링은 남긴다
kwriteconfig6 --file kwinrc --group Plugins --key shakecursorEnabled false
for e in Top TopRight Right BottomRight Bottom BottomLeft Left TopLeft; do kwriteconfig6 --file kwinrc --group ElectricBorders --key $e None; done
for g in Effect-overview Effect-windowview; do for k in BorderActivate BorderActivateAll BorderActivateClass; do
  kwriteconfig6 --file kwinrc --group $g --key $k 9   # 9 = ElectricNone
done; done
# 앱 토글 단축키(Alt+1 브라우저·Alt+T 터미널·Alt+F 파일·Alt+, 설정 #209, ⌘⌥D 독 #427)는 확장으로 옮겼다 (#199, 사용자 12-15).
# 앱은 단축키를 걸지 않는다: 넷은 런처 확장의 앱 단축키, ⌘⌥D 는 맥 스타일 스타터가 맡는다. 예전에 걸던 것을 치운다.
# KWin(그 안의 kglobalaccel)이 뜨기 전이라 파일만 고치면 된다. 몇 번 돌아도 같다. 터미널 확장이 손질을 알아보던 pocketop-desktop-term 은 앱이 지운다 (guest/assets/retired-files.list)
rm -f "$A"/pocketop-toggle-{browser,terminal,files,settings,dock}.desktop
# kglobalshortcutsrc 의 묶음을 지운다 (shortcuts_drop <묶음 이름의 정규식>). 묶음이 이어져 있어도 되게 awk 로 묶음째 본다.
# 이름이 맞아도 _launch= 가 빈 것만 지우라면 두째 인자에 empty. 링크면 링크 너머의 파일을 고친다
shortcuts_drop() {
  local k=~/.config/kglobalshortcutsrc re="^\\[services\\]\\[$1\\.desktop\\]\$" new
  grep -qsE "$re" "$k" || return 0
  new=$(RE=$re ONLY=${2:-} awk '
    function flush() { if (!(hit && (ENVIRON["ONLY"] != "empty" || body == "_launch="))) printf "%s", buf; buf = ""; body = "" }
    /^\[/ { flush(); hit = $0 ~ ENVIRON["RE"] }
    { buf = buf $0 "\n"; if ($0 != "" && $0 !~ /^\[/) body = body $0 }
    END { flush() }' "$k") || return 0
  [ "$new" = "$(cat "$k")" ] || printf '%s\n' "$new" > "$k"
}
shortcuts_drop 'pocketop-toggle-(browser|terminal|files|settings|dock)'
# 독에 고정된 예전 터미널 항목은 터미널 확장의 것으로, 그 확장이 없으면 ghostty 로. 로그아웃 때 적힌 것도 지운다 (KDE 가 없는 항목을 열려 한다)
AP=~/.config/plasma-org.kde.plasma.desktop-appletsrc
TT=$GT; [ -e "$A/pocketop-terminal.desktop" ] && TT=pocketop-terminal.desktop
! grep -qs 'applications:pocketop-toggle-terminal\.desktop' "$AP" || sed -i --follow-symlinks "s#applications:pocketop-toggle-terminal\\.desktop#applications:$TT#g" "$AP"
! grep -qs '^appId=pocketop-toggle-terminal\.desktop$' ~/.local/state/plasmasessionrestorestaterc || sed -i --follow-symlinks '/^appId=pocketop-toggle-terminal\.desktop$/d' ~/.local/state/plasmasessionrestorestaterc
# 런처가 깔려 있으면 그 넷을 런처의 앱 단축키로 한 번 넘긴다: 이미 있는 키는 그대로, 16개까지 (KeyPairs.MAX).
# keys-chosen 은 런처의 '사람이 고른 값' 표시다: 없으면 런처가 이 넷만 있는 값을 1.1.0 의 기본값으로 보고 비운다 (launcher 의 OLD).
# 런처가 아직 없으면 넘기지 않고 다음에 다시 본다: 나중에 깔면 그때 넘긴다. 넘긴 뒤에 사람이 지운 키는 다시 넣지 않는다 (~/.config/pocketop/toggles-moved)
if [ ! -e ~/.config/pocketop/toggles-moved ] && [ -x /opt/pocketop/bin/launcher ]; then
  LC=~/.config/pocketop/ext/launcher LS=~/.local/state/pocketop/ext/launcher
  mkdir -p "$LC" "$LS" ~/.config/pocketop
  if python3 - "$LC/settings.json" <<'P'
import json, os, sys
f = sys.argv[1]
try:
    v = json.load(open(f, encoding="utf-8"))
except (OSError, ValueError):
    v = {}
if not isinstance(v, dict):
    v = {}
lines = [l for l in (v.get("keys") if isinstance(v.get("keys"), str) else "").split("\n") if l]
have = {l.rsplit("=", 1)[0] for l in lines}
for pair in ("Alt+1=browser", "Alt+T=terminal", "Alt+F=files", "Alt+,=settings"):
    if pair.rsplit("=", 1)[0] not in have and len(lines) < 16:
        lines.append(pair)
v["keys"] = "\n".join(lines)
with open(f + ".new", "w", encoding="utf-8") as o:
    o.write(json.dumps(v) + "\n")
os.replace(f + ".new", f)
P
  then
    : > "$LS/keys-chosen"
    # 같은 키를 손질과 런처가 함께 쥐던 때 KDE 가 런처의 항목을 빈 키로 굳혀 둔 기록 (#200): 남으면 런처가 키를 적어도 KDE 는 빈 키를 쓴다
    shortcuts_drop 'pocketop-launcher-key-[0-9]+' empty
    : > ~/.config/pocketop/toggles-moved
  fi
fi
# 맥 배치(#418): 위 메뉴 막대·왼쪽 독은 Plasma 갱신 스크립트 pocketop-mac-layout.js 가 사용자마다 한 번 만든다 (guest/rootfs, APK 가 맞춤).
# 막대 바탕은 모니터 상단 바 색 (#421): Plasma 테마 pocketop (guest/rootfs/usr/share/plasma/desktoptheme/pocketop) — 위 막대 바탕만 바꾸고
# 독·팝업은 기본(Breeze) 모양, 색은 테마에 둔 Breeze Dark (시스템 색 구성이 밝아도 어둡게).
# 한 번만 바꾼다: 기본(breeze-dark)일 때만, 사용자가 나중에 다른 테마를 고르면 그대로 둔다 (~/.config/pocketop/panel-theme)
if [ -d /usr/share/plasma/desktoptheme/pocketop ] && [ ! -e ~/.config/pocketop/panel-theme ]; then
  case $(kreadconfig6 --file plasmarc --group Theme --key name) in ''|breeze-dark) kwriteconfig6 --file plasmarc --group Theme --key name pocketop ;; esac
  mkdir -p ~/.config/pocketop && : > ~/.config/pocketop/panel-theme
fi
# 배치 스크립트는 패널을 지우고 새로 만든다 (그 패널에 사용자가 넣은 위젯 설정이 다 옮겨지지 않을 수 있다):
# 스크립트마다 아직 돌지 않았으면 지금 패널 설정을 한 번 남겨 둔다 (있으면 덮지 않음). pocketop-mac-layout.js(#418) → .before-mac-layout,
# pocketop-mac-layout-2.js(#421) → .before-mac-layout-2, pocketop-tray-notify.js(#486, 트레이 항목을 알림만으로 덮어씀) → .before-tray-notify
if [ -f "$AP" ]; then
  done_=$(kreadconfig6 --file plasmashellrc --group Updates --key performed 2>/dev/null)
  case ",$done_," in *'/pocketop-mac-layout.js,'*) ;; *) cp -n "$AP" "$AP.before-mac-layout" ;; esac
  case ",$done_," in *'/pocketop-mac-layout-2.js,'*) ;; *) cp -n "$AP" "$AP.before-mac-layout-2" ;; esac
  case ",$done_," in *'/pocketop-tray-notify.js,'*) ;; *) cp -n "$AP" "$AP.before-tray-notify" ;; esac
fi
# 예전에 데스크탑이 둘 떠서 두 벌로 저장된 독·상단바 칩을 하나로 (pocketop #47). 기기마다 한 번, plasmashell 이 뜨기 전에
/usr/local/bin/pocketop-layout-dedupe || true
