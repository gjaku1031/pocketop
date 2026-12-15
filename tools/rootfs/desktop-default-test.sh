#!/bin/bash
# 기본 데스크탑 시험 (#25, 결정 60·93): 우분투·폰 없이, 몇 초. 새로 깔면 KDE 기본이고, 손질을 쓰던 데스크탑은 그대로인지.
#  1. deck-desktop 을 가짜 KDE 명령으로 끝까지 돌린다: 새 홈, 예전 홈, 예전에 깐 데스크탑, 다시 켠 새 홈
#     앱 0.5.0 까지의 바탕 터미널이 남긴 것을 치우고 사람의 설정은 두는지 (#188)
#  2. deck-desktop-install 의 같은 판정, Firefox 설치가 실패해도 설치가 이어지는지 (규칙 글)
#  3. deck-firefox-install: 저장소·키·우분투의 snap 껍데기 막기, 실패하면 1
#  4. deck-browser: 앱이 데스크탑 밖에서 불러도 세션 환경으로 열고, BROWSER 로 되돌아오지 않는다. 주소 없이 부르면 기본 브라우저를 띄우고
#     끝나지 않는 kstart 를 남기지 않는다 (F-156. 진짜 kstart 로는 browser-test.sh)
# 진짜 데스크탑에서의 확인은 docs/DEBUGGING.md "기본 데스크탑".
# usage: tools/rootfs/desktop-default-test.sh   하나라도 틀리면 1
# shellcheck disable=SC2016  # 작은따옴표 안의 $ 는 가짜 명령이 펼친다
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
A=$root/guest/assets/linux R=$root/guest/rootfs
fail=0
eq() { if [ "$2" = "$3" ]; then echo "ok   $1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$2" "$3"; fail=1; fi; }
has() { case $3 in *"$2"*) echo "ok   $1" ;; *) echo "FAIL $1: '$2' 가 없음: $3"; fail=1 ;; esac; }

# 게스트의 절대 경로를 임시 폴더로 옮긴 사본. 나머지 명령은 이름만 적는 가짜
G=$t/guest; mkdir -p "$G/bin"
moved() { # moved <스크립트>
  sed -E "s#(^|[^A-Za-z0-9_.}\"])/(usr/(local|share|bin)|etc|var|opt|tmp|run)/#\1$G/\2/#g" "$1"
}
for c in kwriteconfig6 kreadconfig6 xdg-settings dbus-run-session xdg-open kstart apt-get dpkg-query; do
  printf '#!/bin/bash\necho "%s $*" >> "%s/calls"\n' "$c" "$t" > "$G/bin/$c"
done
printf '#!/bin/bash\nexit 0\n' > "$G/bin/ghostty"
chmod +x "$G/bin/"*
UPD=$G/usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates
fresh() { # 깨끗한 게스트: 예전 앱이 남긴 갱신 스크립트 하나와 남의 스크립트 하나
  rm -rf "${G:?}"/{usr,etc,var,opt} "${t:?}/home"
  mkdir -p "$UPD" "$G/usr/local/bin" "$G/usr/local/share/applications" "$G/usr/local/share/deck" "$G/usr/share/plasma/desktoptheme/deck" "$G/etc" "$G/tmp" "$G/run" "$G/var/lib/deck" "$t/home"
  cp -r "$R/usr/local/share/deck/desktop-tweaks" "$G/usr/local/share/deck/"
  : > "$UPD/deck-old.js"; : > "$UPD/kde.js"
  moved "$A/deck-desktop-tweaks.sh" > "$G/usr/local/bin/deck-desktop-tweaks"
  moved "$A/deck-desktop.sh" > "$t/deck-desktop"
}
start() { # start: deck-desktop 한 번. 부른 것은 $t/calls
  : > "$t/calls"
  env -i HOME="$t/home" PATH="$G/bin:$PATH" XDG_RUNTIME_DIR="$G/run" LANG=ko_KR.UTF-8 LANGUAGE=ko bash "$t/deck-desktop" 1920 1080 > "$t/out" 2>&1
  eq "$1: 데스크탑을 띄우는 데까지 간다" 1 "$(grep -c '^dbus-run-session ' "$t/calls")"
}
deck_updates() { find "$UPD" -name 'deck-*.js' | wc -l | tr -d ' '; }
tweaked() { grep -cE 'TerminalApplication|deck-toggle|key name deck|deck-desktop-term|ModifierOnlyShortcuts|ElectricBorders|show-on-mouse-pos' "$t/calls"; }
want=$(find "$R/usr/local/share/deck/desktop-tweaks/updates" -name 'deck-*.js' | wc -l | tr -d ' ')

