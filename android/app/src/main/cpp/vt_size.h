// 터미널 크기를 프로그램에 알리는 바이트: 크기 알림(모드 2048)과 크기 물음(CSI 14·16·18 t)의 답.
// 모드 2048 을 켠 프로그램은 SIGWINCH 를 보지 않으므로 이 바이트가 가지 않으면 크기가 바뀐 것을 모른다.
// JNI 를 모르는 함수라 pocketopvt.cpp 와 호스트 시험(test/vt_size_test.cpp, tools/ci/native-test.sh)이 같이 쓴다.
#pragma once

#include <cstddef>
#include <cstdint>
#include <vector>
#include <ghostty/vt.h>

namespace pocketop {

/** 칸 하나의 크기 (픽셀). 엔진은 이것을 돌려주지 않아 마지막으로 알린 값을 들고 있는다 */
struct CellSize {
  uint32_t w = 0, h = 0;
};

/** 엔진이 크기를 물을 때의 답 (GhosttyTerminalSizeFn 의 몸통). 칸 수는 엔진의 지금 값이다 */
inline bool reportSize(GhosttyTerminal term, const CellSize& cell, GhosttySizeReportSize* out) {
  uint16_t cols = 0, rows = 0;
  if (ghostty_terminal_get(term, GHOSTTY_TERMINAL_DATA_COLS, &cols) != GHOSTTY_SUCCESS ||
      ghostty_terminal_get(term, GHOSTTY_TERMINAL_DATA_ROWS, &rows) != GHOSTTY_SUCCESS) return false;
  out->columns = cols;
  out->rows = rows;
  out->cell_width = cell.w;
  out->cell_height = cell.h;
  return true;
}

/**
 * 크기를 바꾼다. 프로그램이 모드 2048 을 켰으면 엔진이 WRITE_PTY 콜백으로 reply 에 크기 알림을 넣는다:
 * 부른 쪽은 PTY 의 크기를 바꾼 뒤 그것을 프로그램에 보내야 한다. 앞에 남은 답은 지운다
 */
inline void resize(GhosttyTerminal term, CellSize& cell, std::vector<uint8_t>& reply, uint16_t cols, uint16_t rows, uint32_t cw,
                   uint32_t ch) {
  reply.clear();
  cell = {cw, ch};
  ghostty_terminal_resize(term, cols, rows, cw, ch);
}

}  // namespace pocketop
