/* 폰 출력(compositor.c)의 시험: 폰 창의 나무에서 그림 고르기, 못 올리는 까닭, 답(presentation)과 다시 올리기.
 * 함수는 compositor-test.sh 가 compositor.c 에서 잘라 온다. 표면은 여기 쓰는 칸만 있는 가짜다. */
#include <assert.h>
#include <stdarg.h>
#include <stdatomic.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

struct wl_list { struct wl_list *prev, *next; };
static void wl_list_init(struct wl_list *l) { l->prev = l->next = l; }
static void wl_list_insert(struct wl_list *l, struct wl_list *e) { e->prev = l; e->next = l->next; l->next->prev = e; l->next = e; }
#define wl_list_for_each(pos, head, member) \
    for (pos = (void *)((char *)(head)->next - offsetof(struct surface, member)); &pos->member != (head); \
         pos = (void *)((char *)pos->member.next - offsetof(struct surface, member)))

struct vkp_image { int id; };
struct dmabuf_buffer { struct vkp_image *img; int ahb; uint64_t modifier; };
struct surface {
    struct dmabuf_buffer *dmabuf_buf;
    struct vkp_image *shm_img;
    int has_content, black_fill, buf_w, buf_h, src_set, mapped;
    float src[4];
    struct surface *parent;
    struct wl_list children, child_link;
    int feedback, frames; /* 여기서는 기다리는 답의 수 */
};

enum sc_phone_result { SC_PHONE_SHOWN = 0, SC_PHONE_BUSY = 1, SC_PHONE_FAILED = -1 };
static struct surface *g_phone_surface;
static int g_phone_dirty;
static struct { unsigned presented; } g_pace;
static void *g_display;
#include "phone_state.inc"
static _Atomic int g_phone_state;

/* 가짜 레이어와 알림 */
static int f_window = 1, f_layers = 1, f_shown, f_zero_copy = SC_PHONE_SHOWN, f_copy = SC_PHONE_SHOWN;
static int n_zero_copy, n_copy, n_presented, n_discarded, n_frames, n_logs, last_src[4];
static char last_log[512];
static int sc_layer_phone_take_window(void) { if (!f_window) f_shown = 0; return f_window; }
static int sc_layer_available(void) { return f_layers; }
static int sc_layer_phone_shown(void) { return f_shown; }
static int ahb_swapchain_has_ahb(const struct dmabuf_buffer *b) { return b->ahb; }
static int ahb_swapchain_present_phone(struct dmabuf_buffer *b, const int src[4], int can_copy) {
    assert(b->ahb && can_copy == (b->img != NULL));
    n_zero_copy++; memcpy(last_src, src, sizeof(last_src));
    if (f_zero_copy == SC_PHONE_SHOWN) f_shown = 1;
    return f_zero_copy;
}
static int sc_layer_present_phone(struct vkp_image *img, const int src[4]) {
    assert(img);
    n_copy++; memcpy(last_src, src, sizeof(last_src));
    if (f_copy == SC_PHONE_SHOWN) f_shown = 1;
    return f_copy;
}
static const char *vkp_modifier_name(uint64_t m) { return m ? "UBWC" : "linear"; }
static void droiddeck_log(const char *tag, const char *fmt, ...) {
    va_list ap;
    (void)tag;
    va_start(ap, fmt); vsnprintf(last_log, sizeof(last_log), fmt, ap); va_end(ap);
    n_logs++;
}
static int64_t now_ns(void) { return 1; }
static int64_t presented_ns(int64_t t) { return t; }
static void feedback_present_all(int *list, int64_t t) { (void)t; n_presented += *list; g_pace.presented += (unsigned)*list; *list = 0; }
static unsigned feedback_discard_all(int *list) { unsigned n = (unsigned)*list; n_discarded += *list; *list = 0; return n; }
static void fire_frames(int *list) { n_frames += *list; *list = 0; }
static void wl_display_flush_clients(void *d) { (void)d; }

#include "on_phone.inc"
#include "phone_picture.inc"
#include "phone_present.inc"
#include "phone_answer.inc"
#include "phone_tick.inc"

static void child_of(struct surface *s, struct surface *parent) {
    s->parent = parent;
    wl_list_init(&s->children);
    if (parent) wl_list_insert(&parent->children, &s->child_link);
}
static void clear_counts(void) { n_zero_copy = n_copy = n_presented = n_discarded = n_frames = n_logs = 0; }