# 1. deck-desktop
fresh; start "새 홈"
eq "새 홈: 손질을 하나도 쓰지 않는다" 0 "$(tweaked)"
eq "새 홈: Plasma 갱신 스크립트는 KDE 것만" "0 yes" "$(deck_updates) $([ -e "$UPD/kde.js" ] && echo yes)"
eq "새 홈: 기본 브라우저를 건드리지 않는다" 0 "$(grep -c '^xdg-settings' "$t/calls")"
has "새 홈: 한글 입력기는 남는다" "InputMethod" "$(cat "$t/calls")"
eq "새 홈: 지킴이가 뜬다 (클립보드 다리는 지킴이가 띄운다)" "deck-plasmashell-keeper.desktop" "$(cd "$t/home/.config/autostart" && echo deck-*.desktop)"
printf 'pack=x\nlook=ubuntu\n' > "$G/var/lib/deck/desktop-installed"
start "새 홈 두 번째"
eq "새로 깐 표시가 있으면 다음에도 기본 그대로" 0 "$(tweaked)"

fresh; mkdir -p "$t/home/.local/share/applications"; : > "$t/home/.local/share/applications/deck-toggle-browser.desktop"
printf 'pack=x\nlook=ubuntu\n' > "$G/var/lib/deck/desktop-installed"
start "예전 홈"
eq "예전 홈(우분투를 새로 깔아도): 손질이 그대로" yes "$([ "$(tweaked)" -gt 10 ] && echo yes)"
eq "예전 홈: 갱신 스크립트를 넣는다" "$((want + 1))" "$(deck_updates)"
eq "예전 홈: 켜 둔 표시를 남긴다" yes "$([ -e "$t/home/.config/deck/desktop-tweaks" ] && echo yes)"

fresh; printf 'pack=x\nkde=x\n' > "$G/var/lib/deck/desktop-installed"
start "예전에 깐 데스크탑"
eq "예전에 깔고 아직 켜지 않은 데스크탑(Konsole 이 없다)도 손질 그대로" yes "$([ "$(tweaked)" -gt 10 ] && echo yes)"

# 바탕 터미널 치우기 (#188): 앱 0.5.0 까지가 남긴 것만 걷고 사람의 것은 둔다. 여기서만 kwriteconfig6 이 파일을 정말 고친다
old_term() { # old_term <rules 의 앞부분>: 0.5.0 을 쓰던 우분투
  local k=$t/home/.config; mkdir -p "$k/autostart" "$k/deck" "$G/usr/local/lib/deck" "$G/usr/share/kwin/scripts/deck-desktop-term/contents/code"
  printf '[Desktop Entry]\nExec=/usr/local/lib/deck/deck-desktop-term\n' > "$k/autostart/deck-desktop-term.desktop"
  printf '[Desktop Entry]\nExec=mine\n' > "$k/autostart/mine.desktop"
  printf '#!/bin/bash\n# 지킴이\n' > "$G/usr/local/lib/deck/deck-desktop-term"; chmod +x "$G/usr/local/lib/deck/deck-desktop-term"
  : > "$G/usr/share/kwin/scripts/deck-desktop-term/contents/code/main.js"
  printf '[Plugins]\ndeck-desktop-termEnabled=true\nmineEnabled=true\n' > "$k/kwinrc"
  printf '[kwin]\nDeckDesktopTerm=none,none,Pocketop: 바탕 터미널 보이기·되돌리기\nDeckDesktopTermFront=none,none,Pocketop: 바탕 터미널 보이기\nOverview=Meta+W,Meta+W,x\n' > "$k/kglobalshortcutsrc"
  if [ -n "$1" ]; then
    printf '[1]\nDescription=내 규칙\nabove=true\naboverule=2\nwmclass=a.other\n\n[General]\ncount=3\nrules=1,deck-desktop-term,9bd6\n\n[deck-desktop-term]\nDescription=Pocketop 바탕 터미널 (#422)\nwmclass=deck.desktop-term\n\n[9bd6]\nDescription=둘째\nwmclass=b.other\n' > "$k/kwinrulesrc"
  else printf '[General]\ncount=1\nrules=deck-desktop-term\n\n[deck-desktop-term]\nwmclass=deck.desktop-term\n' > "$k/kwinrulesrc"; fi
}
cat > "$G/bin/kconf" <<'PY'
import os, sys
mode, a = sys.argv[1], sys.argv[2:]
name, groups, key, rest = None, [], None, []
while a:
    o = a.pop(0)
    if o == "--file": name = a.pop(0)
    elif o == "--group": groups.append(a.pop(0))
    elif o == "--key": key = a.pop(0)
    else: rest.append(o)
