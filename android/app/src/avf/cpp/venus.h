// 렌더러 라이브러리(libpocketop_venus.so, vm/venus)를 dlopen 으로 붙인다: 라이브러리 없이도 앱이 지어지고, 없으면 까닭을 말한다.
// 안드로이드에 기대지 않아 리눅스에서도 시험한다 (test/screen_test.cpp).
#pragma once
#include <cstddef>
#include <cstdint>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "pocketop_venus.h"

namespace pocketop {

// 렌더러가 폰의 메모리를 얼마까지 주는지 (바이트, 0 이면 렌더러의 기본). 뜻은 pocketop_venus_config 의 outside_max, own_floor, own_hard, own_extra, own_keep
struct MemoryLimits {
    uint64_t outside = 0, ownFloor = 0, ownHard = 0, ownExtra = 0, ownKeep = 0;
};

class Venus {
public:
    // 렌더러에 줄 화면. present 는 렌더러의 스레드에서 온다.
    struct Display {
        uint32_t width, height, refreshMhz;
        std::vector<AHardwareBuffer*> buffers;
        bool direct;     // 게스트가 buffers 에 바로 그린다
        int32_t leadUs;  // 게스트의 vblank 를 화면이 집는 때보다 앞에 두는 만큼. 0 이면 렌더러의 기본
        // 새 장. fd 는 받은 쪽이 닫는다. start 가 돌아오기 전에도 온다.
        std::function<void(uint32_t buffer, int fd, uint64_t frame, uint64_t flipNs)> present;
    };

    // 라이브러리를 쓸 수 있으면 "", 아니면 까닭.
    static const std::string& problem();

    // 게스트와 인사하고 돌린다 (5초까지 막힘). 안 되면 null 이고 까닭은 why 에. late 는 게스트가 제때 답하지 않은 것뿐이라 다시 해 볼 만한지.
    // window 는 stop 이 참을 줄 때까지 살아 있어야 한다. fd 는 부른 쪽이 닫는다. log 는 여러 스레드에서 온다.
    // driver 는 폰의 Vulkan 대신 쓸 드라이버의 파일 이름, 빈 글이면 폰의 것.
    // stopped 는 렌더러가 스스로 멈췄을 때 렌더러의 스레드에서 온다. 그 안에서 이 객체를 없애지 않는다.
    static std::unique_ptr<Venus> start(void* window, size_t size, const MemoryLimits& memory, const std::string& driver, int fd, Display display, std::function<void(const char* reason)> stopped, void (*log)(const char*), std::string& why, bool& late);

    // 없애기 전에 부른다. 거짓이면 렌더러가 멈추지 않는다: 그 스레드들이 창과 버퍼와 이 객체를 아직 쥐고 있으니 아무것도 없애지 말고
    // 프로세스를 끝낸다.
    [[nodiscard]] bool stop();

    void released(uint32_t buffer, int fd);
    void latched(uint64_t frame, uint64_t ns);
    void vsync(uint64_t ns, uint64_t period);

    // 도는 동안 모니터를 새것으로 바꾼다. 게스트에서는 꽂힌 채 모드만 바뀐다. 안 되면 거짓이고 앞의 것 그대로다. 지킬 것은 second 와 같다.
    bool display(Display display);
    // 크기와 길이 그대로이고 주사율만 다를 때
    void refresh(uint32_t refreshMhz);

    // 게스트의 vblank 를 화면이 집는 때보다 앞에 두는 만큼. 다음 박자부터 듣는다 (pocketop_venus_set_lead)
    void lead(int32_t leadUs);

    // 둘째 화면을 꽂거나(이미 있으면 새것으로 바꾼다) null 로 뺀다. 안 되면 거짓이고 빠진 채다. 앞선 화면의 present 가
    // 끝나기를 기다리므로 present 가 기다리는 잠금을 쥐고 부르지 않는다. 한 번에 한 스레드에서, stop 과 겹치지 않게. 돌아온 뒤에는 앞선 것이 불리지 않는다.
    bool second(const Display* display);
    void secondReleased(uint32_t buffer, int fd);
    void secondLatched(uint64_t frame, uint64_t ns);
    void secondVsync(uint64_t ns, uint64_t period);

    pocketop_venus_stats stats();
    // 공유 창 밖에 지금보다 더 잡아도 되는 메모리
    void spare(uint64_t bytes);
    // 게스트의 자원 하나의 메모리를 영상 해독과 나눠 쓸 파일로 빌려준다. 받은 쪽이 닫는다. 나눌 수 없거나 아직 없으면 -1
    int share(uint32_t resource, uint64_t& size);
    // GPU 메모리를 무엇이 얼마나 쓰는지. 여러 줄
    std::string describe();
    // 지난번 뒤로 낸 장들의 때
    std::vector<pocketop_venus_display_frame> frames();
    // 지난번 뒤로 GPU 가 끝낸 그리기들. KWin 과 다른 프로그램의 것이 섞여 있다
    std::vector<pocketop_venus_frame> jobs();
    // 폰의 드라이버. 렌더러가 시작하며 적은 줄 그대로
    std::string driver();
    // 바로 그리는 길을 청했는데 복사 길로 도는 까닭. 아니면 빈 글
    std::string notDirect();

private:
    Venus() = default;

    std::unique_ptr<Display> display_, second_;
    std::function<void(const char*)> stopped_;
    void (*log_)(const char*) = nullptr;
    pocketop_venus* venus_ = nullptr;
    // 시작하는 동안의 글: 안 되면 까닭이 여기에 있다
    std::mutex mutex_;
    std::string lines_, driver_, notDirect_;
};

}  // namespace pocketop
