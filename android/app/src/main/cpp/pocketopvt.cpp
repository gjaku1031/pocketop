// Pocketop <-> libghostty-vt JNI 브리지.
// 화면 스냅샷 형식과 키 매핑은 expo-libghostty(MIT, arcboxlabs)의 ghostty_jni.cpp 를 참고해
// libghostty-vt 1.0.2 API 에 맞춰 다시 작성했다.
#include <jni.h>
#include <android/keycodes.h>
#include <android/input.h>
#include <android/log.h>
#include <cstdint>
#include <cstring>
#include <deque>
#include <vector>
#include <ghostty/vt.h>
#include "pocketop_jni.h"

#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "PocketopVt", __VA_ARGS__)

namespace {

// 셀 플래그 (Java GhosttyVt 와 일치)
constexpr uint16_t F_BOLD = 1 << 0, F_ITALIC = 1 << 1, F_FAINT = 1 << 2, F_UNDERLINE = 1 << 3,
                   F_STRIKE = 1 << 4, F_INVERSE = 1 << 5, F_INVISIBLE = 1 << 6, F_WIDE = 1 << 7,
                   F_SPACER = 1 << 8, F_FG_DEFAULT = 1 << 9, F_BG_NONE = 1 << 10, F_SELECTED = 1 << 11;
constexpr size_t HEADER_INTS = 12;
constexpr size_t ROW_HEADER_INTS = 4;
constexpr size_t CELL_BYTES = 16;
constexpr uint32_t MAX_CELL_UNITS = 32;

constexpr jint EV_BELL = 1, EV_TITLE = 2, EV_CLIPBOARD = 4, EV_NOTIFY = 8;
// 쌓아 둘 알림 상한: Java 가 feed 마다 가져가므로 넘칠 일은 거의 없다 (넘치면 오래된 것부터 버린다)
constexpr size_t MAX_NOTIFY = 16, MAX_NOTIFY_BYTES = 4096;

struct Session {
  GhosttyTerminal term = nullptr;
  GhosttyRenderState rs = nullptr;
  GhosttyRenderStateRowIterator rows = nullptr;
  GhosttyRenderStateRowCells cells = nullptr;
  GhosttyKeyEncoder keyEnc = nullptr;
  GhosttyKeyEvent keyEv = nullptr;
  GhosttyMouseEncoder mouseEnc = nullptr;
  GhosttyMouseEvent mouseEv = nullptr;
  std::vector<uint8_t> reply;
  std::vector<uint8_t> clip;
  /** 받은 데스크탑 알림들: 제목 NUL 본문 (Java GhosttyVt.takeNotification) */
  std::deque<std::vector<uint8_t>> notes;
  jint events = 0;
};

Session* S(jlong h) { return reinterpret_cast<Session*>(static_cast<intptr_t>(h)); }

void onWritePty(GhosttyTerminal, void* ud, const uint8_t* d, size_t n) {
  auto* s = static_cast<Session*>(ud);
  s->reply.insert(s->reply.end(), d, d + n);
}
void onBell(GhosttyTerminal, void* ud) { static_cast<Session*>(ud)->events |= EV_BELL; }
void onTitle(GhosttyTerminal, void* ud) { static_cast<Session*>(ud)->events |= EV_TITLE; }

/** OSC 52 등 프로그램의 클립보드 쓰기 → text/plain 을 보관하고 Java 가 가져감 */
void onClipboardWrite(GhosttyTerminal, void* ud, const GhosttyClipboardWrite* w) {
  auto* s = static_cast<Session*>(ud);
  const GhosttyClipboardContent* pick = nullptr;
  for (size_t i = 0; i < w->contents_len; i++) {
    const auto& c = w->contents[i];
    if (c.mime.len >= 10 && memcmp(c.mime.ptr, "text/plain", 10) == 0) { pick = &c; break; }
    if (!pick) pick = &c;
  }
  GhosttyClipboardWriteReply r{};
  r.size = sizeof(r);
  r.remember = false;
  if (pick) {
    s->clip.assign(pick->data.ptr, pick->data.ptr + pick->data.len);
    s->events |= EV_CLIPBOARD;
    r.result = GHOSTTY_CLIPBOARD_WRITE_RESULT_SUCCESS;
  } else {
    r.result = GHOSTTY_CLIPBOARD_WRITE_RESULT_UNSUPPORTED;
  }
  if (w->reply) w->reply(w, &r);
}

/**
 * OSC 9·777 데스크탑 알림 → 제목 NUL 본문 으로 쌓고 Java 가 가져감 (ADR-0029 결정 5: 모니터 herdr 의 [ui.toast] delivery = "terminal").
 * 글은 콜백이 끝나면 사라지므로 복사한다. 너무 긴 글은 자른다 (UTF-8 중간이 잘려도 Java 가 대체 문자로 읽는다)
 */
void onDesktopNotification(GhosttyTerminal, void* ud, const GhosttyTerminalDesktopNotification* n) {
  auto* s = static_cast<Session*>(ud);
  std::vector<uint8_t> v;
  size_t tl = n->title.len < MAX_NOTIFY_BYTES ? n->title.len : MAX_NOTIFY_BYTES;
  size_t bl = n->body.len < MAX_NOTIFY_BYTES ? n->body.len : MAX_NOTIFY_BYTES;
  if (tl) v.insert(v.end(), n->title.ptr, n->title.ptr + tl);
  v.push_back(0);
  if (bl) v.insert(v.end(), n->body.ptr, n->body.ptr + bl);
  if (s->notes.size() >= MAX_NOTIFY) s->notes.pop_front();
  s->notes.push_back(std::move(v));
  s->events |= EV_NOTIFY;
}

int32_t argb(GhosttyColorRgb c) {
  return static_cast<int32_t>(0xFF000000u | (uint32_t(c.r) << 16) | (uint32_t(c.g) << 8) | c.b);
}

uint32_t putUtf16(uint32_t cp, uint16_t* out, uint32_t used, uint32_t cap) {
  if (cp < 0x10000) { if (used + 1 > cap) return 0; out[used] = uint16_t(cp); return 1; }
  if (used + 2 > cap) return 0;
  cp -= 0x10000;
  out[used] = uint16_t(0xD800 + (cp >> 10));
  out[used + 1] = uint16_t(0xDC00 + (cp & 0x3FF));
  return 2;
}

jbyteArray toJava(JNIEnv* env, const uint8_t* d, size_t n) {
  if (n == 0) return nullptr;
  jbyteArray a = env->NewByteArray(jsize(n));
  if (a) env->SetByteArrayRegion(a, 0, jsize(n), reinterpret_cast<const jbyte*>(d));
  return a;
}

void destroy(Session* s) {
  if (!s) return;
  if (s->mouseEv) ghostty_mouse_event_free(s->mouseEv);
  if (s->mouseEnc) ghostty_mouse_encoder_free(s->mouseEnc);
  if (s->keyEv) ghostty_key_event_free(s->keyEv);
  if (s->keyEnc) ghostty_key_encoder_free(s->keyEnc);
  if (s->cells) ghostty_render_state_row_cells_free(s->cells);
  if (s->rows) ghostty_render_state_row_iterator_free(s->rows);
  if (s->rs) ghostty_render_state_free(s->rs);
  if (s->term) ghostty_terminal_free(s->term);
  delete s;
}

GhosttyKey mapKey(int32_t k) {
  if (k >= AKEYCODE_A && k <= AKEYCODE_Z) return GhosttyKey(GHOSTTY_KEY_A + (k - AKEYCODE_A));
  if (k >= AKEYCODE_0 && k <= AKEYCODE_9) return GhosttyKey(GHOSTTY_KEY_DIGIT_0 + (k - AKEYCODE_0));
  if (k >= AKEYCODE_NUMPAD_0 && k <= AKEYCODE_NUMPAD_9) return GhosttyKey(GHOSTTY_KEY_NUMPAD_0 + (k - AKEYCODE_NUMPAD_0));
  if (k >= AKEYCODE_F1 && k <= AKEYCODE_F12) return GhosttyKey(GHOSTTY_KEY_F1 + (k - AKEYCODE_F1));
  switch (k) {
    case AKEYCODE_GRAVE: return GHOSTTY_KEY_BACKQUOTE;
    case AKEYCODE_BACKSLASH: return GHOSTTY_KEY_BACKSLASH;
    case AKEYCODE_LEFT_BRACKET: return GHOSTTY_KEY_BRACKET_LEFT;
    case AKEYCODE_RIGHT_BRACKET: return GHOSTTY_KEY_BRACKET_RIGHT;
    case AKEYCODE_COMMA: return GHOSTTY_KEY_COMMA;
    case AKEYCODE_EQUALS: return GHOSTTY_KEY_EQUAL;
    case AKEYCODE_MINUS: return GHOSTTY_KEY_MINUS;
    case AKEYCODE_PERIOD: return GHOSTTY_KEY_PERIOD;
    case AKEYCODE_APOSTROPHE: return GHOSTTY_KEY_QUOTE;
    case AKEYCODE_SEMICOLON: return GHOSTTY_KEY_SEMICOLON;
    case AKEYCODE_SLASH: return GHOSTTY_KEY_SLASH;
    case AKEYCODE_ALT_LEFT: return GHOSTTY_KEY_ALT_LEFT;
    case AKEYCODE_ALT_RIGHT: return GHOSTTY_KEY_ALT_RIGHT;
    case AKEYCODE_DEL: return GHOSTTY_KEY_BACKSPACE;
    case AKEYCODE_CAPS_LOCK: return GHOSTTY_KEY_CAPS_LOCK;
    case AKEYCODE_CTRL_LEFT: return GHOSTTY_KEY_CONTROL_LEFT;
    case AKEYCODE_CTRL_RIGHT: return GHOSTTY_KEY_CONTROL_RIGHT;
    case AKEYCODE_ENTER: return GHOSTTY_KEY_ENTER;
    case AKEYCODE_META_LEFT: return GHOSTTY_KEY_META_LEFT;
    case AKEYCODE_META_RIGHT: return GHOSTTY_KEY_META_RIGHT;
    case AKEYCODE_SHIFT_LEFT: return GHOSTTY_KEY_SHIFT_LEFT;
    case AKEYCODE_SHIFT_RIGHT: return GHOSTTY_KEY_SHIFT_RIGHT;
    case AKEYCODE_SPACE: return GHOSTTY_KEY_SPACE;
    case AKEYCODE_TAB: return GHOSTTY_KEY_TAB;
    case AKEYCODE_FORWARD_DEL: return GHOSTTY_KEY_DELETE;
    case AKEYCODE_MOVE_END: return GHOSTTY_KEY_END;
    case AKEYCODE_MOVE_HOME: return GHOSTTY_KEY_HOME;
    case AKEYCODE_INSERT: return GHOSTTY_KEY_INSERT;
    case AKEYCODE_PAGE_DOWN: return GHOSTTY_KEY_PAGE_DOWN;
    case AKEYCODE_PAGE_UP: return GHOSTTY_KEY_PAGE_UP;
    case AKEYCODE_DPAD_DOWN: return GHOSTTY_KEY_ARROW_DOWN;
    case AKEYCODE_DPAD_LEFT: return GHOSTTY_KEY_ARROW_LEFT;
    case AKEYCODE_DPAD_RIGHT: return GHOSTTY_KEY_ARROW_RIGHT;
    case AKEYCODE_DPAD_UP: return GHOSTTY_KEY_ARROW_UP;
    case AKEYCODE_NUM_LOCK: return GHOSTTY_KEY_NUM_LOCK;
    case AKEYCODE_NUMPAD_ADD: return GHOSTTY_KEY_NUMPAD_ADD;
    case AKEYCODE_NUMPAD_COMMA: return GHOSTTY_KEY_NUMPAD_COMMA;
    case AKEYCODE_NUMPAD_DOT: return GHOSTTY_KEY_NUMPAD_DECIMAL;
    case AKEYCODE_NUMPAD_DIVIDE: return GHOSTTY_KEY_NUMPAD_DIVIDE;
    case AKEYCODE_NUMPAD_ENTER: return GHOSTTY_KEY_NUMPAD_ENTER;
    case AKEYCODE_NUMPAD_EQUALS: return GHOSTTY_KEY_NUMPAD_EQUAL;
    case AKEYCODE_NUMPAD_MULTIPLY: return GHOSTTY_KEY_NUMPAD_MULTIPLY;
    case AKEYCODE_NUMPAD_SUBTRACT: return GHOSTTY_KEY_NUMPAD_SUBTRACT;
    case AKEYCODE_ESCAPE: return GHOSTTY_KEY_ESCAPE;
    default: return GHOSTTY_KEY_UNIDENTIFIED;
  }
}

GhosttyMods mapMods(int32_t m) {
  GhosttyMods r = 0;
  if (m & AMETA_SHIFT_ON) r |= GHOSTTY_MODS_SHIFT;
  if (m & AMETA_SHIFT_RIGHT_ON) r |= GHOSTTY_MODS_SHIFT_SIDE;
  if (m & AMETA_CTRL_ON) r |= GHOSTTY_MODS_CTRL;
  if (m & AMETA_CTRL_RIGHT_ON) r |= GHOSTTY_MODS_CTRL_SIDE;
  if (m & AMETA_ALT_ON) r |= GHOSTTY_MODS_ALT;
  if (m & AMETA_ALT_RIGHT_ON) r |= GHOSTTY_MODS_ALT_SIDE;
  if (m & AMETA_META_ON) r |= GHOSTTY_MODS_SUPER;
  if (m & AMETA_META_RIGHT_ON) r |= GHOSTTY_MODS_SUPER_SIDE;
  if (m & AMETA_CAPS_LOCK_ON) r |= GHOSTTY_MODS_CAPS_LOCK;
  if (m & AMETA_NUM_LOCK_ON) r |= GHOSTTY_MODS_NUM_LOCK;
  return r;
}

bool modeOn(Session* s, GhosttyMode mode) {
  GhosttyTerminalModeConfig q{};
  q.mode = mode;
  return ghostty_terminal_get(s->term, GHOSTTY_TERMINAL_DATA_MODE, &q) == GHOSTTY_SUCCESS && q.value;
}

}  // namespace

