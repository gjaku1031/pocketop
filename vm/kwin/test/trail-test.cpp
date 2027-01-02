// 커서의 길 셈의 시험. vm/kwin/test.sh 가 짓고 돌린다.
#include "../effect/trail.h"

#include <cstdio>

using namespace Pocketop;

static int failed = 0;

#define CHECK(what)                                              \
    do {                                                         \
        if (!(what)) {                                           \
            printf("실패 %s:%d: %s\n", __func__, __LINE__, #what); \
            ++failed;                                            \
        }                                                        \
    } while (0)

static constexpr int64_t beat = 16'667;

static bool near(Point a, Point b)
{
    return distance(a, b) < 0.01;
}

static double length(const Path &path)
{
    double sum = 0;
    for (size_t i = 1; i < path.size(); ++i) {
        sum += distance(path[i - 1], path[i]);
    }
    return sum;
}

// 꺾은 길은 꺾은 자리를 그대로 지난다
static void bent()
{
    Trail t;
    t.jump({100, 100});
    t.move({160, 100}, 4'000);
    t.move({160, 160}, 8'000);
    t.move({120, 160}, 12'000);
    const Path path = t.take(beat);
    CHECK((path == Path{{100, 100}, {160, 100}, {160, 160}, {120, 160}}));
    CHECK(strength(path) == 1);
}

// 끝은 늘 마지막으로 받은 자리다. 앞을 짐작하지 않는다
static void endsAtNewest()
{
    Trail t;
    t.jump({0, 0});
    for (int i = 1; i <= 10; ++i) {
        t.move({i * 30.0, i * i * 2.0}, i * 1'600);
        if (i % 3 == 0) {
            CHECK((t.take(beat).back() == Point{i * 30.0, i * i * 2.0}));
        }
    }
}

// 잇따른 장의 길은 빈틈없이 이어진다
static void framesJoin()
{
    Trail t;
    t.jump({0, 0});
    t.move({50, 0}, 8'000);
    const Path first = t.take(beat);
    t.move({90, 30}, 24'000);
    const Path second = t.take(beat);
    CHECK(first.back() == second.front());
}

// 멈추면 다음 장에는 길이 없다
static void stops()
{
    Trail t;
    t.jump({0, 0});
    t.move({200, 0}, 5'000);
    CHECK(t.moved());
    CHECK(!t.take(beat).empty());
    CHECK(!t.moved());
    CHECK(t.take(beat).empty());
    CHECK(strength(t.take(beat)) == 0);
}

// 천천히 움직이거나 제자리에서 떨면 번지지 않는다. 그 사이는 서서히 세진다
static void slow()
{
    CHECK(strength({}) == 0);
    CHECK(strength({{5, 5}}) == 0);
    CHECK(strength({{0, 0}, {9, 0}}) == 0);
    CHECK(strength({{0, 0}, {6, 0}, {0, 0}, {6, 0}, {0, 0}}) == 0);
    const double some = strength({{0, 0}, {14, 0}});
    CHECK(some > 0 && some < strength({{0, 0}, {17, 0}}));
    CHECK(strength({{0, 0}, {0, 21}}) == 1);
}

// 화면이 몇 장을 거르면 마지막 한 박자 반의 길만 남는다
static void lateFrame()
{
    Trail t;
    t.jump({0, 0});
    for (int i = 1; i <= 12; ++i) { // 1ms 에 10 씩, 48ms
        t.move({i * 40.0, 0}, i * 4'000);
    }
    const Path path = t.take(beat);
    CHECK(path.back() == (Point{480, 0}));
    CHECK(std::abs(length(path) - 250) < 0.1);
}

// 쉬다가 움직인 첫 입력: 쉰 때가 길어도 지나간 길은 온전하다
static void afterRest()
{
    Trail t;
    t.jump({0, 0});
    t.move({10, 0}, 1'000);
    t.take(beat);
    t.move({70, 0}, 9'000'000);
    const Path path = t.take(beat);
    CHECK((path == Path{{10, 0}, {70, 0}}));
}

// 때가 모두 같은 입력(한꺼번에 온 것)도 길은 그대로다
static void sameTime()
{
    Trail t;
    t.jump({0, 0});
    t.move({30, 0}, 7'000);
    t.move({30, 30}, 7'000);
    t.move({60, 30}, 7'000);
    CHECK(std::abs(length(t.take(beat)) - 90) < 0.01);
}

// 자리가 옮겨진 것은 지나간 길이 아니다
static void jumps()
{
    Trail t;
    t.jump({0, 0});
    t.move({40, 0}, 1'000);
    t.jump({900, 500});
    CHECK(!t.moved());
    CHECK(t.take(beat).empty());
    t.move({930, 500}, 3'000);
    CHECK((t.take(beat) == Path{{900, 500}, {930, 500}}));
}

// 화면 가장자리에 막혀 같은 자리로 오는 입력은 길을 늘리지 않는다
static void edge()
{
    Trail t;
    t.jump({1880, 300});
    t.move({1919, 300}, 2'000);
    t.move({1919, 300}, 4'000);
    t.move({1919, 300}, 6'000);
    const Path path = t.take(beat);
    CHECK((path == Path{{1880, 300}, {1919, 300}}));
    // 계속 밀면 번짐이 없다
    t.move({1919, 300}, 20'000);
    CHECK(strength(t.take(beat)) == 0);
}

// 화면을 넘어갈 때: 커서가 오기 전까지 그리지 않던 화면도 넘어온 길만 그리고, 그 사이 쌓이지 않는다
static void crossing()
{
    Trail shown, other;
    shown.jump({0, 0});
    other.jump({0, 0});
    for (int i = 1; i <= 2'000; ++i) {
        shown.move({i * 1.0, 0}, i * 1'000);
        other.move({i * 1.0, 0}, i * 1'000);
        if (i % 16 == 0) {
            shown.take(beat);
        }
    }
    const Path path = other.take(beat);
    CHECK(path.back() == (Point{2000, 0}));
    CHECK(std::abs(length(path) - 25) < 0.1);
}

static void fewerPoints()
{
    Path path;
    for (int i = 0; i <= 40; ++i) {
        path.push_back(i <= 20 ? Point{i * 5.0, 0} : Point{100, (i - 20) * 5.0});
    }
    simplify(path, 17);
    CHECK(path.size() == 17);
    CHECK(near(path.front(), {0, 0}) && near(path.back(), {100, 100}));
    CHECK(std::find(path.begin(), path.end(), Point{100, 0}) != path.end());
    CHECK(std::abs(length(path) - 200) < 0.01);
}

// 길을 거슬러 간 자리는 꺾인 길을 따라간다
static void walksBack()
{
    const Path path{{0, 0}, {100, 0}, {100, 50}};
    CHECK(near(along(path, 0), {100, 50}));
    CHECK(near(along(path, 30), {100, 20}));
    CHECK(near(along(path, 60), {90, 0}));
    CHECK(near(along(path, 1000), {0, 0}));
}

// 다시 그리는 자리는 길의 모든 자리의 커서를 덮고, 비스듬한 길에서도 작다
static void bandCovers()
{
    const Box cursor{-4, -4, 28, 28};
    const Path path{{0, 0}, {300, 300}, {300, 500}};
    const auto boxes = band(path, cursor, 32);
    double area = 0;
    for (const Box &b : boxes) {
        area += (b.right - b.left) * (b.bottom - b.top);
    }
    CHECK(area < 0.3 * 332 * 532);
    for (size_t i = 1; i < path.size(); ++i) {
        for (double t = 0; t <= 1; t += 0.01) {
            const Point p{path[i - 1].x + (path[i].x - path[i - 1].x) * t, path[i - 1].y + (path[i].y - path[i - 1].y) * t};
            for (const Point &corner : {Point{p.x - 4, p.y - 4}, Point{p.x + 28, p.y + 28}, Point{p.x - 4, p.y + 28}, Point{p.x + 28, p.y - 4}}) {
                CHECK(std::ranges::any_of(boxes, [&](const Box &b) {
                    return corner.x >= b.left - 1e-9 && corner.x <= b.right + 1e-9 && corner.y >= b.top - 1e-9 && corner.y <= b.bottom + 1e-9;
                }));
            }
        }
    }
    CHECK(band({}, cursor, 32).empty());
    CHECK(band({{0, 0}, {500, 0}}, cursor, 32).size() == 1);
}

int main()
{
    bent();
    endsAtNewest();
    framesJoin();
    stops();
    slow();
    lateFrame();
    afterRest();
    sameTime();
    jumps();
    edge();
    crossing();
    fewerPoints();
    walksBack();
    bandCovers();
    printf(failed ? "커서의 길: %d개 실패\n" : "커서의 길: 통과\n", failed);
    return failed != 0;
}
