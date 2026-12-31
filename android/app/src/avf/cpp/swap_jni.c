// vm.PhoneSwap 의 짝: 우분투의 스왑을 이 프로세스의 메모리에 담는다. 하는 일은 vm/swap/swap_host.c 에 있다.
#include <errno.h>
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>

#include "pocketop_jni.h"
#include "pocketop_swap_proto.h"
#include "swap_host.h"

#define MB_PAGES (1048576u / PS_PAGE)

struct held {
    void* area;
    uint32_t pages;
    struct ps_stats stats;
};

static uint64_t get(const uint64_t* at) { return __atomic_load_n(at, __ATOMIC_RELAXED); }

// 창의 at 에 있는 자리를 연다. 답은 손잡이, 안 되면 -errno
JNIEXPORT jlong JNICALL POCKETOP_JNI(vm_PhoneSwap_nativeOpen)(JNIEnv* env, jclass c, jint window, jlong at, jint mb) {
    (void)env; (void)c;
    struct held* h = calloc(1, sizeof *h);
    if (!h) return -ENOMEM;
    h->area = mmap(NULL, PS_AREA_MIN, PROT_READ | PROT_WRITE, MAP_SHARED, window, at);
    if (h->area == MAP_FAILED) {
        const int e = errno;
        free(h);
        return -e;
    }
    h->pages = (uint32_t)mb * MB_PAGES;
    return (jlong)(intptr_t)h;
}

// 게스트가 끊을 때까지 돈다. 답은 스스로 그만둔 까닭, 게스트가 끊었으면 null
JNIEXPORT jstring JNICALL POCKETOP_JNI(vm_PhoneSwap_nativeServe)(JNIEnv* env, jclass c, jlong handle, jint fd, jint spin_us, jint full_wait_ms) {
    (void)c;
    struct held* h = (struct held*)(intptr_t)handle;
    const struct ps_opts opts = {.spin_us = spin_us, .full_wait_ms = full_wait_ms};
    const char* why = ps_host_run(fd, h->area, h->pages, &opts, &h->stats);
    return why ? (*env)->NewStringUTF(env, why) : NULL;
}

JNIEXPORT void JNICALL POCKETOP_JNI(vm_PhoneSwap_nativeLimit)(JNIEnv* env, jclass c, jlong handle, jint mb) {
    (void)env; (void)c;
    __atomic_store_n(&((struct held*)(intptr_t)handle)->stats.limit_pages, (uint64_t)mb * MB_PAGES, __ATOMIC_RELAXED);
}

// 담은 지 after_ms 가 지난 것을 폰의 zram 으로 보낸다. 0 이면 보내지 않는다
JNIEXPORT void JNICALL POCKETOP_JNI(vm_PhoneSwap_nativeSend)(JNIEnv* env, jclass c, jlong handle, jint after_ms) {
    (void)env; (void)c;
    __atomic_store_n(&((struct held*)(intptr_t)handle)->stats.send_after_ms, (uint64_t)after_ms, __ATOMIC_RELAXED);
}

// 이 프로세스가 폰의 zram 에 둔 것 (MB)
static jint out_mb(void) {
    char line[128];
    long kb = 0;
    FILE* f = fopen("/proc/self/status", "re");
    if (!f) return 0;
    while (fgets(line, sizeof line, f) && sscanf(line, "VmSwap: %ld", &kb) != 1) { }
    fclose(f);
    return (jint)(kb / 1024);
}

// {담은 것(MB), 붙었는지, 더 담지 않는지, zram 에 나가 있는 것(MB)}
JNIEXPORT void JNICALL POCKETOP_JNI(vm_PhoneSwap_nativeLook)(JNIEnv* env, jclass c, jlong handle, jintArray out) {
    (void)c;
    const struct ps_stats* s = &((struct held*)(intptr_t)handle)->stats;
    const jint v[4] = {(jint)((get(&s->touched_pages) + MB_PAGES - 1) / MB_PAGES), (jint)get(&s->joined), (jint)get(&s->full), out_mb()};
    (*env)->SetIntArrayRegion(env, out, 0, 4, v);
}

JNIEXPORT void JNICALL POCKETOP_JNI(vm_PhoneSwap_nativeClose)(JNIEnv* env, jclass c, jlong handle) {
    (void)env; (void)c;
    struct held* h = (struct held*)(intptr_t)handle;
    munmap(h->area, PS_AREA_MIN);
    free(h);
}
