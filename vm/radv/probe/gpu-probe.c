/* SPDX-License-Identifier: MIT */
/*
 * 폰의 Vulkan 드라이버 하나가 우리 렌더러의 일을 할 수 있는지 앱 없이 본다. 드라이버는 "system" 이거나 .so 의 경로다.
 *
 *   gpu-probe info   <드라이버>             장치, 메모리 종류, 빠진 확장, 수정자, BC
 *   gpu-probe host   <드라이버>             앱의 메모리(memfd)를 들여 CPU 와 GPU 가 서로 쓴 것을 바로 보는지
 *   gpu-probe linear <드라이버>             한 줄씩 놓인 그림의 자리(offset)와 줄 길이를 지키는지
 *   gpu-probe modifier <드라이버>           두 프로그램이 나눠 쓰는 창의 그림(수정자마다): 한쪽이 그린 것을 다른 쪽이 똑같이 읽는지
 *   gpu-probe ahb    <쓰는 것> <읽는 것>    화면 버퍼를 한 드라이버가 쓰고 다른 드라이버가 읽어 같은 그림인지, 복사에 드는 시간
 *   gpu-probe submit <드라이버>             들인 메모리의 크기마다 제출 한 번에 드는 CPU 시간과, 드라이버가 커널에 준 버퍼 목록
 *   gpu-probe free   <드라이버>             GPU 가 바쁠 때 메모리를 놓으면 드라이버가 기다리는지 (놓는 것은 그 일이 쓰지 않는 메모리다)
 *
 * 줄은 GP|<시험>|<무엇>|PASS 또는 FAIL|<수> 이고 끝에 GP|<시험>|done|… 이 온다. 하나라도 FAIL 이면 1 로 끝난다.
 */
#include <dlfcn.h>
#include <elf.h>
#include <errno.h>
#include <link.h>
#include <stdarg.h>
#include <fcntl.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <time.h>
#include <unistd.h>

#ifdef __ANDROID__
#include <android/hardware_buffer.h>
#define VK_USE_PLATFORM_ANDROID_KHR
#endif
#include <vulkan/vulkan.h>

#define HOST_HANDLE VK_EXTERNAL_MEMORY_HANDLE_TYPE_HOST_ALLOCATION_BIT_EXT
#define DMABUF_HANDLE VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT
#define MB (1u << 20)

#define INSTANCE_FUNCS(X) X(EnumeratePhysicalDevices) X(EnumerateDeviceExtensionProperties) X(GetPhysicalDeviceProperties2) \
	X(GetPhysicalDeviceFeatures) X(GetPhysicalDeviceMemoryProperties) X(GetPhysicalDeviceQueueFamilyProperties) \
	X(GetPhysicalDeviceFormatProperties2) X(GetPhysicalDeviceImageFormatProperties2) X(CreateDevice) X(GetDeviceProcAddr)
#define DEVICE_FUNCS(X) X(GetDeviceQueue) X(AllocateMemory) X(FreeMemory) X(CreateBuffer) X(DestroyBuffer) X(BindBufferMemory) \
	X(GetBufferMemoryRequirements) X(CreateImage) X(DestroyImage) X(BindImageMemory) X(GetImageMemoryRequirements) \
	X(GetImageSubresourceLayout) X(CreateCommandPool) X(AllocateCommandBuffers) X(BeginCommandBuffer) X(EndCommandBuffer) \
	X(CmdPipelineBarrier) X(CmdCopyBuffer) X(CmdFillBuffer) X(CmdCopyBufferToImage) X(CmdCopyImageToBuffer) X(CreateFence) \
	X(ResetFences) X(WaitForFences) X(GetFenceStatus) X(QueueSubmit) X(CreateQueryPool) X(CmdResetQueryPool) X(CmdWriteTimestamp) \
	X(GetQueryPoolResults) X(DeviceWaitIdle) X(CreateRenderPass) X(CreateImageView) X(CreateFramebuffer) X(CmdBeginRenderPass) \
	X(CmdClearAttachments) X(CmdEndRenderPass)

struct gpu {
	const char *name;
	PFN_vkGetInstanceProcAddr get;
	VkInstance instance;
	VkPhysicalDevice phys;
	VkPhysicalDeviceProperties props;
	VkPhysicalDeviceMemoryProperties mem;
	VkExtensionProperties *exts;
	uint32_t ext_count;
	VkDevice dev;
	VkQueue queue;
	VkCommandBuffer cmd;
	VkFence fence;
	VkQueryPool queries;
#define X(n) PFN_vk##n n;
	INSTANCE_FUNCS(X) DEVICE_FUNCS(X)
#undef X
	PFN_vkGetMemoryHostPointerPropertiesEXT HostProps;
#ifdef __ANDROID__
	PFN_vkGetAndroidHardwareBufferPropertiesANDROID AhbProps;
#endif
};

static const char *test = "";
static int failures;

static void result(const char *what, bool ok, const char *fmt, ...) __attribute__((format(printf, 3, 4)));
static void result(const char *what, bool ok, const char *fmt, ...)
{
	va_list ap;

	failures += !ok;
	printf("GP|%s|%s|%s|", test, what, ok ? "PASS" : "FAIL");
	va_start(ap, fmt);
	vprintf(fmt, ap);
	va_end(ap);
	printf("\n");
	fflush(stdout);
}

static void die(const char *what, int code)
{
	printf("GP|%s|%s|FAIL|%d\nGP|%s|done|FAIL\n", test, what, code, test);
	fflush(stdout);
	_exit(1);
}
#define VK(call) do { const VkResult r_ = (call); if (r_ != VK_SUCCESS) die(#call, r_); } while (0)

static double now_us(void)
{
	struct timespec t;

	clock_gettime(CLOCK_MONOTONIC, &t);
	return t.tv_sec * 1e6 + t.tv_nsec / 1e3;
}

static bool has(const struct gpu *g, const char *ext)
{
	for (uint32_t i = 0; i < g->ext_count; i++)
		if (!strcmp(g->exts[i].extensionName, ext))
			return true;
	return false;
}

static void open_gpu(struct gpu *g, const char *driver)
{
	const bool sys = !strcmp(driver, "system");
	void *lib = dlopen(sys ? "libvulkan.so" : driver, RTLD_NOW | RTLD_LOCAL);

	if (!lib && sys)
		lib = dlopen("libvulkan.so.1", RTLD_NOW | RTLD_LOCAL);
	if (!lib) {
		printf("GP|%s|dlopen|FAIL|%s\n", test, dlerror());
		exit(1);
	}
	g->name = sys ? "system" : "other";
	/* 로더를 거치지 않고 드라이버를 바로 부른다: 창을 만들지 않으므로 로더가 하는 일이 필요 없다 */
	g->get = (PFN_vkGetInstanceProcAddr)dlsym(lib, sys ? "vkGetInstanceProcAddr" : "vk_icdGetInstanceProcAddr");
	if (!g->get)
		die("vkGetInstanceProcAddr", 0);

	const VkApplicationInfo app = { .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO, .apiVersion = VK_API_VERSION_1_3 };
	const VkInstanceCreateInfo info = { .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app };
	PFN_vkCreateInstance create = (PFN_vkCreateInstance)g->get(NULL, "vkCreateInstance");
	uint32_t count = 1;

	VK(create(&info, NULL, &g->instance));
#define X(n) if (!(g->n = (PFN_vk##n)g->get(g->instance, "vk" #n))) die("vk" #n, 0);
	INSTANCE_FUNCS(X)
#undef X
	const VkResult found = g->EnumeratePhysicalDevices(g->instance, &count, &g->phys);
	if (found < 0 || !count)
		die("vkEnumeratePhysicalDevices", found);
	VkPhysicalDeviceProperties2 props = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2 };
	g->GetPhysicalDeviceProperties2(g->phys, &props);
	g->props = props.properties;
	g->GetPhysicalDeviceMemoryProperties(g->phys, &g->mem);
	g->EnumerateDeviceExtensionProperties(g->phys, NULL, &g->ext_count, NULL);
	g->exts = calloc(g->ext_count, sizeof(*g->exts));
	g->EnumerateDeviceExtensionProperties(g->phys, NULL, &g->ext_count, g->exts);

	static const char *const want[] = {
		"VK_EXT_external_memory_host", "VK_KHR_external_memory_fd", "VK_EXT_external_memory_dma_buf",
		"VK_EXT_image_drm_format_modifier", "VK_EXT_queue_family_foreign",
		"VK_ANDROID_external_memory_android_hardware_buffer",
	};
	const char *use[6];
	uint32_t n = 0;
	for (uint32_t i = 0; i < 6; i++)
		if (has(g, want[i]))
			use[n++] = want[i];
	const float one = 1;
	const VkDeviceQueueCreateInfo q = {
		.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .queueCount = 1, .pQueuePriorities = &one,
	};
	const VkDeviceCreateInfo dev = {
		.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, .queueCreateInfoCount = 1, .pQueueCreateInfos = &q,
		.enabledExtensionCount = n, .ppEnabledExtensionNames = use,
	};
	VK(g->CreateDevice(g->phys, &dev, NULL, &g->dev));
