/* 포인터 잠금(compositor.c)의 시험 (F-188). 데스크탑의 KWin 은 오른쪽 Ctrl 이 눌릴 때마다 출력마다 포인터 잠금을 청한다. 그것이 걸리면
 * 자리(motion)가 끊겨 보이는 커서와 눌리는 자리가 어긋난다. KWin 의 청은 걸리지 않고 자리가 계속 가야 하고, 다른 프로그램의 잠금은
 * 그대로 걸려야 한다. 오른쪽 Ctrl 은 오른쪽 Ctrl(97) 로 간다.
 * 함수는 compositor-test.sh 가 compositor.c 에서 잘라 온다. Wayland 는 여기 쓰는 것만 있는 가짜이고, 보낸 사건을 센다. */
#include <assert.h>
#include <stdarg.h>
#include <stdatomic.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/* ---- 가짜 Wayland ---- */
struct wl_list { struct wl_list *prev, *next; };
static void wl_list_init(struct wl_list *l) { l->prev = l->next = l; }
static void wl_list_insert(struct wl_list *l, struct wl_list *e) { e->prev = l; e->next = l->next; l->next->prev = e; l->next = e; }
static void wl_list_remove(struct wl_list *e) { e->prev->next = e->next; e->next->prev = e->prev; }
#define LIST_AT(pos, node, member) ((__typeof__(pos))(void *)((char *)(node) - offsetof(__typeof__(*(pos)), member)))
#define wl_list_for_each(pos, head, member) \
    for (pos = LIST_AT(pos, (head)->next, member); &pos->member != (head); pos = LIST_AT(pos, pos->member.next, member))
#define wl_list_for_each_reverse(pos, head, member) \
    for (pos = LIST_AT(pos, (head)->prev, member); &pos->member != (head); pos = LIST_AT(pos, pos->member.prev, member))

struct wl_client { const char *name; };
struct wl_interface { int id; };
struct wl_resource {
    struct wl_client *client;
    void *data;
    void (*destroy)(struct wl_resource *r);
};
typedef int32_t wl_fixed_t;
static wl_fixed_t wl_fixed_from_double(double d) { return (wl_fixed_t)(d * 256); }
static struct wl_client *wl_resource_get_client(struct wl_resource *r) { return r->client; }
static void *wl_resource_get_user_data(struct wl_resource *r) { return r->data; }
static int wl_resource_get_version(struct wl_resource *r) { return 9; }
static struct wl_resource *g_made; /* 마지막에 만든 잠금·가두기 */
static struct wl_resource *wl_resource_create(struct wl_client *c, const struct wl_interface *i, int version, uint32_t id) {
    g_made = calloc(1, sizeof(*g_made));
    g_made->client = c;
    return g_made;
}
static void wl_resource_set_implementation(struct wl_resource *r, const void *impl, void *data, void (*destroy)(struct wl_resource *)) {
    r->data = data; r->destroy = destroy;
}
static void wl_resource_destroy(struct wl_resource *r) { if (r->destroy) r->destroy(r); free(r); }
static int n_errors;
static void wl_resource_post_error(struct wl_resource *r, uint32_t code, const char *fmt, ...) { n_errors++; }
static void wl_client_post_no_memory(struct wl_client *c) { abort(); }
static void *g_display;
static uint32_t wl_display_next_serial(void *d) { static uint32_t serial; return ++serial; }
static void wl_display_flush_clients(void *d) { }

enum { WL_POINTER_BUTTON_STATE_RELEASED, WL_POINTER_BUTTON_STATE_PRESSED };
enum { WL_KEYBOARD_KEY_STATE_RELEASED, WL_KEYBOARD_KEY_STATE_PRESSED };
enum { WL_POINTER_FRAME_SINCE_VERSION = 5 };
enum { ZWP_POINTER_CONSTRAINTS_V1_ERROR_ALREADY_CONSTRAINED = 1 };
enum { ZWP_POINTER_CONSTRAINTS_V1_LIFETIME_ONESHOT = 1, ZWP_POINTER_CONSTRAINTS_V1_LIFETIME_PERSISTENT = 2 };
static const struct wl_interface zwp_locked_pointer_v1_interface, zwp_confined_pointer_v1_interface;
static const int locked_pointer_impl, confined_pointer_impl;

