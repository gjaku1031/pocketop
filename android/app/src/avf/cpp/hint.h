// 시험용 (docs/DEBUGGING.md): 화면이 움직이는 동안만 안드로이드의 힌트(ADPF, APerformanceHint)로 CPU 를 청하고, 멎으면 세션을 닫는다.
// 세션을 남겨 두지 않고 닫는 까닭: 소식이 끊긴 세션을 폰이 언제 놓는지는 폰마다 다르다.
#pragma once
#include <condition_variable>
#include <cstdint>
#include <functional>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "motion.h"

struct APerformanceHintSession;

namespace pocketop {

class Hint {
public:
    using Threads = std::function<std::vector<int32_t>()>;

    ~Hint() { close(); }

    // threads 는 그리기에 드는 스레드들. 이 객체의 스레드에서 1초에 한 번까지 부르고, close 가 돌아온 뒤에는 부르지 않는다
    void open(Threads threads);
    // 세션을 모두 닫고 스레드를 끝낸다. 뒤에 오는 frame 은 아무 일도 하지 않는다
    void close();

    // 고른 것을 받는다. mode: "" 끔, "renderer" 그리기 스레드만, "vcpu" 거기에 가상 머신의 코어까지.
    // vcpus 는 쉼표로 나눈 vCPU 의 tid. 앱은 crosvm 의 스레드를 읽을 수 없어 재는 사람이 adb 로 넣는다. 처음 부를 때 이미 들어 있던 것은
    // 앞의 가상 머신의 번호일 수 있어, 한 번 바뀔 때까지 쓰지 않는다.
    void choose(const std::string& mode, const std::string& vcpus);
    // 한 박자의 길이 (ns)
    void period(int64_t ns);
    // 새 장이 나왔다. 막히지 않는다
    void frame();

    // 한 줄. 수는 mode 를 마지막으로 바꾼 뒤의 것이다
    std::string describe();

private:
    struct Session {
        APerformanceHintSession* session;
        const char* who;
        std::vector<int32_t> tids;
    };
    struct Choice {
        std::string mode;
        std::vector<int32_t> vcpus;
        std::string problem;  // vcpus 를 쓰지 못하는 까닭
    };

    void run();
    void hold(const Choice& choice, int64_t period);
    void refreshThreads();
    void report(int64_t period);
    void release();
    void add(const char* who, std::vector<int32_t> tids, int64_t period);
    void wrong(const std::string& what);

    std::mutex mutex_;
    std::condition_variable changed_;
    std::thread thread_;
    Threads threads_;
    bool leaving_ = false, news_ = false;
    uint64_t frames_ = 0;
    int64_t last_ = 0, period_ = 16'666'667;
    Choice choice_;
    bool asked_ = false;
    std::string stale_;  // 처음부터 들어 있던 vcpus

    // 셈과 지금. mutex_
    std::vector<Session> now_;
    int64_t since_ = 0, heldAt_ = 0, heldNs_ = 0;
    uint64_t moves_ = 0, reports_ = 0, made_ = 0;
    std::string problem_;
};

}  // namespace pocketop
