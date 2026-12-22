package io.github.gjaku1031.pocketop.door;

import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 셸 uid 상주가 제 로그 줄을 남기는 파일. 상주의 logcat 줄은 앱에 보이지 않고 폰의 로그 버퍼는 몇 분이면 밀려난다: 모니터가 안 붙은 뒤에
 * 문제 보고를 만들어도 그때의 줄이 있어야 한다. 새로 뜨면 지난 실행의 것을 한 벌({@link #previous}) 남긴다: 상주가 죽은 까닭은 거기에 있다.
 * 셸만 읽는 0600 이고, 앱에는 일꾼 상주의 {@code display-log} 일로만 간다 (ADR-0073). 입력 상주의 것은 화면 기록이 아니라 앱에 가지 않는다: 셸에서 읽는다.
 * 쓰기는 제 스레드에서 한다: 경주 상주의 고리가 파일을 기다리지 않게.
 */
@NotShown("상주의 기록 파일")
public final class ResidentLog {
    /** 연결 순간 경주·일꾼·입력 상주의 기록 (셸 폴더, 폰 전체에 하나뿐인 이름) */
    public static final String RACE = "/data/local/tmp/pocketop-connect-race.log", WORKER = "/data/local/tmp/pocketop-worker.log",
            INPUT = "/data/local/tmp/pocketop-input.log";
    private static final String TAG = "PocketopResidentLog";
    /** 이보다 커지면 뒤쪽 절반만 남긴다 */
    static final int MAX_BYTES = 64 << 10;

    private final File file;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-reslog");
        t.setDaemon(true);
        return t;
    });

    /**
     * 새 실행의 기록을 연다: 있던 것은 {@link #previous} 로 옮긴다. 상주가 물러나지 않기로 정한 뒤에 부른다 (떠 있는 쌍둥이의 기록을 옮기지 않게).
     *
     * @param path 기록 파일
     */
    public ResidentLog(String path) {
        file = new File(path);
        writer.execute(() -> {
            try {
                if (file.exists()) Files.move(file.toPath(), new File(previous(path)).toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "지난 기록을 옮기지 못함", e);
            }
        });
    }

    /**
     * 지난 실행의 기록이 있는 자리.
     *
     * @param path 기록 파일
     * @return 그 옆의 파일
     */
    public static String previous(String path) { return path + ".prev"; }

    /**
     * 한 줄을 시각과 함께 적는다. 기다리지 않는다 (아무 스레드).
     *
     * @param line 로그 줄. 개인 값을 넣지 않는다 (상주의 logcat 줄과 같은 글)
     */
    public void add(String line) {
        long at = System.currentTimeMillis();
        writer.execute(() -> write(at, line));
    }

    /** 앞에 적은 줄이 파일에 갈 때까지 잠깐 기다린다 (상주가 끝나기 직전) */
    public void flush() {
        Future<?> last = writer.submit(() -> { });
        try {
            last.get(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            Log.w(TAG, "기록이 끝나지 않음", e);
        }
    }

    private void write(long at, String line) {
        byte[] b = (new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT).format(new Date(at)) + " " + line.replace('\n', ' ') + "\n").getBytes(StandardCharsets.UTF_8);
        try {
            if (file.length() + b.length > MAX_BYTES) halve();
            if (!file.exists()) {
                Files.createFile(file.toPath());
                Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------"));
            }
            Files.write(file.toPath(), b, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "기록을 쓰지 못함", e);
        }
    }

    /** 뒤쪽 절반을 줄 머리부터 남긴다 */
    private void halve() throws IOException {
        byte[] all = Files.readAllBytes(file.toPath());
        int from = Math.max(0, all.length - MAX_BYTES / 2);
        while (from > 0 && from < all.length && all[from - 1] != '\n') from++;
        Files.write(file.toPath(), Arrays.copyOfRange(all, from, all.length));
    }
}
