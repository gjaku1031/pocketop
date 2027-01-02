/* SPDX-License-Identifier: GPL-2.0-only */
/* 모듈 안쪽의 형식. gpu.c = 렌더 노드와 앱과의 이음, display.c = 화면(KMS) */
#ifndef POCKETOP_GPU_H
#define POCKETOP_GPU_H

#include <linux/dma-fence.h>
#include <linux/hrtimer.h>
#include <linux/module.h>
#include <linux/net.h>
#include <linux/workqueue.h>
#include <linux/xarray.h>

#include <drm/drm_connector.h>
#include <drm/drm_crtc.h>
#include <drm/drm_drv.h>
#include <drm/drm_encoder.h>
#include <drm/drm_file.h>
#include <drm/drm_gem.h>
#include <drm/drm_mm.h>
#include <drm/drm_plane.h>

#include "pocketop_venus_proto.h"

struct drm_pending_vblank_event;

struct pv_stats {
	atomic64_t requests, kicks_sent, wakes, fences, submits, submit_bytes;
	atomic64_t allocs, alloc_bytes, waits;
	/* mm_lock: 창에서 잡힌 양, 그 꼭대기, 여태 건드린 데까지, 자리가 없어 못 준 횟수 */
	u64 window_used, window_peak, window_reach, alloc_fails;
	/* mm_lock: 창 밖에 앱이 잡아 준 양, 그 꼭대기, 한도를 넘어 창으로 돌린 횟수 */
	u64 outside_used, outside_peak, outside_fails;
};

/* 화면 하나가 내고 놓친 장 */
struct pv_beats {
	atomic64_t flips, late_vblanks, flip_timeouts;
	atomic64_t missed_idle, missed_fence, missed_app;
};

/* 화면 하나. 뜻은 display.c 의 머리에. */
struct pv_pipe {
	struct pv_dev *pv;
	u32 index; /* PV_SCREEN_* */
	struct pv_disp *disp;
	struct pv_beats beats;

	struct drm_plane plane;
	struct drm_crtc crtc;
	struct drm_encoder encoder;
	struct drm_connector conn;

	/* 앱이 알려 준 모니터. 폭이 0 이면 없다. drm->mode_config.mutex */
	u32 width, height, refresh_mhz;

	/* 도는 동안 앱이 그것을 바꾸는 자리. mode_seq 는 앱과 잇는 스레드만 만진다 */
	struct pv_mode *mode;
	struct work_struct mode_work;
	u32 mode_seq;

	/* 박자 */
	struct hrtimer timer;
	spinlock_t clock_lock; /* running, last */
	bool running;
	ktime_t last; /* 마지막으로 알린 vblank 의 때 */

	/* 보낸 장. 커밋하는 스레드만 만진다(DRM 이 한 CRTC 의 커밋을 차례로 돌린다) */
	u32 frame_gen;
	u64 frame; /* 이번 이음에서 보낸 마지막 번호 */
	u64 commit_frame; /* 이번 커밋이 보낸 번호. 0 이면 보내지 않았다 */
	ktime_t commit_asked, commit_sent; /* 그 커밋이 온 때와, 다 그려져 앱에 보낸 때 */

	/* 아직 끝나지 않은 flip. drm->event_lock */
	struct drm_pending_vblank_event *event;
	bool event_armed; /* 집은 때를 기다린다: 앱이 깨워 줘야 한다 */
	u32 event_gen;
	u64 event_frame;
	ktime_t event_asked, event_sent;
	ktime_t event_deadline;
	ktime_t done_at; /* 앞 장이 끝난 vblank */
	u64 done_seq; /* 그 번호 */
};

struct pv_dev {
	struct drm_device drm;
	struct pv_pipe pipes[PV_SCREENS];
	pid_t painter; /* 마지막으로 모니터를 물은 프로그램 = 컴포지터 */

	void *win;
	phys_addr_t win_phys;
	size_t win_size;
	struct pv_ctrl *ctrl;
	struct pv_ctx_slot *slots;
	u64 outside_max; /* 앱이 창 밖에 잡아 줄 가장 큰 총량. 이을 때 정해진다 */
	bool direct; /* 앱이 화면의 버퍼를 앞세운다. 이을 때와 모니터가 바뀔 때 정해진다 */
	bool share; /* 앱이 영상 해독과 나눠 쓸 자원을 안다. 이을 때 정해진다 */

