#!/bin/sh
# 머신 모니터링 함수 (#372): 데스크탑 위 막대의 머신 칩·머신 창·연결 창이 머신의 /proc 를 읽는다.
# 원본: 저장소 guest/assets/linux/deck-machine-probe — 앱이 APK 에서 읽어 넣는다 (머신에도 게스트에도 깔지 않는다).
# 앱(connect/MachineLink)은 머신마다 오래 사는 `ssh <머신> sh -s` 하나를 띄우고 표준 입력으로 이 파일(함수 정의)을 먼저 넣은 뒤,
# 값이 필요할 때마다 `deck_probe <폰 Tailscale IP>` 한 줄을, 지연을 잴 때는 `echo deckpong` 한 줄을 넣는다.
# 매번 로그인하지 않으려고 연결을 붙여 둔다 (ssh ControlMaster 는 폰 앱 샌드박스가 link() 를 막아 못 쓴다, 12-05 실기).
# 출력은 "@이름" 줄로 나뉜 칸들이고 "@end" 로 끝난다. Java 가 읽는다 (connect/MachineStats). 칸을 바꾸면 그쪽 해석과 시험도 같이.
#  @t0·@t1: 0.5초 사이를 둔 두 번의 /proc/stat cpu 줄·/proc/net/dev·/proc/uptime (CPU 사용률·망 속도를 그 사이로 잰다)
#  @mem·@load·@disk·@os: 메모리·스왑, load, / 디스크, OS 이름
#  @herdr: 도는 herdr 세션 수 (herdr 가 없으면 빈 칸)
#  @ts-self·@ts-peer: tailscale status 의 첫 줄(이 머신)과 폰 IP 의 줄 (tailscale 이 없으면 빈 칸)
# 어느 칸이 실패해도 다음 칸은 나온다 (2>/dev/null): 리눅스가 아닌 머신이면 Java 쪽에서 빈 값이 된다.
#
# herdr 알림의 패인 찾기 (#388): 같은 연결로 `deck_agents` 한 줄.
#  deck_agents: @agents 아래 `herdr agent list`, @workspaces 아래 `herdr workspace list`, @panes 아래 `herdr pane list`,
#   @tabs 아래 `herdr tab list` (각 JSON 한 줄), @mute 아래 폰 알림을 끈 패인 이름들(~/.config/deck/alert-mute, 한 줄에 하나), @end.
#   Java 는 connect/AgentList. 사용자가 붙인 패인 이름(`herdr pane rename`)은 pane list 의 label 에만 있다 (#388).
#  deck_agent_focus <pane_id>: `herdr agent focus <pane_id>` 의 끝 코드를 "@focus <코드>" 로, @end. 폰 오른쪽 칸의 알림 줄을 누를 때만 (#195).
#  deck_mute add|del '<이름>': 그 목록 파일에 이름 한 줄을 넣거나 뺀다. @result 아래 결과 한 낱말, 이어서 deck_agents 의 출력 (고친 뒤의 것).
#   added·same(이미 있음)·full(deck_agents 가 읽는 200줄이 찼음), removed·none(없음), fail. Java 는 connect/MachineAlerts.

# shellcheck disable=SC2317,SC2329  # 앱이 표준 입력으로 부른다 (shellcheck 판에 따라 번호가 다르다)
deck_snap() {
  echo "@stat"
  grep '^cpu' /proc/stat 2>/dev/null
  echo "@net"
  cat /proc/net/dev 2>/dev/null
  echo "@uptime"
  cat /proc/uptime 2>/dev/null
}

# 머신의 herdr 실행 파일 (PATH 에 없으면 설치 기본 자리)
# shellcheck disable=SC2317,SC2329
deck_herdr_bin() {
  command -v herdr 2>/dev/null || echo "$HOME/.local/bin/herdr"
}

# shellcheck disable=SC2317,SC2329
deck_probe() {
  echo "@t0"
  deck_snap
  sleep 0.5
  echo "@t1"
  deck_snap
  echo "@mem"
  grep -E '^(MemTotal|MemAvailable|SwapTotal|SwapFree):' /proc/meminfo 2>/dev/null
  echo "@load"
  cat /proc/loadavg 2>/dev/null
  echo "@disk"
  df -Pk / 2>/dev/null | tail -n 1
  echo "@os"
  if [ -r /etc/os-release ]; then
    # shellcheck disable=SC1091  # 머신의 파일
    (. /etc/os-release && echo "${PRETTY_NAME:-}")
  else
    uname -sr 2>/dev/null
  fi
  echo "@herdr"
  deck_h=$(deck_herdr_bin)
  if [ -x "$deck_h" ]; then
    "$deck_h" session list 2>/dev/null | grep -c ' running '
  fi
  echo "@ts-self"
  if command -v tailscale >/dev/null 2>&1; then
    tailscale status 2>/dev/null | head -n 1
    echo "@ts-peer"
    if [ -n "${1:-}" ]; then
      tailscale status 2>/dev/null | grep -F "$1 " | head -n 1
    fi
  fi
  echo "@end"
}

