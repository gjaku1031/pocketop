#!/bin/bash
# usage: tools/ci/native-test.sh — 안드로이드 없이 돌 수 있는 네이티브 코드의 시험을 호스트 컴파일러로 돌린다 (#13).
# CI(build.yml 의 shellcheck job)와 손으로 둘 다. 모니터 시계(순수 계산)와 모니터 박자(가짜 컴포지터·가짜 fence, 진짜 스레드), 로그의 창 제목 —
# android/app/src/main/cpp/pocketoppace/. 폰 터미널의 휠 바이트(aarch64 에서만). 컴포지터에 옮긴 상류 고침은 compositor-test.sh. 몇 초 걸린다. 문라이트의 암호는 맨 아래.
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
src=$root/android/app/src/main/cpp/pocketoppace
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
# 한글 함수 이름을 쓰므로 -fextended-identifiers 가 기본인 컴파일러(gcc 10+, clang)가 필요하다
flags=(-std=c11 -O1 -g -Wall -Wextra -Werror "-fsanitize=address,undefined" -fno-sanitize-recover=undefined)

# 문라이트의 소켓을 한 망에 묶기 (#64): 상류의 소켓 만드는 파일을 앱과 같은 --wrap=socket 으로 링크한다. 상류 파일이라 -Wextra -Werror 는 걸지 않는다
moon=$root/android/moonlight/src/main/jni/moonlight-core
common=$moon/moonlight-common-c
native=$root/android/moonlight/src/test/native
"${CC:-cc}" -std=gnu11 -O1 -g -Wall "-fsanitize=address,undefined" -fno-sanitize-recover=undefined -DHAS_SOCKLEN_T=1 -DHAVE_CLOCK_GETTIME=1 \
  -I"$native/stub" -I"$common/src" -I"$common/enet/include" -Wl,--wrap=socket -pthread -o "$out/pocketop_network_test" \
  "$native/pocketop_network_test.c" "$moon/pocketop_network.c" "$common/src/PlatformSockets.c" "$common"/enet/{callbacks,compress,host,list,packet,peer,protocol,unix}.c
"$out/pocketop_network_test"
# 문라이트의 소리 패킷 줄 세우기: 순서만 바뀐 패킷을 잃은 것으로 치지 않는지. LC_FUZZING 은 상류의 LC_ASSERT 는 켜고 일부러 패킷을 버리는 검사는 끈다
"${CC:-cc}" -std=gnu11 -O1 -g -Wall -Wno-unused-variable "-fsanitize=address,undefined" -fno-sanitize-recover=undefined -DLC_DEBUG -DLC_FUZZING \
  -DHAS_SOCKLEN_T=1 -DHAVE_CLOCK_GETTIME=1 -I"$native/stub" -I"$common/src" -I"$common/enet/include" -I"$common/nanors" -I"$common/nanors/deps/obl" \
  -o "$out/rtp_audio_queue_test" "$native/rtp_audio_queue_test.c" "$common/src/RtpAudioQueue.c" "$common"/nanors/{rs.c,deps/obl/oblas_common.c,deps/obl/oblas_lite.c}
"$out/rtp_audio_queue_test" 2> /dev/null || { "$out/rtp_audio_queue_test"; exit 1; }

"${CC:-cc}" "${flags[@]}" -o "$out/monitor_clock_test" "$src/monitor_clock.c" "$src/test/monitor_clock_test.c" -lm
"$out/monitor_clock_test"
"${CC:-cc}" "${flags[@]}" -DMONITOR_PACE_TEST -pthread -o "$out/monitor_pace_test" \
  "$src/monitor_clock.c" "$src/monitor_pace.c" "$src/pace_record.c" "$src/test/monitor_pace_test.c" -lm
"$out/monitor_pace_test"
"${CC:-cc}" "${flags[@]}" -D_GNU_SOURCE -o "$out/masked_title_test" "$src/masked_title.c" "$src/test/masked_title_test.c"
"$out/masked_title_test"

# 카메라의 장을 게스트로 보내기: 막힌·끊긴·반만 받는 게스트. 두 판의 소켓 꼴 모두
"${CC:-cc}" "${flags[@]}" -D_GNU_SOURCE -pthread -o "$out/camera_send_test" "$root/android/app/src/main/cpp/test/camera_send_test.c"
"$out/camera_send_test"

