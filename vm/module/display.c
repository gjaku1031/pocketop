// SPDX-License-Identifier: GPL-2.0-only
/*
 * 화면 둘: 저마다 커넥터 하나, CRTC 하나, 주 플레인 하나, 제 시계.
 *
 * 첫째는 모니터이다. 앱과 이을 때의 크기로 시작하고, 사람이 모니터를 바꿔 꽂으면 앱이 창에 새 크기를 적는다(pv_mode). 그래도
 * 뽑힌 것으로는 보이지 않고 모드만 바뀐다: 모니터가 사라졌다 나타나면 컴포지터가 창을 옮긴다. 둘째는 폰의 화면이다: 평소에는 빠져 있고, 앱이 창에 크기를 적으면
 * (pv_mode) 꽂히고 0 을 적으면 빠진다. 컴포지터에게는 모니터를 꽂고 뺀 것과 같다. 둘은 서로 기다리지 않는다.
 *
 * 화면에 낼 그림은 창 안의 자원이다. 커밋하면 자원 번호와 놓인 꼴을 앱에 보내고(PV_REQ_FLIP), 앱이 그것을
 * 안드로이드의 화면에 올린다. 진짜 화면이 게스트를 부르는 일은 없다. vblank 는 이 파일의 hrtimer 이고, 위상과
 * 주기만 앱이 창에 적은 값(pv_disp)을 따른다. 그래서 앱이 초당 120번 깨울 필요가 없고, 앱이 가려지거나 죽어도
 * 화면은 제 시계로 간다.
 *
 * flip 은 앱이 그 장을 가져간 것(pv_disp.taken)을 vblank 에서 보고 끝낸다. 그러면 앞 장의 자원은 다시 그려도 된다.
 * 앱이 돌려주지 않아도 flip_timeout_ms 뒤에는 끝낸다: KWin 은 1초를 기다리면 드라이버의 결함으로 본다.
 *
 * 앱이 화면의 버퍼를 앞세워도(PV_HELLO_F_DIRECT) 같다. 진짜 화면은 물러난 그림을 한 박자쯤 더 읽지만, 거기에 다시 그리는
 * 것은 앱의 렌더러가 놓일 때까지 붙잡는다. 여기서 놓임을 기다려 flip 을 끝내면 다음 장을 그만큼 늦게 내게 되어 박자의
 * 반만 나온다.
 *
 * vkms 와 virtio-gpu 의 꼴을 따랐다. 타이머를 끄는 법은 drm_vblank.c 의 vblank 타이머(6.18)와 같다.
 */
#define pr_fmt(fmt) "pocketop_gpu: " fmt

#include <linux/dma-fence-unwrap.h>
#include <linux/math64.h>

#include <drm/drm_atomic.h>
#include <drm/drm_atomic_helper.h>
#include <drm/drm_fourcc.h>
#include <drm/drm_framebuffer.h>
#include <drm/drm_gem_atomic_helper.h>
#include <drm/drm_gem_framebuffer_helper.h>
#include <drm/drm_modes.h>
#include <drm/drm_modeset_helper_vtables.h>
#include <drm/drm_probe_helper.h>
#include <drm/drm_simple_kms_helper.h>
#include <drm/drm_vblank.h>
#include <drm/virtgpu_drm.h>

#include "gpu.h"

static bool flip_on_latch;
module_param(flip_on_latch, bool, 0644);
MODULE_PARM_DESC(flip_on_latch, "complete a flip when the phone latched it (default: when the app took it)");

static uint flip_timeout_ms = 100;
module_param(flip_timeout_ms, uint, 0644);
MODULE_PARM_DESC(flip_timeout_ms, "complete a flip on our own after this long");

static uint vblank_us = 500;
module_param(vblank_us, uint, 0444);
MODULE_PARM_DESC(vblank_us, "length of the vertical blank in the mode; KWin commits this much earlier");

#define PV_PERIOD_MIN (NSEC_PER_SEC / 500)
#define PV_PERIOD_MAX NSEC_PER_SEC

struct pv_plane_state {
	struct drm_plane_state base;
	/* 이 그림을 그린 울타리. 앱이 시간을 재는 데 쓴다 */
	u64 fence;
	u32 fence_ctx, fence_ring;
	ktime_t asked; /* 커밋이 온 때 */
};

