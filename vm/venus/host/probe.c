/* SPDX-License-Identifier: MIT */
/*
 * 이 기기의 Vulkan 이 창(앱의 메모리)을 들일 수 있는지 먼저 본다. 안 되면 게스트가 붙기 전에 까닭을 말한다.
 *
 * 기기마다 다른 것을 VK| 줄로 한 번에 적는다. 폰을 쥔 시간이 짧아서, 뒤에서 무엇이 틀리든 이 줄들만 보고
 * 갈라 볼 수 있어야 한다. 여기서 재는 조합은 virglrenderer 가 게스트의 요청을 옮길 때 실제로 만드는 것들이다.
 */
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan_core.h>

#include "host.h"
#include "vkr_library.h"

#define HOST_HANDLE VK_EXTERNAL_MEMORY_HANDLE_TYPE_HOST_ALLOCATION_BIT_EXT
#define DMABUF_HANDLE VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT

struct probe {
	struct pv_host *host;
	PFN_vkGetInstanceProcAddr get_proc;
	VkInstance instance;
	VkPhysicalDevice phys;
	VkPhysicalDeviceMemoryProperties mem;
	bool has_host_import;
};

#define LOAD(p, name) PFN_##name name = (PFN_##name)(p)->get_proc((p)->instance, #name)

/* 없으면 무엇이 안 되는지까지 적는다 */
static const struct {
	const char *name, *used_for;
} wanted[] = {
	{ VK_EXT_EXTERNAL_MEMORY_HOST_EXTENSION_NAME, "창을 들이기: 없으면 시작하지 않음" },
	{ VK_KHR_EXTERNAL_MEMORY_FD_EXTENSION_NAME, "dmabuf 나누기" },
	{ VK_EXT_EXTERNAL_MEMORY_DMA_BUF_EXTENSION_NAME, "dmabuf 나누기" },
	{ VK_EXT_IMAGE_DRM_FORMAT_MODIFIER_EXTENSION_NAME, "dmabuf 그림(KWin)" },
	{ VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME, "dmabuf 그림(KWin)" },
	{ "VK_KHR_external_fence_fd", "sync_file 울타리" },
	{ "VK_KHR_external_semaphore_fd", "sync_file 세마포어" },
	{ "VK_KHR_timeline_semaphore", "Zink" },
	{ "VK_KHR_dynamic_rendering", "Zink" },
	{ "VK_KHR_imageless_framebuffer", "Zink" },
	{ "VK_EXT_robustness2", "Zink(nullDescriptor)" },
	{ "VK_EXT_custom_border_color", "Zink" },
	{ "VK_EXT_provoking_vertex", "Zink" },
	{ "VK_EXT_line_rasterization", "Zink" },
	{ "VK_EXT_transform_feedback", "Zink(GL 3.0)" },
	{ "VK_EXT_conditional_rendering", "Zink(GL 3.0)" },
	{ "VK_EXT_scalar_block_layout", "Zink" },
	{ "VK_EXT_vertex_attribute_divisor", "Zink(GL 3.3)" },
	{ "VK_EXT_depth_clip_enable", "Zink" },
};

static void check_extensions(struct probe *p)
{
	LOAD(p, vkEnumerateDeviceExtensionProperties);
	VkExtensionProperties *props;
	uint32_t count = 0, missing = 0;

	vkEnumerateDeviceExtensionProperties(p->phys, NULL, &count, NULL);
	props = calloc(count ? count : 1, sizeof(*props));
	if (!props)
		return;
	vkEnumerateDeviceExtensionProperties(p->phys, NULL, &count, props);
	for (uint32_t w = 0; w < sizeof(wanted) / sizeof(wanted[0]); w++) {
		bool found = false;

		for (uint32_t i = 0; i < count && !found; i++)
			found = !strcmp(props[i].extensionName, wanted[w].name);
		if (w == 0)
			p->has_host_import = found;
		if (!found) {
			missing++;
			pv_log(p->host, "VK|확장 없음 %s (%s)", wanted[w].name, wanted[w].used_for);
		}
	}
	pv_log(p->host, "VK|확장 %u개, 바라는 것 가운데 없는 것 %u개", count, missing);
	free(props);
}

