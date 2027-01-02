/* SPDX-License-Identifier: MIT */
/*
 * 앱 안의 Venus 렌더러. 앱이 부르는 것은 이 파일뿐이다.
 *
 *   게스트의 Mesa → 게스트 모듈 → 창(공유 메모리) → 이 라이브러리 → virglrenderer → 폰의 Vulkan
 *
 * 한 프로세스에 하나만 돌 수 있다(virglrenderer 의 울타리 콜백에 부른 쪽을 가리키는 값이 없다).
 */
#ifndef POCKETOP_VENUS_H
#define POCKETOP_VENUS_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define POCKETOP_VENUS_API __attribute__((visibility("default")))

/* 게스트 모듈이 듣는 vsock 포트. 앱은 여기에 이은 소켓을 넘긴다. */
#define POCKETOP_VENUS_VSOCK_PORT 7001

struct pocketop_venus;
struct AHardwareBuffer;

/*
 * 화면 한 장. 게스트에는 모니터 하나로 보인다. 크기를 바꾸려면 새것으로 갈아 끼운다(pocketop_venus_set_display).
 *
 * 버퍼의 한 바퀴:
 *   앱이 쥠 --released--> 라이브러리가 그림 --present--> 앱이 쥠(SurfaceFlinger 에 올림) --released--> ...
 * 처음에는 모두 라이브러리의 것이다(released 를 부르지 않아도 된다).
 *
 * 앱이 present 를 받으면 할 일:
 *   1. ASurfaceTransaction 에 그 버퍼와 ready_fd 를 넣어 올린다.
 *   2. setOnCommit 에서 pocketop_venus_latched(frame): 게스트의 flip 이 이때 끝난다.
 *   3. 그 버퍼의 놓임 울타리가 오면 pocketop_venus_released(buffer, fd): 다시 그려도 되는 때.
 * 2 가 없어도 게스트는 제 시계로 넘어간다(앱이 가려진 때). 3 이 없으면 그 버퍼는 돌아오지 않고,
 * 남은 것이 없으면 새 장을 내지 않는다. 화면에 못 올린 장도 released 는 불러야 한다.
 */
struct pocketop_venus_display {
	uint32_t width, height;
	uint32_t refresh_mhz; /* 60Hz = 60000 */
	/*
	 * 앱이 만든 AHardwareBuffer 들. 3~8장, 기본 4장. 모두 width x height, 1겹,
	 * AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM, 용도는 적어도
	 *   GPU_COLOR_OUTPUT | GPU_SAMPLED_IMAGE | COMPOSER_OVERLAY.
	 * CPU 용도는 direct 일 때만 넣는다(배치가 한 줄씩으로 바뀐다). 라이브러리가 참조를 하나씩 더 쥔다.
	 * 알파는 뜻이 없다: 불투명으로 올린다(setBufferTransparency OPAQUE).
	 */
	uint32_t buffer_count;
	struct AHardwareBuffer *const *buffers;
	/*
	 * 새 장이 나왔다. 라이브러리의 한 스레드에서만, frame 이 커지는 순서로 불린다(1 부터, 건너뛰지 않는다).
	 *   buffer   buffers 안의 번호. released 를 부를 때까지 앱의 것.
	 *   ready_fd 다 그려지면 끝나는 sync_fd. 앱이 가져가 닫는다. -1 이면 이미 다 그려졌다.
	 *   flip_ns  게스트의 요청을 읽은 때(CLOCK_MONOTONIC).
	 * 오래 막지 않는다. 이 안에서 released, latched, vsync 를 불러도 되고 stop 은 안 된다.
	 * stop 이 돌아온 뒤에는 불리지 않는다(못 멈췄다고 답한 때도).
	 */
	void (*present)(void *user, uint32_t buffer, int ready_fd, uint64_t frame, uint64_t flip_ns);
	/*
	 * 1 이면 컴포지터가 그리는 그림에 앱의 버퍼를 앞세워 복사를 없앤다. 버퍼의 용도에 CPU_READ_OFTEN 을 더해 한
	 * 줄씩 놓이게 만들어야 하고, buffer_count - 2 장까지 빌려준다(KWin 은 2~3장을 쓴다: 6장을 권한다).
	 * 배치가 맞지 않거나 빌려줄 것이 없으면 까닭을 로그에 남기고 그 그림은 복사한다. 앱이 할 일은 같다.
	 * 한 버퍼가 화면에 있는 동안은 게스트가 거기에 그리지 못하게 붙잡는다: released 의 release_fd 를 꼭 넘긴다.
	 */
	int32_t direct;
	/*
	 * 게스트의 vblank 를 화면이 장을 집는 때(latched)보다 이만큼 앞에 둔다: KWin 이 낸 그림이 복사되고 화면에
	 * 넘어갈 시간이다. 모자라면 한 박자씩 늦고, 남으면 그만큼 지연이 는다. 0 이면 기본(1000us), 음수면 0.
	 */
	int32_t vblank_lead_us;
	void *user; /* present 에 넘긴다. NULL 이면 config 의 user */
};

