/* SPDX-License-Identifier: MIT */
/*
 * 컨텍스트(게스트 프로그램 하나)마다 도는 일꾼.
 *
 * virglrenderer 의 vkr_context_* 는 한 컨텍스트를 한 스레드에서 부르게 되어 있다. 나눠 두면 한
 * 프로그램이 오래 막혀도(파이프라인 컴파일, vkWaitRingSeqno) 다른 프로그램과 배차가 멈추지 않는다.
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "host.h"
#include "vkr_context.h"

static struct pv_host *g_retire_host;

/* virglrenderer 의 큐 스레드와 일꾼이 부른다. 컨텍스트가 사는 동안에만 불린다. */
static void retire_fence(uint32_t ctx_id, uint32_t ring, uint64_t fence)
{
	pv_ctx_retire(atomic_load(&g_retire_host->ctx[ctx_id]), ring, fence);
}

struct pv_job *pv_job_new(enum pv_job_type type, uint32_t cmd_size)
{
	struct pv_job *job = calloc(1, sizeof(*job) + cmd_size);

	if (job) {
		job->type = type;
		job->size = cmd_size;
	}
	return job;
}

static void publish_done(struct pv_ctx *ctx, uint32_t ring, uint64_t fence)
{
	struct pv_ctx_slot *slot = &ctx->host->slots[ctx->id];
	uint64_t old = atomic_load(&ctx->done[ring]);

	/* 끝난 순서가 뒤바뀌어 불려도 번호가 뒤로 가지 않게 한다 */
	do {
		if (old >= fence)
			return;
	} while (!atomic_compare_exchange_weak(&ctx->done[ring], &old, fence));

	/* 창에도 큰 쪽만 남긴다. 게스트가 망가뜨려도 게스트의 울타리만 틀린다. */
	__u64 seen = __atomic_load_n(&slot->done[ring], __ATOMIC_RELAXED);
	while (seen < fence &&
	       !__atomic_compare_exchange_n(&slot->done[ring], &seen, fence, true,
					    __ATOMIC_RELEASE, __ATOMIC_RELAXED))
		;
}

static void remember_time(struct pv_ctx *ctx, const struct pv_job *job)
{
	pthread_mutex_lock(&ctx->time_mutex);
	ctx->times[job->fence % PV_TIMES] =
		(struct pv_fence_time){ job->fence, job->read_ns, pv_now_ns(), 0 };
	pthread_mutex_unlock(&ctx->time_mutex);
}

static void record_frame(struct pv_ctx *ctx, uint64_t fence)
{
	struct pv_host *host = ctx->host;
	const uint64_t now = pv_now_ns();
	struct pv_fence_time time;

	pthread_mutex_lock(&ctx->time_mutex);
	time = ctx->times[fence % PV_TIMES];
	if (time.fence == fence)
		ctx->times[fence % PV_TIMES].done_ns = now;
	pthread_mutex_unlock(&ctx->time_mutex);
	if (time.fence != fence)
		return;
	pthread_mutex_lock(&host->frame_mutex);
	host->frames[host->frame_tail++ % PV_FRAMES] = (struct pocketop_venus_frame){
		.queued_us = (uint32_t)((time.queued_ns - time.read_ns) / 1000),
		.gpu_us = (uint32_t)((now - time.queued_ns) / 1000),
	};
	if (host->frame_tail - host->frame_head > PV_FRAMES)
		host->frame_head = host->frame_tail - PV_FRAMES;
	pthread_mutex_unlock(&host->frame_mutex);
}

uint64_t pv_ctx_fence_done_ns(struct pv_ctx *ctx, uint64_t fence)
{
	struct pv_fence_time time;

	pthread_mutex_lock(&ctx->time_mutex);
	time = ctx->times[fence % PV_TIMES];
	pthread_mutex_unlock(&ctx->time_mutex);
	return time.fence == fence ? time.done_ns : 0;
}

void pv_ctx_retire(struct pv_ctx *ctx, uint32_t ring, uint64_t fence)
{
	if (ring >= PV_CTX_RINGS)
		return;
	publish_done(ctx, ring, fence);
	if (ring)
		record_frame(ctx, fence);
	atomic_fetch_add(&ctx->host->fences, 1);
	pv_notify_guest(ctx->host, false);
}

static void release_all_fences(struct pv_ctx *ctx)
{
	for (uint32_t i = 0; i < PV_CTX_RINGS; i++)
		publish_done(ctx, i, UINT64_MAX);
}

/* 더 실행하지 않는다. 상태를 먼저 적어야 게스트가 남은 울타리를 오류로 끝낸다. */
static void mark_dead(struct pv_ctx *ctx, const char *why)
{
	if (atomic_exchange(&ctx->dead, true))
		return;
	pv_log(ctx->host, "컨텍스트 %u (%s) 를 멈춤: %s", ctx->id, ctx->name, why);
	atomic_fetch_add(&ctx->host->dead_contexts, 1);
	__atomic_store_n(&ctx->host->slots[ctx->id].state, PV_CTX_DEAD, __ATOMIC_RELEASE);
	release_all_fences(ctx);
	pv_notify_guest(ctx->host, true);
}

static struct pv_job *take_job(struct pv_ctx *ctx, bool *overflow)
{
	struct pv_job *job;

