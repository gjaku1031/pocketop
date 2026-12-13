#!/bin/bash
# Deck 앱 토글 (#209). 원본: 저장소 guest/assets/linux/deck-toggle.sh (앱이 켤 때마다 덮어씀). 손질을 켠 데스크탑의 Alt+1/T/F/, 단축키와 앱(browser front)이 부른다
# usage: deck-toggle browser|terminal|files|settings [front] | dock
#   dock: 왼쪽 독의 자동 숨김을 켜고 끈다 (⌘⌥D, 맥처럼, #427)
#   front: 토글하지 않고 늘 앞으로 + 최대화 (게스트가 연 주소를 보일 때 앱이 데스크탑 밖에서 부른다, #355)
#   browser: KDE 의 기본 브라우저 (#25). 띄우는 것은 deck-browser
#   terminal: ghostty (Alt+T·독의 터미널 아이콘). 두 가지다 (pocketop #151):
#     바탕에 깔기 (#422): 다른 창을 내리고 바탕 터미널을 보인다, 한 번 더면 내린 창을 되돌린다. terminal front = 늘 보이기만
#     보통 창 (~/.config/deck/desktop-term-off 가 있으면): 브라우저·파일과 같다. 없으면 열고, 뒤에 있으면 앞으로, 앞에 있으면 내린다
#     바꿔도 떠 있는 터미널은 그대로다: 그것이 닫힐 때까지는 그것의 방식으로 움직인다
# 데스크탑 밖(Deck)에서 부르면 세션 D-Bus 주소가 없다: deck-desktop 이 남긴 것을 쓴다
if [ -z "$DBUS_SESSION_BUS_ADDRESS" ] && [ -r "${XDG_RUNTIME_DIR:-/run/deck}/deck-session-bus" ]; then
  DBUS_SESSION_BUS_ADDRESS=$(cat "${XDG_RUNTIME_DIR:-/run/deck}/deck-session-bus"); export DBUS_SESSION_BUS_ADDRESS
fi
if [ "$1" = dock ]; then
  # 독 = 왼쪽 패널 (#418 deck-mac-layout.js). 자동 숨김 ↔ 늘 보임
  gdbus call --session --dest org.kde.plasmashell --object-path /PlasmaShell --method org.kde.PlasmaShell.evaluateScript \
    'panels().forEach(function (p) { if (p.location == "left") p.hiding = (p.hiding == "autohide") ? "none" : "autohide" })' >/dev/null
  exit
fi
RUN=${XDG_RUNTIME_DIR:-/run/deck}
# 보통 창의 이름(app id). 바탕 터미널의 deck.desktop-term 과 달라야 KWin 의 창 규칙과 스크립트가 손대지 않는다. 독의 항목(deck-desktop-tweaks)의 StartupWMClass 와 같다
TERM_CLASS=pocketop.ghostty TERM_LOCK=$RUN/deck-term-window.lock
term_open() { flock -n "$TERM_LOCK" true 2>/dev/null; [ $? = 1 ]; }   # 보통 창의 ghostty 가 떠 있나 (막 띄워 창이 아직 없는 때도)
desk_open() { local p; p=$(cat "$RUN/deck-desktop-term.pid" 2>/dev/null) && [[ $p =~ ^[0-9]+$ ]] && tr '\0' ' ' < "/proc/$p/cmdline" 2>/dev/null | grep -q -- '--class=deck.desktop-term '; }   # 지킴이의 alive 와 같다
if [ "$1" = terminal ] && command -v ghostty >/dev/null && { desk_open || { [ ! -e ~/.config/deck/desktop-term-off ] && ! term_open; }; }; then
  # 창은 늘 하나라 띄우지 않는다: 지킴이가 띄운다. 멈춘 지킴이(1분 안에 3번 끝남)는 여기서 다시 깨운다 (하나만 돌고, 끔 파일이 있으면 곧 끝남)
  setsid /usr/local/lib/deck/deck-desktop-term >/dev/null 2>&1 < /dev/null &
  # 내린 창 목록은 KWin 에 늘 떠 있는 스크립트 deck-desktop-term 이 쥔다: 그 단축키(키 없음)를 부른다
  name=DeckDesktopTerm; [ "$2" = front ] && name=DeckDesktopTermFront
  exec gdbus call --session --dest org.kde.kglobalaccel --object-path /component/kwin \
    --method org.kde.kglobalaccel.Component.invokeShortcut "$name" default >/dev/null
