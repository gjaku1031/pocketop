/* SPDX-License-Identifier: MIT */
/*
 * 게스트의 GPU 가 NV12 의 둘째 면(색)을 제자리에서 읽는지 가른다 (docs/UPSTREAM.md U-35). 영상도 데몬도 필요 없고, 폰의 우분투에서 보통
 * 사용자로 10초 안에 끝난다. 영상 드라이버가 그림을 두는 것과 같은 자원 하나에 NV12 를 적고
 *   1) CPU 로 되읽고  2) 둘째 면을 Vulkan 이미지로 들여 읽고(들이는 크기와 offset 을 넘기는 법을 바꿔 가며)  3) Chrome 처럼 EGL 로 NV12 를 들여 그린다.
 */
#define VK_NO_PROTOTYPES
#include <dlfcn.h>
#include <fcntl.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>
#include <vulkan/vulkan_core.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>
#include <GLES2/gl2ext.h>

enum { W = 1920, H = 1080, PITCH = 2048, ROWS = 1088, UV = PITCH * ROWS, SIZE = UV + PITCH * ROWS / 2 };
#define NV12 0x3231564eu

static int bad; /* 틀린 것의 수. 하나라도 있으면 끝난 값이 1 이다 */

static PFN_vkGetInstanceProcAddr gip;
static VkInstance inst;
static VkPhysicalDevice phys;
static VkDevice dev;
static VkQueue queue;
static VkCommandPool pool;
static int blob = -1;
#define I(n) ((PFN_##n)gip(inst, #n))
#define D(n) ((PFN_##n)I(vkGetDeviceProcAddr)(dev, #n))

static int make_blob(void)
{
    struct { uint32_t mem, flags, handle, res; uint64_t size; uint32_t pad, cmd_size; uint64_t cmd, id; } c = { .mem = 2, .flags = 6, .size = SIZE };
    struct { uint32_t handle, flags; int32_t fd; } p = { .flags = O_CLOEXEC | O_RDWR };
    const int fd = open("/dev/dri/renderD128", O_RDWR | O_CLOEXEC);

    if (fd < 0 || ioctl(fd, _IOC(_IOC_READ | _IOC_WRITE, 'd', 0x4a, sizeof(c)), &c)) { perror("blob"); return -1; }
    p.handle = c.handle;
    if (ioctl(fd, _IOC(_IOC_READ | _IOC_WRITE, 'd', 0x2d, sizeof(p)), &p)) { perror("prime"); return -1; }
    return p.fd;
}

static uint32_t type_of(uint32_t bits, VkMemoryPropertyFlags want)
{
    VkPhysicalDeviceMemoryProperties m;
    I(vkGetPhysicalDeviceMemoryProperties)(phys, &m);
    for (uint32_t i = 0; i < m.memoryTypeCount; i++)
        if (bits >> i & 1 && (m.memoryTypes[i].propertyFlags & want) == want) return i;
    return want ? type_of(bits, 0) : 0;
}

/* CPU 가 보는 버퍼 */
static VkBuffer staging(uint8_t **map)
{
    const VkBufferCreateInfo bi = { .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, .size = SIZE, .usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT };
    VkBuffer b; VkMemoryRequirements r; VkDeviceMemory m;
    D(vkCreateBuffer)(dev, &bi, NULL, &b); D(vkGetBufferMemoryRequirements)(dev, b, &r);
    const VkMemoryAllocateInfo ai = { .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = r.size,
        .memoryTypeIndex = type_of(r.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT) };
    if (D(vkAllocateMemory)(dev, &ai, NULL, &m)) { printf("FAIL staging\n"); exit(1); }
    D(vkBindBufferMemory)(dev, b, m, 0); D(vkMapMemory)(dev, m, 0, VK_WHOLE_SIZE, 0, (void **)map);
    return b;
}