#define X(n) if (!(g->n = (PFN_vk##n)g->GetDeviceProcAddr(g->dev, "vk" #n))) die("vk" #n, 0);
	DEVICE_FUNCS(X)
#undef X
	g->HostProps = (PFN_vkGetMemoryHostPointerPropertiesEXT)g->GetDeviceProcAddr(g->dev, "vkGetMemoryHostPointerPropertiesEXT");
#ifdef __ANDROID__
	g->AhbProps = (PFN_vkGetAndroidHardwareBufferPropertiesANDROID)g->GetDeviceProcAddr(g->dev, "vkGetAndroidHardwareBufferPropertiesANDROID");
#endif
	g->GetDeviceQueue(g->dev, 0, 0, &g->queue);
	const VkCommandPoolCreateInfo pool = {
		.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, .flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT,
	};
	VkCommandPool p;
	VK(g->CreateCommandPool(g->dev, &pool, NULL, &p));
	const VkCommandBufferAllocateInfo cmd = {
		.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, .commandPool = p, .commandBufferCount = 1,
	};
	VK(g->AllocateCommandBuffers(g->dev, &cmd, &g->cmd));
	const VkFenceCreateInfo fence = { .sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO };
	VK(g->CreateFence(g->dev, &fence, NULL, &g->fence));
	const VkQueryPoolCreateInfo queries = {
		.sType = VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO, .queryType = VK_QUERY_TYPE_TIMESTAMP, .queryCount = 2,
	};
	VK(g->CreateQueryPool(g->dev, &queries, NULL, &g->queries));
}

static void begin(struct gpu *g)
{
	const VkCommandBufferBeginInfo info = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO };

	VK(g->BeginCommandBuffer(g->cmd, &info));
}

static void submit(struct gpu *g)
{
	const VkSubmitInfo info = { .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO, .commandBufferCount = 1, .pCommandBuffers = &g->cmd };

	VK(g->EndCommandBuffer(g->cmd));
	VK(g->ResetFences(g->dev, 1, &g->fence));
	VK(g->QueueSubmit(g->queue, 1, &info, g->fence));
}

/* 멈춘 GPU 를 끝없이 기다리지 않는다 */
static void wait_gpu(struct gpu *g) { VK(g->WaitForFences(g->dev, 1, &g->fence, VK_TRUE, 5000000000ull)); }

static void barrier(struct gpu *g, VkPipelineStageFlags from, VkAccessFlags src, VkPipelineStageFlags to, VkAccessFlags dst)
{
	const VkMemoryBarrier b = { .sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER, .srcAccessMask = src, .dstAccessMask = dst };

	g->CmdPipelineBarrier(g->cmd, from, to, 0, 1, &b, 0, NULL, 0, NULL);
}

static void image_barrier(struct gpu *g, VkImage image, VkImageLayout from, VkImageLayout to, uint32_t src_family, uint32_t dst_family)
{
	const VkImageMemoryBarrier b = {
		.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, .srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT,
		.dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT, .oldLayout = from, .newLayout = to,
		.srcQueueFamilyIndex = src_family, .dstQueueFamilyIndex = dst_family, .image = image,
		.subresourceRange = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 },
	};

	g->CmdPipelineBarrier(g->cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, NULL, 0, NULL, 1, &b);
}
#define SAME VK_QUEUE_FAMILY_IGNORED

static uint32_t host_types(struct gpu *g, void *ptr)
{
	VkMemoryHostPointerPropertiesEXT props = { .sType = VK_STRUCTURE_TYPE_MEMORY_HOST_POINTER_PROPERTIES_EXT };

	if (!g->HostProps)
		die("VK_EXT_external_memory_host", 0);
	VK(g->HostProps(g->dev, HOST_HANDLE, ptr, &props));
	return props.memoryTypeBits;
}

static VkResult import_host(struct gpu *g, void *ptr, VkDeviceSize size, uint32_t type, VkDeviceMemory *mem)
{
	const VkImportMemoryHostPointerInfoEXT import = {
		.sType = VK_STRUCTURE_TYPE_IMPORT_MEMORY_HOST_POINTER_INFO_EXT, .handleType = HOST_HANDLE, .pHostPointer = ptr,
	};
	const VkMemoryAllocateInfo info = {
		.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .pNext = &import, .allocationSize = size, .memoryTypeIndex = type,
	};

	return g->AllocateMemory(g->dev, &info, NULL, mem);
}

static VkBuffer host_buffer(struct gpu *g, void *ptr, VkDeviceSize size, uint32_t type, VkDeviceMemory *mem)
{
	const VkExternalMemoryBufferCreateInfo external = {
		.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_BUFFER_CREATE_INFO, .handleTypes = HOST_HANDLE,
	};
	const VkBufferCreateInfo info = {
		.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, .pNext = &external, .size = size,
		.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT,
	};
	VkBuffer buffer;

	VK(import_host(g, ptr, size, type, mem));
	VK(g->CreateBuffer(g->dev, &info, NULL, &buffer));
	VK(g->BindBufferMemory(g->dev, buffer, *mem, 0));
	return buffer;
}

/* 앱과 VM 이 나눠 쓰는 창과 같은 꼴: 이름 없는 파일을 나눠 쓰기로 붙인 것 */
static uint8_t *window(size_t size)
{
	const int fd = memfd_create("gpu-probe", 0);
	void *p = fd < 0 || ftruncate(fd, (off_t)size) ? MAP_FAILED : mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);

	if (p == MAP_FAILED)
		die("memfd", errno);
	return p;
}

static uint32_t word(uint32_t seed, uint32_t i) { return (i * 2654435761u) ^ (seed * 40503u + 0x5bd1e995u); }
static void fill(uint32_t *p, size_t bytes, uint32_t seed) { for (uint32_t i = 0; i < bytes / 4; i++) p[i] = word(seed, i); }
static uint32_t wrong(const uint32_t *p, size_t bytes, uint32_t seed)
{
	uint32_t n = 0;

	for (uint32_t i = 0; i < bytes / 4; i++)
		n += p[i] != word(seed, i);
	return n;
}