static const char *type_flags(VkMemoryPropertyFlags f, char *buf, size_t size)
{
	snprintf(buf, size, "%s%s%s%s%s%s", f & 1 ? "DEVICE_LOCAL " : "", f & 2 ? "HOST_VISIBLE " : "",
		 f & 4 ? "COHERENT " : "", f & 8 ? "CACHED " : "", f & 0x10 ? "LAZY " : "",
		 f & 0x20 ? "PROTECTED " : "");
	return buf;
}

static void list_memory(struct probe *p)
{
	LOAD(p, vkGetPhysicalDeviceMemoryProperties);
	LOAD(p, vkGetPhysicalDeviceQueueFamilyProperties);
	VkQueueFamilyProperties families[8];
	uint32_t count = 8;
	char buf[96];

	vkGetPhysicalDeviceMemoryProperties(p->phys, &p->mem);
	p->host->heap = 0;
	for (uint32_t i = 0; i < p->mem.memoryHeapCount; i++) {
		pv_log(p->host, "VK|메모리 힙 %u: %llu MB", i, (unsigned long long)p->mem.memoryHeaps[i].size >> 20);
		if (p->mem.memoryHeaps[i].size > p->host->heap)
			p->host->heap = p->mem.memoryHeaps[i].size;
	}
	for (uint32_t i = 0; i < p->mem.memoryTypeCount; i++)
		pv_log(p->host, "VK|메모리 종류 %u: 힙 %u, %s", i, p->mem.memoryTypes[i].heapIndex,
		       type_flags(p->mem.memoryTypes[i].propertyFlags, buf, sizeof(buf)));
	vkGetPhysicalDeviceQueueFamilyProperties(p->phys, &count, families);
	for (uint32_t i = 0; i < count; i++)
		pv_log(p->host, "VK|큐 묶음 %u: %u개, 할 수 있는 일 0x%x, 타임스탬프 %u비트", i,
		       families[i].queueCount, families[i].queueFlags, families[i].timestampValidBits);
}

