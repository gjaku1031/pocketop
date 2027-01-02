// gui.RendererLink 의 짝: 렌더러(Venus)와 모니터 창(Screen)을, 둘째 화면이 켜져 있으면 폰의 화면도 잇는다.
#include <android/log.h>
#include <android/native_window_jni.h>
#include <jni.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/system_properties.h>
#include <unistd.h>

#include <atomic>
#include <cerrno>
#include <chrono>
#include <condition_variable>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <memory>
#include <mutex>
#include <set>
#include <string>

#include "frame_log.h"
#include "pocketop_jni.h"
#include "screen.h"
#include "venus.h"

using pocketop::MemoryLimits;
using pocketop::Screen;
using pocketop::Venus;

namespace {

void log(const char* line) { __android_log_write(ANDROID_LOG_INFO, "PocketopVenus", line); }

// 시험할 때 adb 로만 바꾸는 것 (docs/DEBUGGING.md "화면의 길 견주기")
std::string property(const char* name) {
    char value[PROP_VALUE_MAX] = {};
    __system_property_get(name, value);
    return value;
}

int64_t monotonic() {
    timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1'000'000'000LL + t.tv_nsec;
}

struct ToVenus : Screen::Sink {
    Venus* venus = nullptr;
    void released(uint32_t buffer, int fd) override { venus->released(buffer, fd); }
    void latched(uint64_t frame, uint64_t ns) override { venus->latched(frame, ns); }
    void vsync(uint64_t ns, uint64_t period) override { venus->vsync(ns, period); }
};

// 바로 그리는 길에서 게스트의 vblank 를 화면이 집는 때보다 앞에 두는 만큼. 장이 한 번 박자를 놓치면 앞 장의 버퍼가 한 박자 더
// 화면에 남아 다음 그리기가 10ms 를 기다리고, KWin 은 그 한 장 때문에 몇 초 동안 일찍 그리기 시작한다. 그래서 복사 길의
// 1000 보다 넉넉히 둔다. S26 60Hz 에서 집히기 2.5ms 앞에 넘긴 장은 2000장 가운데 하나도 놓치지 않았다.
constexpr int32_t kDirectLeadUs = 2000;
// 이보다 빠른 모니터에서는 복사 길이 기본이다: 플립7 의 120Hz 에서 바로 그리는 길은 초당 71~91장, 복사 길은 110~117장이었다.
// 그 뒤의 고침(물러난 버퍼 기다리기, 앞당김)은 60Hz 에서만 쟀다.
constexpr uint32_t kDirectMostMhz = 75000;
struct ToSecond : Screen::Sink {
    Venus* venus = nullptr;
    void released(uint32_t buffer, int fd) override { venus->secondReleased(buffer, fd); }
    void latched(uint64_t frame, uint64_t ns) override { venus->secondLatched(frame, ns); }
    void vsync(uint64_t ns, uint64_t period) override { venus->secondVsync(ns, period); }
};

// 둘째 화면의 주사율. 폰의 화면이 120Hz 로 돌아도 60 이다: 그리는 일이 모니터의 몫을 덜 먹는다. 안드로이드에는 청하지 않는다: 폰의 화면이
// 60Hz 로 바뀌면 모니터도 그 박자를 따를 수 있다.
constexpr float kSecondHz = 60;

// 모니터 하나. 크기나 길이 다른 모니터로 바뀌면 통째로 새것이 된다
struct Monitor {
    const uint32_t width, height;
    std::atomic<uint32_t> refreshMhz;
    bool direct = false;
    std::string noBuffers;  // 바로 그릴 버퍼를 만들지 못해 복사로 돌아간 까닭
    std::atomic<int32_t> leadUs = 0;
    bool shown = false;  // 그림이 나온 적이 있다. Link 의 mutex 로 지킨다
    std::unique_ptr<Screen> screen;

    Monitor(uint32_t w, uint32_t h, uint32_t mhz) : width(w), height(h), refreshMhz(mhz) {}

    // 이 주사율의 모니터에 바로 그리는가
    static bool directAt(uint32_t mhz) {
        const std::string way = property("debug.pocketop.screen");
        return way == "direct" || (way != "copy" && mhz <= kDirectMostMhz);
    }

