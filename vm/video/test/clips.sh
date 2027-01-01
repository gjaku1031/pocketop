set -e; cd /out
src="testsrc2=size=1280x720:rate=30,format=yuv420p"
ff() { ffmpeg -v error -y -nostdin "$@"; }
ff -f lavfi -i "$src" -frames:v 90 -c:v libx264 -preset medium -bf 2 -g 60 h264.mp4
ff -f lavfi -i "$src" -frames:v 90 -c:v libx265 -x265-params log-level=error -preset fast -tag:v hvc1 -g 60 hevc.mp4
ff -f lavfi -i "$src" -frames:v 90 -c:v libvpx-vp9 -deadline realtime -cpu-used 6 -b:v 2M -g 60 vp9.webm
ff -f lavfi -i "$src" -frames:v 90 -c:v libsvtav1 -preset 10 -g 60 av1.mp4 || ff -f lavfi -i "$src" -frames:v 90 -c:v libaom-av1 -cpu-used 8 -g 60 av1.mp4
for f in h264.mp4 hevc.mp4 vp9.webm av1.mp4; do ffmpeg -v error -nostdin -i $f -vf format=nv12 -f framemd5 - | grep -v '^#' | awk '{print $NF}' > $f.md5; done
ls -la; wc -l *.md5
