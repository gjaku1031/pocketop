package io.github.gjaku1031.pocketop.report;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

/**
 * 네이티브 크래시의 기록(안드로이드 12+ 의 {@code ApplicationExitInfo.getTraceInputStream})에서 죽은 스레드의 스택만 읽는다 (#23).
 * 기록에는 메모리·레지스터·열린 파일·로그도 들어 있다. 그 칸은 풀어 보지도 않는다 (ADR-0056).
 * 꼴은 안드로이드의 {@code system/core/debuggerd/proto/tombstone.proto} 이고, 칸의 번호는 바뀌지 않는다. 모르는 칸은 건너뛴다.
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
final class Tombstone {
    // Tombstone 의 칸
    private static final int TID = 6, SIGNAL = 10, ABORT = 14, CAUSE = 15, THREADS = 16;
    private static final int FRAMES = 100, ABORT_CHARS = 400;
    /** 빌드 번호는 앞만 적는다: 어느 빌드인지 가르기에 넉넉하다. 가리기가 알아보는 길이다 ({@link Redactor}) */
    private static final int BUILD_ID_CHARS = 16;
    /** 따옴표 안에는 프로그램이 다루던 값이 든다 */
    private static final Pattern QUOTED = Pattern.compile("\"[^\"]*(?:\"|$)|'[^']*(?:'|$)");

    private String signal = "", abort = "", thread = "";
    private final List<String> causes = new ArrayList<>(), frames = new ArrayList<>();
    private long tid;

    private Tombstone() { }

    /** @return 읽을 것이 없거나 꼴이 다르면 null */
    static String read(byte[] proto) {
        Tombstone t = new Tombstone();
        List<Field> threads = new ArrayList<>();
        fields(new Field(0, proto, 0, proto.length), (n, f) -> {
            switch (n) {
                case TID: t.tid = f.number; break;
                case SIGNAL: t.signal = signal(f); break;
                case ABORT: t.abort = f.text(); break;
                case CAUSE: fields(f, (k, v) -> { if (k == 1) t.causes.add(v.text()); }); break;
                case THREADS: threads.add(f); break;
                default: break;
            }
        });
        for (Field f : threads) t.thread(f);
        return t.signal.isEmpty() && t.frames.isEmpty() ? null : t.text();
    }

    private String text() {
        StringBuilder sb = new StringBuilder(signal).append('\n');
        if (!abort.isEmpty()) {
            String one = QUOTED.matcher(abort.replaceAll("\\s+", " ")).replaceAll(Masked.HIDDEN);
            sb.append("Abort message: ").append(one.length() > ABORT_CHARS ? one.substring(0, ABORT_CHARS) + "…" : one).append('\n');
        }
        for (String c : causes) sb.append("Cause: ").append(c.replaceAll("\\s+", " ")).append('\n');
        if (!thread.isEmpty()) sb.append("thread: ").append(thread).append('\n');
        for (String f : frames) sb.append(f).append('\n');
        return sb.toString();
    }

    private static String signal(Field f) {
        long[] number = new long[3];   // 신호, 까닭, 주소
        String[] name = {"", ""};
        boolean[] address = {false};
        fields(f, (n, v) -> {
            switch (n) {
                case 1: number[0] = v.number; break;
                case 2: name[0] = v.text(); break;
                case 3: number[1] = v.number; break;
                case 4: name[1] = v.text(); break;
                case 8: address[0] = v.number != 0; break;
                case 9: number[2] = v.number; break;
                default: break;
            }
        });
        return "signal " + number[0] + " (" + name[0] + "), code " + (int) number[1] + " (" + name[1] + ")" + (address[0] ? ", fault addr 0x" + Long.toHexString(number[2]) : "");
    }

    /** threads 는 (tid → 스레드) 표라 칸 1 이 열쇠, 2 가 값이다 */
    private void thread(Field entry) {
        long[] id = {0};
        Field[] value = {null};
        fields(entry, (n, f) -> { if (n == 1) id[0] = f.number; else if (n == 2) value[0] = f; });
        if (id[0] != tid || value[0] == null) return;
        fields(value[0], (n, f) -> {
            if (n == 2) thread = f.text();
            else if (n == 4 && frames.size() < FRAMES) frames.add(frame(frames.size(), f));
        });
    }

    private static String frame(int at, Field f) {
        long[] pc = new long[2];
        String[] s = {"", "", ""};
        fields(f, (n, v) -> {
            switch (n) {
                case 1: pc[0] = v.number; break;
                case 4: s[0] = v.text(); break;
                case 5: pc[1] = v.number; break;
                case 6: s[1] = v.text(); break;
                case 8: s[2] = v.text(); break;
                default: break;
            }
        });
        // 앱의 길에는 설치 때마다 바뀌는 글이 든다
        String file = s[1].startsWith("/data/") ? s[1].substring(s[1].lastIndexOf('/') + 1) : s[1];
        return String.format(Locale.ROOT, "#%02d pc %016x  %s", at, pc[0], file.isEmpty() ? "<unknown>" : file) + (s[0].isEmpty() ? "" : " (" + s[0] + "+" + pc[1] + ")")
                + (s[2].isEmpty() ? "" : " (BuildId: " + s[2].substring(0, Math.min(BUILD_ID_CHARS, s[2].length())) + ")");
    }

    // ================= protobuf 의 꼴 =================
    /** 칸 하나: 수이거나 바이트 묶음 */
    private static final class Field {
        final long number;
        final byte[] in;
        final int from, to;

        Field(long number, byte[] in, int from, int to) { this.number = number; this.in = in; this.from = from; this.to = to; }

        String text() { return new String(in, from, to - from, StandardCharsets.UTF_8); }
    }

    /** 칸마다 부른다. 잘린 기록이면 성한 데까지만 */
    private static void fields(Field message, BiConsumer<Integer, Field> each) {
        byte[] in = message.in;
        int[] at = {message.from};
        while (at[0] < message.to) {
            Long key = varint(in, at, message.to);
            if (key == null) return;
            int number = (int) (key >>> 3);
            switch ((int) (key & 7)) {
                case 0: {
                    Long v = varint(in, at, message.to);
                    if (v == null) return;
                    each.accept(number, new Field(v, in, 0, 0));
                    break;
                }
                case 1: at[0] += 8; break;
                case 2: {
                    Long size = varint(in, at, message.to);
                    if (size == null || size < 0 || size > message.to - at[0]) return;
                    each.accept(number, new Field(0, in, at[0], at[0] + size.intValue()));
                    at[0] += size.intValue();
                    break;
                }
                case 5: at[0] += 4; break;
                default: return;
            }
        }
    }

    private static Long varint(byte[] in, int[] at, int to) {
        long v = 0;
        for (int shift = 0; shift < 64 && at[0] < to; shift += 7) {
            byte b = in[at[0]++];
            v |= (long) (b & 0x7f) << shift;
            if (b >= 0) return v;
        }
        return null;
    }
}
