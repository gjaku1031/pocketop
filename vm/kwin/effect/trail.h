// 마우스 커서가 한 장 동안 지나간 길의 셈. KWin 과 Qt 를 모른다: test/trail-test.cpp 가 이것만으로 돈다.
//
// 지키는 것:
//   - 길의 점은 실제로 받은 마우스 입력뿐이다. 앞을 짐작하지 않으므로 끝은 늘 가장 새 자리(지금 커서가 있는 곳)다.
//   - 꼬리는 마지막 입력에서 한 박자 반까지다. 화면이 몇 장을 거르고 나서 긴 꼬리를 그리지 않는다.
//     반 박자를 더 두는 까닭: 입력과 화면의 박자가 어긋나 한 장이 담는 입력이 한 박자를 조금 넘곤 한다.
//   - 조금 움직였으면 번지지 않는다.
#pragma once

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <vector>

namespace Pocketop
{

struct Point
{
    double x = 0;
    double y = 0;
    bool operator==(const Point &) const = default;
};

struct Box
{
    double left = 0;
    double top = 0;
    double right = 0;
    double bottom = 0;
};

using Path = std::vector<Point>;

inline double distance(Point a, Point b)
{
    return std::hypot(b.x - a.x, b.y - a.y);
}

/** 화면 하나가 다음 장에 그릴 길을 모은다. 화면마다 박자가 달라 하나씩 둔다 */
class Trail
{
public:
    /** 길을 비운다. 마우스가 움직인 것이 아니라 자리가 옮겨졌거나, 번짐을 쉴 때 */
    void jump(Point at)
    {
        m_steps = {Step{at, 0}};
        m_moved = false;
    }

    /** 마우스 입력 하나. us 는 그 입력의 때(마이크로초) */
    void move(Point to, int64_t us)
    {
        if (m_steps.empty()) {
            jump(to);
            return;
        }
        m_steps.push_back(Step{to, us});
        m_moved = true;
        // 그리지 않는 화면(커서가 다른 화면에 있을 때)의 길이 끝없이 쌓이지 않게
        const auto old = std::find_if(m_steps.begin() + 1, m_steps.end(), [us](const Step &s) {
            return s.us >= us - s_keepUs;
        });
        m_steps.erase(m_steps.begin(), old - 1);
    }

    bool moved() const
    {
        return m_moved;
    }

    /** 가장 새 자리. 아직 모르면 원점 */
    Point last() const
    {
        return m_steps.empty() ? Point{} : m_steps.back().at;
    }

    /** 지난번에 부른 뒤로 지나간 길을 오래된 것부터 내고, 다음 장의 길을 지금 자리에서 시작한다. 움직이지 않았으면 비어 있다 */
    Path take(int64_t beatUs)
    {
        Path path;
        if (m_moved) {
            int64_t left = beatUs + beatUs / 2;
            path.push_back(m_steps.back().at);
            for (size_t i = m_steps.size() - 1; i > 0 && left > 0; --i) {
                const Point to = m_steps[i].at;
                const Point from = m_steps[i - 1].at;
                // 쉬다가 처음 움직인 입력은 앞 입력과 한참 떨어져 있다. 그 사이 내내 움직인 것이 아니므로 한 박자까지만 센다
                const int64_t took = std::clamp<int64_t>(m_steps[i].us - m_steps[i - 1].us, 0, beatUs);
                if (took > left) {
                    const double part = double(left) / double(took);
                    path.push_back({to.x + (from.x - to.x) * part, to.y + (from.y - to.y) * part});
                } else if (from != to) {
                    path.push_back(from);
                }
                left -= took;
            }
            std::reverse(path.begin(), path.end());
        }
        if (!m_steps.empty()) {
            m_steps.erase(m_steps.begin(), m_steps.end() - 1);
        }
        m_moved = false;
        return path;
    }

private:
    struct Step
    {
        Point at;
        int64_t us;
    };
    static constexpr int64_t s_keepUs = 100'000;
    std::vector<Step> m_steps;
    bool m_moved = false;
};

/** 번짐의 세기, 0~1. 길이 차지하는 넓이(화면의 배율을 곱하기 전)로 정한다: 제자리에서 떠는 것은 길이가 길어도 번지지 않는다 */
inline double strength(const Path &path)
{
    if (path.size() < 2) {
        return 0;
    }
    Point low = path.front();
    Point high = path.front();
    for (const Point &p : path) {
        low = {std::min(low.x, p.x), std::min(low.y, p.y)};
        high = {std::max(high.x, p.x), std::max(high.y, p.y)};
    }
    // 커서의 몸통이 20 남짓이다. 그보다 조금 움직이면 앞 장의 커서와 겹쳐 띄엄띄엄 보이지 않는다
    const double t = std::clamp((distance(low, high) - 10) / 10, 0.0, 1.0);
    return t * t * (3 - 2 * t);
}

/** 길의 끝에서 back 만큼 거슬러 간 자리 */
inline Point along(const Path &path, double back)
{
    for (size_t i = path.size(); i-- > 1;) {
        const double step = distance(path[i - 1], path[i]);
        if (step >= back && step > 0) {
            const double part = back / step;
            return {path[i].x + (path[i - 1].x - path[i].x) * part, path[i].y + (path[i - 1].y - path[i].y) * part};
        }
        back -= step;
    }
    return path.front();
}

/** 점이 most 를 넘으면 모양이 가장 덜 바뀌는 점부터 뺀다. 양 끝은 남는다 */
inline void simplify(Path &path, size_t most)
{
    while (path.size() > std::max<size_t>(most, 2)) {
        size_t least = 1;
        double leastArea = INFINITY;
        for (size_t i = 1; i + 1 < path.size(); ++i) {
            const Point &a = path[i - 1], &b = path[i], &c = path[i + 1];
            const double area = std::abs((b.x - a.x) * (c.y - a.y) - (c.x - a.x) * (b.y - a.y));
            if (area < leastArea) {
                leastArea = area;
                least = i;
            }
        }
        path.erase(path.begin() + least);
    }
}

/**
 * 커서가 길을 따라 지나간 자리를 덮는 상자들. 비스듬한 길을 상자 하나로 덮으면 다시 그리는 곳이 커지므로 step 마다 나눈다.
 * cursor 는 커서의 자리에서 본 커서 그림의 상자다.
 */
inline std::vector<Box> band(const Path &path, const Box &cursor, double step)
{
    std::vector<Box> boxes;
    for (size_t i = 1; i < path.size(); ++i) {
        const Point a = path[i - 1], b = path[i];
        // 가로나 세로로 곧은 길은 나눠도 줄지 않는다
        const double narrow = std::min(std::abs(b.x - a.x), std::abs(b.y - a.y));
        const int parts = std::max(1, int(std::ceil(narrow / step)));
        for (int n = 0; n < parts; ++n) {
            const double s = double(n) / parts, e = double(n + 1) / parts;
            const Point from{a.x + (b.x - a.x) * s, a.y + (b.y - a.y) * s};
            const Point to{a.x + (b.x - a.x) * e, a.y + (b.y - a.y) * e};
            boxes.push_back({std::min(from.x, to.x) + cursor.left, std::min(from.y, to.y) + cursor.top,
                             std::max(from.x, to.x) + cursor.right, std::max(from.y, to.y) + cursor.bottom});
        }
    }
    return boxes;
}

}