static struct pv_pipe *crtc_to_pipe(struct drm_crtc *crtc)
{
	return container_of(crtc, struct pv_pipe, crtc);
}

/* ---- 박자 ---- */

/* 앱이 적은 박자. 아직 없거나 쓰는 중에 앱이 죽었으면 거짓 */
static bool pv_app_clock(const struct pv_disp *disp, u64 *at, u64 *period)
{
	int i;

	for (i = 0; i < 4; i++) {
		const u32 seq = virt_load_acquire(&disp->clock_seq);

		*at = READ_ONCE(disp->vblank_ns);
		*period = READ_ONCE(disp->period_ns);
		virt_rmb();
		if (!(seq & 1) && READ_ONCE(disp->clock_seq) == seq)
			return *at && *period >= PV_PERIOD_MIN && *period <= PV_PERIOD_MAX;
	}
	return false;
}

static u64 pv_mode_period(struct pv_pipe *pipe)
{
	const int ns = READ_ONCE(pipe->crtc.dev->vblank[pipe->index].framedur_ns);

	return clamp_t(u64, ns, PV_PERIOD_MIN, PV_PERIOD_MAX);
}

/* after 다음의 vblank. 박자가 조금 옮겨져도 두 vblank 가 붙지 않게 4분의 1 박자는 띄운다. */
static ktime_t pv_next_vblank(struct pv_pipe *pipe, ktime_t after)
{
	u64 at, period;
	s64 from, n;

	if (!pv_app_clock(pipe->disp, &at, &period)) {
		at = pipe->last;
		period = pv_mode_period(pipe);
	}
	from = after + period / 4 - at;
	n = div64_s64(from, period);
	if (from < 0 && n * (s64)period != from)
		n--;
	return at + (n + 1) * period;
}

static void pv_pipe_check(struct pv_pipe *pipe);

static enum hrtimer_restart pv_vblank_timer(struct hrtimer *timer)
{
	struct pv_pipe *pipe = container_of(timer, struct pv_pipe, timer);
	const ktime_t now = ktime_get();
	unsigned long flags;
	ktime_t next;

	spin_lock_irqsave(&pipe->clock_lock, flags);
	/* 그 사이에 껐거나, 껐다 다시 켜서 새로 걸렸다 */
	if (!pipe->running || hrtimer_is_queued(timer)) {
		spin_unlock_irqrestore(&pipe->clock_lock, flags);
		return HRTIMER_NORESTART;
	}
	pipe->last = hrtimer_get_expires(timer);
	next = pv_next_vblank(pipe, max(now, pipe->last));
	if (ktime_to_ns(ktime_sub(now, pipe->last)) > (s64)pv_mode_period(pipe) / 2)
		atomic64_inc(&pipe->beats.late_vblanks);
	hrtimer_set_expires(timer, next);
	spin_unlock_irqrestore(&pipe->clock_lock, flags);

	drm_crtc_handle_vblank(&pipe->crtc);
	pv_pipe_check(pipe);
	return HRTIMER_RESTART;
}

static int pv_enable_vblank(struct drm_crtc *crtc)
{
	struct pv_pipe *pipe = crtc_to_pipe(crtc);
	unsigned long flags;

	spin_lock_irqsave(&pipe->clock_lock, flags);
	pipe->running = true;
	hrtimer_start(&pipe->timer, pv_next_vblank(pipe, ktime_get()), HRTIMER_MODE_ABS);
	spin_unlock_irqrestore(&pipe->clock_lock, flags);
	return 0;
}

/* DRM 의 vblank 잠금을 쥔 채로 불린다. 도는 타이머가 그 잠금을 기다릴 수 있어 끝나기를 기다리지 않는다. */
static void pv_disable_vblank(struct drm_crtc *crtc)
{
	struct pv_pipe *pipe = crtc_to_pipe(crtc);
	unsigned long flags;

	spin_lock_irqsave(&pipe->clock_lock, flags);
	pipe->running = false;
	spin_unlock_irqrestore(&pipe->clock_lock, flags);
	hrtimer_try_to_cancel(&pipe->timer);
}