static void test_info(struct gpu *g)
{
	static const char *const wanted[] = {
		"VK_EXT_external_memory_host", "VK_KHR_external_memory_fd", "VK_EXT_external_memory_dma_buf", "VK_EXT_image_drm_format_modifier",
		"VK_EXT_queue_family_foreign", "VK_KHR_external_fence_fd", "VK_KHR_external_semaphore_fd", "VK_EXT_robustness2",
		"VK_EXT_custom_border_color", "VK_EXT_provoking_vertex", "VK_EXT_line_rasterization", "VK_EXT_transform_feedback",
		"VK_EXT_conditional_rendering", "VK_EXT_depth_clip_enable", "VK_ANDROID_external_memory_android_hardware_buffer",
	};
	VkPhysicalDeviceFeatures f;
	uint32_t missing = 0;

	printf("GP|info|device|INFO|%s, Vulkan %u.%u.%u, 드라이버 0x%x, 타임스탬프 %.3fns\n", g->props.deviceName,
	       VK_API_VERSION_MAJOR(g->props.apiVersion), VK_API_VERSION_MINOR(g->props.apiVersion),
	       VK_API_VERSION_PATCH(g->props.apiVersion), g->props.driverVersion, g->props.limits.timestampPeriod);
	for (uint32_t i = 0; i < sizeof(wanted) / sizeof(*wanted); i++)
		if (!has(g, wanted[i])) {
			missing++;
			printf("GP|info|missing|INFO|%s\n", wanted[i]);
		}
	result("extensions", !missing, "%u 개 가운데 바라는 것 %u 개가 없음", g->ext_count, missing);
	for (uint32_t i = 0; i < g->mem.memoryTypeCount; i++)
		printf("GP|info|memory|INFO|종류 %u 힙 %u(%lluMB) 성질 0x%x\n", i, g->mem.memoryTypes[i].heapIndex,
		       (unsigned long long)(g->mem.memoryHeaps[g->mem.memoryTypes[i].heapIndex].size >> 20), g->mem.memoryTypes[i].propertyFlags);
	g->GetPhysicalDeviceFeatures(g->phys, &f);
	printf("GP|info|compression|INFO|BC %u, ETC2 %u, ASTC %u\n", f.textureCompressionBC, f.textureCompressionETC2, f.textureCompressionASTC_LDR);

	VkDrmFormatModifierPropertiesEXT mods[64];
	VkDrmFormatModifierPropertiesListEXT list = {
		.sType = VK_STRUCTURE_TYPE_DRM_FORMAT_MODIFIER_PROPERTIES_LIST_EXT, .drmFormatModifierCount = 64, .pDrmFormatModifierProperties = mods,
	};
	VkFormatProperties2 props = { .sType = VK_STRUCTURE_TYPE_FORMAT_PROPERTIES_2, .pNext = &list };
	g->GetPhysicalDeviceFormatProperties2(g->phys, VK_FORMAT_B8G8R8A8_UNORM, &props);
	for (uint32_t i = 0; i < list.drmFormatModifierCount; i++)
		printf("GP|info|modifier|INFO|BGRA8 0x%llx 면 %u 기능 0x%x\n", (unsigned long long)mods[i].drmFormatModifier,
		       mods[i].drmFormatModifierPlaneCount, mods[i].drmFormatModifierTilingFeatures);
}

/* 종류 하나로 들인 두 조각 사이를 GPU 가 옮긴다. CPU 가 막 쓴 것을 GPU 가 보고, GPU 가 쓴 것을 CPU 가 보는지 */
static void copies(struct gpu *g, uint8_t *win, uint32_t type, size_t size, uint32_t rounds)
{
	/* 게스트의 자원처럼 4KB 경계에만 맞춘다 */
	uint8_t *src = win + 4096, *dst = win + 16 * MB + 12288;
	VkDeviceMemory a, b;
	VkBuffer from = host_buffer(g, src, 4 * MB, type, &a), to = host_buffer(g, dst, 4 * MB, type, &b);
	uint32_t bad = 0, late = 0, words = 0;
	char what[48];

	for (uint32_t i = 0; i < rounds; i++) {
		const VkBufferCopy region = { .size = size };
		volatile uint32_t warm = 0;

		for (size_t k = 0; k < size; k += 64) /* 옛 값을 CPU 의 캐시에 올려 둔다 */
			warm += dst[k];
		(void)warm;
		fill((uint32_t *)src, size, i);
		begin(g);
		barrier(g, VK_PIPELINE_STAGE_HOST_BIT, VK_ACCESS_HOST_WRITE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_READ_BIT);
		g->CmdCopyBuffer(g->cmd, from, to, 1, &region);
		barrier(g, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_HOST_BIT, VK_ACCESS_HOST_READ_BIT);
		submit(g);
		wait_gpu(g);
		const uint32_t n = wrong((uint32_t *)dst, size, i);
		if (n) {
			bad++;
			words += n;
			usleep(20000);
			late += !wrong((uint32_t *)dst, size, i); /* 기다리니 맞으면 늦게 보인 것이다 */
		}
	}
	snprintf(what, sizeof(what), "copy-type%u-%zuKB", type, size / 1024);
	result(what, !bad, "%u 번 가운데 틀림 %u (늦게 보임 %u, 낱말 %u)", rounds, bad, late, words);
	g->DestroyBuffer(g->dev, from, NULL);
	g->DestroyBuffer(g->dev, to, NULL);
	g->FreeMemory(g->dev, a, NULL);
	g->FreeMemory(g->dev, b, NULL);
}

/* 게스트의 Mesa 는 울타리를 메모리의 낱말 하나로 보고 기다린다(feedback). GPU 가 쓴 낱말이 울타리 없이도 곧 보이는지 */
static void polled(struct gpu *g, uint8_t *win, uint32_t type)
{
	volatile uint32_t *at = (uint32_t *)(win + 40 * MB);
	VkDeviceMemory mem;
	VkBuffer buffer = host_buffer(g, (void *)at, 4096, type, &mem);
	double worst = 0;
	uint32_t never = 0;
	char what[32];

	for (uint32_t i = 1; i <= 300; i++) {
		begin(g);
		g->CmdFillBuffer(g->cmd, buffer, 0, 4, i);
		barrier(g, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_HOST_BIT, VK_ACCESS_HOST_READ_BIT);
		submit(g);
		double done = 0;
		while (*at != i && !never) {
			if (!done && g->GetFenceStatus(g->dev, g->fence) == VK_SUCCESS)
				done = now_us();
			if (done && now_us() - done > 1e6)
				never++;
		}
		if (done && now_us() - done > worst)
			worst = now_us() - done;
		wait_gpu(g);
	}
	snprintf(what, sizeof(what), "poll-type%u", type);
	result(what, !never, "울타리보다 늦게 보인 가장 긴 시간 %.0fus%s", worst, never ? ", 끝내 안 보임" : "");
	g->DestroyBuffer(g->dev, buffer, NULL);
	g->FreeMemory(g->dev, mem, NULL);
}

