#!/bin/bash
# QEMU 게스트의 우분투 Mesa 가 낸 Vulkan 을 이 기계의 렌더러(lavapipe)가 창 하나로 받아 실행하는지 본다.
#   vm/venus/test-qemu.sh                         모든 단계 (12분쯤)
#   vm/venus/test-qemu.sh vulkan multi            고른 단계만 (kernel vulkan multi fill churn restart stall kms second resize kms-off kms-gl kms-drirc gl-ubuntu gl close x11 direct beat late late-copy crowd phone)
#   kernel 은 GPU 가 아니라 커널 설정을 본다: 컨테이너의 네트워크, 방화벽, TUN, WireGuard, 카메라
#   stall 은 앱이 죽지 않고 멎었을 때 커널이 이음을 끊는지, kms-off 는 화면을 끄고 켜는 커밋이 바로 끝나는지 본다.
#   second 는 도는 동안 둘째 화면을 꽂고, 크기를 바꾸고, 뺀다. 두 화면이 제 박자로 나오고 그림이 섞이지 않는지 본다.
#   resize 는 도는 동안 모니터를 크기와 주사율이 다른 것으로 바꾼다. 빠진 적 없이 새 크기의 그림이 나오고, 되풀이해도 남는 것이 없는지 본다.
#   direct 의 kms-resize 는 바로 그리는 길로, 옛 화면의 버퍼를 쥔 채로 그렇게 한다.
#   x11 은 X11 프로그램의 그림이 X 서버와 컴포지터까지 그대로 가는지, 장마다 한 번 더 복사하지 않는지 본다.
#   close 는 창을 닫을 때 프로그램이 컴포지터에게 끊기지 않는지 본다.
#   direct 는 게스트가 화면의 버퍼에 바로 그리는 길의 kms-gl 이다. 화면의 설정이 달라 따로 띄운다.
#   beat 는 화면이 물러난 버퍼를 한 박자, 두 박자 더 쥐어도 박자마다 한 장이 나오는지 본다. 그리기가 박자 안에 들게 15Hz 이다.
#   마지막 것(2/25/20)은 반 박자만 쥐는 화면에서 flip 이 끝나자마자 방금 물러난 버퍼에 그린다. KWin 이 그렇게 고른다:
#   그때는 버퍼가 놓여 있어 그리기가 기다리지 않아야 한다.
#   late 는 렌더러가 복사를 거는 데 오래 걸려도 박자마다 한 장이 나오는지 본다.
#   late-copy 는 화면의 복사가 두 박자 넘게 늦게 읽어도, 게스트가 버퍼 두 장으로 쉬지 않고 다시 그려도 섞이거나 뒤의 장으로 바뀐
#   것이 없는지 본다. 한 번은 복사 걸기를 열 번에 한 번 실패시킨다.
#   crowd 는 창을 192MB 로 줄이고 4K 그림 여럿을 잡는다. 그것이 창의 자리를 쓰지 않는지, 한 프로그램이 다 가져가도 컴포지터가
#   뜨고 그리는지 본다.
#   phone 은 디스크 없이 out/test-initrd 로 띄운다. 폰에서 GPU 만 볼 때도 이 커널과 이 initrd 다.
# 먼저: vm/kit.sh build. 필요한 것: docker, /dev/vhost-vsock, /dev/udmabuf.
# 기록: vm/build/test-venus/{console,host,qemu}.log 와 phone-*.log, 화면은 *.png. GL_SCENES 는 GL 의 메모리가 더
# 늘지 않는 것을 보는 장면의 수다(기본 20. 장면 하나는 150장).
# PV_VULKAN=<ICD 의 경로> 면 렌더러가 로더 대신 그것을 바로 쓴다. 열 수 없는 것을 주면 로더로 돌아온다. 앱이 드라이버를 고르는 길이다.
# PT_DRIVER, PT_ARGS 는 커널 인자(test/phone-tests.sh. 나머지 단계는 pt.module=<모듈 인자,…>), PV_* 는 렌더러의 설정(host/venus-host.c).
# 화면: 앱의 AHardwareBuffer 대신 보통 Vulkan 그림에 옮긴다(host/fake-screen.c). SCREEN 으로 크기와 박자를 바꾼다.
# 에뮬레이션이라 빠르기는 뜻이 없다. 깨우기와 베낀 바이트를 대신 센다.
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/../common.sh"
here=$vm/venus work=$vm/build/test-venus rootfs=$vm/build/guest.ext4
MB=$((1024 * 1024))
ram=$((1024 * MB)) window=$((${WINDOW_MB:-256} * MB)) ram_base=$((0x40000000))
window_off=$((ram - 2 * MB - window))
all_stages=(kernel vulkan multi fill churn restart stall kms second resize kms-off kms-gl kms-drirc gl-ubuntu gl close x11 direct beat late late-copy crowd phone)

