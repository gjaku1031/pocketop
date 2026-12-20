#!/bin/bash
# libc6 를 진짜 apt 로 올렸을 때 ADR-0004 의 다시 패치가 ld.so 와 libc 를 한 짝으로 지키는지 (guest/rootfs/usr/local/sbin/pocketop-glibc-patch).
# 우분투 26.04 base 를 앱처럼(dpkg-divert, apt 의 Post-Invoke, ld.so 로 직접 + LD_PRELOAD 훅 + DDNATV_ROOT) 차리고,
# 안드로이드 앱 필터처럼 set_robust_list·rseq 에 SIGSYS 를 주는 seccomp 아래에서 돌린다. 폰 없이 보는 것:
#  - 2.43-2ubuntu2.3 → 2.8: 둘 다 패치한 2.8 이 되고 프로그램(스레드 포함)이 돈다
#  - 규칙이 libc 의 스레드 시작 자리를 못 알아보는 가짜 판(같은 뜻의 다른 명령어 하나): 둘 다 지금 것을 지키고 libc6 를 고정한다.
#    예전 스크립트는 새 ld.so + 옛 libc 를 깔았다
#  - 규칙이 ld.so 를 못 알아보는 가짜 판: 같다
#  - 판이 다른 짝(ld.so 2.43 + libc 2.42)이면 프로그램이 뜨지 않는다. 게스트 밖에서(앱의 GlibcPatch 처럼) 원본으로 바로잡으면 다시 뜬다
# 가짜 ELF 로 보는 빠른 시험은 tools/rootfs/glibc-pair-test.sh.
# 처음 한 번은 우분투 base 와 deb 다섯을 받아 ~/.cache/pocketop-glibc-test/ 에 둔다. 시험은 30초쯤.
# x86_64 리눅스면 받기만 여기서 하고, 시험은 tools/guest-bin/vm.sh 의 arm64 가상 머신(망 없음) 안에서 이 스크립트를 다시 돌린다
# (seccomp 가 걸려야 하는 시험이라 qemu-user 로는 안 된다. 흉내 낸 CPU 라 몇 분. CI 는 느린 층의 guest-bin job).
# usage: tools/rootfs/glibc-apt-test.sh <libddnatv-hook.so>   (aarch64 리눅스: gcc·dpkg-deb·perl·curl / x86_64: curl 과 tools/guest-bin/cross-setup.sh 의 환경)
# shellcheck disable=SC2016,SC2317,SC2329  # check 의 조건은 eval 로 푼다, 그 안에서만 부르는 함수 (CI 의 0.9.0 은 SC2317, 새 판은 SC2329)
set -euo pipefail
export LC_ALL=C.UTF-8   # 가상 머신 안에는 LANG 이 없다: grep 의 . 이 한 글자(둥근 따옴표 3 바이트)에 맞게
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
P=$here/../../guest/rootfs/usr/local/sbin/pocketop-glibc-patch
APTHOOK=$here/../../guest/rootfs/etc/apt/apt.conf.d/60pocketop-glibc
case $(uname -m) in aarch64 | x86_64) ;; *) echo "aarch64·x86_64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1 ;; esac

# 받을 것: 이름과 sha256. 우분투 base 의 값은 tools/guest-bin/cross-setup.sh 와 같다
base=ubuntu-base-26.04.1-base-arm64.tar.gz
base_sha=5a1906794ced63a71a8119c3f211ef5f0bbe0a243001b4bbd41fdf80c5b219fd
debs=(
  "libc6_2.43-2ubuntu2.8_arm64.deb b23119756edae3d5364d6856711aa37fd6efff0fa00087b2d7b4734f312e74cc"
  "libc-bin_2.43-2ubuntu2.8_arm64.deb c1dc59ddb114349a9ea2e88ef2a6b27eed9d95831d0b16e6d9c1a306f111218c"
  "libc-gconv-modules-extra_2.43-2ubuntu2.8_arm64.deb 5b2639b87b3ac06b3adc8fb2b583df5daba764a5ea64ee0028dab03e2e52b843"
  "libc6_2.42-0ubuntu3_arm64.deb 4e9860189b4034084aee27568c8182eff669e2848d227779d9e715b259d3028b"
  "coreutils-from-gnu_0.0.0~ubuntu25_all.deb 862be75c7dd5d92815f2b80149bbcf819d11d21b1dba734f62b545bc5acb0eb7"
)
cache=$HOME/.cache/pocketop-glibc-test
mkdir -p "$cache/dl"
exec 9> "$cache/lock"; flock 9
# 받은 것은 $cache/dl 에 그대로 둔다 (가상 머신에 넣을 것). 이미 있고 해시가 맞으면 받지 않는다
get() { # get <이름> <sha256> <주소>
  [ -e "$cache/dl/$1" ] && echo "$2  $cache/dl/$1" | sha256sum -c --quiet - 2> /dev/null && return
  echo "… 받는다: $1 → $cache/dl"
  curl -fsSL --retry 3 -o "$cache/dl/$1.part" "$3"
  echo "$2  $cache/dl/$1.part" | sha256sum -c --quiet -
  mv "$cache/dl/$1.part" "$cache/dl/$1"
}
get "$base" "$base_sha" "https://cdimage.ubuntu.com/ubuntu-base/releases/26.04/release/$base"
for d in "${debs[@]}"; do
  read -r name sha <<< "$d"
  get "$name" "$sha" "https://launchpad.net/ubuntu/+archive/primary/+files/$name"
