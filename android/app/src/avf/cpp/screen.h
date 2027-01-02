// 렌더러가 그린 AHardwareBuffer 를 모니터 창에 올린다 (ASurfaceTransaction). 안드로이드에서만 짓는다.
#pragma once
#include <android/hardware_buffer.h>
#include <android/native_window.h>

#include <cstdint>
#include <functional>
#include <memory>
#include <string>
#include <vector>

struct pocketop_venus_display_frame;

namespace pocketop {

class Screen {
public:
    // 렌더러 쪽으로 가는 알림. 어느 스레드에서나 온다. 막히면 안 된다.
    struct Sink {
        virtual ~Sink() = default;
        virtual void released(uint32_t buffer, int fd) = 0;
        virtual void latched(uint64_t frame, uint64_t ns) = 0;
        virtual void vsync(uint64_t ns, uint64_t period) = 0;
    };

    // 게스트의 그림 크기로 버퍼를 만든다. 안 되면 null 이고 까닭은 why 에. direct 면 게스트가 바로 그릴 수 있는 꼴로 (pocketop_venus_display.direct).
    static std::unique_ptr<Screen> open(uint32_t width, uint32_t height, std::string& why, bool direct = false);
    ~Screen();

    const std::vector<AHardwareBuffer*>& buffers() const;

    // 그림을 창의 어디에 둘지: 왼쪽 위 (left, top) 픽셀, scale 배. wantedHz 는 안드로이드에 청할 주사율이고 0 이면 청하지 않는다.
    // scaleY 는 세로의 배율이 다를 때만. 0 이면 scale 과 같다.
    struct Place {
        int32_t left, top;
        float scale, wantedHz;
        float scaleY = 0;
    };

    // 모니터 창이 생기거나 사라졌다 (null). 돌아온 뒤에는 앞의 창에 올리지 않는다. 같은 창에 먼저 올라간 것이 있으면 그 위에 온다.
    void window(ANativeWindow* window, const Place& place);

    // 모니터가 지금 도는 주사율. 게스트의 박자가 이것을 따른다.
    void refresh(float activeHz);

    // null 을 주면 뗀다: 돌아온 뒤에는 sink 가 불리지 않는다. 그 전에 돌아온 버퍼는 붙일 때 몰아서 알린다.
    void attach(Sink* sink);

    // fd 를 가져간다.
    void present(uint32_t buffer, int readyFd, uint64_t frame, uint64_t flipNs);

    // 첫 장이 창에 나오면 한 번 부른다. present 를 받기 전에 정한다. 이 안에서 이 객체를 부르거나 없애지 않는다
    void onFirst(std::function<void()> first);

    // 지난번에 부른 뒤 낸 장들을 한 줄로.
    std::string shown();

    // ---- 두 길을 견줄 때만: 장마다의 때 (frame_log.h)
    void startLog();
    void input(int64_t ns);  // 게스트에 입력을 보낸 때
    // 지난번 뒤로 정해진 줄들. rendered 는 렌더러가 잰 것. last 면 남은 것을 모두 내고 끈다
    std::string log(const std::vector<pocketop_venus_display_frame>& rendered, bool last);

    struct Core;

private:
    Screen() = default;
    std::shared_ptr<Core> core_;
};

}  // namespace pocketop