struct pocketop_venus_config {
	/* 창 전체(게스트의 물리 메모리와 같은 쪽). 쪽 경계에서 시작하고, stop 이 끝날 때까지 살아 있어야 한다. */
	void *window;
	size_t window_size;
	/* 게스트의 7001 에 이은 스트림 소켓. 안에서 복제하므로 부른 쪽의 fd 는 부른 쪽이 닫는다. */
	int fd;
	/* NULL 이면 stderr. 여러 스레드에서 불린다. 줄바꿈은 없다. */
	void (*log)(void *user, const char *line);
	/*
	 * 게스트가 끊겼거나 약속을 어겨 렌더러가 스스로 멈출 때 한 번. 정리는 이 뒤에 이어지므로 다른 스레드에서 stop 을
	 * 부른다. 이 안에서는 부르지 않고, stop 을 부르는 스레드가 쥔 잠금도 기다리지 않는다. stop 이 돌아온 뒤에는 오지 않는다.
	 */
	void (*stopped)(void *user, const char *reason);
	void *user;
	/* NULL 이면 화면이 없다: 게스트의 모니터가 끊긴 것으로 보인다. 시작할 때 베끼므로 부른 뒤 없애도 된다. */
	const struct pocketop_venus_display *display;
	/*
	 * 일이 떨어진 뒤 자기 전에 링을 지켜보는 시간. 0 이면 기본(200us), 음수면 지켜보지 않고 바로 잔다.
	 * 길면 다음 요청을 빨리 받고 CPU 를 더 쓴다.
	 */
	int32_t spin_us;
	/*
	 * 프로그램마다의 Venus 링을 읽는 스레드가 할 일 없이 깨어 있는 가장 짧은 시간. 0 이면 Mesa 가 정한 1ms.
	 * 한 박자보다 길게(60Hz 면 20000) 하면 장마다 링을 깨우는 일이 없어지고, 대신 그 스레드가 0.1ms 쯤마다
	 * 깨어 링을 본다.
	 */
	int32_t ring_idle_us;
	/*
	 * 창 밖에 잡아 줄 GPU 메모리의 한도(바이트). 0 이면 기본(1GB). 게스트의 CPU 가 보지 않는 버퍼(컴포지터의 그림, 창마다의
	 * 버퍼)가 여기 든다. 이 프로세스의 메모리이고, 넘으면 창에 자리를 잡는다.
	 */
	uint64_t outside_max;
	/*
	 * 폰의 Vulkan 대신 쓸 드라이버(ICD)의 파일 이름이나 경로. 로더 없이 바로 부른다. NULL 이면 폰의 것이다. 열 수 없거나 창을 들일 수
	 * 있는 장치가 없으면 까닭을 log 에 남기고 폰의 것으로 돈다. 어느 것으로 도는지는 pocketop_venus_describe 의 첫 줄에 있다.
	 */
	const char *vulkan_driver;
	/*
	 * 프로그램이 자원 없이 바로 잡는 GPU 메모리(vkAllocateMemory)를 막는 선(바이트). 잡고 나서 폰에 남을 메모리(/proc/meminfo 의
	 * MemAvailable)가 own_floor 보다 적으면 1.5초까지 기다렸다 VK_ERROR_OUT_OF_DEVICE_MEMORY 로 거절한다. 그래픽 드라이버가 쥐고 있던 것
	 * (GpuFreePagePool)에서 나오는 것은 남은 메모리를 줄이지 않는 것으로 센다. 그 아래에서도 모두 합쳐 own_extra 까지는 늘 수 있고(창을 열고 메뉴를 펴는 데 드는 것.
	 * 작은 것도 모이면 몇 GB 라 크기로는 가르지 않는다), 놓았다 다시 잡는 것과 쥐고 있던 것이 own_keep 넘게 남는 것은 는 것으로 세지 않는다
	 * (own_keep 은 폰의 몫이다: 다른 것이 메모리를 더 쓸 때 커널이 거기서 돌려받는다). 드라이버가 새로 얻어야 하는 것은 own_hard 가 남을 때만 준다. 컴포지터
	 * (kwin_wayland)는 거절하지 않는다.
	 * own_floor 가 0 이면 세기만 한다.
	 */
	uint64_t own_floor, own_hard, own_extra, own_keep;
};