if [ -z "${POCKETOP_IN_DOCKER:-}" ]; then
    for f in /dev/vhost-vsock /dev/udmabuf; do [ -c $f ] || die "$f 가 없다"; done
    guest_disk guest 1600M
    # seccomp·apparmor: 도커의 기본 틀은 둘 다 AF_VSOCK 을 막는다. udmabuf: lavapipe 가 dmabuf 확장을 내는 데 쓴다.
    in_docker build --security-opt seccomp=unconfined --security-opt apparmor=unconfined --shm-size 3g \
        --device /dev/vhost-vsock --group-add "$(stat -c %g /dev/vhost-vsock)" \
        --device /dev/udmabuf --group-add "$(stat -c %g /dev/udmabuf)" \
        --env GL_SCENES="${GL_SCENES:-20}" --env HOST_WRAP="${HOST_WRAP:-}" --env SCREEN="${SCREEN:-check:800x600@60:4:10}" \
        --env PT_DRIVER --env PT_ARGS --env WINDOW_MB --env BEATS --env SCREEN_DIRECT --env SCREEN_LATE --env PV_SPIN_US --env PV_RING_IDLE_US --env PV_LEAD_US --env PV_VULKAN \
        -- venus/test-qemu.sh "$@"
    exit
fi

stages=("${@:-${all_stages[@]}}")
[ $# -gt 0 ] || stages=("${all_stages[@]}")
phone='' direct='' beat='' late='' late_copy='' crowd='' rest=()
for s in "${stages[@]}"; do case $s in phone) phone=1 ;; direct) direct=1 ;; beat) beat=1 ;; late) late=1 ;; late-copy) late_copy=1 ;; crowd) crowd=1 ;; *) rest+=("$s") ;; esac; done
rm -rf "$work"; mkdir -p "$work/disk"

mem=/dev/shm/guest-ram bad=0 qemu_pid='' host_pid=''
export VK_DRIVER_FILES=/usr/share/vulkan/icd.d/lvp_icd.json
# shellcheck disable=SC2086
cleanup() { kill $qemu_pid $host_pid 2>/dev/null || true; }
trap cleanup EXIT

start_host() {
    # shellcheck disable=SC2086
    MALLOC_ARENA_MAX=1 $HOST_WRAP "$here/out/linux/venus-host" "$mem" $window_off $window $cid ${screen:+$screen "$work"} >> "$work/$log"host.log 2>&1 &
    host_pid=$!
}

# boot 의 host 는 $screen 을 화면으로 준다. 비어 있으면 화면이 없다.
# boot <기록의 앞이름> <커널 인자> [QEMU 인자]
boot() {
    log=$1 cid=$((RANDOM + 10000))
    local args=$2; shift 2
    rm -f $mem
    qemu-system-aarch64 -M virt,gic-version=3,memory-backend=ram -cpu max,pauth-impdef=on -accel tcg,thread=multi -smp 3 \
        -m 1024M -object memory-backend-file,id=ram,mem-path=$mem,size=$ram,share=on \
        -display none -monitor none -nodefaults -no-reboot -serial "file:$work/$log"console.log \
        -device vhost-vsock-pci,disable-legacy=on,guest-cid=$cid -kernel "$vm/kernel/out/Image" "$@" \
        -append "console=ttyAMA0 loglevel=5 panic=-1 pocketop_window=$(printf '0x%x,0x%x' $((ram_base + window_off)) $window) $args" \
        > "$work/$log"qemu.log 2>&1 &
    qemu_pid=$!
    until [ "$(stat -c %s $mem 2>/dev/null)" = $ram ]; do kill -0 $qemu_pid; sleep 0.1; done
    start_host
}