int main(void) {
    struct vkp_image pixel = {1}, picture = {2};
    struct dmabuf_buffer buf = {.img = &picture, .ahb = 1};
    /* KWin 6.6 의 모양: 창에는 검은 점 하나, 진짜 그림은 하위 표면에 */
    struct surface top = {.shm_img = &pixel, .has_content = 1, .black_fill = 1, .buf_w = 1, .buf_h = 1, .mapped = 1};
    struct surface pic = {.dmabuf_buf = &buf, .has_content = 1, .buf_w = 820, .buf_h = 380};
    struct surface monitor = {.shm_img = &pixel, .has_content = 1, .buf_w = 1, .buf_h = 1};
    struct surface game = {.dmabuf_buf = &buf, .has_content = 1, .buf_w = 1920, .buf_h = 1080};
    child_of(&top, NULL); child_of(&pic, &top); child_of(&monitor, NULL); child_of(&game, &monitor);

    /* 켠 적이 없으면 어느 표면도 폰의 것이 아니고, 박자는 아무 일도 하지 않는다 */
    assert(!pocketop_on_phone(&pic) && !pocketop_on_phone(&game));
    g_phone_dirty = 1; pocketop_phone_tick();
    assert(g_phone_dirty == 1 && !n_zero_copy && !n_copy && !n_frames);

    g_phone_surface = &top;
    assert(pocketop_on_phone(&top) && pocketop_on_phone(&pic));          /* 하위 표면도 폰의 것: 게임 표면으로 뽑지 않는다 */
    assert(!pocketop_on_phone(&monitor) && !pocketop_on_phone(&game));
    assert(pocketop_phone_picture(&top, 0) == &pic);                       /* 검은 점이 아니라 그림 */

    /* 새 그림: 복사 없이 올리고, 창에 걸린 답도 '보였다'. 모니터의 통계(g_pace.presented)는 그대로 */
    top.feedback = 1; top.frames = 1; pic.frames = 1; g_pace.presented = 7;
    pocketop_phone_tick();
    assert(n_zero_copy == 1 && !n_copy && atomic_load(&g_phone_state) == PHONE_SHOWN && !g_phone_dirty);
    assert(n_presented == 1 && !n_discarded && n_frames == 2 && g_pace.presented == 7);
    assert(last_src[0] == 0 && last_src[2] == 820 && last_src[3] == 380);
    pocketop_phone_tick();
    assert(n_zero_copy == 1);                                              /* 새 그림이 없으면 다시 올리지 않는다 */

    /* 모니터의 창이 바뀌어 레이어가 물러나면 새 그림을 기다리지 않고 다시 올린다 */
    f_shown = 0; pocketop_phone_tick();
    assert(n_zero_copy == 2 && f_shown);

    /* 폰 화면이 꺼졌다: 답은 '버렸다' 로 하고(안 하면 KWin 이 멈춘다) 기다림 */
    clear_counts(); f_window = 0; g_phone_dirty = 1; top.feedback = 1; top.frames = 1;
    pocketop_phone_tick();
    assert(!n_zero_copy && n_discarded == 1 && !n_presented && n_frames == 1 && atomic_load(&g_phone_state) == PHONE_WAITING);
    f_window = 1; g_phone_dirty = 1; pocketop_phone_tick();
    assert(n_zero_copy == 1 && atomic_load(&g_phone_state) == PHONE_SHOWN && !n_logs);

    /* 복사 없는 길이 거절되면 복사로. 빈 버퍼가 없으면 다음 박자에 다시 */
    clear_counts(); f_zero_copy = SC_PHONE_FAILED; f_copy = SC_PHONE_BUSY; g_phone_dirty = 1;
    pic.src_set = 1; pic.src[0] = 10; pic.src[1] = 20; pic.src[2] = 400; pic.src[3] = 300;
    pocketop_phone_tick();
    assert(n_zero_copy == 1 && n_copy == 1 && g_phone_dirty == 1 && atomic_load(&g_phone_state) == PHONE_SHOWN);
    assert(last_src[0] == 10 && last_src[1] == 20 && last_src[2] == 400 && last_src[3] == 300);
    f_copy = SC_PHONE_SHOWN; pocketop_phone_tick();
    assert(n_copy == 2 && !g_phone_dirty);

    /* 가져오지 못한 버퍼이고 AHardwareBuffer 도 아니다: 올릴 수 없음, 까닭은 한 번만 적는다. 풀리면 다시 보인다 */
    clear_counts(); buf.img = NULL; buf.ahb = 0; pic.has_content = 0;
    for (int i = 0; i < 3; i++) { g_phone_dirty = 1; top.feedback = 1; pocketop_phone_tick(); }
    assert(atomic_load(&g_phone_state) == PHONE_FAILED && n_logs == 1 && strstr(last_log, "could not import") && n_discarded == 3);
    buf.ahb = 1; f_zero_copy = SC_PHONE_SHOWN; g_phone_dirty = 1;          /* 가져오지 못해도 AHardwareBuffer 면 올라간다 */
    pocketop_phone_tick();
    assert(atomic_load(&g_phone_state) == PHONE_SHOWN && n_logs == 2 && !n_copy);

    /* 아직 그림이 없다 (KWin 이 막 떴다): 실패가 아니라 기다림 */
    pic.dmabuf_buf = NULL; g_phone_dirty = 1; pocketop_phone_tick();
    assert(atomic_load(&g_phone_state) == PHONE_WAITING && n_logs == 2);
    puts("phone_output: ok");
    return 0;
}