    static std::shared_ptr<Monitor> open(uint32_t w, uint32_t h, uint32_t mhz, std::string& why) {
        auto m = std::make_shared<Monitor>(w, h, mhz);
        m->direct = directAt(mhz);
        m->screen = Screen::open(w, h, why, m->direct);
        if (!m->screen && m->direct) {
            m->noBuffers = why;
            m->direct = false;
            m->screen = Screen::open(w, h, why);
        }
        m->leadUs = m->wantedLead();
        return m->screen ? m : nullptr;
    }

    // 지금 속성대로면 앞에 둘 만큼. 0 이면 렌더러의 기본
    int32_t wantedLead() const {
        const auto us = static_cast<int32_t>(strtol(property("debug.pocketop.lead").c_str(), nullptr, 10));
        return !us && direct && refreshMhz <= kDirectMostMhz ? kDirectLeadUs : us;
    }
};

// 자바가 쥐는 것. 없애는 차례가 뜻이 있다: 렌더러(stop) → 화면 → 공유 메모리
struct Link {
    // 지금의 모니터와, 새것의 첫 장이 나올 때까지 창에 남겨 두는 앞의 것. 바꾸는 것은 자바의 한 스레드이고, 읽는 쪽은 monitor() 로 얻는다
    std::shared_ptr<Monitor> main, before;
    ToVenus sink;
    std::unique_ptr<Venus> venus;
    // 둘째 화면. 꺼져 있으면 null. 자바가 한 번에 한 스레드에서만 만진다
    std::unique_ptr<Screen> second;
    ToSecond secondSink;
    void* window = nullptr;
    size_t size = 0;

    std::mutex mutex;
    std::condition_variable changed;
    bool painted = false, told = false, leaving = false;
    bool secondPainted = false;  // 둘째 화면의 첫 장이 나왔고 아직 알리지 않았다
    std::string stopped;  // 렌더러가 스스로 멈춘 까닭
    std::set<int> lends;  // lend 가 읽고 있는 소켓
    bool lent = false;    // 더 빌려주지 않는다

    // 장마다의 때를 적는 파일. 자바의 watch 스레드만 만진다
    FILE* csv = nullptr;
    std::string scene;
    std::shared_ptr<Monitor> recorded;

    ~Link() {
        if (csv) fclose(csv);
        recorded.reset();
        second.reset();
        before.reset();
        main.reset();
        if (window) munmap(window, size);
    }

    // 거짓이면 렌더러가 멈추지 않는다: 이 객체를 없애지 않는다
    bool stop() {
        if (!venus) return true;
        {
            std::unique_lock lock(mutex);
            lent = true;
            for (int s : lends) shutdown(s, SHUT_RDWR);
            changed.wait(lock, [this] { return lends.empty(); });
        }
        monitor()->screen->attach(nullptr);
        if (second) second->attach(nullptr);
        return venus->stop();
    }

    std::shared_ptr<Monitor> monitor() {
        std::lock_guard lock(mutex);
        return main;
    }

    // 이 모니터를 렌더러에 줄 꼴
    Venus::Display described(const std::shared_ptr<Monitor>& m) {
        m->screen->onFirst([this, to = m.get()] { set([to] { to->shown = true; }); });
        Venus::Display d{m->width, m->height, m->refreshMhz, m->screen->buffers(), m->direct, m->leadUs, nullptr};
        d.present = [this, to = m.get()](uint32_t buffer, int fd, uint64_t frame, uint64_t flip) {
            to->screen->present(buffer, fd, frame, flip);
            if (frame == 1) set([this] { painted = true; });
        };
        return d;
    }

