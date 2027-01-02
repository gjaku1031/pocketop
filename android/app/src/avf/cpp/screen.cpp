#include "screen.h"

#include <android/choreographer.h>
#include <android/looper.h>
#include <android/surface_control.h>
#include <dlfcn.h>
#include <pthread.h>
#include <unistd.h>

#include <atomic>
#include <ctime>
#include <map>
#include <mutex>
#include <optional>
#include <thread>
#include <utility>

#include "beat.h"
#include "frame_log.h"
#include "shown.h"

namespace pocketop {
namespace {

// 안드로이드 16(API 36)의 함수. NDK 27 의 머리 파일에는 없다.
using OnRelease = void (*)(void* context, int fd);
using SetBufferWithRelease = void (*)(ASurfaceTransaction*, ASurfaceControl*, AHardwareBuffer*, int fd, void* context, OnRelease);

SetBufferWithRelease setBufferWithRelease() {
    static const auto f = reinterpret_cast<SetBufferWithRelease>(dlsym(RTLD_DEFAULT, "ASurfaceTransaction_setBufferWithRelease"));
    return f;
}

constexpr uint32_t kBuffers = 4;
// 바로 그리는 길: KWin 이 셋까지 쥐고, 렌더러가 둘은 남긴다
constexpr uint32_t kDirectBuffers = 6;
// 보이지 않는 동안의 한 박자: 게스트가 아무도 보지 않는 그림을 1초에 120장씩 그리지 않게
constexpr int64_t kHiddenBeat = 100'000'000;

int64_t now() {
    timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1'000'000'000LL + t.tv_nsec;
}

int64_t beatOf(float hz) { return static_cast<int64_t>(1e9 / hz); }

}  // namespace

// 콜백은 Screen 이 없어진 뒤에도 온다. 콜백마다 이것을 함께 쥔다.
struct Screen::Core : std::enable_shared_from_this<Core> {
    struct Frame {
        uint32_t buffer;
        int fd;
        uint64_t number, flip;
    };
    struct Context {
        std::shared_ptr<Core> core;
        uint32_t buffer;
        uint64_t frame, flip, queued;
    };

    std::mutex mutex;
    std::vector<AHardwareBuffer*> buffers;
    Sink* sink = nullptr;
    std::vector<std::pair<uint32_t, int>> returns;  // sink 가 없을 때 돌아온 것
    Shown shown;
    FrameLog frames;

    ASurfaceControl* control = nullptr;
    Place place{0, 0, 1, 60};
    // 창이 없거나 바뀐 동안 게스트가 가만히 있으면 새 장이 오지 않는다. 다시 보일 때 올리려고 마지막 장을 쥐고 있는다
    std::optional<Frame> kept;
    Frame newest{UINT32_MAX, -1, 0, 0};
    bool fresh = false;  // control 에 아직 아무것도 올리지 않았다
    int32_t layer = 0;
    std::function<void()> first;

    std::thread ticker;
    std::atomic<bool> stopping{false};
    std::atomic<ALooper*> looper{nullptr};
    std::atomic<int64_t> activeBeat{0}, wantedBeat{0}, period{0};
    std::optional<Beat> beat;

    ~Core() {
        for (auto& [b, fd] : returns) if (fd >= 0) close(fd);
        if (kept && kept->fd >= 0) close(kept->fd);
        for (AHardwareBuffer* b : buffers) AHardwareBuffer_release(b);
    }

    // ---- 아래의 *Locked 는 mutex 를 쥐고 부른다

    void giveBackLocked(uint32_t buffer, int fd) {
        if (newest.buffer == buffer && (!control || fresh)) {
            kept = Frame{buffer, fd, newest.number, newest.flip};
            if (control) showKeptLocked();
            return;
        }
        if (sink) sink->released(buffer, fd);
        else returns.emplace_back(buffer, fd);
    }

    void firstLocked() {
        if (const auto f = std::exchange(first, nullptr)) f();
    }

    void dropControlLocked() {
        if (!control) return;
        ASurfaceTransaction* t = ASurfaceTransaction_create();
        ASurfaceTransaction_reparent(t, control, nullptr);
        ASurfaceTransaction_apply(t);
        ASurfaceTransaction_delete(t);
        ASurfaceControl_release(control);
        control = nullptr;
    }

    void showKeptLocked() {
        if (const auto k = std::exchange(kept, std::nullopt)) showLocked(*k);
    }