static VkResult import(uint32_t bits, VkDeviceSize size, VkImage dedicated, VkDeviceMemory *m)
{
    VkMemoryFdPropertiesKHR p = { .sType = VK_STRUCTURE_TYPE_MEMORY_FD_PROPERTIES_KHR };
    D(vkGetMemoryFdPropertiesKHR)(dev, VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT, blob, &p);
    const VkMemoryDedicatedAllocateInfo di = { .sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO, .image = dedicated };
    const VkImportMemoryFdInfoKHR ii = { .sType = VK_STRUCTURE_TYPE_IMPORT_MEMORY_FD_INFO_KHR, .pNext = dedicated ? &di : NULL,
        .handleType = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT, .fd = fcntl(blob, F_DUPFD_CLOEXEC, 0) };
    const VkMemoryAllocateInfo ai = { .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .pNext = &ii, .allocationSize = size, .memoryTypeIndex = type_of(bits & p.memoryTypeBits, 0) };
    return D(vkAllocateMemory)(dev, &ai, NULL, m);
}

static VkCommandBuffer begin(void)
{
    const VkCommandBufferAllocateInfo ai = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, .commandPool = pool, .commandBufferCount = 1 };
    const VkCommandBufferBeginInfo bi = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO, .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT };
    VkCommandBuffer c;
    D(vkAllocateCommandBuffers)(dev, &ai, &c); D(vkBeginCommandBuffer)(c, &bi);
    return c;
}

static void end(VkCommandBuffer c)
{
    const VkMemoryBarrier mb = { .sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER, .srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT, .dstAccessMask = VK_ACCESS_HOST_READ_BIT | VK_ACCESS_MEMORY_READ_BIT };
    const VkSubmitInfo si = { .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO, .commandBufferCount = 1, .pCommandBuffers = &c };
    D(vkCmdPipelineBarrier)(c, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT | VK_PIPELINE_STAGE_HOST_BIT, 0, 1, &mb, 0, NULL, 0, NULL);
    D(vkEndCommandBuffer)(c);
    VkResult r = D(vkQueueSubmit)(queue, 1, &si, VK_NULL_HANDLE);
    if (!r) r = D(vkQueueWaitIdle)(queue);
    if (r) { bad++; printf("FAIL submit %d\n", r); }
}

static VkBuffer shared; /* 자원 전체를 버퍼로 */

static void write_all(VkBuffer from) { VkCommandBuffer c = begin(); D(vkCmdCopyBuffer)(c, from, shared, 1, &(VkBufferCopy){ .size = SIZE }); end(c); }

