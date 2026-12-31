# shellcheck shell=bash
# vm/ 의 짓는 스크립트가 함께 쓰는 것. 혼자 돌리지 않는다.
# 짓는 곳은 arm64 리눅스의 도커 안이고, 저장소는 늘 /pocketop 에 끼운다: 산출물에 남는 경로가 기계마다 같아진다.
#   JOBS=<동시 작업 수, 기본 3>
#   VM_DL=<받은 소스를 두는 폴더, 기본 vm/dl>   채워 두면 망 없이 짓는다. 배포할 때 함께 낼 상류 소스가 이 폴더다
#   VM_OFFLINE=1   짓는 컨테이너의 망을 끊는다. 받은 소스만으로 지어지는지 볼 때 (이미지를 짓는 데는 망이 든다)
vm=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
dl=${VM_DL:-$vm/dl}
jobs=${JOBS:-3}

die() { echo "$(basename "$0"): $*" >&2; exit 1; }

# image build|guest → 이미지 이름. 없으면 짓는다
image() {
    local name; name=pocketop-vm-$1:$(sha256sum "$vm/Dockerfile" | cut -c1-12)
    docker image inspect "$name" > /dev/null 2>&1 || docker build -q --target "$1" -t "$name" - < "$vm/Dockerfile" >&2
    echo "$name"
}

# in_docker <build|guest> [도커 인자…] -- <vm/ 아래의 스크립트> [인자…]
in_docker() {
    local img extra=(); img=$(image "$1"); shift
    while [ "$1" != -- ]; do extra+=("$1"); shift; done; shift
    [ "$(uname -m)" = aarch64 ] || die "arm64 리눅스에서만 짓는다"
    mkdir -p "$dl"
    [ -z "${VM_OFFLINE:-}" ] || extra+=(--network none)
    docker run --rm --init --user "$(id -u):$(id -g)" --env HOME=/tmp --env POCKETOP_IN_DOCKER=1 --env JOBS="$jobs" --env VM_DL=/dl \
        --volume "$(dirname "$vm"):/pocketop" --volume "$dl:/dl" --workdir /pocketop "${extra[@]}" "$img" nice -n 10 "/pocketop/vm/$1" "${@:2}"
}

# get <sha256> <url>: dl/ 에 받아 해시를 본다
get() {
    local f=$dl/${2##*/}
    [ -f "$f" ] || { curl -fsSL --retry 3 --connect-timeout 20 -o "$f.part" "$2" && mv "$f.part" "$f"; }
    echo "$1  $f" | sha256sum -c --quiet - || die "해시가 다르다: $f"
}

# get_git <이름> <url> <commit>: dl/<이름>.git 에 그 커밋만 받는다. 커밋 번호가 곧 내용의 해시다
get_git() {
    local g=$dl/$1.git
    [ -d "$g" ] || git init -q --bare "$g"
    git -C "$g" cat-file -e "$3^{commit}" 2> /dev/null || git -C "$g" fetch -q --depth 1 "$2" "$3"
}

# put_git <이름> <commit> <새 폴더>: 받은 것을 편다
put_git() { mkdir -p "$3"; git -C "$dl/$1.git" archive "$2" | tar -x -C "$3"; }

# pack <폴더> → 표준 출력으로 cpio.gz. 같은 파일이면 같은 바이트가 나온다
pack() {
    find "$1" -exec touch -hd @0 {} +
    (cd "$1" && find . -print0 | LC_ALL=C sort -z | cpio --null -o -H newc --quiet --owner=0:0 --reproducible) | gzip -9n
}