path, head = os.path.expanduser("~/.config/") + name, "[" + "][".join(groups) + "]"
text = open(path, encoding="utf-8").read().split("\n") if os.path.exists(path) else []
at = text.index(head) if head in text else None
end = next((i for i in range(at + 1, len(text)) if text[i].startswith("[")), len(text)) if at is not None else None
hit = next((i for i in range(at + 1, end) if text[i].startswith(key + "=")), None) if at is not None else None
if mode == "read":
    if hit is not None: print(text[hit][len(key) + 1:])
    sys.exit()
if rest == ["--delete"]:
    if hit is None: sys.exit()
    del text[hit]
else:
    if at is None: at = len(text); text.append(head)
    if hit is None: text.insert(at + 1, key + "=" + rest[0])
    else: text[hit] = key + "=" + rest[0]
open(path, "w", encoding="utf-8").write("\n".join(text))
PY
real_kconf() { # real_kconf on|off
  local c; for c in write read; do
    { printf '#!/bin/bash\necho "k%sconfig6 $*" >> "%s/calls"\n' "$c" "$t"; if [ "$1" = on ]; then printf 'exec python3 "%s/bin/kconf" %s "$@"\n' "$G" "$c"; fi; } > "$G/bin/k${c}config6"
  done; }
conf() { cat "$t/home/.config/$1" 2> /dev/null; }
term_left() { # 남은 것의 이름. 하나도 없으면 빈 줄
  (cd "$t/home/.config" && ls autostart/deck-desktop-term.desktop deck/desktop-term-off; cd "$G" && ls -d usr/share/kwin/scripts/deck-desktop-term; grep -rlE 'deck-desktop-term|deck\.desktop-term|바탕 터미널' "$t/home/.config") 2> /dev/null | paste -sd' '; }
legacy_home() { mkdir -p "$t/home/.config/deck"; : > "$t/home/.config/deck/desktop-tweaks"; }
real_kconf on
for old in "손질" "손질, 끄는 표시" "새 모양"; do
  fresh; old_term 1
  case $old in 손질*) legacy_home ;; *) printf 'pack=x\nlook=ubuntu\n' > "$G/var/lib/deck/desktop-installed" ;; esac
  case $old in *표시) : > "$t/home/.config/deck/desktop-term-off" ;; esac
  start "0.5.0 을 쓰던 우분투 ($old)"
  eq "$old: 바탕 터미널이 남긴 것을 모두 치운다" "" "$(term_left)"
  eq "$old: 사람의 KWin 규칙은 차례까지 그대로다" "1,9bd6 2 above=true 둘째" "$(conf kwinrulesrc | sed -n 's/^rules=//p') $(conf kwinrulesrc | sed -n 's/^count=//p') $(conf kwinrulesrc | grep ^above=) $(conf kwinrulesrc | sed -n '/^\[9bd6\]$/,$s/^Description=//p')"
  eq "$old: 사람의 자동 시작, KWin 스크립트, 단축키를 두고 간다" "yes 1 1" "$([ -e "$t/home/.config/autostart/mine.desktop" ] && echo yes) $(conf kwinrc | grep -c '^mineEnabled=true$') $(conf kglobalshortcutsrc | grep -c '^Overview=Meta+W')"
  case $old in
    손질*) eq "$old: 손질도 앱 토글 단축키를 걸지 않는다 (#199)" "/0" "$(cd "$t/home/.local/share/applications" && ls deck-toggle-* 2> /dev/null)/$(conf kglobalshortcutsrc | grep -c deck-toggle)" ;;
  esac
  eq "$old: 지킴이 파일이 없다" "" "$(find "$G/usr/local/lib/deck" -name "*term*")"
  before=$(cat "$t/home/.config/kwinrulesrc" "$t/home/.config/kwinrc" | sort); start "$old, 다시"
  eq "$old: 다시 켜도 그대로다" "$before" "$(cat "$t/home/.config/kwinrulesrc" "$t/home/.config/kwinrc" | sort)"
