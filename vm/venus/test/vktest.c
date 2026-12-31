/* SPDX-License-Identifier: MIT */
/*
 * 게스트에서 도는 화면 없는 Vulkan 시험. 결과를 픽셀과 값으로 검사하고 PT| 줄을 낸다.
 *   vktest compute [번]        버퍼 하나를 셰이더로 계산해 모두 검사
 *   vktest triangle [번]       삼각형을 그려 읽어 오고 모두 검사
 *   vktest bench <초> [한 변]  쉬지 않고 한 번, 60Hz 처럼 쉬어 가며 한 번. 걸린 시간의 중앙값과 p99
 *   vktest loop <초>           위의 둘을 되풀이. 번마다 새 버퍼·그림을 만든다
 *   vktest share               프로그램 둘: 한쪽이 그린 dmabuf 를 다른 쪽이 GPU 로, CPU 로 읽고 되써 준다
 *   vktest share-hidden        같은 것을 CPU 로 볼 수 없는 메모리로. 창의 자리를 쓰지 않고, CPU 로 보려 하면 거절된다
 *   vktest windows <장> [한 변]  창 여럿의 버퍼처럼 내보내는 그림을 잡아 그린다. 창의 자리를 쓰지 않고, 한도를 넘으면 오류를 받는다
 *   vktest hog                 창 안팎을 가득 채우고 HELD 를 낸 뒤 죽일 때까지 쥐고 있는다
 *   vktest poweroff            게스트를 끈다 (첫 프로그램의 마지막 일)
 *   vktest fill                창을 가득 채울 때까지 잡고, 오류가 나면 놓고 다시 잡는다
 */
#include <errno.h>
#include <fcntl.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/reboot.h>
#include <sys/socket.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>
#include <vulkan/vulkan.h>

#include "compute.comp.h"
#include "triangle.frag.h"
#include "triangle.vert.h"

#define COUNT 65536u
#define FORMAT VK_FORMAT_R8G8B8A8_UNORM

#define VK(call) do { \
	VkResult r_ = (call); \
	if (r_ != VK_SUCCESS) \
		die("%s:%d %s = %d", __func__, __LINE__, #call, r_); \
} while (0)

static const char *step = "venus", *mode = "";
static uint32_t extent = 256; /* 그림은 정사각형 */

#define report(kind, ...) do { \
	printf("PT|%s|%s|%s ", step, kind, mode); \
	printf(__VA_ARGS__); \
	printf("\n"); \
	fflush(stdout); \
} while (0)
#define die(...) do { report("FAIL", __VA_ARGS__); exit(1); } while (0)

static VkInstance instance;
static VkPhysicalDevice phys;
static VkDevice dev;
static VkQueue queue;
static uint32_t family;
static float timestamp_period; /* 0 이면 타임스탬프를 못 쓰는 큐 */
static VkCommandPool pool;
static VkPhysicalDeviceMemoryProperties mem_props;
static bool has_modifier;
static VkMemoryPropertyFlags target_flags; /* 그림의 메모리가 가져야 할 성질 */
static bool hidden;			   /* 나누는 메모리를 CPU 로 볼 수 없는 종류로 */

static VkShaderModule shader(const uint32_t *code, size_t size)
{
	const VkShaderModuleCreateInfo info = {
		.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, .codeSize = size, .pCode = code,
	};
	VkShaderModule module;

	VK(vkCreateShaderModule(dev, &info, NULL, &module));
	return module;
}

static void open_device(void)
{
	const VkApplicationInfo app = {
		.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO, .apiVersion = VK_API_VERSION_1_1,
	};
	const VkInstanceCreateInfo info = {
		.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app,
	};
	VkPhysicalDevice list[8];
	VkPhysicalDeviceProperties props;
	VkQueueFamilyProperties families[8];
	uint32_t count = 8, ext_count = 0;
	bool found = false;

	VK(vkCreateInstance(&info, NULL, &instance));
	VK(vkEnumeratePhysicalDevices(instance, &count, list));
	for (uint32_t i = 0; i < count && !found; i++) {
		vkGetPhysicalDeviceProperties(list[i], &props);
		phys = list[i];
		found = strstr(props.deviceName, "Virtio-GPU Venus") != NULL;
	}
	if (!found)
		die("Venus 장치가 없음 (장치 %u개)", count);
	vkGetPhysicalDeviceMemoryProperties(phys, &mem_props);

	count = 8;
	vkGetPhysicalDeviceQueueFamilyProperties(phys, &count, families);
	while (family < count && !(families[family].queueFlags & VK_QUEUE_GRAPHICS_BIT))
		family++;
	if (family < count && families[family].timestampValidBits)
		timestamp_period = props.limits.timestampPeriod;

	static const char *const wanted[] = {
		VK_KHR_EXTERNAL_MEMORY_FD_EXTENSION_NAME, VK_EXT_EXTERNAL_MEMORY_DMA_BUF_EXTENSION_NAME,
		VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME, VK_KHR_IMAGE_FORMAT_LIST_EXTENSION_NAME,
		VK_EXT_IMAGE_DRM_FORMAT_MODIFIER_EXTENSION_NAME,
	};
	uint32_t have = 0;
	vkEnumerateDeviceExtensionProperties(phys, NULL, &ext_count, NULL);
	VkExtensionProperties *exts = calloc(ext_count, sizeof(*exts));
	vkEnumerateDeviceExtensionProperties(phys, NULL, &ext_count, exts);
	for (uint32_t w = 0; w < 5; w++)
		for (uint32_t i = 0; i < ext_count; i++)
			have += !strcmp(wanted[w], exts[i].extensionName);
	free(exts);
	has_modifier = have == 5;

	const float priority = 1.0f;
	const VkDeviceQueueCreateInfo queue_info = {
		.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .queueFamilyIndex = family,
		.queueCount = 1, .pQueuePriorities = &priority,
	};
	const VkDeviceCreateInfo dev_info = {
		.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, .queueCreateInfoCount = 1,
		.pQueueCreateInfos = &queue_info, .enabledExtensionCount = has_modifier ? 5 : 0,
		.ppEnabledExtensionNames = wanted,
	};
	const VkCommandPoolCreateInfo pool_info = {
		.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
		.flags = VK_COMMAND_POOL_CREATE_TRANSIENT_BIT, .queueFamilyIndex = family,
	};
	VK(vkCreateDevice(phys, &dev_info, NULL, &dev));
	vkGetDeviceQueue(dev, family, 0, &queue);
	VK(vkCreateCommandPool(dev, &pool_info, NULL, &pool));
}

