# shellcheck shell=bash
set -e -o pipefail; cd /out
src="testsrc2=size=1280x720:rate=30,format=yuv420p"
ff() { ffmpeg -v error -y -nostdin "$@"; }
ff -f lavfi -i "$src" -frames:v 90 -c:v libx264 -preset medium -bf 2 -g 60 h264.mp4
ff -f lavfi -i "$src" -frames:v 90 -c:v libx265 -x265-params log-level=error -preset fast -tag:v hvc1 -g 60 hevc.mp4
ff -f lavfi -i "$src" -frames:v 90 -c:v libvpx-vp9 -deadline realtime -cpu-used 6 -b:v 2M -g 60 vp9.webm
ff -f lavfi -i "$src" -frames:v 90 -c:v libsvtav1 -preset 10 -g 60 av1.mp4 || ff -f lavfi -i "$src" -frames:v 90 -c:v libaom-av1 -cpu-used 8 -g 60 av1.mp4
# 보이는 장마다 참조를 갈아치우는 것(화상회의와 방송이 이렇게 만든다). 드라이버가 머리를 다시 짓는 길에서 가장 까다롭다
ff -f lavfi -i "$src" -frames:v 90 -c:v libaom-av1 -usage realtime -cpu-used 8 -b:v 2M -g 60 av1-live.mp4
for f in h264.mp4 hevc.mp4 vp9.webm av1.mp4 av1-live.mp4; do ffmpeg -v error -nostdin -i $f -vf format=nv12 -f framemd5 - | grep -v '^#' | awk '{print $NF}' > $f.md5; [ "$(wc -l < $f.md5)" = 90 ]; done   # 기준이 비면 견줄 것이 없다
ls -la; wc -l *.md5
# 재생 중 크기 바뀜: MSE 로 이어 붙일 조각(머리가 따로라 브라우저가 안다)과, 한 트랙 안에서 몰래 바뀌는 VP9 (머리는 첫 크기뿐)
for s in 640x360 1280x720 1920x1080; do
  n=${s#*x}; src="testsrc2=size=$s:rate=30,format=yuv420p"
  ff -f lavfi -i "$src" -frames:v 60 -c:v libx264 -preset veryfast -bf 2 -g 30 -movflags frag_keyframe+empty_moov+default_base_moof+negative_cts_offsets seg-$n.mp4
  ff -f lavfi -i "$src" -frames:v 60 -c:v libvpx-vp9 -deadline realtime -cpu-used 7 -b:v 2M -g 30 -cluster_time_limit 1000 -dash 1 seg-$n.webm
  ff -i seg-$n.webm -c copy seg-$n.ivf
done
python3 -I - << 'PY'
import struct
out, n = b"", 0
for f in ("360", "720", "1080", "360"):
    d = open(f"seg-{f}.ivf", "rb").read(); o = struct.unpack("<H", d[6:8])[0]
    if not out: out = d[:o]
    while o < len(d):
        size = struct.unpack("<I", d[o:o + 4])[0]
        out += struct.pack("<IQ", size, n) + d[o + 12:o + 12 + size]; o += 12 + size; n += 1
open("inband.ivf", "wb").write(out)
PY
ff -r 30 -i inband.ivf -c copy inband.webm; rm -f *.ivf
# 깨진 영상: 그릇은 멀쩡하고 속의 바이트만 깨졌다. few 는 몇 장에 하나, many 는 거의 모든 장
for f in h264.mp4 hevc.mp4 vp9.webm av1.mp4; do
  b=${f%.*} e=${f#*.}; tag=; [ $b != hevc ] || tag="-tag:v hvc1"
  ff -i $f -c copy $tag -bsf:v "noise=amount=30000" few-$b.$e
  ff -i $f -c copy $tag -bsf:v "noise=amount=300" many-$b.$e
  ff -i $f -c copy $tag -bsf:v "noise=drop=not(mod(n\,7)-3)" lost-$b.$e
done
