/* SPDX-License-Identifier: MIT */
/*
 * Mesa 의 venus-protocol 머리 파일(vn_protocol_driver*.h)로 명령을 만들 때 그 파일들이 찾는 것. bad-guest.c 만 쓴다.
 * Mesa 의 vn_cs.h 는 Mesa 전체를 끌고 오므로, 명령을 한 덩어리에 쓰는 데 드는 것만 둔다.
 */
#pragma once
#include <assert.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan.h>

#define likely(x) __builtin_expect(!!(x), 1)
#define unlikely(x) __builtin_expect(!!(x), 0)

#include "vn_protocol_driver_info.h"

struct vn_cs_encoder {
	uint8_t *base, *cur, *end;
};
struct vn_cs_decoder {
	const uint8_t *cur, *end;
};

static inline bool vn_cs_renderer_protocol_has_api_version(uint32_t version)
{
	(void)version;
	return true;
}

static inline bool vn_cs_renderer_protocol_has_extension(uint32_t number)
{
	(void)number;
	return true;
}

static inline size_t vn_cs_encoder_get_len(const struct vn_cs_encoder *enc)
{
	return (size_t)(enc->cur - enc->base);
}

static inline bool vn_cs_encoder_reserve(struct vn_cs_encoder *enc, size_t size)
{
	return size <= (size_t)(enc->end - enc->cur);
}

static inline void vn_cs_encoder_write(struct vn_cs_encoder *enc, size_t size, const void *val, size_t val_size)
{
	if (size > (size_t)(enc->end - enc->cur))
		abort();
	memset(enc->cur, 0, size);
	memcpy(enc->cur, val, val_size);
	enc->cur += size;
}

/* 답은 읽지 않는다. 머리 파일이 이름을 부르기만 한다. */
static inline void vn_cs_decoder_set_fatal(const struct vn_cs_decoder *dec)
{
	(void)dec;
	abort();
}

static inline void vn_cs_decoder_peek(const struct vn_cs_decoder *dec, size_t size, void *val, size_t val_size)
{
	(void)size;
	memcpy(val, dec->cur, val_size);
}

static inline void vn_cs_decoder_read(struct vn_cs_decoder *dec, size_t size, void *val, size_t val_size)
{
	memcpy(val, dec->cur, val_size);
	dec->cur += size;
}

/* 손잡이는 번호가 든 자리의 주소다 (bad-guest.c 의 HANDLE) */
static inline uint64_t vn_cs_handle_load_id(const void **handle, VkObjectType type)
{
	(void)type;
	return *handle ? *(const uint64_t *)*handle : 0;
}

static inline void vn_cs_handle_store_id(void **handle, uint64_t id, VkObjectType type)
{
	(void)type;
	*(uint64_t *)*handle = id;
}