# 렌더러가 끝나기를 기다리고, 모두 놓았는지 본다
host_result() {
    local ret=0
    wait $host_pid || ret=$?
    echo "PT|${log}host|INFO|$(grep -a '^STATS' "$work/$log"host.log | tail -1)"
    if grep -aq '놓지 못함' "$work/$log"host.log || [ $ret -gt 0 ]; then
        echo "PT|${log}host|FAIL|렌더러가 $ret 로 끝남 또는 남은 자원"; bad=1
    else
        echo "PT|${log}host|PASS|렌더러가 자원을 모두 놓고 끝남"
    fi
}

# 게스트가 부탁하는 일: PT|<이름>|ASK|restart-host [초], PT|<이름>|ASK|mark <표시>, PT|<이름>|ASK|dump (멈춘 자리 보기)
asked=0
answer() {
    local n ask; n=$(grep -ac '|ASK|' "$work/$log"console.log 2>/dev/null || true)
    while [ "$asked" -lt "${n:-0}" ]; do
        asked=$((asked + 1))
        ask=$(grep -a '|ASK|' "$work/$log"console.log | sed -n "${asked}p" | tr -d '\r' | cut -d'|' -f4)
        case $ask in
            dump) gdb -q -batch -p $host_pid -x "$here/test/rings.py" 2>/dev/null | grep -E '^(THREAD|RING)' | tee -a "$work/$log"host.log ;;
            # 표시 뒤의 첫 STATS 가 그때의 값이다
            # 뒤의 수: 끊긴 채로 두는 초
            restart-host*) kill -KILL $host_pid; wait $host_pid 2>/dev/null || true; ask=${ask#restart-host}; sleep "${ask:-0}"; start_host ;;
            second\ *) echo "${ask#second }" > "$work/second"; kill -HUP $host_pid ;;
            main\ *) echo "${ask#main }" > "$work/main"; kill -QUIT $host_pid; sleep 0.1 ;;
            shoot) kill -USR2 $host_pid ;;
            stop-host) kill -STOP $host_pid ;;
            cont-host) kill -CONT $host_pid ;;
            mark\ *) echo "MARK ${ask#mark }" >> "$work/$log"host.log; kill -USR1 $host_pid ;;
        esac
    done
}

# 렌더러의 메모리: 표시 둘 사이에서 앞쪽(4분의 1 뒤)과 끝쪽의 가장 큰 값. JIT 가 달아오르는 만큼은 봐준다.
# 표본은 시간이 아니라 장면마다 하나다: 게스트가 장면이 끝날 때마다 남기는 표시(<앞 표시>@<장면>) 뒤의 첫 STATS. 그래서 표본의 수와
# 앞쪽·끝쪽이 가리키는 곳이 기계의 빠르기를 타지 않는다. 5초마다 찍히는 STATS 는 세지 않는다.
leak() {
    grep -aq "^MARK $2$" "$work/$log"host.log || return 0
    sed -n "/^MARK $1$/,/^MARK $2$/p" "$work/$log"host.log |
        awk -v mark="MARK $1@" 'index($0, mark) == 1 { want = 1 } want && /^STATS.*rss_kb=/ { sub(/.*rss_kb=/, ""); print $0 + 0; want = 0 }' |
        awk -v what="$1" -v slack="$3" '{ v[NR] = $1 } END {
        if (NR < 8) { print "PT|host-leak-" what "|FAIL|못 쟀음: 장면의 표본이 " NR + 0 "개 (8개 이상이어야 함)"; exit 1 }
        for (i = int(NR / 4) + 1; i <= NR / 2; i++) if (v[i] > a) a = v[i]
        for (i = int(NR * 3 / 4) + 1; i <= NR; i++) if (v[i] > b) b = v[i]
        ok = b <= a + slack
        print "PT|host-leak-" what "|" (ok ? "PASS" : "FAIL") "|렌더러의 메모리 " a " → " b " KB (장면 " NR "곳에서 잼)"; exit !ok }' || bad=1
}

