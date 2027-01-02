/* SPDX-License-Identifier: MIT */
/*
 * 화면 내기: 게스트가 낸 그림(창 안의 자원)을 GPU 로 앱의 버퍼에 옮겨 앱에 넘긴다.
 *
 *   게스트의 flip → 배차 스레드(pv_display_flip) → 이 파일의 스레드: 빈 버퍼 고르기 → 복사를 걸기 → present
 *
 * 복사는 렌더러의 컨텍스트들과 다른 VkDevice 에서 한다. 게스트는 다 그려진 뒤에 flip 을 보내므로 두 장치 사이에
 * 맞출 것이 없다. 복사는 한 번에 하나만 건다: 새 장을 넘겼다고 적을 때(pv_disp.taken) 앞 장의 자원은 다 읽은
 * 뒤여야 게스트가 거기에 다시 그릴 수 있다.
 *
 * 바로 그리는 길(config.direct): 컴포지터가 그림을 만들 때 앱의 버퍼를 그 자원에 앞세운다(pv_display_lend).
 * 그러면 flip 은 번호만 넘기면 된다. 대신 물러난 버퍼를 화면이 한 박자쯤 더 읽는 동안 게스트가 거기에 다시 그리면 안
 * 된다. 컴포지터는 KMS 에서 놓임을 보지 않고 flip 이 끝나면 앞 버퍼를 다시 쓴다. 그렇다고 flip 을 놓임까지 미루면 한
 * 장이 두 박자를 쓴다. 그래서 flip 은 바로 끝내고, 그 버퍼에 쓰는 제출만 GPU 에 걸기 전에 붙잡는다
 * (pv_display_wait_writable). 컴포지터에게는 그리는 시간이 길어진 것으로 보여 스스로 한 박자 앞서 그린다.
 * 앞세우지 못한 그림은 그대로 복사한다.
 *
 * 모니터를 바꿔 꽂으면 host.c 가 이 화면을 새것으로 갈아 끼운다. 게스트는 옛 화면에서 빌린 버퍼를 한동안 더 쥐고 있고, 크기가 같으면
 * 계속 쓰기도 한다. 그래서 자원이 그 dma-buf 를 따로 쥐고(pv_res.range), 다른 화면의 버퍼에 그린 장은 거기서 읽어 복사한다.
 *
 * 밀리면 새 장만 남긴다. 버퍼가 모두 앱에 있으면 돌려받을 때까지 기다리고, 그동안 게스트의 flip 도 끝나지 않는다.
 *
 * 박자: 앱이 준 vsync 의 위상을 화면이 장을 집은 때(latched)로 고쳐, 게스트의 시계로 옮겨 창에 적는다.
 */
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <unistd.h>
#include <linux/sync_file.h>
#include <vulkan/vulkan_core.h>
#ifdef __ANDROID__
#include <android/hardware_buffer.h>
#include <vulkan/vulkan_android.h>
#endif

#include "host.h"

#define MAX_BUFFERS 8
#define MAX_SOURCES 16
#define MAX_FRAMES 1024
#define DEFAULT_LEAD_US 1000
/*
 * 장은 보통 vblank 를 앞당긴 만큼보다 1.4ms 더 일찍 온다 (S26 에서 집기 3.4ms 앞, 앞당김 2ms). 1ms 를 더 기다려도 안 오면
 * 들여다보기 시작한다: 97% 의 장은 그 앞에 와서 더 깨는 일이 없다.
 */
#define LOOK_BEFORE_LEAD_NS 400000
#define LOOK_STEP_NS 300000
#define LOOK_TIMES 5
#define WRITE_WAIT_NS 100000000ull /* 화면이 놓지 않아도 이만큼(느린 화면은 네 박자) 뒤에는 그리게 한다 */
#define HOST_POINTER VK_EXTERNAL_MEMORY_HANDLE_TYPE_HOST_ALLOCATION_BIT_EXT
#define SYNC_FD VK_EXTERNAL_SEMAPHORE_HANDLE_TYPE_SYNC_FD_BIT

#define DEVICE_FUNCTIONS(X) \
	X(AllocateCommandBuffers) X(AllocateMemory) X(BeginCommandBuffer) X(BindBufferMemory) X(BindImageMemory) \
	X(CmdCopyBufferToImage) X(CmdCopyImageToBuffer) X(CmdPipelineBarrier) X(CmdResetQueryPool) X(CmdWriteTimestamp) \
	X(CreateBuffer) X(CreateCommandPool) X(CreateFence) X(CreateImage) X(CreateQueryPool) X(CreateSemaphore) \
	X(DestroyBuffer) X(DestroyCommandPool) X(DestroyDevice) X(DestroyFence) X(DestroyImage) X(DestroyQueryPool) \
	X(DestroySemaphore) X(DeviceWaitIdle) X(EndCommandBuffer) X(FreeCommandBuffers) X(FreeMemory) \
	X(GetBufferMemoryRequirements) X(GetDeviceQueue) X(GetImageMemoryRequirements) X(GetImageSubresourceLayout) \
	X(GetMemoryHostPointerPropertiesEXT) X(GetQueryPoolResults) X(MapMemory) X(QueueSubmit) X(ResetFences) \
	X(WaitForFences)

/* 앱의 버퍼 하나 */
struct image {
	struct AHardwareBuffer *ahb;
	VkImage image;
	VkDeviceMemory mem;
	VkCommandBuffer cmd;
	VkFence fence;
	VkSemaphore wait, ready;
	/* 아래는 mutex */
	bool ours;	    /* 거짓이면 앱의 것 */
	int release_fd;	    /* 앱이 돌려주며 준 울타리. -1 이면 없다 */
	uint64_t returned; /* 돌려받은 순서 */
	/* 바로 그리는 길 */
	int dmabuf_fd;	 /* -1 이면 빌려줄 수 없다 */
	bool lent;	 /* 게스트의 자원에 앞세웠다 */
	uint64_t holds; /* 화면이 읽고 있는 게스트의 장. 0 이면 없다. held 로 본다 */
	uint64_t held_back_ns; /* 다음 장을 그리는 제출들을 붙잡은 시간 */
};

/* 게스트의 자원을 이 장치에 들인 것. 같은 몇 장이 돌아가며 온다. */
struct source {
	struct pv_res *res;
	VkDeviceMemory mem;
	VkBuffer buffer;
	uint64_t used;
};

struct flip {
	struct pv_res *res; /* 참조 하나. NULL 이면 빈 칸 */
	int lent;	    /* 이 화면이 그 자원에 앞세운 버퍼. -1 이면 복사한다 */
	struct pv_flip info;
	uint64_t guest_frame, submit_ns, read_ns, render_ns;
};

struct pv_display {
	struct pv_host *host;
	uint32_t serial; /* 렌더러가 만든 몇 번째 화면인지. 1 부터 */
	struct pocketop_venus_display config;
	void *user; /* present 에 넘길 것 */
	struct pv_disp *shared;

	VkInstance instance;
	VkPhysicalDevice phys;
	VkDevice dev;
	VkQueue queue;
	uint32_t family;
	VkCommandPool pool;
	VkQueryPool queries;
	float tick_ns; /* 0 이면 GPU 시계를 못 쓴다 */
	bool sync_out, sync_in;
	bool foreign;
	VkPhysicalDeviceMemoryProperties memory;
	struct {
#define X(name) PFN_vk##name name;
		DEVICE_FUNCTIONS(X)
#undef X
		PFN_vkGetSemaphoreFdKHR GetSemaphoreFdKHR;
		PFN_vkImportSemaphoreFdKHR ImportSemaphoreFdKHR;
		PFN_vkGetMemoryFdKHR GetMemoryFdKHR;
		PFN_vkGetMemoryFdPropertiesKHR GetMemoryFdPropertiesKHR;
#ifdef __ANDROID__
		PFN_vkGetAndroidHardwareBufferPropertiesANDROID GetAndroidHardwareBufferPropertiesANDROID;
#endif
	} vk;

	pthread_t thread;
	bool started;
	pthread_mutex_t mutex;
	pthread_cond_t came_back; /* 앱이 버퍼를 돌려줬다. CLOCK_MONOTONIC */
	int wake_fd; /* 스레드가 볼 것이 생겼다. mutex 의 것을 바꾼 뒤에 쓴다 */
	bool stopping, dead_sources;
	struct image images[MAX_BUFFERS];
	uint64_t returns;
	struct flip next;
	uint64_t last_guest; /* 마지막으로 다룬 게스트의 장 */

	/* 스레드의 것 */
	struct source sources[MAX_SOURCES];
	uint64_t uses, frame;
	int busy;	      /* 복사가 걸려 있는 버퍼. -1 이면 없다 */
	int busy_fd;	      /* 그 복사의 울타리. 끝난 때를 묻는 데 쓴다 */
	struct pocketop_venus_display_frame busy_frame;
	bool failed_once;

	/* 바로 그리는 길. direct, stride, linear_size 는 시작한 뒤 바뀌지 않는다 */
	bool direct;
	bool has_modifiers;
	uint32_t stride;
	uint64_t linear_size;
	int front; /* 마지막으로 넘긴 버퍼 */
	/* 게스트에 아직 알리지 않은 장 (owe_taken). 스레드의 것 */
	struct {
		uint64_t guest_frame; /* 0 이면 없다 */
		int before;	      /* 이 버퍼가 놓이면 알린다 */
		uint64_t until_ns;    /* 안 놓여도 이때는 알린다 */
		uint32_t late;	      /* 잇달아 때를 넘긴 수 */
		uint32_t rest;	      /* 늦게 놓는 화면이다: 이만큼의 장은 바로 알린다 */
	} owed;

	pthread_mutex_t queue_mutex; /* queue 와 pool */

	pthread_mutex_t frame_mutex;
	struct pocketop_venus_display_frame frames[MAX_FRAMES];
	uint32_t frame_head, frame_tail;
	uint64_t direct_frames, copied_frames;

	pthread_mutex_t clock_mutex;
	uint64_t base_ns, period_ns; /* 앱이 준 박자 */
	int64_t phase_ns;	      /* 화면이 집는 때 - 박자 */
	bool has_phase;
	int64_t lead_ns;
	bool look;
	uint64_t flip_read_ns; /* 마지막 장이 온 때 */
	int64_t offset_ns[2]; /* 우리 시계 - 게스트 시계. 가장 작았던 것: 지난 묶음과 이번 묶음 */
	uint32_t offset_count;
	uint64_t guest_frames[32]; /* 우리의 장 번호 → 게스트의 장 번호 */
	uint64_t latched;
#ifndef __ANDROID__
	struct late { /* 시험용. test_submit */
		pthread_t thread;
		struct image *img; /* 있으면 스레드가 있다 */
		int fd;
		uint32_t count;
	} late;
#endif
};

/* ---- 박자 ---- */

