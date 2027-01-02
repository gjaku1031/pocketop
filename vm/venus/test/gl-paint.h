/* SPDX-License-Identifier: MIT */
/* KWin 과 같은 길로 그린다: GBM 버퍼(수정자 LINEAR)를 dmabuf 로 GL 에 들여 그리고, 끝을 sync_file 로 받는다. */
#ifndef GL_PAINT_H
#define GL_PAINT_H

#include <stdint.h>

struct gl_buffer {
	uint32_t handle, stride, offset, texture, framebuffer;
	uint64_t modifier;
	void *bo, *image;
};

void gl_open(int fd); /* 안 되면 까닭을 찍고 끝낸다 */
struct gl_buffer gl_buffer_create(uint32_t width, uint32_t height, uint32_t format);
void gl_buffer_destroy(const struct gl_buffer *b);
int gl_paint(const struct gl_buffer *b, uint32_t width, uint32_t height, uint8_t n); /* 다 그려지면 끝나는 sync_file */

#endif
