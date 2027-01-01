# Chrome 이 네 코덱을 어느 해독기로 푸는지, 그림이 CPU 해독과 같은지, GPU 프로세스의 울타리가 켜져 있는지 (ROOT=chrome.ext4, 게스트 2048MB)
say() { echo "PT|$1|$2|$3"; }
sed 's#"library_path": *"[^"]*"#"library_path": "/pt/mesa/libvulkan_virtio.so"#' /pt/mesa/virtio_icd.json > /run/icd.json
chmod 666 /dev/dri/renderD128; chmod 755 /run /pt; mkdir -p /run/u /run/shots; chown 1000:1000 /run/u /run/shots; chmod 700 /run/u; chmod 1777 /tmp /dev/shm
export XDG_RUNTIME_DIR=/run/u WAYLAND_DISPLAY=pt VK_DRIVER_FILES=/run/icd.json MESA_LOADER_DRIVER_OVERRIDE=zink D3D_ALWAYS_SOFTWARE=1 DBUS_SESSION_BUS_ADDRESS=disabled: XDG_SESSION_TYPE=wayland
as() { setpriv --reuid 1000 --regid 1000 --clear-groups env HOME=/run/u "$@"; }
as weston --backend=headless --renderer=gl --socket=pt --width=1280 --height=720 --idle-time=0 --log=/run/u/weston.log > /run/u/weston.out 2>&1 & w=$!
for i in $(seq 300); do [ -S /run/u/pt ] && break; sleep 0.2; done
grep -i "renderer:\|error\|fail" /run/u/weston.log | head -5
# hw 는 켠 것, cpu 는 드라이버가 없는 것 (지금 판). 커널 인자 pt.ways=cpu, pt.videos=vp9.webm 으로 고른다
arg() { sed -n "s/.*pt\.$1=\([^ ]*\).*/\1/p" /proc/cmdline | tr , ' '; }
SECS=$(arg secs) WAYS=$(arg ways) VIDEOS=$(arg videos)
for way in ${WAYS:-hw cpu}; do
  driver=pocketop; [ $way = hw ] || driver=none
  as env LIBVA_DRIVER_NAME=$driver LIBVA_MESSAGING_LEVEL=2 ARGS="--ipc-connection-timeout=600 --ignore-gpu-blocklist" timeout 2400 python3 /pt/cr.py /run/shots $way "${SECS:-20}" ${VIDEOS:-h264.mp4 hevc.mp4 vp9.webm av1.mp4} 2>&1 | grep --line-buffered -v " zygote "
done
echo "---- Chrome 의 기록"; grep -hi "vaapi\|va-api\|libva\|tva:\|sandbox\|decoder" /run/shots/*.log | grep -v "^$" | cut -c1-260 | sort | uniq -c | sort -rn | head -40
say chrome-log INFO "$(cat /run/shots/*.log | wc -l) 줄"
cd /run/shots && for f in *.png; do [ -s "$f" ] && { echo "PNG-BEGIN $f"; base64 "$f"; echo "PNG-END"; }; done
kill $w
