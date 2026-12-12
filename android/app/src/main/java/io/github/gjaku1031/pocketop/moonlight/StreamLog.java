package io.github.gjaku1031.pocketop.moonlight;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;

/**
 * 문라이트 기록 파일 (#340): {@code DeckMoonlight} 로그 줄을 logcat 과 함께 {@code files/moonlight/stream.log} 에도 적는다.
 * logcat 은 폰 전체 줄이 많아 문라이트의 10초 통계가 한 시간도 못 남는다 (12-05: 45분치뿐, 그 앞 사흘 연결을 볼 수 없었다).
 * <p>
 * 줄 모양: {@code MM-dd HH:mm:ss.SSS <수준> <줄>} (폰 시각). 파일이 한도를 넘으면 {@code .1} 로 한 번 돌린다 — 둘을 합쳐
 * 한도의 두 배까지만 쓴다. 쓰기는 넘겨받은 {@link Executor} 에서 한다 (부르는 스레드가 디코더·메인이어도 디스크를 기다리지 않게).
 * 사용자가 친 키는 원래 로그에 남기지 않으므로 여기도 없다.
 */
final class StreamLog {
    private final File file;
    private final long maxBytes;
    private final LongSupplier clockMs;
    private final Executor writer;
    private final SimpleDateFormat stamp = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);
    /** 쓰다 실패한 뒤로는 조용히 멈춘다 (logcat 은 그대로 간다). 다음 앱 시작에 다시 해 본다 */
    private boolean broken;

    StreamLog(File file, long maxBytes, LongSupplier clockMs, Executor writer) {
        this.file = file;
        this.maxBytes = maxBytes;
        this.clockMs = clockMs;
        this.writer = writer;
    }

    /** 한 줄을 적는다. level 은 'I'·'W'·'E' */
    void add(char level, String line) {
        long now = clockMs.getAsLong();
        writer.execute(() -> write(now, level, line));
    }

    private void write(long now, char level, String line) {
        if (broken) return;
        byte[] bytes = (stamp.format(new Date(now)) + " " + level + " " + line + "\n").getBytes(StandardCharsets.UTF_8);
        try {
            if (file.length() + bytes.length > maxBytes && file.length() > 0) {
                File old = new File(file.getPath() + ".1");
                if (old.exists() && !old.delete()) throw new IOException("지우지 못함: " + old);
                if (!file.renameTo(old)) throw new IOException("돌리지 못함: " + file);
            }
            File dir = file.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("폴더를 만들지 못함: " + dir);
            try (OutputStream out = new FileOutputStream(file, true)) {
                out.write(bytes);
            }
        } catch (IOException e) {
            broken = true;
            android.util.Log.w(AndroidStreamEngine.TAG, "문라이트 기록 파일을 더 쓰지 못함 (앱을 다시 켜면 다시 해 봄): " + e);
        }
    }
}