	pthread_mutex_lock(&ctx->mutex);
	while (!ctx->first)
		pthread_cond_wait(&ctx->cond, &ctx->mutex);
	job = ctx->first;
	ctx->first = job->next;
	if (!ctx->first)
		ctx->last = &ctx->first;
	ctx->queued_bytes -= job->size;
	*overflow = ctx->overflow;
	pthread_mutex_unlock(&ctx->mutex);
	return job;
}

static void run_job(struct pv_ctx *ctx, struct vkr_context *vkr, struct pv_job *job)
{
	switch (job->type) {
	case PV_JOB_SUBMIT:
		if (job->size && !vkr_context_submit_cmd(vkr, job->cmd, job->size)) {
			mark_dead(ctx, "Venus 명령이 틀림");
		} else if (job->has_fence) {
			remember_time(ctx, job);
			if (!vkr_context_submit_fence(vkr, 0, job->ring, job->fence))
				mark_dead(ctx, "울타리를 달 타임라인이 없음");
		}
		break;
	case PV_JOB_ATTACH:
		if (!vkr_context_import_host_range(vkr, job->res->id, &job->res->range))
			mark_dead(ctx, "자원을 붙이지 못함");
		break;
	case PV_JOB_DETACH:
		vkr_context_destroy_resource(vkr, job->res_id);
		break;
	case PV_JOB_DESTROY:
		break;
	}
}

static void *ctx_thread(void *arg)
{
	struct pv_ctx *ctx = arg;
	struct pv_host *host = ctx->host;
	struct pv_ctx_slot *slot = &host->slots[ctx->id];
	struct vkr_context *vkr;
	bool destroy = false;
	char thread_name[16];

	snprintf(thread_name, sizeof(thread_name), "pv-ctx-%u", ctx->id);
	pthread_setname_np(pthread_self(), thread_name);

	vkr = vkr_context_create(ctx->id, retire_fence, strlen(ctx->name), ctx->name);
	if (!vkr)
		mark_dead(ctx, "렌더러 컨텍스트를 만들지 못함");

	while (!destroy) {
		bool overflow;
		struct pv_job *job = take_job(ctx, &overflow);

		if (overflow)
			mark_dead(ctx, "밀린 명령이 너무 많음");
		destroy = job->type == PV_JOB_DESTROY;
		if (!atomic_load(&ctx->dead))
			run_job(ctx, vkr, job);
		if (job->res)
			pv_res_unref(job->res);
		free(job);
	}

	/* 여기서 GPU 를 기다리고, 들인 메모리를 모두 놓는다 */
	if (vkr)
		vkr_context_destroy(vkr);
	release_all_fences(ctx);
	pv_log(host, "컨텍스트 %u (%s) 끝", ctx->id, ctx->name);
	atomic_fetch_sub(&host->live_ctx, 1);

	/* 게스트가 이 숫자를 보면 번호를 다시 쓴다. 그때 배차가 finished 를 볼 수 있어야 한다. */
	const uint32_t destroyed = ++host->destroyed[ctx->id];
	atomic_store(&ctx->finished, true);
	__atomic_store_n(&slot->destroyed, destroyed, __ATOMIC_RELEASE);
	pv_notify_guest(host, false);
	return NULL;
}

struct pv_ctx *pv_ctx_start(struct pv_host *host, uint32_t id, const char *name, uint32_t name_len)
{
	struct pv_ctx *ctx = calloc(1, sizeof(*ctx));

	if (!ctx)
		return NULL;
	ctx->host = host;
	ctx->id = id;
	ctx->last = &ctx->first;
	for (uint32_t i = 0; i < name_len && i < PV_NAME_MAX; i++)
		ctx->name[i] = name[i] >= 0x20 && name[i] < 0x7f ? name[i] : '?';
	pthread_mutex_init(&ctx->mutex, NULL);
	pthread_cond_init(&ctx->cond, NULL);
	pthread_mutex_init(&ctx->time_mutex, NULL);

	g_retire_host = host;
	atomic_store(&host->ctx[id], ctx);
	atomic_fetch_add(&host->live_ctx, 1);
	if (pthread_create(&ctx->thread, NULL, ctx_thread, ctx)) {
		atomic_store(&host->ctx[id], NULL);
		atomic_fetch_sub(&host->live_ctx, 1);
		free(ctx);
		return NULL;
	}
	pv_log(host, "컨텍스트 %u (%s) 시작", id, ctx->name);
	return ctx;
}

void pv_ctx_push(struct pv_ctx *ctx, struct pv_job *job)
{
	pthread_mutex_lock(&ctx->mutex);
	if (ctx->queued_bytes + job->size > PV_CTX_QUEUE_MAX)
		ctx->overflow = true;
	if (ctx->overflow && job->type == PV_JOB_SUBMIT) {
		/* 이미 멈출 컨텍스트다. 일꾼이 다음 일을 꺼낼 때 알게 빈 일만 남긴다. */
		job->size = 0;
		job->has_fence = false;
	}
	ctx->queued_bytes += job->size;
	*ctx->last = job;
	ctx->last = &job->next;
	pthread_cond_signal(&ctx->cond);
	pthread_mutex_unlock(&ctx->mutex);
}

void pv_ctx_join(struct pv_ctx *ctx)
{
	pthread_join(ctx->thread, NULL);
	atomic_store(&ctx->host->ctx[ctx->id], NULL);
	pthread_mutex_destroy(&ctx->mutex);
	pthread_cond_destroy(&ctx->cond);
	pthread_mutex_destroy(&ctx->time_mutex);
	free(ctx);
}
