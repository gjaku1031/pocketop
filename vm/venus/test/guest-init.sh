#!/bin/bash
# 시험 게스트의 첫 프로그램. 단계를 차례로 돌고 PT| 줄을 콘솔에 낸 뒤 끈다.
# 단계는 커널 인자 pt.stages=kernel,vulkan,… 로 받는다. vm/venus/test-qemu.sh 가 부른다.
export PATH=/usr/sbin:/usr/bin:/sbin:/bin HOME=/run XDG_RUNTIME_DIR=/run/user
export VK_DRIVER_FILES=/usr/share/vulkan/icd.d/virtio_icd.json
mount -t proc proc /proc
mount -t sysfs sysfs /sys
mount -t tmpfs tmpfs /run
mount -t tmpfs tmpfs /tmp
mkdir -p /dev/shm /dev/pts /run/user && chmod 700 /run/user
mount -t tmpfs tmpfs /dev/shm
mount -t devpts devpts /dev/pts
exec </dev/null >/dev/ttyAMA0 2>&1

stats=/sys/devices/platform/pocketop-gpu/stats
say() { echo "PT|$1|$2|$3"; }
stat() { cat $stats | tr ' ' '\n' | sed -n "s/^$1=//p"; }
stat_line() { say "$1" INFO "$(tr '\n' ' ' < $stats)"; }

# 프로그램이 다 끝난 뒤 창에 남은 것이 없는지
check_empty() {
    local i
    for i in $(seq 50); do
        [ "$(stat contexts) $(stat resources) $(stat dying)" = "0 0 0" ] && { say "$1" PASS "남은 컨텍스트·자원 없음"; return; }
        sleep 0.2
    done
    say "$1" FAIL "남은 것: $(tr '\n' ' ' < $stats)"
}

# run <단계> <제한 초> <명령…>: 끝난 값이 0 이 아니면 FAIL
run() {
    local name=$1 limit=$2; shift 2
    PT_STEP=$name timeout "$limit" "$@"
    local ret=$?
    [ $ret = 0 ] || say "$name" FAIL "끝난 값 $ret"
    return $ret
}

# 멈춘 프로그램이 커널의 어디서 기다리는지 (시험이 멈췄을 때 까닭을 남긴다)
hang_report() {
    local name pid t
    for name; do
        for pid in $(pgrep -x "$name"); do
            for t in /proc/"$pid"/task/*; do
                echo "HANG $name $(cat "$t/comm") $(cat "$t/wchan" 2>/dev/null) syscall $(cat "$t/syscall" 2>/dev/null)"
            done
        done
    done
    tr '\n' ' ' < $stats; echo
}

# 앱의 렌더러가 새로 떠서 다시 이어질 때까지. 인자는 앞의 이음의 번호
wait_new_link() {
    local i
    for i in $(seq 300); do [ "$(stat link)" = 1 ] && [ "$(stat gen)" != "$1" ] && break; sleep 0.1; done
}

wait_link_down() { local i; for i in $(seq 100); do [ "$(stat link)" = 0 ] && break; sleep 0.1; done; }

stage_link() {
    # pt.module=flip_on_release=0,wait_spin_us=5000: 모듈 인자
    # shellcheck disable=SC2046
    insmod /pt/pocketop_gpu.ko $(sed -n 's/.*pt\.module=\([^ ]*\).*/\1/p' /proc/cmdline | tr , ' ') || { say link FAIL "모듈을 넣지 못함"; return; }
    local i
    for i in $(seq 300); do [ "$(stat link)" = 1 ] && break; sleep 0.1; done
    if [ "$(stat link)" = 1 ] && [ -c "/dev/dri/$(basename /sys/devices/platform/pocketop-gpu/drm/renderD*)" ]; then
        say link PASS "창과 vsock 으로 앱의 렌더러와 이어짐"
    else
        say link FAIL "$(cat $stats)"
    fi
}