done
fresh; old_term ''; legacy_home; start "우리 규칙뿐이던 우분투"
eq "우리 규칙뿐이면 목록도 개수도 남기지 않는다" "" "$(conf kwinrulesrc | grep -E '=|deck')"
fresh; old_term 1; legacy_home; mkdir "$t/dot"; mv "$t/home/.config/kwinrulesrc" "$t/dot/"; ln -s "$t/dot/kwinrulesrc" "$t/home/.config/kwinrulesrc"; start "설정이 링크인 홈"
eq "설정 파일이 링크면 링크로 남는다" "yes 0" "$([ -L "$t/home/.config/kwinrulesrc" ] && echo yes) $(grep -c deck "$t/dot/kwinrulesrc")"

# 앱 토글 단축키를 확장으로 넘기기 (#199): 손질이 걸던 것을 치우고, 런처가 있으면 그 넷을 런처의 앱 단축키로 한 번 넘긴다
APPS=$t/home/.local/share/applications LAUNCHER=$t/home/.config/pocketop/ext/launcher LSTATE=$t/home/.local/state/pocketop/ext/launcher
toggle_home() { # 앱이 단축키를 걸던 때의 손질 홈: 토글 항목, 단축키 기록, 독의 고정 아이콘, 로그아웃 때 적힌 터미널
  local k=$t/home/.config n
  fresh; legacy_home; mkdir -p "$APPS" "$G/usr/local/lib/deck" "$t/home/.local/state"
  for n in browser terminal files settings dock; do printf '[Desktop Entry]\nExec=/usr/local/bin/deck-toggle %s\n' $n > "$APPS/deck-toggle-$n.desktop"; done
  printf '#!/bin/sh\nexec /usr/local/bin/deck-toggle terminal\n' > "$G/usr/local/lib/deck/deck-desktop-term"
  printf '[kwin]\nOverview=Meta+W,Meta+W,x\n\n[services][deck-toggle-browser.desktop]\n_launch=Alt+1\n\n[services][deck-toggle-dock.desktop]\n_launch=Meta+Alt+D\n\n[services][deck-toggle-files.desktop]\n_launch=Alt+F\n\n[services][deck-toggle-settings.desktop]\n_launch=Alt+,\n\n[services][deck-toggle-terminal.desktop]\n_launch=Alt+T\n\n[services][org.kde.dolphin.desktop]\n_launch=Meta+E\n\n[services][pocketop-launcher-key-1.desktop]\n_launch=\n\n[services][pocketop-launcher-key-2.desktop]\n_launch=Alt+2\n' > "$k/kglobalshortcutsrc"
  printf '[Containments][2][Applets][5][Configuration][General]\nlaunchers=applications:google-chrome.desktop,applications:deck-toggle-terminal.desktop\n' > "$k/plasma-org.kde.plasma.desktop-appletsrc"
  printf '[1]\nappId=deck-toggle-terminal.desktop\n[2]\nappId=org.kde.kate.desktop\n' > "$t/home/.local/state/plasmasessionrestorestaterc"
}
launcher_on() { mkdir -p "$G/opt/pocketop/bin" "$LAUNCHER"; printf '#!/bin/sh\n' > "$G/opt/pocketop/bin/launcher"; chmod +x "$G/opt/pocketop/bin/launcher"; }
keys_now() { python3 -c 'import json, sys; print(json.load(open(sys.argv[1]))["keys"].replace("\n", " "))' "$LAUNCHER/settings.json" 2>&1; }
groups() { conf kglobalshortcutsrc | grep '^\[' | paste -sd' '; }
toggle_home; launcher_on
python3 -c 'import json, sys; print(json.dumps({"search": "x", "keys": "Alt+2=org.kde.kate\nAlt+T=org.kde.konsole"}))' > "$LAUNCHER/settings.json"
: > "$APPS/pocketop-terminal.desktop"
start "토글을 걸던 손질 홈, 런처와 터미널 확장이 있다"
eq "넘기기: 토글 항목과 터미널 확장이 손질을 알아보던 파일이 없다" "" "$(cd "$APPS" && ls deck-toggle-* 2> /dev/null; find "$G/usr/local/lib/deck" -name "*term*")"
eq "넘기기: 토글과 빈 키로 굳은 런처의 기록만 지우고 나머지는 둔다" "[kwin] [services][org.kde.dolphin.desktop] [services][pocketop-launcher-key-2.desktop] [plasmashell]" "$(groups)"
eq "넘기기: 남긴 기록의 값도 그대로다" "Meta+E Alt+2" "$(conf kglobalshortcutsrc | sed -n 's/^_launch=//p' | paste -sd' ')"
eq "넘기기: 런처의 짝에 없던 키만 더하고, 사람이 고른 값으로 표시한다" "Alt+2=org.kde.kate Alt+T=org.kde.konsole Alt+1=browser Alt+F=files Alt+,=settings/x/yes" \
  "$(keys_now)/$(python3 -c 'import json, sys; print(json.load(open(sys.argv[1]))["search"])' "$LAUNCHER/settings.json")/$([ -e "$LSTATE/keys-chosen" ] && echo yes)"
