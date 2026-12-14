#!/bin/bash
# guest/assets/linux/deck-toggle.sh terminal 시험 (#412, #151, #188): Alt+T·독이 터미널의 보통 창을 열고 앞뒤로 바꾸는 길.
# 진짜 창으로는 tools/rootfs/desktop-ext-test.sh window. 가짜 gdbus·setsid 를 PATH 앞에 두고 부른 인자를 적는다.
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
printf '#!/bin/bash\n' > "$T/bin/ghostty"
chmod +x "$T/bin/"*
fail=0
check() { if eval "$1"; then echo "ok   $2"; else echo "FAIL $2"; fail=1; fi; }
run() {
  rm -f "$T"/*.log
  PATH="$T/bin:$PATH" HOME="$T/home" XDG_RUNTIME_DIR="$T/run" DBUS_SESSION_BUS_ADDRESS=x bash "$@" > "$T/out" 2>&1; rc=$?
  sleep 0.1   # 뒤로 띄운 가짜 setsid 가 적을 틈
}
invoked() { grep -q invokeShortcut "$T/gdbus.log"; }
LOCK=$T/run/deck-term-window.lock
opened() { grep -qx "flock -n -o $LOCK ghostty --class=pocketop.ghostty --gtk-single-instance=false --quit-after-last-window-closed=true --working-directory=home --keybind=super+n=new_window --keybind=super+k=ignore" "$T/setsid.log" 2>/dev/null; }

run "$TOGGLE" terminal
check '[ $rc = 0 ] && opened && ! invoked && [ "$(wc -l < "$T/setsid.log")" = 1 ]' "창이 없으면 ghostty 를 연다. 그것만 띄운다"
for w in pocketop.ghostty com.mitchellh.ghostty; do
  echo "$w" > "$T/window"
  run "$TOGGLE" terminal
  check '[ $rc = 0 ] && [ ! -e "$T/setsid.log" ] && grep -q Script.run "$T/gdbus.log"' "창($w)이 있으면 또 열지 않고 앞뒤를 바꾼다"
done
echo com.mitchellh.ghostty-other > "$T/window"
run "$TOGGLE" terminal
check 'opened' "이름이 꼭 같은 창만 센다"
rm "$T/window"

# 앱 0.5.0 까지가 남긴 것이 있어도 길은 하나다
mkdir -p "$T/home/.config/deck"; bash -c 'sleep 20; :' ghostty --class=deck.desktop-term --x & old=$!
echo $old > "$T/run/deck-desktop-term.pid"
run "$TOGGLE" terminal
check 'opened && ! invoked && kill -0 $old' "예전 바탕 터미널이 떠 있어도 보통 창을 열고, 그것을 끄지 않는다"
pkill -P $old; wait 2>/dev/null
check 'a=$(sed -n "s/^TERM_CLASS=\([^ ]*\).*/\1/p" "$TOGGLE") && [ -n "$a" ] && grep -q "deck-toggle terminal.nStartupWMClass=$a.n" "$ROOT/guest/assets/linux/deck-desktop-tweaks.sh"' "독의 터미널 항목이 보통 창의 이름을 안다"

[ $fail = 0 ] && echo "모두 통과"
exit $fail
