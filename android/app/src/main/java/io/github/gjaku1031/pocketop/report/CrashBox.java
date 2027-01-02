package io.github.gjaku1031.pocketop.report;

import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 죽은 자리를 폰에 남기는 기록: {@code raw/} 에 크래시 하나가 파일 하나다 (가리기 전). 폰 밖으로는 문제 보고를 지나서만 나간다.
 * {@link #keep} 은 우리 프로세스 어디서나, 나머지는 메인 프로세스에서 부른다. 백업에 담지 않는다.
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
final class CrashBox {
    /** 남기는 기록의 수. 넘으면 오래된 것부터 지운다: 앱이 뜨자마자 거듭 죽어도 폴더가 늘지 않고, 가장 새것이 남는다 */
    static final int RAW = 5;

    private final File raw;

    /** @param dir 앱의 {@code files/crash} */
    CrashBox(File dir) {
        raw = new File(dir, "raw");
    }

    /**
     * 죽어 가는 프로세스에서 크래시 하나를 적는다. 파일 하나를 쓰고, 상한을 넘은 오래된 기록을 지운다.
     *
     * @param c   적을 크래시
     * @param pid 죽는 프로세스의 번호. 같은 밀리초에 두 프로세스가 죽어도 이름이 겹치지 않게
     */
    void keep(Crash c, int pid) throws IOException, JSONException {
        write(new File(raw, c.at() + "-" + pid), c.save());
        List<File> all = raw();
        for (int n = 0; n < all.size() - RAW; n++) all.get(n).delete();
    }

    /** @return 남은 기록 파일. 오래된 것부터 */
    List<File> raw() { return files(raw); }

    /**
     * 남은 기록을 읽는다. 쓰다가 끊긴 것은 건너뛴다.
     *
     * @return 크래시들. 오래된 것부터
     */
    List<Crash> read() {
        List<Crash> out = new ArrayList<>();
        for (File f : raw()) {
            try {
                out.add(Crash.read(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)));
            } catch (IOException | JSONException | IllegalArgumentException e) {
                // 쓰다가 끊긴 기록: 보이지 않는다
            }
        }
        return out;
    }

    /** 이름 앞이 때라 이름의 차례가 때의 차례다. 쓰다 만 것은 빼고 */
    private static List<File> files(File dir) {
        File[] all = dir.listFiles((d, name) -> !name.endsWith(".tmp"));
        if (all == null) return List.of();
        Arrays.sort(all);
        return Arrays.asList(all);
    }

    /** 반쯤 쓴 파일을 남기지 않는다 */
    private static void write(File f, String text) throws IOException {
        Files.createDirectories(f.getParentFile().toPath());
        File tmp = new File(f.getPath() + ".tmp");
        Files.write(tmp.toPath(), text.getBytes(StandardCharsets.UTF_8));
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