/* clock_mutex 를 쥔 채로 부른다 */
static void publish_clock(struct pv_display *d)
{
	struct pv_disp *s = d->shared;
	const int64_t offset = d->offset_ns[0] < d->offset_ns[1] ? d->offset_ns[0] : d->offset_ns[1];
	int64_t at;

	if (!d->period_ns || offset == INT64_MAX)
		return;
	at = (int64_t)d->base_ns - offset + d->phase_ns - d->lead_ns;
	while (at <= 0)
		at += (int64_t)d->period_ns;

	const uint32_t seq = s->clock_seq | 1u;
	__atomic_store_n(&s->clock_seq, seq, __ATOMIC_RELAXED);
	__atomic_thread_fence(__ATOMIC_SEQ_CST);
	__atomic_store_n(&s->vblank_ns, (uint64_t)at, __ATOMIC_RELAXED);
	__atomic_store_n(&s->period_ns, d->period_ns, __ATOMIC_RELAXED);
	__atomic_store_n(&s->clock_seq, seq + 1, __ATOMIC_RELEASE);
}

/* 전하는 데 걸린 시간은 늘 더해지기만 하므로, 가장 작은 차이가 참에 가장 가깝다 */
static void learn_offset(struct pv_display *d, uint64_t guest_ns, uint64_t read_ns)
{
	const int64_t offset = (int64_t)(read_ns - guest_ns);

	pthread_mutex_lock(&d->clock_mutex);
	d->flip_read_ns = read_ns;
	const bool first = d->offset_ns[0] == INT64_MAX && d->offset_ns[1] == INT64_MAX;
	if (offset < d->offset_ns[1])
		d->offset_ns[1] = offset;
	if (++d->offset_count % 128 == 0) {
		d->offset_ns[0] = d->offset_ns[1];
		d->offset_ns[1] = INT64_MAX;
	}
	if (first || d->offset_count % 16 == 0)
		publish_clock(d);
	pthread_mutex_unlock(&d->clock_mutex);
}

/* 반 박자 안으로 접는다 */
static int64_t wrap(int64_t v, int64_t period)
{
	v %= period;
	if (v >= period / 2)
		v -= period;
	else if (v < -period / 2)
		v += period;
	return v;
}

void pv_display_vsync(struct pv_display *d, uint64_t time_ns, uint64_t period_ns)
{
	if (period_ns < 1000000 || period_ns > 1000000000)
		return;
	pthread_mutex_lock(&d->clock_mutex);
	/* 주기가 바뀌면 앞서 배운 위상은 틀리다 */
	if (d->period_ns && llabs((int64_t)(period_ns - d->period_ns)) > (int64_t)period_ns / 20) {
		d->has_phase = false;
		d->phase_ns = 0;
	}
	d->base_ns = time_ns;
	d->period_ns = period_ns;
	publish_clock(d);
	pthread_mutex_unlock(&d->clock_mutex);
}

static int64_t lead_of(int32_t us)
{
	return us < 0 ? 0 : (us ? us : DEFAULT_LEAD_US) * 1000ll;
}

void pv_display_pace(struct pv_display *d, int32_t lead_us, bool look)
{
	pthread_mutex_lock(&d->clock_mutex);
	d->lead_ns = lead_of(lead_us);
	d->look = look;
	publish_clock(d);
	pthread_mutex_unlock(&d->clock_mutex);
}

uint64_t pv_display_look_at(struct pv_display *d, uint64_t now)
{
	uint64_t at = 0;

	pthread_mutex_lock(&d->clock_mutex);
	if (d->look && d->period_ns && d->has_phase && d->flip_read_ns) {
		const int64_t beat = (int64_t)d->period_ns;
		const int64_t first = d->lead_ns + LOOK_BEFORE_LEAD_NS;
		const int64_t past = ((int64_t)(now - d->base_ns) - d->phase_ns) % beat;
		int64_t left = beat - (past < 0 ? past + beat : past); /* 다음에 집을 때까지 */

		/* 이 박자의 장이 벌써 왔거나 들여다볼 때가 다 지났으면 다음 박자 */
		if ((int64_t)(now - d->flip_read_ns) < beat - left || left <= first - (LOOK_TIMES - 1) * LOOK_STEP_NS)
			left += beat;
		/* 장이 이어서 오던 때만. 쉬는 화면은 깨우지 않는다 */
		if ((int64_t)(now - d->flip_read_ns) + left < beat * 5 / 2)
			at = now + (uint64_t)(left > first ? left - first : LOOK_STEP_NS - (first - left) % LOOK_STEP_NS);
	}
	pthread_mutex_unlock(&d->clock_mutex);
	return at;
}

void pv_display_latched(struct pv_display *d, uint64_t frame, uint64_t time_ns)
{
	pthread_mutex_lock(&d->clock_mutex);
	if (!d->period_ns) {
		d->period_ns = 1000000000000ull / d->config.refresh_mhz;
		d->base_ns = time_ns;
	}
	const int64_t period = (int64_t)d->period_ns;
	const int64_t phase = wrap((int64_t)(time_ns - d->base_ns), period);

	d->phase_ns = d->has_phase ? wrap(d->phase_ns + wrap(phase - d->phase_ns, period) / 8, period) : phase;
	d->has_phase = true;
	publish_clock(d);
	if (frame > d->latched && d->guest_frames[frame % 32]) {
		d->latched = frame;
		__atomic_store_n(&d->shared->latched, d->guest_frames[frame % 32], __ATOMIC_RELEASE);
	}
	pthread_mutex_unlock(&d->clock_mutex);
	pv_notify_guest(d->host, false);
}

/* 지금 끝나 있으면 참 */
static bool signaled(int fd)
{
	struct pollfd pfd = { .fd = fd, .events = POLLIN };

	return fd < 0 || poll(&pfd, 1, 0) == 1;
}

/* ---- Vulkan ---- */

static int32_t memory_type(struct pv_display *d, uint32_t bits, VkMemoryPropertyFlags want)
{
	for (uint32_t i = 0; i < d->memory.memoryTypeCount; i++)
		if ((bits & 1u << i) && (d->memory.memoryTypes[i].propertyFlags & want) == want)
			return (int32_t)i;
	return -1;
}

static bool vk_ok(struct pv_display *d, VkResult ret, const char *what)
{
	if (ret != VK_SUCCESS)
		pv_log(d->host, "화면: %s 실패 %d", what, ret);
	return ret == VK_SUCCESS;
}

/* ---- 바로 그리는 길의 배치 ---- */

/* 게스트의 GBM 이 만드는 것과 같은 그림(한 줄씩 놓임)을 이 드라이버가 어떻게 놓는지 */
static bool create_linear(struct pv_display *d, VkImage *image)
{
	static const uint64_t linear = 0; /* DRM_FORMAT_MOD_LINEAR */
	const VkImageDrmFormatModifierListCreateInfoEXT modifiers = {
		.sType = VK_STRUCTURE_TYPE_IMAGE_DRM_FORMAT_MODIFIER_LIST_CREATE_INFO_EXT, .drmFormatModifierCount = 1,
		.pDrmFormatModifiers = &linear,
	};
	const VkExternalMemoryImageCreateInfo external = {
		.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO, .pNext = &modifiers,
		.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT,
	};
	const VkImageCreateInfo info = {
		.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, .pNext = &external, .imageType = VK_IMAGE_TYPE_2D,
		.format = VK_FORMAT_R8G8B8A8_UNORM, .extent = { d->config.width, d->config.height, 1 },
		.mipLevels = 1, .arrayLayers = 1, .samples = VK_SAMPLE_COUNT_1_BIT,
		.tiling = VK_IMAGE_TILING_DRM_FORMAT_MODIFIER_EXT,
		.usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT |
			 VK_IMAGE_USAGE_TRANSFER_DST_BIT,
	};
	const VkImageSubresource plane = { .aspectMask = VK_IMAGE_ASPECT_MEMORY_PLANE_0_BIT_EXT };
	VkSubresourceLayout layout;
	VkMemoryRequirements req;

	if (!vk_ok(d, d->vk.CreateImage(d->dev, &info, NULL, image), "한 줄씩 놓인 그림 만들기"))
		return false;
	d->vk.GetImageSubresourceLayout(d->dev, *image, &plane, &layout);
	d->vk.GetImageMemoryRequirements(d->dev, *image, &req);
	d->stride = layout.offset ? 0 : (uint32_t)layout.rowPitch;
	d->linear_size = req.size;
	return true;
}

static int64_t dmabuf_size(int fd)
{
	return fd < 0 ? -1 : (int64_t)lseek(fd, 0, SEEK_END);
}

/*
 * 프로그램의 컨텍스트가 이 버퍼를 들일 수 있는지 같은 방법(vkr_fix_import_info_with_range_dmabuf)으로 해 본다. 거절하는 드라이버에
 * 앞세우면 컴포지터가 그림을 만들지 못한다.
 */
static bool can_import(struct pv_display *d, int dmabuf_fd)
{
	VkMemoryFdPropertiesKHR props = { .sType = VK_STRUCTURE_TYPE_MEMORY_FD_PROPERTIES_KHR };
	VkImportMemoryFdInfoKHR import = {
		.sType = VK_STRUCTURE_TYPE_IMPORT_MEMORY_FD_INFO_KHR,
		.handleType = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT,
	};
	VkMemoryAllocateInfo alloc = {
		.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .pNext = &import, .allocationSize = d->linear_size,
	};
	VkDeviceMemory memory;
	int32_t type;

	if (!vk_ok(d, d->vk.GetMemoryFdPropertiesKHR(d->dev, import.handleType, dmabuf_fd, &props), "dma-buf 의 성질") ||
	    (type = memory_type(d, props.memoryTypeBits, 0)) < 0 ||
	    (import.fd = fcntl(dmabuf_fd, F_DUPFD_CLOEXEC, 0)) < 0)
		return false;
	alloc.memoryTypeIndex = (uint32_t)type;
	if (!vk_ok(d, d->vk.AllocateMemory(d->dev, &alloc, NULL, &memory), "dma-buf 들이기")) {
		close(import.fd); /* 들이면 드라이버의 것이 된다 */
		return false;
	}
	d->vk.FreeMemory(d->dev, memory, NULL);
	return true;
}

#ifdef __ANDROID__
/*
 * AHB 의 dma-buf. NDK 에는 바로 얻는 함수가 없지만, 다른 프로세스에 넘기는 공개 함수가 소켓으로 fd 들을 보낸다.
 * 첫 번째가 그림의 메모리다(나머지는 제조사의 덧붙은 정보). 맞는지는 크기로 한 번 더 본다.
 */
static int ahb_dmabuf(struct AHardwareBuffer *ahb)
{
	char data[4096];
	union {
		struct cmsghdr align;
		char bytes[CMSG_SPACE(16 * sizeof(int))];
	} control;
	struct iovec iov = { .iov_base = data, .iov_len = sizeof(data) };
	struct msghdr msg = {
		.msg_iov = &iov, .msg_iovlen = 1, .msg_control = control.bytes, .msg_controllen = sizeof(control.bytes),
	};
	int pair[2], first = -1;

	if (socketpair(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0, pair))
		return -1;
	if (!AHardwareBuffer_sendHandleToUnixSocket(ahb, pair[0]) &&
	    recvmsg(pair[1], &msg, MSG_CMSG_CLOEXEC | MSG_DONTWAIT) > 0)
		for (struct cmsghdr *c = CMSG_FIRSTHDR(&msg); c; c = CMSG_NXTHDR(&msg, c)) {
			if (c->cmsg_level != SOL_SOCKET || c->cmsg_type != SCM_RIGHTS)
				continue;
			for (size_t i = 0; i < (c->cmsg_len - CMSG_LEN(0)) / sizeof(int); i++) {
				int fd;

				memcpy(&fd, CMSG_DATA(c) + i * sizeof(int), sizeof(int));
				if (first < 0)
					first = fd;
				else
					close(fd);
			}
		}
	close(pair[0]);
	close(pair[1]);
	return first;
}

