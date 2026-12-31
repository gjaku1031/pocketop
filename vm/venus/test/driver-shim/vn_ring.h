/* SPDX-License-Identifier: MIT */
/* vn_cs.h 와 같은 까닭. 링으로 바로 보내는 함수들은 부르지 않으므로 빈 껍데기다. */
#pragma once
#include "vn_cs.h"

#define VN_SUBMIT_LOCAL_CMD_SIZE 256
#define VN_TRACE_FUNC() ((void)0)

struct vn_ring;
struct vn_ring_submit_command {
	struct vn_cs_encoder enc;
};

static inline struct vn_cs_encoder *vn_ring_submit_command_init(struct vn_ring *ring, struct vn_ring_submit_command *submit,
								void *data, size_t size, size_t reply_size)
{
	(void)ring;
	(void)reply_size;
	submit->enc = (struct vn_cs_encoder){ data, data, (uint8_t *)data + size };
	return &submit->enc;
}

static inline void vn_ring_submit_command(struct vn_ring *ring, struct vn_ring_submit_command *submit)
{
	(void)ring;
	(void)submit;
}

static inline struct vn_cs_decoder *vn_ring_get_command_reply(struct vn_ring *ring, struct vn_ring_submit_command *submit)
{
	(void)ring;
	(void)submit;
	return NULL;
}

static inline void vn_ring_free_command_reply(struct vn_ring *ring, struct vn_ring_submit_command *submit)
{
	(void)ring;
	(void)submit;
}
