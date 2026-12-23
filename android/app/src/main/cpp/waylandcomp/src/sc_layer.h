// Pocketop 이 고친 파일 (modified for Pocketop, 2026-12). 고친 곳은 "Pocketop:" 주석, 목록은 docs/third-party.md
// 원본: DroidDeck (https://github.com/Droid-Deck/DroidDeck), GPL-3.0
#ifndef SC_LAYER_H
#define SC_LAYER_H
#include <stddef.h>
#include <stdint.h>
#include <android/hardware_buffer.h>

struct vkp_image;
struct vkp_draw;
struct droiddeck_color;
struct vkp_hdr_frame;

/* Pocketop: SC_LAYER_PHONE 은 폰 출력의 레이어다. 앞의 둘(모니터의 창, SC_LAYER_MONITOR_COUNT 개)과 달리 폰 화면의 창(sc_layer_set_phone_window)에 붙는다 */
enum sc_layer_id { SC_LAYER_GAME = 0, SC_LAYER_OVERLAY = 1, SC_LAYER_MONITOR_COUNT = 2, SC_LAYER_PHONE = 2, SC_LAYER_COUNT = 3 };

int sc_layer_available(void);
#define SC_LAYER_AHB_USAGE_VENDOR_UBWC (1ULL << 28)
int sc_layer_ahb_fd(AHardwareBuffer *ahb, uint64_t need);

void sc_layer_probe_dmabuf_fd(int fd);

int sc_layer_can_tag_hdr(void);
void sc_layer_hdr_symbols(char *out, size_t size);


int sc_layer_present(struct vkp_image *src, int scene_w, int scene_h, const struct vkp_draw *draw,
                     const struct droiddeck_color *color);

int sc_layer_present_pass(const struct vkp_draw *draws, int n, int scene_w, int scene_h);
int sc_layer_present_generated(const struct vkp_draw *draws, int n_draws, const struct vkp_hdr_frame *hf,
                               int scene_w, int scene_h, int composed, const struct droiddeck_color *color);

int sc_layer_present_hdr_scene(const struct vkp_draw *draws, int n, const struct vkp_hdr_frame *hf,
                               int scene_w, int scene_h, const struct droiddeck_color *color);

int sc_layer_present_ahb(AHardwareBuffer *ahb, int w, int h, int acquire_fd, void *token,
                         int scene_w, int scene_h, const struct vkp_draw *draw, const struct droiddeck_color *color, uint32_t ahb_format);

void sc_layer_set_frame_rate(float fps);

int sc_layer_overlay_affordable(void);

int sc_layer_queues(void);

int sc_layer_present_overlay(struct vkp_image *src, const int geo[8], int translucent);

void sc_layer_hide(void);
/* Pocketop: 폰 출력 (폰 화면을 게스트 데스크탑의 둘째 출력으로). 설명은 sc_layer.c 의 "폰 출력" 절 */
struct ANativeWindow;
void sc_layer_set_phone_window(struct ANativeWindow *win);
enum sc_phone_result { SC_PHONE_SHOWN = 0, SC_PHONE_BUSY = 1, SC_PHONE_FAILED = -1 };
int sc_layer_phone_take_window(void);
int sc_layer_phone_shown(void);
int sc_layer_present_phone_ahb(AHardwareBuffer *ahb, const int src[4], int acquire_fd, void *token);
int sc_layer_present_phone(struct vkp_image *img, const int src[4]);
void sc_layer_phone_hide(void);
int sc_layer_base_black(int width, int height);
void sc_layer_hide_base(void);
void sc_layer_hide_overlay(void);

void sc_layer_window_gone(void);

void sc_layer_frame_timeline(int64_t present_ns, int64_t deadline_ns, int64_t period_ns);
void sc_layer_aim_take(unsigned *next, unsigned *later, unsigned *even);
unsigned sc_layer_frames_take(void);
unsigned sc_layer_drops_take(void);

#endif