# shellcheck disable=SC2317,SC2329
deck_agents() {
  deck_h=$(deck_herdr_bin)
  echo "@agents"
  if [ -x "$deck_h" ]; then "$deck_h" agent list 2>/dev/null | tr -d '\n'; echo; fi
  echo "@workspaces"
  if [ -x "$deck_h" ]; then "$deck_h" workspace list 2>/dev/null | tr -d '\n'; echo; fi
  echo "@panes"
  if [ -x "$deck_h" ]; then "$deck_h" pane list 2>/dev/null | tr -d '\n'; echo; fi
  echo "@tabs"
  if [ -x "$deck_h" ]; then "$deck_h" tab list 2>/dev/null | tr -d '\n'; echo; fi
  echo "@mute"
  # @ 로 시작하는 줄은 칸 이름과 섞이니 뺀다. grep 이 마지막 줄바꿈을 채운다
  grep -v '^[[:space:]]*@' "$HOME/.config/deck/alert-mute" 2>/dev/null | head -n 200
  echo "@end"
}

# shellcheck disable=SC2317,SC2329
deck_agent_focus() {
  deck_h=$(deck_herdr_bin)
  if [ -x "$deck_h" ]; then
    "$deck_h" agent focus "$1" >/dev/null 2>&1
    echo "@focus $?"
  else
    echo "@focus 127"
  fi
  echo "@end"
}

# 다른 줄·주석은 그대로 두고, 옆에 다 쓴 새 파일로 한 번에 바꾼다 (알림 쪽이 반쪽을 읽지 않게). 바꿀 것이 없으면 쓰지 않는다.
# 이름은 환경 변수로 넘긴다 (awk -v 는 역슬래시를 풀어 쓴다)
# shellcheck disable=SC2317,SC2329
deck_mute_edit() (
  LC_ALL=C
  DECK_NAME=$2
  export LC_ALL DECK_NAME
  f=$HOME/.config/deck/alert-mute
  if [ -L "$f" ]; then f=$(readlink -f "$f") || exit 1; fi
  if [ -e "$f" ]; then
    # 읽지 못하는 파일을 빈 목록으로 보고 덮지 않는다
    [ -f "$f" ] && [ -r "$f" ] && [ -w "$f" ] || exit 1
    src=$f
  else
    src=/dev/null
  fi
  # 이름이 있나 · deck_agents 가 세는 줄 수
  seen=$(awk '{ t = $0; gsub(/^[ \t\r]+|[ \t\r]+$/, "", t); if ((t "") == (ENVIRON["DECK_NAME"] "")) hit = 1
    if (t !~ /^@/) n++ } END { print (hit ? "yes" : "no"), n + 0 }' "$src") || exit 1
  case "$1 $seen" in
    "add yes "*) echo same; exit 0 ;;
    "del no "*) echo none; exit 0 ;;
    "add no "*) [ "${seen#no }" -lt 200 ] || { echo full; exit 0; } ;;
  esac
  mkdir -p "${f%/*}" || exit 1
  tmp=$f.deck-$$
  trap 'rm -f "$tmp"' EXIT
  if [ "$src" = "$f" ]; then cp -p "$f" "$tmp" || exit 1; fi   # 권한을 그대로
  awk -v op="$1" '{ t = $0; gsub(/^[ \t\r]+|[ \t\r]+$/, "", t)
    if (op == "del" && (t "") == (ENVIRON["DECK_NAME"] "")) next
    print } END { if (op == "add") print ENVIRON["DECK_NAME"] }' "$src" > "$tmp" || exit 1
  mv -f "$tmp" "$f" || exit 1
  if [ "$1" = add ]; then echo added; else echo removed; fi
)

# shellcheck disable=SC2317,SC2329
deck_mute() {
  echo "@result"
  deck_mute_edit "$1" "$2" 2>/dev/null || echo fail
  deck_agents
}
