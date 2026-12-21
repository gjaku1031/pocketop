# Pocketop: 상류(Artemis)는 ndk-build(Android.mk) 로 빌드한다. Pocketop 은 CMake 라 같은 내용을 여기 옮겼다.
# 소스 목록·정의·링크는 상류 moonlight-core/Android.mk, libopus/Android.mk 와 같게 둔다 (UPSTREAM.md). OpenSSL 만 다르다 (#9).
# 예외 (#363): common-c 는 본가 master 를 바탕으로 해 Artemis 보다 새것이라, reedsolomon 대신 nanors 와 VideoFormats.c 를 넣는다.
#   nanors 목록·include 는 본가 moonlight-stream/moonlight-android 의 Android.mk (0dc4c4fe "Update moonlight-common-c") 와 같다.
#   VideoFormats.c 는 그 Android.mk(common-c 874ac95 기준)에 없다: common-c b4ee1ce(MPEG-2·H.263+ 협상)에서 생긴 파일이라 Pocketop 이 더했다.
#   본가 Android.mk 에 있는 Pairing.c 는 넣지 않는다: libexpat 이 들고, Pocketop 의 페어링은 아직 Java(PairingManager)가 한다 (UPSTREAM.md).
cmake_minimum_required(VERSION 3.22)
project(moonlight-core C)

set(COMMON_C ${CMAKE_CURRENT_SOURCE_DIR}/moonlight-common-c)

# OpenSSL 은 공식 소스를 받아 짓는다 (#9, openssl/build.sh). 상류는 미리 빌드한 1.1.1q 를 링크한다
if(NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "openssl/build.sh 는 arm64-v8a 만 짓는다 (받은 값 ${ANDROID_ABI})")
endif()
set(OPENSSL_OUT ${CMAKE_CURRENT_BINARY_DIR}/openssl)
add_custom_command(
    OUTPUT ${OPENSSL_OUT}/libcrypto.a
    COMMAND bash ${CMAKE_CURRENT_SOURCE_DIR}/openssl/build.sh android ${ANDROID_NDK} ${ANDROID_PLATFORM_LEVEL} ${OPENSSL_OUT}
    DEPENDS ${CMAKE_CURRENT_SOURCE_DIR}/openssl/build.sh
    COMMENT "OpenSSL 짓기 (처음 한 번, 몇 분)"
    VERBATIM)
add_custom_target(moonlight-openssl DEPENDS ${OPENSSL_OUT}/libcrypto.a)

# 미리 빌드된 정적 라이브러리 (상류 그대로, arm64-v8a 만 가져왔다)
add_library(moonlight-opus STATIC IMPORTED)
set_target_properties(moonlight-opus PROPERTIES IMPORTED_LOCATION ${CMAKE_CURRENT_SOURCE_DIR}/libopus/${ANDROID_ABI}/libopus.a)

# callbacks.c 가 <cpu-features.h> 로 AES 가속 여부를 본다. ndk-build 의 import-module,android/cpufeatures 자리
add_library(moonlight-cpufeatures STATIC ${ANDROID_NDK}/sources/android/cpufeatures/cpu-features.c)
target_include_directories(moonlight-cpufeatures PUBLIC ${ANDROID_NDK}/sources/android/cpufeatures)

add_library(moonlight-core SHARED
    ${COMMON_C}/src/AudioStream.c
    ${COMMON_C}/src/ByteBuffer.c
    ${COMMON_C}/src/Connection.c
    ${COMMON_C}/src/ConnectionTester.c
    ${COMMON_C}/src/ControlStream.c
    ${COMMON_C}/src/FakeCallbacks.c
    ${COMMON_C}/src/InputStream.c
    ${COMMON_C}/src/LinkedBlockingQueue.c
    ${COMMON_C}/src/Misc.c
    ${COMMON_C}/src/Platform.c
    ${COMMON_C}/src/PlatformCrypto.c
    ${COMMON_C}/src/PlatformSockets.c
    ${COMMON_C}/src/RtpAudioQueue.c
    ${COMMON_C}/src/RtpVideoQueue.c
    ${COMMON_C}/src/RtspConnection.c
    ${COMMON_C}/src/RtspParser.c
    ${COMMON_C}/src/SdpGenerator.c
    ${COMMON_C}/src/SimpleStun.c
    ${COMMON_C}/src/VideoDepacketizer.c
    ${COMMON_C}/src/VideoFormats.c
    ${COMMON_C}/src/VideoStream.c
    ${COMMON_C}/nanors/deps/obl/oblas_common.c
    ${COMMON_C}/nanors/deps/obl/oblas_lite.c
    ${COMMON_C}/nanors/rs.c
    ${COMMON_C}/enet/callbacks.c
    ${COMMON_C}/enet/compress.c
    ${COMMON_C}/enet/host.c
    ${COMMON_C}/enet/list.c
    ${COMMON_C}/enet/packet.c
    ${COMMON_C}/enet/peer.c
    ${COMMON_C}/enet/protocol.c
    ${COMMON_C}/enet/unix.c
    ${COMMON_C}/enet/win32.c
    simplejni.c
    callbacks.c
    minisdl.c
)

target_include_directories(moonlight-core PRIVATE
    ${COMMON_C}/enet/include
    ${COMMON_C}/nanors/deps/obl
    ${COMMON_C}/nanors
    ${COMMON_C}/src
    ${OPENSSL_OUT}/include
    ${CMAKE_CURRENT_SOURCE_DIR}/libopus/include
)

target_compile_definitions(moonlight-core PRIVATE HAS_SOCKLEN_T=1 LC_ANDROID HAVE_CLOCK_GETTIME=1)
# 상류: NDK_DEBUG=1 일 때 LC_DEBUG (common-c 의 자세한 로그). Pocketop 은 늘 디버그 빌드지만 로그 양 때문에 켜지 않는다
target_compile_options(moonlight-core PRIVATE -O2)

add_dependencies(moonlight-core moonlight-openssl)   # 헤더가 먼저 있어야 한다
target_link_libraries(moonlight-core PRIVATE moonlight-opus ${OPENSSL_OUT}/libcrypto.a moonlight-cpufeatures log)
# 정적 라이브러리(OpenSSL 등)의 심볼을 내보내지 않는다 (상류 LOCAL_LDFLAGS), 16KB 페이지 기기 호환 (상류 APP_SUPPORT_FLEXIBLE_PAGE_SIZES)
target_link_options(moonlight-core PRIVATE "-Wl,--exclude-libs,ALL" "-Wl,-z,max-page-size=16384")

# Pocketop (#64): 스트림 소켓을 와이파이에 묶는다. common-c 와 enet 이 부르는 socket() 을 모두 pocketop_network.c 로 돌린다:
# 상류 파일을 고치지 않고, 상류가 소켓을 더해도 빠지지 않는다
target_sources(moonlight-core PRIVATE pocketop_network.c pocketop_stats.c)
target_link_libraries(moonlight-core PRIVATE android)
target_link_options(moonlight-core PRIVATE "-Wl,--wrap=socket")
