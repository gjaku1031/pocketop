/* 컴포지터 wl_clipboard.c 의 읽기 시험. DroidDeck tools/tests/test_wl_clipboard.py (b328b13ac #4811) 의 프로그램을 옮겼다 (GPL-3.0).
 * 프로그램이 복사한 글을 읽는 도중 새 복사가 오면: 앞의 파이프를 닫지 않고 끝까지 읽어 버리고(쓰던 쪽이 EPIPE 를 받지 않는다),
 * 새 글만 폰에 가며, 한 번에 읽는 양·기한·화면 끝내기에서 fd 와 타이머가 남지 않는다.
 * 고친 곳: droiddeck_on_clipboard_text·clipboard_host_text 의 인자(비밀 표시), 맨 아래의 phone_secret 시험과 그것이 보는 기록(g_offer·g_offered·g_logged).
 * 가짜 Wayland 는 stub/ 의 두 헤더 (같은 파일에서 옮김) */
#define _GNU_SOURCE 1
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include "droiddeck_ext.h"
#include "wlr-data-control-unstable-v1-server-protocol.h"
static size_t g_fixture_bytes;
static ssize_t fixture_read(int fd, void *buf, size_t size) {
    if (g_fixture_bytes == 0) return read(fd, buf, size);
    size_t n = g_fixture_bytes < size ? g_fixture_bytes : size;
    memset(buf, 'B', n);
    g_fixture_bytes -= n;
    return (ssize_t)n;
}
#define read fixture_read
#include "wl_clipboard.c"
#undef read

#define CHECK(c) do { if (!(c)) { fprintf(stderr, "FAIL line %d: %s\n", __LINE__, #c); return 1; } } while (0)

const struct wl_interface wl_data_offer_interface = {"wl_data_offer"};
const struct wl_interface wl_data_source_interface = {"wl_data_source"};
const struct wl_interface wl_data_device_interface = {"wl_data_device"};
const struct wl_interface wl_data_device_manager_interface = {"wl_data_device_manager"};
const struct wl_interface zwlr_data_control_offer_v1_interface = {"zwlr_data_control_offer_v1"};
const struct wl_interface zwlr_data_control_source_v1_interface = {"zwlr_data_control_source_v1"};
const struct wl_interface zwlr_data_control_device_v1_interface = {"zwlr_data_control_device_v1"};
const struct wl_interface zwlr_data_control_manager_v1_interface = {"zwlr_data_control_manager_v1"};

struct wl_resource {
    struct wl_client *client;
    int version;
    void *user_data;
    wl_resource_destroy_func_t destroy;
};

struct wl_event_source {
    int kind;
    int fd;
    wl_event_loop_fd_func_t fd_cb;
    wl_event_loop_timer_func_t timer_cb;
    void *data;
    int active;
};

#define MAX_SOURCES 128
static struct wl_event_source g_sources[MAX_SOURCES];
static int g_active_fd_sources;
static int g_active_timer_sources;
static int g_fail_next_timer;
static int g_fail_next_timer_update;
static struct wl_listener *g_destroy_listener;
static int g_last_send_fd = -1;
static int g_cb_count;
static char g_cb_text[256];
static int g_display_stub;
static int g_loop_stub;
static int g_client_stub;

static char g_logged[8192];
void droiddeck_log(const char *tag, const char *fmt, ...) {
    (void)tag;
    size_t n = strlen(g_logged);
    va_list a;
    va_start(a, fmt);
    vsnprintf(g_logged + n, sizeof(g_logged) - n, fmt, a);
    va_end(a);
}
const char *droiddeck_client_name(struct wl_client *client) { (void)client; return "gamescope"; }

void droiddeck_on_clipboard_text(const char *utf8, int len, int secret) {
    (void)secret;
    g_cb_count++;
    size_t n = (size_t)len < sizeof(g_cb_text) - 1 ? (size_t)len : sizeof(g_cb_text) - 1;
    memcpy(g_cb_text, utf8, n);
    g_cb_text[n] = 0;
}

struct wl_event_loop *wl_display_get_event_loop(struct wl_display *d) {
    (void)d; return (struct wl_event_loop *)&g_loop_stub;
}
void wl_display_flush_clients(struct wl_display *d) { (void)d; }
void wl_display_add_destroy_listener(struct wl_display *d, struct wl_listener *l) {
    (void)d; g_destroy_listener = l;
}
struct wl_global *wl_global_create(struct wl_display *d, const struct wl_interface *i, int v,
                                   void *data, wl_global_bind_func_t b) {
    (void)d; (void)i; (void)v; (void)data; (void)b; return NULL;
}

