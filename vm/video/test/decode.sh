vainfo --display drm --device /dev/dri/renderD128 2>&1 | head -40
say() { echo "PT|$1|$2|$3"; }
for f in h264.mp4 hevc.mp4 vp9.webm av1.mp4; do
  s=$(date +%s%N)
  timeout 300 ffmpeg -v error -nostdin -init_hw_device vaapi=v:/dev/dri/renderD128 -hwaccel vaapi -hwaccel_device v -hwaccel_output_format vaapi -i /pt/$f \
    -vf hwdownload,format=nv12 -f framemd5 - 2>/tmp/err | grep -v '^#' | awk '{print $NF}' > /tmp/m
  same=$(paste -d' ' /pt/$f.md5 /tmp/m | awk '$1==$2' | wc -l) all=$(wc -l < /pt/$f.md5)
  say "$f" "$([ "$same" = "$all" ] && echo PASS || echo FAIL)" "같은 장 $same/$all, $((($(date +%s%N) - s) / 1000000))ms"
  head -5 /tmp/err
done