eq "넘기기: 독의 터미널은 터미널 확장의 것, 로그아웃 때 적힌 예전 터미널은 지운다" "applications:google-chrome.desktop,applications:pocketop-terminal.desktop/org.kde.kate.desktop" \
  "$(conf plasma-org.kde.plasma.desktop-appletsrc | sed -n 's/^launchers=//p')/$(sed -n 's/^appId=//p' "$t/home/.local/state/plasmasessionrestorestaterc" | paste -sd' ')"
eq "넘기기: 표시를 남긴다" yes "$([ -e "$t/home/.config/deck/toggles-moved" ] && echo yes)"
python3 -c 'import json, sys; print(json.dumps({"keys": "Alt+F=files"}))' > "$LAUNCHER/settings.json"; rm "$LSTATE/keys-chosen"
printf '[services][pocketop-launcher-key-3.desktop]\n_launch=\n' >> "$t/home/.config/kglobalshortcutsrc"
start "넘긴 뒤 다시"
eq "넘긴 뒤: 사람이 지운 키를 다시 넣지 않고 다른 기록도 건드리지 않는다" "Alt+F=files/no/1" "$(keys_now)/$([ -e "$LSTATE/keys-chosen" ] && echo yes || echo no)/$(conf kglobalshortcutsrc | grep -c 'launcher-key-3')"

toggle_home; rm -f "$APPS/pocketop-terminal.desktop"
start "토글을 걸던 손질 홈, 런처가 없다"
eq "런처 없음: 토글은 치우고 독의 터미널은 ghostty, 넘기기는 미룬다" "0/applications:google-chrome.desktop,applications:com.mitchellh.ghostty.desktop/no" \
  "$(groups | grep -c deck-toggle)/$(conf plasma-org.kde.plasma.desktop-appletsrc | sed -n 's/^launchers=//p')/$([ -e "$t/home/.config/deck/toggles-moved" ] && echo yes || echo no)"
eq "런처 없음: 손질은 이어 간다 (토글 항목이 없어도 표시가 있다)" yes "$([ "$(tweaked)" -gt 10 ] && echo yes)"
launcher_on; start "그 뒤에 런처를 깔았다"
eq "나중에 깐 런처에 넘긴다 (설정 파일이 없어도)" "Alt+1=browser Alt+T=terminal Alt+F=files Alt+,=settings/yes/0" "$(keys_now)/$([ -e "$LSTATE/keys-chosen" ] && echo yes)/$(conf kglobalshortcutsrc | grep -c 'launcher-key-1')"

toggle_home; mkdir -p "$t/dot"; mv "$t/home/.config/kglobalshortcutsrc" "$t/dot/"; ln -s "$t/dot/kglobalshortcutsrc" "$t/home/.config/kglobalshortcutsrc"
start "단축키 설정이 링크인 손질 홈"
eq "단축키 설정이 링크면 링크로 남고 너머의 파일이 고쳐진다" "yes 0" "$([ -L "$t/home/.config/kglobalshortcutsrc" ] && echo yes) $(grep -c deck-toggle "$t/dot/kglobalshortcutsrc")"
real_kconf off

