export VK_DRIVER_FILES=/pt/mesa/virtio_icd.json
cat /pt/mesa/virtio_icd.json; 
sed 's#"library_path": *"[^"]*"#"library_path": "/pt/mesa/libvulkan_virtio.so"#' /pt/mesa/virtio_icd.json > /run/icd.json; export VK_DRIVER_FILES=/run/icd.json
say() { echo "PT|$1|$2|$3"; }
for f in h264.mp4 vp9.webm; do
  s=$(date +%s%N)
  timeout 400 ffmpeg -v warning -nostdin -init_hw_device vaapi=v:/dev/dri/renderD128 -init_hw_device vulkan=vk -filter_hw_device vk -hwaccel vaapi -hwaccel_device v -hwaccel_output_format vaapi -i /pt/$f \
    -frames:v 30 -vf hwmap,format=vulkan,hwdownload,format=nv12 -f framemd5 - 2>/tmp/err | grep -v '^#' | awk '{print $NF}' > /tmp/m
  same=$(head -30 /pt/$f.md5 | paste -d' ' - /tmp/m | awk '$1==$2' | wc -l)
  say "gpu-$f" "$([ "$same" = 30 ] && echo PASS || echo FAIL)" "GPU 가 읽은 그림이 같은 장 $same/30, $((($(date +%s%N) - s) / 1000000))ms"
  tail -12 /tmp/err
done
