package io.github.gjaku1031.pocketop.vt;

import android.util.Log;
import android.view.KeyEvent;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/** G1 검증: 바이트 넣기 → 스냅샷 읽기 → 키/붙여넣기 인코딩 */
@NotShown("디버그 인텐트의 답과 로그")
public final class VtSelfTest {
    /** 엔진을 한 번 돌려 보고 결과를 로그 {@code PocketopVtTest} 에 남긴다 ({@code VtTestActivity} 가 부른다). 실패도 로그로만 남긴다. */
    public static void run() {
        String T = "PocketopVtTest";
        try (GhosttyVt vt = new GhosttyVt(40, 6, 1000)) {
            String s = "Hello, \033[1;32mworld\033[0m!\r\n한글 테스트 👨‍💻 ok\r\n\033[38;2;255;128;0morange\033[0m \033[4:3mcurly\033[0m\r\n\033[c";
            byte[] in = s.getBytes(StandardCharsets.UTF_8);
            byte[] reply = vt.write(in, 0, in.length);
            Log.i(T, "DA reply=" + (reply == null ? "null" : esc(reply)));
            ByteBuffer b = GhosttyVt.allocSnapshotBuffer(40, 6);
            int n = vt.snapshot(b, true);
            Log.i(T, "rows=" + n + " cols=" + b.getInt(4) + " cursor=" + b.getInt(5 * 4) + "," + b.getInt(6 * 4));
            for (String line : GhosttyVt.debugText(b).split("\n")) Log.i(T, "|" + line + "|");
            // "world" 첫 글자 셀 색·플래그
            int rec = GhosttyVt.HEADER_INTS * 4 + GhosttyVt.ROW_HEADER_INTS * 4 + 7 * GhosttyVt.CELL_BYTES;
            Log.i(T, String.format("cell(7,0) fg=%08x flags=%x", b.getInt(rec), b.getShort(rec + 12)));
            Log.i(T, "key Ctrl+C=" + esc(vt.encodeKey(KeyEvent.KEYCODE_C, 1, KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON, 'c', null)));
            Log.i(T, "key Up=" + esc(vt.encodeKey(KeyEvent.KEYCODE_DPAD_UP, 1, 0, 0, null)));
            byte[] kitty = "\033[>1u".getBytes(StandardCharsets.UTF_8);   // 앱이 Kitty 키보드 프로토콜 켬
            vt.write(kitty, 0, kitty.length);
            Log.i(T, "kitty Shift+Enter=" + esc(vt.encodeKey(KeyEvent.KEYCODE_ENTER, 1, KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON, '\r', null)));
            byte[] bp = "\033[?2004h".getBytes(StandardCharsets.UTF_8);
            vt.write(bp, 0, bp.length);
            Log.i(T, "paste=" + esc(vt.encodePaste("a\nb")) + " modes=" + vt.modes());
            byte[] inBand = "\033[?2048h".getBytes(StandardCharsets.UTF_8);   // 앱이 크기 알림을 켬
            Log.i(T, "size on=" + esc(vt.write(inBand, 0, inBand.length)) + " resize=" + esc(vt.resize(30, 10, 10, 20)));
        } catch (Throwable t) {
            Log.e(T, "self test 실패", t);
        }
    }

    static String esc(byte[] b) {
        if (b == null) return "null";
        StringBuilder sb = new StringBuilder();
        for (byte x : b) { int c = x & 0xFF; if (c < 0x20 || c == 0x7f) sb.append(String.format("\\x%02x", c)); else sb.append((char) c); }
        return sb.toString();
    }
}