struct wl_event_source *wl_event_loop_add_fd(struct wl_event_loop *l, int fd, uint32_t mask,
                                             wl_event_loop_fd_func_t cb, void *data) {
    (void)l; (void)mask;
    for (int i = 0; i < MAX_SOURCES; i++) {
        if (!g_sources[i].active) {
            g_sources[i] = (struct wl_event_source){ .kind = 1, .fd = fd, .fd_cb = cb, .data = data, .active = 1 };
            g_active_fd_sources++;
            return &g_sources[i];
        }
    }
    return NULL;
}

struct wl_event_source *wl_event_loop_add_timer(struct wl_event_loop *l,
                                                wl_event_loop_timer_func_t cb, void *data) {
    (void)l;
    if (g_fail_next_timer) {
        g_fail_next_timer = 0;
        return NULL;
    }
    for (int i = 0; i < MAX_SOURCES; i++) {
        if (!g_sources[i].active) {
            g_sources[i] = (struct wl_event_source){ .kind = 2, .fd = -1, .timer_cb = cb, .data = data, .active = 1 };
            g_active_timer_sources++;
            return &g_sources[i];
        }
    }
    return NULL;
}

int wl_event_source_timer_update(struct wl_event_source *s, int ms) {
    (void)s; (void)ms;
    if (g_fail_next_timer_update) {
        g_fail_next_timer_update = 0;
        return -1;
    }
    return 0;
}
int wl_event_source_remove(struct wl_event_source *s) {
    if (s && s->active) {
        if (s->kind == 1) g_active_fd_sources--;
        if (s->kind == 2) g_active_timer_sources--;
        s->active = 0;
    }
    return 0;
}

struct wl_resource *wl_resource_create(struct wl_client *c, const struct wl_interface *i, int v, uint32_t id) {
    (void)i; (void)id;
    struct wl_resource *r = calloc(1, sizeof(*r));
    r->client = c;
    r->version = v;
    return r;
}
void wl_resource_set_implementation(struct wl_resource *r, const void *impl, void *data,
                                    wl_resource_destroy_func_t destroy) {
    (void)impl; r->user_data = data; r->destroy = destroy;
}
void *wl_resource_get_user_data(struct wl_resource *r) { return r->user_data; }
struct wl_client *wl_resource_get_client(struct wl_resource *r) { return r->client; }
int wl_resource_get_version(struct wl_resource *r) { return r->version; }
void wl_resource_destroy(struct wl_resource *r) {
    if (r->destroy) r->destroy(r);
    free(r);
}
void wl_client_post_no_memory(struct wl_client *c) { (void)c; }

static void capture_send_fd(int32_t fd) {
    if (g_last_send_fd >= 0) close(g_last_send_fd);
    g_last_send_fd = dup(fd);
}
void wl_data_source_send_send(struct wl_resource *r, const char *m, int32_t fd) { (void)r; (void)m; capture_send_fd(fd); }
void wl_data_source_send_cancelled(struct wl_resource *r) { (void)r; }
void wl_data_device_send_data_offer(struct wl_resource *r, struct wl_resource *o) { (void)r; (void)o; }
void wl_data_device_send_selection(struct wl_resource *r, struct wl_resource *o) { (void)r; (void)o; }
void wl_data_offer_send_offer(struct wl_resource *r, const char *m) { (void)r; (void)m; }
void zwlr_data_control_source_v1_send_send(struct wl_resource *r, const char *m, int32_t fd) { (void)r; (void)m; capture_send_fd(fd); }
void zwlr_data_control_source_v1_send_cancelled(struct wl_resource *r) { (void)r; }
/* data-control 에 붙은 다리가 지금 보는 선택: 없으면 g_offer 가 NULL */
static struct wl_resource *g_offer;
static char g_offered[512];
void zwlr_data_control_device_v1_send_data_offer(struct wl_resource *r, struct wl_resource *o) { (void)r; (void)o; g_offered[0] = 0; }
void zwlr_data_control_device_v1_send_selection(struct wl_resource *r, struct wl_resource *o) {
    (void)r;
    if (g_offer) wl_resource_destroy(g_offer);
    g_offer = o;
}
void zwlr_data_control_offer_v1_send_offer(struct wl_resource *r, const char *m) {
    (void)r;
    strncat(g_offered, m, sizeof(g_offered) - strlen(g_offered) - 2);
    strcat(g_offered, "\n");
}