# 프로그램을 띄우고 끄기를 되풀이한 뒤 비어 있는 렌더러: 할당량·매핑·파일·스레드가 늘면 새는 것이다
churn_leak() {
    grep -aq "^MARK churn-12$" "$work/$log"host.log || return 0
    grep -a -A1 "^MARK churn-" "$work/$log"host.log | sed -n 's/^STATS.*contexts=\([0-9]*\).* heap_kb=\([0-9]*\) maps=\([0-9]*\) fds=\([0-9]*\) threads=\([0-9]*\).*/\1 \2 \3 \4 \5/p' |
        awk '{ if ($1) busy = 1; if (NR == 1) { h = $2; m = $3; f = $4; t = $5 } all = all " " $2 "/" $3 "/" $4 "/" $5 } END {
        ok = NR == 5 && !busy && $2 <= h + 256 && $3 <= m + 8 && $4 <= f && $5 <= t
        print "PT|host-leak-churn|" (ok ? "PASS" : "FAIL") "|비었을 때의 할당 KB/매핑/파일/스레드, 12번마다:" all; exit !ok }' || bad=1
}

# 모니터를 되풀이해 바꾼 뒤의 렌더러: 앞선 화면이 쥐던 것이 쌓이면 새는 것이다. 파일은 그 순간 기다리던 울타리만큼(서넛) 오르내린다
resize_leak() {
    grep -aq "^MARK resize-24$" "$work/$log"host.log || return 0
    grep -a -A1 "^MARK resize-[0-9]" "$work/$log"host.log | sed -n 's/^STATS.* resources=\([0-9]*\) .* heap_kb=\([0-9]*\) maps=\([0-9]*\) fds=\([0-9]*\) threads=\([0-9]*\) rss_kb=\([0-9]*\).*/\1 \2 \3 \4 \5 \6/p' |
        awk -v log_name="$log" 'NR == 2 { r = $1; h = $2; m = $3; f = $4; t = $5; k = $6 } { all = all " " $1 "/" $2 "/" $3 "/" $4 "/" $5 "/" $6 } END {
        ok = NR == 6 && $1 <= r && $2 <= h + 1024 && $3 <= m + 8 && $4 <= f + 6 && $5 <= t && $6 <= k + 8192
        print "PT|" log_name "host-leak-resize|" (ok ? "PASS" : "FAIL") "|자원/할당 KB/매핑/파일/스레드/메모리 KB, 네 번 바꿀 때마다:" all; exit !ok }' || bad=1
}

# 바로 그린 장이 버퍼가 놓이기를 기다린 시간의 가운데 값. 기다리면 쥐는 시간(25ms)만큼이다
no_wait() {
    grep -a '^SCREEN' "$work/$log"host.log | sed -n 's/.* frames=\([0-9]*\) .*wait_us_median=\([0-9]*\) .*/\1 \2/p' |
        awk -v log_name="$log" '$1 > 20 { n++; if ($2 > most) most = $2 } END {
        ok = n && most < 8000
        print "PT|" log_name "host-wait|" (ok ? "PASS" : "FAIL") "|놓이기를 기다린 시간 " most / 1000 "ms (중앙값, 8ms 안)"; exit !ok }' || bad=1
}

