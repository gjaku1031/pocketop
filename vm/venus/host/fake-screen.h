/* SPDX-License-Identifier: MIT */
/* 시험용: 앱과 SurfaceFlinger 를 흉내 내는 화면. 박자마다 다 그려진 가장 새 장을 집는다. */
#ifndef FAKE_SCREEN_H
#define FAKE_SCREEN_H

#include <stdbool.h>
#include "pocketop_venus.h"

/*
 * 꼴: [direct:]1280x800@60[:버퍼 수[:놓임이 늦는 ms]]. direct 면 게스트가 화면의 버퍼에 바로 그리게 한다.
 * 틀리면 거짓
 */
bool fake_screen_parse(const char *text, const char *png_dir, bool check);
const struct pocketop_venus_display *fake_screen_config(void); /* 화면이 없으면 NULL */
void fake_screen_start(struct pocketop_venus *venus);
void fake_screen_shoot(void); /* 지금 보이는 장을 <png_dir>/screen-<장>.png 로 */
void fake_screen_print(void); /* SCREEN 줄 하나 */
void fake_screen_stop(void);  /* pocketop_venus_stop 앞에. 마지막 장을 last.png 로 남긴다 */

#endif
