#!/bin/bash
# 가상 머신의 initrd 를 짓는다: 디스크를 살피고 우분투를 까는 것, 커널 모듈, Venus 드라이버, relay, 우리 유닛과 설정.
#   vm/system/build.sh                 → vm/system/out/initrd (몇 초)
# vm/system/out/system.json 은 앱이 켜기 전에 읽는 것: 처음에 받을 양과 디스크에 차지할 자리 (MB)
# 먼저: vm/kernel, vm/module, vm/venus, vm/video, vm/kwin 의 build.sh (vm/kit.sh build 가 차례로 한다). 필요한 것: docker, Go (PATH 나 GO=<go 의 경로>)
# 뒤 카드가 세션에 더하는 것은 vm/session/<기능>/ 에 이 폴더와 같은 이름으로 둔다: payload, units, user-units, disk, udev, packages/desktop.list.
# guest/ 와 같은 파일을 쓰면 사본 대신 저장소 안을 가리키는 링크를 둔다: 담을 때 내용으로 바뀐다. .wants 의 링크는 쓰지 못하니 드롭인의 Wants= 로
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/../common.sh"
here=$vm/system
if [ -z "${POCKETOP_IN_DOCKER:-}" ]; then
    [ -f "$vm/module/out/pocketop_gpu.ko" ] && [ -d "$vm/venus/out/mesa" ] && [ -f "$vm/video/out/guest/pocketop_drv_video.so" ] && [ -d "$vm/kwin/out" ] || die "모듈과 드라이버가 없다. vm/kit.sh build 를 먼저 돌린다"
    # 커밋되지 않을 파일이 담기면 여기서만 되고 저장소의 것은 안 되는 initrd 가 된다 (.gitignore 에 가린 것)
    if git -C "$vm" rev-parse 2> /dev/null; then
        hidden=$(cd "$vm" && git ls-files -o -i --exclude-standard -- system session ':!system/out' ':!*/__pycache__/*')
        [ -z "$hidden" ] || die "git 이 무시하는 파일이 initrd 에 들어간다: $hidden"
    fi
    "$vm/relay/build.sh" arm64
    in_docker build -- system/build.sh
    exit
fi

# 켜질 때 쓰는 우분투의 것. busybox 는 정적이고 나머지는 기대는 라이브러리와 함께 담는다
tools=(/usr/bin/gpgv /usr/sbin/{e2fsck,e2undo,e2image,mke2fs,e2label,debugfs})
mapfile -t libs < <(ldd "${tools[@]}" | grep -oE '/[^ ]+\.so[^ ]*' | sort -u)
packed=(/usr/bin/busybox "${tools[@]}" "${libs[@]}" /etc/mke2fs.conf /usr/share/keyrings/ubuntu-archive-keyring.gpg)
[ "${1:-}" != files ] || { printf '%s\n' "${packed[@]}"; exit; }
# 배포할 때 이것들의 소스를 함께 낸다. 판이 하나라도 다르면 여기서 멈춘다
"$here/sources.sh" check "${packed[@]}"

root=$(mktemp -d); trap 'rm -rf "$root"' EXIT
mkdir -p "$root"/{bin,usr/bin,usr/sbin,etc/pocketop,payload/{mesa,modules,packages},units,user-units,network,udev,disk,conf}

cp /usr/bin/busybox "$root/bin/"
cp "${tools[@]}" "$root/usr/sbin/"
for so in "${libs[@]}"; do install -D "$so" "$root$so"; done
cp /etc/mke2fs.conf "$root/etc/"
cp /usr/share/keyrings/ubuntu-archive-keyring.gpg "$root/etc/pocketop/ubuntu.gpg"
install -m 755 "$here/init" "$root/init"
install -m 755 "$here/dhcp" "$root/etc/pocketop/dhcp"
cp "$here/SOURCE" "$root/etc/pocketop/source"
printf 'root:x:0:0:root:/root:/bin/sh\n' > "$root/etc/passwd"
printf 'root:x:0:\n' > "$root/etc/group"

