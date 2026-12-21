/* 컴포지터 vk_present.c 의 create_device 시험. DroidDeck tools/tests/test_vk_compositor_queue_priority.py
 * (b596b83bd #3378, ef7b956a6 #3808) 의 하니스를 옮겼다 (GPL-3.0). 높은 큐 우선순위를 청하고, 드라이버가 그것만
 * 거절하면 기본 우선순위로 한 번 더 만들며, 다른 실패는 그대로 돌려주는지 본다. KGSL 우선순위는 Vulkan 요청과
 * 함께만 올리고 vkCreateDevice 가 끝나면 늘 0 으로 돌리는지도 본다. */
#include <assert.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <vulkan/vulkan_core.h>

#define VKP_KGSL_PRIORITY 4
static VkPhysicalDevice g_pd = (VkPhysicalDevice)(uintptr_t)7;
static VkDevice g_dev;
static int calls, logs, high_seen[4];
static uint32_t kgsl_seen[4], kgsl_now = 99;
static VkResult answers[4];

static void adrenotools_set_context_priority(uint32_t priority) { kgsl_now = priority; }
static VkResult fake_create(VkPhysicalDevice pd, const VkDeviceCreateInfo *dci, const VkAllocationCallbacks *alloc,
                            VkDevice *out) {
    assert(pd == g_pd && !alloc && dci->queueCreateInfoCount == 1);
    const VkDeviceQueueGlobalPriorityCreateInfoEXT *gp = dci->pQueueCreateInfos[0].pNext;
    if (gp) assert(gp->sType == VK_STRUCTURE_TYPE_DEVICE_QUEUE_GLOBAL_PRIORITY_CREATE_INFO_EXT && !gp->pNext);
    high_seen[calls] = gp ? (int)gp->globalPriority : VK_QUEUE_GLOBAL_PRIORITY_MEDIUM_EXT;
    kgsl_seen[calls] = kgsl_now;
    const VkResult r = answers[calls++];
    if (r == VK_SUCCESS) *out = (VkDevice)(uintptr_t)42;
    return r;
}
static struct { PFN_vkCreateDevice CreateDevice; } g_vk = {fake_create};
static const char *vk_result_name(VkResult r) { return "result"; }
static void droiddeck_log(const char *tag, const char *fmt, ...) { logs++; }

#include "create_device.inc"

static VkDeviceQueueCreateInfo qci;
static VkDeviceCreateInfo dci = {.queueCreateInfoCount = 1, .pQueueCreateInfos = &qci};

static VkResult run(int *high, VkResult first, VkResult second) {
    calls = logs = 0;
    g_dev = VK_NULL_HANDLE;
    kgsl_now = 99;
    answers[0] = first;
    answers[1] = second;
    high_seen[0] = high_seen[1] = 0;
    kgsl_seen[0] = kgsl_seen[1] = 77;
    const VkResult r = create_device(&dci, &qci, high);
    assert(qci.pNext == NULL);
    assert(kgsl_now == 0);
    return r;
}

int main(void) {
    const VkDevice made = (VkDevice)(uintptr_t)42;
    int high = 1;
    /* 받아 줌: 한 번에, 높은 우선순위로 */
    assert(run(&high, VK_SUCCESS, -99) == VK_SUCCESS);
    assert(calls == 1 && high_seen[0] == VK_QUEUE_GLOBAL_PRIORITY_HIGH_EXT && high == 1 && logs == 0 && g_dev == made);
    assert(kgsl_seen[0] == VKP_KGSL_PRIORITY);

    /* 우선순위만 거절: 기본으로 다시, 한 줄 남김 */
    high = 1;
    assert(run(&high, VK_ERROR_NOT_PERMITTED_EXT, VK_SUCCESS) == VK_SUCCESS);
    assert(calls == 2 && high_seen[0] == VK_QUEUE_GLOBAL_PRIORITY_HIGH_EXT);
    assert(high_seen[1] == VK_QUEUE_GLOBAL_PRIORITY_MEDIUM_EXT && high == 0 && logs == 1 && g_dev == made);
    assert(kgsl_seen[0] == VKP_KGSL_PRIORITY && kgsl_seen[1] == 0);

    /* 우선순위 확장이 없는 드라이버: 고침 전과 같이 한 번, 기본으로 */
    assert(run(&high, VK_SUCCESS, -99) == VK_SUCCESS);
    assert(calls == 1 && high_seen[0] == VK_QUEUE_GLOBAL_PRIORITY_MEDIUM_EXT && logs == 0 && kgsl_seen[0] == 0);

    /* 다른 실패는 다시 하지 않고 그대로 */
    high = 1;
    assert(run(&high, VK_ERROR_OUT_OF_HOST_MEMORY, VK_SUCCESS) == VK_ERROR_OUT_OF_HOST_MEMORY);
    assert(calls == 1 && high == 1 && logs == 0 && g_dev == VK_NULL_HANDLE);
    high = 1;
    assert(run(&high, VK_ERROR_INITIALIZATION_FAILED, VK_SUCCESS) == VK_ERROR_INITIALIZATION_FAILED);
    assert(calls == 1 && high == 1 && logs == 0 && g_dev == VK_NULL_HANDLE);

    /* 거절 뒤 기본도 실패: 그 실패를 돌려주고 high 는 그대로 (LSFG 없이 다시 할 때 우선순위를 또 청한다) */
    high = 1;
    assert(run(&high, VK_ERROR_NOT_PERMITTED_EXT, VK_ERROR_FEATURE_NOT_PRESENT) == VK_ERROR_FEATURE_NOT_PRESENT);
    assert(calls == 2 && high == 1 && logs == 0);

    high = 0;
    assert(run(&high, VK_ERROR_INITIALIZATION_FAILED, VK_SUCCESS) == VK_ERROR_INITIALIZATION_FAILED);
    assert(calls == 1 && high_seen[0] == VK_QUEUE_GLOBAL_PRIORITY_MEDIUM_EXT && logs == 0);
    puts("queue_priority: ok");
    return 0;
}
