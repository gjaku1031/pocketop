#!/bin/bash
# 스타터의 앱 단축키 (bin/starter 가 부른다). 검색창은 앱이 그린다 (manifest 의 search-box).
# usage: launcher.sh open <앱>  앱을 연다. 떠 있으면 앞으로, 앞에 있으면 내린다. 띄운 창이 뜨기 전의 누름은 버린다. 앱은 실행 항목의 id 나 browser·terminal·files·settings
#        launcher.sh keys       설정의 짝대로 단축키를 맞춘다 (설정의 apply, 데스크탑이 뜰 때)
#        launcher.sh entries    실행 항목만 쓴다 (install)
# 실행 항목의 이름(pocketop-launcher-key-<n>.desktop)은 확장 launcher 때의 것 그대로다: KDE 는 단축키를 파일 이름으로 기억해,
# 이름이 바뀌면 launcher 에서 갈아탄 데스크탑의 키가 빈 키로 굳는다 (#200)
set -uo pipefail
APPS=$HOME/.local/share/applications
RUN=${XDG_RUNTIME_DIR:-/run/pocketop}
FREED=$POCKETOP_EXT_STATE/keys-freed     # 실행 항목에서 키를 뺐는데 KDE 가 아직 모르는 파일들
BUSY_TOLD=$POCKETOP_EXT_STATE/keys-busy-told   # 다른 것이 쥐어 걸지 않았다고 마지막으로 알린 키들
FILES=16   # manifest 의 files 에 적은 실행 항목의 수

if [ -z "${DBUS_SESSION_BUS_ADDRESS:-}" ] && [ -r "$RUN/pocketop-session-bus" ]; then
  DBUS_SESSION_BUS_ADDRESS=$(cat "$RUN/pocketop-session-bus"); export DBUS_SESSION_BUS_ADDRESS
fi
bus() { local to=$1 path=$2; shift 2; timeout 10 gdbus call --session --dest "$to" --object-path "$path" --method "$@"; }
kwin() { bus org.kde.KWin "$@"; }

# 짝들, 한 줄에 <키>=<앱> (앱이 꼴을 보고 settings.json 에 쓴다). apply 로 불렸으면 새 값이 환경에 온다
stored() {
  if [ "${POCKETOP_SETTING:-}" = keys ]; then printf '%s\n' "$POCKETOP_VALUE"; return; fi
  python3 -c '
import json, os, sys
try: v = json.load(open(os.environ["POCKETOP_EXT_CONFIG"] + "/settings.json")).get("keys")
except (OSError, ValueError, AttributeError): v = None
print(v if isinstance(v, str) else "")'
}

# KDE 가 읽는 키의 이름. KDE 는 쉼표로 키를 나눈다
kde_key() {
  local mods=${1%"${1##*+}"} key=${1##*+}
  case $key in Enter) key=Return ;; PageUp) key=PgUp ;; PageDown) key=PgDown ;; Insert) key=Ins ;; Delete) key=Del ;; ,) key='\,' ;; esac
  printf '%s%s' "$mods" "$key"
}

# kglobalaccel 이 쓰는 키의 번호 (Qt 의 수정키 비트 + 키). 키 이름은 규격의 keys 의 것
qt_key() {
  local mods=+${1%"${1##*+}"} key=${1##*+} n=0
  case $mods in *+Shift+*) n=$((n | 0x02000000)) ;; esac
  case $mods in *+Ctrl+*) n=$((n | 0x04000000)) ;; esac
  case $mods in *+Alt+*) n=$((n | 0x08000000)) ;; esac
  case $mods in *+Meta+*) n=$((n | 0x10000000)) ;; esac
  case $key in
    Esc) key=0x01000000 ;; Tab) key=0x01000001 ;; Backspace) key=0x01000003 ;; Enter) key=0x01000004 ;;
    Insert) key=0x01000006 ;; Delete) key=0x01000007 ;; Print) key=0x01000009 ;; Home) key=0x01000010 ;; End) key=0x01000011 ;;
    Left) key=0x01000012 ;; Up) key=0x01000013 ;; Right) key=0x01000014 ;; Down) key=0x01000015 ;;
    PageUp) key=0x01000016 ;; PageDown) key=0x01000017 ;; Space) key=0x20 ;;
    F[1-9]|F1[0-2]) key=$((0x01000030 + ${key#F} - 1)) ;;
    ?) key=$(printf '%d' "'$key") ;;
    *) return 1 ;;
  esac
  echo $((n | key))
}