/* 앱의 버퍼가 게스트의 그림과 같은 꼴로 놓였는지 본다. 하나라도 다르면 까닭을 적고 모두 복사한다. */
static void setup_direct(struct pv_display *d)
{
	VkImage probe = VK_NULL_HANDLE;
	const char *why = NULL;

	if (!d->has_modifiers)
		why = "드라이버에 dma-buf 확장이 없음";
	else if (!create_linear(d, &probe))
		why = "한 줄씩 놓인 그림을 못 만듦";
	d->vk.DestroyImage(d->dev, probe, NULL);
	for (uint32_t i = 0; i < d->config.buffer_count && !why; i++) {
		struct image *img = &d->images[i];
		AHardwareBuffer_Desc desc;

		AHardwareBuffer_describe(img->ahb, &desc);
		if (!(desc.usage & (AHARDWAREBUFFER_USAGE_CPU_READ_MASK | AHARDWAREBUFFER_USAGE_CPU_WRITE_MASK)))
			why = "버퍼에 CPU 용도가 없음(압축된 배치일 수 있음)";
		else if (desc.stride * 4 != d->stride)
			why = "버퍼의 한 줄 길이가 다름";
		else if ((img->dmabuf_fd = ahb_dmabuf(img->ahb)) < 0)
			why = "버퍼의 dma-buf 를 얻지 못함";
		else if (dmabuf_size(img->dmabuf_fd) < (int64_t)d->linear_size)
			why = "버퍼가 그림보다 작음";
		else if (!can_import(d, img->dmabuf_fd))
			why = "드라이버가 버퍼의 dma-buf 를 들이지 않음";
		if (why || !i)
			pv_log(d->host, "화면: 버퍼 한 줄 %u 바이트, 크기 %lld, 드라이버의 그림은 한 줄 %u, 크기 %llu",
			       desc.stride * 4, (long long)dmabuf_size(img->dmabuf_fd), d->stride,
			       (unsigned long long)d->linear_size);
	}
	d->direct = !why;
	pv_log(d->host, "화면: 바로 그리는 길 %s%s", why ? "끔: " : "켬", why ? why : "");
}
#else
static void setup_direct(struct pv_display *d)
{
	d->direct = d->has_modifiers && d->stride;
	for (uint32_t i = 0; i < d->config.buffer_count; i++)
		d->direct = d->direct && dmabuf_size(d->images[i].dmabuf_fd) >= (int64_t)d->linear_size &&
			    can_import(d, d->images[i].dmabuf_fd);
	pv_log(d->host, "화면: 바로 그리는 길 %s", d->direct ? "켬" : "끔");
}
#endif

/* 앱의 버퍼를 그림으로 들인다. 안드로이드가 아니면(QEMU 시험) 같은 꼴의 보통 그림을 만든다. */
static bool create_image(struct pv_display *d, struct image *img)
{
	VkExternalMemoryImageCreateInfo external = { .sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO };
	VkImageCreateInfo info = {
		.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, .imageType = VK_IMAGE_TYPE_2D,
		.format = VK_FORMAT_R8G8B8A8_UNORM, .extent = { d->config.width, d->config.height, 1 },
		.mipLevels = 1, .arrayLayers = 1, .samples = VK_SAMPLE_COUNT_1_BIT, .tiling = VK_IMAGE_TILING_OPTIMAL,
		.usage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT,
	};
	VkMemoryDedicatedAllocateInfo dedicated = { .sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO };
	VkMemoryAllocateInfo alloc = { .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .pNext = &dedicated };
	uint32_t bits;

#ifdef __ANDROID__
	VkAndroidHardwareBufferPropertiesANDROID props = {
		.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID,
	};
	VkImportAndroidHardwareBufferInfoANDROID import = {
		.sType = VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID, .buffer = img->ahb,
	};
	if (!vk_ok(d, d->vk.GetAndroidHardwareBufferPropertiesANDROID(d->dev, img->ahb, &props), "AHB 의 성질"))
		return false;
	external.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID;
	info.pNext = &external;
	dedicated.pNext = &import;
	bits = props.memoryTypeBits;
	alloc.allocationSize = props.allocationSize;
#else
	/* 바로 그리는 길의 시험: AHB 대신 dma-buf 를 내보낼 수 있는 한 줄씩의 그림 */
	const bool linear = d->config.direct && d->has_modifiers;
	const VkExportMemoryAllocateInfo export = {
		.sType = VK_STRUCTURE_TYPE_EXPORT_MEMORY_ALLOCATE_INFO,
		.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT,
	};

	(void)external;
	if (linear && !create_linear(d, &img->image))
		return false;
	if (linear)
		dedicated.pNext = &export;
#endif
	if (!img->image && !vk_ok(d, d->vk.CreateImage(d->dev, &info, NULL, &img->image), "그림 만들기"))
		return false;
#ifndef __ANDROID__
	VkMemoryRequirements req;
	d->vk.GetImageMemoryRequirements(d->dev, img->image, &req);
	bits = req.memoryTypeBits;
	alloc.allocationSize = req.size;
#endif
	dedicated.image = img->image;
	alloc.memoryTypeIndex = (uint32_t)memory_type(d, bits, 0);
	if (!vk_ok(d, d->vk.AllocateMemory(d->dev, &alloc, NULL, &img->mem), "버퍼 들이기") ||
	    !vk_ok(d, d->vk.BindImageMemory(d->dev, img->image, img->mem, 0), "버퍼 묶기"))
		return false;
#ifndef __ANDROID__
	const VkMemoryGetFdInfoKHR get = {
		.sType = VK_STRUCTURE_TYPE_MEMORY_GET_FD_INFO_KHR, .memory = img->mem,
		.handleType = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT,
	};
	if (linear)
		return vk_ok(d, d->vk.GetMemoryFdKHR(d->dev, &get, &img->dmabuf_fd), "dma-buf 내보내기");
#endif
	return true;
}

static bool create_slot(struct pv_display *d, struct image *img)
{
	const VkCommandBufferAllocateInfo cmd = {
		.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, .commandPool = d->pool, .commandBufferCount = 1,
	};
	const VkFenceCreateInfo fence = { .sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO };
	const VkExportSemaphoreCreateInfo export = {
		.sType = VK_STRUCTURE_TYPE_EXPORT_SEMAPHORE_CREATE_INFO, .handleTypes = SYNC_FD,
	};
	const VkSemaphoreCreateInfo ready = {
		.sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO, .pNext = d->sync_out ? &export : NULL,
	};
	const VkSemaphoreCreateInfo wait = { .sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO };

	return create_image(d, img) && d->vk.AllocateCommandBuffers(d->dev, &cmd, &img->cmd) == VK_SUCCESS &&
	       d->vk.CreateFence(d->dev, &fence, NULL, &img->fence) == VK_SUCCESS &&
	       d->vk.CreateSemaphore(d->dev, &ready, NULL, &img->ready) == VK_SUCCESS &&
	       d->vk.CreateSemaphore(d->dev, &wait, NULL, &img->wait) == VK_SUCCESS;
}

static bool has_extension(const VkExtensionProperties *props, uint32_t count, const char *name)
{
	for (uint32_t i = 0; i < count; i++)
		if (!strcmp(props[i].extensionName, name))
			return true;
	return false;
}

static void check_sync(struct pv_display *d, PFN_vkGetPhysicalDeviceExternalSemaphoreProperties get)
{
	const VkPhysicalDeviceExternalSemaphoreInfo info = {
		.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_EXTERNAL_SEMAPHORE_INFO, .handleType = SYNC_FD,
	};
	VkExternalSemaphoreProperties props = { .sType = VK_STRUCTURE_TYPE_EXTERNAL_SEMAPHORE_PROPERTIES };

	get(d->phys, &info, &props);
	d->sync_out = props.externalSemaphoreFeatures & VK_EXTERNAL_SEMAPHORE_FEATURE_EXPORTABLE_BIT;
	d->sync_in = props.externalSemaphoreFeatures & VK_EXTERNAL_SEMAPHORE_FEATURE_IMPORTABLE_BIT;
}

