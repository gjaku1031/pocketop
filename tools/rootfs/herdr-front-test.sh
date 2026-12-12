#!/bin/bash
# guest/assets/linux/deck-toggle.sh terminal 시험 (#412, #422): Alt+T·독이 바탕 터미널을 보이는 길.
# 가짜 gdbus·setsid 를 PATH 앞에 두고 부른 인자를 적는다. 창을 내리고 되돌리는 KWin 스크립트는 tools/rootfs/desktop-term-test.sh.
# check 의 식은 나중에 eval 로 펼친다 (작은따옴표가 맞다), rc 는 run 이 남기고 check 가 읽는다
# shellcheck disable=SC2016,SC2034,SC2317,SC2329  # SC2317·SC2329: check 의 eval 안에서 부르는 함수 (CI 의 0.9.0 은 SC2317, 새 판은 SC2329)
set -u
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
TOGGLE=$ROOT/guest/assets/linux/deck-toggle.sh
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/bin"
cat > "$T/bin/gdbus" <<G
#!/bin/bash
echo "\$*" >> "$T/gdbus.log"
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
  PATH="$T/bin:$PATH" DBUS_SESSION_BUS_ADDRESS=x bash "$@" > "$T/out" 2>&1; rc=$?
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

[ $fail = 0 ] && echo "모두 통과"
exit $fail
