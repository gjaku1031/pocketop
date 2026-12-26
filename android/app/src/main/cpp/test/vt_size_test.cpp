// 크기 알림(모드 2048)과 크기 물음의 답 시험 (../vt_size.h). 호스트에서: tools/ci/native-test.sh (vt_wheel_test 처럼 aarch64 에서만)
#include "../vt_size.h"

#include <cstdio>
#include <cstring>
#include <string>

namespace {

int g_failed, g_checks;

/** pocketopvt.cpp 의 Session 과 같은 꼴: 답은 reply 에 모이고, 프로그램 출력을 넣을 때마다 비운다 */
struct Term {
  GhosttyTerminal t = nullptr;
  std::vector<uint8_t> reply;
  pocketop::CellSize cell;
  Term() {
    ghostty_terminal_new(nullptr, &t, 80, 24);
    ghostty_terminal_set(t, GHOSTTY_TERMINAL_OPT_USERDATA, this);
    ghostty_terminal_set(t, GHOSTTY_TERMINAL_OPT_WRITE_PTY, reinterpret_cast<const void*>(&onWrite));
    ghostty_terminal_set(t, GHOSTTY_TERMINAL_OPT_SIZE, reinterpret_cast<const void*>(&onSize));
  }
  ~Term() { ghostty_terminal_free(t); }
  static void onWrite(GhosttyTerminal, void* ud, const uint8_t* d, size_t n) {
    auto& r = static_cast<Term*>(ud)->reply;
    r.insert(r.end(), d, d + n);
  }
  static bool onSize(GhosttyTerminal t, void* ud, GhosttySizeReportSize* out) {
    return pocketop::reportSize(t, static_cast<Term*>(ud)->cell, out);
  }
  std::string taken() const { return std::string(reply.begin(), reply.end()); }
  std::string out(const char* s) {
    reply.clear();
    ghostty_terminal_vt_write(t, reinterpret_cast<const uint8_t*>(s), strlen(s));
    return taken();
  }
  std::string resize(uint16_t cols, uint16_t rows, uint32_t cw = 10, uint32_t ch = 20) {
    pocketop::resize(t, cell, reply, cols, rows, cw, ch);
    return taken();
  }
};

void same(const char* what, const std::string& got, const std::string& want) {
  g_checks++;
  if (got == want) return;
  g_failed++;
  std::string shown;
  for (char c : got) shown += c == '\x1b' ? std::string("ESC") : std::string(1, c);
  printf("실패 [%s] \"%s\"\n", what, shown.c_str());
}

}  // namespace

int main() {
  {
    Term t;
    same("켜지 않은 프로그램에는 아무것도", t.resize(80, 24), "");
    same("물으면 지원한다고 답한다", t.out("\x1b[?2048$p"), "\x1b[?2048;2$y");
    same("켜면 지금 크기를 바로", t.out("\x1b[?2048h"), "\x1b[48;24;80;480;800t");
    same("키보드가 올라와 줄이 줄면", t.resize(80, 12), "\x1b[48;12;80;240;800t");
    same("폰을 돌리면", t.resize(40, 50), "\x1b[48;50;40;1000;400t");
    same("글자 크기가 바뀌면", t.resize(20, 25, 20, 40), "\x1b[48;25;20;1000;400t");
    same("다음 출력의 답에 섞이지 않는다", t.out("x"), "");
    t.out("\x1b[?2048l");
    same("끄면 다시 아무것도", t.resize(80, 24), "");
  }
  {
    Term t;
    t.resize(80, 24);
    same("글자 칸의 픽셀 (14 t)", t.out("\x1b[14t"), "\x1b[4;480;800t");
    same("칸 하나의 픽셀 (16 t)", t.out("\x1b[16t"), "\x1b[6;20;10t");
    same("칸 수 (18 t)", t.out("\x1b[18t"), "\x1b[8;24;80t");
  }
  printf("vt_size_test: %d 검사, 실패 %d\n", g_checks, g_failed);
  return g_failed == 0 ? 0 : 1;
}
