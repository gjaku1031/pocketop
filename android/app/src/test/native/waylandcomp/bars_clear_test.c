/* 컴포지터 vk_present.c 의 record_bars_clear 시험. DroidDeck tools/tests/scene_clear_harness.c 의 bars-clear 경우
 * (40d0e756c, #4291) 를 옮겼다 (GPL-3.0). 화면을 다 덮는 그림이면 검은 이미지 없이도 지우기를 빼고(1),
 * 덜 덮는 그림이면 검은 이미지가 있을 때만 가장자리를 칠하고 없으면 통째 지우기로 돌려보내는지(0) 본다. */
#include <assert.h>
#include <stdint.h>
#include <stdio.h>
#include <vulkan/vulkan_core.h>

#define BLACK_DIM 16
static VkExtent2D g_extent;
static int g_black_state;
static VkImage g_black_img;
static int blits, regions;
static void fake_blit(VkCommandBuffer cmd, VkImage src, VkImageLayout sl, VkImage dst, VkImageLayout dl, uint32_t n,
                      const VkImageBlit *r, VkFilter f) {
    assert(src == g_black_img);
    blits++;
    regions += (int)n;
}
static struct { void (*CmdBlitImage)(VkCommandBuffer, VkImage, VkImageLayout, VkImage, VkImageLayout, uint32_t,
                                     const VkImageBlit *, VkFilter); } g_vk = {fake_blit};

#include "record_bars_clear.inc"

int main(void) {
    VkCommandBuffer cmd = (VkCommandBuffer)(uintptr_t)1;
    VkImage target = (VkImage)(uintptr_t)4;
    g_black_img = (VkImage)(uintptr_t)9;
    g_extent = (VkExtent2D){8, 6};
    VkImageBlit full = {.dstOffsets = {{0, 0, 0}, {8, 6, 1}}};
    VkImageBlit partial = {.dstOffsets = {{1, 1, 0}, {7, 5, 1}}};

    /* 검은 이미지가 없을 때: 다 덮으면 지우지 않고, 덜 덮으면 통째 지우기로 */
    g_black_state = 0;
    assert(record_bars_clear(cmd, target, &full) == 1);
    assert(record_bars_clear(cmd, target, &partial) == 0);
    g_black_state = -1;
    assert(record_bars_clear(cmd, target, &full) == 1);
    assert(record_bars_clear(cmd, target, &partial) == 0);
    assert(blits == 0);
    assert(record_bars_clear(cmd, target, NULL) == 0);

    /* 검은 이미지가 있을 때 (평소): 상류 고침 전과 같다. 다 덮으면 1, 덜 덮으면 가장자리 넷을 칠하고 1 */
    g_black_state = 1;
    assert(record_bars_clear(cmd, target, &full) == 1 && blits == 0);
    assert(record_bars_clear(cmd, target, &partial) == 1 && blits == 1 && regions == 4);
    VkImageBlit outside = {.dstOffsets = {{9, 9, 0}, {12, 12, 1}}};
    assert(record_bars_clear(cmd, target, &outside) == 0 && blits == 1);
    puts("bars_clear: ok");
    return 0;
}
