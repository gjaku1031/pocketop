/* SPDX-License-Identifier: MIT */
/*
 * 나쁜 프로그램 하나가 다른 프로그램의 화면까지 끄지 못하는지 본다. VM 없이 창 하나와 소켓 하나로 게스트의 커널 모듈인 척하며
 * 렌더러에 요청을 보낸다. 진짜 Mesa 는 이런 것을 보내지 않으므로 QEMU 시험(test-qemu.sh)으로는 닿지 않는다.
 *
 *   bad-guest <이름>       하나를 돌고 PT|<이름>|PASS·FAIL|… 한 줄을 낸다. 렌더러가 죽거나 멎을 수 있어 하나마다 새로 띄운다
 *   bad-guest --list       이름들
 *
 * test-host.sh 가 ASan 을 켠 렌더러로 모두 돌린다.
 */
#include "vn_ring.h"

#include "vn_protocol_driver.h"

#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <signal.h>
#include <stdarg.h>
#include <stdatomic.h>
#include <stdio.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#include "pocketop_venus.h"
#include "pocketop_venus_proto.h"

#define WINDOW (64u << 20)

static const char *step;
static uint8_t *win;
static struct pv_ctrl *ctrl;
static struct pv_ctx_slot *slots;
static int sock[2];
static uint32_t tail;
static uint64_t fence_id;
static struct pocketop_venus *venus;

static double now(void)
{
	struct timespec ts;

	clock_gettime(CLOCK_MONOTONIC, &ts);
	return ts.tv_sec + ts.tv_nsec / 1e9;
}

__attribute__((format(printf, 2, 3), noreturn)) static void result(bool ok, const char *fmt, ...)
{
	va_list ap;

	printf("PT|%s|%s|", step, ok ? "PASS" : "FAIL");
	va_start(ap, fmt);
	vprintf(fmt, ap);
	va_end(ap);
	putchar('\n');
	fflush(stdout);
	_exit(!ok);
}

/* ---- 배차 스레드가 스레드와 메모리를 얻지 못하게 ---- */

static atomic_bool no_threads, no_memory;

static bool in_dispatch(void)
{
	char name[16] = "";

	pthread_getname_np(pthread_self(), name, sizeof(name));
	return !strcmp(name, "pv-dispatch");
}

int pthread_create(pthread_t *thread, const pthread_attr_t *attr, void *(*start)(void *), void *arg)
{
	static int (*real)(pthread_t *, const pthread_attr_t *, void *(*)(void *), void *);

	if (atomic_load(&no_threads) && in_dispatch())
		return EAGAIN;
	if (!real)
		real = (int (*)(pthread_t *, const pthread_attr_t *, void *(*)(void *), void *))dlsym(RTLD_NEXT, "pthread_create");
	return real(thread, attr, start, arg);
}

#ifdef __SANITIZE_ADDRESS__
#define real_calloc __interceptor_calloc
#else
#define real_calloc __libc_calloc
#endif
void *real_calloc(size_t count, size_t size);

void *calloc(size_t count, size_t size)
{
	if (atomic_load(&no_memory) && in_dispatch()) {
		errno = ENOMEM;
		return NULL;
	}
	return real_calloc(count, size);
}

/* ---- 폰의 메모리를 지어내기 ---- */

static atomic_bool fake_phone;
static atomic_uint phone_left, phone_pool; /* MemAvailable, GpuFreePagePool (MB) */

int open(const char *path, int flags, ...)
{
	static int (*real)(const char *, int, ...);
	mode_t mode = 0;

	if (flags & (O_CREAT | __O_TMPFILE)) {
		va_list ap;

		va_start(ap, flags);
		mode = va_arg(ap, mode_t);
		va_end(ap);
	}
	if (atomic_load(&fake_phone) && !strcmp(path, "/proc/meminfo")) {
		const int fd = memfd_create("meminfo", MFD_CLOEXEC);

		dprintf(fd, "MemTotal: 11910144 kB\nMemAvailable: %u kB\nGpuFreePagePool: %u kB\n", atomic_load(&phone_left) << 10, atomic_load(&phone_pool) << 10);
		lseek(fd, 0, SEEK_SET);
		return fd;
	}
	if (!real)
		real = (int (*)(const char *, int, ...))dlsym(RTLD_NEXT, "open");
	return real(path, flags, mode);
}

/* ---- 게스트의 커널 모듈 흉내 (vm/venus/PROTOCOL.md) ---- */

/* 무엇이 GPU 메모리를 쓰는지 나눠 적은 번과, short_memory 가 바라는 줄이 나왔는지 */
static atomic_uint bursts;
static atomic_bool burst_told;

static void on_log(void *user, const char *line)
{
	(void)user;
	fprintf(stderr, "[venus] %s\n", line);
	if (strstr(line, "GPU 메모리 (빨리 늚)"))
		atomic_fetch_add(&bursts, 1);
	if (strstr(line, "bad: 576MB (가장 많을 때 576MB), 잡음 4 놓음 1") && strstr(line, "그림 192MB (화소마다 4바이트면 4MB)"))
		atomic_store(&burst_told, true);
}

static atomic_bool may_stop; /* 일부러 멈추는 시험 */

static void on_stopped(void *user, const char *reason)
{
	(void)user;
	if (!atomic_load(&may_stop))
		result(false, "렌더러가 통째로 멈춤: %s", reason);
}

static void ring_write(uint32_t at, const void *data, uint32_t len)
{
	for (uint32_t i = 0; i < len; i++)
		win[PV_OFF_REQ + ((at + i) & (PV_REQ_SIZE - 1))] = ((const uint8_t *)data)[i];
}

static void request(struct pv_req req, const void *body)
{
	const uint32_t total = (sizeof(req) + req.body_len + 7) & ~7u;

	req.size = total;
	while (PV_REQ_SIZE - (tail - __atomic_load_n(&ctrl->req_head, __ATOMIC_ACQUIRE)) < total)
		usleep(50);
	ring_write(tail, &req, sizeof(req));
	ring_write(tail + sizeof(req), body, req.body_len);
	tail += total;
	__atomic_store_n(&ctrl->req_tail, tail, __ATOMIC_SEQ_CST);
	if (__atomic_exchange_n(&ctrl->host_waiting, 0, __ATOMIC_SEQ_CST))
		(void)!send(sock[1], "x", 1, MSG_DONTWAIT | MSG_NOSIGNAL);
}

/* 게스트가 인사에 어떻게 답하나 */
static enum { ACCEPT, SILENT, HANG_UP, REFUSE } answer = ACCEPT;

static void *say_hello(void *arg)
{
	const struct pv_hello_reply reply = { .magic = PV_MAGIC, .version = PV_VERSION, .error = answer == REFUSE ? EINVAL : 0 };
	uint8_t capset[PV_CAPSET_MAX];
	struct pv_hello hello;

	(void)!recv(sock[1], &hello, sizeof(hello), MSG_WAITALL);
	(void)!recv(sock[1], capset, hello.capset_size, MSG_WAITALL);
	memset(win, 0, PV_OFF_DATA);
	if (answer == HANG_UP)
		shutdown(sock[1], SHUT_RDWR);
	else if (answer != SILENT)
		(void)!send(sock[1], &reply, sizeof(reply), 0);
	return arg;
}

static uint64_t own_floor, own_hard, own_extra, own_keep; /* 바로 잡는 메모리를 막는 선. 보통은 막지 않는다 */
static const struct pocketop_venus_display *screen; /* 시작할 때 줄 화면. 보통은 없다 */

