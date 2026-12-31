# adb 하나만 짓는다. android-tools 의 vendor/CMakeLists.txt 는 fastboot·mke2fs 까지 지어 의존이 많다: 그 가운데 adb 의 목록만 따왔다.
# ANDROID_TOOLS = 푼 android-tools, DEPS = 푼 protobuf·brotli·lz4·zstd 가 든 폴더
cmake_minimum_required(VERSION 3.25)
project(pocketop-adb C CXX ASM)
set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 20)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS OFF)
set(BUILD_TESTING OFF)
set(V ${ANDROID_TOOLS}/vendor)
set(A ${V}/adb)

# ---- 의존 (모두 정적) ----
set(protobuf_BUILD_TESTS OFF CACHE BOOL "")
set(protobuf_BUILD_PROTOC_BINARIES OFF CACHE BOOL "")
set(protobuf_WITH_ZLIB OFF CACHE BOOL "")
add_subdirectory(${DEPS}/protobuf protobuf EXCLUDE_FROM_ALL)
set(BROTLI_DISABLE_TESTS ON CACHE BOOL "")
set(BROTLI_BUILD_TOOLS OFF CACHE BOOL "")
add_subdirectory(${DEPS}/brotli brotli EXCLUDE_FROM_ALL)
add_library(lz4 STATIC EXCLUDE_FROM_ALL ${DEPS}/lz4/lib/lz4.c ${DEPS}/lz4/lib/lz4hc.c ${DEPS}/lz4/lib/lz4frame.c ${DEPS}/lz4/lib/xxhash.c)
target_include_directories(lz4 PUBLIC ${DEPS}/lz4/lib)
set(ZSTD_BUILD_PROGRAMS OFF CACHE BOOL "")
set(ZSTD_BUILD_SHARED OFF CACHE BOOL "")
add_subdirectory(${DEPS}/zstd/build/cmake zstd EXCLUDE_FROM_ALL)
add_subdirectory(${V}/boringssl boringssl EXCLUDE_FROM_ALL)
add_subdirectory(${V}/fmtlib fmt EXCLUDE_FROM_ALL)

# ---- 만드는 파일 ----
set(gen ${CMAKE_BINARY_DIR}/gen)
set(ANDROID_VENDOR pocketop)
configure_file(${ANDROID_TOOLS}/version.h.in ${gen}/build/version.h @ONLY)
file(WRITE ${gen}/platform_tools_version.h "#pragma once\n#define PLATFORM_TOOLS_VERSION \"${ANDROID_VERSION}\"\n")
foreach(p app_processes adb_host key_type adb_known_hosts pairing)
	add_custom_command(OUTPUT ${gen}/${p}.pb.cc ${gen}/${p}.pb.h
		COMMAND protoc --proto_path=${A}/proto --cpp_out=${gen} ${p}.proto DEPENDS ${A}/proto/${p}.proto)
	list(APPEND protos ${gen}/${p}.pb.cc ${gen}/${p}.pb.h)
endforeach()

set(adb_sources
	adb.cpp adb_io.cpp adb_listeners.cpp adb_trace.cpp adb_unique_fd.cpp adb_utils.cpp services.cpp shell_service_protocol.cpp
	socket_spec.cpp sockets.cpp sysdeps_unix.cpp transport.cpp transport_fd.cpp types.cpp
	fdevent/fdevent.cpp fdevent/fdevent_epoll.cpp fdevent/fdevent_poll.cpp
	sysdeps/env.cpp sysdeps/errno.cpp sysdeps/posix/network.cpp
	client/adb_client.cpp client/adb_install.cpp client/adb_wifi.cpp client/auth.cpp client/blame_kill.cpp client/bugreport.cpp
	client/commandline.cpp client/console.cpp client/detach.cpp client/discovered_services.cpp client/file_sync_client.cpp
	client/incremental.cpp client/incremental_server.cpp client/incremental_utils.cpp client/line_printer.cpp client/main.cpp
	client/mdns_tracker.cpp client/mdns_utils.cpp client/pairing/pairing_client.cpp client/transport_emulator.cpp client/transport_mdns.cpp
	crypto/key.cpp crypto/rsa_2048_key.cpp crypto/x509_generator.cpp
	pairing_auth/aes_128_gcm.cpp pairing_auth/pairing_auth.cpp pairing_connection/pairing_connection.cpp
	tls/adb_ca_list.cpp tls/tls_connection.cpp)
list(TRANSFORM adb_sources PREPEND ${A}/)
set(base_sources
	libbase/chrono_utils.cpp libbase/cmsg.cpp libbase/errors_unix.cpp libbase/file.cpp libbase/hex.cpp libbase/logging.cpp
	libbase/mapped_file.cpp libbase/parsebool.cpp libbase/parsenetaddress.cpp libbase/posix_strerror_r.cpp libbase/process.cpp
	libbase/properties.cpp libbase/result.cpp libbase/stringprintf.cpp libbase/strings.cpp libbase/threads.cpp
	libprocinfo/process.cpp
	libziparchive/zip_archive.cc libziparchive/zip_archive_stream_entry.cc libziparchive/zip_cd_entry_map.cc
	libziparchive/zip_error.cpp libziparchive/zip_writer.cc
	core/diagnose_usb/diagnose_usb.cpp core/libcrypto_utils/android_pubkey.cpp
	core/libcutils/load_file.cpp core/libcutils/socket_inaddr_any_server_unix.cpp core/libcutils/socket_local_client_unix.cpp
	core/libcutils/socket_local_server_unix.cpp core/libcutils/socket_network_client_unix.cpp core/libcutils/sockets.cpp
	core/libcutils/sockets_unix.cpp core/libcutils/sockets_utils.cpp
	core/libutils/FileMap.cpp)
list(TRANSFORM base_sources PREPEND ${V}/)

add_executable(adb ${adb_sources} ${base_sources} ${protos} ${CMAKE_CURRENT_SOURCE_DIR}/stubs.cpp)
target_compile_definitions(adb PRIVATE ADB_HOST=1 INCFS_SUPPORT_DISABLED=1 _GNU_SOURCE ZLIB_CONST)
target_compile_options(adb PRIVATE -Wno-attributes -Wno-everything)
target_include_directories(adb PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/include ${gen} ${A} ${A}/crypto/include ${A}/pairing_auth/include ${A}/pairing_connection/include
	${A}/tls/include ${V}/boringssl/include ${V}/core/include ${V}/core/libcrypto_utils/include ${V}/core/libcutils/include
	${V}/core/libutils/include ${V}/core/diagnose_usb/include ${V}/libbase/include ${V}/libprocinfo/include ${V}/logging/liblog/include
	${V}/libziparchive/include ${V}/libziparchive/incfs_support/include)
target_link_libraries(adb PRIVATE ssl crypto protobuf::libprotobuf brotlienc brotlidec brotlicommon lz4 libzstd_static fmt::fmt z log)
