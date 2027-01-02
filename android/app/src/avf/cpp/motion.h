// 화면이 움직이는지를 장이 나온 때만 보고 가른다 (hint.h). 때는 ns.
#pragma once
#include <cstdint>

namespace pocketop {

class Motion {
public:
    // 장 둘이 이 안에 잇달아 나오면 움직이기 시작한 것이다: 60Hz 의 세 박자. 깜빡이는 글자 커서(1초에 두 번)는 들지 않는다
    static constexpr int64_t kStart = 50'000'000;
    // 움직이다가 이만큼 새 장이 없으면 멎은 것이다
    static constexpr int64_t kStop = 250'000'000;

    // 장이 나왔다
    void frame(int64_t at) {
        moving_ = seen_ && at - last_ <= (moving_ ? kStop : kStart);
        seen_ = true;
        last_ = at;
    }

    // 지금 움직이고 있나
    bool moving(int64_t now) {
        if (now - last_ >= kStop) moving_ = false;
        return moving_;
    }

    // 새 장이 없으면 멎는 때
    int64_t until() const { return last_ + kStop; }

private:
    int64_t last_ = 0;
    bool seen_ = false, moving_ = false;
};

}  // namespace pocketop
