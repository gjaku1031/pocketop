#!/bin/bash
# guest/assets/linux/deck-toggle.sh terminal 시험 (#412, #422, pocketop #151): Alt+T·독이 바탕 터미널을 보이는 길과, 보통 창을 열고 앞뒤로 바꾸는 길.
# 진짜 창으로는 tools/rootfs/desktop-ext-test.sh window.
# 가짜 gdbus·setsid 를 PATH 앞에 두고 부른 인자를 적는다. 창을 내리고 되돌리는 KWin 스크립트는 tools/rootfs/desktop-term-test.sh.
# check 의 식은 나중에 eval 로 펼친다 (작은따옴표가 맞다), rc 는 run 이 남기고 check 가 읽는다
# shellcheck disable=SC2016,SC2034,SC2317,SC2329  # SC2317·SC2329: check 의 eval 안에서 부르는 함수 (CI 의 0.9.0 은 SC2317, 새 판은 SC2329)
set -u
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
TOGGLE=$ROOT/guest/assets/linux/deck-toggle.sh
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/bin" "$T/run" "$T/home/.config/deck"
cat > "$T/bin/gdbus" <<G
#!/bin/bash
echo "\$*" >> "$T/gdbus.log"
case "\$*" in
  *krunner1.Match*) [ -e "$T/window" ] && echo "([('0_{11}', 'x', 'y', 100, 1.0, {})],)" ;;
  *getWindowInfo*) echo "({'resourceClass': <'\$(cat "$T/window")'>},)" ;;
  *loadScript*) cp "\$8" "$T/script.js"; echo "(5,)" ;;
esac
G
cat > "$T/bin/setsid" <<G
#!/bin/bash
echo "\$*" >> "$T/setsid.log"
G
printf '#!/bin/bash\n' > "$T/bin/ghostty"   # deck-toggle terminal 은 ghostty 가 있을 때만 바탕 터미널이다 (#25)
chmod +x "$T/bin/"*
fail=0
check() { if eval "$1"; then echo "ok   $2"; else echo "FAIL $2"; fail=1; fi; }
run() {
  rm -f "$T"/*.log
  PATH="$T/bin:$PATH" HOME="$T/home" XDG_RUNTIME_DIR="$T/run" DBUS_SESSION_BUS_ADDRESS=x bash "$@" > "$T/out" 2>&1; rc=$?
  sleep 0.1   # 뒤로 띄운 가짜 setsid 가 적을 틈
}
invoked() { grep -q "object-path /component/kwin --method org.kde.kglobalaccel.Component.invokeShortcut $1 default\$" "$T/gdbus.log"; }

run "$TOGGLE" terminal
check '[ $rc = 0 ] && invoked DeckDesktopTerm && [ "$(wc -l < "$T/gdbus.log")" = 1 ]' "Alt+T·독: KWin 스크립트의 보이기·되돌리기를 부른다 (KWin 창 검색 없이 한 번)"
check 'grep -qx "/usr/local/lib/deck/deck-desktop-term" "$T/setsid.log"' "Alt+T 는 멈춘 지킴이를 깨운다 (창을 직접 띄우지 않음)"
check '! grep -q ghostty "$T/setsid.log"' "ghostty 를 바로 띄우지 않는다 (창은 지킴이의 하나)"

run "$TOGGLE" terminal front
check '[ $rc = 0 ] && invoked DeckDesktopTermFront' "terminal front: 늘 보이기만"

run "$TOGGLE" files
check '! invoked DeckDesktopTerm && ! invoked DeckDesktopTermFront' "다른 앱 토글은 바탕 터미널을 부르지 않는다"

# 보통 창 (끔 파일)
OFF=$T/home/.config/deck/desktop-term-off LOCK=$T/run/deck-term-window.lock
opened() { grep -qx "flock -n -o $LOCK ghostty --class=pocketop.ghostty --gtk-single-instance=false --quit-after-last-window-closed=true --working-directory=home --keybind=super+n=new_window --keybind=super+k=ignore" "$T/setsid.log" 2>/dev/null; }
touch "$OFF"
run "$TOGGLE" terminal
check '[ $rc = 0 ] && opened && ! invoked DeckDesktopTerm && ! grep -q deck-desktop-term "$T/setsid.log"' "보통 창: 창이 없으면 ghostty 를 연다. 지킴이는 깨우지 않는다"
for w in pocketop.ghostty com.mitchellh.ghostty; do
  echo "$w" > "$T/window"
  run "$TOGGLE" terminal
  check '[ $rc = 0 ] && [ ! -e "$T/setsid.log" ] && grep -q Script.run "$T/gdbus.log"' "보통 창: 창($w)이 있으면 또 열지 않고 앞뒤를 바꾼다"
done
echo com.mitchellh.ghostty-other > "$T/window"
run "$TOGGLE" terminal
check 'opened' "보통 창: 이름이 꼭 같은 창만 센다"
rm "$T/window"

# 떠 있는 것의 방식이 먼저다
bash -c 'sleep 20; :' ghostty --class=deck.desktop-term --x &
echo $! > "$T/run/deck-desktop-term.pid"
run "$TOGGLE" terminal
check 'invoked DeckDesktopTerm && ! opened && kill -0 "$(cat "$T/run/deck-desktop-term.pid")"' "바탕 터미널이 떠 있는 채 보통 창으로 바꾸면: 닫을 때까지 바탕 터미널을 보이고, 끄지 않는다"
pkill -P "$(cat "$T/run/deck-desktop-term.pid")"; wait 2>/dev/null
run "$TOGGLE" terminal
check 'opened && ! invoked DeckDesktopTerm' "그것이 끝나면 보통 창을 연다 (남은 pid 파일에 속지 않는다)"
rm "$OFF"
exec 7> "$LOCK"; flock 7
echo pocketop.ghostty > "$T/window"
run "$TOGGLE" terminal 7>&-
check '! invoked DeckDesktopTerm && grep -q Script.run "$T/gdbus.log"' "보통 창이 떠 있는 채 바탕에 깔기로 바꾸면: 닫을 때까지 그 창의 앞뒤를 바꾼다"
exec 7>&-
run "$TOGGLE" terminal
check 'invoked DeckDesktopTerm && grep -qx "/usr/local/lib/deck/deck-desktop-term" "$T/setsid.log"' "그것이 끝나면 바탕 터미널을 띄운다"
check 'a=$(sed -n "s/^TERM_CLASS=\([^ ]*\).*/\1/p" "$TOGGLE") && [ -n "$a" ] && grep -q "deck-toggle terminal.nStartupWMClass=$a.n" "$ROOT/guest/assets/linux/deck-desktop-tweaks.sh"' "독의 터미널 항목이 보통 창의 이름을 안다"

[ $fail = 0 ] && echo "모두 통과"
exit $fail
