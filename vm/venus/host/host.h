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

/*
 * 컨텍스트를 없애는 데 드는 시간의 한도. 보통은 1초도 걸리지 않는다. 넘으면 먼저 서로 기다리는 것을 깨우고(ABORT), 그래도
 * 안 끝나면 GPU 나 드라이버가 돌아오지 않는 것이라 드러낸다(STUCK). STOP 은 앱이 기다리는 모두의 한도다.
 */
#define PV_ABORT_AFTER_NS 1000000000ull
#define PV_STUCK_AFTER_NS 2000000000ull
#define PV_STOP_LIMIT_NS 3000000000ull

struct pv_host;
struct vkr_context;

/* 창의 한 조각이거나 창 밖에 잡아 준 것(range.outside). 자원표, 대기 중인 일, 컨텍스트의 자원, VkDeviceMemory 가 저마다 참조를 쥔다. */
struct pv_res {
	struct vkr_host_range range; /* 맨 앞: 콜백이 이 주소로 되돌아온다 */
	struct pv_host *host;
	uint32_t id;
	int fd; /* 앱의 다른 프로세스에 내줄 수 있는 메모리의 memfd. 아니면 -1 */
	atomic_uint refs;
	atomic_bool gone; /* 게스트가 없앴다. 화면만 본다 */
	/* 이 자원에 앞세운 화면의 버퍼(-1 이면 없다)와 그 화면의 번호. 화면이 바뀌어도 그대로다. 그 dma-buf 는 range.dmabuf_fd 이고 자원의 것이다 */
	int lent;
	uint32_t lent_by;
	/* live_mutex: 아직 놓이지 않은 자원의 줄, 처음 붙인 프로그램. 무엇이 얼마를 쓰는지 보이는 데만 쓴다 */
	struct pv_res *next, **link;
	uint32_t owner;
	char owner_name[PV_NAME_MAX + 1];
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
	struct pv_job *destroy;	 /* 없애는 일. 메모리가 모자라도 없앨 수 있게 미리 만들어 둔다 */
	struct vkr_context *vkr; /* 다른 스레드가 멈추게 할 수 있는 동안만. 일꾼은 제 것을 쓴다 */
	bool abandoned;		 /* 남은 일을 버린다 */

	pthread_mutex_t time_mutex;
	struct pv_fence_time times[PV_TIMES];

	/* 배차 스레드만 본다 */
	bool closing, reported;
	uint64_t closing_ns;

	atomic_bool finished; /* 일꾼이 virglrenderer 를 다 정리했다 */
	atomic_bool dead;
	_Atomic uint64_t done[PV_CTX_RINGS]; /* 원본. 창의 done 은 보여 주기만 한다 */
};

/* 화면 하나의 자리 (PV_SCREEN_*). 안의 것은 도는 동안 앱이 갈아 끼운다 */
struct pv_screen {
	pthread_mutex_t end;	   /* 떼어 없애는 동안. mutex 보다 먼저 잡는다 */
	pthread_mutex_t mutex;	   /* 아래 모두. 이것을 쥔 채 화면의 잠금을 잡는다 */
	struct pv_display *display; /* 없으면 NULL */
	uint32_t writers;	   /* display 의 버퍼가 놓이기를 기다리는 링 스레드 */
	pthread_cond_t no_writers;
	uint64_t seen;		   /* 게스트가 낸 마지막 장 */
	bool closed;		   /* 렌더러가 끝나는 중이라 더 만들지 않는다 */
	uint64_t direct, copied;   /* 없어진 화면들이 낸 장 */
};

/* 한 프로그램(이름이 같은 것을 모두 더한다)이 바로 잡아 쥐고 있는 GPU 메모리 */
struct pv_own {
	char name[PV_NAME_MAX + 1];
	uint64_t bytes, peak, made, freed;
	uint64_t by_size[4]; /* 1MB, 8MB, 64MB 이하, 그 위 */
	uint64_t mappable;   /* CPU 로 볼 수 있는 종류 */
	uint64_t images, pixels; /* 그림을 묶은 것과 그 그림들의 화소 수 */
};
#define PV_OWN_MAX 16 /* 마지막 자리에는 넘친 것을 모은다 */