done
flock -u 9

if [ "$(uname -m)" = x86_64 ]; then
  env=$("$here/../guest-bin/cross-setup.sh")
  w=$(mktemp -d "${TMPDIR:-/tmp}/pocketop-glibc-vm.XXXXXX"); trap 'rm -rf "$w"' EXIT
  mkdir -p "$w/in/tools/rootfs" "$w/in/guest/rootfs/usr/local/sbin" "$w/in/guest/rootfs/etc/apt/apt.conf.d"
  cp "$0" "$w/in/tools/rootfs/glibc-apt-test.sh"; cp "$hook" "$w/in/hook.so"; cp -r "$cache/dl" "$w/in/dl"
  cp "$P" "$w/in/guest/rootfs/usr/local/sbin/"; cp "$APTHOOK" "$w/in/guest/rootfs/etc/apt/apt.conf.d/"
  # 가상 머신 안의 HOME 은 /tmp (tmpfs). 받은 것을 캐시 자리에 두면 안에서는 받지 않는다
  printf '%s\n' 'set -e; mkdir -p "$HOME/.cache/pocketop-glibc-test"; mv dl "$HOME/.cache/pocketop-glibc-test/"' \
    'exec bash tools/rootfs/glibc-apt-test.sh hook.so' > "$w/in/vm-run.sh"
  tar -cf "$w/in.tar" -C "$w/in" .
  # 안의 /tmp(메모리의 반)에 rootfs 넷과 캐시가 들어간다: aarch64 에서 재 보면 700 MB 쯤이라 2 GB 의 반으로는 빠듯하다
  rc=0; POCKETOP_VM_MEM=3072 "$here/../guest-bin/vm.sh" "$env" "$w/in.tar" || rc=$?
  exit $rc
fi

exec 9> "$cache/lock"; flock 9
if [ ! -e "$cache/root-ok" ]; then
  rm -rf "$cache/root" "$cache/deb" "$cache/ok"; mkdir -p "$cache/root"   # deb·ok: 받은 것을 dl 에 두기 전의 꼴
  tar -xzf "$cache/dl/$base" -C "$cache/root" --no-same-owner --exclude='dev/*'
  # 폰의 1단계처럼 GNU coreutils 로 (base 의 uutils 는 ld.so 로 직접 띄우면 제 이름을 몰라 죽는다)
  dpkg-deb -x "$cache/dl/coreutils-from-gnu_0.0.0~ubuntu25_all.deb" "$cache/root"
  touch "$cache/root-ok"
fi
flock -u 9

t=$(mktemp -d "${TMPDIR:-/tmp}/pocketop-glibc-test.XXXXXX"); trap 'rm -rf "$t"' EXIT
L=usr/lib/aarch64-linux-gnu
fail=0
ok() { printf 'ok   %s\n' "$1"; }
check() { if eval "$2"; then ok "$1"; else printf 'FAIL %s  (%s)\n' "$1" "$2"; fail=1; fi; }

# 안드로이드 앱 필터 흉내: ld.so 와 libc 가 훅보다 먼저 부르는 set_robust_list(99)·rseq(293) 에 SIGSYS
cat > "$t/filter.c" <<'C'
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <stddef.h>
#include <stdio.h>
#include <sys/prctl.h>
#include <unistd.h>
int main(int argc, char **argv) {
    struct sock_filter f[] = {
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch)),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, AUDIT_ARCH_AARCH64, 0, 3),
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr)),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 99, 2, 0),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 293, 1, 0),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP),
    };
    struct sock_fprog prog = { .len = sizeof(f) / sizeof(f[0]), .filter = f };
    if (argc < 2 || prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) || prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &prog)) { perror("filter"); return 1; }
    execv(argv[1], argv + 1);
    perror("filter: exec");
    return 127;
}
C
gcc -O2 -static -o "$t/filter" "$t/filter.c"
printf '#include <pthread.h>\n#include <stdio.h>\nstatic void *f(void *a) { return a; }\nint main(void) { pthread_t t; if (pthread_create(&t, 0, f, 0)) return 3; pthread_join(t, 0); puts("thread"); return 0; }\n' > "$t/thr.c"
gcc -O2 -o "$t/thr" "$t/thr.c" -lpthread

