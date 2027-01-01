# shellcheck shell=bash
# 영상 쪽의 짝이 없거나 안 맞을 때: 프로그램은 곧바로 CPU 로 풀고, 화면은 그대로 그려진다
say vainfo "$(vainfo --display drm --device /dev/dri/renderD128 > /run/va 2>&1 && echo FAIL || echo PASS)" "드라이버가 물러남: $(grep -v '^$' /run/va | tail -2 | tr '\n|' '  ' | cut -c1-250)"
for f in h264.mp4 av1.mp4; do
  t=$(date +%s%N); timeout 300 ffmpeg -v error -nostdin -hwaccel auto -i /pt/$f -vf format=nv12 -f framemd5 - 2> /run/err | grep -v '^#' | awk '{print $NF}' | cmp -s - /pt/$f.md5; r=$?
  say "$f" "$([ $r = 0 ] && echo PASS || echo FAIL)" "CPU 로 푼 장이 모두 같음, $((($(date +%s%N) - t) / 1000000))ms: $(head -c 200 /run/err | tr '\n|' '  ')"
done
icd
timeout 240 /pt/kmstest-gl gl 120 3 > /run/gl 2>&1; r=$?
say compositor "$([ $r = 0 ] && echo PASS || echo FAIL)" "$(tail -2 /run/gl | tr '\n|' '  ')"
