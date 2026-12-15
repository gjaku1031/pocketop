#!/bin/bash
# guest/assets/linux/pocketop-herdr 시험 (#445): herdr TUI 가 어떻게 끝나든(정상·kill) 바깥 터미널의 입력·화면 방식을 되돌리는지.
# 가짜 herdr(~/.local/bin/herdr)가 kitty 키보드를 켜고 끝난다. pty 는 util-linux script 로 만든다 (pocketop-herdr 는 [ -t 1 ] 일 때만 되돌린다).
# check 의 식은 나중에 eval 로 펼친다 (작은따옴표가 맞다)
# shellcheck disable=SC2016,SC2034,SC2317,SC2329  # eval 안에서 쓰는 변수·함수
set -u
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
HERDR=$ROOT/guest/assets/linux/pocketop-herdr
command -v script >/dev/null || { echo "건너뜀: script(util-linux) 없음"; exit 0; }
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/home/.local/bin" "$T/bin" "$T/run"
# 머신 설정 확인(뒤에서 도는 ssh)은 닿지 않는 것으로
printf '#!/bin/sh\nexit 255\n' > "$T/bin/ssh"
# 가짜 herdr: kitty 키보드 켜기(CSI > 1 u) 뒤 HERDR_END 대로 끝남 (ok = 0, kill = 스스로 SIGKILL)
cat > "$T/home/.local/bin/herdr" <<'H'
#!/bin/bash
printf '\033[>1uHERDR-RAN'
[ "${HERDR_END:-ok}" = kill ] && kill -9 $$
exit 0
H
chmod +x "$T/bin/ssh" "$T/home/.local/bin/herdr"
# 이름이 herdr 면 CLI 갈래. 저장소 사본은 실행 권한이 없어(앱이 깔며 준다) bash 로 부른다
ln -s "$HERDR" "$T/bin/herdr"
RESTORE=$'\033[=0;1u'
fail=0
check() { if eval "$1"; then echo "ok   $2"; else echo "FAIL $2"; fail=1; fi; }
run() { # run <HERDR_END> <명령...>: pty 안에서 돌린 출력이 $T/out
  local end=$1; shift
  HERDR_END=$end HOME=$T/home PATH="$T/bin:$PATH" POCKETOP_HERDR_MARK=$T/run/herdr-target POCKETOP_HERDR_PTY='' \
    script -qec "$(printf '%q ' "$@")" /dev/null > "$T/out" 2>&1 </dev/null
}
has() { grep -qF -- "$1" "$T/out"; }

run ok bash "$HERDR" dev
check 'has HERDR-RAN && has "$RESTORE"' "머신에 붙은 herdr 가 정상으로 끝나면 kitty 키보드 등을 되돌린다"
check '[ "$(grep -oF -- "$RESTORE" "$T/out" | wc -l)" = 1 ]' "되돌리는 줄은 한 번만"
check '[ ! -s "$T/run/herdr-target" ]' "끝나면 붙은 herdr 표시도 지운다"

run kill bash "$HERDR" dev
check 'has HERDR-RAN && has "$RESTORE"' "herdr 가 kill 로 끝나도 되돌린다 (12-07 실기: 셸에 1:3u 가 샘)"

run ok bash "$T/bin/herdr" workspace list
check 'has HERDR-RAN && ! has "$RESTORE"' "CLI(herdr workspace list)는 터미널을 건드리지 않는다"

run ok bash -c "bash $(printf %q "$HERDR") dev > $(printf %q "$T/file")"
check '! grep -qF -- "$RESTORE" "$T/file"' "바깥이 터미널이 아니면 되돌리는 줄을 내지 않는다"

# 확장 ssh 로 넘긴 뒤 (~/.bashrc 의 앱 블록이 없다): 전에 열어 둔 셸의 alias 와 herdr 도 확장으로 붙는다
mkdir -p "$T/ext"
printf '#!/bin/sh\necho "EXT-GO $*"\n' > "$T/ext/go"
chmod +x "$T/ext/go"
export POCKETOP_SSH_LIB=$T/ext
printf '# >>> Pocketop: herdr alias (Pocketop 이 고쳐 씀) >>>\n' > "$T/home/.bashrc"
run ok bash "$HERDR" dev
check 'has HERDR-RAN && ! has EXT-GO' "확장을 까는 중이면(앱의 블록이 아직 있음) 하던 대로 붙는다"
: > "$T/home/.bashrc"
run ok bash "$HERDR" dev
check 'has "EXT-GO --herdr --remote dev" && ! has HERDR-RAN' "넘긴 뒤에는 옛 alias 도 확장으로 붙는다"
run ok bash "$T/bin/herdr" workspace list
check 'has "EXT-GO --herdr workspace list"' "넘긴 뒤의 herdr 도 인자 그대로 확장으로"
rm "$T/ext/go"
run ok bash "$HERDR" dev
check 'has HERDR-RAN' "확장을 지웠으면 하던 대로 붙는다"

[ $fail = 0 ] && echo "모두 통과"
exit $fail