/* 창을 들일 수 있는 첫 장치에 큐 하나를 연다 */
static bool open_device(struct pv_display *d)
{
	const VkApplicationInfo app = { .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO, .apiVersion = VK_API_VERSION_1_1 };
	const VkInstanceCreateInfo info = { .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app };
	PFN_vkGetInstanceProcAddr get = d->host->vulkan;
	VkExtensionProperties *props = NULL;
	VkPhysicalDevice devs[8];
	uint32_t count = 8, props_count = 0;

	if (!get)
		return false;
#define LOAD(name) PFN_##name name = (PFN_##name)get(d->instance, #name)
	LOAD(vkCreateInstance);
	if (!vk_ok(d, vkCreateInstance(&info, NULL, &d->instance), "인스턴스 만들기"))
		return false;
	LOAD(vkEnumeratePhysicalDevices);
	LOAD(vkEnumerateDeviceExtensionProperties);
	LOAD(vkGetPhysicalDeviceQueueFamilyProperties);
	LOAD(vkGetPhysicalDeviceMemoryProperties);
	LOAD(vkGetPhysicalDeviceProperties);
	LOAD(vkGetPhysicalDeviceExternalSemaphoreProperties);
	LOAD(vkCreateDevice);
	LOAD(vkGetDeviceProcAddr);
	if (vkEnumeratePhysicalDevices(d->instance, &count, devs) < 0)
		count = 0;
	for (uint32_t i = 0; i < count && !d->phys; i++) {
		free(props);
		props = NULL;
		props_count = 0;
		vkEnumerateDeviceExtensionProperties(devs[i], NULL, &props_count, NULL);
		props = calloc(props_count + 1, sizeof(*props));
		if (!props)
			return false;
		vkEnumerateDeviceExtensionProperties(devs[i], NULL, &props_count, props);
		if (has_extension(props, props_count, VK_EXT_EXTERNAL_MEMORY_HOST_EXTENSION_NAME))
			d->phys = devs[i];
	}

	const char *exts[12];
	uint32_t n = 0;
	exts[n++] = VK_EXT_EXTERNAL_MEMORY_HOST_EXTENSION_NAME;
#ifdef __ANDROID__
	exts[n++] = VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME;
#endif
	if (has_extension(props, props_count, VK_KHR_EXTERNAL_SEMAPHORE_FD_EXTENSION_NAME)) {
		exts[n++] = VK_KHR_EXTERNAL_SEMAPHORE_FD_EXTENSION_NAME;
		check_sync(d, vkGetPhysicalDeviceExternalSemaphoreProperties);
	}
	d->foreign = has_extension(props, props_count, VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME);
	if (d->foreign)
		exts[n++] = VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME;
	d->has_modifiers = has_extension(props, props_count, VK_EXT_IMAGE_DRM_FORMAT_MODIFIER_EXTENSION_NAME) &&
			   has_extension(props, props_count, VK_EXT_EXTERNAL_MEMORY_DMA_BUF_EXTENSION_NAME) &&
			   has_extension(props, props_count, VK_KHR_EXTERNAL_MEMORY_FD_EXTENSION_NAME) &&
			   has_extension(props, props_count, VK_KHR_IMAGE_FORMAT_LIST_EXTENSION_NAME);
	if (d->has_modifiers) {
		exts[n++] = VK_EXT_IMAGE_DRM_FORMAT_MODIFIER_EXTENSION_NAME;
		exts[n++] = VK_EXT_EXTERNAL_MEMORY_DMA_BUF_EXTENSION_NAME;
		exts[n++] = VK_KHR_EXTERNAL_MEMORY_FD_EXTENSION_NAME;
		exts[n++] = VK_KHR_IMAGE_FORMAT_LIST_EXTENSION_NAME;
	}
	bool priority = true;
	if (has_extension(props, props_count, VK_KHR_GLOBAL_PRIORITY_EXTENSION_NAME))
		exts[n++] = VK_KHR_GLOBAL_PRIORITY_EXTENSION_NAME;
	else if (has_extension(props, props_count, VK_EXT_GLOBAL_PRIORITY_EXTENSION_NAME))
		exts[n++] = VK_EXT_GLOBAL_PRIORITY_EXTENSION_NAME;
	else
		priority = false;
	free(props);
	if (!d->phys) {
		pv_log(d->host, "화면: 창을 들일 수 있는 Vulkan 장치가 없음");
		return false;
	}

	VkQueueFamilyProperties families[8];
	VkPhysicalDeviceProperties device;
	count = 8;
	vkGetPhysicalDeviceQueueFamilyProperties(d->phys, &count, families);
	while (d->family < count && !(families[d->family].queueFlags & VK_QUEUE_GRAPHICS_BIT))
		d->family++;
	if (d->family == count)
		return false;
	vkGetPhysicalDeviceMemoryProperties(d->phys, &d->memory);
	vkGetPhysicalDeviceProperties(d->phys, &device);
	d->tick_ns = families[d->family].timestampValidBits ? device.limits.timestampPeriod : 0;

	/* 프로그램들이 GPU 를 채우고 있어도 화면의 복사가 밀리지 않게. 앱에 허락하지 않는 기기면 보통으로 */
	const float one = 1.0f;
	const VkDeviceQueueGlobalPriorityCreateInfoKHR high = {
		.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_GLOBAL_PRIORITY_CREATE_INFO_KHR,
		.globalPriority = VK_QUEUE_GLOBAL_PRIORITY_HIGH_KHR,
	};
	VkDeviceQueueCreateInfo queue = {
		.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .pNext = priority ? &high : NULL,
		.queueFamilyIndex = d->family, .queueCount = 1, .pQueuePriorities = &one,
	};
	const VkDeviceCreateInfo dev_info = {
		.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, .queueCreateInfoCount = 1, .pQueueCreateInfos = &queue,
		.enabledExtensionCount = n, .ppEnabledExtensionNames = exts,
	};
	VkResult ret = vkCreateDevice(d->phys, &dev_info, NULL, &d->dev);
	const bool high_ok = priority && ret == VK_SUCCESS;
	if (ret != VK_SUCCESS && priority) {
		queue.pNext = NULL;
		ret = vkCreateDevice(d->phys, &dev_info, NULL, &d->dev);
	}
	if (!vk_ok(d, ret, "장치 만들기"))
		return false;

	bool all = true;
#define X(name) \
	d->vk.name = (PFN_vk##name)vkGetDeviceProcAddr(d->dev, "vk" #name); \
	all = all && d->vk.name;
	DEVICE_FUNCTIONS(X)
#ifdef __ANDROID__
	X(GetAndroidHardwareBufferPropertiesANDROID)
#endif
	if (d->sync_out) {
		X(GetSemaphoreFdKHR)
	}
	if (d->sync_in) {
		X(ImportSemaphoreFdKHR)
	}
	if (d->has_modifiers) {
		X(GetMemoryFdKHR)
		X(GetMemoryFdPropertiesKHR)
	}
#undef X
#undef LOAD
	if (!all) {
		pv_log(d->host, "화면: Vulkan 함수가 빠짐");
		return false;
	}
	d->vk.GetDeviceQueue(d->dev, d->family, 0, &d->queue);
	pv_log(d->host, "화면: %ux%u, %u.%03uHz, 버퍼 %u장, 울타리 내보내기 %d 들이기 %d, GPU 우선순위 %s", d->config.width,
	       d->config.height, d->config.refresh_mhz / 1000, d->config.refresh_mhz % 1000, d->config.buffer_count,
	       d->sync_out, d->sync_in, high_ok ? "높음" : "보통");
	return true;
}

static bool create_objects(struct pv_display *d)
{
	const VkCommandPoolCreateInfo pool = {
		.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
		.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT, .queueFamilyIndex = d->family,
	};
	const VkQueryPoolCreateInfo queries = {
		.sType = VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO, .queryType = VK_QUERY_TYPE_TIMESTAMP, .queryCount = 2,
	};

	if (!vk_ok(d, d->vk.CreateCommandPool(d->dev, &pool, NULL, &d->pool), "명령 자리 만들기"))
		return false;
	if (d->tick_ns > 0 && d->vk.CreateQueryPool(d->dev, &queries, NULL, &d->queries) != VK_SUCCESS)
		d->tick_ns = 0;
	for (uint32_t i = 0; i < d->config.buffer_count; i++)
		if (!create_slot(d, &d->images[i]))
			return false;
	if (d->config.direct)
		setup_direct(d);
	return true;
}

/* ---- 게스트의 자원 ---- */

static void drop_source(struct pv_display *d, struct source *s)
{
	d->vk.DestroyBuffer(d->dev, s->buffer, NULL);
	d->vk.FreeMemory(d->dev, s->mem, NULL);
	pv_res_unref(s->res);
	*s = (struct source){ 0 };
}

/* 게스트가 창이 아니라 다른 화면(옛 것)의 버퍼에 그린 자원. 그림은 거기에만 있다 */
static bool import_lent(struct pv_display *d, struct source *s, struct pv_res *res)
{
	const VkExternalMemoryBufferCreateInfo external = {
		.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_BUFFER_CREATE_INFO,
		.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT,
	};
	const VkBufferCreateInfo info = {
		.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, .pNext = &external, .size = res->range.size,
		.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
	};
	VkImportMemoryFdInfoKHR import = {
		.sType = VK_STRUCTURE_TYPE_IMPORT_MEMORY_FD_INFO_KHR,
		.handleType = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT, .fd = -1,
	};
	VkMemoryAllocateInfo alloc = { .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .pNext = &import };
	VkMemoryFdPropertiesKHR props = { .sType = VK_STRUCTURE_TYPE_MEMORY_FD_PROPERTIES_KHR };
	VkMemoryRequirements req;
	int32_t type;

	if (!d->has_modifiers)
		return false;
	if (!vk_ok(d, d->vk.GetMemoryFdPropertiesKHR(d->dev, import.handleType, res->range.dmabuf_fd, &props),
		   "옛 화면의 메모리 종류") ||
	    !vk_ok(d, d->vk.CreateBuffer(d->dev, &info, NULL, &s->buffer), "옛 화면의 버퍼"))
		return false;
	d->vk.GetBufferMemoryRequirements(d->dev, s->buffer, &req);
	type = memory_type(d, props.memoryTypeBits & req.memoryTypeBits, 0);
	alloc.allocationSize = req.size;
	alloc.memoryTypeIndex = (uint32_t)type;
	import.fd = fcntl(res->range.dmabuf_fd, F_DUPFD_CLOEXEC, 0);
	if (type >= 0 && vk_ok(d, d->vk.AllocateMemory(d->dev, &alloc, NULL, &s->mem), "옛 화면의 버퍼 들이기")) {
		import.fd = -1; /* 드라이버가 가져갔다 */
		if (vk_ok(d, d->vk.BindBufferMemory(d->dev, s->buffer, s->mem, 0), "옛 화면의 버퍼 묶기")) {
			pv_res_ref(res);
			s->res = res;
			return true;
		}
	}
	if (import.fd >= 0)
		close(import.fd);
	d->vk.DestroyBuffer(d->dev, s->buffer, NULL);
	d->vk.FreeMemory(d->dev, s->mem, NULL);
	*s = (struct source){ 0 };
	return false;
}

static bool import_source(struct pv_display *d, struct source *s, struct pv_res *res)
{
	const VkExternalMemoryBufferCreateInfo external = {
		.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_BUFFER_CREATE_INFO, .handleTypes = HOST_POINTER,
	};
	const VkBufferCreateInfo info = {
		.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, .pNext = &external, .size = res->range.size,
		.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
	};
	const VkImportMemoryHostPointerInfoEXT import = {
		.sType = VK_STRUCTURE_TYPE_IMPORT_MEMORY_HOST_POINTER_INFO_EXT, .handleType = HOST_POINTER,
		.pHostPointer = res->range.ptr,
	};
	VkMemoryAllocateInfo alloc = {
		.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .pNext = &import, .allocationSize = res->range.size,
	};
	VkMemoryHostPointerPropertiesEXT props = { .sType = VK_STRUCTURE_TYPE_MEMORY_HOST_POINTER_PROPERTIES_EXT };
	VkMemoryRequirements req;
	int32_t type;

	if (!vk_ok(d, d->vk.GetMemoryHostPointerPropertiesEXT(d->dev, HOST_POINTER, res->range.ptr, &props),
		   "자원의 메모리 종류") ||
	    !vk_ok(d, d->vk.CreateBuffer(d->dev, &info, NULL, &s->buffer), "자원의 버퍼"))
		return false;
	d->vk.GetBufferMemoryRequirements(d->dev, s->buffer, &req);
	/* 게스트가 CPU 로 그린 것도 보여야 한다 */
	type = memory_type(d, props.memoryTypeBits & req.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
	if (type < 0)
		type = memory_type(d, props.memoryTypeBits & req.memoryTypeBits, 0);
	alloc.memoryTypeIndex = (uint32_t)type;
	if (type >= 0 && vk_ok(d, d->vk.AllocateMemory(d->dev, &alloc, NULL, &s->mem), "자원 들이기") &&
	    vk_ok(d, d->vk.BindBufferMemory(d->dev, s->buffer, s->mem, 0), "자원 묶기")) {
		pv_res_ref(res);
		s->res = res;
		return true;
	}
	d->vk.DestroyBuffer(d->dev, s->buffer, NULL);
	d->vk.FreeMemory(d->dev, s->mem, NULL);
	*s = (struct source){ 0 };
	return false;
}

/* 걸린 복사가 없을 때 부른다. 자리가 없으면 가장 오래 안 쓴 것을 놓는다. */
static struct source *find_source(struct pv_display *d, struct pv_res *res)
{
	struct source *pick = NULL;

	for (uint32_t i = 0; i < MAX_SOURCES; i++) {
		struct source *s = &d->sources[i];

		if (s->res == res) {
			s->used = ++d->uses;
			return s;
		}
		if (!pick || (pick->res && (!s->res || s->used < pick->used)))
			pick = s;
	}
	if (pick->res)
		drop_source(d, pick);
	if (!(res->range.dmabuf_fd >= 0 ? import_lent : import_source)(d, pick, res))
		return NULL;
	pick->used = ++d->uses;
	return pick;
}

static void wake(struct pv_display *d)
{
	const uint64_t one = 1;

	if (write(d->wake_fd, &one, sizeof(one)) < 0 && errno != EAGAIN)
		pv_log(d->host, "화면: 깨우기 실패: %s", strerror(errno));
}

/* 배차 스레드가 부른다: 게스트가 이 자원을 없앴다 */
void pv_display_forget(struct pv_display *d, struct pv_res *res)
{
	atomic_store(&res->gone, true);
	pthread_mutex_lock(&d->mutex);
	d->dead_sources = true;
	pthread_mutex_unlock(&d->mutex);
	wake(d);
}

/* ---- 빌려주기 ---- */

bool pv_display_direct(const struct pv_display *d)
{
	return d->direct;
}

/* 이 화면이 그 자원에 앞세운 버퍼. 다른 화면의 것이거나 없으면 -1 */
static int lent_by(const struct pv_display *d, const struct pv_res *res)
{
	return res->lent_by == d->serial ? res->lent : -1;
}

/*
 * 그리는 쪽(virglrenderer)이 들고 다니는 비트에서 이 화면의 버퍼만 꺼낸다. 비트는 네 화면이 돌아가며 쓴다: 옛 화면의 버퍼에 그리는 것을
 * 새 화면의 같은 번호에 그리는 것으로 보면 놓이지 않을 버퍼를 기다린다.
 */
#define LENT_SHIFT(serial) ((serial) % (32 / MAX_BUFFERS) * MAX_BUFFERS)

uint32_t pv_display_scanouts(const struct pv_display *d, uint32_t scanouts)
{
	return scanouts >> LENT_SHIFT(d->serial) & ((1u << MAX_BUFFERS) - 1);
}

/* 화면이 아직 이 버퍼를 읽는가. mutex 를 쥔 채로 부른다 */
static bool held(struct image *img)
{
	if (!img->holds)
		return false;
	if (!img->ours || !signaled(img->release_fd))
		return true;
	if (img->release_fd >= 0)
		close(img->release_fd);
	img->release_fd = -1;
	img->holds = 0;
	return false;
}

/*
 * 링 스레드가 부른다: buffers(비트)에 쓰는 제출을 이제 걸려고 한다. 화면이 다 읽을 때까지 돌아가지 않는다.
 * 마지막으로 낸 장에 또 쓰는 것은 그대로 둔다: 물러날 일이 없어 기다려도 놓이지 않는다.
 */
void pv_display_wait_writable(struct pv_display *d, uint32_t buffers)
{
	const uint64_t beats = 4000000000000ull / d->config.refresh_mhz;
	const uint64_t start = pv_now_ns(), deadline = start + (beats > WRITE_WAIT_NS ? beats : WRITE_WAIT_NS);
	const struct timespec until = { .tv_sec = (time_t)(deadline / 1000000000), .tv_nsec = (long)(deadline % 1000000000) };

	pthread_mutex_lock(&d->mutex);
	for (uint32_t i = 0; i < d->config.buffer_count; i++) {
		struct image *img = &d->images[i];
		bool waited = false;

		while ((buffers & (1u << i)) && held(img) && img->holds != d->last_guest && !d->stopping &&
		       pv_now_ns() < deadline) {
			waited = true;
			if (!img->ours) {
				pthread_cond_timedwait(&d->came_back, &d->mutex, &until);
				continue;
			}
			struct pollfd released = { .fd = dup(img->release_fd), .events = POLLIN };

			pthread_mutex_unlock(&d->mutex);
			poll(&released, 1, (int)((deadline - start) / 1000000));
			if (released.fd >= 0)
				close(released.fd);
			pthread_mutex_lock(&d->mutex);
		}
		if (waited)
			img->held_back_ns += pv_now_ns() - start;
	}
	pthread_mutex_unlock(&d->mutex);
}

bool pv_display_may_own(const struct pv_display *d, uint64_t size)
{
	const uint64_t row = (uint64_t)d->config.width * 4;

	return size >= row * d->config.height && size <= ((row + 255) & ~255ull) * d->config.height + 65536;
}

/*
 * 화면만 한 그림이면 놀고 있는 버퍼를 하나 준다. 두 장은 남긴다: 앞세우지 못한 그림이 오면 복사할 자리가 있어야
 * 한다(하나는 화면에, 하나는 다음 장에).
 */
void pv_display_lend(struct pv_display *d, struct pv_res *res)
{
	const uint64_t least = (uint64_t)d->stride * d->config.height, size = res->range.size;
	uint32_t lent = 0;
	int pick = -1, fd = -1;

	if (!d->direct || size < least || size > d->linear_size + 65536)
		return;
	pthread_mutex_lock(&d->mutex);
	for (uint32_t i = 0; i < d->config.buffer_count; i++) {
		struct image *img = &d->images[i];

		lent += img->lent;
		if (!img->lent && img->ours && !held(img) && signaled(img->release_fd) &&
		    dmabuf_size(img->dmabuf_fd) >= (int64_t)size && (int)i != d->busy)
			pick = (int)i;
	}
	if (pick >= 0 && lent + 2 < d->config.buffer_count)
		fd = fcntl(d->images[pick].dmabuf_fd, F_DUPFD_CLOEXEC, 0);
	if (fd >= 0) {
		struct image *img = &d->images[pick];

		img->lent = true;
		res->lent = pick;
		res->lent_by = d->serial;
		res->range.dmabuf_fd = fd;
		res->range.scanout = 1u << pick << LENT_SHIFT(d->serial);
		if (img->release_fd >= 0)
			close(img->release_fd);
		img->release_fd = -1;
	} else {
		pick = -1;
	}
	pthread_mutex_unlock(&d->mutex);
	pv_log(d->host, "화면: 게스트의 그림 %llu 바이트에 %s (빌려준 것 %u)", (unsigned long long)size,
	       pick >= 0 ? "버퍼를 앞세움" : "앞세울 버퍼가 없음", lent + (pick >= 0));
}

void pv_display_take_back(struct pv_display *d, const struct pv_res *res)
{
	const int buffer = lent_by(d, res);

	if (buffer < 0)
		return;
	pthread_mutex_lock(&d->mutex);
	d->images[buffer].lent = false;
	d->images[buffer].holds = 0; /* 이 버퍼에 다시 그릴 게스트의 그림이 없다 */
	pthread_cond_broadcast(&d->came_back);
	pthread_mutex_unlock(&d->mutex);
	wake(d);
}

/* ---- 한 장 ---- */

/* 울타리가 끝난 때. 모르면 0 */
static uint64_t signaled_ns(int fd)
{
	struct sync_fence_info fences[8];
	struct sync_file_info info = { .num_fences = 8, .sync_fence_info = (uintptr_t)fences };
	uint64_t last = 0;

	if (fd < 0 || ioctl(fd, SYNC_IOC_FILE_INFO, &info) < 0 || info.status != 1)
		return 0;
	for (uint32_t i = 0; i < info.num_fences; i++)
		if (fences[i].timestamp_ns > last)
			last = fences[i].timestamp_ns;
	return last;
}

static void push_frame(struct pv_display *d, const struct pocketop_venus_display_frame *frame)
{
	pthread_mutex_lock(&d->frame_mutex);
	d->frames[d->frame_tail++ % MAX_FRAMES] = *frame;
	if (frame->copy_us)
		d->copied_frames++;
	else
		d->direct_frames++;
	if (d->frame_tail - d->frame_head > MAX_FRAMES)
		d->frame_head = d->frame_tail - MAX_FRAMES;
	pthread_mutex_unlock(&d->frame_mutex);
}

/* 앞서 건 복사가 끝나기를 기다리고 시간을 적는다 */
static void finish_copy(struct pv_display *d)
{
	struct image *img;
	uint64_t ticks[2];

	if (d->busy < 0)
		return;
	img = &d->images[d->busy];
	vk_ok(d, d->vk.WaitForFences(d->dev, 1, &img->fence, VK_TRUE, UINT64_MAX), "복사 기다리기");
	d->vk.ResetFences(d->dev, 1, &img->fence);
	d->busy = -1;

	/* 걸자마자 끝난 것은 show 가 적었다: 드라이버가 때를 모르는 울타리를 줄 수 있다 */
	if (!d->busy_frame.ready_ns)
		d->busy_frame.ready_ns = signaled_ns(d->busy_fd);
	if (d->busy_frame.ready_ns < d->busy_frame.flip_ns)
		d->busy_frame.ready_ns = pv_now_ns();
	if (d->busy_fd >= 0)
		close(d->busy_fd);
	d->busy_fd = -1;
	if (d->tick_ns > 0 && d->vk.GetQueryPoolResults(d->dev, d->queries, 0, 2, sizeof(ticks), ticks, 8,
							VK_QUERY_RESULT_64_BIT) == VK_SUCCESS)
		d->busy_frame.copy_us = (uint32_t)((double)(ticks[1] - ticks[0]) * d->tick_ns / 1000);
	if (!d->busy_frame.copy_us)
		d->busy_frame.copy_us = 1; /* 0 은 복사하지 않았다는 뜻이다 */
	push_frame(d, &d->busy_frame);
}

static void image_barrier(struct pv_display *d, VkCommandBuffer cmd, VkImage image, VkImageLayout from, VkImageLayout to,
			  VkAccessFlags src, VkAccessFlags dst, bool give)
{
	const VkImageMemoryBarrier barrier = {
		.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, .srcAccessMask = src, .dstAccessMask = dst,
		.oldLayout = from, .newLayout = to,
		.srcQueueFamilyIndex = give && d->foreign ? d->family : VK_QUEUE_FAMILY_IGNORED,
		.dstQueueFamilyIndex = give && d->foreign ? VK_QUEUE_FAMILY_FOREIGN_EXT : VK_QUEUE_FAMILY_IGNORED,
		.image = image, .subresourceRange = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 },
	};

	d->vk.CmdPipelineBarrier(cmd, src ? VK_PIPELINE_STAGE_TRANSFER_BIT : VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
				 dst ? VK_PIPELINE_STAGE_TRANSFER_BIT : VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, 0, 0,
				 NULL, 0, NULL, 1, &barrier);
}

static bool record_copy(struct pv_display *d, struct image *img, const struct source *src, const struct pv_flip *info)
{
	const VkCommandBufferBeginInfo begin = {
		.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO, .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT,
	};
	const VkBufferMemoryBarrier take = {
		.sType = VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER, .dstAccessMask = VK_ACCESS_TRANSFER_READ_BIT,
		.srcQueueFamilyIndex = d->foreign ? VK_QUEUE_FAMILY_FOREIGN_EXT : VK_QUEUE_FAMILY_EXTERNAL,
		.dstQueueFamilyIndex = d->family, .buffer = src->buffer, .size = VK_WHOLE_SIZE,
	};
	const VkBufferImageCopy region = {
		.bufferOffset = info->offset, .bufferRowLength = info->stride / 4,
		.imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, .imageExtent = { info->width, info->height, 1 },
	};
	VkCommandBuffer cmd = img->cmd;

	if (d->vk.BeginCommandBuffer(cmd, &begin) != VK_SUCCESS)
		return false;
	if (d->tick_ns > 0) {
		d->vk.CmdResetQueryPool(cmd, d->queries, 0, 2);
		d->vk.CmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, d->queries, 0);
	}
	d->vk.CmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, NULL, 1,
				 &take, 0, NULL);
	image_barrier(d, cmd, img->image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 0,
		      VK_ACCESS_TRANSFER_WRITE_BIT, false);
	d->vk.CmdCopyBufferToImage(cmd, src->buffer, img->image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &region);
	image_barrier(d, cmd, img->image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_GENERAL,
		      VK_ACCESS_TRANSFER_WRITE_BIT, 0, true);
	if (d->tick_ns > 0)
		d->vk.CmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, d->queries, 1);
	return d->vk.EndCommandBuffer(cmd) == VK_SUCCESS;
}