# screen_check [direct] [건너뛰어도 되는 수]. 표시 둘 사이에 앱의 화면에 보인 장: 모두 게스트가 그린 무늬 그대로이고 제 차례여야 한다
screen_check() {
    grep -aq "^MARK kms-end$" "$work/$log"host.log || return 0
    sed -n '/^MARK kms$/,$p' "$work/$log"host.log | grep -a -A3 '^MARK kms' | sed -n 's/^SCREEN.*latched=\([0-9]*\) .*out_of_order=\([0-9]*\) good=\([0-9]*\) bad=\([0-9]*\) torn=\([0-9]*\) direct=\([0-9]*\) jumped=\([0-9]*\).*/\1 \2 \3 \4 \5 \6 \7/p' |
        awk -v log_name="$log" -v direct="$1" -v jumps="${2:-0}" 'NR % 2 { l = $1; o = $2; g = $3; b = $4; t = $5; d = $6; j = $7; next } {
        ok = $1 - l >= 60 && $2 == o && $3 - g == $1 - l && $4 == b && $5 == t && (direct ? $6 - d >= $1 - l : $6 == d) && $7 - j <= jumps
        fail = fail || !ok
        print "PT|" log_name "host-screen|" (ok ? "PASS" : "FAIL") "|화면이 집은 장 " $1 - l ", 무늬가 맞는 장 " $3 - g ", 틀린 장 " $4 - b ", 순서가 틀린 장 " $2 - o ", 보이는 동안 바뀐 장 " $5 - t ", 복사 없이 낸 장 " $6 - d ", 번호가 튄 장 " $7 - j }
        END { exit fail || !NR || NR % 2 }' || bad=1
}

# 모니터를 바꾸는 동안에도, 바꾼 뒤에도 보인 장은 모두 게스트가 그린 무늬 그대로여야 한다
resize_check() {
    grep -aq "^MARK resize-end$" "$work/$log"host.log || return 0
    # 복사 없이 낸 장은 렌더러의 셈으로 본다: 장마다의 기록은 화면이 갈릴 때 함께 사라진다
    sed -n '/^MARK resize$/,$p' "$work/$log"host.log | grep -a -A3 '^MARK resize\(-end\)\?$' | sed -n -e 's/^STATS.* direct_frames=\([0-9]*\) .*/direct \1/p' \
        -e 's/^SCREEN.*latched=\([0-9]*\) .*out_of_order=\([0-9]*\) good=\([0-9]*\) bad=\([0-9]*\) torn=\([0-9]*\).*/\1 \2 \3 \4 \5/p' |
        awk -v log_name="$log" '/^direct/ { d[++m] = $2; next } ++n > 2 { next } n == 1 { l = $1; o = $2; g = $3; b = $4; t = $5; next } {
        l = $1 - l; o = $2 - o; g = $3 - g; b = $4 - b; t = $5 - t } END {
        ok = n >= 2 && m >= 2 && l >= 200 && !o && g == l && !b && !t && (log_name == "direct-" ? d[2] - d[1] >= 200 : d[2] == d[1])
        print "PT|" log_name "host-resize|" (ok ? "PASS" : "FAIL") "|화면이 집은 장 " l ", 무늬가 맞는 장 " g ", 틀린 장 " b ", 순서가 틀린 장 " o ", 보이는 동안 바뀐 장 " t ", 복사 없이 낸 장 " d[2] - d[1]; exit !ok }' || bad=1
}

# 둘째 화면에 보인 장도 모두 게스트가 그린 무늬 그대로여야 한다
second_check() {
    grep -aq "^MARK second-end$" "$work/$log"host.log || return 0
    sed -n '/^MARK second-end$/,$p' "$work/$log"host.log | sed -n 's/^SECOND.*latched=\([0-9]*\) .*out_of_order=\([0-9]*\) good=\([0-9]*\) bad=\([0-9]*\) torn=\([0-9]*\).*/\1 \2 \3 \4 \5/p' | head -1 |
        awk '{ ok = $1 >= 60 && !$2 && $3 == $1 && !$4 && !$5
        print "PT|host-second|" (ok ? "PASS" : "FAIL") "|둘째 화면이 집은 장 " $1 ", 무늬가 맞는 장 " $3 ", 틀린 장 " $4 ", 순서가 틀린 장 " $2 ", 보이는 동안 바뀐 장 " $5 }
        END { exit !ok }' || bad=1
}