#define FN(name) POCKETOP_JNI(vt_GhosttyVt_##name)

extern "C" {

JNIEXPORT jlong JNICALL FN(nCreate)(JNIEnv*, jclass, jint cols, jint rows, jint scrollback) {
  auto* s = new Session();
  if (ghostty_terminal_new(nullptr, &s->term, uint16_t(cols), uint16_t(rows)) != GHOSTTY_SUCCESS ||
      ghostty_render_state_new(nullptr, &s->rs) != GHOSTTY_SUCCESS ||
      ghostty_render_state_row_iterator_new(nullptr, &s->rows) != GHOSTTY_SUCCESS ||
      ghostty_render_state_row_cells_new(nullptr, &s->cells) != GHOSTTY_SUCCESS ||
      ghostty_key_encoder_new(nullptr, &s->keyEnc) != GHOSTTY_SUCCESS ||
      ghostty_key_event_new(nullptr, &s->keyEv) != GHOSTTY_SUCCESS ||
      ghostty_mouse_encoder_new(nullptr, &s->mouseEnc) != GHOSTTY_SUCCESS ||
      ghostty_mouse_event_new(nullptr, &s->mouseEv) != GHOSTTY_SUCCESS) {
    LOGE("create failed");
    destroy(s);
    return 0;
  }
  ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_USERDATA, s);
  ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_WRITE_PTY, reinterpret_cast<const void*>(&onWritePty));
  ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_BELL, reinterpret_cast<const void*>(&onBell));
  ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_TITLE_CHANGED, reinterpret_cast<const void*>(&onTitle));
  ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_CLIPBOARD_WRITE, reinterpret_cast<const void*>(&onClipboardWrite));
  ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_DESKTOP_NOTIFICATION, reinterpret_cast<const void*>(&onDesktopNotification));
  size_t sb = size_t(scrollback);
  ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_SCROLLBACK_MAX_LINES, &sb);
  GhosttyColorRgb bg{0x00, 0x00, 0x00}, fg{0xE6, 0xE6, 0xE6};
  ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_COLOR_BACKGROUND, &bg);
  ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_COLOR_FOREGROUND, &fg);
  // 글자 묶음(합성 이모지·국기 등) 처리를 기본으로 켬 (DEC 2027). reset 후에도 유지되도록 기본값도 설정
  GhosttyTerminalModeConfig gm{};
  gm.mode = GHOSTTY_MODE_GRAPHEME_CLUSTER;
  gm.value = true;
  ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_MODE_DEFAULT, &gm);
  ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_MODE, &gm);
  // Kitty 이미지 끔 (#328): 우리는 이미지를 그리지 않는데, 켜 두면 게스트·ssh 출력만으로 화면마다 이미지 저장소를 붙잡을 수 있다.
  // 한도 0 = 프로토콜 끔. 빌드에 Kitty 가 빠져 UNSUPPORTED 가 와도 이미 꺼진 것이라 무시한다
  uint64_t kittyLimit = 0;
  ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_KITTY_IMAGE_STORAGE_LIMIT, &kittyLimit);
  return jlong(reinterpret_cast<intptr_t>(s));
}