# 가짜 판: 첫 mov x8,#99 (set_robust_list) 를 같은 뜻의 mov w8,#99 로 바꾼 deb. 규칙은 못 알아보고 남은 자리 검사는 찾는다
# fake <판> <ld-linux-aarch64.so.1|libc.so.6>
fake() {
  local w=$t/fake-$1; rm -rf "$w"; mkdir -p "$w"
  dpkg-deb -R "$cache/dl/libc6_2.43-2ubuntu2.8_arm64.deb" "$w/l6"
  dpkg-deb -R "$cache/dl/libc-gconv-modules-extra_2.43-2ubuntu2.8_arm64.deb" "$w/gx"
  # perl: 가상 머신의 디스크(cross-setup.sh)에는 python3 이 없다
  perl -e 'local $/; open my $f, "+<:raw", $ARGV[0] or die "$ARGV[0]: $!"; my $d = <$f>;
    for (my $i = 0; $i + 4 <= length $d; $i += 4) {
      next unless unpack("V", substr($d, $i, 4)) == 0xd2800c68;
      seek $f, $i, 0; print $f pack("V", 0x52800c68); close $f or die; exit 0 }
    die "mov x8,#99 를 못 찾음\n"' "$w/l6/$L/$2"
  sed -i "s/2.43-2ubuntu2.8/$1/g" "$w/l6/DEBIAN/control" "$w/gx/DEBIAN/control"
  dpkg-deb --root-owner-group -b "$w/l6" "$w/libc6_${1}_arm64.deb" > /dev/null
  dpkg-deb --root-owner-group -b "$w/gx" "$w/libc-gconv-modules-extra_${1}_arm64.deb" > /dev/null
  cp "$cache/dl/libc-bin_2.43-2ubuntu2.8_arm64.deb" "$w/"
}

# 게스트 프로그램 띄우기: guest <rootfs> <게스트 경로> [인자…]
guest() {
  local r=$1 prog=$2; shift 2
  (cd "$r/root" && env -i PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/root TMPDIR=/tmp LANG=C.UTF-8 POCKETOP_LANG=ko \
    DEBIAN_FRONTEND=noninteractive DDNATV_ROOT="$r" DDNATV_REAL_EXE="$r$prog" LD_PRELOAD="$r/usr/lib/libddnatv-hook.so" \
    GLIBC_TUNABLES=glibc.pthread.rseq=0 "$t/filter" "$r/$L/ld-linux-aarch64.so.1" --library-path "$r/$L:$r/usr/lib" --argv0 "${prog##*/}" "$r$prog" "$@")
}

