#!/bin/bash
# Pocketop 앱 토글 (#209). 원본: 저장소 guest/assets/linux/pocketop-toggle.sh (앱이 켤 때마다 덮어씀). 앱(browser front)이 부른다. 손질이 걸던 Alt+1/T/F/,·⌘⌥D 단축키는 확장으로 옮겼다가 0.6.0 에 확장과 함께 없앴다 (#199, ADR-0069)
# usage: pocketop-toggle browser|terminal|files|settings [front] | dock
#   dock: 왼쪽 독의 자동 숨김을 켜고 끈다 (⌘⌥D, 맥처럼, #427)
#   front: 토글하지 않고 늘 앞으로 + 최대화 (게스트가 연 주소를 보일 때 앱이 데스크탑 밖에서 부른다, #355)
#   browser: KDE 의 기본 브라우저 (#25). 띄우는 것은 pocketop-browser
#   terminal: ghostty 의 보통 창 (Alt+T·독의 터미널 아이콘). 바탕에 깔던 것은 없앴다 (#188)
# 데스크탑 밖(Pocketop)에서 부르면 세션 D-Bus 주소가 없다: pocketop-desktop 이 남긴 것을 쓴다
if [ -z "$DBUS_SESSION_BUS_ADDRESS" ] && [ -r "${XDG_RUNTIME_DIR:-/run/pocketop}/pocketop-session-bus" ]; then
  DBUS_SESSION_BUS_ADDRESS=$(cat "${XDG_RUNTIME_DIR:-/run/pocketop}/pocketop-session-bus"); export DBUS_SESSION_BUS_ADDRESS
fi
if [ "$1" = dock ]; then
  # 독 = 왼쪽 패널 (#418 pocketop-mac-layout.js). 자동 숨김 ↔ 늘 보임
  gdbus call --session --dest org.kde.plasmashell --object-path /PlasmaShell --method org.kde.PlasmaShell.evaluateScript \
    'panels().forEach(function (p) { if (p.location == "left") p.hiding = (p.hiding == "autohide") ? "none" : "autohide" })' >/dev/null
  exit
fi
RUN=${XDG_RUNTIME_DIR:-/run/pocketop}
# 옆에 있는 것: 지금 판은 /usr/local/bin, avf 판은 /run/pocketop/bin
BROWSER_CMD=$(dirname -- "$0")/pocketop-browser
# 터미널 창의 이름(app id)
TERM_CLASS=pocketop.ghostty TERM_LOCK=$RUN/pocketop-term-window.lock
case $1 in
  browser)
    # xdg-mime 은 KDE 의 설정 파일까지 봐야 답이 맞다: 앱이 부를 때는 이 표시가 없다
    APP=$(XDG_CURRENT_DESKTOP=KDE KDE_SESSION_VERSION=6 xdg-mime query default x-scheme-handler/https 2>/dev/null); APP=${APP%.desktop}
    # 기본 브라우저가 없으면 창을 찾을 것도 없다: pocketop-browser 가 까닭을 말하고 끝난다
    [ -n "$APP" ] || exec "$BROWSER_CMD"
    Q=${APP##*.}; Q=${Q#google-}; CMD=("$BROWSER_CMD") ;;
  terminal)
    if command -v ghostty >/dev/null; then
      # 시작 메뉴에서 연 ghostty 도 터미널이다. flock -o: 잠금은 flock 만 쥔다 (터미널 안에서 뒤로 간 tmux 서버가 물려받으면 풀리지 않는다)
      # ⌘N 은 새 창, ⌘K 는 무시 (ghostty 기본은 'k' 로 찍힌다, #439)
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
  # front: 막 연 브라우저(주소를 넘긴 pocketop-browser)의 창이 아직 안 떴을 수 있다. 프로세스가 있으면 또 띄우지 않고(새 창이 하나 더 열린다) 창을 기다린다
  # 2초 안에 안 뜨면 창을 다 닫고 프로세스만 남은 것이니 띄운다 (12-05 리뷰)
  if [ -n "$FRONT" ] && pgrep "$Q" >/dev/null; then
    for _ in $(seq 8); do sleep 0.25; has_window && break; done
  fi
  if [ -z "$FRONT" ] || ! has_window; then setsid "${CMD[@]}" >/dev/null 2>&1 < /dev/null & fi
  [ -z "$FRONT" ] && exit 0
  for _ in $(seq 40); do sleep 0.25; has_window && break; done
  has_window || { echo "pocketop-toggle: $1 창이 뜨지 않음" >&2; exit 1; }
fi
JS=$(mktemp /tmp/pocketop-toggle.XXXXXX.js); N=pocketop-toggle-$$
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