/* 들인 메모리에 만든 그림: 버퍼 → 그림 → 버퍼. 드라이버가 제 꼴로 놓고 눌러 담는 그림도 이 메모리에서 되는지 */
static void image_in_host(struct gpu *g, uint8_t *win, uint32_t type)
{
	const uint32_t w = 1280, h = 720, bytes = w * h * 4;
	const VkImageCreateInfo info = {
		.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, .imageType = VK_IMAGE_TYPE_2D, .format = VK_FORMAT_B8G8R8A8_UNORM,
		.extent = { w, h, 1 }, .mipLevels = 1, .arrayLayers = 1, .samples = VK_SAMPLE_COUNT_1_BIT, .tiling = VK_IMAGE_TILING_OPTIMAL,
		.usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT |
			 VK_IMAGE_USAGE_TRANSFER_DST_BIT,
	};
	const VkBufferImageCopy region = { .imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, .imageExtent = { w, h, 1 } };
	VkDeviceMemory a, b, m;
	VkBuffer from = host_buffer(g, win, 4 * MB, type, &a), to = host_buffer(g, win + 8 * MB, 4 * MB, type, &b);
	VkMemoryRequirements req;
	VkImage image;
	uint32_t bad = 0;
	char what[32];

	VK(g->CreateImage(g->dev, &info, NULL, &image));
	g->GetImageMemoryRequirements(g->dev, image, &req);
	if (req.size > 16 * MB)
		die("image size", (int)(req.size >> 20));
	VK(import_host(g, win + 20 * MB + 4096, 16 * MB, type, &m));
	VK(g->BindImageMemory(g->dev, image, m, 0));
	for (uint32_t i = 0; i < 20; i++) {
		fill((uint32_t *)win, bytes, 1000 + i);
		begin(g);
		image_barrier(g, image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, SAME, SAME);
		g->CmdCopyBufferToImage(g->cmd, from, image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &region);
		image_barrier(g, image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, SAME, SAME);
		g->CmdCopyImageToBuffer(g->cmd, image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to, 1, &region);
		barrier(g, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_HOST_BIT, VK_ACCESS_HOST_READ_BIT);
		submit(g);
		wait_gpu(g);
		bad += wrong((uint32_t *)(win + 8 * MB), bytes, 1000 + i) > 0;
	}
	snprintf(what, sizeof(what), "image-type%u", type);
	result(what, !bad, "20 번 가운데 틀림 %u, 그림 %llu 바이트, 정렬 %llu", bad, (unsigned long long)req.size,
	       (unsigned long long)req.alignment);
	g->DestroyImage(g->dev, image, NULL);
	g->DestroyBuffer(g->dev, from, NULL);
	g->DestroyBuffer(g->dev, to, NULL);
	g->FreeMemory(g->dev, a, NULL);
	g->FreeMemory(g->dev, b, NULL);
	g->FreeMemory(g->dev, m, NULL);
}

static void test_host(struct gpu *g)
{
	uint8_t *win = window(64 * MB);
	const uint32_t types = host_types(g, win);

	result("types", types != 0, "0x%x", types);
	/* 게스트의 CPU 가 못 보는 자원은 이런 종류로만 들인다 (virglrenderer 패치 0008) */
	uint32_t hidden = 0;
	for (uint32_t t = 0; t < g->mem.memoryTypeCount; t++)
		if (types & 1u << t && !(g->mem.memoryTypes[t].propertyFlags & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT))
			hidden |= 1u << t;
	result("hidden-types", hidden != 0, "0x%x", hidden);
	for (uint32_t t = 0; t < g->mem.memoryTypeCount; t++) {
		if (!(types & 1u << t))
			continue;
		copies(g, win, t, 4096, 300);
		copies(g, win, t, 64 * 1024, 300);
		copies(g, win, t, 4 * MB, 60);
		polled(g, win, t);
		image_in_host(g, win, t);
	}
}

/* ---- submit: 드라이버가 부르는 ioctl 을 가로채 센다. 삼성의 드라이버는 소스가 없어 무엇을 목록에 넣는지 이렇게만 안다 ---- */

struct bo_entry { uint32_t handle, priority; };
struct bo_list { uint32_t op, handle, count, entry_size; uint64_t entries; };
struct bo_lists { uint32_t id, count, user; };

static struct {
	uint32_t user[64], users;      /* userptr 로 만든 버퍼의 번호 */
	struct bo_lists lists[256];    /* 미리 만들어 둔 목록 */
	uint32_t submits, calls, bos, user_bos;
	uint8_t order[16]; /* 마지막으로 비운 뒤 부른 차례 */
	uint32_t ordered;
	double submit_us;
} seen;

static uint32_t users_in(const struct bo_entry *e, uint32_t count)
{
	uint32_t n = 0;

	for (uint32_t i = 0; i < count; i++)
		for (uint32_t k = 0; k < seen.users; k++)
			if (e[i].handle == seen.user[k]) {
				n++; /* 지운 번호는 다시 쓰여 여러 번 적혀 있을 수 있다 */
				break;
			}
	return n;
}

/* amdgpu 의 번호: 0x43 목록, 0x44 제출, 0x51 userptr. 시험은 한 스레드지만 드라이버의 스레드도 부를 수 있어 세는 것만 한다 */
static int seen_ioctl(int fd, unsigned long request, ...)
{
	const uint32_t nr = _IOC_TYPE(request) == 'd' ? _IOC_NR(request) : 0;
	struct bo_list list = { 0 };
	va_list ap;
	void *arg;

	va_start(ap, request);
	arg = va_arg(ap, void *);
	va_end(ap);
	if (nr == 0x43)
		list = *(struct bo_list *)arg;
	if (nr == 0x44) {
		const struct { uint32_t ctx, list, chunks, flags; uint64_t array; } *cs = arg;
		const uint64_t *chunk = (const uint64_t *)(uintptr_t)cs->array;

		seen.bos = seen.user_bos = 0;
		for (uint32_t i = 0; cs->list && i < 256; i++)
			if (seen.lists[i].id == cs->list) {
				seen.bos = seen.lists[i].count;
				seen.user_bos = seen.lists[i].user;
			}
		for (uint32_t i = 0; i < cs->chunks; i++) {
			const struct { uint32_t id, words; uint64_t data; } *c = (const void *)(uintptr_t)chunk[i];
			const struct bo_list *l = (const void *)(uintptr_t)c->data;

			if (c->id != 6)
				continue;
			seen.bos = l->count;
			seen.user_bos = users_in((const void *)(uintptr_t)l->entries, l->count);
		}
	}
	const double start = now_us();
	const int r = ioctl(fd, request, arg);
	const int e = errno;

	if (nr)
		seen.calls++;
	if (nr && seen.ordered < 16)
		seen.order[seen.ordered++] = (uint8_t)nr;
	if (nr == 0x44) {
		seen.submits++;
		seen.submit_us += now_us() - start;
	} else if (nr == 0x51 && !r && seen.users < 64)
		seen.user[seen.users++] = ((uint32_t *)arg)[5];
	else if (nr == 0x43 && !r && list.op != 1) {
		const uint32_t id = list.op ? list.handle : *(uint32_t *)arg;

		for (uint32_t i = 0; i < 256; i++)
			if (!seen.lists[i].id || seen.lists[i].id == id) {
				seen.lists[i] = (struct bo_lists){ id, list.count, users_in((const void *)(uintptr_t)list.entries, list.count) };
				break;
			}
	} else if (nr == 0x43 && !r)
		for (uint32_t i = 0; i < 256; i++)
			if (seen.lists[i].id == list.handle)
				seen.lists[i].id = 0xffffffff; /* 지운 자리: 번호가 다시 쓰이면 새 줄에 적는다 */
	errno = e;
	return r;
}

#ifdef __aarch64__
static uintptr_t table(const struct dl_phdr_info *lib, uintptr_t at) { return at < lib->dlpi_addr ? at + lib->dlpi_addr : at; }

static void hook_table(const struct dl_phdr_info *lib, const ElfW(Rela) *rela, size_t bytes, const ElfW(Sym) *symbols, const char *names,
		       uint32_t *hooked)
{
	for (size_t i = 0; rela && i < bytes / sizeof(*rela); i++) {
		const uint32_t type = ELF64_R_TYPE(rela[i].r_info);

		if ((type != R_AARCH64_JUMP_SLOT && type != R_AARCH64_GLOB_DAT) ||
		    strcmp(names + symbols[ELF64_R_SYM(rela[i].r_info)].st_name, "ioctl"))
			continue;
		const uintptr_t slot = lib->dlpi_addr + rela[i].r_offset, page = (uintptr_t)getpagesize();

		if (!mprotect((void *)(slot & ~(page - 1)), page, PROT_READ | PROT_WRITE)) {
			*(uintptr_t *)slot = (uintptr_t)seen_ioctl;
			++*hooked;
		}
	}
}