# 커널 설정(vm/kernel/pocketop.fragment)이 말한 일을 정말 하는지. GPU 와는 상관없다
stage_kernel() {
    local t=/tmp/kernel; mkdir -p $t/{low,up,work,merged,cgroup}
    # try <이름> <말> <명령…>: 명령이 되면 PASS
    try() { local n=$1 said=$2 out; shift 2; if out=$("$@" 2>&1); then say "kernel-$n" PASS "$said"; else say "kernel-$n" FAIL "$(tail -2 <<< "$out" | tr '\n' ' ')"; fi; }
    overlay() {
        echo low > $t/low/a
        mount -t overlay overlay -o lowerdir=$t/low,upperdir=$t/up,workdir=$t/work $t/merged && echo up > $t/merged/a &&
            [ "$(cat $t/low/a $t/up/a | tr '\n' ' ')" = "low up " ]
    }
    # 컨테이너가 바깥으로 나가는 길 그대로: 네임스페이스 — veth — 브리지 — NAT — 바깥. 바깥은 다른 네임스페이스다
    network() {
        set -e
        ip link set lo up; echo 1 > /proc/sys/net/ipv4/ip_forward
        ip link add br0 type bridge; ip addr add 198.51.100.1/24 dev br0; ip link set br0 up
        local n; for n in box out; do ip netns add $n; ip link add $n type veth peer name eth0 netns $n; ip link set $n up; ip -n $n link set eth0 up; done
        ip link set box master br0
        ip -n box addr add 198.51.100.2/24 dev eth0; ip -n box route add default via 198.51.100.1
        ip addr add 192.0.2.1/24 dev out; ip -n out addr add 192.0.2.2/24 dev eth0
        # 바깥은 198.51.100.0/24 로 가는 길을 모른다. 답이 오면 NAT 이 된 것이다
        if ip netns exec box busybox ping -c 1 -W 2 192.0.2.2 > /dev/null; then echo "NAT 없이도 답이 옴"; return 1; fi
        "$@"
        ip netns exec box busybox ping -c 2 -W 10 192.0.2.2
    }
    nat_nft() { nft -f - <<< 'table ip nat { chain post { type nat hook postrouting priority 100; oifname "out" ct state new counter masquerade; }; }'; }
    nat_iptables() { "$1" -t nat -A POSTROUTING -s 198.51.100.0/24 ! -o br0 -m comment --comment pt -j MASQUERADE; }
    unnet() { ip netns del box; ip netns del out; ip link del br0; nft flush ruleset; iptables-legacy -t nat -F; ip addr flush dev out; } 2> /dev/null
    published() {
        "$1" -t nat -A OUTPUT -p tcp -m addrtype --dst-type LOCAL -m multiport --dports 80,81 -j DNAT --to-destination 198.51.100.2:80 &&
            "$1" -A FORWARD -m conntrack --ctstate RELATED,ESTABLISHED -j ACCEPT && "$1" -A INPUT -m limit --limit 5/s -j LOG && "$1" -A INPUT -p tcp --dport 9 -j REJECT
    }
    # 크롬이 카메라로 보게 하는 설정(exclusive_caps)으로: 쓰는 쪽이 있는 동안에만 카메라로 보인다
    camera() {
        local frame=$((320 * 240 * 2)) w ret
        insmod /pt/v4l2loopback.ko devices=1 card_label=Pocketop exclusive_caps=1 && sleep 1
        v4l2-ctl -d /dev/video0 --set-fmt-video-out=width=320,height=240,pixelformat=YUYV || return 1
        head -c $frame /dev/zero | tr '\0' P > /tmp/frame
        (exec > /dev/video0; for _ in $(seq 400); do dd if=/tmp/frame bs=$frame status=none; sleep 0.05; done) & w=$!
        sleep 2
        timeout 60 v4l2-ctl -d /dev/video0 --stream-mmap --stream-count=5 --stream-to=/tmp/read; ret=$?
        kill $w; wait $w 2> /dev/null
        [ $ret = 0 ] && [ "$(tr -dc P < /tmp/read | wc -c)" = $((frame * 5)) ] || { ls -l /tmp/read; v4l2-ctl -d /dev/video0 -D; return 1; }
    }
    filesystems() { local f; for f in 9p overlay squashfs binfmt_misc fuse cgroup2; do grep -qw $f /proc/filesystems || { echo "$f 없음"; return 1; }; done; }
    cgroups() { mount -t cgroup2 cgroup2 $t/cgroup; local c; for c in cpuset cpu io memory pids; do grep -qw $c $t/cgroup/cgroup.controllers || { echo "$c 없음"; return 1; }; done; }
    nodes() { local n; for n in /dev/uinput /dev/net/tun /dev/loop-control /dev/fuse; do [ -c $n ] || { echo "$n 없음"; return 1; }; done; }
    vpn() { ip tuntap add dev tun0 mode tun && ip link add wg0 type wireguard && ip rule add from 192.0.2.9 table 52 && ip -6 rule add from 2001:db8::9 table 52; }
    try filesystems "9p overlay squashfs binfmt_misc fuse cgroup2" filesystems
    try nodes "uinput tun loop fuse" nodes
    try cgroups "cpuset cpu io memory pids" cgroups
    try overlay "덮어쓴 것이 위층에만 남음" overlay
    try nat-nft "네임스페이스에서 브리지와 nftables NAT 을 지나 바깥까지" network nat_nft; unnet
    try nat-iptables "같은 길을 iptables(nft) 로" network nat_iptables iptables-nft; unnet
    try nat-legacy "같은 길을 iptables(legacy) 로" network nat_iptables iptables-legacy; unnet
    try rules "컨테이너가 포트를 열 때의 규칙" published iptables-nft
    try rules-ipv6 "IPv6 방화벽" ip6tables-nft -A INPUT -p tcp --dport 9 -j REJECT
    try vpn "TUN, WireGuard, 정책 라우팅" vpn
    try qdisc "systemd 의 기본 큐 fq_codel" sh -c 'echo fq_codel > /proc/sys/net/core/default_qdisc && ip link add d0 type dummy && ip link set d0 up'
    try camera "v4l2loopback 에 쓴 그림이 그대로 읽힘" camera
}