/* 시작해 본다. 0 이거나 errno */
static int start(void)
{
	pthread_t hello;
	int error;

	if (socketpair(AF_UNIX, SOCK_STREAM, 0, sock))
		result(false, "준비: %s", strerror(errno));
	pthread_create(&hello, NULL, say_hello, NULL);
	errno = 0;
	venus = pocketop_venus_start(&(struct pocketop_venus_config){
		.window = win, .window_size = WINDOW, .fd = sock[0], .log = on_log, .stopped = on_stopped, .display = screen, .own_floor = own_floor, .own_hard = own_hard, .own_extra = own_extra,
		.own_keep = own_keep });
	error = venus ? 0 : errno ? errno : -1;
	pthread_join(hello, NULL);
	return error;
}

static void begin(void)
{
	const int fd = memfd_create("window", MFD_CLOEXEC);

	if (fd < 0 || ftruncate(fd, WINDOW))
		result(false, "준비: %s", strerror(errno));
	win = mmap(NULL, WINDOW, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
	ctrl = (struct pv_ctrl *)win;
	slots = (struct pv_ctx_slot *)(win + PV_OFF_CTX);
	if (answer == ACCEPT && start())
		result(false, "렌더러를 시작하지 못함");
}

static void never_returned(int sig)
{
	static const char said[] = "|FAIL|pocketop_venus_stop 이 10초가 지나도 돌아오지 않음\n";

	(void)sig;
	(void)!write(1, "PT|", 3);
	(void)!write(1, step, strlen(step));
	(void)!write(1, said, sizeof(said) - 1);
	_exit(1);
}

static bool stop(double *took)
{
	const double began = now();

	signal(SIGALRM, never_returned);
	alarm(10);
	const bool stopped = pocketop_venus_stop(venus);
	alarm(0);
	*took = now() - began;
	return stopped;
}

static void context_create(uint32_t id)
{
	slots[id].state = PV_CTX_OK;
	memset(slots[id].done, 0, sizeof(slots[id].done));
	request((struct pv_req){ .type = PV_REQ_CTX_CREATE, .ctx_id = id, .arg0 = PV_CAPSET_VENUS, .body_len = 3 }, "bad");
}

/* 없애 달라고 하고 답을 기다린다 */
static bool context_destroy(uint32_t id, double secs)
{
	const uint32_t was = __atomic_load_n(&slots[id].destroyed, __ATOMIC_ACQUIRE);
	const double until = now() + secs;

	request((struct pv_req){ .type = PV_REQ_CTX_DESTROY, .ctx_id = id }, NULL);
	while (__atomic_load_n(&slots[id].destroyed, __ATOMIC_ACQUIRE) == was) {
		if (now() > until)
			return false;
		usleep(500);
	}
	return true;
}

static bool wait_dead(uint32_t id)
{
	for (int i = 0; i < 10000; i++) {
		if (__atomic_load_n(&slots[id].state, __ATOMIC_ACQUIRE) == PV_CTX_DEAD)
			return true;
		usleep(500);
	}
	return false;
}

static void resource_create(uint32_t id, uint32_t offset, uint32_t size)
{
	request((struct pv_req){ .type = PV_REQ_RES_CREATE, .res_id = id, .arg0 = PV_OFF_DATA + offset, .arg1 = size }, NULL);
}

static void attach(uint32_t ctx, uint32_t res)
{
	request((struct pv_req){ .type = PV_REQ_RES_ATTACH, .ctx_id = ctx, .res_id = res }, NULL);
}

static void detach(uint32_t ctx, uint32_t res)
{
	request((struct pv_req){ .type = PV_REQ_RES_DETACH, .ctx_id = ctx, .res_id = res }, NULL);
}

/* ---- Venus 명령 ---- */

#define ENCODER(name)                                                                                                          \
	uint8_t name##_data[65536];                                                                                            \
	struct vn_cs_encoder name = { name##_data, name##_data, name##_data + sizeof(name##_data) }

/* 손잡이마다 서로 다른 번호 하나 */
#define HANDLE(type, name)                                                                                                     \
	static uint64_t name##_id = __COUNTER__ + 100;                                                                         \
	static type name = (type)&name##_id

HANDLE(VkInstance, instance);
HANDLE(VkPhysicalDevice, physical);
HANDLE(VkDevice, device);
HANDLE(VkQueue, queue);
HANDLE(VkSemaphore, semaphore);
HANDLE(VkCommandPool, pool);
HANDLE(VkCommandBuffer, command);
HANDLE(VkDeviceMemory, memory);

static void submit(uint32_t ctx, const struct vn_cs_encoder *enc)
{
	request((struct pv_req){ .type = PV_REQ_SUBMIT, .ctx_id = ctx, .body_len = (uint32_t)vn_cs_encoder_get_len(enc) }, enc->base);
}

/* 여기까지 GPU 가 하기를 기다린다. 죽은 컨텍스트면 거짓 */
static bool finish(uint32_t ctx)
{
	const uint64_t fence = ++fence_id;

	request((struct pv_req){ .type = PV_REQ_SUBMIT, .flags = PV_REQ_F_FENCE, .ctx_id = ctx, .arg0 = fence, .arg1 = 1 }, NULL);
	for (int i = 0; i < 20000; i++) {
		if (__atomic_load_n(&slots[ctx].done[1], __ATOMIC_ACQUIRE) >= fence)
			return slots[ctx].state == PV_CTX_OK;
		usleep(500);
	}
	return false;
}

/* 컨텍스트를 만들고 큐 하나까지 연다 */
static bool open_device(uint32_t ctx)
{
	const VkApplicationInfo app = { .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO, .apiVersion = VK_API_VERSION_1_3 };
	const VkInstanceCreateInfo instance_info = { .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app };
	const float priority = 1;
	const VkDeviceQueueCreateInfo queue_info = {
		.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .queueCount = 1, .pQueuePriorities = &priority,
	};
	const VkPhysicalDeviceTimelineSemaphoreFeatures timeline = {
		.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_TIMELINE_SEMAPHORE_FEATURES, .timelineSemaphore = VK_TRUE,
	};
	const VkDeviceCreateInfo device_info = {
		.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, .pNext = &timeline, .queueCreateInfoCount = 1,
		.pQueueCreateInfos = &queue_info,
	};
	const VkDeviceQueueTimelineInfoMESA ring = {
		.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_TIMELINE_INFO_MESA, .ringIdx = 1,
	};
	const VkDeviceQueueInfo2 get_queue = { .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_INFO_2, .pNext = &ring };
	uint32_t one = 1;
	ENCODER(enc);

	context_create(ctx);
	vn_encode_vkCreateInstance(&enc, 0, &instance_info, NULL, &instance);
	vn_encode_vkEnumeratePhysicalDevices(&enc, 0, instance, &one, &physical);
	vn_encode_vkCreateDevice(&enc, 0, physical, &device_info, NULL, &device);
	vn_encode_vkGetDeviceQueue2(&enc, 0, device, &get_queue, &queue);
	submit(ctx, &enc);
	return finish(ctx);
}

/* 자원의 앞 128KB 에 놓은 Venus 링. 번호는 7 */
#define RING_ID 7
#define RING_DATA 65536u
static uint8_t *ring;
static uint32_t ring_tail;

static void ring_create(uint32_t ctx, uint32_t res, uint32_t offset)
{
	const VkRingMonitorInfoMESA monitor = {
		.sType = VK_STRUCTURE_TYPE_RING_MONITOR_INFO_MESA, .maxReportingPeriodMicroseconds = 3000000,
	};
	const VkRingCreateInfoMESA info = {
		.sType = VK_STRUCTURE_TYPE_RING_CREATE_INFO_MESA, .pNext = &monitor, .resourceId = res, .size = 2 * RING_DATA,
		.idleTimeout = 1000000, .headOffset = 0, .tailOffset = 64, .statusOffset = 128, .bufferOffset = RING_DATA,
		.bufferSize = RING_DATA, .extraOffset = 192, .extraSize = 4,
	};
	ENCODER(enc);

	ring = win + PV_OFF_DATA + offset;
	ring_tail = 0;
	memset(ring, 0, 256);
	vn_encode_vkCreateRingMESA(&enc, 0, RING_ID, &info);
	submit(ctx, &enc);
}

/* 링에 명령을 넣는다. 링이 멈췄으면 거짓 */
static bool ring_put(const struct vn_cs_encoder *enc)
{
	const uint32_t len = (uint32_t)vn_cs_encoder_get_len(enc);

	while (RING_DATA - (ring_tail - __atomic_load_n((uint32_t *)ring, __ATOMIC_ACQUIRE)) < len) {
		if (__atomic_load_n((uint32_t *)(ring + 128), __ATOMIC_ACQUIRE) & VK_RING_STATUS_FATAL_BIT_MESA)
			return false;
		usleep(20);
	}
	for (uint32_t i = 0; i < len; i++)
		ring[RING_DATA + ((ring_tail + i) & (RING_DATA - 1))] = enc->base[i];
	ring_tail += len;
	__atomic_store_n((uint32_t *)(ring + 64), ring_tail, __ATOMIC_RELEASE);
	return true;
}

/* ---- 시험 ---- */

/* 나쁜 짓 뒤에 다른 프로그램이 새로 떠서 끝까지 돌 수 있고, 렌더러가 제때 멈추면 통과 */
__attribute__((noreturn)) static void others_live(const char *what)
{
	double took;

	if (!open_device(20))
		result(false, "%s. 그 뒤에 뜬 프로그램이 돌지 못함", what);
	if (!context_destroy(20, 10))
		result(false, "%s. 그 뒤에 뜬 프로그램을 없애지 못함", what);
	if (!stop(&took))
		result(false, "%s. 렌더러가 멈추지 못함 (%.1f초)", what, took);
	result(true, "%s, 다른 프로그램은 돌고 렌더러는 %.2f초에 멈춤", what, took);
}

static void base(void)
{
	begin();
	if (!open_device(1) || !context_destroy(1, 10))
		result(false, "보통 프로그램이 돌지 못함");
	others_live("보통 프로그램");
}

/* 앱은 게스트가 늦는 것이면 기다리고 거절이면 그만둔다. 그 둘이 갈려야 하고, 뒤에 다시 시작할 수 있어야 한다 */
static void start_errors(void)
{
	int late, hung_up, refused;

	answer = SILENT;
	begin();
	late = start();
	answer = HANG_UP;
	hung_up = start();
	answer = REFUSE;
	refused = start();
	if (late != ETIMEDOUT || hung_up != ECONNREFUSED || refused != ECONNREFUSED)
		result(false, "시작이 안 된 까닭: 답이 없음 %d, 끊음 %d, 거절 %d", late, hung_up, refused);
	answer = ACCEPT;
	if (start())
		result(false, "안 된 뒤에 다시 시작하지 못함");
	others_live("늦는 게스트와 거절하는 게스트를 가림");
}

/* 그 프로그램만 죽어야 한다 */
static void only_it_dies(uint32_t ctx, const char *what)
{
	if (!wait_dead(ctx))
		result(false, "%s: 5초가 지나도 그 프로그램을 멈추지 않음", what);
	if (!context_destroy(ctx, 10))
		result(false, "%s: 멈춘 프로그램을 없애지 못함", what);
}

/* 없는(0번) 명령 버퍼. 드라이버는 이것을 읽다 죽는다 */
static void null_submit(void)
{
	const VkCommandBuffer none = VK_NULL_HANDLE;
	const VkSubmitInfo info = { .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO, .commandBufferCount = 1, .pCommandBuffers = &none };
	ENCODER(enc);

	begin();
	open_device(1);
	vn_encode_vkQueueSubmit(&enc, 0, queue, 1, &info, VK_NULL_HANDLE);
	submit(1, &enc);
	only_it_dies(1, "vkQueueSubmit 에 0번 명령 버퍼");
	others_live("vkQueueSubmit 에 0번 명령 버퍼");
}

static void null_submit2(void)
{
	const VkCommandBufferSubmitInfo none = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_SUBMIT_INFO };
	const VkSubmitInfo2 info = {
		.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO_2, .commandBufferInfoCount = 1, .pCommandBufferInfos = &none,
	};
	ENCODER(enc);

	begin();
	open_device(1);
	vn_encode_vkQueueSubmit2(&enc, 0, queue, 1, &info, VK_NULL_HANDLE);
	submit(1, &enc);
	only_it_dies(1, "vkQueueSubmit2 에 0번 명령 버퍼");
	others_live("vkQueueSubmit2 에 0번 명령 버퍼");
}

/* 1번 컨텍스트에 기록하는 중인 명령 버퍼(command) 하나를 연다 */
static void begin_command(void)
{
	const VkCommandPoolCreateInfo pool_info = { .sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO };
	const VkCommandBufferAllocateInfo allocate = {
		.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, .commandPool = pool, .commandBufferCount = 1,
	};
	const VkCommandBufferBeginInfo start = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO };
	ENCODER(enc);

	begin();
	open_device(1);
	vn_encode_vkCreateCommandPool(&enc, 0, device, &pool_info, NULL, &pool);
	vn_encode_vkAllocateCommandBuffers(&enc, 0, device, &allocate, &command);
	vn_encode_vkBeginCommandBuffer(&enc, 0, command, &start);
	submit(1, &enc);
	if (!finish(1))
		result(false, "명령 버퍼를 만들지 못함");
}

