/* venus.cpp 를 시험하는 가짜 libpocketop_venus.so. 창의 첫 바이트가 1 이면 시작을 거절하고, 2 면 게스트가 늦은 것으로 답하고, 도는 동안 3 이 되면 멈추지 못한다. 받은 것은 창의 뒤쪽에 글로 적는다. */
#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "pocketop_venus.h"

struct pocketop_venus {
	struct pocketop_venus_config config;
	struct pocketop_venus_display display;
	char *notes;
};

static void note(struct pocketop_venus *v, const char *what, unsigned long long a, long long b)
{
	sprintf(v->notes + strlen(v->notes), "%s %llu %lld|", what, a, b);
}

struct pocketop_venus *pocketop_venus_start(const struct pocketop_venus_config *c)
{
	struct pocketop_venus *v;

	c->log(c->user, "VK|장치 지어낸 것");
	if (c->display->direct)
		c->log(c->user, "화면: 바로 그리는 길 끔: 지어낸 까닭");
	if (*(char *)c->window == 1) {
		c->log(c->user, "들이지 못함");
		errno = ECONNREFUSED;
		return NULL;
	}
	if (*(char *)c->window == 2) {
		c->log(c->user, "답하지 않음");
		errno = ETIMEDOUT;
		return NULL;
	}
	v = calloc(1, sizeof(*v));
	v->config = *c;
	v->display = *c->display;
	v->notes = (char *)c->window + 1;
	note(v, "start", c->fd, v->display.buffer_count);
	if (c->vulkan_driver)
		note(v, c->vulkan_driver, 0, 0);
	/* 돌아가기 전에도 장이 올 수 있다 */
	v->display.present(v->display.user, 2, -1, 1, 1000);
	return v;
}

bool pocketop_venus_stop(struct pocketop_venus *v)
{
	if (*(char *)v->config.window == 3)
		return false;
	v->config.log(v->config.user, "멈춤");
	note(v, "stop", 0, 0);
	free(v);
	return true;
}

void pocketop_venus_released(struct pocketop_venus *v, uint32_t buffer, int fd) { note(v, "released", buffer, fd); }
void pocketop_venus_latched(struct pocketop_venus *v, uint64_t frame, uint64_t ns) { note(v, "latched", frame, (long long)ns); }
void pocketop_venus_vsync(struct pocketop_venus *v, uint64_t ns, uint64_t period) { note(v, "vsync", ns, (long long)period); }

/* 너비가 13 이면 만들지 못한다. 돌아가기 전에도 장이 올 수 있고, 앞의 화면의 것도 그때까지 온다 */
bool pocketop_venus_set_display(struct pocketop_venus *v, const struct pocketop_venus_display *d)
{
	note(v, "display", d->width, d->vblank_lead_us);
	v->display.present(v->display.user, 0, -1, 2, 1500);
	if (d->width == 13)
		return false;
	v->display = *d;
	v->display.present(v->display.user, 1, -1, 1, 2000);
	return true;
}
void pocketop_venus_set_refresh(struct pocketop_venus *v, uint32_t mhz) { note(v, "refresh", mhz, 0); }

/* 너비가 13 이면 만들지 못한다. 돌아가기 전에도 장이 올 수 있다 */
bool pocketop_venus_set_second(struct pocketop_venus *v, const struct pocketop_venus_display *d)
{
	note(v, "second", d ? d->width : 0, d ? d->refresh_mhz : 0);
	if (d && d->width == 13)
		return false;
	if (d)
		d->present(d->user, 1, -1, 1, 2000);
	return true;
}
void pocketop_venus_second_released(struct pocketop_venus *v, uint32_t buffer, int fd) { note(v, "released2", buffer, fd); }
void pocketop_venus_second_latched(struct pocketop_venus *v, uint64_t frame, uint64_t ns) { note(v, "latched2", frame, (long long)ns); }
void pocketop_venus_second_vsync(struct pocketop_venus *v, uint64_t ns, uint64_t period) { note(v, "vsync2", ns, (long long)period); }

/* 물으면 스스로 멈춘 척도 한다 */
void pocketop_venus_get_stats(struct pocketop_venus *v, struct pocketop_venus_stats *s)
{
	memset(s, 0, sizeof(*s));
	s->contexts = 3;
	v->config.stopped(v->config.user, "게스트가 끊음");
}

int pocketop_venus_share(struct pocketop_venus *venus, uint32_t res_id, uint64_t *size)
{
	(void)venus;
	(void)res_id;
	(void)size;
	return -1;
}

uint32_t pocketop_venus_take_display_frames(struct pocketop_venus *v, struct pocketop_venus_display_frame *out, uint32_t max)
{
	(void)v;
	(void)max;
	out[0] = (struct pocketop_venus_display_frame){ .frame = 7, .copy_us = 5 };
	return 1;
}

uint32_t pocketop_venus_take_frames(struct pocketop_venus *v, struct pocketop_venus_frame *out, uint32_t max)
{
	(void)v;
	(void)max;
	out[0] = (struct pocketop_venus_frame){ .gpu_us = 5 };
	return 1;
}

void pocketop_venus_set_pace(struct pocketop_venus *v, int32_t lead_us, bool look) { note(v, "pace", lead_us, look); }
void pocketop_venus_set_spare(struct pocketop_venus *v, uint64_t bytes) { note(v, "spare", bytes, 0); }

void pocketop_venus_describe(struct pocketop_venus *v, char *out, size_t size)
{
	(void)v;
	snprintf(out, size, "창 1/2MB");
}
