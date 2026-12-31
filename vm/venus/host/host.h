/* SPDX-License-Identifier: MIT */
/* 앱 안 렌더러의 안쪽 형식. 스레드와 믿는 범위는 host.c 의 머리에. */
#ifndef PV_HOST_H
#define PV_HOST_H

#include <pthread.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>

#include <vulkan/vulkan_core.h>

#include "pocketop_venus.h"
#include "pocketop_venus_proto.h"
#include "vkr_host_range.h"

/* 한 컨텍스트가 쌓아 둘 수 있는 명령. 넘으면 그 컨텍스트만 멈춘다. */
#define PV_CTX_QUEUE_MAX (16u << 20)

struct pv_host;

/* 창의 한 조각. 자원표, 대기 중인 일, 컨텍스트의 자원, VkDeviceMemory 가 저마다 참조를 쥔다. */
struct pv_res {
	struct vkr_host_range range; /* 맨 앞: 콜백이 이 주소로 되돌아온다 */
	struct pv_host *host;
	uint32_t id;
	atomic_uint refs;
	atomic_bool gone; /* 게스트가 없앴다. 화면만 본다 */
	int lent;	  /* 이 자원에 앞세운 화면의 버퍼. -1 이면 없다 */
};

enum pv_job_type { PV_JOB_SUBMIT, PV_JOB_ATTACH, PV_JOB_DETACH, PV_JOB_DESTROY };

struct pv_job {
	struct pv_job *next;
	enum pv_job_type type;
	uint32_t res_id;
	struct pv_res *res; /* ATTACH: 참조 하나 */
	bool has_fence;
	uint32_t ring;
	uint64_t fence;
	uint64_t read_ns; /* 링에서 읽은 때 */
	uint32_t size;
	uint8_t cmd[];
};

/* 아직 안 끝난 울타리의 시각. 밀린 것이 이 수를 넘으면 오래된 것의 시간만 잃는다. */
#define PV_TIMES 256
#define PV_FRAMES 4096

struct pv_fence_time {
	uint64_t fence, read_ns, queued_ns, done_ns;
};

struct pv_ctx {
	struct pv_host *host;
	uint32_t id;
	char name[PV_NAME_MAX + 1];
	pthread_t thread;

	pthread_mutex_t mutex;
	pthread_cond_t cond;
	struct pv_job *first, **last;
	size_t queued_bytes;
	bool overflow;

	pthread_mutex_t time_mutex;
	struct pv_fence_time times[PV_TIMES];

	bool closing;	       /* 배차 스레드만 본다 */
	atomic_bool finished; /* 일꾼이 virglrenderer 를 다 정리했다 */
	atomic_bool dead;
	_Atomic uint64_t done[PV_CTX_RINGS]; /* 원본. 창의 done 은 보여 주기만 한다 */
};

struct pv_host {
	struct pocketop_venus_config config;
	struct pv_display *display; /* 화면이 없으면 NULL */
	uint64_t spin_ns;
	uint8_t *win;
	struct pv_ctrl *ctrl;
	struct pv_ctx_slot *slots;
	int fd;
	int stop_fd;
	uint32_t align;

	pthread_t thread;
	uint32_t req_head;
	atomic_bool stopping;

	/* 배차 스레드만 만진다 (ctx 는 일꾼이 자기 것이 사는 동안 읽는다) */
	struct pv_res *res[PV_RES_MAX];
	_Atomic(struct pv_ctx *) ctx[PV_CTX_MAX];
	uint32_t destroyed[PV_CTX_MAX];

	pthread_mutex_t freed_mutex;
	uint32_t freed_tail;

	pthread_mutex_t frame_mutex;
	struct pocketop_venus_frame frames[PV_FRAMES];
	uint32_t frame_head, frame_tail; /* 계속 늘어난다 */

	_Atomic uint64_t requests, submits, copied_bytes, fences, sleeps;
	_Atomic uint64_t wakes_received, wakes_sent, dead_contexts, resource_bytes;
	atomic_uint live_ctx, live_res;
};

void pv_log(struct pv_host *host, const char *fmt, ...) __attribute__((format(printf, 2, 3)));

uint64_t pv_now_ns(void);

/* 자고 있는 게스트를 깨운다. force 면 자는지 묻지 않는다. 어느 스레드에서나. */
void pv_notify_guest(struct pv_host *host, bool force);

void pv_res_ref(struct pv_res *res);
void pv_res_unref(struct pv_res *res);

/* ctx.c: 컨텍스트마다 스레드 하나가 virglrenderer 를 부른다 */
struct pv_ctx *pv_ctx_start(struct pv_host *host, uint32_t id, const char *name, uint32_t name_len);
void pv_ctx_push(struct pv_ctx *ctx, struct pv_job *job); /* job 을 가져간다 */
void pv_ctx_join(struct pv_ctx *ctx);			  /* DESTROY 를 넣은 뒤에만 */
struct pv_job *pv_job_new(enum pv_job_type type, uint32_t cmd_size);
void pv_ctx_retire(struct pv_ctx *ctx, uint32_t ring, uint64_t fence);
uint64_t pv_ctx_fence_done_ns(struct pv_ctx *ctx, uint64_t fence); /* 잊었거나 안 끝났으면 0 */

/*
 * display.c: 화면. create 는 인사 전에(버퍼를 못 들이면 시작하지 않는다), start 는 인사 뒤에.
 * stop 은 스레드를 끝내고 쥔 자원을 놓는다. 그 뒤에도 앱이 부르는 셋은 불려도 된다.
 */
struct pv_display *pv_display_create(struct pv_host *host);
bool pv_display_start(struct pv_display *d);
void pv_display_stop(struct pv_display *d);
void pv_display_destroy(struct pv_display *d);
const char *pv_display_flip(struct pv_display *d, struct pv_res *res, const struct pv_flip *info, uint64_t frame,
			    uint64_t render_ns);
void pv_display_forget(struct pv_display *d, struct pv_res *res);
/* 바로 그리는 길: 이 크기의 자원에 앞세울 버퍼의 번호. 없으면 -1. dma-buf 는 화면의 것이다. */
int pv_display_lend(struct pv_display *d, uint64_t size, int *dmabuf_fd);
void pv_display_take_back(struct pv_display *d, int buffer); /* 그 자원을 아무도 쓰지 않게 된 뒤에 */
bool pv_display_direct(const struct pv_display *d);
void pv_display_wait_writable(void *display, uint32_t buffers); /* vkr_wait_scanouts */
void pv_display_vsync(struct pv_display *d, uint64_t time_ns, uint64_t period_ns);
void pv_display_latched(struct pv_display *d, uint64_t frame, uint64_t time_ns);
void pv_display_released(struct pv_display *d, uint32_t buffer, int fd);
uint32_t pv_display_take_frames(struct pv_display *d, struct pocketop_venus_display_frame *out, uint32_t max);
bool pv_display_read(struct pv_display *d, uint32_t index, void *rgba);

/*
 * probe.c: 창을 들일 수 있는 드라이버인지 보고 정렬을 얻는다. 못 쓰면 0.
 * 기기마다 다른 것(메모리 종류, 들이기 조합, 빠진 확장)을 VK| 줄로 한 번에 적는다.
 */
uint32_t pv_probe_alignment(struct pv_host *host);

/* 이 기기의 Vulkan 의 첫 함수. 없으면 까닭을 적고 NULL */
PFN_vkGetInstanceProcAddr pv_vulkan_entry(struct pv_host *host);

#endif