    // 데스크탑의 크기와 주사율을 바꾼다. 됐으면 "". 안 되면 까닭이고 앞의 것이 그대로 돈다. 새 그림은 창에 펴야(nativeShow) 보이고, 앞의 그림은 그때까지 창에
    // 남는다
    std::string resize(uint32_t w, uint32_t h, float hz) {
        const auto old = monitor();
        const auto mhz = static_cast<uint32_t>(hz * 1000);
        if (old->width == w && old->height == h && old->direct == (Monitor::directAt(mhz) && old->noBuffers.empty())) {
            venus->refresh(mhz);
            old->refreshMhz = mhz;
            old->screen->refresh(hz);
            return "";
        }
        // 화면 버퍼는 두 벌까지만: 앞 모니터의 첫 장이 나오기 전에 또 바뀌었으면 그 아래 남겨 둔 그림은 여기서 놓는다
        sweep(true);
        std::string why;
        const int64_t began = monotonic();
        const auto next = Monitor::open(w, h, mhz, why);
        if (!next) return why;
        next->screen->refresh(hz);
        const int64_t opened = monotonic();
        old->screen->attach(nullptr);
        const bool ok = venus->display(described(next));
        // 둘째 시간 동안은 앞 화면의 버퍼가 돌아오지 않는다: 100ms 를 넘으면 게스트가 그 장을 스스로 끝낸다
        log(("모니터를 " + std::to_string(w) + "x" + std::to_string(h) + " " + std::to_string(mhz / 1000) + "Hz 로 " + (ok ? "바꿈" : "바꾸지 못함") + ": 버퍼 " +
             std::to_string((opened - began) / 1'000'000) + "ms, 렌더러의 화면 " + std::to_string((monotonic() - opened) / 1'000'000) + "ms")
                .c_str());
        if (!ok) {
            old->screen->attach(&sink);
            return "렌더러가 모니터를 바꾸지 못함";
        }
        next->screen->attach(&sink);
        set([&] {
            main = next;
            if (old->shown) before = old;
        });
        return "";
    }

    // 바꾼 모니터의 그림이 나왔으면 그 아래에 있던 것을 치운다
    void sweep(bool now) {
        std::shared_ptr<Monitor> gone;
        set([&] {
            if (now || main->shown) gone = std::move(before);
        });
    }

    // 둘째 화면을 이 크기로 켜거나 바꾼다. 너비가 0 이면 끈다. 됐으면 ""
    std::string setSecond(uint32_t w, uint32_t h) {
        if (second) second->attach(nullptr);
        std::string why;
        std::unique_ptr<Screen> next = w ? Screen::open(w, h, why) : nullptr;
        bool ok = false;
        if (next) {
            next->refresh(kSecondHz);
            // 둘째는 늘 복사하는 길이다: 바로 그리는 길은 첫째 화면의 버퍼만 빌려준다
            Venus::Display d{w, h, static_cast<uint32_t>(kSecondHz * 1000), next->buffers(), false, 0, nullptr};
            d.present = [this, to = next.get()](uint32_t buffer, int fd, uint64_t frame, uint64_t flip) {
                to->present(buffer, fd, frame, flip);
                if (frame == 1) set([this] { secondPainted = true; });
            };
            ok = venus->second(&d);
            if (!ok) why = "렌더러가 둘째 화면을 만들지 못함";
        }
        if (!ok) {
            venus->second(nullptr);
            next.reset();
        }
        second = std::move(next);  // 앞선 화면은 렌더러가 손을 뗀 뒤에 없앤다
        set([&] { secondPainted = secondPainted && second; });
        if (!second) return why;
        secondSink.venus = venus.get();
        second->attach(&secondSink);
        return "";
    }

    std::string start(int windowFd, size_t bytes, const MemoryLimits& memory, const std::string& driver, int socket, bool& late) {
        void* p = mmap(nullptr, bytes, PROT_READ | PROT_WRITE, MAP_SHARED, windowFd, 0);
        if (p == MAP_FAILED) return std::string("공유 메모리를 붙이지 못함: ") + strerror(errno);
        window = p;
        size = bytes;
        std::string why;
        venus = Venus::start(
            window, size, memory, driver, socket, described(monitor()), [this](const char* reason) { set([&] { stopped = *reason ? reason : "까닭을 말하지 않음"; }); }, log, why, late);
        if (!venus) return why;
        sink.venus = venus.get();
        monitor()->screen->attach(&sink);
        return "";
    }

