// 화면 내기(screen.cpp)를 가짜 SurfaceFlinger 로, 힌트(hint.cpp)를 가짜 힌트 서비스로, 렌더러 붙이기(venus.cpp)를 가짜 라이브러리로 시험한다. tools/ci/native-test.sh 가 돌린다.
// 가짜 SurfaceFlinger 의 콜백은 시험이 deliver() 를 부를 때 온다: 진짜처럼 늦게 오고, 차례는 시험이 정한다.
#include <fcntl.h>
#include <unistd.h>

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <functional>
#include <mutex>
#include <set>
#include <string>
#include <thread>
#include <utility>

#include "beat.h"
#include "hint.h"
#include "screen.h"
#include "shown.h"
#include "venus.h"

using pocketop::Screen;

static int failures;
static void expect(bool ok, const std::string& what) {
    printf("%s %s\n", ok ? "PASS" : "FAIL", what.c_str());
    failures += !ok;
}
static void same(const std::string& got, const std::string& want, const std::string& what) { expect(got == want, what + (got == want ? "" : "\n  나온 것 " + got + "\n  바란 것 " + want)); }

// ================= 가짜 안드로이드 =================
struct AHardwareBuffer { int id; uint64_t usage; };
struct ANativeWindow { std::string name; };
using Release = void (*)(void*, int);
struct Shown { AHardwareBuffer* buffer = nullptr; void* context = nullptr; Release release = nullptr; };
struct ASurfaceControl { std::string window; Shown now; };
struct ASurfaceTransactionStats { int64_t latch; };
struct ASurfaceTransaction {
    ASurfaceControl* control = nullptr;
    bool gone = false;
    Shown next;
    int fd = -1;
    std::string how;
    void* commitContext = nullptr;
    ASurfaceTransaction_OnCommit commit = nullptr;
    void* completeContext = nullptr;
    ASurfaceTransaction_OnCommit complete = nullptr;
};
struct ALooper {};
struct AChoreographer {};

namespace fake {
std::mutex mutex;
std::condition_variable changed;
std::set<AHardwareBuffer*> buffers;
std::deque<std::function<void()>> callbacks;  // 아직 앱에 오지 않은 것
std::string screen;                           // 앱이 화면에 한 일
int64_t clock = 1'000'000'000;
AChoreographer_frameCallback64 frame;
void* frameData;
uint32_t delay;
int64_t vsync;

void release(Shown& s) {
    if (s.release) callbacks.push_back([s] { s.release(s.context, -1); });
    s = {};
}

void deliver() {
    while (true) {
        std::function<void()> f;
        {
            std::lock_guard lock(mutex);
            if (callbacks.empty()) return;
            f = std::move(callbacks.front());
            callbacks.pop_front();
        }
        f();
    }
}

std::string take() {
    std::lock_guard lock(mutex);
    return std::exchange(screen, {});
}

// 박자 하나. 앱이 다음 박자를 청할 때까지 기다린다. 청한 늦춤(ms)을 준다
uint32_t beat(int64_t ns) {
    std::unique_lock lock(mutex);
    changed.wait(lock, [] { return frame; });
    vsync = ns;
    changed.notify_all();
    changed.wait(lock, [] { return !vsync && frame; });
    return delay;
}
}  // namespace fake

