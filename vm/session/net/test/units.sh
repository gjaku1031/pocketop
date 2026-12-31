#!/bin/bash
# 방화벽의 유닛(../units)을 진짜 systemd 에서 본다: 우분투의 nftables.service 가 켜지고 꺼질 때마다 규칙을 모두 비워도 우리 표가 남는가.
# run.sh 가 부른다. usage: units.sh <시험 이미지>
set -euo pipefail
net=$(cd "$(dirname "$0")/.." && pwd)
name=pocketop-net-units-$$
trap 'docker rm -f "$name" > /dev/null 2>&1 || true' EXIT

boot() {   # <부팅 때 nftables.service 가 켜져 있나: yes|no>
    docker rm -f "$name" > /dev/null 2>&1 || true
    # systemd 가 돌아야 해서 권한이 크다. 저장소는 읽기만으로 붙이고 바깥 네트워크는 주지 않는다
    # shellcheck disable=SC2016 # 안쪽 셸이 푼다
    docker run --detach --name "$name" --network none --cpus 2 --privileged --cgroupns private --tmpfs /run:exec --tmpfs /tmp \
        --volume "$net:/net:ro" --env AT_BOOT="$1" "$image" bash -c '
            mkdir -p /run/systemd/system/sysinit.target.wants /run/pocketop
            cp -R /net/units/. /run/systemd/system/; cp -RL /net/payload/net /run/pocketop/
            [ "$AT_BOOT" = no ] || ln -s /usr/lib/systemd/system/nftables.service /run/systemd/system/sysinit.target.wants/
            ln -sf /usr/lib/systemd/system/multi-user.target /etc/systemd/system/default.target
            exec /usr/lib/systemd/systemd' > /dev/null
    for _ in $(seq 60); do
        case $(inside systemctl is-system-running 2> /dev/null) in running | degraded) return 0 ;; esac
        sleep 0.5
    done
    echo "systemd 가 뜨지 않음"; docker logs "$name" | tail; exit 1
}
inside() { docker exec "$name" "$@"; }
stands() {   # <무엇을 한 뒤인가>
    # 유닛이 따로 다시 뜨는 것까지 기다려 주지 않는다: 그동안이 틈이다
    inside nft list chain inet pocketop from_outside > /dev/null 2>&1 || { echo "실패: $1 뒤에 우리 표가 없다"; bad=1; inside nft -f /run/pocketop/net/firewall.nft; }
}

image=$1 bad=0
boot yes
stands "nftables.service 가 켜진 부팅"
[ "$(inside systemctl is-active nftables)" = active ]
boot no
stands "부팅"
for what in start reload restart stop start; do
    inside systemctl "$what" nftables
    stands "nftables 의 $what"
done
inside sh -c 'echo "nonsense" >> /etc/nftables.conf'
inside systemctl reload nftables 2> /dev/null || true
stands "잘못 쓴 설정의 reload"
inside systemctl restart nftables 2> /dev/null || true
stands "잘못 쓴 설정의 restart"
[ "$bad" = 0 ] || exit 1
echo "통과: units: 우분투의 nftables.service 가 켜지고, 다시 읽고, 꺼져도 우리 방화벽이 남는다"
