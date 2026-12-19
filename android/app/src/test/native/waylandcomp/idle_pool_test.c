/* 컴포지터 sc_layer.c 의 free_idle_pools 시험 (DroidDeck ff3b746e6, #3810 을 옮긴 것). 상류에는 이 함수의 시험이 없어
 * 우리가 썼다. 10초 넘게 올리지 않았고, 화면에 없고(cur_slot 아님, busy 아님), release fence 가 신호된 버퍼만 놓고,
 * 놓은 자리를 빈 자리(release_fd -1)로 돌리며, 1초에 한 번만 살피는지 본다. */
#include <assert.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>

#define POOL_MAX 8
#define SC_LAYER_COUNT 2
typedef struct AHardwareBuffer AHardwareBuffer;
struct vkp_image { int id; };
struct AHardwareBuffer { int id; };
#include "slot.inc"
struct layer { const char *name; int cur_slot; struct slot slots[POOL_MAX]; };

static struct layer g_layers[SC_LAYER_COUNT] = {{.name = "game", .cur_slot = -1}, {.name = "overlay", .cur_slot = -1}};
static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static int64_t g_now;
static int released, destroyed, closed, lines, signalled_fd = 100;
static char g_line[256];
static int64_t now_ns(void) { return g_now; }
static int fence_signalled(int fd) { return fd == signalled_fd; }
static void vkp_image_destroy(struct vkp_image *img) { destroyed++; }
static void AHardwareBuffer_release(AHardwareBuffer *b) { released++; }
static int fake_close(int fd) { closed++; return 0; }
#define close fake_close
static void droiddeck_log(const char *tag, const char *fmt, ...) __attribute__((format(printf, 2, 3)));
#include <stdarg.h>
static void droiddeck_log(const char *tag, const char *fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(g_line, sizeof(g_line), fmt, ap);
    va_end(ap);
    lines++;
}

#include "free_idle_pools.inc"

static struct AHardwareBuffer bufs[POOL_MAX];
static struct vkp_image imgs[POOL_MAX];
static void fill(struct slot *s, int i, int64_t used, int busy, int fd) {
    memset(s, 0, sizeof(*s));
    s->ahb = &bufs[i]; s->img = &imgs[i]; s->w = 1024; s->h = 1024; s->used_ns = used; s->busy = busy; s->release_fd = fd;
}

int main(void) {
    const int64_t S = 1000000000LL;
    struct layer *game = &g_layers[0];
    for (int j = 0; j < POOL_MAX; j++) game->slots[j].release_fd = -1;
    g_now = 100 * S;
    fill(&game->slots[0], 0, 80 * S, 0, -1);        /* 20초 쉼, fence 없음: 놓는다 */
    fill(&game->slots[1], 1, 80 * S, 0, 100);       /* 20초 쉼, fence 신호됨: 놓는다 (fd 를 닫는다) */
    fill(&game->slots[2], 2, 80 * S, 0, 101);       /* fence 가 아직: 둔다 */
    fill(&game->slots[3], 3, 95 * S, 0, -1);        /* 5초만 쉼: 둔다 */
    fill(&game->slots[4], 4, 10 * S, 1, -1);        /* 화면이 쥐고 있음(busy): 둔다 */
    fill(&game->slots[5], 5, 10 * S, 0, -1);        /* 지금 보이는 것(cur_slot): 둔다 */
    game->cur_slot = 5;

    free_idle_pools();
    assert(released == 2 && destroyed == 2 && closed == 1 && lines == 1);
    assert(!game->slots[0].ahb && game->slots[0].release_fd == -1 && game->slots[0].used_ns == 0);
    assert(!game->slots[1].ahb && game->slots[1].release_fd == -1);
    for (int j = 2; j <= 5; j++) assert(game->slots[j].ahb == &bufs[j]);
    assert(game->slots[2].release_fd == 101);
    assert(!strcmp(g_line, "game: 2 pool buffers unused for 10 s freed (about 8 MiB), 4 kept"));

    /* 1초 안에는 다시 살피지 않는다 */
    fill(&game->slots[3], 3, 0, 0, -1);
    g_now += S / 2;
    free_idle_pools();
    assert(released == 2 && lines == 1);
    /* 1초가 지나면 살핀다 */
    g_now += S;
    free_idle_pools();
    assert(released == 3 && lines == 2 && !game->slots[3].ahb);
    assert(!strcmp(g_line, "game: 1 pool buffer unused for 10 s freed (about 4 MiB), 3 kept"));
    puts("idle_pool: ok");
    return 0;
}