struct pv_host {
	struct pocketop_venus_config config;
	bool has_screens; /* 앱이 화면을 줬다 */
	struct pv_screen screens[PV_SCREENS];
	atomic_uint displays; /* 지금까지 만든 화면 */
	uint64_t spin_ns;
	uint8_t *win;
	struct pv_ctrl *ctrl;
	struct pv_ctx_slot *slots;
	int fd;
	int stop_fd;
	uint32_t align;
	PFN_vkGetInstanceProcAddr vulkan; /* 쓰는 드라이버의 첫 함수. pv_probe_alignment 가 고른다 */
	char device[VK_MAX_PHYSICAL_DEVICE_NAME_SIZE];
	uint64_t heap; /* 그 드라이버의 가장 큰 메모리 힙 (바이트) */
	bool own_driver; /* config.vulkan_driver 로 돈다 */

	pthread_t thread;
	uint32_t req_head;
	atomic_bool stopping;

	/* 배차 스레드만 만진다 (ctx 는 일꾼이 자기 것이 사는 동안 읽는다) */
	struct pv_res *res[PV_RES_MAX];
	_Atomic(struct pv_ctx *) ctx[PV_CTX_MAX];
	bool failed[PV_CTX_MAX]; /* 만들지 못한 컨텍스트. 게스트가 없앨 때까지 그 번호의 요청을 버린다 */
	uint32_t destroyed[PV_CTX_MAX];
	uint32_t closing; /* 없애는 중이고 아직 안 끝난 수 */

	pthread_mutex_t ended_mutex;
	pthread_cond_t ended_cond;
	bool ended; /* 배차 스레드가 모두 놓았다 */

	pthread_mutex_t freed_mutex;
	uint32_t freed_tail;

	pthread_mutex_t live_mutex;
	struct pv_res *live;

	pthread_mutex_t frame_mutex;
	struct pocketop_venus_frame frames[PV_FRAMES];
	uint32_t frame_head, frame_tail; /* 계속 늘어난다 */