static int pump_fd_sources(void) {
    int ran = 0;
    for (int i = 0; i < MAX_SOURCES; i++) {
        if (!g_sources[i].active || g_sources[i].kind != 1) continue;
        struct pollfd p = { .fd = g_sources[i].fd, .events = POLLIN };
        if (poll(&p, 1, 0) > 0) {
            uint32_t mask = 0;
            if (p.revents & POLLIN) mask |= WL_EVENT_READABLE;
            if (p.revents & POLLHUP) mask |= WL_EVENT_HANGUP;
            if (p.revents & POLLERR) mask |= WL_EVENT_ERROR;
            g_sources[i].fd_cb(g_sources[i].fd, mask, g_sources[i].data);
            ran++;
        }
    }
    return ran;
}

static int fire_all_timers(void) {
    int ran = 0;
    for (int i = 0; i < MAX_SOURCES; i++) {
        if (!g_sources[i].active || g_sources[i].kind != 2) continue;
        g_sources[i].timer_cb(g_sources[i].data);
        ran++;
    }
    return ran;
}

static struct wl_resource *make_text_source(void) {
    struct wl_client *c = (struct wl_client *)&g_client_stub;
    struct source *s = calloc(1, sizeof(*s));
    s->res = wl_resource_create(c, &wl_data_source_interface, 3, 1);
    wl_resource_set_implementation(s->res, &data_source_impl, s, source_res_destroy);
    source_offer(c, s->res, "text/plain;charset=utf-8");
    return s->res;
}

static int take_send_fd(void) {
    int fd = g_last_send_fd;
    g_last_send_fd = -1;
    return fd;
}

static int test_host_text_race_does_not_epipe(void) {
    struct wl_client *c = (struct wl_client *)&g_client_stub;
    struct wl_resource *src = make_text_source();
    set_selection(c, src);
    int wfd = take_send_fd();
    CHECK(wfd >= 0);

    clipboard_host_text(strdup("123456"), 6, 0);
    CHECK(g_reader == NULL);
    CHECK(g_active_fd_sources == 1);

    ssize_t wrote = write(wfd, "123456", 6);
    CHECK(wrote == 6);
    close(wfd);

    CHECK(pump_fd_sources() == 1);
    CHECK(g_cb_count == 0);
    CHECK(g_active_fd_sources == 0);
    CHECK(g_active_timer_sources == 0);
    wl_resource_destroy(src);
    return 0;
}

static int test_superseded_selection_drains_old_and_reads_new(void) {
    struct wl_client *c = (struct wl_client *)&g_client_stub;
    struct wl_resource *src1 = make_text_source();
    struct wl_resource *src2 = make_text_source();

    set_selection(c, src1);
    int wfd1 = take_send_fd();
    CHECK(wfd1 >= 0);

    set_selection(c, src2);
    int wfd2 = take_send_fd();
    CHECK(wfd2 >= 0);
    CHECK(g_active_fd_sources == 2);

    CHECK(write(wfd1, "stale", 5) == 5);
    close(wfd1);
    CHECK(write(wfd2, "fresh", 5) == 5);
    close(wfd2);

    while (pump_fd_sources() > 0) {}
    CHECK(g_cb_count == 1);
    CHECK(strcmp(g_cb_text, "fresh") == 0);
    CHECK(g_active_fd_sources == 0);
    CHECK(g_active_timer_sources == 0);

    wl_resource_destroy(src1);
    wl_resource_destroy(src2);
    return 0;
}

static int test_source_destroy_drains_without_epipe_or_uaf(void) {
    struct wl_client *c = (struct wl_client *)&g_client_stub;
    struct wl_resource *src = make_text_source();
    set_selection(c, src);
    int wfd = take_send_fd();
    CHECK(wfd >= 0);

    wl_resource_destroy(src);
    CHECK(g_reader == NULL);
    CHECK(g_active_fd_sources == 1);

    CHECK(write(wfd, "late", 4) == 4);
    close(wfd);
    CHECK(pump_fd_sources() == 1);
    CHECK(g_cb_count == 0);
    CHECK(g_active_fd_sources == 0);
    return 0;
}

