/*
 * 박자 원시 기록 (#13, ADR-0019): 정한 시간 동안 박자와 fence 사건을 하나하나 메모리에 모았다가 파일 하나로 쓴다.
 *
 * pace 줄(10초 합계)은 시계가 맞는다는 전제로 센 수라, 시계가 틀리면 수도 틀린다 (F-24: 폰 120Hz 에서 release fence 가
 * 모니터 vsync 격자에 놓이지 않았다). 그럴 때 fence 가 실제로 언제·어디서 신호됐는지 보려고 낱개 시각을 남긴다.
 * 분석은 폰 밖에서: tools/debug/pace-raw.sh (받아 오기) → tools/debug/pace-raw.py (격자 맞추기).
 *
 * 기록 중이 아닐 때 드는 값은 원자 값 하나 읽기뿐이다 (박자가 컴포지터에 닿는 시각을 건드리지 않는다).
 */
#ifndef POCKETOP_PACE_RECORD_H
#define POCKETOP_PACE_RECORD_H
#include <stdint.h>

/* 사건 종류 (파일의 첫 열). 열의 뜻은 파일 머리말에도 적는다 */
enum pace_record_kind {
    PACE_RECORD_PHONE_TICK = 'T',   /* 폰 박자. t: 프레임 시각, u: 잰 시각, aux: 1 = 컴포지터에 넘김 */
    PACE_RECORD_MONITOR_TICK = 'M', /* 모니터 박자. t: 목표 시각, u: 깨운 뒤 시각 */
    PACE_RECORD_COMPLETE = 'C',     /* 화면 레이어의 트랜잭션 끝. t: 콜백 시각, u: SurfaceFlinger 가 버퍼를 집은(latch) 시각,
                                       aux: 1 = release fence 있음, 2 = present fence 있음 (더한 값) */
    PACE_RECORD_RELEASE = 'R',      /* release fence 낱개. t: 신호 시각, u: 읽은 시각, aux: 낱개 번호 * 16 + 낱개 수, name: 드라이버/객체 */
    PACE_RECORD_PRESENT = 'P',      /* present fence 낱개. 열은 R 과 같다 */
    PACE_RECORD_LOST = 'X',         /* 시각을 못 얻은 fence. aux: 1 = release 못 읽음, 2 = release 넘쳐 버림, 3·4 = present 의 같은 것 */
    /* 아래 셋은 화면의 "내용" 이 입력에서 표시까지 가는 길을 단계로 나누려는 것 (Pocketop #99, tools/debug/content-lag.py):
     * 포인터 이동 I → 게스트가 그려 보낸 새 장 G → 그 장을 SurfaceFlinger 로 보냄 S → 집힘 C → 표시 P */
    PACE_RECORD_POINTER = 'I',      /* 포인터 이동을 게스트에 보냄. t: 보낸 시각, aux: 1 = 상대 이동 */
    PACE_RECORD_GUEST = 'G',        /* 게스트의 화면 창이 새 장을 commit 함. t: 받은 시각 */
    PACE_RECORD_SCENE = 'S',        /* 화면을 SurfaceFlinger 로 보냄. t: 그리기 시작한 시각, u: 보낸 뒤 시각,
                                       aux: 0 = 내보낸 것 없음, 1 = 내보냄, 2 = 복사 경로로 내보냄 */
};

/* 길어야 이만큼 기록한다 (초). 넘는 값은 여기로 줄인다 */
#define PACE_RECORD_MAX_S 120

/* wait_s 초 뒤부터 seconds 초 동안 기록하고 path 에 쓴다 (다른 스레드가). 돌려주는 값: 0 = 시작함,
 * -1 = 이미 기록 중이거나 시작하지 못함 (이유는 wayland.log 의 pace 줄) */
int pace_record_start(int seconds, int wait_s, const char *path);
/* 지금 기록 중인가 (기다리는 동안은 아님). 잠금 없이 본다 */
int pace_record_on(void);
/* 사건 하나. 기록 중이 아니면 아무 일도 안 한다. name 은 NULL 가능.
 * wait = 0 이면 기다리지 않는다: 다른 스레드가 쓰는 중이면 그 사건은 버리고 센다 (폰 박자 스레드용) */
void pace_record_add(int kind, uint32_t seq, int64_t t_ns, int64_t u_ns, int aux, const char *name, int wait);
/* 기록을 지금 끝내고 파일을 쓴다. 돌려주는 값: 쓴 사건 수, 기록 중이 아니었거나 파일을 못 썼으면 -1 */
int pace_record_stop(void);

#endif