static void close_device(void)
{
	vkDestroyCommandPool(dev, pool, NULL);
	vkDestroyDevice(dev, NULL);
	vkDestroyInstance(instance, NULL);
}

static uint32_t memory_type(uint32_t bits, VkMemoryPropertyFlags flags)
{
	for (uint32_t i = 0; i < mem_props.memoryTypeCount; i++)
		if (bits & (1u << i) && (mem_props.memoryTypes[i].propertyFlags & flags) == flags)
			return i;
	die("메모리 종류가 없음: bits=%x flags=%x", bits, flags);
}

struct buffer {
	VkBuffer buf;
	VkDeviceMemory mem;
	void *map;
};

static struct buffer buffer_create(VkDeviceSize size, VkBufferUsageFlags usage)
{
	const VkBufferCreateInfo info = {
		.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, .size = size, .usage = usage,
	};
	VkMemoryRequirements req;
	struct buffer b;

	VK(vkCreateBuffer(dev, &info, NULL, &b.buf));
	vkGetBufferMemoryRequirements(dev, b.buf, &req);
	const VkMemoryAllocateInfo alloc = {
		.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = req.size,
		.memoryTypeIndex = memory_type(req.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT |
							VK_MEMORY_PROPERTY_HOST_COHERENT_BIT),
	};
	VK(vkAllocateMemory(dev, &alloc, NULL, &b.mem));
	VK(vkBindBufferMemory(dev, b.buf, b.mem, 0));
	VK(vkMapMemory(dev, b.mem, 0, VK_WHOLE_SIZE, 0, &b.map));
	return b;
}

static void buffer_destroy(struct buffer *b)
{
	vkDestroyBuffer(dev, b->buf, NULL);
	vkFreeMemory(dev, b->mem, NULL);
}

static VkCommandBuffer begin(void)
{
	const VkCommandBufferAllocateInfo alloc = {
		.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, .commandPool = pool,
		.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY, .commandBufferCount = 1,
	};
	const VkCommandBufferBeginInfo info = {
		.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,
		.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT,
	};
	VkCommandBuffer cmd;

	VK(vkAllocateCommandBuffers(dev, &alloc, &cmd));
	VK(vkBeginCommandBuffer(cmd, &info));
	return cmd;
}

static void submit_and_wait(VkCommandBuffer cmd)
{
	const VkFenceCreateInfo fence_info = { .sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO };
	const VkSubmitInfo submit = {
		.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO, .commandBufferCount = 1, .pCommandBuffers = &cmd,
	};
	VkFence fence;

	VK(vkEndCommandBuffer(cmd));
	VK(vkCreateFence(dev, &fence_info, NULL, &fence));
	VK(vkQueueSubmit(queue, 1, &submit, fence));
	VK(vkWaitForFences(dev, 1, &fence, VK_TRUE, 60000000000ull));
	vkDestroyFence(dev, fence, NULL);
	vkFreeCommandBuffers(dev, pool, 1, &cmd);
}

/* ---- 계산 ---- */

static void compute(uint32_t rounds)
{
	struct buffer b = buffer_create(COUNT * 4, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
	const VkDescriptorSetLayoutBinding binding = {
		.descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, .descriptorCount = 1,
		.stageFlags = VK_SHADER_STAGE_COMPUTE_BIT,
	};
	const VkDescriptorSetLayoutCreateInfo set_info = {
		.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, .bindingCount = 1, .pBindings = &binding,
	};
	const VkPushConstantRange push = { .stageFlags = VK_SHADER_STAGE_COMPUTE_BIT, .size = 4 };
	const VkDescriptorPoolSize pool_size = { VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1 };
	const VkDescriptorPoolCreateInfo dpool_info = {
		.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO, .maxSets = 1, .poolSizeCount = 1,
		.pPoolSizes = &pool_size,
	};
	VkDescriptorSetLayout set_layout;
	VkPipelineLayout layout;
	VkDescriptorPool dpool;
	VkDescriptorSet set;
	VkPipeline pipe;
	uint32_t *data = b.map, *want = malloc(COUNT * 4);

	VK(vkCreateDescriptorSetLayout(dev, &set_info, NULL, &set_layout));
	const VkPipelineLayoutCreateInfo layout_info = {
		.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, .setLayoutCount = 1, .pSetLayouts = &set_layout,
		.pushConstantRangeCount = 1, .pPushConstantRanges = &push,
	};
	VK(vkCreatePipelineLayout(dev, &layout_info, NULL, &layout));
	VkShaderModule module = shader(compute_comp, sizeof(compute_comp));
	const VkComputePipelineCreateInfo pipe_info = {
		.sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO, .layout = layout,
		.stage = { .sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,
			   .stage = VK_SHADER_STAGE_COMPUTE_BIT, .module = module, .pName = "main" },
	};
	VK(vkCreateComputePipelines(dev, VK_NULL_HANDLE, 1, &pipe_info, NULL, &pipe));
	VK(vkCreateDescriptorPool(dev, &dpool_info, NULL, &dpool));
	const VkDescriptorSetAllocateInfo set_alloc = {
		.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO, .descriptorPool = dpool,
		.descriptorSetCount = 1, .pSetLayouts = &set_layout,
	};
	VK(vkAllocateDescriptorSets(dev, &set_alloc, &set));
	const VkDescriptorBufferInfo buf_info = { b.buf, 0, VK_WHOLE_SIZE };
	const VkWriteDescriptorSet write = {
		.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = set, .descriptorCount = 1,
		.descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, .pBufferInfo = &buf_info,
	};
	vkUpdateDescriptorSets(dev, 1, &write, 0, NULL);

	for (uint32_t i = 0; i < COUNT; i++)
		data[i] = want[i] = i ^ 0x5a5a5a5au;
	for (uint32_t round = 0; round < rounds; round++) {
		const uint32_t seed = 0x1234567u * (round + 1);
		VkCommandBuffer cmd = begin();

		vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipe);
		vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, layout, 0, 1, &set, 0, NULL);
		vkCmdPushConstants(cmd, layout, VK_SHADER_STAGE_COMPUTE_BIT, 0, 4, &seed);
		vkCmdDispatch(cmd, COUNT / 64, 1, 1);
		const VkMemoryBarrier barrier = {
			.sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER, .srcAccessMask = VK_ACCESS_SHADER_WRITE_BIT,
			.dstAccessMask = VK_ACCESS_HOST_READ_BIT | VK_ACCESS_HOST_WRITE_BIT,
		};
		vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_HOST_BIT, 0,
				     1, &barrier, 0, NULL, 0, NULL);
		submit_and_wait(cmd);
		for (uint32_t i = 0; i < COUNT; i++) {
			want[i] = want[i] * 3 + (seed ^ (i * 0x9E3779B1u));
			if (data[i] != want[i])
				die("%u번째 계산 [%u] = %08x, 맞는 값 %08x", round, i, data[i], want[i]);
		}
	}

	free(want);
	vkDestroyPipeline(dev, pipe, NULL);
	vkDestroyShaderModule(dev, module, NULL);
	vkDestroyDescriptorPool(dev, dpool, NULL);
	vkDestroyPipelineLayout(dev, layout, NULL);
	vkDestroyDescriptorSetLayout(dev, set_layout, NULL);
	buffer_destroy(&b);
}