static int test_oversized_write_drains_without_epipe(void) {
    struct wl_client *c = (struct wl_client *)&g_client_stub;
    struct wl_resource *src = make_text_source();
    set_selection(c, src);
    int wfd = take_send_fd();
    CHECK(wfd >= 0);
    CHECK(fcntl(wfd, F_SETFL, fcntl(wfd, F_GETFL) | O_NONBLOCK) == 0);

    char chunk[16384];
    memset(chunk, 'A', sizeof(chunk));
    size_t total = 0;
    size_t target = CLIP_MAX_BYTES + CLIP_DRAIN_BUDGET * 2;
    while (total < target) {
        size_t n = target - total < sizeof(chunk) ? target - total : sizeof(chunk);
        ssize_t w = write(wfd, chunk, n);
        if (w > 0) {
            total += (size_t)w;
        } else {
            CHECK(w < 0 && (errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR));
        }
        pump_fd_sources();
    }
    close(wfd);
    while (pump_fd_sources() > 0) {}
    CHECK(g_cb_count == 0);
    CHECK(g_active_fd_sources == 0);
    CHECK(g_active_timer_sources == 0);
    wl_resource_destroy(src);
    return 0;
}

static int test_drain_yields_after_budget_and_timer_failure_aborts_reader(void) {
    struct wl_client *c = (struct wl_client *)&g_client_stub;
    struct wl_resource *src = make_text_source();
    g_fail_next_timer = 1;
    set_selection(c, src);
    CHECK(take_send_fd() < 0);
    CHECK(g_reader == NULL);
    CHECK(g_active_fd_sources == 0);
    CHECK(g_active_timer_sources == 0);
    wl_resource_destroy(src);

    src = make_text_source();
    g_fail_next_timer_update = 1;
    set_selection(c, src);
    CHECK(take_send_fd() < 0);
    CHECK(g_reader == NULL);
    CHECK(g_active_fd_sources == 0);
    CHECK(g_active_timer_sources == 0);
    wl_resource_destroy(src);

    src = make_text_source();
    set_selection(c, src);
    int wfd = take_send_fd();
    CHECK(wfd >= 0);
    clipboard_host_text(strdup("budget"), 6, 0);
    CHECK(g_active_fd_sources == 1);

    g_fixture_bytes = CLIP_DRAIN_BUDGET + 4096;
    CHECK(write(wfd, "B", 1) == 1);
    CHECK(pump_fd_sources() == 1);
    CHECK(g_fixture_bytes == 4096);
    CHECK(g_active_fd_sources == 1);
    close(wfd);
    while (pump_fd_sources() > 0) {}
    CHECK(g_active_fd_sources == 0);
    CHECK(g_active_timer_sources == 0);
    wl_resource_destroy(src);
    return 0;
}

static int test_silent_discarded_reader_cleans_up_on_timeout_and_display_destroy(void) {
    struct wl_client *c = (struct wl_client *)&g_client_stub;
    struct wl_resource *src = make_text_source();
    set_selection(c, src);
    int wfd = take_send_fd();
    CHECK(wfd >= 0);

    clipboard_host_text(strdup("timeout-test"), 12, 0);
    CHECK(g_active_fd_sources == 1);
    CHECK(fire_all_timers() == 1);
    CHECK(g_active_fd_sources == 0);
    CHECK(g_active_timer_sources == 0);
    close(wfd);
    wl_resource_destroy(src);

    src = make_text_source();
    set_selection(c, src);
    wfd = take_send_fd();
    clipboard_host_text(strdup("destroy-test"), 12, 0);
    CHECK(g_active_fd_sources == 1);
    CHECK(g_destroy_listener != NULL);
    g_destroy_listener->notify(g_destroy_listener, &g_display_stub);
    CHECK(g_active_fd_sources == 0);
    CHECK(g_active_timer_sources == 0);
    close(wfd);
    wl_resource_destroy(src);
    return 0;
}

/* 다리가 지금 선택에서 그 MIME 을 읽은 것. 없으면 빈 글 */
static const char *pasted(const char *mime) {
    static char got[64];
    int p[2];
    got[0] = 0;
    if (!g_offer || pipe(p) != 0) return got;
    offer_receive((struct wl_client *)&g_client_stub, g_offer, mime, p[1]);
    ssize_t n = read(p[0], got, sizeof(got) - 1);
    got[n > 0 ? n : 0] = 0;
    close(p[0]);
    return got;
}

