#!/bin/bash
# usage: tools/ci/compositor-test.sh — 컴포지터(waylandcomp)에서 상류 DroidDeck 이 고친 함수와 Pocketop 의 폰 출력을 떼어 호스트 컴파일러로 시험한다.
# 컴포지터 파일은 안드로이드 헤더가 있어야 통째로 지어지므로, 함수 하나를 잘라 가짜 Vulkan·Wayland 형과 함께 짓는다.
# Vulkan 형은 시험 폴더의 stub/vulkan/vulkan_core.h 에서 온다: 빌드 기계에는 Vulkan 헤더가 없다. 기계의 vulkan/·android/·EGL/·wayland 헤더에 기대지 않는다.
# phone_*·clipboard_host_text·pointer_lock 을 뺀 나머지는 상류의 tools/tests/ 시험을 옮긴 것이다 (android/app/src/test/native/waylandcomp/). native-test.sh 가 부른다.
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

# 컴포지터 큐를 높은 GPU 우선순위로, 거절하면 기본으로 (DroidDeck #3378, #4787)
extract "$src/vk_present.c" 'static VkResult create_device(' "$out/create_device.inc"
run queue_priority "$tests/queue_priority_test.c"

# 10초 동안 쓰지 않은 화면 레이어 버퍼를 놓는다 (DroidDeck #3810)
extract "$src/sc_layer.c" 'struct slot {' "$out/slot.inc"
extract "$src/sc_layer.c" 'static void free_idle_pools(' "$out/free_idle_pools.body"
{ grep '^#define POOL_IDLE_FREE_NS ' "$src/sc_layer.c"; cat "$out/free_idle_pools.body"; } > "$out/free_idle_pools.inc"
run idle_pool "$tests/idle_pool_test.c"

# 드라이버가 거절한 dma-buf 의 fd 를 두 번 닫지 않는다 (DroidDeck #4789)
extract "$src/vk_linear_dmabuf.h" 'static inline int vkp_fds_name_same_file(' "$out/refused_import_fd.inc"
extract "$src/vk_present.c" 'static void close_refused_import_fd(' "$out/close_refused.part"
cat "$out/close_refused.part" >> "$out/refused_import_fd.inc"
run refused_import_fd "$tests/refused_import_fd_test.c"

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

# 새 복사에 밀린 읽기는 파이프를 닫지 않고 끝까지 읽어 버린다 (DroidDeck #4811). 이 파일은 Wayland 헤더만 있으면 통째로 지어진다
run clipboard_drain "$tests/clipboard_drain_test.c" -I"$src"

# 오른쪽 Ctrl 에 데스크탑 KWin 이 청하는 포인터 잠금은 걸리지 않고, 다른 프로그램의 잠금은 걸린다 (Pocketop 의 고침, F-188)
grep '^struct region {' "$src/compositor.c" > "$out/pointer_lock.inc"
while IFS= read -r head; do
  extract "$src/compositor.c" "$head" "$out/pointer_lock.part"
  cat "$out/pointer_lock.part" >> "$out/pointer_lock.inc"
done <<'HEADS'
static int pocketop_is_kwin(struct wl_client *client) {
struct constraint {
static void pointer_focus(struct wl_resource *target, wl_fixed_t fx, wl_fixed_t fy) {
static void sync_lock_notify(void) {
static void constraint_describe(const struct constraint *k, char *out, size_t size) {
static void constraint_origin(const struct constraint *k, int *x, int *y) {
static void confine_clamp(const struct constraint *k, double *x, double *y) {
static void constraint_send_state(struct constraint *k, int on) {
static void constraint_end(struct constraint *k, int tell_client, const char *why) {
static void constraint_activate(struct constraint *k) {
static void constraints_focus_entered(struct wl_resource *target, struct wl_client *client) {
static void constraint_resource_destroy(struct wl_resource *r) {
static void constraint_create(struct wl_client *c, struct wl_resource *r, uint32_t id,
static void pointer_input(double x, double y, int relative, uint32_t button, int pressed) {
static void pointer_event(double x, double y, uint32_t button, int pressed) {
static int update_modifiers(uint32_t evdev, int pressed) {
static void key_event(uint32_t evdev, int pressed) {
HEADS
run pointer_lock "$tests/pointer_lock_test.c"

echo "compositor-test: 모두 통과"
