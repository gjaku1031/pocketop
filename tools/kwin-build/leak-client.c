/* 전체 화면 프로그램 자리: 버퍼 세 장을 돌려쓰고, KWin 이 돌려주지 않아 그릴 곳이 없어지면 멈춘 것으로 친다 (leak-test.sh).
 * KWin 이 직접 넘기는 것은 dma-buf 뿐이라 가상 머신의 vgem 에서 gbm 으로 만든다. 색 꼴이 XBGR8888 인 것은 KWin 이
 * 제 화면에 쓰는 버퍼와 가리려는 것이다: 안쪽 KWin 이 이 꼴의 버퍼를 바깥에 내보였으면 직접 넘긴 것이다.
 * 누수는 커서가 나타난 바로 뒤, 프로그램이 다음 장면을 내기 전에 KWin 이 한 장면을 더 그릴 때 생긴다 (F-181). 그래서 BLINK 장면마다 커서를
 * 숨겼다 보였다 하고 그 뒤에는 REST_MS 만큼 쉰다: 화면보다 느리게 그리는 프로그램이 늘 하는 일이다.
 * usage: leak-client <장면 수>    끝에 'committed=.. leaked=.. stuck=yes|no' 한 줄. leaked 는 그리기를 멈추고 기다려도 돌아오지 않은 버퍼의 수
 *        (보이고 있는 마지막 한 장은 빼고 센다). 버퍼가 다 없어져 더 그리지 못하면 stuck */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <gbm.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <time.h>
#include <unistd.h>
#include <wayland-client.h>
#include "linux-dmabuf-v1.h"
#include "xdg-shell.h"

enum { BUFFERS = 3, BLINK = 4, REST_MS = 2000, SETTLE_MS = 5000, STUCK_MS = 10000, FRAME_MS = 90000 };
static struct wl_compositor *compositor;
static struct xdg_wm_base *shell;
static struct wl_shm *shm;
static struct wl_seat *seat;
static struct wl_surface *cursor;
static struct wl_pointer *pointer;
static uint32_t entered;
static struct zwp_linux_dmabuf_v1 *dmabuf;
static struct wl_buffer *buffers[BUFFERS];
static int busy[BUFFERS], width, height, configured, drawn;

static void die(const char *what) { fprintf(stderr, "leak-client: %s: %s\n", what, strerror(errno)); exit(2); }

static void released(void *slot, struct wl_buffer *b) { *(int *)slot = 0; }
static const struct wl_buffer_listener buffer_listener = { released };

static void ping(void *d, struct xdg_wm_base *s, uint32_t serial) { xdg_wm_base_pong(s, serial); }
static const struct xdg_wm_base_listener shell_listener = { ping };

static void surface_configure(void *d, struct xdg_surface *s, uint32_t serial) { xdg_surface_ack_configure(s, serial); configured = 1; }
static const struct xdg_surface_listener surface_listener = { surface_configure };

static void top_configure(void *d, struct xdg_toplevel *t, int32_t w, int32_t h, struct wl_array *states) { if (w > 0 && h > 0) { width = w; height = h; } }
static void top_close(void *d, struct xdg_toplevel *t) { exit(0); }
static void top_bounds(void *d, struct xdg_toplevel *t, int32_t w, int32_t h) { }
static void top_caps(void *d, struct xdg_toplevel *t, struct wl_array *caps) { }
static const struct xdg_toplevel_listener top_listener = { top_configure, top_close, top_bounds, top_caps };

static void frame_done(void *d, struct wl_callback *c, uint32_t time) { wl_callback_destroy(c); drawn = 1; }
static const struct wl_callback_listener frame_listener = { frame_done };