# 카메라의 색 범위
"${CC:-cc}" "${flags[@]}" -o "$out/camera_range_test" "$root/android/app/src/main/cpp/test/camera_range_test.c"
"$out/camera_range_test"

# 폰 터미널의 휠이 프로그램에 가는 바이트 (android/app/src/main/cpp/vt_wheel.h). 엔진은 앱에 묶는 arm64-v8a .a 를 그대로 링크하는데,
# 그 .a 는 aarch64 리눅스에서만 링크된다: 다른 기계(CI 의 x64)에서는 건너뛴다. 엔진은 남의 코드라 SYSTEM 헤더로 둔다
vt=$root/android/third_party/ghostty-vt
if [ "$(uname -m)" = aarch64 ]; then
  "${CXX:-c++}" -std=c++17 -O1 -g -Wall -Wextra -Werror "-fsanitize=address,undefined" -fno-sanitize-recover=undefined \
    -isystem "$vt/include" -o "$out/vt_wheel_test" "$root/android/app/src/main/cpp/test/vt_wheel_test.cpp" "$vt/arm64-v8a/libghostty-vt.a"
  "$out/vt_wheel_test"
  # 터미널 크기를 프로그램에 알리는 바이트 (android/app/src/main/cpp/vt_size.h)
  "${CXX:-c++}" -std=c++17 -O1 -g -Wall -Wextra -Werror "-fsanitize=address,undefined" -fno-sanitize-recover=undefined \
    -isystem "$vt/include" -o "$out/vt_size_test" "$root/android/app/src/main/cpp/test/vt_size_test.cpp" "$vt/arm64-v8a/libghostty-vt.a"
  "$out/vt_size_test"
else
  echo "vt_wheel_test·vt_size_test: $(uname -m) 이라 건너뜀 (엔진 .a 가 aarch64 용)"
fi

# avf 판의 화면 내기 (android/app/src/avf/cpp): 모니터를 뽑고 꽂기, 박자, 렌더러 붙이기. 안드로이드와 렌더러는 가짜다
screen=$root/android/app/src/avf/cpp
include=(-I"$screen" -I"$screen/test/fake" -I"$root/vm/venus/include")
"${CC:-cc}" -std=gnu11 -O1 -g -Wall -Wextra -Werror -shared -fPIC "${include[@]}" -o "$out/libpocketop_venus.so" "$screen/test/fake_venus.c"
"${CXX:-c++}" -std=c++20 -O1 -g -Wall -Wextra -Werror -Wno-missing-field-initializers "-fsanitize=address,undefined" -fno-sanitize-recover=undefined \
  -rdynamic -pthread "${include[@]}" -o "$out/screen_test" "$screen/test/screen_test.cpp" "$screen/screen.cpp" "$screen/venus.cpp" -ldl
LD_LIBRARY_PATH=$out "$out/screen_test"

# 컴포지터에 옮긴 상류 고침 (상류 DroidDeck 의 함수 시험)
bash "$root/tools/ci/compositor-test.sh"

# 문라이트의 암호 (#9): 앱에 묶는 것과 같은 OpenSSL 을 이 기계용으로 지어 common-c 의 PlatformCrypto.c 를 시험한다.
# 짓는 데 한두 분이라 build.sh 가 그대로면 지난 것을 쓴다 (POCKETOP_OPENSSL_CACHE, CI 는 actions/cache).
core=$root/android/moonlight/src/main/jni/moonlight-core
common=$core/moonlight-common-c
ssl=${POCKETOP_OPENSSL_CACHE:-${XDG_CACHE_HOME:-$HOME/.cache}/pocketop-openssl}/$(uname -m)-$(sha256sum "$core/openssl/build.sh" | cut -c1-16)
[ -f "$ssl/libcrypto.a" ] || bash "$core/openssl/build.sh" host "$ssl"
# 상류 파일이라 -Wextra -Werror 는 걸지 않는다
"${CC:-cc}" -std=gnu11 -O1 -g -Wall "-fsanitize=address,undefined" -fno-sanitize-recover=undefined -DLC_DEBUG -DHAS_SOCKLEN_T=1 -DHAVE_CLOCK_GETTIME=1 \
  -I"$common/src" -I"$common/enet/include" -I"$ssl/include" -o "$out/platform_crypto_test" \
  "$common/src/PlatformCrypto.c" "$root/android/moonlight/src/test/native/platform_crypto_test.c" "$ssl/libcrypto.a" -ldl -pthread
"$out/platform_crypto_test"