static void null_execute(void)
{
	const VkCommandBuffer none = VK_NULL_HANDLE;
	ENCODER(enc);

	begin_command();
	vn_encode_vkCmdExecuteCommands(&enc, 0, command, 1, &none);
	submit(1, &enc);
	only_it_dies(1, "vkCmdExecuteCommands 에 0번 명령 버퍼");
	others_live("vkCmdExecuteCommands 에 0번 명령 버퍼");
}

/* 없는(0번) 파이프라인. RADV 는 이것을 읽다 죽는다. 여기의 lavapipe 는 적어만 두어 살아 있으므로 그 프로그램이 멈추는지로 본다 */
static void null_bind(VkPipelineBindPoint point, const char *what)
{
	ENCODER(enc);

	begin_command();
	vn_encode_vkCmdBindPipeline(&enc, 0, command, point, VK_NULL_HANDLE);
	submit(1, &enc);
	only_it_dies(1, what);
	others_live(what);
}

static void null_graphics(void)
{
	null_bind(VK_PIPELINE_BIND_POINT_GRAPHICS, "그리기에 0번 파이프라인");
}

static void null_compute(void)
{
	null_bind(VK_PIPELINE_BIND_POINT_COMPUTE, "계산에 0번 파이프라인");
}

/* 링은 컨텍스트를, 컨텍스트는 링을 기다리게 해 놓고 끝난다 */
static void wait_for_each_other(void)
{
	ENCODER(on_ring);
	ENCODER(on_ctx);
	double began;

	begin();
	resource_create(1, 0, 1 << 20);
	context_create(1);
	attach(1, 1);
	ring_create(1, 1, 0);
	vn_encode_vkWaitVirtqueueSeqnoMESA(&on_ring, 0, 99);
	ring_put(&on_ring);
	vn_encode_vkWaitRingSeqnoMESA(&on_ctx, 0, RING_ID, ring_tail);
	submit(1, &on_ctx);
	usleep(200 * 1000);
	began = now();
	if (!context_destroy(1, 10))
		result(false, "서로 기다리는 프로그램을 10초가 지나도 없애지 못함");
	fprintf(stderr, "없애기 %.2f초\n", now() - began);
	others_live("서로 기다리는 프로그램을 없앰");
}