# 앱처럼 차린 rootfs: <이름> <deb 폴더>. 원본은 *.distrib, 패치본은 제자리(GuestInstall), divert(pocketop-guest-setup 1/6), apt 훅
setup() {
  r=$t/$1; cp -a "$cache/root" "$r"
  for f in ld-linux-aarch64.so.1 libc.so.6; do cp -p "$r/$L/$f" "$r/$L/$f.distrib"; done
  perl "$P" --file "$r/$L/ld-linux-aarch64.so.1" "$r/$L/libc.so.6" 2> /dev/null
  cp "$hook" "$r/usr/lib/libddnatv-hook.so"; cp "$t/thr" "$r/usr/local/bin/thr"
  cp "$P" "$r/usr/local/sbin/"; cp "$APTHOOK" "$r/etc/apt/apt.conf.d/"
  # apt 의 _apt 사용자로 바꾸기는 이 시험 밖의 일이다
  echo 'APT::Sandbox::User "root";' > "$r/etc/apt/apt.conf.d/00pocketop-test"
  mkdir -p "$r/root" "$r/repo"; cp "$2"/*.deb "$r/repo/"
  for d in "$r"/repo/*.deb; do dpkg-deb -f "$d"; printf 'Filename: %s\nSize: %s\nSHA256: %s\n\n' "${d##*/}" "$(stat -c %s "$d")" "$(sha256sum < "$d" | cut -d' ' -f1)"; done > "$r/repo/Packages"
  rm -f "$r"/etc/apt/sources.list.d/*; echo "deb [trusted=yes] file:/repo ./" > "$r/etc/apt/sources.list"
  guest "$r" /usr/bin/bash -c 'for f in ld-linux-aarch64.so.1 libc.so.6; do p=/usr/lib/aarch64-linux-gnu/$f; dpkg-divert --no-rename --divert $p.distrib --add $p; done' > /dev/null
  guest "$r" /usr/bin/apt-get update > /dev/null 2>&1
  for f in ld-linux-aarch64.so.1 libc.so.6; do cp "$r/$L/$f" "$t/$1-before-$f"; done
}
upgrade() { guest "$r" /usr/bin/apt-get install -y libc6 libc-bin > "$t/$1.log" 2>&1; }
vers() { for f in ld-linux-aarch64.so.1 libc.so.6; do grep -ao 'GLIBC [^)]*' "$r/$L/$f" | head -1; done | sort -u | wc -l; }
kept() { cmp -s "$r/$L/ld-linux-aarch64.so.1" "$t/$1-before-ld-linux-aarch64.so.1" && cmp -s "$r/$L/libc.so.6" "$t/$1-before-libc.so.6"; }
runs() { guest "$r" /usr/bin/true 2> /dev/null && [ "$(guest "$r" /usr/local/bin/thr 2> /dev/null)" = thread ]; }

mkdir -p "$t/deb-2.8"; cp "$cache"/dl/libc*2.43-2ubuntu2.8*.deb "$t/deb-2.8/"
setup real "$t/deb-2.8"
check "올리기 전에도 프로그램(스레드 포함)이 돈다" runs
upgrade real
check "2.3 → 2.8: apt 가 끝난다" 'grep -q "Setting up libc6:arm64 (2.43-2ubuntu2.8)" "$t/real.log" && ! grep -q "Bad system call" "$t/real.log"'
check "2.3 → 2.8: 둘 다 2.8 패치본" 'grep -aq "GLIBC 2.43-2ubuntu2.8" "$r/$L/ld-linux-aarch64.so.1" && grep -aq "GLIBC 2.43-2ubuntu2.8" "$r/$L/libc.so.6" && [ "$(vers)" = 1 ]'
check "2.3 → 2.8: 그 뒤 프로그램(스레드 포함)이 돈다" runs

# 알림 글은 언어와 상관없이 영어다 (터미널 글은 영어만, 115cb00a). couldn.t 의 . 은 둥근 따옴표
for miss in libc.so.6 ld-linux-aarch64.so.1; do
  v=2.43-2ubuntu2.9; [ $miss = libc.so.6 ] || v=2.43-2ubuntu2.10
  fake $v $miss
  setup "miss-${miss%%.*}" "$t/fake-$v"
  upgrade "miss-${miss%%.*}"
  check "$miss 를 못 고치는 판: 알리고 libc6 를 고정한다" 'grep -q "Pocketop: couldn.t patch ld.so·libc" "$t/miss-${miss%%.*}.log" && [ -e "$r/etc/apt/preferences.d/pocketop-libc6-hold" ]'
  check "$miss 를 못 고치는 판: 둘 다 지금 것을 지킨다" 'kept "miss-${miss%%.*}" && [ "$(vers)" = 1 ]'
  check "$miss 를 못 고치는 판: 그 뒤 프로그램(스레드 포함)이 돈다" runs
done

# 판이 다른 짝: 앞 판의 스크립트가 남길 수 있던 꼴
r=$t/real; dpkg-deb -x "$cache/dl/libc6_2.42-0ubuntu3_arm64.deb" "$t/v242"
cp "$t/v242/$L/libc.so.6" "$r/$L/libc.so.6"; perl "$P" --file "$r/$L/libc.so.6" 2> /dev/null
check "판이 다른 짝(ld.so 2.43 + libc 2.42)은 프로그램이 뜨지 않는다" '! guest "$r" /usr/bin/true 2> /dev/null'
# 게스트 밖에서 바로잡기 (앱의 GlibcPatch.repairMixed 와 같은 일을 이 기계의 perl 로)
perl "$P" --root "$r" > "$t/repair.log" 2>&1
check "게스트 밖에서 원본으로 바로잡으면 다시 뜬다" '[ "$(vers)" = 1 ] && runs'
[ "$fail" = 0 ] || { echo "--- 로그 끝"; for f in "$t"/*.log; do echo "== $f"; grep -v "Reading database" "$f" | tail -8; done; }
exit $fail
