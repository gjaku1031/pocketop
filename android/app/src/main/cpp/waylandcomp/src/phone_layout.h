// Pocketop 의 파일. 폰 화면을 둘째 출력으로 쓸 때(폰 출력), 두 출력에 걸친 포인터 자리를 계산한다.
// 좌표는 게스트 KWin 의 전체 좌표다: 모니터 출력(WL-0)과 폰 출력(WL-1)이 각각 사각형 하나를 차지한다.
// 이 파일은 안드로이드나 Wayland 를 모른다: 리눅스에서 그대로 시험한다 (test/phone_layout_test.c).
#ifndef POCKETOP_PHONE_LAYOUT_H
#define POCKETOP_PHONE_LAYOUT_H

/** 출력 하나가 전체 좌표에서 차지하는 자리. w 나 h 가 0 이하면 없는 출력이다. */
struct phone_rect { int x, y, w, h; };

/** 두 출력의 배치와 지금 포인터 자리. */
struct phone_layout {
    struct phone_rect monitor; /* 모니터 출력 (WL-0) */
    struct phone_rect phone;   /* 폰 출력 (WL-1) */
    double x, y;               /* 포인터의 전체 좌표 */
    int on_phone;              /* 1 이면 포인터가 폰 출력 위에 있다 */
};

/**
 * 배치를 바꾼다. 포인터가 새 배치의 어느 출력에도 없으면 있던 출력 안으로 당긴다.
 * @param l 배치
 * @param monitor 모니터 출력의 자리
 * @param phone 폰 출력의 자리 (w 나 h 가 0 이하면 폰 출력 없음: 포인터는 모니터로 돌아온다)
 */
void phone_layout_set(struct phone_layout *l, struct phone_rect monitor, struct phone_rect phone);

/**
 * 포인터를 (dx, dy) 만큼 옮긴다. 옮긴 자리가 다른 출력 안이면 그 출력으로 넘어가고,
 * 어느 출력도 아니면 있던 출력의 가장자리에서 멈춘다 (가장자리를 따라 미끄러진다).
 * @param l 배치
 * @param dx 가로 이동 (전체 좌표의 픽셀)
 * @param dy 세로 이동
 * @return 출력이 바뀌었으면 1, 아니면 0
 */
int phone_layout_move(struct phone_layout *l, double dx, double dy);

/**
 * 포인터 자리를 지금 있는 출력 안의 좌표로 돌려준다.
 * @param l 배치
 * @param lx 출력 안의 가로 자리를 받을 곳
 * @param ly 출력 안의 세로 자리를 받을 곳
 */
void phone_layout_local(const struct phone_layout *l, double *lx, double *ly);

/**
 * 포인터를 한 출력의 안쪽 자리로 바로 옮긴다 (터치처럼 자리를 직접 찍을 때).
 * @param l 배치
 * @param on_phone 1 이면 폰 출력, 0 이면 모니터 출력
 * @param lx 그 출력 안의 가로 자리
 * @param ly 그 출력 안의 세로 자리
 */
void phone_layout_place(struct phone_layout *l, int on_phone, double lx, double ly);

#endif