/* ---- 그림 ---- */

struct target {
	VkImage image;
	VkDeviceMemory mem;
	VkImageView view;
	VkFramebuffer fb;
};

struct painter {
	VkRenderPass pass;
	VkPipelineLayout layout;
	VkPipeline pipe;
};

static struct painter painter_create(void)
{
	const VkAttachmentDescription att = {
		.format = FORMAT, .samples = VK_SAMPLE_COUNT_1_BIT, .loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR,
		.storeOp = VK_ATTACHMENT_STORE_OP_STORE, .finalLayout = VK_IMAGE_LAYOUT_GENERAL,
	};
	const VkAttachmentReference ref = { 0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL };
	const VkSubpassDescription sub = {
		.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS, .colorAttachmentCount = 1, .pColorAttachments = &ref,
	};
	const VkSubpassDependency dep = {
		.srcSubpass = 0, .dstSubpass = VK_SUBPASS_EXTERNAL,
		.srcStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
		.dstStageMask = VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
		.srcAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, .dstAccessMask = VK_ACCESS_MEMORY_READ_BIT,
	};
	const VkRenderPassCreateInfo pass_info = {
		.sType = VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO, .attachmentCount = 1, .pAttachments = &att,
		.subpassCount = 1, .pSubpasses = &sub, .dependencyCount = 1, .pDependencies = &dep,
	};
	const VkPushConstantRange push = { VK_SHADER_STAGE_FRAGMENT_BIT, 0, 16 };
	const VkPipelineLayoutCreateInfo layout_info = {
		.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, .pushConstantRangeCount = 1,
		.pPushConstantRanges = &push,
	};
	struct painter p;

	VK(vkCreateRenderPass(dev, &pass_info, NULL, &p.pass));
	VK(vkCreatePipelineLayout(dev, &layout_info, NULL, &p.layout));

	VkShaderModule vert = shader(triangle_vert, sizeof(triangle_vert));
	VkShaderModule frag = shader(triangle_frag, sizeof(triangle_frag));
	const VkPipelineShaderStageCreateInfo stages[2] = {
		{ .sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,
		  .stage = VK_SHADER_STAGE_VERTEX_BIT, .module = vert, .pName = "main" },
		{ .sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,
		  .stage = VK_SHADER_STAGE_FRAGMENT_BIT, .module = frag, .pName = "main" },
	};
	const VkPipelineVertexInputStateCreateInfo input = {
		.sType = VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO };
	const VkPipelineInputAssemblyStateCreateInfo assembly = {
		.sType = VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO,
		.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST };
	const VkViewport viewport = { 0, 0, extent, extent, 0, 1 };
	const VkRect2D scissor = { { 0, 0 }, { extent, extent } };
	const VkPipelineViewportStateCreateInfo view = {
		.sType = VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO, .viewportCount = 1,
		.pViewports = &viewport, .scissorCount = 1, .pScissors = &scissor };
	const VkPipelineRasterizationStateCreateInfo raster = {
		.sType = VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO, .lineWidth = 1 };
	const VkPipelineMultisampleStateCreateInfo multi = {
		.sType = VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO,
		.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT };
	const VkPipelineColorBlendAttachmentState blend_att = { .colorWriteMask = 0xf };
	const VkPipelineColorBlendStateCreateInfo blend = {
		.sType = VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO, .attachmentCount = 1,
		.pAttachments = &blend_att };
	const VkGraphicsPipelineCreateInfo pipe_info = {
		.sType = VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO, .stageCount = 2, .pStages = stages,
		.pVertexInputState = &input, .pInputAssemblyState = &assembly, .pViewportState = &view,
		.pRasterizationState = &raster, .pMultisampleState = &multi, .pColorBlendState = &blend,
		.layout = p.layout, .renderPass = p.pass,
	};
	VK(vkCreateGraphicsPipelines(dev, VK_NULL_HANDLE, 1, &pipe_info, NULL, &p.pipe));
	vkDestroyShaderModule(dev, vert, NULL);
	vkDestroyShaderModule(dev, frag, NULL);
	return p;
}

static void painter_destroy(struct painter *p)
{
	vkDestroyPipeline(dev, p->pipe, NULL);
	vkDestroyPipelineLayout(dev, p->layout, NULL);
	vkDestroyRenderPass(dev, p->pass, NULL);
}

static VkImageCreateInfo image_info(const void *next, VkImageTiling tiling)
{
	return (VkImageCreateInfo){
		.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, .pNext = next, .imageType = VK_IMAGE_TYPE_2D,
		.format = FORMAT, .extent = { extent, extent, 1 }, .mipLevels = 1, .arrayLayers = 1,
		.samples = VK_SAMPLE_COUNT_1_BIT, .tiling = tiling,
		.usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT |
			 VK_IMAGE_USAGE_TRANSFER_DST_BIT,
	};
}

/* 메모리를 묶고 뷰를 만든다. alloc_next 는 내보내기·들이기 정보 */
/*
 * 그림을 둘 자리. 폰에는 CPU 가 못 보는 종류가 따로 있고, 그것은 창을 거치지 않고 폰의 GPU 메모리에 잡힌다.
 * 돌려주는 값은 그 자리에 맞는 종류들. 0 이면 이 그림은 그 자리에 못 둔다.
 */
