package io.github.gjaku1031.pocketop.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/** 네이티브 크래시의 기록에서 스택만 나오는지, Java 스택의 글 (#23). 기록은 tombstone.proto 의 꼴로 지어낸 것이다 */
class TombstoneTest {
    /** protobuf 한 덩이를 쓴다 */
    private static final class Out {
        private final ByteArrayOutputStream b = new ByteArrayOutputStream();

        private void varint(long v) {
            for (; (v & ~0x7fL) != 0; v >>>= 7) b.write((int) (v & 0x7f | 0x80));
            b.write((int) v);
        }
        Out num(int field, long v) { varint(field << 3); varint(v); return this; }
        Out fixed64(int field) { varint(field << 3 | 1); b.write(new byte[8], 0, 8); return this; }
        Out bytes(int field, byte[] v) { varint(field << 3 | 2); varint(v.length); b.write(v, 0, v.length); return this; }
        Out text(int field, String v) { return bytes(field, v.getBytes(StandardCharsets.UTF_8)); }
        Out in(int field, Out v) { return bytes(field, v.b.toByteArray()); }
        byte[] done() { return b.toByteArray(); }
    }

    private static Out frame(long pc, String function, String file, String build) {
        return new Out().num(1, pc).num(2, 0x7000000000L + pc).text(4, function).num(5, 12).text(6, file).text(8, build);
    }

    private static Out thread(int id, String name, Out... frames) {
        Out t = new Out().num(1, id).text(2, name).in(3, new Out().text(1, "x0").num(2, 1234567));
        for (Out f : frames) t.in(4, f);
        return new Out().num(1, id).in(2, t.in(5, new Out().text(1, "x1").bytes(4, "메모리의비밀".getBytes(StandardCharsets.UTF_8))));
    }

    private static byte[] tombstone(String abort) {
        return new Out().num(1, 1).text(2, "fake/fingerprint").num(5, 100).num(6, 101).text(9, "명령줄의비밀")
                .in(10, new Out().num(1, 11).text(2, "SIGSEGV").num(3, 1).text(4, "SEGV_MAPERR").num(8, 1).num(9, 0x10))
                .text(14, abort).in(15, new Out().text(1, "null pointer dereference"))
                .in(16, thread(100, "main", frame(1, "other", "/system/lib64/libc.so", "")))
                .in(16, thread(101, "deck-gl", frame(0x1234, "draw(int)", "/data/app/~~FAKE==/io.github.gjaku1031.pocketop-FAKE==/lib/arm64/libwaylandcomp.so", "9f3ba27cd1e0485a9f3ba27cd1e0485a"),
                        frame(0x99, "", "/apex/com.android.runtime/lib64/bionic/libc.so", "")))
                .in(17, new Out().text(7, "/data/열린비밀")).in(18, new Out().text(1, "로그의비밀")).in(19, new Out().text(2, "/data/파일의비밀")).fixed64(40).done();
    }

    @Test void 죽은_스레드의_스택만_읽는다() {
        assertEquals("""
                signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x10
                Abort message: Check failed: name == <가림>
                Cause: null pointer dereference
                thread: deck-gl
                #00 pc 0000000000001234  libwaylandcomp.so (draw(int)+12) (BuildId: 9f3ba27cd1e0485a)
                #01 pc 0000000000000099  /apex/com.android.runtime/lib64/bionic/libc.so
                """, Tombstone.read(tombstone("Check failed: name == \"지어낸\n글\"")));
    }

    @Test void 가려도_스택은_그대로다() {
        Redactor r = new Redactor(List.of());
        for (String l : Tombstone.read(tombstone("x")).split("\n")) assertEquals(l, r.clean(l));
    }

    @Test void 잘리거나_깨진_기록에서도_죽지_않는다() {
        byte[] all = tombstone("abort");
        for (int n = 0; n < all.length; n++) Tombstone.read(Arrays.copyOf(all, n));
        for (int seed = 0; seed < 2000; seed++) {
            byte[] b = all.clone();
            new java.util.Random(seed).ints(5, 0, b.length).forEach(i -> b[i] ^= (byte) 0xff);
            Tombstone.read(b);
        }
        assertNull(Tombstone.read(new byte[0]));
        assertNull(Tombstone.read("ANR 의 글".getBytes(StandardCharsets.UTF_8)));
    }

    // ================= Java 스택 =================
    @Test void 예외의_글은_한_줄이고_되부른_스택은_자른다() {
        Throwable deep = new IllegalStateException("첫 줄\n둘째 줄");
        StackTraceElement[] many = new StackTraceElement[1024];
        Arrays.fill(many, new StackTraceElement("a.B", "c", "B.java", 1));
        deep.setStackTrace(many);
        Throwable top = new RuntimeException("위", deep);
        deep.addSuppressed(top);
        String s = CrashText.of(top);
        assertTrue(s.contains("\nCaused by: java.lang.IllegalStateException: 첫 줄 둘째 줄\n\tat a.B.c(B.java:1)\n"), s);
        assertTrue(s.endsWith("\t... 924 more\n"), s.substring(s.length() - 40));
    }

    @Test void 같은_자리의_크래시는_글이_달라도_같은_서명이다() {
        StackTraceElement[] at = {new StackTraceElement("a.B", "c", "B.java", 1)};
        String one = sign("하나", at, 1), two = sign("둘", at, 1);
        assertEquals(one, two);
        assertNotEquals(one, sign("하나", new StackTraceElement[]{new StackTraceElement("a.B", "c", "B.java", 2)}, 1));
        assertNotEquals(one, sign("하나", at, 2), "새 판에서 나면 다시 알아야 한다");
        assertFalse(one.isEmpty());
    }

    private static String sign(String message, StackTraceElement[] at, int code) {
        Throwable t = new IllegalStateException(message);
        t.setStackTrace(at);
        return new Crash(Crash.Kind.JAVA, 1, "", "", new Crash.App("v", code), CrashText.of(t)).signature();
    }

    // ================= 기록이 없는 판: 로그에서 =================
    @Test void 로그의_네이티브_크래시에서_신호와_스택만_고른다() {
        String head = "12-13 20:20:01.001  5000  5000 F DEBUG   : ";
        assertEquals("signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0", LogPick.nativeCrash(head + "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0"));
        assertEquals("#00 pc 0000000000001234  /system/lib64/libc.so (abort+12)", LogPick.nativeCrash(head + "      #00 pc 0000000000001234  /system/lib64/libc.so (abort+12)"));
        for (String no : List.of("    x0  0000000000000000  x1  0000000000001388", "Abort message: '지어낸 글'", "Cmdline: fake", "pid: 1, tid: 2, name: fake"))
            assertNull(LogPick.nativeCrash(head + no));
        assertNull(LogPick.nativeCrash(head.replace("DEBUG", "Deck") + "signal 11 ("));
    }

    @Test void 해가_바뀌는_사이의_로그도_고른다() {
        assertTrue(LogPick.between("12-31 23:59:00.000", "12-31 23:40:00.000", "01-01 00:10:00.000"));
        assertTrue(LogPick.between("01-01 00:05:00.000", "12-31 23:40:00.000", "01-01 00:10:00.000"));
        assertFalse(LogPick.between("01-01 00:15:00.000", "12-31 23:40:00.000", "01-01 00:10:00.000"));
        assertFalse(LogPick.between("12-13 10:00:00.000", "12-13 10:00:01.000", "12-13 10:00:02.000"));
        assertFalse(LogPick.between(null, "a", "b"));
    }
}
