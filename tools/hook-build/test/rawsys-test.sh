#!/bin/bash
# 훅이 "프로그램이 직접 부른 경로 시스템 콜"을 받는지 보는 시험 (pocketop/rawsys.c, patches/pocketop-rawsys.patch, F-37).
# 임시 폴더에 작은 rootfs(이 기계의 ld.so·libc 사본 + 훅 + 시험 프로그램)를 만들고, 앱이 게스트를 띄우는 방식
# (ld.so 로 직접 실행, LD_PRELOAD 훅, DDNATV_ROOT)대로 돌린다. 폰도 진짜 Bun 도 없이 보는 것:
#   - Bun 실행 파일 꼴(PIE 아님, Bun 노트): 덫 방식 때 받던 openat·newfstatat·faccessat·faccessat2·openat2 가 전처럼 되고,
#     fstat·statx·mkdirat·unlinkat·renameat2·readlinkat 와 분기를 건너온 lstat 자리도 rootfs 경로로 간다 (스레드 포함)
#   - 다른 런타임 꼴(PIE, 노트 없음: rustix 의 Rust, Zig): 같은 호출이 같이 된다
#   - dlopen 으로 올린 라이브러리(네이티브 모듈)의 직접 호출도 된다. 그 라이브러리가 끌고 온 의존 라이브러리의 것도
#   - 다만 번호를 못 읽은 svc 가 고칠 자리보다 많은 라이브러리는 고치지 않는다 (제 코드를 지키는 모듈: 고치면 멈춘다).
#     이름은 보지 않는다. 못 읽은 것이 섞여 있어도 읽은 자리가 더 많거나 같으면 전처럼 고친다
#   - dlopen 한 Go 라이브러리 꼴(Go 노트, 스택에서 번호를 읽는 Syscall6, 4 KiB 고루틴 스택)도 고치고, 큰 스택으로 옮겨 처리한다
#   - Bun 실행 파일에서는 번호가 레지스터로 오는 svc 도 고치고, 다른 프로그램에서는 그대로 둔다
#   - 고친 자리가 128 MiB 넘게 떨어져 있으면 스텁 자리를 둘 잡는다 (areas=2)
#   - Bun 실행 파일에 번호를 못 읽은 svc 가 있으면 게스트의 /var/log/pocketop-rawsys.log 에 한 줄, 여러 번 떠도 한 줄
#   - 게스트의 /etc/pocketop/rawsys-off 가 있으면 고치지 않는다 (새 훅 없이 끄는 길)
#   - 직접 부른 getcwd: Bun 은 긴 경로 그대로(Claude 의 지난 대화 폴더), 다른 프로그램은 게스트 경로
#   - 덫(pocketop/rawtrap.c, 기본 꺼짐)을 DDNATV_RAW_TRAP=1 이나 게스트의 /etc/pocketop/rawtrap-on 으로 켜면: 고치지 않은
#     라이브러리의 직접 호출도 rootfs 로 가고 그 코드는 파일과 같다 (자기 검사하는 모듈 흉내). 번호를 레지스터로 넘기는 꼴,
#     번호를 스택에서 읽는 꼴(작은 스택)도 받는다. 프로그램의 SIGSYS 처리기와 겹쳐도, fork·exec 뒤에도 된다
#   - DDNATV_RAW_PATHS=0 이면 고치지 않는다. 찾은 자리는 파일의 확장 속성에 남아 다음에는 훑지 않는다
#   - 덫을 켜지 않으면 훅은 seccomp 필터를 달지 않는다: Bun 프로세스가 띄운 정적 프로그램이 어느 주소에 있든 돌고 필터를 물려받지 않는다
#   - 안드로이드 앱 필터 흉내(android-filter) 아래에서도 같다
# usage: tools/hook-build/test/rawsys-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc 와 정적 libc)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }
[ ! -e /rawsys-only ] || { echo "이 기계에 /rawsys-only 가 있어 시험할 수 없다" >&2; exit 1; }

t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
root=$t/root; lib=$root/usr/lib/aarch64-linux-gnu
mkdir -p "$lib" "$root/usr/bin" "$root/rawsys-only" "$root/tmp" "$root/home/ubuntu/sub" "$root/var/log" "$root/etc/pocketop"
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"
cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
cp "$hook" "$root/usr/lib/libddnatv-hook.so"
printf 'in-root\n' > "$root/rawsys-only/marker"
ln -s marker "$root/rawsys-only/link"
umask 022

