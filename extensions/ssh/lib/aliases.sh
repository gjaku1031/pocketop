# shellcheck shell=bash
# 셸에서 머신 이름만 쳐도 붙게 한다. ~/.bashrc 의 우리 줄이 셸이 뜰 때마다 읽으므로, 머신을 더한 뒤 새 셸에서 바로 된다.
# ~/.ssh/config 의 Host 이름마다 alias 를 만든다. 건너뛰는 것: 와일드카드, 셸에 칠 수 없는 이름, 이미 있는 명령의 이름.
# 앱이 만들던 alias(deck-herdr …)는 바꿔 쓴다: 앱에서 이 확장으로 옮기는 사이에는 둘 다 있다.
# 앱이 그 alias 를 더는 만들지 않게 되면 (guest/assets/linux 의 deck-herdr 를 거둘 때) 아래의 deck-herdr 예외도 지운다
__pocketop_ssh_aliases() {
  local lib=/usr/local/lib/pocketop-ssh line kw rest name
  local -a names
  case :$PATH: in *":$lib/bin:"*) ;; *) PATH=$lib/bin:$PATH ;; esac
  [ -r "$HOME/.ssh/config" ] || return 0
  while IFS= read -r line || [ -n "$line" ]; do
    line=${line%%#*}
    read -r kw rest <<<"${line/=/ }"   # "Host a b" 와 "Host=a b"
    [[ ${kw,,} == host ]] || continue
    read -ra names <<<"$rest"
    for name in "${names[@]}"; do
      [[ $name =~ ^[A-Za-z0-9_][A-Za-z0-9_.-]*$ ]] || continue
      if type -t -- "$name" >/dev/null 2>&1 && [[ ${BASH_ALIASES[$name]:-} != deck-herdr\ * ]]; then continue; fi
      # shellcheck disable=SC2139  # 이름을 지금 풀어 넣는다
      alias "$name=$lib/go $name"
    done
  done <"$HOME/.ssh/config"
}
__pocketop_ssh_aliases
unset -f __pocketop_ssh_aliases
