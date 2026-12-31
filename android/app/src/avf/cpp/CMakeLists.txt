# avf 판에만 들어가는 네이티브 (Venus 렌더러와 화면 내기). src/main/cpp/CMakeLists.txt 가 avf 판을 지을 때만 이 폴더를 더한다.
# 우리 코드에는 -Wall -Werror 와 "-Wl,-z,max-page-size=16384" 를 건다 (src/main/cpp/CMakeLists.txt 의 pocketopcam 처럼).
