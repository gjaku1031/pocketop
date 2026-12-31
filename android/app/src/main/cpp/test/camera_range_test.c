/* camera_range.h: 256가지 값이 모두 식대로(반올림 1 안) 옮겨지고, 검정·회색·흰색은 정확한가. tools/ci/native-test.sh 가 돌린다 */
#include <stdio.h>
#include <stdlib.h>
#include "../camera_range.h"

#define CHECK(c) do { if (!(c)) { fprintf(stderr, "%s:%d: %s\n", __FILE__, __LINE__, #c); return 1; } } while (0)

int main(void) {
    uint8_t y[256], uv[256];
    for (int i = 0; i < 256; i++) y[i] = uv[i] = (uint8_t)i;
    pocketopcam_limit(y, 256, uv, 256);
    CHECK(y[0] == 16 && y[255] == 235);
    CHECK(uv[0] == 16 && uv[128] == 128 && uv[255] == 240);
    for (int i = 0; i < 256; i++) {
        CHECK(abs(y[i] * 255 - (16 * 255 + i * 219)) <= 255);
        CHECK(abs(uv[i] * 255 - (128 * 255 + (i - 128) * 224)) <= 255);
        CHECK(i == 0 || (y[i] >= y[i - 1] && uv[i] >= uv[i - 1]));
    }
    puts("camera_range_test: 통과");
    return 0;
}
