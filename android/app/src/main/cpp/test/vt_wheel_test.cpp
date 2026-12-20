// 휠 한 칸이 프로그램에 가는 바이트 시험 (../vt_wheel.h). 호스트에서: tools/ci/native-test.sh
// 엔진은 저장소의 arm64-v8a libghostty-vt.a 를 그대로 링크한다. 그 .a 가 호스트 aarch64 리눅스에서도 링크·실행되므로
// aarch64 기계에서만 돈다 (그 밖에서는 스크립트가 건너뛴다).
#include "../vt_wheel.h"

#include <cstdio>
#include <cstring>
#include <string>

namespace {

int g_failed, g_checks;

// 10×20 픽셀 칸, 80×24 칸 화면. 픽셀 (25, 30) 은 셋째 열·둘째 줄 (1부터 셈)
constexpr pocketop::WheelGeometry GEO{800, 480, 10, 20};

struct Term {
  GhosttyTerminal t = nullptr;
  GhosttyMouseEncoder enc = nullptr;
  GhosttyMouseEvent ev = nullptr;
  Term() {
    ghostty_terminal_new(nullptr, &t, 80, 24);
    ghostty_mouse_encoder_new(nullptr, &enc);
    ghostty_mouse_event_new(nullptr, &ev);
  }
  ~Term() {
    ghostty_mouse_event_free(ev);
    ghostty_mouse_encoder_free(enc);
    ghostty_terminal_free(t);
  }
  /** 프로그램이 낸 출력 (모드 켜기 따위) */
  void out(const char* s) { ghostty_terminal_vt_write(t, reinterpret_cast<const uint8_t*>(s), strlen(s)); }
  std::string wheel(bool up, GhosttyMods mods = 0) {
    uint8_t buf[64];
    size_t n = pocketop::encodeWheel(t, enc, ev, up, 25, 30, mods, GEO, buf, sizeof(buf));
    return std::string(reinterpret_cast<const char*>(buf), n);
  }
  bool mode(GhosttyMode m) {
    GhosttyTerminalModeConfig q{};
    q.mode = m;
    return ghostty_terminal_get(t, GHOSTTY_TERMINAL_DATA_MODE, &q) == GHOSTTY_SUCCESS && q.value;
  }
};

std::string shown(const std::string& s) {
  std::string r;
  for (unsigned char c : s) {
    char b[8];
    if (c < 0x20 || c >= 0x7f) snprintf(b, sizeof(b), "\\x%02x", c);
    else snprintf(b, sizeof(b), "%c", c);
    r += b;
  }
  return r;
}

void same(const char* what, const std::string& got, const std::string& want) {
  g_checks++;
  if (got == want) return;
  g_failed++;
  printf("실패 [%s] \"%s\" (바란 것 \"%s\")\n", what, shown(got).c_str(), shown(want).c_str());
}

void yes(const char* what, bool v) {
  g_checks++;
  if (v) return;
  g_failed++;
  printf("실패 [%s]\n", what);
}

}  // namespace

int main() {
  {
    Term t;
    same("마우스 보고를 켜지 않은 셸에는 아무것도", t.wheel(true), "");
    // 대체 화면의 휠을 화살표로 바꾸는 1007 은 엔진이 켠 채 시작한다 (Java 의 TermWheel 이 이것을 믿는다)
    yes("1007 (대체 화면 스크롤) 은 처음부터 켜짐", t.mode(GHOSTTY_MODE_MOUSE_ALTERNATE_SCROLL));
    t.out("\x1b[?1007l");
    yes("1007 은 프로그램이 끌 수 있음", !t.mode(GHOSTTY_MODE_MOUSE_ALTERNATE_SCROLL));
  }
  {
    Term t;
    t.out("\x1b[?1000h");   // 누름·뗌 보고, 꼴은 X10 (32 + 단추, 32 + 열, 32 + 줄)
    same("X10 위", t.wheel(true), "\x1b[M`#\"");
    same("X10 아래", t.wheel(false), "\x1b[Ma#\"");
  }
  {
    Term t;
    t.out("\x1b[?1000h\x1b[?1006h");   // htop·vim·less --mouse 가 켜는 SGR 꼴
    same("SGR 위", t.wheel(true), "\x1b[<64;3;2M");
    same("SGR 아래", t.wheel(false), "\x1b[<65;3;2M");
    same("SGR Shift+위", t.wheel(true, GHOSTTY_MODS_SHIFT), "\x1b[<68;3;2M");
    same("같은 칸에 거듭 굴려도 매번", t.wheel(true), "\x1b[<64;3;2M");
    t.out("\x1b[?1000l");
    same("보고를 끄면 다시 아무것도", t.wheel(true), "");
  }
  {
    Term t;
    t.out("\x1b[?1002h\x1b[?1006h");   // 끌기까지 보고 (tmux mouse on)
    same("1002 SGR 위", t.wheel(true), "\x1b[<64;3;2M");
  }
  printf("vt_wheel_test: %d 검사, 실패 %d\n", g_checks, g_failed);
  return g_failed == 0 ? 0 : 1;
}
