/*
 * 모니터 시계 (#13, ADR-0019): 화면에 실제로 표시된 시각 표본으로 그 화면 vsync 의 주기와 위상을 추정한다.
 * 순수 계산만 한다 — 시각은 모두 인자로 받고(CLOCK_MONOTONIC ns), 시스템 호출이 없다. 시험: test/monitor_clock_test.c
 *
 * 표본은 "어떤 vsync 에 표시됐다"는 시각이라 표본 사이 간격은 주기의 정수배다 (끊기면 2배, 쉬면 여러 배).
 * 표본마다 예측과의 차이(위상 오차)를 조금씩 반영해 주기와 위상을 따라간다 (2차 PLL).
 * 주기는 표본이 실제로 놓이는 격자를 따른다: 화면 모드가 말한 주기(nominal)는 출발점일 뿐이고, 간격이 계속 그 짝수배면
 * 주기를 그만큼 올린다 (모드는 120Hz 라는데 실제는 60Hz, F-01). 짧은 간격이 이어지면 다시 내린다.
 */
#ifndef POCKETOP_MONITOR_CLOCK_H
#define POCKETOP_MONITOR_CLOCK_H
#include <stdint.h>

/* 이어서 이만큼 맞으면 "맞음" (박자로 써도 됨) */
#define MONITOR_CLOCK_LOCK_RUN 8
/* 이어서 이만큼 빗나가면 처음부터 다시 */
#define MONITOR_CLOCK_MISS_LIMIT 4
/* 이보다 오래 쉬었으면 그 사이 정수배를 믿지 않고 위상만 새 표본에 맞춘다 */
#define MONITOR_CLOCK_GAP_NS 2000000000LL

enum monitor_clock_kind {
    MONITOR_CLOCK_FIRST = 0, /* 첫 표본 (또는 주기를 아직 모름) */
    MONITOR_CLOCK_OK,        /* 받아들여 보정함: steps, err_ns 가 있다 */
    MONITOR_CLOCK_DUP,       /* 이미 본 vsync 에 붙은 표본 (한 vsync 에 프레임 둘) */
    MONITOR_CLOCK_MISS,      /* vsync 격자에서 벗어남: 버림. 앞 표본과 같은 vsync 안인데 그 시각에서 떨어진 것도 (그때 steps 는 0) */
    MONITOR_CLOCK_REPHASE,   /* 오래 쉰 뒤: 주기는 두고 위상만 새로 */
    MONITOR_CLOCK_RESET,     /* 계속 빗나가 처음부터 다시, 또는 주기를 모르는 시계가 씨앗을 다시 잡음 */
};

struct monitor_clock_sample {
    enum monitor_clock_kind kind;
    int64_t steps;  /* 앞 표본에서 몇 주기 뒤인가 (OK 일 때, 1 = 끊김 없음) */
    int scaled;     /* 이 표본에서 주기를 몇 배로 올렸나 (OK 일 때, 보통 0). steps 는 올리기 전 주기로 센 값 */
    int64_t err_ns; /* 표본 - 예측 (OK·MISS 일 때) */
};

struct monitor_clock {
    int64_t nominal_ns; /* 화면 모드가 말하는 주기 (실제의 절반일 수 있다). 0 이면 표본 간격으로 정한다 (주기를 모르는 시계) */
    int64_t seed_ns;    /* 주기 추정의 기준(씨앗): nominal 이나 그 정수배, 또는 첫 간격·다시 잡은 간격. 추정은 이 값의 ±2% 안 */
    double period_ns;   /* 추정 주기 (0 = 아직 모름) */
    int64_t base_ns;    /* 추정한 vsync 시각 하나 (마지막 표본 근처) */
    int64_t last_ns;    /* 마지막 표본 시각 (0 = 표본 없음) */
    int run;            /* 받아들인 표본 수 (RESET 에서 0) */
    int misses;         /* 이어서 빗나간 수 */
    int short_run;      /* 이어서 온 "지금 주기보다 뚜렷이 짧은 간격" 수 (씨앗이 여러 주기였다는 표시) */
    int64_t step_gcd;   /* 이어서 받아들인 표본들의 steps 의 최대공약수 (0 = 새로 세는 중). 2 이상이 이어지면 격자가 더 굵다 */
    int step_run;       /* step_gcd 가 2 이상인 채 이어진 표본 수 */
};

void monitor_clock_init(struct monitor_clock *c, int64_t nominal_ns);
struct monitor_clock_sample monitor_clock_add(struct monitor_clock *c, int64_t t_ns);
int monitor_clock_locked(const struct monitor_clock *c);
/* after_ns 보다 뒤인 첫 (vsync + offset_ns). 주기를 모르면 0 */
int64_t monitor_clock_next(const struct monitor_clock *c, int64_t after_ns, int64_t offset_ns);
/* 다음 박자 시각: now_ns 보다 뒤이고 앞 박자(last_tick_ns, 없으면 0)에서 반 주기 넘게 떨어진 첫 (vsync + offset_ns).
 * 위상 보정으로 격자가 조금 움직여도 한 vsync 에 박자가 두 번 나가지 않는다 */
int64_t monitor_clock_next_tick(const struct monitor_clock *c, int64_t now_ns, int64_t last_tick_ns, int64_t offset_ns);
/* t_ns 가 바로 앞 vsync 에서 얼마나 뒤인가: 0 이상 주기 미만. 주기를 모르면 -1 */
int64_t monitor_clock_phase(const struct monitor_clock *c, int64_t t_ns);
/* 두 시계가 한 바퀴 어긋나는 데 걸리는 시간(맥놀이 주기, ns). 어느 쪽이 다른 쪽의 정수배 빠르기여도 된다
 * (모니터 60Hz · 폰 120Hz, 또는 그 반대). 둘 중 하나라도 모르거나 차이가 없으면 0 */
int64_t monitor_clock_beat_ns(const struct monitor_clock *c, const struct monitor_clock *other);

#endif
