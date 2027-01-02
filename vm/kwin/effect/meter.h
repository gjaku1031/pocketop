#pragma once

#include <QMetaObject>
#include <QString>

#include <array>
#include <chrono>
#include <cstdint>
#include <vector>

namespace KWin
{
class RenderLoop;
}

namespace Pocketop
{

/**
 * 모션 블러가 KWin 의 그리는 시간을 얼마나 늘리는지 잰다. 재는 동안 1초마다 번갈아 블러를 끄고, 블러가 나올 만큼 빠르게 움직인
 * 장만 견준다. 켜 놓고 한 번, 끄고 한 번 재면 그 사이 폰의 클럭과 화면의 내용이 바뀌어 블러의 몫이 묻힌다.
 */
class Meter
{
public:
    void start();
    /** 그치고 잰 값을 "이름=값" 으로 낸다. 시간은 마이크로초 */
    QString stop();

    /** 이번 장은 블러 없이 그려야 하는가 */
    bool wantsPlain() const
    {
        return m_open && m_plain;
    }

    /** 커서가 빠르게 움직인 장의 처음. 셈을 시작하는 곳이라 그리기보다 앞에 부른다 */
    void begin(KWin::RenderLoop *loop, std::chrono::nanoseconds beat);
    /** 화면을 그리기 바로 앞. GL 을 부를 수 있는 곳 */
    void beginPaint();
    /** 그리고 난 뒤 */
    void end();

private:
    using Clock = std::chrono::steady_clock;
    struct Side
    {
        std::vector<double> cpu;
        std::vector<double> gpu;
        int64_t shown = 0;
        int64_t late = 0;
    };
    struct Query
    {
        unsigned int from = 0;
        unsigned int to = 0;
        bool plain = false;
        bool waiting = false;
    };
    void presented(std::chrono::nanoseconds at);
    void collect(bool wait);

    std::array<Side, 2> m_sides;
    std::array<Query, 8> m_queries;
    size_t m_next = 0;
    bool m_measuring = false;
    bool m_timer = false;
    bool m_open = false;
    bool m_plain = false;
    Clock::time_point m_since;
    Clock::time_point m_began;
    KWin::RenderLoop *m_loop = nullptr;
    QMetaObject::Connection m_presented;
    std::chrono::nanoseconds m_beat{0};
    std::chrono::nanoseconds m_last{0};
    /** 방금 그린 장이 재는 장인가, 블러 없이 그렸는가 */
    bool m_counted = false;
    bool m_countedPlain = false;
};

}
