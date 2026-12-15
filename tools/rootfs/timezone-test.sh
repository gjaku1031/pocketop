#!/bin/bash
# 우분투와 데스크탑의 시계가 폰의 시간대를 따르는지 (#61). 폰 없이 1초.
#  1. 켜 둔 셸: guest/assets/linux/pocketop-timezone 을 읽은 대화형 bash 안에서 시간대 파일을 바꾸고 바로 다음 `date` 를 본다 (bash 5.3 이상만).
#     새 홈은 pocketop-guest-setup 이 /etc/bash.bashrc 에 넣는 줄로, 예전 홈은 ~/.bashrc 의 블록까지 겹쳐서도
#  2. 데스크탑 위젯의 시계: main.qml 의 clock() 을 node 로 돌린다 (여름 시간이 바뀌는 분 포함)
# usage: tools/rootfs/timezone-test.sh   하나라도 틀리면 1
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
fail=0
eq() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: 바라는 것 '$2', 나온 것 '$3'"; fail=1; fi; }

f=$t/timezone; when='date -d @1796469000 +%H:%M'   # 2026-12-05 11:10 UTC
# shell <환경…> -- <줄…>: 줄을 하나씩 치는 대화형 셸의 출력
shell() {
  local env=(); while [ "$1" != -- ]; do env+=("$1"); shift; done; shift
  { echo ". $root/guest/assets/linux/pocketop-timezone"; printf '%s\n' "$@"; } |
    env -u TZ -u POCKETOP_TZ -u PS0 POCKETOP_TIMEZONE_FILE="$f" "${env[@]}" bash --norc --noprofile -i 2>/dev/null | paste -sd' ' -
}
if [ "$(bash -c 'echo $((BASH_VERSINFO[0] * 100 + BASH_VERSINFO[1]))')" -ge 503 ]; then
  echo Asia/Seoul > "$f"
  eq "켜 둔 셸: 시간대를 바꾸면 바로 다음 명령부터, 되돌리면 되돌아온다" "20:10 06:10 20:10" \
    "$(shell TZ=Asia/Seoul POCKETOP_TZ=Asia/Seoul -- "$when" "echo America/New_York > $f" "$when" "echo Asia/Seoul > $f" "$when")"
  eq "사용자가 정한 TZ 는 그대로" "11:10 11:10" \
    "$(shell TZ=Asia/Seoul POCKETOP_TZ=Asia/Seoul -- "export TZ=UTC" "$when" "echo America/New_York > $f" "$when")"
  eq "명령 하나에만 준 TZ 도 그대로" "20:10" "$(shell TZ=Asia/Seoul POCKETOP_TZ=Asia/Seoul -- "TZ=Asia/Seoul $when")"
  echo America/New_York > "$f"
  eq "옛 시간대로 뜬 셸은 뜰 때 맞춘다" "06:10" "$(shell TZ=Asia/Seoul POCKETOP_TZ=Asia/Seoul -- "$when")"
  rm "$f"
  eq "파일이 없으면 받은 대로" "20:10" "$(shell TZ=Asia/Seoul POCKETOP_TZ=Asia/Seoul -- "$when")"
  eq "사용자의 PS0 을 지우지 않는다" "yes" "$(shell PS0=mine -- "[[ \$PS0 == *mine ]] && echo yes" | sed 's/mine//g')"

  # 새 홈: 준비 스크립트의 그 줄을 빈 bash.bashrc 에 두 번 돌리고, 그 파일만 읽은 셸에서 본다
  # shellcheck disable=SC2016  # 스크립트의 글자 그대로 찾는다
  sed -n '/^tz=/p;/^grep -qsF "$tz"/p' "$root/guest/rootfs/usr/local/sbin/pocketop-guest-setup" |
    sed "s|/etc/bash.bashrc|$t/bashrc|g; s|/usr/local/lib/pocketop/timezone.sh|$root/guest/assets/linux/pocketop-timezone|" > "$t/setup"
  # shellcheck disable=SC2016  # 우분투의 /etc/bash.bashrc 첫 줄 그대로
  echo '[ -z "${PS1-}" ] && return' > "$t/bashrc"; bash "$t/setup"; bash "$t/setup"
  eq "준비 스크립트를 다시 돌려도 줄은 하나" 1 "$(grep -c '^\[ -r ' "$t/bashrc")"
  # new <줄…>: 새 홈의 셸에 줄을 하나씩 친다. 오류 줄이 있으면 그것도
  new() {
    printf '%s\n' "$@" | env -u PS0 TZ=Asia/Seoul POCKETOP_TZ=Asia/Seoul POCKETOP_TIMEZONE_FILE="$f" bash --noprofile --rcfile "$t/bashrc" -i 2> "$t/err" | paste -sd' ' -
    grep -E 'not found|No such file|bad substitution' "$t/err"
  }
  echo Asia/Seoul > "$f"
  eq "새 홈: 바로 다음 명령부터 따라가고 되돌아온다" "20:10 06:10 20:10" "$(new "$when" "echo America/New_York > $f" "$when" "echo Asia/Seoul > $f" "$when")"
  eq "예전 홈: 블록이 한 번 더 읽어도 같다" "20:10 06:10" "$(new ". $root/guest/assets/linux/pocketop-timezone" "$when" "echo America/New_York > $f" "$when")"
  echo Asia/Seoul > "$f"
  # shellcheck disable=SC2016  # 안쪽 셸이 푼다
  eq "새 홈: 앞 명령의 결과(\$?·\$_·PIPESTATUS)를 건드리지 않는다" "1 a 1 0" "$(new false 'echo $?' 'true a' 'echo $_' 'false | true' 'echo ${PIPESTATUS[@]}')"
  eq "새 홈: PS0 을 자식에게 넘기지 않는다 (함수 없는 셸에서 명령마다 오류)" 0 "$(new "env | grep -c ^PS0=")"