    // 영상 해독 프로세스가 번호로 묻는 자원의 메모리를 빌려준다. 상대가 끊거나 렌더러가 멈출 때까지 돌아오지 않는다.
    // [자원 번호 4] → [상태 4][0 4][크기 8] 과, 상태가 0 이면 파일 하나
    void lend(int socket) {
        {
            std::lock_guard lock(mutex);
            if (lent || !venus) return;
            lends.insert(socket);
        }
        struct Reply {
            int32_t status;
            uint32_t zero;
            uint64_t size;
        };
        for (uint32_t resource; recv(socket, &resource, sizeof(resource), MSG_WAITALL) == sizeof(resource);) {
            Reply reply{};
            const int fd = venus->share(resource, reply.size);
            reply.status = fd < 0 ? -1 : 0;
            iovec iov{&reply, sizeof(reply)};
            alignas(cmsghdr) char control[CMSG_SPACE(sizeof(int))] = {};
            msghdr msg{};
            msg.msg_iov = &iov;
            msg.msg_iovlen = 1;
            if (fd >= 0) {
                msg.msg_control = control;
                msg.msg_controllen = sizeof(control);
                cmsghdr* c = CMSG_FIRSTHDR(&msg);
                c->cmsg_level = SOL_SOCKET;
                c->cmsg_type = SCM_RIGHTS;
                c->cmsg_len = CMSG_LEN(sizeof(int));
                memcpy(CMSG_DATA(c), &fd, sizeof(fd));
            }
            const ssize_t sent = sendmsg(socket, &msg, MSG_NOSIGNAL);
            if (fd >= 0) close(fd);
            if (sent != sizeof(reply)) break;
        }
        set([&] { lends.erase(socket); });
    }

    std::string way() {
        const auto m = monitor();
        const std::string no = m->noBuffers.empty() ? venus->notDirect() : m->noBuffers, lead = m->leadUs ? "+" + std::to_string(m->leadUs) : "";
        return (m->direct && no.empty() ? "바로" : "복사") + lead + (no.empty() ? "" : " (바로 그리는 길을 못 씀: " + no + ")") + ", 드라이버 " + venus->driver();
    }

    // 1초에 한 번쯤. debug.pocketop.frames 가 장면의 이름이면 folder/<이름>.csv 에 적는다. 적고 있으면 참
    bool record(const std::string& folder) {
        const std::string want = property("debug.pocketop.frames");
        const auto m = monitor();
        const bool moved = lead(*m);
        // 모니터나 앞에 두는 만큼이 바뀌면 거기서 끝낸다: 한 파일은 한 크기와 한 길의 것이다
        drain(want != scene || m != recorded || moved);
        if (want == scene) return csv;
        scene = want;
        if (scene.empty() || scene.find_first_not_of("abcdefghijklmnopqrstuvwxyz0123456789-") != std::string::npos) return false;
        mkdir(folder.c_str(), 0700);
        csv = fopen((folder + "/" + scene + ".csv").c_str(), "we");
        if (!csv) return false;
        fprintf(csv, "# %ux%u, %u.%03uHz, 버퍼 %zu, 길 %s\n%s", m->width, m->height, m->refreshMhz / 1000, m->refreshMhz % 1000, m->screen->buffers().size(), way().c_str(),
                pocketop::FrameLog::kColumns);
        venus->frames();  // 켜기 전의 것은 버린다
        venus->jobs();
        m->screen->startLog();
        recorded = m;
        return true;
    }

    // 속성이 바뀌었으면 데스크탑을 켠 채로 듣게 한다. 바뀌었으면 참
    bool lead(Monitor& m) {
        const int32_t us = m.wantedLead();
        if (us == m.leadUs) return false;
        venus->lead(us);
        m.leadUs = us;
        return true;
    }

    void drain(bool last) {
        if (!csv) return;
        const std::string lines = recorded->screen->log(venus->frames(), last);
        fwrite(lines.data(), 1, lines.size(), csv);
        uint64_t queued = 0, gpu = 0;
        const auto jobs = venus->jobs();
        for (const auto& j : jobs) queued += j.queued_us, gpu += j.gpu_us;
        fprintf(csv, "gpu,%lld,%zu,%llu,%llu\n", static_cast<long long>(monotonic()), jobs.size(), static_cast<unsigned long long>(queued),
                static_cast<unsigned long long>(gpu));
        fflush(csv);
        if (!last) return;
        fclose(csv);
        csv = nullptr;
        recorded.reset();
    }

    template <typename F>
    void set(F change) {
        std::lock_guard lock(mutex);
        change();
        changed.notify_all();
    }
};

Link* link(jlong handle) { return reinterpret_cast<Link*>(handle); }

// 드라이버가 준 이름이 섞인 글이라 바이트로 넘긴다: NewStringUTF 는 틀린 UTF-8 에서 프로세스를 죽인다
jbyteArray bytes(JNIEnv* env, const std::string& s) {
    const auto n = static_cast<jsize>(s.size());
    jbyteArray a = env->NewByteArray(n);
    env->SetByteArrayRegion(a, 0, n, reinterpret_cast<const jbyte*>(s.data()));
    return a;
}

}  // namespace

