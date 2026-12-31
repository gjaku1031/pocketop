# avf 판에만 들어가는 네이티브 (Venus 렌더러와 화면 내기). src/main/cpp/CMakeLists.txt 가 avf 판을 지을 때만 이 폴더를 더한다.
# 우리 코드에는 -Wall -Werror 와 "-Wl,-z,max-page-size=16384" 를 건다 (src/main/cpp/CMakeLists.txt 의 pocketopcam 처럼).

# 가상 머신의 화면을 모니터에 (gui.RendererLink). 렌더러 라이브러리(vm/venus 의 libpocketop_venus.so)는 dlopen 으로 붙여 링크하지 않는다.
# 겨누는 판을 앱(minSdk 30)보다 높인다: ASurfaceTransaction 의 함수가 안드로이드 12 부터 있다. 가상 머신이 되는 폰은 모두 16 이상이고,
# 아닌 폰에서는 이 라이브러리가 열리지 않아 RendererLink 가 못 쓴다고 답한다
enable_language(CXX)
set(venus_include ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../vm/venus/include)
add_library(pocketopscreen SHARED desktop_jni.cpp screen.cpp venus.cpp)
target_include_directories(pocketopscreen PRIVATE ${venus_include} ${CMAKE_SOURCE_DIR})
target_compile_features(pocketopscreen PRIVATE cxx_std_20)
target_compile_options(pocketopscreen PRIVATE --target=aarch64-linux-android35 -O2 -Wall -Wextra -Werror -Wno-missing-field-initializers -fvisibility=hidden)
target_link_options(pocketopscreen PRIVATE --target=aarch64-linux-android35 "-Wl,-z,max-page-size=16384")
target_link_libraries(pocketopscreen PRIVATE android nativewindow log dl)

# 우분투의 스왑을 폰의 메모리에 (vm.PhoneSwap). :vm 프로세스가 여는 것이라 화면의 것과 나눈다
set(swap_dir ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../vm/swap)
add_library(pocketopswap SHARED swap_jni.c ${swap_dir}/swap_host.c)
target_include_directories(pocketopswap PRIVATE ${swap_dir} ${CMAKE_SOURCE_DIR})
target_compile_options(pocketopswap PRIVATE -O2 -Wall -Wextra -Werror -fvisibility=hidden)
target_link_options(pocketopswap PRIVATE "-Wl,-z,max-page-size=16384")