JNIEXPORT void JNICALL FN(nFree)(JNIEnv*, jclass, jlong h) { destroy(S(h)); }

/**
 * 색 테마 (#229): rgb = {글자, 바탕, 커서(-1 = 글자색), 팔레트 256칸...} (0xRRGGBB). 팔레트가 없으면(길이 3) 내장 팔레트.
 * 프로그램이 OSC 로 바꾼 색은 ghostty 가 따로 들고 있어 그대로 남는다 (기본값만 바꾼다)
 */
JNIEXPORT void JNICALL FN(nSetColors)(JNIEnv* env, jclass, jlong h, jintArray rgb) {
  Session* s = S(h);
  if (!s || !rgb) return;
  jsize n = env->GetArrayLength(rgb);
  if (n < 3) return;
  jint* v = env->GetIntArrayElements(rgb, nullptr);
  auto col = [](jint c) { return GhosttyColorRgb{uint8_t((c >> 16) & 0xff), uint8_t((c >> 8) & 0xff), uint8_t(c & 0xff)}; };
  GhosttyColorRgb fg = col(v[0]), bg = col(v[1]);
  ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_COLOR_FOREGROUND, &fg);
  ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_COLOR_BACKGROUND, &bg);
  if (v[2] < 0) {
    ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_COLOR_CURSOR, nullptr);
  } else {
    GhosttyColorRgb cc = col(v[2]);
    ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_COLOR_CURSOR, &cc);
  }
  if (n >= 3 + 256) {
    GhosttyColorRgb pal[256];
    for (int i = 0; i < 256; i++) pal[i] = col(v[3 + i]);
    ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_COLOR_PALETTE, pal);
  } else {
    ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_COLOR_PALETTE, nullptr);
  }
  env->ReleaseIntArrayElements(rgb, v, JNI_ABORT);
}