/* 게스트가 만드는 그림을 창의 메모리에 둘 수 있다고 드라이버가 말하는지. 물음에 "아니오" 여도 될 수는 있다. */
static void check_images(struct probe *p)
{
	static const struct {
		VkFormat format;
		const char *name;
	} formats[] = {
		{ VK_FORMAT_B8G8R8A8_UNORM, "BGRA8" }, { VK_FORMAT_R8G8B8A8_UNORM, "RGBA8" },
		{ VK_FORMAT_D24_UNORM_S8_UINT, "D24S8" }, { VK_FORMAT_D32_SFLOAT_S8_UINT, "D32S8" },
	};
	static const struct {
		VkExternalMemoryHandleTypeFlagBits handle;
		VkImageTiling tiling;
		const char *name;
	} ways[] = {
		{ HOST_HANDLE, VK_IMAGE_TILING_OPTIMAL, "창·optimal" },
		{ HOST_HANDLE, VK_IMAGE_TILING_LINEAR, "창·linear" },
		{ DMABUF_HANDLE, VK_IMAGE_TILING_OPTIMAL, "dmabuf·optimal" },
		{ DMABUF_HANDLE, VK_IMAGE_TILING_DRM_FORMAT_MODIFIER_EXT, "dmabuf·수정자 LINEAR" },
	};
	LOAD(p, vkGetPhysicalDeviceImageFormatProperties2);
	LOAD(p, vkGetPhysicalDeviceFormatProperties2);

	for (uint32_t f = 0; f < 4; f++) {
		const bool depth = f >= 2;
		char line[400] = "";
		size_t len = 0;

		for (uint32_t w = 0; w < (depth ? 1u : 4u); w++) {
			const VkPhysicalDeviceImageDrmFormatModifierInfoEXT modifier = {
				.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_IMAGE_DRM_FORMAT_MODIFIER_INFO_EXT,
			};
			const VkPhysicalDeviceExternalImageFormatInfo external = {
				.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_EXTERNAL_IMAGE_FORMAT_INFO,
				.pNext = w == 3 ? &modifier : NULL, .handleType = ways[w].handle,
			};
			const VkPhysicalDeviceImageFormatInfo2 info = {
				.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_IMAGE_FORMAT_INFO_2, .pNext = &external,
				.format = formats[f].format, .type = VK_IMAGE_TYPE_2D, .tiling = ways[w].tiling,
				.usage = depth ? VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT :
						 VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
			};
			VkExternalImageFormatProperties ext_props = {
				.sType = VK_STRUCTURE_TYPE_EXTERNAL_IMAGE_FORMAT_PROPERTIES,
			};
			VkImageFormatProperties2 props = {
				.sType = VK_STRUCTURE_TYPE_IMAGE_FORMAT_PROPERTIES_2, .pNext = &ext_props,
			};
			const VkResult ret = vkGetPhysicalDeviceImageFormatProperties2(p->phys, &info, &props);
			const VkExternalMemoryFeatureFlags feats =
				ext_props.externalMemoryProperties.externalMemoryFeatures;

			len += (size_t)snprintf(line + len, sizeof(line) - len, " [%s: %s%s%s%s]", ways[w].name,
						ret == VK_SUCCESS ? "됨" : "안 됨",
						feats & VK_EXTERNAL_MEMORY_FEATURE_IMPORTABLE_BIT ? " 들이기" : "",
						feats & VK_EXTERNAL_MEMORY_FEATURE_EXPORTABLE_BIT ? " 내보내기" : "",
						feats & VK_EXTERNAL_MEMORY_FEATURE_DEDICATED_ONLY_BIT ? " 전용만" : "");
			if (len >= sizeof(line))
				break;
		}
		pv_log(p->host, "VK|그림 %s:%s", formats[f].name, line);
	}

	VkDrmFormatModifierPropertiesEXT mods[32];
	VkDrmFormatModifierPropertiesListEXT list = {
		.sType = VK_STRUCTURE_TYPE_DRM_FORMAT_MODIFIER_PROPERTIES_LIST_EXT,
		.drmFormatModifierCount = 32, .pDrmFormatModifierProperties = mods,
	};
	VkFormatProperties2 props = { .sType = VK_STRUCTURE_TYPE_FORMAT_PROPERTIES_2, .pNext = &list };
	vkGetPhysicalDeviceFormatProperties2(p->phys, VK_FORMAT_B8G8R8A8_UNORM, &props);
	for (uint32_t i = 0; i < list.drmFormatModifierCount; i++)
		pv_log(p->host, "VK|BGRA8 수정자 0x%llx: 면 %u, 기능 0x%x",
		       (unsigned long long)mods[i].drmFormatModifier, mods[i].drmFormatModifierPlaneCount,
		       mods[i].drmFormatModifierTilingFeatures);
}