/* 앱이 돌려준 울타리를 GPU 가 기다리게 한다. 못 하면 여기서 기다린다. fd 를 가져간다. 참이면 세마포어에 넣었다. */
static bool take_release(struct pv_display *d, struct image *img, int fd)
{
	const VkImportSemaphoreFdInfoKHR import = {
		.sType = VK_STRUCTURE_TYPE_IMPORT_SEMAPHORE_FD_INFO_KHR, .semaphore = img->wait,
		.flags = VK_SEMAPHORE_IMPORT_TEMPORARY_BIT, .handleType = SYNC_FD, .fd = fd,
	};
	struct pollfd pfd = { .fd = fd, .events = POLLIN };

	if (fd < 0)
		return false;
	if (!signaled(fd)) {
		if (d->sync_in && d->vk.ImportSemaphoreFdKHR(d->dev, &import) == VK_SUCCESS)
			return true;
		while (poll(&pfd, 1, 1000) < 0 && errno == EINTR)
			;
	}
	close(fd);
	return false;
}

#ifndef __ANDROID__
/*
 * 시험용: 이 기계에서 안 나오는 폰의 꼴을 흉내 낸다 (test-qemu.sh 의 late, late-copy).
 *   PV_SLOW_SUBMIT_US  복사를 거는 데 이만큼 걸린다
 *   PV_SLOW_COPY_US    걸기는 바로 끝나고, 게스트의 그림을 이만큼 뒤에 읽는다. 여기 드라이버(lavapipe)는 울타리를 내보낼 때
 *                      GPU 가 끝나기를 기다려서, 복사가 도는 동안 다음 장이 오는 일이 저절로는 없다.
 *   PV_FAIL_COPY       이 수마다 한 번 걸기가 실패한다
 */