/** 기본 커서 모양 (#229): style 0 = 막대, 1 = 블록, 2 = 밑줄 (GhosttyCursorStyle). 프로그램이 DECSCUSR 로 바꾸면 그것이 앞선다 */
JNIEXPORT void JNICALL FN(nSetCursorStyle)(JNIEnv*, jclass, jlong h, jint style, jboolean blink) {
  Session* s = S(h);
  if (!s) return;
  GhosttyCursorStyle st = style == 0 ? GHOSTTY_CURSOR_STYLE_BAR : style == 2 ? GHOSTTY_CURSOR_STYLE_UNDERLINE : GHOSTTY_CURSOR_STYLE_BLOCK;
  bool b = blink;
  ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_DEFAULT_CURSOR_STYLE, &st);
  ghostty_terminal_set(s->term, GHOSTTY_TERMINAL_OPT_DEFAULT_CURSOR_BLINK, &b);
}

/** 바이트를 넣고, 터미널이 프로그램에 돌려보낼 응답(DA/DSR 등)을 반환 */
JNIEXPORT jbyteArray JNICALL FN(nWrite)(JNIEnv* env, jclass, jlong h, jbyteArray data, jint off, jint len) {
  Session* s = S(h);
  if (!s || !data || len <= 0) return nullptr;
  s->reply.clear();
  jbyte* b = env->GetByteArrayElements(data, nullptr);
  ghostty_terminal_vt_write(s->term, reinterpret_cast<const uint8_t*>(b + off), size_t(len));
  env->ReleaseByteArrayElements(data, b, JNI_ABORT);
  return toJava(env, s->reply.data(), s->reply.size());
}

JNIEXPORT jint JNICALL FN(nTakeEvents)(JNIEnv*, jclass, jlong h) {
  Session* s = S(h);
  if (!s) return 0;
  jint e = s->events; s->events = 0; return e;
}

JNIEXPORT jbyteArray JNICALL FN(nTakeClipboard)(JNIEnv* env, jclass, jlong h) {
  Session* s = S(h);
  if (!s || s->clip.empty()) return nullptr;
  jbyteArray a = toJava(env, s->clip.data(), s->clip.size());
  s->clip.clear();
  return a;
}

JNIEXPORT jbyteArray JNICALL FN(nTakeNotification)(JNIEnv* env, jclass, jlong h) {
  Session* s = S(h);
  if (!s || s->notes.empty()) return nullptr;
  const std::vector<uint8_t>& v = s->notes.front();
  jbyteArray a = env->NewByteArray(jsize(v.size()));
  if (a) env->SetByteArrayRegion(a, 0, jsize(v.size()), reinterpret_cast<const jbyte*>(v.data()));
  s->notes.pop_front();
  return a;
}

JNIEXPORT jbyteArray JNICALL FN(nTitle)(JNIEnv* env, jclass, jlong h) {
  Session* s = S(h);
  GhosttyString str{};
  if (!s || ghostty_terminal_get(s->term, GHOSTTY_TERMINAL_DATA_TITLE, &str) != GHOSTTY_SUCCESS) return nullptr;
  return toJava(env, str.ptr, str.len);
}

