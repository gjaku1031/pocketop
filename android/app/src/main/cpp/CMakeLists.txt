cmake_minimum_required(VERSION 3.22)
project(pocketopvt C CXX)
set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -O2 -Wno-unused-function -Wimplicit-function-declaration")
set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -Wl,-z,max-page-size=16384")
set(GHOSTTY_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/ghostty-vt)
add_library(ghostty-vt STATIC IMPORTED)
set_target_properties(ghostty-vt PROPERTIES IMPORTED_LOCATION ${GHOSTTY_DIR}/${ANDROID_ABI}/libghostty-vt.a)
add_library(pocketopvt SHARED pocketopvt.cpp)
# ghostty 헤더는 남의 코드라 SYSTEM 으로 두어 -Werror 대상에서 뺀다
target_include_directories(pocketopvt SYSTEM PRIVATE ${GHOSTTY_DIR}/include)
target_compile_features(pocketopvt PRIVATE cxx_std_17)
# 우리 코드(pocketopvt.cpp, pty.inc)만 경고를 에러로 (ADR-0012 관문 2, #24).
target_compile_options(pocketopvt PRIVATE -Wall -Werror)
target_link_libraries(pocketopvt ghostty-vt log)
# 16KB 페이지 기기(Android 15+) 호환
target_link_options(pocketopvt PRIVATE "-Wl,-z,max-page-size=16384")
# 게스트 웹캠의 프레임 변환·보내기 (#420, io.github.gjaku1031.pocketop.camera.FrameSender)
add_library(pocketopcam SHARED pocketopcam.c)
target_compile_options(pocketopcam PRIVATE -Wall -Werror)
target_link_options(pocketopcam PRIVATE "-Wl,-z,max-page-size=16384")
# 가상 머신의 화면과 스왑. CMake 의 뿌리는 모듈에 하나뿐이라 여기서 더한다
add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../../avf/cpp avf)
