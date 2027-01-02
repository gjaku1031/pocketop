#include "hint.h"

#include <android/performance_hint.h>
#include <pthread.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <utility>

namespace pocketop {
namespace {

constexpr int64_t kAgain = 1'000'000'000;  // 그리기 스레드를 다시 묻는 사이

int64_t now() { return std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count(); }

// 쉼표로 나눈 tid 들. 못 쓰면 까닭을 problem 에 적고 비운다
std::vector<int32_t> parse(const std::string& s, std::string& problem) {
    std::vector<int32_t> tids;
    for (size_t at = 0; at < s.size();) {
        const size_t end = std::min(s.find(',', at), s.size());
        const std::string word = s.substr(at, end - at);
        at = end + 1;
        if (word.empty() || word.size() > 9 || word.find_first_not_of("0123456789") != std::string::npos || !atoi(word.c_str())) {
            problem = "vCPU 번호가 아닌 것이 있음: " + word;
            return {};
        }
        if (access(("/proc/self/task/" + word).c_str(), F_OK) == 0) {
            problem = "vCPU 가 아니라 이 프로세스의 스레드임: " + word;
            return {};
        }
        tids.push_back(atoi(word.c_str()));
    }
    if (tids.empty()) problem = "vCPU 번호를 받지 못함";
    return tids;
}

std::string join(const std::vector<int32_t>& tids) {
    std::string s;
    for (const int32_t t : tids) s += (s.empty() ? "" : " ") + std::to_string(t);
    return s;
}

}  // namespace

void Hint::open(Threads threads) {
    threads_ = std::move(threads);
    thread_ = std::thread([this] { run(); });
}

void Hint::close() {
    {
        std::lock_guard lock(mutex_);
        leaving_ = true;
    }
    changed_.notify_all();
    if (thread_.joinable()) thread_.join();
}

void Hint::choose(const std::string& mode, const std::string& vcpus) {
    std::lock_guard lock(mutex_);
    if (!std::exchange(asked_, true)) stale_ = vcpus;
    if (vcpus != stale_) stale_.clear();
    Choice c{mode, {}, ""};
    if (mode == "vcpu") {
        if (stale_.empty()) c.vcpus = parse(vcpus, c.problem);
        else c.problem = "화면을 잇기 전에 들어 있던 vCPU 번호라 쓰지 않음: 비웠다가 다시 넣는다";
    } else if (!mode.empty() && mode != "renderer") {
        c.problem = "모르는 고르기: " + mode;
    }
    if (c.mode == choice_.mode && c.vcpus == choice_.vcpus && c.problem == choice_.problem) return;
    if (c.mode != choice_.mode) {
        heldNs_ = 0;
        moves_ = reports_ = made_ = 0;
        since_ = now();
    }
    problem_.clear();
    choice_ = std::move(c);
    news_ = true;
    changed_.notify_all();
}

void Hint::period(int64_t ns) {
    std::lock_guard lock(mutex_);
    if (ns > 0) period_ = ns;
}

void Hint::frame() {
    {
        std::lock_guard lock(mutex_);
        last_ = now();
        frames_++;
        if (choice_.mode.empty()) return;  // 꺼져 있으면 아무도 깨우지 않는다
    }
    changed_.notify_all();
}

void Hint::run() {
    pthread_setname_np(pthread_self(), "pocketop-hint");
    Motion motion;
    bool held = false;  // 이번 움직임에 청했다. 거절됐어도 참: 장마다 다시 청하지 않는다
    int64_t asked = 0;
    uint64_t seen = 0;
    std::unique_lock lock(mutex_);
    while (true) {
        const auto woken = [&] { return leaving_ || news_ || (frames_ != seen && !choice_.mode.empty()); };
        if (held) changed_.wait_for(lock, std::chrono::nanoseconds(std::max<int64_t>(motion.until() - now(), 0)), woken);
        else changed_.wait(lock, woken);
        if (leaving_) break;
        const bool news = std::exchange(news_, false), fresh = std::exchange(seen, frames_) != frames_;
        const int64_t at = last_, period = period_;
        const Choice choice = choice_;
        lock.unlock();

        if (fresh) motion.frame(at);
        const bool want = motion.moving(now()) && (choice.mode == "renderer" || choice.mode == "vcpu");
        if (held && (!want || news)) {
            release();
            held = false;
        }
        if (want && !held) {
            hold(choice, period);
            held = true;
            asked = at;
        } else if (want && at - asked >= kAgain) {
            refreshThreads();
            asked = at;
        }
        if (want && fresh) report(period);
        lock.lock();
    }
    lock.unlock();
    release();
}

void Hint::hold(const Choice& choice, int64_t period) {
    {
        std::lock_guard lock(mutex_);
        problem_.clear();
        moves_++;
        heldAt_ = now();
    }
    add("렌더러", threads_(), period);
    if (!choice.vcpus.empty()) add("vCPU", choice.vcpus, period);
}

void Hint::add(const char* who, std::vector<int32_t> tids, int64_t period) {
    if (tids.empty()) return wrong(std::string(who) + " 의 스레드를 찾지 못함");
    APerformanceHintManager* m = APerformanceHint_getManager();
    if (!m) return wrong("이 폰의 안드로이드가 힌트를 받지 않음");
    APerformanceHintSession* s = APerformanceHint_createSession(m, tids.data(), tids.size(), period);
    if (!s) return wrong(std::string("안드로이드가 ") + who + " 의 세션을 거절함 [" + join(tids) + "]: 이 앱의 UID 가 아니거나 없는 스레드일 수 있다. 까닭은 logcat 의 PerformanceHint");
    std::lock_guard lock(mutex_);
    now_.push_back({s, who, std::move(tids)});
    made_++;
}

// 우분투의 프로그램이 뜨고 꺼지면 그리기 스레드가 바뀐다
void Hint::refreshThreads() {
    for (Session& s : now_) {  // now_ 는 이 스레드만 바꾼다
        if (s.who != std::string("렌더러")) continue;
        std::vector<int32_t> tids = threads_();
        if (tids.empty() || tids == s.tids) continue;
        if (const int e = APerformanceHint_setThreads(s.session, tids.data(), tids.size()); e != 0) {
            wrong("렌더러의 바뀐 스레드를 알리지 못함: " + std::to_string(e));
            continue;
        }
        std::lock_guard lock(mutex_);
        s.tids = std::move(tids);
    }
}

// 잰 값이 아니라 늘 한 박자 반 걸렸다고 알린다: 힌트로 얻을 수 있는 가장 큰 것이 얼마인지 보는 시험이다.
// 이래도 달라지지 않으면 힌트로는 안 되는 것이고, 나아지면 그때 잰 값으로 바꾼다
void Hint::report(int64_t period) {
    for (const Session& s : now_) {
        if (const int e = APerformanceHint_reportActualWorkDuration(s.session, period * 3 / 2); e != 0) wrong(std::string(s.who) + " 의 걸린 시간을 알리지 못함: " + std::to_string(e));
    }
    std::lock_guard lock(mutex_);
    if (!now_.empty()) reports_++;
}

void Hint::release() {
    std::vector<Session> old;
    {
        std::lock_guard lock(mutex_);
        old = std::exchange(now_, {});
        if (!old.empty()) heldNs_ += now() - heldAt_;
    }
    for (const Session& s : old) APerformanceHint_closeSession(s.session);
}

void Hint::wrong(const std::string& what) {
    std::lock_guard lock(mutex_);
    problem_ = what;
}

std::string Hint::describe() {
    std::lock_guard lock(mutex_);
    if (choice_.mode.empty()) return "힌트: 끔";
    std::string s = "힌트: " + choice_.mode + (now_.empty() ? ", 지금 쉼" : ", 지금 걸림");
    for (const Session& n : now_) s += std::string(", ") + n.who + " 스레드 " + std::to_string(n.tids.size()) + "개 [" + join(n.tids) + "]";
    const int64_t at = now();
    char line[200];
    snprintf(line, sizeof line, ", 세션 %zu (모두 %llu), 걸린 시간 %.1f / %.1f초, 움직임 %llu번, 알림 %llu번", now_.size(), static_cast<unsigned long long>(made_),
             (heldNs_ + (now_.empty() ? 0 : at - heldAt_)) / 1e9, (at - since_) / 1e9, static_cast<unsigned long long>(moves_), static_cast<unsigned long long>(reports_));
    s += line;
    if (!choice_.problem.empty()) s += ", 안 됨: " + choice_.problem;
    if (!problem_.empty()) s += ", 안 됨: " + problem_;
    return s;
}

}  // namespace pocketop
