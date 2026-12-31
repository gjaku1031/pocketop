/* 카메라의 색 범위를 바꾼다. 안드로이드 없이 시험한다 (test/camera_range_test.c). */
#ifndef POCKETOP_CAMERA_RANGE_H
#define POCKETOP_CAMERA_RANGE_H
#include <stddef.h>
#include <stdint.h>

/* I420 의 full range(0~255, Camera2 가 준 것)를 보통 영상의 범위(밝기 16~235, 색차 16~240)로. Chrome 은 V4L2 장치가 말한 범위를
 * 보지 않고 늘 보통 범위로 읽는다: 그대로 주면 어두운 곳이 까맣게, 밝은 곳이 하얗게 뭉갠다. 곱하기와 더하기뿐이라 컴파일러가 NEON 으로 푼다 */
static void pocketopcam_limit(uint8_t *y, size_t ys, uint8_t *uv, size_t uvs) {
    for (size_t i = 0; i < ys; i++) y[i] = (uint8_t)(16 + ((y[i] * 220 + 128) >> 8));
    for (size_t i = 0; i < uvs; i++) uv[i] = (uint8_t)((uv[i] * 225 + 4096) >> 8);
}
#endif
