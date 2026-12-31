// 화면에 낸 장들의 때를 모아 두었다가 물을 때 한 줄로 줄인다 (dumpsys, docs/DEBUGGING.md). 때는 CLOCK_MONOTONIC 의 ns.
#pragma once
#include <algorithm>
#include <array>
#include <cstdint>
#include <cstdio>
#include <string>
#include <vector>

namespace pocketop {

class Shown {
public:
    // flip: 게스트가 넘긴 때, queued: 안드로이드에 올린 때, latched: 안드로이드가 집은 때
    void add(int64_t flip, int64_t queued, int64_t latched) {
        ring_[next_ % ring_.size()] = {flip, queued, latched};
        next_++;
    }

    // 지난번에 물은 뒤의 것. period 는 지금의 한 박자.
    // 놓친 박자는 잇달아 나오던 장 사이에 빈 것만 센다: 0.1초 넘게 빈 것은 게스트가 새로 그릴 것이 없었던 것이다
    std::string take(int64_t period) {
        const uint64_t have = std::min<uint64_t>(next_ - told_, ring_.size());
        std::vector<Frame> f;
        for (uint64_t i = next_ - have; i < next_; i++) f.push_back(ring_[i % ring_.size()]);
        told_ = next_;
        if (f.size() < 2) return "장 " + std::to_string(f.size());
        int64_t busy = 0, beats = 0, missed = 0;
        std::vector<int64_t> late;
        for (size_t i = 0; i < f.size(); i++) {
            late.push_back(f[i].latched - f[i].flip);
            const int64_t gap = i ? f[i].latched - f[i - 1].latched : 0;
            if (gap <= 0 || gap > 100'000'000) continue;
            busy += gap;
            beats++;
            missed += std::max<int64_t>((gap + period / 2) / period - 1, 0);
        }
        std::sort(late.begin(), late.end());
        char line[256];
        snprintf(line, sizeof line, "장 %zu, 그리는 동안 %.1ffps (박자 %.2fms), 놓친 박자 %lld, 넘긴 뒤 집히기까지 %.1fms (99%% %.1fms)", f.size(),
                 busy ? beats * 1e9 / busy : 0.0, period / 1e6, static_cast<long long>(missed), late[late.size() / 2] / 1e6, late[late.size() * 99 / 100] / 1e6);
        return line;
    }

private:
    struct Frame {
        int64_t flip, queued, latched;
    };
    std::array<Frame, 2048> ring_{};
    uint64_t next_ = 0, told_ = 0;
};

}  // namespace pocketop
