// Pocketop 의 파일. phone_layout.c 의 시험 (tools/ci/native-test.sh 가 리눅스에서 돌린다)
#include "../src/phone_layout.h"
#include <stdio.h>
#include <stdlib.h>

static int fails;
#define CHECK(c) do { if (!(c)) { printf("FAIL %s:%d %s\n", __FILE__, __LINE__, #c); fails++; } } while (0)

int main(void) {
    struct phone_layout l = {0};
    const struct phone_rect mon = {0, 0, 2560, 1440};

    /* 폰 출력이 없으면 모니터 안에서만 움직인다 */
    phone_layout_set(&l, mon, (struct phone_rect){0, 0, 0, 0});
    phone_layout_place(&l, 0, 100, 100);
    CHECK(phone_layout_move(&l, 5000, 0) == 0);
    CHECK(!l.on_phone && l.x == 2559 && l.y == 100);

    /* 폰이 모니터 아래 가운데 (맥·윈도우의 "아래에 놓기") */
    const struct phone_rect below = {740, 1440, 1080, 486};
    phone_layout_set(&l, mon, below);
    phone_layout_place(&l, 0, 1000, 1430);
    CHECK(phone_layout_move(&l, 0, 20) == 1);          /* 아래로 넘어간다 */
    CHECK(l.on_phone && l.x == 1000 && l.y == 1450);
    double lx, ly;
    phone_layout_local(&l, &lx, &ly);
    CHECK(lx == 260 && ly == 10);                       /* 폰 출력 안의 자리 */
    CHECK(phone_layout_move(&l, 0, -20) == 1);          /* 위로 돌아온다 */
    CHECK(!l.on_phone && l.y == 1430);

    /* 폰이 없는 쪽의 아래 가장자리에서는 멈추고 옆으로 미끄러진다 */
    phone_layout_place(&l, 0, 100, 1430);
    CHECK(phone_layout_move(&l, 30, 50) == 0);
    CHECK(!l.on_phone && l.x == 130 && l.y == 1439);

    /* 폰 안에서 바깥(모니터도 아닌 곳)으로는 못 나간다 */
    phone_layout_place(&l, 1, 5, 400);
    CHECK(phone_layout_move(&l, -50, 0) == 0);
    CHECK(l.on_phone && l.x == 740);
    CHECK(phone_layout_move(&l, 0, 500) == 0);
    CHECK(l.on_phone && l.y == 1440 + 485);

    /* 폰이 모니터 오른쪽, 세로로 세운 꼴 */
    const struct phone_rect right = {2560, 200, 486, 1080};
    phone_layout_set(&l, mon, right);
    phone_layout_place(&l, 0, 2555, 500);
    CHECK(phone_layout_move(&l, 10, 0) == 1);
    CHECK(l.on_phone);
    phone_layout_local(&l, &lx, &ly);
    CHECK(lx == 5 && ly == 300);
    phone_layout_place(&l, 0, 2555, 100);               /* 폰보다 위쪽 높이에서는 안 넘어간다 */
    CHECK(phone_layout_move(&l, 10, 0) == 0);
    CHECK(!l.on_phone && l.x == 2559);

    /* 폰이 왼쪽(음수 좌표)에 있어도 된다 */
    const struct phone_rect left = {-486, 0, 486, 1080};
    phone_layout_set(&l, mon, left);
    phone_layout_place(&l, 0, 2, 50);
    CHECK(phone_layout_move(&l, -10, 0) == 1);
    phone_layout_local(&l, &lx, &ly);
    CHECK(l.on_phone && lx == 478 && ly == 50);

    /* 폰 위에 있을 때 폰 출력이 꺼지면 모니터로 돌아온다 */
    phone_layout_set(&l, mon, (struct phone_rect){0, 0, 0, 0});
    CHECK(!l.on_phone && l.x == 0 && l.y == 0);

    /* 배치만 바뀌면 출력 안의 자리는 그대로다 */
    phone_layout_set(&l, mon, below);
    phone_layout_place(&l, 1, 100, 200);
    phone_layout_set(&l, mon, right);
    phone_layout_local(&l, &lx, &ly);
    CHECK(l.on_phone && lx == 100 && ly == 200);

    if (fails) { printf("%d failed\n", fails); return 1; }
    printf("phone_layout_test ok\n");
    return 0;
}
