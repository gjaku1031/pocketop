#!/bin/bash
# x86_64 리눅스에 게스트(glibc aarch64) 파일을 만들고 시험할 환경을 꾸린다. sudo·Docker 없이 사용자 네임스페이스로.
# usage: tools/guest-bin/cross-setup.sh   → 환경 폴더를 stdout 에. 이미 있으면 바로 그 폴더 (build.sh·test.sh 가 부른다)
# 만드는 것 (~/.cache/pocketop-guest-cross/<이 파일의 해시>/, 약 2 GB, 처음 한 번 2분쯤. 이 파일을 고치면 새로 만든다):
#   root/      우분투 26.04 amd64: aarch64-linux-gnu-gcc 15.2 (게스트와 같은 판의 우분투 교차 컴파일러) + qemu-system-aarch64
#   root/vm/   시험용 arm64 가상 머신: Image(우분투 arm64 커널), disk.img(우분투 26.04 arm64 + gcc)
# 가상 머신인 까닭: 훅의 시험들이 안드로이드의 seccomp 필터를 흉내 내 거는데(test/android-filter.c) qemu-user 는 seccomp 를 지원하지 않는다. 진짜 arm64 커널이어야 시험이 된다.
# apt 패키지 판은 고정하지 않는다 (우분투는 옛 판을 지운다). 깔린 판은 root/versions.txt, build.sh 가 끝에 컴파일러 판을 찍는다.
set -euo pipefail
[ "$(uname -m)" = x86_64 ] || { echo "cross-setup.sh: x86_64 리눅스용이다 (aarch64 는 build.sh 가 그 기계의 gcc 를 쓴다)" >&2; exit 1; }
self=$(realpath "$0")
base=${POCKETOP_GUEST_CROSS:-$HOME/.cache/pocketop-guest-cross}
env=$base/$(sha256sum "$self" | cut -c1-12)
mkdir -p "$base"
exec 9> "$base/lock"; flock 9   # runner 둘이 동시에 처음 부를 때
if [ -e "$env/ok" ]; then touch "$env/ok"; echo "$env"; exit 0; fi

echo "cross-setup.sh: 게스트 교차 컴파일 환경을 만든다 → $env (처음 한 번, 2분쯤)" >&2
rm -rf "$env"   # 만들다 만 것
# 2주 동안 안 쓴 옛 환경. 바로 지우지 않는 것은 이 파일이 다른 브랜치가 쓰고 있을 수 있어서다
find "$base" -mindepth 2 -maxdepth 2 -name ok -mtime +14 -printf '%h\0' | xargs -0r rm -rf
mkdir -p "$env/root"
fetch() { # fetch <amd64|arm64> <sha256> <풀 폴더>: 우분투 base 를 받아 푼다
  local f=ubuntu-base-26.04.1-base-$1.tar.gz
  curl -fsSL --retry 3 -o "$env/$f" "https://cdimage.ubuntu.com/ubuntu-base/releases/26.04/release/$f"
  echo "$2  $env/$f" | sha256sum -c --quiet - >&2
  mkdir -p "$3"; tar -xzf "$env/$f" -C "$3" --no-same-owner --exclude='dev/*'; rm "$env/$f"
}
fetch amd64 a496a960472ce474a59590b8987d3a1135d3cbef1991f3b1abe8cacfea8bf85a "$env/root"
fetch arm64 5a1906794ced63a71a8119c3f211ef5f0bbe0a243001b4bbd41fdf80c5b219fd "$env/root/arm"