int AHardwareBuffer_allocate(const AHardwareBuffer_Desc* d, AHardwareBuffer** out) {
    *out = new AHardwareBuffer{static_cast<int>(fake::buffers.size()), d->usage};
    fake::buffers.insert(*out);
    return 0;
}
void AHardwareBuffer_release(AHardwareBuffer* b) {
    fake::buffers.erase(b);
    delete b;
}
ASurfaceControl* ASurfaceControl_createFromWindow(ANativeWindow* w, const char*) { return new ASurfaceControl{w->name, {}}; }
void ASurfaceControl_release(ASurfaceControl* c) { delete c; }
ASurfaceTransaction* ASurfaceTransaction_create() { return new ASurfaceTransaction; }
void ASurfaceTransaction_delete(ASurfaceTransaction* t) { delete t; }
void ASurfaceTransaction_reparent(ASurfaceTransaction* t, ASurfaceControl* c, ASurfaceControl*) { t->control = c; t->gone = true; }
void ASurfaceTransaction_setScale(ASurfaceTransaction* t, ASurfaceControl*, float x, float) { t->how += " x" + std::to_string(x).substr(0, 4); }
void ASurfaceTransaction_setPosition(ASurfaceTransaction* t, ASurfaceControl*, int32_t x, int32_t y) { t->how += " (" + std::to_string(x) + "," + std::to_string(y) + ")"; }
void ASurfaceTransaction_setVisibility(ASurfaceTransaction*, ASurfaceControl*, int) {}
void ASurfaceTransaction_setBufferTransparency(ASurfaceTransaction*, ASurfaceControl*, int) {}
void ASurfaceTransaction_setFrameRateWithChangeStrategy(ASurfaceTransaction* t, ASurfaceControl*, float hz, int8_t, int8_t) { t->how += " " + std::to_string(static_cast<int>(hz)) + "Hz"; }
extern "C" __attribute__((visibility("default"))) void ASurfaceTransaction_setBufferWithRelease(ASurfaceTransaction* t, ASurfaceControl* c, AHardwareBuffer* b, int fd, void* context, Release release) {
    t->control = c;
    t->next = {b, context, release};
    t->fd = fd;
}
void ASurfaceTransaction_setOnCommit(ASurfaceTransaction* t, void* context, ASurfaceTransaction_OnCommit f) { t->commitContext = context; t->commit = f; }
int64_t ASurfaceTransactionStats_getLatchTime(ASurfaceTransactionStats* s) { return s->latch; }
void ASurfaceTransaction_setOnComplete(ASurfaceTransaction* t, void* context, ASurfaceTransaction_OnCommit f) { t->completeContext = context; t->complete = f; }
int ASurfaceTransactionStats_getPresentFenceFd(ASurfaceTransactionStats*) { return open("/dev/null", O_RDONLY | O_CLOEXEC); }
void ASurfaceTransaction_apply(ASurfaceTransaction* t) {
    std::lock_guard lock(fake::mutex);
    if (t->gone) {
        fake::screen += t->control->window + ":-|";
        fake::release(t->control->now);
        return;
    }
    fake::screen += t->control->window + ":" + std::to_string(t->next.buffer->id) + t->how + "|";
    if (t->fd >= 0) close(t->fd);
    fake::release(t->control->now);
    t->control->now = t->next;
    fake::callbacks.push_back([f = t->commit, c = t->commitContext, at = fake::clock += 1'000'000] {
        ASurfaceTransactionStats s{at};
        f(c, &s);
    });
    if (t->complete) fake::callbacks.push_back([f = t->complete, c = t->completeContext] { f(c, nullptr); });
}

ALooper* ALooper_prepare(int) { static ALooper l; return &l; }
void ALooper_acquire(ALooper*) {}
void ALooper_release(ALooper*) {}
void ALooper_wake(ALooper*) { fake::changed.notify_all(); }
int ALooper_pollOnce(int ms, int*, int*, void**) {
    std::unique_lock lock(fake::mutex);
    if (!fake::changed.wait_for(lock, std::chrono::milliseconds(ms), [] { return fake::vsync && fake::frame; })) return 0;
    const auto f = std::exchange(fake::frame, nullptr);
    const int64_t at = fake::vsync;
    lock.unlock();
    f(at, fake::frameData);
    lock.lock();
    fake::vsync = 0;
    fake::changed.notify_all();
    return 0;
}
AChoreographer* AChoreographer_getInstance() { static AChoreographer c; return &c; }
void AChoreographer_postFrameCallbackDelayed64(AChoreographer*, AChoreographer_frameCallback64 f, void* data, uint32_t delay) {
    std::lock_guard lock(fake::mutex);
    fake::frame = f;
    fake::frameData = data;
    fake::delay = delay;
    fake::changed.notify_all();
}

// ================= 화면 =================
struct Renderer : Screen::Sink {
    std::string heard;
    std::mutex mutex;
    void released(uint32_t buffer, int fd) override {
        if (fd >= 0) close(fd);
        add("놓음 " + std::to_string(buffer));
    }
    void latched(uint64_t frame, uint64_t) override { add("집음 " + std::to_string(frame)); }
    void vsync(uint64_t, uint64_t period) override { add("박자 " + std::to_string(period)); }
    void add(const std::string& s) {
        std::lock_guard lock(mutex);
        heard += s + "|";
    }
    std::string take() {
        std::lock_guard lock(mutex);
        return std::exchange(heard, {});
    }
};

