# shellcheck shell=bash
va() { vainfo --display drm --device /dev/dri/renderD128 2>&1; }
va | head -40
# 폰의 칩이 VP9 만 풀면 그것만 보인다
/pt/pocketop-video vp9 > /dev/null
say vp9-only "$([ "$(set -a; . /run/pocketop/video.conf; va | grep -o 'Profile.*VLD' | cut -d: -f1 | tr -d ' ')" = ProfileVP9Profile0 ] && echo PASS || echo FAIL)" "$(set -a; . /run/pocketop/video.conf; va | grep -c VLD) 가지"
/pt/pocketop-video h264 hevc vp9 av1 > /dev/null
for f in h264.mp4 hevc.mp4 vp9.webm av1.mp4 av1-live.mp4; do
  s=$(date +%s%N)
  timeout 300 ffmpeg -v error -nostdin -init_hw_device vaapi=v:/dev/dri/renderD128 -hwaccel vaapi -hwaccel_device v -hwaccel_output_format vaapi -i /pt/$f \
    -vf hwdownload,format=nv12 -f framemd5 - 2>/tmp/err | grep -v '^#' | awk '{print $NF}' > /tmp/m
  same=$(paste -d' ' /pt/$f.md5 /tmp/m | awk '$1==$2' | wc -l) got=$(wc -l < /tmp/m)
  say "$f" "$([ "$same" = 90 ] && [ "$got" = 90 ] && echo PASS || echo FAIL)" "같은 장 $same/90, 푼 장 $got, $((($(date +%s%N) - s) / 1000000))ms"
  head -5 /tmp/err
done
# 되읽는 연결은 하나를 계속 쓴다. 오래 쉬면 데몬이 닫으므로, 다시 이어 읽는지도 본다
timeout 300 ffmpeg -v error -nostdin -init_hw_device vaapi=v:/dev/dri/renderD128 -hwaccel vaapi -hwaccel_device v -hwaccel_output_format vaapi -stream_loop 3 -i /pt/vp9.webm \
  -vf hwdownload,format=nv12 -flush_packets 1 -f framemd5 - 2>/tmp/err > /tmp/r & t=$!
for _ in $(seq 300); do [ "$(wc -l < /tmp/r)" -gt 120 ] && break; sleep 0.1; done
kill -STOP $(pgrep -x ffmpeg); n=$(grep -vc '^#' /tmp/r) conns=$(find /proc/$(pgrep -x ffmpeg)/fd -lname 'socket:*' | wc -l); sleep 12; pkill -CONT -x ffmpeg; wait $t
same=$(for _ in 1 2 3 4; do cat /pt/vp9.webm.md5; done | paste -d' ' - <(grep -v '^#' /tmp/r | awk '{print $NF}') | awk '$1==$2' | wc -l)
say pause "$([ "$same" = 360 ] && [ "$n" -lt 360 ] && [ "$conns" -le 2 ] && echo PASS || echo FAIL)" "$n 장에서 12초 쉰 뒤에도 같은 장 $same/360, 연결 $conns 개: $(head -c 300 /tmp/err | tr '\n|' '  ')"