static int hook_library(struct dl_phdr_info *lib, size_t size, void *data)
{
	const ElfW(Dyn) *d = NULL;
	const ElfW(Rela) *plt = NULL, *rela = NULL;
	const ElfW(Sym) *symbols = NULL;
	const char *names = NULL;
	size_t plt_bytes = 0, rela_bytes = 0;

	(void)size;
	/* 이 프로그램의 것은 그대로 둔다: 가로챈 쪽이 진짜를 불러야 한다 */
	for (int i = 0; i < lib->dlpi_phnum; i++) {
		const uintptr_t from = lib->dlpi_addr + lib->dlpi_phdr[i].p_vaddr;

		if (lib->dlpi_phdr[i].p_type == PT_LOAD && (uintptr_t)seen_ioctl - from < lib->dlpi_phdr[i].p_memsz)
			return 0;
		if (lib->dlpi_phdr[i].p_type == PT_DYNAMIC)
			d = (const ElfW(Dyn) *)from;
	}
	for (; d && d->d_tag != DT_NULL; d++) {
		const uintptr_t at = table(lib, d->d_un.d_ptr);

		if (d->d_tag == DT_JMPREL)
			plt = (const ElfW(Rela) *)at;
		else if (d->d_tag == DT_PLTRELSZ)
			plt_bytes = d->d_un.d_val;
		else if (d->d_tag == DT_RELA)
			rela = (const ElfW(Rela) *)at;
		else if (d->d_tag == DT_RELASZ)
			rela_bytes = d->d_un.d_val;
		else if (d->d_tag == DT_SYMTAB)
			symbols = (const ElfW(Sym) *)at;
		else if (d->d_tag == DT_STRTAB)
			names = (const char *)at;
	}
	if (symbols && names) {
		hook_table(lib, plt, plt_bytes, symbols, names, data);
		hook_table(lib, rela, rela_bytes, symbols, names, data);
	}
	return 0;
}
#endif

static int by_time(const void *a, const void *b) { return *(const double *)a < *(const double *)b ? -1 : 1; }

/* 4KB 만 채우는 일을 200 번. 일의 크기가 같으므로 달라지는 것은 버퍼를 다루는 값뿐이다 */
static void submits(struct gpu *g, const char *what, VkBuffer buffer)
{
	enum { ROUNDS = 200 };
	static double took[ROUNDS];
	const uint32_t count = seen.submits, calls = seen.calls;
	const double in_kernel = seen.submit_us;

	for (uint32_t i = 0; i < ROUNDS; i++) {
		begin(g);
		g->CmdFillBuffer(g->cmd, buffer, 0, 4096, i);
		const double start = now_us();

		submit(g);
		took[i] = now_us() - start;
		wait_gpu(g);
	}
	qsort(took, ROUNDS, sizeof(took[0]), by_time);
	const uint32_t n = seen.submits - count;

	result(what, true, "제출 중앙값 %.0fus p99 %.0fus, 커널 안 평균 %.0fus, 제출 ioctl %u 번(모든 ioctl %u), 목록 %u 개 가운데 userptr %u",
	       took[ROUNDS / 2], took[ROUNDS * 99 / 100], n ? (seen.submit_us - in_kernel) / n : 0.0, n, seen.calls - calls, seen.bos, seen.user_bos);
}

static void test_submit(struct gpu *g)
{
	static const uint32_t sizes[] = { 1, 4, 16, 64 };
	const VkBufferCreateInfo info = { .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, .size = 64 * MB, .usage = VK_BUFFER_USAGE_TRANSFER_DST_BIT };
	uint8_t *win = window(64 * MB);
	uint32_t hooked = 0, type = 0;
	VkMemoryRequirements req;
	VkDeviceMemory mem;
	VkBuffer own;
	char what[32];

#ifdef __aarch64__
	dl_iterate_phdr(hook_library, &hooked);
#endif
	result("hooked", true, "%u 곳", hooked);
	VK(g->CreateBuffer(g->dev, &info, NULL, &own));
	g->GetBufferMemoryRequirements(g->dev, own, &req);
	while (!(req.memoryTypeBits & 1u << type))
		type++;
	const VkMemoryAllocateInfo alloc = { .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = req.size, .memoryTypeIndex = type };

	VK(g->AllocateMemory(g->dev, &alloc, NULL, &mem));
	VK(g->BindBufferMemory(g->dev, own, mem, 0));
	submits(g, "own-64MB", own);
	const uint32_t types = host_types(g, win);

	for (type = 0; !(types & 1u << type);)
		type++;
	for (uint32_t i = 0; i < sizeof(sizes) / sizeof(sizes[0]); i++) {
		VkDeviceMemory m;
		VkBuffer b = host_buffer(g, win, (VkDeviceSize)sizes[i] * MB, type, &m);

		snprintf(what, sizeof(what), "host-%uMB", sizes[i]);
		submits(g, what, b);
		if (sizes[i] == 64)
			submits(g, "host-64MB-unused", own); /* 들여만 두고 이 일에는 쓰지 않는다 */
		g->DestroyBuffer(g->dev, b, NULL);
		g->FreeMemory(g->dev, m, NULL);
	}
	g->DestroyBuffer(g->dev, own, NULL);
	g->FreeMemory(g->dev, mem, NULL);
}

/*
 * GPU 가 일하는 사이에 들인 메모리를 놓는다. 그 일이 쓰는 메모리를 놓으면 GPU 가 멎을 수 있어, 쓰지 않는 것을 놓는다: 드라이버는 무엇이
 * 쓰이는지 모르므로(Vulkan 이 프로그램에게 맡긴 일이다) 기다리는 드라이버라면 이때도 기다린다.
 */
static void test_free(struct gpu *g)
{
	enum { ROUNDS = 10, FILLS = 10 };
	uint8_t *win = window(16 * MB);
	uint32_t hooked = 0, type = 0, busy = 0;
	double took = 0, work = 0;
	VkDeviceMemory mem;
	char calls[16 * 5 + 1] = "";

#ifdef __aarch64__
	dl_iterate_phdr(hook_library, &hooked);
#endif
	while (!(host_types(g, win) & 1u << type))
		type++;
	VkBuffer target = host_buffer(g, window(64 * MB), 64 * MB, type, &mem);

	for (uint32_t i = 0; i < ROUNDS; i++) {
		VkDeviceMemory m;
		VkBuffer b = host_buffer(g, win, 16 * MB, type, &m);

		begin(g);
		for (uint32_t k = 0; k < FILLS; k++) {
			g->CmdFillBuffer(g->cmd, target, 0, 64 * MB, k);
			barrier(g, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
				VK_ACCESS_TRANSFER_WRITE_BIT);
		}
		submit(g);
		const double start = now_us();

		seen.ordered = 0;
		g->DestroyBuffer(g->dev, b, NULL);
		g->FreeMemory(g->dev, m, NULL);
		took += now_us() - start;
		busy += g->GetFenceStatus(g->dev, g->fence) == VK_NOT_READY;
		if (!i)
			for (uint32_t k = 0; k < seen.ordered; k++)
				snprintf(calls + strlen(calls), 6, "0x%x ", seen.order[k]);
		wait_gpu(g);
		work += now_us() - start;
	}
	result("while-busy", true, "놓는 데 평균 %.0fus, 그 일은 %.0fus, 놓은 뒤에도 GPU 가 일하던 것 %u/%u, 놓는 동안의 ioctl %s(가로챈 곳 %u)",
	       took / ROUNDS, work / ROUNDS, busy, (unsigned)ROUNDS, calls, hooked);
	g->DestroyBuffer(g->dev, target, NULL);
	g->FreeMemory(g->dev, mem, NULL);
}