static uint32_t test_number(const char *name)
{
	const char *value = getenv(name);

	return value ? (uint32_t)atoi(value) : 0;
}

static void *late_copy(void *arg)
{
	struct pv_display *d = arg;
	const VkSubmitInfo submit = {
		.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO, .commandBufferCount = 1, .pCommandBuffers = &d->late.img->cmd,
	};
	const uint64_t one = 1;

	usleep(test_number("PV_SLOW_COPY_US"));
	pthread_mutex_lock(&d->queue_mutex);
	vk_ok(d, d->vk.QueueSubmit(d->queue, 1, &submit, d->late.img->fence), "늦은 복사 걸기");
	d->vk.DeviceWaitIdle(d->dev);
	pthread_mutex_unlock(&d->queue_mutex);
	if (write(d->late.fd, &one, sizeof(one)) < 0)
		pv_log(d->host, "늦은 복사의 울타리: %s", strerror(errno));
	close(d->late.fd);
	return NULL;
}

static void join_late(struct pv_display *d)
{
	if (d->late.img)
		pthread_join(d->late.thread, NULL);
	d->late.img = NULL;
}

/* 흉내로 다 했으면 참. 그때 ok 가 걸었는지이다 */
static bool test_submit(struct pv_display *d, struct image *img, int *ready_fd, bool *ok)
{
	const uint32_t fail = test_number("PV_FAIL_COPY");

	*ok = !fail || ++d->late.count % fail;
	if (!*ok)
		return true;
	usleep(test_number("PV_SLOW_SUBMIT_US"));
	if (!test_number("PV_SLOW_COPY_US"))
		return false;
	join_late(d);
	*ready_fd = eventfd(0, EFD_CLOEXEC);
	d->late.fd = dup(*ready_fd);
	d->late.img = img;
	pthread_create(&d->late.thread, NULL, late_copy, d);
	return true;
}
#endif

/* 복사를 건다. 다 되면 끝나는 울타리를 *ready_fd 에. 안 되면 거짓이고 아무것도 걸리지 않았다. */
static bool submit_copy(struct pv_display *d, struct image *img, int release_fd, int *ready_fd)
{
	const VkPipelineStageFlags stage = VK_PIPELINE_STAGE_TRANSFER_BIT;
	const bool wait = take_release(d, img, release_fd);
	const VkSubmitInfo submit = {
		.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO, .waitSemaphoreCount = wait, .pWaitSemaphores = &img->wait,
		.pWaitDstStageMask = &stage, .commandBufferCount = 1, .pCommandBuffers = &img->cmd,
		.signalSemaphoreCount = d->sync_out, .pSignalSemaphores = &img->ready,
	};
	const VkSemaphoreGetFdInfoKHR get = {
		.sType = VK_STRUCTURE_TYPE_SEMAPHORE_GET_FD_INFO_KHR, .semaphore = img->ready, .handleType = SYNC_FD,
	};

#ifndef __ANDROID__
	bool ok;

	if (test_submit(d, img, ready_fd, &ok))
		return ok;
#endif
	pthread_mutex_lock(&d->queue_mutex);
	const VkResult ret = d->vk.QueueSubmit(d->queue, 1, &submit, img->fence);
	pthread_mutex_unlock(&d->queue_mutex);
	if (!vk_ok(d, ret, "복사 걸기"))
		return false;
	*ready_fd = -1;
	if (!d->sync_out || !vk_ok(d, d->vk.GetSemaphoreFdKHR(d->dev, &get, ready_fd), "울타리 내보내기")) {
		*ready_fd = -1;
		vk_ok(d, d->vk.WaitForFences(d->dev, 1, &img->fence, VK_TRUE, UINT64_MAX), "복사 기다리기");
	}
	return true;
}

/* 앱의 장 번호 하나를 게스트의 장에 맞춘다 */
static void next_frame(struct pv_display *d, const struct flip *flip)
{
	d->frame++;
	pthread_mutex_lock(&d->clock_mutex);
	d->guest_frames[d->frame % 32] = flip->guest_frame;
	pthread_mutex_unlock(&d->clock_mutex);
}

/* 장을 앱에 넘긴다. stop 이 불린 뒤에는 앱을 부르지 않는다: 못 멈춘 채 돌아가면 앱은 콜백의 것을 치우고 있다. */
static void give(struct pv_display *d, uint32_t index, int ready_fd, uint64_t flip_ns)
{
	if (!atomic_load(&d->host->stopping))
		d->config.present(d->user, index, ready_fd, d->frame, flip_ns);
	else if (ready_fd >= 0)
		close(ready_fd);
}

/*
 * 게스트가 바로 그린 장은 앞 장의 버퍼를 화면이 정말 놓은 뒤에 가져갔다고 알린다. 게스트의 flip 이 그때 끝나고, 컴포지터는
 * 그때까지 앞 장의 버퍼를 다시 고르지 않는다. 바로 알리면 컴포지터가 아직 보이는 버퍼를 골라 pv_display_wait_writable 에서
 * 기다린다. KWin 은 그 시간도 그리는 데 든 것으로 세어 그리기를 한 박자 일찍 시작하고, 그래서 또 보이는 버퍼를 고른다:
 * S26 의 60Hz 에서 장마다 6ms 를 기다리고 커서가 15ms 늦은 채로 굳었다.
 *
 * flip 이 늦게 끝나면 컴포지터가 다음 장을 낼 틈이 준다. 그래서 이 장이 집힐 때에서 0.7 박자까지만 기다린다. 잇달아 그때까지
 * 안 놓이면 그런 화면으로 보고(120Hz 는 한 박자가 놓이는 데 드는 시간과 같다) 한동안 바로 알린다. 한 번은 장이 늦게 집힌
 * 것이다. OWE_LONGEST_NS 는 게스트가 스스로 flip 을 끝내는 때(flip_timeout_ms, 100ms)보다 짧아야 한다.
 */
#define OWE_LATE 3
#define OWE_REST 600
#define OWE_LONGEST_NS 80000000

/* now 에 넘긴 장을 화면이 집을 때. 박자를 아직 모르면 0 */
static uint64_t next_latch(struct pv_display *d, uint64_t now, uint64_t *period)
{
	uint64_t at = 0;

	pthread_mutex_lock(&d->clock_mutex);
	*period = d->period_ns;
	if (d->period_ns && d->has_phase) {
		const int64_t beat = (int64_t)d->period_ns;
		const int64_t past = ((int64_t)(now - d->base_ns) - d->phase_ns) % beat;

		at = now + (uint64_t)(beat - (past < 0 ? past + beat : past));
	}
	pthread_mutex_unlock(&d->clock_mutex);
	return at;
}

/* 놓였거나 때가 지났으면 밀린 것을 알린다. mutex 를 쥔 채로 부른다 */
static void pay_taken(struct pv_display *d)
{
	if (!d->owed.guest_frame)
		return;
	if (!held(&d->images[d->owed.before])) {
		d->owed.late = 0;
	} else if (pv_now_ns() < d->owed.until_ns) {
		return;
	} else if (++d->owed.late >= OWE_LATE) {
		d->owed.late = 0;
		d->owed.rest = OWE_REST;
		pv_log(d->host, "화면: 물러난 버퍼가 한 박자 가까이 안 놓임. %u 장은 놓이기 전에 알림", OWE_REST);
	}
	__atomic_store_n(&d->shared->taken, d->owed.guest_frame, __ATOMIC_RELEASE);
	d->owed.guest_frame = 0;
	pv_notify_guest(d->host, true); /* vblank 는 이미 지났다: 깨우지 않으면 다음 vblank 에서야 본다 */
}

/* before 의 버퍼가 놓이면 알릴 것으로 적는다. 바로 알릴 장이면 거짓 */
static bool owe_taken(struct pv_display *d, uint64_t guest_frame, int before)
{
	const uint64_t now = pv_now_ns();
	uint64_t period, until = next_latch(d, now, &period);
	bool owe;

	if (d->owed.rest)
		d->owed.rest--;
	if (d->owed.rest || !until)
		return false;
	until += period * 7 / 10;
	pthread_mutex_lock(&d->mutex);
	owe = before >= 0 && d->images[before].lent && held(&d->images[before]);
	if (owe) {
		d->owed.guest_frame = guest_frame;
		d->owed.before = before;
		d->owed.until_ns = until < now + OWE_LONGEST_NS ? until : now + OWE_LONGEST_NS;
	}
	pthread_mutex_unlock(&d->mutex);
	return owe;
}