/* 둘째 면을 이미지로 들여 읽는다. full: 들이는 크기를 자원 전체로, bind: offset 을 이미지가 아니라 묶는 자리로 넘김, ded: 이미지 몫의 메모리라고 알림 */
static void image_case(const char *name, VkFormat f, uint32_t w, uint32_t h, uint32_t at, bool full, bool bind, bool ded, VkBuffer back, uint8_t *map, const uint8_t *want)
{
    const VkSubresourceLayout pl = { .offset = bind ? 0 : at, .rowPitch = PITCH };
    const VkImageDrmFormatModifierExplicitCreateInfoEXT mod = { .sType = VK_STRUCTURE_TYPE_IMAGE_DRM_FORMAT_MODIFIER_EXPLICIT_CREATE_INFO_EXT, .drmFormatModifierPlaneCount = 1, .pPlaneLayouts = &pl };
    const VkExternalMemoryImageCreateInfo ext = { .sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO, .pNext = &mod, .handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT };
    const VkImageCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, .pNext = &ext, .imageType = VK_IMAGE_TYPE_2D, .format = f, .extent = { w, h, 1 }, .mipLevels = 1, .arrayLayers = 1,
        .samples = 1, .tiling = VK_IMAGE_TILING_DRM_FORMAT_MODIFIER_EXT, .usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT };
    const uint32_t bpp = f == VK_FORMAT_R8_UNORM ? 1 : 2;
    VkImage img; VkDeviceMemory m; VkResult r = D(vkCreateImage)(dev, &ci, NULL, &img);
    if (r) { bad++; printf("%s: FAIL 이미지를 못 만듦 %d\n", name, r); return; }
    VkMemoryDedicatedRequirements dr = { .sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_REQUIREMENTS };
    VkMemoryRequirements2 q = { .sType = VK_STRUCTURE_TYPE_MEMORY_REQUIREMENTS_2, .pNext = &dr };
    D(vkGetImageMemoryRequirements2)(dev, &(VkImageMemoryRequirementsInfo2){ .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_REQUIREMENTS_INFO_2, .image = img }, &q);
    VkSubresourceLayout got = { 0 };
    D(vkGetImageSubresourceLayout)(dev, img, &(VkImageSubresource){ .aspectMask = VK_IMAGE_ASPECT_MEMORY_PLANE_0_BIT_EXT }, &got);
    const VkDeviceSize need = q.memoryRequirements.size, size = full ? SIZE : need;
    r = import(q.memoryRequirements.memoryTypeBits, size, ded ? img : VK_NULL_HANDLE, &m);
    if (!r) r = D(vkBindImageMemory)(dev, img, m, bind ? at : 0);
    if (r) { bad++; printf("%s: FAIL 못 들임 %d (크기 %llu)\n", name, r, (unsigned long long)size); return; }
    memset(map, 0xee, SIZE);
    VkCommandBuffer c = begin();
    const VkImageMemoryBarrier b = { .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, .dstAccessMask = VK_ACCESS_TRANSFER_READ_BIT, .oldLayout = VK_IMAGE_LAYOUT_GENERAL, .newLayout = VK_IMAGE_LAYOUT_GENERAL,
        .srcQueueFamilyIndex = VK_QUEUE_FAMILY_FOREIGN_EXT, .dstQueueFamilyIndex = 0, .image = img, .subresourceRange = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 } };
    D(vkCmdPipelineBarrier)(c, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, NULL, 0, NULL, 1, &b);
    D(vkCmdCopyImageToBuffer)(c, img, VK_IMAGE_LAYOUT_GENERAL, back, 1, &(VkBufferImageCopy){ .imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, .imageExtent = { w, h, 1 } });
    end(c);
    size_t same = 0, zero = 0, first = 0, all = (size_t)w * h * bpp;
    for (size_t y = 0, i = 0; y < h; y++)
        for (size_t x = 0; x < w * bpp; x++, i++) { same += map[i] == want[at + y * PITCH + x]; zero += !map[i]; first += map[i] == want[y * PITCH + x]; }
    bad += same != all;
    printf("%-34s %s 같음 %5.1f%% 0 인 것 %5.1f%% 첫 면과 같음 %5.1f%% | 달라는 크기 %llu 맞춤 %llu 전용 %d/%d 들인 크기 %llu, 되물은 offset %llu pitch %llu\n", name, same == all ? "PASS" : "FAIL", same * 100. / all, zero * 100. / all,
           first * 100. / all, (unsigned long long)need, (unsigned long long)q.memoryRequirements.alignment, dr.requiresDedicatedAllocation, dr.prefersDedicatedAllocation, (unsigned long long)size, (unsigned long long)got.offset, (unsigned long long)got.rowPitch);
    fflush(stdout);
    D(vkDestroyImage)(dev, img, NULL); D(vkFreeMemory)(dev, m, NULL);
}

