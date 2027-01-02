#!/pt/venus/busybox sh
# shellcheck shell=dash
# 디스크 없는 게스트에서 도는 Venus 시험. initrd-init.sh 가 부른다. 하나라도 틀리면 1 로 끝난다.
#   커널 인자 pt.stages=vulkan,bench,multi,share,fill (기본은 모두)  pt.seconds=<재기 하나의 초, 기본 5>
#             pt.wait_spin_us=<게스트가 자기 전에 울타리를 지켜보는 시간, 기본 0>
#             pt.driver=ubuntu | upstream (기본 ubuntu 로 모두 한 뒤, upstream 으로 vulkan·share 를 한 번 더)
# 결과 줄: PT|venus|PASS·FAIL·INFO|…
bb=/pt/venus/busybox
root=/pt/venus
stats=/sys/devices/platform/pocketop-gpu/stats
export PT_STEP=venus HOME=/tmp
failed=0

say() { echo "PT|venus|$1|$2"; [ "$1" != FAIL ] || failed=1; }
arg() { $bb sed -n "s/.*pt\.$1=\([^ ]*\).*/\1/p" /proc/cmdline; }
stat() { $bb tr ' ' '\n' < $stats | $bb sed -n "s/^$1=//p"; }
run() {
    limit=$1; shift
    $bb timeout "$limit" "$@"
    ret=$?
    [ $ret = 0 ] || say FAIL "$($bb basename "$1") $2: 끝난 값 $ret"
    return $ret
}

vulkan() {
    # 못 하는 기능과 한계를 통째로 남긴다: 폰을 돌려준 뒤에 Zink 과 KWin 이 될지 갈라 보려고
    if $bb timeout 60 $root/vulkaninfo > /tmp/vk 2>/tmp/vk.err; then
        say PASS "vulkaninfo $($bb sed -n 's/^\tdeviceName *= *//p' /tmp/vk | $bb head -1), $($bb sed -n 's/^\tdriverInfo *= *//p' /tmp/vk | $bb head -1)"
        # 하나라도 없으면 그 창 시스템의 GL 프로그램이 죽는다 (Zink 는 있는지 보지 않고 부른다)
        for x in xcb wayland; do $bb grep -q "VK_KHR_${x}_surface" /tmp/vk || say FAIL "드라이버에 VK_KHR_${x}_surface 가 없음"; done
        [ -n "$quiet" ] || $bb grep -E '= false$|VK_[A-Z]+_[a-z0-9_]+ +: extension|^\t\tmemoryTypes|propertyFlags|MEMORY_PROPERTY|timestamp' /tmp/vk |
            $bb tr -s ' \t' ' ' | $bb sed 's/ : extension revision/ r/' | $bb tr '\n' ';' | $bb fold -s -w 900 | $bb sed 's/^/VI|/'
        echo
    else
        say FAIL "vulkaninfo: $($bb head -c 300 /tmp/vk.err | $bb tr '\n' ' ')"
    fi
    run 60 $root/vktest compute 20
    run 60 $root/vktest triangle 300
}

# 통로(vsock)의 인터럽트, 코어 사이의 신호, 통로의 스레드가 잔 횟수
irqs() { $bb awk -v want="$1" '$0 ~ want { for (i = 2; i <= NF && $i ~ /^[0-9]+$/; i++) n += $i } END { print n + 0 }' /proc/interrupts; }
link_sleeps() { for p in /proc/[0-9]*; do [ "$($bb cat "$p/comm" 2>/dev/null)" != pocketop-gpu ] || $bb sed -n 's/^voluntary_ctxt_switches:[^0-9]*//p' "$p/status"; done; }

bench() {
    s0=$(stat submits) k0=$(stat kicks_sent) w0=$(stat wakes) v0=$(irqs virtio) i0=$(irqs IPI) l0=$(link_sleeps)
    for size in 256 1024 2048; do run 60 $root/vktest bench "$seconds" $size; done
    say INFO "bench 통로 명령 $(($(stat submits) - s0)), 앱을 깨움 $(($(stat kicks_sent) - k0)), 깨워짐 $(($(stat wakes) - w0))"
    k=$(($(stat kicks_sent) - k0)) w=$(($(stat wakes) - w0)) l=$(($(link_sleeps) - l0))
    say INFO "bench virtio 인터럽트 $(($(irqs virtio) - v0)), 코어 사이의 신호 $(($(irqs IPI) - i0)), 통로의 스레드가 잔 횟수 $l"
    # 앱을 깨운 바이트마다 답 꾸러미에 함께 깨면 k + 2w 번쯤 잔다 (docs/FINDINGS.md F-216)
    if [ "$l" -lt $((w + k / 4)) ]; then say PASS "앱이 깨울 때만 깸"; else say FAIL "앱이 $w번 깨우는 동안 $l번 깸 (앱을 깨운 것 $k번)"; fi
}

multi() {
    run 60 $root/vktest loop "$seconds" & a=$!
    run 60 $root/vktest loop "$seconds" & b=$!
    wait $a || failed=1
    wait $b || failed=1
}

share() { run 60 $root/vktest share; }
fill() { run 120 $root/vktest fill; }

empty() {
    for _ in 1 2 3 4 5 6 7 8 9 10; do
        [ "$(stat contexts) $(stat resources) $(stat dying)" = "0 0 0" ] && { say PASS "$1 뒤에 남은 컨텍스트·자원 없음"; return; }
        $bb sleep 0.3
    done
    say FAIL "$1 뒤에 남음: $($bb tr '\n' ' ' < $stats)"
}

$bb mkdir -p /tmp
# 앱은 VM 이 뜬 뒤에 건다
for _ in $($bb seq 300); do [ "$(stat link)" = 1 ] && break; $bb sleep 0.1; done
if [ "$(stat link)" != 1 ]; then
    say FAIL "앱의 렌더러가 30초 동안 걸어 오지 않음: $($bb tr '\n' ' ' < $stats)"; exit 1
fi
say PASS "창과 vsock 으로 앱의 렌더러와 이어짐"

spin=$(arg wait_spin_us)
[ -z "$spin" ] || echo "$spin" > /sys/module/pocketop_gpu/parameters/wait_spin_us
stages=$(arg stages); seconds=$(arg seconds); driver=$(arg driver)
stages=${stages:-vulkan,bench,multi,share,fill} seconds=${seconds:-5}
if [ "$driver" != upstream ]; then
    export VK_DRIVER_FILES=$root/ubuntu/virtio_icd.json
    for s in $($bb echo "$stages" | $bb tr , ' '); do $s; empty "$s"; done
fi
if [ "$driver" != ubuntu ]; then
    export VK_DRIVER_FILES=$root/upstream/virtio_icd.json quiet=1
    [ "$driver" = upstream ] || stages=vulkan,share
    for s in $($bb echo "$stages" | $bb tr , ' '); do $s; empty "$s"; done
fi
say INFO "$($bb tr '\n' ' ' < $stats)"
exit $failed