# 지금 그 키를 쥔 항목들 (kglobalaccel 의 component 이름), 한 줄에 하나.
# 시스템 설정에서 직접 건 단축키는 실행 항목에 없고 kglobalshortcutsrc 에만 있어 KDE 에 물어야 안다.
# 키 묶음(QKeySequence)은 늘 네 칸으로 보낸다: 칸이 모자라면 KWin 안의 kglobalaccel 이 풀다가 KWin 째 죽는다 (#200, Plasma 6.6)
holders() {
  local code
  code=$(qt_key "$1") || return 0
  bus org.kde.kglobalaccel /kglobalaccel org.kde.KGlobalAccel.globalShortcutsByKey "([$code, 0, 0, 0],)" "(0,)" 2> /dev/null | python3 -c '
import ast, re, sys
try: found = ast.literal_eval(re.sub(r"@[a-z(){}]+ ", "", sys.stdin.read()))[0]
except (SyntaxError, ValueError, IndexError): found = []
for info in found: print(info[2])'
}

# 다른 것이 이미 쥔 키인가: 앱의 옛 손질(Alt+1·T·F·,), 다른 확장, 시스템 설정에서 건 단축키. 같은 키를 둘이 쥐면 나중 것이 빈 키로 굳는다.
# taken <키> <놓을 자리의 번호>: 그 자리의 항목이 쥔 것은 제 것이다
taken() {
  case $1 in Alt+1|Alt+T|Alt+F|Alt+,) [ -e "$APPS/pocketop-toggle-browser.desktop" ] && return 0 ;; esac
  grep -lFx "X-KDE-Shortcuts=$(kde_key "$1")" "$APPS"/*.desktop 2>/dev/null | grep -qv '/pocketop-launcher-key-[0-9]*\.desktop$' && return 0
  [ "${POCKETOP_DESKTOP_UP:-0}" = 1 ] || return 1
  holders "$1" | grep -qvFx "pocketop-launcher-key-$2.desktop"
}

# KDE 가 기억한 자리: kglobalshortcutsrc 에 그 항목의 _launch 가 있다. KDE 는 실행 항목의 X-KDE-Shortcuts 보다 이 값을 믿는다.
# empty 를 주면 값이 빈 것(빈 키로 굳은 것)만
remembered() {
  awk -v only="${1:-}" '
    /^\[/ { n = ""; if ($0 ~ /^\[services\]\[pocketop-launcher-key-[0-9]+\.desktop\]$/) { n = $0; gsub(/[^0-9]/, "", n) }; next }
    n != "" && /^_launch=/ { v = substr($0, 9); if (only == "" || v == "" || v == "none") print n }' "$HOME/.config/kglobalshortcutsrc" 2> /dev/null
}

# 키를 적었는데 kglobalaccel 이 그 항목의 키를 0 으로 답하는 자리. kglobalshortcutsrc 에 아직 쓰지 않았어도 안다
frozen() {
  local n f got comps
  [ "${POCKETOP_DESKTOP_UP:-0}" = 1 ] || return 0
  comps=$(bus org.kde.kglobalaccel /kglobalaccel org.kde.KGlobalAccel.allComponents 2> /dev/null) || return 0
  for ((n = 1; n <= FILES; n++)); do
    f=pocketop-launcher-key-$n.desktop
    grep -qs '^X-KDE-Shortcuts=' "$APPS/$f" || continue
    # 등록되지 않은 항목도 빈 목록으로 답한다: 등록된 것만 본다
    [[ $comps == *"/component/${f//[-.]/_}'"* ]] || continue
    got=$(bus org.kde.kglobalaccel /kglobalaccel org.kde.KGlobalAccel.shortcutKeys "['$f', '_launch', '', '']" 2> /dev/null) || continue
    [[ $got =~ [1-9] ]] || echo "$n"
  done
}

# 짝마다 실행 항목 하나. 같은 키는 늘 같은 파일에 둔다: KDE 는 단축키를 파일 이름으로 기억해, 키가 파일을 옮겨 다니면 빈 키로 굳는다.
# 다만 이미 빈 키로 굳은 자리의 키는 KDE 가 기억하지 않은 자리로 옮긴다: 그 자리에서는 키를 다시 적어도 기억된 빈 값이 이긴다.
# 굳은 키는 아무것도 쥐지 않으니 옮겨도 겹치지 않는다 (#200). 새 키도 KDE 가 기억한 자리는 남는 것이 없을 때만 쓴다.
# 남는 파일은 키 없이 둔다. 바뀐 것이 있으면 0, 쥐고 있던 키를 잃은 항목은 $FREED 에. 다른 것이 쥐어 걸지 않은 키는 $BUSY 에
entries() {
  local n line key app file old pick changed=1
  local -A wanted=() at=() stuck=() kept=()
  local -a order=()
  BUSY=()
  mkdir -p "$APPS" "$POCKETOP_EXT_STATE"
  for n in $(remembered empty) $(frozen); do stuck[$n]=1; done
  for n in $(remembered); do kept[$n]=1; done
  while IFS= read -r line; do
    key=${line%=*} app=${line##*=}
    if [ -z "$key" ] || [ -z "$app" ] || [ -n "${wanted[$key]:-}" ]; then continue; fi
    wanted[$key]=$app; order+=("$key")
  done < <(stored)
  for ((n = 1; n <= FILES; n++)); do
    key=$(sed -n 's/^X-Pocketop-Key=//p' "$APPS/pocketop-launcher-key-$n.desktop" 2>/dev/null)
    if [ -n "$key" ] && [ -n "${wanted[$key]:-}" ] && [ -z "${stuck[$n]:-}" ]; then at[$n]=$key; wanted[$key]+=" placed"; fi
  done
  for key in ${order[@]+"${order[@]}"}; do
    case ${wanted[$key]} in *" placed") continue ;; esac
    pick=''
    for ((n = 1; n <= FILES; n++)); do
      [ -z "${at[$n]:-}" ] || continue
      [ -n "$pick" ] || pick=$n
      if [ -z "${stuck[$n]:-}${kept[$n]:-}" ]; then pick=$n; break; fi
    done
    [ -n "$pick" ] || break
    at[$pick]=$key
  done
  for ((n = 1; n <= FILES; n++)); do
    file=$APPS/pocketop-launcher-key-$n.desktop key=${at[$n]:-}
    {
      printf '[Desktop Entry]\nType=Application\nNoDisplay=true\n'
      if [ -z "$key" ]; then printf 'Name=Free key\nName[ko]=빈 키\nExec=true\n'
      else
        printf 'Name=Open with %s\nName[ko]=%s 로 열기\nExec=/opt/pocketop/bin/starter open %s\nX-Pocketop-Key=%s\n' "$key" "$key" "${wanted[$key]% placed}" "$key"
        if taken "$key" "$n"; then BUSY+=("$key"); else printf 'X-KDE-Shortcuts=%s\n' "$(kde_key "$key")"; fi
      fi
    } > "$file.new"
    if cmp -s "$file.new" "$file"; then rm "$file.new"; continue; fi
    old=$(grep -s '^X-KDE-Shortcuts=' "$file")
    if [ -n "$old" ] && ! grep -qFx "$old" "$file.new"; then echo "$file" >> "$FREED"; fi
    mv "$file.new" "$file"; changed=0
  done
  return $changed
}

# 앱 목록은 세션의 환경으로 만들어야 KDE 의 메뉴를 찾는다 (앱이 남긴 파일). 단축키도 이때 등록되고 풀린다
sycoca() { bash -c '[ -r "$1" ] && . "$1"; exec kbuildsycoca6' sh "$RUN/pocketop-session-env" > /dev/null 2>&1; }

# 다른 것이 쥐어 걸지 않은 키를 알린다. 사람이 짝을 저장했을 때와, 그런 키가 바뀌었을 때 (데스크탑이 뜰 때마다 같은 말을 하지 않는다)
tell_busy() {
  local list said
  printf -v list '%s, ' ${BUSY[@]+"${BUSY[@]}"}; list=${list%, }
  if [ -z "$list" ]; then rm -f "$BUSY_TOLD"; return 0; fi
  if [ "${POCKETOP_SETTING:-}" != keys ] && [ "$(cat "$BUSY_TOLD" 2> /dev/null)" = "$list" ]; then return 0; fi
  case ${LANG:-} in
    ko*) said="다른 단축키가 쓰는 키라 걸지 않았어요: $list. 시스템 설정 › 단축키에서 그쪽을 지우면 다음에 저장하거나 데스크탑을 켤 때 걸려요" ;;
    *) said="Not set because another shortcut already uses it: $list. Remove that one in System Settings › Shortcuts, and it's set the next time you save or start the desktop" ;;
  esac
  # 앱에 닿지 못했으면 다음에 다시 알린다
  if pocketop-ext notify --tag keys-busy "$said"; then printf '%s\n' "$list" > "$BUSY_TOLD"; fi
}

keys() {
  local changed='' f name
  local -a freed=()
  entries && changed=1
  tell_busy
  [ -n "$changed" ] || [ -e "$FREED" ] || return 0
  [ "${POCKETOP_DESKTOP_UP:-0}" = 1 ] || return 0
  if [ -e "$FREED" ]; then
    # KDE 는 있던 항목에서 키가 빠진 것을 읽지 않는다: 없애고, 푼 것을 보고 (앱 목록을 만든 뒤 1~2초) 다시 놓는다
    mapfile -t freed < <(sort -u "$FREED")
    rm -f "${freed[@]}"; sycoca
    for f in "${freed[@]}"; do
      name=${f##*/} name=${name//[-.]/_}
      for _ in $(seq 25); do bus org.kde.kglobalaccel /kglobalaccel org.kde.KGlobalAccel.allComponents | grep -q "/$name'" || break; sleep 0.2; done
    done
    entries
    rm -f "$FREED"
  fi
  sycoca
}