stage_vulkan() {
    vulkaninfo --summary > /tmp/vk 2>&1 || true
    sed -n '/^GPU/,$p' /tmp/vk
    if grep -q 'driverName.*= venus' /tmp/vk; then
        say vulkaninfo PASS "$(sed -n 's/.*deviceName *= *//p' /tmp/vk | head -1)"
    else
        say vulkaninfo FAIL "$(tail -3 /tmp/vk | tr '\n' ' ')"
    fi
    run compute 120 /pt/vktest compute 5
    local s0 k0 w0 b0; s0=$(stat submits) k0=$(stat kicks_sent) w0=$(stat wakes) b0=$(stat submit_bytes)
    run triangle 240 /pt/vktest triangle 300
    say triangle INFO "두 자리에 300장씩: 통로 명령 $(($(stat submits) - s0))개($(($(stat submit_bytes) - b0)) 바이트), 앱을 깨움 $(($(stat kicks_sent) - k0)), 깨워짐 $(($(stat wakes) - w0))"
    check_empty vulkan-clean
}

stage_multi() {
    run two-a 240 /pt/vktest loop 15 & local a=$!
    run two-b 240 /pt/vktest loop 15 & local b=$!
    sleep 5
    say two INFO "동시에 도는 컨텍스트 $(stat contexts)개"
    wait $a $b
    run share 240 /pt/vktest share
    check_empty multi-clean
}

stage_fill() {
    run fill 240 /pt/vktest fill
    stat_line fill
    check_empty fill-clean
}

# 프로그램을 띄우고 끄기를 되풀이한다. 렌더러의 메모리는 밖에서 표시마다 잰다.
stage_churn() {
    local i out
    for i in $(seq 0 60); do
        # 비어 있을 때의 렌더러를 견준다. 앞의 12번은 캐시가 차는 동안이라 세지 않는다
        if [ $((i % 12)) = 0 ] && [ "$i" -gt 0 ]; then
            for _ in $(seq 50); do [ "$(stat contexts) $(stat dying)" = "0 0" ] && break; sleep 0.1; done
            sleep 0.5; say churn ASK "mark churn-$i"; sleep 1.2
        fi
        out=$(run churn 60 /pt/vktest triangle 3) || { echo "$out"; return; }
    done
    say churn PASS "프로그램을 $((i + 1))번 띄우고 끔"
    check_empty churn-clean
}

