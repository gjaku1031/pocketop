// 마우스 휠 한 칸을 프로그램이 청한 마우스 보고 꼴(X10·SGR·URXVT 따위)의 바이트로 만든다.
// JNI 를 모르는 함수라 pocketopvt.cpp 의 nEncodeWheel 과 호스트 시험(test/vt_wheel_test.cpp, tools/ci/native-test.sh)이 같이 쓴다.
#pragma once

#include <cstddef>
#include <cstdint>
#include <ghostty/vt.h>

namespace pocketop {

/** 터미널 뷰의 크기와 칸 크기 (픽셀). 엔진이 픽셀 자리를 칸으로 바꾸는 데 쓴다 */
struct WheelGeometry {
  uint32_t screenW, screenH, cellW, cellH;
};

/**
 * 휠 한 칸 (up = 위로, 화면 위쪽 글을 보러 감). (x, y) 는 뷰 안의 픽셀 자리.
 * 추적 모드와 보고 꼴은 터미널의 지금 상태를 따르고(ghostty_mouse_encoder_set_from_terminal), 휠은 누름만 보낸다(xterm 과 같이 뗌 없음).
 * 반환: buf 에 쓴 바이트 수. 프로그램이 마우스 보고를 켜지 않았거나 실패하면 0
 */
inline size_t encodeWheel(GhosttyTerminal term, GhosttyMouseEncoder enc, GhosttyMouseEvent ev, bool up, float x, float y,
                          GhosttyMods mods, const WheelGeometry& g, uint8_t* buf, size_t cap) {
  ghostty_mouse_encoder_set_from_terminal(enc, term);
  GhosttyMouseEncoderSize sz{};
  sz.size = sizeof(sz);
  sz.screen_width = g.screenW;
  sz.screen_height = g.screenH;
  sz.cell_width = g.cellW;
  sz.cell_height = g.cellH;
  ghostty_mouse_encoder_set(enc, GHOSTTY_MOUSE_ENCODER_OPT_SIZE, &sz);
  ghostty_mouse_event_set_action(ev, GHOSTTY_MOUSE_ACTION_PRESS);
  ghostty_mouse_event_set_button(ev, up ? GHOSTTY_MOUSE_BUTTON_FOUR : GHOSTTY_MOUSE_BUTTON_FIVE);
  ghostty_mouse_event_set_mods(ev, mods);
  GhosttyMousePosition pos{};
  pos.x = x;
  pos.y = y;
  ghostty_mouse_event_set_position(ev, pos);
  size_t written = 0;
  if (ghostty_mouse_encoder_encode(enc, ev, buf, cap, &written) != GHOSTTY_SUCCESS) return 0;
  return written;
}

}  // namespace pocketop
