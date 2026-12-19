/* 컴포지터 compositor.c 의 log_protocol_error 시험. DroidDeck tools/tests/protocol_error_log_harness.c (0f28cf1ab, #2422) 를
 * 옮겼다 (GPL-3.0). 프로그램에 보낸 wl_display.error 만, 받은 객체·번호·글과 함께 한 줄로 남기는지 본다. */
#include <assert.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

#define WL_DISPLAY_ERROR 0
enum wl_protocol_logger_type { WL_PROTOCOL_LOGGER_REQUEST, WL_PROTOCOL_LOGGER_EVENT };
struct wl_message { const char *name, *signature; const void **types; };
struct wl_interface { const char *name; int version, method_count; const struct wl_message *methods;
                      int event_count; const struct wl_message *events; };
union wl_argument { int32_t i; uint32_t u; const char *s; void *o; };
struct wl_client { const char *name; };
struct wl_resource { const char *cls; uint32_t id; struct wl_client *client; };
struct wl_protocol_logger_message {
    struct wl_resource *resource;
    int message_opcode;
    const struct wl_message *message;
    int arguments_count;
    const union wl_argument *arguments;
};

static const struct wl_message display_events[] = {{"error", "ous", NULL}, {"delete_id", "u", NULL}};
static const struct wl_interface wl_display_interface = {"wl_display", 1, 0, NULL, 2, display_events};
static const struct wl_message buffer_events[] = {{"release", "", NULL}};

static char g_logged[1024];
static int g_lines;
static void droiddeck_log(const char *tag, const char *fmt, ...) {
    va_list ap;
    int n = snprintf(g_logged, sizeof(g_logged), "[%s] ", tag);
    va_start(ap, fmt);
    vsnprintf(g_logged + n, sizeof(g_logged) - (size_t)n, fmt, ap);
    va_end(ap);
    g_lines++;
}
static const char *client_name(struct wl_client *client) { return client->name; }
static struct wl_client *wl_resource_get_client(struct wl_resource *r) { return r->client; }
static const char *wl_resource_get_class(struct wl_resource *r) { return r->cls; }
static uint32_t wl_resource_get_id(struct wl_resource *r) { return r->id; }

#include "log_protocol_error.inc"

int main(void) {
    struct wl_client kate = {"kate"};
    struct wl_resource display = {"wl_display", 1, &kate};
    struct wl_resource handle = {"zwp_linux_buffer_params_v1", 12, &kate};
    struct wl_resource buffer = {"wl_buffer", 40, &kate};
    union wl_argument error[3] = {{.o = &handle}, {.u = 2}, {.s = "invalid dmabuf plane"}};
    struct wl_protocol_logger_message sent = {&display, WL_DISPLAY_ERROR, &display_events[0], 3, error};

    /* 오류: 프로그램·객체·번호·글 */
    log_protocol_error(NULL, WL_PROTOCOL_LOGGER_EVENT, &sent);
    assert(g_lines == 1);
    assert(!strcmp(g_logged, "[program] protocol error sent to kate: zwp_linux_buffer_params_v1@12 error 2: "
                             "invalid dmabuf plane"));

    /* 객체·글이 없어도 한 줄 */
    union wl_argument bare[3] = {{.o = NULL}, {.u = 1}, {.s = NULL}};
    sent.arguments = bare;
    log_protocol_error(NULL, WL_PROTOCOL_LOGGER_EVENT, &sent);
    assert(g_lines == 2);
    assert(!strcmp(g_logged, "[program] protocol error sent to kate: ?@0 error 1: "));

    /* 요청과 다른 이벤트는 남기지 않는다 */
    sent.arguments = error;
    log_protocol_error(NULL, WL_PROTOCOL_LOGGER_REQUEST, &sent);
    struct wl_protocol_logger_message deleted = {&display, 1, &display_events[1], 1, error};
    log_protocol_error(NULL, WL_PROTOCOL_LOGGER_EVENT, &deleted);
    struct wl_protocol_logger_message release = {&buffer, 0, &buffer_events[0], 0, NULL};
    log_protocol_error(NULL, WL_PROTOCOL_LOGGER_EVENT, &release);
    assert(g_lines == 2);
    puts("protocol_error_log: ok");
    return 0;
}
