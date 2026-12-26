/* 호스트 시험용 (clipboard_drain_test.c). DroidDeck tools/tests/test_wl_clipboard.py (b328b13ac #4811) 에서 그대로 옮김 (GPL-3.0). 앱 빌드는 진짜 헤더를 쓴다 */
#ifndef STUB_WLR_DATA_CONTROL_H
#define STUB_WLR_DATA_CONTROL_H
#include "wayland-server.h"

struct zwlr_data_control_offer_v1_interface {
    void (*receive)(struct wl_client *, struct wl_resource *, const char *, int32_t);
    void (*destroy)(struct wl_client *, struct wl_resource *);
};
struct zwlr_data_control_source_v1_interface {
    void (*offer)(struct wl_client *, struct wl_resource *, const char *);
    void (*destroy)(struct wl_client *, struct wl_resource *);
};
struct zwlr_data_control_device_v1_interface {
    void (*set_selection)(struct wl_client *, struct wl_resource *, struct wl_resource *);
    void (*destroy)(struct wl_client *, struct wl_resource *);
    void (*set_primary_selection)(struct wl_client *, struct wl_resource *, struct wl_resource *);
};
struct zwlr_data_control_manager_v1_interface {
    void (*create_data_source)(struct wl_client *, struct wl_resource *, uint32_t);
    void (*get_data_device)(struct wl_client *, struct wl_resource *, uint32_t, struct wl_resource *);
    void (*destroy)(struct wl_client *, struct wl_resource *);
};

extern const struct wl_interface zwlr_data_control_offer_v1_interface;
extern const struct wl_interface zwlr_data_control_source_v1_interface;
extern const struct wl_interface zwlr_data_control_device_v1_interface;
extern const struct wl_interface zwlr_data_control_manager_v1_interface;

void zwlr_data_control_source_v1_send_send(struct wl_resource *, const char *, int32_t);
void zwlr_data_control_source_v1_send_cancelled(struct wl_resource *);
void zwlr_data_control_device_v1_send_data_offer(struct wl_resource *, struct wl_resource *);
void zwlr_data_control_device_v1_send_selection(struct wl_resource *, struct wl_resource *);
void zwlr_data_control_offer_v1_send_offer(struct wl_resource *, const char *);
#endif