JNIEXPORT void JNICALL FN(nResize)(JNIEnv*, jclass, jlong h, jint cols, jint rows, jint cw, jint ch) {
  Session* s = S(h);
  if (s) ghostty_terminal_resize(s->term, uint16_t(cols), uint16_t(rows), uint32_t(cw), uint32_t(ch));
}

/** 0=위로 끝, 1=아래로 끝, 2=delta 줄 */
JNIEXPORT void JNICALL FN(nScroll)(JNIEnv*, jclass, jlong h, jint kind, jint delta) {
  Session* s = S(h);
  if (!s) return;
  GhosttyTerminalScrollViewport b{};
  b.tag = kind == 0 ? GHOSTTY_TERMINAL_SCROLL_VIEWPORT_TOP
        : kind == 1 ? GHOSTTY_TERMINAL_SCROLL_VIEWPORT_BOTTOM : GHOSTTY_TERMINAL_SCROLL_VIEWPORT_DELTA;
  b.value.delta = delta;
  ghostty_terminal_scroll_viewport(s->term, b);
}

/** bit0 마우스 추적, bit1 bracketed paste, bit2 대체 화면, bit3 커서키 앱 모드, bit4 포커스 이벤트, bit5 동기화 출력 중 */
JNIEXPORT jint JNICALL FN(nModes)(JNIEnv*, jclass, jlong h) {
  Session* s = S(h);
  if (!s) return 0;
  jint r = 0;
  bool tracking = false;
  ghostty_terminal_get(s->term, GHOSTTY_TERMINAL_DATA_MOUSE_TRACKING, &tracking);
  if (tracking) r |= 1;
  if (modeOn(s, GHOSTTY_MODE_BRACKETED_PASTE)) r |= 2;
  if (modeOn(s, GHOSTTY_MODE_ALT_SCREEN)) r |= 4;
  if (modeOn(s, GHOSTTY_MODE_CURSOR_KEYS)) r |= 8;
  if (modeOn(s, GHOSTTY_MODE_FOCUS_EVENT)) r |= 16;
  if (modeOn(s, GHOSTTY_MODE_SYNCHRONIZED_OUTPUT)) r |= 32;
  return r;
}

/**
 * 화면 스냅샷을 direct ByteBuffer 에 기록. 반환: 기록한 행 수, -1 = 버퍼 부족/오류.
 * header(int32 x12): dirty, cols, rows, bg, fg, cursorX(-1=없음), cursorY, cursorStyle,
 *                    cursorVisible, rowCount, cursorBlinking, cursorColor(0=기본)
 * row: int32 x4 (rowIndex, textUnits, 0, 0) + cols x 16B cell + UTF-16 text (4바이트 정렬)
 * cell: int32 fg, int32 bg, u16 textStart, u16 textLen, u16 flags, u16 underlineStyle
 */