static const char *const places[] = { "window", "gpu" };

static uint32_t place_types(VkImage image, uint32_t place)
{
	const VkMemoryPropertyFlags odd = VK_MEMORY_PROPERTY_PROTECTED_BIT | VK_MEMORY_PROPERTY_LAZILY_ALLOCATED_BIT;
	VkMemoryRequirements req;
	uint32_t types = 0;

	vkGetImageMemoryRequirements(dev, image, &req);
	for (uint32_t i = 0; i < mem_props.memoryTypeCount; i++) {
		const VkMemoryPropertyFlags f = mem_props.memoryTypes[i].propertyFlags;

		const uint32_t where = f & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT ? 0 : 1;

		if (req.memoryTypeBits & 1u << i && !(f & odd) && where == place)
			types |= 1u << i;
	}
	if (!types)
		report("INFO", "place=%s 건너뜀: 이 그림을 둘 종류가 없음 (memoryTypeBits=0x%x)", places[place],
		       req.memoryTypeBits);
	return types;
}

static void target_bind(struct target *t, const struct painter *p, const void *alloc_next, uint32_t type_bits)
{
	VkMemoryRequirements req;

	vkGetImageMemoryRequirements(dev, t->image, &req);
	const VkMemoryDedicatedAllocateInfo dedicated = {
		.sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO, .pNext = alloc_next, .image = t->image,
	};
	const VkMemoryAllocateInfo alloc = {
		.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .pNext = alloc_next ? &dedicated : NULL,
		.allocationSize = req.size, .memoryTypeIndex = memory_type(req.memoryTypeBits & type_bits, target_flags),
	};
	VK(vkAllocateMemory(dev, &alloc, NULL, &t->mem));
	VK(vkBindImageMemory(dev, t->image, t->mem, 0));
	const VkImageViewCreateInfo view_info = {
		.sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO, .image = t->image,
		.viewType = VK_IMAGE_VIEW_TYPE_2D, .format = FORMAT,
		.subresourceRange = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 },
	};
	VK(vkCreateImageView(dev, &view_info, NULL, &t->view));
	const VkFramebufferCreateInfo fb_info = {
		.sType = VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO, .renderPass = p->pass, .attachmentCount = 1,
		.pAttachments = &t->view, .width = extent, .height = extent, .layers = 1,
	};
	VK(vkCreateFramebuffer(dev, &fb_info, NULL, &t->fb));
}

static void target_destroy(struct target *t)
{
	vkDestroyFramebuffer(dev, t->fb, NULL);
	vkDestroyImageView(dev, t->view, NULL);
	vkDestroyImage(dev, t->image, NULL);
	vkFreeMemory(dev, t->mem, NULL);
}

/* 색은 0 이나 255 만 쓴다: 반올림을 따지지 않으려고 */
static void paint(VkCommandBuffer cmd, const struct painter *p, const struct target *t, uint32_t bits)
{
	const VkClearValue clear = { .color.float32 = { 0, 0, 1, 1 } };
	const float color[4] = { bits & 1, bits >> 1 & 1, bits >> 2 & 1, 1 };
	const VkRenderPassBeginInfo info = {
		.sType = VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO, .renderPass = p->pass, .framebuffer = t->fb,
		.renderArea = { { 0, 0 }, { extent, extent } }, .clearValueCount = 1, .pClearValues = &clear,
	};

	vkCmdBeginRenderPass(cmd, &info, VK_SUBPASS_CONTENTS_INLINE);
	vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, p->pipe);
	vkCmdPushConstants(cmd, p->layout, VK_SHADER_STAGE_FRAGMENT_BIT, 0, 16, color);
	vkCmdDraw(cmd, 3, 1, 0, 0);
	vkCmdEndRenderPass(cmd);
}

static void copy_out(VkCommandBuffer cmd, const struct target *t, const struct buffer *b)
{
	const VkBufferImageCopy region = {
		.imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, .imageExtent = { extent, extent, 1 },
	};
	const VkMemoryBarrier barrier = {
		.sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER, .srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT,
		.dstAccessMask = VK_ACCESS_HOST_READ_BIT,
	};

	vkCmdCopyImageToBuffer(cmd, t->image, VK_IMAGE_LAYOUT_GENERAL, b->buf, 1, &region);
	vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_HOST_BIT, 0, 1, &barrier,
			     0, NULL, 0, NULL);
}

/* 모든 픽셀: 대각선 아래는 삼각형 색, 위는 파랑. 대각선 위의 점은 어느 쪽이든 받는다. */
static void check_picture(const uint8_t *data, size_t pitch, uint32_t bits, const char *who)
{
	const uint32_t inside = 0xff000000u | (bits & 1 ? 0xff : 0) | (bits & 2 ? 0xff00 : 0) |
				(bits & 4 ? 0xff0000 : 0);
	uint32_t bad = 0, first = 0, got = 0;

	for (uint32_t y = 0; y < extent; y++) {
		for (uint32_t x = 0; x < extent; x++) {
			uint32_t px;

			memcpy(&px, data + y * pitch + x * 4, 4);
			if (x == y && (px == inside || px == 0xffff0000u))
				continue;
			if (px != (y > x ? inside : 0xffff0000u) && !bad++) {
				first = y * extent + x;
				got = px;
			}
		}
	}
	if (bad)
		die("%s: 틀린 픽셀 %u개, 처음 (%u,%u) = %08x", who, bad, first % extent, first / extent, got);
}

static void triangle_in(uint32_t place, uint32_t frames)
{
	const VkImageCreateInfo info = image_info(NULL, VK_IMAGE_TILING_OPTIMAL);
	struct painter p = painter_create();
	struct buffer b = buffer_create(extent * extent * 4, VK_BUFFER_USAGE_TRANSFER_DST_BIT);
	struct target t;

	VK(vkCreateImage(dev, &info, NULL, &t.image));
	const uint32_t types = place_types(t.image, place);
	if (!types) {
		vkDestroyImage(dev, t.image, NULL);
		buffer_destroy(&b);
		painter_destroy(&p);
		return;
	}
	target_bind(&t, &p, NULL, types);
	for (uint32_t i = 0; i < frames; i++) {
		VkCommandBuffer cmd = begin();
		const uint32_t bits = 1 + i % 3; /* 빨강, 초록, 노랑 */

		paint(cmd, &p, &t, bits);
		copy_out(cmd, &t, &b);
		submit_and_wait(cmd);
		check_picture(b.map, extent * 4, bits, "그린 것");
	}
	target_destroy(&t);
	buffer_destroy(&b);
	painter_destroy(&p);
}

