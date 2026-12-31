#!/bin/bash
# initrd 에 담는 우분투 프로그램의 소스 꾸러미. 판은 vm/Dockerfile 의 이미지와 snapshot 날짜가 정한다.
#   vm/system/sources.sh update        sources.txt 를 다시 쓴다. Dockerfile 의 날짜나 build.sh 가 담는 것을 바꾼 뒤에 (망이 있어야 한다)
#   vm/system/sources.sh fetch         sources.txt 의 것을 vm/dl/ 에 받는다. 배포할 때 함께 낸다
#   (build.sh 안에서) check <파일…>    담는 파일이 온 소스와 판이 모두 sources.txt 에 있는지. 하나라도 없으면 initrd 를 짓지 않는다
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/../common.sh"
list=$vm/system/sources.txt

# 파일마다 "소스 판". 정적으로 엮은 것은 제 안에 든 다른 소스(Built-Using, Static-Built-Using)까지
origins() {
    local pkg
    # /usr 로 합친 뒤에도 어떤 꾸러미는 /lib 로 적어 둔다
    for f in "$@"; do f=$(realpath "$f"); dpkg -S "$f" 2> /dev/null || dpkg -S "${f#/usr}"; done | cut -d: -f1 | sort -u | while read -r pkg; do
        dpkg-query -W -f '${source:Package} ${source:Version}\n' "$pkg"
        dpkg-query -W -f '${Built-Using}, ${Static-Built-Using}\n' "$pkg" | tr ',' '\n' | sed -nE 's/^ *([^ ]+) \(= ([^)]+)\).*/\1 \2/p'
    done | sort -u
}

case ${1:-} in
    check) shift
        origins "$@" | while read -r name version; do
            grep -qxF "# $name $version" "$list" || die "소스 꾸러미가 vm/system/sources.txt 에 없다: $name $version. vm/system/sources.sh update 를 돌려 함께 커밋한다"
        done ;;
    fetch)
        while read -r sum url; do case $sum in ''|'#'*) ;; *) get "$sum" "$url" ;; esac; done < "$list" ;;
    update)
        [ -n "${POCKETOP_IN_DOCKER:-}" ] || { in_docker build -- system/sources.sh update; exit; }
        # 루트가 아니어도 되게 apt 의 자리를 옮기고, 이미지의 저장소에 소스를 더한다
        t=$(mktemp -d); mkdir -p "$t"/{lists/partial,cache/archives/partial}
        sed 's/^Types: deb$/Types: deb-src/' /etc/apt/sources.list.d/ubuntu.sources > "$t/src.sources"
        apt=(apt-get -qq -o "Dir::State::lists=$t/lists" -o "Dir::Cache=$t/cache" -o "Dir::Etc::sourcelist=$t/src.sources" -o Dir::Etc::sourceparts=/dev/null)
        "${apt[@]}" update
        # .dsc 에 나머지 파일의 해시가 있다. 정적으로 엮인 옛 판은 그날의 저장소에 없어, 판을 모두 남기는 Launchpad 에서 찾는다
        uris() {
            local dsc; dsc=$("${apt[@]}" source --print-uris --download-only --dsc-only "$1=$2" 2> /dev/null | sed -nE "s/^'([^']+\.dsc)' .*/\1/p") || true
            [ -n "$dsc" ] || dsc=https://launchpad.net/ubuntu/+archive/primary/+sourcefiles/$1/$2/$1_${2#*:}.dsc
            dsc=${dsc//%2b/+}
            curl -fsSL --retry 3 -o "$t/dsc" "$dsc"
            echo "$(sha256sum < "$t/dsc" | cut -c1-64) $dsc"
            sed -n '/^Checksums-Sha256:/,/^[^ ]/p' "$t/dsc" | sed -nE "s|^ ([0-9a-f]{64}) [0-9]+ (.+)\$|\1 ${dsc%/*}/\2|p"
        }
        mapfile -t files < <("$vm/system/build.sh" files)
        origins "${files[@]}" > "$t/origins"
        {
            echo '# initrd 에 담는 우분투 프로그램의 소스 꾸러미. vm/system/sources.sh update 가 쓴다: 손으로 고치지 않는다'
            while read -r name version; do
                echo "# $name $version"
                uris "$name" "$version" | sort -k2
            done < "$t/origins"
        } > "$list.part"
        mv "$list.part" "$list"; rm -rf "$t"; cat "$list" ;;
    *) sed -n '2,6p' "$0"; exit 2 ;;
esac