/* 가장 최근 vblank 의 때. 타이머가 멈춰 있던 동안의 것은 셈으로 안다. */
static bool pv_vblank_timestamp(struct drm_crtc *crtc, int *max_error, ktime_t *time, bool in_irq)
{
	struct pv_pipe *pipe = crtc_to_pipe(crtc);
	const ktime_t now = ktime_get();
	unsigned long flags;

	spin_lock_irqsave(&pipe->clock_lock, flags);
	if (!pipe->running) {
		u64 at, period;

		if (!pv_app_clock(pipe->disp, &at, &period)) {
			at = pipe->last;
			period = pv_mode_period(pipe);
		}
		if (now > (ktime_t)at)
			at += div64_u64(now - at, period) * period;
		if ((ktime_t)at > pipe->last && (ktime_t)at <= now)
			pipe->last = at;
	}
	*time = pipe->last;
	spin_unlock_irqrestore(&pipe->clock_lock, flags);
	*max_error = 0;
	return true;
}

/* ---- flip ---- */

/* drm->event_lock 을 쥔 채로 부른다 */
static bool pv_flip_done(struct pv_pipe *pipe)
{
	struct pv_dev *pv = pipe->pv;
	const __u64 *seen = pipe->event_armed ? &pipe->disp->latched : &pipe->disp->taken;

	/* 보낸 것이 없거나 앱이 없어졌으면 기다릴 것도 없다 */
	if (!pipe->event_frame || !READ_ONCE(pv->up) || READ_ONCE(pv->gen) != pipe->event_gen)
		return true;
	if (virt_load_acquire(seen) >= pipe->event_frame)
		return true;
	if (ktime_before(ktime_get(), pipe->event_deadline))
		return false;
	atomic64_inc(&pipe->beats.flip_timeouts);
	return true;
}

/*
 * 앞 장이 끝난 vblank 와 이 장이 끝난 vblank 사이의 빈 박자를 까닭대로 센다. 오래 쉰 것은 놓친 것이 아니다.
 *   missed_idle   커밋이 없었다: 컴포지터가 늦었거나 그릴 것이 없었다
 *   missed_fence  커밋은 왔는데 그림이 덜 그려졌다
 *   missed_app    그림을 보냈는데 앱이 vblank 까지 가져가지 않았다
 * drm->event_lock 을 쥔 채로 부른다
 */
static void pv_count_missed(struct pv_pipe *pipe)
{
	const u64 period = pv_mode_period(pipe);
	const ktime_t at = READ_ONCE(pipe->last);
	const u64 beats = div64_u64(max_t(s64, at - pipe->done_at, 0) + period / 2, period);

	if (pipe->event_frame && pipe->done_at && beats > 1 && beats <= 12) {
		const s64 app = div64_s64(at - pipe->event_sent, period);
		const s64 all = div64_s64(at - pipe->event_asked, period);

		atomic64_add(max_t(s64, app, 0), &pipe->beats.missed_app);
		atomic64_add(max_t(s64, all - app, 0), &pipe->beats.missed_fence);
		atomic64_add(max_t(s64, beats - 1 - all, 0), &pipe->beats.missed_idle);
	}
	pipe->done_at = at;
}

/*
 * vblank 마다, 그리고 앱이 깨울 때 부른다. vblank 바로 뒤에 앱이 가져간 장은 아직 그 박자에 보일 수 있어 다음 vblank 까지
 * 미루지 않는다. 대신 한 vblank 에는 한 장만 끝낸다: 두 장을 끝내면 같은 때가 두 번 나가고, 컴포지터가 한 박자에
 * 두 장을 보내 앞 장은 보이지 못한다.
 */
static void pv_pipe_check(struct pv_pipe *pipe)
{
	struct pv_dev *pv = pipe->pv;
	unsigned long flags;

	spin_lock_irqsave(&pv->drm.event_lock, flags);
	if (pipe->event && drm_crtc_vblank_count(&pipe->crtc) != pipe->done_seq && pv_flip_done(pipe)) {
		drm_crtc_send_vblank_event(&pipe->crtc, pipe->event);
		pipe->done_seq = drm_crtc_vblank_count(&pipe->crtc);
		pv_count_missed(pipe);
		pipe->event = NULL;
		if (pipe->event_armed)
			atomic_dec(&pv->waiters);
		pipe->event_armed = false;
		drm_crtc_vblank_put(&pipe->crtc);
	}
	spin_unlock_irqrestore(&pv->drm.event_lock, flags);
}

void pv_flip_check(struct pv_dev *pv)
{
	u32 i;

	for (i = 0; i < PV_SCREENS; i++)
		pv_pipe_check(&pv->pipes[i]);
}