# 가상 머신의 첫 프로세스: 둘째 디스크(tar)를 풀어 그 안의 vm-run.sh 를 보통 사용자로 돌리고, 종료 코드를 찍고 끈다
mkdir -p "$env/root/arm/pocketop" "$env/root/repo"
cat > "$env/root/arm/pocketop/init" <<'I'
#!/bin/bash
export PATH=/usr/sbin:/usr/bin:/sbin:/bin HOME=/tmp
mount -t proc proc /proc; mount -t sysfs sys /sys; mount -t devtmpfs dev /dev 2>/dev/null
echo 0x9 > /sys/class/net/lo/flags   # lo 를 켠다 (ip 명령이 없다): 훅의 망 장치 시험(ifaddrs-test.sh)이 127.0.0.1 을 본다
for d in /tmp /run /dev/shm; do mkdir -p $d; mount -t tmpfs -o mode=1777 tmpfs $d; done
ln -sfn /proc/self/fd /dev/fd
mkdir /tmp/w && tar -xmf /dev/vdb -C /tmp/w && chown -R 1000:1000 /tmp/w && cd /tmp/w
setpriv --reuid 1000 --regid 1000 --clear-groups bash ./vm-run.sh 2>&1
echo "POCKETOP-VM-EXIT $?"
echo o > /proc/sysrq-trigger; sleep 30
I
chmod 755 "$env/root/arm/pocketop/init"

cat > "$env/root/setup.sh" <<'I'
#!/bin/bash
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive PATH=/usr/sbin:/usr/bin:/sbin:/bin
log() { "$@" > /setup.log 2>&1 || { tail -20 /setup.log >&2; echo "실패: $*" >&2; exit 1; }; }
one=(-o APT::Sandbox::User=root)   # 네임스페이스 안에는 사용자가 root 하나뿐이다
log apt-get "${one[@]}" update
log apt-get "${one[@]}" install -y --no-install-recommends gcc-aarch64-linux-gnu libc6-dev-arm64-cross \
  git ca-certificates patch python3 qemu-system-arm e2fsprogs zstd
# arm64 쪽 패키지는 돌릴 수 없으니 받아서 풀기만 한다 (설치 스크립트 없이도 gcc·libc 는 돈다)
arm=("${one[@]}" -o APT::Architecture=arm64 -o APT::Architectures::=arm64 -o Dir::Etc=/arm/etc/apt -o Dir::State=/arm/var/lib/apt
  -o Dir::State::status=/arm/var/lib/dpkg/status -o Dir::Cache=/arm/var/cache/apt
  -o Dir::Etc::trusted=/etc/apt/trusted.gpg -o Dir::Etc::trustedparts=/etc/apt/trusted.gpg.d)
log apt-get "${arm[@]}" update
log apt-get "${arm[@]}" install -y --no-install-recommends --download-only gcc libc6-dev
for d in /arm/var/cache/apt/archives/*.deb; do dpkg-deb --fsys-tarfile "$d" | tar -x -C /arm --keep-directory-symlink --no-same-owner; done
kernel=$(apt-cache "${arm[@]}" depends linux-image-virtual | awk '/Depends: linux-image-[0-9]/ { print $2; exit }')
mkdir /vm /kernel; cd /kernel
log apt-get "${arm[@]}" download "$kernel"
dpkg-deb -x ./*.deb .
# 우분투 arm64 커널은 EFI 묶음(.linux 에 zboot, zstd 압축)이라 qemu 가 바로 못 읽는다: 알맹이 Image 를 꺼낸다
aarch64-linux-gnu-objcopy -O binary --only-section=.linux boot/vmlinuz-* zboot
[ "$(tail -c +5 zboot | head -c 4)" = zimg ] || { echo "커널이 zboot 꼴이 아님 ($kernel)" >&2; exit 1; }
read -r off size < <(od -An -t u4 -j 8 -N 8 zboot)
tail -c "+$((off + 1))" zboot | head -c "$size" | zstd -dq > /vm/Image
rm -rf /kernel /arm/var/cache/apt/archives/*.deb /arm/var/lib/apt/lists/*
mke2fs -q -t ext4 -O ^has_journal -d /arm /vm/disk.img 1200M
rm -rf /arm; apt-get clean
{ dpkg-query -W gcc-15-aarch64-linux-gnu binutils-aarch64-linux-gnu libc6-dev-arm64-cross qemu-system-arm; echo "$kernel"; } > /versions.txt
I
bash "$(dirname "$self")/cross-run.sh" "$env/root" - bash /setup.sh >&2
cat "$env/root/versions.txt" >&2
touch "$env/ok"
echo "$env"