static int fence() { return open("/dev/null", O_RDONLY | O_CLOEXEC); }

static int openFds() {
    int n = 0;
    for (int fd = 0; fd < 256; fd++) n += fcntl(fd, F_GETFD) >= 0;
    return n;
}

static const Screen::Place kFull{0, 0, 1, 120};

static void 모니터를_뽑고_꽂기() {
    const int before = openFds();
    ANativeWindow a{"a"}, b{"b"};
    std::string why;
    auto s = Screen::open(1920, 1080, why);
    Renderer r;
    s->attach(&r);

    s->present(0, fence(), 1, 0);
    s->present(1, fence(), 2, 0);
    same(r.take(), "집음 1|놓음 0|집음 2|", "모니터가 없으면 새 장이 앞의 것을 밀어내고 바로 집힌다");
    same(fake::take(), "", "모니터가 없으면 아무 데도 올리지 않는다");

    s->window(&a, {10, 20, 2, 60});
    same(fake::take(), "a:1 x2.00 (10,20) 60Hz|", "꽂으면 게스트가 가만히 있어도 마지막 장을 바로 올린다");
    fake::deliver();
    same(r.take(), "집음 2|", "아직 보이는 장은 돌려주지 않는다");

    s->present(2, fence(), 3, 0);
    fake::deliver();
    same(fake::take(), "a:2|", "자리는 창마다 한 번만 정한다");
    same(r.take(), "놓음 1|집음 3|", "물러난 장을 돌려준다");

    s->window(&a, {0, 0, 2, 0, 3});
    fake::deliver();
    fake::deliver();
    same(fake::take(), "a:-|a:2 x2.00 (0,0)|", "주사율이 0 이면 안드로이드에 청하지 않는다");
    same(r.take(), "집음 3|", "자리만 바뀐 장도 돌려주지 않는다");

    s->window(nullptr, {});
    fake::deliver();
    same(fake::take(), "a:-|", "뽑으면 창에서 뗀다");
    same(r.take(), "", "마지막 장은 쥐고 있는다");
    s->window(&b, kFull);
    fake::deliver();
    same(fake::take(), "b:2 x1.00 (0,0) 120Hz|", "다시 꽂으면 쥐고 있던 장을 올린다");
    same(r.take(), "집음 3|", "다시 올린 장을 돌려주지 않는다");

    // 창을 바로 바꿈: 앞의 창이 놓았다는 말은 나중에 온다
    s->window(&a, kFull);
    same(fake::take(), "b:-|", "앞의 창이 놓기 전에는 새 창이 비어 있다");
    fake::deliver();
    same(fake::take(), "a:2 x1.00 (0,0) 120Hz|", "놓으면 새 창에 올린다");
    s->window(&b, kFull);
    s->present(3, fence(), 4, 0);
    fake::deliver();
    same(fake::take(), "a:-|b:3 x1.00 (0,0) 120Hz|", "그 사이 새 장이 왔으면 새 장만 올린다");
    same(r.take(), "집음 3|놓음 2|집음 4|", "그때 앞의 장은 돌려준다");

    s->attach(nullptr);
    s->present(0, fence(), 5, 0);
    fake::deliver();
    same(r.take(), "", "떼면 부르지 않는다");
    s->attach(&r);
    same(r.take(), "놓음 3|", "그동안 돌아온 것은 붙일 때 준다");
    s.reset();
    fake::deliver();
    fake::take();
    expect(fake::buffers.empty(), "버퍼를 모두 놓는다");
    expect(openFds() == before, "울타리를 모두 닫는다");
}