/*
 * 컴포지터가 화면에 내려고 만드는 그림인가. 자원은 렌더 노드로 만들어져 쓰임을 모르므로, 모니터를 물은 프로그램이
 * 내보내려고 만드는 것을 그것으로 본다. 틀려도 앱이 크기를 보고 거르고, 남는 것은 버퍼 한 장의 낭비다.
 */
bool pv_is_scanout(struct pv_dev *pv, u32 blob_flags)
{
	return READ_ONCE(pv->direct) && (blob_flags & VIRTGPU_BLOB_FLAG_USE_SHAREABLE) &&
	       READ_ONCE(pv->painter) == current->tgid;
}

/* ---- 플레인 ---- */

static struct pv_plane_state *to_pv_state(struct drm_plane_state *state)
{
	return container_of(state, struct pv_plane_state, base);
}

static void pv_plane_reset(struct drm_plane *plane)
{
	struct pv_plane_state *state = kzalloc(sizeof(*state), GFP_KERNEL);

	if (plane->state) {
		__drm_atomic_helper_plane_destroy_state(plane->state);
		kfree(to_pv_state(plane->state));
	}
	__drm_atomic_helper_plane_reset(plane, state ? &state->base : NULL);
}

static struct drm_plane_state *pv_plane_duplicate(struct drm_plane *plane)
{
	struct pv_plane_state *state = kzalloc(sizeof(*state), GFP_KERNEL);

	if (!state)
		return NULL;
	__drm_atomic_helper_plane_duplicate_state(plane, &state->base);
	return &state->base;
}

static void pv_plane_destroy_state(struct drm_plane *plane, struct drm_plane_state *state)
{
	__drm_atomic_helper_plane_destroy_state(state);
	kfree(to_pv_state(state));
}

static const struct drm_plane_funcs pv_plane_funcs = {
	.update_plane = drm_atomic_helper_update_plane,
	.disable_plane = drm_atomic_helper_disable_plane,
	.destroy = drm_plane_cleanup,
	.reset = pv_plane_reset,
	.atomic_duplicate_state = pv_plane_duplicate,
	.atomic_destroy_state = pv_plane_destroy_state,
};

/* 앱은 화면과 같은 크기의 그림만 받는다. 늘리거나 잘라 놓는 것은 컴포지터가 GPU 로 한다. */
static int pv_plane_check(struct drm_plane *plane, struct drm_atomic_state *state)
{
	struct drm_plane_state *new = drm_atomic_get_new_plane_state(state, plane);
	struct drm_crtc_state *crtc_state;

	if (!new->crtc)
		return 0;
	crtc_state = drm_atomic_get_crtc_state(state, new->crtc);
	if (IS_ERR(crtc_state))
		return PTR_ERR(crtc_state);
	return drm_atomic_helper_check_plane_state(new, crtc_state, DRM_PLANE_NO_SCALING,
						   DRM_PLANE_NO_SCALING, false, true);
}

static int pv_plane_prepare(struct drm_plane *plane, struct drm_plane_state *new)
{
	struct pv_dev *pv = to_pv(plane->dev);
	struct pv_plane_state *state = to_pv_state(new);
	struct dma_fence_unwrap iter;
	struct dma_fence *part;
	int ret = drm_gem_plane_helper_prepare_fb(plane, new);

	state->asked = ktime_get();
	if (ret || !new->fence)
		return ret;
	dma_fence_unwrap_for_each(part, &iter, new->fence) {
		const struct pv_fence *f = pv_to_fence(pv, part);

		if (f && f->base.seqno > state->fence) {
			state->fence = f->base.seqno;
			state->fence_ctx = f->slot;
			state->fence_ring = f->ring;
		}
	}
	return 0;
}

