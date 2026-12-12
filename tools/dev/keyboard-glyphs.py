#!/usr/bin/python3
"""키보드 배열마다 자리별 글자 표를 만든다 (#30): android/…/input/KeyboardGlyphs.java 를 다시 쓴다.

배열 목록은 input/KeyboardLayout.java 의 enum 에서 읽는다 (설정 값, XKB 배열, 변형). 글자는 이 기계의 xkeyboard-config 를
libxkbcommon 으로 풀어 얻는다: 자리 46개(숫자 줄·글자 세 줄) × 기본·Shift·AltGr. 표는 안드로이드에서 읽은 글자와 견줘
'안드로이드에서 고른 배열과 가장 가까운 XKB 배열' 을 고르는 데 쓴다 (input/KeyboardLayoutMatch).

필요한 것: libxkbcommon.so.0, xkb-data (우분투: libxkbcommon0, xkb-data). CI 는 돌리지 않는다: 배열을 더하거나 XKB 이름을 바꿨을 때 손으로.
  usage: tools/dev/keyboard-glyphs.py            표를 다시 쓴다
         tools/dev/keyboard-glyphs.py --check    지금 파일과 같은지만 (다르면 1)
"""
import ctypes
import os
import re
import subprocess
import sys
import unicodedata

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
PKG = os.path.join(ROOT, "android/app/src/main/java/io/github/gjaku1031/pocketop/input")
NONE, DEAD = "␀", "␁"
# 자리의 XKB 키 번호 (evdev + 8): TLDE, AE01–AE12, AD01–AD12, AC01–AC11, AB01–AB10. 안드로이드 쪽 차례는 KeyLocations.SLOTS
KEYS = [49] + list(range(10, 22)) + list(range(24, 36)) + list(range(38, 49)) + list(range(52, 62))


class Names(ctypes.Structure):
    _fields_ = [(n, ctypes.c_char_p) for n in ("rules", "model", "layout", "variant", "options")]


def load():
    x = ctypes.CDLL("libxkbcommon.so.0")
    x.xkb_context_new.restype = ctypes.c_void_p
    x.xkb_keymap_new_from_names.restype = ctypes.c_void_p
    x.xkb_keymap_new_from_names.argtypes = [ctypes.c_void_p, ctypes.POINTER(Names), ctypes.c_int]
    x.xkb_keymap_num_levels_for_key.argtypes = [ctypes.c_void_p, ctypes.c_uint32, ctypes.c_uint32]
    x.xkb_keymap_key_get_syms_by_level.argtypes = [ctypes.c_void_p, ctypes.c_uint32, ctypes.c_uint32, ctypes.c_uint32,
                                                   ctypes.POINTER(ctypes.POINTER(ctypes.c_uint32))]
    x.xkb_keysym_to_utf32.restype = ctypes.c_uint32
    x.xkb_keysym_to_utf32.argtypes = [ctypes.c_uint32]
    x.xkb_keysym_get_name.argtypes = [ctypes.c_uint32, ctypes.c_char_p, ctypes.c_size_t]
    x.xkb_keymap_unref.argtypes = [ctypes.c_void_p]
    return x


def glyph(x, keymap, key, level):
    if level >= x.xkb_keymap_num_levels_for_key(keymap, key, 0):
        return NONE
    syms = ctypes.POINTER(ctypes.c_uint32)()
    if x.xkb_keymap_key_get_syms_by_level(keymap, key, 0, level, ctypes.byref(syms)) != 1:
        return NONE
    name = ctypes.create_string_buffer(64)
    x.xkb_keysym_get_name(syms[0], name, 64)
    if name.value.startswith(b"dead_"):
        return DEAD
    u = x.xkb_keysym_to_utf32(syms[0])
    # 안드로이드의 글자는 16비트다. 빈칸·제어 글자는 글자 키의 것이 아니다
    if u <= 0x20 or u > 0xFFFF or 0x7F <= u < 0xA0:
        return NONE
    c = chr(u)
    if c in (NONE, DEAD):
        sys.exit("표시로 쓰는 글자가 배열에 있다: U+%04X" % u)
    return c


