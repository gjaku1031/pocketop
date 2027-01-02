/* SPDX-License-Identifier: GPL-2.0-only OR MIT */
/*
 * 창(공유 메모리) 위의 Venus 통로. 게스트 모듈과 앱 라이브러리가 함께 쓰는 형식.
 * 설명은 vm/venus/PROTOCOL.md. 숫자는 모두 작은 끝 먼저(LE), 오프셋은 창의 처음부터.
 */
#ifndef POCKETOP_VENUS_PROTO_H
#define POCKETOP_VENUS_PROTO_H

#include <linux/types.h>

#define PV_MAGIC 0x31565650u /* "PVV1" */
#define PV_VERSION 6
/*
 * 모듈과 라이브러리에 같은 글로 남겨, 짝이 맞는지 돌리지 않고도 알게 한다(vm/kit.sh 가 견준다).
 * 손으로 볼 때: modinfo -F pocketop_venus_proto pocketop_gpu.ko, strings libpocketop_venus.so | grep pocketop_venus_proto
 */
#define PV_STR_(x) #x
#define PV_STR(x) PV_STR_(x)
#define PV_VERSION_TEXT PV_STR(PV_VERSION)
#define PV_VSOCK_PORT 7001u
/* 깨우는 바이트는 받는 쪽이 이만큼 모였을 때만 읽는다: 읽어서 비우면 커널이 그때마다 답 꾸러미를 보낸다 */
#define PV_KICKS_KEPT 256u

/* 창의 앞 2MB 는 제어 자리, 그 뒤가 GPU 메모리 */
#define PV_OFF_CTRL 0x000000u
#define PV_OFF_DISP 0x001000u
#define PV_OFF_DISP2 0x002000u /* 둘째 화면의 pv_disp */
#define PV_OFF_MODE2 0x003000u /* 둘째 화면의 pv_mode */
#define PV_OFF_MODE 0x004000u /* 첫째 화면의 pv_mode */
#define PV_OFF_CTX 0x010000u
#define PV_OFF_FREED 0x050000u
#define PV_OFF_REQ 0x080000u
#define PV_OFF_DATA 0x200000u

#define PV_REQ_SIZE 0x080000u /* 512KB, 2의 거듭제곱 */
#define PV_REQ_MAX 0x020000u  /* 요청 하나의 가장 큰 크기 */
#define PV_CTX_MAX 256u	      /* 번호 0 은 쓰지 않는다 */
#define PV_CTX_RINGS 64u
#define PV_RES_MAX 32768u /* 번호 0 은 쓰지 않는다. 비움 링의 칸 수와 같다 */
#define PV_NAME_MAX 64u

/* 화면의 번호 (PV_REQ_FLIP 의 arg1) */
#define PV_SCREEN_MAIN 0u   /* 모니터. 처음 크기는 인사(pv_hello)에 있고, 바뀌면 pv_mode 로 온다 */
#define PV_SCREEN_SECOND 1u /* 폰의 화면. 도는 동안 꽂히고 빠진다(pv_mode) */
#define PV_SCREENS 2u

/* 제어 줄. 쓰는 쪽이 다른 값은 다른 캐시 줄에 둔다. */
struct pv_ctrl {
	__u32 req_tail; /* 게스트가 씀. 계속 늘어나는 바이트 수 */
	__u32 _p0[15];
	__u32 req_head; /* 앱이 씀 */
	__u32 _p1[15];
	__u32 host_waiting; /* 앱이 1 로 하고 잔다. 게스트가 0 으로 바꾸며 깨운다 */
	__u32 _p2[15];
	__u32 freed_tail; /* 앱이 씀. 계속 늘어나는 칸 수 */
	__u32 _p3[15];
	__u32 guest_waiting; /* 게스트가 1 로 하고 잔다. 앱이 0 으로 바꾸며 깨운다 */
	__u32 _p4[15];
	__u64 outside_max; /* 앱이 씀. 지금 창 밖에 잡아 줄 수 있는 총량. 폰의 남은 메모리를 따라 바뀐다. pv_hello 의 것을 넘지 않는다 */
	__u32 _p5[14];
};