/* 모두 시작한 뒤로 쌓인 수. 뒤의 넷은 지금 값. */
struct pocketop_venus_stats {
	uint64_t requests;	   /* 요청 링에서 읽은 요청 */
	uint64_t submits;	   /* 그 가운데 Venus 명령 */
	uint64_t copied_bytes;	   /* 창에서 앱으로 베낀 바이트(요청뿐. 그림과 버퍼는 베끼지 않는다) */
	uint64_t fences;	   /* 끝낸 울타리 */
	uint64_t sleeps;	   /* 배차 스레드가 잔 횟수 */
	uint64_t wakes_received;   /* 게스트가 깨운 횟수 */
	uint64_t wakes_sent;	   /* 게스트를 깨운 횟수 */
	uint64_t dead_contexts;	   /* 틀린 명령이나 모자란 메모리로 멈춘 컨텍스트 */
	uint32_t contexts;
	/*
	 * 프로그램은 끝났는데 2초가 넘도록 없애지 못한 컨텍스트. 다른 프로그램은 그대로 돌지만 그 메모리와 칸은 돌아오지
	 * 않고, stop 은 못 멈춘다고 답한다.
	 */
	uint32_t stuck_contexts;
	uint32_t resources;
	uint64_t resource_bytes; /* 창 안과 밖을 더한 것 */
	uint64_t outside_bytes, outside_max;
	bool own_driver; /* 폰의 것이 아니라 vulkan_driver 로 돈다 */
	uint64_t direct_frames, copied_frames; /* 첫째 화면에 복사 없이 낸 장과 복사해 낸 장 */
};

/*
 * 게스트와 인사하고 돌기 시작한다. 안 되면 NULL 이고 까닭은 log 로 나간다. errno 가 ETIMEDOUT 이면 게스트가 5초 동안 답이
 * 없던 것이다: 바쁘거나 앞의 이음을 치우는 중일 수 있으니 기다렸다 다시 부른다. 그 밖은 다시 불러도 같다(게스트가 거절함
 * ECONNREFUSED, 드라이버가 모자람 ENOTSUP, 이미 돌고 있음 EBUSY …).
 * 드라이버에 VK_EXT_external_memory_host 가 없으면 시작하지 않는다.
 */
POCKETOP_VENUS_API struct pocketop_venus *
pocketop_venus_start(const struct pocketop_venus_config *config);

