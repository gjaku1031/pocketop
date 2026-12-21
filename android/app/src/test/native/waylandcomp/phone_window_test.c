/* 폰 화면의 창(sc_layer.c) 넘겨받기 시험: 앱 스레드가 창을 아무 때나 바꾸고 놓아도 컴포지터 스레드가 만지는 창은 살아 있다.
 * 창은 참조가 0 이 되면 진짜로 free 한다: 놓은 창을 만지면 주소 검사기(ASan)가 잡는다. */
#include <assert.h>
#include <pthread.h>
#include <sched.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>

typedef struct { atomic_int refs; int w; } ANativeWindow;
static atomic_int g_alive;
static ANativeWindow *window_new(void) {
    ANativeWindow *w = calloc(1, sizeof(*w));
    atomic_store(&w->refs, 1); w->w = 1080; atomic_fetch_add(&g_alive, 1);
    return w;
}
static void ANativeWindow_acquire(ANativeWindow *w) { atomic_fetch_add(&w->refs, 1); }
static void ANativeWindow_release(ANativeWindow *w) {
    if (atomic_fetch_sub(&w->refs, 1) == 1) { atomic_fetch_sub(&g_alive, 1); free(w); }
}
static int ANativeWindow_getWidth(ANativeWindow *w) { return w->w; }

enum { SC_LAYER_PHONE = 2 };
struct layer { ANativeWindow *win; };
static struct layer g_phone_layer;
static struct layer *layer_of(int id) { assert(id == SC_LAYER_PHONE); return &g_phone_layer; }
/* 옛 창의 레이어를 물리는 동안 옛 창은 아직 살아 있어야 한다 */
static void retire_sc(struct layer *l) { if (l->win) assert(l->win->w == 1080); l->win = NULL; }

static pthread_mutex_t g_phone_win_lock = PTHREAD_MUTEX_INITIALIZER;
static ANativeWindow *g_phone_win_want;
static int g_phone_win_serial;
static ANativeWindow *g_phone_win;
static int g_phone_win_seen;
#include "phone_window_set.inc"
#include "phone_window_take.inc"

static atomic_int g_done;
static void *app_thread(void *arg) {
    (void)arg;
    for (int i = 0; i < 20000; i++) sc_layer_set_phone_window(i % 3 == 2 ? NULL : window_new());
    sc_layer_set_phone_window(NULL);
    atomic_store(&g_done, 1);
    return NULL;
}

int main(void) {
    assert(!sc_layer_phone_take_window());
    ANativeWindow *w = window_new();
    sc_layer_set_phone_window(w);
    assert(sc_layer_phone_take_window() && g_phone_win == w);
    g_phone_layer.win = w;
    sc_layer_set_phone_window(NULL);                     /* 앱이 놓았다 */
    assert(atomic_load(&g_alive) == 1 && g_phone_win->w == 1080); /* 컴포지터가 갈아탈 때까지 산다 */
    assert(!sc_layer_phone_take_window() && atomic_load(&g_alive) == 0);

    pthread_t t;
    int took = 0;
    pthread_create(&t, NULL, app_thread, NULL);
    while (!atomic_load(&g_done)) {
        if (sc_layer_phone_take_window()) { g_phone_layer.win = g_phone_win; took++; sched_yield(); assert(g_phone_win->w == 1080); }
    }
    pthread_join(t, NULL);
    assert(!sc_layer_phone_take_window() && atomic_load(&g_alive) == 0); /* 새지 않는다 */
    printf("phone_window: ok (%d)\n", took);
    return 0;
}