/* 게스트가 영상과 화면에 쓰는 그림: 한 줄씩, 자리와 줄 길이를 게스트가 정한다 */
static void test_linear(struct gpu *g)
{
	static const struct { VkFormat format; uint32_t w, h, bpp, pitch, offset; } ways[] = {
		{ VK_FORMAT_B8G8R8A8_UNORM, 1920, 1080, 4, 7680, 0 }, { VK_FORMAT_B8G8R8A8_UNORM, 1920, 1080, 4, 7680, 65536 },
		{ VK_FORMAT_B8G8R8A8_UNORM, 1366, 768, 4, 5632, 4096 }, { VK_FORMAT_B8G8R8A8_UNORM, 1366, 768, 4, 5504, 0 },
		{ VK_FORMAT_R8_UNORM, 1920, 1080, 1, 2048, 0 }, { VK_FORMAT_R8G8_UNORM, 960, 540, 2, 2048, 2211840 },
		{ VK_FORMAT_R8_UNORM, 1920, 1080, 1, 1920, 0 },
	};
	uint8_t *win = window(64 * MB);
	const uint32_t types = host_types(g, win), type = (uint32_t)__builtin_ctz(types);
	VkDeviceMemory out_mem;
	VkBuffer out = host_buffer(g, win + 40 * MB, 16 * MB, type, &out_mem);

	for (uint32_t i = 0; i < sizeof(ways) / sizeof(*ways); i++) {
		const VkSubresourceLayout plane = { .offset = ways[i].offset, .rowPitch = ways[i].pitch };
		const VkImageDrmFormatModifierExplicitCreateInfoEXT modifier = {
			.sType = VK_STRUCTURE_TYPE_IMAGE_DRM_FORMAT_MODIFIER_EXPLICIT_CREATE_INFO_EXT, .drmFormatModifierPlaneCount = 1,
			.pPlaneLayouts = &plane,
		};
		const VkExternalMemoryImageCreateInfo external = {
			.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO, .pNext = &modifier, .handleTypes = DMABUF_HANDLE,
		};
		const VkImageCreateInfo info = {
			.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, .pNext = &external, .imageType = VK_IMAGE_TYPE_2D, .format = ways[i].format,
			.extent = { ways[i].w, ways[i].h, 1 }, .mipLevels = 1, .arrayLayers = 1, .samples = VK_SAMPLE_COUNT_1_BIT,
			.tiling = VK_IMAGE_TILING_DRM_FORMAT_MODIFIER_EXT,
			.usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT,
		};
		const VkBufferImageCopy region = {
			.imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, .imageExtent = { ways[i].w, ways[i].h, 1 },
		};
		const VkImageSubresource sub = { .aspectMask = VK_IMAGE_ASPECT_MEMORY_PLANE_0_BIT_EXT };
		VkSubresourceLayout got = { 0 };
		VkDeviceMemory mem;
		VkImage image;
		char what[64];

		snprintf(what, sizeof(what), "%ux%u-bpp%u-pitch%u-offset%u", ways[i].w, ways[i].h, ways[i].bpp, ways[i].pitch, ways[i].offset);
		const VkResult ret = g->CreateImage(g->dev, &info, NULL, &image);
		if (ret != VK_SUCCESS) {
			result(what, false, "그림 만들기 %d", ret);
			continue;
		}
		g->GetImageSubresourceLayout(g->dev, image, &sub, &got);
		fill((uint32_t *)win, 32 * MB, 7 + i);
		VK(import_host(g, win, 32 * MB, type, &mem));
		VK(g->BindImageMemory(g->dev, image, mem, 0));
		begin(g);
		image_barrier(g, image, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_QUEUE_FAMILY_FOREIGN_EXT, 0);
		g->CmdCopyImageToBuffer(g->cmd, image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, out, 1, &region);
		barrier(g, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_HOST_BIT, VK_ACCESS_HOST_READ_BIT);
		submit(g);
		wait_gpu(g);
		uint32_t rows = 0;
		const size_t row = (size_t)ways[i].w * ways[i].bpp;
		for (uint32_t y = 0; y < ways[i].h; y++)
			rows += memcmp(win + 40 * MB + y * row, win + ways[i].offset + (size_t)y * ways[i].pitch, row) != 0;
		result(what, !rows && got.offset == ways[i].offset && got.rowPitch == ways[i].pitch, "틀린 줄 %u, 되물은 자리 %llu, 줄 길이 %llu", rows,
		       (unsigned long long)got.offset, (unsigned long long)got.rowPitch);
		g->DestroyImage(g->dev, image, NULL);
		g->FreeMemory(g->dev, mem, NULL);
	}
}

/* 그려서 만든 그림의 색. 드라이버가 눌러 담기 좋은 넓은 면과 작은 네모를 섞는다 */
static uint32_t painted(uint32_t x, uint32_t y, uint32_t seed)
{
	for (uint32_t i = 8; i--;)
		if (x >= i * 97 + seed && x < i * 97 + seed + 61 + i * 7 && y >= i * 53 && y < i * 53 + 37 + i * 11)
			return 0xff000000u | (i * 30 + 15) << 16 | (255 - i * 20) << 8 | (seed * 5 + i);
	return 0xff204060u;
}

static VkClearValue color_of(uint32_t bgra)
{
	return (VkClearValue){ .color.float32 = { (bgra >> 16 & 255) / 255.0f, (bgra >> 8 & 255) / 255.0f, (bgra & 255) / 255.0f, 1 } };
}

static void paint(struct gpu *g, VkRenderPass pass, VkFramebuffer fb, uint32_t w, uint32_t h, uint32_t seed)
{
	const VkClearValue clear = color_of(0xff204060u);
	const VkRenderPassBeginInfo info = {
		.sType = VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO, .renderPass = pass, .framebuffer = fb, .renderArea = { { 0, 0 }, { w, h } },
		.clearValueCount = 1, .pClearValues = &clear,
	};

	g->CmdBeginRenderPass(g->cmd, &info, VK_SUBPASS_CONTENTS_INLINE);
	for (uint32_t i = 0; i < 8; i++) {
		const VkClearAttachment color = {
			.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT,
			.clearValue = color_of(0xff000000u | (i * 30 + 15) << 16 | (255 - i * 20) << 8 | (seed * 5 + i)),
		};
		const VkClearRect rect = { .rect = { { (int)(i * 97 + seed), (int)(i * 53) }, { 61 + i * 7, 37 + i * 11 } }, .layerCount = 1 };

		g->CmdClearAttachments(g->cmd, 1, &color, 1, &rect);
	}
	g->CmdEndRenderPass(g->cmd);
}