/* 링의 스레드만 막아 놓고 끝난다 */
static void ring_only(void)
{
	ENCODER(on_ring);

	begin();
	resource_create(1, 0, 1 << 20);
	context_create(1);
	attach(1, 1);
	ring_create(1, 1, 0);
	vn_encode_vkWaitVirtqueueSeqnoMESA(&on_ring, 0, 99);
	ring_put(&on_ring);
	usleep(200 * 1000);
	if (!context_destroy(1, 10))
		result(false, "링만 막힌 프로그램을 10초가 지나도 없애지 못함");
	others_live("링만 막힌 프로그램을 없앰");
}

/* 오지 않을 신호를 기다리는 일을 GPU 에 걸어 놓고 끝난다. 드라이버가 그 일을 버려 없앨 수 있으면 false */
static bool stuck_forever(void)
{
	const VkSemaphoreTypeCreateInfo type = {
		.sType = VK_STRUCTURE_TYPE_SEMAPHORE_TYPE_CREATE_INFO, .semaphoreType = VK_SEMAPHORE_TYPE_TIMELINE,
	};
	const VkSemaphoreCreateInfo info = { .sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO, .pNext = &type };
	const uint64_t value = 1;
	const VkPipelineStageFlags stage = VK_PIPELINE_STAGE_ALL_COMMANDS_BIT;
	const VkTimelineSemaphoreSubmitInfo values = {
		.sType = VK_STRUCTURE_TYPE_TIMELINE_SEMAPHORE_SUBMIT_INFO, .waitSemaphoreValueCount = 1,
		.pWaitSemaphoreValues = &value,
	};
	const VkSubmitInfo work = {
		.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO, .pNext = &values, .waitSemaphoreCount = 1, .pWaitSemaphores = &semaphore,
		.pWaitDstStageMask = &stage,
	};
	ENCODER(enc);

	begin();
	if (!open_device(1))
		result(false, "장치를 열지 못함");
	vn_encode_vkCreateSemaphore(&enc, 0, device, &info, NULL, &semaphore);
	vn_encode_vkQueueSubmit(&enc, 0, queue, 1, &work, VK_NULL_HANDLE);
	submit(1, &enc);
	usleep(200 * 1000);
	return !context_destroy(1, 4);
}

/* 드라이버가 돌아오지 않으면 없앨 수 없다: 드러내고, 앱은 붙잡지 않는다 */
static void never_signaled(void)
{
	struct pocketop_venus_stats stats;
	double took;
	char byte;

	if (!stuck_forever())
		others_live("이 드라이버는 오지 않을 신호를 기다리는 일도 버림");

	pocketop_venus_get_stats(venus, &stats);
	if (stats.stuck_contexts != 1)
		result(false, "없애지 못한 컨텍스트가 상태에 보이지 않음 (%u)", stats.stuck_contexts);
	if (!open_device(20) || !context_destroy(20, 10))
		result(false, "막힌 프로그램 때문에 다른 프로그램이 돌지 못함");
	if (stop(&took))
		result(false, "막힌 채로 다 멈췄다고 답함");
	/* 렌더러가 못 멈춰도 게스트는 끊긴 것을 안다. 그 앞의 깨우기 바이트는 지나친다 */
	ssize_t got;
	while ((got = recv(sock[1], &byte, 1, MSG_DONTWAIT)) > 0)
		;
	result(took < 3.5 && !got, "없애지 못한 것을 드러내고, 다른 프로그램은 돌고, 멈추기는 %.2f초에 못 멈췄다고 답함%s", took,
	       got ? ". 게스트와의 이음을 끊지 않음" : "");
}

/* 못 멈췄다고 답한 뒤에는 프로세스를 끝내는 길뿐이다: 다시 시작하기와 멈추기도 죽거나 붙잡지 않고 같은 답을 한다 */
static void after_false(void)
{
	struct pocketop_venus *again;
	double took;
	int error;

	if (!stuck_forever())
		others_live("이 드라이버는 오지 않을 신호를 기다리는 일도 버림");
	if (stop(&took))
		result(false, "막힌 채로 다 멈췄다고 답함");
	again = pocketop_venus_start(&(struct pocketop_venus_config){
		.window = win, .window_size = WINDOW, .fd = sock[0], .log = on_log, .stopped = on_stopped });
	error = errno;
	if (again || error != EBUSY)
		result(false, "못 멈춘 렌더러 위에 다시 시작한 답이 EBUSY 가 아님 (%s)", again ? "시작함" : strerror(error));
	if (stop(&took))
		result(false, "다시 물으니 다 멈췄다고 답함");
	result(took < 3.5, "다시 시작은 EBUSY, 다시 멈추기는 %.2f초에 또 못 멈췄다고 답함", took);
}

/* 링 스레드가 자원을 찾아 쓰는 동안 그 자원을 뗀다 */
static void detach_while_used(void)
{
	const double until = now() + 15;
	const VkCommandStreamDescriptionMESA stream = { .resourceId = 2, .size = 4096 };
	ENCODER(enc);
	uint32_t rounds = 0;

	begin();
	resource_create(1, 0, 1 << 20);
	resource_create(2, 1 << 20, 1 << 20);
	for (int i = 0; i < 200; i++)
		vn_encode_vkSetReplyCommandStreamMESA(&enc, 0, &stream);
	for (; now() < until; rounds++) {
		context_create(1);
		attach(1, 1);
		attach(1, 2);
		ring_create(1, 1, 0);
		for (int i = 0; i < 50 && ring_put(&enc); i++) {
			for (int j = 0; j < 8; j++) {
				detach(1, 2);
				attach(1, 2);
			}
		}
		if (!context_destroy(1, 20))
			result(false, "%u번째에 없애지 못함", rounds);
	}
	fprintf(stderr, "%u번\n", rounds);
	others_live("쓰는 자원을 떼는 프로그램");
}

/* 창 밖의 자원을 한도의 여러 배만큼 만들고 없앤다. 놓은 것을 빼지 않으면 앱이 한도를 넘은 것으로 보고 이음을 끊는다 */
static void outside(void)
{
	const uint32_t size = 256u << 20;
	struct pocketop_venus_stats stats;
	char text[1024];

	begin();
	pocketop_venus_set_spare(venus, 100);
	if (ctrl->outside_max != 100)
		result(false, "남은 메모리를 게스트에 알리지 않음: %llu", (unsigned long long)ctrl->outside_max);
	context_create(1);
	for (uint32_t i = 0; i < 40; i++) {
		request((struct pv_req){ .type = PV_REQ_RES_CREATE, .flags = PV_REQ_F_OUTSIDE, .res_id = 1, .arg1 = size }, NULL);
		attach(1, 1);
		detach(1, 1);
		request((struct pv_req){ .type = PV_REQ_RES_DESTROY, .res_id = 1 }, NULL);
		for (int j = 0; j < 10000 && __atomic_load_n(&ctrl->freed_tail, __ATOMIC_ACQUIRE) != i + 1; j++)
			usleep(500);
		if (__atomic_load_n(&ctrl->freed_tail, __ATOMIC_ACQUIRE) != i + 1)
			result(false, "%u번째 자원이 놓이지 않음", i);
		pocketop_venus_get_stats(venus, &stats);
		if (stats.outside_bytes)
			result(false, "놓은 뒤에도 창 밖에 %llu 바이트", (unsigned long long)stats.outside_bytes);
	}
	resource_create(2, 0, 1 << 20);
	request((struct pv_req){ .type = PV_REQ_RES_CREATE, .flags = PV_REQ_F_OUTSIDE, .res_id = 3, .arg1 = 1 << 20 }, NULL);
	attach(1, 2);
	attach(1, 3);
	if (!context_destroy(1, 10))
		result(false, "컨텍스트를 없애지 못함");
	pocketop_venus_describe(venus, text, sizeof(text));
	fprintf(stderr, "%s\n", text);
	if (!strstr(text, "bad#1 창 1.0MB, 밖 1.0MB, 자원 2"))
		result(false, "프로그램의 몫을 잘못 셈");
	others_live("창 밖의 메모리를 되풀이해 쓰는 프로그램");
}

