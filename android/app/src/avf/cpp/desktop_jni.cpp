// gui.RendererLink 의 짝: 렌더러(Venus)와 모니터 창(Screen)을 잇는다.
#include <android/log.h>
#include <android/native_window_jni.h>
#include <jni.h>
#include <sys/mman.h>
#include <unistd.h>

#include <cerrno>
#include <chrono>
#include <condition_variable>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>

#include "pocketop_jni.h"
#include "screen.h"
#include "venus.h"

using pocketop::Screen;
using pocketop::Venus;

namespace {

void log(const char* line) { __android_log_write(ANDROID_LOG_INFO, "PocketopVenus", line); }

struct ToVenus : Screen::Sink {
    Venus* venus = nullptr;
    void released(uint32_t buffer, int fd) override { venus->released(buffer, fd); }
    void latched(uint64_t frame, uint64_t ns) override { venus->latched(frame, ns); }
    void vsync(uint64_t ns, uint64_t period) override { venus->vsync(ns, period); }
};

// 자바가 쥐는 것. 없애는 차례가 뜻이 있다: 렌더러(stop) → 화면 → 공유 메모리
struct Link {
    uint32_t width, height, refreshMhz;
    std::unique_ptr<Screen> screen;
    ToVenus sink;
    std::unique_ptr<Venus> venus;
    void* window = nullptr;
    size_t size = 0;

    std::mutex mutex;
    std::condition_variable changed;
    bool painted = false, told = false, leaving = false;
    std::string stopped;  // 렌더러가 스스로 멈춘 까닭

    ~Link() {
        screen.reset();
        if (window) munmap(window, size);
    }

    // 거짓이면 렌더러가 멈추지 않는다: 이 객체를 없애지 않는다
    bool stop() {
        if (!venus) return true;
        screen->attach(nullptr);
        return venus->stop();
    }

    std::string start(int windowFd, size_t bytes, uint64_t mostOutside, int socket, bool& late) {
        void* p = mmap(nullptr, bytes, PROT_READ | PROT_WRITE, MAP_SHARED, windowFd, 0);
        if (p == MAP_FAILED) return std::string("공유 메모리를 붙이지 못함: ") + strerror(errno);
        window = p;
        size = bytes;
        Venus::Display d{width, height, refreshMhz, screen->buffers(), nullptr, nullptr};
        d.present = [this](uint32_t buffer, int fd, uint64_t frame, uint64_t flip) {
            screen->present(buffer, fd, frame, flip);
            if (frame == 1) set([this] { painted = true; });
        };
        d.stopped = [this](const char* reason) { set([&] { stopped = *reason ? reason : "까닭을 말하지 않음"; }); };
        std::string why;
        venus = Venus::start(window, size, mostOutside, socket, std::move(d), log, why, late);
        if (!venus) return why;
        sink.venus = venus.get();
        screen->attach(&sink);
        return "";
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
    l->width = static_cast<uint32_t>(width);
    l->height = static_cast<uint32_t>(height);
    l->refreshMhz = static_cast<uint32_t>(hz * 1000);
    std::string why = Venus::problem();
    if (why.empty()) l->screen = Screen::open(l->width, l->height, why);
    if (l->screen) return reinterpret_cast<jlong>(l.release());
    env->SetObjectArrayElement(outWhy, 0, bytes(env, why));
    return 0;
}

JNI(jbyteArray, nativeStart)(JNIEnv* env, jclass, jlong handle, jint windowFd, jlong size, jlong mostOutside, jint socket, jbooleanArray outLate) {
    bool late = false;
    const std::string why = link(handle)->start(windowFd, static_cast<size_t>(size), static_cast<uint64_t>(mostOutside), socket, late);
    const jboolean l = late;
    env->SetBooleanArrayRegion(outLate, 0, 1, &l);
    return why.empty() ? nullptr : bytes(env, why);
}

JNI(void, nativeShow)(JNIEnv* env, jclass, jlong handle, jobject surface, jint left, jint top, jfloat scale, jfloat wantedHz) {
    ANativeWindow* w = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
    link(handle)->screen->window(w, {left, top, scale, wantedHz});
    if (w) ANativeWindow_release(w);
}

// 공유 창 밖에 지금보다 더 잡아도 되는 메모리 (바이트). 도는 동안만 부른다
JNI(void, nativeSpare)(JNIEnv*, jclass, jlong handle, jlong bytes) { link(handle)->venus->spare(static_cast<uint64_t>(bytes)); }

JNI(void, nativeRefresh)(JNIEnv*, jclass, jlong handle, jfloat hz) { link(handle)->screen->refresh(hz); }

// 다음 일을 기다린다: 1 첫 장이 나왔다, 2 렌더러가 스스로 멈췄다, 3 1초 동안 아무 일도 없었다, 0 nativeLeave 가 불렸다
JNI(jint, nativeNext)(JNIEnv*, jclass, jlong handle) {
    Link* l = link(handle);
    std::unique_lock lock(l->mutex);
    if (!l->changed.wait_for(lock, std::chrono::seconds(1), [l] { return l->leaving || !l->stopped.empty() || (l->painted && !l->told); })) return 3;
    if (l->leaving) return 0;
    if (!l->stopped.empty()) return 2;
    l->told = true;
    return 1;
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
    std::string s = l->screen->shown();
    if (l->venus) {
        const auto v = l->venus->stats();
        s += ", 프로그램 " + std::to_string(v.contexts) + ", 멈춘 프로그램 " + std::to_string(v.dead_contexts) +
             ", 치우지 못한 프로그램 " + std::to_string(v.stuck_contexts) + "\nGPU 메모리: " + l->venus->describe();
    }
    return bytes(env, s);
}

// 거짓이면 아무것도 없애지 않았다: 렌더러가 멈추지 않으니 프로세스를 끝낸다
JNI(jboolean, nativeClose)(JNIEnv*, jclass, jlong handle) {
    if (!link(handle)->stop()) return false;
    delete link(handle);
    return true;
}