/*
 * 도는 것을 모두 끝내고 GPU 를 기다린 뒤 돌아온다. 3초 안에 끝나지 않으면 거짓이다. 게스트와의 이음은 어느 쪽이든 끊는다.
 *
 *   참    다 끝났다. 창을 없애도 되고 새로 시작해도 된다.
 *   거짓  GPU 나 드라이버가 돌아오지 않는다: 오지 않을 신호를 기다리는 일을 남기고 죽은 프로그램이 이렇게 만들 수 있다. 창,
 *         화면의 버퍼, 콜백을 스레드들이 아직 쥐고 있으니 아무것도 풀지 말고 이 프로세스를 끝낸다. 이 프로세스에서는 다시
 *         시작할 수 없다. present 와 stopped 는 더 오지 않고 log 는 올 수 있다.
 */
POCKETOP_VENUS_API bool pocketop_venus_stop(struct pocketop_venus *venus);

POCKETOP_VENUS_API void
pocketop_venus_get_stats(struct pocketop_venus *venus, struct pocketop_venus_stats *stats);

/*
 * 창 밖에 지금보다 얼마나 더 잡아도 되는지(바이트). 폰의 남은 메모리를 보고 1초에 한 번쯤 부른다. 부르지 않으면 outside_max 까지다.
 * 이미 잡은 것을 놓게 하지는 않는다. 프로그램들이 자원 없이 바로 잡는 메모리는 own_floor 로 막는다.
 */
POCKETOP_VENUS_API void
pocketop_venus_set_spare(struct pocketop_venus *venus, uint64_t bytes);

/*
 * 어느 드라이버로 도는지와 무엇이 GPU 메모리를 얼마나 쓰는지 사람이 읽는 글로: 창의 쓴 양과 가장 큰 빈 자리, 창 밖의 양, 그 아래 프로그램마다 한 줄
 * (많이 쓰는 것부터). 자원을 모두 훑으므로 자주 부르지 않는다.
 */
POCKETOP_VENUS_API void
pocketop_venus_describe(struct pocketop_venus *venus, char *out, size_t size);

/*
 * 게스트가 "앱의 영상 해독도 쓴다" 고 잡은 자원(PV_REQ_F_SHARED)의 메모리를 memfd 로 내준다. 다른 프로세스로 넘겨 거기서 그림을
 * 쓰라고 있다. 그런 자원이 아니거나 아직 없으면 -1: 게스트의 요청이 링에 남아 있을 수 있으니 조금 뒤 다시 묻는다. 받은 fd 는
 * 부른 쪽이 닫는다. 크기는 바뀌지 않는다. 게스트가 자원을 없애면 그 메모리를 비우고 파일에 F_SEAL_SEAL 을 단다: 받은 쪽은 쓴 뒤마다 그것을
 * 보고, 달렸으면 똑같이 비우고 놓는다. 읽기만 할 때는 맵 대신 pread 로 읽는다. 그러지 않으면 쓰거나 읽은 만큼이 한도 밖에 남는다. 아무 스레드에서나.
 */
POCKETOP_VENUS_API int
pocketop_venus_share(struct pocketop_venus *venus, uint32_t res_id, uint64_t *size);

/* GPU 울타리 하나의 시간 */
struct pocketop_venus_frame {
	uint32_t queued_us; /* 요청을 읽은 때 → GPU 큐에 건 때. Mesa 의 링을 따라잡는 시간이 들어간다 */
	/*
	 * 건 때 → 끝난 때. 울타리는 그리기 제출의 바로 뒤에 걸려 GPU 가 이미 시작했을 수 있다:
	 * GPU 가 일한 시간의 아래쪽 어림이다.
	 */
	uint32_t gpu_us;
};

/*
 * 지난번 부른 뒤 끝난 GPU 울타리들을 꺼낸다. 돌려주는 값은 꺼낸 수. 안의 자리(4096)가 넘치면 오래된 것부터
 * 버린다. CPU 타임라인(0번)의 울타리는 넣지 않는다.
 */
POCKETOP_VENUS_API uint32_t
pocketop_venus_take_frames(struct pocketop_venus *venus, struct pocketop_venus_frame *out, uint32_t max);

/*
 * 화면의 셋. display 를 준 때만 뜻이 있다. 아무 스레드에서나 부르고, 막히지 않는다.
 */