/* 링에 넣은 것을 다 읽기까지 걸린 초 */
static double ring_drained(const struct vn_cs_encoder *enc)
{
	const double began = now();

	if (!ring_put(enc))
		result(false, "링이 멈춤");
	while (__atomic_load_n((uint32_t *)ring, __ATOMIC_ACQUIRE) != ring_tail) {
		if (now() - began > 10 || slots[1].state != PV_CTX_OK)
			result(false, "링의 명령이 끝나지 않음");
		usleep(200);
	}
	return now() - began;
}

static void expect_own(const char *want)
{
	char text[1024];

	pocketop_venus_describe(venus, text, sizeof(text));
	fprintf(stderr, "%s\n", text);
	if (!strstr(text, want))
		result(false, "\"%s\" 이 아님: %s", want, text);
}

/*
 * 폰의 메모리가 모자라면 프로그램이 바로 잡는 GPU 메모리를 잠깐 기다렸다 거절한다. 거절당한 프로그램도 다른 프로그램도 살아 있고, 이어지는
 * 것은 기다리지 않고 거절하며, 선 아래에서 모두 합쳐 주는 128MB 안의 것은 준다. 놓은 것은 셈에서 빠진다. 1초에 512MB 넘게 늘면 무엇이 느는지 한 번 적는다
 */
static void short_memory(void)
{
	const VkMemoryAllocateInfo big = { .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = 192 << 20 };
	const VkMemoryAllocateInfo small = { .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = 1 << 20 };
	const VkImageCreateInfo picture = {
		.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, .imageType = VK_IMAGE_TYPE_2D, .format = VK_FORMAT_R8G8B8A8_UNORM,
		.extent = { 1024, 1024, 1 }, .mipLevels = 1, .arrayLayers = 1, .samples = VK_SAMPLE_COUNT_1_BIT,
		.usage = VK_IMAGE_USAGE_SAMPLED_BIT };
	static uint64_t image_id = 5100;
	VkImage image = (VkImage)&image_id;
	double took, again;
	ENCODER(take);
	ENCODER(take_small);
	ENCODER(flood);
	ENCODER(drop);

	begin();
	vn_encode_vkAllocateMemory(&take, 0, device, &big, NULL, &memory);
	vn_encode_vkAllocateMemory(&take_small, 0, device, &small, NULL, &memory);
	vn_encode_vkFreeMemory(&drop, 0, device, memory, NULL);
	for (uint64_t i = 0; i < 4; i++) {
		static uint64_t ids[4];
		VkDeviceMemory more = (VkDeviceMemory)&ids[i];

		ids[i] = 5000 + i;
		vn_encode_vkAllocateMemory(&flood, 0, device, &big, NULL, &more);
		if (!i) {
			vn_encode_vkCreateImage(&flood, 0, device, &picture, NULL, &image);
			vn_encode_vkBindImageMemory(&flood, 0, device, image, more, 0);
		}
	}
	for (int round = 0; round < 2; round++) {
		if (!open_device(1))
			result(false, "장치를 열지 못함");
		resource_create(1, 0, 1 << 20);
		attach(1, 1);
		ring_create(1, 1, 0);
		if (round)
			break;
		ring_drained(&take);
		expect_own("바로 잡은 것 192.0MB (가장 많을 때 192.0MB, 기다린 시간 0ms, 거절 0번)");
		ring_drained(&drop);
		expect_own("바로 잡은 것 0.0MB (가장 많을 때 192.0MB, 기다린 시간 0ms, 거절 0번)");
		if (atomic_load(&bursts))
			result(false, "빨리 늘지 않았는데 나눠 적음");
		ring_drained(&flood); /* 192MB 를 네 번. 합이 선을 처음 넘는 것만 적는다 */
		if (atomic_load(&bursts) != 1 || !atomic_load(&burst_told))
			result(false, "빨리 느는 것을 %u번 적음", atomic_load(&bursts));
		if (!context_destroy(1, 10) || !stop(&took))
			result(false, "멈추지 못함");
		own_floor = 1ull << 50; /* 어느 기계에도 이만큼은 없다 */
		own_extra = 128ull << 20;
		if (start())
			result(false, "다시 시작하지 못함");
		tail = 0;
	}
	if (!ring_put(&take))
		result(false, "링이 멈춤");
	usleep(100 * 1000);
	took = now();
	if (!open_device(20) || !context_destroy(20, 10) || now() - took > 1)
		result(false, "기다리는 동안 다른 프로그램이 돌지 못함");
	took = ring_drained(&take) + 0.1;
	expect_own("거절 2번)");
	again = ring_drained(&take);
	if (took < 1 || took > 3 || again > 0.2)
		result(false, "거절까지 %.2f초, 다음 것은 %.2f초", took, again);
	ring_drained(&take_small);
	expect_own("바로 잡은 것 1.0MB");
	ring_drained(&drop);
	if (!finish(1))
		result(false, "거절당한 프로그램이 멈춤");
	if (!context_destroy(1, 10))
		result(false, "거절당한 프로그램을 없애지 못함");
	others_live("메모리가 모자라 거절당한 프로그램");
}

/* i 번째 메모리를 mb 만큼 잡거나(mb 가 0 이면) 놓는다. 거절당했으면 거짓 */
static bool take(uint64_t i, uint32_t mb)
{
	static uint64_t ids[200];
	static unsigned long long refused;
	const VkMemoryAllocateInfo info = { .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = (uint64_t)mb << 20 };
	VkDeviceMemory mem = (VkDeviceMemory)&ids[i];
	const unsigned long long before = refused;
	char text[1024];
	ENCODER(enc);

	ids[i] = 6000 + i;
	if (mb)
		vn_encode_vkAllocateMemory(&enc, 0, device, &info, NULL, &mem);
	else
		vn_encode_vkFreeMemory(&enc, 0, device, mem, NULL);
	ring_drained(&enc);
	pocketop_venus_describe(venus, text, sizeof(text));
	refused = strtoull(strstr(text, "거절 ") + strlen("거절 "), NULL, 10);
	return refused == before;
}

static void phone(uint32_t left, uint32_t pool)
{
	atomic_store(&phone_left, left);
	atomic_store(&phone_pool, pool);
}

/* testdata/own-room.txt 의 한 줄을 푼다. 아는 줄이 아니면 거짓 */
static bool own_line(const char *line)
{
	char word[8], range[16], answer[4] = "yes";
	uint32_t a, b, mb = 0, times = 1;

	if (sscanf(line, "phone %u %u", &a, &b) == 2) {
		phone(a, b);
		return true;
	}
	if (sscanf(line, "%7s %15s %u", word, range, &mb) < 2)
		return false;
	a = b = atoi(range);
	if (strchr(range, '-'))
		b = atoi(strchr(range, '-') + 1);
	if (!strcmp(word, "free"))
		mb = 0;
	else if (!strcmp(word, "again") ? sscanf(line, "%*s %*s %*u %u", &times) != 1 : strcmp(word, "take") || sscanf(line, "%*s %*s %*u %3s", answer) != 1)
		return false;
	for (; a <= b; a++)
		for (uint32_t i = 0; i < times; i++) {
			if (!strcmp(word, "again"))
				take(a, 0);
			if (take(a, mb) != !strcmp(answer, "yes"))
				result(false, "%s: %u 의 %u번째가 거꾸로다", line, a, i + 1);
		}
	return true;
}

