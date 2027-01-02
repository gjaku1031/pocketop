#!/bin/bash
# 깔다 끊긴 우분투를 payload/bin/pocketop-install 이 스스로 이어서 끝내는지, 도커에서 빠르게 본다.
#   vm/system/test/cut.sh                아래의 states 와 random
#   vm/system/test/cut.sh states         드물게만 걸리는 끊긴 자리를 일부러 만들어서
#   vm/system/test/cut.sh random         아무 순간에나 CUTS 번씩(기본 6) 끊어서. 같은 순간을 다시 보려면 찍힌 SEED 를 준다
# INSTALL=<파일> 이면 그 pocketop-install 로 한다 (고치기 전의 것과 견줄 때).
# 여기서는 컨테이너를 죽일 뿐이라 디스크에 미처 못 적은 것은 잃지 않는다. 전원이 끊긴 디스크는 run.py 의 cut 이 본다.
# arm64 에서 돈다. 데스크탑은 통으로 깔면 오래 걸려 프로그램 둘로 줄인 목록을 쓴다: 꾸러미 300개쯤이 따라온다.
set -Eeuo pipefail
trap 'echo "cut.sh: $LINENO 줄에서 멈췄다: $BASH_COMMAND" >&2' ERR
cd "$(dirname -- "${BASH_SOURCE[0]}")/../../.."
install=$(realpath "${INSTALL:-vm/system/payload/bin/pocketop-install}")
SEED=${SEED:-$RANDOM}; RANDOM=$SEED
CUTS=${CUTS:-6}
# shellcheck source=/dev/null
. vm/system/SOURCE
tag=pocketop-cut-$$ failed=0 c=''
work=$(mktemp -d)
trap '[ -z "$c" ] || docker rm -f "$c" > /dev/null; docker rmi -f $tag:base $tag:system $tag:desktop > /dev/null 2>&1; rm -r "$work"' EXIT

cat > "$work/go" <<'EOF'
#!/bin/bash
exec timeout 1200 bash /run/pocketop/bin/pocketop-install "$1"
EOF
# 앱 대신 사건을 적어 둔다
cat > "$work/relay" <<'EOF'
#!/bin/sh
echo "$@" >> /root/told
EOF
# 깔린 것이 온전한지 처음부터 센다. 설치 스크립트의 셈을 쓰지 않는다 (run.py 의 whole 과 같은 것)
cat > "$work/whole" <<'EOF'
#!/bin/bash
dpkg --audit
apt-get check 2>&1 | grep '^E:'
dpkg-query -W -f='${db:Status-Status} ${Package}\n' | grep -v '^installed ' | grep -v '^config-files '
for p in $(sed 's/#.*//' /run/pocketop/packages/$1.list); do dpkg-query -W -f='${db:Status-Status}' $p | grep -qx installed || echo "missing $p"; done
dpkg --verify | awk '$2 != "c"' | grep -vE '/usr/share/(man|doc|info|lintian|locale|qt6/translations|vulkan/icd\.d)/|/libvulkan_[^/]*$'
true
EOF
mkdir "$work/packages"
cp vm/system/packages/system.list "$work/packages/"
printf 'kcalc\nkonsole\n' > "$work/packages/desktop.list"
echo "DOWNLOAD_MB=1 DISK_MB=1 CLOCK_MIN=2020-01-01" > "$work/source"
cp "$install" "$work/pocketop-install"
chmod 755 "$work" "$work"/{go,relay,whole}

# 도커가 답하지 않아도 끝없이 서 있지 않는다
docker() { timeout 1500 docker "$@"; }
start() { c=$(docker run -d "$tag:$1" sleep infinity); }
run() { docker exec -i "$c" bash -c "$1"; }
kill_it() { docker kill "$c" > /dev/null; docker start "$c" > /dev/null; }
stop() { docker rm -f "$c" > /dev/null; c=''; }
now_ms() { date +%s%3N; }

