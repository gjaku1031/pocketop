package io.github.gjaku1031.pocketop.vm;

import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 게스트의 콘솔과, 앱이 켜고 끈 차례를 한 파일에 남긴다. 이번 것과 바로 앞 것만 둔다. 명령 {@code pocketop vm log} 가 터미널에 찍으므로 앱이 적는 줄은 영어다.
 * 한 부팅의 크기는 {@link #MAX} 의 두 배를 넘지 않는다: 차면 앞쪽 반을 버린다.
 */
final class VmLog {
    private static final String TAG = "PocketopVm";
    static final int MAX = 1 << 20;
    /** 한 줄로 붙잡아 둘 길이. 넘으면 거기서 끊어 본다 */
    private static final int LINE_MAX = 4096;
    private static final String PANIC = "Kernel panic - not syncing";

    private final File now, nowHead, last, lastHead;
    private final int max;
    private OutputStream out;
    private long size;
    private final StringBuilder line = new StringBuilder();

    VmLog(File dir) { this(dir, MAX); }

    VmLog(File dir, int max) {
        now = new File(dir, "console.log");
        nowHead = new File(dir, "console.head.log");
        last = new File(dir, "last.log");
        lastHead = new File(dir, "last.head.log");
        this.max = max;
    }

    /** @return 기록 파일들, 오래된 것부터. 아직 없는 것도 든다 */
    List<File> files() { return List.of(lastHead, last, nowHead, now); }

    /** 새 부팅을 시작한다: 지금까지의 것이 앞 것이 된다 */
    synchronized void begin() {
        close();
        lastHead.delete();
        last.delete();
        nowHead.renameTo(lastHead);
        now.renameTo(last);
        size = 0;
        line.setLength(0);
    }

    /**
     * 앱이 한 일을 한 줄 적는다.
     *
     * @param english 영어 한 줄
     */
    synchronized void say(String english) {
        byte[] b = ("[pocketop " + LocalTime.now().truncatedTo(ChronoUnit.SECONDS) + "] " + english + "\n").getBytes(StandardCharsets.UTF_8);
        write(b, b.length);
        flush();
    }

    /**
     * 콘솔에 찍힌 것을 적는다.
     *
     * @param b   바이트
     * @param len 길이
     * @return 커널이 죽었다는 줄이 끝났으면 true
     */
    synchronized boolean console(byte[] b, int len) {
        write(b, len);
        flush();
        boolean panic = false;
        for (int i = 0; i < len; i++) {
            if (b[i] != '\n' && line.length() < LINE_MAX) {
                line.append((char) (b[i] & 255));
                continue;
            }
            panic |= line.indexOf(PANIC) >= 0;
            line.setLength(0);
        }
        return panic;
    }

    private void write(byte[] b, int len) {
        try {
            if (out != null && size + len > max) {
                close();
                now.renameTo(nowHead);   // 앞에 있던 것은 덮인다
            }
            if (out == null) {
                size = now.length();
                out = new FileOutputStream(now, true);
            }
            out.write(b, 0, len);
            size += len;
        } catch (IOException e) {
            Log.w(TAG, "콘솔을 적지 못함", e);
        }
    }

    private void flush() {
        try {
            if (out != null) out.flush();
        } catch (IOException e) {
            Log.w(TAG, "콘솔을 적지 못함", e);
        }
    }

    /** 파일을 닫는다. 다시 적으면 이어서 연다 */
    synchronized void close() {
        try {
            if (out != null) out.close();
        } catch (IOException e) {
            Log.w(TAG, "콘솔을 닫지 못함", e);
        }
        out = null;
    }

    /**
     * 끝의 몇 줄을 읽는다. 적는 프로세스와 다른 프로세스에서 불러도 된다.
     *
     * @param previous 바로 앞 부팅의 것인지
     * @param lines    가장 많이 돌려줄 줄 수
     * @return 줄들. 남은 것이 없으면 빈 목록
     * @throws IOException 읽지 못함
     */
    List<String> tail(boolean previous, int lines) throws IOException {
        String text = read(previous ? lastHead : nowHead) + read(previous ? last : now);
        List<String> all = new ArrayList<>(List.of(text.split("\r?\n")));
        if (all.size() == 1 && all.get(0).isEmpty()) return List.of();
        return all.subList(Math.max(0, all.size() - lines), all.size());
    }

    private static String read(File f) throws IOException {
        if (!f.isFile()) return "";
        try (RandomAccessFile in = new RandomAccessFile(f, "r")) {
            byte[] b = new byte[(int) Math.min(in.length(), 2L * MAX)];
            in.readFully(b);
            return new String(b, StandardCharsets.UTF_8);
        }
    }
}