static void triangle(uint32_t frames)
{
	for (uint32_t place = 0; place < 2; place++)
		triangle_in(place, frames);
}

/* ---- 재기 ---- */

static double now(void)
{
	struct timespec ts;

	clock_gettime(CLOCK_MONOTONIC, &ts);
	return ts.tv_sec + ts.tv_nsec / 1e9;
}

static int by_value(const void *a, const void *b)
{
	const float x = *(const float *)a, y = *(const float *)b;

	return (x > y) - (x < y);
}

static float percentile(float *v, uint32_t n, float p)
{
	qsort(v, n, sizeof(*v), by_value);
	return v[(uint32_t)((n - 1) * p)];
}

/*
 * 한 장씩 그리고 끝나기를 기다린다. pace_us 가 있으면 장마다 그만큼 쉰다: 60Hz 화면처럼 통로가 잠들었다
 * 깨는 값이 드러난다. frame_us 는 vkQueueSubmit 부터 vkWaitForFences 가 돌아올 때까지다.
 */
static void bench(uint32_t place, uint32_t seconds, uint32_t pace_us)
{
	enum { MAX = 200000 };
	const VkImageCreateInfo info = image_info(NULL, VK_IMAGE_TILING_OPTIMAL);
	const VkQueryPoolCreateInfo query_info = {
		.sType = VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO, .queryType = VK_QUERY_TYPE_TIMESTAMP, .queryCount = 2,
	};
	float *frame_us = malloc(MAX * sizeof(float)), *gpu_us = malloc(MAX * sizeof(float));
	struct painter p = painter_create();
	struct buffer b = buffer_create(extent * extent * 4, VK_BUFFER_USAGE_TRANSFER_DST_BIT);
	VkQueryPool queries;
	struct target t;
	uint32_t n = 0;

	VK(vkCreateImage(dev, &info, NULL, &t.image));
	const uint32_t types = place_types(t.image, place);
	if (!types) {
		vkDestroyImage(dev, t.image, NULL);
		buffer_destroy(&b);
		painter_destroy(&p);
		free(frame_us);
		free(gpu_us);
		return;
	}
	VK(vkCreateQueryPool(dev, &query_info, NULL, &queries));
	target_bind(&t, &p, NULL, types);
	const double start = now();
	for (; n < MAX && now() < start + seconds; n++) {
		VkCommandBuffer cmd = begin();
		uint64_t ts[2] = { 0 };

		if (timestamp_period > 0) {
			vkCmdResetQueryPool(cmd, queries, 0, 2);
			vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, queries, 0);
		}
		paint(cmd, &p, &t, 1 + n % 3);
		if (timestamp_period > 0)
			vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, queries, 1);
		const double before = now();
		submit_and_wait(cmd);
		frame_us[n] = (float)((now() - before) * 1e6);
		if (timestamp_period > 0)
			VK(vkGetQueryPoolResults(dev, queries, 0, 2, sizeof(ts), ts, 8,
						 VK_QUERY_RESULT_64_BIT | VK_QUERY_RESULT_WAIT_BIT));
		gpu_us[n] = (float)(ts[1] - ts[0]) * timestamp_period / 1000;
		if (pace_us)
			usleep(pace_us);
	}
	const double elapsed = now() - start;

	/* 빠르기만 재고 틀린 그림을 놓치지 않게 마지막 장은 검사한다 */
	VkCommandBuffer cmd = begin();
	copy_out(cmd, &t, &b);
	submit_and_wait(cmd);
	check_picture(b.map, extent * 4, 1 + (n - 1) % 3, "마지막 장");

	char gpu[80] = "";
	if (timestamp_period > 0) {
		const float median = percentile(gpu_us, n, 0.5f);

		snprintf(gpu, sizeof(gpu), " gpu_us_median=%.0f gpu_us_p99=%.0f", median, percentile(gpu_us, n, 0.99f));
	}
	const float median = percentile(frame_us, n, 0.5f);
	report("INFO", "place=%s size=%u pace_us=%u frames=%u fps=%.1f frame_us_median=%.0f frame_us_p99=%.0f%s",
	       places[place], extent, pace_us, n, n / elapsed, median, percentile(frame_us, n, 0.99f), gpu);

	vkDestroyQueryPool(dev, queries, NULL);
	target_destroy(&t);
	buffer_destroy(&b);
	painter_destroy(&p);
	free(frame_us);
	free(gpu_us);
}

/* ---- dmabuf 나누기 ---- */

struct shared {
	uint64_t offset, pitch, size;
	uint32_t type_bits;
};

static void send_fd(int sock, const struct shared *msg, int fd)
{
	char control[CMSG_SPACE(sizeof(int))] = { 0 };
	struct iovec iov = { (void *)msg, sizeof(*msg) };
	struct msghdr hdr = { .msg_iov = &iov, .msg_iovlen = 1, .msg_control = control, .msg_controllen = sizeof(control) };
	struct cmsghdr *c = CMSG_FIRSTHDR(&hdr);

	c->cmsg_level = SOL_SOCKET;
	c->cmsg_type = SCM_RIGHTS;
	c->cmsg_len = CMSG_LEN(sizeof(int));
	memcpy(CMSG_DATA(c), &fd, sizeof(int));
	if (sendmsg(sock, &hdr, 0) != sizeof(*msg))
		die("fd 보내기: %s", strerror(errno));
}

static int recv_fd(int sock, struct shared *msg)
{
	char control[CMSG_SPACE(sizeof(int))];
	struct iovec iov = { msg, sizeof(*msg) };
	struct msghdr hdr = { .msg_iov = &iov, .msg_iovlen = 1, .msg_control = control, .msg_controllen = sizeof(control) };
	int fd;

	if (recvmsg(sock, &hdr, 0) != sizeof(*msg) || !CMSG_FIRSTHDR(&hdr))
		die("fd 받기: %s", strerror(errno));
	memcpy(&fd, CMSG_DATA(CMSG_FIRSTHDR(&hdr)), sizeof(int));
	return fd;
}