# ---- 바탕: 처음 받는 그 우분투 → 뼈대 → 데스크탑의 꾸러미를 받아 둔 것 ----
curl -fsSL --retry 5 -o "$work/base.tar.gz" "$BASE_DIR/$BASE_FILE"
echo "$BASE_SHA256  $work/base.tar.gz" | sha256sum -c - > /dev/null
docker import "$work/base.tar.gz" $tag:base > /dev/null
rm "$work/base.tar.gz"
# commit <이름> <단계>: 그 단계의 꾸러미를 받아 둔다. 끊는 시험은 깔기에서만 한다
commit() {
    run "apt-get update && apt-get -y install --download-only --no-install-recommends \$(sed 's/#.*//' /run/pocketop/packages/$2.list)" > "$work/log" 2>&1 || { cat "$work/log"; exit 1; }
    docker commit "$c" "$tag:$1" > /dev/null
}
start base
run 'mkdir -p /run/pocketop/bin /etc/apt/apt.conf.d'
docker cp -q "$work/packages" "$c:/run/pocketop/"
docker cp -q "$work/source" "$c:/run/pocketop/"
docker cp -q "$work/relay" "$c:/run/pocketop/bin/pocketop-relay"
docker cp -q "$work/pocketop-install" "$c:/run/pocketop/bin/"
docker cp -q "$work/go" "$c:/root/"
docker cp -q "$work/whole" "$c:/root/"
commit base system

declare -A took
# 깔기가 시작된 뒤 얼마나 걸리는지도 여기서 잰다
measure() {
    docker exec -d "$c" /root/go "$1"
    setting_up "$1"; local t; t=$(now_ms)
    run "until grep -q 'state=failed' /root/told || [ -e /var/lib/pocketop/$1 ]; do sleep .2; done; cat /root/told" | grep state=failed && exit 1
    took[$1]=$(($(now_ms) - t))
}
setting_up() { run "until grep -q 'what=$1-setup percent=\|what=$1-setup .*percent=' /root/told 2> /dev/null; do sleep .05; done"; }
measure system
run 'rm /root/told'
commit system desktop
echo "뼈대를 까는 데 ${took[system]}ms"
stop

bad() { failed=$((failed + 1)); echo "FAIL $1 | $2"; }
# told <이름> <맞으면 0 인 명령>: 이어 깔기가 끝난 뒤의 컨테이너를 보고 치운다
told() {
    if run "$2"; then echo "ok   $1"; else bad "$1" "$(run 'tail -4 /root/told; tail -20 /var/log/pocketop-install.log')"; fi
    stop
}
# 저장소에 없는 꾸러미를 풀어 둔다
local_deb() {
    run "mkdir -p /root/$1/DEBIAN; printf 'Package: $1\nVersion: 1\nArchitecture: all\nMaintainer: x <x@example.com>\nDescription: x\n${2:+$2\n}' > /root/$1/DEBIAN/control
        dpkg-deb -b /root/$1 /root/$1.deb; dpkg --unpack /root/$1.deb" > /dev/null
}
# hold <초> <잠금 파일>: apt 나 dpkg 가 하듯이 그동안 쥔다 (arm64 의 struct flock)
hold() {
    docker exec -d "$c" perl -MFcntl -e 'open F, ">>", $ARGV[1] or die; my $l = pack "s s x4 q q i x4", F_WRLCK, 0, 0, 0, 0; fcntl F, F_SETLK, $l or die; open G, ">/root/held"; close G; sleep $ARGV[0]' "$1" "$2"
    run 'for i in $(seq 200); do [ ! -e /root/held ] || exit 0; sleep .05; done; exit 1'
}
# finish <단계> <이름> [함께 맞아야 하는 명령]: 이어 깔아 끝나는지
finish() {
    local out r=0
    run ': > /root/told; mv /var/log/pocketop-install.log /root/before.log; :' 2> /dev/null
    docker exec "$c" /root/go "$1" > /dev/null 2>&1 || r=$?
    out=$(run "/root/whole $1" 2>&1)
    if [ $r = 0 ] && [ -z "$out" ] && run "[ -e /var/lib/pocketop/$1 ]" && { [ -z "${3:-}" ] || run "$3"; }; then
        echo "ok   $2"
    else
        failed=$((failed + 1))
        echo "FAIL $2 | rc=$r"
        run 'grep -E "state=(retrying|failed)" /root/told; tail -30 /var/log/pocketop-install.log' || true
        echo "${out:0:1000}"
    fi
    stop
}
# 깔기를 시작하고 그만큼 뒤에 죽인다
cut_after() {
    docker exec -d "$c" /root/go "$1"
    setting_up "$1"
    sleep "$(printf '%d.%03d' $(($2 / 1000)) $(($2 % 1000)))"
    kill_it
}
left() { run 'dpkg-query -W -f="\${db:Status-Abbrev}\n" | grep -v "^ii" | sort | uniq -c | tr -s " \n" " "; dpkg-query -W -f="\${db:Status-Eflag} \${Package}\n" | sed -n "s/^reinstreq //p" | tr "\n" " "'; }
mark() { run "sed -i '/^Package: $1\$/,/^\$/s/^Status: .*/Status: install reinstreq unpacked/' /var/lib/dpkg/status; dpkg-query -W -f='\${db:Status-Eflag}' $1 | grep -qx reinstreq"; }