/* 울타리를 다 기다린 뒤에 불린다 */
static void pv_plane_update(struct drm_plane *plane, struct drm_atomic_state *atomic)
{
	struct pv_pipe *pipe = container_of(plane, struct pv_pipe, plane);
	struct pv_dev *pv = pipe->pv;
	const struct drm_plane_state *state = plane->state;
	const struct drm_framebuffer *fb = state->fb;
	const struct pv_plane_state *extra = to_pv_state(plane->state);
	const u32 gen = READ_ONCE(pv->gen);
	const struct pv_mem *mem;
	struct pv_flip flip;
	struct pv_req req = { .type = PV_REQ_FLIP, .body_len = sizeof(flip) };

	if (!fb || !state->visible)
		return;
	mem = to_bo(fb->obj[0])->mem;
	/* 앱이 다시 떴으면 옛 자원은 앱이 모른다 */
	if (mem->gen != gen)
		return;
	if (pipe->frame_gen != gen) {
		pipe->frame_gen = gen;
		pipe->frame = 0;
	}
	flip = (struct pv_flip){
		.width = drm_rect_width(&state->dst),
		.height = drm_rect_height(&state->dst),
		.stride = fb->pitches[0],
		.offset = fb->offsets[0] + (state->src.y1 >> 16) * fb->pitches[0] +
			  (state->src.x1 >> 16) * fb->format->cpp[0],
		.guest_ns = ktime_get_ns(),
		.fence = extra->fence,
		.fence_ctx = extra->fence_ctx,
		.fence_ring = extra->fence_ring,
	};
	req.res_id = mem->res_id;
	req.arg0 = pipe->frame + 1;
	req.arg1 = pipe->index;
	if (pv_send(pv, gen, &req, &flip))
		return;
	pipe->commit_frame = ++pipe->frame;
	pipe->commit_asked = extra->asked;
	pipe->commit_sent = flip.guest_ns;
	atomic64_inc(&pipe->beats.flips);
}

static const struct drm_plane_helper_funcs pv_plane_helper_funcs = {
	.prepare_fb = pv_plane_prepare,
	.atomic_check = pv_plane_check,
	.atomic_update = pv_plane_update,
};

/* ---- CRTC ---- */

static const struct drm_crtc_funcs pv_crtc_funcs = {
	.set_config = drm_atomic_helper_set_config,
	.destroy = drm_crtc_cleanup,
	.page_flip = drm_atomic_helper_page_flip,
	.reset = drm_atomic_helper_crtc_reset,
	.atomic_duplicate_state = drm_atomic_helper_crtc_duplicate_state,
	.atomic_destroy_state = drm_atomic_helper_crtc_destroy_state,
	.enable_vblank = pv_enable_vblank,
	.disable_vblank = pv_disable_vblank,
	.get_vblank_timestamp = pv_vblank_timestamp,
};

static void pv_crtc_enable(struct drm_crtc *crtc, struct drm_atomic_state *state)
{
	drm_crtc_vblank_on(crtc);
}

static void pv_crtc_disable(struct drm_crtc *crtc, struct drm_atomic_state *state)
{
	struct drm_pending_vblank_event *event = crtc->state->event;

	drm_crtc_vblank_off(crtc);
	/* 꺼지는 커밋에는 flush 도 vblank 도 없다. 여기서 끝내지 않으면 커널이 10초를 기다리다 포기한다. */
	if (!event || crtc->state->active)
		return;
	crtc->state->event = NULL;
	spin_lock_irq(&crtc->dev->event_lock);
	drm_crtc_send_vblank_event(crtc, event);
	spin_unlock_irq(&crtc->dev->event_lock);
}

static void pv_crtc_begin(struct drm_crtc *crtc, struct drm_atomic_state *state)
{
	crtc_to_pipe(crtc)->commit_frame = 0;
}

static void pv_crtc_flush(struct drm_crtc *crtc, struct drm_atomic_state *state)
{
	struct pv_pipe *pipe = crtc_to_pipe(crtc);
	struct pv_dev *pv = pipe->pv;
	struct drm_pending_vblank_event *event = crtc->state->event;

	if (!event)
		return;
	crtc->state->event = NULL;

	spin_lock_irq(&pv->drm.event_lock);
	if (WARN_ON(pipe->event) || drm_crtc_vblank_get(crtc)) {
		drm_crtc_send_vblank_event(crtc, event);
	} else {
		pipe->event = event;
		pipe->event_gen = pipe->frame_gen;
		pipe->event_frame = pipe->commit_frame;
		pipe->event_asked = pipe->commit_asked;
		pipe->event_sent = pipe->commit_sent;
		pipe->event_deadline = ktime_add_ms(ktime_get(), flip_timeout_ms);
		pipe->event_armed = flip_on_latch;
		if (pipe->event_armed) {
			atomic_inc(&pv->waiters);
			pv_arm(pv);
		}
	}
	spin_unlock_irq(&pv->drm.event_lock);
}