/*
 * 앱이 버퍼를 돌려준다. release_fd 는 앞선 쓰임이 끝나면 끝나는 sync_fd 이고 라이브러리가 가져가 닫는다.
 * -1 이면 이미 끝났다. 앱의 것이 아닌 번호면 로그만 남기고 fd 를 닫는다.
 */
POCKETOP_VENUS_API void
pocketop_venus_released(struct pocketop_venus *venus, uint32_t buffer, int release_fd);

/*
 * SurfaceFlinger 가 그 장을 집었다(화면에 나타난 때가 아니다). time_ns 는 CLOCK_MONOTONIC.
 * 번호가 더 큰 것을 알리면 그 앞의 장도 끝난 것으로 본다.
 */
POCKETOP_VENUS_API void
pocketop_venus_latched(struct pocketop_venus *venus, uint64_t frame, uint64_t time_ns);

/*
 * 화면의 박자. 게스트의 vblank 를 여기에 맞춘다. 게스트가 제 시계로 이어 가므로 매번 부를 필요는 없다:
 * 1초에 몇 번이면 되고, 주기가 바뀌면 바로 부른다. time_ns 는 CLOCK_MONOTONIC(Choreographer 의
 * frameTimeNanos 와 같은 시계), period_ns 는 한 박자의 길이.
 */
POCKETOP_VENUS_API void
pocketop_venus_vsync(struct pocketop_venus *venus, uint64_t time_ns, uint64_t period_ns);

/* 화면에 낸 한 장의 시간. 때는 모두 CLOCK_MONOTONIC 의 ns. */
struct pocketop_venus_display_frame {
	uint64_t frame;	    /* present 의 frame */
	uint64_t submit_ns; /* 게스트가 이 그림을 그리라고 한 것을 읽은 때. 그리기를 붙잡았으면 그 앞이다. 0 이면 모른다 */
	uint64_t flip_ns;   /* 게스트의 요청을 읽은 때 */
	uint64_t render_ns; /* 게스트의 그리기가 GPU 에서 끝난 때 */
	uint64_t ready_ns;  /* 그 장이 버퍼에 다 들어간 때(복사하지 않는 길이면 render_ns 와 같다) */
	uint32_t copy_us;   /* GPU 가 복사에 쓴 시간. GPU 의 시계로 잰다. 0 이면 복사하지 않았다 */
	uint32_t wait_us;   /* 빈 버퍼를 기다린 시간. 바로 그린 장이면 화면이 그 버퍼를 놓을 때까지 그리기를 붙잡은 시간 */
};

/* 지난번 부른 뒤 ready_ns 까지 정해진 장들을 꺼낸다. 자리는 1024. 넘치면 오래된 것부터 버린다. */
POCKETOP_VENUS_API uint32_t
pocketop_venus_take_display_frames(struct pocketop_venus *venus,
				   struct pocketop_venus_display_frame *out, uint32_t max);

/*
 * 앱이 쥔 버퍼(present 를 받고 released 를 부르기 전)의 그림을 R8G8B8A8, 한 줄 width*4 바이트로 옮긴다.
 * 사진과 시험용이다. GPU 를 기다리며 막힌다. 됐으면 0.
 */
POCKETOP_VENUS_API int
pocketop_venus_read_buffer(struct pocketop_venus *venus, uint32_t buffer, void *rgba);

/*
 * 모니터를 바꿔 꽂았다: 첫째 화면을 크기가 다른 새것으로 갈아 끼운다. 게스트에서는 모니터가 뽑히지 않고 모드만 바뀌므로 창과 프로그램은 그대로다.
 * config 에 화면을 준 때만 쓸 수 있다.
 *
 * 되면 참이다. 돌아온 뒤에는 앞선 화면의 present 가 더 오지 않고 앱이 그 버퍼를 놓아도 된다: 게스트가 아직 쥐고 있는 버퍼의 메모리는
 * 라이브러리가 게스트가 놓을 때까지 살려 둔다. 새 화면의 released 와 latched 는 새 버퍼와 새 장(다시 1 부터)의 것이므로, 앞선 화면의 것을 이 뒤에
 * 넘기지 않는다. 게스트가 새 크기로 그리기까지(수백 ms) 새 화면의 present 는 오지 않는다. 안 되면 거짓이고 앞선 화면이 그대로 돈다.
 * 막히는 것과 부르는 법은 set_second 와 같다.
 */