/*
 * 화면 하나. 앱이 쓰고 게스트가 읽는다. 때는 모두 게스트의 CLOCK_MONOTONIC 으로 옮긴 ns 다
 * (앱이 pv_flip.guest_ns 와 읽은 때를 견주어 두 시계의 차이를 안다).
 */
struct pv_disp {
	__u32 clock_seq; /* 홀수면 아래 둘을 쓰는 중 */
	__u32 _p0;
	__u64 vblank_ns; /* vblank 하나의 때. 0 이면 아직 모른다 */
	__u64 period_ns;
	__u32 _p1[10];
	__u64 taken;	 /* 앱에 넘긴 가장 큰 장 번호. 그 앞 장의 자원은 더 읽지 않는다 */
	__u64 latched;	 /* 화면이 집은 가장 큰 장 번호 */
	__u32 _p2[12];
};

/*
 * 도는 동안 바뀐 화면의 크기와 주사율. 앱이 쓰고 게스트를 깨운다(자는지 묻지 않고). 이을 때 게스트가 0 으로 채운다.
 *   첫째  seq 가 0 이면 인사의 크기 그대로다. 모니터를 바꿔 꽂으면 앱이 여기에 적는다. 모니터는 뽑히지 않고 모드만 바뀐다.
 *   둘째  폭이 0 이면 빠진 것이다. 이음마다 빠진 채로 시작한다.
 */
struct pv_mode {
	__u32 seq; /* 홀수면 아래를 쓰는 중. 바꿀 때마다 2 씩 는다 */
	__u32 width, height;
	__u32 refresh_mhz;
	__u32 flags; /* PV_MODE_F_* */
};

#define PV_MODE_F_DIRECT 0x1u /* 첫째: 이제부터 PV_HELLO_F_DIRECT 가 있다. 없으면 없다 */

enum pv_ctx_state {
	PV_CTX_OK = 0,
	PV_CTX_DEAD = 1, /* 앱이 더 실행하지 않는다. 남은 울타리는 오류로 끝낸다 */
};

/* 컨텍스트마다 1KB. 앱이 쓰고 게스트가 읽는다(만들기 전에 게스트가 0 으로 채운다). */
struct pv_ctx_slot {
	__u32 state;
	__u32 destroyed; /* 없애기를 끝낸 횟수. 게스트는 이것을 보고 번호를 다시 쓴다. 0 으로 채우지 않는다 */
	__u32 _p0[14];
	__u64 done[PV_CTX_RINGS]; /* 타임라인마다 끝난 가장 큰 울타리 번호 */
	__u32 _p1[112];
};

enum pv_req_type {
	PV_REQ_CTX_CREATE = 1,	/* arg0 = 기능 묶음 번호, 몸통 = 이름 */
	PV_REQ_CTX_DESTROY = 2,
	PV_REQ_RES_CREATE = 3,	/* arg0 = 오프셋, arg1 = 크기. OUTSIDE 면 오프셋은 0 */
	PV_REQ_RES_DESTROY = 4,
	PV_REQ_RES_ATTACH = 5,
	PV_REQ_RES_DETACH = 6,
	PV_REQ_SUBMIT = 7,	/* arg0 = 울타리 번호, arg1 = 타임라인 번호, 몸통 = Venus 명령 */
	PV_REQ_FLIP = 8,	/* arg0 = 장 번호, arg1 = 화면의 번호, res_id = 그림이 든 자원, 몸통 = pv_flip */
};

#define PV_REQ_F_FENCE 0x1u /* SUBMIT: 울타리를 단다 */
#define PV_REQ_F_SCANOUT 0x2u /* RES_CREATE: 화면에 낼 그림일 수 있다. 앱이 화면의 버퍼를 앞세워도 된다 */

/*
 * RES_CREATE: 게스트의 CPU 가 볼 일이 없는 자원. 창에 자리가 없고 메모리는 앱이 창 밖에 잡는다. 총량은 게스트가
 * pv_ctrl.outside_max 를 넘지 않게 지킨다.
 */
