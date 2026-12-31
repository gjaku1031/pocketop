#!/pt/venus/busybox sh
# shellcheck shell=dash
# 시험 initrd 의 첫 프로그램 (vm/venus/build.sh initrd). 모듈을 넣고 phone-tests.sh 를 돌린 뒤 답을 콘솔에 남기고 기다린다.
# 스스로 끄지 않는다: 앱은 렌더러를 먼저 멈추고 VM 을 끈다.
bb=/pt/venus/busybox
$bb mount -t devtmpfs dev /dev
$bb mount -t proc proc /proc
$bb mount -t sysfs sys /sys
$bb mount -t tmpfs tmp /tmp
exec < /dev/null > /dev/console 2>&1
if $bb insmod /pt/venus/pocketop_gpu.ko && /pt/venus/run; then echo "PT|done|PASS|venus"; else echo "PT|done|FAIL|venus"; fi
while :; do $bb sleep 3600; done