/* 폰의 메모리가 모자란 동안 얼마나 주는지. 사례와 까닭은 testdata/own-room.txt 에 있고 앱의 시험도 같은 것을 푼다 */
static void short_total(void)
{
	FILE *cases = fopen(getenv("PT_OWN_ROOM") ?: "vm/venus/testdata/own-room.txt", "re");
	uint64_t limits[5];
	uint32_t ran = 0;
	char line[512];

	if (!cases)
		result(false, "사례를 열지 못함");
	while (fgets(line, sizeof(line), cases)) {
		line[strcspn(line, "\n")] = '\0';
		if (!line[0] || line[0] == '#')
			continue;
		if (ran++) {
			if (!own_line(line))
				result(false, "모르는 줄: %s", line);
			continue;
		}
		if (sscanf(line, "limits %lu %lu %lu %lu %lu", &limits[0], &limits[1], &limits[2], &limits[3], &limits[4]) != 5)
			result(false, "첫 줄이 limits 가 아님");
		own_floor = limits[1] << 20;
		own_hard = limits[2] << 20;
		own_extra = limits[3] << 20;
		own_keep = limits[4] << 20;
		phone(4000, 0);
		atomic_store(&fake_phone, true);
		begin();
		if (!open_device(1))
			result(false, "장치를 열지 못함");
		resource_create(1, 0, 1 << 20);
		attach(1, 1);
		ring_create(1, 1, 0);
	}
	fclose(cases);
	if (ran < 2)
		result(false, "사례가 없음");
	if (!finish(1) || !context_destroy(1, 10))
		result(false, "프로그램을 없애지 못함");
	others_live("조금씩 많이 잡는 프로그램");
}

/* 영상 해독에 빌려준 자원을 게스트가 없앤다. 빌려 간 쪽이 붙여 두고 있어도 메모리는 돌아오고, 그쪽이 알 수 있어야 한다 */
static void lent(void)
{
	const uint32_t size = 64u << 20;
	struct stat st;
	uint64_t said = 0;
	uint8_t *map;
	int fd = -1;

	begin();
	request((struct pv_req){ .type = PV_REQ_RES_CREATE, .flags = PV_REQ_F_OUTSIDE | PV_REQ_F_SHARED, .res_id = 1, .arg1 = size }, NULL);
	for (int i = 0; i < 10000 && fd < 0; i++, usleep(500))
		fd = pocketop_venus_share(venus, 1, &said);
	if (fd < 0 || said != size)
		result(false, "빌리지 못함");
	map = mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
	if (map == MAP_FAILED)
		result(false, "붙이지 못함");
	memset(map, 7, size);
	if (fstat(fd, &st) || st.st_blocks * 512ull < size || fcntl(fd, F_GET_SEALS) & F_SEAL_SEAL)
		result(false, "살아 있는 자원이 비었거나 없앤 것으로 보임");
	if (!ftruncate(fd, 4096))
		result(false, "빌려 간 쪽이 크기를 줄일 수 있음");
	request((struct pv_req){ .type = PV_REQ_RES_DESTROY, .res_id = 1 }, NULL);
	for (int i = 0; i < 10000 && __atomic_load_n(&ctrl->freed_tail, __ATOMIC_ACQUIRE) != 1; i++)
		usleep(500);
	if (fstat(fd, &st) || st.st_blocks)
		result(false, "없앤 뒤에도 %llu 바이트가 남음", st.st_blocks * 512ull);
	if (!(fcntl(fd, F_GET_SEALS) & F_SEAL_SEAL))
		result(false, "없앤 것을 빌려 간 쪽이 알 수 없음");
	context_create(1);
	others_live("빌려준 자원을 없애는 프로그램");
}

/* 스레드나 메모리가 모자라 그 프로그램만 못 뜬다 */
static void no_room(void)
{
	static uint8_t zero[1024];

	begin();
	resource_create(1, 0, 1 << 20);
	for (uint32_t id = 1; id <= 4; id++)
		context_create(id);
	atomic_store(&no_threads, true);
	context_create(5);
	if (!wait_dead(5))
		result(false, "스레드를 얻지 못한 프로그램에 알리지 않음");
	/* 게스트는 아직 모르고 보낼 수 있다 */
	attach(5, 1);
	request((struct pv_req){ .type = PV_REQ_SUBMIT, .ctx_id = 5, .body_len = sizeof(zero) }, zero);
	atomic_store(&no_threads, false);

	atomic_store(&no_memory, true);
	context_create(6);
	request((struct pv_req){ .type = PV_REQ_SUBMIT, .ctx_id = 1, .body_len = sizeof(zero) }, zero);
	attach(2, 1);
	detach(3, 1);
	if (!wait_dead(6) || !wait_dead(1) || !wait_dead(2) || !wait_dead(3))
		result(false, "메모리를 얻지 못한 프로그램에 알리지 않음");
	/* 메모리가 모자라도 없앨 수는 있어야 한다 */
	for (uint32_t id = 1; id <= 6; id++)
		if (!context_destroy(id, 10))
			result(false, "%u번 컨텍스트를 없애지 못함", id);
	atomic_store(&no_memory, false);
	if (!open_device(5))
		result(false, "못 띄웠던 번호를 다시 쓰지 못함");
	others_live("스레드와 메모리가 모자람");
}

/* ---- 둘째 화면 ---- */

static atomic_uint shown[2];
static atomic_bool switching;
static uint32_t switches;

static void show_main(void *user, uint32_t buffer, int fd, uint64_t frame, uint64_t flip_ns)
{
	(void)user;
	(void)flip_ns;
	atomic_fetch_add(&shown[0], 1);
	pocketop_venus_latched(venus, frame, 0);
	pocketop_venus_released(venus, buffer, fd);
}

static void show_second(void *user, uint32_t buffer, int fd, uint64_t frame, uint64_t flip_ns)
{
	(void)user;
	(void)flip_ns;
	atomic_fetch_add(&shown[1], 1);
	pocketop_venus_second_latched(venus, frame, 0);
	pocketop_venus_second_released(venus, buffer, fd);
}

/* 앱: 켜고, 크기를 바꾸고, 끈다 */
static void *switch_second(void *arg)
{
	struct pocketop_venus_display display = { .height = 64, .refresh_mhz = 60000, .buffer_count = 3, .present = show_second };

	for (; atomic_load(&switching); switches++) {
		display.width = switches % 3 ? 64 : 32;
		if (!pocketop_venus_set_second(venus, switches % 3 == 2 ? NULL : &display))
			result(false, "%u번째에 둘째 화면을 바꾸지 못함", switches);
		usleep(switches * 7919 % 20000);
	}
	return arg;
}

/*
 * 앱이 둘째 화면을 켜고 끄고 크기를 바꾸는 동안 게스트가 아무 크기로나 내고 그 자원을 없앤다. 낸 장은 늘 곧 가져가야 하고, 첫째
 * 화면은 그대로여야 한다.
 */