static void sync_byte(int sock, bool out)
{
	char c = 1;

	if ((out ? write(sock, &c, 1) : read(sock, &c, 1)) != 1)
		die("상대가 끊김");
}

static const VkExternalMemoryImageCreateInfo dmabuf_image = {
	.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO,
	.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT,
};

static void share_owner(int sock)
{
	const uint64_t linear = 0; /* DRM_FORMAT_MOD_LINEAR */
	const VkImageDrmFormatModifierListCreateInfoEXT mods = {
		.sType = VK_STRUCTURE_TYPE_IMAGE_DRM_FORMAT_MODIFIER_LIST_CREATE_INFO_EXT, .pNext = &dmabuf_image,
		.drmFormatModifierCount = 1, .pDrmFormatModifiers = &linear,
	};
	const VkExportMemoryAllocateInfo export_info = {
		.sType = VK_STRUCTURE_TYPE_EXPORT_MEMORY_ALLOCATE_INFO,
		.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT,
	};
	const VkImageCreateInfo info = image_info(&mods, VK_IMAGE_TILING_DRM_FORMAT_MODIFIER_EXT);
	const VkImageSubresource plane = { VK_IMAGE_ASPECT_MEMORY_PLANE_0_BIT_EXT, 0, 0 };
	struct painter p = painter_create();
	struct buffer b = buffer_create(extent * extent * 4, VK_BUFFER_USAGE_TRANSFER_DST_BIT);
	VkSubresourceLayout layout;
	VkMemoryRequirements req;
	struct shared msg;
	struct target t;
	int fd;

	VK(vkCreateImage(dev, &info, NULL, &t.image));
	target_bind(&t, &p, &export_info, ~0u);
	const VkMemoryGetFdInfoKHR get = {
		.sType = VK_STRUCTURE_TYPE_MEMORY_GET_FD_INFO_KHR, .memory = t.mem,
		.handleType = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT,
	};
	PFN_vkGetMemoryFdKHR get_fd = (PFN_vkGetMemoryFdKHR)vkGetDeviceProcAddr(dev, "vkGetMemoryFdKHR");
	VK(get_fd(dev, &get, &fd));
	vkGetImageSubresourceLayout(dev, t.image, &plane, &layout);
	vkGetImageMemoryRequirements(dev, t.image, &req);
	msg = (struct shared){ layout.offset, layout.rowPitch, req.size, req.memoryTypeBits };

	VkCommandBuffer cmd = begin();
	paint(cmd, &p, &t, 2);
	submit_and_wait(cmd);
	send_fd(sock, &msg, fd);
	close(fd);

	/* 상대가 같은 메모리에 다른 색으로 그린 것을 본다 */
	sync_byte(sock, false);
	cmd = begin();
	copy_out(cmd, &t, &b);
	submit_and_wait(cmd);
	check_picture(b.map, extent * 4, 1, "상대가 그린 것");

	/* 내가 먼저 놓아도 상대의 것은 살아 있어야 한다 */
	target_destroy(&t);
	sync_byte(sock, true);
	buffer_destroy(&b);
	painter_destroy(&p);
}

static void share_peer(int sock)
{
	struct painter p = painter_create();
	struct buffer b = buffer_create(extent * extent * 4, VK_BUFFER_USAGE_TRANSFER_DST_BIT);
	struct shared msg;
	struct target t;
	const int fd = recv_fd(sock, &msg);
	const int vk_fd = dup(fd);

	const VkSubresourceLayout plane = { .offset = msg.offset, .rowPitch = msg.pitch };
	const VkImageDrmFormatModifierExplicitCreateInfoEXT mod = {
		.sType = VK_STRUCTURE_TYPE_IMAGE_DRM_FORMAT_MODIFIER_EXPLICIT_CREATE_INFO_EXT, .pNext = &dmabuf_image,
		.drmFormatModifierPlaneCount = 1, .pPlaneLayouts = &plane,
	};
	const VkImageCreateInfo info = image_info(&mod, VK_IMAGE_TILING_DRM_FORMAT_MODIFIER_EXT);
	const VkImportMemoryFdInfoKHR import = {
		.sType = VK_STRUCTURE_TYPE_IMPORT_MEMORY_FD_INFO_KHR,
		.handleType = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT, .fd = vk_fd,
	};
	VkMemoryFdPropertiesKHR fd_props = { .sType = VK_STRUCTURE_TYPE_MEMORY_FD_PROPERTIES_KHR };
	PFN_vkGetMemoryFdPropertiesKHR get_props =
		(PFN_vkGetMemoryFdPropertiesKHR)vkGetDeviceProcAddr(dev, "vkGetMemoryFdPropertiesKHR");

	VK(get_props(dev, VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT, fd, &fd_props));
	VK(vkCreateImage(dev, &info, NULL, &t.image));
	target_bind(&t, &p, &import, fd_props.memoryTypeBits);

	/* GPU 로 읽기 */
	const VkImageMemoryBarrier acquire = {
		.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, .dstAccessMask = VK_ACCESS_TRANSFER_READ_BIT,
		.oldLayout = VK_IMAGE_LAYOUT_GENERAL, .newLayout = VK_IMAGE_LAYOUT_GENERAL,
		.srcQueueFamilyIndex = VK_QUEUE_FAMILY_FOREIGN_EXT, .dstQueueFamilyIndex = family, .image = t.image,
		.subresourceRange = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 },
	};
	VkCommandBuffer cmd = begin();
	vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, NULL,
			     0, NULL, 1, &acquire);
	copy_out(cmd, &t, &b);
	submit_and_wait(cmd);
	check_picture(b.map, extent * 4, 2, "받은 dmabuf(GPU)");

	if (hidden) {
		if (memory_type(fd_props.memoryTypeBits, 0) == memory_type(~0u, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT))
			die("CPU 로 볼 수 없는 것을 볼 수 있는 종류로 답함: %x", fd_props.memoryTypeBits);
		if (mmap(NULL, msg.size, PROT_READ, MAP_SHARED, fd, 0) != MAP_FAILED)
			die("창 밖의 dmabuf 가 mmap 됨");
		cmd = begin();
		paint(cmd, &p, &t, 1);
		submit_and_wait(cmd);
		sync_byte(sock, true);
		sync_byte(sock, false);
		cmd = begin();
		copy_out(cmd, &t, &b);
		submit_and_wait(cmd);
		check_picture(b.map, extent * 4, 1, "주인이 놓은 뒤의 dmabuf(GPU)");
		close(fd);
		goto out;
	}

	/* CPU 로 읽기: 컴포지터가 없이 바로 mmap 하는 길 */
	uint8_t *map = mmap(NULL, msg.size, PROT_READ, MAP_SHARED, fd, 0);
	if (map == MAP_FAILED)
		die("dmabuf mmap: %s", strerror(errno));
	check_picture(map + msg.offset, msg.pitch, 2, "받은 dmabuf(CPU)");

	cmd = begin();
	paint(cmd, &p, &t, 1);
	submit_and_wait(cmd);
	sync_byte(sock, true);
	sync_byte(sock, false);
	check_picture(map + msg.offset, msg.pitch, 1, "주인이 놓은 뒤의 dmabuf");

	munmap(map, msg.size);
	close(fd);
