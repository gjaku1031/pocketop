// screen.cpp 와 hint.cpp 가 쓰는 안드로이드의 함수 가운데 쓰는 것만. 몸은 screen_test.cpp 의 가짜 SurfaceFlinger 와 가짜 힌트 서비스다.
#pragma once
#include <cstddef>
#include <cstdint>

extern "C" {
struct AHardwareBuffer;
struct AHardwareBuffer_Desc {
    uint32_t width, height, layers, format;
    uint64_t usage;
    uint32_t stride, rfu0;
    uint64_t rfu1;
};
enum { AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM = 1 };
constexpr uint64_t AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT = 1, AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE = 2, AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY = 4,
                   AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN = 8;
int AHardwareBuffer_allocate(const AHardwareBuffer_Desc*, AHardwareBuffer**);
void AHardwareBuffer_release(AHardwareBuffer*);

struct ANativeWindow;
enum { ANATIVEWINDOW_FRAME_RATE_COMPATIBILITY_FIXED_SOURCE = 1, ANATIVEWINDOW_CHANGE_FRAME_RATE_ALWAYS = 1 };

struct ASurfaceControl;
struct ASurfaceTransaction;
struct ASurfaceTransactionStats;
enum { ASURFACE_TRANSACTION_VISIBILITY_SHOW = 1, ASURFACE_TRANSACTION_TRANSPARENCY_OPAQUE = 2 };
using ASurfaceTransaction_OnCommit = void (*)(void* context, ASurfaceTransactionStats*);
ASurfaceControl* ASurfaceControl_createFromWindow(ANativeWindow*, const char*);
void ASurfaceControl_release(ASurfaceControl*);
ASurfaceTransaction* ASurfaceTransaction_create();
void ASurfaceTransaction_delete(ASurfaceTransaction*);
void ASurfaceTransaction_apply(ASurfaceTransaction*);
void ASurfaceTransaction_reparent(ASurfaceTransaction*, ASurfaceControl*, ASurfaceControl*);
void ASurfaceTransaction_setScale(ASurfaceTransaction*, ASurfaceControl*, float, float);
void ASurfaceTransaction_setPosition(ASurfaceTransaction*, ASurfaceControl*, int32_t, int32_t);
void ASurfaceTransaction_setVisibility(ASurfaceTransaction*, ASurfaceControl*, int);
void ASurfaceTransaction_setBufferTransparency(ASurfaceTransaction*, ASurfaceControl*, int);
void ASurfaceTransaction_setFrameRateWithChangeStrategy(ASurfaceTransaction*, ASurfaceControl*, float, int8_t, int8_t);
void ASurfaceTransaction_setOnCommit(ASurfaceTransaction*, void*, ASurfaceTransaction_OnCommit);
int64_t ASurfaceTransactionStats_getLatchTime(ASurfaceTransactionStats*);
void ASurfaceTransaction_setOnComplete(ASurfaceTransaction*, void*, ASurfaceTransaction_OnCommit);
int ASurfaceTransactionStats_getPresentFenceFd(ASurfaceTransactionStats*);

struct ALooper;
ALooper* ALooper_prepare(int);
void ALooper_acquire(ALooper*);
void ALooper_release(ALooper*);
void ALooper_wake(ALooper*);
int ALooper_pollOnce(int timeoutMs, int*, int*, void**);

struct AChoreographer;
using AChoreographer_frameCallback64 = void (*)(int64_t ns, void*);
AChoreographer* AChoreographer_getInstance();
void AChoreographer_postFrameCallbackDelayed64(AChoreographer*, AChoreographer_frameCallback64, void*, uint32_t delayMs);

struct APerformanceHintManager;
struct APerformanceHintSession;
APerformanceHintManager* APerformanceHint_getManager();
APerformanceHintSession* APerformanceHint_createSession(APerformanceHintManager*, const int32_t* tids, size_t, int64_t targetNs);
int APerformanceHint_setThreads(APerformanceHintSession*, const int32_t* tids, size_t);
int APerformanceHint_reportActualWorkDuration(APerformanceHintSession*, int64_t ns);
void APerformanceHint_closeSession(APerformanceHintSession*);
}