/* 앱의 버퍼가 정해져 있으니 다른 크기는 없다 */
static enum drm_mode_status pv_crtc_mode_valid(struct drm_crtc *crtc, const struct drm_display_mode *mode)
{
	const struct pv_pipe *pipe = crtc_to_pipe(crtc);

	return mode->hdisplay == READ_ONCE(pipe->width) && mode->vdisplay == READ_ONCE(pipe->height) ? MODE_OK :
													 MODE_BAD;
}

static const struct drm_crtc_helper_funcs pv_crtc_helper_funcs = {
	.mode_valid = pv_crtc_mode_valid,
	.atomic_enable = pv_crtc_enable,
	.atomic_disable = pv_crtc_disable,
	.atomic_begin = pv_crtc_begin,
	.atomic_flush = pv_crtc_flush,
};

/* 켠 뒤에 그림을 낸다. 끝은 vblank 가 아니라 우리의 flip 으로 안다. */
static void pv_commit_tail(struct drm_atomic_state *state)
{
	struct drm_device *drm = state->dev;

	drm_atomic_helper_commit_modeset_disables(drm, state);
	drm_atomic_helper_commit_modeset_enables(drm, state);
	drm_atomic_helper_commit_planes(drm, state, DRM_PLANE_COMMIT_ACTIVE_ONLY);
	drm_atomic_helper_fake_vblank(state);
	drm_atomic_helper_commit_hw_done(state);
	drm_atomic_helper_wait_for_flip_done(drm, state);
	drm_atomic_helper_cleanup_planes(drm, state);
}

static const struct drm_mode_config_helper_funcs pv_mode_helper_funcs = {
	.atomic_commit_tail = pv_commit_tail,
};

static const struct drm_mode_config_funcs pv_mode_funcs = {
	.fb_create = drm_gem_fb_create,
	.atomic_check = drm_atomic_helper_check,
	.atomic_commit = drm_atomic_helper_commit,
};

/* ---- 커넥터 ---- */

static struct pv_pipe *conn_to_pipe(struct drm_connector *conn)
{
	return container_of(conn, struct pv_pipe, conn);
}

static int pv_conn_modes(struct drm_connector *conn)
{
	const struct pv_pipe *pipe = conn_to_pipe(conn);
	const u64 period = div_u64(1000ull * NSEC_PER_SEC, max(pipe->refresh_mhz, 1u));
	const u64 blank = min(vblank_us * 1000ull, period / 2);
	struct drm_display_mode *mode;

	if (!pipe->width)
		return 0;
	mode = drm_mode_create(conn->dev);
	if (!mode)
		return 0;
	mode->hdisplay = pipe->width;
	mode->hsync_start = mode->hdisplay + 48;
	mode->hsync_end = mode->hsync_start + 32;
	mode->htotal = mode->hdisplay + 160;
	mode->vdisplay = pipe->height;
	mode->vsync_start = mode->vdisplay + 3;
	mode->vsync_end = mode->vsync_start + 5;
	mode->vtotal = mode->vdisplay + max_t(u32, div64_u64(pipe->height * blank, period - blank), 13);
	mode->clock = DIV_ROUND_CLOSEST_ULL((u64)mode->htotal * mode->vtotal * pipe->refresh_mhz, 1000000);
	mode->type = DRM_MODE_TYPE_DRIVER | DRM_MODE_TYPE_PREFERRED;
	drm_mode_set_name(mode);
	drm_mode_probed_add(conn, mode);
	return 1;
}

static enum drm_connector_status pv_conn_detect(struct drm_connector *conn, bool force)
{
	return conn_to_pipe(conn)->width ? connector_status_connected : connector_status_disconnected;
}

/* DRM 의 주인만 여기까지 온다 */
static int pv_conn_fill_modes(struct drm_connector *conn, u32 max_width, u32 max_height)
{
	struct pv_dev *pv = to_pv(conn->dev);

	WRITE_ONCE(pv->painter, current->tgid);
	WRITE_ONCE(pv->painter_born, current->group_leader->start_boottime);
	return drm_helper_probe_single_connector_modes(conn, max_width, max_height);
}

static const struct drm_connector_helper_funcs pv_conn_helper_funcs = {
	.get_modes = pv_conn_modes,
};