out:
	target_destroy(&t);
	buffer_destroy(&b);
	painter_destroy(&p);
}

static void share(void)
{
	int socks[2], status;
	pid_t child;

	/* Vulkan 을 열기 전에 갈라져야 두 프로그램이 저마다 컨텍스트를 갖는다 */
	if (socketpair(AF_UNIX, SOCK_STREAM, 0, socks))
		die("socketpair");
	child = fork();
	close(socks[child ? 1 : 0]);
	open_device();
	if (!has_modifier)
		die("dmabuf·수정자 확장이 없음");
	target_flags = hidden ? 0 : VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT;
	if (child)
		share_owner(socks[0]);
	else
		share_peer(socks[1]);
	close_device();
	if (!child)
		_exit(0);
	if (waitpid(child, &status, 0) != child || status)
		die("상대 프로그램이 %d 로 끝남", status);
}

/* ---- 창 채우기 ---- */

static void fill(void)
{
	const VkDeviceSize chunk = 8u << 20;
	uint32_t counts[3];

	for (int round = 0; round < 3; round++) {
		VkDeviceMemory mems[1024];
		uint32_t n = 0;
		VkResult ret = VK_SUCCESS;

		while (n < 1024) {
			const VkMemoryAllocateInfo alloc = {
				.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = chunk,
				.memoryTypeIndex = memory_type(~0u, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT |
								    VK_MEMORY_PROPERTY_HOST_COHERENT_BIT),
			};
			uint32_t *map;

			ret = vkAllocateMemory(dev, &alloc, NULL, &mems[n]);
			if (ret != VK_SUCCESS)
				break;
			VK(vkMapMemory(dev, mems[n], 0, VK_WHOLE_SIZE, 0, (void **)&map));
			for (size_t i = 0; i < chunk / 4; i += 1021)
				if (map[i])
					die("새 메모리에 남의 값 %08x", map[i]);
			memset(map, 0xa5, chunk);
			n++;
		}
		counts[round] = n;
		for (uint32_t i = 0; i < n; i++)
			vkFreeMemory(dev, mems[i], NULL);
		if (n == 0 || n == 1024 || (ret != VK_ERROR_OUT_OF_DEVICE_MEMORY && ret != VK_ERROR_OUT_OF_HOST_MEMORY))
			die("%d번째: %u개 뒤 결과 %d", round, n, ret);
	}
	/* 앱이 자리를 돌려주지 않으면 뒤로 갈수록 줄어든다 */
	if (counts[1] != counts[0] || counts[2] != counts[0])
		die("다시 잡을 수 있는 수가 줄어듦: %u, %u, %u", counts[0], counts[1], counts[2]);
	report("INFO", "8MB 를 %u개씩 세 번 잡고 놓음", counts[0]);
	compute(1);
}

/* ---- 창 여럿 ---- */

/* 커널 모듈이 세는 값 하나 */
static uint64_t counted(const char *name)
{
	FILE *f = fopen("/sys/devices/platform/pocketop-gpu/stats", "r");
	const size_t len = strlen(name);
	char word[128];
	uint64_t value = 0;

	if (!f)
		die("stats: %s", strerror(errno));
	while (fscanf(f, "%127s", word) == 1)
		if (!strncmp(word, name, len) && word[len] == '=')
			value = strtoull(word + len + 1, NULL, 10);
	fclose(f);
	return value;
}

static const uint64_t linear_only = 0; /* DRM_FORMAT_MOD_LINEAR */
static const VkImageDrmFormatModifierListCreateInfoEXT linear_mods = {
	.sType = VK_STRUCTURE_TYPE_IMAGE_DRM_FORMAT_MODIFIER_LIST_CREATE_INFO_EXT, .pNext = &dmabuf_image,
	.drmFormatModifierCount = 1, .pDrmFormatModifiers = &linear_only,
};
static const VkExportMemoryAllocateInfo dmabuf_export = {
	.sType = VK_STRUCTURE_TYPE_EXPORT_MEMORY_ALLOCATE_INFO,
	.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT,
};

static VkResult export_memory(VkDeviceSize size, VkDeviceMemory *mem)
{
	const VkMemoryAllocateInfo alloc = {
		.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .pNext = &dmabuf_export, .allocationSize = size,
		.memoryTypeIndex = memory_type(~0u, 0),
	};

	return vkAllocateMemory(dev, &alloc, NULL, mem);
}

