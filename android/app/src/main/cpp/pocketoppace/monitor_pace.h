/*
 * 모니터 박자 (#13, ADR-0019): 컴포지터 박자(vsync)를 폰 화면(Choreographer) 대신 모니터의 실제 표시 시각에 맞춰 낸다.
 *
 * 모니터에 붙은 화면 레이어(sc_layer)의 release fence 는 새 버퍼가 모니터에 표시되는 vsync 에 신호된다.
 * 그 시각 표본으로 모니터 vsync 의 주기·위상을 추정하고(monitor_clock), 켜져 있으면 그 격자에 맞춰 박자를 낸다.
 * 추정이 안 맞거나 표본이 끊기면 폰 박자로 돌아간다. 꺼져 있어도 재는 것은 계속해 wayland.log 의 pace 줄에 남긴다.
 *
 * 위 전제(release fence = 모니터 vsync)는 폰 60Hz 에서만 확인됐다 (F-24). pace 줄은 10초마다 그 전제가 지켜졌는지를
 * `근거 release fence: 믿을 수 있음 | 못 믿음 — 이유` 로 적고, 믿을 수 있을 때만 `모니터 기준 끊김` 수를 낸다.
 */
#ifndef POCKETOP_MONITOR_PACE_H
#define POCKETOP_MONITOR_PACE_H
#include <stdint.h>

enum monitor_pace_mode {
    MONITOR_PACE_OFF = 0,    /* 폰 박자 (Choreographer) — 지금까지의 동작 */
    MONITOR_PACE_ON = 1,     /* 모니터 박자, 새 프레임은 박자에만 화면에 올린다 (올리는 시각이 일정) */
    MONITOR_PACE_COMMIT = 2, /* 모니터 박자, 새 프레임은 상류대로 커밋 즉시 올린다 (render-on-commit) */
};

/* 설정. offset_us: 박자를 모니터 vsync 에서 얼마나 뒤(+)·앞(-)에 낼지. refresh_mhz: 모니터 모드의 주사율 */
void monitor_pace_set(int mode, int offset_us, int refresh_mhz);
/* 기준 화면이 모니터로 걸렸는지 (ADR-0025, #342). 걸려 있으면 release fence 가 폰 박자와 같은 격자여도 모니터 기준 끊김을 믿는다 */
void monitor_pace_pacesetter(int on);
/* 모니터 박자가 지금 컴포지터를 깨우고 있는가. 잠금 없이 본다 (폰 박자 콜백이 컴포지터를 깨우기 전에 부른다) */
int monitor_pace_driving(void);
/* 폰 박자가 올 때마다, 컴포지터를 깨운 뒤에: 폰 박자를 잰다. forwarded = 이 박자를 컴포지터에 넘겼는가.
 * 기다리지 않는다 — 다른 스레드가 통계를 쥐고 있으면 이 표본은 버린다 (pace 줄의 `못 잰 박자`) */
void monitor_pace_phone_tick(int64_t frame_time_ns, int forwarded);
/* 화면 레이어의 트랜잭션이 끝날 때. fd 는 넘겨받아 닫는다 (-1 가능):
 * release_fd = 이전 버퍼의 release fence, present_fd = SurfaceFlinger 가 말하는 present fence.
 * latch_ns = SurfaceFlinger 가 이 트랜잭션의 버퍼를 집은 시각 (모르면 0). 원시 기록(pace_record.h)과 화면이 밀렸는지 세는 데(F-80) 쓴다.
 * sent_ns = 우리가 그 트랜잭션을 보낸 시각 (모르면 0) */
void monitor_pace_fences(int release_fd, int present_fd, int64_t latch_ns, int64_t sent_ns);
/* 지금 "박자에만 올린다"인가 (MONITOR_PACE_ON 이고 모니터 박자가 돌고 있음) */
int monitor_pace_tick_only(void);
/* 10초 통계 여섯 줄(밀린 장을 쟀으면 일곱)을 wayland.log 에 (컴포지터의 stats 타이머가 부른다) */
void monitor_pace_log(void);

#endif