else
  echo "건너뜀: 켜 둔 셸 (bash 5.3 이 없음, 우분투 26.04 의 것이 5.3)"
fi

if command -v node >/dev/null; then
  python3 - "$root/guest/rootfs/usr/share/plasma/plasmoids/io.github.gjaku1031.pocketop.bar/contents/ui/main.qml" > "$t/clock.js" <<'P'
import re, sys
s = open(sys.argv[1], encoding="utf-8").read()
m = re.search(r"^    function clock\(ms\) \{\n.*?^    \}\n", s, re.S | re.M)
print("let bar = null;\n" + m.group(0) + """
const H = 3600e3, summer = 1772953200000, winter = 1793512800000, out = [];
bar = { zone: [9 * H, 0, 9 * H] }; out.push(clock(1796469000000));
bar = { zone: [-5 * H, summer, -4 * H] }; out.push(clock(1772949540000), clock(summer - 60000), clock(summer));
bar = { zone: [-4 * H, winter, -5 * H] }; out.push(clock(winter - 60000), clock(winter));
bar = { zone: [9 * H, 0, 9 * H], days: ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"] }; out.push(clock(1796469000000));
bar = null; out.push(clock(1796469000000));
console.log(out.join("|"));""")
P
  eq "위젯 시계: 서울 | 뉴욕 여름 시간 시작 앞뒤 | 끝 앞뒤 | 앱이 영어 | 값이 오기 전엔 이 기계의 시간대" \
    "12.05 20:10 (토)|03.08 00:59 (일)|03.08 01:59 (일)|03.08 03:00 (일)|11.01 01:59 (일)|11.01 01:00 (일)|12.05 20:10 (Sat)|12.05 16:40 (토)" \
    "$(TZ=Asia/Kolkata node "$t/clock.js")"
else
  echo "건너뜀: 위젯 시계 (node 가 없음)"
fi
if [ "$fail" != 0 ]; then echo "timezone-test: 실패" >&2; exit 1; fi
echo "timezone-test: 통과"
