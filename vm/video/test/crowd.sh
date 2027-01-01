# ffmpeg 가 오류로 끝난 값은 218 같은 큰 수다. 시간이 다 된 것(124)과 신호로 죽은 것(130번대)만 잘못이다
# 창 밖을 다른 프로그램이 다 쥔 채로: 해독은 오류를 바로 받고(CPU 로 간다), 컴포지터는 그린다 (ROOT=guest.ext4, 게스트 1024MB, SCREEN=check:800x600@60:4:10)
say() { echo "PT|$1|$2|$3"; }
stat() { tr ' ' '\n' < /sys/devices/platform/pocketop-gpu/stats | sed -n "s/^$1=//p"; }
sed 's#"library_path": *"[^"]*"#"library_path": "/pt/mesa/libvulkan_virtio.so"#' /pt/mesa/virtio_icd.json > /run/icd.json
export VK_DRIVER_FILES=/run/icd.json MESA_LOADER_DRIVER_OVERRIDE=zink D3D_ALWAYS_SOFTWARE=1
mkfifo /run/hold; python3 /pt/hog.py < /run/hold > /run/hog & h=$!; exec 9> /run/hold
for i in $(seq 100); do grep -q HELD /run/hog && break; sleep 0.1; done
used=$(stat outside_bytes) max=$(stat outside_max)
say hold "$([ "$used" -le $((max * 7 / 8)) ] && [ "$used" -gt $((max * 7 / 8 - 1048576)) ] && echo PASS || echo FAIL)" "$(cat /run/hog), 한도 $max, 컴포지터의 몫 $((max - used))"
t=$(date +%s%N); timeout 60 ffmpeg -v error -nostdin -hwaccel vaapi -hwaccel_output_format vaapi -i /pt/vp9.webm -vf hwdownload,format=nv12 -f null - > /run/late 2>&1; r=$?
say late "$(case $r in 0|124|13[0-9]) false ;; esac && echo PASS || echo FAIL)" "VA 로만 푸는 ffmpeg: 끝난 값 $r, $((($(date +%s%N) - t) / 1000000))ms, 기록 $(wc -l < /run/late)줄: $(head -c 300 /run/late | tr '\n|' '  ')"
t=$(date +%s%N); timeout 120 ffmpeg -v error -nostdin -hwaccel vaapi -i /pt/vp9.webm -vf format=nv12 -f framemd5 - 2> /run/late2 | grep -v '^#' | awk '{print $NF}' | cmp -s - /pt/vp9.webm.md5; r=$?
say late-cpu "$([ $r = 0 ] && echo PASS || echo FAIL)" "CPU 로 갈 수 있는 ffmpeg 의 90장이 같음, $((($(date +%s%N) - t) / 1000000))ms: $(head -c 300 /run/late2 | tr '\n|' '  ')"
timeout 240 /pt/kmstest-gl gl 120 3 > /run/gl 2>&1; r=$?
say compositor "$([ $r = 0 ] && echo PASS || echo FAIL)" "$(tail -2 /run/gl | tr '\n|' '  '), 창 밖 꼭대기 $(stat outside_peak)"
kill -0 $h && say held PASS "그동안 다 쥐고 있었음" || say held FAIL "먼저 놓음"
exec 9>&-; wait $h; sleep 1
say clean "$([ "$(stat outside_bytes)" = 0 ] && echo PASS || echo FAIL)" "남은 창 밖 $(stat outside_bytes)"
