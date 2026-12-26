/* 호스트 시험용 (clipboard_drain_test.c). DroidDeck tools/tests/test_wl_clipboard.py (b328b13ac #4811) 에서 그대로 옮김 (GPL-3.0). 앱 빌드는 진짜 헤더를 쓴다 */
#ifndef STUB_WAYLAND_SERVER_H
#define STUB_WAYLAND_SERVER_H
#include <stddef.h>
#include <stdint.h>

struct wl_display;
struct wl_event_loop;
struct wl_client;
struct wl_resource;
struct wl_event_source;
struct wl_global;
struct wl_interface { const char *name; };

struct wl_list { struct wl_list *prev, *next; };
static inline void wl_list_init(struct wl_list *l) { l->prev = l; l->next = l; }
static inline void wl_list_insert(struct wl_list *l, struct wl_list *e) {
    e->prev = l; e->next = l->next; l->next = e; e->next->prev = e;
}
static inline void wl_list_remove(struct wl_list *e) {
    e->prev->next = e->next; e->next->prev = e->prev; e->next = NULL; e->prev = NULL;
}
#define wl_container_of(ptr, sample, member)     ((__typeof__(sample))((char *)(ptr) - offsetof(__typeof__(*sample), member)))
#define wl_list_for_each(pos, head, member)     for (pos = wl_container_of((head)->next, pos, member);          &pos->member != (head);          pos = wl_container_of(pos->member.next, pos, member))
#define wl_list_for_each_safe(pos, tmp, head, member)     for (pos = wl_container_of((head)->next, pos, member),          tmp = wl_container_of((pos)->member.next, tmp, member);          &pos->member != (head);          pos = tmp, tmp = wl_container_of(pos->member.next, tmp, member))

struct wl_listener {
    struct wl_list link;
    void (*notify)(struct wl_listener *, void *);
};

#define WL_EVENT_READABLE 1u
#define WL_EVENT_WRITABLE 2u
#define WL_EVENT_HANGUP   4u
#define WL_EVENT_ERROR    8u

typedef void (*wl_resource_destroy_func_t)(struct wl_resource *);
typedef void (*wl_global_bind_func_t)(struct wl_client *, void *, uint32_t, uint32_t);
typedef int (*wl_event_loop_fd_func_t)(int, uint32_t, void *);
typedef int (*wl_event_loop_timer_func_t)(void *);

struct wl_data_offer_interface {
    void (*accept)(struct wl_client *, struct wl_resource *, uint32_t, const char *);
    void (*receive)(struct wl_client *, struct wl_resource *, const char *, int32_t);
    void (*destroy)(struct wl_client *, struct wl_resource *);
    void (*finish)(struct wl_client *, struct wl_resource *);
    void (*set_actions)(struct wl_client *, struct wl_resource *, uint32_t, uint32_t);
};
struct wl_data_source_interface {
    void (*offer)(struct wl_client *, struct wl_resource *, const char *);
    void (*destroy)(struct wl_client *, struct wl_resource *);
    void (*set_actions)(struct wl_client *, struct wl_resource *, uint32_t);
};
struct wl_data_device_interface {
    void (*start_drag)(struct wl_client *, struct wl_resource *, struct wl_resource *,
                       struct wl_resource *, struct wl_resource *, uint32_t);
    void (*set_selection)(struct wl_client *, struct wl_resource *, struct wl_resource *, uint32_t);
    void (*release)(struct wl_client *, struct wl_resource *);
};
struct wl_data_device_manager_interface {
    void (*create_data_source)(struct wl_client *, struct wl_resource *, uint32_t);
    void (*get_data_device)(struct wl_client *, struct wl_resource *, uint32_t, struct wl_resource *);
    void (*release)(struct wl_client *, struct wl_resource *);
};

extern const struct wl_interface wl_data_offer_interface;
extern const struct wl_interface wl_data_source_interface;
extern const struct wl_interface wl_data_device_interface;
extern const struct wl_interface wl_data_device_manager_interface;

struct wl_event_loop *wl_display_get_event_loop(struct wl_display *);
void wl_display_flush_clients(struct wl_display *);
void wl_display_add_destroy_listener(struct wl_display *, struct wl_listener *);
struct wl_global *wl_global_create(struct wl_display *, const struct wl_interface *, int, void *, wl_global_bind_func_t);
struct wl_event_source *wl_event_loop_add_fd(struct wl_event_loop *, int, uint32_t, wl_event_loop_fd_func_t, void *);
struct wl_event_source *wl_event_loop_add_timer(struct wl_event_loop *, wl_event_loop_timer_func_t, void *);
int wl_event_source_timer_update(struct wl_event_source *, int);
int wl_event_source_remove(struct wl_event_source *);
struct wl_resource *wl_resource_create(struct wl_client *, const struct wl_interface *, int, uint32_t);
void wl_resource_set_implementation(struct wl_resource *, const void *, void *, wl_resource_destroy_func_t);
void *wl_resource_get_user_data(struct wl_resource *);
struct wl_client *wl_resource_get_client(struct wl_resource *);
int wl_resource_get_version(struct wl_resource *);
void wl_resource_destroy(struct wl_resource *);
void wl_client_post_no_memory(struct wl_client *);
void wl_data_source_send_send(struct wl_resource *, const char *, int32_t);
void wl_data_source_send_cancelled(struct wl_resource *);
void wl_data_device_send_data_offer(struct wl_resource *, struct wl_resource *);
void wl_data_device_send_selection(struct wl_resource *, struct wl_resource *);
void wl_data_offer_send_offer(struct wl_resource *, const char *);
#endif