static const struct drm_connector_funcs pv_conn_funcs = {
	.detect = pv_conn_detect,
	.fill_modes = pv_conn_fill_modes,
	.destroy = drm_connector_cleanup,
	.reset = drm_atomic_helper_connector_reset,
	.atomic_duplicate_state = drm_atomic_helper_connector_duplicate_state,
	.atomic_destroy_state = drm_atomic_helper_connector_destroy_state,
};

static void pv_pipe_set(struct pv_pipe *pipe, u32 width, u32 height, u32 refresh_mhz)
{
	struct drm_device *drm = &pipe->pv->drm;
	bool changed;

	mutex_lock(&drm->mode_config.mutex);
	changed = pipe->width != width || pipe->height != height || pipe->refresh_mhz != refresh_mhz;
	pipe->width = width;
	pipe->height = height;
	pipe->refresh_mhz = refresh_mhz;
	mutex_unlock(&drm->mode_config.mutex);
	if (!changed)
		return;
	if (width)
		pr_info("%s화면 %ux%u, %u.%03uHz\n", pipe->index ? "둘째 " : "", width, height, refresh_mhz / 1000,
			refresh_mhz % 1000);
	else if (pipe->index)
		pr_info("둘째 화면 없음\n");
	/* 이어짐이 바뀌면 이 안에서 알린다. 크기만 바뀐 것은 우리가 알린다. */
	if (!drm_connector_helper_hpd_irq_event(&pipe->conn))
		drm_kms_helper_hotplug_event(drm);
}

/* 앱이 이어졌다. 끊길 때는 부르지 않는다: 모니터가 사라졌다 나타나면 컴포지터가 창을 옮긴다. */
void pv_display_set(struct pv_dev *pv, u32 width, u32 height, u32 refresh_mhz)
{
	/* 지난 이음에서 바꾸던 것이 아래의 크기를 덮지 않게 */
	cancel_work_sync(&pv->pipes[PV_SCREEN_MAIN].mode_work);
	pv_pipe_set(&pv->pipes[PV_SCREEN_MAIN], width, height, refresh_mhz);
}

/* ---- 도는 동안 바꾸기 ---- */

static void pv_mode_work(struct work_struct *work)
{
	struct pv_pipe *pipe = container_of(work, struct pv_pipe, mode_work);
	struct pv_dev *pv = pipe->pv;
	const struct pv_mode *mode = pipe->mode;
	u32 seq, width, height, refresh_mhz, flags;

	/* 앱이 쓰는 중이면 다 쓴 뒤에 앱이 깨우고, 그때 다시 온다 */
	seq = virt_load_acquire(&mode->seq);
	width = READ_ONCE(mode->width);
	height = READ_ONCE(mode->height);
	refresh_mhz = READ_ONCE(mode->refresh_mhz);
	flags = READ_ONCE(mode->flags);
	virt_rmb();
	if ((seq & 1) || READ_ONCE(mode->seq) != seq)
		return;
	if (!width || !height || width > pv->drm.mode_config.max_width || height > pv->drm.mode_config.max_height ||
	    !refresh_mhz)
		width = height = refresh_mhz = 0;
	if (pipe->index == PV_SCREEN_MAIN) {
		if (!width) /* 막 이어져 비어 있거나 틀렸다. 모니터는 빠지지 않는다 */
			return;
		/* 컴포지터가 새 크기를 보고 만드는 그림부터다 */
		WRITE_ONCE(pv->direct, flags & PV_MODE_F_DIRECT);
	}
	pv_pipe_set(pipe, width, height, refresh_mhz);
}

/*
 * 앱이 화면을 바꿨으면 그대로 한다. 앱과 잇는 스레드에서 부른다. 꽂고 빼는 것은 커밋이 쥔 잠금을 기다릴 수 있고 커밋은 이
 * 스레드가 알려 줄 울타리를 기다리므로 여기서 하지 않고 넘긴다. linked 는 방금 이어진 때: 지난 이음의 것을 잊는다.
 */
void pv_mode_check(struct pv_dev *pv, bool linked)
{
	u32 i;

	for (i = 0; i < PV_SCREENS; i++) {
		struct pv_pipe *pipe = &pv->pipes[i];
		const u32 seq = virt_load_acquire(&pipe->mode->seq);

		if (!linked && seq == pipe->mode_seq)
			continue;
		pipe->mode_seq = seq;
		queue_work(system_unbound_wq, &pipe->mode_work);
	}
}