/* 게스트가 앱의 버퍼에 바로 그린 장: 번호만 넘긴다 */
static void show_direct(struct pv_display *d, struct flip *flip)
{
	const int index = flip->lent;
	struct image *img = &d->images[index];
	const bool good = flip->info.stride == d->stride && !flip->info.offset;
	const uint64_t now = pv_now_ns();
	const int before = d->front;
	uint64_t held_back_ns = 0;

	finish_copy(d);
	if (!good && !d->failed_once) {
		pv_log(d->host, "화면: 앞세운 그림의 놓인 꼴이 다름 (한 줄 %u, 자리 %u)", flip->info.stride, flip->info.offset);
		d->failed_once = true;
	}
	pthread_mutex_lock(&d->mutex);
	/* 이미 보이는 버퍼를 또 냈으면 넘길 것이 없다 */
	const bool again = !img->ours;
	if (good) {
		if (img->release_fd >= 0)
			close(img->release_fd);
		img->release_fd = -1;
		img->ours = false;
		img->holds = flip->guest_frame;
		held_back_ns = img->held_back_ns;
		img->held_back_ns = 0;
	}
	d->last_guest = flip->guest_frame;
	pthread_mutex_unlock(&d->mutex);
	pv_res_unref(flip->res);
	if (good && !again) {
		next_frame(d, flip);
		d->front = index;
		push_frame(d, &(struct pocketop_venus_display_frame){
			.frame = d->frame, .submit_ns = flip->submit_ns, .flip_ns = flip->read_ns, .render_ns = flip->render_ns,
			.ready_ns = flip->render_ns ? flip->render_ns : flip->read_ns,
			.wait_us = (uint32_t)((now - flip->read_ns + held_back_ns) / 1000),
		});
	}
	d->owed.guest_frame = 0; /* 밀린 것이 있었으면 이 장을 알릴 때 함께 끝난다 */
	if (!good || again || !owe_taken(d, flip->guest_frame, before))
		__atomic_store_n(&d->shared->taken, flip->guest_frame, __ATOMIC_RELEASE);
	if (good && !again) {
		give(d, (uint32_t)index, -1, flip->read_ns);
	} else {
		__atomic_store_n(&d->shared->latched, flip->guest_frame, __ATOMIC_RELEASE);
		pv_notify_guest(d->host, false);
	}
}

/*
 * 게스트에게 이 장을 가져갔다고 알린다. 이것으로 풀리는 것은 앞 장의 그림이지 이 장의 그림이 아니다: 이 장의 것은 다음
 * 장을 알릴 때 풀리고, 그 앞에서 finish_copy 가 이 장의 복사를 기다린다. 그래서 반드시 finish_copy 뒤에 부른다.
 * 이 장의 복사를 GPU 에 걸기 전에 알려야 한다. 폰에서 복사를 거는 데 드는 시간은 켤 때마다 0.3ms 이거나 1.0ms 인데(그 판 내내
 * 같다), 게스트의 vblank 는 낸 지 1.4ms 뒤에 오므로 걸고 나서 알리면 vblank 를 자주 놓친다.
 */
static void take(struct pv_display *d, const struct flip *flip)
{
	pthread_mutex_lock(&d->mutex);
	d->last_guest = flip->guest_frame;
	pthread_mutex_unlock(&d->mutex);
	d->owed.guest_frame = 0;
	__atomic_store_n(&d->shared->taken, flip->guest_frame, __ATOMIC_RELEASE);
}

static void show(struct pv_display *d, struct flip *flip, uint32_t index, int release_fd)
{
	struct image *img = &d->images[index];
	struct source *src;
	int ready_fd = -1;
	const uint32_t wait_us = (uint32_t)((pv_now_ns() - flip->read_ns) / 1000);

	finish_copy(d);
	take(d, flip); /* 못 내는 장이라도 알린다. 아니면 게스트가 멈춘다 */
	src = find_source(d, flip->res);
	bool ok = src && record_copy(d, img, src, &flip->info);
	if (ok)
		ok = submit_copy(d, img, release_fd, &ready_fd);
	else if (release_fd >= 0)
		close(release_fd);
	/* 기다리는 동안 게스트가 없앤 자원이면 방금 들인 것을 바로 놓는다 */
	if (atomic_load(&flip->res->gone))
		pv_display_forget(d, flip->res);
	pv_res_unref(flip->res);
	if (!ok) {
		if (!d->failed_once)
			pv_log(d->host, "화면: 장 %llu 을 내지 못함", (unsigned long long)flip->guest_frame);
		d->failed_once = true;
		pthread_mutex_lock(&d->mutex);
		img->ours = true;
		pthread_mutex_unlock(&d->mutex);
	} else {
		next_frame(d, flip);
		d->front = d->busy = (int)index;
		d->busy_fd = ready_fd >= 0 ? dup(ready_fd) : -1;
		d->busy_frame = (struct pocketop_venus_display_frame){
			.frame = d->frame, .submit_ns = flip->submit_ns, .flip_ns = flip->read_ns, .render_ns = flip->render_ns,
			.wait_us = wait_us, .ready_ns = signaled(ready_fd) ? pv_now_ns() : 0,
		};
	}
	if (ok)
		give(d, index, ready_fd, flip->read_ns);
}

/* mutex 를 쥔 채로 부른다. 먼저 돌려받은 것부터: 앞선 쓰임이 끝났을 가능성이 크다 */
static int pick_image(struct pv_display *d)
{
	int pick = -1;

	for (uint32_t i = 0; i < d->config.buffer_count; i++)
		if (d->images[i].ours && !d->images[i].lent && (pick < 0 || d->images[i].returned < d->images[pick].returned))
			pick = (int)i;
	return pick;
}

/* 다음 장을 어디에 낼지. 아직 못 내면 -1 이고, 버퍼가 돌아오거나 울타리가 끝나면 다시 본다. */
static int pick_target(struct pv_display *d)
{
	struct image *img;

	if (!d->next.res)
		return -1;
	if (d->next.lent < 0)
		return pick_image(d);
	img = &d->images[d->next.lent];
	return (img->ours && !held(img)) || (!img->ours && d->next.lent == d->front) ? d->next.lent : -1;
}

/* 볼 것이 생길 때까지 잔다. mutex 를 쥔 채로 부르고 쥔 채로 돌아온다. */
static void wait_work(struct pv_display *d)
{
	struct pollfd fds[3] = { { .fd = d->wake_fd, .events = POLLIN }, { .fd = -1, .events = POLLIN }, { .fd = -1, .events = POLLIN } };
	int timeout = -1;
	uint64_t count;

	/* 다음 장의 버퍼를 돌려받았는데 화면이 아직 읽고 있다. held 를 부르는 다른 스레드가 원래 fd 를 닫을 수 있다 */
	if (d->next.res && d->next.lent >= 0 && d->images[d->next.lent].ours)
		fds[1].fd = dup(d->images[d->next.lent].release_fd);
	if (d->owed.guest_frame) {
		const int64_t left = (int64_t)(d->owed.until_ns - pv_now_ns());

		timeout = left > 0 ? (int)(left / 1000000) + 1 : 0;
		if (d->images[d->owed.before].ours)
			fds[2].fd = dup(d->images[d->owed.before].release_fd);
	}
	pthread_mutex_unlock(&d->mutex);
	poll(fds, 3, timeout);
	if ((fds[0].revents & POLLIN) && read(d->wake_fd, &count, sizeof(count)) < 0 && errno != EAGAIN)
		pv_log(d->host, "화면: 깨어나기 실패: %s", strerror(errno));
	if (fds[1].fd >= 0)
		close(fds[1].fd);
	if (fds[2].fd >= 0)
		close(fds[2].fd);
	pthread_mutex_lock(&d->mutex);
}

static void drop_dead_sources(struct pv_display *d)
{
	finish_copy(d);
	for (uint32_t i = 0; i < MAX_SOURCES; i++)
		if (d->sources[i].res && atomic_load(&d->sources[i].res->gone))
			drop_source(d, &d->sources[i]);
}

static void *display_thread(void *arg)
{
	struct pv_display *d = arg;

	pthread_setname_np(pthread_self(), "pv-display");
	pthread_mutex_lock(&d->mutex);
	while (!d->stopping) {
		pay_taken(d);
		const int index = pick_target(d);

		if (index >= 0 && d->next.lent >= 0) {
			struct flip flip = d->next;

			d->next.res = NULL;
			pthread_mutex_unlock(&d->mutex);
			show_direct(d, &flip);
			pthread_mutex_lock(&d->mutex);
		} else if (index >= 0) {
			struct flip flip = d->next;
			const int release_fd = d->images[index].release_fd;

			d->next.res = NULL;
			d->images[index].ours = false;
			d->images[index].release_fd = -1;
			pthread_mutex_unlock(&d->mutex);
			show(d, &flip, (uint32_t)index, release_fd);
			pthread_mutex_lock(&d->mutex);
		} else if (d->dead_sources) {
			d->dead_sources = false;
			pthread_mutex_unlock(&d->mutex);
			drop_dead_sources(d);
			pthread_mutex_lock(&d->mutex);
		} else {
			wait_work(d);
		}
	}
	pthread_mutex_unlock(&d->mutex);
	return NULL;
}

/* ---- 밖에서 부르는 것 ---- */

void pv_display_count(struct pv_display *d, uint64_t *direct, uint64_t *copied)
{
	pthread_mutex_lock(&d->frame_mutex);
	*direct = d->direct_frames;
	*copied = d->copied_frames;
	pthread_mutex_unlock(&d->frame_mutex);
}

void pv_display_size(const struct pv_display *d, uint32_t *width, uint32_t *height)
{
	*width = d->config.width;
	*height = d->config.height;
}

bool pv_display_fits(const struct pv_display *d, const struct pv_flip *info)
{
	return info->width == d->config.width && info->height == d->config.height;
}

/* 배차 스레드가 부른다. 틀리면 까닭을 돌려준다. *old 는 내지 않게 된 앞 장의 자원(없으면 NULL): 부른 쪽이 잠금을 놓고 푼다 */
const char *pv_display_flip(struct pv_display *d, struct pv_res *res, const struct pv_flip *info, uint64_t frame,
			    uint64_t submit_ns, uint64_t render_ns, struct pv_res **old)
{
	const uint64_t row = (uint64_t)info->width * 4;
	const uint64_t now = pv_now_ns();

	if (!pv_display_fits(d, info) || info->stride % 4 || info->offset % 4 ||
	    info->stride < row ||
	    (uint64_t)info->offset + (uint64_t)info->stride * (info->height - 1) + row > res->range.size)
		return "화면에 낼 그림의 꼴이 틀림";
	learn_offset(d, info->guest_ns, now);
	pv_res_ref(res);
	pthread_mutex_lock(&d->mutex);
	*old = d->next.res;
	d->next = (struct flip){ res, lent_by(d, res), *info, frame, submit_ns, now, render_ns };
	pthread_mutex_unlock(&d->mutex);
	wake(d);
	return NULL;
}

