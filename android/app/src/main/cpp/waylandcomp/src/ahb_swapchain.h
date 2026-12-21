// Pocketop 이 고친 파일 (modified for Pocketop, 2026-12). 고친 곳은 "Pocketop:" 주석, 목록은 docs/third-party.md
// 원본: DroidDeck (https://github.com/Droid-Deck/DroidDeck), GPL-3.0
#ifndef AHB_SWAPCHAIN_H
#define AHB_SWAPCHAIN_H
#include <stddef.h>
#include <stdint.h>
#include <android/hardware_buffer.h>
#include <wayland-server.h>

struct dmabuf_buffer;
struct surface;
struct vkp_draw;

void ahb_swapchain_init(struct wl_display *display);
void ahb_swapchain_set_mode(int on, int live);
int ahb_swapchain_last_frame_age_ms(void);
int ahb_swapchain_has_ahb(const struct dmabuf_buffer *b);
int ahb_swapchain_adopt(struct wl_client *c, struct wl_resource *buffer, struct dmabuf_buffer *b, AHardwareBuffer *ahb,
                        uint64_t modifier);
AHardwareBuffer *ahb_swapchain_display_buffer(const struct dmabuf_buffer *b);
int ahb_swapchain_present(struct dmabuf_buffer *b, struct surface *s, int scene_w, int scene_h, const struct vkp_draw *draw);
/* Pocketop: 폰 출력의 창을 복사 없이 폰 화면에 (sc_layer 의 "폰 출력" 절) */
int ahb_swapchain_present_phone(struct dmabuf_buffer *b, const int src[4], int can_copy);
int ahb_swapchain_defer_release(struct dmabuf_buffer *b, struct wl_resource *buffer, struct surface *s, int paced);
void ahb_swapchain_surface_gone(struct surface *s);
unsigned ahb_swapchain_stats_take(void);
int ahb_swapchain_advertised(void);
uint32_t ahb_swapchain_ahb_format(const struct dmabuf_buffer *b);

void ahb_swapchain_layer_released(void *token, int release_fd);

struct dmabuf_buffer *droiddeck_dmabuf_from_resource(struct wl_resource *buffer);
int droiddeck_dmabuf_fd(const struct dmabuf_buffer *b);
void droiddeck_dmabuf_size(const struct dmabuf_buffer *b, int *w, int *h);
void **droiddeck_dmabuf_ahb_slot(struct dmabuf_buffer *b);
void droiddeck_dmabuf_ref(struct dmabuf_buffer *b);
void droiddeck_dmabuf_unref(struct dmabuf_buffer *b);
void droiddeck_release_buffer(struct surface *s, struct wl_resource *buffer, int paced, int64_t since_ns);
void droiddeck_request_redraw(void);
void droiddeck_surface_describe(const struct surface *s, char *out, size_t size);
struct droiddeck_color;
const struct droiddeck_color *droiddeck_surface_color(const struct surface *s);

#endif