gcc -O2 -no-pie -DBUN -o "$root/usr/bin/bunlike" "$here/rawsys-test.c" -lpthread
gcc -O2 -fPIE -pie -o "$root/usr/bin/rustlike" "$here/rawsys-test.c" -lpthread
# 둘째 묶음: .fartext 를 bunlike 의 코드에서 256 MiB 쯤 떨어진 곳에 (b 가 닿는 128 MiB 밖)
gcc -O2 -no-pie -DBUN -DFAR -DODD -Wl,--section-start=.fartext=0x10400000 -o "$root/usr/bin/bunfar" "$here/rawsys-test.c" -lpthread
gcc -O2 -fPIC -shared -DLIB -Wl,-soname,rawsys-module.node -o "$root/usr/lib/rawsys-module.node" "$here/rawsys-test.c"
# 다 읽지 못한 라이브러리: 읽을 수 있는 자리 셋에 번호를 감춘 svc 아홉(메모리에서 읽는 것 여덟, 레지스터로 받는 것 하나) (rawsys.c 의 다른 곳 10). 하나만 섞인 것은 전처럼 고친다
gcc -O2 -fPIC -shared -DLIB -DOPAQUE=8 -o "$root/usr/lib/rawsys-opaque.node" "$here/rawsys-test.c"
gcc -O2 -fPIC -shared -DLIB -DOPAQUE=1 -o "$root/usr/lib/rawsys-mixed.node" "$here/rawsys-test.c"
gcc -O2 -fPIC -shared -DLIB -DGOLIB -o "$root/usr/lib/rawsys-golike.node" "$here/rawsys-test.c"
# 번호를 스택에서 읽는 꼴인데 Go 노트가 없는 라이브러리: 훅이 고치지 못한다 (덫을 켜면 받는다)
gcc -O2 -fPIC -shared -DLIB -DGOLIB -DNONOTE -o "$root/usr/lib/rawsys-stackread.node" "$here/rawsys-test.c"
# 의존으로 끌려오는 라이브러리: rawsys-outer.node 를 dlopen 하면 rawsys-module.node 가 같이 올라온다
printf 'int rawsys_outer = 1;\n' > "$t/outer.c"
gcc -O2 -fPIC -shared -o "$root/usr/lib/rawsys-outer.node" "$t/outer.c" -Wl,--no-as-needed "$root/usr/lib/rawsys-module.node" -Wl,-rpath,"$root/usr/lib"
# 정적 프로그램: bunlike 의 코드와 같은 주소에 링크한 것 (덫 방식 때는 띄우지 못하던 것)
code=$(readelf -lW "$root/usr/bin/bunlike" | awk '$1 == "LOAD" && /R E/ { print $3; exit }')
[ -n "$code" ] || { echo "bunlike 의 실행 세그먼트 주소를 못 읽음" >&2; exit 1; }
gcc -O2 -static -no-pie -Wl,-Ttext-segment="$(printf '0x%x' $((code & ~0xffff)))" -o "$root/usr/bin/static-overlap" "$here/rawsys-static.c"
gcc -O2 -static -o "$t/android-filter" "$here/android-filter.c"