/* 창의 끝 2MB 를 진짜로 들여 본다. 게스트가 붙기 전이라 아무도 쓰지 않는 자리다. */
static void try_import(struct probe *p, uint32_t align)
{
	const float priority = 1.0f;
	const VkDeviceQueueCreateInfo queue = {
		.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .queueCount = 1, .pQueuePriorities = &priority,
	};
	const char *const exts[] = { VK_EXT_EXTERNAL_MEMORY_HOST_EXTENSION_NAME };
	const VkDeviceCreateInfo info = {
		.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, .queueCreateInfoCount = 1, .pQueueCreateInfos = &queue,
		.enabledExtensionCount = 1, .ppEnabledExtensionNames = exts,
	};
	const VkDeviceSize size = 2u << 20;
	void *ptr = p->host->win + p->host->config.window_size - size;
	VkMemoryHostPointerPropertiesEXT props = {
		.sType = VK_STRUCTURE_TYPE_MEMORY_HOST_POINTER_PROPERTIES_EXT,
	};
	LOAD(p, vkCreateDevice);
	LOAD(p, vkGetDeviceProcAddr);
	VkDevice dev;
	char buf[96];

	if (p->host->config.window_size < size || (uintptr_t)ptr % align)
		return;
	VkResult ret = vkCreateDevice(p->phys, &info, NULL, &dev);
	if (ret != VK_SUCCESS) {
		pv_log(p->host, "VK|장치를 만들지 못함: %d", ret);
		return;
	}
	PFN_vkGetMemoryHostPointerPropertiesEXT get_props = (PFN_vkGetMemoryHostPointerPropertiesEXT)
		vkGetDeviceProcAddr(dev, "vkGetMemoryHostPointerPropertiesEXT");
	PFN_vkAllocateMemory allocate = (PFN_vkAllocateMemory)vkGetDeviceProcAddr(dev, "vkAllocateMemory");
	PFN_vkFreeMemory release = (PFN_vkFreeMemory)vkGetDeviceProcAddr(dev, "vkFreeMemory");
	PFN_vkDestroyDevice destroy = (PFN_vkDestroyDevice)vkGetDeviceProcAddr(dev, "vkDestroyDevice");

	ret = get_props(dev, HOST_HANDLE, ptr, &props);
	pv_log(p->host, "VK|창을 들일 수 있는 종류: 0x%x (결과 %d)", props.memoryTypeBits, ret);
	for (uint32_t i = 0; ret == VK_SUCCESS && i < p->mem.memoryTypeCount; i++) {
		const VkImportMemoryHostPointerInfoEXT import = {
			.sType = VK_STRUCTURE_TYPE_IMPORT_MEMORY_HOST_POINTER_INFO_EXT,
			.handleType = HOST_HANDLE, .pHostPointer = ptr,
		};
		const VkMemoryAllocateInfo alloc = {
			.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .pNext = &import, .allocationSize = size,
			.memoryTypeIndex = i,
		};
		VkDeviceMemory mem;

		if (!(props.memoryTypeBits & 1u << i))
			continue;
		const VkResult got = allocate(dev, &alloc, NULL, &mem);
		pv_log(p->host, "VK|창을 종류 %u 로 들이기: %s (%d), %s", i, got == VK_SUCCESS ? "됨" : "안 됨",
		       got, type_flags(p->mem.memoryTypes[i].propertyFlags, buf, sizeof(buf)));
		if (got == VK_SUCCESS)
			release(dev, mem, NULL);
	}
	destroy(dev, NULL);
}

/* 장치 하나를 보고 들이기의 정렬을 돌려준다. 못 쓰면 0 */
static uint32_t probe_device(struct probe *p)
{
	VkPhysicalDeviceExternalMemoryHostPropertiesEXT host_props = {
		.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_EXTERNAL_MEMORY_HOST_PROPERTIES_EXT,
	};
	VkPhysicalDeviceProperties2 props = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2 };
	LOAD(p, vkGetPhysicalDeviceProperties2);

	vkGetPhysicalDeviceProperties2(p->phys, &props);
	const VkPhysicalDeviceProperties *d = &props.properties;
	pv_log(p->host, "VK|장치 %s, Vulkan %u.%u.%u, 드라이버 0x%x, 할당 %u번까지, 타임스탬프 %.3fns", d->deviceName,
	       VK_API_VERSION_MAJOR(d->apiVersion), VK_API_VERSION_MINOR(d->apiVersion),
	       VK_API_VERSION_PATCH(d->apiVersion), d->driverVersion, d->limits.maxMemoryAllocationCount,
	       d->limits.timestampPeriod);
	if (!p->host->device[0])
		snprintf(p->host->device, sizeof(p->host->device), "%s", d->deviceName);
	check_extensions(p);
	list_memory(p);
	if (!p->has_host_import)
		return 0;
	check_images(p);

	props.pNext = &host_props;
	vkGetPhysicalDeviceProperties2(p->phys, &props);
	const uint32_t align = (uint32_t)host_props.minImportedHostPointerAlignment;
	pv_log(p->host, "VK|들이는 메모리의 정렬 %u", align);
	try_import(p, align < 4096 ? 4096 : align);
	return align < 4096 ? 4096 : align;
}