JNIEXPORT jint JNICALL FN(nSnapshot)(JNIEnv* env, jclass, jlong h, jobject buffer, jboolean forceFull) {
  Session* s = S(h);
  if (!s || !buffer) return -1;
  auto* base = static_cast<uint8_t*>(env->GetDirectBufferAddress(buffer));
  const size_t cap = size_t(env->GetDirectBufferCapacity(buffer));
  if (!base || cap < HEADER_INTS * 4) return -1;
  if (ghostty_render_state_update(s->rs, s->term) != GHOSTTY_SUCCESS) return -1;

  GhosttyRenderStateDirty dirty = GHOSTTY_RENDER_STATE_DIRTY_FALSE;
  ghostty_render_state_get(s->rs, GHOSTTY_RENDER_STATE_DATA_DIRTY, &dirty);
  if (forceFull) dirty = GHOSTTY_RENDER_STATE_DIRTY_FULL;
  uint16_t cols = 0, rows = 0;
  ghostty_render_state_get(s->rs, GHOSTTY_RENDER_STATE_DATA_COLS, &cols);
  ghostty_render_state_get(s->rs, GHOSTTY_RENDER_STATE_DATA_ROWS, &rows);
  GhosttyRenderStateColors colors = GHOSTTY_INIT_SIZED(GhosttyRenderStateColors);
  ghostty_render_state_get(s->rs, GHOSTTY_RENDER_STATE_DATA_COLORS, &colors);
  GhosttyRenderStateCursor cur = GHOSTTY_INIT_SIZED(GhosttyRenderStateCursor);
  ghostty_render_state_get(s->rs, GHOSTTY_RENDER_STATE_DATA_CURSOR, &cur);

  auto* hd = reinterpret_cast<int32_t*>(base);
  hd[0] = int32_t(dirty);
  hd[1] = cols;
  hd[2] = rows;
  hd[3] = argb(colors.background);
  hd[4] = argb(colors.foreground);
  hd[5] = cur.viewport_has_value ? cur.viewport_x : -1;
  hd[6] = cur.viewport_has_value ? cur.viewport_y : -1;
  hd[7] = int32_t(cur.visual_style);
  hd[8] = cur.visible ? 1 : 0;
  hd[9] = 0;
  hd[10] = cur.blinking ? 1 : 0;
  hd[11] = colors.cursor_has_value ? argb(colors.cursor) : 0;
  if (dirty == GHOSTTY_RENDER_STATE_DIRTY_FALSE) return 0;

  if (ghostty_render_state_get(s->rs, GHOSTTY_RENDER_STATE_DATA_ROW_ITERATOR, &s->rows) != GHOSTTY_SUCCESS) return -1;

  size_t off = HEADER_INTS * 4;
  int32_t count = 0, rowIndex = -1;
  std::vector<uint32_t> big;
  const bool full = dirty == GHOSTTY_RENDER_STATE_DIRTY_FULL;
  while (ghostty_render_state_row_iterator_next(s->rows)) {
    rowIndex++;
    bool rowDirty = false;
    ghostty_render_state_row_get(s->rows, GHOSTTY_RENDER_STATE_ROW_DATA_DIRTY, &rowDirty);
    if (!full && !rowDirty) continue;

    const size_t cellsOff = off + ROW_HEADER_INTS * 4;
    const size_t textOff = cellsOff + size_t(cols) * CELL_BYTES;
    if (textOff > cap) return -1;
    auto* rh = reinterpret_cast<int32_t*>(base + off);
    rh[0] = rowIndex; rh[2] = 0; rh[3] = 0;
    if (ghostty_render_state_row_get(s->rows, GHOSTTY_RENDER_STATE_ROW_DATA_CELLS, &s->cells) != GHOSTTY_SUCCESS) return -1;

    auto* text = reinterpret_cast<uint16_t*>(base + textOff);
    const uint32_t textCap = uint32_t((cap - textOff) / 2);
    uint32_t units = 0;
    int32_t col = 0;
    while (col < cols && ghostty_render_state_row_cells_next(s->cells)) {
      uint8_t* rec = base + cellsOff + size_t(col) * CELL_BYTES;
      uint16_t fl = 0, ul = 0;
      int32_t fg = 0, bg = 0;

      GhosttyCell raw = 0;
      ghostty_render_state_row_cells_get(s->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_RAW, &raw);
      GhosttyCellWide wide = GHOSTTY_CELL_WIDE_NARROW;
      ghostty_cell_get(raw, GHOSTTY_CELL_DATA_WIDE, &wide);
      if (wide == GHOSTTY_CELL_WIDE_WIDE) fl |= F_WIDE;
      if (wide == GHOSTTY_CELL_WIDE_SPACER_TAIL || wide == GHOSTTY_CELL_WIDE_SPACER_HEAD) fl |= F_SPACER;

      bool styled = false;
      ghostty_render_state_row_cells_get(s->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_HAS_STYLING, &styled);
      if (styled) {
        GhosttyStyle st{};
        ghostty_render_state_row_cells_get(s->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_STYLE, &st);
        if (st.flags & GHOSTTY_STYLE_FLAG_BOLD) fl |= F_BOLD;
        if (st.flags & GHOSTTY_STYLE_FLAG_ITALIC) fl |= F_ITALIC;
        if (st.flags & GHOSTTY_STYLE_FLAG_FAINT) fl |= F_FAINT;
        if (st.flags & GHOSTTY_STYLE_FLAG_STRIKETHROUGH) fl |= F_STRIKE;
        if (st.flags & GHOSTTY_STYLE_FLAG_INVERSE) fl |= F_INVERSE;
        if (st.flags & GHOSTTY_STYLE_FLAG_INVISIBLE) fl |= F_INVISIBLE;
        ul = uint16_t(GHOSTTY_STYLE_UNDERLINE(st));
        if (ul != 0) fl |= F_UNDERLINE;
      }
      bool selected = false;
      ghostty_render_state_row_cells_get(s->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_SELECTED, &selected);
      if (selected) fl |= F_SELECTED;

      GhosttyColorRgb c{};
      if (ghostty_render_state_row_cells_get(s->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_FG_COLOR, &c) == GHOSTTY_SUCCESS) fg = argb(c);
      else fl |= F_FG_DEFAULT;
      if (ghostty_render_state_row_cells_get(s->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_BG_COLOR, &c) == GHOSTTY_SUCCESS) bg = argb(c);
      else fl |= F_BG_NONE;

      const uint32_t start = units;
      uint32_t n = 0;
      if (!(fl & F_SPACER)) {
        uint32_t stackCp[16];
        GhosttyCodepointBuffer gb{};
        gb.ptr = stackCp; gb.cap = 16;
        GhosttyResult r = ghostty_render_state_row_cells_get(s->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_GRAPHEMES_BUF, &gb);
        if (r == GHOSTTY_OUT_OF_SPACE && gb.len > 16) {
          big.resize(gb.len);
          gb.ptr = big.data(); gb.cap = gb.len;
          r = ghostty_render_state_row_cells_get(s->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_GRAPHEMES_BUF, &gb);
        }
        if (r == GHOSTTY_SUCCESS) {
          for (size_t i = 0; i < gb.len && n < MAX_CELL_UNITS; i++) {
            uint32_t w = putUtf16(gb.ptr[i], text, units + n, textCap);
            if (!w) break;
            n += w;
          }
        }
      }
      units += n;
      *reinterpret_cast<int32_t*>(rec) = fg;
      *reinterpret_cast<int32_t*>(rec + 4) = bg;
      *reinterpret_cast<uint16_t*>(rec + 8) = uint16_t(start);
      *reinterpret_cast<uint16_t*>(rec + 10) = uint16_t(n);
      *reinterpret_cast<uint16_t*>(rec + 12) = fl;
      *reinterpret_cast<uint16_t*>(rec + 14) = ul;
      col++;
    }
    for (; col < cols; col++) {
      uint8_t* rec = base + cellsOff + size_t(col) * CELL_BYTES;
      memset(rec, 0, CELL_BYTES);
      *reinterpret_cast<uint16_t*>(rec + 12) = F_FG_DEFAULT | F_BG_NONE;
    }
    rh[1] = int32_t(units);
    off = textOff + size_t(units) * 2;
    if (off % 4) { if (off + 2 > cap) return -1; *reinterpret_cast<uint16_t*>(base + off) = 0; off += 2; }
    count++;
  }
  ghostty_render_state_clean(s->rs);
  hd[9] = count;
  return count;
}