/* ---- 프로그램이 받은 것 ---- */
static int n_motion, n_relative, n_locked, n_unlocked, n_confined, n_buttons;
static double at_x, at_y; /* 마지막 자리 */
static struct wl_resource *at_surface;
static uint32_t key_code, key_mods;
static int key_pressed;
static void wl_pointer_send_enter(struct wl_resource *p, uint32_t serial, struct wl_resource *s, wl_fixed_t x, wl_fixed_t y) {
    at_surface = s; at_x = x / 256.0; at_y = y / 256.0;
}
static void wl_pointer_send_leave(struct wl_resource *p, uint32_t serial, struct wl_resource *s) { }
static void wl_pointer_send_motion(struct wl_resource *p, uint32_t t, wl_fixed_t x, wl_fixed_t y) { n_motion++; at_x = x / 256.0; at_y = y / 256.0; }
static void wl_pointer_send_button(struct wl_resource *p, uint32_t serial, uint32_t t, uint32_t b, uint32_t state) { n_buttons++; }
static void wl_pointer_send_frame(struct wl_resource *p) { }
static void wl_keyboard_send_enter(struct wl_resource *k, uint32_t serial, struct wl_resource *s, void *keys) { }
static void wl_keyboard_send_leave(struct wl_resource *k, uint32_t serial, struct wl_resource *s) { }
static void wl_keyboard_send_key(struct wl_resource *k, uint32_t serial, uint32_t t, uint32_t key, uint32_t state) { key_code = key; key_pressed = (int)state; }
static void wl_keyboard_send_modifiers(struct wl_resource *k, uint32_t serial, uint32_t down, uint32_t latched, uint32_t locked, uint32_t group) { key_mods = down; }
static void zwp_locked_pointer_v1_send_locked(struct wl_resource *r) { n_locked++; }
static void zwp_locked_pointer_v1_send_unlocked(struct wl_resource *r) { n_unlocked++; }
static void zwp_confined_pointer_v1_send_confined(struct wl_resource *r) { n_confined++; }
static void zwp_confined_pointer_v1_send_unconfined(struct wl_resource *r) { }
/* 상대 이동을 받겠다고 한 프로그램은 게임뿐이다. 중첩 KWin 은 잠금이 걸린 뒤에야 만든다 */
static struct wl_client *g_wants_relative;
static int send_relative_motion(struct wl_client *c, double dx, double dy) {
    if (c != g_wants_relative || (dx == 0 && dy == 0)) return 0;
    n_relative++;
    return 1;
}

/* ---- 컴포지터의 나머지 ---- */
struct surface {
    struct wl_resource *resource;
    struct wl_list toplevel_link;
    int placed, x, y, w, h, mapped;
    void *xdg_popup;
    int popup_grab;
};
struct seat_pointer { struct wl_resource *ptr; struct wl_resource *focus; };
struct seat_keyboard { struct wl_resource *kb; struct wl_resource *focus; };
static struct seat_pointer g_ptrs[4];
static struct seat_keyboard g_kbs[4];
static int g_nptrs, g_nkbs;
static uint32_t g_mods_depressed, g_mods_locked, g_mod_keys_held;
static uint8_t g_keys_down[0x300 / 8];
#define for_each_pointer_of(client, sp) \
    for (int _i = 0; _i < g_nptrs; _i++) if (((sp) = &g_ptrs[_i]), wl_resource_get_client((sp)->ptr) == (client))
#define for_each_keyboard_of(client, sk) \
    for (int _i = 0; _i < g_nkbs; _i++) if (((sk) = &g_kbs[_i]), wl_resource_get_client((sk)->kb) == (client))
static struct seat_pointer *pointer_for(struct wl_client *c) { struct seat_pointer *sp; for_each_pointer_of(c, sp) return sp; return NULL; }
static struct seat_keyboard *keyboard_for(struct wl_client *c) { struct seat_keyboard *sk; for_each_keyboard_of(c, sk) return sk; return NULL; }