static void second(void)
{
	static const struct pocketop_venus_display main_screen = {
		.width = 64, .height = 64, .refresh_mhz = 60000, .buffer_count = 3, .present = show_main,
	};
	const struct pv_disp *disp[2];
	const double until = now() + 10;
	pthread_t app;
	uint64_t frame = 0;
	double took, slowest = 0;

	screen = &main_screen;
	begin();
	disp[0] = (struct pv_disp *)(win + PV_OFF_DISP);
	disp[1] = (struct pv_disp *)(win + PV_OFF_DISP2);
	context_create(1);
	atomic_store(&switching, true);
	pthread_create(&app, NULL, switch_second, NULL);
	while (now() < until) {
		const double sent = now();

		frame++;
		resource_create(1, 0, 1 << 16);
		for (uint32_t i = 0; i < 2; i++) {
			const uint32_t width = i && frame % 2 ? 32 : 64;
			const struct pv_flip flip = { .width = width, .height = 64, .stride = width * 4, .guest_ns = 1 };

			request((struct pv_req){ .type = PV_REQ_FLIP, .res_id = 1, .arg0 = frame, .arg1 = i, .body_len = sizeof(flip) }, &flip);
		}
		for (uint32_t i = 0; i < 2; i++)
			while (__atomic_load_n(&disp[i]->taken, __ATOMIC_ACQUIRE) < frame) {
				if (now() - sent > 2)
					result(false, "%s 화면이 장 %llu 을 2초 동안 가져가지 않음", i ? "둘째" : "첫째", (unsigned long long)frame);
				usleep(100);
			}
		slowest = now() - sent > slowest ? now() - sent : slowest;
		request((struct pv_req){ .type = PV_REQ_RES_DESTROY, .res_id = 1 }, NULL);
		while (__atomic_load_n(&ctrl->freed_tail, __ATOMIC_ACQUIRE) != (uint32_t)frame) {
			if (now() - sent > 4)
				result(false, "장 %llu 의 자원이 놓이지 않음", (unsigned long long)frame);
			usleep(100);
		}
	}
	atomic_store(&switching, false);
	pthread_join(app, NULL);
	if (atomic_load(&shown[0]) < frame * 9 / 10 || !atomic_load(&shown[1]))
		result(false, "낸 장 %llu, 첫째가 보인 장 %u, 둘째 %u", (unsigned long long)frame, atomic_load(&shown[0]), atomic_load(&shown[1]));
	if (!stop(&took))
		result(false, "멈추지 못함");
	result(true, "둘째 화면을 %u번 바꾸는 동안 낸 장 %llu, 첫째가 보인 장 %u, 둘째 %u, 가장 늦게 가져간 것 %.0fms", switches,
	       (unsigned long long)frame, atomic_load(&shown[0]), atomic_load(&shown[1]), slowest * 1000);
}

/*
 * 두 화면의 그림이 같은 크기다. 첫째가 바로 그리는 길이어도 둘째가 꽂혀 있으면 첫째의 버퍼를 앞세우지 않아야 둘째에 낸 장이 보인다.
 * 둘째를 빼면 다시 앞세운다.
 */
static void second_same(void)
{
	static const struct pocketop_venus_display main_screen = {
		.width = 64, .height = 64, .refresh_mhz = 60000, .buffer_count = 6, .direct = 1, .present = show_main,
	};
	static const struct pocketop_venus_display phone = {
		.width = 64, .height = 64, .refresh_mhz = 60000, .buffer_count = 3, .present = show_second,
	};
	const struct pv_flip flip = { .width = 64, .height = 64, .stride = 256, .guest_ns = 1 };
	struct pocketop_venus_stats stats;
	uint64_t frames[2] = { 0, 0 };
	double took;

	screen = &main_screen;
	begin();
	for (uint32_t round = 0; round < 3; round++) {
		const uint32_t to = round == 1;
		const struct pv_disp *disp = (struct pv_disp *)(win + (to ? PV_OFF_DISP2 : PV_OFF_DISP));
		const double sent = now();

		if (round && !pocketop_venus_set_second(venus, to ? &phone : NULL))
			result(false, "둘째 화면을 바꾸지 못함");
		request((struct pv_req){ .type = PV_REQ_RES_CREATE, .flags = PV_REQ_F_SCANOUT, .res_id = round + 1,
					 .arg0 = PV_OFF_DATA + round * (1u << 16), .arg1 = 1 << 14 }, NULL);
		frames[to]++;
		request((struct pv_req){ .type = PV_REQ_FLIP, .res_id = round + 1, .arg0 = frames[to], .arg1 = to,
					 .body_len = sizeof(flip) }, &flip);
		while (__atomic_load_n(&disp->taken, __ATOMIC_ACQUIRE) < frames[to] || atomic_load(&shown[to]) < frames[to]) {
			if (now() - sent > 5)
				result(false, "%s 화면에 낸 장이 보이지 않음", to ? "둘째" : "첫째");
			usleep(500);
		}
	}
	pocketop_venus_get_stats(venus, &stats);
	if (!stop(&took))
		result(false, "멈추지 못함");
	result(stats.direct_frames == 2, "크기가 같은 둘째에 낸 장 %u, 첫째에 복사 없이 낸 장 %llu (2 여야 함)", atomic_load(&shown[1]),
	       (unsigned long long)stats.direct_frames);
}

/* ---- 모니터 바꾸기 ---- */

/* 앱: 모니터를 크기와 길을 바꿔 가며 갈아 끼우고, 사이사이 주사율만 바꾸고, 만들 수 없는 것도 달라고 한다 */
static void *switch_main(void *arg)
{
	struct pocketop_venus_display display = { .height = 64, .buffer_count = 6, .present = show_main };

	for (; atomic_load(&switching); switches++) {
		display.width = switches % 3 ? 64 : 32;
		display.refresh_mhz = switches % 2 ? 60000 : 90000;
		display.direct = switches % 4 < 2;
		if (!pocketop_venus_set_display(venus, &display))
			result(false, "%u번째에 모니터를 바꾸지 못함", switches);
		usleep(switches * 7919 % 20000);
		pocketop_venus_set_refresh(venus, 50000);
		display.width = 0;
		if (switches % 8 == 0 && pocketop_venus_set_display(venus, &display))
			result(false, "폭이 0 인 모니터가 꽂힘");
	}
	return arg;
}

/*
 * 앱이 모니터를 바꾸는 동안 게스트는 옛 크기로도 새 크기로도 내고, 앞선 화면의 버퍼를 빌린 자원을 몇 장 뒤까지 쥐고 있다 없앤다.
 * 낸 장은 늘 곧 가져가야 하고, 크기가 맞는 것은 보여야 하고, 자원은 모두 놓여야 한다.
 */
static void main_changes(void)
{
	static const struct pocketop_venus_display main_screen = {
		.width = 64, .height = 64, .refresh_mhz = 60000, .buffer_count = 6, .direct = 1, .present = show_main,
	};
	const double until = now() + 10;
	const struct pv_disp *disp;
	struct pocketop_venus_stats stats;
	uint64_t frame = 0;
	double took, slowest = 0;
	pthread_t app;

	screen = &main_screen;
	begin();
	disp = (struct pv_disp *)(win + PV_OFF_DISP);
	atomic_store(&switching, true);
	pthread_create(&app, NULL, switch_main, NULL);
	while (now() < until) {
		const double sent = now();
		const uint32_t width = ++frame % 3 ? 64 : 32, id = (uint32_t)(frame % 7) + 1;
		const struct pv_flip flip = { .width = width, .height = 64, .stride = width * 4, .guest_ns = 1 };

		if (frame > 7) {
			request((struct pv_req){ .type = PV_REQ_RES_DESTROY, .res_id = id }, NULL);
			while (__atomic_load_n(&ctrl->freed_tail, __ATOMIC_ACQUIRE) != (uint32_t)frame - 7) {
				if (now() - sent > 4)
					result(false, "장 %llu 의 자원이 놓이지 않음", (unsigned long long)frame - 7);
				usleep(100);
			}
		}
		request((struct pv_req){ .type = PV_REQ_RES_CREATE, .flags = PV_REQ_F_SCANOUT, .res_id = id,
					 .arg0 = PV_OFF_DATA + id * (1u << 16), .arg1 = width * 64 * 4 }, NULL);
		request((struct pv_req){ .type = PV_REQ_FLIP, .res_id = id, .arg0 = frame, .body_len = sizeof(flip) }, &flip);
		while (__atomic_load_n(&disp->taken, __ATOMIC_ACQUIRE) < frame) {
			if (now() - sent > 2)
				result(false, "장 %llu 을 2초 동안 가져가지 않음", (unsigned long long)frame);
			usleep(100);
		}
		slowest = now() - sent > slowest ? now() - sent : slowest;
	}
	atomic_store(&switching, false);
	pthread_join(app, NULL);
	pocketop_venus_get_stats(venus, &stats);
	if (!stop(&took))
		result(false, "멈추지 못함");
	/* 크기가 틀린 장은 바로 버려지고 맞는 장은 그려질 때까지 걸린다. 그래서 낸 장의 비율로는 보지 않는다 */
	result(atomic_load(&shown[0]) >= 10 && stats.direct_frames && stats.copied_frames,
	       "모니터를 %u번 바꾸는 동안 낸 장 %llu, 보인 장 %u (바로 %llu, 복사 %llu), 가장 늦게 가져간 것 %.0fms", switches,
	       (unsigned long long)frame, atomic_load(&shown[0]), (unsigned long long)stats.direct_frames,
	       (unsigned long long)stats.copied_frames, slowest * 1000);
}

