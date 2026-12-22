#!/bin/bash
# pocketop-desktop-remove 가 무엇을 지우고 남기는지 (#17). 가짜 apt·dpkg 로 본다: 우분투·폰 없이, 1초.
#  - 데스크탑 전부터 있던 것(status.before-desktop)과 전부터 autoremove 후보이던 것은 건드리지 않는다
#  - 데스크탑은 지우고, 끊겼다 다시 돌아도 처음에 적은 후보를 쓴다
#  - 사람이 깐 프로그램(여기서는 브라우저 google-chrome-stable)은 이름을 모르고 남긴다 (결정 108·112)
#  - 지운 앱 목록과 그 apt 규칙도 지운다 (결정 104)
#  - 앱의 Wine 이 켜져 있으면(켜다 끊긴 것도) 먼저 끈다 (pocketop-wine-remove)
# usage: tools/rootfs/desktop-remove-test.sh   하나라도 틀리면 1
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
fail=0
mkdir -p "$t/bin" "$t/state"
# 깔린 것은 $t/installed 한 줄에 하나, 한 일은 $t/did
cat > "$t/bin/dpkg-query" <<'S'
#!/bin/bash
shift 2; for p in "$@"; do grep -qx "$p" "$T/installed" && echo "installed $p"; done; exit 0
S
cat > "$t/bin/apt-get" <<'S'
#!/bin/bash
[ "$1" != -o ] || shift 2   # 잠금을 기다리는 옵션
case "$*" in
  "-s autoremove") while read -r p; do grep -qx "$p" "$T/installed" && echo "Remv $p [1]"; done < "$T/orphans"; exit 0 ;;
  "purge -y "*) shift 2; echo "purge $*" >> "$T/did"; [ ! -e "$T/break" ] || { rm "$T/break"; exit 100; }
     for p in "$@"; do sed -i "/^$p\$/d" "$T/installed"; done; grep -qx plasma-workspace "$T/installed" || rm -f "$T/startplasma" ;;
esac
S
cat > "$t/bin/apt-mark" <<'S'
#!/bin/bash
[ "$1" != auto ] || { shift; echo "auto $*" >> "$T/did"; printf '%s\n' "$@" >> "$T/orphans"; sed -i '/^libused$/d' "$T/orphans"; }
S
printf '#!/bin/sh\n' > "$t/bin/dpkg"
# 앱의 Wine 끄기 흉내: 부른 것을 적고, 스크립트처럼 끝에 제 목록을 지운다
# shellcheck disable=SC2016  # 흉내 스크립트 안에서 풀린다
printf '#!/bin/sh\necho wine-remove >> "$T/did"; rm -f "$POCKETOP_STATE/wine-packages"\n' > "$t/bin/wine-remove"
chmod +x "$t/bin"/*
setup() {
  printf '%s\n' bash jq kwin-wayland plasma-workspace google-chrome-stable dolphin libused oldorphan language-pack-ko > "$t/installed"
  echo oldorphan > "$t/orphans"; : > "$t/did"; touch "$t/startplasma" "$t/state/desktop-installed"
  printf '%s\n' bash dolphin kwin-wayland libused plasma-workspace > "$t/state/desktop-packages"
  printf 'Package: bash\nStatus: install ok installed\n' > "$t/state/status.before-desktop"
  echo kate > "$t/state/removed-apps"; echo 'Package: kate' > "$t/pin"
}
run() { T=$t PATH=$t/bin:$PATH POCKETOP_WINE_REMOVE=$t/bin/wine-remove POCKETOP_STATE=$t/state POCKETOP_PIN=$t/pin POCKETOP_DESKTOP_BIN=$t/startplasma bash "$root/guest/rootfs/usr/local/sbin/pocketop-desktop-remove" > "$t/log" 2>&1; }
same() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: '$3' (바란 것 '$2')"; cat "$t/log"; fail=1; fi; }
left="bash jq google-chrome-stable libused oldorphan"

setup; run; same "끝까지 돈다" 0 $?
same "남는 것: 전부터 있던 것·직접 깐 것(브라우저 포함)·그것이 쓰는 것" "$left" "$(tr '\n' ' ' < "$t/installed" | sed 's/ $//')"
same "전부터 있던 것은 저절로 깔린 것으로 표시하지 않는다" 0 "$(grep -c 'auto.*bash' "$t/did")"
same "사람이 깐 브라우저를 지우지도 표시하지도 않는다" 0 "$(grep -c chrome "$t/did")"
same "표시와 목록을 지운다" "" "$(ls "$t/state")"
same "지운 앱 목록과 apt 규칙을 지운다" ":" "$(test ! -e "$t/state/removed-apps" || echo removed-apps):$(ls "$t/pin" 2>/dev/null)"
run; same "목록이 없으면 아무것도 하지 않고 1" 1 $?
same "Wine 이 꺼져 있으면 Wine 끄기를 부르지 않는다" 0 "$(grep -c wine-remove "$t/did")"

setup; echo pkt > "$t/state/wine-packages"
run; same "Wine 이 켜져 있어도 끝까지 돈다" 0 $?
same "Wine 을 먼저 끈다" "wine-remove" "$(head -1 "$t/did")"

setup; sed -i '/^kwin-wayland$\|^plasma-workspace$/d' "$t/installed"; rm "$t/startplasma"; touch "$t/break"
run; same "마지막 단계가 끊기면 실패" 100 $?
same "끊기면 목록을 남긴다" 1 "$(grep -c '^bash$' "$t/state/desktop-packages")"
run; same "다시 돌면 끝난다" 0 $?
same "다시 돌아도 남는 것이 같다" "$left" "$(tr '\n' ' ' < "$t/installed" | sed 's/ $//')"

# 까는 쪽과 지우는 쪽의 꾸러미 목록이 맞는지: 까는 쪽에 더하고 지우는 쪽을 잊으면 데스크탑을 지운 뒤에도 남는다
S=$root/guest/rootfs/usr/local/sbin
# 스크립트의 배열 하나를 한 줄에 하나씩: array <스크립트> <이름>
array() { bash -c "$(awk -v n="$2=(" 'index($0, n) == 1 { on = 1 } on { print } on && /\)$/ { exit }' "$S/$1"); printf '%s\n' \"\${$2[@]}\"" | sort; }
: > "$t/log"
same "묶는 꾸러미 HOLD 가 깔기와 지우기에서 같다" "$(array pocketop-desktop-install HOLD)" "$(array pocketop-desktop-remove HOLD)"
same "KWin 바꾸기의 KWIN 은 모두 HOLD 에 있다" "" "$(comm -23 <(array pocketop-kwin-install KWIN) <(array pocketop-desktop-install HOLD))"
# 팩 밖에서 까는 것: EXTRA, Mesa deb 의 이름, 번역 꾸러미
translated=$(grep -o 'install -y --no-install-recommends language-pack.*||' "$S/pocketop-desktop-install" | grep -o 'language-pack[a-z-]*')
ours=$({ array pocketop-desktop-install EXTRA; array pocketop-desktop-install MESA | sed 's/_.*//'; echo "$translated"; } | sort)
same "번역 꾸러미를 읽었다" 2 "$(wc -l <<< "$translated")"
# 번역 꾸러미가 끌고 오는 -base 는 까는 쪽에 이름이 없다
same "팩 밖에서 깐 것이 지우는 쪽의 OURS 와 같다" "$ours" "$(array pocketop-desktop-remove OURS | grep -v -- '-base$')"
exit $fail