fi
case $1 in
  browser)
    # xdg-mime 은 KDE 의 설정 파일까지 봐야 답이 맞다: 앱이 부를 때는 이 표시가 없다
    APP=$(XDG_CURRENT_DESKTOP=KDE KDE_SESSION_VERSION=6 xdg-mime query default x-scheme-handler/https 2>/dev/null); APP=${APP%.desktop}; APP=${APP:-firefox}
    Q=${APP##*.}; Q=${Q#google-}; CMD=(/usr/local/bin/deck-browser) ;;
  terminal)
    if command -v ghostty >/dev/null; then
      # 시작 메뉴에서 연 ghostty 도 터미널이다. flock -o: 잠금은 flock 만 쥔다 (터미널 안에서 뒤로 간 tmux 서버가 물려받으면 풀리지 않는다)
      # ⌘N 은 새 창, ⌘K 는 무시 (ghostty 기본은 'k' 로 찍힌다, #439)
      export DECK_TERM=desktop
      APP="com.mitchellh.ghostty|$TERM_CLASS" Q=ghostty
      CMD=(flock -n -o "$TERM_LOCK" ghostty "--class=$TERM_CLASS" --gtk-single-instance=false --quit-after-last-window-closed=true
        --working-directory=home --keybind=super+n=new_window --keybind=super+k=ignore)
    else APP=org.kde.konsole Q=konsole CMD=(konsole); fi ;;
  files)    APP=org.kde.dolphin        Q=dolphin         CMD=(dolphin) ;;
  settings) APP=systemsettings         Q=systemsettings  CMD=(systemsettings) ;;
  *) echo "usage: $0 browser|terminal|files|settings [front] | dock" >&2; exit 2 ;;
esac
FRONT=; [ "$2" = front ] && FRONT=1
# 창이 있는지는 프로세스가 아니라 KWin 창 목록으로 본다 (Chrome 은 창이 없어도 보조 프로세스가 남는다).
# KWin 창 검색(/WindowsRunner, 제목·클래스 일부 일치)으로 후보를 받고 getWindowInfo 로 정확히 거른다
kw() { gdbus call --session --dest org.kde.KWin "$@"; }
has_window() {
  local u
  for u in $(kw --object-path /WindowsRunner --method org.kde.krunner1.Match "$Q" | grep -o "'0_{[^}]*}'" | tr -d "'" | sed 's/^0_//'); do
    kw --object-path /KWin --method org.kde.KWin.getWindowInfo "$u" | grep -qiE "'(desktopFile|resourceClass)': <'($APP)'>" && return 0
  done
  return 1
}
if ! has_window; then
  # front: 막 연 브라우저(주소를 넘긴 deck-browser)의 창이 아직 안 떴을 수 있다. 프로세스가 있으면 또 띄우지 않고(새 창이 하나 더 열린다) 창을 기다린다
  # 2초 안에 안 뜨면 창을 다 닫고 프로세스만 남은 것이니 띄운다 (12-05 리뷰)
  if [ -n "$FRONT" ] && pgrep "$Q" >/dev/null; then
    for _ in $(seq 8); do sleep 0.25; has_window && break; done
  fi
  if [ -z "$FRONT" ] || ! has_window; then setsid "${CMD[@]}" >/dev/null 2>&1 < /dev/null & fi
  [ -z "$FRONT" ] && exit 0
  for _ in $(seq 40); do sleep 0.25; has_window && break; done
  has_window || { echo "deck-toggle: $1 창이 뜨지 않음" >&2; exit 1; }
fi
JS=$(mktemp /tmp/deck-toggle.XXXXXX.js); N=deck-toggle-$$
cat > "$JS" <<J
(function () {
  const apps = "$APP".toLowerCase().split("|"), front = "$FRONT" === "1";
  const ws = workspace.stackingOrder.filter(w => w.normalWindow && !w.skipTaskbar &&
    (apps.includes((w.desktopFileName || "").toLowerCase()) || apps.includes((w.resourceClass || "").toLowerCase())));
  if (!ws.length) return;
  const top = ws[ws.length - 1], act = workspace.activeWindow;
  if (!front && act && ws.indexOf(act) >= 0 && !act.minimized) { ws.forEach(w => { w.minimized = true; }); return; }
  ws.forEach(w => { w.minimized = false; });
  workspace.activeWindow = top;
  // front: 보통 창(탭바·주소줄)을 화면 전체로 (전체화면 F11 은 아니다)
  if (front && top.maximizable) top.setMaximize(true, true);
})();
J
ID=$(kw --object-path /Scripting --method org.kde.kwin.Scripting.loadScript "$JS" "$N" | tr -dc 0-9)
kw --object-path "/Scripting/Script$ID" --method org.kde.kwin.Script.run >/dev/null
kw --object-path /Scripting --method org.kde.kwin.Scripting.unloadScript "$N" >/dev/null
rm -f "$JS"