#define JNI(ret, name) extern "C" JNIEXPORT ret JNICALL POCKETOP_JNI(gui_RendererLink_##name)

JNI(jlong, nativeOpen)(JNIEnv* env, jclass, jint width, jint height, jfloat hz, jobjectArray outWhy) {
    auto l = std::make_unique<Link>();
    std::string why = Venus::problem();
    if (why.empty()) l->main = Monitor::open(static_cast<uint32_t>(width), static_cast<uint32_t>(height), static_cast<uint32_t>(hz * 1000), why);
    if (l->main) return reinterpret_cast<jlong>(l.release());
    env->SetObjectArrayElement(outWhy, 0, bytes(env, why));
    return 0;
}

// outLate 는 게스트가 아직 답하지 않는지, outOwn 은 준 드라이버로 도는지
JNI(jbyteArray, nativeStart)(JNIEnv* env, jclass, jlong handle, jint windowFd, jlong size, jlongArray limits, jstring driver, jint socket, jbooleanArray outLate,
                            jbooleanArray outOwn) {
    bool late = false;
    jlong most[5];  // 차례는 GpuRoom.limits
    env->GetLongArrayRegion(limits, 0, 5, most);
    const MemoryLimits memory{static_cast<uint64_t>(most[0]), static_cast<uint64_t>(most[1]), static_cast<uint64_t>(most[2]), static_cast<uint64_t>(most[3]),
                              static_cast<uint64_t>(most[4])};
    std::string name;
    if (driver) {
        const char* s = env->GetStringUTFChars(driver, nullptr);
        name = s;
        env->ReleaseStringUTFChars(driver, s);
    }
    const std::string why = link(handle)->start(windowFd, static_cast<size_t>(size), memory, name, socket, late);
    const jboolean l = late;
    env->SetBooleanArrayRegion(outLate, 0, 1, &l);
    const jboolean own = why.empty() && link(handle)->venus->stats().own_driver;
    env->SetBooleanArrayRegion(outOwn, 0, 1, &own);
    return why.empty() ? nullptr : bytes(env, why);
}

JNI(void, nativeShow)(JNIEnv* env, jclass, jlong handle, jobject surface, jint left, jint top, jfloat scale, jfloat wantedHz, jboolean same) {
    ANativeWindow* w = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
    // 크기를 막 바꿨으면 앞의 그림이 새 그림이 나올 때까지 그 아래에 남는다. 창이 바뀌었으면 거기에 있던 것은 소용없다
    if (!same) link(handle)->sweep(true);
    link(handle)->monitor()->screen->window(w, {left, top, scale, wantedHz});
    if (w) ANativeWindow_release(w);
}

// 데스크탑을 이 크기와 주사율로 바꾼다. 수십 ms 막힌다. 안 되면 까닭이고 앞의 크기 그대로다. 도는 동안만 부른다. nativeSecond 와 겹치지 않게
JNI(jbyteArray, nativeResize)(JNIEnv* env, jclass, jlong handle, jint width, jint height, jfloat hz) {
    const std::string why = link(handle)->resize(static_cast<uint32_t>(width), static_cast<uint32_t>(height), hz);
    return why.empty() ? nullptr : bytes(env, why);
}

// 둘째 화면을 켜거나(크기가 바뀌었으면 다시) 너비 0 으로 끈다. 수십 ms 막힌다. 안 되면 까닭이고 꺼진 채다. 도는 동안만 부른다
JNI(jbyteArray, nativeSecond)(JNIEnv* env, jclass, jlong handle, jint width, jint height) {
    const std::string why = link(handle)->setSecond(static_cast<uint32_t>(width), static_cast<uint32_t>(height));
    return why.empty() ? nullptr : bytes(env, why);
}

// 둘째 화면을 크기가 이만한 창에 가득 편다. null 이면 손을 뗀다
JNI(void, nativeShowSecond)(JNIEnv* env, jclass, jlong handle, jobject surface, jint width, jint height) {
    Link* l = link(handle);
    if (!l->second) return;
    ANativeWindow* w = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
    AHardwareBuffer_Desc d{};
    AHardwareBuffer_describe(l->second->buffers()[0], &d);
    Screen::Place place{0, 0, 1, 0};
    if (w) {
        place.scale = static_cast<float>(width) / static_cast<float>(d.width);
        place.scaleY = static_cast<float>(height) / static_cast<float>(d.height);
    }
    l->second->window(w, place);
    if (w) ANativeWindow_release(w);
}

