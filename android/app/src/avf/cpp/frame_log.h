// 낸 장마다의 때를 한 줄씩 글로 적는다. 화면의 두 길(복사, 바로 그리기)을 폰에서 견줄 때만 켠다 (docs/DEBUGGING.md "화면의 길 견주기").
// 때는 모두 CLOCK_MONOTONIC 의 ns 이고 모르면 0. 스스로 잠그지 않는다: 부르는 쪽(Screen)의 잠금 안에서 쓴다.
#pragma once
#include <linux/sync_file.h>
#include <sys/ioctl.h>
#include <unistd.h>

#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <map>
#include <string>
#include <vector>

#include "pocketop_venus.h"

namespace pocketop {

class FrameLog {
public:
    static constexpr const char* kColumns = "frame,buffer,submit,flip,render,ready,queued,latched,shown,released,copy_us,wait_us\n";

    ~FrameLog() {
        for (auto& [n, r] : rows_) r.drop();
    }

    bool on() const { return on_; }

    void start() { on_ = true; }

    void queued(uint64_t frame, uint32_t buffer, int64_t flip, int64_t at) {
        if (!on_) return;
        Row& r = rows_[frame];
        r.buffer = buffer;
        r.flip = flip;
        if (!r.queued) r.queued = at;  // 모니터를 다시 꽂아 또 올린 것은 처음 때를 둔다
    }

    void latched(uint64_t frame, int64_t at) {
        if (Row* r = find(frame)) r->latched = at;
    }

    // 그 장이 화면에 나타나면 끝나는 울타리. 가져간다
    void shown(uint64_t frame, int fd) { fence(frame, fd, &Row::shown); }

    // 화면이 그 장을 놓으면 끝나는 울타리. 가져가지 않는다. -1 이면 이미 놓았다
    void released(uint64_t frame, int fd, int64_t at) {
        Row* r = find(frame);
        if (!r) return;
        if (fd < 0) r->released.ns = at;
        else fence(frame, dup(fd), &Row::released);
    }

    void rendered(const pocketop_venus_display_frame& f) {
        if (Row* r = find(f.frame)) r->render = f;
    }

    void input(int64_t at) {
        if (on_) inputs_.push_back(at);
    }

    // 다 정해진 장들의 줄. 울타리가 끝내 끝나지 않는 것은 1초까지만 기다린다. last 면 남은 것을 모두 내고 끈다
    std::string take(int64_t now, bool last) {
        std::string out;
        char line[320];
        for (int64_t at : inputs_) {
            snprintf(line, sizeof line, "input,%lld\n", static_cast<long long>(at));
            out += line;
        }
        inputs_.clear();
        while (!rows_.empty()) {
            auto& [number, r] = *rows_.begin();
            r.shown.look();
            r.released.look();
            const bool whole = r.released.ns && !r.shown.waiting() && r.render.frame;
            if (!last && !whole && (rows_.size() == 1 || now - r.queued < 1'000'000'000)) break;
            const auto ll = [](auto v) { return static_cast<long long>(v); };
            snprintf(line, sizeof line, "%lld,%u,%lld,%lld,%lld,%lld,%lld,%lld,%lld,%lld,%u,%u\n", ll(number), r.buffer, ll(r.render.submit_ns), ll(r.flip),
                     ll(r.render.render_ns), ll(r.render.ready_ns), ll(r.queued), ll(r.latched), ll(r.shown.ns), ll(r.released.ns), r.render.copy_us,
                     r.render.wait_us);
            out += line;
            r.drop();
            rows_.erase(rows_.begin());
        }
        if (last) on_ = false;
        return out;
    }

private:
    struct Fence {
        int fd = -1;
        int64_t ns = 0;

        bool waiting() const { return fd >= 0; }

        // 끝났으면 그때를 적고 닫는다
        void look() {
            if (fd < 0) return;
            sync_fence_info parts[8] = {};
            sync_file_info info{};
            info.num_fences = 8;
            info.sync_fence_info = reinterpret_cast<uintptr_t>(parts);
            if (ioctl(fd, SYNC_IOC_FILE_INFO, &info) == 0) {
                if (info.status == 0) return;
                for (uint32_t i = 0; i < std::min(info.num_fences, 8u); i++) ns = std::max(ns, static_cast<int64_t>(parts[i].timestamp_ns));
            }
            drop();
        }

        void drop() {
            if (fd >= 0) close(fd);
            fd = -1;
        }
    };

    struct Row {
        uint32_t buffer = 0;
        int64_t flip = 0, queued = 0, latched = 0;
        Fence shown, released;
        pocketop_venus_display_frame render{};

        void drop() {
            shown.drop();
            released.drop();
        }
    };

    Row* find(uint64_t frame) {
        const auto it = rows_.find(frame);
        return it == rows_.end() ? nullptr : &it->second;
    }

    void fence(uint64_t frame, int fd, Fence Row::*which) {
        Row* r = find(frame);
        if (!r) {
            if (fd >= 0) close(fd);
            return;
        }
        (r->*which).drop();
        (r->*which).fd = fd;
    }

    bool on_ = false;
    std::map<uint64_t, Row> rows_;
    std::vector<int64_t> inputs_;
};

}  // namespace pocketop