POCKETOP_VENUS_API bool
pocketop_venus_set_display(struct pocketop_venus *venus, const struct pocketop_venus_display *display);

/* 크기는 그대로고 모니터의 주사율만 바뀌었다. 게스트의 모드만 바꾼다. 박자는 vsync 가 준다 */
POCKETOP_VENUS_API void
pocketop_venus_set_refresh(struct pocketop_venus *venus, uint32_t refresh_mhz);

/* 첫째 화면의 vblank_lead_us 를 도는 동안 바꾼다. 다음 박자부터 듣는다. 새 화면(set_display)은 제 것으로 다시 시작한다 */
POCKETOP_VENUS_API void
pocketop_venus_set_lead(struct pocketop_venus *venus, int32_t lead_us);

/*
 * 둘째 화면: 도는 동안 모니터를 하나 더 꽂고 뺀다. 게스트에는 그대로 모니터 하나가 꽂히고 빠진 것으로 보인다. config 에 화면을
 * 준 때만 쓸 수 있다. 첫째와 서로 기다리지 않는다: 박자도 버퍼도 따로다. direct 는 보지 않고 늘 복사한다. 켜지 않은 동안 드는 것은 없다.
 *
 * set_second: NULL 이면 뺀다. 이미 있으면 새것으로 바꾼다(크기가 바뀐 때). 되면 참이고, 안 되면 까닭을 로그에 남기고 빠진 채로 둔다.
 * 베끼므로 display 는 부른 뒤 없애도 된다. 돌아온 뒤에는 앞선 화면의 present 가 더 오지 않고 앱이 그 버퍼를 놓아도 된다. 앞선 화면의 present 가
 * 끝나기를 기다리므로 present 안에서, 또는 present 가 기다리는 잠금을 쥐고 부르지 않는다. 한 번에 한 스레드에서만, stop 과 겹치지 않게
 * 부른다. 렌더러가 스스로 멈추면(stopped) 둘째도 없어진다.
 *
 * 나머지는 첫째 화면의 같은 이름과 같다. 둘째가 없을 때 불러도 된다(fd 는 닫는다).
 */
POCKETOP_VENUS_API bool
pocketop_venus_set_second(struct pocketop_venus *venus, const struct pocketop_venus_display *display);
POCKETOP_VENUS_API void
pocketop_venus_second_released(struct pocketop_venus *venus, uint32_t buffer, int release_fd);
POCKETOP_VENUS_API void
pocketop_venus_second_latched(struct pocketop_venus *venus, uint64_t frame, uint64_t time_ns);
POCKETOP_VENUS_API void
pocketop_venus_second_vsync(struct pocketop_venus *venus, uint64_t time_ns, uint64_t period_ns);
POCKETOP_VENUS_API uint32_t
pocketop_venus_take_second_frames(struct pocketop_venus *venus, struct pocketop_venus_display_frame *out, uint32_t max);
POCKETOP_VENUS_API int
pocketop_venus_read_second(struct pocketop_venus *venus, uint32_t buffer, void *rgba);

/*
 * 그리기에 드는 스레드의 번호(tid). ADPF(APerformanceHint_createSession)에 넘기라고 준다. 돌려주는 값은
 * 적은 수. 프로그램이 뜨고 꺼지면 바뀌므로 1초에 한 번쯤 다시 묻는다.
 */
POCKETOP_VENUS_API uint32_t
pocketop_venus_get_threads(struct pocketop_venus *venus, int32_t *tids, uint32_t max);

#ifdef __cplusplus
}
#endif

#endif