/* 첫 함수를 준다. 없으면 까닭을 적고 NULL. driver 가 NULL 이면 폰의 로더다 */
static PFN_vkGetInstanceProcAddr open_vulkan(struct pv_host *host, const char *driver)
{
	/* 닫지 않는다: 드라이버가 내려간 뒤에 스레드가 끝나면 사라진 코드의 TLS 소멸자가 불린다 */
	void *lib = dlopen(driver ? driver : "libvulkan.so.1", RTLD_NOW | RTLD_LOCAL);

	if (!lib && !driver)
		lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
	if (!lib) {
		pv_log(host, "Vulkan 을 열지 못함: %s", dlerror());
		return NULL;
	}
	/* 드라이버를 로더 없이 부른다. 창(VkSurfaceKHR)을 만들지 않아 로더가 해 주는 일이 없어도 된다 */
	return (PFN_vkGetInstanceProcAddr)dlsym(lib, driver ? "vk_icdGetInstanceProcAddr" : "vkGetInstanceProcAddr");
}

/* 이 드라이버로 들이기의 정렬. 못 쓰면 0 */
static uint32_t probe_driver(struct pv_host *host, const char *driver)
{
	const VkApplicationInfo app = {
		.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO, .apiVersion = VK_API_VERSION_1_1,
	};
	const VkInstanceCreateInfo info = {
		.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app,
	};
	struct probe p = { .host = host };
	VkPhysicalDevice devs[8];
	uint32_t count = 8, align = 0;

	host->device[0] = '\0';
	p.get_proc = host->vulkan = open_vulkan(host, driver);
	if (!p.get_proc)
		return 0;
	LOAD(&p, vkCreateInstance);
	if (!vkCreateInstance || vkCreateInstance(&info, NULL, &p.instance) != VK_SUCCESS) {
		pv_log(host, "Vulkan 인스턴스를 만들지 못함");
		return 0;
	}
	LOAD(&p, vkDestroyInstance);
	LOAD(&p, vkEnumeratePhysicalDevices);
	const VkResult ret = vkEnumeratePhysicalDevices(p.instance, &count, devs);
	if (ret != VK_SUCCESS && ret != VK_INCOMPLETE)
		count = 0;
	for (uint32_t i = 0; i < count; i++) {
		p.phys = devs[i];
		const uint32_t got = probe_device(&p);
		if (got > align)
			align = got;
	}
	vkDestroyInstance(p.instance, NULL);
	if (!align)
		pv_log(host, "창을 들일 수 있는 Vulkan 장치가 없음");
	return align;
}

uint32_t pv_probe_alignment(struct pv_host *host)
{
	const char *driver = host->config.vulkan_driver;
	uint32_t align = 0;

	if (driver) {
		align = probe_driver(host, driver);
		pv_log(host, align ? "VK|고른 드라이버로 돈다: %s" : "VK|고른 드라이버를 쓸 수 없어 폰의 것으로 돈다: %s", driver);
	}
	/* virglrenderer 는 NULL 이면 스스로 폰의 것을 연다 */
	host->own_driver = align != 0;
	vkr_library_use(align ? host->vulkan : NULL);
	return align ? align : probe_driver(host, NULL);
}