# Chrome: 깔았을 때만 실행 항목을 바꾸고, 없으면 정책 파일을 치운다
fresh; mkdir -p "$G/etc/opt/chrome/policies/managed"; : > "$G/etc/opt/chrome/policies/managed/deck-memory.json"
start "Chrome 없음"
eq "Chrome 이 없으면 정책 파일도 빈 실행 항목도 없다" "" "$(find "$G/etc/opt/chrome" "$t/home/.local/share/applications" -type f)"
eq "앱이 맞추는 파일에 /etc/opt/chrome 이 없다" "" "$(cd "$root" && git ls-files guest/rootfs/etc/opt)"

# 가볍게 하기: 상주 프로그램·접근성·화면 효과는 모두 처음 한 번만 끄는 기본값이다 (#144)
light() { : > "$t/calls"; env PATH="$G/bin:$PATH" bash "$R/usr/local/sbin/deck-desktop-light" "$t/home"; }
effects() { grep -cE 'AnimationDurationFactor|[a-z]Enabled false' "$t/calls"; }
au=$t/home/.config/autostart
rm -rf "${t:?}/home"; mkdir -p "$t/home"; light
eq "가볍게: 처음에는 접근성·효과를 끈다" "yes yes yes" "$([ -e "$au/kaccess.desktop" ] && echo yes) $([ -e "$au/orca-autostart.desktop" ] && echo yes) $([ "$(effects)" -gt 5 ] && echo yes)"
kde=$au/org.kde.kdeconnect.daemon.desktop baloo=$t/home/.config/baloofilerc
there() { [ -e "$1" ] && echo yes || echo no; }
eq "가볍게: 처음에는 상주 프로그램과 파일 색인을 끈다" "yes yes 1" "$(there "$kde") $(there "$au/baloo_file.desktop") $(grep -c 'Indexing-Enabled false' "$t/calls")"
printf '[Basic Settings]\nIndexing-Enabled=false\n' > "$baloo"   # 가짜 kwriteconfig6 은 적지 않는다
rm "$au/orca-autostart.desktop"; printf '[Desktop Entry]\nName=KDE Connect\n' > "$kde"; light
eq "가볍게: 다음부터 사용자가 켠 것을 끄지 않는다" "no 0 0 0" "$(there "$au/orca-autostart.desktop") $(effects) $(grep -c Hidden "$kde") $(grep -c Indexing "$t/calls")"
eq "가볍게: 파일 색인은 끈 채로 둔다" yes "$(there "$au/baloo_file.desktop")"
printf '[Basic Settings]\n' > "$baloo"; light
eq "가볍게: 파일 검색을 켜면 가린 것을 걷는다" no "$(there "$au/baloo_file.desktop")"
printf '[Keyboard]\nStickyKeys=true\n' > "$t/home/.config/kaccessrc"; light
eq "가볍게: 시스템 설정에서 접근성을 켜면 가린 것을 걷는다" no "$([ -e "$au/kaccess.desktop" ] && echo yes || echo no)"
rm "$t/home/.config/deck/desktop-light-defaults"; light
eq "가볍게: 예전 데스크탑(표시가 없다)도 사용자가 바꾼 것을 둔다" "no 0" "$([ -e "$au/kaccess.desktop" ] && echo yes || echo no) $(effects)"

# 2. 설치 스크립트
fn() { sed -n '/^tweaks_wanted() {$/,/^}$/p' "$1"; }
eq "판정 함수가 deck-desktop 과 deck-desktop-install 에서 같다" "$(fn "$A/deck-desktop.sh")" "$(fn "$R/usr/local/sbin/deck-desktop-install")"
eq "판정 함수가 있다" 4 "$(fn "$A/deck-desktop.sh" | wc -l | tr -d ' ')"
eq "Firefox 를 못 받아도 설치는 이어진다" 1 "$(grep -c '^ */usr/local/sbin/deck-firefox-install || true$' "$R/usr/local/sbin/deck-desktop-install")"
over=$R/usr/local/share/deck/desktop-overlay/etc/xdg
eq "기본 모양은 Breeze Dark" "ColorScheme=BreezeDark" "$(grep '^ColorScheme=' "$over/kdeglobals")"
eq "기본 브라우저는 Firefox deb" 2 "$(grep -c '^x-scheme-handler/https\{0,1\}=firefox.desktop$' "$over/mimeapps.list")"
eq "Welcome Center 를 띄우지 않는다" "autoload=false" "$(sed -n '/^\[Module-kded_plasma_welcome\]$/{n;p}' "$over/kded5rc")"