# KWin 의 창 검색으로 후보를 받고(제목과 클래스의 일부가 맞는 것) 이름이 꼭 같은 창이 있는지 본다.
# 프로세스로 보지 않는 까닭: Chrome 은 창을 다 닫아도 프로세스가 남는다
has_window() { # has_window <찾을 글> <이름(소문자)…>
  local u name q=$1; shift
  while read -r u; do
    u=$(kwin /KWin org.kde.KWin.getWindowInfo "$u")
    for name in "$@"; do
      case ${u,,} in *"'desktopfile': <'$name'>"*|*"'resourceclass': <'$name'>"*) return 0 ;; esac
    done
  done < <(kwin /WindowsRunner org.kde.krunner1.Match "$q" | grep -o "'0_{[^}]*}'" | tr -d "'" | sed 's/^0_//')
  return 1
}

press() {
  local app=$1 asked=$1 found q entry classes js n script
  case $app in
    browser)
      # xdg-mime 은 KDE 의 설정 파일까지 봐야 답이 맞다
      app=$(XDG_CURRENT_DESKTOP=KDE KDE_SESSION_VERSION=6 xdg-mime query default x-scheme-handler/https 2>/dev/null) ;;
    terminal) app=$("$POCKETOP_EXT_DIR/terminal.sh") ;;
    files) app=org.kde.dolphin ;;
    settings) app=systemsettings ;;
  esac
  if ! found=$(python3 "$POCKETOP_EXT_DIR/find-app.py" "${app%.desktop}"); then
    case ${LANG:-} in ko*) pocketop-ext notify "앱을 찾지 못했어요: $asked" ;; *) pocketop-ext notify "App not found: $asked" ;; esac
    return 1
  fi
  { read -r entry; mapfile -t classes; } <<< "$found"
  app=${entry##*/} app=${app%.desktop} q=${app##*.} q=${q#google-}
  # 같은 앱의 누름은 하나씩. 앞의 누름이 아직 돌고 있으면(띄운 창을 기다리는 중도) 이 누름은 버린다:
  # 창이 뜨기 전에 따다닥 누르면 누름마다 창이 없다고 보고 하나씩 띄웠다
  mkdir -p "$POCKETOP_EXT_STATE"
  exec 9> "$POCKETOP_EXT_STATE/press-$app.lock"
  flock -n 9 || return 0
  if ! has_window "$q" "${classes[@]}"; then
    # 세션의 프로그램으로 띄운다. gio 는 실행 항목의 Exec 과 DBusActivatable 을 풀어 준다. 앱이 잠금을 물려받지 않게 9 를 닫는다
    setsid gio launch "$entry" > /dev/null 2>&1 < /dev/null 9>&- &
    # 창이 뜰 때까지(15초까지) 잠금을 쥐고 있는다
    for _ in $(seq 50); do sleep 0.3; has_window "$q" "${classes[@]}" && break; done
    return 0
  fi
  js=$(mktemp /tmp/pocketop-launcher.XXXXXX.js) n=pocketop-launcher-$$
  { printf 'const names = ['; printf '"%s", ' "${classes[@]}"; echo '];'; cat "$POCKETOP_EXT_DIR/press.js"; } > "$js"
  script=$(kwin /Scripting org.kde.kwin.Scripting.loadScript "$js" "$n" | tr -dc 0-9)
  kwin "/Scripting/Script$script" org.kde.kwin.Script.run > /dev/null
  kwin /Scripting org.kde.kwin.Scripting.unloadScript "$n" > /dev/null
  rm -f "$js"
}

case ${1:-} in
  open) [ -n "${2:-}" ] || { echo "starter: 앱을 적지 않았다" >&2; exit 2; }; press "$2" ;;
  keys) keys ;;
  entries) entries || true ;;
  *) echo "usage: launcher.sh open <app> | keys | entries" >&2; exit 2 ;;
esac