# compositor_is <이름> <지금의 컴포지터> <앞 렌더러의 것이면 1>: 우분투의 감시(pocketop-desktop watch)가 읽는 값
compositor_is() {
    local i said
    for i in $(seq 20); do said=$(cat ${stats%/*}/compositor); [ "$said" = "$2 $3" ] && { say "$1" PASS "compositor $said"; return; }; sleep 0.1; done
    say "$1" FAIL "compositor 가 '$2 $3' 이어야 하는데 '$said'"
}

# 앱의 렌더러가 죽었다 다시 뜬다. 돌던 프로그램은 오류로 끝나고 새 프로그램은 되어야 한다.
stage_restart() {
    local gen; gen=$(stat gen)
    PT_STEP=victim timeout 60 /pt/vktest loop 50 > /tmp/victim 2>&1 & local v=$!
    /pt/kmstest hold 600 & local old=$!
    sleep 5
    compositor_is restart-compositor $old 0
    say restart ASK "restart-host 10"
    wait_link_down
    compositor_is restart-compositor-unlinked $old 0
    wait $v; local ret=$?
    # 틀린 그림을 성공으로 받으면 안 된다: Vulkan 의 오류(= -4 …)거나 Mesa 가 스스로 멈춘 것이어야 한다
    local said; said=$(tr '\n|' '  ' < /tmp/victim | head -c 300)
    if grep -qE ' = -[0-9]+$' /tmp/victim || { [ $ret = 134 ] && grep -q abort /tmp/victim; }; then
        say restart-victim PASS "돌던 프로그램이 오류를 받고 끝남($ret): $said"
    else
        say restart-victim FAIL "끝난 값 $ret: $said"
    fi
    wait_new_link "$gen"
    compositor_is restart-compositor-left-behind $old 1
    kill $old; wait $old 2> /dev/null
    # 끊긴 동안 뜬 컴포지터는 다음 렌더러를 쓴다
    gen=$(stat gen)
    say restart ASK "restart-host 10"
    wait_link_down
    /pt/kmstest info & local new=$!
    wait $new
    compositor_is restart-compositor-born-unlinked $new 0
    wait_new_link "$gen"
    compositor_is restart-compositor-of-the-next $new 0
    run restart 120 /pt/vktest triangle 3
    check_empty restart-clean
}

# 앱이 죽지는 않고 멎는다. 놓으라는 말을 앱에 못 전한 메모리를 다른 프로그램에 다시 나눠 주면 안 되므로 이음을 끊어야 한다
stage_stall() {
    local gen; gen=$(stat gen)
    say stall ASK "stop-host"; sleep 1.2
    run stall 90 /pt/kmstest clog
    sleep 1
    say stall-link "$([ "$(stat link)" = 0 ] && echo PASS || echo FAIL)" "멎은 앱과의 이음: $(tr '\n' ' ' < $stats)"
    say stall ASK "restart-host"
    wait_new_link "$gen"
    run stall-again 120 /pt/vktest triangle 3
    check_empty stall-clean
}

# 4K 창 여럿. 창(함께 보는 메모리)은 작고 창 밖의 한도도 정해져 있다 (test-qemu.sh 의 crowd)
stage_crowd() {
    local -x VK_DRIVER_FILES=/pt/mesa/virtio_icd.json
    local i
    # 한 변 2880 은 3840x2160 과 넓이가 같다: 한 장 32MB
    run crowd 600 /pt/vktest windows 8 2880
    check_empty crowd-clean
    # 화면 공유처럼 버퍼를 만들어 넘기고 놓기를 되풀이한다. 하나라도 남으면 check_empty 가 안다
    for i in $(seq 8); do run crowd-share 120 /pt/vktest share-hidden > /tmp/share || { cat /tmp/share; break; }; done
    tail -1 /tmp/share
    check_empty crowd-share-clean
    # 프로그램 하나의 고정 몫: 삼각형을 그리는 가장 작은 프로그램
    PT_STEP=fixed timeout 60 /pt/vktest loop 6 > /dev/null 2>&1 &
    sleep 4; say crowd-fixed INFO "$(tr '\n' ' ' < ${stats%stats}programs)"; wait
}

# 새는 프로그램이 다 가져간 뒤에 컴포지터가 뜨고 그린다. 나중에 온 보통 프로그램은 오류를 받는다
stage_crowd-full() {
    local -x VK_DRIVER_FILES=/pt/mesa/virtio_icd.json MESA_LOADER_DRIVER_OVERRIDE=zink D3D_ALWAYS_SOFTWARE=1
    local h i ret
    PT_STEP=crowd-hog /pt/vktest hog > /tmp/hog 2>&1 & h=$!
    for i in $(seq 300); do grep -q HELD /tmp/hog && break; sleep 0.2; done
    cat /tmp/hog
    PT_STEP=late timeout 60 /pt/vktest triangle 3 > /tmp/late 2>&1; ret=$?
    # 시간이 다 된 것(124)이나 죽은 것(128 넘음. 134 는 Mesa 가 스스로 멈춘 것이라 된다)은 오류를 받은 것이 아니다
    if [ $ret != 0 ] && { [ $ret -lt 124 ] || [ $ret = 134 ]; }; then
        say crowd-late PASS "나중에 온 프로그램은 오류를 받음($ret): $(tr '\n|' '  ' < /tmp/late | head -c 200)"
    else
        say crowd-late FAIL "끝난 값 $ret: $(tr '\n|' '  ' < /tmp/late | head -c 200)"
    fi
    say kms ASK "mark kms"; sleep 1.2
    run crowd-compositor 240 /pt/kmstest-gl gl 120 3
    sleep 0.5; say kms ASK "mark kms-end"; sleep 1.2
    tr '\n' ' ' < ${stats%stats}programs; echo
    kill -0 $h && say crowd-held PASS "그동안 다른 프로그램이 다 쥐고 있었음" || say crowd-held FAIL "쥐고 있던 프로그램이 먼저 끝남"
    kill -KILL $h; wait $h 2> /dev/null
    stat_line crowd-full
    check_empty crowd-full-clean
}

# 화면 장치: CPU 로 그린 무늬를 내고, 앱 쪽에서 장마다 견준다
stage_kms() {
    run kms-info 30 /pt/kmstest info || return
    run kms-reject 30 /pt/kmstest reject
    say kms ASK "mark kms"; sleep 1.2
    run kms-flip 240 /pt/kmstest flip 120
    sleep 0.5; say kms ASK "mark kms-end"; sleep 1.2
    # 앱이 멈춰 있어도 flip 은 우리 시계로 끝나야 한다 (KWin 은 1초를 기다리고 드라이버 탓을 한다)
    local t0; t0=$(stat flip_timeouts)
    say kms ASK "stop-host"; sleep 1.2
    run kms-stopped 60 /pt/kmstest flip 20
    say kms ASK "cont-host"; sleep 1.2
    say kms-timeouts "$([ $(($(stat flip_timeouts) - t0)) -ge 10 ] && echo PASS || echo FAIL)" "앱이 멈춘 동안 스스로 끝낸 flip $(($(stat flip_timeouts) - t0))개"
    run kms-again 60 /pt/kmstest flip 20
    stat_line kms
    check_empty kms-clean
}

# 둘째 화면을 꽂고 크기를 바꾸고 뺀다
stage_second() {
    say second ASK "mark second"; sleep 1.2
    run second 120 /pt/kmstest second
    say second ASK "mark second-end"; sleep 1.2
    stat_line second
    check_empty second-clean
}

# 모니터를 도는 동안 바꾼다. kms-resize 는 바로 그리는 길로 KWin 처럼 GL 로 그리며
stage_resize() { resize resize /pt/kmstest resize; }
stage_kms-resize() {
    local -x VK_DRIVER_FILES=/pt/mesa/virtio_icd.json MESA_LOADER_DRIVER_OVERRIDE=zink D3D_ALWAYS_SOFTWARE=1
    resize kms-resize /pt/kmstest-gl resize direct
}
resize() {
    local name=$1; shift
    say "$name" ASK "mark resize"; sleep 1.2
    run "$name" 300 "$@"
    say "$name" ASK "mark resize-end"; sleep 1.2
    stat_line "$name"
    check_empty "$name-clean"
}

# 화면을 끄고 켠다. 끝에서 보는 커널 경고도 이 단계의 판정이다: 남은 알림은 커널의 참조 수를 깨뜨린다
stage_kms-off() {
    run kms-off 200 /pt/kmstest off
    run kms-off-again 60 /pt/kmstest flip 20
    check_empty kms-off-clean
}

# KWin 과 같은 길: Zink 이 그린 GBM 버퍼(dmabuf)를 울타리와 함께 낸다
stage_kms-gl() {
    local -x VK_DRIVER_FILES=/pt/mesa/virtio_icd.json MESA_LOADER_DRIVER_OVERRIDE=zink D3D_ALWAYS_SOFTWARE=1
    say kms ASK "mark kms"; sleep 1.2
    run kms-gl 240 /pt/kmstest-gl gl 120 2  # 두 장이면 방금 물러난 그림에 바로 다시 그린다
    sleep 0.5; say kms ASK "mark kms-end"; sleep 1.2
    say kms ASK shoot; sleep 1
    check_empty kms-gl-clean
}

# 진짜 화면은 물러난 버퍼를 한 박자쯤 더 읽는다. 그동안에도 박자마다 한 장이 나와야 한다 (폰에서 바로 그리는 길이 반으로
# 묶이던 것). 세 장이면 놓임을 기다릴 틈이 있고, 놓임이 두 박자면 네 장이 있어야 한다.
stage_kms-beat() {
    local -x VK_DRIVER_FILES=/pt/mesa/virtio_icd.json MESA_LOADER_DRIVER_OVERRIDE=zink D3D_ALWAYS_SOFTWARE=1
    say kms ASK "mark kms"; sleep 1.2
    run kms-beat 240 /pt/kmstest-gl gl 120 "$(sed -n 's/.*pt\.buffers=\([0-9]*\).*/\1/p' /proc/cmdline)" 1.2
    sleep 0.5; say kms ASK "mark kms-end"; sleep 1.2
    stat_line kms-beat
    check_empty kms-beat-clean
}

# KWin 은 vblank 바로 앞에서 낸다. 앱이 그 장의 복사를 GPU 에 거는 데 오래 걸려도 그 vblank 에 가져간 것이어야 한다.
stage_kms-late() {
    local -x VK_DRIVER_FILES=/pt/mesa/virtio_icd.json MESA_LOADER_DRIVER_OVERRIDE=zink D3D_ALWAYS_SOFTWARE=1
    say kms ASK "mark kms"; sleep 1.2
    run kms-late 240 /pt/kmstest-gl gl 120 3 1.2 10
    sleep 0.5; say kms ASK "mark kms-end"; sleep 1.2
    stat_line kms-late
    check_empty kms-late-clean
}

# KWin 이 GPU 를 기다리며 서지 않게 하는 설정(venus_implicit_fencing)은 그 프로그램에만 켜야 한다. 환경 변수는 KWin 이 띄우는
# Xwayland 와 입력기에 물려지지만, Mesa 의 설정 파일은 실행 파일의 이름으로 가른다. 켜지면 다 그려지기
# 전에 돌아온다: 돌아온 때와 다 그려진 때의 차이로 본다.
stage_kms-drirc() {
    local -x VK_DRIVER_FILES=/usr/share/vulkan/icd.d/virtio_icd.json MESA_LOADER_DRIVER_OVERRIDE=zink D3D_ALWAYS_SOFTWARE=1
    local name out all='' ok=1
    mount -t tmpfs tmpfs /usr/share/drirc.d
    for name in kwin_wayland kmstest-gl; do
        cat > /usr/share/drirc.d/10-pocketop.conf <<EOF
<?xml version="1.0"?>
<driconf><device driver="venus"><application name="시험" executable="$name">
<option name="venus_implicit_fencing" value="true" /></application></device></driconf>
EOF
        out=$(run kms-drirc 120 /pt/kmstest-gl gl 60 3 | tee /dev/ttyAMA0 | sed -n 's/.*그리라고 하기 \([0-9.]*\)ms, 다 그려지기까지 \([0-9.]*\)ms.*/\1 \2/p')
        all="$all $out"
    done
    umount /usr/share/drirc.d
    # shellcheck disable=SC2086
    set -- $all
    [ $# = 4 ] && awk "BEGIN { exit !($2 - $1 < $2 * 0.1 && $4 - $3 > ($2 - $1) * 5) }" || ok=
    say kms-drirc "$([ $ok ] && echo PASS || echo FAIL)" "돌아온 때/다 그려진 때 ms: 남의 이름으로 켠 파일 ${1:-없음}/${2:-없음}, 제 이름으로 켠 파일 ${3:-없음}/${4:-없음}"
}

# 우분투의 드라이버와 상류 안정판의 드라이버로 같은 것을 한다
stage_gl-ubuntu() { gl_session gl-ubuntu /usr/share/vulkan/icd.d/virtio_icd.json; }
stage_gl() { gl_session gl /pt/mesa/virtio_icd.json; }

gl_session() {
    local name=$1; local -x VK_DRIVER_FILES=$2 MESA_LOADER_DRIVER_OVERRIDE=zink WAYLAND_DISPLAY=pt
    # 시험에서만: 여기 앱 쪽 Vulkan 은 lavapipe 라 CPU 장치로 보이고 Zink 은 그런 장치를 거절한다.
    # 이 변수는 Zink 의 그 검사만 푼다(EGL 은 하드웨어 길 그대로). 폰에서는 필요 없다.
    local -x D3D_ALWAYS_SOFTWARE=1
    rm -f /tmp/*

    timeout 120 eglinfo -B -p surfaceless > /tmp/egl 2>&1
    if grep -q 'renderer.*zink.*Venus' /tmp/egl; then
        say "$name-eglinfo" PASS "$(sed -n 's/.*renderer: *//p' /tmp/egl | head -1), $(sed -n 's/.*core profile version: *//p' /tmp/egl | head -1)"
    else
        say "$name-eglinfo" FAIL "$(tail -3 /tmp/egl | tr '\n' ' ')"; return
    fi

    # 컴포지터(프로그램 하나)와 glmark2(또 하나)가 dmabuf 로 그림을 주고받는다
    weston --debug --backend=headless --renderer=gl --socket=pt --width=800 --height=600 --idle-time=0 \
        --log=/tmp/weston.log > /tmp/weston.out 2>&1 & local w=$!
    local i; for i in $(seq 300); do [ -S /run/user/pt ] && break; sleep 0.2; done
    if grep -q 'GL renderer:.*zink.*Venus' /tmp/weston.log && [ -S /run/user/pt ]; then
        say "$name-weston" PASS "GL 렌더러가 Zink 위의 Venus"
    else
        say "$name-weston" FAIL "$(tail -3 /tmp/weston.log | tr '\n' ' ')"; kill $w; return
    fi

    gl_long "$name" "$w"
    shoot_weston "$name"
    pkill -x glmark2-es2-way; sleep 1
    gl_validate "$name"

    pkill -9 -x glmark2-es2-way
    kill $w; wait $w 2>/dev/null
    check_empty "$name-clean"
}

# 창을 닫을 때 프로그램이 죽지 않는가. 우리 드라이버는 다 닫아야 하고, 우분투의 것은 끊겨야 시험이 맞게 보는 것이다 (docs/UPSTREAM.md
# U-30, U-31). 우분투의 것도 다 닫으면 상류가 고친 것이니 패치를 뺄 때다.
stage_close() {
    local -x MESA_LOADER_DRIVER_OVERRIDE=zink WAYLAND_DISPLAY=pt D3D_ALWAYS_SOFTWARE=1
    rm -rf /tmp/* /run/user/pt*
    VK_DRIVER_FILES=/pt/mesa/virtio_icd.json weston --backend=headless --renderer=gl --socket=pt --width=800 --height=600 \
        --idle-time=0 --log=/tmp/weston.log > /tmp/weston.out 2>&1 & local w=$! i ret
    for i in $(seq 300); do [ -S /run/user/pt ] && break; sleep 0.2; done

    VK_DRIVER_FILES=/pt/mesa/virtio_icd.json timeout 600 /pt/wl-close 200 > /tmp/close 2>&1; ret=$?
    cat /tmp/close
    # 창 둘에 하나는 옛 창과 같은 주소를 골라 만든다. 못 만들었으면 U-31 을 보지 않은 것이다
    if [ $ret = 0 ] && grep -q '그리는 것: zink.*Venus' /tmp/close && [ "$(sed -n 's/.*같은 주소 \([0-9]*\)개.*/\1/p' /tmp/close)" -ge 90 ]; then
        say close PASS "$(tail -1 /tmp/close)"
    else
        say close FAIL "끝난 값 $ret: $(tail -2 /tmp/close | tr '\n' ' ')"
    fi

    VK_DRIVER_FILES=/pt/mesa/virtio_icd.json MALLOC_PERTURB_=165 timeout 600 /pt/wl-close 60 2 > /tmp/close 2>&1; ret=$?
    tail -5 /tmp/close
    if [ $ret = 0 ] && ! grep -q '실패 0번' /tmp/close; then
        say close-nomem PASS "표면을 감싸지 못해도 산다: $(tail -1 /tmp/close)"
    else
        say close-nomem FAIL "끝난 값 $ret: $(tail -2 /tmp/close | tr '\n' ' ')"
    fi

    VK_DRIVER_FILES=/usr/share/vulkan/icd.d/virtio_icd.json timeout 600 /pt/wl-close 200 > /tmp/close 2>&1; ret=$?
    cat /tmp/close
    case $ret in
        2) say close-ubuntu PASS "고치지 않은 드라이버는 끊긴다: $(tail -1 /tmp/close)" ;;
        0) say close-ubuntu INFO "우분투의 드라이버도 다 닫았다. U-30, U-31 을 뺄 수 있는지 본다: $(tail -1 /tmp/close)" ;;
        *) say close-ubuntu FAIL "끝난 값 $ret: $(tail -2 /tmp/close | tr '\n' ' ')" ;;
    esac
    kill $w; wait $w 2>/dev/null
    check_empty close-clean
}