# 게스트 프로그램 띄우기: guest [K=V…] <게스트 경로> [인자…]. wrap 이 있으면 그 프로그램 아래에서 (안드로이드 필터 흉내)
wrap=()
guest() {
  local extra=() re='^[A-Za-z_][A-Za-z0-9_]*='
  while [[ ${1:-} =~ $re ]]; do extra+=("$1"); shift; done
  local prog=$1; shift
  (cd "$root/home/ubuntu/sub" && env -i PATH=/usr/bin:/bin HOME=/root TMPDIR=/tmp DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root$prog" \
    LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" GLIBC_TUNABLES=glibc.pthread.rseq=0 "${extra[@]}" \
    "${wrap[@]}" "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 "${prog##*/}" "$root$prog" "$@")
}

fail=0
# expect <이름> <바라는 종료 코드> <출력에 있어야 할 글> -- <guest 인자…>
expect() {
  local name=$1 want_rc=$2 want_text=$3; shift 4
  local out rc=0
  out=$(guest "$@" 2>&1) || rc=$?
  if [ "$rc" = "$want_rc" ] && [[ $out == *"$want_text"* ]]; then
    echo "ok   $name"
  else
    echo "FAIL $name: 종료 $rc (바라는 값 $want_rc), 출력에 '$want_text' 가 있어야 함"; printf '%s\n' "$out" | sed 's/^/     | /'
    fail=1
  fi
}

# 확장 속성(자리 기록)을 지운다: 시험마다 처음 훑는 길부터. cp 는 user.* 확장 속성을 옮기지 않는다 (가상 머신에는 python3 도 attr 도 없다)
forget() {
  local f
  for f in "$root/usr/bin/bunlike" "$root/usr/bin/bunfar" "$root/usr/bin/rustlike" "$root/usr/lib/rawsys-module.node" "$root/usr/lib/rawsys-golike.node" \
    "$root/usr/lib/rawsys-opaque.node" "$root/usr/lib/rawsys-mixed.node" "$root/usr/lib/rawsys-stackread.node"; do cp "$f" "$f.new" && mv -f "$f.new" "$f"; done
}
# 이 파일 시스템에 user.* 확장 속성을 적을 수 있나 (없으면 적어 둔 자리 시험을 건너뛴다)
printf '#include <sys/xattr.h>\nint main(int c, char **v) { return c > 1 && setxattr(v[1], "user.pocketop.probe", "1", 1, 0) == 0 ? 0 : 1; }\n' > "$t/xattr-probe.c"
gcc -O2 -o "$t/xattr-probe" "$t/xattr-probe.c"
: > "$root/tmp/probe"

suite() {
  forget
  rm -rf "$root"/rawsys-only/made-* "$root"/rawsys-only/dir-* "$root/tmp/rawsys.log" "$root/var/log/pocketop-rawsys.log"
  local who prog
  for prog in bunlike rustlike; do
    expect "$prog: 직접 부른 경로 호출이 rootfs 로" 0 "ok" -- /usr/bin/$prog paths
    for who in main thread; do
      if [ -e "$root/rawsys-only/made-$who" ] || [ -e "$root/rawsys-only/dir-$who" ]; then
        echo "FAIL $prog: 옮기고 지운 것이 남음 ($who)"; fail=1
      fi
    done
    expect "$prog: DDNATV_RAW_PATHS=0 이면 고치지 않음" 0 "ok" -- DDNATV_RAW_PATHS=0 /usr/bin/$prog raw-off
    expect "$prog: dlopen 한 라이브러리의 직접 호출" 0 "ok" -- /usr/bin/$prog lib /usr/lib/rawsys-module.node
    expect "$prog: dlopen 이 의존으로 끌고 온 라이브러리의 직접 호출" 0 "ok" -- /usr/bin/$prog lib /usr/lib/rawsys-outer.node
    expect "$prog: dlopen 한 Go 라이브러리 꼴 (작은 스택의 Syscall6)" 0 "ok" -- /usr/bin/$prog lib /usr/lib/rawsys-golike.node
    expect "$prog: Go 라이브러리 꼴을 스레드 여덟에서" 0 "ok" -- /usr/bin/$prog lib-threads /usr/lib/rawsys-golike.node
    expect "$prog: DDNATV_RAW_PATHS=0 이면 Go 라이브러리 꼴도 고치지 않음" 0 "ok" -- DDNATV_RAW_PATHS=0 /usr/bin/$prog lib-untouched /usr/lib/rawsys-golike.node
    expect "$prog: 다 읽지 못한 라이브러리는 고치지 않음" 0 "ok" -- /usr/bin/$prog lib-untouched /usr/lib/rawsys-opaque.node
    expect "$prog: 못 읽은 svc 가 섞여도 읽은 자리가 더 많거나 같으면 고침" 0 "ok" -- /usr/bin/$prog lib /usr/lib/rawsys-mixed.node
  done
  touch "$root/etc/pocketop/rawsys-off"
  expect "bunlike: /etc/pocketop/rawsys-off 가 있으면 고치지 않음" 0 "ok" -- /usr/bin/bunlike raw-off
  rm -f "$root/etc/pocketop/rawsys-off"
  expect "Bun 의 직접 getcwd 는 긴 경로 그대로" 0 "ok" -- /usr/bin/bunlike getcwd "$root/home/ubuntu/sub"
  expect "다른 프로그램의 직접 getcwd 는 게스트 경로" 0 "ok" -- /usr/bin/rustlike getcwd /home/ubuntu/sub

  local log=$root/tmp/rawsys.log # 로그는 훅이 경로를 바꾸지 않고 연다 (호스트 경로)
  forget
  expect "DDNATV_RAW_LOG: 처음은 훑는다" 0 "ok" -- DDNATV_RAW_LOG="$log" /usr/bin/bunlike paths
  if ! { grep -qs ' patch bunlike sites=[1-9][0-9]* areas=1 cached=0 ok=1 unknown=0$' "$log" && grep -qs ' call nr=56 ret=[0-9]' "$log"; }; then
    echo "FAIL 로그에 고친 자리·걸린 호출 줄이 없음: $(head -c 400 "$log" 2>/dev/null || true)"; fail=1
  fi
  local sites; sites=$(sed -n 's/.* patch bunlike sites=\([0-9]*\) .*/\1/p' "$log" | head -1)
  # bunlike 의 경로 호출 자리: paths()·raw_getcwd() 의 것과 bun_fstatat 의 둘. 컴파일러가 스레드용으로 한 벌 더 펼칠 수 있어 하한만 본다
  [ "${sites:-0}" -ge 20 ] || { echo "FAIL bunlike 에서 찾은 자리가 적음: ${sites:-없음}"; fail=1; }
  rm -f "$log"
  if "$t/xattr-probe" "$root/tmp/probe"; then
    expect "DDNATV_RAW_LOG: 다음은 적어 둔 자리로" 0 "ok" -- DDNATV_RAW_LOG="$log" /usr/bin/bunlike paths
    grep -qs " patch bunlike sites=$sites areas=1 cached=1 ok=1 unknown=0\$" "$log" || { echo "FAIL 적어 둔 자리를 쓰지 않음: $(head -c 300 "$log")"; fail=1; }
  else
    echo "skip 이 파일 시스템은 user.* 확장 속성을 못 적는다: 적어 둔 자리 시험을 건너뜀"
  fi

  # 다 읽지 못한 라이브러리: 처음 훑을 때도, 적어 둔 자리로 뜰 때도 고치지 않는다
  rm -f "$log"
  expect "다 읽지 못한 라이브러리: 처음" 0 "ok" -- DDNATV_RAW_LOG="$log" /usr/bin/rustlike lib-untouched /usr/lib/rawsys-opaque.node
  expect "다 읽지 못한 라이브러리: 다시 뜰 때" 0 "ok" -- DDNATV_RAW_LOG="$log" /usr/bin/rustlike lib-untouched /usr/lib/rawsys-opaque.node
  if [ "$(grep -c ' leave rawsys-opaque.node sites=3 unknown=9$' "$log" 2>/dev/null)" != 2 ] || grep -qs ' patch rawsys-opaque.node ' "$log"; then
    echo "FAIL 다 읽지 못한 라이브러리의 로그: $(grep opaque "$log" | head -c 300)"; fail=1
  fi

  # 128 MiB 넘게 떨어진 자리와 번호를 못 읽은 svc (알림)
  rm -f "$log"
  expect "bunfar: 멀리 떨어진 두 묶음" 0 "ok" -- DDNATV_RAW_LOG="$log" /usr/bin/bunfar paths
  grep -qs ' patch bunfar sites=[1-9][0-9]* areas=2 cached=0 ok=1 unknown=1$' "$log" || { echo "FAIL bunfar 가 스텁 자리 둘로 다 고치지 않음: $(grep patch "$log" | head -c 300)"; fail=1; }
  expect "bunfar: 두 번째로 뜰 때" 0 "ok" -- /usr/bin/bunfar paths
  local notice=$root/var/log/pocketop-rawsys.log
  if [ "$(grep -c ' bunfar size=.*번호를 못 읽은 svc 1,' "$notice" 2>/dev/null)" = 1 ] && ! grep -qs ' bunlike size=' "$notice"; then
    echo "ok   알림: 번호를 못 읽은 svc 가 있는 Bun 실행 파일만, 한 번"
  else
    echo "FAIL 알림 파일: $(head -c 400 "$notice" 2>/dev/null || echo 없음)"; fail=1
  fi

  expect "Bun 이 띄운 정적 프로그램: 같은 주소여도 돌고 필터를 물려받지 않음" 0 "static ok filters=$filters" -- /usr/bin/bunlike exec /usr/bin/static-overlap

  # 덫 (기본 꺼짐): 고치지 않은 라이브러리의 코드 범위만 seccomp 로
  local prog
  for prog in bunlike rustlike; do
    expect "$prog 덫: 다 읽지 못한 라이브러리의 직접 호출, 코드는 파일 그대로" 0 "ok" -- DDNATV_RAW_TRAP=1 /usr/bin/$prog lib-same /usr/lib/rawsys-opaque.node
    expect "$prog 덫: 번호를 레지스터로 넘기는 꼴, 제 SIGSYS 처리기가 있는 프로그램" 0 "ok" -- DDNATV_RAW_TRAP=1 /usr/bin/$prog lib-trapped /usr/lib/rawsys-opaque.node
    expect "$prog 덫: 번호를 스택에서 읽는 꼴 (4 KiB 스택)" 0 "ok" -- DDNATV_RAW_TRAP=1 /usr/bin/$prog lib /usr/lib/rawsys-stackread.node
    expect "$prog 덫: 그 꼴을 스레드 여덟에서" 0 "ok" -- DDNATV_RAW_TRAP=1 /usr/bin/$prog lib-threads /usr/lib/rawsys-stackread.node
    expect "$prog 덫: 고쳐 쓴 라이브러리에 못 읽은 svc 가 섞여 있어도" 0 "ok" -- DDNATV_RAW_TRAP=1 /usr/bin/$prog lib /usr/lib/rawsys-mixed.node
    expect "$prog 덫: fork 한 자식, exec 한 훅 프로그램" 0 "ok" -- DDNATV_RAW_TRAP=1 /usr/bin/$prog lib-fork-exec /usr/lib/rawsys-opaque.node /usr/bin/rustlike paths
    expect "$prog 덫: exec 한 정적 프로그램은 필터를 물려받고 돈다" 0 "static ok filters=$((filters + 1)) nnp=1" -- DDNATV_RAW_TRAP=1 /usr/bin/$prog lib-fork-exec /usr/lib/rawsys-opaque.node /usr/bin/static-overlap
    expect "$prog 덫: 켜지 않으면 스택에서 번호 읽는 꼴은 그대로" 1 "FAIL" -- /usr/bin/$prog lib /usr/lib/rawsys-stackread.node
    expect "$prog 덫: 직접 시스템 콜 받기를 끄면 덫도 달지 않음" 0 "ok" -- DDNATV_RAW_TRAP=1 DDNATV_RAW_PATHS=0 /usr/bin/$prog lib-untouched /usr/lib/rawsys-opaque.node
  done
  expect "덫 대조: 고쳐 쓴 라이브러리의 코드는 파일과 다르다" 0 "ok" -- /usr/bin/rustlike lib-changed /usr/lib/rawsys-module.node
  touch "$root/etc/pocketop/rawtrap-on"
  expect "덫: /etc/pocketop/rawtrap-on 으로 켬" 0 "ok" -- /usr/bin/rustlike lib-same /usr/lib/rawsys-opaque.node
  expect "덫: 파일이 있어도 DDNATV_RAW_TRAP=0 이면 꺼짐" 0 "ok" -- DDNATV_RAW_TRAP=0 /usr/bin/rustlike lib-untouched /usr/lib/rawsys-opaque.node
  touch "$root/etc/pocketop/rawtrap-pass"
  expect "덫: rawtrap-pass 가 같이 있으면 걸기만 하고 경로는 그대로" 0 "ok" -- /usr/bin/rustlike lib-untouched /usr/lib/rawsys-opaque.node
  rm -f "$root/etc/pocketop/rawtrap-on" "$root/etc/pocketop/rawtrap-pass" "$log"
  expect "덫: DDNATV_RAW_TRAP=2 도 같다" 0 "ok" -- DDNATV_RAW_TRAP=2 DDNATV_RAW_LOG="$log" /usr/bin/rustlike lib-untouched /usr/lib/rawsys-opaque.node
  if ! grep -qs ' trap pass nr=79 ret=-2$' "$log"; then
    echo "FAIL 덫 가려 보기 로그: $(grep trap "$log" | head -c 300)"; fail=1
  fi
  rm -f "$log"
  expect "덫: 로그" 0 "ok" -- DDNATV_RAW_TRAP=1 DDNATV_RAW_LOG="$log" /usr/bin/rustlike lib-same /usr/lib/rawsys-opaque.node
  if ! { grep -qs ' trap rawsys-opaque.node ranges=1 unknown=9 rc=[01]$' "$log" && grep -qs ' trap nr=79 ret=0$' "$log"; }; then
    echo "FAIL 덫 로그: $(grep trap "$log" | head -c 300)"; fail=1
  fi
}

echo "== 필터 없는 프로세스에서"
filters=0
suite
echo "== 안드로이드 앱 필터 흉내 아래에서 (android-filter)"
wrap=("$t/android-filter")
filters=1
suite

echo "== 한 번의 값 (참고, ns)"
wrap=()
echo "   고침: $(guest /usr/bin/bunlike bench 2>&1)"
echo "   고치지 않음(DDNATV_RAW_PATHS=0, 경로는 틀림): $(guest DDNATV_RAW_PATHS=0 /usr/bin/bunlike bench 2>&1)"

if [ "$fail" != 0 ]; then echo "rawsys-test: 실패" >&2; exit 1; fi
echo "rawsys-test: 모두 통과"
