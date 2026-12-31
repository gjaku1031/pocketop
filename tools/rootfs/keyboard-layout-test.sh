#!/bin/bash
# 게스트 데스크탑의 키보드 배열 도우미 (#30): guest/assets/linux/pocketop-keyboard-layout.sh 를 가짜 kwriteconfig6 로 돌린다. 폰 없이 1초.
# 가짜는 부른 인자를 한 줄씩 적는다. 진짜 KWin 이 --notify 를 받고 배열을 바꾸는 것은 Plasma 컨테이너에서 손으로 본 것이다 (PR #30 의 글).
# usage: tools/rootfs/keyboard-layout-test.sh   하나라도 틀리면 1
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
sh=$root/guest/assets/linux/pocketop-keyboard-layout.sh
t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
fail=0
eq() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: 바라는 것 '$2', 나온 것 '$3'"; fail=1; fi; }

mkdir -p "$t/bin" "$t/run"
cat > "$t/bin/kwriteconfig6" <<'F'
#!/bin/bash
[ -n "${FAKE_FAIL:-}" ] && exit 1
printf '%s|' "$@" >> "$FAKE_LOG"; echo >> "$FAKE_LOG"
F
cat > "$t/bin/busctl" <<'F'
#!/bin/bash
echo "알림:$DBUS_SESSION_BUS_ADDRESS:$3:$5" >> "$FAKE_LOG"
[ -z "${FAKE_NO_BUS:-}" ]
F
chmod +x "$t/bin/kwriteconfig6" "$t/bin/busctl"
log=$t/calls
# run <홈> <환경…> -- <인자…>: 그 홈에서 도우미를 돌리고 kwriteconfig6 가 받은 것을 한 줄로 (끝에 종료 값)
run() {
  local home=$t/$1; shift
  local env=(); while [ "$1" != -- ]; do env+=("$1"); shift; done; shift
  mkdir -p "$home"; : > "$log"
  env -u DBUS_SESSION_BUS_ADDRESS HOME="$home" PATH="$t/bin:$PATH" XDG_RUNTIME_DIR="$t/run" FAKE_LOG="$log" "${env[@]}" bash "$sh" "$@" 2>/dev/null
  local rc=$?
  echo "$(sed 's/--file|kxkbrc|--group|Layout|--key|//' "$log" | paste -sd' ' -) rc=$rc"
}
mark() { cat "$t/$1/.config/pocketop/keyboard-layout" 2>/dev/null; }

eq "넣은 적이 없고 미국 배열이면 아무것도 하지 않는다 (이 기능 전과 같다)" " rc=0" "$(run a -- us)"
eq "  표시도 남기지 않는다" "" "$(mark a)"
eq "독일어: Use, 변형(빈 값), 배열 차례로 쓴다" "Use|true| VariantList|| LayoutList|de| rc=0" "$(run a -- de)"
eq "  넣은 값을 적어 둔다" "de" "$(mark a)"
eq "같은 값이면 건드리지 않는다 (KDE 설정에서 사용자가 바꾼 배열을 덮지 않는다)" " rc=0" "$(run a -- de)"
eq "변형이 있는 배열" "Use|true| VariantList|fr| LayoutList|ch| rc=0" "$(run a -- ch:fr)"
eq "넣은 적이 있으면 미국 배열로도 되돌린다" "Use|true| VariantList|| LayoutList|us| rc=0" "$(run a -- us)"
eq "--live 인데 세션 버스가 없으면 파일만 쓴다" "Use|true| VariantList|dvorak| LayoutList|us| rc=0" "$(run a -- --live us:dvorak)"
echo "unix:path=/nowhere" > "$t/run/pocketop-session-bus"
eq "--live 이고 세션 버스 주소가 있으면 마지막 값(배열)에 알림을 붙이고, 그것이 사라져도 되게 한 번 더 알린다 (F-195)" "Use|true| VariantList|| LayoutList|--notify|se| 알림:unix:path=/nowhere:/kxkbrc:ConfigChanged rc=0" "$(run a -- --live se)"
eq "한 번 더 알리지 못해도 넣은 것이다" "Use|true| VariantList|| LayoutList|--notify|fi| 알림:unix:path=/nowhere:/kxkbrc:ConfigChanged rc=0 fi" "$(run a FAKE_NO_BUS=1 -- --live "fi") $(mark a)"
eq "--live 가 아니면 주소가 있어도 알리지 않는다 (KWin 이 뜨기 전)" "Use|true| VariantList|| LayoutList|dk| rc=0" "$(run a -- dk)"
eq "쓰지 못했으면 넣었다고 적지 않는다" " rc=1 dk" "$(run a FAKE_FAIL=1 -- no) $(mark a)"
for bad in "" "de;rm" "de:a:b" ":fr" "DE" "de fr"; do
  eq "이상한 값 '$bad' 은 쓰지 않는다" " rc=2" "$(run b -- "$bad")"
done
exit $fail