/** action: 0=release 1=press 2=repeat. 반환: 프로그램에 보낼 바이트 (Kitty 키보드 프로토콜 포함, 터미널 모드 반영) */
JNIEXPORT jbyteArray JNICALL FN(nEncodeKey)(JNIEnv* env, jclass, jlong h, jint keyCode, jint action, jint meta,
                                             jint unshifted, jbyteArray utf8) {
  Session* s = S(h);
  if (!s) return nullptr;
  ghostty_key_encoder_set_from_terminal(s->keyEnc, s->term);
  ghostty_key_event_set_action(s->keyEv, action == 0 ? GHOSTTY_KEY_ACTION_RELEASE
                                       : action == 2 ? GHOSTTY_KEY_ACTION_REPEAT : GHOSTTY_KEY_ACTION_PRESS);
  ghostty_key_event_set_key(s->keyEv, mapKey(keyCode));
  ghostty_key_event_set_mods(s->keyEv, mapMods(meta));
  ghostty_key_event_set_consumed_mods(s->keyEv, 0);
  ghostty_key_event_set_composing(s->keyEv, false);
  ghostty_key_event_set_unshifted_codepoint(s->keyEv, uint32_t(unshifted));
  std::vector<uint8_t> u;
  if (utf8) {
    jsize n = env->GetArrayLength(utf8);
    u.resize(size_t(n));
    if (n) env->GetByteArrayRegion(utf8, 0, n, reinterpret_cast<jbyte*>(u.data()));
  }
  GhosttyString us{};
  us.ptr = u.empty() ? nullptr : u.data();
  us.len = u.size();
  ghostty_key_event_set_utf8(s->keyEv, us);

  uint8_t buf[128];
  size_t written = 0;
  GhosttyResult r = ghostty_key_encoder_encode(s->keyEnc, s->keyEv, buf, sizeof(buf), &written);
  std::vector<uint8_t> heap;
  const uint8_t* out = buf;
  if (r == GHOSTTY_OUT_OF_SPACE) {
    heap.resize(written);
    r = ghostty_key_encoder_encode(s->keyEnc, s->keyEv, heap.data(), heap.size(), &written);
    out = heap.data();
  }
  GhosttyString empty{};
  ghostty_key_event_set_utf8(s->keyEv, empty);
  if (r != GHOSTTY_SUCCESS) return nullptr;
  return toJava(env, out, written);
}

/** 붙여넣기 인코딩 (bracketed paste 모드 반영) */
JNIEXPORT jbyteArray JNICALL FN(nEncodePaste)(JNIEnv* env, jclass, jlong h, jbyteArray data) {
  Session* s = S(h);
  if (!s || !data) return nullptr;
  jsize n = env->GetArrayLength(data);
  std::vector<char> in(static_cast<size_t>(n));
  if (n) env->GetByteArrayRegion(data, 0, n, reinterpret_cast<jbyte*>(in.data()));
  const bool bracketed = modeOn(s, GHOSTTY_MODE_BRACKETED_PASTE);
  std::vector<uint8_t> out(in.size() + 32);
  size_t written = 0;
  GhosttyResult r = ghostty_paste_encode(in.data(), in.size(), bracketed, out.data(), out.size(), &written);
  if (r == GHOSTTY_OUT_OF_SPACE) {
    out.resize(written);
    r = ghostty_paste_encode(in.data(), in.size(), bracketed, out.data(), out.size(), &written);
  }
  if (r != GHOSTTY_SUCCESS) return nullptr;
  return toJava(env, out.data(), written);
}

/** {total, offset, len} (행 단위). offset+len==total 이면 맨 아래 */
JNIEXPORT jlongArray JNICALL FN(nScrollbar)(JNIEnv* env, jclass, jlong h) {
  Session* s = S(h);
  if (!s) return nullptr;
  GhosttyTerminalScrollbar sb{};
  if (ghostty_terminal_get(s->term, GHOSTTY_TERMINAL_DATA_SCROLLBAR, &sb) != GHOSTTY_SUCCESS) return nullptr;
  jlong v[3] = {jlong(sb.total), jlong(sb.offset), jlong(sb.len)};
  jlongArray a = env->NewLongArray(3);
  if (a) env->SetLongArrayRegion(a, 0, 3, v);
  return a;
}

/**
 * 마우스 이벤트 인코딩(터미널의 추적 모드·형식 반영). action 0=press 1=release 2=motion,
 * button 0=없음 1=left 2=middle 3=right 4=wheel up 5=wheel down. 좌표는 픽셀.
 */
