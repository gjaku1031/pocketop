/* SPDX-License-Identifier: MIT */
/* 시험용: 앱과 SurfaceFlinger 를 흉내 내는 화면. 박자마다 다 그려진 가장 새 장을 집는다. */
#ifndef FAKE_SCREEN_H
#define FAKE_SCREEN_H

#include <stdbool.h>
#include "pocketop_venus.h"

/* 모니터와, 도는 동안 꽂고 빼는 둘째 화면 */
struct fake_screen;
extern struct fake_screen fake_main, fake_second;

/*
 * 꼴: [check:][direct:]1280x800@60[:버퍼 수[:놓임이 늦는 ms]]. check 면 보이는 장마다 test/kmstest.c 의 무늬인지 본다. direct 면
 * 게스트가 화면의 버퍼에 바로 그리게 한다(모니터만). 틀리면 거짓
 */
bool fake_screen_parse(struct fake_screen *scr, const char *text, const char *png_dir);
const struct pocketop_venus_display *fake_screen_config(const struct fake_screen *scr); /* 화면이 없으면 NULL */
bool fake_screen_start(struct fake_screen *scr, struct pocketop_venus *venus); /* 둘째는 여기서 꽂는다 */
/* 도는 모니터를 이 꼴의 것으로 바꾼다. 셈은 이어진다. @75 처럼 주사율만 있으면 그것만 */
bool fake_screen_change(struct fake_screen *scr, const char *text);
void fake_screen_shoot(struct fake_screen *scr); /* 지금 보이는 장을 <png_dir>/screen-<장>.png 로. 둘째는 second-<장>.png */
void fake_screen_print(struct fake_screen *scr); /* SCREEN 줄 하나. 둘째는 SECOND 이고 켠 적이 있을 때만 */
/* pocketop_venus_stop 앞에. 마지막 장을 last.png(second-last.png)로 남긴다. 둘째는 빼는 것이고 다시 켤 수 있다 */
void fake_screen_stop(struct fake_screen *scr);

#endif