/* 커서를 준다: 가상 머신에는 커서 그림 꾸러미가 없고, 누수는 커서가 바뀌는 장면에서 생긴다 */
static void enter(void *d, struct wl_pointer *p, uint32_t serial, struct wl_surface *s, wl_fixed_t x, wl_fixed_t y) { entered = serial; wl_pointer_set_cursor(p, serial, cursor, 0, 0); }
static void leave(void *d, struct wl_pointer *p, uint32_t serial, struct wl_surface *s) { }
static void motion(void *d, struct wl_pointer *p, uint32_t time, wl_fixed_t x, wl_fixed_t y) { }
static void button(void *d, struct wl_pointer *p, uint32_t serial, uint32_t time, uint32_t b, uint32_t state) { }
static void axis(void *d, struct wl_pointer *p, uint32_t time, uint32_t a, wl_fixed_t v) { }
static const struct wl_pointer_listener pointer_listener = { enter, leave, motion, button, axis };

static void make_cursor(void) {
    enum { SIDE = 24, BYTES = SIDE * SIDE * 4 };
    int fd = memfd_create("cursor", 0);
    if (fd < 0 || ftruncate(fd, BYTES)) die("커서를 만들지 못함");
    void *px = mmap(NULL, BYTES, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (px == MAP_FAILED) die("커서를 만들지 못함");
    memset(px, 0xff, BYTES);
    cursor = wl_compositor_create_surface(compositor);
    wl_surface_attach(cursor, wl_shm_pool_create_buffer(wl_shm_create_pool(shm, fd, BYTES), 0, SIDE, SIDE, SIDE * 4, WL_SHM_FORMAT_ARGB8888), 0, 0);
    wl_surface_damage_buffer(cursor, 0, 0, SIDE, SIDE);
    wl_surface_commit(cursor);
    pointer = wl_seat_get_pointer(seat);
    wl_pointer_add_listener(pointer, &pointer_listener, NULL);
}

static void global(void *d, struct wl_registry *r, uint32_t name, const char *iface, uint32_t version) {
    if (!strcmp(iface, wl_compositor_interface.name)) compositor = wl_registry_bind(r, name, &wl_compositor_interface, 4);
    else if (!strcmp(iface, xdg_wm_base_interface.name)) shell = wl_registry_bind(r, name, &xdg_wm_base_interface, 1);
    else if (!strcmp(iface, wl_shm_interface.name)) shm = wl_registry_bind(r, name, &wl_shm_interface, 1);
    else if (!strcmp(iface, wl_seat_interface.name)) seat = wl_registry_bind(r, name, &wl_seat_interface, 1);
    else if (!strcmp(iface, zwp_linux_dmabuf_v1_interface.name)) dmabuf = wl_registry_bind(r, name, &zwp_linux_dmabuf_v1_interface, 3);
}
static void global_remove(void *d, struct wl_registry *r, uint32_t name) { }
static const struct wl_registry_listener registry_listener = { global, global_remove };

static long now_ms(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1000L + t.tv_nsec / 1000000; }

/* 빈 버퍼의 번호. 지난 장면이 나간 뒤로 STUCK_MS 동안 빈 버퍼가 없으면 -1.
 * 장면이 나가기까지는 오래 기다린다: 가상 머신에서는 바깥 KWin 의 첫 장면이 10초쯤 걸리고, 그것은 누수가 아니다 */
static int free_buffer(struct wl_display *dpy) {
    int seen = drawn;
    long end = now_ms() + (seen ? STUCK_MS : FRAME_MS);
    for (;;) {
        if (wl_display_dispatch_pending(dpy) < 0) die("KWin 과 끊김");
        if (drawn && !seen) { seen = 1; end = now_ms() + STUCK_MS; }
        for (int i = 0; drawn && i < BUFFERS; i++) if (!busy[i]) return i;
        long left = end - now_ms();
        if (left <= 0 && seen) return -1;
        if (left <= 0) { errno = ETIMEDOUT; die("장면이 나가지 않음"); }
        wl_display_flush(dpy);
        struct pollfd p = { wl_display_get_fd(dpy), POLLIN, 0 };
        if (poll(&p, 1, left) > 0 && wl_display_dispatch(dpy) < 0) die("KWin 과 끊김");
    }
}

int main(int argc, char **argv) {
    int frames = argc > 1 ? atoi(argv[1]) : 60, committed = 0, stuck = 0, shown = 1;
    struct wl_display *dpy = wl_display_connect(NULL);
    if (!dpy) die("KWin 에 붙지 못함");
    struct wl_registry *reg = wl_display_get_registry(dpy);
    wl_registry_add_listener(reg, &registry_listener, NULL);
    wl_display_roundtrip(dpy);
    if (!compositor || !shell || !dmabuf || !shm || !seat) die("KWin 에 있어야 할 것이 없음");
    xdg_wm_base_add_listener(shell, &shell_listener, NULL);
    make_cursor();
    struct wl_surface *surface = wl_compositor_create_surface(compositor);
    struct xdg_surface *xs = xdg_wm_base_get_xdg_surface(shell, surface);
    xdg_surface_add_listener(xs, &surface_listener, NULL);
    struct xdg_toplevel *top = xdg_surface_get_toplevel(xs);
    xdg_toplevel_add_listener(top, &top_listener, NULL);
    xdg_toplevel_set_app_id(top, "leak-client");
    xdg_toplevel_set_fullscreen(top, NULL);
    wl_surface_commit(surface);
    while (!configured || !width) if (wl_display_dispatch(dpy) < 0) die("KWin 과 끊김");

    int fd = open("/dev/dri/renderD128", O_RDWR | O_CLOEXEC);
    struct gbm_device *gbm = fd < 0 ? NULL : gbm_create_device(fd);
    if (!gbm) die("GPU 장치를 열지 못함");
    for (int i = 0; i < BUFFERS; i++) {
        struct gbm_bo *bo = gbm_bo_create(gbm, width, height, GBM_FORMAT_XBGR8888, GBM_BO_USE_RENDERING | GBM_BO_USE_LINEAR);
        if (!bo) die("버퍼를 만들지 못함");
        struct zwp_linux_buffer_params_v1 *p = zwp_linux_dmabuf_v1_create_params(dmabuf);
        zwp_linux_buffer_params_v1_add(p, gbm_bo_get_fd(bo), 0, 0, gbm_bo_get_stride(bo), 0, 0);   /* 0 = DRM_FORMAT_MOD_LINEAR */
        buffers[i] = zwp_linux_buffer_params_v1_create_immed(p, width, height, GBM_FORMAT_XBGR8888, 0);
        wl_buffer_add_listener(buffers[i], &buffer_listener, &busy[i]);
    }
    struct wl_region *all = wl_compositor_create_region(compositor);
    wl_region_add(all, 0, 0, width, height);
    wl_surface_set_opaque_region(surface, all);

    for (drawn = 1; committed < frames; committed++) {
        int i = free_buffer(dpy);
        if (i < 0) { stuck = 1; break; }
        busy[i] = 1; drawn = 0;
        int turn = entered && committed % BLINK == 0;
        if (turn) wl_pointer_set_cursor(pointer, entered, (shown = !shown) ? cursor : NULL, 0, 0);
        wl_callback_add_listener(wl_surface_frame(surface), &frame_listener, NULL);
        wl_surface_attach(surface, buffers[i], 0, 0);
        wl_surface_damage_buffer(surface, 0, 0, width, height);
        wl_surface_commit(surface);
        if (turn) { wl_display_flush(dpy); usleep(REST_MS * 1000); }
    }
    /* 도는 것이 다 돌아올 때까지 기다린다 */
    for (long left, end = now_ms() + SETTLE_MS; (left = end - now_ms()) > 0;) {
        struct pollfd p = { wl_display_get_fd(dpy), POLLIN, 0 };
        wl_display_flush(dpy);
        if (poll(&p, 1, left) > 0 && wl_display_dispatch(dpy) < 0) die("KWin 과 끊김");
    }
    int held = busy[0] + busy[1] + busy[2];
    printf("size=%dx%d committed=%d leaked=%d stuck=%s\n", width, height, committed, held > 1 ? held - 1 : 0, stuck ? "yes" : "no");
    return 0;
}
