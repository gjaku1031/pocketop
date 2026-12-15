package io.github.gjaku1031.pocketop.moonlight;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * 문라이트 기록 폴더 (#340·#65, {@code files/moonlight/log/}): {@code PocketopMoonlight} 로그 줄을 logcat 과 함께 날짜별 파일에도 적고,
 * 나빠진 때의 프레임 기록을 파일로 남긴다. logcat 은 폰 전체 줄이 많아 문라이트의 10초 통계가 한 시간도 못 남는다 (12-05: 45분치뿐).
 * <pre>
 * 2026-12-12.log                     하루치. 줄 모양은 MM-dd HH:mm:ss.SSS 수준 줄 (폰 시각). {@value #KEEP_DAYS}일치만 둔다
 * bad/20261212-183012-net.csv        나빠진 때의 프레임마다 시각 ({@link FrameTrace#csv}). 최근 {@value #KEEP_BAD}개만 둔다
 * </pre>
 * 쓰기는 넘겨받은 {@link Executor} 에서 한다 (부르는 스레드가 디코더·메인이어도 디스크를 기다리지 않게).
 * PC 이름과 주소는 부르는 쪽이 가려서 준다 ({@link StreamNames}). 사용자가 친 키는 원래 로그에 남기지 않으므로 여기도 없다.
 */
final class StreamLog {
    /** 하루 5시간을 쓰면 2.4MB 쯤이라 다 합쳐 30MB 남짓이다 */
    static final int KEEP_DAYS = 14;
    /** 한 파일이 120fps 에서 700KB 쯤이다 */
    static final int KEEP_BAD = 20;
    /** 하루치의 한도. 온종일(24시간) 스트림을 켜 두어도 12MB 다: 넘는 것은 같은 줄이 쏟아지는 고장이라 그날은 더 쓰지 않는다 */
    static final long MAX_DAY_BYTES = 24L << 20;

    private final File dir;
    private final long maxDayBytes;
    private final LongSupplier clockMs;
    private final Executor writer;
    // 아래는 writer 스레드만 쓴다
    private final SimpleDateFormat stamp = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US), day = new SimpleDateFormat("yyyy-MM-dd", Locale.US),
            badName = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US);
    /** 지금 쓰는 날의 파일. 날이 바뀌면 새로 열며 오래된 것을 지운다 */
    private File today;
    /** 쓰다 실패한 뒤로는 조용히 멈춘다 (logcat 은 그대로 간다). 다음 앱 시작에 다시 해 본다 */
    private boolean broken;

    StreamLog(File dir, long maxDayBytes, LongSupplier clockMs, Executor writer) {
        this.dir = dir;
        this.maxDayBytes = maxDayBytes;
        this.clockMs = clockMs;
        this.writer = writer;
    }

    /** 한 줄을 적는다. level 은 'I'·'W'·'E' */
    void add(char level, String line) {
        long now = clockMs.getAsLong();
        writer.execute(() -> guarded(() -> write(now, level, line)));
    }

    /**
     * 나빠진 때의 프레임 기록을 파일로 남긴다. kind 는 파일 이름에 붙는 까닭 (영문).
     * csv 는 writer 스레드에서 만든다: 프레임 기록은 68초치를 간직하니 조금 늦게 떠도 나빠진 때가 들어 있다
     * @return 남길 파일의 이름 (로그 줄에 적는다)
     */
    String bad(String kind, Supplier<String> csv) {
        long now = clockMs.getAsLong();
        String name;
        synchronized (badName) { name = "bad/" + badName.format(new Date(now)) + "-" + kind + ".csv"; }
        writer.execute(() -> guarded(() -> {
            File f = new File(dir, name);
            append(f, csv.get());
            keepNewest(f.getParentFile(), "\\d{8}-\\d{6}-.*\\.csv", KEEP_BAD);
        }));
        return name;
    }

    /** nowMs 의 날과 그 앞날의 파일, 오래된 것부터 (없을 수도 있다). 문제 보고가 읽는다 (#29) */
    static List<File> lastTwoDays(File dir, long nowMs) {
        SimpleDateFormat day = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(nowMs);
        File today = new File(dir, day.format(c.getTime()) + ".log");
        c.add(Calendar.DATE, -1);
        return List.of(new File(dir, day.format(c.getTime()) + ".log"), today);
    }

    private interface Job { void run() throws IOException; }

    private void guarded(Job job) {
        if (broken) return;
        try {
            job.run();
        } catch (IOException e) {
            broken = true;
            android.util.Log.w(AndroidStreamEngine.TAG, "문라이트 기록 파일을 더 쓰지 못함 (앱을 다시 켜면 다시 해 봄): " + e);
        }
    }

    private void write(long now, char level, String line) throws IOException {
        File f = new File(dir, day.format(new Date(now)) + ".log");
        boolean newDay = !f.equals(today);
        if (f.length() > maxDayBytes) return;
        append(f, stamp.format(new Date(now)) + " " + level + " " + line + "\n");
        today = f;
        if (newDay) keepNewest(dir, "\\d{4}-\\d{2}-\\d{2}\\.log", KEEP_DAYS);
    }

    private static void append(File f, String text) throws IOException {
        File parent = f.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("폴더를 만들지 못함: " + parent);
        try (OutputStream out = new FileOutputStream(f, true)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** 이름이 곧 날짜 차례다: 뒤의 keep 개만 두고 지운다 */
    private static void keepNewest(File dir, String pattern, int keep) throws IOException {
        File[] all = dir.listFiles((d, n) -> n.matches(pattern));
        if (all == null) return;
        Arrays.sort(all);
        for (int i = 0; i < all.length - keep; i++) if (!all[i].delete()) throw new IOException("지우지 못함: " + all[i]);
    }
}