states() {
    # 한 꾸러미를 다 풀고 "다시 풀어야 함" 을 지우기 바로 앞. dpkg 는 이것을 configure 하지 않는다
    start system; cut_after desktop $((took[system] / 4))
    run 'echo "libc6 install" | dpkg --set-selections'   # 밀린 장부(updates/)를 status 에 합친다
    local p; p=$(run 'dpkg-query -W -f="\${db:Status-Abbrev} \${Package}\n" | sed -n "s/^iU  *//p" | grep ^lib | tail -1')
    [ -n "$p" ] || { echo "FAIL 깔기 전이나 다 깔린 뒤에 끊겼다"; exit 1; }
    mark "$p"; finish desktop "states/unpacked-but-not-trusted ($p)"

    # 지울 수 없는 것이 그렇게 끊긴 때. 뼈대를 까는 가운데로도
    start system; run ': > /var/lib/pocketop/doing-desktop'; mark libc6; finish desktop states/libc
    start base; run 'mkdir -p /var/lib/pocketop; : > /var/lib/pocketop/doing-system'; mark libc6; finish system states/libc-in-system

    # 짝이 되는 꾸러미의 하나만 새 판. 바탕의 판이 무엇이든 되게, 깔린 libgcc-s1 을 한 판 옛것으로 적는다
    local s
    for s in system desktop; do
        if [ $s = system ]; then start base; else start system; fi
        run "mkdir -p /var/lib/pocketop; : > /var/lib/pocketop/doing-$s
            sed -i '/^Package: libgcc-s1\$/,/^\$/{s/^Version: .*/&~/;s/gcc-16-base (= \([^)]*\))/gcc-16-base (= \1~)/}' /var/lib/dpkg/status"
        if run 'apt-get check' > /dev/null 2>&1; then bad states/half-upgraded-$s "어긋난 자리를 만들지 못했다"; stop
        else finish $s states/half-upgraded-$s; fi
    done

    # apt 의 목록이 빈 채로 남은 때. 저장소에 아무것도 없는 것으로 보고 시스템의 꾸러미를 지우면 안 된다
    start system
    run ': > /var/lib/pocketop/doing-desktop; for f in /var/lib/apt/lists/*_Packages*; do : > $f; done; ! apt-get --print-uris download zlib1g > /dev/null 2>&1'
    mark zlib1g; finish desktop states/empty-lists

    # 받아 둔 꾸러미의 크기는 맞고 속이 상한 때
    start system
    run ': > /var/lib/pocketop/doing-desktop; f=$(ls /var/cache/apt/archives/kcalc_*.deb); n=$(stat -c %s $f); head -c $n /dev/zero > $f'
    finish desktop states/bad-download

    # 사람이 저장소보다 새 판을 깔던 순간에 끊긴 때. 저장소의 판으로 돌아간다
    start system
    run ": > /var/lib/pocketop/doing-desktop; sed -i '/^Package: zlib1g\$/,/^\$/s/^Version: .*/Version: 9:99/' /var/lib/dpkg/status"
    mark zlib1g; finish desktop states/newer-than-the-archive

    # 끊긴 것이 아니라 사람이 더 새 판을 깔고 있던 때. 저장소의 판을 받는 사이에 끝나면 그대로 둔다. 받기가 끝난 바로 뒤에 장부를 바꿔 그때를 만든다
    start base
    run "mkdir -p /var/lib/pocketop; : > /var/lib/pocketop/doing-system; sed -i '/^Package: zlib1g\$/,/^\$/s/^Version: .*/Version: 9:99/' /var/lib/dpkg/status
        cat > /usr/local/sbin/apt-get; chmod +x /usr/local/sbin/apt-get" << 'EOF'
#!/bin/sh
/usr/bin/apt-get "$@"; r=$?
case " $* " in *" --print-uris "*) ;; *" download "*) sed -i '/^Package: zlib1g$/,/^$/s/^Status: .*/Status: install ok installed/' /var/lib/dpkg/status; : > /root/finished ;; esac
exit $r
EOF
    mark zlib1g; finish system states/newer-being-installed '[ -e /root/finished ] && dpkg-query -W -f="\${Version}" zlib1g | grep -qx 9:99'

    # 저장소에 없고 다른 것이 기대는 것. 고치지는 못해도 지우지 않고, 까닭을 대고 끝낸다
    start system; local_deb mine; local_deb yours "Depends: mine"; run 'dpkg --configure mine yours' > /dev/null; mark mine
    run ': > /var/lib/pocketop/doing-desktop; : > /root/told; timeout 300 /root/go desktop > /dev/null 2>&1; true'
    told states/needed-but-not-in-the-archive 'dpkg-query -W mine yours > /dev/null && tail -1 /root/told | grep -q "state=failed.*error=packages.*mine"'

    # 사람이 apt 를 쓰는 중. 실패로 세지 않고, 알리며 기다렸다가 이어 간다. 놓지 않으면 그만둔다
    start base; run 'mkdir -p /var/lib/pocketop; : > /var/lib/pocketop/doing-system'; mark libc6; hold 45 /var/lib/dpkg/lock-frontend
    finish system states/dpkg-in-use 'grep -q "state=retrying.*error=busy" /root/told && ! grep -q error=packages /root/told && [ "$(grep -c "half unpacked" /var/log/pocketop-install.log)" = 1 ]'
    start base; hold 25 /var/lib/apt/lists/lock
    finish system states/apt-in-use 'grep -q "state=retrying.*error=busy" /root/told && ! grep -q error=network /root/told'
    start base; hold 300 /var/lib/dpkg/lock-frontend
    run 'sed -i s/busy_max=600/busy_max=20/ /run/pocketop/bin/pocketop-install; timeout 250 /root/go system > /dev/null 2>&1; true'
    told states/in-use-for-too-long '[ "$(grep -c "state=retrying.*error=busy" /root/told)" = 2 ] && tail -1 /root/told | grep -q "state=failed.*error=busy"'

    # 밖으로 나가는 길이 막힌 채. 말없이 apt 를 기다리지 않고 까닭을 알리다가, 열리면 바로 이어 간다. nft 는 앱 대신 파일로 흉내 낸다
    start base
    run 'printf "#!/bin/sh\ncat /root/way 2> /dev/null\n" > /usr/local/sbin/nft; chmod +x /usr/local/sbin/nft
        printf "table inet pocketop_out {\n\tcomment \"held\"\n\tchain turn {\n\t}\n}\n" > /root/way'
    docker exec -d "$c" sh -c 'sleep 25; sed -i /comment/d /root/way; sleep 20; rm /root/way'
    finish system states/no-way-out 'grep -q "state=retrying.*error=held" /root/told && grep -q "state=retrying.*error=blocked" /root/told && ! grep -q error=network /root/told'

    # 받는 가운데 길이 막힌 때. apt 가 포기할 때까지(1분 남짓) 말없이 있지 않고 까닭을 알린다. 열리면 받던 것이 이어지고, 알리던 쪽은 남지 않는다
    start base
    run 'printf "#!/bin/sh\ncat /root/way 2> /dev/null\n" > /usr/local/sbin/nft; cat > /usr/local/sbin/apt-get; chmod +x /usr/local/sbin/nft /usr/local/sbin/apt-get' << 'EOF'
