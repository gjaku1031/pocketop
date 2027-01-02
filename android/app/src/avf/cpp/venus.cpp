#include "venus.h"

#include <dlfcn.h>

#include <cerrno>
#include <type_traits>
#include <string_view>
#include <utility>

namespace pocketop {
namespace {

struct Library {
    decltype(&pocketop_venus_start) start = nullptr;
    decltype(&pocketop_venus_stop) stop = nullptr;
    decltype(&pocketop_venus_released) released = nullptr;
    decltype(&pocketop_venus_latched) latched = nullptr;
    decltype(&pocketop_venus_vsync) vsync = nullptr;
    decltype(&pocketop_venus_set_display) setDisplay = nullptr;
    decltype(&pocketop_venus_set_refresh) setRefresh = nullptr;
    decltype(&pocketop_venus_set_lead) setLead = nullptr;
    decltype(&pocketop_venus_set_second) setSecond = nullptr;
    decltype(&pocketop_venus_second_released) secondReleased = nullptr;
    decltype(&pocketop_venus_second_latched) secondLatched = nullptr;
    decltype(&pocketop_venus_second_vsync) secondVsync = nullptr;
    decltype(&pocketop_venus_get_stats) stats = nullptr;
    decltype(&pocketop_venus_describe) describe = nullptr;
    decltype(&pocketop_venus_set_spare) spare = nullptr;
    decltype(&pocketop_venus_share) share = nullptr;
    decltype(&pocketop_venus_take_display_frames) frames = nullptr;
    decltype(&pocketop_venus_take_frames) jobs = nullptr;
    std::string problem;
};

const Library& library() {
    static const Library lib = [] {
        Library l;
        void* h = dlopen("libpocketop_venus.so", RTLD_NOW | RTLD_LOCAL);
        if (!h) {
            l.problem = dlerror();
            return l;
        }
        const auto find = [h](auto& f, const char* name) { return (f = reinterpret_cast<std::remove_reference_t<decltype(f)>>(dlsym(h, name))) != nullptr; };
        if (!(find(l.start, "pocketop_venus_start") && find(l.stop, "pocketop_venus_stop") && find(l.released, "pocketop_venus_released") &&
              find(l.latched, "pocketop_venus_latched") && find(l.vsync, "pocketop_venus_vsync") && find(l.stats, "pocketop_venus_get_stats") &&
              find(l.setDisplay, "pocketop_venus_set_display") && find(l.setRefresh, "pocketop_venus_set_refresh") && find(l.setLead, "pocketop_venus_set_lead") &&
              find(l.setSecond, "pocketop_venus_set_second") && find(l.secondReleased, "pocketop_venus_second_released") &&
              find(l.secondLatched, "pocketop_venus_second_latched") && find(l.secondVsync, "pocketop_venus_second_vsync") &&
              find(l.describe, "pocketop_venus_describe") && find(l.spare, "pocketop_venus_set_spare") && find(l.share, "pocketop_venus_share") &&
              find(l.frames, "pocketop_venus_take_display_frames") && find(l.jobs, "pocketop_venus_take_frames")))
            l.problem = "libpocketop_venus.so 에 pocketop_venus.h 의 함수가 없음";
        return l;
    }();
    return lib;
}

}  // namespace

namespace {

// 렌더러에 줄 꼴. present 에 오는 것은 이 Display 다
pocketop_venus_display described(Venus::Display& of) {
    pocketop_venus_display d{};
    d.width = of.width;
    d.height = of.height;
    d.refresh_mhz = of.refreshMhz;
    d.buffer_count = static_cast<uint32_t>(of.buffers.size());
    d.buffers = of.buffers.data();
    d.direct = of.direct;
    d.vblank_lead_us = of.leadUs;
    d.present = [](void* self, uint32_t buffer, int ready, uint64_t frame, uint64_t flip) { static_cast<Venus::Display*>(self)->present(buffer, ready, frame, flip); };
    d.user = &of;
    return d;
}

}  // namespace

const std::string& Venus::problem() { return library().problem; }

std::unique_ptr<Venus> Venus::start(void* window, size_t size, const MemoryLimits& memory, const std::string& driver, int fd, Display display, std::function<void(const char*)> stopped, void (*log)(const char*), std::string& why, bool& late) {
    late = false;
    const Library& l = library();
    if (!l.problem.empty()) {
        why = l.problem;
        return nullptr;
    }
    std::unique_ptr<Venus> v(new Venus);
    v->display_ = std::make_unique<Display>(std::move(display));
    v->stopped_ = std::move(stopped);
    v->log_ = log;
    const pocketop_venus_display d = described(*v->display_);
    pocketop_venus_config c{};
    c.window = window;
    c.window_size = size;
    c.outside_max = memory.outside;
    c.own_floor = memory.ownFloor;
    c.own_hard = memory.ownHard;
    c.own_extra = memory.ownExtra;
    c.own_keep = memory.ownKeep;
    c.vulkan_driver = driver.empty() ? nullptr : driver.c_str();
    c.fd = fd;
    c.log = [](void* self, const char* line) {
        auto* v = static_cast<Venus*>(self);
        v->log_(line);
        std::lock_guard lock(v->mutex_);
        if (const std::string_view l = line, mark = "VK|장치 "; l.starts_with(mark)) v->driver_ = l.substr(mark.size());
        // display.c 의 setup_direct 가 적는 줄
        if (const std::string_view l = line, mark = "화면: 바로 그리는 길 끔: "; l.starts_with(mark)) v->notDirect_ = l.substr(mark.size());
        if (!v->venus_) v->lines_ += (v->lines_.empty() ? "" : " / ") + std::string(line);
    };
    c.stopped = [](void* self, const char* reason) { static_cast<Venus*>(self)->stopped_(reason); };
    c.user = v.get();
    c.display = &d;
    pocketop_venus* started = l.start(&c);
    late = !started && errno == ETIMEDOUT;
    std::lock_guard lock(v->mutex_);
    v->venus_ = started;
    if (started) return v;
    why = v->lines_.empty() ? "렌더러가 시작하지 못함" : v->lines_;
    return nullptr;
}

bool Venus::stop() { return library().stop(venus_); }

void Venus::released(uint32_t buffer, int fd) { library().released(venus_, buffer, fd); }
void Venus::latched(uint64_t frame, uint64_t ns) { library().latched(venus_, frame, ns); }
void Venus::vsync(uint64_t ns, uint64_t period) { library().vsync(venus_, ns, period); }

bool Venus::display(Display display) {
    auto next = std::make_unique<Display>(std::move(display));
    const pocketop_venus_display d = described(*next);
    std::string before;
    {
        std::lock_guard lock(mutex_);
        before = std::exchange(notDirect_, "");  // 새 화면의 까닭은 아래에서 다시 적힌다
    }
    const bool ok = library().setDisplay(venus_, &d);
    if (ok) {
        display_ = std::move(next);  // 앞선 것은 여기까지 살아 있어야 한다
        return true;
    }
    std::lock_guard lock(mutex_);
    notDirect_ = before;
    return false;
}

void Venus::refresh(uint32_t refreshMhz) { library().setRefresh(venus_, refreshMhz); }

void Venus::lead(int32_t leadUs) { library().setLead(venus_, leadUs); }

bool Venus::second(const Display* display) {
    std::unique_ptr<Display> next = display ? std::make_unique<Display>(*display) : nullptr;
    pocketop_venus_display d{};
    if (next) d = described(*next);
    const bool ok = library().setSecond(venus_, next ? &d : nullptr);
    second_ = ok ? std::move(next) : nullptr;  // 앞선 것은 여기까지 살아 있어야 한다
    return ok;
}

void Venus::secondReleased(uint32_t buffer, int fd) { library().secondReleased(venus_, buffer, fd); }
void Venus::secondLatched(uint64_t frame, uint64_t ns) { library().secondLatched(venus_, frame, ns); }
void Venus::secondVsync(uint64_t ns, uint64_t period) { library().secondVsync(venus_, ns, period); }

pocketop_venus_stats Venus::stats() {
    pocketop_venus_stats s{};
    library().stats(venus_, &s);
    return s;
}

void Venus::spare(uint64_t bytes) { library().spare(venus_, bytes); }

int Venus::share(uint32_t resource, uint64_t& size) { return library().share(venus_, resource, &size); }

std::string Venus::describe() {
    char text[4096];
    library().describe(venus_, text, sizeof(text));
    return text;
}

std::vector<pocketop_venus_display_frame> Venus::frames() {
    std::vector<pocketop_venus_display_frame> f(1024);
    f.resize(library().frames(venus_, f.data(), static_cast<uint32_t>(f.size())));
    return f;
}

std::vector<pocketop_venus_frame> Venus::jobs() {
    std::vector<pocketop_venus_frame> j(4096);
    j.resize(library().jobs(venus_, j.data(), static_cast<uint32_t>(j.size())));
    return j;
}

std::string Venus::notDirect() {
    std::lock_guard lock(mutex_);
    return notDirect_;
}

std::string Venus::driver() {
    std::lock_guard lock(mutex_);
    return driver_;
}

}  // namespace pocketop