static void modifiers(VkFormat f, const char *name)
{
    VkDrmFormatModifierPropertiesEXT p[32];
    VkDrmFormatModifierPropertiesListEXT l = { .sType = VK_STRUCTURE_TYPE_DRM_FORMAT_MODIFIER_PROPERTIES_LIST_EXT, .drmFormatModifierCount = 32, .pDrmFormatModifierProperties = p };
    VkFormatProperties2 fp = { .sType = VK_STRUCTURE_TYPE_FORMAT_PROPERTIES_2, .pNext = &l };
    I(vkGetPhysicalDeviceFormatProperties2)(phys, f, &fp);
    printf("%s: 수정자 %u개", name, l.drmFormatModifierCount);
    for (uint32_t i = 0; i < l.drmFormatModifierCount; i++) printf(" [%#llx 면 %u 0x%x]", (unsigned long long)p[i].drmFormatModifier, p[i].drmFormatModifierPlaneCount, p[i].drmFormatModifierTilingFeatures);
    printf("\n");
}

static bool vk(void)
{
    void *lib = dlopen("libvulkan.so.1", RTLD_NOW);
    if (!lib) { printf("FAIL libvulkan.so.1 이 없음\n"); return false; }
    gip = (PFN_vkGetInstanceProcAddr)dlsym(lib, "vkGetInstanceProcAddr");
    const VkApplicationInfo app = { .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO, .apiVersion = VK_API_VERSION_1_2 };
    const VkInstanceCreateInfo ici = { .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app };
    if (((PFN_vkCreateInstance)gip(NULL, "vkCreateInstance"))(&ici, NULL, &inst)) { printf("FAIL vkCreateInstance\n"); return false; }
    uint32_t n = 8; VkPhysicalDevice all[8]; VkPhysicalDeviceProperties pr;
    I(vkEnumeratePhysicalDevices)(inst, &n, all);
    for (uint32_t i = 0; i < n && !phys; i++) { I(vkGetPhysicalDeviceProperties)(all[i], &pr); if (strstr(pr.deviceName, "Venus")) phys = all[i]; }
    if (!phys) { printf("FAIL Venus 장치가 없음\n"); return false; }
    printf("장치 %s\n", pr.deviceName);
    const char *ext[] = { "VK_KHR_external_memory_fd", "VK_EXT_external_memory_dma_buf", "VK_EXT_image_drm_format_modifier", "VK_EXT_queue_family_foreign" };
    const float one = 1;
    const VkDeviceQueueCreateInfo qi = { .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .queueCount = 1, .pQueuePriorities = &one };
    const VkDeviceCreateInfo di = { .sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, .queueCreateInfoCount = 1, .pQueueCreateInfos = &qi, .enabledExtensionCount = 4, .ppEnabledExtensionNames = ext };
    const VkResult r = I(vkCreateDevice)(phys, &di, NULL, &dev);
    if (r) { printf("FAIL vkCreateDevice %d\n", r); return false; }
    D(vkGetDeviceQueue)(dev, 0, 0, &queue);
    D(vkCreateCommandPool)(dev, &(VkCommandPoolCreateInfo){ .sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO }, NULL, &pool);
    const VkExternalMemoryBufferCreateInfo eb = { .sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_BUFFER_CREATE_INFO, .handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT };
    const VkBufferCreateInfo bi = { .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, .pNext = &eb, .size = SIZE, .usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT };
    VkMemoryRequirements q; VkDeviceMemory m;
    D(vkCreateBuffer)(dev, &bi, NULL, &shared); D(vkGetBufferMemoryRequirements)(dev, shared, &q);
    if (import(q.memoryTypeBits, SIZE, VK_NULL_HANDLE, &m) || D(vkBindBufferMemory)(dev, shared, m, 0)) { printf("FAIL 자원을 버퍼로 못 들임\n"); return false; }
    return true;
}

