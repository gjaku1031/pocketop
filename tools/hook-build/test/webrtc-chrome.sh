#!/bin/bash
# 진짜 Chromium 이 폰 흉내와 훅 아래에서 WebRTC 로 연결되는지 (F-187). 한 페이지 안의 RTCPeerConnection 둘을 잇는다.
# CI 에는 없고 손으로 돌린다: aarch64 리눅스에 Chromium 이 있어야 한다 (CHROME=경로, 없으면 Playwright 의 것을 찾는다). lo 말고 주소가 있는 장치가 있어야 한다.
# 폰 흉내(webrtc-test.c 의 android)는 Chrome 의 모든 프로세스에 걸린다.
# usage: webrtc-chrome.sh <libddnatv-hook.so>
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
chrome=${CHROME:-$(find "$HOME/.cache/ms-playwright" \( -name chrome -o -name chrome-headless-shell -o -name headless_shell \) -type f 2>/dev/null | sort | tail -1 || true)}
[ -x "$chrome" ] || { echo "skip: Chromium 없음 (CHROME=경로)"; exit 0; }
t=$(mktemp -d)
trap 'rm -rf "$t"' EXIT
root=$t/root
mkdir -p "$root/tmp" "$root/home/ubuntu" "$root/tmp/shm"   # 훅은 /dev/shm 을 /tmp/shm 으로 보낸다
cp "$hook" "$root/hook.so"   # 폰처럼 rootfs 안에: 자식 프로세스에도 실린다
for d in usr etc opt var; do ln -s "/$d" "$root/$d"; done
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"; ln -s "$(dirname "$chrome")" "$root/chrome"
gcc -O2 -static -DFILTER -o "$t/webrtc-filter" "$here/webrtc-test.c"
cat > "$root/page.html" <<'HTML'
<html><body><script>
(async () => {
  const a = new RTCPeerConnection({iceServers: []}), b = new RTCPeerConnection({iceServers: []});
  let n = 0;
  a.onicecandidate = e => { if (e.candidate && e.candidate.candidate) { n++; b.addIceCandidate(e.candidate); } };
  b.onicecandidate = e => { if (e.candidate && e.candidate.candidate) a.addIceCandidate(e.candidate); };
  a.createDataChannel('x');
  await a.setLocalDescription(); await b.setRemoteDescription(a.localDescription);
  await b.setLocalDescription(); await a.setRemoteDescription(b.localDescription);
  for (let i = 0; i < 80 && a.connectionState != 'connected'; i++) await new Promise(r => setTimeout(r, 100));
  console.log('RESULT ' + a.connectionState + ' gather=' + a.iceGatheringState + ' candidates=' + n + ' online=' + navigator.onLine);
})();
</script></body></html>
HTML
fail=0
# run <이름> <막기>
run() {
  local res rc=0
  rm -rf "$root/tmp/prof"
  timeout 30 "$t/webrtc-filter" "$2" /usr/bin/env DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root/chrome/${chrome##*/}" LD_PRELOAD="$root/hook.so" GLIBC_TUNABLES=glibc.pthread.rseq=0 \
    HOME=/home/ubuntu "$root/chrome/${chrome##*/}" --headless=new --no-sandbox --enable-logging=stderr --v=0 --remote-debugging-port=0 --user-data-dir=/tmp/prof \
    file:///page.html > "$t/chrome.log" 2>&1 || rc=$?
  res=$(grep -o 'RESULT [^"]*' "$t/chrome.log" | head -1 || true)
  if [[ $res == "RESULT connected "* ]]; then
    echo "ok   $1: $res"
  else
    echo "FAIL $1: ${res:-RESULT 없음 (끝 $rc)}"; grep -E 'ERROR|NETLINK' "$t/chrome.log" | grep -v dbus | head -20 | sed 's/^/  chrome | /' || true; fail=1
  fi
}
run "막지 않으면" none
run "막히면" android
if [ "$fail" != 0 ]; then echo "webrtc-chrome: 실패"; exit 1; fi
echo "webrtc-chrome: 모두 통과"