#!/bin/sh
case " $* " in *" --download-only "*) if [ ! -e /root/was ]; then
    : > /root/was; printf 'table inet pocketop_out {\n\tcomment "held"\n}\n' > /root/way; sleep 15; : > /root/open; rm /root/way; sleep 12; fi ;; esac
exec /usr/bin/apt-get "$@"
EOF
    finish system states/way-lost-while-downloading '[ -e /root/open ] && grep -A1 "state=retrying.*error=held" /root/told | grep -q state=running && ! grep -q error=network /root/told && ! pgrep -f "[p]ocketop-install system"'

    # 저장소에 없는 것이 그렇게 끊긴 때. 네트워크가 안 된다며 끝없이 기다리지 않는다
    start system
    local_deb mine; run ': > /var/lib/pocketop/doing-desktop'
    mark mine; finish desktop states/not-in-the-archive
}

random() {
    local s i t from
    start system; measure desktop; stop
    echo "데스크탑을 까는 데 ${took[desktop]}ms, SEED=$SEED"
    for s in system desktop; do
        from=base; [ $s = system ] || from=system
        for i in $(seq "$CUTS"); do
            # 반은 시작하고 2초 안에서: 바탕의 꾸러미를 새 판으로 바꾸는 때다
            t=$(((RANDOM * 32768 + RANDOM) % (i % 2 ? 2000 : took[$s])))
            start $from; cut_after $s $t
            finish $s "random/$s-${t}ms ($(left))"
        done
    done
}

[ $# != 0 ] || set -- states random
for what in "$@"; do
    case $what in states | random) $what ;; *) echo "cut.sh: $what?" >&2; exit 2 ;; esac
done
[ $failed = 0 ] || { echo "$failed 개가 실패했다"; exit 1; }