# 번역 (#121): 새로 까는 한국어에서만 켜지고, 한국어 .mo 가 빠진 패키지만 고른다. 진짜 deb 를 받는 것은 여기서 보지 않는다
I=$R/usr/local/sbin/deck-desktop-install
{ grep -E '^(LANG_RULE=|if \[ -n "\$ko" \])' "$I"; sed -n '/^untranslated() {$/,/^}$/p' "$I"; } > "$t/lang-part"
moved "$t/lang-part" > "$t/lang"
wanted() { env ko="$1" bash -c '. "$1"; echo "${TRANSLATE:-0}"' _ "$t/lang"; }
fresh; mkdir -p "$G/etc/dpkg/dpkg.cfg.d" "$G/var/lib/dpkg/info" "$G/usr/share/locale/ko/LC_MESSAGES"
eq "번역: 새로 까는 한국어는 넣고 영어는 받지 않는다" "1 0" "$(wanted 1) $(wanted '')"
echo pack=x > "$G/var/lib/deck/desktop-installed"
eq "번역: 이미 깔린 데스크탑은 바꾸지 않는다" 0 "$(wanted 1)"
: > "$G/etc/dpkg/dpkg.cfg.d/pocketop-lang"
eq "번역: 한국어로 깔던 것은 다시 돌리면 이어서" 1 "$(wanted 1)"
mo=/usr/share/locale/ko/LC_MESSAGES
printf '%s\n' "$G$mo/a.mo" "$G$mo/b.mo" > "$G/var/lib/dpkg/info/half.list"; : > "$G$mo/a.mo"
echo "$G$mo/a.mo" > "$G/var/lib/dpkg/info/full.list"
echo "$G$mo/c.mo" > "$G/var/lib/dpkg/info/libx:arm64.list"
echo "$G/usr/share/locale/de/LC_MESSAGES/d.mo" > "$G/var/lib/dpkg/info/german.list"
eq "번역: 빠진 것이 있는 패키지만" "half libx" "$(env ko=1 bash -c '. "$1"; untranslated' _ "$t/lang" | tr '\n' ' ' | sed 's/ $//')"

# 3. Firefox
if command -v gpg > /dev/null; then
  eq "저장소 키의 지문 = Mozilla 가 알리는 것" 35BAA0B33E9EB396F59CA838C0BA5CE6DC6315A3 \
    "$(GNUPGHOME=$t gpg --show-keys --with-colons "$R/etc/apt/keyrings/packages.mozilla.org.asc" 2>/dev/null | sed -n 's/^fpr:*\([0-9A-F]*\):$/\1/p' | head -1)"
else
  eq "저장소 키의 sha256" 3ecc63922b7795eb23fdc449ff9396f9114cb3cf186d6f5b53ad4cc3ebfbb11f "$(sha256sum "$R/etc/apt/keyrings/packages.mozilla.org.asc" | cut -d' ' -f1)"
fi
fresh; mkdir -p "$G/etc/apt/sources.list.d" "$G/etc/apt/preferences.d" "$G/usr/bin"; : > "$G/usr/bin/startplasma-wayland"
moved "$R/usr/local/sbin/deck-firefox-install" > "$t/ff"
ff() { : > "$t/calls"; env -i PATH="$G/bin:$PATH" DECK_LANG="$1" bash "$t/ff" > "$t/out" 2>&1; echo $?; }
eq "Firefox: 깔리면 0" 0 "$(ff en)"
eq "Firefox: 영어면 언어팩 없이" "apt-get install -y --no-install-recommends firefox" "$(grep install "$t/calls")"
ff ko > /dev/null; has "Firefox: 한국어면 언어팩도" "firefox firefox-l10n-ko" "$(cat "$t/calls")"
has "Firefox: 키를 정해 둔다" "Signed-By: $G/etc/apt/keyrings/packages.mozilla.org.asc" "$(cat "$G/etc/apt/sources.list.d/mozilla.sources")"
has "Firefox: 우분투의 snap 껍데기를 막는다" $'Pin: release o=Ubuntu\nPin-Priority: -1' "$(cat "$G/etc/apt/preferences.d/mozilla")"
printf '#!/bin/bash\nexit 100\n' > "$G/bin/apt-get"
eq "Firefox: 저장소를 못 받으면 1" 1 "$(ff en)"
has "Firefox: 어떻게 다시 하는지 말한다" "Run deck-firefox-install later" "$(cat "$t/out")"