static void 화면의_박자() {
    ANativeWindow a{"a"};
    std::string why;
    auto s = Screen::open(1920, 1080, why);
    Renderer r;
    s->attach(&r);
    const int64_t ms = 1'000'000;
    int64_t t = 1000 * ms;
    expect(fake::beat(t) == 100, "모니터가 없으면 드물게 깬다");
    same(r.take(), "박자 100000000|", "보이지 않는 동안 게스트의 박자는 0.1초");
    s->refresh(125);
    expect(r.take().empty() && fake::beat(t += 101 * ms) == 100, "모니터가 없는 동안의 주사율은 기억만 한다");
    r.take();
    s->window(&a, kFull);
    fake::beat(t += 100 * ms);
    same(r.take(), "박자 8000000|", "꽂으면 도는 주사율을 바로 알린다");
    expect(fake::beat(t += 8 * ms) == 0, "보이는 동안은 박자마다 깬다");
    r.take();
    s->refresh(62.5f);
    std::string heard;
    for (int i = 0; i < 4; i++) {
        fake::beat(t += 8 * ms);
        heard += r.take();
    }
    same(heard, "박자 16000000|", "모니터가 60 으로 내려가면 한 번씩 거른다");
    s->window(nullptr, {});
    for (int i = 0; i < 14; i++) fake::beat(t += 8 * ms);
    same(r.take(), "박자 100000000|", "뽑으면 다시 0.1초");
    s.reset();
    fake::deliver();
    fake::take();
}

static void 장마다의_때() {
    const int before = openFds();
    ANativeWindow a{"a"};
    std::string why;
    {
        auto copy = Screen::open(1920, 1080, why);
        auto s = Screen::open(1920, 1080, why, true);
        expect(copy->buffers().size() == 4 && !(copy->buffers()[0]->usage & AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN), "복사 길의 버퍼는 그대로다");
        expect(s->buffers().size() == 6 && (s->buffers()[0]->usage & AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN), "바로 그리는 길의 버퍼는 여섯이고 한 줄씩 놓인다");
        Renderer r;
        s->attach(&r);
        s->window(&a, kFull);
        s->present(0, fence(), 1, 100);
        fake::deliver();
        same(s->log({}, false), "", "켜지 않으면 적지 않는다");
        s->startLog();
        s->present(1, fence(), 2, 200);
        s->present(2, fence(), 3, 300);
        fake::deliver();
        s->input(77);
        const std::string line = s->log({{.frame = 2, .submit_ns = 150, .render_ns = 180, .ready_ns = 190, .copy_us = 9}}, false);
        expect(line.find("input,77\n2,1,150,200,180,190,") == 0 && line.find(",9,0\n") == line.size() - 5, "놓인 장까지만 적는다: " + line);
        expect(s->log({}, true).find("3,2,0,300,") == 0, "끄면 남은 것을 모두 적는다");
        s->present(3, fence(), 4, 400);
        fake::deliver();
        same(s->log({}, false), "", "끈 뒤에는 적지 않는다");
    }
    fake::deliver();
    fake::take();
    expect(openFds() == before, "기록의 울타리를 모두 닫는다");
}

static void 박자_고르기() {
    const int64_t ms = 1'000'000;
    pocketop::Beat same(8 * ms), half(16 * ms), slow(8 * ms);
    int told = 0;
    for (int i = 1; i <= 250; i++) told += same.tick(i * 8 * ms, 8 * ms);
    expect(told >= 14 && told <= 18 && same.period() == 8 * ms, "1초에 여덟 번쯤 알린다 " + std::to_string(told));
    int64_t last = 0;
    bool even = true;
    for (int i = 1; i <= 500; i++)
        if (half.tick(i * 8 * ms, 16 * ms)) even &= (std::exchange(last, i * 8 * ms) - i * 8 * ms) % (16 * ms) == 0 || i == 1;
    expect(half.period() == 16 * ms && even, "안드로이드가 두 배 빠르면 같은 쪽 박자만 알린다");
    for (int i = 1; i <= 20; i++) slow.tick(i * 16 * ms, 8 * ms);
    expect(slow.period() == 16 * ms, "안드로이드가 느리면 그 박자를 따른다");
    slow.tick(100 * 16 * ms, 8 * ms);
    expect(slow.period() == 16 * ms, "한 번 늦은 것은 주기가 아니다");
}