def layouts():
    src = open(os.path.join(PKG, "KeyboardLayout.java"), encoding="utf-8").read()
    found = re.findall(r'^\s+[A-Z_]+\("([a-z-]+)", "([a-z]+)", "([a-z]*)", R\.string\.\w+\)[,;]', src, re.M)
    if len(found) < 2:
        sys.exit("KeyboardLayout.java 에서 배열 목록을 읽지 못함")
    return found


def literal(s):
    out = []
    for c in s:
        if c in '"\\':
            out.append("\\" + c)
        elif c.isascii() or (c.isprintable() and unicodedata.category(c)[0] in "LNPS"):
            out.append(c)
        else:
            out.append("\\u%04x" % ord(c))
    return '"' + "".join(out) + '"'


def version():
    try:
        return subprocess.run(["pkg-config", "--modversion", "xkeyboard-config"], capture_output=True, text=True, check=True).stdout.strip()
    except (OSError, subprocess.CalledProcessError):
        out = subprocess.run(["dpkg-query", "-W", "-f", "${Version}", "xkb-data"], capture_output=True, text=True, check=False).stdout
        return out.split("-")[0] or sys.exit("xkeyboard-config 의 판을 알 수 없음")


def render():
    x = load()
    ctx = x.xkb_context_new(0)
    rows = []
    for ident, layout, variant in layouts():
        names = Names(b"evdev", b"pc105", layout.encode(), variant.encode(), b"")
        keymap = x.xkb_keymap_new_from_names(ctx, ctypes.byref(names), 0)
        if not keymap:
            sys.exit("xkeyboard-config 에 없는 배열: %s(%s)" % (layout, variant))
        levels = ["".join(glyph(x, keymap, k, level) for k in KEYS) for level in range(3)]
        x.xkb_keymap_unref(keymap)
        rows.append('        {"%s", %s,\n                %s,\n                %s},' % (ident, *map(literal, levels)))
    return TEMPLATE % (version(), len(KEYS), "\n".join(rows))


TEMPLATE = '''package io.github.gjaku1031.pocketop.input;

/**
 * 배열마다 자리별로 찍히는 글자. tools/dev/keyboard-glyphs.py 가 만든 파일이다: 손으로 고치지 않는다.
 * 원천: xkeyboard-config %s (X11·MIT 계열 라이선스, docs/third-party.md). 배열 목록은 {@link KeyboardLayout}.
 * 자리의 차례는 {@link KeyLocations#SLOTS}: 숫자 줄 13, 글자 줄 12·11·10.
 */
final class KeyboardGlyphs {
    private KeyboardGlyphs() { }

    /** 한 줄의 자리 수 */
    static final int SLOTS = %d;
    /** 그 자리에 글자가 없다 */
    static final char NONE = '\\u2400';
    /** 죽은 키 (다음 글자에 붙는 악센트). 어느 악센트인지는 가르지 않는다 */
    static final char DEAD = '\\u2401';

    /** 설정 값, 기본, Shift, AltGr */
    private static final String[][] TABLE = {
%s
    };

    /** 그 배열의 글자 셋(기본·Shift·AltGr). 표에 없으면 null */
    static String[] of(String id) {
        for (String[] row : TABLE) if (row[0].equals(id)) return new String[] {row[1], row[2], row[3]};
        return null;
    }
}
'''

if __name__ == "__main__":
    path = os.path.join(PKG, "KeyboardGlyphs.java")
    text = render()
    if sys.argv[1:] == ["--check"]:
        if not os.path.exists(path) or open(path, encoding="utf-8").read() != text:
            sys.exit("KeyboardGlyphs.java 가 지금 xkeyboard-config 로 만든 것과 다르다")
        print("KeyboardGlyphs.java 그대로")
    else:
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)
        print("썼음: %s" % os.path.relpath(path, ROOT))