static struct wl_resource *attach_bridge(void) {
    create_device((struct wl_client *)&g_client_stub, 1, 1, 1);
    return wl_container_of(g_devices.next, (struct device *)NULL, link)->res;
}

static void phone(const char *text, int secret) { clipboard_host_text(strdup(text), strlen(text), secret); }

static int test_phone_secret_is_marked(void) {
    static const char *const PW = "correct-horse-key", *const TEXT = "text/plain;charset=utf-8";   /* 열일곱 글자 */
    struct wl_client *c = (struct wl_client *)&g_client_stub;
    struct wl_resource *bridge = attach_bridge();
    g_logged[0] = 0;

    phone(PW, 1);
    CHECK(strstr(g_offered, SECRET_MIME) && strstr(g_offered, TEXT));
    CHECK(!strcmp(pasted(TEXT), PW));
    CHECK(!strcmp(pasted(SECRET_MIME), "secret"));
    uint32_t gen = g_gen;
    phone(PW, 1);   /* 폰에서 다시 복사했다: 데스크탑은 앞의 것을 지웠을 수 있다 */
    CHECK(g_gen == gen + 1 && !strcmp(pasted(TEXT), PW));

    /* 데스크탑에서 복사한 비밀을 폰에서 다시 복사해도 들어간다 */
    struct wl_resource *src = make_text_source();
    source_offer(c, src, SECRET_MIME);
    set_selection(c, src);
    int wfd = take_send_fd();
    CHECK(write(wfd, PW, strlen(PW)) == (ssize_t)strlen(PW));
    close(wfd);
    while (pump_fd_sources() > 0) {}
    CHECK(g_cb_count == 1 && !strcmp(g_cb_text, PW));
    phone(PW, 1);
    CHECK(g_owner == OWNER_HOST && !strcmp(pasted(TEXT), PW));
    CHECK(!strstr(g_logged, "horse") && !strstr(g_logged, "17"));

    /* 같은 글이 이제 비밀이 아니면 표시가 사라진다. 여느 글은 전처럼 같은 글을 거르고 크기를 적는다 */
    phone(PW, 0);
    CHECK(!strstr(g_offered, SECRET_MIME) && !strcmp(pasted(TEXT), PW) && !*pasted(SECRET_MIME));
    CHECK(strstr(g_logged, "17 bytes"));
    gen = g_gen;
    phone(PW, 0);
    CHECK(g_gen == gen);

    /* 데스크탑이 꺼진 동안 복사했거나 다시 켰다: 새로 붙은 다리도 표시와 함께 받는다 */
    wl_resource_destroy(bridge);
    phone("hunter2", 1);
    bridge = attach_bridge();
    CHECK(strstr(g_offered, SECRET_MIME) && !strcmp(pasted(TEXT), "hunter2") && !strcmp(pasted(SECRET_MIME), "secret"));

    /* 데스크탑에서 여느 글을 복사하면 폰의 비밀과 표시를 함께 버린다 */
    set_selection(c, src);
    CHECK(!g_host_secret && !g_host_text);
    close(take_send_fd());
    while (pump_fd_sources() > 0) {}

    wl_resource_destroy(bridge);
    if (g_offer) wl_resource_destroy(g_offer);
    g_offer = NULL;
    wl_resource_destroy(src);
    return 0;
}

int main(void) {
    signal(SIGPIPE, SIG_IGN);
    clipboard_init((struct wl_display *)&g_display_stub);
    if (test_host_text_race_does_not_epipe()) return 1;
    g_cb_count = 0;
    if (test_superseded_selection_drains_old_and_reads_new()) return 1;
    g_cb_count = 0;
    if (test_source_destroy_drains_without_epipe_or_uaf()) return 1;
    g_cb_count = 0;
    if (test_oversized_write_drains_without_epipe()) return 1;
    g_cb_count = 0;
    if (test_silent_discarded_reader_cleans_up_on_timeout_and_display_destroy()) return 1;
    g_cb_count = 0;
    if (test_drain_yields_after_budget_and_timer_failure_aborts_reader()) return 1;
    g_cb_count = 0;
    if (test_phone_secret_is_marked()) return 1;
    puts("clipboard_drain: ok");
    return 0;
}