void pv_display_released(struct pv_display *d, uint32_t buffer, int fd)
{
	bool known;

	pthread_mutex_lock(&d->mutex);
	known = buffer < d->config.buffer_count && !d->images[buffer].ours;
	if (known) {
		d->images[buffer].ours = true;
		d->images[buffer].release_fd = fd;
		d->images[buffer].returned = ++d->returns;
		pthread_cond_broadcast(&d->came_back);
	}
	pthread_mutex_unlock(&d->mutex);
	if (known) {
		wake(d);
	} else {
		pv_log(d->host, "화면: 앱의 것이 아닌 버퍼 %u 를 돌려줌", buffer);
		if (fd >= 0)
			close(fd);
	}
}

uint32_t pv_display_take_frames(struct pv_display *d, struct pocketop_venus_display_frame *out, uint32_t max)
{
	uint32_t n = 0;

	pthread_mutex_lock(&d->frame_mutex);
	while (n < max && d->frame_head != d->frame_tail)
		out[n++] = d->frames[d->frame_head++ % MAX_FRAMES];
	pthread_mutex_unlock(&d->frame_mutex);
	return n;
}

/* 앱이 쥔 버퍼를 CPU 메모리로. 사진과 시험에 쓴다. */
bool pv_display_read(struct pv_display *d, uint32_t index, void *rgba)
{
	const VkDeviceSize size = (VkDeviceSize)d->config.width * d->config.height * 4;
	const VkBufferCreateInfo info = {
		.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, .size = size, .usage = VK_BUFFER_USAGE_TRANSFER_DST_BIT,
	};
	VkMemoryAllocateInfo alloc = { .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO };
	const VkFenceCreateInfo fence_info = { .sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO };
	const VkCommandBufferBeginInfo begin = {
		.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO, .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT,
	};
	const VkCommandBufferAllocateInfo cmd_info = {
		.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, .commandPool = d->pool, .commandBufferCount = 1,
	};
	const VkBufferImageCopy region = {
		.imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 },
		.imageExtent = { d->config.width, d->config.height, 1 },
	};
	const VkMemoryBarrier barrier = {
		.sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER, .srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT,
		.dstAccessMask = VK_ACCESS_TRANSFER_READ_BIT,
	};
	const VkMemoryBarrier to_host = {
		.sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER, .srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT,
		.dstAccessMask = VK_ACCESS_HOST_READ_BIT,
	};
	VkBuffer buffer = VK_NULL_HANDLE;
	VkDeviceMemory mem = VK_NULL_HANDLE;
	VkFence fence = VK_NULL_HANDLE;
	VkCommandBuffer cmd = VK_NULL_HANDLE;
	VkMemoryRequirements req;
	void *data;
	bool ok = false;

	if (index >= d->config.buffer_count)
		return false;
	pthread_mutex_lock(&d->queue_mutex);
	if (d->vk.CreateBuffer(d->dev, &info, NULL, &buffer) != VK_SUCCESS)
		goto out;
	d->vk.GetBufferMemoryRequirements(d->dev, buffer, &req);
	alloc.allocationSize = req.size;
	int32_t type = memory_type(d, req.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_COHERENT_BIT |
				   VK_MEMORY_PROPERTY_HOST_CACHED_BIT);
	if (type < 0)
		type = memory_type(d, req.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
	alloc.memoryTypeIndex = (uint32_t)type;
	if (type < 0 || d->vk.AllocateMemory(d->dev, &alloc, NULL, &mem) != VK_SUCCESS ||
	    d->vk.BindBufferMemory(d->dev, buffer, mem, 0) != VK_SUCCESS ||
	    d->vk.CreateFence(d->dev, &fence_info, NULL, &fence) != VK_SUCCESS ||
	    d->vk.AllocateCommandBuffers(d->dev, &cmd_info, &cmd) != VK_SUCCESS ||
	    d->vk.BeginCommandBuffer(cmd, &begin) != VK_SUCCESS)
		goto out;
	/* 화면이 읽고 있을 수 있으니 배치(GENERAL)와 주인은 그대로 둔다 */
	d->vk.CmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 1, &barrier, 0,
				 NULL, 0, NULL);
	d->vk.CmdCopyImageToBuffer(cmd, d->images[index].image, VK_IMAGE_LAYOUT_GENERAL, buffer, 1, &region);
	d->vk.CmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_HOST_BIT, 0, 1, &to_host, 0, NULL, 0,
				 NULL);
	if (d->vk.EndCommandBuffer(cmd) != VK_SUCCESS)
		goto out;
	const VkSubmitInfo submit = { .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO, .commandBufferCount = 1, .pCommandBuffers = &cmd };
	ok = d->vk.QueueSubmit(d->queue, 1, &submit, fence) == VK_SUCCESS &&
	     d->vk.WaitForFences(d->dev, 1, &fence, VK_TRUE, UINT64_MAX) == VK_SUCCESS &&
	     d->vk.MapMemory(d->dev, mem, 0, VK_WHOLE_SIZE, 0, &data) == VK_SUCCESS;
	if (ok)
		memcpy(rgba, data, size);
out:
	if (cmd)
		d->vk.FreeCommandBuffers(d->dev, d->pool, 1, &cmd);
	d->vk.DestroyFence(d->dev, fence, NULL);
	d->vk.DestroyBuffer(d->dev, buffer, NULL);
	d->vk.FreeMemory(d->dev, mem, NULL);
	pthread_mutex_unlock(&d->queue_mutex);
	return ok;
}

/* ---- 처음과 끝 ---- */

void pv_display_stop(struct pv_display *d)
{
	if (d->started) {
		pthread_mutex_lock(&d->mutex);
		d->stopping = true;
		pthread_cond_broadcast(&d->came_back);
		pthread_mutex_unlock(&d->mutex);
		wake(d);
		pthread_join(d->thread, NULL);
		d->started = false;
		finish_copy(d);
#ifndef __ANDROID__
		join_late(d);
#endif
	}
	if (d->next.res)
		pv_res_unref(d->next.res);
	d->next.res = NULL;
	/* 여기까지 하면 자원의 참조가 남지 않는다 */
	for (uint32_t i = 0; i < MAX_SOURCES; i++)
		if (d->sources[i].res)
			drop_source(d, &d->sources[i]);
}

void pv_display_destroy(struct pv_display *d)
{
	pv_display_stop(d);
	for (uint32_t i = 0; i < d->config.buffer_count; i++) {
		struct image *img = &d->images[i];

		if (img->release_fd >= 0)
			close(img->release_fd);
		if (img->dmabuf_fd >= 0)
			close(img->dmabuf_fd);
		if (d->dev && d->pool) {
			d->vk.DestroySemaphore(d->dev, img->wait, NULL);
			d->vk.DestroySemaphore(d->dev, img->ready, NULL);
			d->vk.DestroyFence(d->dev, img->fence, NULL);
			d->vk.DestroyImage(d->dev, img->image, NULL);
			d->vk.FreeMemory(d->dev, img->mem, NULL);
		}
#ifdef __ANDROID__
		if (img->ahb)
			AHardwareBuffer_release(img->ahb);
#endif
	}
	if (d->dev && d->pool) {
		d->vk.DestroyQueryPool(d->dev, d->queries, NULL);
		d->vk.DestroyCommandPool(d->dev, d->pool, NULL);
	}
	if (d->dev && d->vk.DestroyDevice)
		d->vk.DestroyDevice(d->dev, NULL);
	if (d->instance) {
		PFN_vkDestroyInstance destroy = (PFN_vkDestroyInstance)d->host->vulkan(d->instance, "vkDestroyInstance");

		destroy(d->instance, NULL);
	}
	pthread_mutex_destroy(&d->mutex);
	pthread_cond_destroy(&d->came_back);
	if (d->wake_fd >= 0)
		close(d->wake_fd);
	pthread_mutex_destroy(&d->queue_mutex);
	pthread_mutex_destroy(&d->frame_mutex);
	pthread_mutex_destroy(&d->clock_mutex);
	free(d);
}

static bool check_config(struct pv_host *host, const struct pocketop_venus_display *c)
{
	if (!c->width || !c->height || c->width > 8192 || c->height > 8192 || c->refresh_mhz < 1000 ||
	    c->refresh_mhz > 500000 || c->buffer_count < 3 || c->buffer_count > MAX_BUFFERS || !c->present) {
		pv_log(host, "화면: 설정이 틀림 (%ux%u, %umHz, 버퍼 %u장)", c->width, c->height, c->refresh_mhz,
		       c->buffer_count);
		return false;
	}
#ifdef __ANDROID__
	for (uint32_t i = 0; i < c->buffer_count; i++) {
		AHardwareBuffer_Desc desc;

		AHardwareBuffer_describe(c->buffers[i], &desc);
		if (desc.width != c->width || desc.height != c->height || desc.layers != 1 ||
		    desc.format != AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM) {
			pv_log(host, "화면: 버퍼 %u 의 꼴이 틀림 (%ux%u, %u겹, 형식 %u)", i, desc.width, desc.height,
			       desc.layers, desc.format);
			return false;
		}
	}
#endif
	return true;
}

struct pv_display *pv_display_create(struct pv_host *host, const struct pocketop_venus_display *config, uint32_t shared)
{
	pthread_condattr_t monotonic;
	struct pv_display *d;

	if (!check_config(host, config))
		return NULL;
	d = calloc(1, sizeof(*d));
	if (!d)
		return NULL;
	d->host = host;
	d->serial = atomic_fetch_add(&host->displays, 1) + 1;
	d->config = *config;
	d->config.buffers = NULL; /* 앱의 배열은 부른 뒤 없어질 수 있다 */
	d->user = config->user ? config->user : host->config.user;
	d->shared = (struct pv_disp *)(host->win + shared);
	d->busy = d->busy_fd = d->front = -1;
	d->wake_fd = eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK);
	d->offset_ns[0] = d->offset_ns[1] = INT64_MAX;
	d->lead_ns = lead_of(config->vblank_lead_us);
	pthread_mutex_init(&d->mutex, NULL);
	pthread_condattr_init(&monotonic);
	pthread_condattr_setclock(&monotonic, CLOCK_MONOTONIC);
	pthread_cond_init(&d->came_back, &monotonic);
	pthread_condattr_destroy(&monotonic);
	pthread_mutex_init(&d->queue_mutex, NULL);
	pthread_mutex_init(&d->frame_mutex, NULL);
	pthread_mutex_init(&d->clock_mutex, NULL);
	for (uint32_t i = 0; i < d->config.buffer_count; i++) {
		d->images[i].ours = true;
		d->images[i].release_fd = d->images[i].dmabuf_fd = -1;
#ifdef __ANDROID__
		d->images[i].ahb = config->buffers[i];
		AHardwareBuffer_acquire(d->images[i].ahb);
#endif
	}
	if (d->wake_fd < 0 || !open_device(d) || !create_objects(d)) {
		pv_display_destroy(d);
		return NULL;
	}
	return d;
}

/* 게스트와 인사한 뒤에: 게스트가 창의 제어 자리를 지운 다음이다 */
bool pv_display_start(struct pv_display *d)
{
	d->started = !pthread_create(&d->thread, NULL, display_thread, d);
	return d->started;
}