static void windows(uint32_t n)
{
	const VkImageCreateInfo info = image_info(&linear_mods, VK_IMAGE_TILING_DRM_FORMAT_MODIFIER_EXT);
	const VkDeviceSize frame = (VkDeviceSize)extent * extent * 4;
	struct painter p = painter_create();
	struct buffer b = buffer_create(frame, VK_BUFFER_USAGE_TRANSFER_DST_BIT);
	struct target t[64];
	VkDeviceMemory more[256];
	uint32_t counts[3];
	VkCommandBuffer cmd;

	if (n > 64)
		die("64장까지");
	/* 프로그램마다의 고정 몫(Mesa 의 명령 자리 8MB)은 처음 그릴 때 잡힌다. 그림의 몫만 보려고 먼저 잡게 한다 */
	cmd = begin();
	submit_and_wait(cmd);
	const uint64_t inside = counted("window_bytes"), outside = counted("outside_bytes");
	for (uint32_t i = 0; i < n; i++) {
		VK(vkCreateImage(dev, &info, NULL, &t[i].image));
		target_bind(&t[i], &p, &dmabuf_export, ~0u);
		cmd = begin();
		paint(cmd, &p, &t[i], 1 + i % 3);
		submit_and_wait(cmd);
	}
	const uint64_t grew = counted("window_bytes") - inside, out = counted("outside_bytes") - outside;
	if (grew > 9u << 20 || out < n * frame)
		die("그림 %u장에 창이 %llu KB 늘고 창 밖은 %llu KB", n, (unsigned long long)grew >> 10, (unsigned long long)out >> 10);
	/* 다 그린 뒤에 읽는다: 메모리가 겹쳤으면 뒤에 그린 것이 덮었다 */
	for (uint32_t i = 0; i < n; i++) {
		cmd = begin();
		copy_out(cmd, &t[i], &b);
		submit_and_wait(cmd);
		check_picture(b.map, extent * 4, 1 + i % 3, "창 밖에 그린 것");
	}
	/* 한도를 넘으면 이 프로그램이 오류를 받고, 놓으면 같은 만큼 다시 잡힌다 */
	for (uint32_t round = 0; round < 3; round++) {
		VkResult ret = VK_SUCCESS;
		uint32_t got = 0;

		while (got < 256 && (ret = export_memory(frame, &more[got])) == VK_SUCCESS)
			got++;
		if (got == 256 || (ret != VK_ERROR_OUT_OF_DEVICE_MEMORY && ret != VK_ERROR_OUT_OF_HOST_MEMORY))
			die("%u장 더 잡은 뒤의 결과 %d", got, ret);
		counts[round] = got;
		for (uint32_t i = 0; i < got; i++)
			vkFreeMemory(dev, more[i], NULL);
	}
	if (counts[1] != counts[0] || counts[2] != counts[0])
		die("다시 잡히는 수가 줄어듦: %u, %u, %u", counts[0], counts[1], counts[2]);
	cmd = begin();
	copy_out(cmd, &t[0], &b);
	submit_and_wait(cmd);
	check_picture(b.map, extent * 4, 1, "한도에 걸린 뒤의 그림");
	report("INFO", "%.1fMB 그림 %u장: 창은 %llu KB, 창 밖은 %llu MB 늘었고 %u장 더 들어간 뒤 오류를 받음", frame / 1048576.0, n,
	       (unsigned long long)grew >> 10, (unsigned long long)out >> 20, counts[0]);
	for (uint32_t i = 0; i < n; i++)
		target_destroy(&t[i]);
	buffer_destroy(&b);
	painter_destroy(&p);
}

/* 새는 프로그램 하나가 다 가져간다 */
static void hog(void)
{
	uint32_t inside = 0, outside = 0;
	VkDeviceMemory mem;

	for (VkDeviceSize size = 8u << 20; size >= 4096; size /= 2) {
		const VkMemoryAllocateInfo alloc = {
			.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = size,
			.memoryTypeIndex = memory_type(~0u, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT |
							    VK_MEMORY_PROPERTY_HOST_COHERENT_BIT),
		};

		while (vkAllocateMemory(dev, &alloc, NULL, &mem) == VK_SUCCESS)
			inside++;
		while (export_memory(size, &mem) == VK_SUCCESS)
			outside++;
	}
	report("INFO", "HELD 창 %u번, 창 밖 %u번: 창 %llu KB (컴포지터의 몫 %llu KB), 창 밖 %llu KB", inside, outside,
	       (unsigned long long)counted("window_bytes") >> 10, (unsigned long long)counted("window_kept") >> 10,
	       (unsigned long long)counted("outside_bytes") >> 10);
	pause();
}

int main(int argc, char **argv)
{
	const uint32_t n = argc > 2 ? (uint32_t)atoi(argv[2]) : 1;

	mode = argc > 1 ? argv[1] : "";
	extent = argc > 3 ? (uint32_t)atoi(argv[3]) : 256;
	/* 결과 줄의 이름: 같은 시험 둘을 가르려고 */
	if (getenv("PT_STEP"))
		step = getenv("PT_STEP");
	if (!strcmp(mode, "poweroff")) {
		sync();
		return reboot(RB_POWER_OFF);
	}
	if (!strcmp(mode, "share-hidden")) {
		hidden = true;
		share();
		report("PASS", "두 프로그램이 창 밖의 dmabuf 를 GPU 로 읽고 되써 주고, CPU 로는 볼 수 없음");
		return 0;
	}
	if (!strcmp(mode, "share")) {
		share();
		report("PASS", "두 프로그램이 dmabuf 를 GPU·CPU 로 읽고 되써 줌");
		return 0;
	}
	open_device();
	if (!strcmp(mode, "compute")) {
		compute(n);
		report("PASS", "%u개 × %u번 모두 맞음", COUNT, n);
	} else if (!strcmp(mode, "triangle")) {
		triangle(n);
		report("PASS", "%dx%d × %u장, 모든 픽셀이 맞음", extent, extent, n);
	} else if (!strcmp(mode, "bench")) {
		for (uint32_t place = 0; place < 2; place++) {
			bench(place, n, 0);
			bench(place, n, 16000);
		}
		report("PASS", "마지막 장의 모든 픽셀이 맞음");
	} else if (!strcmp(mode, "loop")) {
		const double end = now() + n;
		uint32_t rounds = 0;

		for (; now() < end; rounds++) {
			compute(2);
			triangle(3);
		}
		report("PASS", "%u초 동안 %u번, 모두 맞음", n, rounds);
	} else if (!strcmp(mode, "windows")) {
		windows(n);
		report("PASS", "창의 자리를 쓰지 않고, 한도에 걸려도 그린 것이 그대로임");
	} else if (!strcmp(mode, "hog")) {
		hog();
	} else if (!strcmp(mode, "fill")) {
		fill();
		report("PASS", "가득 차면 오류를 받고, 놓으면 다시 잡힘");
	} else {
		fprintf(stderr, "vktest compute|triangle|bench|loop|share|share-hidden|windows|hog|fill [수] [그림의 한 변]\n");
		return 2;
	}
	close_device();
	return 0;
}