	/* 앱과의 이음. up, gen, sock 은 ring_lock 아래에서 바뀐다. */
	struct task_struct *thread;
	wait_queue_head_t link_wq; /* thread 가 잔다 */
	bool link_kicked, link_changed; /* 앱이 깨웠다, 이음의 상태가 바뀌었다 */
	struct socket *listen;
	struct socket *sock;
	bool up;
	u32 gen;
	u32 tail;
	struct mutex ring_lock;
	wait_queue_head_t wq;
	u32 align;
	u32 capset_size;
	u8 capset[PV_CAPSET_MAX];

	/* 울타리: 아직 안 끝난 것의 목록이 참조를 하나씩 쥔다 */
	spinlock_t fence_lock;
	struct list_head fences;
	atomic_t waiters; /* 앱이 알려 줘야 깨는 것의 수 */
	atomic64_t fence_id;

	/* 창 안의 할당, 자원 번호, 컨텍스트 칸 */
	struct mutex mm_lock;
	struct drm_mm mm;
	struct xarray res;
	u32 res_next;
	u32 freed_head;
	u32 dying; /* 앱이 놓기를 기다리는 자원의 수 */
	DECLARE_BITMAP(slot_used, PV_CTX_MAX);
	u32 slot_destroys[PV_CTX_MAX];

	struct pv_stats stats;
};

/*
 * 자원의 메모리. 창의 한 조각이거나, 앱이 창 밖에 잡아 준 것(outside: node 를 쓰지 않는다). GEM 객체가 없어진 뒤에도 앱이
 * 놓을 때까지 남는다.
 */
struct pv_mem {
	struct drm_mm_node node;
	u64 size;
	bool outside;
	bool shared; /* 앱의 영상 해독도 쓴다. 창 밖에만 있을 수 있다 */
	/* 잡은 프로그램. 무엇이 얼마를 쓰는지 보이는 데만 쓴다 */
	pid_t owner;
	char comm[TASK_COMM_LEN];
	u32 res_id;
	u32 gen;
	bool dying;
};

struct pv_bo {
	struct drm_gem_object base;
	struct pv_mem *mem;
	u32 blob_mem;
};

struct pv_file {
	struct mutex lock;
	u32 slot; /* 0 이면 아직 컨텍스트가 없다 */
	u32 gen;
	bool closed;
	u32 num_rings;
	u64 fence_ctx;
	/* 마지막으로 건 울타리. 자기 전에 지켜보는 데 쓴다(어긋나도 덜 지켜볼 뿐이다) */
	u32 last_ring;
	u64 last_fence;
};

struct pv_fence {
	struct dma_fence base;
	struct pv_dev *pv;
	struct list_head node;
	u32 slot;
	u32 ring;
	bool armed;
};

static inline struct pv_dev *to_pv(struct drm_device *drm)
{
	return container_of(drm, struct pv_dev, drm);
}

static inline struct pv_bo *to_bo(struct drm_gem_object *obj)
{
	return container_of(obj, struct pv_bo, base);
}

/* gpu.c */
int pv_send(struct pv_dev *pv, u32 gen, struct pv_req *req, const void *body);
void pv_arm(struct pv_dev *pv);
struct pv_bo *pv_bo_create(struct pv_dev *pv, size_t size, bool scanout, bool outside, bool shared);
struct pv_fence *pv_to_fence(struct pv_dev *pv, struct dma_fence *f);

/* display.c */
int pv_display_init(struct pv_dev *pv);
void pv_display_set(struct pv_dev *pv, u32 width, u32 height, u32 refresh_mhz);
void pv_mode_check(struct pv_dev *pv, bool linked);
void pv_flip_check(struct pv_dev *pv);
bool pv_is_scanout(struct pv_dev *pv, u32 blob_flags);
int pv_dumb_create(struct drm_file *file, struct drm_device *drm, struct drm_mode_create_dumb *args);

#endif