# window_memory <표시>: 그때 게스트의 프로그램들이 쥔 GPU 메모리 모두 (MB). 창, 창 밖, 렌더러가 드라이버에서 바로 잡은 것
window_memory() {
    sed -n "/^MARK $1\$/,\$p" "$work/$log"host.log | sed -n 's|.*, 창 \([0-9.]*\)/.* 창 밖 \([0-9.]*\)/.*바로 잡은 것 \([0-9.]*\)MB (.*|\1 \2 \3|p' | awk '{ print $1 + $2 + $3; exit }'
}

# 512x512 창 하나(그림 한 장이 1MB)가 쥔 메모리. 복사하는 길은 그림을 두 벌 쥔다
x11_check() {
    grep -aq "^MARK x11-shown$" "$work/$log"host.log || return 0
    local theirs ours
    theirs="$(window_memory x11-ubuntu-empty) $(window_memory x11-ubuntu-shown)" ours="$(window_memory x11-empty) $(window_memory x11-shown)"
    awk -v t="$theirs" -v o="$ours" 'BEGIN { split(t, a); split(o, b); t = a[2] - a[1]; o = b[2] - b[1]; ok = o > 0 && o <= t - 2
        print "PT|host-x11|" (ok ? "PASS" : "FAIL") "|창 하나의 메모리: 우분투의 드라이버 " t "MB, 우리 드라이버 " o "MB"; exit !ok }' || bad=1
    local said
    if said=$(python3 -I "$here/test/png-colors.py" "$work/x11.png" $((256 * 256))); then
        echo "PT|host-x11-screen|PASS|컴포지터의 화면: $said"
    else
        echo "PT|host-x11-screen|FAIL|컴포지터의 화면: $said"; bad=1
    fi
}

