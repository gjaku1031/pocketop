#!/bin/bash
# 떠 있는 KWin 과 KDE 에 알린다. 다음에 데스크탑이 뜰 때는 KWin 이 스크립트를 스스로 찾는다 (metadata.json 의 EnabledByDefault).
# 스크립트를 바로 띄운다: KWin 에 설정을 다시 읽으라고만 하면(reconfigure) 새 스크립트가 뜨지 않는 때가 있다.
[ "$POCKETOP_DESKTOP_UP" = 1 ] || exit 0
name=pocketop-desktop-terminal main=$HOME/.local/share/kwin/scripts/pocketop-desktop-terminal/contents/code/main.js
kwin() { timeout 10 qdbus6 org.kde.KWin "$@" 2>/dev/null; }
kwin /Scripting org.kde.kwin.Scripting.unloadScript $name > /dev/null
# 앱의 옛 손질이 있으면 이 단축키는 그쪽 KWin 스크립트의 것이다: 풀면 Alt+T 가 듣지 않는다
if { [ "$POCKETOP_ACTION" = uninstall ] || [ "${POCKETOP_ROLLBACK:-}" = 1 ]; } && [ ! -e "$HOME/.local/share/applications/deck-toggle-terminal.desktop" ]; then
  timeout 10 qdbus6 org.kde.kglobalaccel /kglobalaccel org.kde.KGlobalAccel.unregister kwin DeckDesktopTerm > /dev/null 2>&1
fi
if [ -e "$main" ]; then
  # 내린 것이 정말 없어질 때까지: 남아 있으면 같은 이름으로 다시 띄우지 못한다
  for _ in $(seq 20); do [ "$(kwin /Scripting org.kde.kwin.Scripting.isScriptLoaded $name)" = true ] || break; sleep 0.1; done
  id=$(kwin /Scripting org.kde.kwin.Scripting.loadScript "$main" $name)
  kwin "/Scripting/Script$id" org.kde.kwin.Script.run > /dev/null
fi
# 1.1.0 까지 쥐던 Alt+T 와 ⌘V 를 풀고 되돌린다. 설정이 바뀐 것이 아니라 올릴 때의 일이라 여기서 한다 (startup 은 다시 돌지 않는다)
if [ "$POCKETOP_ACTION" != uninstall ] && [ "${POCKETOP_ROLLBACK:-}" != 1 ]; then bin/desktop-terminal settle; fi
# 앱 목록은 세션의 환경으로 만들어야 KDE 의 메뉴를 찾는다 (앱이 남긴 파일). 단축키도 이때 등록되고 풀린다
session=${XDG_RUNTIME_DIR:-/run/deck}/deck-session-env
bash -c '[ -r "$1" ] && . "$1"; exec kbuildsycoca6' sh "$session" > /dev/null 2>&1
exit 0