static void 낸_장_세기() {
    const int64_t ms = 1'000'000;
    pocketop::Shown s;
    same(s.take(8 * ms), "장 0", "낸 것이 없을 때");
    int64_t t = 0;
    for (int i = 0; i < 101; i++, t += 8 * ms) s.add(t, t, t + 8 * ms);
    t += 16 * ms;  // 두 박자를 놓침
    s.add(t, t, t + 8 * ms);
    s.add(t + 5000 * ms, 0, t + 5008 * ms);  // 가만히 있다가
    const std::string line = s.take(8 * ms);
    expect(line.find("장 103,") == 0 && line.find("놓친 박자 2,") != std::string::npos && line.find("집히기까지 8.0ms") != std::string::npos, "놓친 박자만 세고 쉰 것은 세지 않는다: " + line);
    same(s.take(8 * ms), "장 0", "물은 것은 다시 말하지 않는다");
    for (int i = 0; i < 5000; i++, t += 8 * ms) s.add(t, t, t + 8 * ms);
    expect(s.take(8 * ms).find("장 2048,") == 0, "오래 묻지 않으면 마지막 것만 남는다");
}

// ================= 힌트 =================
struct APerformanceHintSession { std::string tids; };
struct APerformanceHintManager {};

namespace fakehint {
std::mutex mutex;
std::string did;      // 만듦·바꿈·닫음
std::string refused;  // 이 tid 들이면 거절한다
std::atomic<int> reports{0};
std::atomic<int64_t> target{0}, actual{0};

std::string join(const int32_t* tids, size_t n) {
    std::string s;
    for (size_t i = 0; i < n; i++) s += (i ? " " : "") + std::to_string(tids[i]);
    return s;
}
void note(const std::string& s) {
    std::lock_guard lock(mutex);
    did += s + "|";
}
std::string take() {
    std::lock_guard lock(mutex);
    return std::exchange(did, {});
}
// 그 일이 적힐 때까지 2초까지 기다렸다가 준다
std::string wait(const std::string& last) {
    for (int i = 0; i < 400; i++) {
        {
            std::lock_guard lock(mutex);
            if (did.find(last) != std::string::npos) return std::exchange(did, {});
        }
        std::this_thread::sleep_for(std::chrono::milliseconds(5));
    }
    return take();
}
}  // namespace fakehint

APerformanceHintManager* APerformanceHint_getManager() { static APerformanceHintManager m; return &m; }
APerformanceHintSession* APerformanceHint_createSession(APerformanceHintManager*, const int32_t* tids, size_t n, int64_t targetNs) {
    const std::string s = fakehint::join(tids, n);
    if (s == fakehint::refused) return nullptr;
    fakehint::target = targetNs;
    fakehint::note("만듦 " + s);
    return new APerformanceHintSession{s};
}
int APerformanceHint_setThreads(APerformanceHintSession* s, const int32_t* tids, size_t n) {
    s->tids = fakehint::join(tids, n);
    fakehint::note("바꿈 " + s->tids);
    return 0;
}
int APerformanceHint_reportActualWorkDuration(APerformanceHintSession*, int64_t ns) {
    fakehint::actual = ns;
    fakehint::reports++;
    return 0;
}
void APerformanceHint_closeSession(APerformanceHintSession* s) {
    fakehint::note("닫음 " + s->tids);
    delete s;
}

static void 움직임_가르기() {
    const int64_t ms = 1'000'000;
    pocketop::Motion m;
    int64_t t = 1000 * ms;
    m.frame(t);
    expect(!m.moving(t), "첫 장 하나로는 움직임이 아니다");
    bool blink = false;
    for (int i = 0; i < 10; i++) {
        m.frame(t += 500 * ms);
        blink |= m.moving(t);
    }
    expect(!blink, "깜빡이는 커서는 움직임이 아니다");
    m.frame(t += 33 * ms);
    expect(m.moving(t), "둘째 장이 곧 오면 움직임이다");
    m.frame(t += 100 * ms);
    expect(m.moving(t + 249 * ms), "도중에 몇 장 빠져도 이어진다");
    expect(!m.moving(t + 250 * ms), "0.25초 동안 새 장이 없으면 멎은 것이다");
    m.frame(t += 300 * ms);
    expect(!m.moving(t), "멎은 뒤의 한 장은 움직임이 아니다");
}