#define PV_REQ_F_OUTSIDE 0x4u

/*
 * RES_CREATE: 앱의 다른 프로세스(영상 해독)도 쓰는 자원. 늘 OUTSIDE 와 함께 온다: 창은 나눠 줄 수 없다. 앱은 나눌 수 있는 메모리로
 * 잡고, 이 표시가 있는 자원만 번호로 내준다. 앱이 PV_HELLO_F_SHARE 라고 한 이음에서만 보낸다.
 */
#define PV_REQ_F_SHARED 0x8u

/* 요청 머리 40바이트. 몸통은 바로 뒤, 전체는 8의 배수로 채운다. */
struct pv_req {
	__u32 size;	/* 머리와 채움까지 */
	__u16 type;
	__u16 flags;
	__u32 ctx_id;
	__u32 res_id;
	__u32 body_len; /* 채움을 뺀 몸통 */
	__u32 _p0;
	__u64 arg0;
	__u64 arg1;
};

/*
 * 화면에 낼 한 장. 다 그려진 뒤에 보낸다. 장 번호는 화면마다 따로이고 이을 때마다 1 부터 하나씩 는다.
 * 그림은 한 줄씩 놓인 R8G8B8A8(DRM 의 XBGR8888, ABGR8888) 이고 크기는 화면과 같다. 화면의 크기가 막 바뀌어 옛 크기로 온 장은 앱이
 * 버리고 가져갔다고만 한다.
 */
struct pv_flip {
	__u32 width, height;
	__u32 stride; /* 바이트, 4의 배수 */
	__u32 offset; /* 자원의 처음부터, 4의 배수 */
	__u64 guest_ns;	 /* 보낸 때, 게스트의 CLOCK_MONOTONIC */
	__u64 fence;	 /* 이 그림을 그린 울타리. 0 이면 모른다. 시간을 재는 데만 쓴다 */
	__u32 fence_ctx, fence_ring;
};

/* 소켓이 이어지면 앱이 먼저 보낸다. 바로 뒤에 capset_size 바이트의 Venus 기능 묶음. */
struct pv_hello {
	__u32 magic;
	__u32 version;
	__u64 window_size;
	__u32 align;	   /* 자원의 자리·크기 정렬. 2의 거듭제곱, 4096 이상 */
	__u32 capset_size;
	__u32 width, height; /* 화면. 0 이면 화면이 없다 */
	__u32 refresh_mhz;
	__u32 flags;
	__u64 outside_max; /* 창 밖에 잡아 줄 수 있는 가장 큰 총량. 넘으면 앱이 이음을 끊는다. 0 이면 안 잡아 준다 */
};

/*
 * 앱이 PV_REQ_F_SCANOUT 인 자원에 화면의 버퍼를 앞세울 수 있다. 그러면 GPU 는 그 버퍼에 바로 그리고, 창의 자리는
 * 비어 있다(CPU 로 읽으면 옛 내용이다). 앱은 화면이 물러난 그림을 놓은 뒤에 taken 을 올리려 하지만, 놓는 것이 늦으면
 * 먼저 올린다. 그래도 taken 뒤에는 바로 다시 그려도 된다: 화면이 아직 읽고 있으면 앱의 렌더러가 그 버퍼에 쓰는 제출을
 * 놓일 때까지 붙잡는다.
 */
#define PV_HELLO_F_DIRECT 0x1u

/* 앱이 PV_REQ_F_SHARED 를 안다. 없으면 게스트는 그런 자원을 만들어 주지 않고, 영상은 프로그램이 스스로 푼다 */
#define PV_HELLO_F_SHARE 0x2u

/* 게스트의 답. 이 뒤로 소켓에는 깨우는 1바이트만 오간다. */
struct pv_hello_reply {
	__u32 magic;
	__u32 version;
	__u32 error; /* 0 이면 됨, 아니면 errno */
	__u32 _p0;
};

#define PV_CAPSET_VENUS 4u /* virtio-gpu 의 기능 묶음 번호 */
#define PV_CAPSET_MAX 4096u

#endif