// 공유 창 밖에 지금보다 더 잡아도 되는 메모리 (바이트). 도는 동안만 부른다
JNI(void, nativeSpare)(JNIEnv*, jclass, jlong handle, jlong bytes) { link(handle)->venus->spare(static_cast<uint64_t>(bytes)); }

// 상대가 끊거나 렌더러가 멈출 때까지 돌아오지 않는다
JNI(void, nativeLend)(JNIEnv*, jclass, jlong handle, jint socket) { link(handle)->lend(socket); }

JNI(void, nativeRefresh)(JNIEnv*, jclass, jlong handle, jfloat hz) { link(handle)->monitor()->screen->refresh(hz); }

// 다음 일을 기다린다: 1 첫 장이 나왔다, 2 렌더러가 스스로 멈췄다, 3 1초 동안 아무 일도 없었거나 자바가 할 일이 없다, 4 둘째 화면의 첫 장이 나왔다, 0 nativeLeave 가 불렸다
JNI(jint, nativeNext)(JNIEnv*, jclass, jlong handle) {
    Link* l = link(handle);
    l->sweep(false);
    std::unique_lock lock(l->mutex);
    if (!l->changed.wait_for(lock, std::chrono::seconds(1), [l] { return l->leaving || (l->before && l->main->shown) || !l->stopped.empty() || (l->painted && !l->told) || l->secondPainted; })) return 3;
    if (l->leaving) return 0;
    if (!l->stopped.empty()) return 2;
    if (l->before && l->main->shown) {
        lock.unlock();
        l->sweep(false);
        return 3;
    }
    if (l->painted && !l->told) {
        l->told = true;
        return 1;
    }
    l->secondPainted = false;
    return 4;
}

JNI(jbyteArray, nativeStopped)(JNIEnv* env, jclass, jlong handle) {
    std::lock_guard lock(link(handle)->mutex);
    return bytes(env, link(handle)->stopped);
}

JNI(void, nativeLeave)(JNIEnv*, jclass, jlong handle) {
    link(handle)->set([l = link(handle)] { l->leaving = true; });
}

JNI(jbyteArray, nativeStats)(JNIEnv* env, jclass, jlong handle) {
    Link* l = link(handle);
    std::string s = l->monitor()->screen->shown();
    if (l->venus) {
        const auto v = l->venus->stats();
        s += ", 길 " + l->way() + ", 켠 뒤로 바로 낸 장 " + std::to_string(v.direct_frames) + "·복사한 장 " + std::to_string(v.copied_frames) + ", 프로그램 " + std::to_string(v.contexts) + ", 멈춘 프로그램 " + std::to_string(v.dead_contexts) +
             ", 치우지 못한 프로그램 " + std::to_string(v.stuck_contexts) + "\nGPU 메모리: " + l->venus->describe();
    }
    return bytes(env, s);
}

// 장마다의 때를 적는다. 적고 있으면 참
JNI(jboolean, nativeRecord)(JNIEnv* env, jclass, jlong handle, jstring folder) {
    const char* f = env->GetStringUTFChars(folder, nullptr);
    const bool on = link(handle)->record(f);
    env->ReleaseStringUTFChars(folder, f);
    return on;
}

// 게스트에 입력을 보낸 때
JNI(void, nativeInput)(JNIEnv*, jclass, jlong handle) {
    link(handle)->monitor()->screen->input(monotonic());
}

// 둘째 화면이 지난번에 물은 뒤 낸 장들. 꺼져 있으면 null
JNI(jbyteArray, nativeSecondStats)(JNIEnv* env, jclass, jlong handle) {
    Link* l = link(handle);
    return l->second ? bytes(env, l->second->shown() + ", 길 복사") : nullptr;
}

// 렌더러를 멈추고 빌려주던 것을 끊는다. 거짓이면 렌더러가 멈추지 않으니 nativeFree 를 부르지 않고 프로세스를 끝낸다
JNI(jboolean, nativeStop)(JNIEnv*, jclass, jlong handle) { return link(handle)->stop(); }

// 이 손잡이를 쥔 스레드가 모두 나간 뒤에
JNI(void, nativeFree)(JNIEnv*, jclass, jlong handle) { delete link(handle); }