static void 힌트() {
    using pocketop::Hint;
    std::atomic<int> second{9};
    const auto threads = [&] { return std::vector<int32_t>{4000001, 4000000 + second}; };
    const auto move = [](Hint& h, int frames) {
        for (int i = 0; i < frames; i++) {
            h.frame();
            std::this_thread::sleep_for(std::chrono::milliseconds(10));
        }
    };
    const auto has = [](const std::string& s, const std::string& part) { return s.find(part) != std::string::npos; };
    const std::string own = std::to_string(getpid());
    {
        Hint h;
        h.period(10'000'000);
        h.choose("", "");
        h.open(threads);
        move(h, 10);
        same(fakehint::take() + h.describe(), "힌트: 끔", "꺼져 있으면 아무것도 청하지 않는다");

        h.choose("renderer", "4000021");
        h.frame();
        std::this_thread::sleep_for(std::chrono::milliseconds(300));
        same(fakehint::take(), "", "한 장만 나오면 청하지 않는다");
        move(h, 10);
        same(fakehint::take(), "만듦 4000001 4000009|", "움직이는 동안 그리기 스레드의 세션 하나를 쥔다");
        expect(fakehint::target == 10'000'000 && fakehint::actual == 15'000'000 && fakehint::reports > 3, "장마다 한 박자 반 걸렸다고 알린다");
        expect(has(h.describe(), "renderer, 지금 걸림, 렌더러 스레드 2개 [4000001 4000009], 세션 1 (모두 1)"), "지금 건 것이 상태에 보인다: " + h.describe());
        same(fakehint::wait("닫음"), "닫음 4000001 4000009|", "멎으면 닫는다");
        expect(has(h.describe(), "지금 쉼, 세션 0 (모두 1), 걸린 시간 0.") && has(h.describe(), "움직임 1번"), "쉬는 것이 상태에 보인다: " + h.describe());

        std::thread stir([&] { move(h, 130); });
        std::this_thread::sleep_for(std::chrono::milliseconds(200));
        second = 8;
        stir.join();
        same(fakehint::wait("닫음"), "만듦 4000001 4000009|바꿈 4000001 4000008|닫음 4000001 4000008|", "그리기 스레드가 바뀌면 따라간다");

        h.choose("vcpu", "4000021,4000022");
        move(h, 10);
        same(fakehint::take(), "만듦 4000001 4000008|만듦 4000021 4000022|", "vCPU 는 세션을 따로 쥔다");
        h.choose("", "");
        same(fakehint::wait("닫음 4000021 4000022"), "닫음 4000001 4000008|닫음 4000021 4000022|", "끄면 움직이는 중에도 닫는다");

        fakehint::refused = "4000021 4000022";
        h.choose("vcpu", "4000021,4000022");
        move(h, 10);
        same(fakehint::take(), "만듦 4000001 4000008|", "거절된 세션을 장마다 다시 청하지 않는다");
        expect(has(h.describe(), "안 됨: 안드로이드가 vCPU 의 세션을 거절함 [4000021 4000022]"), "거절된 것이 상태에 보인다: " + h.describe());
        fakehint::refused.clear();
        h.choose("vcpu", "12,x");
        expect(has(h.describe(), "안 됨: vCPU 번호가 아닌 것이 있음: x"), "번호가 아닌 것");
        h.choose("vcpu", own);
        expect(has(h.describe(), "안 됨: vCPU 가 아니라 이 프로세스의 스레드임: " + own), "제 프로세스의 번호");
        h.choose("vcpu", "");
        expect(has(h.describe(), "안 됨: vCPU 번호를 받지 못함"), "번호가 없음");
        h.choose("cpu", "");
        expect(has(h.describe(), "안 됨: 모르는 고르기: cpu"), "모르는 고르기");
        h.choose("renderer", "");
        std::this_thread::sleep_for(std::chrono::milliseconds(400));   // 앞의 움직임이 멎을 때까지
        fakehint::take();
        move(h, 10);
        h.close();
        same(fakehint::take(), "만듦 4000001 4000008|닫음 4000001 4000008|", "화면을 끝내면 닫는다");
        move(h, 5);
        same(fakehint::take(), "", "끝난 뒤의 장은 아무 일도 하지 않는다");
    }
    Hint h;
    h.choose("vcpu", "4000021");
    expect(has(h.describe(), "안 됨: 화면을 잇기 전에 들어 있던"), "앞의 가상 머신의 번호일 수 있는 것은 쓰지 않는다");
    h.choose("vcpu", "");
    h.choose("vcpu", "4000021");
    expect(!has(h.describe(), "안 됨"), "비웠다가 다시 넣으면 쓴다: " + h.describe());
}

