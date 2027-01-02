// gui.RendererLink 의 짝: 렌더러(Venus)와 모니터 창(Screen)을 잇는다.
#include <android/log.h>
#include <android/native_window_jni.h>
#include <jni.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/system_properties.h>
#include <unistd.h>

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
#include "hint.h"
#include "pocketop_jni.h"
#include "screen.h"
#include "venus.h"

using pocketop::Hint;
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
// 120Hz 에서는 재지 않아 렌더러의 기본을 쓴다.
constexpr int32_t kDirectLeadUs = 2000;
constexpr uint32_t kDirectLeadMhz = 75000;

// 자바가 쥐는 것. 없애는 차례가 뜻이 있다: 렌더러(stop) → 화면 → 공유 메모리
struct Link {
    uint32_t width, height, refreshMhz;
    bool direct = false;
    int32_t leadUs = 0;
    std::unique_ptr<Screen> screen;
    ToVenus sink;
    std::unique_ptr<Venus> venus;
    std::unique_ptr<Hint> hint;  // 개발판에만 있다
    void* window = nullptr;
    size_t size = 0;

    std::mutex mutex;
    std::condition_variable changed;
    bool painted = false, told = false, leaving = false;
    std::string stopped;  // 렌더러가 스스로 멈춘 까닭
    std::set<int> lends;  // lend 가 읽고 있는 소켓
    bool lent = false;    // 더 빌려주지 않는다

    // 장마다의 때를 적는 파일. 자바의 watch 스레드만 만진다
    FILE* csv = nullptr;
    std::string scene;

    ~Link() {
        if (csv) fclose(csv);
        screen.reset();
        if (window) munmap(window, size);
    }

    // 거짓이면 렌더러가 멈추지 않는다: 이 객체를 없애지 않는다
    bool stop() {
        if (!venus) return true;
        if (hint) hint->close();
        {
            std::unique_lock lock(mutex);
            lent = true;
            for (int s : lends) shutdown(s, SHUT_RDWR);
            changed.wait(lock, [this] { return lends.empty(); });
        }
        screen->attach(nullptr);
        return venus->stop();
    }

    std::string start(int windowFd, size_t bytes, uint64_t mostOutside, int socket, bool& late) {
        void* p = mmap(nullptr, bytes, PROT_READ | PROT_WRITE, MAP_SHARED, windowFd, 0);
        if (p == MAP_FAILED) return std::string("공유 메모리를 붙이지 못함: ") + strerror(errno);
        window = p;
        size = bytes;
        Venus::Display d{width, height, refreshMhz, screen->buffers(), direct, leadUs, nullptr, nullptr};
        d.present = [this](uint32_t buffer, int fd, uint64_t frame, uint64_t flip) {
            screen->present(buffer, fd, frame, flip);
            if (hint) hint->frame();
            if (frame == 1) set([this] { painted = true; });
        };
        d.stopped = [this](const char* reason) { set([&] { stopped = *reason ? reason : "까닭을 말하지 않음"; }); };
        std::string why;
        venus = Venus::start(window, size, mostOutside, socket, std::move(d), log, why, late);
        if (!venus) return why;
        sink.venus = venus.get();
        screen->attach(&sink);
        if (hint) hint->open([this] { return venus->threads(); });
        return "";
    }