# /run/pocketop 이 될 것
cp "$here/SOURCE" "$root/payload/source"
cp "$vm/venus/out/mesa/libvulkan_virtio.so" "$root/payload/mesa/"
cp "$vm"/module/out/*.ko "$root/payload/modules/"
cp "$here"/packages/*.list "$root/payload/packages/"
install -D -m 755 "$vm/relay/out/arm64/pocketop-relay" "$root/payload/bin/pocketop-relay"
# 켠 사람의 것만 푼다 (session/video). 늘 램에 있는 것은 이 2MB 다
mkdir "$root/payload/video"
gzip -9n < "$vm/video/out/guest/pocketop_drv_video.so" > "$root/payload/video/pocketop_drv_video.so.gz"
# KWin 이 찾는 자리의 꼴이다 (session/cursor). 판 하나에 100KB 가 안 된다
install -D -m 644 -t "$root/payload/kwin/kwin/effects/plugins" "$vm"/kwin/out/*.so
for from in "$here" "$vm"/session/*/; do
    for part in payload units user-units disk udev network conf; do
        [ ! -d "$from/$part" ] || cp -RL "$from/$part/." "$root/$part/"
    done
    [ "$from" = "$here" ] || [ ! -f "$from/packages/desktop.list" ] || sed '$a\' "$from/packages/desktop.list" >> "$root/payload/packages/desktop.list"
done

# 우리 데스크탑에 쓸 데 없는 것(xdg/ksplashrc, 접근성 단축키). 자동 시작이 아니라 유닛으로 떠서 xdg/autostart 로는 막히지 않는다
for unit in plasma-ksplash plasma-kaccess; do ln -s /dev/null "$root/user-units/$unit.service"; done

wants() { mkdir -p "$root/units/$1.wants"; local u; for u in "${@:2}"; do ln -s "$u" "$root/units/$1.wants/${u##*/}"; done; }
wants sysinit.target ../pocketop-relay.service ../pocketop-{zram,swap}.service
wants multi-user.target ../pocketop-install.service /usr/lib/systemd/system/systemd-{networkd,resolved}.service
ln -s /usr/lib/systemd/system/multi-user.target "$root/units/default.target"
# 로그인 창은 앱의 터미널이 대신하고, 우분투를 언제 올릴지는 사람이 정한다
for u in getty@.service serial-getty@.service console-getty.service systemd-networkd-wait-online.service systemd-firstboot.service \
    apt-daily.timer apt-daily-upgrade.timer motd-news.timer e2scrub_all.timer dpkg-db-backup.timer; do ln -s /dev/null "$root/units/$u"; done

chmod -R u+rwX,go+rX,go-w "$root"
chmod a+x "$root"/payload/bin/*
chmod 440 "$root"/disk/etc/sudoers.d/*
# 유닛이 읽거나 돌리는 우리 파일이 모두 담겼는지. 하나라도 없으면 systemd 는 그 유닛을 말없이 띄우지 않는다. EnvironmentFile=- 는 없어도 되는 것이다
find "$root/units" "$root/user-units" -type f -exec sed -nE '/^EnvironmentFile=-/d; s/^(EnvironmentFile|Exec[A-Za-z]+)=[-+!:@]*([^ ]+).*/\2/p' {} + | sort -u | while read -r f; do
    case $f in /run/pocketop/*) [ -s "$root/payload/${f#/run/pocketop/}" ] || die "유닛이 쓰는 파일이 없다: $f" ;; esac
done
mkdir -p "$here/out"
pack "$root" > "$here/out/initrd.part" && mv "$here/out/initrd.part" "$here/out/initrd"
(. "$here/SOURCE"; printf '{"ubuntu": "%s", "download_mb": %s, "disk_mb": %s}\n' "$BASE_FILE" "$DOWNLOAD_MB" "$DISK_MB") > "$here/out/system.json"
ls -l "$here/out/initrd"