    void showLocked(const Frame& f) {
        ASurfaceTransaction* t = ASurfaceTransaction_create();
        if (fresh) {
            ASurfaceTransaction_setScale(t, control, place.scale, place.scaleY > 0 ? place.scaleY : place.scale);
            ASurfaceTransaction_setPosition(t, control, place.left, place.top);
            ASurfaceTransaction_setZOrder(t, control, layer);
            ASurfaceTransaction_setVisibility(t, control, ASURFACE_TRANSACTION_VISIBILITY_SHOW);
            ASurfaceTransaction_setBufferTransparency(t, control, ASURFACE_TRANSACTION_TRANSPARENCY_OPAQUE);
            if (place.wantedHz > 0)
                ASurfaceTransaction_setFrameRateWithChangeStrategy(t, control, place.wantedHz, ANATIVEWINDOW_FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                                                                   ANATIVEWINDOW_CHANGE_FRAME_RATE_ALWAYS);
        }
        const auto context = [&] { return new Context{shared_from_this(), f.buffer, f.number, f.flip, static_cast<uint64_t>(now())}; };
        setBufferWithRelease()(t, control, buffers[f.buffer], f.fd, context(), onRelease);
        ASurfaceTransaction_setOnCommit(t, context(), onCommit);
        if (frames.on()) {
            frames.queued(f.number, f.buffer, static_cast<int64_t>(f.flip), now());
            ASurfaceTransaction_setOnComplete(t, context(), onComplete);
        }
        ASurfaceTransaction_apply(t);
        ASurfaceTransaction_delete(t);
        fresh = false;
    }

    static void onRelease(void* context, int fd) {
        std::unique_ptr<Context> c(static_cast<Context*>(context));
        std::lock_guard lock(c->core->mutex);
        c->core->frames.released(c->frame, fd, now());
        c->core->giveBackLocked(c->buffer, fd);
    }

    static void onComplete(void* context, ASurfaceTransactionStats* stats) {
        std::unique_ptr<Context> c(static_cast<Context*>(context));
        std::lock_guard lock(c->core->mutex);
        c->core->frames.shown(c->frame, ASurfaceTransactionStats_getPresentFenceFd(stats));
    }

    static void onCommit(void* context, ASurfaceTransactionStats* stats) {
        std::unique_ptr<Context> c(static_cast<Context*>(context));
        int64_t at = ASurfaceTransactionStats_getLatchTime(stats);
        if (at <= 0) at = now();
        Core& core = *c->core;
        std::lock_guard lock(core.mutex);
        core.shown.add(static_cast<int64_t>(c->flip), static_cast<int64_t>(c->queued), at);
        core.frames.latched(c->frame, at);
        if (core.sink) core.sink->latched(c->frame, static_cast<uint64_t>(at));
        core.firstLocked();
    }

    static void onVsync(int64_t ns, void* context) {
        auto* core = static_cast<Core*>(context);
        if (core->stopping) return;
        core->ask();
        const bool tell = core->beat->tick(ns, core->wantedBeat);
        core->period = core->beat->period();
        if (!tell) return;
        std::lock_guard lock(core->mutex);
        if (core->sink) core->sink->vsync(static_cast<uint64_t>(ns), static_cast<uint64_t>(core->period));
    }

    // 다음 박자를 청한다. 보이지 않는 동안은 드물게
    void ask() {
        const uint32_t delayMs = wantedBeat == kHiddenBeat ? kHiddenBeat / 1'000'000 : 0;
        AChoreographer_postFrameCallbackDelayed64(AChoreographer_getInstance(), onVsync, this, delayMs);
    }