	_Atomic uint64_t requests, submits, copied_bytes, fences, sleeps;
	_Atomic uint64_t wakes_received, wakes_sent, dead_contexts, resource_bytes, outside_bytes;
	/* 프로그램이 자원 없이 바로 잡은 GPU 메모리(vkAllocateMemory)와 그 꼭대기 */
	_Atomic uint64_t own_bytes, own_peak;
	_Atomic uint64_t own_waited_ns, own_refused; /* 남은 메모리가 모자라 기다린 시간과 거절한 번 */
	pthread_mutex_t own_mutex;
	uint64_t own_pending;	  /* 허락했고 드라이버가 아직 잡는 중인 것. own_mutex */
	uint64_t own_mark;	  /* 선 아래로 내려갈 때의 own_bytes. 여기까지는 놓은 것을 다시 잡는 것이다. own_mutex */
	uint64_t own_extra;	  /* 선 아래에서 새로 준 것 (바이트). 선 위로 돌아오면 다시 센다. own_mutex */
	struct pv_own own[PV_OWN_MAX]; /* 프로그램의 이름마다. own_mutex */
	uint64_t own_base, own_base_ns; /* 얼마나 빨리 느는지 재기 시작한 때의 own_bytes. own_mutex */
	uint64_t own_told, own_told_ns; /* 마지막으로 나눠 적은 때의 own_bytes. own_mutex */
	uint64_t own_short_until; /* 이때까지는 기다려 보지 않고 거절한다. own_mutex */
	atomic_uint live_ctx, live_res, stuck_ctx;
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
void pv_ctx_close(struct pv_ctx *ctx);			  /* 없애기 시작한다. 한 번만 */
void pv_ctx_join(struct pv_ctx *ctx);			  /* pv_ctx_close 뒤에만 */
/* 이 프로그램만 멈춘다: 게스트에게 알리고, 남은 일을 버리고, 링 스레드와 일꾼이 서로 기다리던 것을 깨운다. */
void pv_ctx_kill(struct pv_ctx *ctx, const char *why);
void pv_ctx_abandon(struct pv_ctx *ctx); /* 알리지 않고 남은 일만 버린다. 없애는 중에 쓴다 */
/* 만들지 못한 컨텍스트를 게스트에게 죽은 것으로 알린다. 그 없애기에도 답해야 번호를 다시 쓴다 */
void pv_ctx_never_started(struct pv_host *host, uint32_t id);
void pv_ctx_destroyed(struct pv_host *host, uint32_t id);
struct pv_job *pv_job_new(enum pv_job_type type, uint32_t cmd_size);
void pv_ctx_retire(struct pv_ctx *ctx, uint32_t ring, uint64_t fence);
/* 그 울타리의 요청을 읽은 때와 GPU 가 끝낸 때. 잊었거나 안 끝났으면 0 */
void pv_ctx_fence_times(struct pv_ctx *ctx, uint64_t fence, uint64_t *read_ns, uint64_t *done_ns);

/*
 * display.c: 화면. create 는 인사 전에(버퍼를 못 들이면 시작하지 않는다), start 는 인사 뒤에.
 * stop 은 스레드를 끝내고 쥔 자원을 놓는다.
 */
struct pv_display *pv_display_create(struct pv_host *host, const struct pocketop_venus_display *config,
				     uint32_t shared /* pv_disp 의 자리 */);
bool pv_display_start(struct pv_display *d);
void pv_display_stop(struct pv_display *d);
void pv_display_destroy(struct pv_display *d);
void pv_display_size(const struct pv_display *d, uint32_t *width, uint32_t *height);
bool pv_display_fits(const struct pv_display *d, const struct pv_flip *info);
/* 복사 없이 낸 장과 복사해 낸 장 */
void pv_display_count(struct pv_display *d, uint64_t *direct, uint64_t *copied);
const char *pv_display_flip(struct pv_display *d, struct pv_res *res, const struct pv_flip *info, uint64_t frame,
			    uint64_t submit_ns, uint64_t render_ns, struct pv_res **old);
void pv_display_forget(struct pv_display *d, struct pv_res *res);
/* 이 크기의 그림이 이 화면의 것일 수 있나. 한 줄이 256바이트로 맞춰지는 드라이버까지 본다 */
bool pv_display_may_own(const struct pv_display *d, uint64_t size);
/* 바로 그리는 길: 막 만든 자원에 앞세울 버퍼가 있으면 앞세운다 (res 의 lent, lent_by, range) */
void pv_display_lend(struct pv_display *d, struct pv_res *res);
/* 그 자원을 아무도 쓰지 않게 된 뒤에. 이 화면이 빌려준 것이 아니면 아무 일도 없다 */
void pv_display_take_back(struct pv_display *d, const struct pv_res *res);
bool pv_display_direct(const struct pv_display *d);
uint32_t pv_display_scanouts(const struct pv_display *d, uint32_t scanouts); /* vkr_host_range.scanout 에서 이 화면의 버퍼들 */
void pv_display_wait_writable(struct pv_display *d, uint32_t buffers);
void pv_display_vsync(struct pv_display *d, uint64_t time_ns, uint64_t period_ns);
void pv_display_latched(struct pv_display *d, uint64_t frame, uint64_t time_ns);
void pv_display_released(struct pv_display *d, uint32_t buffer, int fd);
uint32_t pv_display_take_frames(struct pv_display *d, struct pocketop_venus_display_frame *out, uint32_t max);
bool pv_display_read(struct pv_display *d, uint32_t index, void *rgba);

/*
 * probe.c: 창을 들일 수 있는 드라이버인지 보고 정렬을 얻는다. 못 쓰면 0.
 * 기기마다 다른 것(메모리 종류, 들이기 조합, 빠진 확장)을 VK| 줄로 한 번에 적는다.
 * config.vulkan_driver 를 먼저 보고, 그것을 못 쓰면 폰의 것을 본다. 고른 것이 host->vulkan 이고 virglrenderer 도 그것을 쓴다.
 */
uint32_t pv_probe_alignment(struct pv_host *host);

#endif
