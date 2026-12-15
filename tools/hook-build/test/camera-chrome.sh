#!/bin/bash
# 진짜 Chromium 이 훅 아래에서 가짜 V4L2 카메라를 찾고 찍는지 (#420 실기 12-06: ffmpeg 은 되는데 Chrome 은 장치를 못 찾았다).
# CI 에는 없고 손으로 돌린다: aarch64 리눅스에 Chromium 이 있어야 한다 (CHROME=경로, 없으면 Playwright 의 chromium 을 찾는다).
# 브라우저 프로세스에만 훅을 건다 (--no-sandbox 의 Chrome 은 장치 찾기·찍기를 브라우저 프로세스에서 한다). 자식은 이 기계의 그대로 돈다.
# 보는 것: navigator.mediaDevices.enumerateDevices 에 videoinput 'Pocketop Camera', getUserMedia({video:true}) 가 그 장치로 성공하고
# 트랙 크기가 앱이 알린 크기 — 가로 1280x720, 세로 720x1280 (#420: 세로를 고른 뒤 다음에 열면 세로 크기).
# usage: camera-chrome.sh <libddnatv-hook.so>
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
chrome=${CHROME:-$(find "$HOME/.cache/ms-playwright" -path "*/chromium-*/chrome-linux*/chrome" -type f 2>/dev/null | sort | tail -1 || true)}
[ -x "$chrome" ] || { echo "skip: Chromium 없음 (CHROME=경로)"; exit 0; }
t=$(mktemp -d); app_pid=
cleanup() { [ -z "$app_pid" ] || kill "$app_pid" 2>/dev/null || true; rm -rf "$t"; }
trap cleanup EXIT
root=$t/root
mkdir -p "$root/run/pocketop" "$root/tmp" "$root/home/ubuntu"
for d in usr etc opt var; do ln -s "/$d" "$root/$d"; done
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"; ln -s "$(dirname "$chrome")" "$root/chrome"
cat > "$root/page.html" <<'HTML'
<html><body><script>
(async () => {
  const o = [];
  try { const d = await navigator.mediaDevices.enumerateDevices(); o.push('ENUM ' + d.filter(x => x.kind == 'videoinput').map(x => x.label).join(',')); }
  catch (e) { o.push('ENUMERR ' + e); }
  try { const s = await navigator.mediaDevices.getUserMedia({video: true}); const t = s.getVideoTracks()[0], g = t.getSettings();
        o.push('GUM ' + t.label + ' ' + g.width + 'x' + g.height); }
  catch (e) { o.push('GUMERR ' + e.name); }
  console.log('RESULT ' + o.join(' ;; '));
})();
</script></body></html>
HTML
gcc -O2 -o "$t/fake-app" "$here/camera-fake-app.c" -lpthread
fail=0
# run <가로> <세로>: 앱 흉내가 그 크기를 알리고, Chrome 이 그 크기로 찍는지
run() {
  local w=$1 h=$2 res
  rm -f "$root/run/pocketop/camera.sock"; : > "$t/app.log"
  "$t/fake-app" "$root/run/pocketop/camera.sock" "$w" "$h" "$t/app.log" & app_pid=$!
  for _ in $(seq 50); do grep -qs ready "$t/app.log" && break; sleep 0.1; done
  rm -rf "$root/tmp/prof"
  timeout 40 env DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root/chrome/chrome" LD_PRELOAD="$hook" GLIBC_TUNABLES=glibc.pthread.rseq=0 \
    DDNATV_CAMERA_SOCKET=/run/pocketop/camera.sock HOME=/home/ubuntu "$root/chrome/chrome" --headless=new --no-sandbox --use-fake-ui-for-media-stream \
    --enable-logging=stderr --v=0 --remote-debugging-port=0 --user-data-dir=/tmp/prof file:///page.html > "$t/chrome.log" 2>&1 || true
  kill "$app_pid" 2>/dev/null || true; wait "$app_pid" 2>/dev/null || true; app_pid=
  res=$(grep -o 'RESULT [^"]*' "$t/chrome.log" | head -1 || true)
  if [[ $res == *"ENUM Pocketop Camera"* && $res == *"GUM Pocketop Camera ${w}x${h}"* ]] && grep -qE '^(gone|off) [1-9]' "$t/app.log"; then
    echo "ok   ${w}x${h}: $res"
  else
    echo "FAIL ${w}x${h}: ${res:-RESULT 없음}"; sed 's/^/  app | /' "$t/app.log"; grep -E 'ERROR|pocketop-camera' "$t/chrome.log" | grep -v dbus | head -20 | sed 's/^/  chrome | /'; fail=1
  fi
}
run 1280 720
run 720 1280
if [ "$fail" != 0 ]; then echo "camera-chrome: 실패"; exit 1; fi
echo "camera-chrome: 모두 통과"