# disk_boot <기록의 앞이름> <단계>...  우분투 디스크로 띄워 단계들을 돌리고 끝나기를 기다린다
disk_boot() {
    local prefix=$1; shift
    asked=0
    rm -rf "$work/disk"; mkdir -p "$work/disk"
    cp "$vm"/module/out/*.ko "$here"/out/tests/* "$work/disk/"
    cp -R "$here/out/mesa" "$work/disk/mesa"
    install -m 755 "$here/test/guest-init.sh" "$work/disk/init"
    rm -f "$work/pt.ext4"
    mke2fs -q -t ext4 -d "$work/disk" "$work/pt.ext4" 64M
    boot "$prefix" "root=/dev/vda ro pt.stages=$(IFS=,; echo "$*") pt.scenes=$GL_SCENES ${PT_ARGS:-} \
init=/bin/sh -- -c \"mount /dev/vdb /pt && exec /pt/init\"" \
        -drive "file=$rootfs,format=raw,if=none,id=root,snapshot=on" -device virtio-blk-pci,drive=root \
        -drive "file=$work/pt.ext4,format=raw,if=none,id=pt,snapshot=on" -device virtio-blk-pci,drive=pt
    while kill -0 $qemu_pid 2>/dev/null; do
        answer
        kill -0 $host_pid 2>/dev/null || { echo "호스트 프로그램이 먼저 끝남"; tail -5 "$work/$log"host.log; break; }
        sleep 0.5
    done
    grep -a '^PT|' "$work/$log"console.log | tr -d '\r' | sed "s/^PT|/PT|$log/" || true
    grep -aq '^PT|[^|]*|FAIL|' "$work/$log"console.log && bad=1
    grep -aq '^PT|done' "$work/$log"console.log || { echo "PT|${log}guest|FAIL|끝까지 가지 못함"; bad=1; }
    for name in gl-ubuntu gl x11; do
        grep -aq "^PNG-BEGIN $name" "$work/$log"console.log || continue
        sed -n "/^PNG-BEGIN $name\r*\$/,/^PNG-END/{//!p}" "$work/$log"console.log | tr -d '\r' | base64 -d > "$work/$name.png"
    done
    leak gl-ubuntu gl-ubuntu-end 4096
    leak gl gl-end 4096
    churn_leak
    x11_check
}

if [ ${#rest[@]} -gt 0 ]; then
    screen=$SCREEN
    disk_boot '' "${rest[@]}"
    screen_check ''
    second_check
    resize_check
    host_result
fi

if [ -n "$direct" ]; then
    # 놓임이 10ms 늦는 화면: 그 전에 게스트가 다시 그리면 드러난다
    screen=${SCREEN_DIRECT:-check:direct:800x600@60:6:10}
    disk_boot direct- kms-gl kms-resize
    screen_check direct
    resize_check
    host_result
fi

if [ -n "$beat" ]; then
    # <버퍼>/<물러난 뒤 화면이 더 쥐는 ms>/<Hz>
    for b in ${BEATS:-3/66/15 4/133/15 2/25/20}; do
        IFS=/ read -r count lag hz <<< "$b"
        screen=check:direct:320x240@$hz:6:$lag
        PT_ARGS="${PT_ARGS:-} pt.buffers=$count" disk_boot "beat$count-$lag-" kms-beat
        screen_check direct
        [ "$count" != 2 ] || no_wait
        host_result
    done
fi

if [ -n "$late" ]; then
    # 한 박자 66.7ms. 게스트의 vblank 는 화면이 집기의 20ms 앞이고, 게스트는 그 10ms 앞에 낸다. 복사를 거는 데 15ms 가 걸리니
    # 그 뒤에 가져갔다고 알리면 vblank 를 놓친다. 복사는 집기 앞에 끝난다.
    screen=${SCREEN_LATE:-check:320x240@15:4}
    PV_LEAD_US=${PV_LEAD_US:-20000} PV_SLOW_SUBMIT_US=15000 disk_boot late- kms-late
    screen_check ''
    host_result
fi

if [ -n "$late_copy" ]; then
    # 한 박자 33.3ms, 버퍼 두 장. 복사는 80ms 뒤에 읽는다. 그 전에 flip 이 끝나면 게스트가 읽을 그림을 다시 그린다.
    # 게스트가 스스로 flip 을 끝내는 시간(100ms)은 늘려 둔다: 여기서 보려는 것이 아니다.
    for fail in 0 10; do
        screen=check:320x240@30:4
        PV_SLOW_COPY_US=80000 PV_FAIL_COPY=$fail PT_ARGS="${PT_ARGS:-} pt.module=flip_timeout_ms=2000" \
            disk_boot "late-copy$fail-" kms-gl
        screen_check '' $((fail ? 120 / fail : 0))
        host_result
    done
fi

if [ -n "$crowd" ]; then
    whole=$window
    window=$((192 * MB)) window_off=$((ram - 2 * MB - 192 * MB)) screen=$SCREEN
    PV_OUTSIDE_MB=512 disk_boot crowd- crowd crowd-full
    screen_check ''
    host_result
    window=$whole window_off=$((ram - 2 * MB - whole))
fi

if [ -n "$phone" ]; then
    screen=''   # 폰의 venus 단계에는 화면이 없다
    boot phone- "pt.seconds=3 pt.driver=${PT_DRIVER:-} ${PT_ARGS:-}" -initrd "$here/out/test-initrd"
    # 앱의 한도는 5분. 에뮬레이션이라 두 배를 준다
    for ((i = 0; i < 1200; i++)); do
        grep -aq '^PT|done|' "$work/phone-console.log" 2>/dev/null && break
        kill -0 $qemu_pid 2>/dev/null && kill -0 $host_pid 2>/dev/null || break
        sleep 0.5
    done
    grep -a '^PT|' "$work/phone-console.log" | tr -d '\r' | sed 's/^PT|/PT|phone-/'
    grep -aq '^PT|[^|]*|FAIL|' "$work/phone-console.log" && bad=1
    grep -aq '^PT|done|PASS|venus' "$work/phone-console.log" || { echo "PT|phone|FAIL|끝까지 가지 못함 ($((i / 2))초)"; bad=1; }
    # 앱과 같은 순서: 렌더러를 먼저 멈추고 VM 을 끈다
    kill -TERM $host_pid 2>/dev/null || true
    host_result
    kill $qemu_pid 2>/dev/null || true
fi
exit $bad
