#!/bin/bash
# 컨테이너 안 (tools/rootfs/browser-test.sh 가 부른다): 화면 없는 KWin 에서 저장소의 pocketop-browser 를 부른다. 결과는 열쇠=값 줄. 저장소는 /repo
set -u
export HOME=/root XDG_RUNTIME_DIR=/run/pocketop LANG=C.UTF-8 QT_QPA_PLATFORM=wayland
if [ "${1:-}" != in ]; then
  mkdir -p "$XDG_RUNTIME_DIR" ~/.config; chmod 700 "$XDG_RUNTIME_DIR"
  # 앱이 띄운 것은 SIGTERM 이 막혀 있다 (F-61)
  exec python3 -c 'import os, signal, sys; signal.pthread_sigmask(signal.SIG_BLOCK, [signal.SIGTERM]); os.execvp(sys.argv[1], sys.argv[1:])' \
    dbus-run-session -- bash "$0" in
fi
export XDG_CURRENT_DESKTOP=KDE KDE_SESSION_VERSION=6 KDE_FULL_SESSION=true XDG_MENU_PREFIX=plasma-
install -m 755 /repo/guest/assets/linux/pocketop-browser.sh /usr/local/bin/pocketop-browser
kwin_wayland --virtual --socket wayland-1 --no-lockscreen > /dev/null 2>&1 &
for _ in $(seq 100); do [ -S "$XDG_RUNTIME_DIR/wayland-1" ] && break; sleep 0.1; done
export WAYLAND_DISPLAY=wayland-1
export -p > "$XDG_RUNTIME_DIR/pocketop-session-env"
apps=/usr/share/applications
for b in firefox google-chrome; do
  # 브라우저처럼 떠 있는다: kstart 와 xdg-open 은 그래도 끝나야 한다
  printf '#!/bin/bash\necho "%s($*)" > /tmp/ran\nexec sleep 100\n' "$b" > "/usr/bin/$b"; chmod +x "/usr/bin/$b"
  printf '[Desktop Entry]\nType=Application\nName=%s\nExec=%s %%u\nMimeType=x-scheme-handler/http;x-scheme-handler/https;\n' "$b" "$b" > "$apps/$b.desktop"
done
default() { printf '[Default Applications]\nx-scheme-handler/http=%s.desktop\nx-scheme-handler/https=%s.desktop\n' "$1" "$1" > ~/.config/mimeapps.list; kbuildsycoca6 > /dev/null 2>&1; }
# went <초> <명령…>: 띄운 브라우저와 인자, 그 안에 끝났는지
went() {
  local limit=$1 p s=stuck; shift; rm -f /tmp/ran
  "$@" > /dev/null 2>&1 & p=$!
  for _ in $(seq $((limit * 5))); do kill -0 $p 2> /dev/null || { s="done"; break; }; sleep 0.2; done
  for _ in $(seq 10); do [ -e /tmp/ran ] && break; sleep 0.2; done
  [ "$s" = "done" ] || kill -KILL $p
  echo "$([ -e /tmp/ran ] && echo "$(cat /tmp/ran) ")$s"
}
url='https://example.com/?a=1&b=2'
default firefox
echo "kstart_suffix=$(went 8 kstart --application firefox.desktop)"
for b in firefox google-chrome; do
  default $b
  echo "$b=$(went 15 pocketop-browser)"
  echo "${b}_url=$(went 15 pocketop-browser "$url")"
  echo "${b}_outside=$(went 15 env -i HOME=$HOME PATH="$PATH" XDG_RUNTIME_DIR=$XDG_RUNTIME_DIR pocketop-browser "$url")"
done
rm $apps/{firefox,google-chrome}.desktop; default gone
echo "none=$(went 40 pocketop-browser)"
echo "left=$(pgrep -xc kstart)"
