#!/bin/bash
# usage: tools/ci/compositor-test.sh — 컴포지터(waylandcomp)에서 상류 DroidDeck 이 고친 함수와 Pocketop 의 폰 출력을 떼어 호스트 컴파일러로 시험한다.
# 컴포지터 파일은 안드로이드 헤더가 있어야 통째로 지어지므로, 함수 하나를 잘라 가짜 Vulkan·Wayland 형과 함께 짓는다.
# Vulkan 형은 시험 폴더의 stub/vulkan/vulkan_core.h 에서 온다: 빌드 기계에는 Vulkan 헤더가 없다. 기계의 vulkan/·android/·EGL/·wayland 헤더에 기대지 않는다.
# phone_* 를 뺀 나머지는 상류의 tools/tests/ 시험을 옮긴 것이다 (android/app/src/test/native/waylandcomp/). native-test.sh 가 부른다.
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
src=$root/android/app/src/main/cpp/waylandcomp/src
tests=$root/android/app/src/test/native/waylandcomp
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
flags=(-std=gnu11 -O1 -g -Wall -Wextra -Werror -Wno-unused-parameter -Wno-unused-function "-fsanitize=address,undefined" -fno-sanitize-recover=undefined -UNDEBUG)

# extract <파일> <함수 머리> <내놓을 파일>: 머리로 시작하는 줄부터 첫 칸의 `}` 까지 잘라 낸다. 머리가 꼭 하나여야 한다
extract() {
  local n
  n=$(grep -cF -- "$2" "$1" || true)
  [ "$n" = 1 ] || { echo "compositor-test: '$2' 가 $1 에 $n 번 있다 (하나여야 한다)" >&2; exit 1; }
  awk -v head="$2" 'index($0, head) == 1 { on = 1 } on { print } on && /^}/ { exit }' "$1" > "$3"
}

run() { # run <이름> <harness.c> [더할 인자...]
  local name=$1 harness=$2; shift 2
  "${CC:-cc}" "${flags[@]}" -I"$tests/stub" -I"$out" "$@" -o "$out/$name" "$harness"
  "$out/$name"
}

# 프로그램이 받은 프로토콜 오류를 로그에 (DroidDeck #2422)
extract "$src/compositor.c" 'static void log_protocol_error(' "$out/log_protocol_error.inc"
run protocol_error_log "$tests/protocol_error_log_test.c"

# 화면을 다 덮는 그림이면 스왑체인 지우기를 뺀다 (DroidDeck #4291)
extract "$src/vk_present.c" 'static int record_bars_clear(' "$out/record_bars_clear.inc"
run bars_clear "$tests/bars_clear_test.c"

# 컴포지터 큐를 높은 GPU 우선순위로, 거절하면 기본으로 (DroidDeck #3378, #3808)
extract "$src/vk_present.c" 'static VkResult create_device(' "$out/create_device.inc"
run queue_priority "$tests/queue_priority_test.c"

# 10초 동안 쓰지 않은 화면 레이어 버퍼를 놓는다 (DroidDeck #3810)
extract "$src/sc_layer.c" 'struct slot {' "$out/slot.inc"
extract "$src/sc_layer.c" 'static void free_idle_pools(' "$out/free_idle_pools.body"
{ grep '^#define POOL_IDLE_FREE_NS ' "$src/sc_layer.c"; cat "$out/free_idle_pools.body"; } > "$out/free_idle_pools.inc"
run idle_pool "$tests/idle_pool_test.c"

# Pocketop 의 폰 출력 (폰 화면을 데스크탑의 둘째 출력으로): 그림 고르기·까닭·답, 그리고 창 넘겨받기의 경쟁
grep '^enum pocketop_phone_state {' "$src/compositor.c" > "$out/phone_state.inc"
extract "$src/compositor.c" 'static int pocketop_on_phone(const struct surface *s) {' "$out/on_phone.inc"
extract "$src/compositor.c" 'static struct surface *pocketop_phone_picture(struct surface *s, int depth) {' "$out/phone_picture.inc"
extract "$src/compositor.c" 'static enum pocketop_phone_state pocketop_phone_present(void) {' "$out/phone_present.inc"
extract "$src/compositor.c" 'static void pocketop_phone_answer(struct surface *s, int shown, int64_t t, int depth) {' "$out/phone_answer.inc"
extract "$src/compositor.c" 'static void pocketop_phone_tick(void) {' "$out/phone_tick.inc"
run phone_output "$tests/phone_output_test.c"
extract "$src/sc_layer.c" 'void sc_layer_set_phone_window(ANativeWindow *win) {' "$out/phone_window_set.inc"
extract "$src/sc_layer.c" 'int sc_layer_phone_take_window(void) {' "$out/phone_window_take.inc"
run phone_window "$tests/phone_window_test.c" -pthread

# 폰에서 다시 복사한 글이 데스크탑의 옛 복사와 같아도 데스크탑에 들어간다 (Pocketop 의 고침)
extract "$src/wl_clipboard.c" 'void clipboard_host_text(' "$out/clipboard_host_text.inc"
run clipboard_host_text "$tests/clipboard_host_text_test.c"

echo "compositor-test: 모두 통과"