/* ---- CPU 로 그리는 버퍼 ---- */

int pv_dumb_create(struct drm_file *file, struct drm_device *drm, struct drm_mode_create_dumb *args)
{
	struct pv_dev *pv = to_pv(drm);
	struct pv_bo *bo;
	int ret;

	args->pitch = ALIGN(DIV_ROUND_UP(args->width * args->bpp, 8), 64);
	args->size = ALIGN((u64)args->pitch * args->height, pv->align);
	if (!args->size || args->size > pv->win_size)
		return -EINVAL;
	bo = pv_bo_create(pv, args->size, false, false, false);
	if (IS_ERR(bo))
		return PTR_ERR(bo);
	ret = drm_gem_handle_create(file, &bo->base, &args->handle);
	drm_gem_object_put(&bo->base);
	return ret;
}

/* ---- 처음 ---- */

static int pv_pipe_init(struct pv_dev *pv, u32 index)
{
	/* 안드로이드의 버퍼(R8G8B8A8)와 바이트 순서가 같은 것만. 다른 것을 알리면 앱이 색을 바꿔 옮겨야 한다. */
	static const u32 formats[] = { DRM_FORMAT_XBGR8888, DRM_FORMAT_ABGR8888 };
	static const u64 modifiers[] = { DRM_FORMAT_MOD_LINEAR, DRM_FORMAT_MOD_INVALID };
	struct drm_device *drm = &pv->drm;
	struct pv_pipe *pipe = &pv->pipes[index];
	int ret;

	pipe->pv = pv;
	pipe->index = index;
	INIT_WORK(&pipe->mode_work, pv_mode_work);
	spin_lock_init(&pipe->clock_lock);
	hrtimer_init(&pipe->timer, CLOCK_MONOTONIC, HRTIMER_MODE_ABS);
	pipe->timer.function = pv_vblank_timer;

	ret = drm_universal_plane_init(drm, &pipe->plane, BIT(index), &pv_plane_funcs, formats, ARRAY_SIZE(formats),
				       modifiers, DRM_PLANE_TYPE_PRIMARY, NULL);
	if (ret)
		return ret;
	drm_plane_helper_add(&pipe->plane, &pv_plane_helper_funcs);
	ret = drm_crtc_init_with_planes(drm, &pipe->crtc, &pipe->plane, NULL, &pv_crtc_funcs, NULL);
	if (ret)
		return ret;
	drm_crtc_helper_add(&pipe->crtc, &pv_crtc_helper_funcs);
	ret = drm_simple_encoder_init(drm, &pipe->encoder, DRM_MODE_ENCODER_VIRTUAL);
	if (ret)
		return ret;
	pipe->encoder.possible_crtcs = BIT(index);
	ret = drm_connector_init(drm, &pipe->conn, &pv_conn_funcs, DRM_MODE_CONNECTOR_VIRTUAL);
	if (ret)
		return ret;
	drm_connector_helper_add(&pipe->conn, &pv_conn_helper_funcs);
	pipe->conn.polled = DRM_CONNECTOR_POLL_HPD;
	return drm_connector_attach_encoder(&pipe->conn, &pipe->encoder);
}

int pv_display_init(struct pv_dev *pv)
{
	struct drm_device *drm = &pv->drm;
	int ret = drmm_mode_config_init(drm);
	u32 i;

	if (ret)
		return ret;
	drm->mode_config.min_width = 1;
	drm->mode_config.min_height = 1;
	drm->mode_config.max_width = 8192;
	drm->mode_config.max_height = 8192;
	drm->mode_config.preferred_depth = 24;
	drm->mode_config.funcs = &pv_mode_funcs;
	drm->mode_config.helper_private = &pv_mode_helper_funcs;
	/* 때를 셈으로 알 수 있으니 아무도 기다리지 않으면 바로 타이머를 끈다 */
	drm->vblank_disable_immediate = true;

	for (i = 0; i < PV_SCREENS; i++) {
		ret = pv_pipe_init(pv, i);
		if (ret)
			return ret;
	}
	ret = drm_vblank_init(drm, PV_SCREENS);
	if (ret)
		return ret;
	drm_mode_config_reset(drm);
	return 0;
}