    // 시험용 고르기를 읽는다 (docs/DEBUGGING.md)
    void choose() {
        if (hint) hint->choose(property("debug.pocketop.hint"), property("debug.pocketop.hint.vcpus"));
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

    std::string way() { return std::string(direct ? "바로" : "복사") + (leadUs ? "+" + std::to_string(leadUs) : "") + ", 드라이버 " + venus->driver(); }

    // 1초에 한 번쯤. debug.pocketop.frames 가 장면의 이름이면 folder/<이름>.csv 에 적는다. 적고 있으면 참
    bool record(const std::string& folder) {
        const std::string want = property("debug.pocketop.frames");
        drain(want != scene);
        if (want == scene) return csv;
        scene = want;
        if (scene.empty() || scene.find_first_not_of("abcdefghijklmnopqrstuvwxyz0123456789-") != std::string::npos) return false;
        mkdir(folder.c_str(), 0700);
        csv = fopen((folder + "/" + scene + ".csv").c_str(), "we");
        if (!csv) return false;
        fprintf(csv, "# %ux%u, %u.%03uHz, 버퍼 %zu, 길 %s\n%s", width, height, refreshMhz / 1000, refreshMhz % 1000, screen->buffers().size(), way().c_str(),
                pocketop::FrameLog::kColumns);
        venus->frames();  // 켜기 전의 것은 버린다
        venus->jobs();
        screen->startLog();
        return true;
    }

    void drain(bool last) {
        if (!csv) return;
        const std::string lines = screen->log(venus->frames(), last);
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

JNI(jlong, nativeOpen)(JNIEnv* env, jclass, jint width, jint height, jfloat hz, jboolean trial, jobjectArray outWhy) {
    auto l = std::make_unique<Link>();
    l->width = static_cast<uint32_t>(width);
    l->height = static_cast<uint32_t>(height);
    l->refreshMhz = static_cast<uint32_t>(hz * 1000);
    if (trial) {
        l->hint = std::make_unique<Hint>();
        l->hint->period(static_cast<int64_t>(1e9f / hz));
        l->choose();
    }
    std::string why = Venus::problem();
    l->direct = property("debug.pocketop.screen") == "direct";
    l->leadUs = static_cast<int32_t>(strtol(property("debug.pocketop.lead").c_str(), nullptr, 10));
    if (l->direct && !l->leadUs && l->refreshMhz <= kDirectLeadMhz) l->leadUs = kDirectLeadUs;
    if (why.empty()) l->screen = Screen::open(l->width, l->height, why, l->direct);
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

// 상대가 끊거나 렌더러가 멈출 때까지 돌아오지 않는다
JNI(void, nativeLend)(JNIEnv*, jclass, jlong handle, jint socket) { link(handle)->lend(socket); }

JNI(void, nativeRefresh)(JNIEnv*, jclass, jlong handle, jfloat hz) {
    link(handle)->screen->refresh(hz);
    if (link(handle)->hint && hz > 0) link(handle)->hint->period(static_cast<int64_t>(1e9f / hz));
}

// 다음 일을 기다린다: 1 첫 장이 나왔다, 2 렌더러가 스스로 멈췄다, 3 1초 동안 아무 일도 없었다, 0 nativeLeave 가 불렸다
JNI(jint, nativeNext)(JNIEnv*, jclass, jlong handle) {
    Link* l = link(handle);
    std::unique_lock lock(l->mutex);
    if (!l->changed.wait_for(lock, std::chrono::seconds(1), [l] { return l->leaving || !l->stopped.empty() || (l->painted && !l->told); })) {
        lock.unlock();
        l->choose();
        return 3;
    }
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
        s += ", 길 " + l->way() + ", 프로그램 " + std::to_string(v.contexts) + ", 멈춘 프로그램 " + std::to_string(v.dead_contexts) +
             ", 치우지 못한 프로그램 " + std::to_string(v.stuck_contexts) + (l->hint ? "\n" + l->hint->describe() : "") + "\nGPU 메모리: " + l->venus->describe();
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
    link(handle)->screen->input(monotonic());
}

// 렌더러를 멈추고 빌려주던 것을 끊는다. 거짓이면 렌더러가 멈추지 않으니 nativeFree 를 부르지 않고 프로세스를 끝낸다
JNI(jboolean, nativeStop)(JNIEnv*, jclass, jlong handle) { return link(handle)->stop(); }

// 이 손잡이를 쥔 스레드가 모두 나간 뒤에
JNI(void, nativeFree)(JNIEnv*, jclass, jlong handle) { delete link(handle); }
