#!/bin/bash
# vm-system.yml 의 걸음. 저장소의 뿌리에서, 러너에서만 쓴다.
#   runner.sh pack      full 이 뜬 디스크를 vm/build/packed 에 묶고 cuts=[자리들] 을 낸다. 묶은 것은 지운다: 러너의 자리가 넉넉하지 않다
#   runner.sh <단계>    있으면 디스크를 풀고, vm/system/test.sh 의 그 단계를 돌리고, 기록을 vm/build/logs 에 모은다
set -euo pipefail
work=vm/build/test-system packed=vm/build/packed
mkdir -p $work $packed

if [ "$1" = pack ]; then
    put() { tar -C $work -S -c "${@:2}" | zstd -q -T0 -3 -o "$packed/$1.tar.zst"; (cd $work && rm -r "${@:2}"); }
    names=()
    for f in $work/saved-*-system.img; do
        [ -e "$f" ] || continue
        n=${f##*/saved-}; n=${n%-system.img}
        case $n in desktop-*) kind=desktop ;; *) kind=system ;; esac
        put "$kind-$n" "saved-$n-system.img" "saved-$n-home.img"
        names+=("\"$n\"")
    done
    [ ! -d $work/done ] || put done-disks "done"
    [ ${#names[@]} = 0 ] || (IFS=,; echo "cuts=[${names[*]}]")
    exit
fi

case $1 in
    cut:desktop-*) from=desktop-${1#cut:} ;;
    cut:*) from=system-${1#cut:} ;;
    full) from='' ;;
    *) from=done-disks ;;
esac
if [ -n "$from" ]; then zstd -dc "$packed/$from.tar.zst" | tar -C $work -S -x; rm -r $packed; fi
sudo modprobe vhost_vsock
sudo modprobe udmabuf || true
mkdir -p vm/kernel/out vm/system/out vm/build/logs
cp vm/out/assets/vm/Image vm/kernel/out/
cp vm/out/assets/vm/initrd vm/system/out/
sha256sum vm/out/assets/vm/initrd
test=(vm/system/test.sh "$1")
[ "$1" != home ] || test=(vm/session/import/desktop-test.sh "$work/done")
[ "$1" != phone ] || test=(vm/session/phone/desktop-test.sh "$work/done")
r=0; "${test[@]}" 2>&1 | tee vm/build/logs/result.txt || r=$?
[ "$1" != home ] || work=vm/build/test-import
[ "$1" != phone ] || work=vm/build/test-phone
for f in $work/*.console $work/*.qemu $work/*.host $work/*.png; do [ ! -s "$f" ] || cp "$f" vm/build/logs/; done
exit $r