# 4. deck-browser
printf '#!/bin/bash\necho "$* BROWSER=${BROWSER-없음} DIRS=$XDG_CONFIG_DIRS W=$WAYLAND_DISPLAY"\n' > "$G/bin/xdg-open"
printf 'declare -x DBUS_SESSION_BUS_ADDRESS="x"\ndeclare -x XDG_CONFIG_DIRS="/세션"\ndeclare -x WAYLAND_DISPLAY="wayland-1"\n' > "$G/run/deck-session-env"
eq "deck-browser: 세션 환경으로 열고 BROWSER 는 비운다" "https://example.com/?a=1&b=2 BROWSER=없음 DIRS=/세션 W=wayland-1" \
  "$(env -i PATH="$G/bin:$PATH" XDG_RUNTIME_DIR="$G/run" BROWSER=/usr/local/bin/deck-open WAYLAND_DISPLAY=wayland-0 bash "$A/deck-browser.sh" 'https://example.com/?a=1&b=2' 2>&1)"
# 가짜 kstart 는 진짜처럼: 깔린 이름이면 띄우고 끝나고, .desktop 이 붙거나 없는 이름이면 끝나지 않는다 (F-156)
cat > "$G/bin/kstart" <<K
#!/bin/bash
case "\$*" in
  '--application firefox'|'--application google-chrome') echo "\$2" ;;
  *) echo \$\$ > "$t/stuck"; exec sleep 600 ;;
esac
K
chmod +x "$G/bin/kstart"
sed 's/-s KILL 30 /-s KILL 1 /' "$A/deck-browser.sh" > "$t/browser"   # 기다리는 시간만 줄인다
eq "deck-browser: kstart 를 기다리는 시간이 정해져 있다" 1 "$(grep -c -- '-s KILL 1 kstart' "$t/browser")"
# 앱이 부를 때처럼 TERM 이 막힌 채 (F-61)
blocked='import os, signal, sys; signal.pthread_sigmask(signal.SIG_BLOCK, [signal.SIGTERM]); os.execvp(sys.argv[1], sys.argv[1:])'
opens() { # opens <xdg-mime 의 답>: 띄운 이름, 그리고 5초 뒤에도 kstart 가 있으면 '남음'
  local p; rm -f "$t/stuck"; printf '#!/bin/bash\necho "%s"\n' "$1" > "$G/bin/xdg-mime"; chmod +x "$G/bin/xdg-mime"
  env PATH="$G/bin:$PATH" DBUS_SESSION_BUS_ADDRESS=x python3 -c "$blocked" bash "$t/browser" > "$t/opened" 2>/dev/null & p=$!
  for _ in $(seq 20); do kill -0 $p 2>/dev/null || break; sleep 0.25; done
  echo "$(cat "$t/opened")$([ -e "$t/stuck" ] && kill -KILL "$(cat "$t/stuck")" 2>/dev/null && echo ' 남음')"
}
eq "deck-browser: 기본이 Firefox 면 Firefox 를 띄운다" "firefox" "$(opens firefox.desktop)"
eq "deck-browser: 기본이 Chrome 이면 Chrome 을 띄운다" "google-chrome" "$(opens google-chrome.desktop)"
eq "deck-browser: 기본을 모르면 Firefox" "firefox" "$(opens '')"
eq "deck-browser: 없는 프로그램이어도 kstart 가 남지 않는다" "" "$(opens gone.desktop)"
eq "deck-browser 가 기다리는 파일을 지킴이가 남긴다" 1 "$(grep -c '^E=${XDG_RUNTIME_DIR:-/run/deck}/deck-session-env$' "$A/deck-plasmashell-keeper.sh")"
eq "앱이 넣는 스크립트에 deck-browser·deck-desktop-tweaks 가 있다" 2 "$(grep -cE 'new Script\("(deck-browser|deck-desktop-tweaks)\.sh", "usr/local/bin/\1"\)' "$root/android/app/src/main/java/io/github/gjaku1031/pocketop/guest/GuestScripts.java")"
exit $fail