/* ---- 도는 동안 앞당김 바꾸기 ---- */

static void drop_frame(void *user, uint32_t buffer, int fd, uint64_t frame, uint64_t flip_ns)
{
	(void)user;
	(void)frame;
	(void)flip_ns;
	pocketop_venus_released(venus, buffer, fd);
}

/* 게스트에 알린 vblank 가 바꾼 만큼 당겨지고, 0 이면 기본(1ms)으로 돌아간다. 알리는 것은 vblank 하나의 때라 박자만큼 달라도 같다 */
static void lead_changes(void)
{
	static const struct pocketop_venus_display main_screen = {
		.width = 64, .height = 64, .refresh_mhz = 10000, .buffer_count = 3, .vblank_lead_us = 2000, .present = drop_frame,
	};
	const uint64_t beat = 100000000;
	const struct pv_flip flip = { .width = 64, .height = 64, .stride = 256, .guest_ns = 1 };
	const struct pv_disp *disp;
	uint64_t at[3] = { 0 };
	double took;

	screen = &main_screen;
	begin();
	disp = (struct pv_disp *)(win + PV_OFF_DISP);
	resource_create(1, 0, 1 << 16);
	request((struct pv_req){ .type = PV_REQ_FLIP, .res_id = 1, .arg0 = 1, .body_len = sizeof(flip) }, &flip);
	for (uint32_t i = 0; i < 2000 && __atomic_load_n(&disp->taken, __ATOMIC_ACQUIRE) < 1; i++)
		usleep(1000);
	pocketop_venus_vsync(venus, (uint64_t)(now() * 1e9), beat);
	pocketop_venus_latched(venus, 1, (uint64_t)(now() * 1e9));
	at[0] = __atomic_load_n(&disp->vblank_ns, __ATOMIC_ACQUIRE);
	pocketop_venus_set_lead(venus, 3000);
	at[1] = __atomic_load_n(&disp->vblank_ns, __ATOMIC_ACQUIRE);
	pocketop_venus_set_lead(venus, 0);
	at[2] = __atomic_load_n(&disp->vblank_ns, __ATOMIC_ACQUIRE);
	if (!stop(&took))
		result(false, "멈추지 못함");
	const uint64_t earlier = (at[0] + beat - at[1] % beat) % beat, later = (at[2] + beat - at[0] % beat) % beat;
	result(at[0] && earlier == 1000000 && later == 1000000, "2ms 에서 3ms 로 바꾸니 %lluus 당겨지고, 기본으로 바꾸니 처음보다 %lluus 늦춰짐",
	       (unsigned long long)earlier / 1000, (unsigned long long)later / 1000);
}

/* ---- 렌더러가 멈추는 때의 둘째 화면 ---- */

static atomic_bool presenting;
static atomic_uint presented;

static void show_slowly(void *user, uint32_t buffer, int fd, uint64_t frame, uint64_t flip_ns)
{
	(void)user;
	(void)buffer;
	(void)frame;
	(void)flip_ns;
	atomic_store(&presenting, true);
	usleep(500000);
	if (fd >= 0)
		close(fd);
	atomic_fetch_add(&presented, 1);
	atomic_store(&presenting, false);
}

/*
 * 렌더러가 스스로 멈추며 둘째를 없애는 바로 그때 앱도 둘째를 뺀다. 앱은 set_second 가 돌아오면 그 화면의 버퍼를 놓으므로, 그때
 * present 안에 있는 스레드가 없어야 하고 더 오지도 않아야 한다.
 */
static void second_stop(void)
{
	static const struct pocketop_venus_display main_screen = {
		.width = 64, .height = 64, .refresh_mhz = 60000, .buffer_count = 3, .present = show_main,
	};
	static const struct pocketop_venus_display phone = {
		.width = 64, .height = 64, .refresh_mhz = 60000, .buffer_count = 3, .present = show_slowly,
	};
	const struct pv_flip flip = { .width = 64, .height = 64, .stride = 256, .guest_ns = 1 };
	const double began = now();
	uint32_t shown_then;
	double took;

	screen = &main_screen;
	begin();
	if (!pocketop_venus_set_second(venus, &phone))
		result(false, "둘째 화면을 만들지 못함");
	resource_create(1, 0, 1 << 16);
	request((struct pv_req){ .type = PV_REQ_FLIP, .res_id = 1, .arg0 = 1, .arg1 = 1, .body_len = sizeof(flip) }, &flip);
	while (!atomic_load(&presenting)) {
		if (now() - began > 10)
			result(false, "둘째에 낸 장이 오지 않음");
		usleep(1000);
	}
	atomic_store(&may_stop, true);
	shutdown(sock[1], SHUT_RDWR);	/* 게스트가 끊었다 */
	usleep(100000);			/* 배차 스레드가 옛 화면을 기다리기 시작한다 */
	if (!atomic_load(&presenting))
		result(false, "재려던 틈을 놓침");
	pocketop_venus_set_second(venus, NULL);
	if (atomic_load(&presenting))
		result(false, "둘째를 뺀 뒤에도 present 가 돌고 있음: 앱이 놓은 버퍼를 쓴다");
	shown_then = atomic_load(&presented);
	usleep(200000);
	if (atomic_load(&presented) != shown_then || atomic_load(&presenting))
		result(false, "둘째를 뺀 뒤에 present 가 또 옴");
	if (pocketop_venus_set_second(venus, &phone))
		result(false, "멈춘 렌더러에 둘째 화면이 꽂힘");
	if (!stop(&took))
		result(false, "멈추지 못함");
	result(true, "렌더러가 멈추는 동안 뺀 둘째는 present 가 끝난 뒤에 돌아옴");
}

static const struct {
	const char *name;
	void (*run)(void);
} tests[] = {
	{ "base", base },
	{ "start-errors", start_errors },
	{ "null-submit", null_submit },
	{ "null-submit2", null_submit2 },
	{ "null-execute", null_execute },
	{ "null-graphics", null_graphics },
	{ "null-compute", null_compute },
	{ "wait-for-each-other", wait_for_each_other },
	{ "ring-only", ring_only },
	{ "never-signaled", never_signaled },
	{ "after-false", after_false },
	{ "detach-while-used", detach_while_used },
	{ "no-room", no_room },
	{ "outside", outside },
	{ "short-memory", short_memory }, { "short-total", short_total },
	{ "lent", lent },
	{ "second", second },
	{ "second-same", second_same },
	{ "main-changes", main_changes },
	{ "second-stop", second_stop },
	{ "lead-changes", lead_changes },
};

int main(int argc, char **argv)
{
	const char *what = argc > 1 ? argv[1] : "--list";

	for (size_t i = 0; i < sizeof(tests) / sizeof(*tests); i++) {
		if (!strcmp(what, "--list")) {
			puts(tests[i].name);
		} else if (!strcmp(what, tests[i].name)) {
			step = tests[i].name;
			tests[i].run();
		}
	}
	return strcmp(what, "--list") ? 2 : 0;
}
