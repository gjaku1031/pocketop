// Pocketop 의 파일. 설명은 phone_layout.h
#include "phone_layout.h"

static int rect_ok(const struct phone_rect *r) { return r->w > 0 && r->h > 0; }

static int rect_has(const struct phone_rect *r, double x, double y) {
    return rect_ok(r) && x >= r->x && y >= r->y && x < r->x + r->w && y < r->y + r->h;
}

/* 자리를 사각형 안으로 당긴다. 오른쪽·아래 끝은 마지막 픽셀까지다 */
static void rect_clamp(const struct phone_rect *r, double *x, double *y) {
    if (*x < r->x) *x = r->x;
    if (*y < r->y) *y = r->y;
    if (*x > r->x + r->w - 1) *x = r->x + r->w - 1;
    if (*y > r->y + r->h - 1) *y = r->y + r->h - 1;
}

static const struct phone_rect *current(const struct phone_layout *l) {
    return l->on_phone ? &l->phone : &l->monitor;
}

void phone_layout_set(struct phone_layout *l, struct phone_rect monitor, struct phone_rect phone) {
    /* 출력 안의 자리를 지킨다: 배치만 바뀌었을 때 커서가 화면 위에서 튀지 않게 */
    double lx, ly;
    phone_layout_local(l, &lx, &ly);
    l->monitor = monitor;
    l->phone = phone;
    if (l->on_phone && !rect_ok(&l->phone)) { l->on_phone = 0; lx = ly = 0; }
    phone_layout_place(l, l->on_phone, lx, ly);
}

int phone_layout_move(struct phone_layout *l, double dx, double dy) {
    const struct phone_rect *cur = current(l);
    const struct phone_rect *other = l->on_phone ? &l->monitor : &l->phone;
    double nx = l->x + dx, ny = l->y + dy;
    if (!rect_has(cur, nx, ny) && rect_has(other, nx, ny)) {
        l->on_phone = !l->on_phone;
        l->x = nx; l->y = ny;
        return 1;
    }
    rect_clamp(cur, &nx, &ny);
    l->x = nx; l->y = ny;
    return 0;
}

void phone_layout_local(const struct phone_layout *l, double *lx, double *ly) {
    const struct phone_rect *cur = current(l);
    *lx = l->x - cur->x;
    *ly = l->y - cur->y;
}

void phone_layout_place(struct phone_layout *l, int on_phone, double lx, double ly) {
    if (on_phone && !rect_ok(&l->phone)) on_phone = 0;
    l->on_phone = on_phone ? 1 : 0;
    const struct phone_rect *cur = current(l);
    double x = cur->x + lx, y = cur->y + ly;
    if (rect_ok(cur)) rect_clamp(cur, &x, &y);
    l->x = x; l->y = y;
}
