#!/bin/bash
# Firefox 감싸개 시험 (F-58): guest/rootfs/usr/local/bin/firefox 를 가짜 /usr/bin/firefox 로. 폰 없이 1초.
# 진짜 Firefox 의 탭이 열리는지는 폰에서만 알 수 있다 (막는 것이 안드로이드의 SELinux 다).
# usage: tools/rootfs/firefox-wrapper-test.sh   하나라도 틀리면 1
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
fail=0
eq() { if [ "$2" = "$3" ]; then echo "ok   $1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$2" "$3"; fail=1; fi; }
W=$root/guest/rootfs/usr/local/bin/firefox

mkdir -p "$t/usr/local/bin" "$t/usr/bin"
sed "s#/usr/bin/firefox#$t/usr/bin/firefox#g" "$W" > "$t/usr/local/bin/firefox"; chmod +x "$t/usr/local/bin/firefox"
run() { env -i PATH="$t/usr/local/bin:$t/usr/bin:/usr/bin:/bin" "$@" 2>&1; }

eq "깔지 않았으면 127" "firefox: not installed 127" "$(run firefox | tr '\n' ' ')$(run firefox > /dev/null; echo $?)"
# shellcheck disable=SC2016  # 가짜 firefox 가 펼친다
printf '#!/bin/bash\nprintf "[%%s]" "$@"; echo " seals=${MOZ_SHM_NO_SEALS-}"; env | grep -c SANDBOX; exit 7\n' > "$t/usr/bin/firefox"; chmod +x "$t/usr/bin/firefox"
out=$(run firefox --new-window 'https://example.com/?a=1&b=두 낱말'); code=$?
eq "이름으로 부르면 감싸개가 앞이고, 인자를 그대로 넘긴다" "[--new-window][https://example.com/?a=1&b=두 낱말] seals=1" "$(head -1 <<< "$out")"
eq "샌드박스를 끄는 변수를 넣지 않는다" 0 "$(tail -1 <<< "$out")"
eq "끝난 값도 그대로" 7 "$code"
eq "변수는 감싸개에만 있다 (데스크탑 전체에 주지 않는다)" "guest/rootfs/usr/local/bin/firefox" "$(cd "$root" && grep -rl 'MOZ_SHM_NO_SEALS=' guest android/app/src/main)"
eq "실행 권한이 있다 (빌드가 그대로 옮긴다)" yes "$([ -x "$W" ] && echo yes)"
# 감싸개가 듣는 까닭: 게스트 PATH 에서 /usr/local/bin 이 /usr/bin 보다 앞이다
p=$(sed -n 's/.*String PATH = "\(.*\)";/\1/p' "$root/android/app/src/main/java/io/github/gjaku1031/pocketop/guest/LinuxRuntime.java")
eq "게스트 PATH 에서 /usr/local/bin 이 먼저" "/usr/local/bin" "$(tr ':' '\n' <<< "$p" | grep -xE '/usr(/local)?/bin' | head -1)"
exit $fail