# start_weston <드라이버의 json> [weston 인자…]: 창을 보여 줄 컴포지터. 번호는 $weston
start_weston() {
    local i icd=$1; shift
    rm -rf /tmp/* /tmp/.X* /run/user/pt*
    mkdir -m 1777 /tmp/.X11-unix
    VK_DRIVER_FILES=$icd weston --debug --backend=headless --renderer=gl --socket=pt --width=800 --height=600 \
        --idle-time=0 --log=/tmp/weston.log "$@" > /tmp/weston.out 2>&1 & weston=$!
    for i in $(seq 300); do [ -S /run/user/pt ] && break; sleep 0.2; done
}

# weston 이 합성한 화면. 밖에서 <이름>.png 로 푼다
shoot_weston() {
    (cd /tmp && timeout 60 weston-screenshooter 2>&1 | head -3)
    [ -s "$(ls /tmp/wayland-screenshot-*.png 2>/dev/null)" ] &&
        { echo "PNG-BEGIN $1"; base64 /tmp/wayland-screenshot-*.png; echo "PNG-END"; }
}

# window_run <이름> <window 의 인자…>: 프로그램이 멈춰 선 자리마다 밖의 렌더러의 메모리에 표시를 남긴다 (test-qemu.sh 의 window_memory)
window_run() {
    local name=$1 line; shift
    rm -f /tmp/go; mkfifo /tmp/go; exec 7<> /tmp/go
    timeout 400 /pt/window "$@" <&7 2>&1 | while read -r line; do
        echo "$name: $line"
        case $line in "HOLD "*) say "$name" ASK "mark $name-${line#HOLD }"; sleep 1.5; [ "$name $line" != "x11 HOLD shown" ] || shoot_weston x11; echo go >&7 ;; esac
    done
    return "${PIPESTATUS[0]}"
}

# X11 프로그램의 창. 그린 그림이 X 서버와 컴포지터까지 그대로 가는지, 장마다 한 번 더 복사하지 않는지 (docs/UPSTREAM.md U-58). 복사하면 창마다
# 그림을 한 벌 더 쥐므로 메모리로 안다. 우분투의 드라이버는 복사한다: 그것도 복사하지 않게 되면 상류의 것이 우분투에 온 것이다
stage_x11() {
    local -x MESA_LOADER_DRIVER_OVERRIDE=zink WAYLAND_DISPLAY=pt DISPLAY=:0 D3D_ALWAYS_SOFTWARE=1 VK_DRIVER_FILES
    local name weston
    for name in x11-ubuntu x11; do
        VK_DRIVER_FILES=/pt/mesa/virtio_icd.json; [ $name = x11 ] || VK_DRIVER_FILES=/usr/share/vulkan/icd.d/virtio_icd.json
        start_weston /pt/mesa/virtio_icd.json --xwayland
        if window_run $name 512 512; then say $name PASS "X 서버가 받은 그림이 모두 맞음"; else say $name FAIL "끝난 값 $?"; grep -hv "^\[.*  *extension\|^ " /tmp/weston.log /tmp/weston.out | tail -n 30; fi
        kill $weston; wait $weston 2> /dev/null
        check_empty $name-clean
    done
}

# 두 프로그램이 오래 함께 돈다: 죽지 않고, 메모리가 늘지 않아야 한다. glmark2 는 뒤에 남겨 둔다.
# 메모리는 초가 아니라 장면으로 센다. glmark2 의 것은 장면이 바뀔 때 2MB 씩 오르다 열 장면쯤 뒤에 멎고, 그 뒤로는 2MB 를 오르내린다.
# 그래서 마지막으로 오른 뒤 PT_SCENES 장면을 그리는 동안 그 값을 1MB 넘게 넘지 않으면 된 것이다. 그 세 배를 그리고도 오르면 새는 것이다.
gl_long() {
    local name=$1 w=$2 frames=nframes=150:duration=120 n=0 seen=0 since=$SECONDS t0=$SECONDS said=
    glmark2-es2-wayland -s 256x256 --run-forever -b build:$frames -b texture:$frames \
        -b shading:$frames:shading=phong > /tmp/glmark 2>&1 & local g=$!
    say "$name" ASK "mark $name"
    while [ -z "$said" ] && kill -0 $g 2>/dev/null; do
        sleep 0.5
        n=$(grep -c FPS: /tmp/glmark)
        # 장면이 끝날 때마다 밖의 렌더러의 메모리도 한 번 잰다 (test-qemu.sh 의 leak)
        [ "$n" = "$seen" ] || { seen=$n since=$SECONDS; say "$name" ASK "mark $name@$n"; }
        [ $((SECONDS - since)) -lt 120 ] || break
        echo "$n $(stat window_bytes) $(stat resources) $(ps -o rss= -p $g) $(ps -o rss= -p "$w")" >> /tmp/mem
        said=$(awk -v quiet="$PT_SCENES" 'BEGIN { room[4] = room[5] = 1024 }
            NF == 5 { n = $1; for (i = 2; i <= 5; i++) { if ($i > top[i] + room[i]) { top[i] = $i; rose = n } last[i] = $i } }
            END { if (n - rose >= quiet) ok = "PASS"; else if (n >= quiet * 3) ok = "FAIL"; else exit
                  printf "%s|%d번째 장면까지 오르고 %d번째까지 그대로: 창 %d 바이트, 자원 %d, glmark2 %d KB (끝 %d), weston %d KB (끝 %d)",
                      ok, rose, n, top[2], top[3], top[4], last[4], top[5], last[5] }' /tmp/mem)
    done
    say "$name" ASK "mark $name-end"
    awk -v name="$name" '$1 != n { n = $1; print name "-mem(장면 창 자원 glmark2 weston) " $0 }' /tmp/mem
    if ! kill -0 $g 2>/dev/null; then
        say "$name-glmark2" FAIL "$((SECONDS - t0))초에 죽음: $(tail -3 /tmp/glmark | tr '\n' ' ')"; return
    elif [ -z "$said" ]; then
        say "$name-glmark2" FAIL "$n번째 장면에서 120초 넘게 멎음"; return
    elif ! grep -q 'GL_RENDERER:.*zink.*Venus' /tmp/glmark; then
        say "$name-glmark2" FAIL "$(grep GL_RENDERER /tmp/glmark)"; return
    fi
    say "$name-glmark2" PASS "$((SECONDS - t0))초 동안 살아 있음, $n 장면"
    say "$name-leak" "${said%%|*}" "${said#*|}"
    stat_line "$name"
}

# 장면마다 정해진 자리의 색을 견주는 glmark2 의 검사. 모두 도는 데 QEMU 에서 40~50초이고 기계가 바쁘면 더 든다. 그래서 전체의
# 시간이 아니라 한 장면이 60초 넘게 끝나지 않는 것을 멈춘 것으로 본다(가장 긴 refract 가 13초다).
gl_validate() {
    local name=$1 v ret said seen=0 slow=0 t0=$SECONDS last=$SECONDS
    stdbuf -oL glmark2-es2-wayland -s 800x600 --validate > /tmp/validate 2>&1 & v=$!
    while kill -0 $v 2>/dev/null; do
        sleep 1
        [ $((SECONDS - last)) -le $slow ] || slow=$((SECONDS - last))
        [ "$(wc -l < /tmp/validate)" = $seen ] || { seen=$(wc -l < /tmp/validate); last=$SECONDS; }
        [ $((SECONDS - last)) -ge 60 ] || continue
        [ "$name" = gl-ubuntu ] || hang_report glmark2-es2-way weston
        # TERM 을 받으면 glmark2 는 아직 그리지 않은 장면까지 검사해 "틀림" 으로 적고 끝난다
        kill -KILL $v; break
    done
    wait $v; ret=$?
    said="$(grep -c 'Validation: Success' /tmp/validate)개 장면이 맞음, 틀림 $(grep -c 'Validation: Failure' /tmp/validate), 색을 정해 두지 않은 장면 $(grep -c 'Validation: Unknown' /tmp/validate), $((SECONDS - t0))초(가장 긴 장면 ${slow}초)"
    if [ $ret = 0 ] && ! grep -q 'Validation: Failure' /tmp/validate && grep -q 'Validation: Success' /tmp/validate; then
        say "$name-validate" PASS "$said"
    elif [ $ret = 137 ] && [ "$name" = gl-ubuntu ]; then
        # 우분투의 26.2.4 는 큰 명령에서 스스로 멈춘다(상류 26.2.6 에서 고침). 우분투가 판을 올리면 PASS 로 바뀐다.
        say "$name-validate" INFO "알려진 Mesa 결함으로 멈춤: $said, 멈춘 자리 $(grep Validation /tmp/validate | tail -1)"
    else
        grep -v Success /tmp/validate | tail -20
        say "$name-validate" FAIL "끝난 값 $ret: $said, 마지막 $(tail -1 /tmp/validate)"
    fi
}

IFS=, read -ra stages <<< "$(sed -n 's/.*pt.stages=\([^ ]*\).*/\1/p' /proc/cmdline)"
PT_SCENES=$(sed -n 's/.*pt.scenes=\([0-9]*\).*/\1/p' /proc/cmdline)
for s in link "${stages[@]}"; do
    echo "== $s"
    "stage_$s"
done
stat_line end
if dmesg | grep -E 'WARNING:|BUG:|Oops|refcount|Unable to handle|flip_done timed out' ; then say kernel FAIL "커널 경고"; else say kernel PASS "커널 경고 없음"; fi
say "done" INFO "끝"
/pt/vktest poweroff