static struct wl_list g_toplevels;
static struct surface *g_desktop, *g_grab, *g_grab_hit, *g_key_target, *g_ime_click, *g_phone_surface, *g_front;
static struct { int on; double x, y; } g_phone_ptr;
static int g_phone_force_motion;
static struct wl_list g_constraints;
static struct constraint *g_active_constraint;
static double g_ptr_x, g_ptr_y, g_raw_x, g_raw_y;
static int g_ptr_known, g_raw_valid;
static atomic_int g_cursor_composite;
static int app_locked = -1; /* 앱이 들은 잠금 상태 */
static void droiddeck_on_pointer_lock(int locked, int x, int y) { app_locked = locked; }
static void droiddeck_log(const char *tag, const char *fmt, ...) { }
static const char *client_name(struct wl_client *c) { return c->name; }
static void describe(struct surface *s, char *out, size_t size) { snprintf(out, size, "window"); }
static void surface_size(struct surface *s, int *w, int *h) { *w = s->w; *h = s->h; }
static void scene_size(int *w, int *h) { *w = 1920; *h = 1080; }
static struct surface *toplevel_at(double x, double y) { return g_front; }
static struct surface *pocketop_hit(struct surface *s, int x, int y, double px, double py, int depth) { return s; }
static void pocketop_origin(struct surface *s, int *x, int *y) { *x = s->x; *y = s->y; }
static int pocketop_behind(const struct surface *s) { return 0; }
static int pocketop_any_grab_popup(void) { return 0; }
static void pocketop_dismiss_popups(void) { }
static int pocketop_phone_active(void) { return g_phone_surface != NULL; }
static void publish_query_state(void) { }
static void schedule_render(void) { }
static void droiddeck_text_input_refocus(void) { }
static struct wl_resource *droiddeck_ime_target(void) { return NULL; }
static uint32_t now_ms(void) { return 1; }
static int64_t now_ns(void) { return 1; }
enum { PACE_RECORD_POINTER };
static int pace_record_on(void) { return 0; }
static void pace_record_add(int kind, int a, int64_t t, int b, int c, void *d, int e) { }
static void constraints_focus_entered(struct wl_resource *target, struct wl_client *client);
static void keyboard_focus(struct wl_resource *target) {
    struct seat_keyboard *sk;
    for_each_keyboard_of(target->client, sk) sk->focus = target;
}

#include "pointer_lock.inc"

/* ---- 시험 ---- */
#define KEY_LEFTCTRL 29
#define KEY_RIGHTCTRL 97
#define BTN_LEFT 0x110
#define ONESHOT ZWP_POINTER_CONSTRAINTS_V1_LIFETIME_ONESHOT

struct program {
    struct wl_client client;
    struct wl_resource manager, pointer, keyboard;
    struct wl_resource window[2];
    struct surface surface[2];
};
static void open_program(struct program *p, const char *name, int windows) {
    memset(p, 0, sizeof(*p));
    p->client.name = name;
    p->manager.client = p->pointer.client = p->keyboard.client = &p->client;
    for (int i = 0; i < windows; i++) {
        p->window[i] = (struct wl_resource){.client = &p->client, .data = &p->surface[i]};
        p->surface[i] = (struct surface){.resource = &p->window[i], .w = 1920, .h = 1080, .mapped = 1};
    }
    wl_list_insert(&g_toplevels, &p->surface[0].toplevel_link);
    g_ptrs[g_nptrs++].ptr = &p->pointer;
    g_kbs[g_nkbs++].kb = &p->keyboard;
    g_front = g_key_target = &p->surface[0];
}
static void reset(void) {
    assert(!g_active_constraint && g_constraints.next == &g_constraints); /* 앞 시험이 남긴 것이 없다 */
    wl_list_init(&g_toplevels);
    memset(g_ptrs, 0, sizeof(g_ptrs)); memset(g_kbs, 0, sizeof(g_kbs));
    g_nptrs = g_nkbs = 0;
    g_grab = g_grab_hit = g_ime_click = g_phone_surface = NULL;
    g_phone_ptr.on = 0;
    g_wants_relative = NULL;
    g_ptr_known = g_raw_valid = 0;
    n_motion = n_relative = n_locked = n_unlocked = n_confined = n_buttons = n_errors = 0;
    app_locked = -1;
}
static struct wl_resource *ask(struct program *p, int window, int is_lock) {
    constraint_create(&p->client, &p->manager, 1, &p->window[window], &p->pointer, NULL, ONESHOT, is_lock);
    return g_made;
}

