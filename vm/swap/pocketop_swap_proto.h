/* SPDX-License-Identifier: GPL-2.0-only OR MIT */
/*
 * 폰 램을 게스트의 스왑으로 쓰는 통로의 형식. 게스트 모듈과 앱이 함께 쓴다.
 *
 * 창 끝의 자리(area) 하나로 4KB 씩 주고받는다. 앱은 제 메모리(게스트 주소에 이어지지 않은 것)에 옮겨 담는다.
 * 그래서 게스트가 만진 주소는 늘지 않는다.
 *
 * 차례표(ticket) t 의 칸은 t % PS_SLOTS 다. 칸의 seq 가 누구 차례인지 말한다:
 *   t            비었다: 게스트가 채운다
 *   t + 1        부탁이 있다: 앱이 한다
 *   t + 2        읽기의 답이 있다: 게스트가 가져간다
 *   t + PS_SLOTS 끝났다 (쓰기·버리기는 앱이, 읽기는 게스트가 적는다) = 다음 바퀴의 "비었다"
 * 앱은 차례대로 하나씩 한다. 그래서 같은 자리를 쓰고 바로 읽어도 새 것이 온다.
 *
 * 폰의 메모리가 모자라면 앱이 host_full 을 세운다. PS_HOLD 면 게스트의 새 쓰기는 풀릴 때까지 기다린다. 앱이 정한 시간이 지나도 풀리지 않으면
 * PS_REFUSE 로 바꾸고, 게스트는 새 쓰기를 오류로 돌려보낸다: 커널은 그 쪽을 램에 그대로 두므로 잃는 것은 없지만, 그 쪽이 스왑의 자리도 쥔 채라
 * 오래가면 자리가 바닥난다. 이미 넣은 쓰기(많아야 PS_SLOTS 개)는 앱이 모두 받고, 읽기와 버리기는 늘 받는다.
 */
#ifndef POCKETOP_SWAP_PROTO_H
#define POCKETOP_SWAP_PROTO_H

#include <linux/types.h>

#define PS_MAGIC 0x31575350u /* "PSW1" */
#define PS_PORT 7006u        /* 게스트의 모듈이 듣고 앱이 건다 (docs/avf/PROTOCOL.md) */
#define PS_PAGE 4096u
#define PS_SLOTS 256u
#define PS_DATA 0x10000u     /* 자리의 처음에서 자료 칸까지 */
#define PS_AREA_MIN (PS_DATA + PS_SLOTS * PS_PAGE)

enum { PS_WRITE = 1, PS_READ = 2, PS_DISCARD = 3 };
enum { PS_REFUSE = 1, PS_HOLD = 2 }; /* host_full. 0 이면 받는다 */

struct ps_slot {
	__u32 seq;
	__u32 op;
	__u32 page;  /* 스왑 안의 쪽 번호 */
	__u32 count; /* DISCARD 만: 쪽 수 */
	__u32 pad[12];
};

struct ps_area {
	__u32 host_waiting; /* 앱이 자려 한다. 1 을 0 으로 바꾼 쪽이 소켓으로 1바이트를 보내 깨운다 */
	__u32 host_full;    /* 0, PS_REFUSE, PS_HOLD. 앱만 적는다 */
	__u32 pad[62];
	struct ps_slot slot[PS_SLOTS];
};

/* 앱이 이은 뒤 먼저 보낸다. 게스트는 자리를 새로 적고 같은 것을 돌려준다 */
struct ps_hello {
	__u32 magic;
	__u32 pages;
};

#endif