/* Chrome 이 하는 것: NV12 한 장을 EGL 그림으로, 바깥 텍스처로 읽어 그린다 */
static void egl(void)
{
    void *el = dlopen("libEGL.so.1", RTLD_NOW), *gl = dlopen("libGLESv2.so.2", RTLD_NOW);
    if (!el || !gl) { bad++; printf("FAIL EGL 이나 GLESv2 가 없음\n"); return; }
#define E(n) __typeof__(n) *p_##n = dlsym(el, #n)
#define G(n) __typeof__(n) *p_##n = dlsym(gl, #n)
    E(eglGetProcAddress); E(eglInitialize); E(eglBindAPI); E(eglChooseConfig); E(eglCreateContext); E(eglMakeCurrent); E(eglGetError);
    G(glCreateShader); G(glShaderSource); G(glCompileShader); G(glCreateProgram); G(glAttachShader); G(glLinkProgram); G(glUseProgram); G(glGenTextures); G(glBindTexture); G(glTexParameteri);
    G(glTexImage2D); G(glGenFramebuffers); G(glBindFramebuffer); G(glFramebufferTexture2D); G(glViewport); G(glVertexAttribPointer); G(glEnableVertexAttribArray); G(glDrawArrays); G(glReadPixels);
    G(glGetError); G(glGetString); G(glBindAttribLocation);
    PFNEGLGETPLATFORMDISPLAYEXTPROC get = (void *)p_eglGetProcAddress("eglGetPlatformDisplayEXT");
    PFNEGLCREATEIMAGEKHRPROC create = (void *)p_eglGetProcAddress("eglCreateImageKHR");
    PFNGLEGLIMAGETARGETTEXTURE2DOESPROC target = (void *)p_eglGetProcAddress("glEGLImageTargetTexture2DOES");
    EGLDisplay d = get(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, NULL);
    EGLConfig cfg = NULL; EGLint n;
    if (!p_eglInitialize(d, NULL, NULL)) { bad++; printf("FAIL eglInitialize\n"); return; }
    p_eglBindAPI(EGL_OPENGL_ES_API); p_eglChooseConfig(d, (EGLint[]){ EGL_SURFACE_TYPE, 0, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_NONE }, &cfg, 1, &n);
    EGLContext ctx = p_eglCreateContext(d, cfg, EGL_NO_CONTEXT, (EGLint[]){ EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE });
    if (!p_eglMakeCurrent(d, EGL_NO_SURFACE, EGL_NO_SURFACE, ctx)) { bad++; printf("FAIL eglMakeCurrent\n"); return; }
    printf("GL %s\n", (const char *)p_glGetString(GL_RENDERER));
    const EGLint at[] = { EGL_WIDTH, W, EGL_HEIGHT, H, EGL_LINUX_DRM_FOURCC_EXT, NV12, EGL_DMA_BUF_PLANE0_FD_EXT, blob, EGL_DMA_BUF_PLANE0_OFFSET_EXT, 0, EGL_DMA_BUF_PLANE0_PITCH_EXT, PITCH,
        EGL_DMA_BUF_PLANE0_MODIFIER_LO_EXT, 0, EGL_DMA_BUF_PLANE0_MODIFIER_HI_EXT, 0, EGL_DMA_BUF_PLANE1_FD_EXT, blob, EGL_DMA_BUF_PLANE1_OFFSET_EXT, UV, EGL_DMA_BUF_PLANE1_PITCH_EXT, PITCH,
        EGL_DMA_BUF_PLANE1_MODIFIER_LO_EXT, 0, EGL_DMA_BUF_PLANE1_MODIFIER_HI_EXT, 0, EGL_NONE };
    EGLImageKHR img = create(d, EGL_NO_CONTEXT, EGL_LINUX_DMA_BUF_EXT, NULL, at);
    if (!img) { bad++; printf("FAIL eglCreateImage 0x%x\n", p_eglGetError()); return; }
    const char *vs = "attribute vec2 p; varying vec2 t; void main() { t = p * .5 + .5; gl_Position = vec4(p, 0, 1); }";
    const char *fs = "#extension GL_OES_EGL_image_external : require\nprecision mediump float; uniform samplerExternalOES s; varying vec2 t; void main() { gl_FragColor = texture2D(s, t); }";
    const GLuint prog = p_glCreateProgram(), v = p_glCreateShader(GL_VERTEX_SHADER), f = p_glCreateShader(GL_FRAGMENT_SHADER);
    p_glShaderSource(v, 1, &vs, NULL); p_glCompileShader(v); p_glShaderSource(f, 1, &fs, NULL); p_glCompileShader(f);
    p_glAttachShader(prog, v); p_glAttachShader(prog, f); p_glBindAttribLocation(prog, 0, "p"); p_glLinkProgram(prog); p_glUseProgram(prog);
    GLuint tex[2], fb;
    p_glGenTextures(2, tex); p_glBindTexture(GL_TEXTURE_2D, tex[0]); p_glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 64, 64, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
    p_glGenFramebuffers(1, &fb); p_glBindFramebuffer(GL_FRAMEBUFFER, fb); p_glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex[0], 0);
    p_glBindTexture(GL_TEXTURE_EXTERNAL_OES, tex[1]); target(GL_TEXTURE_EXTERNAL_OES, img);
    p_glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, GL_LINEAR); p_glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    static const float quad[] = { -1, -1, 1, -1, -1, 1, 1, 1 };
    p_glViewport(0, 0, 64, 64); p_glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, quad); p_glEnableVertexAttribArray(0); p_glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    uint8_t px[4] = { 0 };
    p_glReadPixels(32, 32, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, px);
    const bool red = px[0] > 200 && px[1] < 40 && px[2] < 40;
    bad += !red;
    printf("EGL NV12: 빨강을 그리면 %u %u %u (GL 오류 0x%x) %s\n", px[0], px[1], px[2], p_glGetError(), red ? "PASS" : px[1] > px[0] ? "FAIL 초록: 색 면을 0 으로 읽음" : "FAIL");
}