    void tickLoop() {
        pthread_setname_np(pthread_self(), "pocketop-vsync");
        ALooper* mine = ALooper_prepare(0);
        ALooper_acquire(mine);   // ~Screen 이 깨우는 때에 이 스레드가 이미 끝났을 수 있다
        looper = mine;
        ask();
        while (!stopping) ALooper_pollOnce(200, nullptr, nullptr, nullptr);
    }
};

std::unique_ptr<Screen> Screen::open(uint32_t width, uint32_t height, std::string& why, bool direct) {
    if (!setBufferWithRelease()) {
        why = "이 안드로이드에 ASurfaceTransaction_setBufferWithRelease 가 없음";
        return nullptr;
    }
    auto core = std::make_shared<Core>();
    core->activeBeat = beatOf(60);
    core->wantedBeat = kHiddenBeat;
    core->beat.emplace(kHiddenBeat);
    core->period = kHiddenBeat;
    AHardwareBuffer_Desc d{};
    d.width = width;
    d.height = height;
    d.layers = 1;
    d.format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
    // CPU 용도는 바로 그릴 때만 넣는다: 배치가 한 줄씩으로 바뀐다. 게스트의 그림이 그 꼴이다
    d.usage = AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT | AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY;
    if (direct) d.usage |= AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN;
    for (uint32_t i = 0; i < (direct ? kDirectBuffers : kBuffers); i++) {
        AHardwareBuffer* b = nullptr;
        if (const int e = AHardwareBuffer_allocate(&d, &b); e != 0) {
            why = "화면 버퍼 " + std::to_string(width) + "x" + std::to_string(height) + " 를 만들지 못함: " + std::to_string(e);
            return nullptr;
        }
        core->buffers.push_back(b);
    }
    std::unique_ptr<Screen> s(new Screen);
    s->core_ = core;
    core->ticker = std::thread([c = core.get()] { c->tickLoop(); });
    return s;
}

Screen::~Screen() {
    {
        std::lock_guard lock(core_->mutex);
        core_->sink = nullptr;
        core_->first = nullptr;
        core_->stopping = true;
    }
    if (ALooper* l = core_->looper) ALooper_wake(l);
    core_->ticker.join();
    ALooper_release(core_->looper);
    std::lock_guard lock(core_->mutex);
    core_->dropControlLocked();
}

const std::vector<AHardwareBuffer*>& Screen::buffers() const { return core_->buffers; }

void Screen::window(ANativeWindow* window, const Place& place) {
    std::lock_guard lock(core_->mutex);
    core_->dropControlLocked();
    core_->place = place;
    if (window) core_->control = ASurfaceControl_createFromWindow(window, "pocketop-desktop");
    core_->fresh = core_->control != nullptr;
    static std::atomic<int32_t> layers{0};
    core_->layer = ++layers;
    core_->wantedBeat = core_->control ? core_->activeBeat.load() : kHiddenBeat;
    if (core_->control) core_->showKeptLocked();
}

void Screen::refresh(float activeHz) {
    std::lock_guard lock(core_->mutex);
    core_->activeBeat = beatOf(activeHz);
    if (core_->control) core_->wantedBeat = core_->activeBeat.load();
}

void Screen::attach(Sink* sink) {
    std::lock_guard lock(core_->mutex);
    core_->sink = sink;
    if (!sink) return;
    for (auto& [buffer, fd] : std::exchange(core_->returns, {})) sink->released(buffer, fd);
}

void Screen::present(uint32_t buffer, int readyFd, uint64_t frame, uint64_t flipNs) {
    if (buffer >= core_->buffers.size()) {
        if (readyFd >= 0) close(readyFd);
        return;
    }
    std::lock_guard lock(core_->mutex);
    core_->newest = {buffer, -1, frame, flipNs};
    if (core_->control) {
        core_->showLocked({buffer, readyFd, frame, flipNs});
        return;
    }
    // 모니터가 없다. 앞의 것은 돌려주고, 게스트가 다음으로 넘어가게 집었다고 알린다
    if (const auto old = std::exchange(core_->kept, Core::Frame{buffer, readyFd, frame, flipNs})) core_->giveBackLocked(old->buffer, old->fd);
    if (core_->sink) core_->sink->latched(frame, static_cast<uint64_t>(now()));
}

void Screen::onFirst(std::function<void()> first) {
    std::lock_guard lock(core_->mutex);
    core_->first = std::move(first);
}

std::string Screen::shown() {
    std::lock_guard lock(core_->mutex);
    return core_->shown.take(core_->period);
}

void Screen::startLog() {
    std::lock_guard lock(core_->mutex);
    core_->frames.start();
}

void Screen::input(int64_t ns) {
    std::lock_guard lock(core_->mutex);
    core_->frames.input(ns);
}

std::string Screen::log(const std::vector<pocketop_venus_display_frame>& rendered, bool last) {
    std::lock_guard lock(core_->mutex);
    for (const auto& f : rendered) core_->frames.rendered(f);
    return core_->frames.take(now(), last);
}

}  // namespace pocketop