JNIEXPORT jbyteArray JNICALL FN(nEncodeMouse)(JNIEnv* env, jclass, jlong h, jint action, jint button, jfloat x, jfloat y,
                                               jint meta, jint screenW, jint screenH, jint cellW, jint cellH, jboolean anyPressed) {
  Session* s = S(h);
  if (!s) return nullptr;
  ghostty_mouse_encoder_set_from_terminal(s->mouseEnc, s->term);
  GhosttyMouseEncoderSize sz{};
  sz.size = sizeof(sz);
  sz.screen_width = uint32_t(screenW); sz.screen_height = uint32_t(screenH);
  sz.cell_width = uint32_t(cellW); sz.cell_height = uint32_t(cellH);
  ghostty_mouse_encoder_set(s->mouseEnc, GHOSTTY_MOUSE_ENCODER_OPT_SIZE, &sz);
  bool any = anyPressed;
  ghostty_mouse_encoder_set(s->mouseEnc, GHOSTTY_MOUSE_ENCODER_OPT_ANY_BUTTON_PRESSED, &any);
  bool track = true;
  ghostty_mouse_encoder_set(s->mouseEnc, GHOSTTY_MOUSE_ENCODER_OPT_TRACK_LAST_CELL, &track);

  ghostty_mouse_event_set_action(s->mouseEv, action == 0 ? GHOSTTY_MOUSE_ACTION_PRESS
                                         : action == 1 ? GHOSTTY_MOUSE_ACTION_RELEASE : GHOSTTY_MOUSE_ACTION_MOTION);
  switch (button) {
    case 1: ghostty_mouse_event_set_button(s->mouseEv, GHOSTTY_MOUSE_BUTTON_LEFT); break;
    case 2: ghostty_mouse_event_set_button(s->mouseEv, GHOSTTY_MOUSE_BUTTON_MIDDLE); break;
    case 3: ghostty_mouse_event_set_button(s->mouseEv, GHOSTTY_MOUSE_BUTTON_RIGHT); break;
    case 4: ghostty_mouse_event_set_button(s->mouseEv, GHOSTTY_MOUSE_BUTTON_FOUR); break;
    case 5: ghostty_mouse_event_set_button(s->mouseEv, GHOSTTY_MOUSE_BUTTON_FIVE); break;
    default: ghostty_mouse_event_clear_button(s->mouseEv); break;
  }
  ghostty_mouse_event_set_mods(s->mouseEv, mapMods(meta));
  GhosttyMousePosition pos{};
  pos.x = x; pos.y = y;
  ghostty_mouse_event_set_position(s->mouseEv, pos);
  uint8_t buf[64];
  size_t written = 0;
  if (ghostty_mouse_encoder_encode(s->mouseEnc, s->mouseEv, buf, sizeof(buf), &written) != GHOSTTY_SUCCESS) return nullptr;
  return toJava(env, buf, written);
}

/** 화면(viewport) 좌표 c1,r1 ~ c2,r2(끝 포함) 텍스트 */
JNIEXPORT jbyteArray JNICALL FN(nSelectionText)(JNIEnv* env, jclass, jlong h, jint c1, jint r1, jint c2, jint r2, jboolean screen) {
  Session* s = S(h);
  if (!s) return nullptr;
  GhosttySelection sel{};
  GhosttyPoint p{};
  p.tag = screen ? GHOSTTY_POINT_TAG_SCREEN : GHOSTTY_POINT_TAG_VIEWPORT;
  p.value.coordinate.x = uint16_t(c1); p.value.coordinate.y = uint32_t(r1);
  if (ghostty_terminal_grid_ref(s->term, p, &sel.start) != GHOSTTY_SUCCESS) return nullptr;
  p.value.coordinate.x = uint16_t(c2); p.value.coordinate.y = uint32_t(r2);
  if (ghostty_terminal_grid_ref(s->term, p, &sel.end) != GHOSTTY_SUCCESS) return nullptr;
  sel.rectangle = false;
  GhosttyFormatter fm = nullptr;
  if (ghostty_formatter_terminal_new(nullptr, &fm, s->term) != GHOSTTY_SUCCESS) return nullptr;
  GhosttyFormatterFormat emit = GHOSTTY_FORMATTER_FORMAT_PLAIN;
  bool on = true;
  ghostty_formatter_set(fm, GHOSTTY_FORMATTER_OPT_EMIT, &emit);
  ghostty_formatter_set(fm, GHOSTTY_FORMATTER_OPT_TRIM, &on);
  ghostty_formatter_set(fm, GHOSTTY_FORMATTER_OPT_UNWRAP, &on);
  ghostty_formatter_set(fm, GHOSTTY_FORMATTER_OPT_SELECTION, &sel);
  uint8_t* out = nullptr;
  size_t len = 0;
  jbyteArray r = nullptr;
  if (ghostty_formatter_format_alloc(fm, nullptr, &out, &len) == GHOSTTY_SUCCESS) {
    r = toJava(env, out, len);
    ghostty_free(nullptr, out, len);
  }
  ghostty_formatter_free(fm);
  return r;
}

/** 줄 선택(OSC 133 프롬프트가 있으면 입력 부분만). 반환 viewport {c1,r1,c2,r2} */
JNIEXPORT jintArray JNICALL FN(nSelectLine)(JNIEnv* env, jclass, jlong h, jint col, jint row) {
  Session* s = S(h);
  if (!s) return nullptr;
  GhosttyTerminalSelectLineOptions o = GHOSTTY_INIT_SIZED(GhosttyTerminalSelectLineOptions);
  GhosttyPoint p{};
  p.tag = GHOSTTY_POINT_TAG_VIEWPORT;
  p.value.coordinate.x = uint16_t(col); p.value.coordinate.y = uint32_t(row);
  if (ghostty_terminal_grid_ref(s->term, p, &o.ref) != GHOSTTY_SUCCESS) return nullptr;
  o.semantic_prompt_boundary = true;
  GhosttySelection sel{};
  if (ghostty_terminal_select_line(s->term, &o, &sel) != GHOSTTY_SUCCESS) return nullptr;
  GhosttyPointCoordinate a{}, b{};
  if (ghostty_terminal_point_from_grid_ref(s->term, &sel.start, GHOSTTY_POINT_TAG_VIEWPORT, &a) != GHOSTTY_SUCCESS ||
      ghostty_terminal_point_from_grid_ref(s->term, &sel.end, GHOSTTY_POINT_TAG_VIEWPORT, &b) != GHOSTTY_SUCCESS) return nullptr;
  jint v[4] = {jint(a.x), jint(a.y), jint(b.x), jint(b.y)};
  jintArray r = env->NewIntArray(4);
  if (r) env->SetIntArrayRegion(r, 0, 4, v);
  return r;
}

}  // extern "C"

#include "pty.inc"