/* 게스트의 프로그램과 KWin 이 하는 대로: 한쪽이 수정자를 골라 그림을 만들고, 다른 장치가 면의 자리를 받아 같은 메모리를 들인다 */
static void modifier_size(struct gpu *w, struct gpu *r, uint8_t *win, uint32_t width, uint32_t height, uint32_t frames)
{
	const uint32_t bytes = width * height * 4;
	const uint32_t type = (uint32_t)__builtin_ctz(host_types(w, win));
	VkDrmFormatModifierPropertiesEXT mods[64];
	VkDrmFormatModifierPropertiesListEXT list = {
		.sType = VK_STRUCTURE_TYPE_DRM_FORMAT_MODIFIER_PROPERTIES_LIST_EXT, .drmFormatModifierCount = 64, .pDrmFormatModifierProperties = mods,
	};
	VkFormatProperties2 props = { .sType = VK_STRUCTURE_TYPE_FORMAT_PROPERTIES_2, .pNext = &list };
	const VkAttachmentDescription attachment = {
		.format = VK_FORMAT_B8G8R8A8_UNORM, .samples = VK_SAMPLE_COUNT_1_BIT, .loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR,
		.storeOp = VK_ATTACHMENT_STORE_OP_STORE, .initialLayout = VK_IMAGE_LAYOUT_UNDEFINED,
		.finalLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
	};
	const VkAttachmentReference ref = { .layout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL };
	const VkSubpassDescription subpass = { .colorAttachmentCount = 1, .pColorAttachments = &ref };
	const VkRenderPassCreateInfo pass_info = {
		.sType = VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO, .attachmentCount = 1, .pAttachments = &attachment, .subpassCount = 1, .pSubpasses = &subpass,
	};
	const VkBufferImageCopy region = { .imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, .imageExtent = { width, height, 1 } };
	VkRenderPass pass;
	VkDeviceMemory a, b;
	VkBuffer from = host_buffer(w, win, 56 * MB, type, &a), to = host_buffer(r, win + 56 * MB, 56 * MB, type, &b);

	VK(w->CreateRenderPass(w->dev, &pass_info, NULL, &pass));
	w->GetPhysicalDeviceFormatProperties2(w->phys, VK_FORMAT_B8G8R8A8_UNORM, &props);
	for (uint32_t m = 0; m < list.drmFormatModifierCount; m++) {
		const uint32_t planes = mods[m].drmFormatModifierPlaneCount;
		const VkImageDrmFormatModifierListCreateInfoEXT choose = {
			.sType = VK_STRUCTURE_TYPE_IMAGE_DRM_FORMAT_MODIFIER_LIST_CREATE_INFO_EXT, .drmFormatModifierCount = 1,
			.pDrmFormatModifiers = &mods[m].drmFormatModifier,
		};
		VkSubresourceLayout layouts[4] = { 0 };
		const VkImageDrmFormatModifierExplicitCreateInfoEXT given = {
			.sType = VK_STRUCTURE_TYPE_IMAGE_DRM_FORMAT_MODIFIER_EXPLICIT_CREATE_INFO_EXT, .drmFormatModifier = mods[m].drmFormatModifier,
			.drmFormatModifierPlaneCount = planes, .pPlaneLayouts = layouts,
		};
		VkExternalMemoryImageCreateInfo external = {
			.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO, .pNext = &choose, .handleTypes = DMABUF_HANDLE,
		};
		const VkImageCreateInfo info = {
			.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, .pNext = &external, .imageType = VK_IMAGE_TYPE_2D, .format = VK_FORMAT_B8G8R8A8_UNORM,
			.extent = { width, height, 1 }, .mipLevels = 1, .arrayLayers = 1, .samples = VK_SAMPLE_COUNT_1_BIT,
			.tiling = VK_IMAGE_TILING_DRM_FORMAT_MODIFIER_EXT,
			.usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT |
				 VK_IMAGE_USAGE_TRANSFER_DST_BIT,
		};
		VkMemoryRequirements req;
		VkDeviceMemory wm, rm;
		VkImage wi, ri;
		VkImageView view;
		VkFramebuffer fb;
		uint32_t drawn = 0, copied = 0;
		char what[48];

		snprintf(what, sizeof(what), "%ux%u-0x%llx", width, height, (unsigned long long)mods[m].drmFormatModifier);
		/* zink 은 만들 때는 이 한도를 보지 않고, 들일 때는 한도를 넘으면 LINEAR 로 바꿔 불러 실패한다 */
		const VkPhysicalDeviceImageDrmFormatModifierInfoEXT ask_modifier = {
			.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_IMAGE_DRM_FORMAT_MODIFIER_INFO_EXT, .drmFormatModifier = mods[m].drmFormatModifier,
		};
		const VkPhysicalDeviceImageFormatInfo2 ask = {
			.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_IMAGE_FORMAT_INFO_2, .pNext = &ask_modifier, .format = info.format,
			.type = info.imageType, .tiling = info.tiling, .usage = info.usage,
		};
		VkImageFormatProperties2 most = { .sType = VK_STRUCTURE_TYPE_IMAGE_FORMAT_PROPERTIES_2 };
		const VkResult allowed = r->GetPhysicalDeviceImageFormatProperties2(r->phys, &ask, &most);
		const VkExtent3D limit = most.imageFormatProperties.maxExtent;
		if (allowed != VK_SUCCESS || limit.width < width || limit.height < height) {
			result(what, false, "드라이버가 못 들인다고 답함: %d, 한도 %ux%u", allowed, limit.width, limit.height);
			continue;
		}
		VkResult ret = w->CreateImage(w->dev, &info, NULL, &wi);
		if (ret != VK_SUCCESS) {
			result(what, false, "쓰는 그림 만들기 %d", ret);
			continue;
		}
		w->GetImageMemoryRequirements(w->dev, wi, &req);
		for (uint32_t i = 0; i < planes && i < 4; i++) {
			const VkImageSubresource sub = { .aspectMask = VK_IMAGE_ASPECT_MEMORY_PLANE_0_BIT_EXT << i };

			w->GetImageSubresourceLayout(w->dev, wi, &sub, &layouts[i]);
			layouts[i].size = 0; /* 약속이 0 이라야 한다고 한다 */
		}
		external.pNext = &given;
		ret = r->CreateImage(r->dev, &info, NULL, &ri);
		if (ret != VK_SUCCESS || req.size > 64 * MB) {
			result(what, false, "읽는 그림 만들기 %d, %llu 바이트", ret, (unsigned long long)req.size);
			continue;
		}
		VK(import_host(w, win + 112 * MB + 4096, 64 * MB, type, &wm));
		VK(import_host(r, win + 112 * MB + 4096, 64 * MB, type, &rm));
		VK(w->BindImageMemory(w->dev, wi, wm, 0));
		VK(r->BindImageMemory(r->dev, ri, rm, 0));
		const VkImageViewCreateInfo view_info = {
			.sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO, .image = wi, .viewType = VK_IMAGE_VIEW_TYPE_2D, .format = VK_FORMAT_B8G8R8A8_UNORM,
			.subresourceRange = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 },
		};
		VK(w->CreateImageView(w->dev, &view_info, NULL, &view));
		const VkFramebufferCreateInfo fb_info = {
			.sType = VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO, .renderPass = pass, .attachmentCount = 1, .pAttachments = &view,
			.width = width, .height = height, .layers = 1,
		};
		VK(w->CreateFramebuffer(w->dev, &fb_info, NULL, &fb));
		for (uint32_t i = 0; i < frames; i++) {
			const bool draw = i % 2 == 0; /* 그리기와 베끼기를 번갈아: 앞 장이 눌러 담긴 채 남지 않는지도 본다 */

			begin(w);
			if (draw) {
				paint(w, pass, fb, width, height, i);
				image_barrier(w, wi, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_IMAGE_LAYOUT_GENERAL, 0, VK_QUEUE_FAMILY_FOREIGN_EXT);
			} else {
				fill((uint32_t *)win, bytes, 500 + i);
				image_barrier(w, wi, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, SAME, SAME);
				w->CmdCopyBufferToImage(w->cmd, from, wi, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &region);
				image_barrier(w, wi, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_GENERAL, 0, VK_QUEUE_FAMILY_FOREIGN_EXT);
			}
			submit(w);
			wait_gpu(w);
			begin(r);
			image_barrier(r, ri, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_QUEUE_FAMILY_FOREIGN_EXT, 0);
			r->CmdCopyImageToBuffer(r->cmd, ri, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to, 1, &region);
			barrier(r, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_HOST_BIT, VK_ACCESS_HOST_READ_BIT);
			submit(r);
			wait_gpu(r);
			const uint32_t *got = (const uint32_t *)(win + 56 * MB);
			if (!draw) {
				copied += wrong(got, bytes, 500 + i) != 0;
				continue;
			}
			uint32_t n = 0;
			for (uint32_t y = 0; y < height; y++)
				for (uint32_t x = 0; x < width; x++)
					n += got[y * width + x] != painted(x, y, i);
			drawn += n != 0;
		}
		result(what, !drawn && !copied, "면 %u, %llu 바이트: 그린 %u 장 가운데 틀림 %u, 베낀 %u 장 가운데 틀림 %u", planes,
		       (unsigned long long)req.size, frames / 2, drawn, frames / 2, copied);
		w->DeviceWaitIdle(w->dev);
		r->DeviceWaitIdle(r->dev);
		w->DestroyImage(w->dev, wi, NULL);
		r->DestroyImage(r->dev, ri, NULL);
		w->FreeMemory(w->dev, wm, NULL);
		r->FreeMemory(r->dev, rm, NULL);
	}
	w->DestroyBuffer(w->dev, from, NULL);
	r->DestroyBuffer(r->dev, to, NULL);
	w->FreeMemory(w->dev, a, NULL);
	r->FreeMemory(r->dev, b, NULL);
}