/* KWin 의 togglePointerLock: 오른쪽 Ctrl 의 홀수째 누름에 출력마다 잠금을 청하고 짝수째에 거둔다 (wayland_backend.cpp 6.6.4) */
struct kwin { struct program p; int outputs; struct wl_resource *lock[2]; };
static void right_ctrl(struct kwin *k) {
    key_event(KEY_RIGHTCTRL, 1);
    assert(key_code == KEY_RIGHTCTRL && key_pressed && key_mods == 0x4); /* 왼쪽(29)으로 바뀌지 않는다 */
    for (int i = 0; i < k->outputs; i++) {
        if (k->lock[i]) { wl_resource_destroy(k->lock[i]); k->lock[i] = NULL; }
        else k->lock[i] = ask(&k->p, i, 1);
    }
    key_event(KEY_RIGHTCTRL, 0);
    assert(key_code == KEY_RIGHTCTRL && !key_pressed && key_mods == 0);
}

static void desktop_keeps_position(int outputs) {
    struct kwin k = {.outputs = outputs};
    reset();
    open_program(&k.p, "kwin_wayland", outputs);
    if (outputs == 2) g_phone_surface = &k.p.surface[1];
    pointer_event(100, 100, 0, 0);
    for (int press = 1; press <= 4; press++) {
        right_ctrl(&k);
        const int before = n_motion;
        pointer_event(300 + press, 200, 0, 0);
        assert(n_motion == before + 1 && at_x == 300 + press && at_y == 200); /* 자리가 그대로 간다 */
        assert(g_ptr_x == 300 + press && g_ptr_y == 200);
        assert(at_surface == &k.p.window[0]); /* 둘째 출력의 청이 포인터를 폰의 창으로 옮기지 않는다 */
        pointer_event(300 + press, 200, BTN_LEFT, 1);
        pointer_event(300 + press, 200, BTN_LEFT, 0);
        assert(at_x == 300 + press && n_buttons == press * 2);
        if (outputs == 2) { /* 폰 출력으로 넘어가도 그 자리로 간다 */
            g_phone_ptr.on = 1; g_phone_ptr.x = 10 + press; g_phone_ptr.y = 20; g_phone_force_motion = 1;
            pointer_input(0, 0, 1, 0, 0);
            assert(at_surface == &k.p.window[1] && at_x == 10 + press && at_y == 20);
            pointer_event(300 + press, 200, 0, 0);
            assert(at_surface == &k.p.window[0] && at_x == 300 + press);
        }
    }
    assert(!n_locked && !n_unlocked && !n_errors && app_locked != 1);
}

/* 데스크탑을 거치지 않는 게임(이 컴포지터에 바로 붙은 것)은 지금처럼 잠긴다: 자리가 멈추고 상대 이동만 간다 */
static void others_still_lock(void) {
    struct program game;
    reset();
    open_program(&game, "game.exe", 1);
    g_wants_relative = &game.client;
    pointer_event(100, 100, 0, 0);
    struct wl_resource *lock = ask(&game, 0, 1);
    assert(n_locked == 1 && app_locked == 1);
    const int before = n_motion;
    n_relative = 0;
    pointer_event(130, 100, 0, 0);
    assert(n_motion == before && n_relative == 1 && g_ptr_x == 100);
    wl_resource_destroy(lock);
    assert(app_locked == 0);

    struct wl_resource *confine = ask(&game, 0, 0);
    assert(n_confined == 1);
    wl_resource_destroy(confine);
}

int main(void) {
    wl_list_init(&g_constraints);
    desktop_keeps_position(1);
    desktop_keeps_position(2);
    others_still_lock();
    puts("pointer_lock: ok");
    return 0;
}
