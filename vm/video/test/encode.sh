# shellcheck shell=bash
# 만드는 쪽 (VAEntrypointEncSlice). 데몬의 MediaCodec 은 libx264 로 흉내 낸 것이라, 빠르기와 화질은 폰의 것이 아니다
va() { vainfo --display drm --device /dev/dri/renderD128 2>&1; }
say encode-off "$([ "$(va | grep -c EncSlice)" = 0 ] && echo PASS || echo FAIL)" "켜지 않으면 만드는 것을 알리지 않는다"
/pt/pocketop-video h264 hevc vp9 av1 encode; set -a; . /run/pocketop/video.conf; set +a
say encode-on "$([ "$(va | grep -c 'H264.*EncSlice')" = 3 ] && [ "$(va | grep -c EncSlice)" = 3 ] && echo PASS || echo FAIL)" "$(va | grep EncSlice | tr -s ' \n' ' ')"
enc() { # <이름> <크기> <초당 장> <장> <ffmpeg 의 나머지…>: 만들고, CPU 로 풀어 처음 그림과 견준다
  local n=$1 size=$2 fps=$3 frames=$4 s psnr kbps got; shift 4
  s=$(date +%s%N)
  timeout 400 ffmpeg -v warning -y -nostdin -init_hw_device vaapi=v:/dev/dri/renderD128 -filter_hw_device v -f lavfi -i "testsrc2=size=$size:rate=$fps,format=nv12" \
    -frames:v "$frames" -vf hwupload -c:v h264_vaapi "$@" /tmp/$n.h264 2> /tmp/err
  s=$((($(date +%s%N) - s) / 1000000)); head -5 /tmp/err
  got=$(ffprobe -v error -count_frames -show_entries stream=nb_read_frames,width,height,profile -of csv=p=0 /tmp/$n.h264)
  psnr=$(ffmpeg -v info -nostdin -r "$fps" -i /tmp/$n.h264 -f lavfi -i "testsrc2=size=$size:rate=$fps,format=yuv420p" -lavfi "[0:v][1:v]psnr=shortest=1" -f null - 2>&1 | sed -n 's/.*average:\([0-9]*\).*/\1/p')
  kbps=$(($(wc -c < /tmp/$n.h264) * 8 * fps / frames / 1000))
  say "$n" "$([ "${got##*,}" = "$frames" ] && [ "${psnr:-0}" -ge 28 ] && echo PASS || echo FAIL)" "$got 장, PSNR ${psnr:-없음}, $kbps kbps, ${s}ms, IDR $(ffprobe -v error -show_entries packet=flags -of csv=p=0 /tmp/$n.h264 | grep -c K)"
}
enc enc-720 1280x720 30 90 -b:v 3M -maxrate 3M -g 30 -profile:v constrained_baseline
enc enc-1080 1920x1080 30 30 -b:v 6M -maxrate 6M -profile:v high
enc enc-odd 854x480 30 30 -b:v 2M -maxrate 2M
# 만든 것을 그릇에 담아도 풀린다 (그릇의 머리는 ffmpeg 이 짐작해 쓴 것이라 속의 SPS 와 다르다)
ffmpeg -v error -y -nostdin -i /tmp/enc-720.h264 -c copy /tmp/a.mp4 && say enc-mp4 "$([ "$(ffmpeg -v error -nostdin -i /tmp/a.mp4 -f framemd5 - 2>&1 | grep -vc '^#')" = 90 ] && echo PASS || echo FAIL)" "mp4 로 옮긴 것"
# 풀면서 만든다: 표면의 그림은 폰 쪽에만 있다
timeout 400 ffmpeg -v warning -y -nostdin -init_hw_device vaapi=v:/dev/dri/renderD128 -hwaccel vaapi -hwaccel_device v -hwaccel_output_format vaapi -i /pt/vp9.webm -c:v h264_vaapi -b:v 4M -maxrate 4M /tmp/t.h264 2>&1 | head -5
psnr=$(ffmpeg -v info -nostdin -r 30 -i /tmp/t.h264 -r 30 -i /pt/vp9.webm -lavfi "[0:v][1:v]psnr=shortest=1" -f null - 2>&1 | sed -n 's/.*average:\([0-9]*\).*/\1/p')
say enc-transcode "$([ "${psnr:-0}" -ge 30 ] && echo PASS || echo FAIL)" "VP9 를 풀며 만든 것의 PSNR ${psnr:-없음}"