/* 2560 은 AMD 의 화면 장치가 압축된 그림에 두는 한도다 (patches/0004). 그 앞뒤와 4K, 그보다 큰 것을 본다 */
static void test_modifier(struct gpu *w, struct gpu *r)
{
	static const struct { uint32_t w, h, frames; } sizes[] = {
		{ 1100, 700, 20 }, { 2560, 1440, 6 }, { 2562, 1440, 6 }, { 2620, 1500, 6 }, { 1440, 2562, 6 }, { 3840, 2160, 6 },
		{ 5265, 2430, 6 }, /* 4K 보다 큰 것 하나 */
	};
	uint8_t *win = window(192 * MB);

	for (uint32_t i = 0; i < sizeof(sizes) / sizeof(*sizes); i++)
		modifier_size(w, r, win, sizes[i].w, sizes[i].h, sizes[i].frames);
}

#ifdef __ANDROID__
static VkImage ahb_image(struct gpu *g, AHardwareBuffer *ahb, uint32_t w, uint32_t h)
{
	VkAndroidHardwareBufferPropertiesANDROID props = { .sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID };
	const VkExternalMemoryImageCreateInfo external = {
		.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO,
		.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID,
	};
	const VkImageCreateInfo info = { /* display.c 의 create_image 와 같다 */
		.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, .pNext = &external, .imageType = VK_IMAGE_TYPE_2D, .format = VK_FORMAT_R8G8B8A8_UNORM,
		.extent = { w, h, 1 }, .mipLevels = 1, .arrayLayers = 1, .samples = VK_SAMPLE_COUNT_1_BIT, .tiling = VK_IMAGE_TILING_OPTIMAL,
		.usage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT,
	};
	VkImage image;
	VkDeviceMemory mem;

	VK(g->AhbProps(g->dev, ahb, &props));
	VK(g->CreateImage(g->dev, &info, NULL, &image));
	const VkImportAndroidHardwareBufferInfoANDROID import = {
		.sType = VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID, .buffer = ahb,
	};
	const VkMemoryDedicatedAllocateInfo dedicated = {
		.sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO, .pNext = &import, .image = image,
	};
	const VkMemoryAllocateInfo alloc = {
		.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .pNext = &dedicated, .allocationSize = props.allocationSize,
		.memoryTypeIndex = (uint32_t)__builtin_ctz(props.memoryTypeBits),
	};
	VK(g->AllocateMemory(g->dev, &alloc, NULL, &mem));
	VK(g->BindImageMemory(g->dev, image, mem, 0));
	return image;
}

static int by_value(const void *a, const void *b) { return *(const double *)a < *(const double *)b ? -1 : 1; }

static void test_ahb(struct gpu *w, struct gpu *r)
{
	static const uint32_t sizes[][2] = { { 1280, 720 }, { 1920, 1080 }, { 2340, 1080 }, { 2560, 1440 }, { 3840, 2160 } };
	uint8_t *win = window(80 * MB);
	VkDeviceMemory a, b;
	VkBuffer from = host_buffer(w, win, 40 * MB, (uint32_t)__builtin_ctz(host_types(w, win)), &a);
	VkBuffer to = host_buffer(r, win + 40 * MB, 40 * MB, (uint32_t)__builtin_ctz(host_types(r, win)), &b);

	for (uint32_t s = 0; s < 5; s++) {
		const uint32_t width = sizes[s][0], height = sizes[s][1], bytes = width * height * 4;
		const VkBufferImageCopy region = { .imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, .imageExtent = { width, height, 1 } };
		/* screen.cpp 가 화면에 내는 버퍼와 같은 용도 */
		const AHardwareBuffer_Desc desc = {
			.width = width, .height = height, .layers = 1, .format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM,
			.usage = AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT | AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY,
		};
		AHardwareBuffer *ahb;
		uint32_t bad = 0, words = 0;
		double took[20];
		char what[48];

		if (AHardwareBuffer_allocate(&desc, &ahb))
			die("AHardwareBuffer_allocate", (int)width);
		VkImage wi = ahb_image(w, ahb, width, height), ri = w == r ? wi : ahb_image(r, ahb, width, height);
		for (uint32_t i = 0; i < 20; i++) {
			uint64_t ticks[2] = { 0 };

			fill((uint32_t *)win, bytes, 100 * s + i);
			begin(w);
			w->CmdResetQueryPool(w->cmd, w->queries, 0, 2);
			w->CmdWriteTimestamp(w->cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, w->queries, 0);
			image_barrier(w, wi, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, SAME, SAME);
			w->CmdCopyBufferToImage(w->cmd, from, wi, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &region);
			image_barrier(w, wi, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_GENERAL, 0, VK_QUEUE_FAMILY_FOREIGN_EXT);
			w->CmdWriteTimestamp(w->cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, w->queries, 1);
			submit(w);
			wait_gpu(w);
			w->GetQueryPoolResults(w->dev, w->queries, 0, 2, sizeof(ticks), ticks, 8, VK_QUERY_RESULT_64_BIT);
			took[i] = (double)(ticks[1] - ticks[0]) * w->props.limits.timestampPeriod / 1000;

			begin(r);
			image_barrier(r, ri, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_QUEUE_FAMILY_FOREIGN_EXT, 0);
			r->CmdCopyImageToBuffer(r->cmd, ri, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to, 1, &region);
			barrier(r, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_HOST_BIT, VK_ACCESS_HOST_READ_BIT);
			submit(r);
			wait_gpu(r);
			const uint32_t n = wrong((uint32_t *)(win + 40 * MB), bytes, 100 * s + i);
			bad += n > 0;
			words += n / 20;
		}
		qsort(took, 20, sizeof(*took), by_value);
		snprintf(what, sizeof(what), "%s-to-%s-%ux%u", w->name, w == r ? w->name : r->name, width, height);
		result(what, !bad, "20 장 가운데 틀림 %u (장마다 틀린 점 %.1f%%), 복사 중앙값 %.0fus 최대 %.0fus", bad, 100.0 * words / (width * height),
		       took[10], took[19]);
		w->DeviceWaitIdle(w->dev);
		r->DeviceWaitIdle(r->dev);
		AHardwareBuffer_release(ahb);
	}
}
#endif

int main(int argc, char **argv)
{
	static struct gpu a, b;

	if (argc < 3)
		return fprintf(stderr, "gpu-probe info|host|linear|modifier|submit|free <드라이버> | ahb <쓰는 것> <읽는 것>\n"), 2;
	test = argv[1];
	open_gpu(&a, argv[2]);
	if (!strcmp(test, "info"))
		test_info(&a);
	else if (!strcmp(test, "host"))
		test_host(&a);
	else if (!strcmp(test, "submit"))
		test_submit(&a);
	else if (!strcmp(test, "free"))
		test_free(&a);
	else if (!strcmp(test, "linear"))
		test_linear(&a);
	else if (!strcmp(test, "modifier")) {
		open_gpu(&b, argv[2]);
		test_modifier(&a, &b);
	}
#ifdef __ANDROID__
	else if (!strcmp(test, "ahb") && argc > 3) {
		const bool same = !strcmp(argv[2], argv[3]);

		if (!same)
			open_gpu(&b, argv[3]);
		test_ahb(&a, same ? &a : &b);
	}
#endif
	else
		return 2;
	(void)b;
	printf("GP|%s|done|%s|틀림 %d\n", test, failures ? "FAIL" : "PASS", failures);
	fflush(stdout);
	/* 드라이버의 스레드가 남아 있는 채로 정리하다 죽는 것을 결과와 섞지 않는다 */
	_exit(failures != 0);
}
