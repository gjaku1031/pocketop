// 안드로이드가 화면을 짜는 박자에서 게스트 화면의 박자를 고른다. 폰이 120Hz 로 짜고 모니터가 60Hz 로 돌면 한 번씩 거른다.
#pragma once
#include <cstdint>

namespace pocketop {

class Beat {
public:
    explicit Beat(int64_t wantedNs) : wanted_(wantedNs), period_(wantedNs) {}

    // 안드로이드의 박자마다 부른다. wantedNs 는 지금 바라는 한 박자의 길이. 게스트에 알릴 만하면(처음, 주기가 바뀜, 1초에 여덟 번) 참.
    bool tick(int64_t ns, int64_t wantedNs) {
        if (wantedNs != wanted_) {
            wanted_ = period_ = wantedNs;
            candidate_ = 0;
            news_ = true;
        }
        const int64_t gap = ns - last_;
        if (last_ && gap < wanted_ * 3 / 4) return false;
        last_ = ns;
        if (!news_) news_ = measure(gap);
        if (!news_ && ns - told_ < 125'000'000) return false;
        told_ = ns;
        news_ = false;
        return true;
    }

    int64_t period() const { return period_; }

private:
    // 두 박자 넘게 빈 것은 이 스레드가 늦은 것이지 주기가 아니다. 다만 안드로이드가 바라는 것보다 느리면 잇따라 같은 값이 온다. 주기가 바뀌었으면 참
    bool measure(int64_t gap) {
        if (near(gap, period_)) {
            period_ += (gap - period_) / 16;
            candidate_ = 0;
        } else if (!candidate_ || !near(gap, candidate_)) {
            candidate_ = gap;
            agreed_ = 0;
        } else if (++agreed_ >= 4) {
            period_ = gap;
            candidate_ = 0;
            return true;
        }
        return false;
    }

    static bool near(int64_t a, int64_t b) { return a > b * 9 / 10 && a < b * 11 / 10; }

    int64_t wanted_, period_, last_ = 0, told_ = 0, candidate_ = 0;
    int agreed_ = 0;
    bool news_ = true;  // 아직 알리지 않은 새 주기
};

}  // namespace pocketop