int main(void)
{
    uint8_t *in, *back;
    setvbuf(stdout, NULL, _IOLBF, 0);
    if ((blob = make_blob()) < 0 || !vk()) return 1;
    VkBuffer sin = staging(&in), sback = staging(&back);
    for (uint32_t i = 0; i < SIZE; i++) in[i] = (uint8_t)(1 + (i * 2654435761u >> 24) % 255);
    write_all(sin);
    memset(back, 0, SIZE);
    VkCommandBuffer c = begin(); D(vkCmdCopyBuffer)(c, shared, sback, 1, &(VkBufferCopy){ .size = SIZE }); end(c);
    const bool kept = !memcmp(in, back, SIZE);
    bad += !kept;
    printf("자원 전체를 버퍼로 되읽기: %s\n", kept ? "PASS" : "FAIL");
    modifiers(VK_FORMAT_R8_UNORM, "R8"); modifiers(VK_FORMAT_R8G8_UNORM, "R8G8"); modifiers(VK_FORMAT_G8_B8R8_2PLANE_420_UNORM, "G8_B8R8");
#define CASE(name, ...) image_case(name, __VA_ARGS__, sback, back, in)
    CASE("Y 면", VK_FORMAT_R8_UNORM, W, H, 0, false, false, false);
    CASE("UV 면 (Mesa 가 하는 대로)", VK_FORMAT_R8G8_UNORM, W / 2, H / 2, UV, false, false, false);
    CASE("UV 면 (전용으로)", VK_FORMAT_R8G8_UNORM, W / 2, H / 2, UV, false, false, true);
    CASE("UV 면, 자원 전체를 들임", VK_FORMAT_R8G8_UNORM, W / 2, H / 2, UV, true, false, false);
    CASE("UV 면, 묶는 자리로 옮김", VK_FORMAT_R8G8_UNORM, W / 2, H / 2, UV, true, true, false);
    memset(in, 81, UV);
    for (uint32_t i = UV; i < SIZE; i += 2) { in[i] = 90; in[i + 1] = 240; }
    write_all(sin);
    egl();
    return bad != 0;
}
