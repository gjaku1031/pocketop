#!/bin/bash
# 데스크탑의 기본 브라우저를 여는 pocketop-browser 시험: 가짜 kstart·xdg-open 으로, 우분투·폰 없이 몇 초 (진짜 KDE 로 보는 것은 browser-test.sh).
# 앱이 데스크탑 밖에서 불러도 세션 환경으로 열고, BROWSER 로 되돌아오지 않는다. 주소 없이 부르면 기본 브라우저를 띄우고 끝나지 않는 kstart 를 남기지 않는다 (F-156).
# usage: tools/rootfs/browser-fake-test.sh   하나라도 틀리면 1
# shellcheck disable=SC2016  # 작은따옴표 안의 $ 는 가짜 명령이 펼친다
set -uo pipefail
A=$(cd "$(dirname "$0")/../.." && pwd)/guest/assets/linux
t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
G=$t/guest; mkdir -p "$G/bin" "$G/run"
fail=0
eq() { if [ "$2" = "$3" ]; then echo "ok   $1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$2" "$3"; fail=1; fi; }

printf '#!/bin/bash\necho "$* BROWSER=${BROWSER-없음} DIRS=$XDG_CONFIG_DIRS W=$WAYLAND_DISPLAY"\n' > "$G/bin/xdg-open"
printf 'declare -x DBUS_SESSION_BUS_ADDRESS="x"\ndeclare -x XDG_CONFIG_DIRS="/세션"\ndeclare -x WAYLAND_DISPLAY="wayland-1"\n' > "$G/run/pocketop-session-env"
chmod +x "$G/bin/xdg-open"
eq "pocketop-browser: 세션 환경으로 열고 BROWSER 는 비운다" "https://example.com/?a=1&b=2 BROWSER=없음 DIRS=/세션 W=wayland-1" \
  "$(env -i PATH="$G/bin:$PATH" XDG_RUNTIME_DIR="$G/run" BROWSER=/usr/local/bin/pocketop-open WAYLAND_DISPLAY=wayland-0 bash "$A/pocketop-browser.sh" 'https://example.com/?a=1&b=2' 2>&1)"
# 가짜 kstart 는 진짜처럼: 깔린 이름이면 띄우고 끝나고, .desktop 이 붙거나 없는 이름이면 끝나지 않는다 (F-156)
cat > "$G/bin/kstart" <<K
#!/bin/bash
case "\$*" in
  '--application org.kde.konqueror'|'--application google-chrome') echo "\$2" ;;
  *) echo \$\$ > "$t/stuck"; exec sleep 600 ;;
esac
K
chmod +x "$G/bin/kstart"
sed 's/-s KILL 30 /-s KILL 1 /' "$A/pocketop-browser.sh" > "$t/browser"   # 기다리는 시간만 줄인다
eq "pocketop-browser: kstart 를 기다리는 시간이 정해져 있다" 1 "$(grep -c -- '-s KILL 1 kstart' "$t/browser")"
# 앱이 부를 때처럼 TERM 이 막힌 채 (F-61)
blocked='import os, signal, sys; signal.pthread_sigmask(signal.SIG_BLOCK, [signal.SIGTERM]); os.execvp(sys.argv[1], sys.argv[1:])'
opens() { # opens <xdg-mime 의 답>: 띄운 이름, 그리고 5초 뒤에도 kstart 가 있으면 '남음'
  local p; rm -f "$t/stuck"; printf '#!/bin/bash\necho "%s"\n' "$1" > "$G/bin/xdg-mime"; chmod +x "$G/bin/xdg-mime"
  env PATH="$G/bin:$PATH" DBUS_SESSION_BUS_ADDRESS=x python3 -c "$blocked" bash "$t/browser" > "$t/opened" 2>/dev/null & p=$!
  for _ in $(seq 20); do kill -0 $p 2>/dev/null || break; sleep 0.25; done
  echo "$(cat "$t/opened")$([ -e "$t/stuck" ] && kill -KILL "$(cat "$t/stuck")" 2>/dev/null && echo ' 남음')"
}
eq "pocketop-browser: 기본이 Konqueror 면 Konqueror 를 띄운다" "org.kde.konqueror" "$(opens org.kde.konqueror.desktop)"
eq "pocketop-browser: 기본이 Chrome 이면 Chrome 을 띄운다" "google-chrome" "$(opens google-chrome.desktop)"
eq "pocketop-browser: 기본 브라우저가 없으면 띄우지 않고 kstart 도 남지 않는다" "" "$(opens '')"
eq "pocketop-browser: 없는 프로그램이어도 kstart 가 남지 않는다" "" "$(opens gone.desktop)"
exit $fail