// ================= 렌더러 붙이기 =================
static std::string logged;

static void 렌더러() {
    using pocketop::Venus;
    char window[4096] = {};
    std::string why, order;
    bool late = true;
    const auto display = [&] {
        Venus::Display d{100, 50, 60000, {nullptr, nullptr, nullptr, nullptr}, false, 0, nullptr, nullptr};
        d.present = [&](uint32_t buffer, int fd, uint64_t frame, uint64_t flip) {
            order += std::to_string(buffer) + " " + std::to_string(fd) + " " + std::to_string(frame) + " " + std::to_string(flip) + "|";
        };
        d.stopped = [&](const char* reason) { order += reason; };
        return d;
    };
    const auto log = [](const char* line) { logged += std::string(line) + "|"; };
    same(Venus::problem(), "", "라이브러리를 연다");
    window[0] = 1;
    expect(!Venus::start(window, sizeof window, 0, "", 5, display(), log, why, late) && !late, "거절하면 null");
    same(why, "VK|장치 지어낸 것 / 들이지 못함", "거절한 까닭은 시작하는 동안의 글이다");
    window[0] = 2;
    expect(!Venus::start(window, sizeof window, 0, "", 5, display(), log, why, late) && late, "게스트가 늦은 것은 거절과 가른다");
    window[0] = 0;
    auto straight = display();
    straight.direct = true;
    auto v = Venus::start(window, sizeof window, 0, "radv.so", 5, std::move(straight), log, why, late);
    expect(v && !late, "이어진다");
    same(order, "2 -1 1 1000|", "돌아오기 전에 낸 장도 온다");
    v->released(3, 4);
    v->latched(1, 9);
    v->vsync(2, 7);
    expect(v->stats().contexts == 3, "숫자를 묻는다");
    same(v->driver(), "지어낸 것", "폰의 드라이버를 안다");
    same(v->notDirect(), "지어낸 까닭", "바로 그리는 길을 못 쓰면 까닭을 안다");
    expect(v->frames().size() == 1 && v->jobs().size() == 1, "렌더러가 잰 장들을 받는다");
    expect(v->threads() == std::vector<int32_t>{7, 128}, "그리기 스레드를 묻는다");
    expect(v->describe() == "창 1/2MB", "GPU 메모리의 셈을 글로 받는다");
    same(order, "2 -1 1 1000|게스트가 끊음", "스스로 멈춘 까닭이 온다");
    std::string shown;
    Venus::Display second{200, 100, 60000, {nullptr, nullptr, nullptr, nullptr}, false, 0, nullptr, nullptr};
    second.present = [&](uint32_t buffer, int, uint64_t frame, uint64_t) { shown += std::to_string(buffer) + " " + std::to_string(frame) + "|"; };
    expect(v->second(&second), "둘째 화면을 꽂는다");
    same(shown, "1 1|", "둘째의 장은 둘째에게 온다");
    v->secondReleased(1, 6);
    v->secondLatched(1, 8);
    v->secondVsync(3, 5);
    second.width = 13;
    expect(!v->second(&second), "못 만들면 거짓");
    expect(v->second(nullptr), "뺀다");
    window[0] = 3;
    expect(!v->stop(), "못 멈추면 그렇다고 답한다");
    window[0] = 0;
    expect(v->stop(), "멈춘다");
    v.reset();
    same(window + 1, "start 5 4|radv.so 0 0|released 3 4|latched 1 9|vsync 2 7|second 200 60000|released2 1 6|latched2 1 8|vsync2 3 5|second 13 60000|second 0 0|stop 0 0|", "알림이 차례로 닿는다");
    same(logged, "VK|장치 지어낸 것|들이지 못함|VK|장치 지어낸 것|답하지 않음|VK|장치 지어낸 것|화면: 바로 그리는 길 끔: 지어낸 까닭|멈춤|", "글은 줄마다 바로 나간다");
}

int main() {
    모니터를_뽑고_꽂기();
    화면의_박자();
    장마다의_때();
    박자_고르기();
    낸_장_세기();
    움직임_가르기();
    힌트();
    렌더러();
    printf("실패 %d\n", failures);
    return failures != 0;
}
